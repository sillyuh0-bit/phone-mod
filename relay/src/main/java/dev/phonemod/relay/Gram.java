package dev.phonemod.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Gram: the phones' photo-sharing app. Posts (a photo + caption) and 24-hour stories, likes,
 * comments and follows, kept in relay-data/gram.json with the pictures in relay-data/gram/.
 * Limits (relay.properties): gram-max-posts (per player), gram-max-mb (all pictures),
 * gram-cooldown-seconds (between posts). Admins: /phonerelay deletepost, clearposts, gramban.
 */
public final class Gram {
    public static final class Post {
        public String id, by, name, cap;
        public long ts;
        public boolean story;
        public int bytes;
        /** a video post: its media id (the picture is its first frame) */
        public String video;
        public long vms;
        /** how many photos (a carousel when more than 1) */
        public int pics = 1;
        /** a story kept in a highlight: it stays after its 24 hours (just not in Stories) */
        public boolean hl;
        /** the comment its owner pinned to the top */
        public String pinned;
        public Set<String> likes = new HashSet<>();
        public List<Comment> comments = new ArrayList<>();
    }

    public static final class Comment {
        public String by, name, text;
        public long ts;
        /** its own id (for likes and replies), the comment it answers, and who liked it */
        public String id, replyTo;
        public Set<String> likes = new HashSet<>();
    }

    /** something that happened to you: a like, comment, follow or share */
    public static final class Act {
        public String kind, from, name, id, text;
        public long ts;
    }

    public static final class Highlight {
        public String id, title;
        public List<String> items = new ArrayList<>();
    }

    public static final class Data {
        public Map<String, Post> posts = new LinkedHashMap<>();
        /** uuid -> what happened to them, newest last */
        public Map<String, List<Act>> activity = new HashMap<>();
        public Map<String, String> bios = new HashMap<>();
        public Map<String, List<Highlight>> highlights = new HashMap<>();
        /** who follows whom: uuid -> uuids they follow */
        public Map<String, Set<String>> following = new HashMap<>();
        /** players not allowed to post */
        public Set<String> banned = new HashSet<>();
    }

    private static final Gson GSON = new GsonBuilder().create();
    private static final long STORY_MS = 24 * 3600_000L;
    private final RelayServer relay;
    private final Path file, dir;
    private Data data = new Data();
    private boolean dirty;
    private final Map<String, Long> lastPost = new HashMap<>();
    final int maxPosts, maxMb, cooldownS;

    Gram(RelayServer relay, Path dataDir) {
        this.relay = relay;
        this.file = dataDir.resolve("gram.json");
        this.dir = dataDir.resolve("gram");
        maxPosts = Integer.parseInt(relay.config.getProperty("gram-max-posts", "100").trim());
        maxMb = Integer.parseInt(relay.config.getProperty("gram-max-mb", "500").trim());
        cooldownS = Integer.parseInt(relay.config.getProperty("gram-cooldown-seconds", "15").trim());
        try {
            if (Files.exists(file)) {
                Data d = GSON.fromJson(Files.readString(file), Data.class);
                if (d != null) data = d;
            }
        } catch (Exception e) {
            // never start over silently: keep the bad file, and take the backup's copy instead
            System.err.println("[relay] gram.json unreadable: " + e);
            try { Files.copy(file, file.resolveSibling("gram.json.broken-" + System.currentTimeMillis())); } catch (Exception ignored) {}
            try {
                Data d = GSON.fromJson(Files.readString(relay.backup.file("relay-data/gram.json")), Data.class);
                if (d != null) { data = d; System.out.println("[relay] gram: loaded the backup copy instead"); }
            } catch (Exception ignored) {}
        }
        if (data.posts == null) data.posts = new LinkedHashMap<>();
        if (data.following == null) data.following = new HashMap<>();
        if (data.banned == null) data.banned = new HashSet<>();
        if (data.activity == null) data.activity = new HashMap<>();
        if (data.bios == null) data.bios = new HashMap<>();
        if (data.highlights == null) data.highlights = new HashMap<>();
        for (Post p : data.posts.values()) {
            if (p.pics < 1) p.pics = 1;
            if (p.comments == null) p.comments = new ArrayList<>();
            for (Comment cm : p.comments) {
                if (cm.id == null) cm.id = UUID.randomUUID().toString();
                if (cm.likes == null) cm.likes = new HashSet<>();
            }
        }
    }

