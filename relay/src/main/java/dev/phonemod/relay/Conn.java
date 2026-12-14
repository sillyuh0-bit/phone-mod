package dev.phonemod.relay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.Semaphore;

final class Conn {
   private static final SecureRandom RNG = new SecureRandom();
   private final RelayServer relay;
   private final Socket socket;
   private DataOutputStream out;
   private final Object writeLock = new Object();
   String uuid;
   String name;
   volatile String status;
   volatile String srv;
   volatile int phone;
   volatile int caseColor = -2613206;
   private double mediaBudget = 400000.0;
   private long lastRefill = System.nanoTime();
   private final LinkedBlockingDeque<Conn.Out> urgent = new LinkedBlockingDeque<>();
   private final LinkedBlockingDeque<Conn.Out> video = new LinkedBlockingDeque<>();
   private final Semaphore pending = new Semaphore(0);
   final Map<String, Media.Upload> uploads = new HashMap<>();
   private long lastScreen;
   /** call media over UDP: the token this phone says hello with, and where its packets come from */
   volatile long udpToken;
   volatile java.net.SocketAddress udpAddr;

   Conn(RelayServer relay, Socket socket) {
      this.relay = relay;
      this.socket = socket;
   }

   void close() {
      RelayServer.closeQuietly(this.socket);
   }

   void send(JsonObject json, byte[] data) {
      if (json.has("t") && json.get("t").getAsString().equals("v")) {
         // only the newest picture from each person waits (a group call has several)
         String from = json.has("from") ? json.get("from").getAsString() : "";
         this.video.removeIf(o -> from.equals(o.json().has("from") ? o.json().get("from").getAsString() : ""));
         this.video.offer(new Conn.Out(json, data));

         while (this.video.size() > 8) {
            this.video.pollFirst();
         }
      } else {
         String t = json.has("t") ? json.get("t").getAsString() : "";
         if (t.equals("pscreen") && this.urgent.size() > 40) {
            return;
         }

         if (this.urgent.size() > 2000) {
            this.close();
            return;
         }

         this.urgent.offer(new Conn.Out(json, data));
      }

      this.pending.release();
   }

   private void writerLoop() {
      try {
         while (!this.socket.isClosed()) {
            this.pending.acquire();
            Conn.Out o = this.urgent.poll();
            if (o == null) {
               o = this.video.poll();
            }

            if (o != null) {
               synchronized (this.writeLock) {
                  if (this.out != null) {
                     Frames.write(this.out, o.json(), o.data());
                  }
               }
            }
         }
      } catch (Exception var5) {
         this.close();
      }
   }

   static JsonObject msg(String type) {
      JsonObject o = new JsonObject();
      o.addProperty("t", type);
      return o;
   }

   void error(String text) {
      JsonObject o = msg("error");
      o.addProperty("text", text);
      this.send(o, null);
   }

   void run() {
      try (Socket c = this.socket) {
         DataInputStream in = new DataInputStream(new BufferedInputStream(this.socket.getInputStream()));
         synchronized (this.writeLock) {
            this.out = new DataOutputStream(new BufferedOutputStream(this.socket.getOutputStream()));
         }

         Thread.ofVirtual().start(this::writerLoop);
         if (this.handshake(in)) {
            this.loop(in);
            return;
         }
      } catch (IOException var16) {
         return;
      } catch (Exception var17) {
         System.err.println("[relay] connection error: " + var17);
         return;
      } finally {
         if (this.relay.udp != null) this.relay.udp.forget(this);
         if (this.uuid != null && this.relay.online.remove(this.uuid, this)) {
            if (this.srv != null && this.phone != 0) {
               this.relay.broadcastPhone(this, this.srv, 0);
            }

            RelayServer.Call c = this.relay.activeCallOf(this.uuid);
            if (c != null) {
               if (c.group) this.relay.leaveCall(c, this.uuid, "disconnected");
               else this.relay.endCall(c, "disconnected", this.uuid);
            }

            this.relay.broadcastPresence(this.uuid);
            this.relay.store.lastSeen(this.uuid);
            this.relay.store.sessionEnd(this.uuid);
            System.out.println("[relay] " + this.name + " disconnected");
         }
      }
   }

