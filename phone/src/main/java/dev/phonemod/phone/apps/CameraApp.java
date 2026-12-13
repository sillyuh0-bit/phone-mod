package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.Photos;
import dev.phonemod.phone.media.ViewCapture;
import dev.phonemod.phone.render.SelfieCam;
import dev.phonemod.phone.render.SelfieView;
import dev.phonemod.phone.ui.G;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.List;

/**
 * The Camera, laid out like the iPhone one: flash / night / live on the top bar, timer / aspect /
 * filters on the right, the viewfinder, zoom buttons, the mode strip (PANORAMA, MOMENTS, PHOTO,
 * SELFIE, PORTRAIT), shutter, last photo and the flip button. Taking a photo rates it with stars.
 */
public final class CameraApp extends BaseApp {
    private static final String[] MODES = {"PANORAMA", "MOMENTS", "VIDEO", "PHOTO", "SELFIE", "PORTRAIT"};
    private static final int PANORAMA = 0, MOMENTS = 1, VIDEO = 2, PHOTO = 3, SELFIE = 4, PORTRAIT = 5;
    private static final float[] BACK_ZOOM = {0.5f, 1f, 2f, 3f};
    private static final float[] FRONT_ZOOM = {0.7f, 1f};
    private static final String[] FILTERS = {"ORIGINAL", "VIVID", "WARM", "COOL", "MONO", "NOIR"};
    private static final String[] ASPECTS = {"4:3", "16:9", "1:1"};
    private static final int YELLOW = 0xFFFFD60A;

    private ViewCapture.Feed feed;
    private final DynImage view = new DynImage("viewfinder", true);
    private volatile Images.Pixels pending;

    private int mode = PHOTO;
    private float modeAnim = PHOTO;
    /** facing you (front camera) in modes that can flip */
    private boolean front;
    private int flash, timer, aspect, filter;
    private boolean night, live;
    private int backZoom = 1, frontZoom = 1;
    private float zoomShown = 1f;

    // capture state
    private volatile boolean saving;
    private long shotAt, thumbAt, countdownEnd, liveAt, filterAt, retinaUntil;
    private int burstLeft, burstDone;
    private long nextBurst;
    private float pressAnim, recAnim;
    private boolean shutterDown;

    // the photo rating ("Good light · Nice and close", with stars)
    private volatile long ratingAt;
    private volatile int stars;
    private volatile String caption = "";
    private int starsSounded;

    private double dragX0;
    private boolean swiping;

    public CameraApp() { super("camera", "Camera"); }

    @Override public boolean fullscreen() { return true; }
    @Override public int splashColor() { return 0xFF000000; }
    @Override public boolean lightStatusBar() { return true; }

    private void onFrame(Images.Pixels px) {
        pending = px;
        if (dev.phonemod.phone.media.Video.recording() && !dev.phonemod.phone.media.PhoneCapture.recording()) dev.phonemod.phone.media.Video.frame(filter == 0 ? px : filtered(px, filter));
    }

    private boolean selfie() { return mode == SELFIE || (front && (mode == PORTRAIT || mode == MOMENTS || mode == VIDEO)); }

    @Override
    public void onOpen() {
        int q = dev.phonemod.phone.data.Settings.get().camQ();
        if (feed == null) feed = switch (q) {
            case 0 -> ViewCapture.open(540, 960, 20, this::onFrame);
            case 1 -> ViewCapture.open(720, 1280, 24, this::onFrame);
            default -> ViewCapture.open(1080, 1920, 30, this::onFrame);
        };
        applyView();
    }

    @Override
    public void onClose() {
        stopRecording();
        ViewCapture.close(feed);
        feed = null;
        SelfieView.camera = false;
        dev.phonemod.phone.render.BackView.wanted = false;
        SelfieCam.FOV = 80f;
        countdownEnd = 0;
        burstLeft = 0;
    }

