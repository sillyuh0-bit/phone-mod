package dev.phonemod.phone;

import dev.phonemod.phone.apps.MessagesApp;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.net.Net;
import dev.phonemod.phone.net.RelayClient;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Only runs when the PHONE_AUTOTEST environment variable is set (used by the build server):
 * opens a test world, uses the phone, saves screenshots to run/phone-autotest and quits.
 */
public final class AutoTest {
    private record Step(String name, Consumer<Minecraft> action, Predicate<Minecraft> until, int ticks, int timeout) {
        int ticksLeft() { return ticks; }
    }

    private static final List<Step> STEPS = new ArrayList<>();
    private static int index = -1, waited, tickCount;
    private static boolean started;
    private static final String BOB = "069a79f4-44e9-4726-a5be-fca90e38aaf5";
    private static final String JEB = "853c80ef-3c37-49fd-aa49-938b674adae6";

    private AutoTest() {}

    public static void init() {
        if (System.getenv("PHONE_AUTOTEST") == null) return;
        log("enabled");
        step(null, mc -> {
            mc.options.renderDistance().set(4);
            // an "old" relay that has moved: it sends the phone on to the real one
            Settings.get().relay = "127.0.0.1:25610";
            Settings.get().caseColor = 0xFFD8202A;
            Settings.get().wallpaper = "w:meadow";
            RelayClient.get().reconnect();
            CreateWorldScreen.openFresh(mc, () -> mc.gui.setScreen(new TitleScreen()));
        }, mc -> mc.gui.screen() instanceof CreateWorldScreen, 40, 20 * 60 * 3);
        step(null, mc -> {
            CreateWorldScreen cws = (CreateWorldScreen) mc.gui.screen();
            var ui = cws.getUiState();
            for (var e : ui.getNormalPresetList())
                if (e.preset() != null && e.preset().is(net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT)) ui.setWorldType(e);
            for (var e : ui.getAltPresetList())
                if (e.preset() != null && e.preset().is(net.minecraft.world.level.levelgen.presets.WorldPresets.FLAT)) ui.setWorldType(e);
            ui.setGameMode(net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.SelectedGameMode.CREATIVE);
            press(cws, "selectWorld.create");
        }, mc -> mc.level != null && mc.player != null && mc.gui.screen() == null, 100, 20 * 60 * 15);
        step("30_world", mc -> { mc.player.setYRot(200); mc.player.setXRot(5); }, null, 20, 0);
        if ("sodium".equals(System.getenv("PHONE_AUTOTEST"))) {
            // a short run with Sodium loaded: the phone, its screen and every camera
            step("S1_held", mc -> { Phone.get().takeOut(); Phone.get().unlock(); Phone.get().goHome(); }, null, 30, 0);
            step("S2_focus", mc -> Phone.get().focus(), null, 25, 0);
            step("S3_camera", mc -> Phone.get().open("camera"), null, 35, 0);
            step("S4_zoom3x", mc -> ((dev.phonemod.phone.apps.CameraApp) Phone.get().current()).setZoom(3), null, 25, 0);
            step("S5_selfie", mc -> { ((dev.phonemod.phone.apps.CameraApp) Phone.get().current()).setZoom(1);
                click(mc, dev.phonemod.phone.ui.G.W - 35, dev.phonemod.phone.ui.G.H - 50); }, null, 40, 0);
            step("S6_third", mc -> { Phone.get().goHome(); mc.gui.setScreen(null); mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT); }, null, 25, 0);
            step(null, mc -> log("sodium run ok, selfie ready=" + dev.phonemod.phone.render.SelfieView.ready()), null, 2, 0);
            ClientTickEvents.END_CLIENT_TICK.register(AutoTest::tick);
            return;
        }
        step(null, mc -> Net.addContact("Notch"), mc -> PhoneData.get().contacts.containsKey(BOB), 40, 600);
        step("31_held_lock", mc -> Phone.get().takeOut(), null, 30, 0);
        step("32_held_home", mc -> { Phone.get().unlock(); Phone.get().goHome(); }, null, 15, 0);
        step(null, mc -> Phone.get().open("messages"), null, 5, 0);
        step("33_held_messages", mc -> MessagesApp.INSTANCE.openThread(BOB), null, 20, 0);
        step(null, mc -> { Settings.get().installed.add("railrunners"); Phone.get().open("railrunners"); }, null, 10, 0);
        step("34_held_railrunners", mc -> Phone.get().current().keyPressed(com.mojang.blaze3d.platform.InputConstants.KEY_UP, 0), null, 40, 0);
        step("35_raising", mc -> { Phone.get().goHome(); Phone.get().focus(); }, null, 3, 0);
        step("36_focus_home", mc -> {}, null, 20, 0);
        step("36d_focus_panel", mc -> { var h = Phone.get().current(); h.mouseClicked(90, 30, 0); h.mouseDragged(90, 120, 0, 80); h.mouseDragged(90, 190, 0, 70); h.mouseReleased(90, 190, 0); }, null, 15, 0);
        step("36d2_dnd_tap", mc -> { var h = Phone.get().current(); h.mouseClicked(90, 128, 0); h.mouseReleased(90, 128, 0); }, null, 8, 0);
        step(null, mc -> { Phone.get().current().back(); dev.phonemod.phone.data.Settings.get().dnd = 0; }, null, 10, 0);
        step(null, mc -> { Phone.get().open("settings"); Phone.get().open("photos"); Phone.get().goHome(); }, null, 15, 0);
        step("36c_switcher", mc -> dev.phonemod.phone.ui.Switcher.show(), null, 15, 0);
        step(null, mc -> dev.phonemod.phone.ui.Switcher.close(null), null, 15, 0);
        step("36e_home_drag", mc -> { var h = Phone.get().current(); h.mouseClicked(40, 120, 0); h.mouseDragged(110, 125, 70, 5); }, null, 2, 0);
        step(null, mc -> Phone.get().current().mouseReleased(110, 125, 0), null, 10, 0);
        step("36a_open_anim", mc -> Phone.get().open("photos"), null, 3, 0);
        step("36a2_close_anim", mc -> Phone.get().goHome(), null, 3, 0);
        step(null, mc -> {}, null, 10, 0);
        // real clicks through the screen's mouse handling, at the dock icons' positions on the 3D phone
        step(null, mc -> Phone.get().goHome(), null, 5, 0);
        step("36b_click_messages", mc -> click(mc, 69, dev.phonemod.phone.ui.G.H - 35), null, 15, 0);
        step(null, mc -> log("after click, open app = " + Phone.get().current().id()), null, 1, 0);
        step(null, mc -> { Phone.get().goHome(); mc.gui.setScreen(null); }, null, 15, 0);
        step(null, mc -> Phone.get().cursor(), null, 10, 0);
        step("36c_cursor_click_settings", mc -> click(mc, 151, dev.phonemod.phone.ui.G.H - 35), null, 15, 0);
        step(null, mc -> log("after cursor click, open app = " + Phone.get().current().id() + ", mode = " + Phone.get().mode()), null, 1, 0);
        step(null, mc -> { Phone.get().goHome(); Phone.get().focus(); }, null, 20, 0);
        step("37_focus_messages", mc -> { Phone.get().open("messages"); MessagesApp.INSTANCE.openThread(BOB); MessagesApp.INSTANCE.openEmoji(); }, null, 25, 0);
        step("37a_typing", mc -> { dev.phonemod.phone.data.PhoneData.get().thread(BOB, null).typingUntil = System.currentTimeMillis() + 5000; MessagesApp.INSTANCE.back(); MessagesApp.INSTANCE.openThread(BOB); }, null, 20, 0);
        step(null, mc -> { dev.phonemod.phone.media.VoiceNotes.LEVELS.addAll(java.util.List.of(0.1f,0.4f,0.8f,0.5f,0.9f,0.3f,0.6f,0.2f,0.7f,0.4f,0.8f,0.3f)); dev.phonemod.phone.media.VoiceNotes.fakeRecording(true); }, null, 6, 0);
        step("37c_voice_rec", mc -> {}, null, 2, 0);
        step(null, mc -> dev.phonemod.phone.media.VoiceNotes.fakeRecording(false), null, 2, 0);
        step("37b_dark_corner", mc -> { Settings.get().darkMode = true; Settings.get().caseColor = 0xFF7B3FE4; Phone.get().goHome(); }, null, 15, 0);
        step(null, mc -> { Settings.get().darkMode = false; Settings.get().caseColor = 0xFFD8202A; }, null, 1, 0);
        step("38_focus_camera", mc -> Phone.get().open("camera"), null, 30, 0);
        step("38a_camera_shot", mc -> Phone.get().current().keyPressed(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, 0), null, 16, 0);
        step("38b_camera_selfie", mc -> click(mc, dev.phonemod.phone.ui.G.W - 35, dev.phonemod.phone.ui.G.H - 50), null, 40, 0);
        step("38w_selfie_wide", mc -> ((dev.phonemod.phone.apps.CameraApp) Phone.get().current()).setZoom(0), null, 20, 0);
        step(null, mc -> ((dev.phonemod.phone.apps.CameraApp) Phone.get().current()).setZoom(1), null, 5, 0);
        step("38t_selfie_turn", mc -> mc.player.setYRot(mc.player.getYRot() + 50), null, 15, 0);
        step(null, mc -> mc.player.setYRot(mc.player.getYRot() - 50), null, 3, 0);
        step("38u_selfie_held", mc -> mc.gui.setScreen(null), null, 25, 0);
        step(null, mc -> Phone.get().focus(), null, 20, 0);
        step("38b1_third_person_ref", mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT), null, 10, 0);
        step(null, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON), null, 5, 0);
        step("38b2_selfie_shot", mc -> Phone.get().current().keyPressed(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE, 0), null, 20, 0);
        step("38b3_portrait", mc -> Phone.get().current().keyPressed(com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT, 0), null, 25, 0);
        step(null, mc -> log("selfie ready = " + dev.phonemod.phone.render.SelfieView.ready()), null, 1, 0);
        step("38c_shaders_back_camera", mc -> { Phone.get().current().keyPressed(com.mojang.blaze3d.platform.InputConstants.KEY_LEFT, 0); Phone.get().current().keyPressed(com.mojang.blaze3d.platform.InputConstants.KEY_LEFT, 0);
            dev.phonemod.phone.render.Shaders.fake = true; }, null, 30, 0);
        step("38d_shaders_held_camera", mc -> mc.gui.setScreen(null), null, 25, 0);
        step("38e_shaders_home", mc -> { Phone.get().goHome(); Phone.get().focus(); }, null, 25, 0);
        step(null, mc -> { dev.phonemod.phone.render.Shaders.fake = false; dev.phonemod.phone.call.CallManager.get().call(BOB, "Notch", true); },
            mc -> dev.phonemod.phone.call.CallManager.get().state() == dev.phonemod.phone.call.CallManager.State.ACTIVE, 20, 600);
        step("38f_facetime_back", mc -> click(mc, dev.phonemod.phone.ui.G.W / 2 + 40, dev.phonemod.phone.ui.G.H - 52), null, 40, 0);
        step("38g_facetime_selfie", mc -> dev.phonemod.phone.call.CallManager.get().flip(), null, 60, 0);
        step(null, mc -> dev.phonemod.phone.call.CallManager.get().hangUp(), null, 50, 0);
        step(null, mc -> Phone.get().open("camera"), null, 5, 0);
        step("39_held_blue", mc -> { Phone.get().goHome(); mc.gui.setScreen(null); Settings.get().caseColor = 0xFF2F5BD3; }, null, 25, 0);
        step("39a_arm_held", mc -> {}, null, 8, 0);
        step("39b_arm_focus", mc -> Phone.get().focus(), null, 20, 0);
        step(null, mc -> mc.gui.setScreen(null), null, 20, 0);
        // ---- 1.8 features ----
        step(null, mc -> { Phone.get().goHome(); Phone.get().focus(); }, null, 20, 0);
        step("50_control_center", mc -> { dev.phonemod.phone.ui.ControlCenter.mouseClicked(150, 5);
            dev.phonemod.phone.ui.ControlCenter.mouseDragged(150, 120); dev.phonemod.phone.ui.ControlCenter.mouseDragged(150, 220);
            dev.phonemod.phone.ui.ControlCenter.mouseReleased(150, 220); }, null, 25, 0);
        step("50b_flashlight", mc -> dev.phonemod.phone.render.Flashlight.toggle(), null, 10, 0);
        step(null, mc -> dev.phonemod.phone.ui.ControlCenter.close(), null, 15, 0);
        step(null, mc -> { mc.gui.setScreen(null); Phone.get().goHome(); dev.phonemod.phone.render.Flashlight.toggle();
            mc.player.connection.sendCommand("time set 18000"); mc.player.setXRot(35); }, null, 40, 0);
        step("50c_night_no_light", mc -> {}, null, 2, 0);
        step("50d_night_flashlight", mc -> dev.phonemod.phone.render.Flashlight.toggle(), null, 40, 0);
        step(null, mc -> { dev.phonemod.phone.render.Flashlight.toggle(); mc.player.connection.sendCommand("time set 1000"); mc.player.setXRot(5); Phone.get().focus(); }, null, 30, 0);
        step("51_notes", mc -> { ((dev.phonemod.phone.apps.NotesApp) Phone.get().app("notes")).demo(); Phone.get().open("notes"); }, null, 25, 0);
        step("52_note_edit", mc -> ((dev.phonemod.phone.apps.NotesApp) Phone.get().app("notes")).openDemo(), null, 20, 0);
        step("53_clock_world", mc -> { Phone.get().goHome(); Phone.get().open("clock"); }, null, 25, 0);
        step("54_clock_alarms", mc -> { dev.phonemod.phone.apps.ClockApp.demo(); ((dev.phonemod.phone.apps.ClockApp) Phone.get().app("clock")).showTab(1); }, null, 15, 0);
        step("55_stopwatch", mc -> ((dev.phonemod.phone.apps.ClockApp) Phone.get().app("clock")).showTab(2), null, 15, 0);
        step("56_timer", mc -> ((dev.phonemod.phone.apps.ClockApp) Phone.get().app("clock")).showTab(3), null, 15, 0);
        step("57_weather", mc -> { Phone.get().goHome(); Phone.get().open("weather"); }, null, 25, 0);
        step("58_photos", mc -> { Phone.get().goHome(); Phone.get().open("photos"); }, null, 25, 0);
        step("59_photo", mc -> ((dev.phonemod.phone.apps.PhotosApp) Phone.get().app("photos")).openFirst(), null, 25, 0);
        step("60_reactions", mc -> {
            Phone.get().goHome(); Phone.get().open("messages"); MessagesApp.INSTANCE.openThread(BOB);
            var t = PhoneData.get().thread(BOB, null);
            if (!t.messages.isEmpty()) {
                var first = t.messages.get(0);
                first.reactions = new java.util.HashMap<>(); first.reactions.put(BOB, "\u2764\uFE0F"); first.reactions.put("me", "\uD83D\uDE02");
                var r = new PhoneData.Message(); r.id = "test-reply"; r.mine = true; r.text = "same lol"; r.ts = System.currentTimeMillis(); r.replyTo = first.id;
                t.messages.add(r);
                MessagesApp.INSTANCE.testReply(first);
            }
        }, null, 30, 0);
        step("61_tapback_menu", mc -> MessagesApp.INSTANCE.testMenu(), null, 15, 0);
        step("62_group", mc -> {
            MessagesApp.INSTANCE.back(); MessagesApp.INSTANCE.back();
            String gid = Net.newGroup("Base Crew", java.util.List.of(BOB, "11111111-2222-3333-4444-555555555555"));
            var t = PhoneData.get().thread(gid, null);
            var a = new PhoneData.Message(); a.id = "g1"; a.from = BOB; a.fromName = "Notch"; a.text = "who has the elytra"; a.ts = System.currentTimeMillis() - 5000; t.messages.add(a);
            var b = new PhoneData.Message(); b.id = "g2"; b.from = "11111111-2222-3333-4444-555555555555"; b.fromName = "Steve"; b.text = "not me"; b.ts = System.currentTimeMillis() - 3000; t.messages.add(b);
            var c = new PhoneData.Message(); c.id = "g3"; c.mine = true; c.text = "me :)"; c.ts = System.currentTimeMillis(); t.messages.add(c);
            MessagesApp.INSTANCE.openThread(gid);
        }, null, 25, 0);
        step("63_messages_list", mc -> MessagesApp.INSTANCE.back(), null, 20, 0);
        step("64_lock_swipe", mc -> { Phone.get().goHome(); Phone.get().lock(); dev.phonemod.phone.apps.LockApp.drag = 120; }, null, 20, 0);
        step(null, mc -> { dev.phonemod.phone.apps.LockApp.drag = 0; Phone.get().unlock(); }, null, 15, 0);
        step("65_settings_quality", mc -> { Phone.get().goHome(); Phone.get().open("settings"); }, null, 20, 0);
        step(null, mc -> { mc.gui.setScreen(null); Phone.get().goHome(); }, null, 10, 0);
        // ---- calls: incoming banner, in-call pill, call ended ----
        step(null, mc -> { mc.gui.setScreen(null); Phone.get().putAway(); }, null, 20, 0);
        step("70_ring_hud", mc -> fakeCall("ring", "c1"), null, 25, 0);
        step("71_ring_phone", mc -> { Phone.get().takeOut(); Phone.get().unlock(); Phone.get().focus(); Phone.get().open(dev.phonemod.phone.apps.CallApp.INSTANCE); }, null, 30, 0);
        step("72_call_active", mc -> { dev.phonemod.phone.call.CallManager.get().answer(); fakeCall("answered", "c1"); }, null, 30, 0);
        step("72b_volume", mc -> click(mc, dev.phonemod.phone.ui.G.W / 2 + 40, dev.phonemod.phone.ui.G.H - 52), null, 15, 0);
        step("72c_f5_cam_off", mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK), null, 15, 0);
        step(null, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON), null, 5, 0);
        step("72d_call_island", mc -> Phone.get().goHome(), null, 15, 0);
        step("73_call_pill", mc -> { mc.gui.setScreen(null); Phone.get().putAway(); }, null, 40, 0);
        step("74_call_ended_pill", mc -> fakeCall("hangup", "c1"), null, 8, 0);
        step(null, mc -> {}, null, 60, 0);
        step(null, mc -> fakeCall("ring", "c2"), null, 10, 0);
        step(null, mc -> { dev.phonemod.phone.call.CallManager.get().answer(); fakeCall("answered", "c2"); }, null, 10, 0);
        step(null, mc -> { Phone.get().takeOut(); Phone.get().focus(); Phone.get().goHome(); Phone.get().open("notes"); }, null, 25, 0);
        step("75_call_ended_screen", mc -> fakeCall("hangup", "c2"), null, 20, 0);
        step(null, mc -> {}, null, 60, 0);
        // ---- performance mode on the phone ----
        step("76_perf_focus", mc -> { Phone.get().goHome(); Phone.get().open("settings"); }, null, 25, 0);
        step("77_perf_held", mc -> mc.gui.setScreen(null), null, 20, 0);
        step(null, mc -> { Phone.get().focus(); Phone.get().goHome(); }, null, 20, 0);
        step(null, mc -> { Phone.get().open("notes"); }, null, 10, 0);
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("weather"); }, null, 10, 0);
        step("78_switcher", mc -> { Phone.get().goHome(); dev.phonemod.phone.ui.Switcher.show(); }, null, 30, 0);
        step("78b_switcher_closing", mc -> dev.phonemod.phone.ui.Switcher.close(Phone.get().recents().size() > 1 ? Phone.get().recents().get(1) : null), null, 4, 0);
        step(null, mc -> {}, null, 20, 0);
        // ---- music ----
        step("100_music_playing", mc -> { Phone.get().focus(); Phone.get().goHome(); Phone.get().open("music");
            ((dev.phonemod.phone.apps.MusicApp) Phone.get().app("music")).testNowPlaying(); }, null, 40, 0);
        step("101_music_library", mc -> Phone.get().back(), null, 25, 0);
        step("102_cc_music", mc -> { dev.phonemod.phone.ui.ControlCenter.mouseClicked(150, 5);
            dev.phonemod.phone.ui.ControlCenter.mouseDragged(150, 220); dev.phonemod.phone.ui.ControlCenter.mouseReleased(150, 220); }, null, 25, 0);
        step(null, mc -> dev.phonemod.phone.ui.ControlCenter.close(), null, 15, 0);
        step("103_lock_music", mc -> { Phone.get().goHome(); Phone.get().lock(); }, null, 25, 0);
        step(null, mc -> { Phone.get().unlock(); dev.phonemod.phone.media.MusicPlayer.stop(); }, null, 15, 0);
        // ---- gram ----
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("gram"); }, null, 20, 0);
        step(null, mc -> { var ph = dev.phonemod.phone.media.Photos.images(); if (!ph.isEmpty()) dev.phonemod.phone.net.GramClient.post(ph.get(0), "golden hour at spawn", false); }, null, 60, 0);
        step(null, mc -> dev.phonemod.phone.net.GramClient.refresh(), null, 60, 0);
        step("104_gram_live", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testFeed(), null, 20, 0);
        step(null, mc -> log("gram feed: following=" + dev.phonemod.phone.net.GramClient.following.size() + " everyone=" + dev.phonemod.phone.net.GramClient.everyone.size()), null, 1, 0);
        step("105_gram_demo", mc -> {
            String me = mc.getUser().getProfileId() == null ? BOB : mc.getUser().getProfileId().toString();
            dev.phonemod.phone.net.GramClient.demo(me, mc.getUser().getName(), BOB, "Notch");
            var ph = dev.phonemod.phone.media.Photos.images();
            if (!ph.isEmpty()) { dev.phonemod.phone.net.GramClient.demoImage("demo0-0000-0000", ph.get(0)); dev.phonemod.phone.net.GramClient.demoImage("demo1-0000-0000", ph.get(ph.size() - 1)); }
            ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testFeed();
        }, null, 20, 0);
        step("106_gram_story", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testStory(), null, 30, 0);
        step("107_gram_profile", mc -> { Phone.get().back(); String me = mc.getUser().getProfileId() == null ? BOB : mc.getUser().getProfileId().toString();
            ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testProfile(me); }, null, 25, 0);
        step("108_gram_post", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testPost(dev.phonemod.phone.net.GramClient.following.get(0)), null, 25, 0);
        // ---- video ----
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("camera"); }, null, 30, 0);
        step(null, mc -> ((dev.phonemod.phone.apps.CameraApp) Phone.get().current()).testVideoMode(), null, 15, 0);
        step(null, mc -> ((dev.phonemod.phone.apps.CameraApp) Phone.get().current()).testRecord(), null, 30, 0);
        step("109_recording", mc -> mc.player.setYRot(mc.player.getYRot() + 40), null, 30, 0);
        step(null, mc -> ((dev.phonemod.phone.apps.CameraApp) Phone.get().current()).testRecord(), null, 40, 0);
        step("110_photos_video", mc -> { Phone.get().goHome(); Phone.get().open("photos"); }, null, 30, 0);
        step("111_video_playing", mc -> ((dev.phonemod.phone.apps.PhotosApp) Phone.get().app("photos")).openFirst(), null, 30, 0);
        step(null, mc -> { Phone.get().back(); Phone.get().goHome(); }, null, 20, 0);
        // ---- videos in Messages and on Instacraft (through the real relay) ----
        step(null, mc -> { var v = firstVideo(); log("video file: " + v); if (v != null) Net.sendVideo(BOB, v); }, null, 80, 0);
        step("112_msg_video", mc -> { Phone.get().open("messages"); MessagesApp.INSTANCE.openThread(BOB);
            var t = PhoneData.get().thread(BOB, null); var lm = t.messages.get(t.messages.size() - 1);
            log("video msg state=" + lm.state + " error=" + lm.error + " video=" + lm.video + " image=" + lm.image); }, null, 30, 0);
        step(null, mc -> { var v = firstVideo(); if (v != null) dev.phonemod.phone.net.GramClient.post(v, "first reel", false); }, null, 100, 0);
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("gram"); dev.phonemod.phone.net.GramClient.refresh(); }, null, 60, 0);
        step(null, mc -> { log("reels: " + dev.phonemod.phone.net.GramClient.reels().size());
            for (var m : PhoneData.get().thread(BOB, null).messages) if (m.videoMs > 0) log("video msg state=" + m.state + " error=" + m.error + " video=" + m.video); }, null, 1, 0);
        step("113_instacraft_feed", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testFeed(), null, 60, 0);
        step("114_reels", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testReels(), null, 80, 0);
        step("115_explore", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testExplore(), null, 30, 0);
        step("116_edit_pfp", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testEdit(), null, 30, 0);
        step("117_new_pfp", mc -> ((dev.phonemod.phone.apps.GramApp) Phone.get().app("gram")).testEditDone(), null, 50, 0);
        step(null, mc -> { Phone.get().goHome(); }, null, 20, 0);
        // ---- landscape ----
        step("80_landscape_photos", mc -> { Phone.get().goHome(); Phone.get().open("photos"); Phone.get().toggleLandscape(); }, null, 30, 0);
        step("81_landscape_photo", mc -> ((dev.phonemod.phone.apps.PhotosApp) Phone.get().app("photos")).openFirst(), null, 25, 0);
        step("82_landscape_notes", mc -> { Phone.get().goHome(); Phone.get().open("notes"); }, null, 30, 0);
        step("83_landscape_held", mc -> mc.gui.setScreen(null), null, 25, 0);
        step("84_landscape_tap", mc -> { Phone.get().focus(); }, null, 25, 0);
        step(null, mc -> { click(mc, 60, 50); }, null, 15, 0);
        step("85_landscape_after_tap", mc -> {}, null, 2, 0);
        step(null, mc -> { Phone.get().toggleLandscape(); }, null, 25, 0);
        step(null, mc -> { mc.gui.setScreen(null); Phone.get().goHome(); }, null, 10, 0);
        // ---- widgets, lock screen editor, the phone's back ----
        step("118_home_widgets", mc -> { Phone.get().focus(); Phone.get().goHome(); Phone.get().home.testDone(); }, null, 30, 0);
        step("119_home_edit", mc -> { var w = Settings.get().homeWidgets; w.clear(); w.addAll(java.util.List.of("music:m", "photos:s", "battery:s", "calendar:m", "clock:s", "weather:s"));
            Phone.get().home.testEdit(); }, null, 30, 0);
        step("120_widget_gallery", mc -> Phone.get().home.testGallery(), null, 25, 0);
        step("121_home_widgets2", mc -> Phone.get().home.testDone(), null, 30, 0);
        step("121b_home_page2", mc -> Phone.get().home.testPage(1), null, 20, 0);
        step(null, mc -> Phone.get().home.testPage(0), null, 5, 0);
        step("122_lock_custom", mc -> { Phone.get().lock(); Phone.get().lock.testCustomize(0); }, null, 25, 0);
        step("123_lock_fonts", mc -> Phone.get().lock.testCustomize(1), null, 25, 0);
        step("124_lock_widget_sheet", mc -> Phone.get().lock.testCustomize(2), null, 25, 0);
        step("125_lock_thin", mc -> { Settings.get().lockFont = 1; Settings.get().lockColor = 0xFFFFD1DC;
            Settings.get().lockWidgets = new java.util.ArrayList<>(java.util.List.of("weather", "battery", "alarm", "date"));
            Phone.get().lock.testDone(); }, null, 25, 0);
        step("125b_lock_tall", mc -> { Settings.get().lockFont = 4; Settings.get().lockColor = 0xFFFFFFFF; }, null, 15, 0);
        step("125c_lock_serif", mc -> Settings.get().lockFont = 5, null, 15, 0);
        step(null, mc -> { Settings.get().lockFont = 0; Phone.get().unlock(); Phone.get().goHome(); }, null, 15, 0);
        // ---- your own ringtones and wallpapers ----
        step(null, mc -> {
            for (String n : new String[]{"tone.mp4", "tone.mp3", "tone.ogg"}) {
                try {
                    Path src = Path.of("..", "testdata", n);
                    Path to = dev.phonemod.phone.media.CustomTones.dir().resolve(n.replace("tone", "My Tone " + n.substring(5, 8).toUpperCase()));
                    Files.copy(src, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    var pcm = dev.phonemod.phone.media.CustomTones.decode(to);
                    log("ringtone " + n + ": " + pcm.rate() + " Hz, " + pcm.channels() + " ch, " + pcm.ms() + " ms");
                } catch (Throwable e) { log("ringtone " + n + " FAILED: " + e); }
            }
            Settings.get().ringtone = "custom:My Tone MP4.mp4";
            Phone.get().unlock(); Phone.get().goHome(); Phone.get().open("settings");
            ((dev.phonemod.phone.apps.SettingsApp) Phone.get().app("settings")).testRingtones();
        }, null, 30, 0);
        step("128_ringtones", mc -> {}, null, 5, 0);
        step("129_contact_tone", mc -> { Settings.get().contactRingtones.put(BOB, "custom:My Tone MP3.mp3"); Phone.get().goHome(); Phone.get().open("contacts");
            ((dev.phonemod.phone.apps.ContactsApp) Phone.get().app("contacts")).testTone(BOB); }, null, 30, 0);
        step("130a_wallpaper_scrolled", mc -> { Phone.get().goHome(); Phone.get().open("settings");
            ((dev.phonemod.phone.apps.SettingsApp) Phone.get().app("settings")).testWallpaper(30); }, null, 30, 0);
        step("130_wallpaper_crop", mc -> { Phone.get().goHome(); Phone.get().open("settings"); var ph = dev.phonemod.phone.media.Photos.images();
            if (!ph.isEmpty()) ((dev.phonemod.phone.apps.SettingsApp) Phone.get().app("settings")).testCrop(ph.get(0)); }, null, 30, 0);
        step(null, mc -> { Settings.get().ringtone = "default"; Phone.get().goHome(); }, null, 10, 0);
        step("131_music_spotify", mc -> { dev.phonemod.phone.media.NowPlaying.testFake(); Phone.get().goHome(); Phone.get().open("music"); }, null, 40, 0);
        step("132_cc_spotify", mc -> { Phone.get().goHome(); dev.phonemod.phone.ui.ControlCenter.mouseClicked(150, 5);
            dev.phonemod.phone.ui.ControlCenter.mouseDragged(150, 120); dev.phonemod.phone.ui.ControlCenter.mouseDragged(150, 220);
            dev.phonemod.phone.ui.ControlCenter.mouseReleased(150, 220); }, null, 25, 0);
        step("133_lock_spotify", mc -> { dev.phonemod.phone.ui.ControlCenter.close(); Phone.get().lock(); }, null, 25, 0);
        step(null, mc -> { Phone.get().unlock(); Phone.get().goHome(); }, null, 5, 0);
        step(null, mc -> {
            // the call voice codec: encode and decode a second of a tone, and check it comes back
            try {
                var enc = new io.github.jaredmdobson.concentus.OpusEncoder(48000, 1, io.github.jaredmdobson.concentus.OpusApplication.OPUS_APPLICATION_VOIP);
                enc.setBitrate(40000);
                enc.setUseInbandFEC(true);
                var dec = new io.github.jaredmdobson.concentus.OpusDecoder(48000, 1);
                int bytes = 0;
                double err = 0, sig = 0;
                short[] in = new short[960], out = new short[960 * 6];
                byte[] pkt = new byte[1275];
                for (int f = 0; f < 50; f++) {
                    for (int i = 0; i < 960; i++) in[i] = (short) (8000 * Math.sin(2 * Math.PI * 440 * (f * 960 + i) / 48000.0));
                    int n = enc.encode(in, 0, 960, pkt, 0, pkt.length);
                    bytes += n;
                    int m = dec.decode(pkt, 0, n, out, 0, 960 * 6, false);
                    if (f > 10) for (int i = 0; i < m; i++) { sig += in[i] * (double) in[i]; }
                    if (f > 10) { double e = 0; for (int i = 0; i < m; i++) e += out[i] * (double) out[i]; err += e; }
                }
                int plc = dec.decode(null, 0, 0, out, 0, 960, false);
                log("opus: " + bytes * 8 / 1000 + " kbit/s, energy in/out " + Math.round(Math.sqrt(sig)) + "/" + Math.round(Math.sqrt(err)) + ", concealment " + plc + " samples");
            } catch (Throwable e) { log("opus FAILED: " + e); }
        }, null, 1, 0);
        // ---- clearing notifications ----
        step(null, mc -> { Phone.get().lock(); Phone.get().notify("Bob", "first one", null, "messages", null);
            Phone.get().notify("Alice", "second one", null, "messages", null); Phone.get().notify("Settings", "third one", null, "settings", null); }, null, 30, 0);
        step("134_lock_notifs", mc -> log("notifications: " + Phone.get().lock.notificationCount()), null, 10, 0);
        step(null, mc -> Phone.get().lock.testSwipeFirst(), null, 8, 0);
        step("135_notif_swiped", mc -> log("after swipe: " + Phone.get().lock.notificationCount()), null, 20, 0);
        step(null, mc -> Phone.get().lock.testClearAll(), null, 25, 0);
        step("136_notif_cleared", mc -> log("after clear all: " + Phone.get().lock.notificationCount()), null, 10, 0);
        step(null, mc -> { Phone.get().unlock(); Phone.get().goHome(); }, null, 10, 0);
        // ---- trimming and sending videos ----
        step(null, mc -> { Phone.get().open("photos"); ((dev.phonemod.phone.apps.PhotosApp) Phone.get().app("photos")).openFirst(); }, null, 30, 0);
        step("137_video_trim", mc -> ((dev.phonemod.phone.apps.PhotosApp) Phone.get().app("photos")).testTrim(), null, 25, 0);
        step(null, mc -> {
            var v = firstVideo();
            try {
                var c = dev.phonemod.phone.media.Video.read(v);
                var t = dev.phonemod.phone.media.Video.trim(v, c.ms() / 4, c.ms() * 3 / 4);
                var c2 = dev.phonemod.phone.media.Video.read(t);
                log("trim: " + c.frames().size() + " frames " + c.ms() + "ms -> " + c2.frames().size() + " frames " + c2.ms() + "ms");
                long size = java.nio.file.Files.size(v);
                byte[] small = dev.phonemod.phone.media.Video.forSending(v, size / 3);
                log("send size: " + size + " -> " + small.length + " (limit " + size / 3 + ") playable=" + (dev.phonemod.phone.media.Video.read(t) != null));
            } catch (Throwable e) { log("trim FAILED: " + e); }
        }, null, 20, 0);
        step(null, mc -> { Phone.get().back(); Phone.get().goHome(); Phone.get().open("camera"); }, null, 40, 0);
        step("138_camera_lens", mc -> {}, null, 10, 0);
        // ---- Snapcraft (through the real relay; Bob opens the snap and snaps back) ----
        step("140_snap_camera", mc -> { Phone.get().goHome(); Phone.get().open("snap"); }, null, 40, 0);
        step(null, mc -> dev.phonemod.phone.apps.SnapApp.INSTANCE.testSnap(), null, 30, 0);
        step("141_snap_preview", mc -> dev.phonemod.phone.apps.SnapApp.INSTANCE.testCaption("gg ez"), null, 15, 0);
        step("142_snap_send", mc -> dev.phonemod.phone.apps.SnapApp.INSTANCE.testSendTo(BOB, true), null, 15, 0);
        step(null, mc -> dev.phonemod.phone.apps.SnapApp.INSTANCE.testSendNow(), null, 100, 0);
        step("143_snap_chat", mc -> { dev.phonemod.phone.net.SnapClient.refresh(); log("snap: " + dev.phonemod.phone.apps.SnapApp.INSTANCE.testState()); }, null, 30, 0);
        step(null, mc -> { log("snap after refresh: " + dev.phonemod.phone.apps.SnapApp.INSTANCE.testState()); dev.phonemod.phone.apps.SnapApp.INSTANCE.testOpenFirst(); }, null, 40, 0);
        step("144_snap_view", mc -> {}, null, 5, 0);
        step("145_snap_stories", mc -> dev.phonemod.phone.apps.SnapApp.INSTANCE.testShow("stories"), null, 30, 0);
        step(null, mc -> dev.phonemod.phone.apps.SnapApp.INSTANCE.testShow("chat"), null, 30, 0);
        step("146_snap_streak", mc -> { dev.phonemod.phone.net.SnapClient.streaks.put(BOB, 100);
            dev.phonemod.phone.net.SnapClient.streakEnds.put(BOB, System.currentTimeMillis() + 3_600_000L); }, null, 3, 0);
        step(null, mc -> { log("snap end: " + dev.phonemod.phone.apps.SnapApp.INSTANCE.testState()); dev.phonemod.phone.apps.SnapApp.INSTANCE.testShow("camera"); Phone.get().goHome(); }, null, 15, 0);
        // ---- Instacraft: filters, carousel, sharing, DMs, activity, bio, highlights ----
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("gram"); }, null, 20, 0);
        step("147_gram_filters", mc -> dev.phonemod.phone.apps.GramApp.INSTANCE.testMultiPick(), null, 40, 0);
        step(null, mc -> dev.phonemod.phone.apps.GramApp.INSTANCE.testPostMulti(), null, 80, 0);
        step("148_gram_carousel", mc -> { dev.phonemod.phone.net.GramClient.refresh(); dev.phonemod.phone.apps.GramApp.INSTANCE.testFeed();
            for (var gp : dev.phonemod.phone.net.GramClient.following) log("gram post " + gp.id + " pics=" + gp.pics); }, null, 40, 0);
        step("149_gram_share", mc -> { var f = dev.phonemod.phone.net.GramClient.following; if (!f.isEmpty()) dev.phonemod.phone.apps.GramApp.INSTANCE.testShare(f.get(0)); }, null, 20, 0);
        step(null, mc -> { var f = dev.phonemod.phone.net.GramClient.following; if (!f.isEmpty()) dev.phonemod.phone.net.GramClient.share(f.get(0), BOB);
            dev.phonemod.phone.apps.GramApp.INSTANCE.testCloseShare(); }, null, 60, 0);
        step("150_gram_dm", mc -> dev.phonemod.phone.apps.GramApp.INSTANCE.testDm(BOB), null, 30, 0);
        step(null, mc -> { var f = dev.phonemod.phone.net.GramClient.following; if (!f.isEmpty()) { dev.phonemod.phone.apps.GramApp.INSTANCE.testPost(f.get(0)); dev.phonemod.phone.net.GramClient.open(f.get(0)); } }, null, 30, 0);
        step(null, mc -> { var f = dev.phonemod.phone.net.GramClient.following;
            if (!f.isEmpty()) { var p = dev.phonemod.phone.net.GramClient.posts.get(f.get(0).id);
                if (p != null && p.all != null && !p.all.isEmpty()) { dev.phonemod.phone.net.GramClient.likeComment(p, p.all.get(0), true); dev.phonemod.phone.net.GramClient.comment(p, "thank you!", p.all.get(0).id); }
                log("comments: " + (p == null || p.all == null ? -1 : p.all.size())); } }, null, 30, 0);
        step("150b_gram_comments", mc -> { var f = dev.phonemod.phone.net.GramClient.following; if (!f.isEmpty()) dev.phonemod.phone.net.GramClient.open(f.get(0)); }, null, 30, 0);
        // pin a comment to the top of my post, then the Discord app and role tags
        step(null, mc -> { var f = dev.phonemod.phone.net.GramClient.following;
            if (!f.isEmpty()) { var p = dev.phonemod.phone.net.GramClient.posts.get(f.get(0).id);
                if (p != null && p.all != null) for (var c : p.all) if (c.replyTo == null && !c.by.equals(Net.me())) { dev.phonemod.phone.net.GramClient.pinComment(p, c); break; } } }, null, 20, 0);
        step(null, mc -> { var f = dev.phonemod.phone.net.GramClient.following; if (!f.isEmpty()) dev.phonemod.phone.net.GramClient.open(f.get(0)); }, null, 30, 0);
        step("150c_gram_pinned", mc -> { var f = dev.phonemod.phone.net.GramClient.following; var p = f.isEmpty() ? null : dev.phonemod.phone.net.GramClient.posts.get(f.get(0).id);
            log("pinned: " + (p == null ? null : p.pinned) + " roles bob=" + dev.phonemod.phone.net.Roles.of(BOB).size() + " jeb=" + dev.phonemod.phone.net.Roles.of(JEB).size() + " discord=" + dev.phonemod.phone.net.Roles.discord + " relay=" + Settings.get().relay); }, null, 10, 0);
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("discord"); }, null, 100, 0);
        step("150d_discord", mc -> {}, null, 5, 0);
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("contacts"); var a = Phone.get().app("contacts"); for (int i = 0; i < 4; i++) a.back(); }, null, 30, 0);
        step("150e_contacts_roles", mc -> {}, null, 5, 0);
        step(null, mc -> ((dev.phonemod.phone.apps.ContactsApp) Phone.get().app("contacts")).showPerson(BOB), null, 20, 0);
        step("150f_contact_role", mc -> {}, null, 5, 0);
        step(null, mc -> { var a = Phone.get().app("contacts"); a.back(); }, null, 5, 0);
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("gram"); }, null, 20, 0);
        step(null, mc -> dev.phonemod.phone.apps.GramApp.INSTANCE.testActivity(), null, 30, 0);
        step("151_gram_activity", mc -> log("gram activity: " + dev.phonemod.phone.net.GramClient.activity.size()), null, 10, 0);
        step(null, mc -> {}, null, 200, 0); // the relay's wait between posts
        step(null, mc -> { dev.phonemod.phone.net.GramClient.setBio("building the best base on the smp"); var ph = dev.phonemod.phone.media.Photos.images();
            if (!ph.isEmpty()) dev.phonemod.phone.net.GramClient.post(ph.get(0), "", true); }, null, 60, 0);
        step(null, mc -> { dev.phonemod.phone.net.GramClient.refresh(); }, null, 30, 0);
        step(null, mc -> { for (var su : dev.phonemod.phone.net.GramClient.stories) if (su.uuid.equals(Net.me())) dev.phonemod.phone.net.GramClient.addHighlight(su.items.get(0), "SMP");
            dev.phonemod.phone.apps.GramApp.INSTANCE.testProfile(Net.me()); }, null, 40, 0);
        step("152_gram_profile", mc -> { var pr = dev.phonemod.phone.net.GramClient.profiles.get(Net.me()); log("gram bio=" + (pr == null ? null : pr.bio) + " highlights=" + (pr == null ? -1 : pr.highlights.size())); }, null, 10, 0);
        step(null, mc -> { dev.phonemod.phone.apps.GramApp.INSTANCE.testFeed(); Phone.get().goHome(); }, null, 10, 0);
        // ---- screenshot and screen recording of the phone ----
        step(null, mc -> { Phone.get().goHome(); dev.phonemod.phone.ui.ControlCenter.mouseClicked(150, 5);
            dev.phonemod.phone.ui.ControlCenter.mouseDragged(150, 120); dev.phonemod.phone.ui.ControlCenter.mouseDragged(150, 220);
            dev.phonemod.phone.ui.ControlCenter.mouseReleased(150, 220); }, null, 25, 0);
        step("153_cc_capture", mc -> {}, null, 5, 0);
        step(null, mc -> { dev.phonemod.phone.ui.ControlCenter.close(); dev.phonemod.phone.media.PhoneCapture.screenshot(0); }, null, 6, 0);
        step("154_screenshot", mc -> {}, null, 30, 0);
        step(null, mc -> { log("phone screenshot: " + dev.phonemod.phone.media.PhoneCapture.lastShot()); dev.phonemod.phone.media.PhoneCapture.toggleRecording(); Phone.get().open("weather"); }, null, 40, 0);
        step("155_recording", mc -> Phone.get().goHome(), null, 30, 0);
        step(null, mc -> dev.phonemod.phone.media.PhoneCapture.toggleRecording(), null, 60, 0);
        step(null, mc -> { var v = firstVideo(); log("screen recording: " + v + " frames=" + (v == null ? -1 : safeFrames(v)) + " fps=" + mc.getFps()); }, null, 5, 0);
        step(null, mc -> { String gid = Net.newGroup("Squad", java.util.List.of(BOB)); Phone.get().open("messages");
            MessagesApp.INSTANCE.testGroupInfo(gid); }, null, 30, 0);
        step("157_group_info", mc -> {}, null, 5, 0);
        step(null, mc -> Phone.get().goHome(), null, 5, 0);
        // ---- Group FaceTime (Bob, then jeb_ rung in) and screen sharing ----
        step(null, mc -> Net.addContact("jeb_"), mc -> PhoneData.get().contacts.containsKey(JEB), 40, 400);
        step(null, mc -> dev.phonemod.phone.call.CallManager.get().call(BOB, "Notch", true), mc -> dev.phonemod.phone.call.CallManager.get().inCall(), 20, 300);
        step(null, mc -> dev.phonemod.phone.call.CallManager.get().addPerson(JEB, "jeb_"), null, 100, 0);
        step("158_group_facetime", mc -> { var cm = dev.phonemod.phone.call.CallManager.get();
            StringBuilder b = new StringBuilder(); for (var p : cm.peers()) b.append(p.name).append(p.joined ? "+" : "?").append(p.video() != null ? "v " : " ");
            log("group call: " + cm.state() + " peers=" + b + " udp=" + dev.phonemod.phone.net.RelayClient.get().udp() + " fps=" + mc.getFps()); }, null, 10, 0);
        step(null, mc -> dev.phonemod.phone.call.CallManager.get().toggleShare(), null, 40, 0);
        step("159_screen_share", mc -> log("sharing: " + dev.phonemod.phone.call.CallManager.get().sharing()), null, 10, 0);
        step(null, mc -> dev.phonemod.phone.call.CallManager.get().hangUp(), null, 60, 0);
        step(null, mc -> { Phone.get().goHome(); Phone.get().open("maps"); }, null, 80, 0);
        step(null, mc -> { ((dev.phonemod.phone.apps.MapsApp) Phone.get().app("maps")).testAdd("Base");
            log("maps: xaero installed=" + dev.phonemod.phone.map.Waypoints.xaeroInstalled() + " linked=" + dev.phonemod.phone.map.Waypoints.xaero()
                + " problem=" + dev.phonemod.phone.map.Waypoints.problem()); }, null, 20, 0);
        step("160_maps", mc -> log("maps waypoints: " + dev.phonemod.phone.map.Waypoints.all()), null, 5, 0);
        step(null, mc -> Phone.get().goHome(), null, 5, 0);
        step("139_videos", mc -> { Phone.get().goHome(); Phone.get().open("videos"); log("videos: " + dev.phonemod.phone.apps.VideosApp.INSTANCE.testState()); }, null, 30, 0);
        step("139b_videos_typing", mc -> dev.phonemod.phone.apps.VideosApp.INSTANCE.testType("youtube.com/watch?v=abc"), null, 15, 0);
        step(null, mc -> { dev.phonemod.phone.apps.VideosApp.INSTANCE.back(); Phone.get().goHome(); }, null, 10, 0);
        step(null, mc -> Phone.get().goHome(), null, 10, 0);
        step("126_phone_back", mc -> { mc.gui.setScreen(null); dev.phonemod.phone.render.PhoneHand.SHOW_BACK = 180; }, null, 20, 0);
        step("127_phone_back_angle", mc -> dev.phonemod.phone.render.PhoneHand.SHOW_BACK = 145, null, 10, 0);
        step(null, mc -> dev.phonemod.phone.render.PhoneHand.SHOW_BACK = 0, null, 5, 0);
        step("40_look_down", mc -> mc.player.setXRot(50), null, 10, 0);
        step("41_third_person", mc -> { mc.player.setXRot(5); mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT); }, null, 20, 0);
        step("41b_third_person_use", mc -> { mc.player.setYRot(mc.player.getYRot() + 40); Phone.get().focus(); }, null, 20, 0);
        step("41c_use_facing_camera", mc -> dev.phonemod.phone.render.PhoneLayer.UPRIGHT = 90f, null, 8, 0);
        step(null, mc -> dev.phonemod.phone.render.PhoneLayer.UPRIGHT = -90f, null, 1, 0);
        step(null, mc -> mc.gui.setScreen(null), null, 2, 0);
        step(null, mc -> { mc.options.setCameraType(CameraType.FIRST_PERSON); Phone.get().putAway(); Net.sendText(BOB, "ping me"); },
            mc -> !Phone.get().hudBanners().isEmpty(), 8, 400);
        step("42_hud_banner", mc -> {}, null, 2, 0);
        step("43_put_away", mc -> {}, null, 100, 0);
        ClientTickEvents.END_CLIENT_TICK.register(AutoTest::tick);
    }

    private static void step(String shot, Consumer<Minecraft> action, Predicate<Minecraft> until, int ticks, int timeout) {
        STEPS.add(new Step(shot, action, until, ticks, timeout));
    }

    /** a left click at a point on the phone screen, sent through the open screen like a real mouse */
    private static void click(Minecraft mc, double px, double py) {
        double[] g = dev.phonemod.phone.render.PhoneHand.toGui(px, py);
        if (g == null || mc.gui.screen() == null) { log("click: phone not on screen"); return; }
        log("click phone (" + px + "," + py + ") -> gui (" + (int) g[0] + "," + (int) g[1] + ")");
        var ev = new net.minecraft.client.input.MouseButtonEvent(g[0], g[1], new net.minecraft.client.input.MouseButtonInfo(0, 0));
        mc.gui.screen().mouseClicked(ev, false);
        mc.gui.screen().mouseReleased(ev);
    }

    /** presses the button whose label is the given translation key */
    private static void press(net.minecraft.client.gui.screens.Screen screen, String key) {
        for (var child : screen.children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractButton b
                && b.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
                && t.getKey().equals(key)) {
                b.onPress(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, 0, 0, false));
                log("pressed " + key);
                return;
            }
        }
        log("button not found: " + key);
    }

    private static void fakeCall(String type, String id) {
        com.google.gson.JsonObject o = new com.google.gson.JsonObject();
        o.addProperty("t", type);
        o.addProperty("callId", id);
        o.addProperty("from", BOB);
        o.addProperty("fromName", "Notch");
        o.addProperty("video", true);
        dev.phonemod.phone.call.CallManager.get().handle(new dev.phonemod.phone.net.Frames.Frame(o, new byte[0]));
    }

    private static Path firstVideo() {
        for (Path p : dev.phonemod.phone.media.Photos.list()) if (dev.phonemod.phone.media.Video.isVideo(p)) return p;
        return null;
    }

    private static int safeFrames(java.nio.file.Path v) {
        try { return dev.phonemod.phone.media.Video.read(v).frames().size(); } catch (Exception e) { return -2; }
    }

    private static void log(String s) { System.out.println("[phone-autotest] " + s); }

    private static void tick(Minecraft mc) {
        tickCount++;
        if (!started) {
            if (mc.gui.overlay() != null || mc.gui.screen() == null || tickCount < 100) return;
            started = true;
            next(mc);
            return;
        }
        if (index >= STEPS.size()) return;
        Step s = STEPS.get(index);
        waited++;
        if (s.until != null && !s.until.test(mc)) {
            if (waited > s.timeout) { log("timed out at step " + index); finish(mc); }
            return;
        }
        if (s.until != null && s.ticksLeft() > 0) { /* fallthrough to tick wait */ }
        if (waitedAfter < s.ticks) { waitedAfter++; return; }
        if (s.name != null) shot(mc, s.name);
        next(mc);
    }

    private static int waitedAfter;

    private static void next(Minecraft mc) {
        index++;
        waited = 0;
        waitedAfter = 0;
        if (index >= STEPS.size()) { finish(mc); return; }
        Step s = STEPS.get(index);
        log("step " + index + (s.name != null ? " (" + s.name + ")" : ""));
        try { s.action.accept(mc); } catch (Throwable t) { log("step failed: " + t); t.printStackTrace(); }
    }

    private static void shot(Minecraft mc, String name) {
        Path dir = mc.gameDirectory.toPath().resolve("phone-autotest");
        try { Files.createDirectories(dir); } catch (Exception ignored) {}
        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> {
            try { img.writeToFile(dir.resolve(name + ".png")); log("saved " + name); }
            catch (Exception e) { log("save failed " + e); }
            finally { img.close(); }
        });
    }

    private static void finish(Minecraft mc) {
        index = STEPS.size();
        log("done");
        new Thread(() -> {
            try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
            mc.execute(mc::stop);
        }).start();
    }
}
