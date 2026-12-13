package dev.phonemod.phone.ui;

import dev.phonemod.phone.Phone;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.call.CallManager;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.net.RelayClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Draws what is on the phone screen. The 3D phone itself is render/PhoneMesh. */
public final class PhoneRenderer {
    public static final int BEZEL = 4, CASE = 5;
    /** corner rounding of the case and of the screen (the original phone is nearly square) */
    public static final float OUTER_R = 4f, SCREEN_R = 1f;
    public static final int OUT_W = G.PW + 2 * (BEZEL + CASE);
    public static final int OUT_H = G.PH + 2 * (BEZEL + CASE);

    private PhoneRenderer() {}

    /** draws the phone's screen at a scale of k GUI units per phone unit, top-left at (0,0) */
    public static void renderScreen(GuiGraphicsExtractor gg, float k, int mx, int my, float pt) { renderScreen(gg, k, mx, my, pt, false); }

    /** @param turned draw a landscape app a quarter turn round, into the phone's portrait screen */
    public static void renderScreen(GuiGraphicsExtractor gg, float k, int mx, int my, float pt, boolean turned) {
        var pose = gg.pose();
        pose.pushMatrix();
        pose.scale(k, k);
        if (turned) {
            pose.translate(G.PW, 0);
            pose.rotate((float) (Math.PI / 2));
        }
        drawScreen(new G(gg, k), mx, my, pt);
        pose.popMatrix();
    }

    private static void drawScreen(G g, int mx, int my, float pt) {
        Phone phone = Phone.get();
        App app = phone.current();

        g.clip(0, 0, G.W, G.H);
        g.fill(0, 0, G.W, G.H, 0xFF000000);

        float oa = phone.openAnimPrev + (phone.openAnim - phone.openAnimPrev) * pt;
        var pose = g.g.pose();
        pose.pushMatrix();
        if (oa < 1f) {
            float e = 1f - (1f - oa) * (1f - oa);
            float s = 0.9f + 0.1f * e;
            pose.translate(G.W / 2f, G.H / 2f);
            pose.scale(s, s);
            pose.translate(-G.W / 2f, -G.H / 2f);
        }
        try {
            float ap = phone.animProgress();
            if (Switcher.isOpen()) {
                Switcher.render(g, pt);
            } else if (phone.anim == Phone.Anim.OPEN && app == phone.animApp) {
                zoomApp(g, phone, app, ease(ap), mx, my, pt);
            } else if (phone.anim == Phone.Anim.CLOSE && app == phone.home && phone.animApp != null) {
                zoomApp(g, phone, phone.animApp, 1 - ease(ap), mx, my, pt);
            } else if (phone.anim == Phone.Anim.UNLOCK) {
                float e = Phone.unlockFrom + (1 - Phone.unlockFrom) * ease(ap);
                scaled(g, 1.12f - 0.12f * e, () -> app.render(g, mx, my, pt));
                pose.pushMatrix();
                pose.translate(0, -e * G.H);
                phone.lock.render(g, -1, -1, pt);
                pose.popMatrix();
            } else if (app == phone.lock && dev.phonemod.phone.apps.LockApp.shown() > 0.5f) {
                // swiping the lock screen up shows the home screen coming in underneath
                float e = Math.min(1f, dev.phonemod.phone.apps.LockApp.shown() / G.H);
                scaled(g, 1.12f - 0.12f * e, () -> phone.home.render(g, -1, -1, pt));
                app.render(g, mx, my, pt);
            } else {
                app.render(g, mx, my, pt);
            }
        } catch (Throwable t) {
            g.fill(0, 0, G.W, G.H, 0xFF300000);
            g.text("App crashed:", 8, 40, 0xFFFFFFFF);
            int yy = 52;
            for (String l : g.wrap(String.valueOf(t), G.W - 16, 0.7f)) { g.text(l, 8, yy, 0xFFFFAAAA, 0.7f); yy += 8; }
        }
        pose.popMatrix();

        ControlCenter.render(g, pt);
        if (!app.fullscreen() || ControlCenter.active()) statusBar(g, app.lightStatusBar() || ControlCenter.active());
        island(g);
        if (app != phone.lock) banners(g);
        if (app.fullscreen() && !ControlCenter.active() && dev.phonemod.phone.media.PhoneCapture.recording()) {
            g.circle(16, 12, 5, 0xCC000000);
            g.circle(16, 12, 3, 0xFFFF3B30);
        }
        dev.phonemod.phone.media.PhoneCapture.overlay(g);
        g.round(G.W / 2 - 34, G.H - 7, 68, 3, 2, app.lightStatusBar() || app == phone.home || app == phone.lock ? 0xFFFFFFFF : 0xFF000000);
        g.unclip();

        // screen brightness (Control Center)
        float br = dev.phonemod.phone.data.Settings.get().brightness;
        if (br < 0.99f) g.fill(0, 0, G.W, G.H, ((int) ((1 - br) * 200) << 24));
        cornerMask(g, 0, 0, G.W, G.H, Math.round(SCREEN_R), 0xFF0B0B0C);
    }

