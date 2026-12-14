package dev.phonemod.relay;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * Phone relay. Every phone connects here, so players on different Minecraft servers can
 * text, add each other and call. Run with:  java -jar phone-relay.jar
 */
public final class RelayServer {
    /** sent to phones so they can tell an out-of-date relay */
    public static final String VERSION = "1.25.0";

    public static final int PROTOCOL = 1;

    final Properties config = new Properties();
    public final Store store;
    final Map<String, Conn> online = new ConcurrentHashMap<>();
    public Gram gram;
    final Backup backup;
    Snaps snaps;
    public Media media;
    Udp udp;
    public Roles roles;
    /** callId -> call */
    final Map<String, Call> calls = new ConcurrentHashMap<>();
    final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    boolean onlineMode;
    int maxImageBytes;

    static final class Call {
        final String id, caller, callee;
        volatile boolean answered;
        final long created = System.currentTimeMillis();
        /** everyone talking in it; people being rung (with when) */
        final java.util.Set<String> joined = java.util.concurrent.ConcurrentHashMap.newKeySet();
        final java.util.Map<String, Long> invited = new java.util.concurrent.ConcurrentHashMap<>();
        volatile boolean video;
        Call(String id, String caller, String callee) {
            this.id = id; this.caller = caller; this.callee = callee;
            joined.add(caller);
            invited.put(callee, System.currentTimeMillis());
        }
        String other(String uuid) { return uuid.equals(caller) ? callee : caller; }
        boolean has(String uuid) { return joined.contains(uuid) || invited.containsKey(uuid); }
        /** more than two people have been in it: people can come and go without ending it */
        volatile boolean group;
    }

    private final Path base;
    private volatile ServerSocket serverSocket;
    private volatile boolean stopping;

    public static void main(String[] args) throws Exception {
        // "java -jar phone-relay.jar cmd role add Steve Content Creator": a command to the running relay
        if (args.length > 0 && args[0].equalsIgnoreCase("cmd")) {
            System.exit(AdminSocket.client(Path.of("."), java.util.Arrays.copyOfRange(args, 1, args.length)));
            return;
        }
        Admin.console = true;
        RelayServer r = new RelayServer(Path.of("."));
        AdminSocket.start(r, Path.of("."));
        // commands typed into the console work too
        Thread console = new Thread(() -> {
            try (var in = new java.io.BufferedReader(new java.io.InputStreamReader(System.in))) {
                String line;
                while ((line = in.readLine()) != null) {
                    line = line.trim();
                    if (line.startsWith("/")) line = line.substring(1);
                    if (line.startsWith("phonerelay ")) line = line.substring(11);
                    if (line.isEmpty()) continue;
                    if (line.equals("stop")) { r.stop(); System.exit(0); }
                    Admin.run(r, line.split("\\s+"), System.out::println);
                }
            } catch (Exception ignored) {}
        }, "relay-console");
        console.setDaemon(true);
        console.start();
        Runtime.getRuntime().addShutdownHook(new Thread(r::stop));
        r.run();
    }

    // ---------- moving to another host ----------

    /** where phones are sent instead of being served here ("" = nowhere, work normally) */
    /** the time zone activity is shown in (relay.properties timezone=..., default: this machine's) */
    public java.time.ZoneId zone() {
        try {
            String z = config.getProperty("timezone", "").trim();
            return z.isEmpty() ? java.time.ZoneId.systemDefault() : java.time.ZoneId.of(z);
        } catch (Exception e) {
            return java.time.ZoneId.systemDefault();
        }
    }

    public void setZone(String zone) {
        config.setProperty("timezone", zone);
        try {
            Path cfg = base.resolve("relay.properties");
            String text = Files.readString(cfg);
            String line = "timezone=" + zone;
            text = text.matches("(?s).*(^|\\n)timezone=.*") ? text.replaceAll("(?m)^timezone=.*$", java.util.regex.Matcher.quoteReplacement(line))
                : text + (text.endsWith("\n") ? "" : "\n") + "# time zone for /phonerelay activity times\n" + line + "\n";
            Files.writeString(cfg, text);
        } catch (IOException e) { System.err.println("[relay] couldn't save timezone: " + e); }
    }

    public String redirect() { return config.getProperty("redirect", "").trim(); }

    public void setRedirect(String to) {
        config.setProperty("redirect", to == null ? "" : to.trim());
        try {
            Path cfg = base.resolve("relay.properties");
            String text = Files.readString(cfg);
            String line = "redirect=" + config.getProperty("redirect");
            text = text.matches("(?s).*(^|\\n)redirect=.*") ? text.replaceAll("(?m)^redirect=.*$", java.util.regex.Matcher.quoteReplacement(line))
                : text + (text.endsWith("\n") ? "" : "\n") + "# phones are sent to this relay instead (moving hosts); empty = work normally\n" + line + "\n";
            Files.writeString(cfg, text);
        } catch (IOException e) { System.err.println("[relay] couldn't save redirect: " + e); }
        if (!redirect().isEmpty()) for (Conn c : online.values()) c.moved(redirect());
    }

