package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.Photos;
import dev.phonemod.phone.media.Video;
import dev.phonemod.phone.net.GramClient;
import dev.phonemod.phone.net.GramClient.Post;
import dev.phonemod.phone.net.MediaClient;
import dev.phonemod.phone.net.Net;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.TextField;
import dev.phonemod.phone.ui.Theme;
import net.minecraft.resources.Identifier;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Instacraft: share photos and videos like Instagram. Home feed with stories along the top (videos
 * play on their own, muted, as you scroll past them), Explore, Reels (full-screen videos you swipe
 * through), posting from your camera roll, profiles with a grid, likes (or double-tap), comments,
 * saving posts and following people.
 */
public final class GramApp extends BaseApp {
    private enum View { FEED, SEARCH, REELS, PICK, CAPTION, PROFILE, POST, EDIT }
    private static final int RED = 0xFFFF3040, BLUE = 0xFF0095F6;
    /** the bottom bar's height: its buttons sit above the bottom strip, which is the phone's home bar */
    private static final int TAB = 44;
    private static final Identifier LOGO = Ids.of("textures/ui/instacraft_logo.png");
    private static final Identifier RING = Ids.of("textures/ui/story_ring.png");
    private View view = View.FEED;
    private boolean everyoneTab;
    private String profileOf;
    private Post opened;
    private Path picked;
    private boolean asStory;
    private final TextField caption = new TextField("Write a caption...");
    private final TextField comment = new TextField("Add a comment...");
    private final TextField searchField = new TextField("Search");
    private GramClient.StoryUser storyUser;
    private int storyIndex;
    private long storyAt, storyOpenAt;
    private final Set<String> seenStories = new HashSet<>();
    private long lastTap, heartAt;
    private String heartPost;
    private final Map<String, Long> likePop = new HashMap<>();
    private final Set<String> saved = new HashSet<>();
    private long tabAt;
    private Video.Player player;
    private String playerFor;
    private String wantVideo;
    private boolean wantSound;
    private boolean feedSound;
    private int reel;
    private float reelShown, reelDrag;
    private boolean reelDragging;
    private double reelPressY;
    private long refreshAt;
    private float tabSlide, underline, storySw;
    private boolean profileReels;
    private Video.Player preview;

    public GramApp() {
        super("gram", "Instacraft");
        comment.onSubmit = t -> { if (opened != null && !t.isBlank()) { GramClient.comment(opened, t); comment.text = ""; } };
        searchField.onSubmit = GramClient::search;
    }

    @Override public String description() { return "Share photos and videos with friends"; }

    @Override public boolean typing() { return caption.focused || comment.focused || searchField.focused; }

    @Override public boolean lightStatusBar() { return view == View.REELS || storyUser != null || Theme.dark(); }

    @Override protected int pageDepth() {
        return switch (view) { case FEED, SEARCH, REELS -> 0; case PICK, PROFILE -> 1; case CAPTION, POST, EDIT -> 2; };
    }

    @Override protected Object pageKey() {
        View v = view == View.SEARCH || view == View.REELS ? View.FEED : view;
        return v + ":" + profileOf + ":" + (opened == null ? "" : opened.id);
    }

    @Override
    public void onOpen() {
        if (System.currentTimeMillis() - GramClient.feedAt > 15_000) GramClient.refresh();
    }

    @Override
    public void onClose() { stopVideo(); if (preview != null) { preview.close(); preview = null; } }

    @Override
    public boolean back() {
        if (storyUser != null) { storyUser = null; return true; }
        switch (view) {
            case CAPTION -> { view = View.PICK; return true; }
            case EDIT -> { view = View.PROFILE; return true; }
            case PICK, SEARCH, REELS -> { tab(View.FEED); return true; }
            case POST -> { view = profileOf != null ? View.PROFILE : View.FEED; opened = null; return true; }
            case PROFILE -> { view = View.FEED; profileOf = null; return true; }
            default -> { return false; }
        }
    }

    private static String me() { return Net.me(); }

    /** why Instacraft can't work right now, or null */
    private static String relayProblem() {
        if (!dev.phonemod.phone.net.RelayClient.get().connected())
            return "Not connected to the phone relay, so Instacraft can't load. Check Settings > Relay Server.";
        if (Net.welcomed && !Net.relayAtLeast("1.10.0"))
            return "This server's PhoneRelay plugin is out of date, so posts and profiles can't load. Update it to 1.10.2 or newer"
                + " (and remove any older PhoneRelay jars from the plugins folder).";
        return null;
    }

    private void tab(View v) {
        if (view != v) tabAt = System.currentTimeMillis();
        view = v;
        scroll = scrollTarget = 0;
    }

