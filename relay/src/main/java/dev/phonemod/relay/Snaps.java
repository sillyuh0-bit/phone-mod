package dev.phonemod.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Snapcraft: snaps between contacts. A snap is a photo or short video (uploaded as media first)
 * that the other phone can open once, plus 24-hour stories and streaks.
 * Kept in relay-data/snaps.json; the pictures themselves live with the other media.
 *
 * From phones: s_send, s_open, s_shot, s_inbox, s_stories, s_story_seen
 * To phones:   s_new, s_opened, s_shot, s_inbox, s_stories, s_sent
 */
public final class Snaps {
    public static final class Snap {
        public String id, from, name, kind, media, cap;
        public int secs;
        public long ts;
    }

    /** what I sent, so my chat list can say Delivered / Opened / Screenshot */
    public static final class Sent {
        public String id, to, kind;
        public long ts;
        public boolean opened, shot;
    }

    public static final class StoryItem {
        public String id, kind, media, cap;
        public long ts;
        public Set<String> seen = new HashSet<>();
    }

    /**
     * Like Snapchat: you both have to snap each other within every 24 hours. Each new day of that
     * adds one; miss a window and it's gone.
     */
    public static final class Streak {
        public int count;
        /** when each side last sent a snap; when the last back-and-forth completed; when it last went up */
        public long aTs, bTs, doneTs, incTs;
        // from 1.15.0 (day based), read once to carry streaks over
        public long day, lastComplete = -10;
        public boolean aSent, bSent;
    }

    private static final long WINDOW = 24 * 3600_000L, NEXT_DAY = 20 * 3600_000L;

    public static final class Data {
        /** recipient -> snaps waiting to be opened */
        public Map<String, List<Snap>> inbox = new HashMap<>();
        /** sender -> recent snaps they sent */
        public Map<String, List<Sent>> sent = new HashMap<>();
        /** owner -> story items */
        public Map<String, List<StoryItem>> stories = new HashMap<>();
        public Map<String, String> names = new HashMap<>();
        /** "a|b" (a < b) -> streak */
        public Map<String, Streak> streaks = new HashMap<>();
    }

    private static final Gson GSON = new GsonBuilder().create();
    private static final long STORY_MS = 24 * 3600_000L, KEEP_MS = 30L * 24 * 3600_000L;
    private final RelayServer relay;
    private final Path file;
    private Data data = new Data();

    Snaps(RelayServer relay, Path dataDir) {
        this.relay = relay;
        this.file = dataDir.resolve("snaps.json");
        try {
            if (Files.exists(file)) {
                Data d = GSON.fromJson(Files.readString(file), Data.class);
                if (d != null) data = d;
            }
        } catch (Exception e) {
            System.err.println("[relay] snaps.json unreadable: " + e);
            try { Files.copy(file, file.resolveSibling("snaps.json.broken-" + System.currentTimeMillis())); } catch (Exception ignored) {}
            try {
                Data d = GSON.fromJson(Files.readString(relay.backup.file("relay-data/snaps.json")), Data.class);
                if (d != null) data = d;
            } catch (Exception ignored) {}
        }
        if (data.inbox == null) data.inbox = new HashMap<>();
        if (data.sent == null) data.sent = new HashMap<>();
        if (data.stories == null) data.stories = new HashMap<>();
        if (data.names == null) data.names = new HashMap<>();
        if (data.streaks == null) data.streaks = new HashMap<>();
    }

    public static boolean handles(String type) {
        return switch (type) {
            case "s_send", "s_open", "s_shot", "s_inbox", "s_stories", "s_story_seen" -> true;
            default -> false;
        };
    }

