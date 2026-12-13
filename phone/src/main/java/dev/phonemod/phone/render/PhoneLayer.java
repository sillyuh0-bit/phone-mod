package dev.phonemod.phone.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.phonemod.phone.Ids;
import dev.phonemod.phone.net.PhoneSeen;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;

/** Draws a phone in the off hand of any player who has theirs out. */
public final class PhoneLayer extends RenderLayer<AvatarRenderState, HumanoidModel<AvatarRenderState>> {
    private static final Identifier TEX = Ids.of("textures/entity/phone.png");
    /** how far the phone is turned up in the hand while in use (degrees) */
    public static float UPRIGHT = -90f;
    /** which way the live screen picture runs on the phone (set from in-game tests) */
    public static boolean FLIP_HELD = false, FLIP_USE = true, MIRROR_HELD = false, MIRROR_USE = true;

    public PhoneLayer(RenderLayerParent<AvatarRenderState, HumanoidModel<AvatarRenderState>> parent) {
        super(parent);
    }

    @Override
    public void submit(PoseStack ps, SubmitNodeCollector collector, int light, AvatarRenderState state, float yRot, float xRot) {
        PhoneSeen.Holding h = PhoneSeen.forEntity(state.id);
        if (h == null || state.isInvisible) return;
        boolean left = state.mainArm == HumanoidArm.RIGHT; // off hand
        ModelPart arm = left ? getParentModel().leftArm : getParentModel().rightArm;
        ps.pushPose();
        arm.translateAndRotate(ps);
        float p = 1f / 20f;
        // a big, chunky phone (like the original mod), held in the palm (arm space, pixels; hand at y ~ 10)
        float cx = left ? 1f : -1f;
        boolean lit = h.state() == 2;
        float hw = 3.1f, hh = 6.2f, th = 0.75f;
        float x0, x1, y0, y1, z0, z1;
        if (true) {
            // held up: the arm is raised toward the face; stand the phone up in the hand, screen toward them
            ps.translate(cx * p, 13.125f * p, -2.75f * p);
            ps.mulPose(com.mojang.math.Axis.XP.rotationDegrees(UPRIGHT));
            x0 = -hw * p; x1 = hw * p;
            y0 = -hh * p; y1 = hh * p;
            z0 = -th * p; z1 = 0;
        } else {
            // held down at the side: lying along the hand, poking out past the fingers
            x0 = (cx - hw) * p; x1 = (cx + hw) * p;
            y0 = 5.5f * p; y1 = (5.5f + 2 * hh) * p;
            z0 = (-2.05f - th) * p; z1 = -2.05f * p;
        }
        int caseColor = h.caseColor() | 0xFF000000;
        final float fx0 = x0, fx1 = x1, fy0 = y0, fy1 = y1, fz0 = z0, fz1 = z1;
        collector.submitCustomGeometry(ps, RenderTypes.entityCutout(TEX), (pose, vc) -> {
            box(pose, vc, fx0, fy0, fz0, fx1, fy1, fz1, caseColor, lit, light);
            PhoneBack.draw(pose, vc, fx1 - fx0, fy1 - fy0, fz1, 1, fz1 - fz0, caseColor, 0.6f * p, light);
        });
        // what's on their screen, live (yours from your own phone, others' sent by their phones)
        Identifier scr = null;
        boolean flip = false;
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null && mc.player.getUUID().equals(h.uuid())) {
            if (PhoneScreenTexture.get().ready()) { scr = PhoneScreenTexture.ID; flip = PhoneScreenTexture.flipV; }
        } else {
            scr = dev.phonemod.phone.net.Nearby.screen(h.uuid());
        }
        if (scr != null) {
            float in = 0.32f * p, z = fz0 - 0.02f * p;
            float sx0 = fx0 + in, sx1 = fx1 - in, sy0 = fy0 + in, sy1 = fy1 - in;
            boolean fl = flip ^ FLIP_USE;
            boolean mirror = MIRROR_USE;
            boolean own = scr == PhoneScreenTexture.ID;
            float vm = own ? PhoneScreenTexture.vMax : 1f, um = own ? PhoneScreenTexture.uMax : 1f;
            float top = own ? PhoneScreenTexture.vTop : 1f, bot = own ? PhoneScreenTexture.vBottom : 0f;
            float tv0 = fl ? top : bot, tv1 = fl ? bot : top, tu0 = mirror ? um : 0, tu1 = mirror ? 0 : um;
            collector.submitCustomGeometry(ps, RenderTypes.entitySolid(scr), (pose, vc) -> {
                // same winding as the box's screen face
                v(pose, vc, sx0, sy1, z, 0xFFFFFFFF, tu0, tv1, 0xF000F0, 0, 0, -1);
                v(pose, vc, sx1, sy1, z, 0xFFFFFFFF, tu1, tv1, 0xF000F0, 0, 0, -1);
                v(pose, vc, sx1, sy0, z, 0xFFFFFFFF, tu1, tv0, 0xF000F0, 0, 0, -1);
                v(pose, vc, sx0, sy0, z, 0xFFFFFFFF, tu0, tv0, 0xF000F0, 0, 0, -1);
            });
        }
        ps.popPose();
    }

    /** a box; the -z face is the screen (texture right half), the rest is the case (left half, tinted) */
    private static void box(PoseStack.Pose pose, VertexConsumer vc, float x0, float y0, float z0, float x1, float y1, float z1,
                            int caseColor, boolean lit, int light) {
        int white = 0xFFFFFFFF;
        float su0 = lit ? 0.75f : 0.5f, su1 = lit ? 1f : 0.75f;
        // screen (-z)
        quad(pose, vc, x0, y1, z0, x1, y1, z0, x1, y0, z0, x0, y0, z0, 0, 0, -1, white, su0, su1, lit ? 0xF000F0 : light);
        // back (+z)
        quad(pose, vc, x1, y1, z1, x0, y1, z1, x0, y0, z1, x1, y0, z1, 0, 0, 1, caseColor, 0f, 0.5f, light);
        // sides
        quad(pose, vc, x0, y1, z1, x0, y1, z0, x0, y0, z0, x0, y0, z1, -1, 0, 0, caseColor, 0f, 0.5f, light);
        quad(pose, vc, x1, y1, z0, x1, y1, z1, x1, y0, z1, x1, y0, z0, 1, 0, 0, caseColor, 0f, 0.5f, light);
        quad(pose, vc, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, 1, 0, caseColor, 0f, 0.5f, light);
        quad(pose, vc, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, -1, 0, caseColor, 0f, 0.5f, light);
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer vc,
                             float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz,
                             float nx, float ny, float nz, int color, float u0, float u1, int light) {
        v(pose, vc, ax, ay, az, color, u0, 0, light, nx, ny, nz);
        v(pose, vc, bx, by, bz, color, u1, 0, light, nx, ny, nz);
        v(pose, vc, cx, cy, cz, color, u1, 1, light, nx, ny, nz);
        v(pose, vc, dx, dy, dz, color, u0, 1, light, nx, ny, nz);
    }

    private static void v(PoseStack.Pose pose, VertexConsumer vc, float x, float y, float z, int color, float u, float v,
                          int light, float nx, float ny, float nz) {
        vc.addVertex(pose, x, y, z).setColor(color).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, nx, ny, nz);
    }
}
