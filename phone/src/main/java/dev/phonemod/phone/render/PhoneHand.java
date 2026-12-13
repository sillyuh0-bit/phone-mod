package dev.phonemod.phone.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.data.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * The phone in first person: held low in your off hand (your arm holding it), and raised to the
 * middle of the screen while you use it. Positions are in view space (blocks; x right, y up, -z ahead).
 */
public final class PhoneHand {
    /** phone-unit mouse position for hover effects, or -1 */
    public static int mouseX = -1, mouseY = -1;
    /** where the screen's corners are on the GUI (TL, TR, BR, BL as {x, y}), or null when not visible */
    public static volatile float[][] corners;

    // tuning: where the phone sits while just held, and how it's angled
    public static float HELD_X = -0.36f, HELD_Y = -0.12f, HELD_Z = -0.66f;
    public static float HELD_YAW = 16f, HELD_PITCH = -7f, HELD_ROLL = 6f;
    public static float WIDTH = 0.28f, DEPTH = 0.032f;
    /** test hook: spin the held phone round to look at its back */
    public static float SHOW_BACK = 0;
    /** nudge for the arm so the hand meets the phone */
    public static float ARM_X = 0.0f, ARM_Y = 0.06f, ARM_Z = -0.04f;
    /** how much longer the holding arm is drawn, so it reaches the phone instead of stopping short */
    public static float STRETCH = 1.7f;
    /** the other (empty) hand while you use the phone: where it grips the phone's other side */
    public static float OTHER_X = 0.04f, OTHER_Y = 0.06f, OTHER_Z = -0.04f;

    private static final float HAND_FOV = 70f;

    private PhoneHand() {}

