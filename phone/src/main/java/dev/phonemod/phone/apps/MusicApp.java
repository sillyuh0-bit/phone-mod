package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.media.MusicPlayer;
import dev.phonemod.phone.media.NowPlaying;
import dev.phonemod.phone.media.MusicPlayer.Song;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.Theme;

import java.util.List;

/**
 * Music, like the iPhone's: your music discs as a library, a mini player along the bottom, and the
 * full Now Playing screen sliding up from it (big disc art, progress, controls, shuffle and repeat).
 */
public final class MusicApp extends BaseApp {
    private static final int PINK = 0xFFFA2D48;
    private boolean nowOpen;
    private long nowAt;
    private boolean showAll;
    /** the Playlists tab: saved Spotify playlists */
    private boolean playlists, editLinks;
    private final dev.phonemod.phone.ui.TextField linkField = new dev.phonemod.phone.ui.TextField("Paste a Spotify playlist link");
    private float segShown;
    private long addedNoteAt;
    private String addedNote;

    public MusicApp() {
        super("music", "Music");
        linkField.maxLength = 300;
        linkField.onSubmit = this::addLink;
    }

    @Override public boolean typing() { return linkField.focused; }

    private void addLink(String text) {
        if (text == null || text.isBlank()) return;
        if (dev.phonemod.phone.media.SpotifyLinks.add(text.trim())) {
            linkField.text = "";
            linkField.focused = false;
            addedNote = null;
            Sounds.play(Sounds.TAP, 1.3f, 0.4f);
        } else {
            addedNote = "That's not a Spotify link. In Spotify: Share > Copy link.";
            addedNoteAt = System.currentTimeMillis();
        }
    }

    @Override public String description() { return "Your music discs, and what's playing on your computer"; }

    @Override public boolean lightStatusBar() { return nowShown() > 0.5f || Theme.dark(); }

    @Override
    public boolean back() {
        if (nowOpen) { nowOpen = false; nowAt = System.currentTimeMillis(); return true; }
        return false;
    }

    private float nowShown() {
        float t = Math.min(1f, (System.currentTimeMillis() - nowAt) / 320f);
        float e = 1 - (1 - t) * (1 - t) * (1 - t);
        return nowOpen ? e : 1 - e;
    }

    private List<Song> library() { return showAll ? MusicPlayer.SONGS : MusicPlayer.owned(); }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        background(g);
        viewTop = App.STATUS + 50;
        boolean mini = MusicPlayer.current() != null;
        viewBottom = G.H - (mini ? 44 : 6);
        List<Song> lib = library();
        int y = viewTop + 2 - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        // what's playing on your computer (Spotify and so on), on top of the discs
        NowPlaying.wake();
        y = drawComputer(g, y);
        if (playlists) { drawPlaylists(g, y); }
        else {
        // play / shuffle the discs
        int pby = y;
        int pbw = (G.W - 30) / 2;
        g.round(12, pby, pbw, 16, 8, Theme.field());
        g.center("▶  Play", 12 + pbw / 2f, pby + 4, PINK, 0.65f);
        hit(12, Math.max(pby, viewTop), pbw, 16, () -> { if (!lib.isEmpty()) { MusicPlayer.shuffle = false; MusicPlayer.play(lib.get(0), lib); } });
        g.round(18 + pbw, pby, pbw, 16, 8, Theme.field());
        g.center("⇄  Shuffle", 18 + pbw + pbw / 2f, pby + 4, PINK, 0.65f);
        hit(18 + pbw, Math.max(pby, viewTop), pbw, 16, () -> {
            if (lib.isEmpty()) return;
            MusicPlayer.shuffle = true;
            MusicPlayer.play(lib.get((int) (Math.random() * lib.size())), lib);
        });
        y += 24;
        int listTop = y + (int) scroll;
        if (lib.isEmpty()) {
            g.center("No music discs", G.W / 2f, y + 18, Theme.text(), 0.8f);
            g.center("Discs in your inventory show up here.", G.W / 2f, y + 30, Theme.sub(), 0.5f);
            button(g, "Show All Songs", G.W / 2 - 45, y + 42, 90, 16, PINK, 0xFFFFFFFF, () -> showAll = true);
        }
        Song cur = MusicPlayer.current();
        for (Song s : lib) {
            if (visible(y, 34)) {
                art(g, s, 12, y + 3, 28);
                boolean on = cur == s;
                g.text(s.title(), 48, y + 8, on ? PINK : Theme.text(), 0.75f);
                g.text(s.artist(), 48, y + 19, Theme.sub(), 0.55f);
                if (on && MusicPlayer.playing()) bars(g, G.W - 22, y + 18, PINK);
                else g.right(MusicPlayer.fmt(s.seconds() * 1000L), G.W - 12, y + 13, Theme.sub(), 0.55f);
                final Song fs = s;
                hit(0, Math.max(y, viewTop), G.W, 34, () -> { MusicPlayer.play(fs, lib); });
                g.hline(48, y + 33, G.W - 48, Theme.line());
            }
            y += 34;
        }
        contentHeight = listTop - viewTop + (lib.isEmpty() ? 70 : lib.size() * 34) + 8;
        }
        g.unclip();

