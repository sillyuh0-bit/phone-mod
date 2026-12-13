package dev.phonemod.phone.media;

import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.resources.Identifier;

/**
 * A texture the phone fills itself (26.4's texture manager only loads textures through providers):
 * registered once under an id, then whatever view it points at is what gets drawn for that id.
 */
public final class TexHandle implements TextureHandle {
    public volatile GpuTextureView view;
    public volatile GpuSampler sampler;

    @Override public GpuTextureView textureView() { return view; }

    @Override public GpuSampler sampler() { return sampler; }

    /** makes `id` draw this (render thread) */
    public void register(Identifier id) {
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(this, (i, p) -> {}));
    }

    public static void release(Identifier id) {
        try { Minecraft.getInstance().getTextureManager().release(id); } catch (Throwable ignored) {}
    }
}
