package dev.phonemod.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Roles shown next to people's names on every phone ("Content Creator", "Mod Creator"...), and the
 * server's Discord link for the Discord app. Set with /phonerelay role ... and /phonerelay discord ...
 * Kept in relay-data/roles.json (backed up with the rest).
 */
public final class Roles {
    static final class Role {
        String text;
        int color;
        Role(String text, int color) { this.text = text; this.color = color; }
    }
    static final class Data {
        Map<String, List<Role>> roles = new LinkedHashMap<>();
        String discord = "";
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final RelayServer relay;
    private final Path file;
    private Data data = new Data();

    Roles(RelayServer relay, Path dir) {
        this.relay = relay;
        this.file = dir.resolve("roles.json");
        try {
            if (Files.exists(file)) {
                Data d = GSON.fromJson(Files.readString(file), Data.class);
                if (d != null) data = d;
            }
        } catch (Exception e) {
            System.err.println("[relay] roles.json unreadable, kept as roles.json.broken: " + e);
            try { Files.copy(file, file.resolveSibling("roles.json.broken"), java.nio.file.StandardCopyOption.REPLACE_EXISTING); } catch (Exception ignored) {}
        }
        if (data.roles == null) data.roles = new LinkedHashMap<>();
        if (data.discord == null) data.discord = "";
    }

    private synchronized void save() {
        try {
            Path tmp = file.resolveSibling("roles.json.tmp");
            Files.writeString(tmp, GSON.toJson(data));
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) { System.err.println("[relay] roles save failed: " + e); }
    }

    /** a colour that fits the role's name, unless one was given (#RRGGBB) */
    public static int colorFor(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("owner")) return 0xFFFFB020;
        if (t.contains("admin")) return 0xFFED4245;
        if (t.contains("mod creator") || t.contains("developer") || t.contains("dev")) return 0xFF9B59F6;
        if (t.contains("content") || t.contains("creator") || t.contains("youtube") || t.contains("stream")) return 0xFFFF3B5C;
        if (t.contains("mod") || t.contains("staff") || t.contains("helper")) return 0xFF2ECC71;
        if (t.contains("vip") || t.contains("donor") || t.contains("booster")) return 0xFFF47FFF;
        if (t.contains("artist") || t.contains("builder")) return 0xFF1ABC9C;
        return 0xFF5865F2;
    }

    public synchronized boolean add(String uuid, String text, Integer color) {
        List<Role> list = data.roles.computeIfAbsent(uuid, k -> new ArrayList<>());
        for (Role r : list) if (r.text.equalsIgnoreCase(text)) {
            if (color != null) { r.color = color; save(); broadcast(uuid); return true; }
            return false;
        }
        if (list.size() >= 4) return false;
        list.add(new Role(text, color != null ? color : colorFor(text)));
        save();
        broadcast(uuid);
        return true;
    }

    public synchronized boolean remove(String uuid, String text) {
        List<Role> list = data.roles.get(uuid);
        if (list == null) return false;
        boolean gone = text == null ? !list.isEmpty() : list.removeIf(r -> r.text.equalsIgnoreCase(text));
        if (text == null) list.clear();
        if (list.isEmpty()) data.roles.remove(uuid);
        if (gone) { save(); broadcast(uuid); }
        return gone;
    }

    public synchronized Map<String, List<String>> list() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        data.roles.forEach((u, l) -> {
            List<String> names = new ArrayList<>();
            for (Role r : l) names.add(r.text);
            out.put(u, names);
        });
        return out;
    }

    public synchronized void setDiscord(String link) {
        data.discord = link == null ? "" : link.trim();
        save();
        JsonObject o = Conn.msg("roles");
        o.addProperty("discord", data.discord);
        o.addProperty("one", true);
        o.add("roles", new JsonObject());
        for (Conn c : relay.online.values()) c.send(o, null);
    }

    public synchronized String discord() { return data.discord; }

    private JsonArray json(List<Role> list) {
        JsonArray a = new JsonArray();
        if (list != null) for (Role r : list) {
            JsonObject j = new JsonObject();
            j.addProperty("n", r.text);
            j.addProperty("c", r.color);
            a.add(j);
        }
        return a;
    }

    /** everything, to a phone that just connected */
    synchronized void sendAll(Conn c) {
        JsonObject o = Conn.msg("roles");
        JsonObject all = new JsonObject();
        data.roles.forEach((u, l) -> all.add(u, json(l)));
        o.add("roles", all);
        o.addProperty("discord", data.discord);
        c.send(o, null);
    }

    /** one person's roles changed: tell every phone */
    private void broadcast(String uuid) {
        JsonObject o = Conn.msg("roles");
        o.addProperty("one", true);
        JsonObject one = new JsonObject();
        one.add(uuid, json(data.roles.get(uuid)));
        o.add("roles", one);
        for (Conn c : relay.online.values()) c.send(o, null);
    }
}
