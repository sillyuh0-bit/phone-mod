package dev.phonemod.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class Games {
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
   private static final SecureRandom RNG = new SecureRandom();
   private static volatile RelayServer relay;
   private static volatile ScheduledExecutorService timer;
   private static Path boardFile;
   private static Map<String, Games.Run> best = new HashMap<>();
   private static long lastSubmitCheck;
   private static final Map<String, Long> lastSubmit = new HashMap<>();
   private static final Map<String, Games.Lobby> lobbies = new HashMap<>();
   private static final Games.Lobby SHIP = new Games.Lobby("sw_", "shipwrecked", "Shipwrecked");
   private static Path ratingFile;
   private static Map<String, Map<String, Games.Rating>> ratings = new HashMap<>();
   private static Path scoreFile;
   private static Map<String, Map<String, Map<String, Games.Score>>> scores = new HashMap<>();
   private static final Map<String, Long> lastScore = new HashMap<>();

   private Games() {
   }

   public static void welcome(JsonObject var0) {
      try {
         var0.addProperty("railrunners", 1);
         var0.addProperty("shipwrecked", 1);
         var0.addProperty("games", 1);
         var0.addProperty("boards", 1);
         var0.addProperty("rooms", 1);
      } catch (Throwable var2) {
      }
   }

   public static void handle(Object var0, Frames.Frame var1) {
      try {
         Conn var2 = (Conn)var0;
         if (var2.uuid == null) {
            return;
         }

         init(var2);
         String var3 = var1.type();
         if (var3 == null) {
            return;
         }

         if (var3.startsWith("rr_")) {
            board(var2, var1, var3);
         } else if (var3.startsWith("sw_")) {
            ship(var2, var1, var3);
         } else if (var3.startsWith("gm_")) {
            generic(var2, var1, var3);
         }
      } catch (Throwable var4) {
         System.out.println("[relay] games: " + var4);
      }
   }

   private static void init(Conn var0) throws Exception {
      if (relay == null) {
         synchronized (Games.class) {
            if (relay == null) {
               Field var2 = Conn.class.getDeclaredField("relay");
               var2.setAccessible(true);
               RelayServer var3 = (RelayServer)var2.get(var0);
               Field var4 = RelayServer.class.getDeclaredField("base");
               var4.setAccessible(true);
               Path var5 = (Path)var4.get(var3);
               boardFile = var5.resolve("games-railrunners.json");
               loadBoard();
               ratingFile = var5.resolve("games-ratings.json");
               loadRatings();
               scoreFile = var5.resolve("games-scores.json");
               loadScores();
               ScheduledExecutorService var6 = Executors.newSingleThreadScheduledExecutor(var0x -> {
                  Thread var1 = new Thread(var0x, "relay-games");
                  var1.setDaemon(true);
                  return var1;
               });
               var6.scheduleAtFixedRate(Games::tick, 3L, 3L, TimeUnit.SECONDS);
               timer = var6;
               relay = var3;
            }
         }
      }
   }

   private static void send(String var0, JsonObject var1) {
      relay.send(var0, var1, null);
   }

   private static boolean online(String var0) {
      return var0 != null && relay.online.containsKey(var0);
   }

   private static String name(String var0) {
      String var1 = relay.store.nameOf(var0);
      return var1 == null ? "Player" : var1;
   }

   private static synchronized void loadBoard() {
      try {
         if (Files.exists(boardFile)) {
            Map var0 = (Map)GSON.fromJson(Files.readString(boardFile, StandardCharsets.UTF_8), (new TypeToken<Map<String, Games.Run>>() {}).getType());
            if (var0 != null) {
               best = new HashMap<>(var0);
            }
         }
      } catch (Exception var1) {
         System.out.println("[relay] games: couldn't read " + boardFile + ": " + var1);
      }
   }

   private static synchronized void saveBoard() {
      try {
         Path var0 = boardFile.resolveSibling(boardFile.getFileName() + ".tmp");
         Files.writeString(var0, GSON.toJson(best), StandardCharsets.UTF_8);
         Files.move(var0, boardFile, StandardCopyOption.REPLACE_EXISTING);
      } catch (Exception var1) {
         System.out.println("[relay] games: couldn't save the board: " + var1);
      }
   }

   private static void board(Conn var0, Frames.Frame var1, String var2) {
      JsonObject var3 = var1.json();
      switch (var2) {
         case "rr_submit":
            int var16 = (int)num(var3, "dist");
            if (var16 <= 0 || var16 > 200000) {
               return;
            }

            synchronized (Games.class) {
               long var20 = System.currentTimeMillis();
               Long var21 = lastSubmit.get(var0.uuid);
               if (var21 != null && var20 - var21 < 3000L) {
                  return;
               }

               lastSubmit.put(var0.uuid, var20);
               Games.Run var11 = best.get(var0.uuid);
               if (var11 != null && var11.dist >= var16) {
                  if (var0.name != null) {
                     var11.name = var0.name;
                  }

                  return;
               }

               var11 = new Games.Run();
               var11.name = var0.name != null ? var0.name : name(var0.uuid);
               var11.dist = var16;
               var11.score = Math.max(0L, num(var3, "score"));
               var11.map = (int)Math.max(0L, Math.min(16L, num(var3, "map")));
               var11.day = num(var3, "day");
               best.put(var0.uuid, var11);
               saveBoard();
               break;
            }
         case "rr_top":
            ArrayList<Entry<String, Games.Run>> var6;
            synchronized (Games.class) {
               var6 = new ArrayList<>(best.entrySet());
            }

            var6.sort((var0x, var1x) -> Integer.compare(((Games.Run)var1x.getValue()).dist, ((Games.Run)var0x.getValue()).dist));
            JsonArray var17 = new JsonArray();

            for (int var8 = 0; var8 < Math.min(10, var6.size()); var8++) {
               Games.Run var9 = (Games.Run)((Entry)var6.get(var8)).getValue();
               JsonObject var10 = new JsonObject();
               var10.addProperty("uuid", (String)((Entry)var6.get(var8)).getKey());
               var10.addProperty("name", var9.name);
               var10.addProperty("dist", var9.dist);
               var10.addProperty("score", var9.score);
               var10.addProperty("map", var9.map);
               var10.addProperty("day", var9.day);
               var17.add(var10);
            }

            JsonObject var19 = Conn.msg("rr_top");
            var19.add("list", var17);
            var0.send(var19, null);
      }
   }

   private static String newId() {
      return Long.toHexString(RNG.nextLong() & Long.MAX_VALUE);
   }

   private static void ship(Conn var0, Frames.Frame var1, String var2) {
      synchronized (Games.class) {
         SHIP.handle(var0, var1.json(), var2.substring(3));
      }
   }

   private static void generic(Conn var0, Frames.Frame var1, String var2) {
      JsonObject var3 = var1.json();
      String var4 = str(var3, "game");
      if (var4 != null && var4.matches("[a-z0-9_]{2,24}") && !var4.equals("shipwrecked")) {
         synchronized (Games.class) {
            Games.Lobby var6 = lobbies.get("gm:" + var4);
            if (var6 == null) {
               if (lobbies.size() > 64) {
                  return;
               }

               String var7 = str(var3, "title");
               var6 = new Games.Lobby("gm_", var4, var7 != null && var7.length() <= 32 ? var7 : var4);
               lobbies.put("gm:" + var4, var6);
            }

            var6.handle(var0, var3, var2.substring(3));
         }
      }
   }

   private static Games.Rating rating(String var0, String var1) {
      return ratings.computeIfAbsent(var0, var0x -> new HashMap<>()).computeIfAbsent(var1, var1x -> {
         Games.Rating var2 = new Games.Rating();
         var2.name = name(var1);
         return var2;
      });
   }

   private static synchronized void loadRatings() {
      try {
         if (Files.exists(ratingFile)) {
            Map<String, Map<String, Games.Rating>> var0 = GSON.fromJson(
               Files.readString(ratingFile, StandardCharsets.UTF_8), (new TypeToken<Map<String, Map<String, Games.Rating>>>() {}).getType()
            );
            if (var0 != null) {
               ratings = new HashMap<>();
               var0.forEach((var0x, var1x) -> ratings.put(var0x, new HashMap<>(var1x)));
            }
         }
      } catch (Exception var1) {
         System.out.println("[relay] games: couldn't read " + ratingFile + ": " + var1);
      }
   }

   private static synchronized void saveRatings() {
      try {
         HashMap var0 = new HashMap();
         ratings.forEach((var1x, var2x) -> {
            HashMap var3 = new HashMap();
            var2x.forEach((var1xx, var2xx) -> {
               if (var2xx.w + var2xx.l > 0) {
                  var3.put(var1xx, var2xx);
               }
            });
            var0.put(var1x, var3);
         });
         Path var1 = ratingFile.resolveSibling(ratingFile.getFileName() + ".tmp");
         Files.writeString(var1, GSON.toJson(var0), StandardCharsets.UTF_8);
         Files.move(var1, ratingFile, StandardCopyOption.REPLACE_EXISTING);
      } catch (Exception var2) {
         System.out.println("[relay] games: couldn't save ratings: " + var2);
      }
   }

   private static void submitScore(String var0, String var1, String var2, String var3, long var4, boolean var6, int var7) {
      Map<String, Map<String, Games.Score>> var8 = scores.computeIfAbsent(var0, var0x -> new HashMap<>());
      if (var8.size() < 200 || var8.containsKey(var1)) {
         Map<String, Games.Score> var9 = var8.computeIfAbsent(var1, var0x -> new HashMap<>());
         Games.Score var10 = var9.get(var2);
         boolean var11 = var10 != null ? var10.lower : var6;
         if (var10 == null || (var11 ? var10.value > var4 : var10.value < var4)) {
            Games.Score var12 = new Games.Score();
            var12.name = var3;
            var12.value = var4;
            var12.extra = var7;
            var12.lower = var11;
            var12.at = System.currentTimeMillis();
            var9.put(var2, var12);
            saveScores();
         } else {
            var10.name = var3;
         }
      }
   }

   private static JsonObject topScores(Games.Lobby var0, String var1, String var2, String var3) {
      JsonObject var4 = var0.msg("top");
      var4.addProperty("board", var2);
      ArrayList<Entry<String, Games.Score>> var5 = new ArrayList<>(scores.getOrDefault(var1, Map.of()).getOrDefault(var2, Map.of()).entrySet());
      boolean var6 = var5.isEmpty() || var5.get(0).getValue().lower;
      var5.sort(
         (var1x, var2x) -> var6
            ? Long.compare(((Games.Score)var1x.getValue()).value, ((Games.Score)var2x.getValue()).value)
            : Long.compare(((Games.Score)var2x.getValue()).value, ((Games.Score)var1x.getValue()).value)
      );
      JsonArray var7 = new JsonArray();

      for (int var8 = 0; var8 < var5.size(); var8++) {
         Entry var9 = (Entry)var5.get(var8);
         if (((String)var9.getKey()).equals(var3)) {
            var4.addProperty("rank", var8 + 1);
            var4.addProperty("mine", ((Games.Score)var9.getValue()).value);
            var4.addProperty("mineExtra", ((Games.Score)var9.getValue()).extra);
         }

         if (var8 < 10) {
            JsonObject var10 = new JsonObject();
            var10.addProperty("uuid", (String)var9.getKey());
            var10.addProperty("name", ((Games.Score)var9.getValue()).name);
            var10.addProperty("value", ((Games.Score)var9.getValue()).value);
            var10.addProperty("extra", ((Games.Score)var9.getValue()).extra);
            var7.add(var10);
         }
      }

      var4.addProperty("players", var5.size());
      var4.add("list", var7);
      return var4;
   }

   private static synchronized void loadScores() {
      try {
         if (Files.exists(scoreFile)) {
            Map<String, Map<String, Map<String, Games.Score>>> var0 = GSON.fromJson(
               Files.readString(scoreFile, StandardCharsets.UTF_8), (new TypeToken<Map<String, Map<String, Map<String, Games.Score>>>>() {}).getType()
            );
            if (var0 != null) {
               scores = new HashMap<>();
               var0.forEach((var0x, var1x) -> {
                  HashMap<String, Map<String, Games.Score>> var2 = new HashMap<>();
                  var1x.forEach((var1xx, var2x) -> var2.put(var1xx, new HashMap<>(var2x)));
                  scores.put(var0x, var2);
               });
            }
         }
      } catch (Exception var1) {
         System.out.println("[relay] games: couldn't read " + scoreFile + ": " + var1);
      }
   }

   private static synchronized void saveScores() {
      try {
         Path var0 = scoreFile.resolveSibling(scoreFile.getFileName() + ".tmp");
         Files.writeString(var0, GSON.toJson(scores), StandardCharsets.UTF_8);
         Files.move(var0, scoreFile, StandardCopyOption.REPLACE_EXISTING);
      } catch (Exception var1) {
         System.out.println("[relay] games: couldn't save scores: " + var1);
      }
   }

   private static void tick() {
      try {
         synchronized (Games.class) {
            long var1 = System.currentTimeMillis();

            for (Games.Lobby var4 : lobbies.values()) {
               var4.tick(var1);
            }
         }
      } catch (Throwable var7) {
         System.out.println("[relay] games tick: " + var7);
      }
   }

   static String str(JsonObject var0, String var1) {
      try {
         return var0 != null && var0.has(var1) && !var0.get(var1).isJsonNull() ? var0.get(var1).getAsString() : null;
      } catch (Exception var3) {
         return null;
      }
   }

   static long num(JsonObject var0, String var1) {
      try {
         return var0 != null && var0.has(var1) ? var0.get(var1).getAsLong() : 0L;
      } catch (Exception var3) {
         return 0L;
      }
   }

   static boolean bool(JsonObject var0, String var1) {
      try {
         return var0 != null && var0.has(var1) && var0.get(var1).getAsBoolean();
      } catch (Exception var3) {
         return false;
      }
   }

   static Set<String> unused() {
      return new HashSet<>();
   }

   static {
      lobbies.put("sw", SHIP);
   }

   static final class Invite {
      final String id;
      final String from;
      final String to;
      final JsonObject settings;
      final long at = System.currentTimeMillis();

      Invite(String var1, String var2, String var3, JsonObject var4) {
         this.id = var1;
         this.from = var2;
         this.to = var3;
         this.settings = var4;
      }
   }

   static final class Lobby {
      final String pre;
      final String game;
      final String title;
      final String matchKey;
      final boolean generic;
      final Map<String, Long> playing = new HashMap<>();
      final Map<String, Games.Match> matches = new HashMap<>();
      final Map<String, String> inMatch = new HashMap<>();
      final Map<String, Games.Invite> invites = new LinkedHashMap<>();
      final List<Games.Queued> queue = new ArrayList<>();
      final Map<String, Games.Room> rooms = new LinkedHashMap<>();
      final Map<String, String> inRoom = new HashMap<>();

      Lobby(String var1, String var2, String var3) {
         this.pre = var1;
         this.game = var2;
         this.title = var3;
         this.generic = var1.equals("gm_");
         this.matchKey = this.generic ? "match" : "game";
      }

      JsonObject msg(String var1) {
         JsonObject var2 = Conn.msg(this.pre + var1);
         if (this.generic) {
            var2.addProperty("game", this.game);
         }

         return var2;
      }

      JsonObject settings(JsonObject var1) {
         if (!this.generic) {
            JsonObject var9 = new JsonObject();
            var9.addProperty("grid", (int)Math.max(8L, Math.min(12L, Games.num(var1, "grid") == 0L ? 10L : Games.num(var1, "grid"))));
            var9.addProperty("mode", (int)Math.max(0L, Math.min(1L, Games.num(var1, "mode"))));
            var9.addProperty("sea", (int)Math.max(0L, Math.min(5L, Games.num(var1, "sea"))));
            var9.addProperty("map", (int)Math.max(0L, Math.min(1L, Games.num(var1, "map"))));
            return var9;
         } else {
            JsonObject var2 = new JsonObject();

            try {
               JsonObject var3 = var1.has("settings") && var1.get("settings").isJsonObject() ? var1.getAsJsonObject("settings") : new JsonObject();
               int var4 = 0;

               for (Entry var6 : var3.entrySet()) {
                  if (var4 < 16 && ((String)var6.getKey()).length() <= 32 && ((JsonElement)var6.getValue()).isJsonPrimitive()) {
                     String var7 = ((JsonElement)var6.getValue()).getAsString();
                     if (var7.length() <= 64) {
                        var2.add((String)var6.getKey(), (JsonElement)var6.getValue());
                        var4++;
                     }
                  }
               }
            } catch (Exception var8) {
            }

            return var2;
         }
      }

      boolean same(JsonObject var1, JsonObject var2) {
         return this.generic
            ? Objects.equals(Games.str(var1, "key"), Games.str(var2, "key"))
            : Games.num(var1, "grid") == Games.num(var2, "grid") && Games.num(var1, "mode") == Games.num(var2, "mode");
      }

      void handle(Conn var1, JsonObject var2, String var3) {
         String var4 = var1.uuid;
         switch (var3) {
            case "here":
               if (Games.bool(var2, "on")) {
                  this.playing.put(var4, System.currentTimeMillis());
               } else {
                  this.playing.remove(var4);
                  this.unqueue(var4);
               }
               break;
            case "crew":
               JsonArray var29 = new JsonArray();

               for (String var52 : Games.relay.store.contacts(var4)) {
                  JsonObject var60 = new JsonObject();
                  var60.addProperty("uuid", var52);
                  var60.addProperty("name", Games.name(var52));
                  var60.addProperty("online", Games.online(var52));
                  var60.addProperty("playing", Games.online(var52) && this.playing.containsKey(var52));
                  var60.addProperty("busy", this.inMatch.containsKey(var52));
                  if (this.generic) {
                     var60.addProperty("rating", Games.rating(this.game, var52).r);
                  }

                  var29.add(var60);
               }

               JsonObject var42 = this.msg("crew");
               var42.add("list", var29);
               var1.send(var42, null);
               break;
            case "invite":
               String var28 = Games.str(var2, "to");
               if (var28 == null || var28.equals(var4)) {
                  return;
               }

               if (!Games.relay.store.areContacts(var4, var28)) {
                  this.err(var1, "Only your contacts can be invited.");
                  return;
               }

               if (!Games.online(var28) || !this.playing.containsKey(var28)) {
                  this.err(var1, Games.name(var28) + " doesn't have " + this.title + " open.");
                  return;
               }

               if (this.inMatch.containsKey(var28)) {
                  this.err(var1, Games.name(var28) + " is already in a match.");
                  return;
               }

               this.invites.values().removeIf(var1x -> var1x.from.equals(var4));
               Games.Invite var40 = new Games.Invite(Games.newId(), var4, var28, this.settings(var2));
               this.invites.put(var40.id, var40);
               JsonObject var51 = this.msg("invite");
               var51.addProperty("id", var40.id);
               var51.addProperty("from", var4);
               var51.addProperty("name", var1.name != null ? var1.name : Games.name(var4));
               var51.add("settings", var40.settings);
               Games.send(var28, var51);
               JsonObject var59 = this.msg("sent");
               var59.addProperty("id", var40.id);
               var59.addProperty("to", var28);
               var59.addProperty("name", Games.name(var28));
               var1.send(var59, null);
               break;
            case "answer":
               Games.Invite var27 = this.invites.remove(Games.str(var2, "id"));
               if (var27 == null || !var27.to.equals(var4)) {
                  this.err(var1, "That invite has expired.");
                  return;
               }

               if (!Games.bool(var2, "yes")) {
                  JsonObject var39 = this.msg("declined");
                  var39.addProperty("id", var27.id);
                  var39.addProperty("name", Games.name(var4));
                  Games.send(var27.from, var39);
                  return;
               }

               if (!Games.online(var27.from) || this.inMatch.containsKey(var27.from) || this.inMatch.containsKey(var4)) {
                  this.err(var1, "They're not available any more.");
                  return;
               }

               this.start(var27.from, var4, var27.settings, false);
               break;
            case "cancel":
               this.invites.values().removeIf(var2x -> {
                  if (!var2x.from.equals(var4)) {
                     return false;
                  } else {
                     JsonObject var3x = this.msg("cancelled");
                     var3x.addProperty("id", var2x.id);
                     Games.send(var2x.to, var3x);
                     return true;
                  }
               });
               break;
            case "queue":
               if (this.inMatch.containsKey(var4)) {
                  return;
               }

               this.unqueue(var4);
               this.playing.put(var4, System.currentTimeMillis());
               Games.Queued var26 = new Games.Queued(var4, this.settings(var2));
               Games.Queued var38 = null;

               for (Games.Queued var58 : this.queue) {
                  if (Games.online(var58.uuid)
                     && !var58.uuid.equals(var4)
                     && (this.same(var58.settings, var26.settings) || System.currentTimeMillis() - var58.at > 20000L)) {
                     var38 = var58;
                     break;
                  }
               }

               if (var38 != null) {
                  this.queue.remove(var38);
                  this.start(var38.uuid, var4, var38.settings, true);
               } else {
                  this.queue.add(var26);
                  JsonObject var50 = this.msg("queued");
                  var50.addProperty("waiting", this.queue.size());
                  var1.send(var50, null);
               }
               break;
            case "room_make":
               this.leaveRoom(var4);
               if (this.rooms.size() > 200) {
                  this.err(var1, "Too many rooms right now.");
                  return;
               }

               Games.Room var25 = new Games.Room(Games.newId(), var4, false, this.settings(var2));
               this.rooms.put(var25.id, var25);
               this.join(var25, var4, var1.name);
               break;
            case "room_quick":
               this.leaveRoom(var4);
               JsonObject var24 = this.settings(var2);
               Games.Room var37 = null;

               for (Games.Room var57 : this.rooms.values()) {
                  if (var57.quick && !var57.started && var57.members.size() < var57.max && Objects.equals(var57.key, Games.str(var24, "key"))) {
                     var37 = var57;
                     break;
                  }
               }

               if (var37 == null) {
                  if (this.rooms.size() > 200) {
                     this.err(var1, "Too many rooms right now.");
                     return;
                  }

                  var37 = new Games.Room(Games.newId(), var4, true, var24);
                  this.rooms.put(var37.id, var37);
               }

               this.join(var37, var4, var1.name);
               break;
            case "room_join":
               Games.Room var23 = this.rooms.get(Games.str(var2, "room"));
               if (var23 == null) {
                  this.err(var1, "That room is gone.");
                  return;
               }

               if (var23.started) {
                  this.err(var1, "That race already started.");
                  return;
               }

               if (var23.members.size() >= var23.max && !var23.members.containsKey(var4)) {
                  this.err(var1, "That room is full.");
                  return;
               }

               if (!var23.members.containsKey(var4)) {
                  this.leaveRoom(var4);
               }

               this.join(var23, var4, var1.name);
               break;
            case "room_invite":
               String var22 = Games.str(var2, "to");
               Games.Room var36 = this.rooms.get(this.inRoom.get(var4));
               if (var36 == null || var22 == null || var22.equals(var4)) {
                  return;
               }

               if (!Games.relay.store.areContacts(var4, var22)) {
                  this.err(var1, "Only your contacts can be invited.");
                  return;
               }

               if (!Games.online(var22) || !this.playing.containsKey(var22)) {
                  this.err(var1, Games.name(var22) + " doesn't have " + this.title + " open.");
                  return;
               }

               JsonObject var47 = this.msg("room_invite");
               var47.addProperty("room", var36.id);
               var47.addProperty("from", var4);
               var47.addProperty("name", var1.name != null ? var1.name : Games.name(var4));
               var47.add("settings", var36.settings);
               Games.send(var22, var47);
               JsonObject var56 = this.msg("sent");
               var56.addProperty("to", var22);
               var56.addProperty("name", Games.name(var22));
               var1.send(var56, null);
               break;
            case "room_leave":
               this.leaveRoom(var4);
               break;
            case "room_set":
               Games.Room var21 = this.rooms.get(this.inRoom.get(var4));
               if (var21 == null || var21.started || !var21.host.equals(var4) || var21.quick) {
                  return;
               }

               JsonObject var35 = this.settings(var2);

               for (Entry var55 : var35.entrySet()) {
                  if (!((String)var55.getKey()).equals("max")) {
                     var21.settings.add((String)var55.getKey(), (JsonElement)var55.getValue());
                  }
               }

               this.roomSnap(var21);
               break;
            case "room_start":
               Games.Room var20 = this.rooms.get(this.inRoom.get(var4));
               if (var20 == null || var20.started || !var20.host.equals(var4)) {
                  return;
               }

               if (var20.members.size() < 2) {
                  this.err(var1, "You need at least 2 racers.");
                  return;
               }

               this.go(var20);
               break;
            case "room_play":
               Games.Room var19 = this.rooms.get(this.inRoom.get(var4));
               if (var19 == null || !var19.id.equals(Games.str(var2, "room"))) {
                  return;
               }

               var19.lastPlay = System.currentTimeMillis();
               JsonObject var34 = var2.deepCopy();
               var34.addProperty("from", var4);

               for (String var54 : var19.members.keySet()) {
                  if (!var54.equals(var4)) {
                     Games.send(var54, var34);
                  }
               }
               break;
            case "unqueue":
               this.unqueue(var4);
               break;
            case "play":
               String var18 = this.inMatch.get(var4);
               Games.Match var33 = var18 == null ? null : this.matches.get(var18);
               if (var33 == null || !var33.id.equals(Games.str(var2, this.matchKey))) {
                  return;
               }

               if (var4.equals(var33.a)) {
                  var33.lastA = System.currentTimeMillis();
               } else {
                  var33.lastB = System.currentTimeMillis();
               }

               JsonObject var44 = var2.deepCopy();
               var44.addProperty("from", var4);
               Games.send(var33.other(var4), var44);
               break;
            case "result":
               String var17 = this.inMatch.get(var4);
               Games.Match var32 = var17 == null ? null : this.matches.get(var17);
               if (var32 == null || !this.generic || !var32.id.equals(Games.str(var2, this.matchKey))) {
                  return;
               }

               String var43 = Games.bool(var2, "won") ? var4 : var32.other(var4);
               if (var4.equals(var32.a)) {
                  var32.claimA = var43;
               } else {
                  var32.claimB = var43;
               }

               if (var32.claimA != null && var32.claimA.equals(var32.claimB)) {
                  this.finish(var32, var32.claimA);
               }
               break;
            case "leave":
               String var16 = this.inMatch.get(var4);
               Games.Match var31 = var16 == null ? null : this.matches.get(var16);
               if (var31 == null) {
                  return;
               }

               if (this.generic && !var31.rated) {
                  this.rate(var31, var31.other(var4));
               }

               this.end(var31, var31.other(var4), "left");
               break;
            case "submit":
               String var15 = Games.str(var2, "board");
               long var30 = Games.num(var2, "value");
               if (var15 == null || !var15.matches("[a-z0-9_]{1,24}") || var30 <= 0L || var30 > 1000000000L) {
                  return;
               }

               long var53 = System.currentTimeMillis();
               Long var61 = Games.lastScore.get(var4);
               if (var61 != null && var53 - var61 < 1000L) {
                  return;
               }

               Games.lastScore.put(var4, var53);
               Games.submitScore(
                  this.game,
                  var15,
                  var4,
                  var1.name != null ? var1.name : Games.name(var4),
                  var30,
                  Games.bool(var2, "lower"),
                  (int)Math.max(0L, Math.min(1000000L, Games.num(var2, "extra")))
               );
               break;
            case "top":
               String var14 = Games.str(var2, "board");
               if (var14 == null || !var14.matches("[a-z0-9_]{1,24}")) {
                  return;
               }

               var1.send(Games.topScores(this, this.game, var14, var4), null);
               break;
            case "rating":
               JsonObject var7 = this.msg("rating");
               Games.Rating var8 = Games.rating(this.game, var4);
               var7.addProperty("rating", var8.r);
               var7.addProperty("wins", var8.w);
               var7.addProperty("losses", var8.l);
               ArrayList<Entry<String, Games.Rating>> var9 = new ArrayList<>(Games.ratings.getOrDefault(this.game, Map.of()).entrySet());
               var9.removeIf(var0 -> ((Games.Rating)var0.getValue()).w + ((Games.Rating)var0.getValue()).l == 0);
               var9.sort((var0, var1x) -> Integer.compare(((Games.Rating)var1x.getValue()).r, ((Games.Rating)var0.getValue()).r));
               JsonArray var10 = new JsonArray();
               int var11 = 0;

               for (int var12 = 0; var12 < var9.size(); var12++) {
                  if (((String)((Entry)var9.get(var12)).getKey()).equals(var4)) {
                     var11 = var12 + 1;
                  }

                  if (var12 < 10) {
                     JsonObject var13 = new JsonObject();
                     var13.addProperty("uuid", (String)((Entry)var9.get(var12)).getKey());
                     var13.addProperty("name", ((Games.Rating)((Entry)var9.get(var12)).getValue()).name);
                     var13.addProperty("rating", ((Games.Rating)((Entry)var9.get(var12)).getValue()).r);
                     var13.addProperty("wins", ((Games.Rating)((Entry)var9.get(var12)).getValue()).w);
                     var10.add(var13);
                  }
               }

               var7.addProperty("rank", var11);
               var7.add("top", var10);
               var1.send(var7, null);
         }
      }

      void join(Games.Room var1, String var2, String var3) {
         this.unqueue(var2);
         this.playing.put(var2, System.currentTimeMillis());
         var1.members.put(var2, var3 != null ? var3 : Games.name(var2));
         var1.lastJoin = System.currentTimeMillis();
         this.inRoom.put(var2, var1.id);
         this.roomSnap(var1);
         if (var1.quick && var1.members.size() >= var1.max) {
            this.go(var1);
         }
      }

      void leaveRoom(String var1) {
         String var2 = this.inRoom.remove(var1);
         Games.Room var3 = var2 == null ? null : this.rooms.get(var2);
         if (var3 != null) {
            var3.members.remove(var1);
            if (var3.members.isEmpty()) {
               this.rooms.remove(var3.id);
            } else {
               if (var3.host.equals(var1)) {
                  var3.host = var3.members.keySet().iterator().next();
               }

               this.roomSnap(var3);
               JsonObject var4 = this.msg("room_left");
               var4.addProperty("room", var3.id);
               var4.addProperty("uuid", var1);

               for (String var6 : var3.members.keySet()) {
                  Games.send(var6, var4);
               }
            }
         }
      }

      void roomSnap(Games.Room var1) {
         JsonObject var2 = this.msg("room");
         var2.addProperty("room", var1.id);
         var2.addProperty("host", var1.host);
         var2.addProperty("quick", var1.quick);
         var2.addProperty("started", var1.started);
         var2.addProperty("max", var1.max);
         if (var1.quick && !var1.started && var1.members.size() >= 2) {
            var2.addProperty("startsIn", Math.max(0L, 8000L - (System.currentTimeMillis() - var1.lastJoin)));
         }

         var2.add("settings", var1.settings);
         JsonArray var3 = new JsonArray();

         for (Entry var5 : var1.members.entrySet()) {
            JsonObject var6 = new JsonObject();
            var6.addProperty("uuid", (String)var5.getKey());
            var6.addProperty("name", (String)var5.getValue());
            var3.add(var6);
         }

         var2.add("players", var3);

         for (String var8 : var1.members.keySet()) {
            Games.send(var8, var2);
         }
      }

      void go(Games.Room var1) {
         var1.started = true;
         var1.lastPlay = System.currentTimeMillis();
         long var2 = Games.RNG.nextLong();
         JsonArray var4 = new JsonArray();

         for (Entry var6 : var1.members.entrySet()) {
            JsonObject var7 = new JsonObject();
            var7.addProperty("uuid", (String)var6.getKey());
            var7.addProperty("name", (String)var6.getValue());
            var4.add(var7);
         }

         for (String var9 : var1.members.keySet()) {
            JsonObject var10 = this.msg("room_go");
            var10.addProperty("room", var1.id);
            var10.addProperty("seed", var2);
            var10.add("players", var4);
            var10.add("settings", var1.settings);
            Games.send(var9, var10);
         }
      }

      void err(Conn var1, String var2) {
         JsonObject var3 = this.msg("error");
         var3.addProperty("reason", var2);
         var1.send(var3, null);
      }

      void unqueue(String var1) {
         this.queue.removeIf(var1x -> var1x.uuid.equals(var1));
      }

      void start(String var1, String var2, JsonObject var3, boolean var4) {
         this.unqueue(var1);
         this.unqueue(var2);
         this.invites.values().removeIf(var2x -> var2x.from.equals(var1) || var2x.from.equals(var2) || var2x.to.equals(var1) || var2x.to.equals(var2));
         Games.Match var5 = new Games.Match(Games.newId(), var1, var2, var3);
         this.matches.put(var5.id, var5);
         this.inMatch.put(var1, var5.id);
         this.inMatch.put(var2, var5.id);
         boolean var6 = Games.RNG.nextBoolean();
         long var7 = Games.RNG.nextLong();

         for (String var12 : new String[]{var1, var2}) {
            JsonObject var13 = this.msg("start");
            var13.addProperty(this.matchKey, var5.id);
            var13.addProperty("opp", var5.other(var12));
            var13.addProperty("oppName", Games.name(var5.other(var12)));
            var13.addProperty("first", var12.equals(var1) == var6);
            var13.addProperty("seed", var7);
            if (this.generic) {
               var13.addProperty("ranked", var4);
               var13.addProperty("oppRating", Games.rating(this.game, var5.other(var12)).r);
               var13.addProperty("rating", Games.rating(this.game, var12).r);
            }

            var13.add("settings", var3);
            Games.send(var12, var13);
         }
      }

      void finish(Games.Match var1, String var2) {
         if (!var1.rated) {
            this.rate(var1, var2);
         }

         for (String var6 : new String[]{var1.a, var1.b}) {
            JsonObject var7 = this.msg("rated");
            var7.addProperty(this.matchKey, var1.id);
            var7.addProperty("rating", Games.rating(this.game, var6).r);
            var7.addProperty("won", var6.equals(var2));
            Games.send(var6, var7);
         }

         this.end(var1, null, null);
      }

      void rate(Games.Match var1, String var2) {
         var1.rated = true;
         Games.Rating var3 = Games.rating(this.game, var2);
         Games.Rating var4 = Games.rating(this.game, var1.other(var2));
         double var5 = 1.0 / (1.0 + Math.pow(10.0, (var4.r - var3.r) / 400.0));
         byte var7 = 32;
         int var8 = (int)Math.round(var7 * (1.0 - var5));
         var8 = Math.max(1, var8);
         var3.r += var8;
         var4.r = Math.max(0, var4.r - var8);
         var3.w++;
         var4.l++;
         var3.name = Games.name(var2);
         var4.name = Games.name(var1.other(var2));
         Games.saveRatings();
      }

      void end(Games.Match var1, String var2, String var3) {
         this.matches.remove(var1.id);
         this.inMatch.remove(var1.a);
         this.inMatch.remove(var1.b);
         if (var2 != null) {
            JsonObject var4 = this.msg("left");
            var4.addProperty(this.matchKey, var1.id);
            var4.addProperty("reason", var3);
            Games.send(var2, var4);
         }
      }

      void tick(long var1) {
         for (Games.Room var4 : new ArrayList<>(this.rooms.values())) {
            for (String var6 : new ArrayList<>(var4.members.keySet())) {
               if (!Games.online(var6)) {
                  this.leaveRoom(var6);
               }
            }

            if (this.rooms.containsKey(var4.id)) {
               if (var4.quick && !var4.started && var4.members.size() >= 2 && var1 - var4.lastJoin >= 8000L) {
                  this.go(var4);
               } else if (var4.quick && !var4.started && var4.members.size() >= 2) {
                  this.roomSnap(var4);
               }

               if (var1 - var4.lastPlay > 900000L && (var4.started || var1 - var4.lastJoin > 900000L)) {
                  for (String var14 : var4.members.keySet()) {
                     this.inRoom.remove(var14);
                  }

                  this.rooms.remove(var4.id);
               }
            }
         }

         this.playing.keySet().removeIf(var0 -> !Games.online(var0));
         this.queue.removeIf(var2 -> !Games.online(var2.uuid) || var1 - var2.at > 600000L);
         Iterator var7 = this.invites.values().iterator();

         while (var7.hasNext()) {
            Games.Invite var9 = (Games.Invite)var7.next();
            if (var1 - var9.at > 60000L || !Games.online(var9.from) || !Games.online(var9.to)) {
               var7.remove();
               JsonObject var12 = this.msg("cancelled");
               var12.addProperty("id", var9.id);
               Games.send(var9.to, var12);
               JsonObject var15 = this.msg("declined");
               var15.addProperty("id", var9.id);
               var15.addProperty("name", Games.name(var9.to));
               var15.addProperty("expired", true);
               Games.send(var9.from, var15);
            }
         }

         for (Games.Match var10 : new ArrayList<>(this.matches.values())) {
            boolean var13 = Games.online(var10.a);
            boolean var16 = Games.online(var10.b);
            if (!var13 && !var16) {
               this.end(var10, null, null);
            } else if (!var13) {
               if (this.generic && !var10.rated) {
                  this.rate(var10, var10.b);
               }

               this.end(var10, var10.b, "disconnected");
            } else if (!var16) {
               if (this.generic && !var10.rated) {
                  this.rate(var10, var10.a);
               }

               this.end(var10, var10.a, "disconnected");
            } else if (var1 - Math.max(var10.lastA, var10.lastB) > 1800000L) {
               this.end(var10, null, null);
            }
         }
      }
   }

   static final class Match {
      final String id;
      final String a;
      final String b;
      final JsonObject settings;
      long lastA = System.currentTimeMillis();
      long lastB = System.currentTimeMillis();
      String claimA;
      String claimB;
      boolean rated;

      Match(String var1, String var2, String var3, JsonObject var4) {
         this.id = var1;
         this.a = var2;
         this.b = var3;
         this.settings = var4;
      }

      String other(String var1) {
         return var1.equals(this.a) ? this.b : this.a;
      }
   }

   static final class Queued {
      final String uuid;
      final JsonObject settings;
      final long at = System.currentTimeMillis();

      Queued(String var1, JsonObject var2) {
         this.uuid = var1;
         this.settings = var2;
      }
   }

   public static final class Rating {
      public String name = "Player";
      public int r = 1000;
      public int w;
      public int l;
   }

   static final class Room {
      final String id;
      final String key;
      final boolean quick;
      final JsonObject settings;
      final int max;
      String host;
      final LinkedHashMap<String, String> members = new LinkedHashMap<>();
      boolean started;
      long lastJoin = System.currentTimeMillis();
      long lastPlay = System.currentTimeMillis();

      Room(String var1, String var2, boolean var3, JsonObject var4) {
         this.id = var1;
         this.host = var2;
         this.quick = var3;
         this.settings = var4;
         this.key = Games.str(var4, "key");
         long var5 = Games.num(var4, "max");
         this.max = (int)Math.max(2L, Math.min(8L, var5 == 0L ? 4L : var5));
      }
   }

   public static final class Run {
      public String name;
      public int dist;
      public int map;
      public long score;
      public long day;
   }

   public static final class Score {
      public String name = "Player";
      public long value;
      public int extra;
      public boolean lower;
      public long at;
   }
}