    /** @param base folder for relay.properties and relay-data (the plugin's data folder when run as a plugin) */
    public RelayServer(Path base) throws IOException { this(base, 25590); }

    public RelayServer(Path base, int defaultPort) throws IOException {
        this.base = base;
        Files.createDirectories(base);
        Path cfg = base.resolve("relay.properties");
        if (Files.exists(cfg) && defaultPort != 25590) {
            // a file written by an older version with the old default port: move it to the new default
            String old = Files.readString(cfg);
            if (old.contains("\nport=25590\n")) Files.writeString(cfg, old.replace("\nport=25590\n", "\nport=" + defaultPort + "\n"));
        }
        if (!Files.exists(cfg)) {
            Files.writeString(cfg, """
                # Phone relay settings
                # Port the phones connect to. It must be a port allocated to this server (TCP).
                port=%d
                # true = check every login with Mojang, like an online-mode server.
                # Only set false if your players use offline/cracked accounts (anyone could then pretend to be anyone).
                online-mode=true
                # Biggest photo a player can send, in kilobytes
                max-image-kb=1024
                # Gram (photo posts): posts kept per player, space for all pictures (MB), seconds between posts
                gram-max-posts=100
                gram-max-mb=500
                gram-cooldown-seconds=15
                # Videos (Messages and Instacraft): biggest single video, and space for all of them (MB)
                max-video-mb=16
                media-max-mb=2000
                # Call voice/video go over UDP on this port (default: the same number as port, which most hosts
                # already open for UDP too). If it can't be used, calls just use the normal connection.
                udp-port=%d
                """.formatted(defaultPort, defaultPort));
            System.out.println("[relay] wrote default relay.properties");
        }
        try (InputStream in = Files.newInputStream(cfg)) { config.load(in); }
        onlineMode = Boolean.parseBoolean(config.getProperty("online-mode", "true").trim());
        maxImageBytes = Integer.parseInt(config.getProperty("max-image-kb", "1024").trim()) * 1024;
        // a copy of everything next to the plugin folder, put back if relay-data ever goes missing
        backup = new Backup(base);
        backup.restoreIfNeeded();
        Files.createDirectories(base.resolve("relay-data"));
        store = new Store(base.resolve("relay-data").resolve("data.json"));
        media = new Media(this, base.resolve("relay-data"));
        gram = new Gram(this, base.resolve("relay-data"));
        snaps = new Snaps(this, base.resolve("relay-data"));
        roles = new Roles(this, base.resolve("relay-data"));
        Thread saver = new Thread(() -> {
            while (!stopping) {
                try { Thread.sleep(5 * 60_000L); } catch (InterruptedException e) { return; }
                if (gram != null) gram.save();
                backup.sync();
            }
        }, "relay-backup");
        saver.setDaemon(true);
        saver.start();
    }

    public int port() { return Integer.parseInt(config.getProperty("port", "25590").trim()); }

    /** closes the listening socket and every connection */
    public void stop() {
        stopping = true;
        if (udp != null) udp.stop();
        ServerSocket ss = serverSocket;
        if (ss != null) try { ss.close(); } catch (IOException ignored) {}
        for (Conn c : online.values()) { if (c.uuid != null) store.sessionEnd(c.uuid); c.close(); }
        store.close();
        if (gram != null) gram.save();
        backup.sync();
    }

    public void run() throws IOException {
        int port = Integer.parseInt(config.getProperty("port", "25590").trim());
        var exec = Executors.newVirtualThreadPerTaskExecutor();
        udp = new Udp(this, Integer.parseInt(config.getProperty("udp-port", String.valueOf(port)).trim()));
        udp.start();
        Thread reaper = Thread.ofPlatform().daemon().name("relay-reaper").start(this::reapLoop);
        try (ServerSocket server = new ServerSocket(port)) {
            serverSocket = server;
            System.out.println("[relay] listening on port " + port + " (online-mode=" + onlineMode + ")");
            while (!stopping) {
                Socket s;
                try { s = server.accept(); } catch (IOException e) { if (stopping) break; throw e; }
                s.setTcpNoDelay(true);
                s.setSoTimeout(60_000);
                exec.submit(() -> new Conn(this, s).run());
            }
        } finally {
            reaper.interrupt();
            exec.shutdownNow();
        }
    }

