package dev.phonemod.phone.media;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Voice messages: recorded from your microphone, kept as 16 kHz mu-law (16 KB a second), up to
 * 45 seconds, and played back through your speakers. Only you and the person you send it to hear it.
 */
public final class VoiceNotes {
    public static final int RATE = 16000, MAX_MS = 60_000;
    private static final AudioFormat HW = new AudioFormat(48000, 16, 1, true, false);

    private VoiceNotes() {}

    // ---------- recording ----------

    private static volatile boolean recording;
    private static volatile long recStart;
    private static ByteArrayOutputStream recBuf;
    /** loudness of each ~50 ms of the recording so far (0..1), for the live waveform */
    public static final List<Float> LEVELS = java.util.Collections.synchronizedList(new ArrayList<>());
    private static volatile String error;
    private static Thread recThread;

    public static boolean recording() { return recording; }

    /** test only: show the recording bar without a microphone */
    public static void fakeRecording(boolean on) { recording = on; recStart = System.currentTimeMillis() - 2300; }

    public static long recordedMs() { return recording ? System.currentTimeMillis() - recStart : 0; }

    public static String error() { return error; }

    public static void start() {
        if (recording) return;
        error = null;
        LEVELS.clear();
        recBuf = new ByteArrayOutputStream();
        recStart = System.currentTimeMillis();
        recording = true;
        recThread = new Thread(() -> {
            TargetDataLine line = null;
            try {
                line = AudioSystem.getTargetDataLine(HW);
                line.open(HW, 48000 * 2 / 10);
                line.start();
                byte[] buf = new byte[48000 * 2 / 20]; // 50 ms
                while (recording) {
                    int n = line.read(buf, 0, buf.length);
                    if (n <= 0) continue;
                    int samples = n / 2 / 3;
                    double sum = 0;
                    for (int i = 0; i < samples; i++) {
                        int a = s16(buf, (i * 3) * 2), b = s16(buf, (i * 3 + 1) * 2), c = s16(buf, (i * 3 + 2) * 2);
                        int v = (a + b + c) / 3;
                        sum += (double) v * v;
                        recBuf.write(ulaw(v));
                    }
                    LEVELS.add((float) Math.min(1, Math.sqrt(sum / Math.max(1, samples)) / 6000.0));
                    if (System.currentTimeMillis() - recStart > MAX_MS) recording = false;
                }
            } catch (Exception e) {
                error = "No microphone";
                recording = false;
            } finally {
                if (line != null) { line.stop(); line.close(); }
            }
        }, "phone-voice-record");
        recThread.setDaemon(true);
        recThread.start();
    }

    /** stop and return the recording (mu-law bytes), or null if nothing usable */
    public static byte[] stop() {
        if (!recording && recBuf == null) return null;
        recording = false;
        try { if (recThread != null) recThread.join(300); } catch (InterruptedException ignored) {}
        byte[] out = recBuf == null ? null : recBuf.toByteArray();
        recBuf = null;
        return out == null || out.length < RATE / 4 ? null : out; // under a quarter second: drop it
    }

    public static void cancel() {
        recording = false;
        recBuf = null;
    }

    public static int durationMs(byte[] ulaw) { return (int) (ulaw.length * 1000L / RATE); }

    // ---------- playing ----------

    private static volatile String playingId;
    private static volatile long playStart;
    private static volatile int playMs;
    private static volatile boolean stopPlay;

    public static boolean playing(String id) { return id != null && id.equals(playingId); }

    /** 0..1 progress of the note that's playing */
    public static float progress(String id) {
        if (!playing(id) || playMs <= 0) return 0;
        return Math.min(1f, (System.currentTimeMillis() - playStart) / (float) playMs);
    }

    public static void toggle(String id, Path file) {
        if (playing(id)) { stopPlay = true; return; }
        playFrom(id, file, 0);
    }

