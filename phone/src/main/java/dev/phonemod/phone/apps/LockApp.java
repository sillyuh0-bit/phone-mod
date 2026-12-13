package dev.phonemod.phone.apps;

import dev.phonemod.phone.Phone;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.PhoneRenderer;
import dev.phonemod.phone.ui.Wallpapers;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class LockApp extends BaseApp {
    private final List<Phone.Banner> notes = new ArrayList<>();
    // where each notification was drawn this frame (for swiping one away)
    private final List<float[]> rows = new ArrayList<>();
    private final List<Phone.Banner> rowNotes = new ArrayList<>();
    private Phone.Banner swipeNote;
    private boolean noteSwipe, clearArmed;
    private double startX;

    /** test hooks */
    public int notificationCount() { int n = 0; for (Phone.Banner b : notes) if (b.flungAt == 0) n++; return n; }

    public void testSwipeFirst() { if (!notes.isEmpty()) notes.get(0).fling(-1); }

    public void testClearAll() { for (Phone.Banner b : notes) b.fling(1); }

    public LockApp() { super("lock", "Lock Screen"); }

    public void addNotification(Phone.Banner b) {
        notes.add(0, b);
        while (notes.size() > 6) notes.remove(notes.size() - 1);
    }

    @Override public boolean lightStatusBar() { return true; }

    /** how far the lock screen has been pushed up by your finger (phone units) */
    public static float drag;
    private static float dragShown;
    private double startY;
    private boolean swiping;

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        startY = y;
        startX = x;
        noteSwipe = false;
        swipeNote = null;
        for (int i = 0; i < rows.size() && i < rowNotes.size(); i++) {
            float ry = rows.get(i)[0];
            if (y >= ry && y < ry + 36 && rowNotes.get(i).flungAt == 0) { swipeNote = rowNotes.get(i); break; }
        }
        swiping = !customizing;
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (swipeNote != null && !noteSwipe && Math.abs(x - startX) > 6 && Math.abs(x - startX) > Math.abs(y - startY)) {
            noteSwipe = true;
            swiping = false;
            drag = 0;
            swipeNote.held = true;
            cancelPress();
        }
        if (noteSwipe) {
            // left or right, following your finger
            swipeNote.dragX = (float) (x - startX);
            return true;
        }
        if (!swiping) return false;
        super.mouseDragged(x, y, 0, 0);
        double d = startY - y;
        // follows your finger up; pulling down barely moves it
        drag = (float) (d > 0 ? d : -Math.sqrt(-d) * 2);
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (noteSwipe) {
            Phone.Banner b = swipeNote;
            noteSwipe = false;
            swipeNote = null;
            b.held = false;
            if (Math.abs(b.dragX) > 50) b.fling(b.dragX < 0 ? -1 : 1);
            else b.dragX = 0;
            return true;
        }
        swipeNote = null;
        boolean was = swiping;
        swiping = false;
        if (was && drag > 60) {
            float from = Math.min(0.9f, dragShown / G.H);
            drag = 0;
            dragShown = 0;
            notes.clear();
            Phone.get().unlock(from);
            return true;
        }
        boolean moved = Math.abs(drag) > 4;
        drag = 0;
        if (moved) return true; // not far enough: it springs back
        return super.mouseReleased(x, y, button);
    }

    /** where the lock screen is drawn (it eases toward your finger, and back down when let go) */
    public static float shown() { return dragShown; }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        dragShown += (drag - dragShown) * (swiping ? 0.6f : 0.3f);
        if (Math.abs(drag - dragShown) < 0.2f) dragShown = drag;
        var pose = g.g.pose();
        pose.pushMatrix();
        pose.translate(0, -Math.max(dragShown, -30));
        drawLock(g, mx, my, pt);
        pose.popMatrix();
    }

    // ---------- customizing (hold the lock screen) ----------
    private boolean customizing;
    private float custT, sheetT;
    /** 0 none, 1 font & colour, 2 widgets */
    private int sheet;
    private int sheetShown;
    public static final int[] COLORS = {0xFFFFFFFF, 0xFFFFD1DC, 0xFFFF6B6B, 0xFFFFB347, 0xFFFFE66D, 0xFF7CF29C, 0xFF6EC6FF, 0xFFB39DFF};

    private void drawLock(G g, int mx, int my, float pt) {
        Settings s = Settings.get();
        if (!customizing && holding(520) && Math.abs(drag) < 4) {
            customizing = true;
            swiping = false;
            drag = 0;
            cancelPress();
            dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.5f, 0.35f);
        }
        custT += ((customizing ? 1f : 0f) - custT) * 0.25f;
        sheetT += ((sheet != 0 ? 1f : 0f) - sheetT) * (sheet != 0 ? 0.28f : 0.35f);
        if (sheet != 0) sheetShown = sheet;
        String wp = "same".equals(s.lockWallpaper) ? s.wallpaper : s.lockWallpaper;
        Wallpapers.draw(g, wp, 0, 0, G.W, G.H);
        g.fill(0, 0, G.W, G.H, 0x22000000);

        // padlock: the shackle lifts open as you swipe
        float open = Math.max(0, Math.min(1, dragShown / 60f));
        int lift = Math.round(open * 3);
        g.fill(G.W / 2 - 3, 21 - lift, 1, 4 + lift, 0xFFFFFFFF);
        g.fill(G.W / 2 + 2, 21 - lift + (open > 0.5f ? 2 : 0), 1, 4 + lift - (open > 0.5f ? 2 : 0), 0xFFFFFFFF);
        g.fill(G.W / 2 - 2, 20 - lift, 4, 1, 0xFFFFFFFF);
        g.round(G.W / 2 - 4, 24, 8, 7, 2, 0xFFFFFFFF);

        LocalDate d = LocalDate.now();
        String date = d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault()) + ", "
            + d.getMonth().getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + d.getDayOfMonth();
        int col = s.lockColor | 0xFF000000;
        g.center(date, G.W / 2f, 40, (col & 0xFFFFFF) | 0xEE000000, 0.8f);
        g.clockText(PhoneRenderer.time(), G.W / 2f, 50, col, 4.2f, s.lockFont);

        int y = 100;
        // widgets under the clock
        java.util.List<String> lw = s.lockWidgets;
        if (!lw.isEmpty() || custT > 0.01f) {
            int n = lw.size(), gap = 38;
            int x0 = G.W / 2 - (n - 1) * gap / 2;
            for (int i = 0; i < n; i++) {
                int cx = x0 + i * gap;
                dev.phonemod.phone.ui.Widgets.lock(g, lw.get(i), cx, y + 16, 15, col);
                if (custT > 0.02f) {
                    int a = Math.round(custT * 255);
                    g.circle(cx - 12, y + 4, 5, (a << 24) | 0x8E8E93);
                    g.fill(cx - 15, y + 4, 7, 1, (a << 24) | 0xFFFFFF);
                    final int idx = i;
                    if (customizing && sheet == 0) hit(cx - 19, y - 3, 14, 14, () -> { s.lockWidgets.remove(idx); s.save(); });
                }
                if (!customizing) {
                    final String t = lw.get(i);
                    hit(cx - 16, y, 32, 32, () -> { Phone.get().unlock(); Phone.get().open(dev.phonemod.phone.ui.Widgets.app(t)); });
                }
            }
            y += 40;
        }
        if (custT > 0.01f) {
            // outlines around what you can change
            int a = Math.round(custT * 0xAA);
            outline(g, 14, 46, G.W - 28, 50, (a << 24) | 0xFFFFFF);
            outline(g, 14, 98, G.W - 28, 36, (a << 24) | 0xFFFFFF);
            if (lw.isEmpty()) g.center("+ Add Widgets", G.W / 2f, 112, (a << 24) | 0xFFFFFF, 0.6f);
            if (customizing && sheet == 0) {
                hit(14, 46, G.W - 28, 50, () -> { sheet = 1; dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.2f, 0.3f); });
                hit(14, 98, G.W - 28, 36, () -> { sheet = 2; dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.2f, 0.3f); });
                // put the remove badges back on top
                for (int i = 0; i < lw.size(); i++) {
                    int cx = G.W / 2 - (lw.size() - 1) * 38 / 2 + i * 38;
                    final int idx = i;
                    hit(cx - 19, 97, 14, 14, () -> { s.lockWidgets.remove(idx); s.save(); });
                }
            }
            int ty = App.STATUS - 4 - Math.round((1 - custT) * 10);
            g.round(G.W - 42, ty, 34, 14, 7, (Math.round(custT * 0xDD) << 24) | 0xF2F2F7);
            g.center("Done", G.W - 25, ty + 3.5f, (Math.round(custT * 255) << 24), 0.6f);
            if (customizing && sheet == 0) hit(G.W - 46, ty - 4, 42, 22, () -> { customizing = false; s.save(); });
        }
        if (customizing) y = Math.max(y, 140);
        // music playing: a Now Playing card under the clock, like iOS
        if (dev.phonemod.phone.media.Playing.active()) {
            g.round(8, y, G.W - 16, 52, 14, 0x99202024);
            dev.phonemod.phone.media.Playing.art(g, 16, y + 8, 22);
            g.text(g.ellipsize(dev.phonemod.phone.media.Playing.title(), G.W - 70, 0.7f), 44, y + 10, 0xFFFFFFFF, 0.7f);
            g.text(g.ellipsize(dev.phonemod.phone.media.Playing.artist(), G.W - 70, 0.5f), 44, y + 20, 0xAAFFFFFF, 0.5f);
            String src = dev.phonemod.phone.media.Playing.source();
            if (src != null) g.right(src, G.W - 18, y + 10, dev.phonemod.phone.media.Playing.sourceColor(), 0.45f);
            float f = dev.phonemod.phone.media.Playing.progress();
            g.round(16, y + 34, G.W - 32, 2, 1, 0x44FFFFFF);
            g.round(16, y + 34, Math.max(2, Math.round((G.W - 32) * f)), 2, 1, 0xDDFFFFFF);
            int cy = y + 44;
            MusicApp.prevIcon(g, G.W / 2 - 30, cy, 4, 0xFFFFFFFF);
            hit(G.W / 2 - 42, cy - 8, 24, 16, dev.phonemod.phone.media.Playing::previous);
            MusicApp.playIcon(g, G.W / 2, cy, 5, 0xFFFFFFFF, !dev.phonemod.phone.media.Playing.playing());
            hit(G.W / 2 - 10, cy - 8, 20, 16, dev.phonemod.phone.media.Playing::toggle);
            MusicApp.nextIcon(g, G.W / 2 + 30, cy, 4, 0xFFFFFFFF);
            hit(G.W / 2 + 18, cy - 8, 24, 16, dev.phonemod.phone.media.Playing::next);
            y += 58;
        }
        notes.removeIf(b -> b.flungAt > 0 && System.currentTimeMillis() - b.flungAt > 260);
        rows.clear();
        rowNotes.clear();
        boolean any = false;
        for (Phone.Banner b : notes) if (b.flungAt == 0) any = true;
        if (!any) clearArmed = false;
        if (!notes.isEmpty()) {
            // header: the X turns into "Clear" (like iOS), and that clears them all
            float ha = any ? 1f : 0f;
            if (ha > 0) {
                g.text("Notification Center", 12, y + 2, 0xDDFFFFFF, 0.65f);
                if (clearArmed) {
                    g.round(G.W - 50, y - 1, 40, 13, 6, 0x66000000);
                    g.center("Clear", G.W - 30f, y + 2, 0xFFFFFFFF, 0.55f);
                    hit(G.W - 52, y - 4, 44, 19, () -> {
                        int i = 0;
                        for (Phone.Banner b : notes) { b.fling(1); b.flungAt += 35L * i++; }
                        clearArmed = false;
                        dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.2f, 0.4f);
                    });
                } else {
                    g.circle(G.W - 18, y + 5, 6, 0x66000000);
                    g.center("x", G.W - 18f, y + 2, 0xFFFFFFFF, 0.6f);
                    hit(G.W - 30, y - 4, 24, 19, () -> clearArmed = true);
                }
            }
            y += 16;
        }
        for (Phone.Banner b : notes) {
            b.animate();
            if (Float.isNaN(b.lockY)) b.lockY = y;
            b.lockY += (y - b.lockY) * 0.3f;
            int ry = Math.round(b.lockY);
            int bx = 8 + Math.round(b.shownX);
            float fade = Math.max(0f, 1f - Math.abs(b.shownX) / 220f);
            if (fade > 0.02f) PhoneRenderer.drawBanner(g, b, bx, ry, G.W - 16);
            rows.add(new float[]{ry});
            rowNotes.add(b);
            final Phone.Banner fb = b;
            if (b.flungAt == 0) hit(8, ry, G.W - 16, 36, () -> {
                if (noteSwipe) return;
                notes.remove(fb);
                Phone.get().unlock();
                if (fb.onClick != null) fb.onClick.run();
            });
            if (b.flungAt == 0 || System.currentTimeMillis() < b.flungAt) y += 40;
            if (y > G.H - 90) break;
        }

        // flashlight + camera buttons
        boolean fl = dev.phonemod.phone.render.Flashlight.on();
        g.circle(30, G.H - 40, 14, fl ? 0xFFFFFFFF : 0x66000000);
        g.image(dev.phonemod.phone.Ids.of("textures/ui/flashlight.png"), 23, G.H - 47, 14, 14, 64, 64, fl ? 0xFF1C1C1E : 0xFFFFFFFF);
        hit(16, G.H - 54, 28, 28, dev.phonemod.phone.render.Flashlight::toggle);
        g.circle(G.W - 30, G.H - 40, 14, 0x66000000);
        g.round(G.W - 37, G.H - 44, 14, 9, 2, 0xFFFFFFFF);
        g.circle(G.W - 30, G.H - 40, 2, 0xFF333333);
        hit(G.W - 44, G.H - 54, 28, 28, () -> { Phone.get().unlock(); Phone.get().open("camera"); });

        // "Swipe up to open" gently pulses, fading out as you swipe
        double t = System.currentTimeMillis() / 1000.0;
        float pulse = 0.55f + 0.45f * (float) (0.5 + 0.5 * Math.sin(t * 2.6));
        int a = Math.round(pulse * 210 * (1 - open) * (1 - custT));
        if (a > 4) g.center("Swipe up to open", G.W / 2f, G.H - 22 - (float) Math.abs(Math.sin(t * 1.3)) * 2, (a << 24) | 0xFFFFFF, 0.6f);
        if (sheetT > 0.002f) drawSheet(g, s);
    }

    private static void outline(G g, int x, int y, int w, int h, int c) {
        g.fill(x + 6, y, w - 12, 1, c);
        g.fill(x + 6, y + h - 1, w - 12, 1, c);
        g.fill(x, y + 6, 1, h - 12, c);
        g.fill(x + w - 1, y + 6, 1, h - 12, c);
        // soft corners
        int[][] cs = {{x + 1, y + 3}, {x + 2, y + 2}, {x + 3, y + 1}, {x + 4, y + 1}, {x + 5, y}};
        for (int[] p : cs) {
            int dx = p[0] - x, dy = p[1] - y;
            g.fill(x + dx, y + dy, 1, 1, c);
            g.fill(x + w - 1 - dx, y + dy, 1, 1, c);
            g.fill(x + dx, y + h - 1 - dy, 1, 1, c);
            g.fill(x + w - 1 - dx, y + h - 1 - dy, 1, 1, c);
        }
        g.fill(x, y + 4, 1, 2, c);
        g.fill(x + w - 1, y + 4, 1, 2, c);
        g.fill(x, y + h - 6, 1, 2, c);
        g.fill(x + w - 1, y + h - 6, 1, 2, c);
    }

    /** the bottom sheet: font and colour for the clock, or widgets to add */
    private void drawSheet(G g, Settings s) {
        hits.removeIf(h -> true);
        g.fill(0, 0, G.W, G.H, ((int) (sheetT * 70) << 24));
        int h = sheetShown == 1 ? 150 : 140;
        int y0 = Math.round(G.H - h * sheetT);
        boolean dark = true;
        g.round(0, y0, G.W, h + 20, 16, dark ? 0xF21C1C1E : 0xF2F2F2F7);
        g.round(G.W / 2 - 14, y0 + 4, 28, 3, 2, 0x66888888);
        int fg = 0xFFFFFFFF;
        if (sheet != 0) hit(0, 0, G.W, y0, () -> sheet = 0);
        g.text("\u00d7", G.W - 16, y0 + 9, 0xFF8E8E93, 1.1f);
        if (sheet != 0) hit(G.W - 24, y0 + 4, 24, 20, () -> sheet = 0);
        if (sheetShown == 1) {
            g.center("Font & Color", G.W / 2f, y0 + 12, fg, 0.85f);
            int n = G.CLOCK_FONTS.length, cols = 4, tw = (G.W - 24 - 3 * 6) / cols, th = 30;
            for (int i = 0; i < n; i++) {
                int x = 12 + (i % cols) * (tw + 6), y = y0 + 28 + (i / cols) * (th + 6);
                boolean on = s.lockFont == i;
                g.round(x, y, tw, th, 8, on ? 0xFF3A3A3C : 0xFF2C2C2E);
                if (on) outline(g, x, y, tw, th, 0xFFFFFFFF);
                g.clockText("12", x + tw / 2f, y + 4, s.lockColor | 0xFF000000, 1.7f, i);
                g.center(G.CLOCK_FONT_NAMES[i], x + tw / 2f, y + th - 8, 0xAAFFFFFF, 0.4f);
                final int idx = i;
                if (sheet != 0) hit(x, y, tw, th, () -> { s.lockFont = idx; s.save(); dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.3f, 0.25f); });
            }
            int cy = y0 + 28 + 2 * (th + 6) + 12;
            int gap = (G.W - 24) / COLORS.length;
            for (int i = 0; i < COLORS.length; i++) {
                int cx = 12 + gap * i + gap / 2;
                boolean on = (s.lockColor | 0xFF000000) == COLORS[i];
                if (on) { g.circle(cx, cy, 9, 0xFFFFFFFF); g.circle(cx, cy, 8, 0xFF1C1C1E); }
                g.circle(cx, cy, on ? 6 : 7, COLORS[i]);
                final int c = COLORS[i];
                if (sheet != 0) hit(cx - 9, cy - 9, 18, 18, () -> { s.lockColor = c; s.save(); dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.3f, 0.25f); });
            }
        } else {
            g.center("Add Widgets", G.W / 2f, y0 + 12, fg, 0.85f);
            g.center(s.lockWidgets.size() >= 4 ? "Remove one to add another (up to 4)" : "Tap to add under the clock", G.W / 2f, y0 + 22, 0xFF8E8E93, 0.45f);
            String[] types = dev.phonemod.phone.ui.Widgets.LOCK;
            int cols = 3, tw = (G.W - 24 - 2 * 6) / cols, th = 46;
            for (int i = 0; i < types.length; i++) {
                int x = 12 + (i % cols) * (tw + 6), y = y0 + 32 + (i / cols) * (th + 6);
                boolean added = s.lockWidgets.contains(types[i]);
                g.round(x, y, tw, th, 10, 0xFF2C2C2E);
                dev.phonemod.phone.ui.Widgets.lock(g, types[i], x + tw / 2, y + 18, 13, s.lockColor | 0xFF000000);
                g.center(dev.phonemod.phone.ui.Widgets.LOCK_NAMES[i], x + tw / 2f, y + th - 9, added ? 0xFF8E8E93 : 0xFFFFFFFF, 0.42f);
                if (added) g.right("\u2713", x + tw - 5, y + 4, 0xFF34C759, 0.6f);
                final String t = types[i];
                if (sheet != 0) hit(x, y, tw, th, () -> {
                    if (s.lockWidgets.contains(t)) s.lockWidgets.remove(t);
                    else if (s.lockWidgets.size() < 4) s.lockWidgets.add(t);
                    s.save();
                    dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.3f, 0.25f);
                });
            }
        }
    }

    // test hooks
    public void testCustomize(int sheet) { customizing = true; custT = 1f; this.sheet = sheet; sheetT = sheet != 0 ? 1f : 0f; if (sheet != 0) sheetShown = sheet; }

    public void testDone() { customizing = false; custT = 0; sheet = 0; sheetT = 0; }

    @Override
    protected boolean tap(double x, double y) {
        if (super.tap(x, y)) return true;
        if (customizing) { if (sheet != 0) sheet = 0; return true; }
        Phone.get().unlock();
        notes.clear();
        return true;
    }

    @Override
    public void onClose() { customizing = false; sheet = 0; }
}
