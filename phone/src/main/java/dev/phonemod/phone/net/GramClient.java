package dev.phonemod.phone.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** The phone's side of Gram (the photo-sharing app): talks to the relay and keeps what it sent. */
public final class GramClient {
    public static final class Post {
        public String id, by, name, cap;
        public long ts;
        public boolean story, liked;
        public int likes, comments;
        /** a video post: its media id and length */
        public String video;
        public long vms;
        /** how many photos (swipe through them when more than one) */
        public int pics = 1;
        public List<String[]> last = new ArrayList<>();     // name, text
        public List<Comment> all;                           // every comment (when opened)
        /** the comment the post's owner pinned to the top, or null */
        public String pinned;
    }

    /** a comment: likes, and the comment it replies to (null for a top one) */
    public static final class Comment {
        public String id, name, text, by, replyTo;
        public long ts;
        public int likes;
        public boolean liked;
    }

    public static final class Profile {
        public String uuid, name;
        public int followers, following;
        public boolean isFollowing, followsYou;
        public String bio = "";
        public List<Post> posts = new ArrayList<>();
        public List<Highlight> highlights = new ArrayList<>();
    }

    public static final class Highlight {
        public String id, title;
        public List<Post> items = new ArrayList<>();
    }

    /** a like, comment, follow or share someone did to you */
    public record Act(String kind, String from, String name, String postId, String text, long ts, boolean followBack) {}

    public static final List<Act> activity = new ArrayList<>();
    /** likes / comments / follows that came in since you last looked at Activity */
    public static int unreadActivity;
    public static boolean activityLoaded;

    public static void loadActivity() { send(RelayClient.msg("g_activity"), null); unreadActivity = 0; }

    public static void setBio(String text) {
        JsonObject o = RelayClient.msg("g_bio"); o.addProperty("text", text); send(o, null);
        Profile p = profiles.get(Net.me());
        if (p != null) p.bio = text;
    }

    public static void addHighlight(Post p, String title) {
        JsonObject o = RelayClient.msg("g_hl_add"); o.addProperty("id", p.id); o.addProperty("title", title); send(o, null);
    }

    public static void deleteHighlight(String id) {
        JsonObject o = RelayClient.msg("g_hl_del"); o.addProperty("id", id); send(o, null);
    }

    /** sends a post to someone as a message (it shows as a card in their chat) */
    public static void share(Post p, String to) {
        Net.sendText(to, link(p.id));
        JsonObject o = RelayClient.msg("g_share"); o.addProperty("id", p.id); send(o, null);
    }

    public static String link(String postId) { return "instacraft://post/" + postId; }

    /** the post id in a shared-post message, or null */
    public static String sharedId(String text) {
        if (text == null || !text.startsWith("instacraft://post/")) return null;
        String id = text.substring("instacraft://post/".length()).trim();
        return id.matches("[0-9a-zA-Z-]{8,64}") ? id : null;
    }

    /** a post by id, asking the relay for it when we don't have it yet */
    public static Post byId(String id) {
        Post p = posts.get(id);
        if (p == null && asked.add("post:" + id)) {
            JsonObject o = RelayClient.msg("g_post_get"); o.addProperty("id", id); send(o, null);
        }
        return p;
    }

    public static final class StoryUser {
        public String uuid, name;
        public List<Post> items = new ArrayList<>();
    }

    public static final List<Post> following = new ArrayList<>(), everyone = new ArrayList<>();
    public static final List<StoryUser> stories = new ArrayList<>();
    public static final Map<String, Profile> profiles = new HashMap<>();
    public static final Map<String, Post> posts = new HashMap<>();
    public static List<String[]> searchResults = new ArrayList<>(); // uuid, name
    public static long feedAt;
    /** a post was just made (the app goes back to the feed) */
    public static boolean justPosted;
    private static final Map<String, DynImage> IMAGES = new HashMap<>();
    private static final Set<String> asked = new HashSet<>();

