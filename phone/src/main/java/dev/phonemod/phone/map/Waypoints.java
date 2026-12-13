package dev.phonemod.phone.map;

import dev.phonemod.phone.data.Settings;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Waypoints for the Maps app. With Xaero's Minimap (or its Fair-Play edition) installed they are
 * Xaero's own waypoints: set one on the phone and it's in Xaero (saved, on the minimap, in its menu).
 * Without it, the phone keeps its own list per world and dimension.
 */
public final class Waypoints {
    /** color: one of Xaero's 20 colours (index) */
    public record Point(String name, int x, int y, int z, int color, Object ref) {}

    /** Xaero's colours (WaypointColor order) */
    public static final int[] COLORS = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
        0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF, 0xFF00FF, 0x5DADEC, 0x80FF00, 0xFF9AC6};

    private static boolean tried;
    private static Method getCurrentSession, getSession, getWorldManager, getCurrentWorld, getSets, getWaypoints,
        getCurrentSet, setAdd, setRemove, wpX, wpY, wpZ, wpName, wpColor, wpTemporary, getIO, saveWorld;
    private static Object minimapModule;
    private static java.lang.reflect.Constructor<?> newWaypoint;
    private static String problem;

    private Waypoints() {}

    public static boolean xaeroInstalled() {
        FabricLoader fl = FabricLoader.getInstance();
        return fl.isModLoaded("xaerominimap") || fl.isModLoaded("xaerominimapfair");
    }

    /** Xaero is there and we can reach its waypoints */
    public static boolean xaero() { return xaeroInstalled() && hook() && world() != null; }

    public static String problem() { return problem; }

    private static boolean hook() {
        if (tried) return getCurrentSession != null;
        tried = true;
        try {
            Class<?> hud = Class.forName("xaero.hud.HudSession");
            Class<?> modules = Class.forName("xaero.hud.minimap.BuiltInHudModules");
            Class<?> hudModule = Class.forName("xaero.hud.module.HudModule");
            Class<?> ms = Class.forName("xaero.hud.minimap.module.MinimapSession");
            Class<?> wm = Class.forName("xaero.hud.minimap.world.MinimapWorldManager");
            Class<?> world = Class.forName("xaero.hud.minimap.world.MinimapWorld");
            Class<?> set = Class.forName("xaero.hud.minimap.waypoint.set.WaypointSet");
            Class<?> wp = Class.forName("xaero.common.minimap.waypoints.Waypoint");
            Class<?> io = Class.forName("xaero.hud.minimap.world.io.MinimapWorldManagerIO");
            getCurrentSession = hud.getMethod("getCurrentSession");
            getSession = hud.getMethod("getSession", hudModule);
            minimapModule = modules.getField("MINIMAP").get(null);
            getWorldManager = ms.getMethod("getWorldManager");
            getIO = ms.getMethod("getWorldManagerIO");
            getCurrentWorld = wm.getMethod("getCurrentWorld");
            getSets = world.getMethod("getIterableWaypointSets");
            getCurrentSet = world.getMethod("getCurrentWaypointSet");
            getWaypoints = set.getMethod("getWaypoints");
            setAdd = set.getMethod("add", wp);
            setRemove = set.getMethod("remove", wp);
            wpX = wp.getMethod("getX");
            wpY = wp.getMethod("getY");
            wpZ = wp.getMethod("getZ");
            wpName = wp.getMethod("getName");
            wpColor = wp.getMethod("getColor");
            wpTemporary = wp.getMethod("isTemporary");
            newWaypoint = wp.getConstructor(int.class, int.class, int.class, String.class, String.class, int.class);
            saveWorld = io.getMethod("saveWorld", world);
            return true;
        } catch (Throwable t) {
            problem = "This Xaero's Minimap version isn't supported (" + t.getClass().getSimpleName() + ")";
            System.err.println("[phone] xaero waypoints unavailable: " + t);
            getCurrentSession = null;
            return false;
        }
    }

    private static Object session() {
        try {
            Object hs = getCurrentSession.invoke(null);
            return hs == null ? null : getSession.invoke(hs, minimapModule);
        } catch (Throwable t) { return null; }
    }

    private static Object world() {
        try {
            Object ms = session();
            if (ms == null) return null;
            return getCurrentWorld.invoke(getWorldManager.invoke(ms));
        } catch (Throwable t) { return null; }
    }

    /** every waypoint in this world and dimension */
    public static List<Point> all() {
        List<Point> out = new ArrayList<>();
        if (xaeroInstalled() && hook()) {
            Object w = world();
            if (w != null) {
                try {
                    for (Object set : (Iterable<?>) getSets.invoke(w)) {
                        for (Object p : (Iterable<?>) getWaypoints.invoke(set)) {
                            if ((Boolean) wpTemporary.invoke(p)) continue;
                            out.add(new Point((String) wpName.invoke(p), (Integer) wpX.invoke(p), (Integer) wpY.invoke(p), (Integer) wpZ.invoke(p),
                                (Integer) wpColor.invoke(p), new Object[]{set, p}));
                        }
                    }
                } catch (Throwable t) { System.err.println("[phone] reading xaero waypoints: " + t); }
                return out;
            }
        }
        for (String s : Settings.get().mapWaypoints) {
            String[] p = s.split("\t", -1);
            if (p.length < 6 || !p[0].equals(key())) continue;
            try { out.add(new Point(p[1], Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5]), s)); } catch (Exception ignored) {}
        }
        return out;
    }

    /** adds a waypoint (to Xaero when it's there); true if it worked */
    public static boolean add(String name, int x, int y, int z, int color) {
        name = name == null || name.isBlank() ? "Waypoint" : name.trim();
        if (name.length() > 32) name = name.substring(0, 32);
        if (xaeroInstalled() && hook()) {
            Object ms = session();
            Object w = world();
            if (w != null) {
                try {
                    String initials = name.substring(0, 1).toUpperCase();
                    Object p = newWaypoint.newInstance(x, y, z, name, initials, color);
                    setAdd.invoke(getCurrentSet.invoke(w), p);
                    saveWorld.invoke(getIO.invoke(ms), w);
                    return true;
                } catch (Throwable t) {
                    System.err.println("[phone] adding a xaero waypoint: " + t);
                    return false;
                }
            }
        }
        Settings.get().mapWaypoints.add(key() + "\t" + name.replace('\t', ' ') + "\t" + x + "\t" + y + "\t" + z + "\t" + color);
        Settings.get().save();
        return true;
    }

    public static void remove(Point p) {
        if (p.ref() instanceof Object[] r && xaeroInstalled() && hook()) {
            try {
                setRemove.invoke(r[0], r[1]);
                Object ms = session(), w = world();
                if (ms != null && w != null) saveWorld.invoke(getIO.invoke(ms), w);
            } catch (Throwable t) { System.err.println("[phone] removing a xaero waypoint: " + t); }
            return;
        }
        if (p.ref() instanceof String s) { Settings.get().mapWaypoints.remove(s); Settings.get().save(); }
    }

    /** this server (or world) and dimension, for the phone's own list */
    private static String key() {
        Minecraft mc = Minecraft.getInstance();
        String where = mc.getCurrentServer() != null ? mc.getCurrentServer().ip : mc.getSingleplayerServer() != null ? "sp:" + mc.getSingleplayerServer().getWorldData().getLevelName() : "?";
        return where + "|" + (mc.level == null ? "" : mc.level.dimension().identifier().toString());
    }
}
