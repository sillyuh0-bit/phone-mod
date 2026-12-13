package dev.phonemod.phone.media;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Videos from the Camera app: frames as small JPEGs plus the microphone, saved in the camera roll as
 * one ".pvid" file (a zip: info.json, f00000.jpg..., audio.ulaw), and played back in Photos.
 */
public final class Video {
    public static final int FPS = 24, MAX_MS = VoiceNotes.MAX_MS, SIZE = 960;
    private static final Gson GSON = new Gson();
    private static final ExecutorService ENCODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "phone-video");
        t.setDaemon(true);
        return t;
    });

    private Video() {}

    public static boolean isVideo(Path p) { return p.getFileName().toString().toLowerCase().endsWith(".pvid"); }

    // ---------------------------------------------------------------- recording

    private static volatile boolean recording;
    private static long startedAt, lastFrame;
    private static final List<byte[]> frames = new ArrayList<>();
    private static final List<Long> times = new ArrayList<>();
    private static int width, height;

    public static boolean recording() { return recording; }

    public static long recordedMs() { return recording ? System.currentTimeMillis() - startedAt : 0; }

    private static boolean withSound;

    public static void start() { start(true); }

    /** @param sound record the microphone too (screen recordings don't) */
    public static void start(boolean sound) {
        synchronized (frames) { frames.clear(); times.clear(); }
        startedAt = System.currentTimeMillis();
        lastFrame = 0;
        recording = true;
        withSound = sound;
        if (sound) VoiceNotes.start(); // the sound (a video without it if there's no microphone)
    }

    /** a camera frame while recording (any thread) */
    public static void frame(Images.Pixels px) {
        if (!recording) return;
        long now = System.currentTimeMillis();
        if (now - lastFrame < 1000 / FPS - 4) return;
        lastFrame = now;
        long t = now - startedAt;
        ENCODER.submit(() -> {
            try {
                var img = Images.fit(Images.fromPixels(px.argb(), px.w(), px.h()), SIZE);
                byte[] jpg = Images.jpeg(img, 0.85f);
                synchronized (frames) {
                    frames.add(jpg);
                    times.add(t);
                    width = img.getWidth();
                    height = img.getHeight();
                }
            } catch (Exception ignored) {}
        });
    }

    /** stops and saves to the camera roll; calls back (on the game thread) with the file, or null */
    public static void stop(java.util.function.Consumer<Path> done) {
        if (!recording) return;
        recording = false;
        long dur = System.currentTimeMillis() - startedAt;
        byte[] audio = withSound ? VoiceNotes.stop() : null;
        ENCODER.submit(() -> {
            Path out = null;
            try {
                List<byte[]> fs;
                List<Long> ts;
                synchronized (frames) { fs = new ArrayList<>(frames); ts = new ArrayList<>(times); }
                if (fs.isEmpty()) throw new IllegalStateException("no frames");
                String base = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
                out = Photos.dir().resolve(base + ".pvid");
                JsonObject info = new JsonObject();
                info.addProperty("w", width);
                info.addProperty("h", height);
                info.addProperty("ms", dur);
                info.addProperty("audio", audio != null);
                info.add("t", GSON.toJsonTree(ts));
                try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(out))) {
                    z.setLevel(0); // JPEGs don't squeeze further
                    put(z, "info.json", GSON.toJson(info).getBytes());
                    for (int i = 0; i < fs.size(); i++) put(z, String.format("f%05d.jpg", i), fs.get(i));
                    if (audio != null) put(z, "audio.ulaw", audio);
                }
                Photos.refresh();
            } catch (Exception e) {
                System.err.println("[phone] video not saved: " + e);
                out = null;
            }
            final Path res = out;
            Minecraft.getInstance().execute(() -> done.accept(res));
        });
    }

    // ---------------------------------------------------------------- editing and sending

    /** a whole video read into memory */
    public record Clip(List<byte[]> frames, long[] t, long ms, byte[] audio) {}

    public static Clip read(Path p) throws java.io.IOException {
        List<byte[]> list = new ArrayList<>();
        JsonObject info = null;
        byte[] audio = null;
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(p))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                byte[] bb = z.readAllBytes();
                if (e.getName().equals("info.json")) info = GSON.fromJson(new String(bb), JsonObject.class);
                else if (e.getName().equals("audio.ulaw")) audio = bb;
                else if (e.getName().startsWith("f")) list.add(bb);
            }
        }
        if (info == null || list.isEmpty()) throw new java.io.IOException("broken video");
        long[] t = new long[list.size()];
        var arr = info.getAsJsonArray("t");
        for (int i = 0; i < t.length; i++) t[i] = arr != null && i < arr.size() ? arr.get(i).getAsLong() : i * 1000L / 15;
        return new Clip(list, t, info.get("ms").getAsLong(), audio);
    }

    /** writes a clip; w/h are read from its first frame */
    public static byte[] write(Clip c) throws java.io.IOException {
        var first = Images.decode(c.frames().get(0));
        JsonObject info = new JsonObject();
        info.addProperty("w", first.getWidth());
        info.addProperty("h", first.getHeight());
        info.addProperty("ms", c.ms());
        info.addProperty("audio", c.audio() != null);
        info.add("t", GSON.toJsonTree(c.t()));
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            z.setLevel(0);
            put(z, "info.json", GSON.toJson(info).getBytes());
            for (int i = 0; i < c.frames().size(); i++) put(z, String.format("f%05d.jpg", i), c.frames().get(i));
            if (c.audio() != null) put(z, "audio.ulaw", c.audio());
        }
        return bo.toByteArray();
    }

    /** the part of a video from a to b (ms), saved as a new video in the camera roll */
    public static Path trim(Path p, long a, long b) throws java.io.IOException {
        Clip c = read(p);
        a = Math.max(0, Math.min(a, c.ms()));
        b = Math.max(a + 100, Math.min(b, c.ms()));
        List<byte[]> fs = new ArrayList<>();
        List<Long> ts = new ArrayList<>();
        for (int i = 0; i < c.frames().size(); i++) {
            long t = c.t()[i];
            boolean last = i + 1 >= c.t().length || c.t()[i + 1] > a; // the frame showing at a
            if (t >= b) break;
            if (t < a && !last) continue;
            fs.add(c.frames().get(i));
            ts.add(Math.max(0, t - a));
        }
        if (fs.isEmpty()) throw new java.io.IOException("nothing left");
        byte[] audio = null;
        if (c.audio() != null) {
            int from = (int) Math.min(c.audio().length, a * VoiceNotes.RATE / 1000), to = (int) Math.min(c.audio().length, b * VoiceNotes.RATE / 1000);
            if (to - from > VoiceNotes.RATE / 4) audio = java.util.Arrays.copyOfRange(c.audio(), from, to);
        }
        long[] t = new long[ts.size()];
        for (int i = 0; i < t.length; i++) t[i] = ts.get(i);
        byte[] out = write(new Clip(fs, t, b - a, audio));
        String base = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + "_trim";
        Path dest = Photos.dir().resolve(base + ".pvid");
        Files.write(dest, out);
        Photos.refresh();
        return dest;
    }

    // picture size, quality and frame rate to try, best first, until a video fits
    private static final float[][] SEND_STEPS = {
        {960, 0.82f, 24}, {720, 0.78f, 24}, {640, 0.74f, 24}, {540, 0.72f, 24}, {480, 0.68f, 20},
        {432, 0.64f, 20}, {384, 0.6f, 16}, {320, 0.56f, 14}, {270, 0.5f, 12}};

    /**
     * The video as it will be sent: the camera roll keeps full quality, but a send has to fit the
     * relay's size limit, so a long video is made smaller (and a short one goes as it is).
     */
    public static byte[] forSending(Path p, long maxBytes) throws java.io.IOException {
        long size = Files.size(p);
        if (size <= maxBytes) return Files.readAllBytes(p);
        Clip c = read(p);
        long audio = c.audio() == null ? 0 : c.audio().length;
        for (float[] step : SEND_STEPS) {
            int px = (int) step[0];
            float q = step[1];
            long gap = (long) (1000 / step[2]) - 4;
            // the frames this frame rate keeps
            List<Integer> keep = new ArrayList<>();
            long lastT = -1_000_000L;
            for (int i = 0; i < c.t().length; i++) if (c.t()[i] - lastT >= gap) { keep.add(i); lastT = c.t()[i]; }
            // guess from a few frames before doing them all
            int probe = Math.min(keep.size(), 6);
            long sum = 0;
            for (int k = 0; k < probe; k++) sum += shrink(c.frames().get(keep.get(k * keep.size() / probe)), px, q).length;
            long guess = sum / Math.max(1, probe) * keep.size() + audio + 4096L + keep.size() * 64L;
            if (guess > maxBytes * 0.97 && step != SEND_STEPS[SEND_STEPS.length - 1]) continue;
            List<byte[]> fs = new ArrayList<>();
            long[] t = new long[keep.size()];
            for (int k = 0; k < keep.size(); k++) {
                fs.add(shrink(c.frames().get(keep.get(k)), px, q));
                t[k] = c.t()[keep.get(k)];
            }
            byte[] out = write(new Clip(fs, t, c.ms(), c.audio()));
            if (out.length <= maxBytes || step == SEND_STEPS[SEND_STEPS.length - 1]) return out;
        }
        return Files.readAllBytes(p);
    }

    private static byte[] shrink(byte[] jpg, int px, float q) throws java.io.IOException {
        return Images.jpeg(Images.fit(Images.decode(jpg), px), q);
    }

    private static void put(ZipOutputStream z, String name, byte[] b) throws java.io.IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(b);
        z.closeEntry();
    }

    /** the first frame (for the camera roll's thumbnail) */
    public static byte[] poster(Path p) throws java.io.IOException {
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(p))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) if (e.getName().startsWith("f")) return z.readAllBytes();
        }
        throw new java.io.IOException("no frames");
    }

    /** the length, read now (call off the game thread) */
    public static long readDuration(Path p) {
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(p))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) if (e.getName().equals("info.json"))
                return GSON.fromJson(new String(z.readAllBytes()), JsonObject.class).get("ms").getAsLong();
        } catch (Exception ignored) {}
        return 0;
    }

    /** the length, read from a video's info (0 if unreadable) */
    public static long durationMs(Path p) {
        Long c = DURATIONS.get(p.toString());
        if (c != null) return c;
        DURATIONS.put(p.toString(), 0L);
        Images.WORKER.submit(() -> {
            try (ZipInputStream z = new ZipInputStream(Files.newInputStream(p))) {
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) if (e.getName().equals("info.json")) {
                    JsonObject o = GSON.fromJson(new String(z.readAllBytes()), JsonObject.class);
                    DURATIONS.put(p.toString(), o.get("ms").getAsLong());
                    return;
                }
            } catch (Exception ignored) {}
        });
        return 0;
    }

    private static final java.util.Map<String, Long> DURATIONS = new java.util.concurrent.ConcurrentHashMap<>();

    // ---------------------------------------------------------------- playing

    /**
     * One video being watched. Between two recorded frames it fades from one to the next, so the
     * motion looks smoother than the frames alone.
     */
    public static final class Player {
        public final Path path;
        private final String id;
        private final boolean sound;
        private volatile List<byte[]> fs;
        private volatile long[] ts;
        private volatile long ms;
        private Path audioFile;
        private boolean hasAudio, muted;
        private boolean playing;
        private long playStart, pos;
        public volatile boolean ready, failed;
        // two decoded frames: the one showing and the one after it
        private final DynImage a, b;
        private int aIdx = -1, bIdx = -1;
        private volatile boolean decA, decB;
        private float blend;
        public boolean loop;

        public Player(Path path) { this(path, true); }

        public Player(Path path, boolean sound) {
            this.path = path;
            this.sound = sound;
            this.muted = !sound;
            this.id = "vid:" + path.getFileName();
            String h = Integer.toHexString(System.identityHashCode(this));
            this.a = new DynImage("video_a_" + h, true);
            this.b = new DynImage("video_b_" + h, true);
            Images.WORKER.submit(this::load);
        }

        private void load() {
            if (closed) return;
            try (ZipInputStream z = new ZipInputStream(Files.newInputStream(path))) {
                List<byte[]> list = new ArrayList<>();
                JsonObject info = null;
                byte[] audio = null;
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) {
                    byte[] bb = z.readAllBytes();
                    if (e.getName().equals("info.json")) info = GSON.fromJson(new String(bb), JsonObject.class);
                    else if (e.getName().equals("audio.ulaw")) audio = bb;
                    else if (e.getName().startsWith("f")) list.add(bb);
                }
                if (info == null || list.isEmpty()) throw new IllegalStateException("broken video");
                long[] t = new long[list.size()];
                var arr = info.getAsJsonArray("t");
                for (int i = 0; i < t.length; i++) t[i] = arr != null && i < arr.size() ? arr.get(i).getAsLong() : i * 1000L / 15;
                if (audio != null) {
                    audioFile = Photos.mediaDir().resolve("video_audio_" + Integer.toHexString(path.toString().hashCode()) + ".ulaw");
                    Files.write(audioFile, audio);
                    hasAudio = true;
                }
                ms = info.get("ms").getAsLong();
                ts = t;
                fs = list;
                ready = true;
                Minecraft.getInstance().execute(() -> { if (!closed) { update(); play(); } });
            } catch (Exception ex) {
                failed = true;
                System.err.println("[phone] can't play video: " + ex);
            }
        }

        public long durationMs() { return ms; }

        public boolean playing() { return playing; }

        public boolean muted() { return muted; }

        public boolean hasSound() { return hasAudio; }

        public void setMuted(boolean m) {
            if (muted == m) return;
            muted = m;
            if (!hasAudio || !playing) return;
            if (m) VoiceNotes.stopPlaying(); else VoiceNotes.playFrom(id, audioFile, position());
        }

        public long position() {
            long p = playing ? System.currentTimeMillis() - playStart : pos;
            return Math.max(0, Math.min(ms, p));
        }

        public void play() {
            if (!ready || playing) return;
            if (pos >= ms - 50) pos = 0;
            playing = true;
            playStart = System.currentTimeMillis() - pos;
            if (hasAudio && !muted) VoiceNotes.playFrom(id, audioFile, pos);
        }

        public void pause() {
            if (!playing) return;
            pos = position();
            playing = false;
            if (hasAudio && !muted) VoiceNotes.stopPlaying();
        }

        public void toggle() { if (playing) pause(); else play(); }

        public void seek(float f) {
            boolean was = playing;
            pause();
            pos = (long) (Math.max(0, Math.min(1, f)) * ms);
            update();
            if (was) play();
        }

        private volatile boolean closed;

        public void close() {
            closed = true;
            pause();
            a.release();
            b.release();
        }

        /** call every frame: picks the frames to show, loops or stops at the end */
        public void update() {
            if (!ready) return;
            long p = position();
            if (playing && p >= ms) {
                if (loop) { pause(); pos = 0; play(); p = 0; }
                else { pause(); pos = ms; p = ms; }
            }
            long[] t = ts;
            int i = 0;
            while (i + 1 < t.length && t[i + 1] <= p) i++;
            int j = Math.min(t.length - 1, i + 1);
            blend = j == i ? 0 : Math.max(0, Math.min(1, (p - t[i]) / (float) Math.max(1, t[j] - t[i])));
            // the slots hold frames i and j (swap when moving on)
            if (bIdx == i && aIdx != i && !decA && !decB) { swap(); }
            if (aIdx != i && !decA) decode(true, i);
            if (bIdx != j && !decB) decode(false, j);
        }

        private void swap() {
            // b becomes the current frame: decode the old one into a's place next
            int ti = aIdx; aIdx = bIdx; bIdx = ti;
            swapped = !swapped;
        }

        private boolean swapped;

        private DynImage slotA() { return swapped ? b : a; }

        private DynImage slotB() { return swapped ? a : b; }

        private void decode(boolean first, int idx) {
            if (first) { aIdx = idx; decA = true; } else { bIdx = idx; decB = true; }
            DynImage target = first ? slotA() : slotB();
            byte[] bytes = fs.get(idx);
            Images.WORKER.submit(() -> {
                try {
                    Images.Pixels px = Images.pixels(Images.decode(bytes));
                    Minecraft.getInstance().execute(() -> {
                        if (closed) return; // closed while this frame was decoding: don't bring its texture back
                        target.set(px.argb(), px.w(), px.h());
                        if (first) decA = false; else decB = false;
                    });
                } catch (Exception e) { if (first) decA = false; else decB = false; }
            });
        }

        /** the current picture (null until the first frame is ready) */
        public DynImage image() { DynImage d = slotA(); return d.ready() ? d : null; }

        /** draws the video into a box (fitting it inside, or filling it when cover) with the in-between fade */
        public void draw(dev.phonemod.phone.ui.G g, float x, float y, float w, float h, boolean cover) {
            DynImage cur = slotA(), nxt = slotB();
            if (!cur.ready()) return;
            float[] r = box(cur, x, y, w, h, cover);
            if (cover) g.clip(Math.round(x), Math.round(y), Math.round(w), Math.round(h));
            g.image(cur.id, r[0], r[1], r[2], r[3], cur.width(), cur.height());
            if (blend > 0.02f && nxt.ready() && !decB && bIdx != aIdx) {
                int al = Math.round(blend * 255);
                g.image(nxt.id, r[0], r[1], r[2], r[3], nxt.width(), nxt.height(), (al << 24) | 0xFFFFFF);
            }
            if (cover) g.unclip();
        }

        private static float[] box(DynImage img, float x, float y, float w, float h, boolean cover) {
            float s = cover ? Math.max(w / img.width(), h / img.height()) : Math.min(w / img.width(), h / img.height());
            float iw = img.width() * s, ih = img.height() * s;
            return new float[]{x + (w - iw) / 2, y + (h - ih) / 2, iw, ih};
        }
    }

    @SuppressWarnings("unused")
    private static void copy(InputStream in, OutputStream out) throws java.io.IOException { in.transferTo(out); }

    @SuppressWarnings("unused")
    private static byte[] read(InputStream in) throws java.io.IOException { ByteArrayOutputStream b = new ByteArrayOutputStream(); in.transferTo(b); return b.toByteArray(); }
}
