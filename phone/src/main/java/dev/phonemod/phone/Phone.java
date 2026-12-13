package dev.phonemod.phone;

import dev.phonemod.phone.api.App;
import dev.phonemod.phone.apps.HomeApp;
import dev.phonemod.phone.apps.LockApp;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.ui.PhoneScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

import java.util.*;

/** The phone itself: where it is (pocket / hand / in use), which app is open, notifications. */
public final class Phone {
    public enum Mode { AWAY, HELD, FOCUS }

    public static final class Banner {
        public final String title, body;
        public final UUID face;
        public final String appId;
        public final Runnable onClick;
        public final long created = System.currentTimeMillis();
        public final long duration;

        public Banner(String title, String body, UUID face, String appId, Runnable onClick, long duration) {
            this.title = title; this.body = body; this.face = face; this.appId = appId; this.onClick = onClick; this.duration = duration;
        }

        // swiping it away: where your finger has it, where it's drawn, and when it was flung off
        public float dragX, dragY, shownX, shownY, lockY = Float.NaN;
        public boolean held;
        public long flungAt;
        public int flingDir;

        public float age() { return (System.currentTimeMillis() - created) / 1000f; }
        public boolean expired() {
            if (flungAt > 0) return System.currentTimeMillis() - flungAt > 260;
            return !held && System.currentTimeMillis() - created > duration;
        }

        /** sends it off the screen (-1 left, 1 right, 2 up), then it's gone */
        public void fling(int dir) {
            if (flungAt > 0) return;
            flungAt = System.currentTimeMillis();
            flingDir = dir;
            held = false;
        }

        /** eases the drawn offset toward the finger / off screen; call once per frame */
        public void animate() {
            float tx = dragX, ty = dragY;
            if (flungAt > 0 && System.currentTimeMillis() >= flungAt) { tx = flingDir == 2 ? dragX : flingDir * 260f; ty = flingDir == 2 ? -90f : dragY; }
            float k = held ? 0.65f : 0.32f;
            shownX += (tx - shownX) * k;
            shownY += (ty - shownY) * k;
        }
    }

    private static final Phone INSTANCE = new Phone();
    public static Phone get() { return INSTANCE; }

    private Mode mode = Mode.AWAY;
    /** 0 = in pocket, 1 = fully out; animated */
    public float out, outPrev;
    private final Deque<App> stack = new ArrayDeque<>();
    private final Map<String, App> apps = new LinkedHashMap<>();
    private final Set<String> storeApps = new HashSet<>();
    public final HomeApp home = new HomeApp();
    public final LockApp lock = new LockApp();
    private boolean locked = true;
    private final List<Banner> banners = new ArrayList<>();
    /** banners also shown on the HUD while the phone is away */
    private final List<Banner> hudBanners = new ArrayList<>();
    /** app opening animation: 0..1 */
    public float openAnim = 1f, openAnimPrev = 1f;
    /** 0 = in the hand, 1 = held up in front of you for use */
    public float focus, focusPrev;
    /** landscape: wanted (the key), and how far the phone has turned (0 upright .. 1 on its side) */
    private boolean landscape;
    public float land, landPrev;
    private float landVel;

    public boolean landscapeWanted() { return landscape; }

    public void toggleLandscape() {
        landscape = !landscape;
        App cur = current();
        if (landscape && (cur == null || !cur.supportsLandscape()))
            notify("Landscape", "Turns sideways in apps that support it", null, "settings", null);
    }

    /** should the phone be on its side right now */
    public boolean landscapeTarget() {
        App cur = current();
        return landscape && mode != Mode.AWAY && cur != null && cur.supportsLandscape()
            && !dev.phonemod.phone.ui.Switcher.isOpen() && !dev.phonemod.phone.ui.ControlCenter.active();
    }

    /** the app is laid out wide (the phone is more than halfway turned) */
    public boolean landscapeUI() { return land > 0.5f && landscapeTarget(); }
    private float outVel, focusVel;

    private App lastVisible;
    /** apps you've had open, most recent first (for the app switcher) */
    private final java.util.List<App> recents = new java.util.ArrayList<>();

    public java.util.List<App> recents() { return recents; }

    /** straight into an app with no opening animation (the app switcher already did one) */
    public void openDirect(App app) {
        open(app);
        anim = Anim.NONE;
        openAnim = openAnimPrev = 1f;
    }

    public void goHomeDirect() {
        goHome();
        anim = Anim.NONE;
    }

