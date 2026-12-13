package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.PhoneMod;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.Photos;
import dev.phonemod.phone.net.RelayClient;
import dev.phonemod.phone.ui.FilePicker;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.TextField;
import dev.phonemod.phone.ui.Theme;
import dev.phonemod.phone.ui.Wallpapers;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class SettingsApp extends BaseApp {
    private enum Page { MAIN, RELAY, WALLPAPER, CASE, RINGTONE, CROP }

    public static final int[] CASE_COLORS = {
        0xFFD8202A, 0xFF1C1C1E, 0xFFF2F2F2, 0xFF2F5BD3, 0xFF7B3FE4, 0xFF2EA44F,
        0xFFFF7EB6, 0xFFFF9500, 0xFFFFD60A, 0xFF5AC8FA, 0xFF8E5B3B, 0xFF4B0F12
    };

    private Page page = Page.MAIN;
    private final TextField relayField = new TextField("play.example.net:25590");
    private boolean lockTarget;

    public SettingsApp() { super("settings", "Settings"); }

    @Override public boolean typing() { return relayField.focused; }

    @Override
    protected int pageDepth() { return page == Page.MAIN ? 0 : page == Page.CROP ? 2 : 1; }

    @Override
    protected Object pageKey() { return page; }

    @Override
    public boolean back() {
        relayField.focused = false;
        dev.phonemod.phone.Sounds.stop(preview);
        preview = null;
        if (page == Page.CROP) { page = Page.WALLPAPER; return true; }
        if (page != Page.MAIN) { page = Page.MAIN; scroll = scrollTarget = 0; return true; }
        return false;
    }

    @Override
    protected void press(double x, double y) { if (page == Page.RELAY) relayField.click(x, y); }

    @Override public boolean keyPressed(int key, int mods) { return relayField.key(key, mods); }
    @Override public boolean charTyped(char c) { return relayField.chr(c); }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        g.fill(0, 0, G.W, G.H, Theme.bg2());
        switch (page) {
            case MAIN -> drawMain(g);
            case RELAY -> drawRelay(g);
            case WALLPAPER -> drawWallpaper(g);
            case CASE -> drawCase(g);
            case RINGTONE -> drawRingtone(g);
            case CROP -> drawCrop(g);
        }
    }

    // ---------- main list ----------

    private int y;

    private void group(G g, int rows) {
        g.round(10, y, G.W - 20, rows * 22, 8, Theme.card());
    }

    private void row(G g, int i, int rows, String icon, int iconBg, String label, String value, Runnable r) {
        int ry = y + i * 22;
        g.round(16, ry + 4, 14, 14, 3, iconBg);
        if (icon != null) g.image(Ids.of("textures/ui/" + icon + ".png"), 18, ry + 6, 10, 10, 64, 64);
        g.text(label, 36, ry + 7, Theme.text(), 0.7f);
        if (value != null) g.right(g.ellipsize(value, 60, 0.6f) + "  >", G.W - 16, ry + 8, Theme.sub(), 0.6f);
        if (i < rows - 1) g.hline(36, ry + 21, G.W - 46, Theme.line());
        if (r != null) hit(10, Math.max(ry, viewTop), G.W - 20, 22, r);
    }

    private final java.util.Map<String, Float> knobs = new java.util.HashMap<>();

    private void toggleRow(G g, int i, int rows, String icon, int iconBg, String label, Supplier<Boolean> get, Consumer<Boolean> set) {
        row(g, i, rows, icon, iconBg, label, null, () -> {
            set.accept(!get.get());
            Settings.get().save();
            dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TOGGLE);
        });
        int ry = y + i * 22;
        boolean on = get.get();
        // the knob slides and the track fades between grey and green
        float a = knobs.getOrDefault(label, on ? 1f : 0f);
        a += ((on ? 1f : 0f) - a) * 0.3f;
        if (Math.abs((on ? 1f : 0f) - a) < 0.01f) a = on ? 1f : 0f;
        knobs.put(label, a);
        g.round(G.W - 40, ry + 5, 24, 13, 7, Theme.line());
        if (a > 0) g.round(G.W - 40, ry + 5, 24, 13, 7, ((int) (a * 255) << 24) | (Theme.GREEN & 0xFFFFFF));
        g.circle(Math.round(G.W - 34 + 12 * a), ry + 11, 5, 0xFFFFFFFF);
    }

    private void stepRow(G g, int i, int rows, String icon, int iconBg, String label, String value, Runnable minus, Runnable plus) {
        row(g, i, rows, icon, iconBg, label, null, null);
        int ry = y + i * 22;
        g.round(G.W - 70, ry + 4, 14, 14, 4, Theme.field());
        g.center("-", G.W - 63, ry + 7, Theme.BLUE, 0.8f);
        g.center(value, G.W - 43, ry + 8, Theme.sub(), 0.6f);
        g.round(G.W - 30, ry + 4, 14, 14, 4, Theme.field());
        g.center("+", G.W - 23, ry + 7, Theme.BLUE, 0.8f);
        hit(G.W - 72, Math.max(ry, viewTop), 18, 22, () -> { minus.run(); Settings.get().save(); });
        hit(G.W - 32, Math.max(ry, viewTop), 18, 22, () -> { plus.run(); Settings.get().save(); });
    }

    private void drawMain(G g) {
        Settings s = Settings.get();
        viewTop = App.STATUS + 30;
        viewBottom = G.H - 6;
        y = viewTop + 6 - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);

        // profile card
        var user = net.minecraft.client.Minecraft.getInstance().getUser();
        g.round(10, y, G.W - 20, 38, 8, Theme.card());
        g.face(user.getProfileId(), user.getName(), 16, y + 5, 28);
        g.text(user.getName(), 50, y + 9, Theme.text(), 0.85f);
        RelayClient rc = RelayClient.get();
        g.text(g.ellipsize(rc.stateText(), G.W - 70, 0.55f), 50, y + 21, rc.connected() ? Theme.GREEN : Theme.RED, 0.55f);
        y += 46;

        group(g, 2);
        row(g, 0, 2, "wifi", Theme.BLUE, "Relay Server", s.relay.isEmpty() ? "Not set" : s.relay, () -> {
            page = Page.RELAY; relayField.text = Settings.get().relay; relayField.focused = true;
        });
        toggleRow(g, 1, 2, "globe", 0xFF34C759, "Share my server", () -> s.shareServer, v -> s.shareServer = v);
        y += 2 * 22 + 10;

        group(g, 4);
        row(g, 0, 4, "wallpaper", 0xFF32ADE6, "Wallpaper", null, () -> { page = Page.WALLPAPER; lockTarget = false; scroll = scrollTarget = 0; });
        row(g, 1, 4, "case", PhoneModCase(s), "Phone Case", null, () -> { page = Page.CASE; scroll = scrollTarget = 0; });
        toggleRow(g, 2, 4, "moon", 0xFF5856D6, "Dark Mode", () -> s.darkMode, v -> s.darkMode = v);
        toggleRow(g, 3, 4, "clock", 0xFF8E8E93, "24-Hour Time", () -> s.use24h, v -> s.use24h = v);
        y += 4 * 22 + 10;

        group(g, 3);
        toggleRow(g, 0, 3, "lock", 0xFF8E8E93, "Lock Screen", () -> s.lockScreen, v -> s.lockScreen = v);
        toggleRow(g, 1, 3, "hand", 0xFFFF9500, "Hold in right hand", () -> s.rightHand, v -> s.rightHand = v);
        stepRow(g, 2, 3, "size", 0xFFFF9500, "Size", Math.round(s.heldSize * 100) + "%",
            () -> s.heldSize = Math.max(0.6f, s.heldSize - 0.1f), () -> s.heldSize = Math.min(1.6f, s.heldSize + 0.1f));
        y += 3 * 22 + 10;

        group(g, 9);
        toggleRow(g, 0, 9, "bell", Theme.RED, "Notify when put away", () -> s.notifyWhenAway, v -> s.notifyWhenAway = v);
        toggleRow(g, 1, 9, "sound", 0xFFFF2D55, "Sounds", () -> s.sounds, v -> s.sounds = v);
        toggleRow(g, 3, 9, "sound", 0xFF8E8E93, "Keyboard Clicks", () -> s.keyClicks, v -> s.keyClicks = v);
        row(g, 4, 9, "bell", 0xFFFF2D55, "Ringtone", dev.phonemod.phone.Sounds.ringtoneName(s.ringtone), () -> { page = Page.RINGTONE; scroll = scrollTarget = 0; });
        row(g, 5, 9, "moon", 0xFF5E5CE6, "Do Not Disturb", switch (s.dnd) { case 1 -> "Muffled"; case 2 -> "Silent"; default -> "Off"; }, () -> {
            s.dnd = (s.dnd + 1) % 3; Settings.get().save(); dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TOGGLE);
        });
        toggleRow(g, 6, 9, "bell", 0xFFFF9500, "Put Away When Hit", () -> s.putAwayWhenHit, v -> s.putAwayWhenHit = v);
        stepRow(g, 2, 9, "speaker", 0xFF34C759, "Call Volume", Math.round(s.callVolume * 100) + "%",
            () -> s.callVolume = Math.max(0.2f, s.callVolume - 0.1f), () -> s.callVolume = Math.min(3f, s.callVolume + 0.1f));
        row(g, 7, 9, "camera", 0xFF8E8E93, "Camera Quality", new String[]{"Low", "Medium", "High"}[s.camQ()], () -> {
            s.cameraQuality = (s.camQ() + 2) % 3; Settings.get().save(); dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TOGGLE);
        });
        row(g, 8, 9, "camera", 0xFF34C759, "FaceTime Video", new String[]{"Data Saver", "Standard", "HD"}[s.callQ()], () -> {
            s.callVideoQuality = (s.callQ() + 2) % 3; Settings.get().save(); dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TOGGLE);
        });
        y += 9 * 22 + 10;

        g.text("Take out / put away: " + PhoneMod.PHONE_KEY.getTranslatedKeyMessage().getString(), 16, y, Theme.sub(), 0.55f);
        g.text("Use phone (cursor): " + PhoneMod.USE_KEY.getTranslatedKeyMessage().getString(), 16, y + 9, Theme.sub(), 0.55f);
        g.text("Mouse without raising: " + PhoneMod.CURSOR_KEY.getTranslatedKeyMessage().getString(), 16, y + 18, Theme.sub(), 0.55f);
        g.text("Back: Backspace or right-click.  Home: H", 16, y + 27, Theme.sub(), 0.55f);
        g.text("Voice in calls: " + (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("voicechat")
            ? "Simple Voice Chat mic" : "your default mic"), 16, y + 36, Theme.sub(), 0.55f);
        y += 49;
        contentHeight = y + (int) scroll - viewTop;
        g.unclip();

        g.fill(0, 0, G.W, viewTop, Theme.bg2());
        g.text("Settings", 12, App.STATUS + 6, Theme.text(), 1.6f);
    }

    private net.minecraft.client.resources.sounds.SoundInstance preview;

    @Override
    public void onClose() { dev.phonemod.phone.Sounds.stop(preview); preview = null; }

    private void drawRingtone(G g) {
        bar(g, "Ringtone", "Settings", () -> { dev.phonemod.phone.Sounds.stop(preview); preview = null; page = Page.MAIN; scroll = scrollTarget = 0; });
        viewTop = App.STATUS + 24;
        viewBottom = G.H - 6;
        int yy = viewTop + 8 - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        Settings s = Settings.get();
        // your own sounds
        g.text("YOUR RINGTONES", 16, yy, Theme.sub(), 0.45f);
        yy += 10;
        List<Path> mine = dev.phonemod.phone.media.CustomTones.list();
        int rows = mine.size() + 2;
        g.round(10, yy, G.W - 20, rows * 20, 10, Theme.card());
        for (int i = 0; i < mine.size(); i++) {
            int ry = yy + i * 20;
            String id = dev.phonemod.phone.media.CustomTones.id(mine.get(i));
            boolean on = id.equals(s.ringtone);
            if (on) g.text("\u2713", 18, ry + 6, Theme.BLUE, 0.75f);
            String err = dev.phonemod.phone.media.CustomTones.error(id);
            g.text(g.ellipsize(dev.phonemod.phone.media.CustomTones.name(id), G.W - 70, 0.68f), 30, ry + (err != null ? 3 : 6), Theme.text(), 0.68f);
            if (err != null) g.text(err, 30, ry + 12, Theme.RED, 0.42f);
            else if (preview == dev.phonemod.phone.Sounds.CUSTOM && on && dev.phonemod.phone.Sounds.playing(preview)) MusicApp.bars(g, G.W - 30, ry + 6, Theme.BLUE);
            g.hline(30, ry + 19, G.W - 40, Theme.line());
            hit(10, Math.max(ry, viewTop), G.W - 20, 20, () -> {
                s.ringtone = id;
                s.save();
                dev.phonemod.phone.Sounds.stop(preview);
                preview = dev.phonemod.phone.Sounds.startCustom(id, 0.8f);
            });
        }
        int ry = yy + mine.size() * 20;
        g.text(FilePicker.busy() ? "Choosing..." : "Add a Sound File...", 30, ry + 6, Theme.BLUE, 0.68f);
        g.hline(30, ry + 19, G.W - 40, Theme.line());
        hit(10, Math.max(ry, viewTop), G.W - 20, 20, this::importRingtone);
        ry += 20;
        g.text("Open Ringtones Folder", 30, ry + 6, Theme.BLUE, 0.68f);
        hit(10, Math.max(ry, viewTop), G.W - 20, 20, () -> FilePicker.reveal(dev.phonemod.phone.media.CustomTones.dir()));
        yy += rows * 20 + 4;
        List<String> help = g.wrap(importMsg != null && System.currentTimeMillis() - importMsgAt < 6000 ? importMsg
            : "MP4, M4A, MP3, WAV or OGG. The first 40 seconds play, over and over. Players near you hear the phone's usual ringtone.", G.W - 32, 0.42f);
        for (String l : help) { g.text(l, 16, yy, Theme.sub(), 0.42f); yy += 7; }
        yy += 8;

        g.text("TAP TO HEAR IT. MUSIC DISCS PLAY FROM THE START.", 16, yy, Theme.sub(), 0.45f);
        yy += 10;
        String[][] list = dev.phonemod.phone.Sounds.RINGTONES;
        g.round(10, yy, G.W - 20, list.length * 20, 10, Theme.card());
        for (int i = 0; i < list.length; i++) {
            int y2 = yy + i * 20;
            String id = list[i][0];
            boolean on = id.equals(s.ringtone);
            if (on) g.text("\u2713", 18, y2 + 6, Theme.BLUE, 0.75f);
            g.text(list[i][1], 30, y2 + 6, Theme.text(), 0.68f);
            if (i < list.length - 1) g.hline(30, y2 + 19, G.W - 40, Theme.line());
            hit(10, Math.max(y2, viewTop), G.W - 20, 20, () -> {
                s.ringtone = id;
                s.save();
                dev.phonemod.phone.Sounds.stop(preview);
                preview = dev.phonemod.phone.Sounds.start(dev.phonemod.phone.Sounds.ringtone(id), 1f, 0.8f);
            });
        }
        g.unclip();
        contentHeight = yy + (int) scroll - viewTop + list.length * 20 + 10;
    }

    private void importRingtone() {
        FilePicker.open("Choose a ringtone", new String[]{"*.mp4", "*.m4a", "*.mp3", "*.wav", "*.ogg"}, "Sound (MP4, M4A, MP3, WAV, OGG)", p -> {
            try {
                Path to = dev.phonemod.phone.media.CustomTones.dir().resolve(p.getFileName().toString());
                java.nio.file.Files.copy(p, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                String id = dev.phonemod.phone.media.CustomTones.id(to);
                Settings.get().ringtone = id;
                Settings.get().save();
                dev.phonemod.phone.Sounds.stop(preview);
                preview = dev.phonemod.phone.Sounds.startCustom(id, 0.8f);
            } catch (Exception e) {
                importMsg = "Couldn't copy that file.";
                importMsgAt = System.currentTimeMillis();
            }
        }, () -> {
            importMsg = "Couldn't open a file window. Put sound files in the ringtones folder instead.";
            importMsgAt = System.currentTimeMillis();
            FilePicker.reveal(dev.phonemod.phone.media.CustomTones.dir());
        });
    }

    private static int PhoneModCase(Settings s) { return s.caseColor | 0xFF000000; }

    // ---------- relay ----------

    private void drawRelay(G g) {
        bar(g, "Relay Server", "Settings", null);
        int y = App.STATUS + 34;
        g.text("ADDRESS", 16, y, Theme.sub(), 0.55f);
        relayField.render(g, 10, y + 9, G.W - 20, 18, 0.75f);
        button(g, "Save and connect", 10, y + 34, G.W - 20, 18, Theme.BLUE, 0xFFFFFFFF, () -> {
            Settings.get().relay = relayField.text.trim();
            Settings.get().save();
            relayField.focused = false;
            RelayClient.get().reconnect();
        });
        RelayClient rc = RelayClient.get();
        g.text("Status: " + rc.stateText(), 16, y + 60, rc.connected() ? Theme.GREEN : Theme.sub(), 0.6f);
        int ty = y + 76;
        for (String l : g.wrap("Everyone you want to text or call must use the same relay address. "
            + "It's the relay running on your server's VPS, e.g. play.yourserver.net:25590. "
            + "It works from any Minecraft server or singleplayer.", G.W - 32, 0.55f)) {
            g.text(l, 16, ty, Theme.sub(), 0.55f);
            ty += 8;
        }
    }

    // ---------- wallpaper ----------

    private void drawWallpaper(G g) {
        Settings s = Settings.get();
        viewTop = App.STATUS + 46;
        viewBottom = G.H - 6;
        int cw = (G.W - 20 - 8) / 3, ch = Math.round(cw * 2.1f);
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        int y = viewTop + 4 - (int) scroll;
        // your own pictures
        // scrolls with the page (it used to stay stuck at the top and the wallpapers slid under it)
        g.round(10, y, G.W - 20, 18, 8, Theme.BLUE);
        g.center(FilePicker.busy() ? "Choosing..." : "Import a Picture...", G.W / 2f, y + 5.5f, 0xFFFFFFFF, 0.8f);
        if (y + 18 > viewTop) hit(10, Math.max(y, viewTop), G.W - 20, Math.min(18, y + 18 - viewTop), this::importWallpaper);
        y += 24;
        List<Path> mine = Wallpapers.custom();
        if (!mine.isEmpty()) {
            g.text("YOUR WALLPAPERS", 12, y, Theme.sub(), 0.55f);
            y += 10;
            for (int i = 0; i < mine.size(); i++) {
                int x = 10 + (i % 3) * (cw + 4), yy = y + (i / 3) * (ch + 4);
                Path f = mine.get(i);
                String ref = "f:" + f.getFileName();
                if (yy < viewBottom && yy + ch > viewTop) {
                    Wallpapers.draw(g, ref, x, yy, cw, ch);
                    if (ref.equals(current(s))) g.round(x + cw - 12, yy + 4, 8, 8, 4, Theme.BLUE);
                    hit(x, Math.max(yy, viewTop), cw, ch, () -> set(s, ref));
                    // delete
                    g.circle(x + 7, yy + 7, 5, 0xAA000000);
                    g.center("\u00d7", x + 7, yy + 3.5f, 0xFFFFFFFF, 0.6f);
                    hit(x, Math.max(yy, viewTop), 14, 14, () -> {
                        try { java.nio.file.Files.deleteIfExists(f); } catch (Exception ignored) {}
                        if (ref.equals(s.wallpaper)) s.wallpaper = "w:meadow";
                        if (ref.equals(s.lockWallpaper)) s.lockWallpaper = "same";
                        s.save();
                    });
                }
            }
            y += ((mine.size() + 2) / 3) * (ch + 4) + 4;
        }
        g.text("BUILT-IN", 12, y, Theme.sub(), 0.55f);
        y += 10;
        List<String> ids = Wallpapers.BUILT_IN;
        for (int i = 0; i < ids.size(); i++) {
            int x = 10 + (i % 3) * (cw + 4), yy = y + (i / 3) * (ch + 14);
            String ref = "w:" + ids.get(i);
            Wallpapers.draw(g, ref, x, yy, cw, ch);
            if (ref.equals(current(s))) g.round(x + cw - 12, yy + 4, 8, 8, 4, Theme.BLUE);
            g.center(Wallpapers.label(ids.get(i)), x + cw / 2f, yy + ch + 3, Theme.sub(), 0.55f);
            hit(x, Math.max(yy, viewTop), cw, ch, () -> set(s, ref));
        }
        y += ((ids.size() + 2) / 3) * (ch + 14) + 4;
        List<Path> photos = Photos.images();
        g.text("YOUR PHOTOS", 12, y, Theme.sub(), 0.55f);
        y += 10;
        if (photos.isEmpty()) { g.text("Take photos with the Camera app", 12, y, Theme.sub(), 0.55f); y += 12; }
        for (int i = 0; i < photos.size(); i++) {
            int x = 10 + (i % 3) * (cw + 4), yy = y + (i / 3) * (ch + 4);
            if (yy > viewBottom || yy + ch < viewTop) continue;
            DynImage img = Images.file(photos.get(i), 256);
            if (img != null) g.cover(img.id, x, yy, cw, ch, img.width(), img.height());
            else g.fill(x, yy, cw, ch, Theme.line());
            String ref = "p:" + photos.get(i).getFileName();
            if (ref.equals(current(s))) g.round(x + cw - 12, yy + 4, 8, 8, 4, Theme.BLUE);
            hit(x, Math.max(yy, viewTop), cw, ch, () -> set(s, ref));
        }
        y += ((photos.size() + 2) / 3) * (ch + 4);
        contentHeight = y + (int) scroll - viewTop + 10;
        g.unclip();

        bar(g, "Wallpaper", "Settings", null);
        if (importMsg != null && System.currentTimeMillis() - importMsgAt < 6000) {
            g.round(10, G.H - 40, G.W - 20, 30, 8, 0xEE1C1C1E);
            List<String> ls = g.wrap(importMsg, G.W - 36, 0.5f);
            for (int i = 0; i < ls.size() && i < 3; i++) g.text(ls.get(i), 18, G.H - 35 + i * 7, 0xFFFFFFFF, 0.5f);
        }
        g.fill(0, App.STATUS + 23, G.W, 22, Theme.bg2());
        String[] tabs = {"Home Screen", "Lock Screen"};
        for (int i = 0; i < 2; i++) {
            boolean sel = (i == 1) == lockTarget;
            int x = 10 + i * ((G.W - 20) / 2);
            g.round(x, App.STATUS + 27, (G.W - 20) / 2 - 2, 14, 5, sel ? Theme.card() : Theme.bg2());
            g.center(tabs[i], x + (G.W - 20) / 4f, App.STATUS + 30.5f, sel ? Theme.text() : Theme.sub(), 0.6f);
            final boolean lt = i == 1;
            hit(x, App.STATUS + 27, (G.W - 20) / 2, 14, () -> lockTarget = lt);
        }
    }

    // ---------- importing and cropping a wallpaper ----------

    private Path cropSrc;
    private float zoom = 1f, fx = 0.5f, fy = 0.5f, zoomShown = 1f, fxShown = 0.5f, fyShown = 0.5f;
    private boolean cropDrag, zoomDrag;
    private double dragX, dragY;
    private float dragFx, dragFy;
    private int boxX, boxY, boxW, boxH, sliderX, sliderY, sliderW;
    private String importMsg;
    private long importMsgAt;
    private boolean saving;

    private void importWallpaper() {
        FilePicker.open("Choose a wallpaper", new String[]{"*.png", "*.jpg", "*.jpeg"}, "Pictures (PNG, JPG)", p -> {
            cropSrc = p;
            zoom = zoomShown = 1f;
            fx = fy = fxShown = fyShown = 0.5f;
            page = Page.CROP;
        }, () -> {
            importMsg = "Couldn't open a file window. Put pictures in the wallpapers folder instead.";
            importMsgAt = System.currentTimeMillis();
            FilePicker.reveal(Wallpapers.dir());
        });
    }

    /** the part of the picture that becomes the wallpaper: {u0, v0, u1, v1} */
    private float[] cropRect(DynImage img, float z, float cx, float cy) {
        float w = img.width(), h = img.height(), a = G.PW / (float) G.PH;
        float bw = w / h > a ? h * a : w, bh = w / h > a ? h : w / a;
        bw /= z;
        bh /= z;
        float hx = bw / 2 / w, hy = bh / 2 / h;
        cx = Math.max(hx, Math.min(1 - hx, cx));
        cy = Math.max(hy, Math.min(1 - hy, cy));
        return new float[]{cx - hx, cy - hy, cx + hx, cy + hy};
    }

    private void drawCrop(G g) {
        DynImage img = cropSrc == null ? null : Images.file(cropSrc, 1600);
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        boxH = G.H - App.STATUS - 96;
        boxW = Math.round(boxH * G.PW / (float) G.PH);
        boxX = (G.W - boxW) / 2;
        boxY = App.STATUS + 24;
        if (img == null) {
            g.center("Loading...", G.W / 2f, G.H / 2f, 0xAAFFFFFF, 0.7f);
            return;
        }
        float[] r = cropRect(img, zoom, fx, fy);
        fx = (r[0] + r[2]) / 2;
        fy = (r[1] + r[3]) / 2;
        zoomShown += (zoom - zoomShown) * 0.35f;
        fxShown += (fx - fxShown) * 0.45f;
        fyShown += (fy - fyShown) * 0.45f;
        float[] rs = cropRect(img, zoomShown, fxShown, fyShown);
        g.imageUV(img.id, boxX, boxY, boxW, boxH, rs[0], rs[2], rs[1], rs[3]);
        g.roundCorners(boxX, boxY, boxW, boxH, 10, 0xFF000000);
        // what the lock screen will put on top, faintly, so you can place the picture
        g.center(java.time.LocalDate.now().getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault()),
            G.W / 2f, boxY + boxH * 0.1f, 0x99FFFFFF, 0.5f);
        g.clockText(dev.phonemod.phone.ui.PhoneRenderer.time(), G.W / 2f, boxY + boxH * 0.13f, 0x99FFFFFF, 2.4f, Settings.get().lockFont);
        if (cropDrag) for (int k = 1; k < 3; k++) {
            g.fill(boxX + boxW * k / 3, boxY, 1, boxH, 0x44FFFFFF);
            g.fill(boxX, boxY + boxH * k / 3, boxW, 1, 0x44FFFFFF);
        }
        // zoom
        sliderX = 30;
        sliderW = G.W - 60;
        sliderY = boxY + boxH + 12;
        g.text("-", 18, sliderY - 4, 0xAAFFFFFF, 0.8f);
        g.right("+", G.W - 18, sliderY - 4, 0xAAFFFFFF, 0.8f);
        g.round(sliderX, sliderY - 1, sliderW, 3, 1, 0xFF48484A);
        float f = (zoomShown - 1f) / 3f;
        g.round(sliderX, sliderY - 1, Math.max(3, Math.round(sliderW * f)), 3, 1, 0xFFFFFFFF);
        g.circle(Math.round(sliderX + sliderW * f), sliderY, zoomDrag ? 6 : 5, 0xFFFFFFFF);
        // where to put it
        int by = sliderY + 12, bw = (G.W - 28) / 3;
        String[] labels = {"Lock Screen", "Home Screen", "Both"};
        for (int i = 0; i < 3; i++) {
            final int which = i;
            button(g, saving ? "..." : labels[i], 10 + i * (bw + 4), by, bw, 18, i == 2 ? Theme.BLUE : 0xFF3A3A3C, 0xFFFFFFFF, () -> saveWallpaper(which));
        }
        // header
        g.fill(0, 0, G.W, App.STATUS + 20, 0xFF000000);
        g.text("Cancel", 10, App.STATUS + 5, 0xFFFFFFFF, 0.65f);
        hit(0, App.STATUS, 44, 20, () -> page = Page.WALLPAPER);
        g.center("Move and Scale", G.W / 2f, App.STATUS + 5, 0xFFFFFFFF, 0.7f);
    }

    /** crops the picture to the phone's shape, saves it in the wallpapers folder and uses it */
    private void saveWallpaper(int which) {
        if (saving || cropSrc == null) return;
        DynImage img = Images.file(cropSrc, 1600);
        if (img == null) return;
        float[] r = cropRect(img, zoom, fx, fy);
        Path src = cropSrc;
        saving = true;
        Images.WORKER.submit(() -> {
            try {
                java.awt.image.BufferedImage full = Images.decode(java.nio.file.Files.readAllBytes(src));
                int W = Wallpapers.TEX_W * 2, H = Wallpapers.TEX_H * 2;
                java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(W, H, java.awt.image.BufferedImage.TYPE_INT_RGB);
                var g2 = out.createGraphics();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY);
                int sx0 = Math.round(r[0] * full.getWidth()), sy0 = Math.round(r[1] * full.getHeight());
                int sx1 = Math.round(r[2] * full.getWidth()), sy1 = Math.round(r[3] * full.getHeight());
                g2.drawImage(full, 0, 0, W, H, sx0, sy0, sx1, sy1, null);
                g2.dispose();
                String name = "wallpaper_" + System.currentTimeMillis() + ".png";
                javax.imageio.ImageIO.write(out, "png", Wallpapers.dir().resolve(name).toFile());
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    Settings s = Settings.get();
                    String ref = "f:" + name;
                    if (which != 1) s.lockWallpaper = ref;
                    if (which != 0) s.wallpaper = ref;
                    if (which == 2) s.lockWallpaper = "same";
                    s.save();
                    saving = false;
                    page = Page.WALLPAPER;
                    dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.2f, 0.4f);
                });
            } catch (Exception e) {
                System.err.println("[phone] wallpaper: " + e);
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    saving = false;
                    importMsg = "That picture couldn't be read.";
                    importMsgAt = System.currentTimeMillis();
                    page = Page.WALLPAPER;
                });
            }
        });
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (page == Page.CROP && cropSrc != null) {
            if (G.in(x, y, boxX, boxY, boxW, boxH)) { cropDrag = true; dragX = x; dragY = y; dragFx = fx; dragFy = fy; return true; }
            if (G.in(x, y, sliderX - 8, sliderY - 7, sliderW + 16, 14)) { zoomDrag = true; zoomAt(x); return true; }
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (cropDrag) {
            DynImage img = Images.file(cropSrc, 1600);
            if (img != null) {
                float[] r = cropRect(img, zoom, fx, fy);
                fx = dragFx - (float) (x - dragX) / boxW * (r[2] - r[0]);
                fy = dragFy - (float) (y - dragY) / boxH * (r[3] - r[1]);
                fxShown = fx;
                fyShown = fy;
            }
            return true;
        }
        if (zoomDrag) { zoomAt(x); return true; }
        return super.mouseDragged(x, y, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (cropDrag || zoomDrag) { cropDrag = zoomDrag = false; return true; }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (page == Page.CROP) { zoom = Math.max(1f, Math.min(4f, zoom + (float) amount * 0.25f)); return true; }
        return super.mouseScrolled(x, y, amount);
    }

    private void zoomAt(double x) {
        zoom = 1f + 3f * (float) Math.max(0, Math.min(1, (x - sliderX) / Math.max(1, sliderW)));
    }

    public void testCrop(Path p) { cropSrc = p; zoom = 1.3f; fx = 0.45f; fy = 0.5f; page = Page.CROP; }

    public void testWallpaper(float sc) { page = Page.WALLPAPER; lockTarget = false; scroll = scrollTarget = sc; }

    public void testRingtones() { page = Page.RINGTONE; scroll = scrollTarget = 0; }

    private String current(Settings s) {
        if (!lockTarget) return s.wallpaper;
        return "same".equals(s.lockWallpaper) ? s.wallpaper : s.lockWallpaper;
    }

    private void set(Settings s, String ref) {
        if (lockTarget) s.lockWallpaper = ref; else s.wallpaper = ref;
        s.save();
    }

    // ---------- case ----------

    private void drawCase(G g) {
        bar(g, "Phone Case", "Settings", null);
        Settings s = Settings.get();
        int y = App.STATUS + 40;
        g.text("Pick a colour. Your phone updates right away.", 12, y, Theme.sub(), 0.55f);
        y += 14;
        int size = 30, gap = 12;
        for (int i = 0; i < CASE_COLORS.length; i++) {
            int x = 18 + (i % 4) * (size + gap), yy = y + (i / 4) * (size + gap);
            boolean sel = (s.caseColor | 0xFF000000) == CASE_COLORS[i];
            if (sel) g.circle(x + size / 2, yy + size / 2, size / 2 + 3, Theme.BLUE);
            g.circle(x + size / 2, yy + size / 2, size / 2, CASE_COLORS[i]);
            int c = CASE_COLORS[i];
            hit(x, yy, size, size, () -> { s.caseColor = c; s.save(); });
        }
    }
}
