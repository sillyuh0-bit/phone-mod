package dev.phonemod.phone.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.phonemod.phone.Ids;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.PhoneRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

/**
 * The 3D phone: a rounded slab with a coloured case, a thin black bezel and the live screen.
 * Built around the origin: x right, y up, the screen facing +z. Sizes in blocks.
 */
public final class PhoneMesh {
    private static final Identifier WHITE = Ids.of("textures/entity/phone.png");
    private static final float WU = 0.12f, WV = 0.5f; // a white texel in phone.png

    private PhoneMesh() {}

    /** points of a rounded rectangle centred on (0,0), counter-clockwise */
    static float[][] outline(float w, float h, float r, int seg) {
        float[][] pts = new float[seg * 4 + 4][];
        int n = 0;
        float hx = w / 2 - r, hy = h / 2 - r;
        float[][] centres = {{hx, -hy}, {hx, hy}, {-hx, hy}, {-hx, -hy}};
        for (int c = 0; c < 4; c++) {
            for (int i = 0; i <= seg; i++) {
                double a = Math.toRadians(-90 + c * 90 + i * 90.0 / seg);
                pts[n++] = new float[]{centres[c][0] + (float) Math.cos(a) * r, centres[c][1] + (float) Math.sin(a) * r};
            }
        }
        return pts;
    }

    /**
     * @param w        width of the whole phone in blocks; height follows the phone's shape
     * @param screen   texture for the screen, with the region (u0,v0)-(u1,v1); v0 is the top
     * @param bright   draw the screen at full brightness
     */
    public static void draw(PoseStack ps, SubmitNodeCollector collector, int light, float w, float depth, int caseColor,
                            Identifier screen, float u0, float v0, float u1, float v1, boolean bright) {
        draw(ps, collector, light, w, depth, caseColor, screen, u0, v0, u1, v1, bright, false);
    }

    /** @param sideways the picture is a landscape one: it's laid along the phone (for a phone turned on its side) */
    public static void draw(PoseStack ps, SubmitNodeCollector collector, int light, float w, float depth, int caseColor,
                            Identifier screen, float u0, float v0, float u1, float v1, boolean bright, boolean sideways) {
        float s = w / PhoneRenderer.OUT_W;
        float h = PhoneRenderer.OUT_H * s;
        float zf = depth / 2, zb = -depth / 2;
        int caseC = caseColor | 0xFF000000;
        int side = shade(caseC, 0.78f), back = shade(caseC, 0.9f), button = shade(caseC, 0.62f);
        float[][] outer = outline(w, h, PhoneRenderer.OUTER_R * s, 4);
        float bw = w - 2 * PhoneRenderer.CASE * s, bh = h - 2 * PhoneRenderer.CASE * s;
        float[][] bezel = outline(bw, bh, Math.max(0.5f, PhoneRenderer.OUTER_R - PhoneRenderer.CASE) * s, 4);

        collector.submitCustomGeometry(ps, RenderTypes.entityCutout(WHITE), (pose, vc) -> {
            fan(pose, vc, outer, zf, caseC, light, 0, 0, 1, false);
            fan(pose, vc, bezel, zf + 0.0008f, 0xFF0B0B0C, light, 0, 0, 1, false);
            fan(pose, vc, outer, zb, back, light, 0, 0, -1, true);
            PhoneBack.draw(pose, vc, w, h, zb, -1, depth, caseC, PhoneRenderer.OUTER_R * s, light);
            for (int i = 0; i < outer.length; i++) {
                float[] a = outer[i], b = outer[(i + 1) % outer.length];
                float nx = b[1] - a[1], ny = -(b[0] - a[0]);
                float len = (float) Math.sqrt(nx * nx + ny * ny);
                if (len < 1e-6f) continue;
                nx /= len; ny /= len;
                v(pose, vc, a[0], a[1], zf, side, light, nx, ny, 0);
                v(pose, vc, a[0], a[1], zb, side, light, nx, ny, 0);
                v(pose, vc, b[0], b[1], zb, side, light, nx, ny, 0);
                v(pose, vc, b[0], b[1], zf, side, light, nx, ny, 0);
            }
            // buttons on the sides
            float bx = w / 2, bz0 = -depth * 0.25f, bz1 = depth * 0.25f, bt = 0.004f;
            box(pose, vc, -bx - bt, h * 0.22f, bz0, -bx, h * 0.30f, bz1, button, light);
            box(pose, vc, -bx - bt, h * 0.10f, bz0, -bx, h * 0.19f, bz1, button, light);
            box(pose, vc, bx, h * 0.12f, bz0, bx + bt, h * 0.26f, bz1, button, light);
        });

        float sx = G.PW * s / 2, sy = G.PH * s / 2, z = zf + 0.0016f;
        int sl = bright ? 0xF000F0 : light;
        // the screen is a rounded shape (a fan), so its corners never poke past the bezel
        float[][] round = outline(2 * sx, 2 * sy, PhoneRenderer.SCREEN_R * s, 4);
        // shader packs make "text" glow; draw the screen as a plain lit-up surface for them instead
        var screenType = Shaders.active() ? RenderTypes.entitySolid(screen) : RenderTypes.text(screen);
        collector.submitCustomGeometry(ps, screenType, (pose, vc) -> {
            float cu = (u0 + u1) / 2, cv = (v0 + v1) / 2;
            for (int i = 0; i < round.length; i++) {
                float[] a = round[i], b = round[(i + 1) % round.length];
                sv(pose, vc, 0, 0, z, cu, cv, sl);
                float[] ta = tex(a, sx, sy, u0, v0, u1, v1, sideways), tb = tex(b, sx, sy, u0, v0, u1, v1, sideways);
                sv(pose, vc, a[0], a[1], z, ta[0], ta[1], sl);
                sv(pose, vc, b[0], b[1], z, tb[0], tb[1], sl);
                sv(pose, vc, b[0], b[1], z, tb[0], tb[1], sl);
            }
        });
    }

