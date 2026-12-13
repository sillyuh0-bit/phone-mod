package dev.phonemod.phone.ui;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.net.RelayClient;
import dev.phonemod.phone.render.Flashlight;

/**
 * Control Center, like the iPhone's: pull down from the top-right corner of the screen.
 * Connection and sound tiles, Do Not Disturb, brightness and volume sliders (drag them),
 * flashlight, timer, camera and dark mode. Drag it back up or tap the empty space to close.
 */
public final class ControlCenter {
    private static boolean open, pressed, pulling, sliding;
    /** where it's drawn (0 hidden .. 1 fully down) and where your finger puts it */
    private static float shown, target;
    private static double pressX, pressY;
    private static int slider = -1; // 0 brightness, 1 volume
    private static long lastStep;

    private static final int TOP = 44;
    private static final int PAD = 14, GAP = 8;
    private static final int TILE = (G.PW - 2 * PAD - 3 * GAP) / 4; // a small square tile

    private ControlCenter() {}

    public static boolean active() { return open || shown > 0.01f || pulling; }

    public static void close() { open = false; target = 0; pulling = false; }

    /** a press on the phone screen; true if Control Center takes it */
    public static boolean mouseClicked(double x, double y) {
        if (Phone.get().locked() && !open) {
            if (!(y < 20 && x > G.W * 0.55)) return false;
        }
        if (!open) {
            if (y < 20 && x > G.W * 0.55) {
                pulling = true; pressed = true; pressX = x; pressY = y; target = 0;
                return true;
            }
            return false;
        }
        pressed = true; pressX = x; pressY = y; sliding = false; slider = sliderAt(x, y);
        return true;
    }

    public static boolean mouseDragged(double x, double y) {
        if (!pressed) return false;
        if (pulling) {
            target = (float) Math.max(0, Math.min(1.08, (y - pressY) / 170.0));
            return true;
        }
        if (slider >= 0) {
            sliding = true;
            float v = sliderValue(y);
            Settings s = Settings.get();
            if (slider == 0) s.brightness = Math.max(0.15f, v); else s.volume = v;
            return true;
        }
        // drag up anywhere to push it away
        if (y < pressY - 6) target = (float) Math.max(0, 1 - (pressY - y) / 170.0);
        return true;
    }

    public static boolean mouseReleased(double x, double y) {
        if (!pressed) return false;
        pressed = false;
        if (pulling) {
            pulling = false;
            open = target > 0.3f;
            target = open ? 1 : 0;
            if (open) Sounds.play(Sounds.TAP, 1.2f, 0.35f);
            return true;
        }
        if (slider >= 0) {
            if (!sliding) {
                float v = sliderValue(y);
                Settings s = Settings.get();
                if (slider == 0) s.brightness = Math.max(0.15f, v); else s.volume = v;
            }
            if (slider == 1) Sounds.play(Sounds.TAP, 1f, 0.6f);
            Settings.get().save();
            slider = -1;
            return true;
        }
        if (target < 0.7f) { close(); return true; }
        target = 1;
        if (Math.abs(x - pressX) + Math.abs(y - pressY) < 5) tap(x, y);
        return true;
    }

    // ---------- layout ----------
    private static int col(int c) { return PAD + c * (TILE + GAP); }

    private static int row(int r) { return TOP + r * (TILE + GAP); }

    private static final int SLIDER_H = 2 * TILE + GAP;

    private static int sliderAt(double x, double y) {
        if (G.in(x, y, col(2), row(1), TILE, SLIDER_H)) return 0;
        if (G.in(x, y, col(3), row(1), TILE, SLIDER_H)) return 1;
        return -1;
    }

    private static float sliderValue(double y) {
        return (float) Math.max(0, Math.min(1, (row(1) + SLIDER_H - y) / SLIDER_H));
    }

    private static void tap(double x, double y) {
        Settings s = Settings.get();
        Phone p = Phone.get();
        // connectivity block (2x2): relay (top-left), sounds (top-right), wifi-ish (bottom-left), dark (bottom-right)
        if (G.in(x, y, col(0), row(0), TILE, TILE)) { RelayClient.get().reconnect(); click(); return; }
        if (G.in(x, y, col(1), row(0), TILE, TILE)) { s.sounds = !s.sounds; s.save(); click(); return; }
        if (G.in(x, y, col(2), row(0), TILE * 2 + GAP, TILE)) { s.dnd = (s.dnd + 1) % 3; s.save(); click(); return; }
        if (G.in(x, y, col(0), row(1), TILE, TILE)) { s.darkMode = !s.darkMode; s.save(); click(); return; }
        if (G.in(x, y, col(1), row(1), TILE, TILE)) { s.lowPower = !s.lowPower; s.save(); click(); return; }
        if (G.in(x, y, col(0), row(2), TILE, TILE)) { Flashlight.toggle(); click(); return; }
        if (G.in(x, y, col(1), row(2), TILE, TILE)) { close(); p.unlock(); p.open("clock"); return; }
        if (G.in(x, y, col(0), row(3), TILE, TILE)) { close(); p.unlock(); p.open("camera"); return; }
        if (G.in(x, y, col(1), row(3), TILE, TILE)) { close(); p.unlock(); p.open("notes"); return; }
        if (G.in(x, y, col(0), row(4), TILE, TILE)) { close(); dev.phonemod.phone.media.PhoneCapture.screenshot(450); return; }
        if (G.in(x, y, col(1), row(4), TILE, TILE)) { close(); dev.phonemod.phone.media.PhoneCapture.toggleRecording(); return; }
        {
            int mx0 = col(2), my0 = row(3) + 4, mw = TILE * 2 + GAP, mh = TILE + 8;
            if (G.in(x, y, mx0, my0, mw, mh)) {
                double rx = x - (mx0 + mw / 2.0);
                if (y > my0 + mh - 18) {
                    if (rx < -11) dev.phonemod.phone.media.Playing.previous();
                    else if (rx > 11) dev.phonemod.phone.media.Playing.next();
                    else dev.phonemod.phone.media.Playing.toggle();
                } else { close(); p.unlock(); p.open("music"); }
                return;
            }
        }
        if (y > row(4) + TILE + 10 || y < TOP - 10) close();
    }