    /** @return true if we drew the phone (and the vanilla item for this hand should be skipped) */
    public static boolean render(AbstractClientPlayer player, InteractionHand hand, float pt, PoseStack ps,
                                 SubmitNodeCollector collector, int light) {
        Phone phone = Phone.get();
        Settings set = Settings.get();
        HumanoidArm arm = set.rightHand ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
        InteractionHand phoneHand = player.getMainArm() == arm ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        if (hand != phoneHand) return renderOther(player, hand, pt, ps, collector, light, arm);
        float out = phone.outPrev + (phone.out - phone.outPrev) * pt;
        if (out <= 0.002f) { corners = null; return false; }
        boolean flat = overlay(); // the arm is drawn here, the phone itself over the HUD (see renderFlat)
        float focus = phone.focusPrev + (phone.focus - phone.focusPrev) * pt;
        float e = Math.max(0f, focus); // already eased by its spring (it can overshoot a touch)
        float o = Math.min(1.04f, out);
        float f = arm == HumanoidArm.RIGHT ? 1 : -1;
        // while it moves it tips a little toward where it's going
        float swingTilt = (phone.focus - phone.focusPrev) * 38f + (phone.out - phone.outPrev) * 22f;

        float w = WIDTH * set.heldSize;
        float h = PhoneMesh.height(w);
        float tan = (float) Math.tan(Math.toRadians(HAND_FOV / 2));
        float focusZ = -h / (0.9f * 2 * tan);
        // on its side (landscape) it comes in closer, filling the screen's width instead
        float landT = Math.max(0f, Math.min(1.05f, phone.landPrev + (phone.land - phone.landPrev) * pt));
        if (landT > 0) {
            var win = net.minecraft.client.Minecraft.getInstance().getWindow();
            float aspect = (float) win.getWidth() / Math.max(1, win.getHeight());
            float zLand = Math.min(-h / (0.9f * 2 * tan * aspect), -w / (0.9f * 2 * tan));
            focusZ = lerp(focusZ, zLand, Math.min(1f, landT));
        }

        float heldX = f > 0 ? -HELD_X : HELD_X;
        float x = lerp(heldX, 0, e);
        float y = lerp(HELD_Y, -0.005f, e) - (1 - o) * 0.6f;
        float z = lerp(HELD_Z, focusZ, e);
        float yaw = lerp(-f * HELD_YAW, 0, e);
        float pitch = lerp(HELD_PITCH, 0, e) - (1 - o) * 30f + swingTilt;
        float roll = lerp(f * HELD_ROLL, 0, e);

        ps.pushPose();
        ps.translate(x, y, z);
        ps.mulPose(Axis.YP.rotationDegrees(yaw));
        ps.mulPose(Axis.XP.rotationDegrees(pitch));
        ps.mulPose(Axis.ZP.rotationDegrees(roll));

        // the arm, placed relative to the phone so it moves with it
        ps.pushPose();
        ps.mulPose(Axis.ZP.rotationDegrees(-f * HELD_ROLL));
        ps.mulPose(Axis.XP.rotationDegrees(-HELD_PITCH));
        ps.mulPose(Axis.YP.rotationDegrees(f * HELD_YAW));
        ps.translate(-heldX - f * ARM_X, -HELD_Y + ARM_Y, -HELD_Z + ARM_Z);
        drawArm(player, ps, collector, light, arm, STRETCH);
        ps.popPose();
        // turned on its side for landscape apps
        if (landT > 0) ps.mulPose(Axis.ZP.rotationDegrees(landT * 90f));

        boolean ready = PhoneScreenTexture.get().ready();
        float vm = PhoneScreenTexture.vMax, um = PhoneScreenTexture.uMax;
        float v0 = PhoneScreenTexture.vTop, v1 = PhoneScreenTexture.vBottom;
        if (SHOW_BACK > 0) { ps.pushPose(); ps.mulPose(Axis.YP.rotationDegrees(SHOW_BACK)); }
        if (!flat) PhoneMesh.draw(ps, collector, light, w, DEPTH, set.caseColor,
            ready ? PhoneScreenTexture.ID : dev.phonemod.phone.Ids.of("textures/entity/phone.png"),
            ready ? 0 : 0.5f, ready ? v0 : 0, ready ? um : 0.75f, ready ? v1 : 1, true, ready && PhoneScreenTexture.sideways);
        if (SHOW_BACK > 0) ps.popPose();

        float[][] cs = project(ps.last().pose(), PhoneMesh.screenCorners(w, DEPTH));
        // a landscape picture: its top-left is the phone's top-right corner
        corners = PhoneScreenTexture.sideways ? new float[][]{cs[1], cs[2], cs[3], cs[0]} : cs;
        ps.popPose();
        return true;
    }

    /**
     * With a shader pack the hand is drawn into the finished picture, so the back camera would film
     * the phone itself (a tunnel of phones). While it's on, the phone is drawn flat over the HUD instead.
     */
    public static boolean overlay() {
        return Shaders.active() && dev.phonemod.phone.media.ViewCapture.worldFeed() && Phone.get().visible();
    }


    /**
     * The phone for {@link #overlay()}: drawn flat over the HUD, but placed exactly where the 3D phone
     * in your hand is (same corners), so your arm still holds it.
     */
    public static void renderFlat(net.minecraft.client.gui.GuiGraphicsExtractor gg, float pt) {
        float[][] c = corners;
        if (c == null) return;
        Settings set = Settings.get();
        int W = dev.phonemod.phone.ui.G.W, H = dev.phonemod.phone.ui.G.H;
        int CASE = dev.phonemod.phone.ui.PhoneRenderer.CASE, BEZEL = dev.phonemod.phone.ui.PhoneRenderer.BEZEL;
        // upright and flat where the 3D phone is (a skewed copy of its corners looked broken)
        float cx = (c[0][0] + c[1][0] + c[2][0] + c[3][0]) / 4f, cy = (c[0][1] + c[1][1] + c[2][1] + c[3][1]) / 4f;
        float side = (float) (Math.hypot(c[3][0] - c[0][0], c[3][1] - c[0][1]) + Math.hypot(c[2][0] - c[1][0], c[2][1] - c[1][1])) / 2f;
        float k = side / H;
        if (k < 1e-4f) return;
        var pose = gg.pose();
        pose.pushMatrix();
        pose.mul(new org.joml.Matrix3x2f(k, 0, 0, k, cx - W * k / 2f, cy - H * k / 2f));
        dev.phonemod.phone.ui.G g = new dev.phonemod.phone.ui.G(gg, k);
        int in = CASE + BEZEL;
        int caseColor = set.caseColor | 0xFF000000;
        g.round(-in, -in, W + 2 * in, H + 2 * in, Math.round(dev.phonemod.phone.ui.PhoneRenderer.OUTER_R), caseColor);
        g.fill(-BEZEL, -BEZEL, W + 2 * BEZEL, H + 2 * BEZEL, 0xFF0B0B0C);
        pose.pushMatrix();
        pose.scale(1f / k, 1f / k);
        dev.phonemod.phone.ui.PhoneRenderer.renderScreen(gg, k, mouseX, mouseY, pt);
        pose.popMatrix();
        pose.popMatrix();
    }

