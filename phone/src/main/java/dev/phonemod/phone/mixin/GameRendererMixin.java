package dev.phonemod.phone.mixin;

import dev.phonemod.phone.media.ViewCapture;
import dev.phonemod.phone.render.PhoneScreenTexture;
import dev.phonemod.phone.render.SelfieCam;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    /** before the world is drawn: draw the phone's screen and copy it into the phone's texture */
    /** the frame's timing, kept for drawing the phone (26.3: render() no longer gets it) */
    private static DeltaTracker phone$delta;

    @Inject(method = "extract(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At("HEAD"))
    private void phone$keepDelta(DeltaTracker delta, boolean renderLevel, CallbackInfo ci) {
        phone$delta = delta;
        PhoneScreenTexture.delta = delta;
    }

    @Inject(method = "render()V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V"))
    private void phone$drawScreen(CallbackInfo ci) {
        dev.phonemod.phone.media.FastGrab.poll();
        if (phone$delta != null) PhoneScreenTexture.update((GameRenderer) (Object) this, phone$delta);
    }

    /** after the world, before hands: grab the view for the camera/FaceTime, without the phone in it */
    @Inject(method = "renderItemInHand(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lcom/mojang/renderpearl/api/textures/GpuTextureView;)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void phone$capture(net.minecraft.client.renderer.state.level.CameraRenderState camera, net.minecraft.client.renderer.state.level.PlayerRenderState player,
                               com.mojang.renderpearl.api.textures.GpuTextureView lightmap, CallbackInfo ci) {
        // the front camera's own picture of the world has no first-person hands in it
        if (SelfieCam.inPass()) { ci.cancel(); return; }
        ViewCapture.frame();
    }

}