    private static void click() { Sounds.play(Sounds.TOGGLE); }

    // ---------- drawing ----------
    public static void render(G g, float pt) {
        long now = System.nanoTime();
        float dt = lastStep == 0 ? 1f : Math.min(4f, (now - lastStep) / 16_666_666f);
        lastStep = now;
        float goal = pulling || pressed ? target : (open ? 1 : 0);
        shown += (goal - shown) * (1 - (float) Math.pow(pulling || pressed ? 0.45 : 0.72, dt));
        if (Math.abs(goal - shown) < 0.003f) shown = goal;
        if (shown <= 0.003f) return;
        float e = Math.min(1f, shown);

        // the screen behind dims and blurs (darkened, like iOS' frosted glass)
        g.fill(0, 0, G.W, G.H, ((int) (e * 215) << 24) | 0x101014);
        var pose = g.g.pose();
        pose.pushMatrix();
        // the panel drops in from the top-right corner, growing to full size
        float sc = 0.86f + 0.14f * shown;
        pose.translate(G.W, 0);
        pose.scale(sc, sc);
        pose.translate(-G.W, -(1 - e) * 40);
        int a = (int) (Math.min(1f, e * 1.4f) * 255);

        Settings s = Settings.get();
        boolean relay = RelayClient.get().connected();
        tile(g, col(0), row(0), TILE, TILE, relay, 0xFF34C759, "wifi", a);
        tile(g, col(1), row(0), TILE, TILE, s.sounds, 0xFF0A84FF, "sound", a);
        // Do Not Disturb (wide)
        boolean dnd = s.dnd > 0;
        int x = col(2), y = row(0), w = TILE * 2 + GAP;
        g.round(x, y, w, TILE, 12, alpha(dnd ? 0xFFFFFFFF : 0xE6343438, a));
        g.circle(x + 15, y + TILE / 2, 9, alpha(dnd ? 0xFF5E5CE6 : 0x66FFFFFF, a));
        g.image(Ids.of("textures/ui/moon.png"), x + 9, y + TILE / 2 - 6, 12, 12, 64, 64, alpha(0xFFFFFFFF, a));
        g.text("Focus", x + 28, y + TILE / 2 - 7, alpha(dnd ? 0xFF000000 : 0xFFFFFFFF, a), 0.6f);
        g.text(switch (s.dnd) { case 1 -> "Muffled"; case 2 -> "Silent"; default -> "Off"; }, x + 28, y + TILE / 2 + 1,
            alpha(dnd ? 0xFF555555 : 0xAAFFFFFF, a), 0.5f);

        tile(g, col(0), row(1), TILE, TILE, s.darkMode, 0xFF1C1C1E, "moon", a);
        tile(g, col(1), row(1), TILE, TILE, s.lowPower, 0xFFFFD60A, "battery", a);
        slider(g, col(2), row(1), s.brightness, "sun", a);
        slider(g, col(3), row(1), s.volume, "speaker", a);
        tile(g, col(0), row(2), TILE, TILE, Flashlight.on(), 0xFFFFFFFF, "flashlight", a);
        tile(g, col(1), row(2), TILE, TILE, false, 0, "clock", a);
        tile(g, col(0), row(3), TILE, TILE, false, 0, "camera", a);
        tile(g, col(1), row(3), TILE, TILE, false, 0, "notes", a);
        // screenshot and screen recording
        tile(g, col(0), row(4), TILE, TILE, false, 0, null, a);
        {
            int cx = col(0) + TILE / 2, cy = row(4) + TILE / 2, c = alpha(0xFFFFFFFF, a);
            // a frame of four corners
            g.fill(cx - 8, cy - 7, 5, 1, c); g.fill(cx - 8, cy - 7, 1, 5, c);
            g.fill(cx + 4, cy - 7, 5, 1, c); g.fill(cx + 8, cy - 7, 1, 5, c);
            g.fill(cx - 8, cy + 7, 5, 1, c); g.fill(cx - 8, cy + 3, 1, 5, c);
            g.fill(cx + 4, cy + 7, 5, 1, c); g.fill(cx + 8, cy + 3, 1, 5, c);
        }
        boolean rec = dev.phonemod.phone.media.PhoneCapture.recording();
        tile(g, col(1), row(4), TILE, TILE, rec, 0xFFFFFFFF, null, a);
        {
            int cx = col(1) + TILE / 2, cy = row(4) + TILE / 2;
            g.circle(cx, cy, 8, alpha(rec ? 0xFFFF3B30 : 0xFFFFFFFF, a));
            g.circle(cx, cy, 6, alpha(rec ? 0xFFFFFFFF : 0xFF343438, a));
            g.circle(cx, cy, 4, alpha(rec ? 0xFFFF3B30 : 0xFFFFFFFF, a));
        }
        g.center("Screenshot", col(0) + TILE / 2f, row(4) + TILE + 3, alpha(0xAAFFFFFF, a), 0.42f);
        g.center(rec ? "Stop" : "Record", col(1) + TILE / 2f, row(4) + TILE + 3, alpha(0xAAFFFFFF, a), 0.42f);

        // music: a wide tile under the sliders
        {
            int mx0 = col(2), my0 = row(3) + 4, mw = TILE * 2 + GAP, mh = TILE + 8;
            g.round(mx0, my0, mw, mh, 12, alpha(0xE6343438, a));
            if (!dev.phonemod.phone.media.Playing.active()) {
                g.text("Not Playing", mx0 + 8, my0 + 7, alpha(0xAAFFFFFF, a), 0.5f);
            } else {
                // the art, then the title and artist (from a disc, or Spotify on your computer)
                int as = 16;
                dev.phonemod.phone.media.Playing.art(g, mx0 + 6, my0 + 4, as);
                g.text(g.ellipsize(dev.phonemod.phone.media.Playing.title(), mw - as - 16, 0.5f), mx0 + as + 10, my0 + 5, alpha(0xFFFFFFFF, a), 0.5f);
                g.text(g.ellipsize(dev.phonemod.phone.media.Playing.artist(), mw - as - 16, 0.42f), mx0 + as + 10, my0 + 13, alpha(0x99FFFFFF, a), 0.42f);
            }
            int cy = my0 + mh - 9;
            dev.phonemod.phone.apps.MusicApp.prevIcon(g, mx0 + mw / 2 - 22, cy, 3, alpha(0xFFFFFFFF, a));
            dev.phonemod.phone.apps.MusicApp.playIcon(g, mx0 + mw / 2, cy, 4, alpha(0xFFFFFFFF, a), !dev.phonemod.phone.media.Playing.playing());
            dev.phonemod.phone.apps.MusicApp.nextIcon(g, mx0 + mw / 2 + 22, cy, 3, alpha(0xFFFFFFFF, a));
        }
        // labels under the sliders
        g.center("Brightness", col(2) + TILE / 2f, row(1) + SLIDER_H + 4, alpha(0xAAFFFFFF, a), 0.42f);
        g.center("Volume", col(3) + TILE / 2f, row(1) + SLIDER_H + 4, alpha(0xAAFFFFFF, a), 0.42f);
        pose.popMatrix();

        // grabber at the bottom
        g.round(G.W / 2 - 16, Math.round(row(4) + TILE + 26 - (1 - e) * 40), 32, 3, 2, alpha(0x88FFFFFF, a));
    }