    private void applyView() {
        SelfieView.camera = selfie();
        float z = zoom();
        if (selfie()) {
            SelfieCam.FOV = mode == PORTRAIT ? 70f : z < 1f ? 112f : 88f;
            if (feed != null) feed.crop = 1f;
        } else {
            // the back camera: drawn with its own lens when possible, so zooming stays sharp
            boolean own = SelfieCam.usable();
            dev.phonemod.phone.render.BackView.wanted = own;
            if (own) {
                dev.phonemod.phone.render.BackView.fov = lensFov();
            }
            if (feed != null) feed.crop = own ? 1f : crop();
        }
        if (selfie()) dev.phonemod.phone.render.BackView.wanted = false;
    }

    /** test hooks */
    public void testVideoMode() { setMode(VIDEO); }

    public void testRecord() { toggleRecording(); }

    /** pick a zoom button (0 = the widest) */
    public void setZoom(int idx) { if (selfie()) frontZoom = idx; else backZoom = idx; applyView(); }

    private float zoom() { return selfie() ? FRONT_ZOOM[frontZoom] : BACK_ZOOM[backZoom] * (mode == PORTRAIT ? 1.5f : 1f); }

    /** the part of the screen the back camera uses at this zoom */
    /** the back lens: 0.5x is a 120 degree ultra wide, 1x about 82 degrees, and so on (narrower vertically on screen) */
    private float lensFov() { return (float) Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(60)) * 0.5f / zoom())); }

    /** without its own lens (shaders) the camera crops the screen: the part of it that lens would see */
    private float crop() {
        double game = Math.toRadians(net.minecraft.client.Minecraft.getInstance().options.fov().get());
        return (float) Math.min(1, Math.tan(Math.toRadians(lensFov()) / 2) / Math.tan(game / 2));
    }

    private void setMode(int m) {
        if (m == mode || m < 0 || m >= MODES.length || dev.phonemod.phone.media.Video.recording()) return;
        mode = m;
        if (m == SELFIE) front = true;
        if (m == PHOTO || m == PANORAMA) front = false;
        burstLeft = 0;
        countdownEnd = 0;
        Sounds.play(Sounds.TAP, 1.3f, 0.5f);
        applyView();
    }

    private void flip() {
        if (mode == PANORAMA || dev.phonemod.phone.media.Video.recording()) return;
        if (mode == PHOTO) { setMode(SELFIE); return; }
        if (mode == SELFIE) { setMode(PHOTO); return; }
        front = !front;
        applyView();
        Sounds.play(Sounds.TAP, 1.1f, 0.5f);
    }

    // ---------- layout ----------

    private static final int TOP = 34;

    /** the viewfinder rect: x, y, w, h */
    private int[] finder() {
        if (mode == PANORAMA) return new int[]{0, TOP + 75, G.W, 90};
        if (mode == VIDEO) return new int[]{0, TOP, G.W, 320};
        return switch (aspect) {
            case 1 -> new int[]{0, TOP, G.W, 320};
            case 2 -> new int[]{0, TOP + 30, G.W, G.W};
            default -> new int[]{0, TOP, G.W, 240};
        };
    }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        long now = System.currentTimeMillis();
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        Images.Pixels p = pending;
        if (p != null) { pending = null; view.set(filtered(p, filter).argb(), p.w(), p.h()); }
        modeAnim += (mode - modeAnim) * 0.3f;
        if (Math.abs(mode - modeAnim) < 0.01f) modeAnim = mode;
        zoomShown += (zoom() - zoomShown) * 0.3f;
        tickBurstAndTimer(now);
        if (dev.phonemod.phone.media.Video.recording() && dev.phonemod.phone.media.Video.recordedMs() >= dev.phonemod.phone.media.Video.MAX_MS) stopRecording();

        // ----- viewfinder -----
        int[] f = finder();
        int fx = f[0], fy = f[1], fw = f[2], fh = f[3];
        if (mode == PANORAMA) {
            // the wide strip in the middle, the rest dark
            g.fill(0, TOP, G.W, 240, 0xFF0C0C0C);
        }
        g.clip(fx, fy, fw, fh);
        boolean sf = selfie();
        if (sf && SelfieView.ready()) {
            g.coverUV(SelfieView.ID, fx, fy, fw, fh, SelfieView.width(), SelfieView.height(), true);
            if (filter != 0) g.fill(fx, fy, fw, fh, tint(filter));
        } else if (!sf && view.ready()) {
            if (mode == PANORAMA) {
                g.cover(view.id, fx, fy, fw, fh, view.width(), view.height());
            } else {
                g.cover(view.id, fx, fy, fw, fh, view.width(), view.height());
            }
        } else {
            g.fill(fx, fy, fw, fh, 0xFF111111);
        }
        if (mode == PORTRAIT) vignette(g, fx, fy, fw, fh);
        // grid lines, faint like the iPhone's
        int gl = 0x22FFFFFF;
        g.fill(fx + fw / 3, fy, 1, fh, gl);
        g.fill(fx + 2 * fw / 3, fy, 1, fh, gl);
        g.fill(fx, fy + fh / 3, fw, 1, gl);
        g.fill(fx, fy + 2 * fh / 3, fw, 1, gl);

        // shutter blink and the capture outline
        long since = now - shotAt;
        if (since < 90) g.fill(fx, fy, fw, fh, 0xFF000000);
        else if (since < 260) g.fill(fx, fy, fw, fh, ((int) (255 * (1 - (since - 90) / 170f)) << 24));
        if (since < 420) {
            int a = (int) (255 * (1 - since / 420f)) << 24;
            g.fill(fx, fy, fw, 1, a | 0xFFFFFF);
            g.fill(fx, fy + fh - 1, fw, 1, a | 0xFFFFFF);
            g.fill(fx, fy, 1, fh, a | 0xFFFFFF);
            g.fill(fx + fw - 1, fy, 1, fh, a | 0xFFFFFF);
        }

        overlays(g, fx, fy, fw, fh, now);
        zoomPills(g, fx, fy, fw, fh);
        g.unclip();
        if (mode == PANORAMA) {
            g.center("Move continuously when taking a Panorama.", G.W / 2f, fy - 20, 0xFFFFFFFF, 0.45f);
            g.fill(G.W / 2 - 30, fy + fh / 2, 60, 1, 0xAAFFFFFF);
            g.circle(G.W / 2 - 30, fy + fh / 2, 3, YELLOW);
        }
        if (now < retinaUntil) g.fill(0, 0, G.W, G.H, 0xF8FFF8F0); // front "flash": the screen lights up

        topBar(g, now);
        modeStrip(g);
        bottomRow(g, now);
    }

    private void topBar(G g, long now) {
        g.fill(0, 0, G.W, TOP, 0xFF000000);
        int cy = 22;
        String fl = switch (flash) { case 1 -> "cam_flash_on"; case 2 -> "cam_flash_auto"; default -> "cam_flash_off"; };
        icon(g, fl, 14, cy, flash == 1 ? YELLOW : 0xFFFFFFFF, () -> {
            flash = (flash + 1) % 3;
            toast(flash == 0 ? "FLASH OFF" : flash == 1 ? "FLASH ON" : "FLASH AUTO");
        });
        icon(g, "cam_night", 34, cy, night ? YELLOW : 0xFFFFFFFF, () -> { night = !night; toast(night ? "NIGHT MODE ON" : "NIGHT MODE OFF"); });
        icon(g, live ? "cam_live_on" : "cam_live", 54, cy, 0xFFFFFFFF, () -> { live = !live; toast(live ? "LIVE" : "LIVE OFF"); });

        icon(g, "cam_timer", G.W - 62, cy, timer > 0 ? YELLOW : 0xFFFFFFFF, () -> {
            timer = timer == 0 ? 3 : timer == 3 ? 10 : 0;
            toast(timer == 0 ? "TIMER OFF" : timer + "s TIMER");
        });
        if (timer > 0) g.text(timer + "s", G.W - 55, cy - 2, YELLOW, 0.45f);
        // aspect ratio as text in a small box
        String as = ASPECTS[aspect];
        g.round(G.W - 45, cy - 5, 18, 10, 3, 0x33FFFFFF);
        g.center(as, G.W - 36, cy - 2.5f, 0xFFFFFFFF, 0.42f);
        hit(G.W - 47, cy - 9, 22, 18, () -> { aspect = (aspect + 1) % 3; Sounds.play(Sounds.TAP, 1.2f, 0.4f); });
        icon(g, "cam_filter", G.W - 16, cy, filter != 0 ? YELLOW : 0xFFFFFFFF, () -> {
            filter = (filter + 1) % FILTERS.length;
            toast(FILTERS[filter]);
        });
    }

    private void icon(G g, String name, int cx, int cy, int color, Runnable r) {
        g.image(Ids.of("textures/ui/" + name + ".png"), cx - 6, cy - 6, 12, 12, 64, 64, color);
        hit(cx - 9, cy - 9, 18, 18, () -> { r.run(); Sounds.play(Sounds.TAP, 1.2f, 0.4f); });
    }

    private String toastText = "";

    private void toast(String s) {
        toastText = s;
        filterAt = System.currentTimeMillis();
    }

    private void overlays(G g, int fx, int fy, int fw, int fh, long now) {
        int cx = fx + fw / 2;
        // little pill at the top: portrait lighting, live, toasts
        if (mode == PORTRAIT) pill(g, "NATURAL LIGHT", cx, fy + 8, YELLOW, 0x99000000);
        else if (live && now - liveAt < 1200) pill(g, "LIVE", cx, fy + 8, 0xFF000000, YELLOW);
        if (now - filterAt < 1300) {
            float a = Math.min(1f, (1300 - (now - filterAt)) / 300f);
            pill(g, toastText, cx, fy + fh / 2 - 6, withAlpha(0xFFFFFFFF, a), withAlpha(0x99000000, a));
        }

        // the countdown
        if (countdownEnd > now) {
            int left = (int) Math.ceil((countdownEnd - now) / 1000.0);
            float frac = ((countdownEnd - now) % 1000) / 1000f;
            float sc = 2.6f + 1.2f * frac;
            g.center(String.valueOf(left), cx, fy + fh / 2f - 4 * sc, withAlpha(0xFFFFFFFF, 0.4f + 0.6f * frac), sc);
        }

        // the rating, stars filling in one by one
        long r = now - ratingAt;
        if (ratingAt > 0 && r < 2800) {
            float a = r < 200 ? r / 200f : r > 2400 ? (2800 - r) / 400f : 1f;
            int w = 96, h = 30, x = cx - w / 2, y = fy + 6;
            float pop = r < 200 ? 0.85f + 0.15f * (r / 200f) : 1f;
            var pose = g.g.pose();
            pose.pushMatrix();
            pose.translate(cx, y + h / 2f);
            pose.scale(pop, pop);
            pose.translate(-cx, -(y + h / 2f));
            g.round(x, y, w, h, 8, withAlpha(0xB0141414, a));
            for (int i = 0; i < 3; i++) {
                boolean lit = i < stars && r > 250 + i * 220L;
                if (lit && starsSounded <= i) { starsSounded = i + 1; Sounds.play(Sounds.SPARKLE, 1f + i * 0.15f, 0.6f); }
                float grow = lit ? Math.min(1f, (r - 250 - i * 220L) / 150f) : 0f;
                int sz = Math.round(10 + 3 * (float) Math.sin(Math.PI * grow));
                int col = lit ? withAlpha(YELLOW, a) : withAlpha(0xFF6E6E6E, a);
                int sx = cx - 18 + i * 18;
                g.image(Ids.of("textures/ui/cam_star.png"), sx - sz / 2f, y + 9 - sz / 2f, sz, sz, 64, 64, col);
            }
            g.center(caption, cx, y + 19, withAlpha(0xFFDDDDDD, a), 0.42f);
            pose.popMatrix();
        }
    }

    private void pill(G g, String text, int cx, int y, int fg, int bg) {
        int w = (int) (g.textWidth(text) * 0.45f) + 10;
        g.round(cx - w / 2, y, w, 10, 5, bg);
        g.center(text, cx, y + 2.5f, fg, 0.45f);
    }

    private void zoomPills(G g, int fx, int fy, int fw, int fh) {
        if (mode == PANORAMA) return;
        float[] levels = selfie() ? FRONT_ZOOM : BACK_ZOOM;
        int sel = selfie() ? frontZoom : backZoom;
        int n = levels.length, gap = 22;
        int y = Math.min(fy + fh, TOP + 240) - 16;
        int x0 = fx + fw / 2 - (n - 1) * gap / 2;
        g.round(x0 - 13, y - 9, (n - 1) * gap + 26, 18, 9, 0x33000000);
        for (int i = 0; i < n; i++) {
            int cx = x0 + i * gap;
            boolean on = i == sel;
            g.circle(cx, y, on ? 9 : 7, 0x88202020);
            String t = on ? fmt(zoomShownFor(levels[i])) + "x" : fmt(levels[i]);
            g.center(t, cx, y - (on ? 2.5f : 2f), on ? YELLOW : 0xFFFFFFFF, on ? 0.5f : 0.42f);
            final int idx = i;
            hit(cx - 10, y - 10, 20, 20, () -> {
                if (selfie()) frontZoom = idx; else backZoom = idx;
                Sounds.play(Sounds.TAP, 1.4f, 0.4f);
                applyView();
            });
        }
    }

    private float zoomShownFor(float level) { return level; }

    private static String fmt(float z) {
        if (z < 1f) return "." + Math.round(z * 10);
        return z == Math.round(z) ? String.valueOf(Math.round(z)) : String.valueOf(z);
    }

    private void modeStrip(G g) {
        int y = TOP + 248;
        float scale = 0.5f;
        // positions of each label's centre, laid out left to right
        float[] cx = new float[MODES.length];
        float x = 0;
        for (int i = 0; i < MODES.length; i++) {
            float w = g.textWidth(MODES[i]) * scale;
            if (i > 0) x += 9;
            cx[i] = x + w / 2;
            x += w;
        }
        // scroll so the (animated) mode sits in the middle
        int lo = (int) Math.floor(modeAnim), hi = Math.min(MODES.length - 1, lo + 1);
        float at = cx[lo] + (cx[hi] - cx[lo]) * (modeAnim - lo);
        float off = G.W / 2f - at;
        for (int i = 0; i < MODES.length; i++) {
            float px = cx[i] + off;
            if (px < -40 || px > G.W + 40) continue;
            boolean on = i == mode;
            g.center(MODES[i], px, y, on ? YELLOW : 0xFFFFFFFF, scale);
            final int idx = i;
            float w = g.textWidth(MODES[i]) * scale;
            hit(Math.round(px - w / 2 - 3), y - 4, Math.round(w + 6), 14, () -> setMode(idx));
        }
    }

    private void bottomRow(G g, long now) {
        int cy = G.H - 50;
        // last photo, pops in when a new one lands
        List<Path> photos = Photos.list();
        float pop = Math.min(1f, (now - thumbAt) / 250f);
        float ts = thumbAt == 0 ? 1f : 0.5f + 0.5f * (float) Math.sin(pop * Math.PI / 2) + 0.08f * (float) Math.sin(pop * Math.PI);
        int tsz = Math.round(30 * ts);
        int tx = 35 - tsz / 2, ty = cy - tsz / 2;
        if (!photos.isEmpty()) {
            DynImage thumb = Images.file(photos.get(0), 192);
            g.round(tx - 1, ty - 1, tsz + 2, tsz + 2, 5, 0xFF2A2A2A);
            if (thumb != null) g.cover(thumb.id, tx, ty, tsz, tsz, thumb.width(), thumb.height());
            hit(18, cy - 17, 34, 34, () -> Phone.get().open("photos"));
        } else {
            g.round(tx, ty, tsz, tsz, 5, 0xFF2A2A2A);
        }

        // the shutter
        pressAnim += ((shutterDown ? 1f : 0f) - pressAnim) * 0.45f;
        int cx = G.W / 2;
        g.circle(cx, cy, 22, 0xFFFFFFFF);
        g.circle(cx, cy, 19, 0xFF000000);
        if (mode == VIDEO) {
            // red: a circle, morphing into a rounded square while recording
            boolean rec = dev.phonemod.phone.media.Video.recording();
            recAnim += ((rec ? 1f : 0f) - recAnim) * 0.3f;
            int half = Math.round(17 - 9 * recAnim);
            int rad = Math.round(17 - 14 * recAnim);
            g.round(cx - half, cy - half, half * 2, half * 2, Math.max(2, rad), saving ? 0xFF8A2A24 : 0xFFFF3B30);
        } else {
            int inner = Math.round(17 - 2.5f * pressAnim);
            int ic = saving || countdownEnd > now ? 0xFFBBBBBB : 0xFFFFFFFF;
            g.circle(cx, cy, inner, ic);
        }
        if (burstLeft > 0) g.center(String.valueOf(burstDone + 1), cx, cy - 3, 0xFF000000, 0.6f);
        hit(cx - 22, cy - 22, 44, 44, this::shutter);

        // flip
        g.circle(G.W - 35, cy, 15, mode == PANORAMA ? 0x18FFFFFF : 0x33FFFFFF);
        g.image(Ids.of("textures/ui/flip.png"), G.W - 43, cy - 8, 16, 16, 64, 64, mode == PANORAMA ? 0x66FFFFFF : 0xFFFFFFFF);
        hit(G.W - 51, cy - 16, 32, 32, this::flip);

        // recording: the time in a red pill at the top
        if (dev.phonemod.phone.media.Video.recording()) {
            long ms = dev.phonemod.phone.media.Video.recordedMs();
            String t = String.format("%02d:%02d:%02d", ms / 3600000, (ms / 60000) % 60, (ms / 1000) % 60);
            int pw = Math.round(g.width(t, 0.75f, false)) + 14;
            g.round(G.W / 2 - pw / 2, 10, pw, 14, 4, 0xFFFF3B30);
            g.center(t, G.W / 2f, 14, 0xFFFFFFFF, 0.75f);
        }
    }

    // ---------- taking photos ----------

    private void shutter() {
        if (mode == VIDEO) { toggleRecording(); return; }
        if (saving || countdownEnd > System.currentTimeMillis() || burstLeft > 0) return;
        if (timer > 0) {
            countdownEnd = System.currentTimeMillis() + timer * 1000L;
            lastBeep = -1;
            return;
        }
        begin();
    }

    private int lastBeep = -1;

    // ---------- video ----------

    private void toggleRecording() {
        if (dev.phonemod.phone.media.Video.recording()) stopRecording();
        else if (dev.phonemod.phone.media.PhoneCapture.recording()) Phone.get().notify("Camera", "Stop the screen recording first", null, "camera", null);
        else {
            dev.phonemod.phone.media.Video.start();
            Sounds.play(Sounds.BEEP, 1.6f, 0.5f);
        }
    }

    private void stopRecording() {
        if (!dev.phonemod.phone.media.Video.recording() || dev.phonemod.phone.media.PhoneCapture.recording()) return;
        Sounds.play(Sounds.BEEP, 1.2f, 0.5f);
        saving = true;
        dev.phonemod.phone.media.Video.stop(path -> {
            saving = false;
            if (path != null) thumbAt = System.currentTimeMillis();
            else Phone.get().notify("Camera", "Couldn't save the video", null, "camera", null);
        });
    }

    private void tickBurstAndTimer(long now) {
        if (countdownEnd > 0) {
            if (now >= countdownEnd) {
                countdownEnd = 0;
                begin();
            } else {
                int left = (int) Math.ceil((countdownEnd - now) / 1000.0);
                if (left != lastBeep) { lastBeep = left; Sounds.play(Sounds.BEEP, left <= 1 ? 1.3f : 1f, 0.6f); }
            }
        }
        if (burstLeft > 0 && !saving && now >= nextBurst) {
            burstLeft--;
            burstDone++;
            shootNow();
            nextBurst = now + 260;
        }
    }

    private void begin() {
        if (mode == MOMENTS) {
            burstLeft = 3;
            burstDone = -1;
            nextBurst = 0;
            return;
        }
        shootNow();
    }

    private boolean dark() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        return mc.level.getMaxLocalRawBrightness(mc.player.blockPosition()) < 7;
    }

    private void shootNow() {
        if (saving) return;
        saving = true;
        long now = System.currentTimeMillis();
        shotAt = now;
        if (live) liveAt = now;
        Sounds.play(Sounds.SHUTTER);
        boolean useFlash = flash == 1 || (flash == 2 && dark());
        if (useFlash && selfie()) retinaUntil = now + 220;
        final boolean sf = selfie();
        final boolean subject = sf || subjectInView();
        final int m = mode, flt = filter;
        final boolean nightOn = night, flashOn = useFlash;
        final float z = zoom();
        float photoAspect = m == PANORAMA ? 2.2f : switch (aspect) { case 1 -> 9f / 16f; case 2 -> 1f; default -> 3f / 4f; };
        ViewCapture.takePhoto(photoAspect, sf || dev.phonemod.phone.render.BackView.active() ? 1f : crop(), px -> {
            try {
                Images.Pixels out = process(px, flt, nightOn, flashOn);
                rate(out, sf, subject, m, z);
                Photos.save(out);
                thumbAt = System.currentTimeMillis();
            } catch (Exception e) {
                System.err.println("[phone] photo failed: " + e);
            } finally {
                saving = false;
            }
        });
    }

    /** another player near the middle of the frame, in plain sight */
    private boolean subjectInView() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        Vec3 eye = mc.player.getEyePosition(), look = mc.player.getLookAngle();
        for (Player o : mc.level.players()) {
            if (o == mc.player) continue;
            Vec3 d = o.getEyePosition().subtract(eye);
            double dist = d.length();
            if (dist > 32 || dist < 0.5) continue;
            if (d.normalize().dot(look) > Math.cos(Math.toRadians(16)) && mc.player.hasLineOfSight(o)) return true;
        }
        return false;
    }

    private void rate(Images.Pixels p, boolean selfie, boolean subject, int m, float zoom) {
        long sum = 0;
        int[] a = p.argb();
        int step = Math.max(1, a.length / 4000);
        int n = 0;
        for (int i = 0; i < a.length; i += step) {
            int c = a[i];
            sum += ((c >> 16 & 255) * 299 + (c >> 8 & 255) * 587 + (c & 255) * 114) / 1000;
            n++;
        }
        float lum = sum / (float) Math.max(1, n) / 255f;
        String light = lum > 0.42f ? "Good light" : lum > 0.22f ? "Okay light" : "Low light";
        String frame;
        if (m == PANORAMA) frame = "Nice and wide";
        else if (selfie || zoom >= 2f) frame = "Nice and close";
        else if (subject) frame = "Great subject";
        else frame = "Nice framing";
        int s = 1;
        if (lum > 0.42f) s++;
        if (selfie || subject || zoom >= 2f || m == PANORAMA) s++;
        stars = Math.min(3, s);
        caption = light + " · " + frame;
        starsSounded = 0;
        ratingAt = System.currentTimeMillis();
    }

    // ---------- looks ----------

    private static int withAlpha(int argb, float a) {
        int al = Math.round((argb >>> 24) * Math.max(0, Math.min(1, a)));
        return (al << 24) | (argb & 0xFFFFFF);
    }

    /** a rough colour wash for previews that can't be filtered pixel by pixel */
    private static int tint(int f) {
        return switch (f) {
            case 1 -> 0x18FF4060;
            case 2 -> 0x22FF9930;
            case 3 -> 0x2230A0FF;
            case 4, 5 -> 0x55808080;
            default -> 0;
        };
    }

    private void vignette(G g, int x, int y, int w, int h) {
        for (int i = 0; i < 10; i++) {
            int a = (int) (60 * (1 - i / 10f)) << 24;
            g.fill(x + i * 2, y + i * 2, w - i * 4, 2, a);
            g.fill(x + i * 2, y + h - i * 2 - 2, w - i * 4, 2, a);
            g.fill(x + i * 2, y + i * 2 + 2, 2, h - i * 4 - 4, a);
            g.fill(x + w - i * 2 - 2, y + i * 2 + 2, 2, h - i * 4 - 4, a);
        }
    }

    private static Images.Pixels filtered(Images.Pixels p, int f) {
        if (f == 0) return p;
        return process(p, f, false, false);
    }

    /** the photo's filter, night mode and flash, applied to its pixels */
    static Images.Pixels process(Images.Pixels p, int f, boolean night, boolean flash) {
        if (f == 0 && !night && !flash) return p;
        int[] in = p.argb(), out = new int[in.length];
        float gain = (night ? 1.35f : 1f) * (flash ? 1.15f : 1f);
        for (int i = 0; i < in.length; i++) {
            int c = in[i];
            float r = (c >> 16 & 255) / 255f, gr = (c >> 8 & 255) / 255f, b = (c & 255) / 255f;
            if (night) { r = (float) Math.pow(r, 0.8); gr = (float) Math.pow(gr, 0.8); b = (float) Math.pow(b, 0.8); }
            r *= gain; gr *= gain; b *= gain;
            float l = r * 0.299f + gr * 0.587f + b * 0.114f;
            switch (f) {
                case 1 -> { // vivid
                    r = l + (r - l) * 1.4f; gr = l + (gr - l) * 1.4f; b = l + (b - l) * 1.4f;
                    r = (r - 0.5f) * 1.08f + 0.5f; gr = (gr - 0.5f) * 1.08f + 0.5f; b = (b - 0.5f) * 1.08f + 0.5f;
                }
                case 2 -> { r *= 1.08f; gr *= 1.02f; b *= 0.88f; }
                case 3 -> { r *= 0.9f; gr *= 1.0f; b *= 1.1f; }
                case 4 -> { r = gr = b = l; }
                case 5 -> { float v = (l - 0.5f) * 1.45f + 0.47f; r = gr = b = v; }
                default -> {}
            }
            out[i] = 0xFF000000 | clamp(r) << 16 | clamp(gr) << 8 | clamp(b);
        }
        return new Images.Pixels(out, p.w(), p.h());
    }

    private static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }

    // ---------- input ----------

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        int[] f = finder();
        dragX0 = x;
        swiping = G.in(x, y, f[0], f[1], f[2], f[3]) || (y > TOP + 240 && y < TOP + 262);
        int cx = G.W / 2, cy = G.H - 50;
        shutterDown = (x - cx) * (x - cx) + (y - cy) * (y - cy) < 22 * 22;
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        return super.mouseDragged(x, y, dx, dy); // marks the press as a drag; a sideways swipe changes mode on release
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        shutterDown = false;
        if (swiping && Math.abs(x - dragX0) > 18) {
            swiping = false;
            setMode(mode + (x < dragX0 ? 1 : -1));
            super.mouseReleased(x, y, button);
            return true;
        }
        swiping = false;
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int mods) {
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_SPACE || key == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN) { shutter(); return true; }
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_LEFT) { setMode(mode - 1); return true; }
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT) { setMode(mode + 1); return true; }
        return false;
    }
}
