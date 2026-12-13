package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.Photos;
import dev.phonemod.phone.media.Video;
import dev.phonemod.phone.media.ViewCapture;
import dev.phonemod.phone.net.MediaClient;
import dev.phonemod.phone.net.SnapClient;
import dev.phonemod.phone.render.BackView;
import dev.phonemod.phone.render.SelfieCam;
import dev.phonemod.phone.render.SelfieView;
import dev.phonemod.phone.ui.Emoji;
import dev.phonemod.phone.ui.G;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Snapcraft: opens straight to the camera. Tap to snap a photo, hold for a video (up to 10 s), add a
 * caption and a timer, send it to friends or your story. Snaps open once, then they're gone.
 * Streaks count the days you've both snapped each other. A screenshot of someone's snap tells them.
 */
public final class SnapApp extends BaseApp {
    public static SnapApp INSTANCE;

    private enum View { CAMERA, PREVIEW, SEND, CHAT, VIEW, STORIES, STORY }

    private static final int YELLOW = 0xFFFFFC00, BLUE = 0xFF0EADFF, RED = 0xFFF23C57, PURPLE = 0xFFA05DCD;
    private static final int[] TIMERS = {1, 3, 5, 10, 60};
    private static final long MAX_VIDEO_MS = 10_000;

    private View view = View.CAMERA;
    private boolean front;

    // camera
    private ViewCapture.Feed feed;
    private volatile Images.Pixels pending;
    private final DynImage finder = new DynImage("snap_finder", true);
    private long shotAt, pressAt;
    private boolean capturePressed, recording, saving;

    // what was just taken
    private Path taken;
    private boolean takenVideo;
    private final DynImage takenImg = new DynImage("snap_taken", true);
    private Video.Player takenPlayer;
    private String caption = "";
    private boolean editingCaption;
    private int timer = 2;

    // sending
    private final Set<String> picked = new LinkedHashSet<>();
    private boolean toStory;
    private String preselect;

    // viewing a snap or a story
    private SnapClient.Snap viewing;
    private SnapClient.Story story;
    private int storyIndex;
    private long viewStart;
    private Path viewFile;
    private final DynImage viewImg = new DynImage("snap_view", true);
    private Video.Player viewPlayer;
    private String viewLoadedFor;

    public SnapApp() {
        super("snap", "Snapcraft");
        INSTANCE = this;
    }

    @Override public String description() { return "Snaps that disappear, stories and streaks"; }

    @Override public int splashColor() { return YELLOW; }

    @Override public boolean fullscreen() { return view == View.CAMERA || view == View.PREVIEW || view == View.VIEW || view == View.STORY; }

    @Override public boolean lightStatusBar() { return view != View.CHAT && view != View.STORIES && view != View.SEND; }

    @Override public boolean typing() { return editingCaption; }

    @Override protected Object pageKey() { return view == View.VIEW || view == View.STORY ? view : view == View.SEND ? 1 : 0; }

    @Override protected int pageDepth() { return view == View.SEND ? 1 : 0; }

    // ---------- life ----------

    @Override
    public void onOpen() {
        SnapClient.refresh();
        if (view == View.CAMERA) startCamera();
    }

    @Override
    public void onClose() {
        stopCamera();
        if (recording) stopVideo();
        closeViewer();
        editingCaption = false;
    }

    private void startCamera() {
        if (feed == null) feed = ViewCapture.open(540, 960, 24, this::onFrame);
        applyLens();
    }

    private void stopCamera() {
        ViewCapture.close(feed);
        feed = null;
        SelfieView.camera = false;
        BackView.wanted = false;
        SelfieCam.FOV = 80f;
    }

    private void applyLens() {
        SelfieView.camera = front;
        SelfieCam.FOV = 88f;
        boolean own = !front && SelfieCam.usable();
        BackView.wanted = own;
        if (own) BackView.fov = 82f;
    }

    private void onFrame(Images.Pixels px) {
        pending = px;
        if (recording) Video.frame(px);
    }

    private void go(View v) {
        if (v == View.CAMERA) startCamera(); else if (view == View.CAMERA) stopCamera();
        view = v;
        if (v == View.CHAT || v == View.STORIES) SnapClient.refresh();
    }