    private static void tile(G g, int x, int y, int w, int h, boolean on, int onColor, String icon, int a) {
        boolean lightTile = on && (onColor & 0xFFFFFF) == 0xFFFFFF;
        g.round(x, y, w, h, 12, alpha(on ? onColor : 0xE6343438, a));
        int ic = lightTile ? 0xFF1C1C1E : 0xFFFFFFFF;
        if (icon != null) g.image(Ids.of("textures/ui/" + icon + ".png"), x + w / 2f - 7, y + h / 2f - 7, 14, 14, 64, 64, alpha(ic, a));
    }

    private static void slider(G g, int x, int y, float v, String icon, int a) {
        int h = SLIDER_H;
        g.round(x, y, TILE, h, 12, alpha(0xE6343438, a));
        int fh = Math.round(h * Math.max(0, Math.min(1, v)));
        if (fh > 0) {
            g.clip(x, y + h - fh, TILE, fh);
            g.round(x, y, TILE, h, 12, alpha(0xFFFFFFFF, a));
            g.unclip();
        }
        g.image(Ids.of("textures/ui/" + icon + ".png"), x + TILE / 2f - 6, y + h - 18, 12, 12, 64, 64,
            alpha(v > 0.12f ? 0xFF8E8E93 : 0xFFFFFFFF, a));
    }

    private static int alpha(int c, int a) {
        int ca = (c >>> 24) * a / 255;
        return (ca << 24) | (c & 0xFFFFFF);
    }
}