    public synchronized void save() {
        if (!dirty) return;
        dirty = false;
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling("gram.json.tmp");
            Files.writeString(tmp, GSON.toJson(data));
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) { System.err.println("[relay] gram save failed: " + e); dirty = true; }
    }

    private Path img(String id) { return dir.resolve(id.replaceAll("[^0-9a-zA-Z-]", "") + ".jpg"); }

    /** the k-th photo of a post (0 = the first) */
    private Path img(String id, int k) { return k <= 0 ? img(id) : dir.resolve(id.replaceAll("[^0-9a-zA-Z-]", "") + "_" + k + ".jpg"); }

    // ---------- requests from phones ----------

    synchronized void handle(Conn c, Frames.Frame f) {
        String me = c.uuid;
        expireStories();
        switch (f.type()) {
            case "g_post" -> post(c, f);
            case "g_feed" -> {
                boolean all = "all".equals(f.str("tab"));
                Set<String> follows = data.following.getOrDefault(me, Set.of());
                List<Post> list = new ArrayList<>();
                for (Post p : data.posts.values())
                    if (!p.story && (all || p.by.equals(me) || follows.contains(p.by))) list.add(p);
                list.sort((a, b) -> Long.compare(b.ts, a.ts));
                long before = f.json().has("before") ? f.json().get("before").getAsLong() : Long.MAX_VALUE;
                JsonArray arr = new JsonArray();
                for (Post p : list) { if (p.ts < before && arr.size() < 20) arr.add(meta(p, me)); }
                JsonObject o = Conn.msg("g_feed");
                o.addProperty("tab", all ? "all" : "following");
                o.add("posts", arr);
                c.send(o, null);
            }
            case "g_img" -> {
                String id = f.str("id");
                Post p = id == null ? null : data.posts.get(id);
                if (p == null) return;
                int k = f.json().has("idx") ? f.json().get("idx").getAsInt() : 0;
                byte[] b;
                try { b = Files.readAllBytes(img(id, Math.max(0, Math.min(p.pics - 1, k)))); } catch (Exception e) { return; }
                JsonObject o = Conn.msg("g_img");
                o.addProperty("id", id);
                if (k > 0) o.addProperty("idx", k);
                c.send(o, b);
            }
            case "g_like" -> {
                Post p = data.posts.get(String.valueOf(f.str("id")));
                if (p == null) return;
                boolean on = !f.json().has("on") || f.json().get("on").getAsBoolean();
                boolean changed = on ? p.likes.add(me) : p.likes.remove(me);
                dirty = true;
                sendPost(c, p);
                if (on && changed && !p.by.equals(me)) note(p.by, "like", c, p);
            }
            case "g_comment" -> {
                Post p = data.posts.get(String.valueOf(f.str("id")));
                String text = f.str("text");
                if (p == null || text == null || text.isBlank()) return;
                if (data.banned.contains(me)) { c.error("You can't comment on Gram."); return; }
                Comment cm = new Comment();
                cm.by = me; cm.name = c.name; cm.text = text.length() > 300 ? text.substring(0, 300) : text; cm.ts = System.currentTimeMillis();
                cm.id = UUID.randomUUID().toString();
                // a reply: always hangs under the first comment of its thread
                Comment parent = findComment(p, f.str("reply"));
                if (parent != null) cm.replyTo = parent.replyTo != null ? parent.replyTo : parent.id;
                p.comments.add(cm);
                while (p.comments.size() > 200) p.comments.remove(0);
                dirty = true;
                sendPost(c, p);
                if (!p.by.equals(me)) note(p.by, "comment", c, p);
                if (parent != null && !parent.by.equals(me)) note(parent.by, "reply", c, p);
            }
            case "g_clike" -> {
                Post p = data.posts.get(String.valueOf(f.str("id")));
                if (p == null) return;
                Comment cm = findComment(p, f.str("cid"));
                if (cm == null) return;
                boolean on = !f.json().has("on") || f.json().get("on").getAsBoolean();
                boolean changed = on ? cm.likes.add(me) : cm.likes.remove(me);
                dirty = true;
                sendPost(c, p);
                if (on && changed && !cm.by.equals(me)) note(cm.by, "clike", c, p, cm.text);
            }
            case "g_cpin" -> {
                Post p = data.posts.get(String.valueOf(f.str("id")));
                if (p == null || !p.by.equals(me)) return;
                Comment cm = findComment(p, f.str("cid"));
                p.pinned = cm == null ? null : cm.id;
                dirty = true;
                sendPost(c, p);
                if (cm != null && !cm.by.equals(me)) note(cm.by, "cpin", c, p, cm.text);
            }
            case "g_post_get" -> {
                Post p = data.posts.get(String.valueOf(f.str("id")));
                if (p != null) sendPost(c, p);
            }
            case "g_delete" -> {
                Post p = data.posts.get(String.valueOf(f.str("id")));
                if (p != null && p.by.equals(me)) remove(p.id);
            }
            case "g_follow" -> {
                String who = f.str("uuid");
                if (who == null || who.equals(me)) return;
                boolean on = !f.json().has("on") || f.json().get("on").getAsBoolean();
                Set<String> s = data.following.computeIfAbsent(me, k -> new HashSet<>());
                boolean changed = on ? s.add(who) : s.remove(who);
                dirty = true;
                if (on && changed) note(who, "follow", c, null);
                profile(c, who);
            }
            case "g_profile" -> { String who = f.str("uuid"); if (who != null) profile(c, who); }
            case "g_stories" -> {
                Set<String> follows = new HashSet<>(data.following.getOrDefault(me, Set.of()));
                follows.add(me);
                Map<String, JsonArray> by = new LinkedHashMap<>();
                List<Post> list = new ArrayList<>(data.posts.values());
                list.sort(Comparator.comparingLong(p -> p.ts));
                long nowS = System.currentTimeMillis();
                for (Post p : list) if (p.story && nowS - p.ts <= STORY_MS && follows.contains(p.by)) by.computeIfAbsent(p.by, k -> new JsonArray()).add(meta(p, me));
                JsonArray arr = new JsonArray();
                for (var e : by.entrySet()) {
                    JsonObject u = new JsonObject();
                    u.addProperty("uuid", e.getKey());
                    u.addProperty("name", relay.store.nameOf(e.getKey()));
                    u.add("items", e.getValue());
                    arr.add(u);
                }
                JsonObject o = Conn.msg("g_stories");
                o.add("users", arr);
                c.send(o, null);
            }
            case "g_activity" -> {
                List<Act> acts = data.activity.getOrDefault(me, List.of());
                JsonArray arr = new JsonArray();
                for (int i = acts.size() - 1; i >= 0; i--) {
                    Act a = acts.get(i);
                    JsonObject j = new JsonObject();
                    j.addProperty("kind", a.kind);
                    j.addProperty("from", a.from);
                    j.addProperty("name", a.name);
                    if (a.id != null && data.posts.containsKey(a.id)) j.addProperty("id", a.id);
                    if (a.text != null) j.addProperty("text", a.text);
                    j.addProperty("ts", a.ts);
                    j.addProperty("followBack", data.following.getOrDefault(me, Set.of()).contains(a.from));
                    arr.add(j);
                }
                JsonObject o = Conn.msg("g_activity");
                o.add("items", arr);
                c.send(o, null);
            }
            case "g_bio" -> {
                String t = f.str("text");
                if (t == null) t = "";
                t = t.replace('\n', ' ').trim();
                if (t.length() > 150) t = t.substring(0, 150);
                if (t.isEmpty()) data.bios.remove(me); else data.bios.put(me, t);
                dirty = true;
                profile(c, me);
            }
            case "g_hl_add" -> {
                Post p = data.posts.get(String.valueOf(f.str("id")));
                if (p == null || !p.by.equals(me) || !p.story) return;
                String title = f.str("title");
                title = title == null || title.isBlank() ? "Highlights" : title.trim();
                if (title.length() > 20) title = title.substring(0, 20);
                List<Highlight> mine = data.highlights.computeIfAbsent(me, k -> new ArrayList<>());
                Highlight h = null;
                for (Highlight x : mine) if (x.title.equalsIgnoreCase(title)) h = x;
                if (h == null) {
                    if (mine.size() >= 20) { c.error("You have too many highlights."); return; }
                    h = new Highlight();
                    h.id = UUID.randomUUID().toString();
                    h.title = title;
                    mine.add(h);
                }
                if (!h.items.contains(p.id) && h.items.size() < 50) h.items.add(p.id);
                p.hl = true;
                dirty = true;
                profile(c, me);
            }
            case "g_hl_del" -> {
                String hid = f.str("id");
                List<Highlight> mine = data.highlights.getOrDefault(me, new ArrayList<>());
                mine.removeIf(x -> x.id.equals(hid));
                // stories no longer in any highlight go when their 24 hours are up
                Set<String> kept = new HashSet<>();
                for (Highlight x : mine) kept.addAll(x.items);
                for (Post p : data.posts.values()) if (p.by.equals(me) && p.hl && !kept.contains(p.id)) p.hl = false;
                dirty = true;
                profile(c, me);
            }
            case "g_share" -> {
                // a post sent to someone in a message: tell the post's owner, like Instagram does
                Post p = data.posts.get(String.valueOf(f.str("id")));
                if (p != null && !p.by.equals(me)) note(p.by, "share", c, p);
            }
            case "g_search" -> {
                String q = String.valueOf(f.str("q")).toLowerCase(Locale.ROOT);
                JsonArray arr = new JsonArray();
                for (var e : relay.store.allNames().entrySet()) {
                    if (arr.size() >= 20) break;
                    if (!q.isEmpty() && e.getValue().toLowerCase(Locale.ROOT).contains(q)) {
                        JsonObject u = new JsonObject();
                        u.addProperty("uuid", e.getKey());
                        u.addProperty("name", e.getValue());
                        arr.add(u);
                    }
                }
                JsonObject o = Conn.msg("g_search");
                o.add("users", arr);
                c.send(o, null);
            }
            default -> {}
        }
        save();
    }

    private void post(Conn c, Frames.Frame f) {
        String me = c.uuid;
        byte[] b = f.data();
        if (data.banned.contains(me)) { c.error("You can't post on Gram."); return; }
        if (b == null || b.length == 0) return;
        if (b.length > relay.maxImageBytes * (f.json().has("sizes") ? 4 : 1)) { c.error("That photo is too big."); return; }
        long now = System.currentTimeMillis();
        Long last = lastPost.get(me);
        if (last != null && now - last < cooldownS * 1000L) { c.error("Wait a few seconds before posting again."); return; }
        lastPost.put(me, now);
        Post p = new Post();
        p.id = UUID.randomUUID().toString();
        p.by = me;
        p.name = c.name;
        String cap = f.str("cap");
        p.cap = cap == null ? "" : cap.length() > 500 ? cap.substring(0, 500) : cap;
        p.ts = now;
        p.story = f.json().has("story") && f.json().get("story").getAsBoolean();
        String vid = f.str("video");
        if (vid != null && relay.media.exists(vid)) {
            p.video = vid;
            p.vms = f.json().has("vms") ? f.json().get("vms").getAsLong() : 0;
        }
        // several photos come as one blob with their sizes listed
        List<byte[]> parts = new ArrayList<>();
        if (f.json().has("sizes") && p.video == null) {
            int off = 0;
            for (var e : f.json().getAsJsonArray("sizes")) {
                int n = e.getAsInt();
                if (n <= 0 || off + n > b.length || parts.size() >= 10) break;
                parts.add(Arrays.copyOfRange(b, off, off + n));
                off += n;
            }
        }
        if (parts.isEmpty()) parts.add(b);
        p.pics = parts.size();
        p.bytes = b.length;
        try {
            Files.createDirectories(dir);
            for (int k = 0; k < parts.size(); k++) Files.write(img(p.id, k), parts.get(k));
        } catch (Exception e) { c.error("Couldn't save that post."); return; }
        data.posts.put(p.id, p);
        // a player's oldest posts go when they have too many; the oldest of all when space runs out
        List<Post> mine = new ArrayList<>();
        for (Post x : data.posts.values()) if (x.by.equals(me) && !x.story) mine.add(x);
        mine.sort(Comparator.comparingLong(x -> x.ts));
        while (mine.size() > maxPosts) remove(mine.remove(0).id);
        long total = 0;
        for (Post x : data.posts.values()) total += x.bytes;
        Iterator<Post> it = new ArrayList<>(data.posts.values()).iterator();
        while (total > maxMb * 1024L * 1024L && it.hasNext()) { Post x = it.next(); total -= x.bytes; remove(x.id); }
        dirty = true;
        JsonObject ok = Conn.msg("g_posted");
        ok.add("post", meta(p, me));
        c.send(ok, null);
    }

    private void expireStories() {
        long now = System.currentTimeMillis();
        List<String> old = new ArrayList<>();
        for (Post p : data.posts.values()) if (p.story && !p.hl && now - p.ts > STORY_MS) old.add(p.id);
        for (String id : old) remove(id);
    }

    synchronized boolean remove(String id) {
        Post p = data.posts.remove(id);
        if (p == null) return false;
        if (p.video != null) relay.media.delete(p.video);
        for (int k = 0; k < Math.max(1, p.pics); k++) try { Files.deleteIfExists(img(id, k)); } catch (Exception ignored) {}
        for (List<Highlight> hs : data.highlights.values()) for (Highlight h : hs) h.items.remove(id);
        for (List<Highlight> hs : data.highlights.values()) hs.removeIf(h -> h.items.isEmpty());
        dirty = true;
        return true;
    }

    /** admin: removes every post by a player; returns how many */
    public synchronized int clear(String uuid) {
        int n = 0;
        for (Post p : new ArrayList<>(data.posts.values())) if (p.by.equals(uuid) && remove(p.id)) n++;
        save();
        return n;
    }

    public synchronized boolean deletePost(String id) { boolean r = remove(id); save(); return r; }

    public synchronized boolean toggleBan(String uuid) {
        boolean now = !data.banned.remove(uuid);
        if (now) data.banned.add(uuid);
        dirty = true;
        save();
        return now;
    }

    private void profile(Conn c, String who) {
        String me = c.uuid;
        int followers = 0;
        for (var e : data.following.entrySet()) if (e.getValue().contains(who)) followers++;
        JsonObject o = Conn.msg("g_profile");
        o.addProperty("uuid", who);
        o.addProperty("name", relay.store.nameOf(who));
        o.addProperty("followers", followers);
        o.addProperty("following", data.following.getOrDefault(who, Set.of()).size());
        o.addProperty("isFollowing", data.following.getOrDefault(me, Set.of()).contains(who));
        o.addProperty("followsYou", data.following.getOrDefault(who, Set.of()).contains(me));
        o.addProperty("bio", data.bios.getOrDefault(who, ""));
        JsonArray hls = new JsonArray();
        for (Highlight h : data.highlights.getOrDefault(who, List.of())) {
            JsonObject hj = new JsonObject();
            hj.addProperty("id", h.id);
            hj.addProperty("title", h.title);
            JsonArray items = new JsonArray();
            for (String pid : h.items) { Post hp = data.posts.get(pid); if (hp != null) items.add(meta(hp, me)); }
            if (items.isEmpty()) continue;
            hj.add("items", items);
            hls.add(hj);
        }
        o.add("highlights", hls);
        JsonArray arr = new JsonArray();
        List<Post> list = new ArrayList<>();
        for (Post p : data.posts.values()) if (p.by.equals(who) && !p.story) list.add(p);
        list.sort((a, b) -> Long.compare(b.ts, a.ts));
        for (Post p : list) arr.add(meta(p, me));
        o.add("posts", arr);
        c.send(o, null);
    }

    /** for /phonerelay whois: posts, followers, following */
    public synchronized int[] stats(String who) {
        int posts = 0, followers = 0;
        for (Post p : data.posts.values()) if (p.by.equals(who) && !p.story) posts++;
        for (var e : data.following.entrySet()) if (e.getValue().contains(who)) followers++;
        return new int[]{posts, followers, data.following.getOrDefault(who, Set.of()).size()};
    }

    private static Comment findComment(Post p, String id) {
        if (id == null) return null;
        for (Comment cm : p.comments) if (id.equals(cm.id)) return cm;
        return null;
    }

    private void sendPost(Conn c, Post p) {
        JsonObject o = Conn.msg("g_post");
        JsonObject m = meta(p, c.uuid);
        JsonArray cs = new JsonArray();
        for (Comment cm : p.comments) {
            JsonObject j = new JsonObject();
            j.addProperty("by", cm.by);
            j.addProperty("name", cm.name);
            j.addProperty("text", cm.text);
            j.addProperty("ts", cm.ts);
            j.addProperty("id", cm.id);
            if (cm.replyTo != null) j.addProperty("replyTo", cm.replyTo);
            j.addProperty("likes", cm.likes.size());
            j.addProperty("liked", cm.likes.contains(c.uuid));
            cs.add(j);
        }
        m.add("allComments", cs);
        o.add("post", m);
        c.send(o, null);
    }

    private JsonObject meta(Post p, String me) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.id);
        o.addProperty("by", p.by);
        o.addProperty("name", p.name);
        o.addProperty("cap", p.cap);
        o.addProperty("ts", p.ts);
        o.addProperty("story", p.story);
        if (p.pinned != null && findComment(p, p.pinned) != null) o.addProperty("pinned", p.pinned);
        if (p.video != null) { o.addProperty("video", p.video); o.addProperty("vms", p.vms); }
        if (p.pics > 1) o.addProperty("pics", p.pics);
        o.addProperty("likes", p.likes.size());
        o.addProperty("liked", p.likes.contains(me));
        o.addProperty("comments", p.comments.size());
        JsonArray last = new JsonArray();
        for (int i = Math.max(0, p.comments.size() - 2); i < p.comments.size(); i++) {
            Comment cm = p.comments.get(i);
            JsonObject j = new JsonObject();
            j.addProperty("name", cm.name);
            j.addProperty("text", cm.text);
            last.add(j);
        }
        o.add("last", last);
        return o;
    }

    /** tells someone (if they're online) about a like / comment / follow */
    private void note(String to, String kind, Conn from, Post p) { note(to, kind, from, p, null); }

    private void note(String to, String kind, Conn from, Post p, String about) {
        Act a = new Act();
        a.kind = kind;
        a.from = from.uuid;
        a.name = from.name;
        a.id = p == null ? null : p.id;
        a.ts = System.currentTimeMillis();
        if ((kind.equals("comment") || kind.equals("reply")) && p != null && !p.comments.isEmpty()) a.text = p.comments.get(p.comments.size() - 1).text;
        if (about != null) a.text = about;
        List<Act> acts = data.activity.computeIfAbsent(to, k -> new ArrayList<>());
        // a like taken back and given again doesn't pile up
        acts.removeIf(x -> x.kind.equals(kind) && x.from.equals(a.from) && Objects.equals(x.id, a.id) && Objects.equals(x.text, a.text) && !kind.equals("comment") && !kind.equals("reply"));
        acts.add(a);
        while (acts.size() > 100) acts.remove(0);
        dirty = true;
        Conn t = relay.online.get(to);
        if (t == null) return;
        JsonObject o = Conn.msg("g_note");
        o.addProperty("kind", kind);
        o.addProperty("from", from.uuid);
        o.addProperty("name", from.name);
        if (p != null) o.addProperty("id", p.id);
        t.send(o, null);
    }
}
