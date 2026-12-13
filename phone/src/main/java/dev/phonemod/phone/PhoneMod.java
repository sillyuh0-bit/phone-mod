package dev.phonemod.phone;

import dev.phonemod.phone.render.PhoneHand;

import com.mojang.blaze3d.platform.InputConstants;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.apps.*;
import dev.phonemod.phone.call.CallManager;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.media.ViewCapture;
import dev.phonemod.phone.net.Net;
import dev.phonemod.phone.net.RelayClient;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.PhoneRenderer;
import dev.phonemod.phone.ui.PhoneScreen;
import dev.phonemod.phone.ui.Theme;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import dev.phonemod.phone.net.PhoneSeen;
import dev.phonemod.phone.render.PhoneLayer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.UUID;

public final class PhoneMod implements ClientModInitializer {
    public static KeyMapping PHONE_KEY, USE_KEY, CURSOR_KEY, POINTER_KEY, LANDSCAPE_KEY, SHOT_KEY, RECORD_KEY;
    private static final int[] HELD_KEYS = {com.mojang.blaze3d.platform.InputConstants.KEY_LEFT, com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT, com.mojang.blaze3d.platform.InputConstants.KEY_UP, com.mojang.blaze3d.platform.InputConstants.KEY_DOWN};
    private static final boolean[] heldDown = new boolean[HELD_KEYS.length];
    private static int statusTimer;

    @Override
    public void onInitializeClient() {
        if (Boolean.getBoolean("phone.disable")) return; // only used by the CI comparison run
        KeyMapping.Category cat = KeyMapping.Category.register(Ids.of("phone"));
        PHONE_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phone.toggle", InputConstants.Type.KEYBOARD, com.mojang.blaze3d.platform.InputConstants.KEY_K, cat));
        USE_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phone.use", InputConstants.Type.KEYBOARD, com.mojang.blaze3d.platform.InputConstants.KEY_J, cat));
        CURSOR_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phone.cursor", InputConstants.Type.KEYBOARD, com.mojang.blaze3d.platform.InputConstants.KEY_LALT, cat));
        POINTER_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phone.pointer", InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), cat));
        LANDSCAPE_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phone.landscape", InputConstants.Type.KEYBOARD, com.mojang.blaze3d.platform.InputConstants.KEY_O, cat));
        SHOT_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phone.screenshot", InputConstants.Type.KEYBOARD, com.mojang.blaze3d.platform.InputConstants.KEY_F6, cat));
        RECORD_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.phone.record", InputConstants.Type.KEYBOARD, com.mojang.blaze3d.platform.InputConstants.KEY_F7, cat));

        Phone p = Phone.get();
        p.register(new PhoneApp(false), false);
        p.register(new MessagesApp(), false);
        p.register(new CameraApp(), false);
        p.register(new SettingsApp(), false);
        p.register(new PhoneApp(true), false);
        p.register(new ContactsApp(), false);
        p.register(new PhotosApp(), false);
        p.register(new AppStoreApp(), false);
        p.register(new dev.phonemod.phone.apps.ClockApp(), false);
        p.register(new dev.phonemod.phone.apps.WeatherApp(), false);
        p.register(new dev.phonemod.phone.apps.NotesApp(), false);
        p.register(new dev.phonemod.phone.apps.MusicApp(), false);
        p.register(new dev.phonemod.phone.apps.GramApp(), false);
        p.register(new dev.phonemod.phone.apps.SnapApp(), false);
        p.register(new dev.phonemod.phone.apps.VideosApp(), false);
        p.register(new dev.phonemod.phone.apps.MapsApp(), false);
        p.register(new dev.phonemod.phone.apps.DiscordApp(), false);

        RelayClient.get().setListener(f -> { PhoneSeen.handle(f); dev.phonemod.phone.net.Nearby.handle(f); Net.handle(f); });
        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> RelayClient.get().start());
        ClientTickEvents.END_CLIENT_TICK.register(PhoneMod::tick);

        HudElementRegistry.addLast(Ids.of("phone"), g -> renderHud(g, dev.phonemod.phone.render.PhoneScreenTexture.delta));
        // no crosshair over the phone while you're using it with the mouse
        HudElementRegistry.replaceElement(net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements.CROSSHAIR, old -> g -> {
            if (!(Minecraft.getInstance().gui.screen() instanceof dev.phonemod.phone.ui.PhoneScreen)) old.extractRenderState(g);
        });
        AutoTest.init();

