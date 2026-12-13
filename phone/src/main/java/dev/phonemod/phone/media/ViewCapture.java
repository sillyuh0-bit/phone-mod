package dev.phonemod.phone.media;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.phonemod.phone.render.SelfieView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Grabs what the player is looking at (the world, without any GUI) for the camera viewfinder,
 * photos and video calls. {@link #frame()} must be called while the GUI is being built,
 * because at that point the screen only holds the world.
 */
public final class ViewCapture {
    /** a live feed: called on a worker thread with portrait frames */
    public static final class Feed {
        public final int width, height;
        public final long intervalMs;
        final Consumer<Images.Pixels> sink;
        long last;
        public volatile boolean active = true;
        /** zoom: the part of the frame used, 1 = all of it (smaller = zoomed in) */
        public volatile float crop = 1f;

        public Feed(int width, int height, int fps, Consumer<Images.Pixels> sink) {
            this.width = width;
            this.height = height;
            this.intervalMs = 1000L / fps;
            this.sink = sink;
        }
    }

    private static final List<Feed> FEEDS = new CopyOnWriteArrayList<>();
    private static volatile Consumer<Images.Pixels> photoRequest;
    private static volatile float photoAspect = 9f / 16f, photoCrop = 1f;
    private static volatile boolean busy;
    private static long lastFrameNanos;

    private ViewCapture() {}

    public static Feed open(int width, int height, int fps, Consumer<Images.Pixels> sink) {
        Feed f = new Feed(width, height, fps, sink);
        FEEDS.add(f);
        return f;
    }

    public static void close(Feed f) {
        if (f == null) return;
        f.active = false;
        FEEDS.remove(f);
    }

    /** full-resolution portrait photo, delivered on a worker thread */
    public static void takePhoto(Consumer<Images.Pixels> sink) {
        takePhoto(9f / 16f, 1f, sink);
    }

    /** a photo of width:height = aspect, zoomed so only `crop` of the frame is used */
    public static void takePhoto(float aspect, float crop, Consumer<Images.Pixels> sink) {
        photoAspect = aspect;
        photoCrop = Math.max(0.05f, Math.min(1f, crop));
        photoRequest = sink;
    }

    /** true while something wants the back camera (what's in front of you) */
    public static boolean worldFeed() {
        return !FEEDS.isEmpty() && !SelfieView.active();
    }

    private static volatile boolean bgBusy;
    private static long lastBg;

    /** call once per frame, after the world and before the hand and GUI are drawn */
    public static void frame() {
        long nanos = System.nanoTime();
        if (nanos - lastFrameNanos < 2_000_000L) return; // already handled this frame
        lastFrameNanos = nanos;
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        boolean selfie = SelfieView.active();

        // the blurry background behind you on the front camera
        if (selfie && !SelfieView.real() && !bgBusy && now - lastBg > 400) {
            lastBg = now;
            bgBusy = true;
            try {
                Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> Images.WORKER.submit(() -> {
                    try {
                        SelfieView.setBackground(sample(image, 27, 48));
                    } finally {
                        image.close();
                        bgBusy = false;
                    }
                }));
            } catch (Throwable t) {
                bgBusy = false;
            }
        }

        if (busy) return;
        Consumer<Images.Pixels> photo = photoRequest;
        float aspect = photoAspect, pcrop = photoCrop;
        boolean due = photo != null;
        for (Feed f : FEEDS) if (f.active && now - f.last >= f.intervalMs) due = true;
        if (!due) return;
        boolean back = !selfie && dev.phonemod.phone.render.BackView.active() && dev.phonemod.phone.render.BackView.ready();
        RenderTarget source = selfie && SelfieView.ready() ? SelfieView.target() : back ? dev.phonemod.phone.render.BackView.target() : mc.gameRenderer.mainRenderTarget();

        busy = true;
        photoRequest = null;
        List<Feed> feeds = FEEDS.stream().filter(f -> f.active && now - f.last >= f.intervalMs).toList();
        for (Feed f : feeds) f.last = now;
        boolean started = FastGrab.grab("view", source, pic -> {
            try {
                Src src = Src.of(pic);
                for (Feed f : feeds) if (f.active) f.sink.accept(sample(src, f.width, f.height, f.crop));
                if (photo != null) {
                    int iw = pic.w(), ih = pic.h();
                    int w = Math.min(iw, Math.round(ih * aspect));
                    int h = Math.min(ih, Math.round(w / aspect));
                    // keep photos a sensible size; zooming in doesn't add detail
                    float scale = Math.min(1f, Math.max(pcrop, 0.5f));
                    photo.accept(sample(src, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), pcrop));
                }
            } finally {
                busy = false;
            }
        });
        if (!started) {
            busy = false;
            if (photo != null) photoRequest = photo; // try again next frame
        }
    }

    /** something to read pixels from (a vanilla screenshot or a fast grab) */
    public interface Src {
        int w();
        int h();
        int argb(int x, int y);
        static Src of(NativeImage img) {
            return new Src() {
                public int w() { return img.getWidth(); }
                public int h() { return img.getHeight(); }
                public int argb(int x, int y) { return img.getPixel(x, y); }
            };
        }
        static Src of(FastGrab.Pic p) {
            return new Src() {
                public int w() { return p.w(); }
                public int h() { return p.h(); }
                public int argb(int x, int y) { return p.argb(x, y); }
            };
        }
    }

    /** portrait (9:16) centre crop of the screen, box-filtered down to w x h */
    public static Images.Pixels sample(NativeImage img, int w, int h) { return sample(Src.of(img), w, h, 1f); }

    static Images.Pixels sample(Src img, int w, int h, float crop) {
        int iw = img.w(), ih = img.h();
        float aspect = (float) w / h;
        int cw = Math.min(iw, Math.round(ih * aspect));
        int ch = Math.min(ih, Math.round(cw / aspect));
        cw = Math.max(1, Math.round(cw * crop));
        ch = Math.max(1, Math.round(ch * crop));
        int x0 = (iw - cw) / 2, y0 = (ih - ch) / 2;
        int[] out = new int[w * h];
        float sx = (float) cw / w, sy = (float) ch / h;
        // average every source pixel under each output pixel (sharp, no shimmering)
        int stepX = Math.max(1, (int) sx), stepY = Math.max(1, (int) sy);
        int maxX = x0 + cw - 1, maxY = y0 + ch - 1;
        for (int y = 0; y < h; y++) {
            int py = y0 + (int) (y * sy);
            for (int x = 0; x < w; x++) {
                int px = x0 + (int) (x * sx);
                int r = 0, gg = 0, bb = 0, n = 0;
                for (int dy = 0; dy < stepY; dy++) {
                    int yy = Math.min(maxY, py + dy);
                    for (int dx = 0; dx < stepX; dx++) {
                        int c = img.argb(Math.min(maxX, px + dx), yy);
                        r += c >> 16 & 255;
                        gg += c >> 8 & 255;
                        bb += c & 255;
                        n++;
                    }
                }
                out[y * w + x] = 0xFF000000 | (r / n) << 16 | (gg / n) << 8 | (bb / n);
            }
        }
        return new Images.Pixels(out, w, h);
    }
}
