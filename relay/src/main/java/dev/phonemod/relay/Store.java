package dev.phonemod.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Everything the relay remembers between restarts. All methods are synchronized on this. */
public final class Store {
    public static final class Data {
        /** uuid -> last known name */
        public Map<String, String> names = new HashMap<>();
        /** uuid -> contact uuids (always mutual) */
        public Map<String, Set<String>> contacts = new HashMap<>();
        /** target uuid -> uuids that asked to add them */
        public Map<String, Set<String>> requests = new HashMap<>();
        /** uuid -> undelivered messages */
        public Map<String, List<Queued>> queue = new HashMap<>();
        /** profile picture version (time it was set) per player */
        public Map<String, Long> avatars = new HashMap<>();
        /** phones saying "this person was my contact" after the relay forgot it: uuid -> who they claim */
        public Map<String, Set<String>> claims = new HashMap<>();
        /** uuid -> when they were last connected (ms) */
        public Map<String, Long> lastSeen = new HashMap<>();
    }

    public static final class Queued {
        public String json;      // the message frame header as sent to the recipient
        public String dataB64;   // optional attachment
        public long ts;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_QUEUE = 300;

    private final Path file;
    private Data data = new Data();
    private final AtomicBoolean dirty = new AtomicBoolean();
    private final ScheduledExecutorService saver = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "relay-save"); t.setDaemon(true); return t;
    });

    public Store(Path file) {
        this.file = file;
        Path bak = file.resolveSibling(file.getFileName() + ".bak");
        Data d = read(file);
        if (d == null && Files.exists(bak)) {
            d = read(bak);
            if (d != null) System.err.println("[relay] " + file.getFileName() + " was missing or broken: restored from the backup");
        }
        if (d != null) data = d;
        if (data.names == null) data.names = new HashMap<>();
        if (data.contacts == null) data.contacts = new HashMap<>();
        if (data.requests == null) data.requests = new HashMap<>();
        if (data.queue == null) data.queue = new HashMap<>();
        if (data.avatars == null) data.avatars = new HashMap<>();
        if (data.claims == null) data.claims = new HashMap<>();
        if (data.lastSeen == null) data.lastSeen = new HashMap<>();
        int links = 0;
        for (Set<String> c : data.contacts.values()) links += c.size();
        System.out.println("[relay] loaded " + data.names.size() + " players and " + links / 2 + " contact pairs from " + file.toAbsolutePath());
        // keep a copy of what loaded fine, in case the main file is ever lost
        if (d != null) try { Files.copy(file.toAbsolutePath(), bak.toAbsolutePath(), StandardCopyOption.REPLACE_EXISTING); } catch (Exception ignored) {}
        saver.scheduleWithFixedDelay(this::saveIfDirty, 5, 5, TimeUnit.SECONDS);
        Runtime.getRuntime().addShutdownHook(new Thread(this::saveIfDirty));
    }

    private static Data read(Path f) {
        if (!Files.exists(f)) return null;
        try {
            Type t = new TypeToken<Data>() {}.getType();
            return GSON.fromJson(Files.readString(f), t);
        } catch (Exception e) {
            System.err.println("[relay] could not read " + f + ": " + e);
            try { Files.copy(f, f.resolveSibling(f.getFileName() + ".broken-" + System.currentTimeMillis())); } catch (Exception ignored) {}
            return null;
        }
    }

    public void flush() { saveIfDirty(); }

    /** saves and stops the background saver (the relay is shutting down or being reloaded) */
    public void close() {
        saver.shutdownNow();
        saveIfDirty();
        closed = true;
    }

    private volatile boolean closed;
    private long lastError;

    private void saveIfDirty() {
        if (closed || !dirty.getAndSet(false)) return;
        String json;
        synchronized (this) { json = GSON.toJson(data); }
        try {
            // the folder may have been deleted while running: make it again
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, json);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            long now = System.currentTimeMillis();
            if (now - lastError > 60_000) { lastError = now; System.err.println("[relay] save failed: " + e); }
            dirty.set(true);
        }
    }

    private void touch() { dirty.set(true); }

    public synchronized void seen(String uuid, String name) {
        if (!name.equals(data.names.get(uuid))) { data.names.put(uuid, name); touch(); }
        lastSeen(uuid);
    }

    public synchronized void lastSeen(String uuid) { data.lastSeen.put(uuid, System.currentTimeMillis()); touch(); }

    /** when they were last on (0 = before this was recorded) */
    public synchronized long lastSeenAt(String uuid) { return data.lastSeen.getOrDefault(uuid, 0L); }

    public synchronized String name(String uuid) { return data.names.getOrDefault(uuid, "?"); }

    public synchronized String nameOf(String uuid) { return name(uuid); }

    public synchronized Map<String, String> allNames() { return new HashMap<>(data.names); }

    public synchronized String uuidByName(String name) {
        for (var e : data.names.entrySet()) if (e.getValue().equalsIgnoreCase(name)) return e.getKey();
        return null;
    }

    public synchronized Set<String> contacts(String uuid) {
        return new HashSet<>(data.contacts.getOrDefault(uuid, Set.of()));
    }

    /** they have a contact in common (enough to talk in a group chat) */
    public synchronized boolean shareContact(String a, String b) {
        Set<String> ca = data.contacts.getOrDefault(a, Set.of()), cb = data.contacts.getOrDefault(b, Set.of());
        for (String c : ca) if (cb.contains(c)) return true;
        return false;
    }

    public synchronized boolean areContacts(String a, String b) {
        return data.contacts.getOrDefault(a, Set.of()).contains(b);
    }

    public synchronized Set<String> incomingRequests(String uuid) {
        return new HashSet<>(data.requests.getOrDefault(uuid, Set.of()));
    }

    public synchronized Set<String> outgoingRequests(String uuid) {
        Set<String> out = new HashSet<>();
        for (var e : data.requests.entrySet()) if (e.getValue().contains(uuid)) out.add(e.getKey());
        return out;
    }

    /** @return true if this created a new request (false if already contacts or already pending) */
    public synchronized boolean request(String from, String to) {
        if (areContacts(from, to)) return false;
        boolean added = data.requests.computeIfAbsent(to, k -> new HashSet<>()).add(from);
        if (added) touch();
        return added;
    }

    public synchronized boolean hasRequest(String from, String to) {
        return data.requests.getOrDefault(to, Set.of()).contains(from);
    }

    public synchronized void clearRequest(String from, String to) {
        Set<String> s = data.requests.get(to);
        if (s != null && s.remove(from)) { if (s.isEmpty()) data.requests.remove(to); touch(); }
    }

    public synchronized void link(String a, String b) {
        data.contacts.computeIfAbsent(a, k -> new HashSet<>()).add(b);
        data.contacts.computeIfAbsent(b, k -> new HashSet<>()).add(a);
        clearRequest(a, b);
        clearRequest(b, a);
        touch();
    }

    /**
     * a phone remembers b as a contact but the relay doesn't (its data was lost): links them once
     * both phones have said so. @return true if that linked them just now
     */
    public synchronized boolean claim(String a, String b) {
        if (a.equals(b) || areContacts(a, b)) return false;
        Set<String> back = data.claims.get(b);
        if (back != null && back.remove(a)) {
            if (back.isEmpty()) data.claims.remove(b);
            Set<String> mine = data.claims.get(a);
            if (mine != null) { mine.remove(b); if (mine.isEmpty()) data.claims.remove(a); }
            link(a, b);
            return true;
        }
        if (data.claims.computeIfAbsent(a, k -> new HashSet<>()).add(b)) touch();
        return false;
    }

    public synchronized void unlink(String a, String b) {
        Set<String> s = data.contacts.get(a); if (s != null) s.remove(b);
        s = data.contacts.get(b); if (s != null) s.remove(a);
        s = data.claims.get(a); if (s != null) s.remove(b);
        s = data.claims.get(b); if (s != null) s.remove(a);
        touch();
    }

    private java.nio.file.Path avatarFile(String uuid) {
        return file.resolveSibling("avatars").resolve(uuid.replaceAll("[^0-9a-f-]", "") + ".img");
    }

    public synchronized long avatarVersion(String uuid) {
        Long v = data.avatars.get(uuid);
        return v == null ? 0 : v;
    }

    public synchronized byte[] avatar(String uuid) {
        if (avatarVersion(uuid) == 0) return new byte[0];
        try { return java.nio.file.Files.readAllBytes(avatarFile(uuid)); } catch (Exception e) { return new byte[0]; }
    }

    public synchronized void setAvatar(String uuid, byte[] img) {
        try {
            java.nio.file.Path p = avatarFile(uuid);
            if (img.length == 0) {
                java.nio.file.Files.deleteIfExists(p);
                data.avatars.remove(uuid);
            } else {
                java.nio.file.Files.createDirectories(p.getParent());
                java.nio.file.Files.write(p, img);
                data.avatars.put(uuid, System.currentTimeMillis());
            }
            touch();
            saveIfDirty();
        } catch (Exception e) {
            System.err.println("[relay] couldn't save picture: " + e);
        }
    }

    public synchronized void enqueue(String to, String json, byte[] attachment) {
        List<Queued> q = data.queue.computeIfAbsent(to, k -> new ArrayList<>());
        Queued m = new Queued();
        m.json = json;
        m.dataB64 = attachment == null || attachment.length == 0 ? null : Base64.getEncoder().encodeToString(attachment);
        m.ts = System.currentTimeMillis();
        q.add(m);
        while (q.size() > MAX_QUEUE) q.remove(0);
        touch();
    }

    public synchronized List<Queued> drain(String uuid) {
        List<Queued> q = data.queue.remove(uuid);
        if (q != null) touch();
        return q == null ? List.of() : q;
    }
}