        // a phone in the hand of every player who has theirs out
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof AvatarRenderer<?> avatar) registerLayer(helper, avatar);
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void registerLayer(LivingEntityRenderLayerRegistrationCallback.RegistrationHelper helper, AvatarRenderer<?> avatar) {
        helper.register(new PhoneLayer((RenderLayerParent) avatar));
    }

    private static int lastHurt;

    private static void tick(Minecraft mc) {
        Phone phone = Phone.get();
        dev.phonemod.phone.apps.ClockApp.globalTick();
        dev.phonemod.phone.render.Flashlight.tick();
        dev.phonemod.phone.media.MusicPlayer.tick();
        dev.phonemod.phone.data.Battery.tick();
        // getting hit makes you drop the phone back in your pocket (can be turned off in Settings)
        if (mc.player != null) {
            int hurt = mc.player.hurtTime;
            if (hurt > lastHurt && phone.mode() != Phone.Mode.AWAY && dev.phonemod.phone.data.Settings.get().putAwayWhenHit) phone.putAway();
            lastHurt = hurt;
        }
        while (PHONE_KEY.consumeClick()) {
            if (phone.mode() == Phone.Mode.AWAY) phone.takeOut(); else phone.putAway();
        }
        while (SHOT_KEY.consumeClick()) dev.phonemod.phone.media.PhoneCapture.screenshot(0);
        while (RECORD_KEY.consumeClick()) { if (Phone.get().visible()) dev.phonemod.phone.media.PhoneCapture.toggleRecording(); }
        while (LANDSCAPE_KEY.consumeClick()) {
            if (phone.mode() != Phone.Mode.AWAY) phone.toggleLandscape();
        }
        while (POINTER_KEY.consumeClick()) {
            var st = dev.phonemod.phone.data.Settings.get();
            st.secondCursor = !st.secondCursor;
            st.save();
        }
        while (CURSOR_KEY.consumeClick()) {
            if (phone.mode() != Phone.Mode.AWAY) phone.cursor();
        }
        while (USE_KEY.consumeClick()) {
            if (CallManager.get().state() == CallManager.State.INCOMING) {
                CallManager.get().answer();
            } else {
                phone.focus();
            }
        }

        // arrow keys for games while the phone is just in your hand
        if (phone.mode() == Phone.Mode.HELD && mc.gui.screen() == null) {
            App app = phone.current();
            for (int i = 0; i < HELD_KEYS.length; i++) {
                boolean down = InputConstants.isKeyDown(HELD_KEYS[i]);
                if (down && !heldDown[i] && app.wantsHeldKeys()) app.heldKey(HELD_KEYS[i]);
                heldDown[i] = down;
            }
        }

        CallManager.get().tick();
        phone.tick();
        PhoneSeen.tick();

        if (++statusTimer >= 100) {
            statusTimer = 0;
            String status = null;
            if (Settings.get().shareServer) {
                if (mc.getCurrentServer() != null) status = "Playing on " + mc.getCurrentServer().ip;
                else if (mc.hasSingleplayerServer()) status = "Playing singleplayer";
                else status = "In the menus";
            }
            RelayClient.get().setStatus(status);
        }
    }

    private static void renderHud(GuiGraphicsExtractor g, DeltaTracker delta) {
        Phone phone = Phone.get();
        // looking at yourself in third person with your phone out: the view darkens around the edges
        net.minecraft.client.Minecraft mcv = net.minecraft.client.Minecraft.getInstance();
        if (phone.mode() != Phone.Mode.AWAY && !mcv.options.getCameraType().isFirstPerson()) {
            g.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, Ids.of("textures/ui/vignette.png"), 0, 0, 0, 0,
                g.guiWidth(), g.guiHeight(), 256, 256, 256, 256);
        }
        if (PhoneHand.overlay()) PhoneHand.renderFlat(g, delta == null ? 1f : delta.getGameTimeDeltaPartialTick(false));
        if (phone.mode() == Phone.Mode.AWAY) PhoneRenderer.renderHudBanners(g);
        incomingCallHud(g, g.guiWidth());
    }

    private static long ringShownAt;

    private static void incomingCallHud(GuiGraphicsExtractor gg, int w) {
        CallManager cm = CallManager.get();
        Phone phone = Phone.get();
        var pose = gg.pose();
        long now = System.currentTimeMillis();
        // someone's calling and the phone isn't up: a white banner drops in (like iOS)
        if (cm.state() == CallManager.State.INCOMING && phone.mode() != Phone.Mode.FOCUS) {
            if (ringShownAt == 0) ringShownAt = now;
            float t = Math.min(1f, (now - ringShownAt) / 380f);
            float u = t - 1, e = 1 + 2.2f * u * u * u + 1.2f * u * u;
            int bw = Math.min(250, w - 20), bh = 34;
            pose.pushMatrix();
            pose.translate(w / 2f - bw / 2f, 6 - (1 - e) * 50);
            G g = new G(gg, 1f);
            g.round(0, 0, bw, bh, 17, 0xF8FFFFFF);
            g.faceSquare(UUID.fromString(cm.peer()), cm.peerName(), 7, 5, 24);
            g.text(g.ellipsize(cm.peerName(), bw - 110, 0.9f), 38, 7, 0xFF000000, 0.9f);
            g.text((cm.video() ? "FaceTime Video" : "Phone Call") + " \u00b7 " + USE_KEY.getTranslatedKeyMessage().getString() + " to answer",
                38, 20, 0xFF6E6E73, 0.55f);
            g.circle(bw - 52, bh / 2, 12, 0xFFFF3B30);
            g.image(Ids.of("textures/ui/decline.png"), bw - 59, bh / 2 - 7, 14, 14, 64, 64);
            g.circle(bw - 22, bh / 2, 12, 0xFF34C759);
            g.image(Ids.of(cm.video() ? "textures/ui/camera.png" : "textures/ui/accept.png"), bw - 29, bh / 2 - 7, 14, 14, 64, 64);
            pose.popMatrix();
            return;
        }
        ringShownAt = 0;
        if (phone.mode() != Phone.Mode.AWAY) return;
        // in a call with the phone put away: a green pill at the top of the screen
        boolean live = cm.state() == CallManager.State.ACTIVE || cm.state() == CallManager.State.OUTGOING;
        boolean ended = cm.state() == CallManager.State.ENDED && now - cm.stateSince() < 2200 && cm.peer() != null;
        if (!live && !ended) return;
        String label = ended ? "Call Ended" : cm.state() == CallManager.State.ACTIVE ? fmtDur(cm) : "Calling";
        String name = cm.peerName() == null ? "" : cm.peerName();
        G g = new G(gg, 1f);
        float ts = 0.8f;
        int textW = Math.round(g.width(label + "   " + name, ts, false));
        int pw = textW + 26, ph = 15;
        float a = ended ? Math.max(0f, 1f - Math.max(0, now - cm.stateSince() - 1600) / 600f) : 1f;
        int alpha = Math.round(a * 255);
        int green = ended ? 0xFFFF3B30 : 0xFF34C759;
        int pillC = (alpha << 24) | (ended ? 0xE5484D : 0x2FB24C) & 0xFFFFFF;
        int lineC = (Math.round(alpha * 0.9f) << 24) | (green & 0xFFFFFF);
        int px = w / 2 - pw / 2, py = 4;
        // the lines on both sides
        int lineW = Math.min(110, px - 10);
        if (lineW > 0) {
            g.round(px - lineW - 4, py + ph / 2 - 1, lineW, 3, 1, lineC);
            g.round(px + pw + 4, py + ph / 2 - 1, lineW, 3, 1, lineC);
        }
        g.round(px - 1, py - 1, pw + 2, ph + 2, 8, (alpha << 24) | 0x2E7D3A);
        g.round(px, py, pw, ph, 7, pillC);
        // a dot that gently pulses while the call is live
        float pulse = ended ? 1f : 0.6f + 0.4f * (float) (0.5 + 0.5 * Math.sin(now / 300.0));
        g.circle(px + 9, py + ph / 2, 2, (Math.round(alpha * pulse) << 24) | 0xFFFFFF);
        g.text(label + "   " + name, px + 15, py + 4, (alpha << 24) | 0xFFFFFF, ts);
    }

    private static String fmtDur(CallManager cm) {
        String d = cm.durationText();
        String[] p = d.split(":");
        try { int m = Integer.parseInt(p[0]); return String.format("%02d:%s", m, p[1]); } catch (Exception e) { return d; }
    }
}