   /** this relay has moved: the phone switches to the new address and reconnects there */
   void moved(String to) {
      JsonObject m = msg("moved");
      m.addProperty("to", to);
      synchronized (this.writeLock) {
         try { if (this.out != null) Frames.write(this.out, m, null); } catch (IOException ignored) {}
      }
      this.close();
   }

   private boolean handshake(DataInputStream in) throws IOException {
      Frames.Frame hello = Frames.read(in);
      if (hello.type().equals("hello") && !this.relay.redirect().isEmpty()) {
         this.moved(this.relay.redirect());
         return false;
      }
      if (!hello.type().equals("hello")) {
         return false;
      } else {
         String claimedName = hello.str("name");
         String claimedUuid = hello.str("uuid");
         if (claimedName != null && claimedUuid != null) {
            byte[] sid = new byte[16];
            RNG.nextBytes(sid);
            String serverId = HexFormat.of().formatHex(sid);
            JsonObject ch = msg("challenge");
            ch.addProperty("serverId", serverId);
            ch.addProperty("onlineMode", this.relay.onlineMode);
            ch.addProperty("protocol", 1);
            this.send(ch, null);
            Frames.Frame login = Frames.read(in);
            if (!login.type().equals("login")) {
               return false;
            } else {
               if (this.relay.onlineMode) {
                  String[] who = this.relay.hasJoined(claimedName, serverId);
                  if (who == null) {
                     this.error("Couldn't verify your Minecraft account with Mojang. Restart the game and try again.");
                     return false;
                  }

                  this.uuid = who[0];
                  this.name = who[1];
               } else {
                  this.uuid = RelayServer.dashed(claimedUuid.replace("-", ""));
                  this.name = claimedName;
               }

               this.status = hello.str("status");
               this.relay.store.seen(this.uuid, this.name);
               this.relay.store.sessionStart(this.uuid);
               Conn old = this.relay.online.put(this.uuid, this);
               if (old != null) {
                  RelayServer.closeQuietly(old.socket);
               }

               System.out.println("[relay] " + this.name + " connected");
               JsonObject var10000 = msg("welcome");
               Games.welcome(var10000);
               JsonObject w = var10000;
               w.addProperty("uuid", this.uuid);
               w.addProperty("name", this.name);
               w.addProperty("relayVersion", "1.10.2");
               JsonArray contacts = new JsonArray();

               for (String c : this.relay.store.contacts(this.uuid)) {
                  contacts.add(this.relay.person(c));
               }

               w.add("contacts", contacts);
               JsonArray incoming = new JsonArray();

               for (String c : this.relay.store.incomingRequests(this.uuid)) {
                  incoming.add(this.relay.person(c));
               }

               w.add("requests", incoming);
               JsonArray outgoing = new JsonArray();

               for (String c : this.relay.store.outgoingRequests(this.uuid)) {
                  outgoing.add(this.relay.person(c));
               }

               w.add("outgoing", outgoing);
               this.send(w, null);
               if (this.relay.roles != null) this.relay.roles.sendAll(this);

               for (Store.Queued q : this.relay.store.drain(this.uuid)) {
                  JsonObject j = JsonParser.parseString(q.json).getAsJsonObject();
                  j.addProperty("queued", true);
                  this.send(j, q.dataB64 == null ? null : Base64.getDecoder().decode(q.dataB64));
               }

               this.relay.broadcastPresence(this.uuid);
               return true;
            }
         } else {
            return false;
         }
      }
   }

   private boolean spendMedia(int bytes) {
      long now = System.nanoTime();
      this.mediaBudget = Math.min(4500000.0, this.mediaBudget + (now - this.lastRefill) / 1.0E9 * 3000000.0);
      this.lastRefill = now;
      if (this.mediaBudget < bytes) {
         return false;
      } else {
         this.mediaBudget -= bytes;
         return true;
      }
   }

