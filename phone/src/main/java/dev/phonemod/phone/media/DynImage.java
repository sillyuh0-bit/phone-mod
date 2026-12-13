package dev.phonemod.phone.media;

import com.mojang.blaze3d.platform.NativeImage;
import dev.phonemod.phone.Ids;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.concurrent.atomic.AtomicInteger;

/** A texture whose pixels we set from code. Only touch it on the render thread. */
public final class DynImage {
    private static final AtomicInteger COUNTER = new AtomicInteger();

    public final Identifier id;
    private DynamicTexture tex;
    private int w, h;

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
        if (tex == null || width != w || height != h) {
            if (tex != null) Minecraft.getInstance().getTextureManager().release(id);
            NativeImage img = new NativeImage(width, height, false);
            tex = smooth ? new DynamicTexture(id::toString, img) {
                { sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache()
                    .getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.LINEAR); }
            } : new DynamicTexture(id::toString, img);
            Minecraft.getInstance().getTextureManager().register(id, tex);
            w = width;
            h = height;
        }
        NativeImage img = tex.getPixels();
        if (img == null) return;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) img.setPixel(x, y, argb[row + x]);
        }
        tex.upload();
    }

    public void release() {
        if (tex != null) {
            Minecraft.getInstance().getTextureManager().release(id);
            tex = null;
        }
    }
}
