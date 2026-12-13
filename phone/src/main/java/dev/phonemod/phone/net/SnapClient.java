package dev.phonemod.phone.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.phonemod.phone.Phone;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.*;

/** Snapcraft's side of the relay: snaps waiting for me, what I sent, streaks and stories. */
public final class SnapClient {
    public record Snap(String id, String from, String name, String kind, String media, String cap, int secs, long ts) {
        static Snap of(JsonObject o) {
            return new Snap(str(o, "id"), str(o, "from"), str(o, "name"), str(o, "kind"), str(o, "media"), str(o, "cap"),
                o.has("secs") ? o.get("secs").getAsInt() : 5, o.has("ts") ? o.get("ts").getAsLong() : 0);
        }
    }

    public record Sent(String id, String to, String kind, long ts, boolean opened, boolean shot) {}

    public record StoryItem(String id, String kind, String media, String cap, long ts, int views) {}

    public record Story(String uuid, String name, List<StoryItem> items, boolean unseen) {}

    /** snaps waiting for me, oldest first */
    public static final List<Snap> inbox = new ArrayList<>();
    /** the newest snap I sent to each friend */
    public static final Map<String, Sent> sent = new HashMap<>();
    public static final Map<String, Integer> streaks = new HashMap<>();
    /** when each streak's 24 hours run out (System.currentTimeMillis) */
    public static final Map<String, Long> streakEnds = new HashMap<>();
    /** a streak shows from this many days, like Snapchat */
    public static final int SHOW_FROM = 3;
    private static final long HOURGLASS = 4 * 3600_000L;
    private static final Set<String> warned = new HashSet<>();
    public static final List<Story> stories = new ArrayList<>();
    /** when each friend last did something (for ordering the chat list) */
    public static final Map<String, Long> activity = new HashMap<>();
    public static boolean loaded, storiesLoaded;
    /** sends in flight: label for the chat list */
    public static int sending;

    private SnapClient() {}

    private static String str(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : ""; }

    public static void refresh() {
        RelayClient.get().send(RelayClient.msg("s_inbox"), null);
        RelayClient.get().send(RelayClient.msg("s_stories"), null);
    }

    public static void handle(JsonObject j, String type) {
        switch (type) {
            case "s_inbox" -> {
                inbox.clear();
                for (JsonElement e : j.getAsJsonArray("snaps")) {
                    Snap s = Snap.of(e.getAsJsonObject());
                    inbox.add(s);
                    activity.merge(s.from(), s.ts(), Math::max);
                }
                sent.clear();
                for (JsonElement e : j.getAsJsonArray("sent")) {
                    JsonObject o = e.getAsJsonObject();
                    Sent s = new Sent(str(o, "id"), str(o, "to"), str(o, "kind"), o.get("ts").getAsLong(),
                        o.has("opened") && o.get("opened").getAsBoolean(), o.has("shot") && o.get("shot").getAsBoolean());
                    sent.put(s.to(), s);
                    activity.merge(s.to(), s.ts(), Math::max);
                }
                streaks.clear();
                for (var e : j.getAsJsonObject("streaks").entrySet()) streaks.put(e.getKey(), e.getValue().getAsInt());
                streakEnds.clear();
                if (j.has("streakLeft")) {
                    long now = System.currentTimeMillis();
                    for (var e : j.getAsJsonObject("streakLeft").entrySet()) streakEnds.put(e.getKey(), now + e.getValue().getAsLong());
                }
                loaded = true;
                streakNews();
            }
            case "s_stories" -> {
                stories.clear();
                for (JsonElement e : j.getAsJsonArray("stories")) {
                    JsonObject o = e.getAsJsonObject();
                    List<StoryItem> items = new ArrayList<>();
                    for (JsonElement i : o.getAsJsonArray("items")) {
                        JsonObject io = i.getAsJsonObject();
                        items.add(new StoryItem(str(io, "id"), str(io, "kind"), str(io, "media"), str(io, "cap"),
                            io.get("ts").getAsLong(), io.has("views") ? io.get("views").getAsInt() : 0));
                    }
                    stories.add(new Story(str(o, "uuid"), str(o, "name"), items, o.has("unseen") && o.get("unseen").getAsBoolean()));
                }
                storiesLoaded = true;
            }
            case "s_new" -> {
                Snap s = Snap.of(j.getAsJsonObject("snap"));
                inbox.add(s);
                activity.merge(s.from(), s.ts(), Math::max);
                if (j.has("streak")) streaks.put(s.from(), j.get("streak").getAsInt());
                if (j.has("left")) streakEnds.put(s.from(), System.currentTimeMillis() + j.get("left").getAsLong());
                MediaClient.get(s.media()); // start downloading so it opens right away
                Phone.get().notify(s.name(), "sent you a Snap", uuidOf(s.from()), "snap", () -> Phone.get().open("snap"));
            }
            case "s_opened" -> {
                String by = str(j, "by");
                Sent s = sent.get(by);
                if (s != null && s.id().equals(str(j, "id"))) sent.put(by, new Sent(s.id(), s.to(), s.kind(), s.ts(), true, s.shot()));
            }
            case "s_shot" -> {
                String by = str(j, "by");
                boolean story = j.has("story") && j.get("story").getAsBoolean();
                Sent s = sent.get(by);
                if (s != null && !story) sent.put(by, new Sent(s.id(), s.to(), s.kind(), s.ts(), s.opened(), true));
                Phone.get().notify(str(j, "name"), story ? "took a screenshot of your Story!" : "took a screenshot!", uuidOf(by), "snap", null);
            }
            case "s_sent" -> {
                sending = Math.max(0, sending - 1);
                RelayClient.get().send(RelayClient.msg("s_stories"), null);
            }
            default -> {}
        }
    }