    public void removeRecent(App app) {
        recents.remove(app);
        stack.remove(app);
    }

    // ---------- screen transitions (drawn by PhoneRenderer) ----------
    public enum Anim { NONE, OPEN, CLOSE, UNLOCK }
    /** where an unlock starts (0..1 of the way up), when it was already swiped partway */
    public static float unlockFrom;
    public Anim anim = Anim.NONE;
    public long animStart;
    /** the app opening/closing, and the home-screen icon it grows from / shrinks into */
    public App animApp;
    public float[] animRect;
    public static final long ANIM_MS = 360;

    /** 0..1 progress of the current transition, or 1 if none */
    public float animProgress() {
        if (anim == Anim.NONE) return 1f;
        float t = (System.nanoTime() - animStart) / 1e6f / ANIM_MS;
        if (t >= 1f) { anim = Anim.NONE; return 1f; }
        return t;
    }

    private void startAnim(Anim a, App app) {
        anim = a;
        animApp = app;
        animRect = app == null ? null : home.iconRect(app.id());
        animStart = System.nanoTime();
    }

    private Phone() {}

    // ---------- apps ----------

    public void register(App app, boolean store) {
        apps.put(app.id(), app);
        if (store) storeApps.add(app.id());
    }

    public Collection<App> allApps() { return apps.values(); }

    public App app(String id) { return apps.get(id); }

    public boolean isStoreApp(String id) { return storeApps.contains(id); }

    public boolean installed(String id) { return !storeApps.contains(id) || Settings.get().installed.contains(id); }

    public List<App> homeApps() {
        List<App> l = new ArrayList<>();
        for (App a : apps.values()) if (installed(a.id())) l.add(a);
        return l;
    }

    /** the app on screen right now (lock screen, home screen or an app) */
    public App current() {
        if (locked && Settings.get().lockScreen) return lock;
        return stack.isEmpty() ? home : stack.peek();
    }

    public void open(App app) {
        if (app == null) return;
        // during a call, the Phone and FaceTime apps take you back to it
        dev.phonemod.phone.call.CallManager cm = dev.phonemod.phone.call.CallManager.get();
        if (cm.busy() && cm.state() != dev.phonemod.phone.call.CallManager.State.ENDED
            && (app.id().equals("phone") || app.id().equals("facetime"))) app = dev.phonemod.phone.apps.CallApp.INSTANCE;
        boolean fromHome = current() == home;
        unlock();
        App cur = stack.peek();
        if (cur == app) return;
        stack.remove(app);
        stack.push(app);
        if (app != home && app != lock) {
            recents.remove(app);
            recents.add(0, app);
            while (recents.size() > 8) recents.remove(recents.size() - 1);
        }
        if (fromHome && anim != Anim.UNLOCK) {
            startAnim(Anim.OPEN, app); // grows out of its icon
            Sounds.play(Sounds.OPEN, 1f, 0.35f);
        } else {
            openAnim = openAnimPrev = 0f;
        }
    }

    public void open(String id) { open(apps.get(id)); }

    public void goHome() {
        App cur = stack.peek();
        stack.clear();
        if (cur != null && !locked()) {
            startAnim(Anim.CLOSE, cur); // shrinks back into its icon
            Sounds.play(Sounds.CLOSE);
        }
    }

    /** back gesture / Esc inside the phone. @return false if there was nothing to go back from */
    public boolean back() {
        if (dev.phonemod.phone.ui.ControlCenter.active()) { dev.phonemod.phone.ui.ControlCenter.close(); return true; }
        if (dev.phonemod.phone.ui.Switcher.isOpen()) { dev.phonemod.phone.ui.Switcher.close(current() == home ? null : current()); return true; }
        App cur = current();
        if (cur == lock || cur == home) return false;
        if (cur.back()) return true;
        stack.pop();
        if (stack.isEmpty()) {
            startAnim(Anim.CLOSE, cur);
            Sounds.play(Sounds.CLOSE);
        } else {
            openAnim = openAnimPrev = 0f;
        }
        return true;
    }

    public boolean isOpen(App app) { return current() == app; }

    public void lock() { locked = true; }

    public void unlock() { unlock(0f); }

    /** @param from how far up the lock screen already is (0..1), when it was swiped */
    public void unlock(float from) {
        unlockFrom = from;
        if (locked() && mode != Mode.AWAY) {
            startAnim(Anim.UNLOCK, null); // lock screen slides up
            Sounds.play(Sounds.UNLOCK);
        }
        locked = false;
    }

