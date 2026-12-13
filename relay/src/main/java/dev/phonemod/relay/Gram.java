package dev.phonemod.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;

public final class Gram {
   private static final Gson GSON = new GsonBuilder().create();
   private static final long STORY_MS = 86400000L;
   private final RelayServer relay;
   private final Path file;
   private final Path dir;
   private Gram.Data data = new Gram.Data();
   private boolean dirty;
   private final Map<String, Long> lastPost = new HashMap<>();
   final int maxPosts;
   final int maxMb;
   final int cooldownS;

   Gram(RelayServer relay, Path dataDir) {
      this.relay = relay;
      this.file = dataDir.resolve("gram.json");
      this.dir = dataDir.resolve("gram");
      this.maxPosts = Integer.parseInt(relay.config.getProperty("gram-max-posts", "100").trim());
      this.maxMb = Integer.parseInt(relay.config.getProperty("gram-max-mb", "500").trim());
      this.cooldownS = Integer.parseInt(relay.config.getProperty("gram-cooldown-seconds", "15").trim());

      try {
         if (Files.exists(this.file)) {
            Gram.Data d = (Gram.Data)GSON.fromJson(Files.readString(this.file), Gram.Data.class);
            if (d != null) {
               this.data = d;
            }
         }
      } catch (Exception var4) {
         System.err.println("[relay] gram.json unreadable: " + var4);
      }

      if (this.data.posts == null) {
         this.data.posts = new LinkedHashMap<>();
      }

      if (this.data.following == null) {
         this.data.following = new HashMap<>();
      }

      if (this.data.banned == null) {
         this.data.banned = new HashSet<>();
      }
   }

