package dev.phonemod.phone.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;

/** The Camera app's back camera, drawn as its own picture of the world (sharp at any zoom). */
public final class BackView {
    /** set by the Camera app while the back camera is showing */
    public static volatile boolean wanted;
    /** the lens' vertical field of view */
    public static volatile float fov = 70f;
    private static TextureTarget target;

    private BackView() {}

    public static boolean active() { return wanted && SelfieCam.usable() && Minecraft.getInstance().level != null; }

    public static boolean ready() { return target != null; }

    public static RenderTarget target() { return target; }

    static void update(GameRenderer gr, DeltaTracker delta) {
        RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (target == null || target.width != main.width || target.height != main.height) {
            if (target != null) target.destroyBuffers();
            target = new TextureTarget("Phone back camera", main.width, main.height, com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, null);
        }
        SelfieCam.renderBack(gr, delta, target, main.width, main.height, fov);
    }
}
