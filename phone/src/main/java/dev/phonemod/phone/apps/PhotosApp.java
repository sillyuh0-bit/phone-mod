package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.Photos;
import dev.phonemod.phone.net.Net;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.Theme;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Photos, like the iPhone's: a tight grid split by day, a photo grows out of its square when you tap
 * it (and shrinks back into it), swipe sideways between photos, scroll to zoom and drag to look
 * around, tap to hide the bars. Favourite, share, set as wallpaper or delete from the bottom bar.
 */
public final class PhotosApp extends BaseApp {
    private int openIndex = -1;
    private boolean sharing, confirmDelete, favoritesOnly, chrome = true;
    /** the grid square the open photo grew from, and the time it started (+) or started closing (-) */
    private float[] fromRect;
    private long heroStart;
    private boolean closing;
    /** sideways swipe between photos: finger offset, and the eased offset that is drawn */
    private float swipe, swipeShown;
    private boolean swiping, panning;
    private double pressX, pressY, lastX, lastY;
    private long pressAt, lastTapAt;
    /** zoom on the open photo (1 = fit) and where you've moved it */
    private float zoom = 1f, zoomShown = 1f, panX, panY;

    private final List<float[]> cellRects = new ArrayList<>();
    private List<Path> shownList = List.of();

    public PhotosApp() { super("photos", "Photos"); }

    @Override public String description() { return "Your camera roll"; }

    @Override public boolean supportsLandscape() { return true; }

    // the photo view does its own grow / shrink, so the page doesn't also slide
    @Override protected int pageDepth() { return sharing ? 1 : 0; }

    @Override protected Object pageKey() { return sharing; }

    @Override
    public boolean back() {
        if (sharing) { sharing = false; return true; }
        if (openIndex >= 0) { closePhoto(); return true; }
        return false;
    }

    @Override public boolean lightStatusBar() { return openIndex >= 0 || Theme.dark(); }

    @Override public boolean fullscreen() { return openIndex >= 0 && !chrome; }

    private List<Path> photos() {
        List<Path> all = Photos.list();
        if (!favoritesOnly) return all;
        List<Path> l = new ArrayList<>();
        for (Path p : all) if (Settings.get().favorites.contains(p.getFileName().toString())) l.add(p);
        return l;
    }

    private void openPhoto(int i, float[] rect) {
        openIndex = i;
        fromRect = rect;
        heroStart = System.nanoTime();
        closing = false;
        confirmDelete = false;
        chrome = true;
        zoom = zoomShown = 1f;
        panX = panY = 0;
        swipe = swipeShown = 0;
    }

    private void closePhoto() {
        if (closing) return;
        if (player != null) { player.close(); player = null; }
        closing = true;
        heroStart = System.nanoTime();
        zoom = 1f;
        panX = panY = 0;
        // shrink back into its square (it may be another photo than the one opened, after swiping)
        fromRect = openIndex < cellRects.size() ? cellRects.get(openIndex) : null;
    }