    private static float ease(float t) {
        // quick start, soft landing (like iOS)
        return 1f - (float) Math.pow(1f - t, 3.2);
    }

    private static void scaled(G g, float s, Runnable draw) {
        var pose = g.g.pose();
        pose.pushMatrix();
        pose.translate(G.W / 2f, G.H / 2f);
        pose.scale(s, s);
        pose.translate(-G.W / 2f, -G.H / 2f);
        draw.run();
        pose.popMatrix();
    }

    /**
     * App opening from / closing into its home-screen icon. e = 0: just the icon, 1: full screen.
     * Home sits behind, zoomed in a little and dimmed while the app is big.
     */
    private static void zoomApp(G g, Phone phone, App app, float e, int mx, int my, float pt) {
        scaled(g, 1f + 0.1f * e, () -> phone.home.render(g, -1, -1, pt));
        g.fill(0, 0, G.W, G.H, (int) (e * 70) << 24);
        if (e >= 0.985f) { app.render(g, -1, -1, pt); return; }
        float[] r = phone.animRect != null ? phone.animRect : new float[]{G.W / 2f - 17, G.H / 2f - 17, 34, 34};
        float x = lerp(r[0], 0, e), y = lerp(r[1], 0, e), w = lerp(r[2], G.W, e), h = lerp(r[3], G.H, e);
        // a rounded card in the app's colour grows from the icon (like iOS); the app itself
        // appears once it fills the screen, so no square edges ever show
        int rad = Math.round(Math.min(lerp(8, SCREEN_R, e), Math.min(w, h) / 2));
        g.round(Math.round(x), Math.round(y), Math.max(1, Math.round(w)), Math.max(1, Math.round(h)), rad, app.splashColor());
        float ia = Math.max(0, Math.min(1, 1.15f - e * 1.6f));
        if (ia > 0) {
            float is = Math.min(Math.min(w, h), 34f * (1f + e));
            g.image(app.icon(), x + w / 2 - is / 2, y + h / 2 - is / 2, is, is, 128, 128, ((int) (ia * 255) << 24) | 0xFFFFFF);
        }
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    /** fills the four corners outside a rounded rect, to round off the screen */
    private static void cornerMask(G g, int x, int y, int w, int h, int r, int color) {
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5;
            int inset = (int) Math.round(r - Math.sqrt(Math.max(0, r * r - dy * dy)));
            if (inset <= 0) continue;
            g.fill(x, y + i, inset, 1, color);
            g.fill(x + w - inset, y + i, inset, 1, color);
            g.fill(x, y + h - i - 1, inset, 1, color);
            g.fill(x + w - inset, y + h - i - 1, inset, 1, color);
        }
    }

    private static void island(G g) {
        CallManager cm = CallManager.get();
        if (cm.busy() && cm.state() != CallManager.State.ENDED && !(Phone.get().current() instanceof dev.phonemod.phone.apps.CallApp)) {
            // call in progress: wider green island with the timer
            // a bit left of the middle, so it stays clear of the signal and battery icons
            int x0 = 40, w = 70;
            g.round(x0, 5, w, 13, 7, 0xFF000000);
            g.circle(x0 + 9, 11, 3, Theme.GREEN);
            g.right(cm.inCall() ? cm.durationText() : "Calling", x0 + w - 6, 8, Theme.GREEN, 0.6f);
            return;
        }
        // no notch or island on this phone (like the original); only the call pill above
    }

    public static String time() {
        LocalTime t = LocalTime.now();
        return Settings.get().use24h ? t.format(DateTimeFormatter.ofPattern("H:mm")) : t.format(DateTimeFormatter.ofPattern("h:mm"));
    }