    public boolean locked() { return locked && Settings.get().lockScreen; }

    // ---------- where the phone is ----------

    public Mode mode() { return mode; }

    public boolean visible() { return mode != Mode.AWAY || out > 0.001f; }

    public void takeOut() {
        if (mode == Mode.AWAY) {
            mode = Mode.HELD;
            locked = true;
            playSound(SoundEvents.ARMOR_EQUIP_LEATHER.value(), 1.6f, 0.6f);
        }
    }

    public void putAway() {
        dev.phonemod.phone.ui.Switcher.cancel();
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof PhoneScreen) mc.gui.setScreen(null);
        if (mode != Mode.AWAY) {
            dev.phonemod.phone.call.CallManager.get().phoneAway();
            playSound(SoundEvents.ARMOR_EQUIP_LEATHER.value(), 1.2f, 0.5f);
            Sounds.play(Sounds.LOCK, 1f, 0.7f);
        }
        mode = Mode.AWAY;
    }

    /** cursor mode: a screen opens so you can tap and type */
    public void focus() {
        takeOut();
        mode = Mode.FOCUS;
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof PhoneScreen)) mc.gui.setScreen(new PhoneScreen());
    }

    /** free the mouse to tap the phone where it is, without raising it */
    public void cursor() {
        takeOut();
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof PhoneScreen)) mc.gui.setScreen(new PhoneScreen());
    }

    /** called by PhoneScreen when it closes */
    public void unfocused() {
        if (mode == Mode.FOCUS) mode = Mode.HELD;
    }

    public void tick() {
        outPrev = out;
        float target = mode == Mode.AWAY ? 0f : 1f;
        // springs: quick, with a soft little settle at the end (like the phone has some weight)
        outVel = outVel * 0.52f + (target - out) * 0.30f;
        out = Math.max(0f, out + outVel);
        if (Math.abs(target - out) < 0.002f && Math.abs(outVel) < 0.002f) { out = target; outVel = 0; }
        openAnimPrev = openAnim;
        openAnim = Math.min(1f, openAnim + 0.25f);
        focusPrev = focus;
        float ft = mode == Mode.FOCUS ? 1f : 0f;
        landPrev = land;
        float lt = landscapeTarget() ? 1f : 0f;
        landVel = landVel * 0.5f + (lt - land) * 0.3f;
        land = Math.max(-0.05f, Math.min(1.05f, land + landVel));
        if (Math.abs(lt - land) < 0.002f && Math.abs(landVel) < 0.002f) { land = lt; landVel = 0; }
        focusVel = focusVel * 0.5f + (ft - focus) * 0.33f;
        focus = Math.max(-0.05f, focus + focusVel);
        if (Math.abs(ft - focus) < 0.002f && Math.abs(focusVel) < 0.002f) { focus = ft; focusVel = 0; }

        // apps hear onOpen/onClose when they appear on / leave the visible screen
        App vis = mode == Mode.AWAY ? null : current();
        if (vis != lastVisible) {
            if (lastVisible != null) lastVisible.onClose();
            if (vis != null) vis.onOpen();
            lastVisible = vis;
        }
        if (vis != null) vis.tick();
        // apps that keep running in the background (calls) tick from their own managers
        banners.removeIf(Banner::expired);
        hudBanners.removeIf(Banner::expired);
    }

    // ---------- notifications ----------

    public List<Banner> banners() { return banners; }

    public List<Banner> hudBanners() { return hudBanners; }

    public void notify(String title, String body, UUID face, String appId, Runnable onClick) {
        Banner b = new Banner(title, body, face, appId, onClick, 4500);
        if (Settings.get().dnd == 2) { lock.addNotification(b); return; } // silenced: only on the lock screen
        banners.add(0, b);
        while (banners.size() > 3) banners.remove(banners.size() - 1);
        if (mode == Mode.AWAY && Settings.get().notifyWhenAway) {
            hudBanners.add(0, b);
            while (hudBanners.size() > 3) hudBanners.remove(hudBanners.size() - 1);
        }
        lock.addNotification(b);
        Sounds.notifySound(1f);
    }

    public void dismissBanner(Banner b) {
        banners.remove(b);
        hudBanners.remove(b);
    }

    public static void playSound(net.minecraft.sounds.SoundEvent sound, float pitch, float volume) {
        if (!Settings.get().sounds) return;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(sound), pitch, volume));
    }
}
