package dev.phonemod.phone.apps;

import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.Json;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.PhoneRenderer;
import net.minecraft.client.Minecraft;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Clock, like the iPhone's (always dark): World Clock (your time and the time in the Minecraft world),
 * Alarms, Stopwatch and Timer. Alarms and timers keep running and ring with the phone put away.
 */
public final class ClockApp extends BaseApp {
    public static final class Alarm {
        public int hour = 7, minute = 0;
        public boolean on = true;
        public String label = "Alarm";
        public transient long firedAt;
    }

    private static final int ORANGE = 0xFFFF9F0A, GREEN = 0xFF30D158, RED = 0xFFFF453A, DARKBTN = 0xFF333336;
    private enum Tab { WORLD, ALARM, STOPWATCH, TIMER }
    private Tab tab = Tab.WORLD;

    // shared state, kept running while the app is closed
    private static List<Alarm> alarms;
    private static long swStart, swAcc; // stopwatch: start time while running (0 = stopped), time before that
    private static final List<Long> laps = new ArrayList<>();
    private static long timerEnd, timerLeft, timerTotal = 5 * 60_000L; // timer: end time when running, or time left when paused
    private static boolean timerPaused;
    private static long ringingUntil, lastBeep;
    private static String ringingWhat;

    private boolean editing;
    private Alarm editAlarm;
    private boolean editNew;

    public ClockApp() { super("clock", "Clock"); }

    @Override public String description() { return "Alarms, stopwatch and timer"; }

    @Override public boolean lightStatusBar() { return true; }

    @Override public int splashColor() { return 0xFF000000; }

    @Override protected int pageDepth() { return editing ? 1 : 0; }

    @Override protected Object pageKey() { return tab + ":" + editing; }

    @Override
    public boolean back() {
        if (editing) { editing = false; return true; }
        return false;
    }

    private static List<Alarm> alarms() {
        if (alarms == null) {
            alarms = Json.read(Json.dir().resolve("alarms.json"), new com.google.gson.reflect.TypeToken<List<Alarm>>() {}.getType(), null);
            if (alarms == null) alarms = new ArrayList<>();
        }
        return alarms;
    }

    private static void saveAlarms() { Json.writeAsync(Json.dir().resolve("alarms.json"), new ArrayList<>(alarms())); }

    // ---------- running in the background ----------

    /** every client tick, open or not */
    /** the next alarm that will go off, as "7:00 AM" (null if none are on) */
    public static String nextAlarm() {
        LocalTime t = LocalTime.now();
        int now = t.getHour() * 60 + t.getMinute();
        Alarm best = null;
        int bestD = Integer.MAX_VALUE;
        for (Alarm a : alarms()) {
            if (!a.on) continue;
            int d = ((a.hour * 60 + a.minute) - now + 1440) % 1440;
            if (d == 0) d = 1440;
            if (d < bestD) { bestD = d; best = a; }
        }
        return best == null ? null : fmtTime(best.hour, best.minute);
    }

    public static void globalTick() {
        long now = System.currentTimeMillis();
        // timer finished
        if (timerEnd != 0 && !timerPaused && now >= timerEnd) {
            timerEnd = 0;
            ring("Timer", "Timer Done");
        }
        // alarms (checked on the minute)
        LocalTime t = LocalTime.now();
        for (Alarm a : alarms()) {
            if (a.on && a.hour == t.getHour() && a.minute == t.getMinute() && now - a.firedAt > 70_000) {
                a.firedAt = now;
                ring("Alarm", a.label + " • " + fmtTime(a.hour, a.minute));
            }
        }
        // ringing: a beep pattern, like the iPhone's "Radar"
        if (ringingUntil > now && now - lastBeep > 260) {
            lastBeep = now;
            long phase = (now / 260) % 6;
            if (phase < 4) Sounds.play(Sounds.BEEP, phase % 2 == 0 ? 1.6f : 1.35f, 0.9f);
        }
    }