    private GramClient() {}

    private static boolean send(JsonObject o, byte[] data) { return RelayClient.get().send(o, data); }

    public static void refresh() {
        JsonObject a = RelayClient.msg("g_feed"); a.addProperty("tab", "following"); send(a, null);
        JsonObject b = RelayClient.msg("g_feed"); b.addProperty("tab", "all"); send(b, null);
        send(RelayClient.msg("g_stories"), null);
        feedAt = System.currentTimeMillis();
    }

    /** when each profile was last asked for (to show "couldn't load" if no answer comes) */
    public static final Map<String, Long> profileAsked = new HashMap<>();

    public static void profile(String uuid) {
        profileAsked.put(uuid, System.currentTimeMillis());
        JsonObject o = RelayClient.msg("g_profile"); o.addProperty("uuid", uuid); send(o, null);
    }

    public static void follow(String uuid, boolean on) {
        Profile p = profiles.get(uuid);
        if (p != null) { p.isFollowing = on; p.followers += on ? 1 : -1; }
        JsonObject o = RelayClient.msg("g_follow"); o.addProperty("uuid", uuid); o.addProperty("on", on); send(o, null);
    }

    public static void like(Post p, boolean on) {
        if (p.liked != on) { p.liked = on; p.likes += on ? 1 : -1; }
        JsonObject o = RelayClient.msg("g_like"); o.addProperty("id", p.id); o.addProperty("on", on); send(o, null);
    }

    public static void comment(Post p, String text) { comment(p, text, null); }

    /** a comment, or a reply to one (replyTo = that comment's id) */
    public static void comment(Post p, String text, String replyTo) {
        JsonObject o = RelayClient.msg("g_comment"); o.addProperty("id", p.id); o.addProperty("text", text);
        if (replyTo != null) o.addProperty("reply", replyTo);
        send(o, null);
    }

    public static void likeComment(Post p, Comment c, boolean on) {
        if (c.liked != on) { c.liked = on; c.likes += on ? 1 : -1; }
        JsonObject o = RelayClient.msg("g_clike"); o.addProperty("id", p.id); o.addProperty("cid", c.id); o.addProperty("on", on); send(o, null);
    }

    /** the post's owner pins a comment to the top (null unpins) */
    public static void pinComment(Post p, Comment c) {
        p.pinned = c == null ? null : c.id;
        JsonObject o = RelayClient.msg("g_cpin"); o.addProperty("id", p.id);
        if (c != null) o.addProperty("cid", c.id);
        send(o, null);
    }

    public static void open(Post p) {
        JsonObject o = RelayClient.msg("g_post_get"); o.addProperty("id", p.id); send(o, null);
    }

    public static void delete(Post p) {
        JsonObject o = RelayClient.msg("g_delete"); o.addProperty("id", p.id); send(o, null);
        following.removeIf(x -> x.id.equals(p.id));
        everyone.removeIf(x -> x.id.equals(p.id));
        for (Profile pr : profiles.values()) pr.posts.removeIf(x -> x.id.equals(p.id));
    }

    public static void search(String q) {
        JsonObject o = RelayClient.msg("g_search"); o.addProperty("q", q); send(o, null);
    }

    /** uploading a video post: 0..1, or -1 when not */
    public static float uploading = -1;

    /** posts a photo or video from the camera roll (or a story) */
    public static void post(Path photo, String caption, boolean story) { post(photo, caption, story, 0); }

