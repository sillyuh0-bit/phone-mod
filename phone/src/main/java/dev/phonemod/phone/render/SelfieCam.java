package dev.phonemod.phone.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.phonemod.phone.mixin.CameraAccessor;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * The real front camera: the world drawn a second time from where your phone is (in your hand, out in
 * front of you), looking back at you. You, the world behind you and other players all show up.
 */
public final class SelfieCam {
    /** vertical field of view of the lens */
    public static float FOV = 80f;
    /** where the phone is, from your eyes: forward, to the side of the phone hand, down */
    /** the phone is in your hand at arm's length: just in front of the shoulder of the phone arm */
    public static float FORWARD = 0.85f, SIDE = 0.20f, DOWN = 0.06f;
    /** the phone arm: stretched out level, passing just outside the lens */
    public static float ARM_DOWN = 0.45f, ARM_OUT = -0.10f;
    /** with the phone raised in front of your face */
    public static float FRONT_FORWARD = 0.95f, FRONT_DOWN = 0.04f, FRONT_ARM_OUT = -0.45f, FRONT_ARM_DOWN = 0.40f;

    /** 0 = phone just in your hand, 1 = raised to your face */
    public static float focusAmount() {
        float f = dev.phonemod.phone.Phone.get().focus;
        return Math.max(0f, Math.min(1f, f));
    }

    public static float armOut() { float f = focusAmount(); return ARM_OUT + (FRONT_ARM_OUT - ARM_OUT) * f; }

    public static float armDown() { float f = focusAmount(); return ARM_DOWN + (FRONT_ARM_DOWN - ARM_DOWN) * f; }
    /** how much longer the arm is with the wide lens */
    public static float WIDE_STRETCH = 1.6f;
    private static boolean pass;
    private static long last;
    private static boolean warned, failed;

    private SelfieCam() {}

    public static boolean inPass() { return pass; }

    /** time between camera pictures for each quality (low ~12, medium ~20, high ~33 per second) */
    private static final long[] GAP = {80_000_000L, 48_000_000L, 30_000_000L};

    /** field of view used by the pass being drawn */
    public static float passFov = 80f;
    private static long lastBack;

