package dev.phonemod.phone.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.phonemod.phone.ui.G;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Roles the server owner gives people ("Content Creator", "Mod Creator"...), shown as little tags next
 * to their name in Contacts, Messages, Instacraft and Snapcraft. They come from the relay.
 */
public final class Roles {
    public record Role(String text, int color) {}

    private static final Map<String, List<Role>> ROLES = new ConcurrentHashMap<>();
    /** the server's Discord invite, set by the relay (may be empty) */
    public static volatile String discord = "";

    private Roles() {}

    /** {"t":"roles","roles":{uuid:[{"n":..,"c":..}]},"discord":".."} */
    public static void handle(Frames.Frame f) {
        JsonObject o = f.json();
        if (o.has("discord")) discord = o.get("discord").getAsString();
        if (!o.has("roles")) return;
        if (!o.has("one")) ROLES.clear();
        for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("roles").entrySet()) {
            List<Role> list = new ArrayList<>();
            for (JsonElement r : e.getValue().getAsJsonArray()) {
                JsonObject j = r.getAsJsonObject();
                list.add(new Role(j.get("n").getAsString(), j.has("c") ? j.get("c").getAsInt() : 0xFF5865F2));
            }
            if (list.isEmpty()) ROLES.remove(e.getKey()); else ROLES.put(e.getKey(), list);
        }
    }

    public static List<Role> of(String uuid) {
        if (uuid == null) return List.of();
        return ROLES.getOrDefault(uuid, List.of());
    }

    public static List<Role> of(java.util.UUID uuid) { return uuid == null ? List.of() : of(uuid.toString()); }

    /** for tests */
    public static void put(String uuid, String text, int color) {
        ROLES.computeIfAbsent(uuid, k -> new ArrayList<>()).add(new Role(text, color));
    }

    /**
     * Draws someone's role tags starting at x, lined up with text of `size` drawn at y.
     * @return how wide they were (0 if they have none), to move whatever comes after
     */
    public static float draw(G g, String uuid, float x, float y, float size) {
        return draw(g, uuid, x, y, size, Integer.MAX_VALUE);
    }

    /** the same, but stops before going past maxX (a "+2" shows how many didn't fit) */
    public static float draw(G g, String uuid, float x, float y, float size, int maxX) {
        List<Role> list = of(uuid);
        if (list.isEmpty()) return 0;
        float ts = Math.max(0.42f, size * 0.72f);
        int h = Math.max(7, Math.round(10 * ts + 2));
        int ty = Math.round(y + (size * 9 - h) / 2f);
        float cx = x + 3;
        for (int i = 0; i < list.size(); i++) {
            Role r = list.get(i);
            int w = Math.round(g.width(r.text(), ts, true)) + 6;
            if (cx + w > maxX) {
                int left = list.size() - i;
                if (i > 0 && cx + 12 <= maxX) g.text("+" + left, cx, y + (size - ts) * 4, 0xFF8E8E93, ts);
                break;
            }
            g.round(Math.round(cx), ty, w, h, Math.min(4, h / 2), r.color());
            g.bold(r.text(), cx + 3, ty + (h - ts * 9) / 2f + 0.5f, textOn(r.color()), ts);
            cx += w + 2;
        }
        return cx - x;
    }

    /** the tags centred on cx (contact pages) */
    public static void drawCentered(G g, String uuid, float cx, float y, float size) {
        List<Role> list = of(uuid);
        if (list.isEmpty()) return;
        float ts = Math.max(0.42f, size * 0.72f), w = -2;
        for (Role r : list) w += Math.round(g.width(r.text(), ts, true)) + 6 + 2;
        draw(g, uuid, cx - w / 2f - 3, y, size);
    }

    /** white on dark colours, black on light ones */
    private static int textOn(int c) {
        int lum = ((c >> 16 & 255) * 299 + (c >> 8 & 255) * 587 + (c & 255) * 114) / 1000;
        return lum > 170 ? 0xFF000000 : 0xFFFFFFFF;
    }
}