        g.fill(0, 0, G.W, viewTop, Theme.bg());
        g.text(playlists ? "Playlists" : "Library", 12, App.STATUS + 6, Theme.text(), 1.6f);
        if (playlists) {
            g.right(editLinks ? "Done" : "Edit", G.W - 12, App.STATUS + 10, SPOTIFY, 0.65f);
            hit(G.W - 50, App.STATUS, 50, 20, () -> editLinks = !editLinks);
        } else {
            g.right(showAll ? "My Discs" : "All Songs", G.W - 12, App.STATUS + 10, PINK, 0.65f);
            hit(G.W - 70, App.STATUS, 70, 20, () -> { showAll = !showAll; scroll = scrollTarget = 0; });
        }
        // Library | Playlists
        int by = App.STATUS + 30;
        int sw = G.W - 24;
        segShown += ((playlists ? 1f : 0f) - segShown) * 0.3f;
        g.round(12, by, sw, 16, 8, Theme.field());
        g.round(Math.round(13 + segShown * (sw / 2f - 1)), by + 1, sw / 2 - 1, 14, 7, Theme.dark() ? 0xFF48484A : 0xFFFFFFFF);
        g.center("Library", 12 + sw / 4f, by + 4, Theme.text(), 0.6f);
        g.center("Playlists", 12 + sw * 3 / 4f, by + 4, Theme.text(), 0.6f);
        hit(12, by, sw / 2, 16, () -> { if (playlists) { playlists = false; scroll = scrollTarget = 0; linkField.focused = false; } });
        hit(12 + sw / 2, by, sw / 2, 16, () -> { if (!playlists) { playlists = true; scroll = scrollTarget = 0; } });
        g.hline(0, viewTop - 1, G.W, Theme.line());