    public static void post(Path photo, String caption, boolean story, int filter) {
        if (dev.phonemod.phone.media.Video.isVideo(photo)) { postVideo(photo, caption, story); return; }
        Images.WORKER.submit(() -> {
            try {
                Images.Pixels px = dev.phonemod.phone.media.Filters.apply(Images.pixels(Images.fit(Images.decode(Files.readAllBytes(photo)), 720)), filter);
                byte[] jpg = Images.jpeg(Images.fromPixels(px.argb(), px.w(), px.h()), 0.85f);
                Minecraft.getInstance().execute(() -> {
                    JsonObject o = RelayClient.msg("g_post");
                    o.addProperty("cap", caption == null ? "" : caption);
                    o.addProperty("story", story);
                    if (!send(o, jpg)) Phone.get().notify("Instacraft", "Not posted: no connection", null, "gram", null);
                });
            } catch (Exception e) {
                System.err.println("[phone] gram post failed: " + e);
            }
        });
    }

    private static void postVideo(Path video, String caption, boolean story) {
        uploading = 0.05f;
        Images.WORKER.submit(() -> {
            try {
                byte[] jpg = Images.jpeg(Images.fit(Images.decode(dev.phonemod.phone.media.Video.poster(video)), 720), 0.85f);
                long ms = dev.phonemod.phone.media.Video.readDuration(video);
                Minecraft.getInstance().execute(() -> MediaClient.upload(video, (id, err) -> {
                    uploading = -1;
                    if (id == null) { Phone.get().notify("Instacraft", "Not posted: " + (err == null ? "no connection" : err), null, "gram", null); return; }
                    JsonObject o = RelayClient.msg("g_post");
                    o.addProperty("cap", caption == null ? "" : caption);
                    o.addProperty("story", story);
                    o.addProperty("video", id);
                    o.addProperty("vms", ms);
                    send(o, jpg);
                }));
            } catch (Exception e) {
                uploading = -1;
                System.err.println("[phone] video post failed: " + e);
            }
        });
    }

    /** every video post anyone made (newest first), for Reels */
    public static List<Post> reels() {
        List<Post> out = new ArrayList<>();
        for (Post p : everyone) if (p.video != null) out.add(p);
        return out;
    }

    /** a post's picture (asks the relay for it the first time) */
    public static DynImage image(String id) { return image(id, 0); }

    /** one photo of a carousel post */
    public static DynImage image(String id, int idx) {
        String key = idx > 0 ? id + "#" + idx : id;
        DynImage img = IMAGES.get(key);
        if (img != null && img.ready()) return img;
        if (asked.add(key)) {
            JsonObject o = RelayClient.msg("g_img"); o.addProperty("id", id);
            if (idx > 0) o.addProperty("idx", idx);
            send(o, null);
        }
        return null;
    }

    /** posts several photos as one swipeable post, with a filter on all of them */
    public static void postMulti(List<Path> photos, String caption, int filter) {
        uploading = 0.3f;
        Images.WORKER.submit(() -> {
            try {
                java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
                JsonArray sizes = new JsonArray();
                for (Path ph : photos) {
                    Images.Pixels px = Images.pixels(Images.fit(Images.decode(Files.readAllBytes(ph)), photos.size() > 1 ? 640 : 720));
                    px = dev.phonemod.phone.media.Filters.apply(px, filter);
                    byte[] jpg = Images.jpeg(Images.fromPixels(px.argb(), px.w(), px.h()), photos.size() > 1 ? 0.8f : 0.85f);
                    all.writeBytes(jpg);
                    sizes.add(jpg.length);
                }
                byte[] b = all.toByteArray();
                Minecraft.getInstance().execute(() -> {
                    uploading = -1;
                    JsonObject o = RelayClient.msg("g_post");
                    o.addProperty("cap", caption == null ? "" : caption);
                    o.addProperty("story", false);
                    if (photos.size() > 1) o.add("sizes", sizes);
                    if (!send(o, b)) Phone.get().notify("Instacraft", "Not posted: no connection", null, "gram", null);
                });
            } catch (Exception e) {
                uploading = -1;
                System.err.println("[phone] gram post failed: " + e);
            }
        });
    }

    // ---------- from the relay ----------

