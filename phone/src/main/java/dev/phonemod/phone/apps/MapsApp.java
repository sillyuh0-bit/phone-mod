package dev.phonemod.phone.apps;

import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.map.Waypoints;
import dev.phonemod.phone.map.WorldMap;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.TextField;
import dev.phonemod.phone.ui.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

import java.util.List;

/**
 * Maps: a map of the world around you (like a vanilla map, made from what's loaded), with you,
 * other players and your waypoints on it. Drag to look around, + / - to zoom. Tap the map to drop a
 * waypoint there; with Xaero's Minimap installed it goes straight into Xaero's waypoints.
 */
public final class MapsApp extends BaseApp {
    private static final float[] ZOOMS = {0.5f, 1f, 2f, 4f};
    private int zoom = 1;
    private float zoomShown = 1f;
    /** where the middle of the screen is (world x/z); follows you until you drag */
    private double viewX, viewZ;
    private boolean follow = true;
    private boolean dragging;
    private double lastX, lastY, pressX, pressY;
    // a waypoint being made, or one picked
    private int[] newAt;
    private Waypoints.Point picked;
    private int newColor = 12;
    private final TextField nameField = new TextField("Waypoint name");
    private boolean listOpen;

    public MapsApp() {
        super("maps", "Maps");
        nameField.maxLength = 32;
        nameField.onSubmit = t -> saveNew();
    }

    @Override public String description() { return "A map of the world, and waypoints (works with Xaero's Minimap)"; }

    @Override public boolean fullscreen() { return true; }

    @Override public boolean lightStatusBar() { return false; }

    @Override public boolean typing() { return nameField.focused; }

    @Override
    public boolean back() {
        if (nameField.focused) { nameField.focused = false; return true; }
        if (newAt != null || picked != null) { newAt = null; picked = null; return true; }
        if (listOpen) { listOpen = false; return true; }
        return false;
    }

    @Override
    public void tick() {
        if (dev.phonemod.phone.Phone.get().current() == this) WorldMap.tick();
    }

    private float scale() { return zoomShown; }

    private float sx(double x) { return (float) (G.W / 2f + (x - viewX) * scale()); }

    private float sz(double z) { return (float) (G.H / 2f + (z - viewZ) * scale()); }

    private double wx(double px) { return viewX + (px - G.W / 2f) / scale(); }

    private double wz(double py) { return viewZ + (py - G.H / 2f) / scale(); }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        Minecraft mc = Minecraft.getInstance();
        zoomShown += (ZOOMS[zoom] - zoomShown) * 0.3f;
        if (mc.player == null) { g.fill(0, 0, G.W, G.H, 0xFFE8E4D8); return; }
        if (follow) { viewX = mc.player.getX(); viewZ = mc.player.getZ(); }
        // the map (paper-coloured where nothing's loaded)
        g.fill(0, 0, G.W, G.H, 0xFFE8E4D8);
        DynImage img = WorldMap.image();
        if (img != null && WorldMap.originX() != Integer.MIN_VALUE) {
            float x0 = sx(WorldMap.originX()), z0 = sz(WorldMap.originZ());
            g.image(img.id, x0, z0, WorldMap.N * scale(), WorldMap.N * scale(), WorldMap.N, WorldMap.N);
        } else g.center("Mapping...", G.W / 2f, G.H / 2f + 20, 0xFF8A8270, 0.6f);