   public synchronized void save() {
      if (this.dirty) {
         this.dirty = false;

         try {
            Files.createDirectories(this.file.toAbsolutePath().getParent());
            Path tmp = this.file.resolveSibling("gram.json.tmp");
            Files.writeString(tmp, GSON.toJson(this.data));
            Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING);
         } catch (Exception var2) {
            System.err.println("[relay] gram save failed: " + var2);
            this.dirty = true;
         }
      }
   }

   private Path img(String id) {
      return this.dir.resolve(id.replaceAll("[^0-9a-zA-Z-]", "") + ".jpg");
   }

   synchronized void handle(Conn c, Frames.Frame f) {
      String me = c.uuid;
      this.expireStories();
      String var4 = f.type();
      switch (var4) {
         case "g_post":
            this.post(c, f);
            break;
         case "g_feed":
            boolean all = "all".equals(f.str("tab"));
            Set<String> follows = this.data.following.getOrDefault(me, Set.of());
            List<Gram.Post> list = new ArrayList<>();

            for (Gram.Post pxxx : this.data.posts.values()) {
               if (!pxxx.story && (all || pxxx.by.equals(me) || follows.contains(pxxx.by))) {
                  list.add(pxxx);
               }
            }

            list.sort((a, b) -> Long.compare(b.ts, a.ts));
            long before = f.json().has("before") ? f.json().get("before").getAsLong() : Long.MAX_VALUE;
            JsonArray arr = new JsonArray();

            for (Gram.Post pxxxx : list) {
               if (pxxxx.ts < before && arr.size() < 20) {
                  arr.add(this.meta(pxxxx, me));
               }
            }

            JsonObject o = Conn.msg("g_feed");
            o.addProperty("tab", all ? "all" : "following");
            o.add("posts", arr);
            c.send(o, null);
            break;
         case "g_img":
            String id = f.str("id");
            Gram.Post pxx = id == null ? null : this.data.posts.get(id);
            if (pxx == null) {
               return;
            }

            byte[] b;
            try {
               b = Files.readAllBytes(this.img(id));
            } catch (Exception var14) {
               return;
            }

            JsonObject o = Conn.msg("g_img");
            o.addProperty("id", id);
            c.send(o, b);
            break;
         case "g_like":
            Gram.Post pxxxxx = this.data.posts.get(String.valueOf(f.str("id")));
            if (pxxxxx == null) {
               return;
            }

            boolean on = !f.json().has("on") || f.json().get("on").getAsBoolean();
            boolean changed = on ? pxxxxx.likes.add(me) : pxxxxx.likes.remove(me);
            this.dirty = true;
            this.sendPost(c, pxxxxx);
            if (on && changed && !pxxxxx.by.equals(me)) {
               this.note(pxxxxx.by, "like", c, pxxxxx);
            }
            break;
         case "g_comment":
            Gram.Post pxxxxxxx = this.data.posts.get(String.valueOf(f.str("id")));
            String text = f.str("text");
            if (pxxxxxxx == null || text == null || text.isBlank()) {
               return;
            }

            if (this.data.banned.contains(me)) {
               c.error("You can't comment on Gram.");
               return;
            }

            Gram.Comment cm = new Gram.Comment();
            cm.by = me;
            cm.name = c.name;
            cm.text = text.length() > 300 ? text.substring(0, 300) : text;
            cm.ts = System.currentTimeMillis();
            pxxxxxxx.comments.add(cm);

            while (pxxxxxxx.comments.size() > 200) {
               pxxxxxxx.comments.remove(0);
            }

            this.dirty = true;
            this.sendPost(c, pxxxxxxx);
            if (!pxxxxxxx.by.equals(me)) {
               this.note(pxxxxxxx.by, "comment", c, pxxxxxxx);
            }
            break;
         case "g_post_get":
            Gram.Post px = this.data.posts.get(String.valueOf(f.str("id")));
            if (px != null) {
               this.sendPost(c, px);
            }
            break;
         case "g_delete":
            Gram.Post p = this.data.posts.get(String.valueOf(f.str("id")));
            if (p != null && p.by.equals(me)) {
               this.remove(p.id);
            }
            break;
         case "g_follow":
            String whox = f.str("uuid");
            if (whox == null || whox.equals(me)) {
               return;
            }

            boolean on = !f.json().has("on") || f.json().get("on").getAsBoolean();
            Set<String> s = this.data.following.computeIfAbsent(me, k -> new HashSet<>());
            boolean changed = on ? s.add(whox) : s.remove(whox);
            this.dirty = true;
            if (on && changed) {
               this.note(whox, "follow", c, null);
            }

            this.profile(c, whox);
            break;
         case "g_profile":
            String who = f.str("uuid");
            if (who != null) {
               this.profile(c, who);
            }
            break;
         case "g_stories":
            Set<String> follows = new HashSet<>(this.data.following.getOrDefault(me, Set.of()));
            follows.add(me);
            Map<String, JsonArray> by = new LinkedHashMap<>();
            List<Gram.Post> list = new ArrayList<>(this.data.posts.values());
            list.sort(Comparator.comparingLong(pxxxxxx -> pxxxxxx.ts));

            for (Gram.Post pxxxxxx : list) {
               if (pxxxxxx.story && follows.contains(pxxxxxx.by)) {
                  by.computeIfAbsent(pxxxxxx.by, k -> new JsonArray()).add(this.meta(pxxxxxx, me));
               }
            }

            JsonArray arr = new JsonArray();

            for (Entry<String, JsonArray> e : by.entrySet()) {
               JsonObject u = new JsonObject();
               u.addProperty("uuid", e.getKey());
               u.addProperty("name", this.relay.store.nameOf(e.getKey()));
               u.add("items", (JsonElement)e.getValue());
               arr.add(u);
            }

            JsonObject o = Conn.msg("g_stories");
            o.add("users", arr);
            c.send(o, null);
            break;
         case "g_search":
            String q = String.valueOf(f.str("q")).toLowerCase(Locale.ROOT);
            JsonArray arr = new JsonArray();

            for (Entry<String, String> e : this.relay.store.allNames().entrySet()) {
               if (arr.size() >= 20) {
                  break;
               }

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

      this.save();
   }

   private void post(Conn c, Frames.Frame f) {
      String me = c.uuid;
      byte[] b = f.data();
      if (this.data.banned.contains(me)) {
         c.error("You can't post on Gram.");
      } else if (b != null && b.length != 0) {
         if (b.length > this.relay.maxImageBytes) {
            c.error("That photo is too big.");
         } else {
            long now = System.currentTimeMillis();
            Long last = this.lastPost.get(me);
            if (last != null && now - last < this.cooldownS * 1000L) {
               c.error("Wait a few seconds before posting again.");
            } else {
               this.lastPost.put(me, now);
               Gram.Post p = new Gram.Post();
               p.id = UUID.randomUUID().toString();
               p.by = me;
               p.name = c.name;
               String cap = f.str("cap");
               p.cap = cap == null ? "" : (cap.length() > 500 ? cap.substring(0, 500) : cap);
               p.ts = now;
               p.story = f.json().has("story") && f.json().get("story").getAsBoolean();
               String vid = f.str("video");
               if (vid != null && this.relay.media.exists(vid)) {
                  p.video = vid;
                  p.vms = f.json().has("vms") ? f.json().get("vms").getAsLong() : 0L;
               }

               p.bytes = b.length;

               try {
                  Files.createDirectories(this.dir);
                  Files.write(this.img(p.id), b);
               } catch (Exception var16) {
                  c.error("Couldn't save that post.");
                  return;
               }

               this.data.posts.put(p.id, p);
               List<Gram.Post> mine = new ArrayList<>();

               for (Gram.Post x : this.data.posts.values()) {
                  if (x.by.equals(me) && !x.story) {
                     mine.add(x);
                  }
               }

               mine.sort(Comparator.comparingLong(xx -> xx.ts));

               while (mine.size() > this.maxPosts) {
                  this.remove(mine.remove(0).id);
               }

               long total = 0L;

               for (Gram.Post xx : this.data.posts.values()) {
                  total += xx.bytes;
               }

               Iterator<Gram.Post> it = new ArrayList<>(this.data.posts.values()).iterator();

               while (total > this.maxMb * 1024L * 1024L && it.hasNext()) {
                  Gram.Post xx = it.next();
                  total -= xx.bytes;
                  this.remove(xx.id);
               }

               this.dirty = true;
               JsonObject ok = Conn.msg("g_posted");
               ok.add("post", this.meta(p, me));
               c.send(ok, null);
            }
         }
      }
   }

   private void expireStories() {
      long now = System.currentTimeMillis();
      List<String> old = new ArrayList<>();

      for (Gram.Post p : this.data.posts.values()) {
         if (p.story && now - p.ts > 86400000L) {
            old.add(p.id);
         }
      }

      for (String id : old) {
         this.remove(id);
      }
   }

   synchronized boolean remove(String id) {
      Gram.Post p = this.data.posts.remove(id);
      if (p == null) {
         return false;
      } else {
         if (p.video != null) {
            this.relay.media.delete(p.video);
         }

         try {
            Files.deleteIfExists(this.img(id));
         } catch (Exception var4) {
         }

         this.dirty = true;
         return true;
      }
   }

   public synchronized int clear(String uuid) {
      int n = 0;

      for (Gram.Post p : new ArrayList<>(this.data.posts.values())) {
         if (p.by.equals(uuid) && this.remove(p.id)) {
            n++;
         }
      }

      this.save();
      return n;
   }

   public synchronized boolean deletePost(String id) {
      boolean r = this.remove(id);
      this.save();
      return r;
   }

   public synchronized boolean toggleBan(String uuid) {
      boolean now = !this.data.banned.remove(uuid);
      if (now) {
         this.data.banned.add(uuid);
      }

      this.dirty = true;
      this.save();
      return now;
   }

   private void profile(Conn c, String who) {
      String me = c.uuid;
      int followers = 0;

      for (Entry<String, Set<String>> e : this.data.following.entrySet()) {
         if (e.getValue().contains(who)) {
            followers++;
         }
      }

      JsonObject o = Conn.msg("g_profile");
      o.addProperty("uuid", who);
      o.addProperty("name", this.relay.store.nameOf(who));
      o.addProperty("followers", followers);
      o.addProperty("following", this.data.following.getOrDefault(who, Set.of()).size());
      o.addProperty("isFollowing", this.data.following.getOrDefault(me, Set.of()).contains(who));
      o.addProperty("followsYou", this.data.following.getOrDefault(who, Set.of()).contains(me));
      JsonArray arr = new JsonArray();
      List<Gram.Post> list = new ArrayList<>();

      for (Gram.Post p : this.data.posts.values()) {
         if (p.by.equals(who) && !p.story) {
            list.add(p);
         }
      }

      list.sort((a, b) -> Long.compare(b.ts, a.ts));

      for (Gram.Post px : list) {
         arr.add(this.meta(px, me));
      }

      o.add("posts", arr);
      c.send(o, null);
   }

   private void sendPost(Conn c, Gram.Post p) {
      JsonObject o = Conn.msg("g_post");
      JsonObject m = this.meta(p, c.uuid);
      JsonArray cs = new JsonArray();

      for (Gram.Comment cm : p.comments) {
         JsonObject j = new JsonObject();
         j.addProperty("by", cm.by);
         j.addProperty("name", cm.name);
         j.addProperty("text", cm.text);
         j.addProperty("ts", cm.ts);
         cs.add(j);
      }

      m.add("allComments", cs);
      o.add("post", m);
      c.send(o, null);
   }

   private JsonObject meta(Gram.Post p, String me) {
      JsonObject o = new JsonObject();
      o.addProperty("id", p.id);
      o.addProperty("by", p.by);
      o.addProperty("name", p.name);
      o.addProperty("cap", p.cap);
      o.addProperty("ts", p.ts);
      o.addProperty("story", p.story);
      if (p.video != null) {
         o.addProperty("video", p.video);
         o.addProperty("vms", p.vms);
      }

      o.addProperty("likes", p.likes.size());
      o.addProperty("liked", p.likes.contains(me));
      o.addProperty("comments", p.comments.size());
      JsonArray last = new JsonArray();

      for (int i = Math.max(0, p.comments.size() - 2); i < p.comments.size(); i++) {
         Gram.Comment cm = p.comments.get(i);
         JsonObject j = new JsonObject();
         j.addProperty("name", cm.name);
         j.addProperty("text", cm.text);
         last.add(j);
      }

      o.add("last", last);
      return o;
   }

   private void note(String to, String kind, Conn from, Gram.Post p) {
      Conn t = this.relay.online.get(to);
      if (t != null) {
         JsonObject o = Conn.msg("g_note");
         o.addProperty("kind", kind);
         o.addProperty("from", from.uuid);
         o.addProperty("name", from.name);
         if (p != null) {
            o.addProperty("id", p.id);
         }

         t.send(o, null);
      }
   }

   public static final class Comment {
      public String by;
      public String name;
      public String text;
      public long ts;
   }

   public static final class Data {
      public Map<String, Gram.Post> posts = new LinkedHashMap<>();
      public Map<String, Set<String>> following = new HashMap<>();
      public Set<String> banned = new HashSet<>();
   }

   public static final class Post {
      public String id;
      public String by;
      public String name;
      public String cap;
      public long ts;
      public boolean story;
      public int bytes;
      public String video;
      public long vms;
      public Set<String> likes = new HashSet<>();
      public List<Gram.Comment> comments = new ArrayList<>();
   }
}
