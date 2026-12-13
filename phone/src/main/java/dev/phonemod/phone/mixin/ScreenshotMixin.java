package dev.phonemod.phone.mixin;

import net.minecraft.client.Screenshot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** a screenshot while a snap is open tells whoever sent it (like the real thing) */
@Mixin(Screenshot.class)
public class ScreenshotMixin {
    @Unique
    private static long phone$last;

    @Inject(method = "grab", at = @At("HEAD"), require = 0)
    private static void phone$grab(CallbackInfo ci) {
        long now = System.currentTimeMillis();
        if (now - phone$last < 800) return;
        phone$last = now;
        dev.phonemod.phone.apps.SnapApp.onScreenshot();
    }
}