        // other players nearby
        if (mc.level != null) for (Player o : mc.level.players()) {
            if (o == mc.player) continue;
            float px = sx(o.getX()), pz = sz(o.getZ());
            if (px < -8 || pz < -8 || px > G.W + 8 || pz > G.H + 8) continue;
            g.circle(Math.round(px), Math.round(pz), 6, 0xFFFFFFFF);
            g.face(o.getUUID(), o.getName().getString(), Math.round(px) - 5, Math.round(pz) - 5, 10);
        }
        // waypoints
        List<Waypoints.Point> wps = Waypoints.all();
        for (Waypoints.Point w : wps) {
            float px = sx(w.x() + 0.5), pz = sz(w.z() + 0.5);
            if (px < -20 || pz < -20 || px > G.W + 20 || pz > G.H + 20) continue;
            int col = 0xFF000000 | Waypoints.COLORS[Math.max(0, Math.min(Waypoints.COLORS.length - 1, w.color()))];
            pin(g, Math.round(px), Math.round(pz), col, w.name().isEmpty() ? "?" : w.name().substring(0, 1).toUpperCase());
            if (zoomShown >= 0.9f) g.center(g.ellipsize(w.name(), 70, 0.45f), px, pz + 4, 0xFF000000, 0.45f);
            final Waypoints.Point fw = w;
            hit(Math.round(px) - 7, Math.round(pz) - 16, 14, 18, () -> { picked = fw; newAt = null; });
        }
        // you: an arrow pointing where you look
        float yaw = mc.player.getYRot();
        arrow(g, sx(mc.player.getX()), sz(mc.player.getZ()), yaw);

        // a waypoint about to be made
        if (newAt != null) pin(g, Math.round(sx(newAt[0] + 0.5)), Math.round(sz(newAt[2] + 0.5)), 0xFF000000 | Waypoints.COLORS[newColor], "+");

        // top: coordinates and where the waypoints go
        g.round(8, App.STATUS + 4, G.W - 16, 26, 10, 0xF2FFFFFF);
        String coords = "X " + mc.player.getBlockX() + "   Y " + mc.player.getBlockY() + "   Z " + mc.player.getBlockZ();
        g.text(coords, 16, App.STATUS + 8, 0xFF000000, 0.6f);
        String dim = WorldMap.dimension();
        String place = dim.endsWith("the_nether") ? "The Nether" : dim.endsWith("the_end") ? "The End" : "Overworld";
        String linked = Waypoints.xaeroInstalled() ? (Waypoints.xaero() ? " · Xaero's Minimap linked" : " · Xaero not ready") : "";
        g.text(place + linked, 16, App.STATUS + 19, 0xFF6E6E73, 0.45f);

        // right side: zoom and recentre
        int bx = G.W - 26, by = G.H / 2 - 44;
        g.round(bx, by, 20, 40, 10, 0xF2FFFFFF);
        g.center("+", bx + 10, by + 3, 0xFF000000, 1f);
        g.fill(bx + 4, by + 20, 12, 1, 0xFFDDDDDD);
        g.center("-", bx + 10, by + 22, 0xFF000000, 1f);
        hit(bx, by, 20, 20, () -> zoom = Math.min(ZOOMS.length - 1, zoom + 1));
        hit(bx, by + 20, 20, 20, () -> zoom = Math.max(0, zoom - 1));
        g.circle(bx + 10, by + 58, 10, 0xF2FFFFFF);
        g.circle(bx + 10, by + 58, 4, follow ? Theme.BLUE : 0xFF8E8E93);
        hit(bx, by + 48, 20, 20, () -> follow = true);

        // bottom: waypoints list button and hint
        int ly = G.H - 40;
        g.round(8, ly, G.W - 16, 24, 12, 0xF2FFFFFF);
        g.text("Waypoints (" + wps.size() + ")", 16, ly + 8, Theme.BLUE, 0.6f);
        g.right("Tap the map to add one", G.W - 16, ly + 9, 0xFF8E8E93, 0.45f);
        hit(8, ly, G.W / 2, 24, () -> { listOpen = true; newAt = null; picked = null; });