    /** texture point for a screen point; sideways = the picture's top runs along the phone's right edge */
    private static float[] tex(float[] p, float sx, float sy, float u0, float v0, float u1, float v1, boolean sideways) {
        float sN = (p[0] + sx) / (2 * sx), tN = (sy - p[1]) / (2 * sy);
        float iu = sideways ? tN : sN, iv = sideways ? 1 - sN : tN;
        return new float[]{u0 + iu * (u1 - u0), v0 + iv * (v1 - v0)};
    }

    private static float uAt(float x, float sx, float u0, float u1) { return u0 + (x + sx) / (2 * sx) * (u1 - u0); }

    /** y = +sy is the top of the screen, which is v0 */
    private static float vAt(float y, float sy, float v0, float v1) { return v0 + (sy - y) / (2 * sy) * (v1 - v0); }

    private static void sv(PoseStack.Pose pose, VertexConsumer vc, float x, float y, float z, float u, float v, int light) {
        vc.addVertex(pose, x, y, z).setColor(0xFFFFFFFF).setUv(u, v).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
            .setLight(light).setNormal(pose, 0, 0, 1);
    }

    /** corners of the screen in phone space: top-left, top-right, bottom-right, bottom-left */
    public static float[][] screenCorners(float w, float depth) {
        float s = w / PhoneRenderer.OUT_W;
        float sx = G.PW * s / 2, sy = G.PH * s / 2, z = depth / 2;
        return new float[][]{{-sx, sy, z}, {sx, sy, z}, {sx, -sy, z}, {-sx, -sy, z}};
    }

    public static float height(float w) { return w * PhoneRenderer.OUT_H / PhoneRenderer.OUT_W; }

    private static void fan(PoseStack.Pose pose, VertexConsumer vc, float[][] pts, float z, int color, int light,
                            float nx, float ny, float nz, boolean reverse) {
        for (int i = 0; i < pts.length; i++) {
            float[] a = pts[i], b = pts[(i + 1) % pts.length];
            if (reverse) { float[] t = a; a = b; b = t; }
            v(pose, vc, 0, 0, z, color, light, nx, ny, nz);
            v(pose, vc, a[0], a[1], z, color, light, nx, ny, nz);
            v(pose, vc, b[0], b[1], z, color, light, nx, ny, nz);
            v(pose, vc, b[0], b[1], z, color, light, nx, ny, nz);
        }
    }

    private static void box(PoseStack.Pose pose, VertexConsumer vc, float x0, float y0, float z0, float x1, float y1, float z1,
                            int c, int light) {
        // six faces
        quad(pose, vc, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, c, light, 0, 0, 1);
        quad(pose, vc, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, c, light, 0, 0, -1);
        quad(pose, vc, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, c, light, -1, 0, 0);
        quad(pose, vc, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, c, light, 1, 0, 0);
        quad(pose, vc, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, c, light, 0, 1, 0);
        quad(pose, vc, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, c, light, 0, -1, 0);
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer vc, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float dx, float dy, float dz, int c, int light, float nx, float ny, float nz) {
        v(pose, vc, ax, ay, az, c, light, nx, ny, nz);
        v(pose, vc, bx, by, bz, c, light, nx, ny, nz);
        v(pose, vc, cx, cy, cz, c, light, nx, ny, nz);
        v(pose, vc, dx, dy, dz, c, light, nx, ny, nz);
    }

    private static void v(PoseStack.Pose pose, VertexConsumer vc, float x, float y, float z, int color, int light,
                          float nx, float ny, float nz) {
        vc.addVertex(pose, x, y, z).setColor(color).setUv(WU, WV).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
            .setNormal(pose, nx, ny, nz);
    }

    static int shade(int c, float f) {
        int r = Math.min(255, (int) ((c >> 16 & 255) * f)), g = Math.min(255, (int) ((c >> 8 & 255) * f)), b = Math.min(255, (int) ((c & 255) * f));
        return 0xFF000000 | r << 16 | g << 8 | b;
    }
}