    private static void statusBar(G g, boolean light) {
        int c = light ? 0xFFFFFFFF : 0xFF000000;
        // lined up with the middle of the island, clear of the rounded corners
        var pose = g.g.pose();
        pose.pushMatrix();
        pose.translate(0, 1.5f);
        if (dev.phonemod.phone.media.PhoneCapture.recording()) {
            // recording the screen: the time sits on a red pill
            g.round(9, 5, 33, 13, 6, 0xFFFF3B30);
            g.text(time(), 15, 7.5f, 0xFFFFFFFF, 0.75f);
        } else g.text(time(), 15, 7.5f, c, 0.75f);
        int x = G.W - 13;
        // battery
        g.round(x - 14, 8, 13, 7, 2, c);
        g.round(x - 13, 9, 11, 5, 1, light ? 0xFF000000 : 0xFFFFFFFF);
        int lvl = dev.phonemod.phone.data.Battery.level();
        int bc = dev.phonemod.phone.data.Battery.charging() || Settings.get().lowPower || lvl <= 20 ? dev.phonemod.phone.data.Battery.color() : c;
        g.round(x - 12, 10, Math.max(1, Math.round(9 * lvl / 100f)), 3, 1, bc);
        g.fill(x - 1, 10, 1, 3, c);
        // wifi = relay connection
        boolean online = RelayClient.get().connected();
        int wc = online ? c : (c & 0x00FFFFFF) | 0x55000000;
        int wx = x - 24;
        g.fill(wx + 3, 14, 2, 1, wc);
        g.fill(wx + 2, 12, 4, 1, wc);
        g.fill(wx + 1, 10, 6, 1, wc);
        g.fill(wx, 8, 8, 1, wc);
        // Do Not Disturb moon
        if (Settings.get().dnd != 0) g.image(dev.phonemod.phone.Ids.of("textures/ui/moon.png"), x - 52, 7, 9, 9, 64, 64, light ? 0xFFFFFFFF : 0xFF5E5CE6);
        // signal bars
        int sx = x - 38;
        for (int i = 0; i < 4; i++) g.fill(sx + i * 3, 14 - i * 2, 2, 1 + i * 2, c);
        pose.popMatrix();
    }

    private static void banners(G g) {
        List<Phone.Banner> list = Phone.get().banners();
        int y = 24;
        for (Phone.Banner b : list) {
            float age = b.age();
            // drops in with a soft spring, and slides back up when it's done (like iOS)
            float t = Math.min(1f, age / 0.45f);
            float u = t - 1;
            float slide = 1 + 2.2f * u * u * u + 1.2f * u * u;
            float leave = (b.duration / 1000f) - age;
            if (leave < 0.3f) { float q = Math.max(0, leave / 0.3f); slide = q * q * (3 - 2 * q); }
            b.animate();
            int by = Math.round(y - (1 - slide) * 60 + Math.min(b.shownY, b.shownY * 0.25f));
            drawBanner(g, b, 6 + Math.round(b.shownX), by, G.W - 12);
            y += 40;
        }
    }

    public static void drawBanner(G g, Phone.Banner b, int x, int y, int w) {
        g.round(x, y, w, 36, 10, Theme.dark() ? 0xF0303033 : 0xF2F4F4F6);
        if (b.face != null) g.face(b.face, b.title, x + 7, y + 7, 22);
        else if (b.appId != null && Phone.get().app(b.appId) != null) {
            g.image(Phone.get().app(b.appId).icon(), x + 7, y + 7, 22, 22, 128, 128);
        }
        int tc = Theme.dark() ? 0xFFFFFFFF : 0xFF000000;
        g.text(g.ellipsize(b.title, w - 70, 0.75f), x + 35, y + 8, tc, 0.75f);
        g.right("now", x + w - 7, y + 8, Theme.sub(), 0.6f);
        g.text(g.ellipsize(b.body, w - 44, 0.7f), x + 35, y + 20, Theme.dark() ? 0xFFCCCCCC : 0xFF333333, 0.7f);
    }

    /** returns the banner under a phone-unit point, if any */
    public static Phone.Banner bannerAt(double px, double py) {
        int y = 24;
        for (Phone.Banner b : Phone.get().banners()) {
            if (b.flungAt == 0 && G.in(px, py, 6, y, G.W - 12, 36)) return b;
            y += 40;
        }
        return null;
    }

    /** banners in the top-left corner of the game screen, while the phone is away */
    public static void renderHudBanners(GuiGraphicsExtractor gg) {
        List<Phone.Banner> list = Phone.get().hudBanners();
        if (list.isEmpty()) return;
        var pose = gg.pose();
        pose.pushMatrix();
        float s = 0.9f;
        pose.translate(4, 4);
        pose.scale(s, s);
        G g = new G(gg, s);
        int y = 0;
        for (Phone.Banner b : list) {
            float age = b.age();
            float slide = Math.min(1f, age * 5f);
            float leave = (b.duration / 1000f) - age;
            if (leave < 0.25f) slide = Math.max(0, leave * 4f);
            int bx = (int) (-(1 - slide) * 190);
            drawBanner(g, b, bx, y, 170);
            y += 40;
        }
        pose.popMatrix();
    }

    public static int darken(int argb, float f) {
        int r = (int) ((argb >> 16 & 255) * f), gr = (int) ((argb >> 8 & 255) * f), b = (int) ((argb & 255) * f);
        return 0xFF000000 | r << 16 | gr << 8 | b;
    }

}
