package dev.phonemod.phone.mixin;

import dev.phonemod.phone.render.Flashlight;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The phone's flashlight brightens the blocks it points at (vanilla's terrain lighting). */
@Mixin(net.minecraft.util.LightCoordsUtil.class)
public abstract class LevelRendererLightMixin {
    @Inject(method = "getLightCoords(Lnet/minecraft/util/LightCoordsUtil$BrightnessGetter;Lnet/minecraft/world/level/BlockAndLightGetter;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)I",
        at = @At("RETURN"), cancellable = true, require = 0)
    private static void phone$flashlight(net.minecraft.util.LightCoordsUtil.BrightnessGetter getter, BlockAndLightGetter level, BlockState state, BlockPos pos,
                                         CallbackInfoReturnable<Integer> cir) {
        int extra = Flashlight.levelAt(pos);
        if (extra > 0) cir.setReturnValue(Flashlight.brighten(cir.getReturnValueI(), extra));
    }
}