    public static void handle(com.google.gson.JsonObject j, byte[] data, String type) {
        switch (type) {
            case "g_feed" -> {
                List<Post> list = "all".equals(str(j, "tab")) ? everyone : following;
                list.clear();
                for (JsonElement e : j.getAsJsonArray("posts")) list.add(post(e.getAsJsonObject()));
            }
            case "g_stories" -> {
                stories.clear();
                for (JsonElement e : j.getAsJsonArray("users")) {
                    JsonObject u = e.getAsJsonObject();
                    StoryUser s = new StoryUser();
                    s.uuid = str(u, "uuid");
                    s.name = str(u, "name");
                    for (JsonElement it : u.getAsJsonArray("items")) s.items.add(post(it.getAsJsonObject()));
                    stories.add(s);
                }
            }
            case "g_profile" -> {
                Profile p = new Profile();
                p.uuid = str(j, "uuid");
                p.name = str(j, "name");
                p.followers = j.get("followers").getAsInt();
                p.following = j.get("following").getAsInt();
                p.isFollowing = j.get("isFollowing").getAsBoolean();
                p.followsYou = j.get("followsYou").getAsBoolean();
                p.bio = j.has("bio") ? j.get("bio").getAsString() : "";
                if (j.has("highlights")) for (JsonElement e : j.getAsJsonArray("highlights")) {
                    JsonObject h = e.getAsJsonObject();
                    Highlight hl = new Highlight();
                    hl.id = str(h, "id");
                    hl.title = str(h, "title");
                    for (JsonElement it : h.getAsJsonArray("items")) hl.items.add(post(it.getAsJsonObject()));
                    p.highlights.add(hl);
                }
                for (JsonElement e : j.getAsJsonArray("posts")) p.posts.add(post(e.getAsJsonObject()));
                profiles.put(p.uuid, p);
            }
            case "g_post" -> {
                Post p = post(j.getAsJsonObject("post"));
                JsonObject o = j.getAsJsonObject("post");
                if (o.has("allComments")) {
                    p.all = new ArrayList<>();
                    for (JsonElement e : o.getAsJsonArray("allComments")) {
                        JsonObject c = e.getAsJsonObject();
                        Comment cm = new Comment();
                        cm.id = str(c, "id");
                        cm.name = str(c, "name");
                        cm.text = str(c, "text");
                        cm.by = str(c, "by");
                        cm.replyTo = str(c, "replyTo");
                        cm.ts = c.has("ts") ? c.get("ts").getAsLong() : 0;
                        cm.likes = c.has("likes") ? c.get("likes").getAsInt() : 0;
                        cm.liked = c.has("liked") && c.get("liked").getAsBoolean();
                        p.all.add(cm);
                    }
                }
                // update the copies in the lists too
                for (List<Post> l : List.of(following, everyone)) for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(p.id)) l.set(i, p);
                for (Profile pr : profiles.values()) for (int i = 0; i < pr.posts.size(); i++) if (pr.posts.get(i).id.equals(p.id)) pr.posts.set(i, p);
            }
            case "g_posted" -> {
                Post p = post(j.getAsJsonObject("post"));
                justPosted = true;
                Phone.get().notify("Instacraft", p.story ? "Added to your story" : "Your post is up", null, "gram", null);
                refresh();
            }
            case "g_activity" -> {
                activity.clear();
                for (JsonElement e : j.getAsJsonArray("items")) {
                    JsonObject a = e.getAsJsonObject();
                    activity.add(new Act(str(a, "kind"), str(a, "from"), str(a, "name"), str(a, "id"), str(a, "text"),
                        a.get("ts").getAsLong(), a.has("followBack") && a.get("followBack").getAsBoolean()));
                }
                activityLoaded = true;
            }
            case "g_img" -> {
                String id = str(j, "id") + (j.has("idx") ? "#" + j.get("idx").getAsInt() : "");
                Images.WORKER.submit(() -> {
                    try {
                        Images.Pixels px = Images.pixels(Images.decode(data));
                        Minecraft.getInstance().execute(() -> {
                            DynImage img = IMAGES.computeIfAbsent(id, k -> new DynImage("gram_" + k.substring(0, 8), true));
                            img.set(px.argb(), px.w(), px.h());
                        });
                    } catch (Exception ignored) {}
                });
            }
            case "g_search" -> {
                List<String[]> r = new ArrayList<>();
                for (JsonElement e : j.getAsJsonArray("users")) {
                    JsonObject u = e.getAsJsonObject();
                    r.add(new String[]{str(u, "uuid"), str(u, "name")});
                }
                searchResults = r;
            }
            case "g_note" -> {
                String name = str(j, "name");
                String body = switch (String.valueOf(str(j, "kind"))) {
                    case "like" -> name + " liked your post.";
                    case "comment" -> name + " commented on your post.";
                    case "share" -> name + " shared your post.";
                    case "reply" -> name + " replied to your comment.";
                    case "clike" -> name + " liked your comment.";
                    case "cpin" -> name + " pinned your comment.";
                    default -> name + " started following you.";
                };
                UUID u = null;
                try { u = UUID.fromString(str(j, "from")); } catch (Exception ignored) {}
                unreadActivity++;
                Phone.get().notify("Instacraft", body, u, "gram", () -> Phone.get().open("gram"));
            }
            default -> {}
        }
    }

    private static Post post(JsonObject o) {
        Post p = new Post();
        p.id = str(o, "id");
        p.by = str(o, "by");
        p.name = str(o, "name");
        p.cap = str(o, "cap");
        p.ts = o.get("ts").getAsLong();
        p.pinned = str(o, "pinned");
        p.story = o.get("story").getAsBoolean();
        p.likes = o.get("likes").getAsInt();
        p.liked = o.get("liked").getAsBoolean();
        p.comments = o.get("comments").getAsInt();
        p.video = str(o, "video");
        p.vms = o.has("vms") ? o.get("vms").getAsLong() : 0;
        p.pics = o.has("pics") ? Math.max(1, o.get("pics").getAsInt()) : 1;
        if (o.has("last")) for (JsonElement e : o.getAsJsonArray("last")) {
            JsonObject c = e.getAsJsonObject();
            p.last.add(new String[]{str(c, "name"), str(c, "text")});
        }
        Post old = posts.get(p.id);
        if (old != null && p.all == null) p.all = old.all;
        posts.put(p.id, p);
        return p;
    }

    private static String str(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null; }

    // test hook: some posts without a relay
    public static void demo(String me, String myName, String other, String otherName) {
        following.clear();
        String[][] d = {{other, otherName, "sunset over the base 🌅"}, {me, myName, "first post!"}};
        long t = System.currentTimeMillis();
        for (int i = 0; i < d.length; i++) {
            Post p = new Post();
            p.id = "demo" + i + "-0000-0000"; p.by = d[i][0]; p.name = d[i][1]; p.cap = d[i][2]; p.ts = t - i * 3_600_000L;
            p.likes = 12 - i * 9; p.liked = i == 0; p.comments = 3 - i;
            p.last.add(new String[]{"Steve", "so good"});
            following.add(p);
            posts.put(p.id, p);
        }
        StoryUser s = new StoryUser(); s.uuid = other; s.name = otherName; s.items.add(following.get(0)); stories.clear(); stories.add(s);
        Profile pr = new Profile(); pr.uuid = me; pr.name = myName; pr.followers = 4; pr.following = 2; pr.posts.add(following.get(1));
        profiles.put(me, pr);
    }

    /** test hook: a picture for a demo post from a file */
    public static void demoImage(String id, Path file) {
        try {
            Images.Pixels px = Images.pixels(Images.decode(Files.readAllBytes(file)));
            DynImage img = IMAGES.computeIfAbsent(id, k -> new DynImage("gram_" + k.substring(0, 8), true));
            img.set(px.argb(), px.w(), px.h());
            asked.add(id);
        } catch (Exception ignored) {}
    }
}