    /** vanilla's first-person arm (ItemInHandRenderer#renderPlayerArm with no swing) */
    /**
     * Your empty other hand while the phone is out: it stays down, out of the way (only the phone
     * hand is raised).
     */
    private static boolean renderOther(AbstractClientPlayer player, InteractionHand hand, float pt, PoseStack ps,
                                       SubmitNodeCollector collector, int light, HumanoidArm phoneArm) {
        Phone phone = Phone.get();
        if (!player.getItemInHand(hand).isEmpty()) return false;
        float out = phone.outPrev + (phone.out - phone.outPrev) * pt;
        if (out <= 0.002f) return false;
        float focus = phone.focusPrev + (phone.focus - phone.focusPrev) * pt;
        float e = Math.max(0f, focus);
        HumanoidArm arm = phoneArm.getOpposite();
        float f = arm == HumanoidArm.RIGHT ? 1 : -1;
        float o = Math.min(1.04f, out);
        // only the hand holding the phone comes up; this one stays down (and drops out of view while you use the phone)
        ps.pushPose();
        ps.translate(0, -(o) * 0.7f - e * 0.6f, 0);
        drawArm(player, ps, collector, light, arm, 1f);
        ps.popPose();
        return true;
    }

    private static void drawArm(AbstractClientPlayer player, PoseStack ps, SubmitNodeCollector collector, int light, HumanoidArm arm, float stretch) {
        if (player.isInvisible()) return;
        float f = arm == HumanoidArm.RIGHT ? 1 : -1;
        ps.translate(f * 0.64000005f, -0.6f, -0.71999997f);
        ps.mulPose(Axis.YP.rotationDegrees(f * 45f));
        ps.translate(f * -1f, 3.6f, 3.5f);
        ps.mulPose(Axis.ZP.rotationDegrees(f * 120f));
        ps.mulPose(Axis.XP.rotationDegrees(200f));
        ps.mulPose(Axis.YP.rotationDegrees(f * -135f));
        ps.translate(f * 5.6f, 0f, 0f);
        if (stretch != 1f) {
            // longer along the arm (from the shoulder), so the hand still meets the phone
            ps.translate(0, -(stretch - 1) * 0.5f, 0);
            ps.scale(1f, stretch, 1f);
        }
        Minecraft mc = Minecraft.getInstance();
        AvatarRenderer<?> renderer = (AvatarRenderer<?>) mc.getEntityRenderDispatcher().getRenderer(player);
        var skin = player.getSkin().body().texturePath();
        if (arm == HumanoidArm.RIGHT) {
            renderer.renderRightHand(ps, collector, light, skin, player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE));
        } else {
            renderer.renderLeftHand(ps, collector, light, skin, player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE));
        }
    }

    /** view-space points -> GUI coordinates, using the hand's fixed 70 degree projection */
    private static float[][] project(Matrix4f pose, float[][] pts) {
        Minecraft mc = Minecraft.getInstance();
        float gw = mc.getWindow().getGuiScaledWidth(), gh = mc.getWindow().getGuiScaledHeight();
        float aspect = (float) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        float fy = 1f / (float) Math.tan(Math.toRadians(HAND_FOV / 2));
        // Minecraft splits the hand's transform between the pose stack and the model-view matrix
        Matrix4f full = new Matrix4f(com.mojang.blaze3d.systems.RenderSystem.getModelViewStack()).mul(pose);
        float[][] out = new float[pts.length][];
        for (int i = 0; i < pts.length; i++) {
            Vector4f v = full.transform(new Vector4f(pts[i][0], pts[i][1], pts[i][2], 1));
            float zz = Math.max(0.01f, -v.z);
            float nx = v.x / zz * fy / aspect, ny = v.y / zz * fy;
            out[i] = new float[]{(nx + 1) / 2 * gw, (1 - ny) / 2 * gh};
        }
        return out;
    }

    /** homography from the unit square (u right, v down) to the screen quad on the GUI */
    private static double[] homography(float[][] c) {
        double x0 = c[0][0], y0 = c[0][1], x1 = c[1][0], y1 = c[1][1], x2 = c[2][0], y2 = c[2][1], x3 = c[3][0], y3 = c[3][1];
        double dx1 = x1 - x2, dx2 = x3 - x2, dx3 = x0 - x1 + x2 - x3;
        double dy1 = y1 - y2, dy2 = y3 - y2, dy3 = y0 - y1 + y2 - y3;
        double den = dx1 * dy2 - dx2 * dy1;
        double g = (dx3 * dy2 - dx2 * dy3) / den, h = (dx1 * dy3 - dx3 * dy1) / den;
        return new double[]{x1 - x0 + g * x1, x3 - x0 + h * x3, x0, y1 - y0 + g * y1, y3 - y0 + h * y3, y0, g, h, 1};
    }

    /** phone screen units -> GUI point */
    public static double[] toGui(double px, double py) {
        float[][] c = corners;
        if (c == null) return null;
        double[] m = homography(c);
        double u = px / dev.phonemod.phone.ui.G.W, v = py / dev.phonemod.phone.ui.G.H;
        double w = m[6] * u + m[7] * v + m[8];
        return new double[]{(m[0] * u + m[1] * v + m[2]) / w, (m[3] * u + m[4] * v + m[5]) / w};
    }

    /** GUI point -> phone screen units, or null if the phone isn't on screen */
    public static double[] toPhone(double gx, double gy) {
        float[][] c = corners;
        if (c == null) return null;
        double[] m = homography(c);
        // invert the 3x3 matrix
        double a = m[0], b = m[1], cc = m[2], d = m[3], e = m[4], f = m[5], g = m[6], h = m[7], i = m[8];
        double A = e * i - f * h, B = -(d * i - f * g), C = d * h - e * g;
        double D = -(b * i - cc * h), E = a * i - cc * g, F = -(a * h - b * g);
        double Gm = b * f - cc * e, H = -(a * f - cc * d), I = a * e - b * d;
        double det = a * A + b * B + cc * C;
        if (Math.abs(det) < 1e-12) return null;
        double u = (A * gx + D * gy + Gm) / det, v = (B * gx + E * gy + H) / det, w = (C * gx + F * gy + I) / det;
        if (Math.abs(w) < 1e-12) return null;
        return new double[]{u / w * dev.phonemod.phone.ui.G.W, v / w * dev.phonemod.phone.ui.G.H};
    }

    /** is a GUI point over the phone (with a margin for the case) */
    public static boolean over(double gx, double gy) {
        double[] p = toPhone(gx, gy);
        return p != null && p[0] > -14 && p[1] > -14 && p[0] < dev.phonemod.phone.ui.G.W + 14 && p[1] < dev.phonemod.phone.ui.G.H + 14;
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