    // ---------- drawing ----------

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        switch (view) {
            case CAMERA -> drawCamera(g);
            case PREVIEW -> drawPreview(g);
            case SEND -> drawSend(g);
            case CHAT -> drawChat(g);
            case VIEW, STORY -> drawViewer(g);
            case STORIES -> drawStories(g);
        }
    }

    private void drawCamera(G g) {
        Images.Pixels p = pending;
        if (p != null) { pending = null; finder.set(p.argb(), p.w(), p.h()); }
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        if (front && SelfieView.ready()) g.coverUV(SelfieView.ID, 0, 0, G.W, G.H, SelfieView.width(), SelfieView.height(), true);
        else if (finder.ready()) g.cover(finder.id, 0, 0, G.W, G.H, finder.width(), finder.height());
        long now = System.currentTimeMillis();
        if (now - shotAt < 160) g.fill(0, 0, G.W, G.H, ((int) (255 * (1 - (now - shotAt) / 160f)) << 24) | 0xFFFFFF);

        // hold the button for a video
        if (capturePressed && !recording && !saving && now - pressAt > 280) startVideo();
        if (recording && Video.recordedMs() >= MAX_VIDEO_MS) stopVideo();

        // top: who's using it, flip
        g.circle(18, App.STATUS + 12, 10, 0x55000000);
        g.face(Minecraft.getInstance().getUser().getProfileId(), Minecraft.getInstance().getUser().getName(), 10, App.STATUS + 4, 16);
        g.circle(G.W - 18, App.STATUS + 12, 11, 0x55000000);
        g.image(Ids.of("textures/ui/flip.png"), G.W - 25, App.STATUS + 5, 14, 14, 64, 64, 0xFFFFFFFF);
        hit(G.W - 32, App.STATUS, 28, 26, () -> { front = !front; applyLens(); Sounds.play(Sounds.TAP, 1.3f, 0.4f); });

        // the capture button: a ring, red and filling while recording
        int cx = G.W / 2, cy = G.H - 84;
        if (recording) {
            float f = Math.min(1f, Video.recordedMs() / (float) MAX_VIDEO_MS);
            ring(g, cx, cy, 27, 4, 0x55FFFFFF, 1f);
            ring(g, cx, cy, 27, 4, RED, f);
            g.circle(cx, cy, 10, RED);
        } else {
            ring(g, cx, cy, capturePressed ? 25 : 23, 4, 0xFFFFFFFF, 1f);
        }
        if (!recording && !capturePressed) g.center("Tap for photo, hold for video", G.W / 2f, cy - 40, 0x99FFFFFF, 0.5f);

        bottomTabs(g, 1);
    }

    /** Chat | Camera | Stories, with a red count on Chat */
    private void bottomTabs(G g, int sel) {
        int y = G.H - 42;
        boolean light = view == View.CHAT || view == View.STORIES;
        if (light) { g.fill(0, y - 8, G.W, G.H - y + 8, 0xFFFFFFFF); g.fill(0, y - 8, G.W, 1, 0xFFEAEAEA); }
        int dim = light ? 0xFF9A9A9A : 0xCCFFFFFF;
        int[] xs = {G.W / 6, G.W / 2, G.W * 5 / 6};
        String[] icons = {"message", "camera", "story_ring"};
        String[] labels = {"Chat", "Camera", "Stories"};
        for (int i = 0; i < 3; i++) {
            int col = i == sel ? (light ? 0xFF000000 : YELLOW) : dim;
            g.image(Ids.of("textures/ui/" + icons[i] + ".png"), xs[i] - 7, y - 2, 14, 14, 64, 64, col);
            g.center(labels[i], xs[i], y + 14, col, 0.45f);
            final int idx = i;
            hit(xs[i] - 26, y - 6, 52, 30, () -> go(idx == 0 ? View.CHAT : idx == 1 ? View.CAMERA : View.STORIES));
        }
        int n = SnapClient.unopened();
        if (n > 0) {
            g.circle(xs[0] + 10, y - 3, 5, RED);
            g.center(String.valueOf(Math.min(n, 9)), xs[0] + 10, y - 6, 0xFFFFFFFF, 0.45f);
        }
    }

    private static void ring(G g, int cx, int cy, int r, int t, int color, float frac) {
        int steps = 72;
        int shown = Math.round(steps * frac);
        for (int i = 0; i < shown; i++) {
            double a = -Math.PI / 2 + i * 2 * Math.PI / steps;
            int x = cx + (int) Math.round(Math.cos(a) * (r - t / 2f)), y = cy + (int) Math.round(Math.sin(a) * (r - t / 2f));
            g.fill(x - t / 2, y - t / 2, t, t, color);
        }
    }

    private void drawPreview(G g) {
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        if (takenVideo && takenPlayer != null) {
            takenPlayer.loop = true;
            takenPlayer.update();
            var img = takenPlayer.image();
            if (img != null) g.cover(img.id, 0, 0, G.W, G.H, img.width(), img.height());
        } else if (takenImg.ready()) g.cover(takenImg.id, 0, 0, G.W, G.H, takenImg.width(), takenImg.height());
        else g.center("...", G.W / 2f, G.H / 2f, 0x99FFFFFF, 0.8f);
        drawCaption(g, caption, editingCaption);

        // close
        g.circle(18, App.STATUS + 12, 10, 0x55000000);
        g.center("x", 18, App.STATUS + 8, 0xFFFFFFFF, 0.9f);
        hit(4, App.STATUS, 30, 26, this::discard);
        // tools: caption, timer
        int tx = G.W - 18;
        g.circle(tx, App.STATUS + 12, 10, 0x55000000);
        g.bold("T", tx - 3, App.STATUS + 8, 0xFFFFFFFF, 0.9f);
        hit(tx - 14, App.STATUS, 28, 26, () -> { editingCaption = true; });
        if (!takenVideo) {
            g.circle(tx, App.STATUS + 40, 10, 0x55000000);
            g.image(Ids.of("textures/ui/cam_timer.png"), tx - 6, App.STATUS + 34, 12, 12, 64, 64, 0xFFFFFFFF);
            g.center(TIMERS[timer] >= 60 ? "No limit" : TIMERS[timer] + "s", tx, App.STATUS + 53, 0xFFFFFFFF, 0.45f);
            hit(tx - 14, App.STATUS + 28, 28, 30, () -> timer = (timer + 1) % TIMERS.length);
        }
        // save to camera roll, send to
        int by = G.H - 46;
        g.round(10, by, 46, 22, 11, 0x66000000);
        g.center("Save", 33, by + 7, 0xFFFFFFFF, 0.6f);
        hit(10, by, 46, 22, this::saveTaken);
        g.round(G.W - 96, by, 86, 22, 11, BLUE);
        g.bold("Send To  >", G.W - 85, by + 7, 0xFFFFFFFF, 0.65f);
        hit(G.W - 96, by, 86, 22, () -> {
            editingCaption = false;
            picked.clear();
            if (preselect != null) picked.add(preselect);
            toStory = false;
            view = View.SEND;
        });
    }

    private void drawCaption(G g, String text, boolean editing) {
        if (text.isEmpty() && !editing) return;
        int y = Math.round(G.H * 0.62f);
        g.fill(0, y, G.W, 18, 0x99000000);
        String shown = text.isEmpty() && editing ? "" : text;
        float w = g.width(shown, 0.7f);
        g.text(shown, G.W / 2f - w / 2f, y + 5, 0xFFFFFFFF, 0.7f);
        if (editing && (System.currentTimeMillis() / 500) % 2 == 0) g.fill(Math.round(G.W / 2f + w / 2f) + 1, y + 4, 1, 10, 0xFFFFFFFF);
    }

    private void drawSend(G g) {
        g.fill(0, 0, G.W, G.H, 0xFFFFFFFF);
        int top = App.STATUS + 4;
        g.text("<", 10, top + 4, 0xFF000000, 1.1f);
        hit(0, top, 30, 24, () -> view = View.PREVIEW);
        g.bold("Send To...", 26, top + 5, 0xFF000000, 0.85f);
        int y = top + 30 - Math.round(scroll);
        viewTop = top + 26;
        viewBottom = G.H - 52;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        // my story
        g.round(8, y, G.W - 16, 30, 10, 0xFFF4F4F4);
        g.circle(24, y + 15, 9, PURPLE);
        g.text("My Story", 40, y + 11, 0xFF000000, 0.7f);
        check(g, G.W - 24, y + 15, toStory);
        hit(8, y, G.W - 16, 30, () -> toStory = !toStory);
        y += 40;
        g.bold("Friends", 12, y, 0xFF8A8A8A, 0.6f);
        y += 14;
        List<PhoneData.Person> friends = new ArrayList<>(PhoneData.get().contacts.values());
        if (friends.isEmpty()) g.text("Add friends in Contacts to snap them.", 12, y + 4, 0xFF8A8A8A, 0.55f);
        for (PhoneData.Person p : friends) {
            g.face(p.id(), p.name, 14, y + 6, 18);
            g.text(g.ellipsize(p.name, G.W - 90, 0.7f), 40, y + 11, 0xFF000000, 0.7f);
            dev.phonemod.phone.net.Roles.draw(g, p.uuid, 40.5f + g.width(g.ellipsize(p.name, G.W - 90, 0.7f), 0.7f, false), y + 11, 0.7f, G.W - 44);
            streakTag(g, p.uuid, G.W - 40, y + 11, false);
            check(g, G.W - 24, y + 15, picked.contains(p.uuid));
            final String u = p.uuid;
            hit(8, y, G.W - 16, 30, () -> { if (!picked.remove(u)) picked.add(u); });
            y += 32;
        }
        contentHeight = y + Math.round(scroll) - (top + 30) + 10;
        g.unclip();
        // bottom: who it's going to, and send
        if (!picked.isEmpty() || toStory) {
            int by = G.H - 48;
            g.fill(0, by - 4, G.W, G.H - by + 4, BLUE);
            List<String> names = new ArrayList<>();
            if (toStory) names.add("My Story");
            for (String u : picked) { var p = PhoneData.get().contacts.get(u); if (p != null) names.add(p.name); }
            g.text(g.ellipsize(String.join(", ", names), G.W - 60, 0.65f), 12, by + 8, 0xFFFFFFFF, 0.65f);
            g.circle(G.W - 22, by + 12, 12, 0xFFFFFFFF);
            g.image(Ids.of("textures/ui/send.png"), G.W - 29, by + 5, 14, 14, 64, 64, BLUE);
            hit(G.W - 40, by - 4, 40, 44, this::sendNow);
        }
    }

    private static void check(G g, int cx, int cy, boolean on) {
        g.circle(cx, cy, 8, on ? BLUE : 0xFFCCCCCC);
        if (!on) g.circle(cx, cy, 6, 0xFFFFFFFF);
        else {
            // a tick
            g.fill(cx - 4, cy, 2, 2, 0xFFFFFFFF);
            g.fill(cx - 3, cy + 1, 2, 2, 0xFFFFFFFF);
            g.fill(cx - 1, cy + 2, 2, 2, 0xFFFFFFFF);
            for (int i = 0; i < 5; i++) g.fill(cx + i, cy + 1 - i, 2, 2, 0xFFFFFFFF);
        }
    }

    /** "12🔥", plus 💯 at 100 and ⌛ when it's about to end (shows from 3 days, like Snapchat) */
    private void streakTag(G g, String uuid, int rightX, int y, boolean light) {
        int n = SnapClient.streaks.getOrDefault(uuid, 0);
        if (n < SnapClient.SHOW_FROM) return;
        int x = rightX;
        if (SnapClient.hourglass(uuid)) { x -= 9; hourglass(g, x, y - 1); }
        if (n == 100) {
            var hundred = Emoji.get(0x1F4AF);
            if (hundred != null) { x -= 11; Emoji.draw(g, hundred, x, y - 2, 10); }
        }
        var fire = Emoji.get(0x1F525);
        if (fire != null) { x -= 11; Emoji.draw(g, fire, x, y - 2, 10); }
        String s = String.valueOf(n);
        float w = g.width(s, 0.6f);
        g.text(s, x - w - 1, y, light ? 0xFFFFFFFF : 0xFF000000, 0.6f);
    }

    /** a little hourglass (the emoji set doesn't have one) */
    private static void hourglass(G g, int x, int y) {
        int frame = 0xFF8A5A2B, sand = 0xFFF5B83D;
        g.fill(x, y, 7, 1, frame);
        g.fill(x, y + 9, 7, 1, frame);
        for (int i = 0; i < 4; i++) {
            int w = 5 - i * 2 + (i == 3 ? 1 : 0);
            if (w > 0) g.fill(x + 1 + i, y + 1 + i, Math.max(1, w), 1, i < 2 ? 0xFFDDDDDD : sand);
            if (w > 0) g.fill(x + 1 + i, y + 8 - i, Math.max(1, w), 1, sand);
        }
        g.fill(x + 3, y + 4, 1, 2, sand);
    }

    private void drawChat(G g) {
        g.fill(0, 0, G.W, G.H, 0xFFFFFFFF);
        int top = App.STATUS + 4;
        g.bold("Chat", 12, top + 4, 0xFF000000, 1.1f);
        viewTop = top + 26;
        viewBottom = G.H - 50;
        int y = viewTop - Math.round(scroll);
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        List<PhoneData.Person> friends = new ArrayList<>(PhoneData.get().contacts.values());
        friends.sort((a, b) -> Long.compare(SnapClient.activity.getOrDefault(b.uuid, 0L), SnapClient.activity.getOrDefault(a.uuid, 0L)));
        if (friends.isEmpty()) {
            g.text("No friends yet. Add people in Contacts,", 12, y + 6, 0xFF8A8A8A, 0.55f);
            g.text("then snap them from here.", 12, y + 17, 0xFF8A8A8A, 0.55f);
        }
        if (SnapClient.sending > 0) { g.center("Sending...", G.W / 2f, y + 2, BLUE, 0.55f); y += 14; }
        for (PhoneData.Person p : friends) {
            List<SnapClient.Snap> theirs = new ArrayList<>();
            for (SnapClient.Snap s : SnapClient.inbox) if (s.from().equals(p.uuid)) theirs.add(s);
            SnapClient.Sent mine = SnapClient.sent.get(p.uuid);
            g.face(p.id(), p.name, 12, y + 6, 22);
            g.text(g.ellipsize(p.name, G.W - 90, 0.72f), 42, y + 7, 0xFF000000, 0.72f);
            dev.phonemod.phone.net.Roles.draw(g, p.uuid, 42.5f + g.width(g.ellipsize(p.name, G.W - 90, 0.72f), 0.72f, false), y + 7, 0.72f, G.W - 44);
            String status;
            int col;
            boolean filled;
            int box;
            if (!theirs.isEmpty()) {
                boolean vid = "video".equals(theirs.get(0).kind());
                status = theirs.size() > 1 ? theirs.size() + " New Snaps" : "New Snap";
                col = vid ? PURPLE : RED;
                box = col;
                filled = true;
            } else if (mine != null) {
                boolean vid = "video".equals(mine.kind());
                col = vid ? PURPLE : RED;
                box = col;
                filled = !mine.opened();
                status = mine.shot() ? "Screenshot" : mine.opened() ? "Opened" : "Delivered";
                if (!mine.opened()) status = "Delivered";
            } else {
                status = "Tap to snap";
                col = 0xFF8A8A8A;
                box = 0xFFBBBBBB;
                filled = false;
            }
            // the little square (snapchat style): filled = new / not opened yet
            g.fill(42, y + 19, 7, 7, box);
            if (!filled) g.fill(43, y + 20, 5, 5, 0xFFFFFFFF);
            String when = mine != null && theirs.isEmpty() ? " · " + snapAgo(mine.ts()) : !theirs.isEmpty() ? " · " + snapAgo(theirs.get(0).ts()) : "";
            if (!theirs.isEmpty()) g.bold(status, 53, y + 19, col, 0.55f); else g.text(status, 53, y + 19, col, 0.55f);
            g.text(when, 53 + Math.round(g.width(status, 0.55f, !theirs.isEmpty())), y + 19, 0xFF8A8A8A, 0.55f);
            streakTag(g, p.uuid, G.W - 12, y + 12, false);
            final PhoneData.Person fp = p;
            hit(0, y, G.W, 34, () -> {
                List<SnapClient.Snap> waiting = new ArrayList<>();
                for (SnapClient.Snap s : SnapClient.inbox) if (s.from().equals(fp.uuid)) waiting.add(s);
                if (!waiting.isEmpty()) openSnap(waiting.get(0));
                else { preselect = fp.uuid; go(View.CAMERA); }
            });
            g.fill(42, y + 33, G.W - 42, 1, 0xFFF0F0F0);
            y += 34;
        }
        contentHeight = y + Math.round(scroll) - viewTop + 10;
        g.unclip();
        bottomTabs(g, 0);
    }

    private void drawStories(G g) {
        g.fill(0, 0, G.W, G.H, 0xFFFFFFFF);
        int top = App.STATUS + 4;
        g.bold("Stories", 12, top + 4, 0xFF000000, 1.1f);
        viewTop = top + 26;
        viewBottom = G.H - 50;
        int y = viewTop - Math.round(scroll);
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        String me = Minecraft.getInstance().getUser().getProfileId().toString();
        SnapClient.Story mine = null;
        List<SnapClient.Story> others = new ArrayList<>();
        for (SnapClient.Story s : SnapClient.stories) if (s.uuid().equals(me)) mine = s; else others.add(s);
        // my story
        g.round(8, y, G.W - 16, 40, 12, 0xFFF4F4F4);
        g.circle(28, y + 20, 14, mine != null ? PURPLE : 0xFFDDDDDD);
        g.face(Minecraft.getInstance().getUser().getProfileId(), Minecraft.getInstance().getUser().getName(), 17, y + 9, 22);
        g.bold("My Story", 50, y + 10, 0xFF000000, 0.7f);
        if (mine != null) {
            int views = 0;
            for (var it : mine.items()) views = Math.max(views, it.views());
            g.text(mine.items().size() + " snap" + (mine.items().size() == 1 ? "" : "s") + " · " + views + " view" + (views == 1 ? "" : "s"), 50, y + 22, 0xFF8A8A8A, 0.55f);
            final SnapClient.Story fm = mine;
            hit(8, y, G.W - 16, 40, () -> openStory(fm));
        } else {
            g.text("Tap to add a snap", 50, y + 22, 0xFF8A8A8A, 0.55f);
            hit(8, y, G.W - 16, 40, () -> { preselect = null; go(View.CAMERA); });
        }
        y += 50;
        g.bold("Friends", 12, y, 0xFF8A8A8A, 0.6f);
        y += 14;
        if (others.isEmpty()) g.text("No stories from friends right now.", 12, y + 4, 0xFF8A8A8A, 0.55f);
        for (SnapClient.Story s : others) {
            g.circle(26, y + 17, 14, s.unseen() ? PURPLE : 0xFFCCCCCC);
            g.circle(26, y + 17, 12, 0xFFFFFFFF);
            try { g.face(UUID.fromString(s.uuid()), s.name(), 16, y + 7, 20); } catch (Exception ignored) {}
            g.text(g.ellipsize(s.name(), G.W - 80, 0.7f), 48, y + 9, 0xFF000000, 0.7f);
            dev.phonemod.phone.net.Roles.draw(g, s.uuid(), 48.5f + g.width(g.ellipsize(s.name(), G.W - 80, 0.7f), 0.7f, false), y + 9, 0.7f, G.W - 10);
            g.text(snapAgo(s.items().get(s.items().size() - 1).ts()), 48, y + 20, 0xFF8A8A8A, 0.55f);
            final SnapClient.Story fs = s;
            hit(0, y, G.W, 36, () -> openStory(fs));
            y += 38;
        }
        contentHeight = y + Math.round(scroll) - viewTop + 10;
        g.unclip();
        bottomTabs(g, 2);
    }

    private static String snapAgo(long ts) {
        long s = Math.max(0, (System.currentTimeMillis() - ts) / 1000);
        if (s < 60) return "now";
        if (s < 3600) return s / 60 + "m";
        if (s < 86400) return s / 3600 + "h";
        return s / 86400 + "d";
    }

    // ---------- viewing ----------

    private void openSnap(SnapClient.Snap s) {
        closeViewer();
        viewing = s;
        story = null;
        view = View.VIEW;
        viewStart = 0;
    }

    private void openStory(SnapClient.Story s) {
        if (s.items().isEmpty()) return;
        closeViewer();
        story = s;
        storyIndex = 0;
        viewing = null;
        view = View.STORY;
        viewStart = 0;
    }

    private void closeViewer() {
        if (viewPlayer != null) { viewPlayer.close(); viewPlayer = null; }
        viewFile = null;
        viewLoadedFor = null;
    }

    private String viewMedia() {
        if (viewing != null) return viewing.media();
        if (story != null && storyIndex < story.items().size()) return story.items().get(storyIndex).media();
        return null;
    }

    private boolean viewVideo() {
        if (viewing != null) return "video".equals(viewing.kind());
        return story != null && storyIndex < story.items().size() && "video".equals(story.items().get(storyIndex).kind());
    }

    private void drawViewer(G g) {
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        String media = viewMedia();
        if (media == null) { finishViewing(); return; }
        if (MediaClient.gone(media)) {
            g.center("This snap expired", G.W / 2f, G.H / 2f - 4, 0xAAFFFFFF, 0.7f);
            hit(0, 0, G.W, G.H, this::advance);
            return;
        }
        Path file = MediaClient.get(media);
        if (file == null) {
            g.center("Loading... " + Math.round(MediaClient.progress(media) * 100) + "%", G.W / 2f, G.H / 2f - 4, 0xAAFFFFFF, 0.65f);
            hit(0, 0, G.W, G.H, this::finishViewing);
            return;
        }
        boolean vid = viewVideo();
        if (!media.equals(viewLoadedFor)) {
            viewLoadedFor = media;
            viewFile = file;
            viewStart = System.currentTimeMillis();
            if (viewPlayer != null) { viewPlayer.close(); viewPlayer = null; }
            if (vid) viewPlayer = new Video.Player(file, true);
            else Images.WORKER.submit(() -> {
                try {
                    Images.Pixels px = Images.pixels(Images.decode(Files.readAllBytes(file)));
                    Minecraft.getInstance().execute(() -> viewImg.set(px.argb(), px.w(), px.h()));
                } catch (Exception e) { System.err.println("[phone] snap unreadable: " + e); }
            });
            if (story != null && storyIndex < story.items().size()) {
                String me = Minecraft.getInstance().getUser().getProfileId().toString();
                if (!story.uuid().equals(me)) SnapClient.storySeen(story.uuid(), story.items().get(storyIndex).id());
            }
        }
        float frac;
        if (vid && viewPlayer != null) {
            viewPlayer.loop = false;
            viewPlayer.update();
            var img = viewPlayer.image();
            if (img != null) g.cover(img.id, 0, 0, G.W, G.H, img.width(), img.height());
            frac = viewPlayer.durationMs() > 0 ? viewPlayer.position() / (float) viewPlayer.durationMs() : 0;
            if (viewPlayer.ready && !viewPlayer.playing() && viewPlayer.position() >= viewPlayer.durationMs() - 60) { advance(); return; }
        } else {
            if (viewImg.ready()) g.cover(viewImg.id, 0, 0, G.W, G.H, viewImg.width(), viewImg.height());
            int secs = viewing != null ? viewing.secs() : 5;
            long ms = secs * 1000L;
            frac = (System.currentTimeMillis() - viewStart) / (float) ms;
            if (frac >= 1f && secs < 60) { advance(); return; }
        }
        String cap = viewing != null ? viewing.cap() : story.items().get(storyIndex).cap();
        drawCaption(g, cap == null ? "" : cap, false);

        // top: who, when, and the timer / story progress
        String who = viewing != null ? viewing.name() : story.name();
        long ts = viewing != null ? viewing.ts() : story.items().get(storyIndex).ts();
        if (story != null) {
            int n = story.items().size(), gap = 2, w = (G.W - 16 - gap * (n - 1)) / n;
            for (int i = 0; i < n; i++) {
                int x = 8 + i * (w + gap);
                g.fill(x, App.STATUS - 6, w, 2, 0x66FFFFFF);
                float f = i < storyIndex ? 1 : i == storyIndex ? Math.min(1, frac) : 0;
                g.fill(x, App.STATUS - 6, Math.round(w * f), 2, 0xFFFFFFFF);
            }
        }
        g.bold(who, 12, App.STATUS + 2, 0xFFFFFFFF, 0.75f);
        g.text(snapAgo(ts), 12 + Math.round(g.width(who, 0.75f, true)) + 5, App.STATUS + 3, 0xBBFFFFFF, 0.55f);
        if (viewing != null && !vid && viewing.secs() < 60) {
            ring(g, G.W - 18, App.STATUS + 6, 8, 2, 0x55FFFFFF, 1f);
            ring(g, G.W - 18, App.STATUS + 6, 8, 2, 0xFFFFFFFF, 1 - Math.min(1, frac));
        }
        hit(0, 0, G.W, G.H, this::advance);
    }

    /** next snap from the same friend / next story item, or back to the list */
    private void advance() {
        if (viewing != null) {
            SnapClient.Snap done = viewing;
            SnapClient.opened(done);
            closeViewer();
            for (SnapClient.Snap s : SnapClient.inbox) if (s.from().equals(done.from())) { openSnap(s); return; }
            viewing = null;
            view = View.CHAT;
            return;
        }
        if (story != null && storyIndex + 1 < story.items().size()) {
            storyIndex++;
            closeViewer();
            return;
        }
        finishViewing();
    }

    private void finishViewing() {
        boolean wasStory = story != null;
        closeViewer();
        viewing = null;
        story = null;
        view = wasStory ? View.STORIES : View.CHAT;
        if (wasStory) SnapClient.refresh();
    }

    /** called when a screenshot is taken anywhere in the game */
    public static void onScreenshot() {
        SnapApp a = INSTANCE;
        if (a == null || Phone.get().current() != a) return;
        if (a.view == View.VIEW && a.viewing != null) SnapClient.screenshot(a.viewing.from(), a.viewing.id(), false);
        else if (a.view == View.STORY && a.story != null) SnapClient.screenshot(a.story.uuid(), null, true);
    }

    // ---------- taking and sending ----------

    private void takePhoto() {
        if (saving) return;
        saving = true;
        shotAt = System.currentTimeMillis();
        Sounds.play(Sounds.SHUTTER);
        ViewCapture.takePhoto(9f / 16f, 1f, px -> {
            try {
                var img = Images.fit(Images.fromPixels(px.argb(), px.w(), px.h()), 1280);
                byte[] jpg = Images.jpeg(img, 0.85f);
                Path out = Photos.mediaDir().resolve("snap_" + System.currentTimeMillis() + ".jpg");
                Files.write(out, jpg);
                Images.Pixels shown = Images.pixels(img);
                Minecraft.getInstance().execute(() -> {
                    saving = false;
                    taken = out;
                    takenVideo = false;
                    takenImg.set(shown.argb(), shown.w(), shown.h());
                    caption = "";
                    go(View.PREVIEW);
                });
            } catch (Exception e) {
                System.err.println("[phone] snap failed: " + e);
                Minecraft.getInstance().execute(() -> saving = false);
            }
        });
    }

    private void startVideo() {
        if (recording) return;
        if (dev.phonemod.phone.media.PhoneCapture.recording()) { capturePressed = false; Phone.get().notify("Snapcraft", "Stop the screen recording first", null, "snap", null); return; }
        recording = true;
        Video.start();
        Sounds.play(Sounds.BEEP, 1.6f, 0.5f);
    }

    private void stopVideo() {
        if (!recording) return;
        recording = false;
        saving = true;
        Sounds.play(Sounds.BEEP, 1.2f, 0.5f);
        Video.stop(path -> {
            saving = false;
            if (path == null) return;
            try {
                // snaps don't fill your camera roll: keep it with the app's media
                Path out = Photos.mediaDir().resolve("snap_" + System.currentTimeMillis() + ".pvid");
                Files.move(path, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Photos.refresh();
                taken = out;
            } catch (Exception e) { taken = path; }
            takenVideo = true;
            if (takenPlayer != null) takenPlayer.close();
            takenPlayer = new Video.Player(taken, true);
            caption = "";
            go(View.PREVIEW);
        });
    }

    private void discard() {
        if (takenPlayer != null) { takenPlayer.close(); takenPlayer = null; }
        taken = null;
        editingCaption = false;
        go(View.CAMERA);
    }

    private void saveTaken() {
        if (taken == null) return;
        try {
            Files.copy(taken, Photos.dir().resolve("Snapcraft_" + System.currentTimeMillis() + (takenVideo ? ".pvid" : ".jpg")));
            Photos.refresh();
            Phone.get().notify("Snapcraft", "Saved to Photos", null, "snap", null);
        } catch (Exception e) { System.err.println("[phone] couldn't save snap: " + e); }
    }

    private void sendNow() {
        if (taken == null) return;
        Path file = taken;
        boolean vid = takenVideo;
        List<String> to = new ArrayList<>(picked);
        boolean story = toStory;
        int secs = TIMERS[timer];
        SnapClient.send(file, vid, caption.trim(), secs, to, story, err -> {
            if (err != null) Phone.get().notify("Snapcraft", err, null, "snap", null);
        });
        Sounds.play(Sounds.TAP, 1.4f, 0.4f);
        if (takenPlayer != null) { takenPlayer.close(); takenPlayer = null; }
        taken = null;
        preselect = null;
        go(story && to.isEmpty() ? View.STORIES : View.CHAT);
    }

    // ---------- touch and keys ----------

    private boolean onCapture(double x, double y) {
        return view == View.CAMERA && Math.hypot(x - G.W / 2.0, y - (G.H - 84)) < 30;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (onCapture(x, y) && !saving) {
            capturePressed = true;
            pressAt = System.currentTimeMillis();
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (capturePressed) {
            capturePressed = false;
            if (recording) stopVideo();
            else if (!saving) takePhoto();
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int mods) {
        if (!editingCaption) return false;
        switch (key) {
            case com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER, com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE -> editingCaption = false;
            case com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE -> { if (!caption.isEmpty()) caption = caption.substring(0, caption.length() - 1); }
            default -> {}
        }
        return true;
    }

    @Override
    public boolean charTyped(char c) {
        if (!editingCaption) return false;
        if (c >= 32 && caption.length() < 80) caption += c;
        return true;
    }

    @Override
    public boolean back() {
        if (editingCaption) { editingCaption = false; return true; }
        switch (view) {
            case PREVIEW -> { discard(); return true; }
            case SEND -> { view = View.PREVIEW; return true; }
            case VIEW, STORY -> { finishViewing(); return true; }
            case CHAT, STORIES -> { go(View.CAMERA); return true; }
            default -> { return false; }
        }
    }

    // ---------- test hooks ----------

    public void testShow(String which) {
        switch (which) {
            case "chat" -> go(View.CHAT);
            case "stories" -> go(View.STORIES);
            default -> go(View.CAMERA);
        }
    }

    public void testSnap() { takePhoto(); }

    public void testCaption(String s) { caption = s; }

    public void testSendTo(String uuid, boolean story) {
        picked.clear();
        if (uuid != null) picked.add(uuid);
        toStory = story;
        view = View.SEND;
    }

    public void testSendNow() { sendNow(); }

    public void testOpenFirst() { if (!SnapClient.inbox.isEmpty()) openSnap(SnapClient.inbox.get(0)); }

    public String testState() { return "view=" + view + " inbox=" + SnapClient.inbox.size() + " stories=" + SnapClient.stories.size() + " streaks=" + SnapClient.streaks; }
}