    private synchronized void save() {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling("snaps.json.tmp");
            Files.writeString(tmp, GSON.toJson(data));
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) { System.err.println("[relay] snaps save failed: " + e); }
    }

    synchronized void handle(Conn c, Frames.Frame f) {
        if (c.uuid == null) return;
        data.names.put(c.uuid, c.name);
        prune();
        switch (f.type()) {
            case "s_send" -> send(c, f);
            case "s_open" -> open(c, f.str("id"));
            case "s_shot" -> shot(c, f);
            case "s_inbox" -> c.send(inbox(c.uuid), null);
            case "s_stories" -> c.send(stories(c.uuid), null);
            case "s_story_seen" -> storySeen(c, f);
            default -> {}
        }
    }

    // ---------- sending ----------

    private void send(Conn c, Frames.Frame f) {
        JsonObject j = f.json();
        String kind = "video".equals(f.str("kind")) ? "video" : "photo";
        String media = f.str("media");
        if (media == null || media.isBlank()) return;
        String cap = j.has("cap") ? f.str("cap") : "";
        if (cap.length() > 80) cap = cap.substring(0, 80);
        int secs = j.has("secs") ? Math.max(1, Math.min(60, j.get("secs").getAsInt())) : 5;
        int delivered = 0;
        if (j.has("to")) {
            for (JsonElement e : j.getAsJsonArray("to")) {
                String to = e.getAsString();
                if (to.equals(c.uuid) || !relay.store.areContacts(c.uuid, to)) continue;
                Snap s = new Snap();
                s.id = UUID.randomUUID().toString();
                s.from = c.uuid;
                s.name = c.name;
                s.kind = kind;
                s.media = media;
                s.cap = cap;
                s.secs = secs;
                s.ts = System.currentTimeMillis();
                List<Snap> box = data.inbox.computeIfAbsent(to, k -> new ArrayList<>());
                box.add(s);
                while (box.size() > 100) box.remove(0);
                Sent st = new Sent();
                st.id = s.id;
                st.to = to;
                st.kind = kind;
                st.ts = s.ts;
                List<Sent> mine = data.sent.computeIfAbsent(c.uuid, k -> new ArrayList<>());
                mine.add(st);
                while (mine.size() > 200) mine.remove(0);
                streakSend(c.uuid, to);
                JsonObject n = Conn.msg("s_new");
                n.add("snap", GSON.toJsonTree(s));
                n.addProperty("streak", streak(c.uuid, to));
                n.addProperty("left", streakLeft(c.uuid, to));
                relay.send(to, n, null);
                delivered++;
            }
        }
        if (j.has("story") && j.get("story").getAsBoolean()) {
            StoryItem it = new StoryItem();
            it.id = UUID.randomUUID().toString();
            it.kind = kind;
            it.media = media;
            it.cap = cap;
            it.ts = System.currentTimeMillis();
            List<StoryItem> mine = data.stories.computeIfAbsent(c.uuid, k -> new ArrayList<>());
            mine.add(it);
            while (mine.size() > 30) mine.remove(0);
        }
        save();
        JsonObject r = Conn.msg("s_sent");
        r.addProperty("count", delivered);
        if (j.has("cid")) r.addProperty("cid", f.str("cid"));
        c.send(r, null);
        c.send(inbox(c.uuid), null);
    }

    private void open(Conn c, String id) {
        if (id == null) return;
        List<Snap> box = data.inbox.getOrDefault(c.uuid, new ArrayList<>());
        Snap found = null;
        for (Snap s : box) if (s.id.equals(id)) { found = s; break; }
        if (found == null) return;
        box.remove(found);
        for (Sent st : data.sent.getOrDefault(found.from, List.of())) if (st.id.equals(id)) st.opened = true;
        save();
        JsonObject o = Conn.msg("s_opened");
        o.addProperty("id", id);
        o.addProperty("by", c.uuid);
        o.addProperty("name", c.name);
        relay.send(found.from, o, null);
    }

    /** a screenshot of a snap or a story: the owner hears about it */
    private void shot(Conn c, Frames.Frame f) {
        String owner = f.str("owner");
        if (owner == null || owner.equals(c.uuid)) return;
        String id = f.str("id");
        if (id != null) for (Sent st : data.sent.getOrDefault(owner, List.of())) if (st.id.equals(id)) st.shot = true;
        save();
        JsonObject o = Conn.msg("s_shot");
        o.addProperty("by", c.uuid);
        o.addProperty("name", c.name);
        o.addProperty("story", f.json().has("story") && f.json().get("story").getAsBoolean());
        relay.send(owner, o, null);
    }

    private void storySeen(Conn c, Frames.Frame f) {
        String owner = f.str("owner"), id = f.str("id");
        if (owner == null || id == null) return;
        for (StoryItem it : data.stories.getOrDefault(owner, List.of())) if (it.id.equals(id)) it.seen.add(c.uuid);
        save();
    }

    // ---------- lists ----------

    /** my chat list: every contact with what's going on between us */
    private JsonObject inbox(String me) {
        JsonObject o = Conn.msg("s_inbox");
        JsonArray snaps = new JsonArray();
        for (Snap s : data.inbox.getOrDefault(me, List.of())) snaps.add(GSON.toJsonTree(s));
        o.add("snaps", snaps);
        JsonArray sent = new JsonArray();
        List<Sent> mine = data.sent.getOrDefault(me, List.of());
        // only the newest to each friend matters for the list
        Map<String, Sent> last = new LinkedHashMap<>();
        for (Sent st : mine) last.put(st.to, st);
        for (Sent st : last.values()) sent.add(GSON.toJsonTree(st));
        o.add("sent", sent);
        JsonObject streaks = new JsonObject(), left = new JsonObject();
        for (String other : relay.store.contacts(me)) {
            int n = streak(me, other);
            if (n > 0) {
                streaks.addProperty(other, n);
                left.addProperty(other, streakLeft(me, other));
            }
        }
        o.add("streaks", streaks);
        o.add("streakLeft", left);
        return o;
    }

    private JsonObject stories(String me) {
        JsonObject o = Conn.msg("s_stories");
        JsonArray arr = new JsonArray();
        List<String> who = new ArrayList<>();
        who.add(me);
        who.addAll(relay.store.contacts(me));
        for (String u : who) {
            List<StoryItem> items = data.stories.get(u);
            if (items == null || items.isEmpty()) continue;
            JsonObject s = new JsonObject();
            s.addProperty("uuid", u);
            s.addProperty("name", data.names.getOrDefault(u, "?"));
            JsonArray list = new JsonArray();
            boolean unseen = false;
            for (StoryItem it : items) {
                JsonObject i = new JsonObject();
                i.addProperty("id", it.id);
                i.addProperty("kind", it.kind);
                i.addProperty("media", it.media);
                i.addProperty("cap", it.cap);
                i.addProperty("ts", it.ts);
                if (u.equals(me)) i.addProperty("views", it.seen.size());
                if (!it.seen.contains(me)) unseen = true;
                list.add(i);
            }
            s.add("items", list);
            s.addProperty("unseen", unseen && !u.equals(me));
            arr.add(s);
        }
        o.add("stories", arr);
        return o;
    }

    // ---------- streaks: both send a snap each day ----------

    private static long today() { return System.currentTimeMillis() / 86_400_000L; }

    private static String key(String a, String b) { return a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a; }

    private static void migrate(Streak s) {
        if (s.doneTs == 0 && s.count > 0 && s.lastComplete > 0) {
            s.doneTs = (s.lastComplete + 1) * 86_400_000L - 1;
            s.incTs = s.doneTs;
        }
    }

    private void streakSend(String from, String to) {
        String k = key(from, to);
        Streak s = data.streaks.computeIfAbsent(k, x -> new Streak());
        migrate(s);
        long now = System.currentTimeMillis();
        if (k.startsWith(from + "|")) s.aTs = now; else s.bTs = now;
        if (s.count > 0 && now - s.doneTs > WINDOW) s.count = 0; // the window ran out
        if (s.aTs > s.doneTs && s.bTs > s.doneTs) {
            // both snapped since the last time: a new day of the streak (at most one a day)
            if (s.count == 0 || now - s.incTs >= NEXT_DAY) { s.count++; s.incTs = now; }
            s.doneTs = now;
        }
    }

    private int streak(String a, String b) {
        Streak s = data.streaks.get(key(a, b));
        if (s == null) return 0;
        migrate(s);
        return System.currentTimeMillis() - s.doneTs <= WINDOW ? s.count : 0;
    }

    /** ms until the streak ends if nobody snaps (0 when there's none) */
    private long streakLeft(String a, String b) {
        Streak s = data.streaks.get(key(a, b));
        if (s == null || streak(a, b) == 0) return 0;
        return Math.max(0, s.doneTs + WINDOW - System.currentTimeMillis());
    }

    private void prune() {
        long now = System.currentTimeMillis();
        for (List<StoryItem> l : data.stories.values()) l.removeIf(it -> now - it.ts > STORY_MS);
        data.stories.values().removeIf(List::isEmpty);
        for (List<Snap> l : data.inbox.values()) l.removeIf(s -> now - s.ts > KEEP_MS);
    }
}