   private void loop(DataInputStream in) throws IOException {
      while (true) {
         Frames.Frame f = Frames.read(in);
         String var3 = f.type();
         switch (var3) {
            case "ping":
               this.send(msg("pong"), null);
               break;
            case "udp_req":
               if (this.relay.udp != null && this.relay.udp.running()) {
                  if (this.udpToken == 0) this.udpToken = this.relay.udp.tokenFor(this);
                  JsonObject u = msg("udp");
                  u.addProperty("port", this.relay.udp.port);
                  u.addProperty("token", Long.toString(this.udpToken));
                  this.send(u, null);
               }
               break;
            case "status":
               this.status = f.str("status");
               this.relay.broadcastPresence(this.uuid);
               break;
            case "pstate":
               this.onPhoneState(f);
               break;
            case "pscreen":
            case "psound":
            case "psound_stop":
               this.onNearby(f);
               break;
            case "add":
               this.onAdd(f);
               break;
            case "accept":
               this.onAccept(f);
               break;
            case "decline":
               String from = f.str("uuid");
               if (from != null) {
                  this.relay.store.clearRequest(from, this.uuid);
               }
               break;
            case "cancel":
               String to = f.str("uuid");
               if (to != null) {
                  this.relay.store.clearRequest(this.uuid, to);
               }
               break;
            case "remove":
               this.onRemove(f);
               break;
            case "restore":
               this.onRestore(f);
               break;
            case "msg":
               this.onMessage(f);
               break;
            case "call":
               this.onCall(f);
               break;
            case "answer":
               this.onAnswer(f);
               break;
            case "decline_call":
            case "hangup":
               RelayServer.Call c = this.relay.calls.get(f.str("callId"));
               if (c != null && c.has(this.uuid)) {
                  String why = f.type().equals("hangup") ? (c.answered ? "ended" : "cancelled") : "declined";
                  if (c.group) this.relay.leaveCall(c, this.uuid, why);
                  else this.relay.endCall(c, why, this.uuid);
               }
               break;
            case "call_add":
               this.onCallAdd(f);
               break;
            case "cstate":
            case "v":
            case "a":
               this.onMedia(f);
               break;
            case "typing":
               this.onTyping(f);
               break;
            case "read":
               this.onRead(f);
               break;
            case "set_avatar":
               this.onSetAvatar(f);
               break;
            case "get_avatar":
               this.onGetAvatar(f);
               break;
            case "up":
               this.relay.media.onUp(this, f);
               break;
            case "media_get":
               this.relay.media.onGet(this, f);
               break;
            case "g_post":
            case "g_feed":
            case "g_img":
            case "g_like":
            case "g_comment":
            case "g_post_get":
            case "g_delete":
            case "g_follow":
            case "g_profile":
            case "g_stories":
            case "g_search":
            case "g_activity":
            case "g_bio":
            case "g_hl_add":
            case "g_hl_del":
            case "g_share":
            case "g_clike":
            case "g_cpin":
               this.relay.gram.handle(this, f);
               break;
            default:
               if (Snaps.handles(f.type())) this.relay.snaps.handle(this, f);
               else Games.handle(this, f);
         }
      }
   }

   private void onPhoneState(Frames.Frame f) {
      String newSrv = f.str("srv");
      int newState = f.json().has("s") ? f.json().get("s").getAsInt() : 0;
      if (f.json().has("case")) {
         this.caseColor = f.json().get("case").getAsInt();
      }

      String oldSrv = this.srv;
      if (oldSrv != null && !oldSrv.equals(newSrv) && this.phone != 0) {
         this.relay.broadcastPhone(this, oldSrv, 0);
      }

      this.srv = newSrv;
      this.phone = newState;
      if (newSrv != null) {
         if (!newSrv.equals(oldSrv)) {
            JsonArray list = new JsonArray();

            for (Conn c : this.relay.online.values()) {
               if (c != this && newSrv.equals(c.srv) && c.phone != 0) {
                  JsonObject o = new JsonObject();
                  o.addProperty("uuid", c.uuid);
                  o.addProperty("s", c.phone);
                  o.addProperty("case", c.caseColor);
                  list.add(o);
               }
            }

            JsonObject snap = msg("pstates");
            snap.add("list", list);
            this.send(snap, null);
         }

         this.relay.broadcastPhone(this, newSrv, newState);
      }
   }

