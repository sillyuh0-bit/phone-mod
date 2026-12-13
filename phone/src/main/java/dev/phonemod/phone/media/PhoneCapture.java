package dev.phonemod.phone.media;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.ui.G;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.nio.file.Path;

/**
 * Screenshots and screen recordings of the phone's own screen (not the game), like an iPhone's:
 * a white flash and a thumbnail for a screenshot, a red time pill while recording. Both go to Photos.
 * The picture is read back from the phone's screen texture right after it's drawn.
 */
public final class PhoneCapture {
    private static long shotDue, flashAt, thumbAt;
    private static volatile boolean busy;
    private static boolean recording;
    private static long recStart, lastRec;
    private static final int REC_FPS = 20, REC_MAX_H = 960;
    private static Path lastShot;
    /** screen sharing in a call: gets the phone's screen ~12 times a second (any thread) */
    public static volatile java.util.function.Consumer<Images.Pixels> shareSink;
    private static long lastShare;
    private static DynImage thumb;

    private PhoneCapture() {}

    public static boolean recording() { return recording; }

    public static long recordedMs() { return recording ? System.currentTimeMillis() - recStart : 0; }

    /** takes a screenshot of the phone's screen (after a moment, so a closing menu is gone) */
    public static void screenshot(long delayMs) {
        if (!Phone.get().visible()) return;
        shotDue = System.currentTimeMillis() + Math.max(0, delayMs);
    }

    public static void toggleRecording() {
        if (recording) { stopRecording(); return; }
        if (Video.recording()) {
            Phone.get().notify("Screen Recording", "Stop recording in the Camera first", null, "photos", null);
            return;
        }
        recording = true;
        recStart = System.currentTimeMillis();
        lastRec = 0;
        Video.start(false);
        Sounds.play(Sounds.BEEP, 1.4f, 0.5f);
    }

    public static void stopRecording() {
        if (!recording) return;
        recording = false;
        Sounds.play(Sounds.BEEP, 1.1f, 0.5f);
        Video.stop(path -> {
            if (path != null) Phone.get().notify("Screen Recording", "Screen recording saved to Photos", null, "photos", () -> {
                Phone.get().unlock();
                Phone.get().open("photos");
            });
            else Phone.get().notify("Screen Recording", "Couldn't save the recording", null, "photos", null);
        });
    }

    /** right after the phone's screen is drawn into its target (render thread) */
    public static void afterScreen(RenderTarget target) {
        long now = System.currentTimeMillis();
        boolean shot = shotDue > 0 && now >= shotDue;
        boolean frame = recording && now - lastRec >= 1000 / REC_FPS;
        var sink = shareSink;
        boolean share = sink != null && now - lastShare >= 80;
        if (recording && Video.recordedMs() >= Video.MAX_MS) { stopRecording(); return; }
        if ((!shot && !frame && !share) || busy) return;
        if (share) lastShare = now;
        if (shot) { shotDue = 0; flashAt = now; Sounds.play(Sounds.SHUTTER); }
        if (frame) lastRec = now;
        busy = true;
        final boolean wantShot = shot, wantFrame = frame, wantShare = share;
        try {
            Screenshot.takeScreenshot(target, image -> Images.WORKER.submit(() -> {
                try {
                    if (wantShot) {
                        Images.Pixels px = toPixels(image, 2400);
                        Path saved = Photos.save(px);
                        Images.Pixels small = toPixels(image, 240);
                        Minecraft.getInstance().execute(() -> {
                            lastShot = saved;
                            if (thumb == null) thumb = new DynImage("phone_shot_thumb", true);
                            thumb.set(small.argb(), small.w(), small.h());
                            thumbAt = System.currentTimeMillis();
                        });
                    }
                    if (wantFrame && recording) Video.frame(toPixels(image, REC_MAX_H));
                    if (wantShare && sink != null) sink.accept(toPixels(image, 720));
                } catch (Throwable t) {
                    System.err.println("[phone] screen capture failed: " + t);
                } finally {
                    image.close();
                    busy = false;
                }
            }));
        } catch (Throwable t) {
            busy = false;
        }
    }

    /** the picture, scaled down (averaging) so its taller side is at most max */
    private static Images.Pixels toPixels(NativeImage img, int max) {
        int iw = img.getWidth(), ih = img.getHeight();
        int step = Math.max(1, (int) Math.ceil(Math.max(iw, ih) / (double) max));
        int w = iw / step, h = ih / step;
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = 0, g = 0, b = 0, n = 0;
                for (int dy = 0; dy < step; dy++) for (int dx = 0; dx < step; dx++) {
                    int c = img.getPixel(x * step + dx, y * step + dy);
                    r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255; n++;
                }
                out[y * w + x] = 0xFF000000 | (r / n) << 16 | (g / n) << 8 | (b / n);
            }
        }
        return new Images.Pixels(out, w, h);
    }

    // ---------- on the phone's screen ----------

    /** the flash, and the screenshot's little thumbnail in the corner (drawn over everything) */
    public static void overlay(G g) {
        long now = System.currentTimeMillis();
        long f = now - flashAt;
        if (flashAt > 0 && f < 260) g.fill(0, 0, G.W, G.H, ((int) (230 * (1 - f / 260f)) << 24) | 0xFFFFFF);
        long t = now - thumbAt;
        if (thumb != null && thumb.ready() && thumbAt > 0 && t < 3500) {
            // shrinks into the corner, waits, then slides away
            float in = Math.min(1f, t / 300f);
            float e = 1 - (1 - in) * (1 - in) * (1 - in);
            float out = t > 3100 ? (t - 3100) / 400f : 0;
            int tw = 46, th = Math.round(tw * thumb.height() / (float) Math.max(1, thumb.width()));
            if (th > 90) { th = 90; tw = Math.round(th * thumb.width() / (float) Math.max(1, thumb.height())); }
            float x = 10 - out * 70, y = G.H - 24 - th;
            float bigW = G.W, bigH = G.H;
            float cw = bigW + (tw - bigW) * e, ch = bigH + (th - bigH) * e;
            float cx = x * e, cy = y * e;
            g.round(Math.round(cx) - 1, Math.round(cy) - 1, Math.round(cw) + 2, Math.round(ch) + 2, 4, 0xFFFFFFFF);
            g.image(thumb.id, cx, cy, cw, ch, thumb.width(), thumb.height());
        }
    }

    /** tapping the thumbnail opens the screenshot in Photos; true if it was hit */
    public static boolean tapThumb(double x, double y) {
        long t = System.currentTimeMillis() - thumbAt;
        if (thumb == null || thumbAt == 0 || t > 3100 || t < 300) return false;
        int tw = 46, th = Math.round(tw * thumb.height() / (float) Math.max(1, thumb.width()));
        if (th > 90) { th = 90; tw = Math.round(th * thumb.width() / (float) Math.max(1, thumb.height())); }
        if (!G.in(x, y, 10, G.H - 24 - th, tw, th)) return false;
        thumbAt = 0;
        Phone.get().unlock();
        Phone.get().open("photos");
        dev.phonemod.phone.apps.PhotosApp ph = (dev.phonemod.phone.apps.PhotosApp) Phone.get().app("photos");
        if (ph != null) ph.openFirst();
        return true;
    }

    /** the status bar's red pill while recording (iOS) */
    public static void recordingPill(G g) {
        if (!recording) return;
        g.round(7, 7, 34, 13, 7, 0xFFFF3B30);
    }

    /** test hook */
    public static Path lastShot() { return lastShot; }
}