    private float heroT() { return Math.min(1f, (System.nanoTime() - heroStart) / 1e6f / 320f); }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        shownList = photos();
        if (openIndex >= shownList.size()) openIndex = shownList.isEmpty() ? -1 : shownList.size() - 1;
        boolean overlay = openIndex >= 0;
        // the grid stays underneath while a photo grows out of it / shrinks back
        float t = heroT();
        float ease = 1 - (float) Math.pow(1 - t, 3);
        float showGrid = overlay ? (closing ? 1 : 1 - ease) : 1;
        if (showGrid > 0.001f || !overlay) drawGrid(g, overlay ? -1 : mx, overlay ? -1 : my);
        if (overlay) {
            if (closing && t >= 1f) { openIndex = -1; closing = false; return; }
            float e = closing ? 1 - ease : ease;
            hits.clear(); // only the photo's own buttons now
            drawPhoto(g, e);
        }
    }

    // ---------- the grid ----------

    private void drawGrid(G g, int mx, int my) {
        background(g);
        List<Path> photos = shownList;
        viewTop = App.STATUS + 50;
        viewBottom = G.H - 6;
        int cols = G.W > G.H ? 5 : 3;
        int gap = 1, cell = (G.W - (cols - 1) * gap) / cols;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        cellRects.clear();
        int y = viewTop - (int) scroll;
        LocalDate lastDay = null;
        int col = 0;
        for (int i = 0; i < photos.size(); i++) {
            Path p = photos.get(i);
            LocalDate day = dayOf(p);
            if (day != null && !day.equals(lastDay)) {
                // a new day starts a new row, with a heading like iOS' "Today" / "Mon, 7 Dec"
                if (col != 0) { y += cell + gap; col = 0; }
                y += 4;
                g.text(dayLabel(day), 6, y + 2, Theme.text(), 0.7f);
                y += 14;
                lastDay = day;
            }
            int x = col * (cell + gap);
            cellRects.add(new float[]{x, y, cell, cell});
            if (visible(y, cell)) {
                DynImage img = Images.file(p, 256);
                if (img != null) g.cover(img.id, x, y, cell, cell, img.width(), img.height());
                else g.fill(x, y, cell, cell, Theme.bg2());
                if (dev.phonemod.phone.media.Video.isVideo(p)) {
                    long ms = dev.phonemod.phone.media.Video.durationMs(p);
                    g.fill(x, y + cell - 12, cell, 12, 0x55000000);
                    g.right(ms / 60000 + ":" + String.format("%02d", (ms / 1000) % 60), x + cell - 3, y + cell - 9, 0xFFFFFFFF, 0.5f);
                }
                if (Settings.get().favorites.contains(p.getFileName().toString()))
                    g.image(Ids.of("textures/ui/heart.png"), x + 3, y + cell - 11, 8, 8, 64, 64, 0xFFFFFFFF);
                final int idx = i;
                final float[] r = {x, y, cell, cell};
                hit(x, Math.max(y, viewTop), cell, cell, () -> openPhoto(idx, r));
            }
            col++;
            if (col == cols) { col = 0; y += cell + gap; }
        }
        if (col != 0) y += cell + gap;
        contentHeight = y + (int) scroll - viewTop + 8;
        g.unclip();

        g.fill(0, 0, G.W, viewTop, Theme.bg());
        g.text(favoritesOnly ? "Favorites" : "Library", 12, App.STATUS + 4, Theme.text(), 1.6f);
        g.right(photos.size() + (photos.size() == 1 ? " photo" : " photos"), G.W - 10, App.STATUS + 10, Theme.sub(), 0.6f);
        // All Photos / Favorites switch
        int sx = 12, sy = App.STATUS + 30, sw = G.W - 24;
        g.round(sx, sy, sw, 15, 7, Theme.field());
        float k = favAnim += ((favoritesOnly ? 1f : 0f) - favAnim) * 0.3f;
        g.round(Math.round(sx + 1 + k * (sw / 2f - 1)), sy + 1, sw / 2 - 1, 13, 6, Theme.dark() ? 0xFF636366 : 0xFFFFFFFF);
        g.center("All Photos", sx + sw / 4f, sy + 4, Theme.text(), 0.55f);
        g.center("Favorites", sx + sw * 3 / 4f, sy + 4, Theme.text(), 0.55f);
        hit(sx, sy, sw / 2, 15, () -> { favoritesOnly = false; scroll = scrollTarget = 0; });
        hit(sx + sw / 2, sy, sw / 2, 15, () -> { favoritesOnly = true; scroll = scrollTarget = 0; });
        g.hline(0, viewTop - 1, G.W, Theme.line());
        if (photos.isEmpty()) {
            g.center(favoritesOnly ? "No favorites yet" : "No photos yet", G.W / 2f, viewTop + 50, Theme.sub(), 0.8f);
            if (!favoritesOnly) button(g, "Open Camera", G.W / 2 - 40, viewTop + 66, 80, 18, Theme.BLUE, 0xFFFFFFFF, () -> Phone.get().open("camera"));
        }
    }

    private float favAnim;

    private static LocalDate dayOf(Path p) {
        String n = p.getFileName().toString();
        try { return LocalDate.parse(n.substring(0, 10)); } catch (Exception e) { return null; }
    }

    private static String dayLabel(LocalDate d) {
        LocalDate now = LocalDate.now();
        if (d.equals(now)) return "Today";
        if (d.equals(now.minusDays(1))) return "Yesterday";
        String s = d.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.getDefault()) + ", "
            + d.getMonth().getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + d.getDayOfMonth();
        return d.getYear() == now.getYear() ? s : s + ", " + d.getYear();
    }

    // ---------- one photo ----------

    private void drawPhoto(G g, float e) {
        int bgA = Math.round(255 * e);
        g.fill(0, 0, G.W, G.H, bgA << 24);
        // eased swipe and zoom
        swipeShown += (swipe - swipeShown) * (swiping ? 0.7f : 0.28f);
        if (Math.abs(swipe - swipeShown) < 0.3f) swipeShown = swipe;
        zoomShown += (zoom - zoomShown) * 0.3f;
        if (Math.abs(zoom - zoomShown) < 0.002f) zoomShown = zoom;

        for (int k = -1; k <= 1; k++) {
            int idx = openIndex + k;
            if (idx < 0 || idx >= shownList.size()) continue;
            float off = k * (G.W + 12) + swipeShown;
            if (k != 0 && Math.abs(off) > G.W + 10) continue;
            Path ip = shownList.get(idx);
            DynImage img = Images.file(ip, 1080);
            DynImage thumb = Images.file(ip, 256);
            DynImage use = img != null ? img : thumb;
            if (k == 0 && dev.phonemod.phone.media.Video.isVideo(ip) && e >= 0.98f && !closing) {
                if (player == null || !player.path.equals(ip)) { if (player != null) player.close(); player = new dev.phonemod.phone.media.Video.Player(ip); }
                player.update();
                if (player.ready && player.image() != null) { use = player.image(); videoNow = true; }
            }
            if (use == null) continue;
            float s = Math.min((float) G.W / use.width(), (float) (G.H - 40) / use.height());
            float w = use.width() * s, h = use.height() * s;
            float x = (G.W - w) / 2f + off, y = (G.H - h) / 2f;
            if (k == 0) {
                // zoomed in
                float z = zoomShown;
                x = G.W / 2f - (G.W / 2f - x) * z + panX;
                y = G.H / 2f - (G.H / 2f - y) * z + panY;
                w *= z;
                h *= z;
                // growing out of / shrinking into its grid square
                if (e < 1f && fromRect != null) {
                    float[] r = fromRect;
                    // the square shows the middle of the photo, so start from that crop
                    x = lerp(r[0], x, e); y = lerp(r[1], y, e); w = lerp(r[2], w, e); h = lerp(r[3], h, e);
                }
            }
            if (k == 0 && videoNow) player.draw(g, x, y, w, h, false);
            else g.image(use.id, x, y, w, h, use.width(), use.height());
            if (k == 0) videoNow = false;
        }

        if (e < 0.98f || closing) { if (player != null) { player.close(); player = null; } return; }
        Path cur = shownList.get(openIndex);
        boolean isVideo = dev.phonemod.phone.media.Video.isVideo(cur);
        if (!isVideo && player != null) { player.close(); player = null; }
        if (!chrome) return;
        if (trimPath != null && !trimPath.equals(cur)) trimPath = null;
        boolean trimming = trimPath != null;
        if (isVideo && player != null && player.ready && !trimming) {
            // play / pause in the middle, and the scrubber above the bottom bar
            if (!player.playing()) {
                g.circle(G.W / 2, G.H / 2, 18, 0x88000000);
                dev.phonemod.phone.apps.MusicApp.playIcon(g, G.W / 2 + 2, G.H / 2, 9, 0xFFFFFFFF, true);
            }
            hit(G.W / 2 - 22, G.H / 2 - 22, 44, 44, player::toggle);
            int sy = G.H - 56;
            float f = player.durationMs() == 0 ? 0 : player.position() / (float) player.durationMs();
            g.round(12, sy, G.W - 24, 3, 2, 0x55FFFFFF);
            g.round(12, sy, Math.max(3, Math.round((G.W - 24) * f)), 3, 2, 0xFFFFFFFF);
            g.text(fmt(player.position()), 12, sy - 9, 0xCCFFFFFF, 0.45f);
            g.right(fmt(player.durationMs()), G.W - 12, sy - 9, 0xCCFFFFFF, 0.45f);
            scrubY = sy;
            hit(12, sy - 6, G.W - 24, 14, () -> {});
        } else scrubY = -100;
        // top bar: back, date
        g.fill(0, 0, G.W, App.STATUS + 22, 0xCC000000);
        g.text("<", 8, App.STATUS + 6, Theme.BLUE, 1.1f);
        g.text("Library", 17, App.STATUS + 7, Theme.BLUE, 0.8f);
        hit(0, App.STATUS, 70, 22, this::closePhoto);
        LocalDate d = dayOf(cur);
        if (d != null) g.center(dayLabel(d), G.W / 2f, App.STATUS + 4, 0xFFFFFFFF, 0.7f);
        String name = cur.getFileName().toString();
        if (name.length() >= 19) g.center(name.substring(11, 16).replace('-', ':'), G.W / 2f, App.STATUS + 13, 0xAAFFFFFF, 0.5f);

        if (sharing) { drawShare(g); return; }
        if (trimming) { drawTrim(g, cur); return; }

        // bottom bar: share, favourite, wallpaper, delete
        int y = G.H - 36;
        g.fill(0, y - 6, G.W, 42, 0xCC000000);
        boolean fav = Settings.get().favorites.contains(name);
        if (!isVideo) icon(g, "share", G.W * 1 / 8, y + 6, 0xFF0A84FF, () -> sharing = true);
        else if (player != null && player.ready) {
            g.center("Edit", G.W * 1 / 8f, y + 4, 0xFF0A84FF, 0.75f);
            hit(G.W / 8 - 16, y - 4, 32, 24, () -> { trimPath = cur; trimA = 0; trimB = 1; player.seek(0); player.play(); });
        }
        icon(g, fav ? "heart" : "heart_line", G.W * 3 / 8, y + 6, fav ? 0xFFFF375F : 0xFF0A84FF, () -> {
            if (!Settings.get().favorites.remove(name)) Settings.get().favorites.add(name);
            Settings.get().save();
            heartPop = System.currentTimeMillis();
            Sounds.play(Sounds.TAP, 1.3f, 0.4f);
        });
        if (!isVideo) icon(g, "wallpaper", G.W * 5 / 8, y + 6, 0xFF0A84FF, () -> {
            Settings s = Settings.get();
            s.wallpaper = "p:" + cur.getFileName();
            s.save();
            Phone.get().notify("Settings", "Wallpaper set", null, "settings", null);
        });
        icon(g, "trash", G.W * 7 / 8, y + 6, 0xFF0A84FF, () -> confirmDelete = true);

        if (confirmDelete) {
            // iOS-style action sheet
            g.fill(0, 0, G.W, G.H, 0x66000000);
            hit(0, 0, G.W, G.H, () -> confirmDelete = false);
            int sy = G.H - 92;
            g.round(8, sy, G.W - 16, 46, 12, 0xF02C2C2E);
            g.center("This photo will be deleted.", G.W / 2f, sy + 8, 0xFF8E8E93, 0.55f);
            g.hline(8, sy + 22, G.W - 16, 0xFF3A3A3C);
            g.center("Delete Photo", G.W / 2f, sy + 30, Theme.RED, 0.8f);
            hit(8, sy + 22, G.W - 16, 24, () -> {
                Photos.delete(cur);
                confirmDelete = false;
                List<Path> now = photos();
                if (now.isEmpty()) { openIndex = -1; return; }
                openIndex = Math.min(openIndex, now.size() - 1);
            });
            g.round(8, sy + 50, G.W - 16, 24, 12, 0xF02C2C2E);
            g.center("Cancel", G.W / 2f, sy + 58, Theme.BLUE, 0.8f);
            hit(8, sy + 50, G.W - 16, 24, () -> confirmDelete = false);
        }
    }

    private long heartPop;

    // ---------- trimming a video ----------
    private Path trimPath;
    private float trimA, trimB = 1;
    private int trimDrag; // 1 = start handle, 2 = end handle
    private boolean trimSaving;
    private static final int TRIM_X = 18, TRIM_H = 26;

    private int trimY() { return G.H - 78; }

    private void drawTrim(G g, Path cur) {
        var pl = player;
        long ms = pl == null ? 0 : pl.durationMs();
        // keep playing inside the part being kept
        if (pl != null && pl.ready && ms > 0 && trimDrag == 0) {
            float f = pl.position() / (float) ms;
            if (f >= trimB - 0.002f || f < trimA - 0.01f) { pl.seek(trimA); pl.play(); }
        }
        if (pl != null) hit(0, App.STATUS + 22, G.W, trimY() - App.STATUS - 30, pl::toggle);
        g.fill(0, trimY() - 22, G.W, G.H - trimY() + 22, 0xE6000000);
        g.center("Trim", G.W / 2f, trimY() - 16, 0xFFFFFFFF, 0.7f);
        int x0 = TRIM_X, w = G.W - 2 * TRIM_X, y = trimY();
        // the whole clip, dimmed outside what's kept
        g.round(x0, y, w, TRIM_H, 5, 0xFF2C2C2E);
        for (int i = 0; i < 12; i++) g.fill(x0 + 3 + i * (w - 6) / 12, y + 4, 1, TRIM_H - 8, 0x22FFFFFF);
        int ax = Math.round(x0 + w * trimA), bx = Math.round(x0 + w * trimB);
        int yellow = 0xFFFFD60A;
        g.round(ax, y, bx - ax, TRIM_H, 5, yellow);
        g.round(ax + 6, y + 2, Math.max(0, bx - ax - 12), TRIM_H - 4, 3, 0xFF3A3A3C);
        g.fill(ax + 2, y + 9, 1, TRIM_H - 18, 0xFF000000);
        g.fill(bx - 4, y + 9, 1, TRIM_H - 18, 0xFF000000);
        if (pl != null && ms > 0) {
            int px = Math.round(x0 + w * (pl.position() / (float) ms));
            g.round(px - 1, y - 3, 2, TRIM_H + 6, 1, 0xFFFFFFFF);
        }
        long keep = Math.round((trimB - trimA) * ms);
        g.center(fmt(Math.round(trimA * ms)) + "  -  " + fmt(Math.round(trimB * ms)) + "   (" + String.format("%.1f", keep / 1000f) + "s)", G.W / 2f, y + TRIM_H + 6, 0xCCFFFFFF, 0.5f);
        // cancel / save
        int by = G.H - 32;
        g.text("Cancel", 14, by, 0xFFFFFFFF, 0.75f);
        hit(4, by - 8, 60, 24, () -> trimPath = null);
        boolean changed = trimA > 0.002f || trimB < 0.998f;
        String save = trimSaving ? "Saving..." : "Save as New Clip";
        g.right(save, G.W - 14, by, changed && !trimSaving ? yellow : 0x66FFFFFF, 0.75f);
        if (changed && !trimSaving) hit(G.W - 110, by - 8, 106, 24, () -> {
            trimSaving = true;
            long a = Math.round(trimA * ms), b = Math.round(trimB * ms);
            dev.phonemod.phone.media.Images.WORKER.submit(() -> {
                Path made = null;
                try { made = dev.phonemod.phone.media.Video.trim(cur, a, b); } catch (Exception e) { System.err.println("[phone] trim failed: " + e); }
                final Path res = made;
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    trimSaving = false;
                    trimPath = null;
                    if (res == null) { Phone.get().notify("Photos", "Couldn't save the clip", null, "photos", null); return; }
                    List<Path> now = photos();
                    int i = now.indexOf(res);
                    if (i >= 0) openIndex = i;
                    Phone.get().notify("Photos", "Saved the trimmed clip", null, "photos", null);
                });
            });
        });
    }

    /** test hook: trim the open video to its middle and save */
    public void testTrim() {
        if (openIndex < 0) return;
        Path cur = shownList.get(openIndex);
        trimPath = cur;
        trimA = 0.25f;
        trimB = 0.75f;
    }

    public boolean trimming() { return trimPath != null; }
    private dev.phonemod.phone.media.Video.Player player;
    private int scrubY = -100;
    private boolean videoNow;
    private boolean scrubbing, scrubResume;

    @Override
    public void onClose() { if (player != null) { player.close(); player = null; } }

    private static String fmt(long ms) { return ms / 60000 + ":" + String.format("%02d", (ms / 1000) % 60); }

    private void icon(G g, String name, int cx, int cy, int color, Runnable r) {
        float s = 13;
        if (name.startsWith("heart") && System.currentTimeMillis() - heartPop < 300) {
            float t = (System.currentTimeMillis() - heartPop) / 300f;
            s *= 1 + 0.35f * (float) Math.sin(t * Math.PI);
        }
        g.image(Ids.of("textures/ui/" + name + ".png"), cx - s / 2, cy - s / 2 + 2, s, s, 64, 64, color);
        hit(cx - 14, cy - 10, 28, 26, r);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    // ---------- touch on the open photo ----------

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (openIndex < 0 || sharing || confirmDelete || closing) return super.mouseClicked(x, y, button);
        if (trimPath != null && player != null && y > trimY() - 8 && y < trimY() + TRIM_H + 8) {
            int w = G.W - 2 * TRIM_X;
            float f = (float) ((x - TRIM_X) / w);
            trimDrag = Math.abs(f - trimA) <= Math.abs(f - trimB) ? 1 : 2;
            player.pause();
            mouseDragged(x, y, 0, 0);
            return true;
        }
        pressX = lastX = x; pressY = lastY = y; pressAt = System.currentTimeMillis();
        swiping = false; panning = false;
        if (player != null && chrome && Math.abs(y - scrubY) < 8) {
            scrubbing = true;
            scrubResume = player.playing();
            player.pause();
            player.seek((float) ((x - 12) / (G.W - 24)));
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (openIndex < 0 || sharing || confirmDelete || closing) return super.mouseDragged(x, y, dx, dy);
        if (trimDrag != 0 && player != null) {
            float f = (float) Math.max(0, Math.min(1, (x - TRIM_X) / (G.W - 2 * TRIM_X)));
            float gap = Math.min(0.5f, 500f / Math.max(1, player.durationMs()));
            if (trimDrag == 1) trimA = Math.min(f, trimB - gap); else trimB = Math.max(f, trimA + gap);
            player.seek(trimDrag == 1 ? trimA : trimB);
            return true;
        }
        if (scrubbing) { player.seek((float) ((x - 12) / (G.W - 24))); return true; }
        double mx = x - lastX, my = y - lastY;
        lastX = x; lastY = y;
        if (zoom > 1.01f) {
            panning = true;
            panX += (float) mx;
            panY += (float) my;
            return true;
        }
        if (!swiping && Math.abs(x - pressX) > 5) swiping = true;
        if (swiping) {
            float d = (float) (x - pressX);
            // the ends push back
            if ((openIndex == 0 && d > 0) || (openIndex == shownList.size() - 1 && d < 0)) d *= 0.35f;
            swipe = d;
        } else if (y - pressY > 40) {
            // pull down to close, like iOS
            closePhoto();
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (openIndex < 0 || sharing || confirmDelete || closing) return super.mouseReleased(x, y, button);
        cancelPress();
        if (trimDrag != 0) { trimDrag = 0; if (player != null) { player.seek(trimA); player.play(); } return true; }
        if (scrubbing) { scrubbing = false; if (scrubResume && player != null) player.play(); return true; }
        if (swiping) {
            swiping = false;
            float d = (float) (x - pressX);
            if (d < -50 && openIndex < shownList.size() - 1) { openIndex++; swipeShown += G.W + 12; }
            else if (d > 50 && openIndex > 0) { openIndex--; swipeShown -= G.W + 12; }
            swipe = 0;
            return true;
        }
        if (panning) { panning = false; return true; }
        boolean tapped = Math.abs(x - pressX) + Math.abs(y - pressY) < 5;
        if (tapped) {
            // a button?
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit h = hits.get(i);
                if (G.in(x, y, h.x(), h.y(), h.w(), h.h())) { h.action().run(); return true; }
            }
            long now = System.currentTimeMillis();
            if (now - lastTapAt < 300) {
                // double tap: zoom in / out
                zoom = zoom > 1.01f ? 1f : 2.2f;
                panX = panY = 0;
                lastTapAt = 0;
            } else {
                lastTapAt = now;
                chrome = !chrome;
            }
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (openIndex >= 0 && !sharing) {
            zoom = Math.max(1f, Math.min(4f, zoom * (float) Math.pow(1.15, amount)));
            if (zoom <= 1.01f) { zoom = 1f; panX = panY = 0; }
            return true;
        }
        return super.mouseScrolled(x, y, amount);
    }

    @Override
    public boolean keyPressed(int key, int mods) {
        if (openIndex >= 0 && !sharing) {
            if (key == org.lwjgl.glfw.com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT && openIndex < shownList.size() - 1) { openIndex++; swipeShown += G.W + 12; return true; }
            if (key == org.lwjgl.glfw.com.mojang.blaze3d.platform.InputConstants.KEY_LEFT && openIndex > 0) { openIndex--; swipeShown -= G.W + 12; return true; }
        }
        return false;
    }

    // test hook
    public void openFirst() { if (!Photos.list().isEmpty()) openPhoto(0, new float[]{0, App.STATUS + 68, G.W / 3f, G.W / 3f}); }

    private void drawShare(G g) {
        int top = G.H / 2;
        g.fill(0, 0, G.W, G.H, 0x55000000);
        g.round(0, top, G.W, G.H - top + 20, 14, Theme.bg2());
        g.text("Send to", 12, top + 10, Theme.text(), 0.85f);
        g.right("Cancel", G.W - 12, top + 11, Theme.BLUE, 0.7f);
        hit(G.W - 50, top + 4, 50, 18, () -> sharing = false);
        int y = top + 26;
        List<PhoneData.Person> people = PhoneData.get().sortedContacts();
        if (people.isEmpty()) g.center("No contacts yet", G.W / 2f, y + 20, Theme.sub(), 0.7f);
        Path photo = shownList.get(openIndex);
        for (PhoneData.Person p : people) {
            if (y > G.H - 30) break;
            g.face(p.id(), p.name, 12, y, 18);
            g.text(p.name, 36, y + 5, Theme.text(), 0.75f);
            String id = p.uuid;
            hit(0, y - 2, G.W, 22, () -> {
                Net.sendPhoto(id, photo);
                sharing = false;
                Phone.get().notify("Messages", "Photo sent to " + p.name, null, "messages", null);
            });
            y += 24;
        }
    }
}
