package dev.phonemod.phone.render;

import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import net.minecraft.client.Minecraft;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * The phone's flashlight (Control Center / lock screen). While it's on and the phone is out, a cone
 * of light goes where you look: the blocks in it are lit like a torch would light them. The world
 * around the beam is rebuilt as you move so the light follows you.
 */
public final class Flashlight {
    private static boolean on;
    /** the beam, read by the chunk builders on other threads */
    private static volatile double[] beam; // eye x, y, z, dir x, y, z
    private static final double RANGE = 14;
    private static int lastBx = Integer.MIN_VALUE, lastBy, lastBz, ticks;
    private static double lastDx, lastDy, lastDz;
    private static int[] lastArea;

    private Flashlight() {}

    public static boolean on() { return on; }

    /** lit right now: switched on and the phone is out */
    public static boolean lit() { return on && Phone.get().mode() != Phone.Mode.AWAY; }

    public static void toggle() {
        on = !on;
        Sounds.play(Sounds.TAP, on ? 1.5f : 1.2f, 0.5f);
    }

    /** extra block light (0..15) the beam gives this block */
    public static int levelAt(BlockPos pos) {
        double[] b = beam;
        if (b == null) return 0;
        double px = pos.getX() + 0.5 - b[0], py = pos.getY() + 0.5 - b[1], pz = pos.getZ() + 0.5 - b[2];
        double t = px * b[3] + py * b[4] + pz * b[5];
        if (t < -1 || t > RANGE) return 0;
        double ex = px - b[3] * t, ey = py - b[4] * t, ez = pz - b[5] * t;
        double perp = Math.sqrt(ex * ex + ey * ey + ez * ez);
        double radius = 1.3 + Math.max(0, t) * 0.33;
        if (perp > radius + 1.5) return 0;
        double l = 15 - Math.max(0, t) * 0.55 - Math.max(0, perp - radius * 0.5) * 2.2;
        return (int) Math.max(0, Math.min(15, Math.round(l)));
    }

    public static int brighten(int packed, int extra) {
        int block = LightCoordsUtil.block(packed), sky = LightCoordsUtil.sky(packed);
        return extra > block ? LightCoordsUtil.pack(extra, sky) : packed;
    }

    /** every client tick: move the beam and rebuild the blocks it lights */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.levelRenderer == null) { beam = null; return; }
        boolean lit = lit();
        if (!lit) {
            if (beam != null) { beam = null; dirty(null); }
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        Vec3 dir = mc.player.getViewVector(1f);
        int bx = (int) Math.floor(eye.x), by = (int) Math.floor(eye.y), bz = (int) Math.floor(eye.z);
        boolean moved = bx != lastBx || by != lastBy || bz != lastBz
            || dir.x * lastDx + dir.y * lastDy + dir.z * lastDz < 0.985;
        ticks++;
        if (beam != null && (!moved || ticks < 3)) return; // a few rebuilds a second at most
        ticks = 0;
        lastBx = bx; lastBy = by; lastBz = bz;
        lastDx = dir.x; lastDy = dir.y; lastDz = dir.z;
        beam = new double[]{eye.x, eye.y, eye.z, dir.x, dir.y, dir.z};
        int[] area = area(eye, dir);
        dirty(area);
    }

    /** the sections the beam touches (min x, y, z, max x, y, z in section coordinates) */
    private static int[] area(Vec3 eye, Vec3 dir) {
        Vec3 end = eye.add(dir.scale(RANGE));
        double r = 1.3 + RANGE * 0.33 + 2;
        int x0 = (int) Math.floor((Math.min(eye.x, end.x) - r) / 16), x1 = (int) Math.floor((Math.max(eye.x, end.x) + r) / 16);
        int y0 = (int) Math.floor((Math.min(eye.y, end.y) - r) / 16), y1 = (int) Math.floor((Math.max(eye.y, end.y) + r) / 16);
        int z0 = (int) Math.floor((Math.min(eye.z, end.z) - r) / 16), z1 = (int) Math.floor((Math.max(eye.z, end.z) + r) / 16);
        return new int[]{x0, y0, z0, x1, y1, z1};
    }

    private static void dirty(int[] area) {
        try {
            if (lastArea != null) setDirty(lastArea);
            if (area != null) setDirty(area);
        } catch (Throwable ignored) {}
        lastArea = area;
    }

    private static java.lang.reflect.Method dirtyMethod;
    private static Object dirtyTarget;
    private static boolean dirtySearched;

    /** marks the world sections to be rebuilt (the method moved between versions: found once by name) */
    private static void setDirty(int[] a) throws Exception {
        if (!dirtySearched) {
            dirtySearched = true;
            Minecraft mc = Minecraft.getInstance();
            java.util.List<Object> places = new java.util.ArrayList<>();
            places.add(mc.levelRenderer);
            for (String f : new String[]{"levelExtractor", "level"}) {
                try { places.add(Minecraft.class.getField(f).get(mc)); } catch (Throwable ignored) {}
            }
            for (Object o : places) {
                if (o == null) continue;
                for (java.lang.reflect.Method m : o.getClass().getMethods()) {
                    if (m.getName().equals("setSectionRangeDirty") && m.getParameterCount() == 6) { dirtyMethod = m; dirtyTarget = o; break; }
                }
                if (dirtyMethod != null) break;
            }
            if (dirtyMethod == null) System.err.println("[phone] flashlight: can't find setSectionRangeDirty");
        }
        if (dirtyMethod != null) dirtyMethod.invoke(dirtyTarget == Minecraft.getInstance().level ? Minecraft.getInstance().level : dirtyTarget, a[0], a[1], a[2], a[3], a[4], a[5]);
    }
}
