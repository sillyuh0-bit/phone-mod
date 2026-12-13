package dev.phonemod.relay;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class RelayServer {
   public static final String VERSION = "1.10.2";
   public static final int PROTOCOL = 1;
   final Properties config = new Properties();
   public final Store store;
   final Map<String, Conn> online = new ConcurrentHashMap<>();
   public Gram gram;
   public Media media;
   final Map<String, RelayServer.Call> calls = new ConcurrentHashMap<>();
   final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8L)).build();
   boolean onlineMode;
   int maxImageBytes;
   private final Path base;
   private volatile ServerSocket serverSocket;
   private volatile boolean stopping;

   public static void main(String[] args) throws Exception {
      new RelayServer(Path.of(".")).run();
   }

   public RelayServer(Path base) throws IOException {
      this(base, 25590);
   }

   public RelayServer(Path base, int defaultPort) throws IOException {
      this.base = base;
      Files.createDirectories(base);
      Path cfg = base.resolve("relay.properties");
      if (Files.exists(cfg) && defaultPort != 25590) {
         String old = Files.readString(cfg);
         if (old.contains("\nport=25590\n")) {
            Files.writeString(cfg, old.replace("\nport=25590\n", "\nport=" + defaultPort + "\n"));
         }
      }

      if (!Files.exists(cfg)) {
         Files.writeString(
            cfg,
            "# Phone relay settings\n# Port the phones connect to. It must be a port allocated to this server (TCP).\nport=%d\n# true = check every login with Mojang, like an online-mode server.\n# Only set false if your players use offline/cracked accounts (anyone could then pretend to be anyone).\nonline-mode=true\n# Biggest photo a player can send, in kilobytes\nmax-image-kb=1024\n# Gram (photo posts): posts kept per player, space for all pictures (MB), seconds between posts\ngram-max-posts=100\ngram-max-mb=500\ngram-cooldown-seconds=15\n# Videos (Messages and Instacraft): biggest single video, and space for all of them (MB)\nmax-video-mb=16\nmedia-max-mb=2000\n"
               .formatted(defaultPort)
         );
         System.out.println("[relay] wrote default relay.properties");
      }

      try (InputStream in = Files.newInputStream(cfg)) {
         this.config.load(in);
      }

      this.onlineMode = Boolean.parseBoolean(this.config.getProperty("online-mode", "true").trim());
      this.maxImageBytes = Integer.parseInt(this.config.getProperty("max-image-kb", "1024").trim()) * 1024;
      Files.createDirectories(base.resolve("relay-data"));
      this.store = new Store(base.resolve("relay-data").resolve("data.json"));
      this.media = new Media(this, base.resolve("relay-data"));
      this.gram = new Gram(this, base.resolve("relay-data"));
   }

   public int port() {
      return Integer.parseInt(this.config.getProperty("port", "25590").trim());
   }

   public void stop() {
      this.stopping = true;
      ServerSocket ss = this.serverSocket;
      if (ss != null) {
         try {
            ss.close();
         } catch (IOException var4) {
         }
      }

      for (Conn c : this.online.values()) {
         c.close();
      }

      this.store.close();
      if (this.gram != null) {
         this.gram.save();
      }
   }

   public void run() throws IOException {
      int port = Integer.parseInt(this.config.getProperty("port", "25590").trim());
      ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
      Thread reaper = Thread.ofPlatform().daemon().name("relay-reaper").start(this::reapLoop);

      try (ServerSocket server = new ServerSocket(port)) {
         this.serverSocket = server;
         System.out.println("[relay] listening on port " + port + " (online-mode=" + this.onlineMode + ")");

         while (!this.stopping) {
            Socket s;
            try {
               s = server.accept();
            } catch (IOException var13) {
               if (this.stopping) {
                  break;
               }

               throw var13;
            }

            s.setTcpNoDelay(true);
            s.setSoTimeout(60000);
            exec.submit(() -> new Conn(this, s).run());
         }
      } finally {
         reaper.interrupt();
         exec.shutdownNow();
      }
   }

   private void reapLoop() {
      while (!Thread.currentThread().isInterrupted()) {
         try {
            Thread.sleep(5000L);
         } catch (InterruptedException var5) {
            return;
         }

         long now = System.currentTimeMillis();

         for (RelayServer.Call c : this.calls.values()) {
            if (!c.answered && now - c.created > 45000L) {
               this.endCall(c, "missed", null);
            }
         }
      }
   }

   String[] hasJoined(String name, String serverId) {
      try {
         URI uri = URI.create(
            "https://sessionserver.mojang.com/session/minecraft/hasJoined?username="
               + URLEncoder.encode(name, "UTF-8")
               + "&serverId="
               + URLEncoder.encode(serverId, "UTF-8")
         );
         HttpResponse<String> res = this.http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10L)).GET().build(), BodyHandlers.ofString());
         if (res.statusCode() == 200 && !res.body().isBlank()) {
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
            return new String[]{dashed(o.get("id").getAsString()), o.get("name").getAsString()};
         } else {
            return null;
         }
      } catch (Exception var6) {
         System.err.println("[relay] hasJoined failed: " + var6);
         return null;
      }
   }

   String[] lookup(String name) {
      String known = this.store.uuidByName(name);
      if (known != null) {
         return new String[]{known, this.store.name(known)};
      } else if (!this.onlineMode) {
         return null;
      } else {
         try {
            URI uri = URI.create("https://api.mojang.com/users/profiles/minecraft/" + URLEncoder.encode(name, "UTF-8"));
            HttpResponse<String> res = this.http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10L)).GET().build(), BodyHandlers.ofString());
            if (res.statusCode() == 200 && !res.body().isBlank()) {
               JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
               return new String[]{dashed(o.get("id").getAsString()), o.get("name").getAsString()};
            } else {
               return null;
            }
         } catch (Exception var6) {
            return null;
         }
      }
   }

   static String dashed(String id) {
      return id.contains("-")
         ? id.toLowerCase(Locale.ROOT)
         : (id.substring(0, 8) + "-" + id.substring(8, 12) + "-" + id.substring(12, 16) + "-" + id.substring(16, 20) + "-" + id.substring(20))
            .toLowerCase(Locale.ROOT);
   }

   void send(String uuid, JsonObject json, byte[] data) {
      Conn c = this.online.get(uuid);
      if (c != null) {
         c.send(json, data);
      }
   }

   JsonObject person(String uuid) {
      JsonObject o = new JsonObject();
      o.addProperty("uuid", uuid);
      o.addProperty("name", this.store.name(uuid));
      Conn c = this.online.get(uuid);
      o.addProperty("online", c != null);
      if (c != null && c.status != null) {
         o.addProperty("status", c.status);
      }

      long av = this.store.avatarVersion(uuid);
      if (av != 0L) {
         o.addProperty("av", av);
      }

      return o;
   }

   void broadcastPresence(String uuid) {
      JsonObject p = this.person(uuid);
      p.addProperty("t", "presence");

      for (String other : this.store.contacts(uuid)) {
         this.send(other, p, null);
      }
   }

   void broadcastPhone(Conn from, String srv, int state) {
      JsonObject o = new JsonObject();
      o.addProperty("t", "pstate");
      o.addProperty("uuid", from.uuid);
      o.addProperty("s", state);
      o.addProperty("case", from.caseColor);

      for (Conn c : this.online.values()) {
         if (c != from && srv.equals(c.srv)) {
            c.send(o, null);
         }
      }
   }

   void broadcastNearby(Conn from, String srv, JsonObject o, byte[] data) {
      for (Conn c : this.online.values()) {
         if (c != from && srv.equals(c.srv)) {
            c.send(o, data);
         }
      }
   }

   RelayServer.Call activeCallOf(String uuid) {
      for (RelayServer.Call c : this.calls.values()) {
         if (c.caller.equals(uuid) || c.callee.equals(uuid)) {
            return c;
         }
      }

      return null;
   }

   void endCall(RelayServer.Call c, String reason, String by) {
      if (this.calls.remove(c.id) != null) {
         JsonObject o = new JsonObject();
         o.addProperty("t", "hangup");
         o.addProperty("callId", c.id);
         o.addProperty("reason", reason);
         if (!c.caller.equals(by)) {
            this.send(c.caller, o, null);
         }

         if (!c.callee.equals(by)) {
            this.send(c.callee, o, null);
         }
      }
   }

   static void closeQuietly(Socket s) {
      try {
         s.close();
      } catch (IOException var2) {
      }
   }

   static final class Call {
      final String id;
      final String caller;
      final String callee;
      volatile boolean answered;
      final long created = System.currentTimeMillis();

      Call(String id, String caller, String callee) {
         this.id = id;
         this.caller = caller;
         this.callee = callee;
      }

      String other(String uuid) {
         return uuid.equals(this.caller) ? this.callee : this.caller;
      }
   }
}