        if (listOpen) drawList(g, wps);
        if (newAt != null) drawNew(g);
        else if (picked != null) drawPicked(g);
    }

    /** a map pin: a coloured drop with a letter */
    private static void pin(G g, int x, int y, int col, String letter) {
        g.circle(x, y - 9, 6, 0xFFFFFFFF);
        g.circle(x, y - 9, 5, col);
        g.fill(x - 1, y - 4, 2, 4, col);
        int lum = ((col >> 16 & 255) * 3 + (col >> 8 & 255) * 6 + (col & 255)) / 10;
        g.center(letter, x, y - 12, lum > 150 ? 0xFF000000 : 0xFFFFFFFF, 0.45f);
    }

    /** a blue arrow turned the way you face */
    private static void arrow(G g, float x, float y, float yaw) {
        var pose = g.g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.rotate((float) Math.toRadians(yaw + 180));
        g.circle(0, 0, 7, 0xFFFFFFFF);
        g.circle(0, 0, 6, Theme.BLUE);
        // the point
        for (int i = 0; i < 5; i++) g.fill(-i, -10 + i * 2, i * 2 + 1, 2, 0xFFFFFFFF);
        pose.popMatrix();
    }

    private void drawNew(G g) {
        int h = 92, y = G.H - h - 46;
        g.round(8, y, G.W - 16, h, 14, 0xF8FFFFFF);
        hit(8, y, G.W - 16, h, () -> {});
        g.text("New waypoint", 16, y + 7, 0xFF000000, 0.7f);
        g.right("X " + newAt[0] + "  Y " + newAt[1] + "  Z " + newAt[2], G.W - 16, y + 8, 0xFF8E8E93, 0.45f);
        g.round(14, y + 20, G.W - 28, 18, 9, 0xFFEFEFF4);
        nameField.render(g, 20, y + 20, G.W - 40, 18, 0.6f);
        // colours
        int[] pick = {12, 6, 14, 10, 11, 9, 13, 15};
        for (int i = 0; i < pick.length; i++) {
            int cx = 22 + i * 18, cy = y + 52;
            if (pick[i] == newColor) g.circle(cx, cy, 8, 0xFF000000);
            g.circle(cx, cy, 6, 0xFF000000 | Waypoints.COLORS[pick[i]]);
            final int c = pick[i];
            hit(cx - 8, cy - 8, 16, 16, () -> newColor = c);
        }
        button(g, "Cancel", 14, y + 66, 60, 18, 0xFFEFEFF4, 0xFF000000, () -> { newAt = null; nameField.focused = false; });
        button(g, "Save", G.W - 74, y + 66, 60, 18, Theme.BLUE, 0xFFFFFFFF, this::saveNew);
    }

    private void saveNew() {
        if (newAt == null) return;
        boolean ok = Waypoints.add(nameField.text, newAt[0], newAt[1], newAt[2], newColor);
        dev.phonemod.phone.Phone.get().notify("Maps", ok ? (Waypoints.xaero() ? "Waypoint added to Xaero's Minimap" : "Waypoint saved") : "Couldn't add the waypoint", null, "maps", null);
        Sounds.play(Sounds.TAP, 1.3f, 0.4f);
        newAt = null;
        nameField.focused = false;
    }

    private void drawPicked(G g) {
        Minecraft mc = Minecraft.getInstance();
        Waypoints.Point w = picked;
        int h = 66, y = G.H - h - 46;
        g.round(8, y, G.W - 16, h, 14, 0xF8FFFFFF);
        hit(8, y, G.W - 16, h, () -> {});
        g.circle(24, y + 14, 6, 0xFF000000 | Waypoints.COLORS[Math.max(0, Math.min(19, w.color()))]);
        g.text(g.ellipsize(w.name(), G.W - 60, 0.7f), 36, y + 10, 0xFF000000, 0.7f);
        double d = mc.player == null ? 0 : Math.sqrt(Math.pow(mc.player.getX() - w.x(), 2) + Math.pow(mc.player.getZ() - w.z(), 2));
        g.text("X " + w.x() + "  Y " + w.y() + "  Z " + w.z() + "   ·   " + Math.round(d) + " blocks away", 16, y + 24, 0xFF8E8E93, 0.45f);
        button(g, "Show", 14, y + 40, 60, 18, 0xFFEFEFF4, 0xFF000000, () -> { follow = false; viewX = w.x(); viewZ = w.z(); picked = null; });
        button(g, "Delete", G.W - 74, y + 40, 60, 18, 0xFFFF3B30, 0xFFFFFFFF, () -> { Waypoints.remove(w); picked = null; });
    }

    private void drawList(G g, List<Waypoints.Point> wps) {
        Minecraft mc = Minecraft.getInstance();
        g.fill(0, 0, G.W, G.H, 0x66000000);
        int top = App.STATUS + 40, h = G.H - top - 10;
        g.round(8, top, G.W - 16, h, 14, 0xF8FFFFFF);
        hit(0, 0, G.W, G.H, () -> listOpen = false);
        hit(8, top, G.W - 16, h, () -> {});
        g.text("Waypoints", 16, top + 8, 0xFF000000, 0.8f);
        g.right("Done", G.W - 16, top + 9, Theme.BLUE, 0.6f);
        hit(G.W - 50, top, 42, 22, () -> listOpen = false);
        int y = top + 26;
        if (wps.isEmpty()) g.center("No waypoints here yet. Tap the map to add one.", G.W / 2f, y + 10, 0xFF8E8E93, 0.5f);
        List<Waypoints.Point> sorted = new java.util.ArrayList<>(wps);
        if (mc.player != null) sorted.sort(java.util.Comparator.comparingDouble(w -> Math.pow(mc.player.getX() - w.x(), 2) + Math.pow(mc.player.getZ() - w.z(), 2)));
        for (Waypoints.Point w : sorted) {
            if (y > top + h - 26) break;
            g.circle(22, y + 9, 5, 0xFF000000 | Waypoints.COLORS[Math.max(0, Math.min(19, w.color()))]);
            g.text(g.ellipsize(w.name(), G.W - 100, 0.62f), 34, y + 5, 0xFF000000, 0.62f);
            double d = mc.player == null ? 0 : Math.sqrt(Math.pow(mc.player.getX() - w.x(), 2) + Math.pow(mc.player.getZ() - w.z(), 2));
            g.right(Math.round(d) + " m", G.W - 18, y + 6, 0xFF8E8E93, 0.5f);
            final Waypoints.Point fw = w;
            hit(8, y, G.W - 16, 20, () -> { listOpen = false; follow = false; viewX = fw.x(); viewZ = fw.z(); picked = fw; });
            y += 22;
        }
    }

    // ---------- touch ----------

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        nameField.click(x, y);
        pressX = lastX = x;
        pressY = lastY = y;
        dragging = false;
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (listOpen || newAt != null) return super.mouseDragged(x, y, dx, dy);
        if (!dragging && Math.abs(x - pressX) + Math.abs(y - pressY) > 4) { dragging = true; cancelPress(); }
        if (dragging) {
            follow = false;
            viewX -= (x - lastX) / scale();
            viewZ -= (y - lastY) / scale();
        }
        lastX = x;
        lastY = y;
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (dragging) { dragging = false; return true; }
        boolean handled = super.mouseReleased(x, y, button);
        // a tap on empty map: a new waypoint there
        if (!handled && !listOpen && newAt == null && picked == null && y > App.STATUS + 34 && y < G.H - 44) {
            int bx = (int) Math.floor(wx(x)), bz = (int) Math.floor(wz(y));
            int h = WorldMap.height(bx, bz);
            if (h == Integer.MIN_VALUE) h = Minecraft.getInstance().player == null ? 64 : Minecraft.getInstance().player.getBlockY();
            newAt = new int[]{bx, h + 1, bz};
            nameField.text = "";
            nameField.focused = true;
            return true;
        }
        if (!handled && picked != null && y < G.H - 112) picked = null;
        return handled;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        zoom = Math.max(0, Math.min(ZOOMS.length - 1, zoom + (amount > 0 ? 1 : -1)));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int mods) { return nameField.key(key, mods); }

    @Override
    public boolean charTyped(char c) { return nameField.chr(c); }

    /** test hook: a waypoint where you stand */
    public void testAdd(String name) {
        var p = Minecraft.getInstance().player;
        if (p != null) Waypoints.add(name, p.getBlockX() + 20, p.getBlockY(), p.getBlockZ() - 15, 6);
    }
}
