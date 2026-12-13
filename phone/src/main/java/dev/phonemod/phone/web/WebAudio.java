package dev.phonemod.phone.web;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Plays the browser's sound ourselves, the same way the phone plays calls, instead of letting
 * Chromium open the speakers on its own (that made sound cut in and out on some PCs).
 * Packets come in as float samples, one array per channel.
 */
final class WebAudio {
    private final BlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(64);
    private volatile boolean running;
    private volatile int rate = 48000;
    private Thread thread;
    /** 0..1, applied to every sample */
    static volatile float volume = 1f;

    void start(int sampleRate) {
        stop();
        rate = sampleRate > 0 ? sampleRate : 48000;
        queue.clear();
        running = true;
        thread = new Thread(this::run, "phone-video-sound");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        running = false;
        Thread t = thread;
        thread = null;
        if (t != null) t.interrupt();
        queue.clear();
    }

    /** one packet: samples[channel][frame]; turned into 16-bit stereo */
    void packet(float[][] samples, int frames) {
        if (!running || samples.length == 0) return;
        float v = volume;
        byte[] out = new byte[frames * 4];
        float[] l = samples[0], r = samples.length > 1 ? samples[1] : samples[0];
        for (int i = 0; i < frames; i++) {
            int a = clip(l[i] * v), b = clip(r[i] * v);
            out[i * 4] = (byte) a;
            out[i * 4 + 1] = (byte) (a >> 8);
            out[i * 4 + 2] = (byte) b;
            out[i * 4 + 3] = (byte) (b >> 8);
        }
        // fell far behind (game hitched): drop the oldest instead of drifting late
        if (!queue.offer(out)) { queue.poll(); queue.offer(out); }
    }

    private static int clip(float f) {
        int s = Math.round(f * 32767f);
        return Math.max(-32768, Math.min(32767, s));
    }

    private void run() {
        SourceDataLine line = null;
        try {
            AudioFormat fmt = new AudioFormat(rate, 16, 2, true, false);
            line = AudioSystem.getSourceDataLine(fmt);
            // about 120 ms of room: smooth, but still in step with the picture
            line.open(fmt, (rate / 1000) * 4 * 120);
            line.start();
            while (running) {
                byte[] b = queue.poll(200, TimeUnit.MILLISECONDS);
                if (b != null) line.write(b, 0, b.length);
            }
        } catch (InterruptedException ignored) {
        } catch (Throwable t) {
            System.err.println("[phone] video sound failed: " + t);
        } finally {
            if (line != null) {
                try { line.stop(); line.close(); } catch (Throwable ignored) {}
            }
        }
    }
}