    private static void ring(String what, String body) {
        ringingWhat = what;
        ringingUntil = System.currentTimeMillis() + 30_000;
        Phone.get().notify("Clock", body + " — tap to stop", null, "clock", ClockApp::stopRinging);
    }

    public static boolean ringing() { return ringingUntil > System.currentTimeMillis(); }

    public static void stopRinging() { ringingUntil = 0; }

    // ---------- drawing ----------

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        if (ringing()) { drawRinging(g); return; }
        if (editing) { drawEditAlarm(g); return; }
        switch (tab) {
            case WORLD -> drawWorld(g);
            case ALARM -> drawAlarms(g);
            case STOPWATCH -> drawStopwatch(g);
            case TIMER -> drawTimer(g);
        }
        drawTabs(g);
    }

    private void drawTabs(G g) {
        int y = G.H - 34;
        g.fill(0, y, G.W, 34, 0xF0111111);
        g.hline(0, y, G.W, 0xFF2C2C2E);
        String[] names = {"World Clock", "Alarms", "Stopwatch", "Timers"};
        int w = G.W / 4;
        for (int i = 0; i < 4; i++) {
            boolean on = tab.ordinal() == i;
            int cx = i * w + w / 2, c = on ? ORANGE : 0xFF8E8E93;
            drawTabIcon(g, i, cx, y + 10, c);
            g.center(names[i], cx, y + 20, c, 0.42f);
            final int idx = i;
            hit(i * w, y, w, 34, () -> { tab = Tab.values()[idx]; scroll = scrollTarget = 0; });
        }
    }

    private static void drawTabIcon(G g, int i, int cx, int cy, int c) {
        switch (i) {
            case 0 -> { g.circle(cx, cy, 5, c); g.circle(cx, cy, 4, 0xFF111111); g.fill(cx - 4, cy, 9, 1, c); g.fill(cx, cy - 4, 1, 9, c); }
            case 1 -> { g.circle(cx, cy, 5, c); g.circle(cx, cy, 4, 0xFF111111); g.fill(cx, cy - 3, 1, 3, c); g.fill(cx, cy, 3, 1, c); g.fill(cx - 5, cy - 6, 2, 2, c); g.fill(cx + 4, cy - 6, 2, 2, c); }
            case 2 -> { g.circle(cx, cy + 1, 5, c); g.circle(cx, cy + 1, 4, 0xFF111111); g.fill(cx, cy - 2, 1, 3, c); g.fill(cx - 1, cy - 6, 3, 2, c); }
            default -> { g.circle(cx, cy, 5, c); g.circle(cx, cy, 4, 0xFF111111); g.fill(cx, cy - 4, 1, 4, c); }
        }
    }

    private void drawWorld(G g) {
        g.text("World Clock", 12, App.STATUS + 8, 0xFFFFFFFF, 1.6f);
        Minecraft mc = Minecraft.getInstance();
        // a big analog clock showing the Minecraft world's time
        int cx = G.W / 2, cy = App.STATUS + 100, r = 52;
        long dt = mc.level != null ? mc.level.getOverworldClockTime() : 6000;
        double hours = ((dt + 6000) % 24000) / 1000.0; // 0 ticks = 6:00
        g.circle(cx, cy, r, 0xFF1C1C1E);
        for (int i = 0; i < 60; i++) {
            double a = i * Math.PI / 30;
            int len = i % 5 == 0 ? 5 : 2;
            for (int k = 0; k < len; k++) {
                int px = (int) Math.round(cx + Math.sin(a) * (r - 3 - k)), py = (int) Math.round(cy - Math.cos(a) * (r - 3 - k));
                g.fill(px, py, 1, 1, i % 5 == 0 ? 0xFFFFFFFF : 0xFF8E8E93);
            }
        }
        for (int i = 1; i <= 12; i++) {
            double a = i * Math.PI / 6;
            g.center(String.valueOf(i), (float) (cx + Math.sin(a) * (r - 13)), (float) (cy - Math.cos(a) * (r - 13)) - 3, 0xFFFFFFFF, 0.55f);
        }
        hand(g, cx, cy, (hours % 12) / 12 * Math.PI * 2, r * 0.5, 0xFFFFFFFF, 2);
        hand(g, cx, cy, (hours % 1) * Math.PI * 2, r * 0.78, 0xFFFFFFFF, 1);
        g.circle(cx, cy, 2, ORANGE);
        g.center("Minecraft time", cx, cy + r + 6, 0xFF8E8E93, 0.55f);

        int y = cy + r + 22;
        row(g, y, "Today", "Your time", PhoneRenderer.time());
        long day = mc.level != null ? mc.level.getOverworldClockTime() / 24000 + 1 : 1;
        int h = (int) hours, m = (int) ((hours - h) * 60);
        row(g, y + 40, "Day " + day, mc.level != null && mc.level.isRaining() ? "In this world • Raining" : "In this world", fmtTime(h, m));
        contentHeight = 0;
    }

    private static void hand(G g, int cx, int cy, double ang, double len, int c, int w) {
        for (double t = 0; t <= len; t += 0.5) {
            int px = (int) Math.round(cx + Math.sin(ang) * t), py = (int) Math.round(cy - Math.cos(ang) * t);
            g.fill(px - (w - 1) / 2, py - (w - 1) / 2, w, w, c);
        }
    }

    private static void row(G g, int y, String small, String name, String time) {
        g.hline(12, y - 4, G.W - 24, 0xFF2C2C2E);
        g.text(small, 12, y, 0xFF8E8E93, 0.55f);
        g.text(name, 12, y + 9, 0xFFFFFFFF, 0.9f);
        g.right(time, G.W - 12, y + 3, 0xFFFFFFFF, 1.8f);
    }

    static String fmtTime(int h, int m) {
        if (Settings.get().use24h) return String.format("%d:%02d", h, m);
        int hh = h % 12 == 0 ? 12 : h % 12;
        return String.format("%d:%02d %s", hh, m, h < 12 ? "AM" : "PM");
    }

    private void drawAlarms(G g) {
        g.text("Alarms", 12, App.STATUS + 22, 0xFFFFFFFF, 1.6f);
        g.right("+", G.W - 12, App.STATUS + 2, ORANGE, 1.6f);
        hit(G.W - 30, App.STATUS, 30, 20, () -> {
            editAlarm = new Alarm();
            LocalTime t = LocalTime.now().plusMinutes(1);
            editAlarm.hour = t.getHour(); editAlarm.minute = t.getMinute();
            editNew = true; editing = true;
        });
        viewTop = App.STATUS + 44;
        viewBottom = G.H - 34;
        int y = viewTop - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        List<Alarm> list = alarms();
        if (list.isEmpty()) g.center("No Alarms", G.W / 2f, viewTop + 60, 0xFF8E8E93, 0.9f);
        for (Alarm a : list) {
            g.hline(12, y, G.W - 24, 0xFF2C2C2E);
            int c = a.on ? 0xFFFFFFFF : 0xFF8E8E93;
            String t = fmtTime(a.hour, a.minute);
            String num = t.contains(" ") ? t.substring(0, t.indexOf(' ')) : t;
            g.text(num, 12, y + 6, c, 2.6f);
            if (t.contains(" ")) g.text(t.substring(t.indexOf(' ') + 1), 14 + Math.round(g.width(num, 2.6f, true)), y + 18, c, 0.9f);
            g.text(a.label, 12, y + 31, c, 0.6f);
            // switch
            float k = knob(a);
            g.round(G.W - 40, y + 16, 26, 15, 8, a.on || k > 0.01f ? blend(0xFF39393D, GREEN, k) : 0xFF39393D);
            g.circle(Math.round(G.W - 33 + 11 * k), y + 23, 6, 0xFFFFFFFF);
            final Alarm fa = a;
            hit(G.W - 46, Math.max(y + 10, viewTop), 40, 26, () -> { fa.on = !fa.on; saveAlarms(); Sounds.play(Sounds.TOGGLE); });
            hit(0, Math.max(y, viewTop), G.W - 50, 44, () -> { editAlarm = fa; editNew = false; editing = true; });
            y += 46;
        }
        contentHeight = list.size() * 46 + 10;
        g.unclip();
    }

    private final java.util.Map<Alarm, Float> knobs = new java.util.HashMap<>();

    private float knob(Alarm a) {
        float v = knobs.getOrDefault(a, a.on ? 1f : 0f);
        v += ((a.on ? 1f : 0f) - v) * 0.3f;
        if (Math.abs((a.on ? 1f : 0f) - v) < 0.01f) v = a.on ? 1f : 0f;
        knobs.put(a, v);
        return v;
    }

    private static int blend(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int gg = (int) (((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bb = (int) ((a & 255) + ((b & 255) - (a & 255)) * t);
        return 0xFF000000 | (r << 16) | (gg << 8) | bb;
    }

    private void drawEditAlarm(G g) {
        Alarm a = editAlarm;
        g.fill(0, 0, G.W, G.H, 0xFF1C1C1E);
        g.text("Cancel", 10, App.STATUS + 6, ORANGE, 0.75f);
        hit(0, App.STATUS, 50, 20, () -> editing = false);
        g.center(editNew ? "Add Alarm" : "Edit Alarm", G.W / 2f, App.STATUS + 6, 0xFFFFFFFF, 0.8f);
        g.right("Save", G.W - 10, App.STATUS + 6, ORANGE, 0.75f);
        hit(G.W - 50, App.STATUS, 50, 20, () -> {
            if (editNew) alarms().add(a);
            alarms().sort((x, y) -> x.hour * 60 + x.minute - (y.hour * 60 + y.minute));
            a.on = true;
            saveAlarms();
            editing = false;
        });
        // hour : minute steppers
        int cy = App.STATUS + 90;
        stepper(g, G.W / 2 - 42, cy, String.format("%02d", Settings.get().use24h ? a.hour : (a.hour % 12 == 0 ? 12 : a.hour % 12)),
            () -> a.hour = (a.hour + 23) % 24, () -> a.hour = (a.hour + 1) % 24);
        g.center(":", G.W / 2f, cy - 9, 0xFFFFFFFF, 2.4f);
        stepper(g, G.W / 2 + 42, cy, String.format("%02d", a.minute),
            () -> a.minute = (a.minute + 59) % 60, () -> a.minute = (a.minute + 1) % 60);
        if (!Settings.get().use24h) {
            g.round(G.W / 2 - 30, cy + 46, 60, 18, 9, DARKBTN);
            g.center(a.hour < 12 ? "AM" : "PM", G.W / 2f, cy + 51, 0xFFFFFFFF, 0.7f);
            hit(G.W / 2 - 30, cy + 46, 60, 18, () -> a.hour = (a.hour + 12) % 24);
        }
        int y = cy + 80;
        g.round(10, y, G.W - 20, 22, 10, 0xFF2C2C2E);
        g.text("Label", 18, y + 7, 0xFFFFFFFF, 0.7f);
        String[] labels = {"Alarm", "Wake up", "Farm run", "Raid", "Bed"};
        g.right(a.label + "  >", G.W - 18, y + 7, 0xFF8E8E93, 0.65f);
        hit(10, y, G.W - 20, 22, () -> {
            int i = java.util.Arrays.asList(labels).indexOf(a.label);
            a.label = labels[(i + 1) % labels.length];
        });
        if (!editNew) {
            g.round(10, y + 30, G.W - 20, 22, 10, 0xFF2C2C2E);
            g.center("Delete Alarm", G.W / 2f, y + 37, RED, 0.75f);
            hit(10, y + 30, G.W - 20, 22, () -> { alarms().remove(a); saveAlarms(); editing = false; });
        }
    }

    private void stepper(G g, int cx, int cy, String value, Runnable minus, Runnable plus) {
        g.center("▲", cx, cy - 34, 0xFF8E8E93, 0.8f);
        hit(cx - 18, cy - 42, 36, 22, () -> { plus.run(); Sounds.play(Sounds.TAP, 1.6f, 0.3f); });
        g.center(value, cx, cy - 14, 0xFFFFFFFF, 3.2f);
        g.center("▼", cx, cy + 22, 0xFF8E8E93, 0.8f);
        hit(cx - 18, cy + 16, 36, 22, () -> { minus.run(); Sounds.play(Sounds.TAP, 1.6f, 0.3f); });
    }

    // ---------- stopwatch ----------

    private static long swElapsed() { return swAcc + (swStart != 0 ? System.currentTimeMillis() - swStart : 0); }

    private static String fmtSw(long ms) {
        return String.format("%02d:%02d.%02d", ms / 60000, (ms / 1000) % 60, (ms / 10) % 100);
    }

    private void drawStopwatch(G g) {
        long el = swElapsed();
        g.center(fmtSw(el), G.W / 2f, App.STATUS + 66, 0xFFFFFFFF, 3.4f);
        boolean running = swStart != 0;
        int by = App.STATUS + 130;
        roundButton(g, 40, by, running ? "Lap" : "Reset", DARKBTN, 0xFFFFFFFF, el > 0 || running, () -> {
            if (running) laps.add(0, swElapsed());
            else { swAcc = 0; laps.clear(); }
        });
        roundButton(g, G.W - 40, by, running ? "Stop" : "Start", running ? 0xFF3A1714 : 0xFF0E2A13, running ? RED : GREEN, true, () -> {
            if (running) { swAcc = swElapsed(); swStart = 0; } else swStart = System.currentTimeMillis();
        });
        int y = by + 34;
        long prev = 0;
        // laps: newest first, with the time since the one before
        List<Long> l = new ArrayList<>(laps);
        if (running || el > 0) {
            g.hline(12, y, G.W - 24, 0xFF2C2C2E);
            g.text("Lap " + (l.size() + 1), 14, y + 6, 0xFFFFFFFF, 0.7f);
            g.right(fmtSw(el - (l.isEmpty() ? 0 : l.get(0))), G.W - 14, y + 6, 0xFFFFFFFF, 0.7f);
            y += 20;
        }
        for (int i = 0; i < l.size() && y < G.H - 50; i++) {
            long split = l.get(i) - (i + 1 < l.size() ? l.get(i + 1) : 0);
            g.hline(12, y, G.W - 24, 0xFF2C2C2E);
            g.text("Lap " + (l.size() - i), 14, y + 6, 0xFFFFFFFF, 0.7f);
            g.right(fmtSw(split), G.W - 14, y + 6, 0xFFFFFFFF, 0.7f);
            y += 20;
        }
    }

    private void roundButton(G g, int cx, int cy, String label, int bg, int fg, boolean enabled, Runnable r) {
        g.circle(cx, cy, 22, bg);
        g.circle(cx, cy, 20, 0xFF000000);
        g.circle(cx, cy, 19, bg);
        g.center(label, cx, cy - 3, enabled ? fg : 0xFF8E8E93, 0.7f);
        if (enabled) hit(cx - 22, cy - 22, 44, 44, () -> { r.run(); Sounds.play(Sounds.TAP, 1.2f, 0.4f); });
    }

    // ---------- timer ----------

    private static long timerRemaining() {
        if (timerEnd == 0) return timerPaused ? timerLeft : timerTotal;
        return timerPaused ? timerLeft : Math.max(0, timerEnd - System.currentTimeMillis());
    }

    private void drawTimer(G g) {
        boolean active = timerEnd != 0 || timerPaused;
        int cx = G.W / 2, cy = App.STATUS + 96;
        if (!active) {
            g.text("Timers", 12, App.STATUS + 8, 0xFFFFFFFF, 1.6f);
            long mins = timerTotal / 60000, secs = (timerTotal / 1000) % 60;
            stepper(g, cx - 40, cy, String.format("%02d", mins),
                () -> timerTotal = Math.max(0, timerTotal - 60_000), () -> timerTotal = Math.min(99 * 60_000, timerTotal + 60_000));
            g.center(":", cx, cy - 9, 0xFFFFFFFF, 2.4f);
            stepper(g, cx + 40, cy, String.format("%02d", secs),
                () -> timerTotal = timerTotal % 60000 >= 5000 ? timerTotal - 5000 : timerTotal - timerTotal % 60000 + 55_000,
                () -> timerTotal = timerTotal % 60000 < 55_000 ? timerTotal + 5000 : timerTotal - timerTotal % 60000);
            g.center("min", cx - 40, cy + 36, 0xFF8E8E93, 0.55f);
            g.center("sec", cx + 40, cy + 36, 0xFF8E8E93, 0.55f);
        } else {
            // the ring empties as time runs out
            long left = timerRemaining();
            float frac = timerTotal <= 0 ? 0 : left / (float) timerTotal;
            int r = 56;
            for (int i = 0; i < 180; i++) {
                double a = i / 180.0 * Math.PI * 2;
                boolean lit = i / 180f < frac;
                int px = (int) Math.round(cx + Math.sin(a) * r), py = (int) Math.round(cy - Math.cos(a) * r);
                g.circle(px, py, 2, lit ? ORANGE : 0xFF2C2C2E);
            }
            long s = (left + 999) / 1000;
            g.center(String.format("%d:%02d", s / 60, s % 60), cx, cy - 10, 0xFFFFFFFF, 2.6f);
        }
        int by = App.STATUS + 180;
        roundButton(g, 40, by, "Cancel", DARKBTN, 0xFFFFFFFF, active, () -> { timerEnd = 0; timerPaused = false; });
        boolean running = timerEnd != 0 && !timerPaused;
        roundButton(g, G.W - 40, by, running ? "Pause" : active ? "Resume" : "Start", running ? 0xFF3A2A0E : 0xFF0E2A13, running ? ORANGE : GREEN,
            timerTotal > 0, () -> {
                if (running) { timerLeft = timerRemaining(); timerPaused = true; }
                else if (timerPaused) { timerEnd = System.currentTimeMillis() + timerLeft; timerPaused = false; }
                else timerEnd = System.currentTimeMillis() + timerTotal;
            });
    }

    private void drawRinging(G g) {
        long t = System.currentTimeMillis();
        float pulse = 0.5f + 0.5f * (float) Math.sin(t / 180.0);
        g.center(ringingWhat == null ? "Alarm" : ringingWhat, G.W / 2f, 90, 0xFFFFFFFF, 1.6f);
        g.center(PhoneRenderer.time(), G.W / 2f, 120, 0xFFFFFFFF, 3.2f);
        int r = Math.round(34 + pulse * 4);
        g.circle(G.W / 2, G.H - 90, r, ORANGE);
        g.center("Stop", G.W / 2f, G.H - 94, 0xFF000000, 1.0f);
        hit(G.W / 2 - 40, G.H - 130, 80, 80, ClockApp::stopRinging);
    }

    // test hooks
    public void showTab(int i) { tab = Tab.values()[i]; editing = false; }

    public static void demo() {
        if (alarms().isEmpty()) {
            Alarm a = new Alarm(); a.hour = 7; a.minute = 30; a.label = "Wake up"; alarms().add(a);
            Alarm b = new Alarm(); b.hour = 21; b.minute = 0; b.label = "Farm run"; b.on = false; alarms().add(b);
        }
        swStart = System.currentTimeMillis() - 83_450; laps.clear(); laps.add(41_200L); laps.add(20_100L);
        timerTotal = 3 * 60_000; timerEnd = System.currentTimeMillis() + 100_000;
    }
}