   private void onAdd(Frames.Frame f) {
      String target = f.str("name");
      if (target != null && !target.isBlank()) {
         String[] who = this.relay.lookup(target.trim());
         JsonObject r = msg("add_result");
         r.addProperty("name", target);
         if (who == null) {
            r.addProperty("ok", false);
            r.addProperty("text", "No player called " + target + " has a phone yet.");
            this.send(r, null);
         } else {
            String to = who[0];
            this.relay.store.seen(to, who[1]);
            if (to.equals(this.uuid)) {
               r.addProperty("ok", false);
               r.addProperty("text", "That's you.");
               this.send(r, null);
            } else if (this.relay.store.areContacts(this.uuid, to)) {
               r.addProperty("ok", false);
               r.addProperty("text", who[1] + " is already in your contacts.");
               this.send(r, null);
            } else if (this.relay.store.hasRequest(to, this.uuid)) {
               this.link(to);
            } else {
               this.relay.store.request(this.uuid, to);
               r.addProperty("ok", true);
               r.add("person", this.relay.person(to));
               this.send(r, null);
               JsonObject req = msg("request");
               req.add("from", this.relay.person(this.uuid));
               this.relay.send(to, req, null);
            }
         }
      }
   }

   private void onAccept(Frames.Frame f) {
      String from = f.str("uuid");
      if (from != null && this.relay.store.hasRequest(from, this.uuid)) {
         this.link(from);
      }
   }

   private void link(String other) {
      this.relay.store.link(this.uuid, other);
      JsonObject a = msg("contact_added");
      a.add("person", this.relay.person(other));
      this.send(a, null);
      JsonObject b = msg("contact_added");
      b.add("person", this.relay.person(this.uuid));
      this.relay.send(other, b, null);
   }

   private void onRestore(Frames.Frame f) {
      if (f.json().has("uuids") && f.json().get("uuids").isJsonArray()) {
         JsonArray arr = f.json().getAsJsonArray("uuids");
         if (arr.size() <= 500) {
            int n = 0;

            for (JsonElement e : arr) {
               String other = e.getAsString();
               if (other.length() <= 40 && other.matches("[0-9a-f-]+") && this.relay.store.claim(this.uuid, other)) {
                  this.link(other);
                  n++;
               }
            }

            if (n > 0) {
               System.out.println("[relay] restored " + n + " contacts for " + this.name);
            }
         }
      }
   }

   private void onRemove(Frames.Frame f) {
      String other = f.str("uuid");
      if (other != null) {
         this.relay.store.unlink(this.uuid, other);
         JsonObject o = msg("contact_removed");
         o.addProperty("uuid", this.uuid);
         this.relay.send(other, o, null);
      }
   }

   private void onMessage(Frames.Frame f) {
      String to = f.str("to");
      String id = f.str("id");
      if (to != null && id != null) {
         JsonObject ack = msg("sent");
         ack.addProperty("id", id);
         boolean group = f.json().has("group");
         if (group && !this.relay.store.areContacts(this.uuid, to) && !this.relay.store.shareContact(this.uuid, to)) {
            ack.addProperty("ok", true);
            this.send(ack, null);
         } else if (!group && !this.relay.store.areContacts(this.uuid, to)) {
            ack.addProperty("ok", false);
            ack.addProperty("text", "You can only text your contacts.");
            this.send(ack, null);
         } else if (f.data().length > this.relay.maxImageBytes) {
            ack.addProperty("ok", false);
            ack.addProperty("text", f.json().has("voice") ? "That voice message is too long." : "That photo is too big.");
            this.send(ack, null);
         } else {
            String text = f.str("text");
            if (text != null && text.length() > 2000) {
               text = text.substring(0, 2000);
            }

            JsonObject m = msg("msg");
            m.addProperty("from", this.uuid);
            m.addProperty("fromName", this.name);
            m.addProperty("id", id);
            m.addProperty("text", text == null ? "" : text);
            m.addProperty("ts", System.currentTimeMillis());
            m.addProperty("img", f.data().length > 0);
            if (f.json().has("voice")) {
               m.addProperty("voice", f.json().get("voice").getAsInt());
            }

            if (f.str("video") != null && this.relay.media.exists(f.str("video"))) {
               m.addProperty("video", f.str("video"));
               if (f.json().has("vms")) {
                  m.addProperty("vms", f.json().get("vms").getAsLong());
               }
            }

            for (String k : new String[]{"group", "gname", "reply", "react", "emoji"}) {
               String v = f.str(k);
               if (v != null && v.length() <= 200) {
                  m.addProperty(k, v);
               }
            }

            if (f.json().has("members") && f.json().get("members").isJsonArray() && f.json().getAsJsonArray("members").size() <= 32) {
               m.add("members", f.json().getAsJsonArray("members"));
            }

            if (this.relay.online.containsKey(to)) {
               this.relay.send(to, m, f.data());
            } else {
               this.relay.store.enqueue(to, m.toString(), f.data());
            }

            ack.addProperty("ok", true);
            this.send(ack, null);
         }
      }
   }