    /**
     * The back camera when zoomed: the world drawn again from your eyes with a narrower lens, so a
     * zoomed picture stays sharp (instead of blowing up a small part of the screen). No hands in it.
     */
    static boolean renderBack(GameRenderer gr, DeltaTracker delta, RenderTarget target, int pw, int ph, float fov) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || pass) return false;
        long now = System.nanoTime();
        long gap = GAP[dev.phonemod.phone.data.Settings.get().camQ()];
        if (now - lastBack < gap) return true;
        lastBack = now;
        Camera cam = gr.mainCamera();
        CameraAccessor acc = (CameraAccessor) cam;
        float oldFov = acc.phone$fov();
        try {
            passFov = fov;
            pass = true;
            acc.phone$setFov(fov);
            reextract(gr, delta);
            gr.renderLevel(delta);
        } catch (Throwable e) {
            failed = true;
            if (!warned) { warned = true; System.err.println("[phone] camera pass failed: " + e); e.printStackTrace(); }
            return false;
        } finally {
            pass = false;
            acc.phone$setFov(oldFov);
            try { reextract(gr, delta); } catch (Throwable ignored) {}
        }
        RenderTarget main = mc.gameRenderer.mainRenderTarget();
        CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
        enc.copyTextureToTexture(main.getColorTexture(), target.getColorTexture(), 0, 0, 0, 0, 0, pw, ph);
        enc.clearColorAndDepthTextures(main.getColorTexture(), new org.joml.Vector4f(0f, 0f, 0f, 0f), main.getDepthTexture(), 1.0);
        return true;
    }

    /**
     * Since 26.1 the world is drawn from a "render state" gathered before the frame. After moving the
     * camera, gather the camera's and the world's part again so the extra picture is really from there.
     */
    private static void reextract(GameRenderer gr, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Camera cam = gr.mainCamera();
        float pt = delta.getGameTimeDeltaPartialTick(false);
        ((dev.phonemod.phone.mixin.GameRendererAccessor) gr).phone$extractCamera(delta, pt, cam.getCameraEntityPartialTicks(delta));
        mc.levelExtractor.extract(delta, cam, pt);
    }

    /** the real camera can't be used with a shader pack (it draws the world once per frame) */
    public static boolean usable() { return !failed && !Shaders.active(); }

    /** render the world from the phone into the selfie target. @return false if it couldn't */
    static boolean render(GameRenderer gr, DeltaTracker delta, RenderTarget target, int pw, int ph) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || pass) return false;
        long now = System.nanoTime();
        long gap = GAP[dev.phonemod.phone.data.Settings.get().camQ()];
        if (now - last < gap) return true; // ~30 fps is plenty (15 in performance mode); keep the last picture
        last = now;

        Camera cam = gr.mainCamera();
        CameraAccessor acc = (CameraAccessor) cam;
        Vec3 oldPos = cam.position();
        float oldY = cam.yRot(), oldX = cam.xRot();
        boolean oldDetached = acc.phone$detached();
        float oldFov = acc.phone$fov();
        float pt = delta.getGameTimeDeltaPartialTick(false);
        try {
            Vec3 eye = player.getEyePosition(pt);
            float yaw = player.getViewYRot(pt);
            double r = Math.toRadians(yaw);
            Vec3 left = new Vec3(Math.cos(r), 0, Math.sin(r));
            var pose = player.getPose();
            boolean flat = player.isFallFlying() || pose == net.minecraft.world.entity.Pose.SWIMMING;
            // standing: the phone is held level in your outstretched hand; lying flat: it follows your view
            float pitch = flat ? Mth.clamp(player.getViewXRot(pt), -50f, 50f) : 0f;
            double pr = Math.toRadians(pitch);
            Vec3 fwd = new Vec3(-Math.sin(r) * Math.cos(pr), -Math.sin(pr), Math.cos(r) * Math.cos(pr));
            Vec3 up = left.cross(fwd).normalize().scale(-1);
            if (up.y < 0) up = up.scale(-1);
            if (flat) {
                // lying flat (elytra, swimming): the model is tipped forward, so the head is out in
                // front of where the game puts your eyes
                Vec3 look = player.getViewVector(pt);
                eye = player.getPosition(pt).add(look.scale(1.45 * player.getScale())).add(0, 0.25 * player.getScale(), 0);
            }
            float side = SelfieView.phoneLeft() ? 1 : -1;
            float s = player.getScale();
            // a little hand shake
            double t = System.currentTimeMillis() / 1000.0;
            double shake = 0.006 * s;
            // phone raised (J): held right in front of your face; just in your hand: out to the side
            float fz = focusAmount();
            float fwdD = FORWARD + (FRONT_FORWARD - FORWARD) * fz, sideD = SIDE * (1 - fz), downD = DOWN + (FRONT_DOWN - DOWN) * fz;
            Vec3 pos = eye.add(fwd.scale(fwdD * s)).add(left.scale(side * sideD * s)).add(up.scale(-downD * s))
                .add(Math.sin(t * 1.7) * shake, Math.sin(t * 2.3) * shake, Math.cos(t * 1.3) * shake);
            Vec3 aim = eye.add(up.scale(-0.04 * s)).subtract(pos);
            float camYaw = (float) Math.toDegrees(Math.atan2(-aim.x, aim.z));
            float camPitch = (float) -Math.toDegrees(Math.atan2(aim.y, Math.sqrt(aim.x * aim.x + aim.z * aim.z)));

            acc.phone$setPosition(pos);
            acc.phone$setRotation(camYaw, Mth.clamp(camPitch, -89f, 89f));
            acc.phone$setDetached(true);
            // FaceTime always uses the wide (.7x) front lens, like the iPhone
            passFov = SelfieView.call && !SelfieView.camera ? 110f : FOV;
            pass = true;
            acc.phone$setFov(passFov);
            reextract(gr, delta);
            gr.renderLevel(delta);
        } catch (Throwable e) {
            failed = true;
            if (!warned) { warned = true; System.err.println("[phone] front camera failed, using the simple one: " + e); e.printStackTrace(); }
            return false;
        } finally {
            pass = false;
            acc.phone$setPosition(oldPos);
            acc.phone$setRotation(oldY, oldX);
            acc.phone$setDetached(oldDetached);
            acc.phone$setFov(oldFov);
            try { reextract(gr, delta); } catch (Throwable ignored) {}
        }

        RenderTarget main = mc.gameRenderer.mainRenderTarget();
        CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
        // the whole frame; whoever shows it crops the middle (copying from an offset smeared on some drivers)
        enc.copyTextureToTexture(main.getColorTexture(), target.getColorTexture(), 0, 0, 0, 0, 0, pw, ph);
        enc.clearColorAndDepthTextures(main.getColorTexture(), new org.joml.Vector4f(0f, 0f, 0f, 0f), main.getDepthTexture(), 1.0);
        return true;
    }
}
