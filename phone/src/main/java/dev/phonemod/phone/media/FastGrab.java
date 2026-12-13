package dev.phonemod.phone.media;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Reads a render target back from the GPU much faster than vanilla's Screenshot: one reused buffer per
 * user instead of a new one each time, and one bulk copy instead of setting millions of pixels one by one
 * on the render thread. That per-pixel copy is what made FaceTime and recordings drop the game's frame rate.
 */
public final class FastGrab {
    /** the pixels as read: ABGR ints, rows bottom to top */
    public record Pic(int[] abgr, int w, int h) {
        /** 0xAARRGGBB at (x, y) counted from the top */
        public int argb(int x, int y) {
            int c = abgr[(h - 1 - y) * w + x];
            return 0xFF000000 | (c & 0xFF) << 16 | (c & 0xFF00) | (c >> 16 & 0xFF);
        }
    }

    private static final class Slot {
        com.mojang.renderpearl.api.commands.GpuFence fence;
        int w, h;
        Consumer<Pic> sink;
        GpuBuffer buffer;
        long size;
        volatile boolean busy;
        int[] pixels;
    }

    private static final Map<String, Slot> SLOTS = new ConcurrentHashMap<>();

    private FastGrab() {}

    /**
     * Reads `target` and hands the pixels to `sink` on a worker thread. Skipped (returns false) while the
     * same user's previous read is still going. Render thread only.
     */
    public static boolean grab(String user, RenderTarget target, Consumer<Pic> sink) {
        poll();
        Slot slot = SLOTS.computeIfAbsent(user, k -> new Slot());
        if (slot.busy) return false;
        GpuTexture tex = target.getColorTexture();
        if (tex == null) return false;
        int w = target.width, h = target.height;
        long size = (long) w * h * tex.getFormat().blockSize();
        try {
            if (slot.buffer == null || slot.buffer.isClosed() || slot.size != size) {
                if (slot.buffer != null && !slot.buffer.isClosed()) slot.buffer.close();
                slot.buffer = RenderSystem.getDevice().createBuffer(() -> "phone capture " + user,
                    GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, size);
                slot.size = size;
            }
            slot.busy = true;
            GpuBuffer buf = slot.buffer;
            CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
            enc.copyTextureToBuffer(tex, buf, 0L, 0);
            // 26.4: no callback any more; a fence says when the copy is done (checked every frame in poll)
            slot.fence = enc.createFence();
            slot.w = w;
            slot.h = h;
            slot.sink = sink;
            return true;
        } catch (Throwable t) {
            slot.busy = false;
            return false;
        }
    }

    /** finishes the reads whose copies are done (render thread, every frame) */
    public static void poll() {
        for (Slot slot : SLOTS.values()) {
            var fence = slot.fence;
            if (fence == null) continue;
            boolean done;
            try { done = fence.awaitCompletion(0L); } catch (Throwable t) { done = true; }
            if (!done) continue;
            try { fence.close(); } catch (Throwable ignored) {}
            slot.fence = null;
            int w = slot.w, h = slot.h;
            Consumer<Pic> sink = slot.sink;
            int[] px = slot.pixels;
            if (px == null || px.length != w * h) px = new int[w * h];
            try (com.mojang.renderpearl.api.buffers.GpuBufferSlice.MappedView view = slot.buffer.map(true, false)) {
                view.data().asIntBuffer().get(px, 0, w * h);
            } catch (Throwable t) {
                slot.busy = false;
                continue;
            }
            slot.pixels = null; // the worker owns it until it's done
            final int[] mine = px;
            Images.WORKER.submit(() -> {
                try {
                    sink.accept(new Pic(mine, w, h));
                } catch (Throwable t) {
                    System.err.println("[phone] capture failed: " + t);
                } finally {
                    slot.pixels = mine;
                    slot.busy = false;
                }
            });
        }
    }
}