    /** the hourglass: the streak ends within 4 hours unless someone snaps */
    public static boolean hourglass(String uuid) {
        int n = streaks.getOrDefault(uuid, 0);
        Long end = streakEnds.get(uuid);
        return n >= SHOW_FROM && end != null && end - System.currentTimeMillis() < HOURGLASS;
    }

    private static String nameOf(String uuid) {
        var p = dev.phonemod.phone.data.PhoneData.get().contacts.get(uuid);
        return p == null ? "a friend" : p.name;
    }

    /** streak milestones, a streak about to end, and one that ended: like Snapchat's alerts */
    private static void streakNews() {
        var known = dev.phonemod.phone.data.Settings.get().snapStreaks;
        boolean changed = false;
        Set<String> all = new HashSet<>(known.keySet());
        all.addAll(streaks.keySet());
        for (String u : all) {
            int was = known.getOrDefault(u, 0), now = streaks.getOrDefault(u, 0);
            if (was == now) {
                if (hourglass(u) && warned.add(u + ":" + streakEnds.get(u) / 600_000L))
                    Phone.get().notify("Snapcraft", "Your Snapstreak with " + nameOf(u) + " is about to end! Snap them now", uuidOf(u), "snap", null);
                continue;
            }
            if (now > was && now >= SHOW_FROM && (was < SHOW_FROM || now == 10 || now == 50 || now == 100 || now == 365 || now % 100 == 0))
                Phone.get().notify("Snapcraft", now + " day Snapstreak with " + nameOf(u) + "!", uuidOf(u), "snap", null);
            if (now == 0 && was >= SHOW_FROM)
                Phone.get().notify("Snapcraft", "Your " + was + " day Snapstreak with " + nameOf(u) + " ended", uuidOf(u), "snap", null);
            if (now == 0) known.remove(u); else known.put(u, now);
            changed = true;
        }
        if (changed) dev.phonemod.phone.data.Settings.get().save();
    }

    private static UUID uuidOf(String s) {
        try { return UUID.fromString(s); } catch (Exception e) { return null; }
    }

    /** uploads the picture or video, then sends it to these friends (and/or my story) */
    public static void send(Path file, boolean video, String cap, int secs, Collection<String> to, boolean story, java.util.function.Consumer<String> done) {
        sending++;
        MediaClient.upload(file, (id, err) -> {
            if (id == null) {
                sending = Math.max(0, sending - 1);
                done.accept(err == null ? "Couldn't send" : err);
                return;
            }
            JsonObject o = RelayClient.msg("s_send");
            o.addProperty("kind", video ? "video" : "photo");
            o.addProperty("media", id);
            o.addProperty("cap", cap);
            o.addProperty("secs", secs);
            JsonArray arr = new JsonArray();
            for (String u : to) arr.add(u);
            o.add("to", arr);
            o.addProperty("story", story);
            long now = System.currentTimeMillis();
            for (String u : to) activity.put(u, now);
            if (!RelayClient.get().send(o, null)) { sending = Math.max(0, sending - 1); done.accept("No connection"); return; }
            done.accept(null);
        });
    }

    public static void opened(Snap s) {
        inbox.remove(s);
        JsonObject o = RelayClient.msg("s_open");
        o.addProperty("id", s.id());
        RelayClient.get().send(o, null);
    }

    public static void screenshot(String owner, String id, boolean story) {
        JsonObject o = RelayClient.msg("s_shot");
        o.addProperty("owner", owner);
        if (id != null) o.addProperty("id", id);
        o.addProperty("story", story);
        RelayClient.get().send(o, null);
    }

    public static void storySeen(String owner, String id) {
        JsonObject o = RelayClient.msg("s_story_seen");
        o.addProperty("owner", owner);
        o.addProperty("id", id);
        RelayClient.get().send(o, null);
    }

    public static int unopened() { return inbox.size(); }

    static void clearOnDisconnect() { Minecraft.getInstance().execute(() -> loaded = false); }
}