    private void reapLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
            long now = System.currentTimeMillis();
            for (Call c : calls.values()) {
                if (!c.answered && now - c.created > 45_000) { endCall(c, "missed", null); continue; }
                // someone added to a group call who never picked up
                for (var e : c.invited.entrySet()) if (c.answered && now - e.getValue() > 45_000) leaveCall(c, e.getKey(), "missed");
            }
        }
    }

    // ---------- Mojang ----------

    /** @return {uuid, name} if Mojang confirms the player joined with this serverId */
    String[] hasJoined(String name, String serverId) {
        try {
            URI uri = URI.create("https://sessionserver.mojang.com/session/minecraft/hasJoined?username="
                + URLEncoder.encode(name, "UTF-8") + "&serverId=" + URLEncoder.encode(serverId, "UTF-8"));
            var res = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200 || res.body().isBlank()) return null;
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
            return new String[]{dashed(o.get("id").getAsString()), o.get("name").getAsString()};
        } catch (Exception e) {
            System.err.println("[relay] hasJoined failed: " + e);
            return null;
        }
    }

    /** @return {uuid, exactName} for a Minecraft username, or null */
    String[] lookup(String name) {
        String known = store.uuidByName(name);
        if (known != null) return new String[]{known, store.name(known)};
        if (!onlineMode) return null;
        try {
            URI uri = URI.create("https://api.mojang.com/users/profiles/minecraft/" + URLEncoder.encode(name, "UTF-8"));
            var res = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200 || res.body().isBlank()) return null;
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
            return new String[]{dashed(o.get("id").getAsString()), o.get("name").getAsString()};
        } catch (Exception e) {
            return null;
        }
    }

    static String dashed(String id) {
        if (id.contains("-")) return id.toLowerCase(Locale.ROOT);
        return (id.substring(0, 8) + "-" + id.substring(8, 12) + "-" + id.substring(12, 16) + "-"
            + id.substring(16, 20) + "-" + id.substring(20)).toLowerCase(Locale.ROOT);
    }

    // ---------- helpers used by connections ----------

    void send(String uuid, JsonObject json, byte[] data) {
        Conn c = online.get(uuid);
        if (c != null) c.send(json, data);
    }

    JsonObject person(String uuid) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", uuid);
        o.addProperty("name", store.name(uuid));
        Conn c = online.get(uuid);
        o.addProperty("online", c != null);
        if (c != null && c.status != null) o.addProperty("status", c.status);
        long av = store.avatarVersion(uuid);
        if (av != 0) o.addProperty("av", av);
        return o;
    }

    void broadcastPresence(String uuid) {
        JsonObject p = person(uuid);
        p.addProperty("t", "presence");
        for (String other : store.contacts(uuid)) send(other, p, null);
    }

    void broadcastPhone(Conn from, String srv, int state) {
        JsonObject o = new JsonObject();
        o.addProperty("t", "pstate");
        o.addProperty("uuid", from.uuid);
        o.addProperty("s", state);
        o.addProperty("case", from.caseColor);
        for (Conn c : online.values()) if (c != from && srv.equals(c.srv)) c.send(o, null);
    }

    void broadcastNearby(Conn from, String srv, JsonObject o, byte[] data) {
        for (Conn c : online.values()) if (c != from && srv.equals(c.srv)) c.send(o, data);
    }

    Call activeCallOf(String uuid) {
        for (Call c : calls.values()) if (c.has(uuid)) return c;
        return null;
    }

    void endCall(Call c, String reason, String by) {
        if (calls.remove(c.id) == null) return;
        JsonObject o = new JsonObject();
        o.addProperty("t", "hangup");
        o.addProperty("callId", c.id);
        o.addProperty("reason", reason);
        java.util.Set<String> all = new java.util.HashSet<>(c.joined);
        all.addAll(c.invited.keySet());
        all.add(c.caller);
        all.add(c.callee);
        for (String u : all) if (!u.equals(by)) send(u, o, null);
    }

    /**
     * Someone leaves a call (hangs up, declines, drops, or never answers). Two-person calls simply end;
     * a group call goes on while two people are still in it.
     */
    void leaveCall(Call c, String uuid, String reason) {
        boolean wasIn = c.joined.remove(uuid);
        boolean wasRung = c.invited.remove(uuid) != null;
        if (!wasIn && !wasRung) return;
        if (!c.group) { endCall(c, reason, uuid); return; }
        JsonObject left = new JsonObject();
        left.addProperty("t", "left");
        left.addProperty("callId", c.id);
        left.addProperty("uuid", uuid);
        left.addProperty("reason", reason);
        for (String u : c.joined) send(u, left, null);
        if (!wasIn) {
            // they never picked up: their phone stops ringing
            JsonObject h = new JsonObject();
            h.addProperty("t", "hangup");
            h.addProperty("callId", c.id);
            h.addProperty("reason", reason);
            send(uuid, h, null);
        }
        if (c.joined.size() <= 1 && c.invited.isEmpty()) endCall(c, "ended", null);
    }

    static void closeQuietly(Socket s) {
        try { s.close(); } catch (IOException ignored) {}
    }
}