    /** plays a recording from a point in it (videos); stop it with {@link #stopPlaying} */
    public static void playFrom(String id, Path file, long fromMs) {
        stopPlay = true;
        new Thread(() -> {
            try { Thread.sleep(30); } catch (InterruptedException ignored) {}
            play(id, file, fromMs);
        }, "phone-voice-play").start();
    }

    public static void stopPlaying() { stopPlay = true; }

    private static void play(String id, Path file, long fromMs) {
        SourceDataLine line = null;
        try {
            byte[] data = Files.readAllBytes(file);
            int skip = (int) Math.min(data.length, Math.max(0, fromMs) * RATE / 1000);
            if (skip > 0) data = java.util.Arrays.copyOfRange(data, skip, data.length);
            stopPlay = false;
            playingId = id;
            playMs = durationMs(data);
            line = AudioSystem.getSourceDataLine(HW);
            line.open(HW, 48000 * 2 / 5);
            line.start();
            playStart = System.currentTimeMillis();
            float vol = dev.phonemod.phone.data.Settings.get().callVolume;
            int prev = 0;
            byte[] out = new byte[960 * 6];
            int o = 0;
            for (byte b : data) {
                if (stopPlay) break;
                int s = Math.max(-32768, Math.min(32767, Math.round(unulaw(b) * vol)));
                // 16 kHz -> 48 kHz, smoothly
                for (int k = 1; k <= 3; k++) {
                    int v = prev + (s - prev) * k / 3;
                    out[o++] = (byte) v;
                    out[o++] = (byte) (v >> 8);
                }
                prev = s;
                if (o == out.length) { line.write(out, 0, o); o = 0; }
            }
            if (o > 0 && !stopPlay) line.write(out, 0, o);
            if (!stopPlay) line.drain();
        } catch (Exception e) {
            System.err.println("[phone] couldn't play voice message: " + e);
        } finally {
            if (line != null) { line.stop(); line.close(); }
            if (id.equals(playingId)) playingId = null;
        }
    }

    // ---------- waveform for the bubble ----------

    private static final Map<String, float[]> WAVES = new ConcurrentHashMap<>();

    /** n bars of loudness (0..1) for a saved note, worked out once */
    public static float[] wave(String id, Path file, int n) {
        float[] w = WAVES.get(id);
        if (w != null) return w;
        float[] out = new float[n];
        WAVES.put(id, out);
        Images.WORKER.submit(() -> {
            try {
                byte[] data = Files.readAllBytes(file);
                int per = Math.max(1, data.length / n);
                float max = 1;
                float[] tmp = new float[n];
                for (int i = 0; i < n; i++) {
                    double sum = 0;
                    int c = 0;
                    for (int j = i * per; j < Math.min(data.length, (i + 1) * per); j++) { int v = unulaw(data[j]); sum += (double) v * v; c++; }
                    tmp[i] = (float) Math.sqrt(sum / Math.max(1, c));
                    max = Math.max(max, tmp[i]);
                }
                for (int i = 0; i < n; i++) out[i] = Math.max(0.12f, tmp[i] / max);
            } catch (Exception ignored) {}
        });
        return out;
    }

    // ---------- mu-law ----------

    private static int s16(byte[] b, int i) { return (short) ((b[i] & 255) | (b[i + 1] << 8)); }

    private static byte ulaw(int pcm) {
        int sign = (pcm >> 8) & 0x80;
        if (sign != 0) pcm = -pcm;
        if (pcm > 32635) pcm = 32635;
        pcm += 0x84;
        int exp = 7;
        for (int mask = 0x4000; (pcm & mask) == 0 && exp > 0; mask >>= 1) exp--;
        int mant = (pcm >> (exp + 3)) & 0x0F;
        return (byte) ~(sign | (exp << 4) | mant);
    }

    private static int unulaw(byte b) {
        int u = ~b & 0xFF;
        int sign = u & 0x80, exp = (u >> 4) & 7, mant = u & 0x0F;
        int s = ((mant << 3) + 0x84) << exp;
        s -= 0x84;
        return sign != 0 ? -s : s;
    }
}