   private void onNearby(Frames.Frame f) {
      if (this.srv != null) {
         if (f.type().equals("pscreen")) {
            long now = System.nanoTime();
            if (now - this.lastScreen < 150000000L || f.data().length > 24576) {
               return;
            }

            this.lastScreen = now;
         }

         JsonObject o = f.json().deepCopy();
         o.addProperty("uuid", this.uuid);
         this.relay.broadcastNearby(this, this.srv, o, f.type().equals("pscreen") ? f.data() : null);
      }
   }

   private void onTyping(Frames.Frame f) {
      String to = f.str("to");
      if (to != null && this.relay.store.areContacts(this.uuid, to)) {
         JsonObject o = msg("typing");
         o.addProperty("from", this.uuid);
         o.addProperty("on", f.bool("on"));
         this.relay.send(to, o, null);
      }
   }

   private void onRead(Frames.Frame f) {
      String to = f.str("to");
      if (to != null && this.relay.store.areContacts(this.uuid, to)) {
         JsonObject o = msg("read");
         o.addProperty("from", this.uuid);
         o.addProperty("ts", f.json().has("ts") ? f.json().get("ts").getAsLong() : System.currentTimeMillis());
         o.addProperty("at", System.currentTimeMillis());
         if (this.relay.online.containsKey(to)) {
            this.relay.send(to, o, null);
         } else {
            this.relay.store.enqueue(to, o.toString(), null);
         }
      }
   }

   private void onSetAvatar(Frames.Frame f) {
      byte[] img = f.data();
      if (img.length > 98304) {
         this.error("That picture is too big.");
      } else {
         this.relay.store.setAvatar(this.uuid, img);
         JsonObject ok = msg("avatar_ok");
         ok.addProperty("av", this.relay.store.avatarVersion(this.uuid));
         this.send(ok, null);
         this.relay.broadcastPresence(this.uuid);
      }
   }

   private void onGetAvatar(Frames.Frame f) {
      String who = f.str("uuid");
      if (who != null) {
         byte[] img = this.relay.store.avatar(who);
         JsonObject o = msg("avatar");
         o.addProperty("uuid", who);
         o.addProperty("av", this.relay.store.avatarVersion(who));
         this.send(o, img);
      }
   }

   private void onCall(Frames.Frame f) {
      String to = f.str("to");
      String callId = f.str("callId");
      if (to != null && callId != null) {
         JsonObject fail = msg("call_fail");
         fail.addProperty("callId", callId);
         if (!this.relay.store.areContacts(this.uuid, to)) {
            fail.addProperty("reason", "not_contact");
            this.send(fail, null);
         } else if (!this.relay.online.containsKey(to)) {
            fail.addProperty("reason", "offline");
            this.send(fail, null);
         } else if (this.relay.activeCallOf(to) != null) {
            fail.addProperty("reason", "busy");
            this.send(fail, null);
         } else {
            RelayServer.Call mine = this.relay.activeCallOf(this.uuid);
            if (mine != null) {
               this.relay.endCall(mine, "ended", this.uuid);
            }

            try {
               UUID.fromString(callId);
            } catch (IllegalArgumentException var9) {
               return;
            }

            RelayServer.Call c = new RelayServer.Call(callId, this.uuid, to);
            c.video = f.bool("video");
            this.relay.calls.put(callId, c);
            JsonObject ring = msg("ring");
            ring.addProperty("callId", callId);
            ring.addProperty("from", this.uuid);
            ring.addProperty("fromName", this.name);
            ring.addProperty("video", f.bool("video"));
            this.relay.send(to, ring, null);
            JsonObject ok = msg("ringing");
            ok.addProperty("callId", callId);
            this.send(ok, null);
         }
      }
   }

