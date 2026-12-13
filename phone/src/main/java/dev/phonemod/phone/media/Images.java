package dev.phonemod.phone.media;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Image decode/encode helpers and a small cache of textures loaded from files. */
public final class Images {
    public static final ExecutorService WORKER = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "phone-images");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private Images() {}

    public record Pixels(int[] argb, int w, int h) {}

    public static BufferedImage decode(byte[] bytes) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
        if (img == null) throw new IOException("not an image");
        return img;
    }

    public static Pixels pixels(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        return new Pixels(px, w, h);
    }

    public static BufferedImage fromPixels(int[] argb, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, argb, 0, w);
        return img;
    }

    /** scales so the longest side is at most max (never upscales) */
    public static BufferedImage fit(BufferedImage src, int max) {
        int w = src.getWidth(), h = src.getHeight();
        float s = Math.min(1f, (float) max / Math.max(w, h));
        if (s >= 1f && src.getType() == BufferedImage.TYPE_INT_RGB) return src;
        int nw = Math.max(1, Math.round(w * s)), nh = Math.max(1, Math.round(h * s));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    public static byte[] jpeg(BufferedImage img, float quality) throws IOException {
        if (img.getType() != BufferedImage.TYPE_INT_RGB) img = fit(img, Integer.MAX_VALUE);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(bos)) {
            writer.setOutput(ios);
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(quality);
            writer.write(null, new IIOImage(img, null, null), p);
        } finally {
            writer.dispose();
        }
        return bos.toByteArray();
    }

    // ---------- texture cache for files on disk ----------

    private static final class Entry {
        final DynImage tex;
        volatile boolean loading = true;
        volatile boolean failed;
        Entry(DynImage t) { tex = t; }
    }

    private static final int CACHE_SIZE = 48;
    private static final Map<String, Entry> CACHE = new LinkedHashMap<String, Images.Entry>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Images.Entry> e) {
            if (size() > CACHE_SIZE) { e.getValue().tex.release(); return true; }
            return false;
        }
    };

    /** @return the texture for an image file once it has loaded, or null while loading */
    public static DynImage file(Path path, int maxSize) {
        String key = path.toString() + "@" + maxSize;
        Entry e = CACHE.get(key);
        if (e == null) {
            Entry ne = new Entry(new DynImage(path.getFileName().toString(), true));
            CACHE.put(key, ne);
            WORKER.submit(() -> {
                try {
                    byte[] bytes = Video.isVideo(path) ? Video.poster(path) : Files.readAllBytes(path);
                    Pixels p = pixels(fit(decode(bytes), maxSize));
                    Minecraft.getInstance().execute(() -> { ne.tex.set(p.argb(), p.w(), p.h()); ne.loading = false; });
                } catch (Exception ex) {
                    ne.failed = true;
                    ne.loading = false;
                }
            });
            return null;
        }
        return e.loading || e.failed ? null : e.tex;
    }

    public static void forget(Path path) {
        CACHE.entrySet().removeIf(en -> {
            if (en.getKey().startsWith(path.toString() + "@")) { en.getValue().tex.release(); return true; }
            return false;
        });
    }

    /** convenience: texture id or null */
    public static Identifier fileId(Path path, int maxSize) {
        DynImage d = file(path, maxSize);
        return d == null ? null : d.id;
    }
}
