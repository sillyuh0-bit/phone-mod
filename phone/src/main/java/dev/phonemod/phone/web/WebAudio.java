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

    /**
     * Keeps a line open and fed. If the speakers drop out (a USB device resetting, Windows switching
     * output), the write stalls or throws: then it opens the line again on whatever works now.
     */
    private void run() {
        AudioFormat fmt = new AudioFormat(rate, 16, 2, true, false);
        while (running) {
            SourceDataLine line = null;
            try {
                line = AudioSystem.getSourceDataLine(fmt);
                // about 150 ms of room: smooth, but still in step with the picture
                line.open(fmt, (rate / 1000) * 4 * 150);
                line.start();
                long stuckSince = 0;
                byte[] cur = null;
                int off = 0;
                while (running) {
                    if (cur == null) {
                        cur = queue.poll(200, TimeUnit.MILLISECONDS);
                        off = 0;
                        if (cur == null) continue;
                    }
                    int room = line.available();
                    if (room <= 0) {
                        // the device stopped taking sound: give it a moment, then start over
                        if (stuckSince == 0) stuckSince = System.currentTimeMillis();
                        else if (System.currentTimeMillis() - stuckSince > 400) { System.err.println("[phone] video sound: speakers stopped, reopening"); break; }
                        Thread.sleep(3);
                        continue;
                    }
                    stuckSince = 0;
                    int n = Math.min(room - room % 4, cur.length - off);
                    if (n <= 0) { Thread.sleep(2); continue; }
                    line.write(cur, off, n);
                    off += n;
                    if (off >= cur.length) cur = null;
                }
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                System.err.println("[phone] video sound: " + t + " (trying again)");
                try { Thread.sleep(300); } catch (InterruptedException e) { break; }
            } finally {
                if (line != null) {
                    try { line.stop(); line.close(); } catch (Throwable ignored) {}
                }
            }
            queue.clear(); // after a gap, pick up where the video is now
        }
    }
}