   private void onAnswer(Frames.Frame f) {
      RelayServer.Call c = this.relay.calls.get(f.str("callId"));
      if (c == null || !c.invited.containsKey(this.uuid) || c.joined.contains(this.uuid)) return;
      c.invited.remove(this.uuid);
      boolean first = !c.answered;
      c.answered = true;
      // everyone already in it (with names), for the new person's screen
      com.google.gson.JsonArray members = new com.google.gson.JsonArray();
      for (String u : c.joined) {
         JsonObject m = new JsonObject();
         m.addProperty("uuid", u);
         m.addProperty("name", this.relay.store.nameOf(u));
         members.add(m);
      }
      c.joined.add(this.uuid);
      JsonObject o = msg("answered");
      o.addProperty("callId", c.id);
      o.add("members", members);
      this.send(o, null);
      if (first) {
         JsonObject a = msg("answered");
         a.addProperty("callId", c.id);
         this.relay.send(c.caller, a, null);
      }
      JsonObject j = msg("joined");
      j.addProperty("callId", c.id);
      j.addProperty("uuid", this.uuid);
      j.addProperty("name", this.name);
      for (String u : c.joined) if (!u.equals(this.uuid) && !(first && u.equals(c.caller))) this.relay.send(u, j, null);
   }

   /** someone in a call rings one of their contacts into it (Group FaceTime) */
   private void onCallAdd(Frames.Frame f) {
      RelayServer.Call c = this.relay.calls.get(f.str("callId"));
      String to = f.str("to");
      if (c == null || to == null || !c.joined.contains(this.uuid) || c.has(to)) return;
      JsonObject fail = msg("call_fail");
      fail.addProperty("callId", c.id);
      fail.addProperty("who", to);
      if (!this.relay.store.areContacts(this.uuid, to)) { fail.addProperty("reason", "not_contact"); this.send(fail, null); return; }
      if (!this.relay.online.containsKey(to)) { fail.addProperty("reason", "offline"); this.send(fail, null); return; }
      if (this.relay.activeCallOf(to) != null) { fail.addProperty("reason", "busy"); this.send(fail, null); return; }
      if (c.joined.size() + c.invited.size() >= 8) { fail.addProperty("reason", "full"); this.send(fail, null); return; }
      c.group = true;
      c.invited.put(to, System.currentTimeMillis());
      com.google.gson.JsonArray members = new com.google.gson.JsonArray();
      for (String u : c.joined) members.add(this.relay.store.nameOf(u));
      JsonObject ring = msg("ring");
      ring.addProperty("callId", c.id);
      ring.addProperty("from", this.uuid);
      ring.addProperty("fromName", this.name);
      ring.addProperty("video", c.video);
      ring.addProperty("group", true);
      ring.add("names", members);
      this.relay.send(to, ring, null);
      JsonObject r = msg("adding");
      r.addProperty("callId", c.id);
      r.addProperty("uuid", to);
      r.addProperty("name", this.relay.store.nameOf(to));
      for (String u : c.joined) this.relay.send(u, r, null);
   }

   /** voice or video that came in over UDP (the UDP thread) */
   void udpMedia(JsonObject json, byte[] data) {
      String t = json.has("t") ? json.get("t").getAsString() : "";
      if (t.equals("v") || t.equals("a")) this.onMedia(new Frames.Frame(json, data));
   }

   private void onMedia(Frames.Frame f) {
      RelayServer.Call c = this.relay.calls.get(f.str("callId"));
      if (c == null || !c.answered || !c.joined.contains(this.uuid)) return;
      if (f.type().equals("v") && !this.spendMedia(f.data().length + 64)) return;
      // to everyone else in the call, saying who it's from
      JsonObject j = f.json().deepCopy();
      j.addProperty("from", this.uuid);
      boolean media = f.type().equals("v") || f.type().equals("a");
      for (String u : c.joined) {
         if (u.equals(this.uuid)) continue;
         // over UDP when they have it, so a late packet never holds up the rest
         Conn to = this.relay.online.get(u);
         if (media && to != null && this.relay.udp != null && this.relay.udp.send(to, j, f.data())) continue;
         this.relay.send(u, j, f.data());
      }
   }

   private record Out(JsonObject json, byte[] data) {
   }
}