        if (mini) drawMini(g);
        float n = nowShown();
        if (n > 0.001f) drawNowPlaying(g, n);
    }

    // ---------- saved Spotify playlists ----------

    private void drawPlaylists(G g, int y) {
        int top = y + (int) scroll;
        // paste a link
        g.round(10, y, G.W - 56, 18, 9, Theme.field());
        linkField.render(g, 16, y, G.W - 66, 18, 0.55f);
        g.round(G.W - 42, y + 1, 32, 16, 8, SPOTIFY);
        g.center("Add", G.W - 26, y + 5, 0xFFFFFFFF, 0.55f);
        hit(G.W - 44, Math.max(y, viewTop), 36, 18, () -> addLink(linkField.text));
        y += 22;
        if (addedNote != null && System.currentTimeMillis() - addedNoteAt < 5000) {
            g.text(addedNote, 12, y, 0xFFFF453A, 0.45f);
            y += 10;
        }
        if (dev.phonemod.phone.media.SpotifyLinks.adding > 0) {
            g.text("Adding...", 12, y + 2, Theme.sub(), 0.55f);
            y += 14;
        }
        List<dev.phonemod.phone.media.SpotifyLinks.Link> links = dev.phonemod.phone.media.SpotifyLinks.all();
        if (links.isEmpty() && dev.phonemod.phone.media.SpotifyLinks.adding == 0) {
            g.center("No playlists yet", G.W / 2f, y + 16, Theme.text(), 0.75f);
            g.center("In Spotify, open a playlist: Share > Copy link.", G.W / 2f, y + 30, Theme.sub(), 0.5f);
            g.center("Then paste it above (Ctrl+V) and press Add.", G.W / 2f, y + 39, Theme.sub(), 0.5f);
            y += 56;
        }
        for (var l : links) {
            if (visible(y, 40)) {
                var cover = dev.phonemod.phone.media.SpotifyLinks.cover(l);
                if (cover != null) g.roundCover(cover.id, 12, y + 3, 34, 34, cover.width(), cover.height(), 5, Theme.bg());
                else {
                    g.round(12, y + 3, 34, 34, 5, 0xFF1DB954);
                    g.center("\u266B", 29, y + 14, 0xFFFFFFFF, 1.2f);
                }
                g.text(g.ellipsize(l.title().isEmpty() ? "Spotify " + l.kind() : l.title(), G.W - 110, 0.7f), 54, y + 10, Theme.text(), 0.7f);
                String kind = Character.toUpperCase(l.kind().charAt(0)) + l.kind().substring(1);
                g.text(kind + " · Spotify", 54, y + 22, Theme.sub(), 0.5f);
                final var fl = l;
                if (editLinks) {
                    g.round(G.W - 58, y + 12, 46, 16, 8, 0xFFFF3B30);
                    g.center("Remove", G.W - 35, y + 16, 0xFFFFFFFF, 0.5f);
                    hit(G.W - 60, Math.max(y, viewTop), 50, 40, () -> dev.phonemod.phone.media.SpotifyLinks.remove(fl));
                } else {
                    g.circle(G.W - 22, y + 20, 9, SPOTIFY);
                    playIcon(g, G.W - 21, y + 20, 4, 0xFF000000, true);
                    hit(0, Math.max(y, viewTop), G.W, 40, () -> {
                        dev.phonemod.phone.media.SpotifyLinks.open(fl);
                        Sounds.play(Sounds.TAP, 1.2f, 0.35f);
                        dev.phonemod.phone.Phone.get().notify("Music", "Opening " + (fl.title().isEmpty() ? "it" : fl.title()) + " in Spotify", null, "music", null);
                    });
                }
                g.hline(54, y + 39, G.W - 54, Theme.line());
            }
            y += 40;
        }
        contentHeight = y + (int) scroll - viewTop + 10;
    }

    /** test hook */
    public void testPlaylists(String link) { playlists = true; if (link != null) dev.phonemod.phone.media.SpotifyLinks.add(link); }

    // ---------- music playing on your computer ----------

    private static final int SPOTIFY = 0xFF1DB954;
    private boolean pcSeeking;
    private float pcSeekFrac;
    private int pcBarX, pcBarY, pcBarW;

    /** the card for what's playing on your computer: art, title, progress you can drag, controls */
    private int drawComputer(G g, int y) {
        NowPlaying.Track t = NowPlaying.track();
        int x = 10, w = G.W - 20;
        if (t == null) {
            String err = NowPlaying.error();
            int h = 34;
            if (visible(y + 4, h)) {
                g.round(x, y + 4, w, h, 10, Theme.field());
                g.round(x + 7, y + 11, 20, 20, 5, Theme.dark() ? 0xFF3A3A3C : 0xFFD1D1D6);
                MusicApp.playIcon(g, x + 18, y + 21, 4, Theme.sub(), true);
                g.text(err != null ? err : "Nothing playing on your computer", x + 34, y + 11, Theme.text(), 0.6f);
                g.text(err != null ? "" : "Play something in Spotify and it shows up here", x + 34, y + 21, Theme.sub(), 0.45f);
            }
            return y + h + 10;
        }
        int h = 98;
        if (visible(y + 4, h)) {
            int cy = y + 4;
            int bg = Theme.dark() ? 0xFF1E1E20 : 0xFFF2F2F7;
            g.round(x, cy, w, h, 12, bg);
            // the art (or a plain square with a note)
            dev.phonemod.phone.media.DynImage art = NowPlaying.art();
            int as = 44;
            if (art != null) g.roundCover(art.id, x + 8, cy + 8, as, as, art.width(), art.height(), 6, 0xFFFFFFFF);
            else {
                g.round(x + 8, cy + 8, as, as, 6, Theme.dark() ? 0xFF3A3A3C : 0xFFD1D1D6);
                g.center("\u266B", x + 8 + as / 2f, cy + 8 + as / 2f - 5, Theme.sub(), 1.2f);
            }
            boolean spotify = t.appName().equals("Spotify");
            int tx = x + as + 16, tw = w - as - 24;
            g.text(t.appName().toUpperCase(), tx, cy + 10, spotify ? SPOTIFY : Theme.sub(), 0.45f);
            if (t.playing()) bars(g, x + w - 14, cy + 15, spotify ? SPOTIFY : PINK);
            g.text(g.ellipsize(t.title(), tw, 0.7f), tx, cy + 19, Theme.text(), 0.7f);
            g.text(g.ellipsize(t.artist(), tw, 0.55f), tx, cy + 30, Theme.sub(), 0.55f);
            // progress: drag it to go to another part of the song
            pcBarX = x + 10;
            pcBarW = w - 20;
            pcBarY = cy + 63;
            long dur = t.durMs();
            float f = pcSeeking ? pcSeekFrac : dur > 0 ? t.position() / (float) dur : 0;
            int track = Theme.dark() ? 0xFF48484A : 0xFFD1D1D6, fill = Theme.text();
            int bh = pcSeeking ? 4 : 3;
            g.round(pcBarX, pcBarY - bh / 2, pcBarW, bh, 2, track);
            g.round(pcBarX, pcBarY - bh / 2, Math.max(bh, Math.round(pcBarW * f)), bh, 2, fill);
            if (t.canSeek() && dur > 0) g.circle(Math.round(pcBarX + pcBarW * f), pcBarY, pcSeeking ? 4 : 3, fill);
            long shown = pcSeeking ? (long) (pcSeekFrac * dur) : t.position();
            g.text(MusicPlayer.fmt(shown), pcBarX, pcBarY + 5, Theme.sub(), 0.42f);
            if (dur > 0) g.right("-" + MusicPlayer.fmt(Math.max(0, dur - shown)), pcBarX + pcBarW, pcBarY + 5, Theme.sub(), 0.42f);
            // controls
            int by = cy + 85, mid = x + w / 2;
            prevIcon(g, mid - 32, by, 4, Theme.text());
            playIcon(g, mid, by, 6, Theme.text(), !t.playing());
            nextIcon(g, mid + 32, by, 4, Theme.text());
            hit(mid - 44, Math.max(by - 9, viewTop), 24, 18, NowPlaying::previous);
            hit(mid - 12, Math.max(by - 9, viewTop), 24, 18, NowPlaying::toggle);
            hit(mid + 20, Math.max(by - 9, viewTop), 24, 18, NowPlaying::next);
        }
        return y + h + 12;
    }

    /** a small coloured square with the disc on it */
    public static void art(G g, Song s, int x, int y, int size) {
        g.round(x, y, size, size, Math.max(2, size / 7), s.color());
        int d = Math.round(size * 0.7f);
        g.image(s.disc(), x + (size - d) / 2f, y + (size - d) / 2f, d, d, 16, 16);
    }

    /** the little moving equaliser bars by the song that's playing */
    public static void bars(G g, int x, int y, int c) {
        long t = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) {
            int h = 2 + (int) Math.round(4 * (0.5 + 0.5 * Math.sin(t / (140.0 + i * 37) + i * 1.7)));
            g.fill(x + i * 3, y - h, 2, h, c);
        }
    }

    private void drawMini(G g) {
        Song s = MusicPlayer.current();
        int y = G.H - 44;
        g.round(8, y, G.W - 16, 34, 10, Theme.dark() ? 0xF02C2C2E : 0xF5F2F2F7);
        art(g, s, 14, y + 5, 24);
        g.text(g.ellipsize(s.title(), G.W - 110, 0.7f), 44, y + 8, Theme.text(), 0.7f);
        g.text(s.artist(), 44, y + 19, Theme.sub(), 0.5f);
        hit(8, y, G.W - 60, 34, () -> { nowOpen = true; nowAt = System.currentTimeMillis(); });
        playIcon(g, G.W - 46, y + 17, 6, Theme.text(), !MusicPlayer.playing());
        hit(G.W - 56, y, 20, 34, MusicPlayer::toggle);
        nextIcon(g, G.W - 24, y + 17, 5, Theme.text());
        hit(G.W - 34, y, 26, 34, MusicPlayer::next);
        // progress along the bottom edge
        float f = Math.min(1f, MusicPlayer.elapsedMs() / (s.seconds() * 1000f));
        g.fill(18, y + 32, Math.round((G.W - 36) * f), 1, PINK);
    }

    private void drawNowPlaying(G g, float e) {
        Song s = MusicPlayer.current();
        if (s == null) { nowOpen = false; return; }
        int top = Math.round((1 - e) * G.H);
        hits.clear();
        // background: the song's colour fading to dark, like iOS' blurred artwork
        for (int y = 0; y < G.H; y += 4) {
            float t = y / (float) G.H;
            g.fill(0, top + y, G.W, 4, mix(darken(s.color(), 0.75f), 0xFF0C0C0E, t));
        }
        g.round(G.W / 2 - 16, top + App.STATUS + 2, 32, 3, 2, 0x88FFFFFF);
        hit(0, top, G.W, App.STATUS + 16, () -> { nowOpen = false; nowAt = System.currentTimeMillis(); });
        // the big art: a little smaller while paused, like iOS
        float sz = MusicPlayer.playing() ? 1f : 0.86f;
        artScale += (sz - artScale) * 0.2f;
        int size = Math.round((G.W - 40) * artScale);
        int ax = (G.W - size) / 2, ay = top + App.STATUS + 22 + ((G.W - 40) - size) / 2;
        g.round(ax + 2, ay + 4, size, size, 10, 0x55000000);
        art(g, s, ax, ay, size);

        int y = top + App.STATUS + 22 + (G.W - 40) + 14;
        g.text(g.ellipsize(s.title(), G.W - 40, 1.0f), 20, y, 0xFFFFFFFF, 1.0f);
        g.text(s.artist(), 20, y + 13, 0xBBFFFFFF, 0.7f);
        // progress
        int py = y + 32;
        float f = Math.min(1f, MusicPlayer.elapsedMs() / (s.seconds() * 1000f));
        g.round(20, py, G.W - 40, 3, 2, 0x44FFFFFF);
        g.round(20, py, Math.max(3, Math.round((G.W - 40) * f)), 3, 2, 0xDDFFFFFF);
        g.text(MusicPlayer.fmt(MusicPlayer.elapsedMs()), 20, py + 6, 0x99FFFFFF, 0.45f);
        g.right("-" + MusicPlayer.fmt(s.seconds() * 1000L - MusicPlayer.elapsedMs()), G.W - 20, py + 6, 0x99FFFFFF, 0.45f);
        // controls
        int cy = py + 34;
        prevIcon(g, G.W / 2 - 50, cy, 7, 0xFFFFFFFF);
        hit(G.W / 2 - 66, cy - 14, 32, 28, MusicPlayer::previous);
        playIcon(g, G.W / 2, cy, 11, 0xFFFFFFFF, !MusicPlayer.playing());
        hit(G.W / 2 - 16, cy - 16, 32, 32, MusicPlayer::toggle);
        nextIcon(g, G.W / 2 + 50, cy, 7, 0xFFFFFFFF);
        hit(G.W / 2 + 34, cy - 14, 32, 28, MusicPlayer::next);
        // volume
        int vy = cy + 30;
        float v = Settings.get().volume;
        g.image(Ids.of("textures/ui/speaker.png"), 14, vy - 5, 9, 9, 64, 64, 0x99FFFFFF);
        g.round(28, vy - 1, G.W - 56, 3, 2, 0x44FFFFFF);
        g.round(28, vy - 1, Math.round((G.W - 56) * v), 3, 2, 0xDDFFFFFF);
        hit(28, vy - 8, G.W - 56, 16, () -> {});
        volX = 28; volW = G.W - 56; volY = vy;
        // shuffle / repeat
        int ry = vy + 22;
        g.center("⇄", G.W / 2f - 40, ry, MusicPlayer.shuffle ? PINK : 0x99FFFFFF, 1f);
        hit(G.W / 2 - 54, ry - 4, 28, 18, () -> { MusicPlayer.shuffle = !MusicPlayer.shuffle; Sounds.play(Sounds.TOGGLE); });
        g.center(MusicPlayer.repeat == 2 ? "↻1" : "↻", G.W / 2f + 40, ry, MusicPlayer.repeat > 0 ? PINK : 0x99FFFFFF, 1f);
        hit(G.W / 2 + 26, ry - 4, 28, 18, () -> { MusicPlayer.repeat = (MusicPlayer.repeat + 1) % 3; Sounds.play(Sounds.TOGGLE); });
    }

    private float artScale = 1f;
    private int volX, volW, volY;
    private boolean volDrag;

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (playlists && !nowOpen) linkField.click(x, y);
        NowPlaying.Track t = NowPlaying.track();
        if (!nowOpen && t != null && t.canSeek() && t.durMs() > 0 && pcBarW > 0 && y > viewTop && Math.abs(y - pcBarY) < 7 && x >= pcBarX - 4 && x <= pcBarX + pcBarW + 4) {
            pcSeeking = true;
            pcSeekFrac = (float) Math.max(0, Math.min(1, (x - pcBarX) / pcBarW));
            return true;
        }
        if (nowOpen && volW > 0 && Math.abs(y - volY) < 8 && x >= volX - 4 && x <= volX + volW + 4) {
            volDrag = true;
            setVol(x);
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (pcSeeking) { pcSeekFrac = (float) Math.max(0, Math.min(1, (x - pcBarX) / pcBarW)); return true; }
        if (volDrag) { setVol(x); return true; }
        if (nowOpen && dy > 0 && y > App.STATUS + 40 && y < App.STATUS + 160) {
            // pull the Now Playing screen down to close it
            if (dy > 6) { nowOpen = false; nowAt = System.currentTimeMillis(); }
            return true;
        }
        return super.mouseDragged(x, y, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (pcSeeking) {
            pcSeeking = false;
            NowPlaying.Track t = NowPlaying.track();
            if (t != null) NowPlaying.seek((long) (pcSeekFrac * t.durMs()));
            cancelPress();
            return true;
        }
        if (volDrag) { volDrag = false; Settings.get().save(); cancelPress(); return true; }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int mods) { return linkField.key(key, mods); }

    @Override
    public boolean charTyped(char c) { return linkField.chr(c); }

    private void setVol(double x) {
        Settings.get().volume = (float) Math.max(0, Math.min(1, (x - volX) / volW));
    }

    // ---------- icons ----------

    public static void playIcon(G g, int cx, int cy, int r, int c, boolean play) {
        if (play) {
            // a triangle, drawn as rows
            for (int i = -r; i <= r; i++) {
                int w = Math.round((r - Math.abs(i)) * 1.6f);
                g.fill(cx - r / 2, cy + i, w, 1, c);
            }
        } else {
            int w = Math.max(2, r * 2 / 3);
            g.round(cx - w - 1, cy - r, w, r * 2, 1, c);
            g.round(cx + 1, cy - r, w, r * 2, 1, c);
        }
    }

    public static void nextIcon(G g, int cx, int cy, int r, int c) {
        playIcon(g, cx - r / 2 - 1, cy, r, c, true);
        playIcon(g, cx + r / 2 + 2, cy, r, c, true);
    }

    public static void prevIcon(G g, int cx, int cy, int r, int c) {
        for (int k = 0; k < 2; k++) {
            int ox = cx + (k == 0 ? r / 2 + 1 : -r / 2 - 2);
            for (int i = -r; i <= r; i++) {
                int w = Math.round((r - Math.abs(i)) * 1.6f);
                g.fill(ox + r / 2 - w, cy + i, w, 1, c);
            }
        }
    }

    private static int darken(int c, float k) {
        int r = (int) (((c >> 16) & 255) * k), gg = (int) (((c >> 8) & 255) * k), b = (int) ((c & 255) * k);
        return 0xFF000000 | (r << 16) | (gg << 8) | b;
    }

    private static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int gg = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (gg << 8) | bl;
    }

    // test hook
    public void testNowPlaying() {
        showAll = true;
        MusicPlayer.play(MusicPlayer.SONGS.get(1), MusicPlayer.SONGS);
        nowOpen = true;
        nowAt = System.currentTimeMillis() - 1000;
    }
}
