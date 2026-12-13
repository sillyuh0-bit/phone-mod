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
                loaded = true;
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
