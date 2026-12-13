package dev.phonemod.phone.mixin;

import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
    @Accessor("guiRenderer")
    GuiRenderer phone$guiRenderer();

    @Accessor("fogRenderer")
    FogRenderer phone$fogRenderer();

    /** fills in the camera's part of this frame's render state (26.1: the world is drawn from it) */
    @org.spongepowered.asm.mixin.gen.Invoker("extractCamera")
    void phone$extractCamera(net.minecraft.client.DeltaTracker delta, float partialTick, float cameraEntityPartialTick);
}
