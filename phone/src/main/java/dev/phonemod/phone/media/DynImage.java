package dev.phonemod.phone.media;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.phonemod.phone.Ids;
import net.minecraft.resources.Identifier;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;

/** A texture whose pixels we set from code. Only touch it on the render thread. */
public final class DynImage {
    private static final AtomicInteger COUNTER = new AtomicInteger();

    public final Identifier id;
    private final TexHandle handle = new TexHandle();
    private GpuTexture tex;
    private GpuTextureView view;
    private ByteBuffer buf;
    private int w, h;
    private boolean registered;

    private final boolean smooth;

    public DynImage(String name) { this(name, false); }

    /** @param smooth filter the image smoothly when it's drawn bigger or smaller (photos, video) */
    public DynImage(String name, boolean smooth) {
        this.smooth = smooth;
        this.id = Ids.of("dyn/" + name.toLowerCase().replaceAll("[^a-z0-9_./-]", "_") + "_" + COUNTER.incrementAndGet());
    }

    public int width() { return w; }
    public int height() { return h; }
    public boolean ready() { return tex != null; }

    /** argb pixels, row by row */
    public void set(int[] argb, int width, int height) {
        var device = RenderSystem.getDevice();
        if (tex == null || width != w || height != h) {
            closeGpu();
            tex = device.createTexture(id::toString, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            view = device.createTextureView(tex);
            handle.view = view;
            handle.sampler = RenderSystem.getSamplerCache().getClampToEdge(smooth ? FilterMode.LINEAR : FilterMode.NEAREST);
            buf = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
            w = width;
            h = height;
            if (!registered) { handle.register(id); registered = true; }
        }
        // RGBA bytes: as a little-endian int that's ABGR
        var ints = buf.clear().asIntBuffer();
        int n = width * height;
        for (int i = 0; i < n; i++) {
            int c = argb[i];
            ints.put((c & 0xFF00FF00) | (c >> 16 & 0xFF) | (c & 0xFF) << 16);
        }
        buf.position(0).limit(n * 4);
        device.createCommandEncoder().writeToTexture(tex, buf, 0, 0, 0, 0, width, height);
    }

    private void closeGpu() {
        try { if (view != null) view.close(); } catch (Throwable ignored) {}
        try { if (tex != null) tex.close(); } catch (Throwable ignored) {}
        view = null;
        tex = null;
    }

    public void release() {
        if (registered) { TexHandle.release(id); registered = false; }
        handle.view = null;
        closeGpu();
    }
}
