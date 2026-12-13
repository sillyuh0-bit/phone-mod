package dev.phonemod.phone.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.phonemod.phone.Ids;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.mixin.GameRendererAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The front camera: your own player, head and shoulders, facing you, in front of a soft blurred
 * background. Drawn every frame it's needed into its own texture, which the camera and FaceTime show
 * and which photos and the video sent to the other person are read from.
 */
public final class SelfieView {
    public static final Identifier ID = Ids.of("dyn/selfie");
    /** who wants the front camera right now */
    public static volatile boolean camera, call;

    /** marks the selfie's render state (see HumanoidModelMixin) */
    public static final int STATE_ID = Integer.MIN_VALUE + 7;
    /** which hand holds the phone in the selfie (true = left) */
    public static boolean phoneLeft() { return !dev.phonemod.phone.data.Settings.get().rightHand; }
    // how the phone sees you: turned this many degrees towards it, from this far below
    public static float TURN = 22f, TILT = 10f, ARM_X = -1.25f, ARM_Y = -0.45f, TX = 0f;

    private static TextureTarget target;
    private static Tex tex;
    private static final DynImage background = new DynImage("selfie_bg", true);
    private static volatile Images.Pixels pendingBg;
    private static boolean warned;

    private SelfieView() {}

    /** true when the picture comes from the real 3D camera (no blurred background needed) */
    public static boolean real() { return SelfieCam.usable(); }

    public static boolean active() {
        return (camera || call) && Minecraft.getInstance().level != null;
    }

    /** the texture (rows are bottom-up, so draw with V flipped), or null before the first frame */
    public static RenderTarget target() { return target; }

    public static boolean ready() { return target != null; }

    public static int width() { return target == null ? 9 : target.width; }

    public static int height() { return target == null ? 16 : target.height; }

    /** a small capture of the world, used blurred behind you */
    public static void setBackground(Images.Pixels px) { pendingBg = px; }

    /** draw the selfie into the corner of the main framebuffer, copy it out, then clear the framebuffer */
    static void update(GameRenderer gameRenderer, net.minecraft.client.DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        if (SelfieCam.usable()) {
            RenderTarget main = mc.gameRenderer.mainRenderTarget();
            int ph = main.height, pw = main.width;
            ensure(pw, ph);
            if (SelfieCam.render(gameRenderer, delta, target, pw, ph)) return;
        }
        try {
            RenderTarget main = mc.gameRenderer.mainRenderTarget();
            int gs = mc.getWindow().getGuiScale();
            int ph = Math.min(1920, main.height);
            int pw = Math.min(main.width, Math.round(ph * 9f / 16f));
            int bw = Math.max(9, pw / gs), bh = Math.max(16, Math.round(bw * 16f / 9f));
            pw = bw * gs;
            ph = bh * gs;
            if (ph > main.height || pw > main.width) return;
            ensure(pw, ph);

            Images.Pixels p = pendingBg;
            if (p != null) { pendingBg = null; background.set(p.argb(), p.w(), p.h()); }

            GameRendererAccessor acc = (GameRendererAccessor) gameRenderer;
            GuiRenderState state = PhoneGui.state();
            state.reset();
            GuiGraphicsExtractor gg = new GuiGraphicsExtractor(mc, state, -1, -1);
            if (background.ready()) {
                // mirrored: it's what's behind you
                gg.blit(background.id, 0, 0, bw, bh, 1f, 0f, 0f, 1f);
                gg.fill(0, 0, bw, bh, 0x22000000);
            } else {
                gg.fillGradient(0, 0, bw, bh, 0xFF7FA8D8, 0xFFB9CDE0);
            }

            EntityRenderer<? super LocalPlayer, ?> renderer = mc.getEntityRenderDispatcher().getRenderer(player);
            EntityRenderState rs = renderer.createRenderState(player, pt);
            rs.lightCoords = 0xF000F0;
            rs.shadowPieces.clear();
            rs.outlineColor = 0;
            // the camera is the phone in your hand: out in front, a little low and off to that hand's side,
            // so you're turned a bit towards it, seen slightly from below, with that arm reaching to it
            boolean phoneLeft = !dev.phonemod.phone.data.Settings.get().rightHand;
            float side = phoneLeft ? 1 : -1;
            long t = System.currentTimeMillis();
            float sway = (float) Math.sin(t / 900.0) * 1.5f, bob = (float) Math.sin(t / 1300.0) * 1.0f;
            if (rs instanceof net.minecraft.client.renderer.entity.state.AvatarRenderState a) {
                if (phoneLeft) a.leftArmPose = net.minecraft.client.model.HumanoidModel.ArmPose.EMPTY;
                else a.rightArmPose = net.minecraft.client.model.HumanoidModel.ArmPose.EMPTY;
                a.id = STATE_ID; // no phone drawn in the hand, and the arm reaches to the camera (HumanoidModelMixin)
            }
            if (rs instanceof LivingEntityRenderState l) {
                float headYaw = Mth.wrapDegrees(player.getYHeadRot() - player.yBodyRot);
                l.bodyRot = 180f + side * (TURN + sway);
                l.yRot = -side * (TURN + sway) * 0.8f + Mth.clamp(-headYaw * 0.3f, -12f, 12f);
                l.xRot = Mth.clamp(player.getXRot() * 0.25f, -10f, 10f) - 6f;
                l.boundingBoxWidth /= l.scale;
                l.boundingBoxHeight /= l.scale;
                l.scale = 1f;
            }
            // eyes a bit above the middle, shoulders at the bottom
            float scale = bw * 1.0f;
            float eye = player.getEyeHeight() / Math.max(0.01f, player.getScale());
            Vector3f translate = new Vector3f(side * TX, eye - 0.12f, 0);
            Quaternionf look = new Quaternionf().rotateX((float) Math.toRadians(TILT + bob));
            gg.entity(rs, scale, translate, new Quaternionf().rotateZ((float) Math.PI).mul(look), look,
                0, 0, bw, bh);

            PhoneGui.renderer(gameRenderer).render();
            state.reset();

            CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
            enc.copyTextureToTexture(main.getColorTexture(), target.getColorTexture(), 0, 0, 0, 0, main.height - ph, pw, ph);
            enc.clearColorAndDepthTextures(main.getColorTexture(), new org.joml.Vector4f(0f, 0f, 0f, 0f), main.getDepthTexture(), 1.0);
        } catch (Throwable t) {
            if (!warned) { warned = true; System.err.println("[phone] selfie failed: " + t); t.printStackTrace(); }
        }
    }

    private static void ensure(int w, int h) {
        if (target != null && target.width == w && target.height == h) return;
        if (target != null) target.destroyBuffers();
        target = new TextureTarget("Phone selfie", w, h, com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, null);
        if (tex == null) {
            tex = new Tex();
            Minecraft.getInstance().getTextureManager().register(ID, tex);
        }
        tex.point(target);
    }

    /** shows the selfie target's colour texture under {@link #ID} */
    private static final class Tex extends AbstractTexture {
        void point(RenderTarget t) {
            texture = t.getColorTexture();
            textureView = t.getColorTextureView();
            sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        }

        @Override
        public void close() {
            // the render target owns the texture
            texture = null;
            textureView = null;
        }
    }
}
