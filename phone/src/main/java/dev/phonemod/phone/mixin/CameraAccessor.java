package dev.phonemod.phone.mixin;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Camera.class)
public interface CameraAccessor {
    @Invoker("setPosition") void phone$setPosition(Vec3 pos);
    @Invoker("setRotation") void phone$setRotation(float yRot, float xRot);
    @Accessor("detached") boolean phone$detached();
    @Accessor("detached") void phone$setDetached(boolean detached);
    @Accessor("fov") float phone$fov();
    @Accessor("fov") void phone$setFov(float fov);
}
