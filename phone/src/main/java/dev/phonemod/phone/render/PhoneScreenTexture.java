package dev.phonemod.phone.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.GpuFormat;
import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.mixin.GameRendererAccessor;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.PhoneRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.resources.Identifier;

/**
 * The phone's live screen. Every frame, before the world is drawn, the phone UI is drawn with the
 * game's own GUI renderer into the corner of the main framebuffer, copied into this texture, and the
 * framebuffer is cleared again so the world draws as normal. The 3D phone in your hand shows this texture.
 */
public final class PhoneScreenTexture {
    private com.mojang.renderpearl.api.textures.GpuTexture texture;
    private com.mojang.renderpearl.api.textures.GpuTextureView textureView;
    private final dev.phonemod.phone.media.TexHandle handle = new dev.phonemod.phone.media.TexHandle();
    /** the frame's timing (26.4's screens don't get it) */
    public static volatile DeltaTracker delta;
    public static final Identifier ID = Ids.of("dyn/phone_screen");
    private static PhoneScreenTexture instance;
    /** true when the copied image is upside down (OpenGL keeps rows bottom-up) */
    public static boolean flipV = true;
    private int w, h;

    private PhoneScreenTexture() {}

    public static PhoneScreenTexture get() {
        if (instance == null) {
            instance = new PhoneScreenTexture();
            instance.handle.register(ID);
        }
        return instance;
    }

    public boolean ready() { return texture != null; }

    /** how much of the texture the picture fills (it's made big once and reused, not remade at every size) */
    public static volatile float uMax = 1f, vMax = 1f;
    /** where the picture's top and bottom rows are in the texture */
    public static volatile float vTop = 1f, vBottom = 0f;
    /** the picture is a landscape one */
    public static volatile boolean sideways;
    private final java.util.ArrayDeque<Object[]> retired = new java.util.ArrayDeque<>();

    private void ensure(int width, int height) {
        // let go of old textures only a few frames later (some drivers still read them for a moment)
        while (!retired.isEmpty() && (int) retired.peek()[2] < frameNo - 3) {
            Object[] r = retired.poll();
            try { ((com.mojang.renderpearl.api.textures.GpuTextureView) r[0]).close(); ((GpuTexture) r[1]).close(); } catch (Throwable ignored) {}
        }
        if (texture == null || w < width || h < height) {
            int nw = Math.max(width, texture == null ? 0 : w), nh = Math.max(height, texture == null ? 0 : h);
            if (texture != null) retired.add(new Object[]{textureView, texture, frameNo});
            var device = RenderSystem.getDevice();
            texture = device.createTexture(() -> "Phone screen", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM, nw, nh, 1, 1);
            textureView = device.createTextureView(texture);
            handle.view = textureView;
            handle.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            w = nw;
            h = nh;
        }
        uMax = width / (float) w;
        vMax = height / (float) h;
    }

    private static int frameNo;

    public static void update(GameRenderer gameRenderer, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        G.layout(Phone.get().landscapeUI());
        if (SelfieView.active()) SelfieView.update(gameRenderer, delta);
        else if (BackView.active()) BackView.update(gameRenderer, delta);
        // with a shader pack and the back camera on, the phone is drawn flat on the HUD instead
        if (!Phone.get().visible() || PhoneHand.overlay()) return;
        try {
            PhoneScreenTexture tex = get();
            boolean perf = dev.phonemod.phone.data.Settings.get().performance;
            // performance mode: a smaller screen image, redrawn every other frame
            frameNo++;
            if (perf && tex.ready() && (frame++ & 1) == 1) return;
            // the phone draws into its own render target at twice the GUI's sharpness (supersampled),
            // not into the game window, so it's crisp however big the window is
            int guiScale0 = mc.getWindow().getGuiScale();
            int p = guiScale0 * SS;
            RenderTarget main = mc.gameRenderer.mainRenderTarget();
            int th0 = Math.min(MAX_H, Math.max(380, main.height) * SS);
            float k = th0 / (float) (G.PH * p);
            int tw = (int) Math.floor(G.W * k * p), th = (int) Math.floor(G.H * k * p);
            if (th < 20 || tw < 20) return;
            int pw = (int) Math.floor(G.PW * k * p), ph = (int) Math.floor(G.PH * k * p);
            int cap = Math.max(Math.max(tw, th), Math.max(pw, ph));
            cap = (cap + 255) / 256 * 256;
            tex.ensure(cap, cap);
            uMax = tw / (float) tex.w;
            vMax = th / (float) tex.h;
            sideways = G.W > G.H;
            RenderTarget target = target(sideways, tw, th);

            CommandEncoder enc = RenderSystem.getDevice().createCommandEncoder();
            enc.clearColorAndDepthTextures(target.getColorTexture(), new org.joml.Vector4f(0f, 0f, 0f, 1f), target.getDepthTexture(), 1.0);
            GameRendererAccessor acc = (GameRendererAccessor) gameRenderer;
            GuiRenderState state = PhoneGui.state();
            state.reset();
            GuiGraphicsExtractor gg = new GuiGraphicsExtractor(mc, state, -1, -1);
            float pt = delta.getGameTimeDeltaPartialTick(false);
            PhoneRenderer.renderScreen(gg, k, PhoneHand.mouseX, PhoneHand.mouseY, pt, false);
            passTarget = target;
            passScale = p;
            // the GUI renderer sizes its picture from the window: make it the phone's target for this draw
            var win = gameRenderer.gameRenderState().windowRenderState;
            int ow = win.width, oh = win.height, os = win.guiScale;
            win.width = target.width;
            win.height = target.height;
            win.guiScale = p;
            try {
                PhoneGui.renderer(gameRenderer).render();
            } finally {
                passTarget = null;
                win.width = ow;
                win.height = oh;
                win.guiScale = os;
            }
            state.reset();

            dev.phonemod.phone.media.PhoneCapture.afterScreen(target);
            enc.copyTextureToTexture(target.getColorTexture(), tex.texture, 0, 0, 0, 0, 0, tw, th);
            vTop = flipV ? th / (float) tex.h : 0;
            vBottom = flipV ? 0 : th / (float) tex.h;
            if (!sideways) dev.phonemod.phone.net.Nearby.afterScreen(tex.texture, tw, th);
        } catch (Throwable t) {
            if (!warned) { warned = true; System.err.println("[phone] screen texture failed: " + t); t.printStackTrace(); }
        }
    }

    private static boolean warned;

    /** how much sharper than the GUI the phone screen is drawn */
    private static final int SS = 2;
    private static final int MAX_H = 2280;
    private static RenderTarget portraitTarget, landscapeTarget;
    private static volatile RenderTarget passTarget;
    private static volatile int passScale = 1;

    /** the render target the GUI renderer should draw into right now (null: the game window as usual) */
    public static RenderTarget passTarget() { return passTarget; }

    public static int passScale() { return passScale; }

    private static RenderTarget target(boolean landscape, int w, int h) {
        RenderTarget t = landscape ? landscapeTarget : portraitTarget;
        if (t == null) {
            t = new com.mojang.blaze3d.pipeline.TextureTarget("Phone screen (" + (landscape ? "landscape" : "portrait") + ")", w, h, com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, com.mojang.renderpearl.api.GpuFormat.D32_FLOAT);
            if (landscape) landscapeTarget = t; else portraitTarget = t;
        } else if (t.width != w || t.height != h) {
            t.resize(w, h);
        }
        return t;
    }

    private static int frame;
}