    // ---------------------------------------------------------------- drawing

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        if (GramClient.justPosted) { GramClient.justPosted = false; tab(View.FEED); }
        wantVideo = null;
        background(g);
        switch (view) {
            case FEED -> drawFeed(g);
            case SEARCH -> drawExplore(g);
            case REELS -> drawReels(g);
            case PICK -> drawPick(g);
            case CAPTION -> drawCaption(g);
            case PROFILE -> drawProfile(g);
            case POST -> drawPost(g);
            case EDIT -> drawEdit(g);
        }
        if (view == View.FEED || view == View.SEARCH || view == View.PROFILE || view == View.REELS) drawTabs(g);
        if (storyUser != null) drawStory(g);
        // switching tabs: a quick fade in
        float t = (System.currentTimeMillis() - tabAt) / 180f;
        if (t < 1f) g.fill(0, 0, G.W, G.H, ((int) ((1 - t) * 255) << 24) | (view == View.REELS ? 0 : Theme.bg() & 0xFFFFFF));
        // only the video meant to be playing keeps playing
        if (wantVideo == null) stopVideo();
        if (view != View.CAPTION && preview != null) { preview.close(); preview = null; }
    }

    private void drawTabs(G g) {
        int y = G.H - TAB;
        boolean dark = view == View.REELS;
        g.fill(0, y, G.W, TAB, dark ? 0xFF000000 : Theme.bg());
        g.hline(0, y, G.W, dark ? 0xFF262626 : Theme.line());
        int w = G.W / 5;
        String[] icons = {"home", "search", "plus_square", "reels", null};
        int fg = dark ? 0xFFFFFFFF : Theme.text();
        for (int i = 0; i < 5; i++) {
            int cx = i * w + w / 2;
            boolean on = switch (i) {
                case 0 -> view == View.FEED;
                case 1 -> view == View.SEARCH;
                case 3 -> view == View.REELS;
                case 4 -> view == View.PROFILE && me().equals(profileOf);
                default -> false;
            };
            if (icons[i] != null) {
                int s = on ? 13 : 12;
                g.image(Ids.of("textures/ui/" + icons[i] + ".png"), cx - s / 2f, y + 8, s, s, 64, 64, on ? fg : (fg & 0xFFFFFF) | 0xB0000000);
            } else {
                if (on) g.circle(cx, y + 14, 8, fg);
                face(g, me(), "", cx - 7, y + 7, 14);
            }
            final int idx = i;
            hit(i * w, y, w, TAB - 14, () -> {
                switch (idx) {
                    case 0 -> { if (view == View.FEED) { scrollTarget = 0; GramClient.refresh(); } tab(View.FEED); }
                    case 1 -> tab(View.SEARCH);
                    case 2 -> { tab(View.PICK); asStory = false; }
                    case 3 -> { tab(View.REELS); reel = 0; reelShown = 0; }
                    default -> { tabAt = System.currentTimeMillis(); openProfile(me()); }
                }
            });
        }
    }

    private void openProfile(String uuid) {
        profileOf = uuid;
        view = View.PROFILE;
        scroll = scrollTarget = 0;
        GramClient.profile(uuid);
    }

    private void openPost(Post p) {
        opened = p;
        view = View.POST;
        scroll = scrollTarget = 0;
        GramClient.open(p);
    }

    /** bold-looking text (the font has no bold at small sizes) */
    private static void bold(G g, String s, float x, float y, int c, float size) {
        g.text(s, x, y, c, size);
        g.text(s, x + 0.35f, y, c, size);
    }

    private static void face(G g, String uuid, String name, int x, int y, int size) {
        try { g.face(UUID.fromString(uuid), name, x, y, size); } catch (Exception e) { g.circle(x + size / 2, y + size / 2, size / 2, 0xFF8E8E93); }
    }

    private GramClient.StoryUser storyOf(String uuid) {
        for (GramClient.StoryUser s : GramClient.stories) if (s.uuid.equals(uuid)) return s;
        return null;
    }

    /** a face with the story ring around it when they have one */
    private void ringedFace(G g, String uuid, String name, int x, int y, int size) {
        if (storyOf(uuid) != null) {
            int r = size + 6;
            if (seenStories.contains(uuid)) g.circle(x + size / 2, y + size / 2, r / 2, Theme.line());
            else g.image(RING, x - 3, y - 3, r, r, 128, 128);
            g.circle(x + size / 2, y + size / 2, size / 2 + 1, Theme.bg());
        }
        face(g, uuid, name, x, y, size);
    }

    private static void spinner(G g, int cx, int cy) {
        long t = System.currentTimeMillis();
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            long k = ((i - t / 90) % 8 + 8) % 8;
            int al = (int) (40 + 215 * k / 7.0);
            g.fill((int) Math.round(cx + Math.sin(a) * 5), (int) Math.round(cy - Math.cos(a) * 5), 2, 2, (al << 24) | (Theme.sub() & 0xFFFFFF));
        }
    }

    // ---- home feed

    private void drawFeed(G g) {
        int top = App.STATUS + 24;
        viewTop = top;
        viewBottom = G.H - TAB;
        List<Post> list = everyoneTab ? GramClient.everyone : GramClient.following;
        // pull down to refresh
        if (scroll < -28 && System.currentTimeMillis() - refreshAt > 1500) { refreshAt = System.currentTimeMillis(); GramClient.refresh(); }
        int y = top - (int) scroll;
        g.clip(0, top, G.W, viewBottom - top);
        if (scroll < -2 || System.currentTimeMillis() - refreshAt < 700) spinner(g, G.W / 2, top + 10);
        y = drawStories(g, y);
        if (GramClient.uploading >= 0) {
            g.text("Posting...", 10, y + 2, Theme.sub(), 0.55f);
            float sh = (System.currentTimeMillis() % 1200) / 1200f;
            g.round(10, y + 11, G.W - 20, 2, 1, Theme.line());
            g.round(10 + Math.round((G.W - 60) * sh), y + 11, 40, 2, 1, BLUE);
            y += 18;
        }
        // Following / For You
        int sw = G.W - 24;
        g.round(12, y + 2, sw, 14, 7, Theme.field());
        tabSlide += ((everyoneTab ? 1f : 0f) - tabSlide) * 0.3f;
        g.round(Math.round(13 + tabSlide * (sw / 2f - 1)), y + 3, sw / 2 - 1, 12, 6, Theme.dark() ? 0xFF48484A : 0xFFFFFFFF);
        g.center("Following", 12 + sw / 4f, y + 6, Theme.text(), 0.5f);
        g.center("For You", 12 + sw * 3 / 4f, y + 6, Theme.text(), 0.5f);
        hit(12, Math.max(y + 2, top), sw / 2, 14, () -> everyoneTab = false);
        hit(12 + sw / 2, Math.max(y + 2, top), sw / 2, 14, () -> everyoneTab = true);
        y += 20;
        String problem = relayProblem();
        if (problem != null) {
            g.round(10, y, G.W - 20, 40, 10, Theme.dark() ? 0xFF3A2A1E : 0xFFFFF4E5);
            List<String> ls = g.wrap(problem, G.W - 36, 0.5f);
            for (int i = 0; i < ls.size() && i < 4; i++) g.text(ls.get(i), 18, y + 6 + i * 8, Theme.dark() ? 0xFFFFC27A : 0xFF8A4B00, 0.5f);
            y += 46;
        }
        if (list.isEmpty()) {
            g.center(everyoneTab ? "Nothing posted yet" : "Welcome to Instacraft", G.W / 2f, y + 30, Theme.text(), 0.75f);
            if (!everyoneTab) {
                g.center("Follow people to see their photos and videos.", G.W / 2f, y + 44, Theme.sub(), 0.5f);
                button(g, "See posts from everyone", G.W / 2 - 55, y + 58, 110, 16, BLUE, 0xFFFFFFFF, () -> everyoneTab = true);
            }
        }
        // the video nearest the middle of the screen plays (muted until you tap it)
        String best = null;
        float bestD = Float.MAX_VALUE;
        int yy = y;
        for (Post p : list) {
            int h = cardHeight(g, p);
            if (p.video != null) {
                float c = yy + 26 + G.W / 2f;
                float d = Math.abs(c - (top + viewBottom) / 2f);
                if (d < bestD && c > top && c < viewBottom) { bestD = d; best = p.id; }
            }
            yy += h;
        }
        // a story on top has the video player to itself (two fighting over it every frame froze the game)
        if (storyUser != null) best = null;
        for (Post p : list) y = drawPostCard(g, p, y, false, p.id.equals(best), feedSound);
        contentHeight = y + (int) scroll - top + 10;
        g.unclip();
        // header: logo, notifications, messages
        g.fill(0, 0, G.W, top, Theme.bg());
        g.image(LOGO, 10, App.STATUS + 3, 72, 16, 512, 115, Theme.text());
        g.image(Ids.of("textures/ui/heart_line.png"), G.W - 42, App.STATUS + 5, 13, 13, 64, 64, Theme.text());
        g.image(Ids.of("textures/ui/send.png"), G.W - 21, App.STATUS + 5, 13, 13, 64, 64, Theme.text());
        hit(G.W - 26, App.STATUS, 26, 22, () -> Phone.get().open("messages"));
        g.hline(0, top - 1, G.W, Theme.line());
    }

    private int drawStories(G g, int y) {
        int x = 8;
        GramClient.StoryUser mine = storyOf(me());
        storyBubble(g, x, y + 4, me(), "Your story", mine != null, false, true);
        hit(x, Math.max(y + 4, viewTop), 36, 44, () -> {
            if (storyOf(me()) != null) openStory(storyOf(me())); else { tab(View.PICK); asStory = true; }
        });
        x += 44;
        for (GramClient.StoryUser s : GramClient.stories) {
            if (s.uuid.equals(me())) continue;
            storyBubble(g, x, y + 4, s.uuid, s.name, true, seenStories.contains(s.uuid), false);
            final GramClient.StoryUser fs = s;
            hit(x, Math.max(y + 4, viewTop), 36, 44, () -> openStory(fs));
            x += 44;
            if (x > G.W) break;
        }
        g.hline(0, y + 50, G.W, Theme.line());
        return y + 52;
    }

    private void storyBubble(G g, int x, int y, String uuid, String name, boolean ring, boolean seen, boolean mine) {
        int size = 30, cx = x + 18, cy = y + 17;
        if (ring) {
            if (seen) g.circle(cx, cy, size / 2 + 3, Theme.line());
            else g.image(RING, cx - size / 2f - 3, cy - size / 2f - 3, size + 6, size + 6, 128, 128);
            g.circle(cx, cy, size / 2 + 1, Theme.bg());
        }
        face(g, uuid, name, cx - size / 2, cy - size / 2, size);
        if (mine && !ring) {
            g.circle(cx + 11, cy + 11, 6, Theme.bg());
            g.circle(cx + 11, cy + 11, 5, BLUE);
            g.center("+", cx + 11, cy + 8, 0xFFFFFFFF, 0.55f);
        }
        g.center(g.ellipsize(name, 40, 0.42f), cx, y + 37, Theme.text(), 0.42f);
    }

    private int cardHeight(G g, Post p) {
        int h = 26 + G.W + 22 + 10;
        if (p.cap != null && !p.cap.isEmpty()) h += g.wrap(p.name + "  " + p.cap, G.W - 18, 0.6f).size() * 9;
        if (p.comments > 2) h += 9;
        h += p.last.size() * 9 + 9;
        return h + 8;
    }

    /** one post like Instagram's: header, square photo / video, buttons, likes, caption, comments, time */
    private int drawPostCard(G g, Post p, int y, boolean full, boolean playHere, boolean sound) {
        if (visible(y, 26)) {
            ringedFace(g, p.by, p.name, 9, y + 5, 17);
            bold(g, p.name, 32, y + 7, Theme.text(), 0.62f);
            if (p.video != null) g.text("Original audio", 32, y + 15, Theme.sub(), 0.42f);
            hit(0, Math.max(y, viewTop), G.W / 2, 26, () -> openProfile(p.by));
            g.right("•••", G.W - 10, y + 9, Theme.text(), 0.55f);
            if (p.by.equals(me())) hit(G.W - 30, Math.max(y, viewTop), 30, 26, () -> {
                GramClient.delete(p);
                Phone.get().notify("Instacraft", "Post deleted", null, "gram", null);
                if (view == View.POST) back();
            });
        }
        y += 26;
        int ph = G.W;
        if (visible(y, ph)) {
            DynImage img = GramClient.image(p.id);
            boolean drewVideo = false;
            if (p.video != null && playHere) {
                Video.Player pl = videoFor(p, sound);
                if (pl != null && pl.image() != null) { pl.draw(g, 0, y, G.W, ph, true); drewVideo = true; }
            }
            if (!drewVideo) {
                if (img != null) g.cover(img.id, 0, y, G.W, ph, img.width(), img.height());
                else g.fill(0, y, G.W, ph, Theme.bg2());
            }
            if (p.video != null) {
                g.image(Ids.of("textures/ui/reels.png"), G.W - 16, y + 6, 10, 10, 64, 64, 0xFFFFFFFF);
                g.circle(G.W - 12, y + ph - 12, 7, 0x88000000);
                g.image(Ids.of(sound ? "textures/ui/speaker.png" : "textures/ui/muted.png"), G.W - 16, y + ph - 16, 8, 8, 64, 64, 0xFFFFFFFF);
                if (playHere && !drewVideo) spinner(g, G.W / 2, y + ph / 2);
            }
            heartBurst(g, p, y, ph);
            hit(0, Math.max(y, viewTop), G.W, ph, () -> {
                long now = System.currentTimeMillis();
                if (now - lastTap < 320) {
                    if (!p.liked) like(p, true);
                    heartPost = p.id;
                    heartAt = now;
                    lastTap = 0;
                } else {
                    lastTap = now;
                    if (p.video != null) {
                        if (view == View.FEED) { feedSound = !feedSound; if (player != null) player.setMuted(!feedSound); }
                        else if (player != null) player.toggle();
                    }
                }
            });
        }
        y += ph;
        if (visible(y, 22)) {
            float hs = 13 * likeScale(p.id);
            g.image(Ids.of(p.liked ? "textures/ui/heart.png" : "textures/ui/heart_line.png"), 15.5f - hs / 2, y + 11 - hs / 2, hs, hs, 64, 64, p.liked ? RED : Theme.text());
            hit(4, Math.max(y, viewTop), 22, 22, () -> like(p, !p.liked));
            g.image(Ids.of("textures/ui/comment.png"), 31, y + 5, 13, 13, 64, 64, Theme.text());
            hit(26, Math.max(y, viewTop), 22, 22, () -> openPost(p));
            g.image(Ids.of("textures/ui/send.png"), 53, y + 5, 13, 13, 64, 64, Theme.text());
            hit(48, Math.max(y, viewTop), 22, 22, () -> Phone.get().open("messages"));
            boolean sv = saved.contains(p.id);
            g.image(Ids.of("textures/ui/bookmark.png"), G.W - 22, y + 5, 12, 12, 64, 64, Theme.text());
            if (sv) g.fill(G.W - 19, y + 7, 6, 7, Theme.text());
            hit(G.W - 28, Math.max(y, viewTop), 26, 22, () -> { if (!saved.remove(p.id)) saved.add(p.id); Sounds.play(Sounds.TAP, 1.3f, 0.3f); });
        }
        y += 22;
        if (visible(y, 10) && p.likes > 0) bold(g, p.likes + (p.likes == 1 ? " like" : " likes"), 9, y, Theme.text(), 0.6f);
        y += 10;
        if (p.cap != null && !p.cap.isEmpty()) {
            List<String> lines = g.wrap(p.name + "  " + p.cap, G.W - 18, 0.6f);
            for (int i = 0; i < lines.size(); i++) {
                if (visible(y, 9)) {
                    String l = lines.get(i);
                    if (i == 0 && l.startsWith(p.name)) {
                        bold(g, p.name, 9, y, Theme.text(), 0.6f);
                        g.text(l.substring(p.name.length()), 9.4f + g.width(p.name, 0.6f, false), y, Theme.text(), 0.6f);
                    } else g.text(l, 9, y, Theme.text(), 0.6f);
                }
                y += 9;
            }
        }
        if (!full) {
            if (p.comments > 2) {
                if (visible(y, 9)) g.text("View all " + p.comments + " comments", 9, y, Theme.sub(), 0.55f);
                hit(0, Math.max(y, viewTop), G.W, 9, () -> openPost(p));
                y += 9;
            }
            for (String[] c : p.last) {
                if (visible(y, 9)) {
                    float nw = g.width(c[0], 0.55f, false);
                    bold(g, c[0], 9, y, Theme.text(), 0.55f);
                    g.text(g.ellipsize(c[1], G.W - 30 - Math.round(nw), 0.55f), 13 + nw, y, Theme.text(), 0.55f);
                }
                y += 9;
            }
        }
        if (visible(y, 9)) g.text(longAgo(p.ts), 9, y + 1, Theme.sub(), 0.42f);
        y += 9;
        return y + 8;
    }

    private void like(Post p, boolean on) {
        GramClient.like(p, on);
        if (on) likePop.put(p.id, System.currentTimeMillis());
        Sounds.play(Sounds.TAP, on ? 1.4f : 1.1f, 0.3f);
    }

    /** the heart button's bounce after liking */
    private float likeScale(String id) {
        Long t0 = likePop.get(id);
        if (t0 == null) return 1f;
        float t = (System.currentTimeMillis() - t0) / 350f;
        if (t >= 1f) return 1f;
        return 1f + 0.4f * (float) Math.sin(t * Math.PI) * (1 - t * 0.5f);
    }

    private void heartBurst(G g, Post p, int y, int ph) {
        if (!p.id.equals(heartPost)) return;
        float t = (System.currentTimeMillis() - heartAt) / 800f;
        if (t >= 1f) return;
        float s = t < 0.2f ? t / 0.2f * 1.25f : t < 0.35f ? 1.25f - (t - 0.2f) / 0.15f * 0.25f : 1f;
        int a = t > 0.7f ? Math.round((1 - (t - 0.7f) / 0.3f) * 255) : 255;
        float sz = 56 * s;
        float lift = t > 0.7f ? (t - 0.7f) / 0.3f * 18 : 0;
        g.image(Ids.of("textures/ui/heart.png"), G.W / 2f - sz / 2, y + ph / 2f - sz / 2 - lift, sz, sz, 64, 64, (a << 24) | 0xFFFFFF);
    }

    private static String longAgo(long ts) {
        long s = Math.max(0, (System.currentTimeMillis() - ts) / 1000);
        if (s < 60) return "JUST NOW";
        if (s < 3600) { long m = s / 60; return m + (m == 1 ? " MINUTE AGO" : " MINUTES AGO"); }
        if (s < 86400) { long h = s / 3600; return h + (h == 1 ? " HOUR AGO" : " HOURS AGO"); }
        long d = s / 86400;
        return d + (d == 1 ? " DAY AGO" : " DAYS AGO");
    }

    private static String shortAgo(long ts) {
        long s = Math.max(0, (System.currentTimeMillis() - ts) / 1000);
        if (s < 60) return "now";
        if (s < 3600) return s / 60 + "m";
        if (s < 86400) return s / 3600 + "h";
        return s / 86400 + "d";
    }

    // ---- videos

    /** the player for a post's video (downloading it first); only one plays at a time */
    private Video.Player videoFor(Post p, boolean sound) {
        wantVideo = p.id;
        Path file = MediaClient.get(p.video);
        if (file == null) return null;
        if (player == null || !p.id.equals(playerFor)) {
            stopVideo();
            player = new Video.Player(file, true);
            player.loop = true;
            player.setMuted(!sound);
            playerFor = p.id;
            wantSound = sound;
        }
        if (sound != wantSound) { wantSound = sound; player.setMuted(!sound); }
        player.update();
        return player;
    }

    private void stopVideo() {
        if (player != null) { player.close(); player = null; playerFor = null; }
    }

    // ---- reels

    private void drawReels(G g) {
        List<Post> reels = GramClient.reels();
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        viewTop = 0;
        viewBottom = G.H - TAB;
        contentHeight = 0;
        int h = G.H - TAB;
        if (reels.isEmpty()) {
            g.center("No reels yet", G.W / 2f, G.H / 2f - 10, 0xFFFFFFFF, 0.8f);
            g.center("Record a video with the Camera and post it.", G.W / 2f, G.H / 2f + 4, 0xAAFFFFFF, 0.5f);
        }
        reel = Math.max(0, Math.min(Math.max(0, reels.size() - 1), reel));
        float goal = reel * h - (reelDragging ? reelDrag : 0);
        reelShown += (goal - reelShown) * (reelDragging ? 0.7f : 0.25f);
        if (Math.abs(goal - reelShown) < 0.3f) reelShown = goal;
        for (int i = 0; i < reels.size(); i++) {
            float y = i * h - reelShown;
            if (y > h || y < -h) continue;
            Post p = reels.get(i);
            boolean cur = i == reel && Math.abs(y) < h * 0.5f;
            boolean drew = false;
            if (cur && storyUser == null) {
                Video.Player pl = videoFor(p, true);
                if (pl != null && pl.image() != null) { pl.draw(g, 0, y, G.W, h, true); drew = true; }
            }
            if (!drew) {
                DynImage img = GramClient.image(p.id);
                if (img != null) g.cover(img.id, 0, Math.round(y), G.W, h, img.width(), img.height());
                if (cur) spinner(g, G.W / 2, Math.round(y + h / 2f));
            }
            // a dark fade at the bottom for the name and caption; buttons up the right side
            for (int k = 0; k < 40; k += 4) g.fill(0, Math.round(y + h - 40 + k), G.W, 4, ((int) (k * 3.5f) << 24));
            int by = Math.round(y + h - 34);
            face(g, p.by, p.name, 10, by, 16);
            bold(g, p.name, 31, by + 4, 0xFFFFFFFF, 0.62f);
            if (p.cap != null) g.text(g.ellipsize(p.cap, G.W - 60, 0.55f), 10, by + 21, 0xFFFFFFFF, 0.55f);
            int rx = G.W - 18, ry = Math.round(y + h - 120);
            float hs = 15 * likeScale(p.id);
            g.image(Ids.of(p.liked ? "textures/ui/heart.png" : "textures/ui/heart_line.png"), rx - hs / 2, ry - hs / 2, hs, hs, 64, 64, p.liked ? RED : 0xFFFFFFFF);
            g.center(String.valueOf(p.likes), rx, ry + 10, 0xFFFFFFFF, 0.45f);
            hit(rx - 12, ry - 12, 24, 30, () -> like(p, !p.liked));
            g.image(Ids.of("textures/ui/comment.png"), rx - 7, ry + 24, 14, 14, 64, 64, 0xFFFFFFFF);
            g.center(String.valueOf(p.comments), rx, ry + 41, 0xFFFFFFFF, 0.45f);
            hit(rx - 12, ry + 20, 24, 30, () -> openPost(p));
            g.image(Ids.of("textures/ui/send.png"), rx - 7, ry + 56, 14, 14, 64, 64, 0xFFFFFFFF);
            heartBurst(g, p, Math.round(y), h);
            if (cur && player != null && player.ready) {
                if (!player.playing()) {
                    g.circle(G.W / 2, Math.round(y + h / 2f), 16, 0x66000000);
                    MusicApp.playIcon(g, G.W / 2 + 2, Math.round(y + h / 2f), 8, 0xFFFFFFFF, true);
                }
                float f = player.durationMs() == 0 ? 0 : player.position() / (float) player.durationMs();
                g.fill(0, Math.round(y + h - 1), Math.round(G.W * f), 1, 0xCCFFFFFF);
            }
        }
        bold(g, "Reels", 12, App.STATUS + 5, 0xFFFFFFFF, 1.0f);
    }

    // ---- one post, with its comments

    private void drawPost(G g) {
        Post p = GramClient.posts.getOrDefault(opened.id, opened);
        opened = p;
        int top = App.STATUS + 22;
        viewTop = top;
        viewBottom = G.H - TAB;
        int y = top - (int) scroll;
        g.clip(0, top, G.W, viewBottom - top);
        y = drawPostCard(g, p, y, true, storyUser == null, true);
        g.hline(0, y, G.W, Theme.line());
        y += 6;
        if (p.all == null) spinner(g, G.W / 2, y + 8);
        else if (p.all.isEmpty()) {
            g.center("No comments yet", G.W / 2f, y + 4, Theme.text(), 0.65f);
            g.center("Start the conversation.", G.W / 2f, y + 15, Theme.sub(), 0.5f);
        } else for (String[] c : p.all) {
            List<String> lines = g.wrap(c[1], G.W - 44, 0.55f);
            if (visible(y, 12 + lines.size() * 9)) {
                face(g, c[2], c[0], 9, y, 15);
                bold(g, c[0], 30, y, Theme.text(), 0.55f);
                for (int i = 0; i < lines.size(); i++) g.text(lines.get(i), 30, y + 9 + i * 9, Theme.text(), 0.55f);
            }
            y += 14 + lines.size() * 9;
        }
        contentHeight = y + (int) scroll - top + 10;
        g.unclip();
        g.fill(0, 0, G.W, top, Theme.bg());
        g.text("<", 8, App.STATUS + 4, Theme.text(), 1.1f);
        hit(0, App.STATUS, 30, 20, this::back);
        g.center(p.video != null ? "Reel" : "Post", G.W / 2f, App.STATUS + 6, Theme.text(), 0.75f);
        int by = G.H - TAB;
        g.fill(0, by, G.W, TAB, Theme.bg());
        g.hline(0, by, G.W, Theme.line());
        face(g, me(), "", 8, by + 7, 15);
        comment.render(g, 28, by + 5, G.W - 66, 18, 0.62f);
        g.right("Post", G.W - 10, by + 10, comment.text.isBlank() ? 0x880095F6 : BLUE, 0.65f);
        hit(G.W - 36, by, 36, TAB - 14, () -> comment.onSubmit.accept(comment.text.trim()));
    }

    // ---- profiles

    private void drawProfile(G g) {
        GramClient.Profile pr = GramClient.profiles.get(profileOf);
        boolean mine = me().equals(profileOf);
        int top = App.STATUS + 22;
        viewTop = top;
        viewBottom = G.H - TAB;
        if (pr == null) {
            g.fill(0, 0, G.W, top, Theme.bg());
            if (!mine) { g.text("<", 8, App.STATUS + 4, Theme.text(), 1.1f); hit(0, App.STATUS, 30, 20, this::back); }
            long asked = GramClient.profileAsked.getOrDefault(profileOf, 0L);
            String problem = relayProblem();
            if (problem == null && System.currentTimeMillis() - asked < 6000) { spinner(g, G.W / 2, top + 40); return; }
            // no answer: say why if we know, and offer to try again
            g.center("Couldn't load this profile", G.W / 2f, top + 30, Theme.text(), 0.75f);
            List<String> ls = g.wrap(problem != null ? problem : "The phone relay didn't answer. Check your connection and try again.", G.W - 30, 0.5f);
            for (int i = 0; i < ls.size(); i++) g.center(ls.get(i), G.W / 2f, top + 44 + i * 8, Theme.sub(), 0.5f);
            button(g, "Try Again", G.W / 2 - 35, top + 50 + ls.size() * 8, 70, 16, BLUE, 0xFFFFFFFF, () -> GramClient.profile(profileOf));
            return;
        }
        int y = top + 6 - (int) scroll;
        g.clip(0, top, G.W, viewBottom - top);
        ringedFace(g, pr.uuid, pr.name, 14, y + 2, 44);
        if (mine) {
            g.circle(52, y + 40, 7, Theme.bg());
            g.circle(52, y + 40, 6, BLUE);
            g.center("+", 52, y + 37, 0xFFFFFFFF, 0.55f);
            hit(10, Math.max(y, top), 52, 52, this::openEdit);
        }
        int sx = 70, cw = (G.W - 76) / 3;
        stat(g, sx, y + 12, cw, pr.posts.size(), "posts");
        stat(g, sx + cw, y + 12, cw, pr.followers, "followers");
        stat(g, sx + cw * 2, y + 12, cw, pr.following, "following");
        y += 54;
        bold(g, pr.name, 12, y, Theme.text(), 0.62f);
        y += 10;
        if (pr.followsYou && !mine) { g.text("Follows you", 12, y, Theme.sub(), 0.5f); y += 9; }
        y += 4;
        int bw = (G.W - 30) / 2;
        if (mine) {
            button(g, "Edit profile", 12, y, bw, 16, Theme.field(), Theme.text(), this::openEdit);
            button(g, "Share profile", 18 + bw, y, bw, 16, Theme.field(), Theme.text(), () -> {});
        } else {
            boolean f = pr.isFollowing;
            button(g, f ? "Following" : "Follow", 12, y, bw, 16, f ? Theme.field() : BLUE, f ? Theme.text() : 0xFFFFFFFF, () -> {
                GramClient.follow(pr.uuid, !pr.isFollowing);
                Sounds.play(Sounds.TAP, 1.2f, 0.3f);
            });
            button(g, "Message", 18 + bw, y, bw, 16, Theme.field(), Theme.text(), () -> {
                Phone.get().open("messages");
                MessagesApp.INSTANCE.openThread(pr.uuid);
            });
        }
        y += 24;
        int half = G.W / 2;
        g.image(Ids.of("textures/ui/grid.png"), half / 2f - 5, y + 3, 10, 10, 64, 64, profileReels ? Theme.sub() : Theme.text());
        g.image(Ids.of("textures/ui/reels.png"), half + half / 2f - 5, y + 3, 10, 10, 64, 64, profileReels ? Theme.text() : Theme.sub());
        hit(0, Math.max(y, top), half, 16, () -> profileReels = false);
        hit(half, Math.max(y, top), half, 16, () -> profileReels = true);
        underline += ((profileReels ? 1f : 0f) - underline) * 0.3f;
        g.fill(Math.round(underline * half), y + 15, half, 1, Theme.text());
        y += 17;
        List<Post> posts = profileReels ? pr.posts.stream().filter(p -> p.video != null).toList() : pr.posts;
        int cols = 3, cell = (G.W - 2) / cols;
        int ch = profileReels ? Math.round(cell * 16 / 9f) : cell;
        for (int i = 0; i < posts.size(); i++) {
            Post p = posts.get(i);
            int x = (i % cols) * (cell + 1), cy = y + (i / cols) * (ch + 1);
            if (visible(cy, ch)) {
                DynImage img = GramClient.image(p.id);
                if (img != null) g.cover(img.id, x, cy, cell, ch, img.width(), img.height());
                else g.fill(x, cy, cell, ch, Theme.bg2());
                if (p.video != null) g.image(Ids.of("textures/ui/reels.png"), x + cell - 11, cy + 3, 8, 8, 64, 64, 0xFFFFFFFF);
                hit(x, Math.max(cy, viewTop), cell, ch, () -> openPost(p));
            }
        }
        if (posts.isEmpty()) {
            g.center(profileReels ? "No reels yet" : "No posts yet", G.W / 2f, y + 20, Theme.text(), 0.7f);
            if (mine && !profileReels) button(g, "Share your first photo", G.W / 2 - 50, y + 36, 100, 16, BLUE, 0xFFFFFFFF, () -> tab(View.PICK));
        }
        y += ((posts.size() + cols - 1) / cols) * (ch + 1);
        contentHeight = y + (int) scroll - top + 10;
        g.unclip();
        g.fill(0, 0, G.W, top, Theme.bg());
        if (!mine) { g.text("<", 8, App.STATUS + 4, Theme.text(), 1.1f); hit(0, App.STATUS, 30, 20, this::back); }
        bold(g, pr.name, mine ? 12 : 26, App.STATUS + 6, Theme.text(), 0.8f);
    }

    private static void stat(G g, int x, int y, int w, int n, String label) {
        float nw = g.width(String.valueOf(n), 0.8f, false);
        bold(g, String.valueOf(n), x + w / 2f - nw / 2, y, Theme.text(), 0.8f);
        g.center(label, x + w / 2f, y + 10, Theme.text(), 0.45f);
    }

    // ---- explore + search

    private void drawExplore(G g) {
        int top = App.STATUS + 28;
        viewTop = top;
        viewBottom = G.H - TAB;
        if (searchField.focused || !GramClient.searchResults.isEmpty()) {
            int y = top + 4;
            if (GramClient.searchResults.isEmpty())
                g.center(searchField.text.isBlank() ? "Find people by name" : "Press Enter to search", G.W / 2f, y + 30, Theme.sub(), 0.6f);
            for (String[] u : GramClient.searchResults) {
                ringedFace(g, u[0], u[1], 12, y, 24);
                bold(g, u[1], 44, y + 8, Theme.text(), 0.7f);
                hit(0, y - 2, G.W, 28, () -> openProfile(u[0]));
                y += 30;
            }
        } else {
            // the explore grid: everyone's posts, with a big tile every few rows like Instagram's
            List<Post> all = GramClient.everyone;
            int cell = (G.W - 2) / 3;
            int y = top - (int) scroll;
            g.clip(0, top, G.W, viewBottom - top);
            int i = 0, row = 0;
            while (i < all.size()) {
                if (row % 3 == 1) {
                    drawTile(g, all, i, 0, y, cell, cell);
                    drawTile(g, all, i + 1, 0, y + cell + 1, cell, cell);
                    drawTile(g, all, i + 2, cell + 1, y, cell * 2 + 1, cell * 2 + 1);
                    y += cell * 2 + 2;
                } else {
                    for (int c = 0; c < 3; c++) drawTile(g, all, i + c, c * (cell + 1), y, cell, cell);
                    y += cell + 1;
                }
                i += 3;
                row++;
            }
            if (all.isEmpty()) g.center("Nothing to explore yet", G.W / 2f, top + 40, Theme.sub(), 0.6f);
            contentHeight = y + (int) scroll - top + 10;
            g.unclip();
        }
        g.fill(0, 0, G.W, top, Theme.bg());
        searchField.render(g, 10, App.STATUS + 4, G.W - 20, 18, 0.7f);
    }

    private void drawTile(G g, List<Post> all, int i, int x, int y, int w, int h) {
        if (i >= all.size() || !visible(y, h)) return;
        Post p = all.get(i);
        DynImage img = GramClient.image(p.id);
        if (img != null) g.cover(img.id, x, y, w, h, img.width(), img.height());
        else g.fill(x, y, w, h, Theme.bg2());
        if (p.video != null) g.image(Ids.of("textures/ui/reels.png"), x + w - 11, y + 3, 8, 8, 64, 64, 0xFFFFFFFF);
        hit(x, Math.max(y, viewTop), w, h, () -> openPost(p));
    }

    // ---- posting

    private void drawPick(G g) {
        List<Path> photos = Photos.list();
        int top = App.STATUS + 22;
        viewTop = top;
        viewBottom = G.H;
        if (photos.isEmpty()) {
            g.center("No photos or videos yet", G.W / 2f, top + 40, Theme.sub(), 0.7f);
            button(g, "Open Camera", G.W / 2 - 40, top + 56, 80, 18, BLUE, 0xFFFFFFFF, () -> Phone.get().open("camera"));
        } else {
            int cell = (G.W - 3) / 4;
            int y = top - (int) scroll;
            g.clip(0, top, G.W, G.H - top);
            for (int i = 0; i < photos.size(); i++) {
                Path p = photos.get(i);
                int x = (i % 4) * (cell + 1), cy = y + (i / 4) * (cell + 1);
                if (!visible(cy, cell)) continue;
                DynImage img = Images.file(p, 256);
                if (img != null) g.cover(img.id, x, cy, cell, cell, img.width(), img.height());
                else g.fill(x, cy, cell, cell, Theme.bg2());
                if (Video.isVideo(p)) {
                    long ms = Video.durationMs(p);
                    g.right(ms / 60000 + ":" + String.format("%02d", (ms / 1000) % 60), x + cell - 3, cy + cell - 9, 0xFFFFFFFF, 0.45f);
                }
                hit(x, Math.max(cy, top), cell, cell, () -> { picked = p; caption.text = ""; view = View.CAPTION; });
            }
            contentHeight = ((photos.size() + 3) / 4) * (cell + 1) + 10;
            g.unclip();
        }
        g.fill(0, 0, G.W, top, Theme.bg());
        g.text("×", 10, App.STATUS + 3, Theme.text(), 1.2f);
        hit(0, App.STATUS, 30, 22, () -> tab(View.FEED));
        g.center(asStory ? "Add to story" : "New post", G.W / 2f, App.STATUS + 6, Theme.text(), 0.75f);
    }

    private void drawCaption(G g) {
        int top = App.STATUS + 26;
        int size = G.W - 40;
        if (picked != null && Video.isVideo(picked)) {
            if (preview == null || !preview.path.equals(picked)) { if (preview != null) preview.close(); preview = new Video.Player(picked, false); preview.loop = true; }
            preview.update();
            g.fill(20, top, size, size, 0xFF000000);
            preview.draw(g, 20, top, size, size, true);
        } else {
            DynImage img = picked == null ? null : Images.file(picked, 1080);
            if (img != null) g.cover(img.id, 20, top, size, size, img.width(), img.height());
        }
        int y = top + size + 8;
        if (!asStory) caption.render(g, 12, y, G.W - 24, 18, 0.65f);
        else g.text("Your story shows for 24 hours.", 12, y + 4, Theme.sub(), 0.6f);
        y += 24;
        g.hline(12, y, G.W - 24, Theme.line());
        g.text("Share to your story instead", 12, y + 7, Theme.text(), 0.62f);
        storySw += ((asStory ? 1f : 0f) - storySw) * 0.3f;
        g.round(G.W - 38, y + 4, 26, 14, 7, storySw > 0.5f ? 0xFF34C759 : Theme.line());
        g.circle(Math.round(G.W - 31 + 12 * storySw), y + 11, 6, 0xFFFFFFFF);
        hit(0, y, G.W, 22, () -> asStory = !asStory);
        button(g, "Share", 12, G.H - 42, G.W - 24, 20, BLUE, 0xFFFFFFFF, () -> {
            if (picked == null) return;
            GramClient.post(picked, caption.text.trim(), asStory);
            caption.focused = false;
            tab(View.FEED);
            Sounds.play(Sounds.SEND);
        });
        g.fill(0, 0, G.W, App.STATUS + 22, Theme.bg());
        g.text("<", 8, App.STATUS + 4, Theme.text(), 1.1f);
        hit(0, App.STATUS, 30, 20, () -> view = View.PICK);
        g.center(asStory ? "Your story" : "New post", G.W / 2f, App.STATUS + 6, Theme.text(), 0.75f);
    }

    // ---- stories

    private void openStory(GramClient.StoryUser s) {
        if (s.items.isEmpty()) return;
        storyUser = s;
        storyIndex = 0;
        storyAt = storyOpenAt = System.currentTimeMillis();
        seenStories.add(s.uuid);
    }

    private void drawStory(G g) {
        hits.clear();
        GramClient.StoryUser s = storyUser;
        long now = System.currentTimeMillis();
        Post p = s.items.get(Math.min(storyIndex, s.items.size() - 1));
        long len = p.video != null && p.vms > 0 ? p.vms : 5000;
        float t = (now - storyAt) / (float) len;
        if (t >= 1f) {
            storyIndex++;
            storyAt = now;
            t = 0;
            if (storyIndex >= s.items.size()) { storyUser = null; return; }
            p = s.items.get(storyIndex);
        }
        // opens growing out of the middle
        float open = Math.min(1f, (now - storyOpenAt) / 260f);
        float e = 1 - (1 - open) * (1 - open) * (1 - open);
        var pose = g.g.pose();
        pose.pushMatrix();
        float sc = 0.6f + 0.4f * e;
        pose.translate(G.W / 2f, G.H / 2f);
        pose.scale(sc, sc);
        pose.translate(-G.W / 2f, -G.H / 2f);
        g.fill(0, 0, G.W, G.H, ((int) (e * 255) << 24));
        boolean drew = false;
        if (p.video != null) {
            Video.Player pl = videoFor(p, true);
            if (pl != null && pl.image() != null) { pl.draw(g, 0, 0, G.W, G.H, false); drew = true; }
        }
        DynImage img = GramClient.image(p.id);
        if (!drew && img != null) {
            float k = Math.min((float) G.W / img.width(), (float) G.H / img.height());
            float w = img.width() * k, h = img.height() * k;
            float z = 1f + 0.04f * t;
            g.image(img.id, (G.W - w * z) / 2, (G.H - h * z) / 2, w * z, h * z, img.width(), img.height());
        }
        int n = s.items.size(), gap = 2, bw = (G.W - 16 - gap * (n - 1)) / n;
        for (int i = 0; i < n; i++) {
            int x = 8 + i * (bw + gap);
            g.round(x, App.STATUS + 2, bw, 2, 1, 0x66FFFFFF);
            float f = i < storyIndex ? 1 : i == storyIndex ? t : 0;
            if (f > 0) g.round(x, App.STATUS + 2, Math.max(1, Math.round(bw * f)), 2, 1, 0xFFFFFFFF);
        }
        face(g, s.uuid, s.name, 8, App.STATUS + 8, 16);
        bold(g, s.name, 28, App.STATUS + 9, 0xFFFFFFFF, 0.6f);
        g.text(shortAgo(p.ts), 32 + g.width(s.name, 0.6f, false), App.STATUS + 9, 0xBBFFFFFF, 0.55f);
        g.right("×", G.W - 10, App.STATUS + 8, 0xFFFFFFFF, 1.1f);
        pose.popMatrix();
        hit(G.W - 26, App.STATUS + 4, 26, 22, () -> storyUser = null);
        hit(0, App.STATUS + 26, G.W / 3, G.H, () -> { storyIndex = Math.max(0, storyIndex - 1); storyAt = System.currentTimeMillis(); });
        hit(G.W / 3, App.STATUS + 26, G.W - G.W / 3, G.H, () -> {
            storyIndex++;
            storyAt = System.currentTimeMillis();
            if (storyIndex >= s.items.size()) storyUser = null;
        });
    }

    // ---- edit profile: pick a photo (or video frame) and crop it into the circle

    private static final Identifier MASK = Ids.of("textures/ui/crop_mask.png");
    private Path editPick;
    private float zoom = 1f, fx = 0.5f, fy = 0.5f, zoomShown = 1f, fxShown = 0.5f, fyShown = 0.5f;
    private boolean cropDrag, zoomDrag;
    private double dragX, dragY;
    private float dragFx, dragFy;
    private long editAt, savedAt;
    private int cropX, cropY, cropS, sliderX, sliderY, sliderW;

    private void openEdit() {
        view = View.EDIT;
        editPick = null;
        zoom = zoomShown = 1f;
        fx = fy = fxShown = fyShown = 0.5f;
        scroll = scrollTarget = 0;
        editAt = System.currentTimeMillis();
    }

    private void pickForPfp(Path p) {
        editPick = p;
        zoom = 1f;
        fx = fy = 0.5f;
        editAt = System.currentTimeMillis();
        Sounds.play(Sounds.TAP, 1.2f, 0.3f);
    }

    /** keeps the crop square inside the picture */
    private void clampCrop(DynImage img) {
        if (img == null) return;
        float w = img.width(), h = img.height(), s = Math.min(w, h) / zoom;
        float hx = s / 2f / w, hy = s / 2f / h;
        fx = Math.max(hx, Math.min(1 - hx, fx));
        fy = Math.max(hy, Math.min(1 - hy, fy));
    }

    private void drawEdit(G g) {
        int top = App.STATUS + 22;
        String meName = net.minecraft.client.Minecraft.getInstance().getUser().getName();
        DynImage img = editPick == null ? null : Images.file(editPick, 1080);
        clampCrop(img);
        zoomShown += (zoom - zoomShown) * 0.35f;
        fxShown += (fx - fxShown) * 0.45f;
        fyShown += (fy - fyShown) * 0.45f;
        // the crop: the picture (or your current picture) with the round frame over it
        cropS = G.W - 60;
        cropX = 30;
        cropY = top + 8;
        float in = Math.min(1f, (System.currentTimeMillis() - editAt) / 220f);
        float e = 1 - (1 - in) * (1 - in) * (1 - in);
        if (img != null) {
            float w = img.width(), h = img.height(), s = Math.min(w, h) / zoomShown;
            float u0 = (fxShown * w - s / 2) / w, v0 = (fyShown * h - s / 2) / h;
            g.fill(cropX, cropY, cropS, cropS, 0xFF000000);
            float sc = 0.92f + 0.08f * e;
            float d = cropS * (1 - sc) / 2;
            g.imageUV(img.id, cropX + d, cropY + d, cropS * sc, cropS * sc, u0, u0 + s / w, v0, v0 + s / h);
            g.image(MASK, cropX, cropY, cropS, cropS, 256, 256, ((int) (0xB0 * e) << 24) | (Theme.bg() & 0xFFFFFF));
            // a rule-of-thirds grid while you move it
            if (cropDrag) for (int k = 1; k < 3; k++) {
                g.fill(cropX + cropS * k / 3, cropY, 1, cropS, 0x55FFFFFF);
                g.fill(cropX, cropY + cropS * k / 3, cropS, 1, 0x55FFFFFF);
            }
            // zoom slider
            sliderX = cropX + 14;
            sliderW = cropS - 28;
            sliderY = cropY + cropS + 12;
            g.text("-", cropX + 2, sliderY - 4, Theme.sub(), 0.8f);
            g.right("+", cropX + cropS - 2, sliderY - 4, Theme.sub(), 0.8f);
            g.round(sliderX, sliderY - 1, sliderW, 3, 1, Theme.line());
            float f = (zoomShown - 1f) / 3f;
            g.round(sliderX, sliderY - 1, Math.max(3, Math.round(sliderW * f)), 3, 1, Theme.text());
            g.circle(Math.round(sliderX + sliderW * f), sliderY, zoomDrag ? 6 : 5, 0xFFFFFFFF);
            g.circle(Math.round(sliderX + sliderW * f), sliderY, zoomDrag ? 5 : 4, Theme.dark() ? 0xFFE5E5EA : 0xFFFFFFFF);
        } else {
            try { g.face(UUID.fromString(me()), meName, G.W / 2 - 34, cropY + 10, 68); } catch (Exception ignored) {}
            g.center("Choose a photo or video below", G.W / 2f, cropY + 86, Theme.sub(), 0.55f);
            if (System.currentTimeMillis() - savedAt < 2200) g.center("Profile picture updated", G.W / 2f, cropY + 96, 0xFF34C759, 0.55f);
            button(g, "Use Minecraft skin", G.W / 2 - 45, cropY + 108, 90, 15, Theme.field(), BLUE, () -> {
                dev.phonemod.phone.media.Avatars.setMine(null);
                savedAt = System.currentTimeMillis();
                GramClient.profile(me());
            });
            sliderY = cropY + 124;
        }
        // the camera roll
        int gridTop = sliderY + 14;
        g.hline(0, gridTop - 4, G.W, Theme.line());
        List<Path> photos = Photos.list();
        viewTop = gridTop;
        viewBottom = G.H;
        int cell = (G.W - 3) / 4;
        int y = gridTop - (int) scroll;
        g.clip(0, gridTop, G.W, G.H - gridTop);
        for (int i = 0; i < photos.size(); i++) {
            Path p = photos.get(i);
            int x = (i % 4) * (cell + 1), cy = y + (i / 4) * (cell + 1);
            if (!visible(cy, cell)) continue;
            DynImage t = Images.file(p, 256);
            if (t != null) g.cover(t.id, x, cy, cell, cell, t.width(), t.height());
            else g.fill(x, cy, cell, cell, Theme.bg2());
            if (Video.isVideo(p)) g.image(Ids.of("textures/ui/reels.png"), x + cell - 10, cy + 3, 7, 7, 64, 64, 0xFFFFFFFF);
            if (p.equals(editPick)) {
                g.fill(x, cy, cell, cell, 0x66FFFFFF);
                g.circle(x + cell - 8, cy + cell - 8, 5, 0xFFFFFFFF);
                g.circle(x + cell - 8, cy + cell - 8, 4, BLUE);
            }
            hit(x, Math.max(cy, gridTop), cell, cell, () -> pickForPfp(p));
        }
        if (photos.isEmpty()) g.center("No photos yet. Take one with the Camera.", G.W / 2f, gridTop + 20, Theme.sub(), 0.55f);
        contentHeight = ((photos.size() + 3) / 4) * (cell + 1) + 10;
        g.unclip();
        // header
        g.fill(0, 0, G.W, top, Theme.bg());
        g.text("Cancel", 8, App.STATUS + 6, Theme.text(), 0.65f);
        hit(0, App.STATUS, 40, 22, this::back);
        g.center("Edit profile", G.W / 2f, App.STATUS + 6, Theme.text(), 0.75f);
        g.right("Done", G.W - 8, App.STATUS + 6, editPick == null ? 0x880095F6 : BLUE, 0.7f);
        hit(G.W - 40, App.STATUS, 40, 22, () -> {
            if (editPick == null) { back(); return; }
            dev.phonemod.phone.media.Avatars.setMine(editPick, zoom, fx, fy);
            Sounds.play(Sounds.SEND);
            Phone.get().notify("Instacraft", "Profile picture updated", null, "gram", null);
            GramClient.profile(me());
            view = View.PROFILE;
        });
        g.hline(0, top - 1, G.W, Theme.line());
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (view == View.POST) comment.click(x, y);
        if (view == View.CAPTION && !asStory) caption.click(x, y);
        if (view == View.SEARCH) searchField.click(x, y);
        if (view == View.REELS && storyUser == null && y < G.H - TAB) { reelDragging = true; reelPressY = y; reelDrag = 0; }
        if (view == View.EDIT && editPick != null) {
            if (G.in(x, y, cropX, cropY, cropS, cropS)) { cropDrag = true; dragX = x; dragY = y; dragFx = fx; dragFy = fy; return true; }
            if (G.in(x, y, sliderX - 8, sliderY - 7, sliderW + 16, 14)) { zoomDrag = true; zoomAt(x); return true; }
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (cropDrag) {
            DynImage img = editPick == null ? null : Images.file(editPick, 1080);
            if (img != null) {
                float s = Math.min(img.width(), img.height()) / zoom;
                float k = s / cropS;
                fx = dragFx - (float) (x - dragX) * k / img.width();
                fy = dragFy - (float) (y - dragY) * k / img.height();
                clampCrop(img);
                fxShown = fx; fyShown = fy;
            }
            return true;
        }
        if (zoomDrag) { zoomAt(x); return true; }
        if (reelDragging) {
            reelDrag = (float) (y - reelPressY);
            super.mouseDragged(x, y, 0, 0);
            return true;
        }
        return super.mouseDragged(x, y, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (cropDrag || zoomDrag) { cropDrag = zoomDrag = false; return true; }
        if (reelDragging) {
            reelDragging = false;
            float d = reelDrag;
            reelDrag = 0;
            if (Math.abs(d) > 40) {
                int n = GramClient.reels().size();
                reel = Math.max(0, Math.min(n - 1, reel + (d < 0 ? 1 : -1)));
                cancelPress();
                return true;
            }
            if (Math.abs(d) < 5 && player != null) {
                // a tap that isn't on a button: pause / play (double tap: like)
                boolean onButton = false;
                for (Hit h : hits) if (h.w() < G.W && G.in(x, y, h.x(), h.y(), h.w(), h.h())) onButton = true;
                if (!onButton) {
                    long now = System.currentTimeMillis();
                    List<Post> reels = GramClient.reels();
                    if (now - lastTap < 320 && reel < reels.size()) {
                        Post p = reels.get(reel);
                        if (!p.liked) like(p, true);
                        heartPost = p.id;
                        heartAt = now;
                        lastTap = 0;
                    } else { lastTap = now; player.toggle(); }
                    cancelPress();
                    return true;
                }
            }
        }
        return super.mouseReleased(x, y, button);
    }

    private void zoomAt(double x) {
        float f = (float) Math.max(0, Math.min(1, (x - sliderX) / Math.max(1, sliderW)));
        zoom = 1f + f * 3f;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (view == View.EDIT && editPick != null && G.in(x, y, cropX, cropY, cropS, cropS)) {
            zoom = Math.max(1f, Math.min(4f, zoom + (float) amount * 0.25f));
            return true;
        }
        return super.mouseScrolled(x, y, amount);
    }

    @Override
    public boolean keyPressed(int key, int mods) {
        if (comment.key(key, mods) || caption.key(key, mods)) return true;
        if (searchField.key(key, mods)) return true;
        if (view == View.REELS) {
            int n = GramClient.reels().size();
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_DOWN) { reel = Math.min(Math.max(0, n - 1), reel + 1); return true; }
            if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_UP) { reel = Math.max(0, reel - 1); return true; }
        }
        return false;
    }

    @Override
    public boolean charTyped(char c) {
        return comment.chr(c) || caption.chr(c) || searchField.chr(c);
    }

    // test hooks
    public void testFeed() { view = View.FEED; storyUser = null; tabAt = 0; }

    public void testProfile(String uuid) { openProfile(uuid); tabAt = 0; }

    public void testStory() { if (!GramClient.stories.isEmpty()) openStory(GramClient.stories.get(0)); }

    public void testPost(Post p) { opened = p; view = View.POST; }

    public void testReels() { view = View.REELS; tabAt = 0; reel = 0; }

    public void testExplore() { view = View.SEARCH; tabAt = 0; }

    public void testEdit() {
        openEdit();
        editAt = 0;
        List<Path> ph = Photos.images();
        if (!ph.isEmpty()) { editPick = ph.get(0); zoom = 1.6f; fx = 0.45f; fy = 0.5f; }
    }

    public void testEditDone() { if (editPick != null) dev.phonemod.phone.media.Avatars.setMine(editPick, zoom, fx, fy); openProfileTest(); }

    private void openProfileTest() { openProfile(me()); tabAt = 0; }
}
