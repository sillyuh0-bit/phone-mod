package dev.phonemod.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Store {
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
   private static final int MAX_QUEUE = 300;
   private final Path file;
   private Store.Data data = new Store.Data();
   private final AtomicBoolean dirty = new AtomicBoolean();
   private final ScheduledExecutorService saver = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "relay-save");
      t.setDaemon(true);
      return t;
   });
   private volatile boolean closed;
   private long lastError;

   public Store(Path file) {
      this.file = file;
      Path bak = file.resolveSibling(file.getFileName() + ".bak");
      Store.Data d = read(file);
      if (d == null && Files.exists(bak)) {
         d = read(bak);
         if (d != null) {
            System.err.println("[relay] " + file.getFileName() + " was missing or broken: restored from the backup");
         }
      }

      if (d != null) {
         this.data = d;
      }

      if (this.data.names == null) {
         this.data.names = new HashMap<>();
      }

      if (this.data.contacts == null) {
         this.data.contacts = new HashMap<>();
      }

      if (this.data.requests == null) {
         this.data.requests = new HashMap<>();
      }

      if (this.data.queue == null) {
         this.data.queue = new HashMap<>();
      }

      if (this.data.avatars == null) {
         this.data.avatars = new HashMap<>();
      }

      if (this.data.claims == null) {
         this.data.claims = new HashMap<>();
      }

      int links = 0;

      for (Set<String> c : this.data.contacts.values()) {
         links += c.size();
      }

      System.out.println("[relay] loaded " + this.data.names.size() + " players and " + links / 2 + " contact pairs from " + file.toAbsolutePath());
      if (d != null) {
         try {
            Files.copy(file.toAbsolutePath(), bak.toAbsolutePath(), StandardCopyOption.REPLACE_EXISTING);
         } catch (Exception var7) {
         }
      }

      this.saver.scheduleWithFixedDelay(this::saveIfDirty, 5L, 5L, TimeUnit.SECONDS);
      Runtime.getRuntime().addShutdownHook(new Thread(this::saveIfDirty));
   }

   private static Store.Data read(Path f) {
      if (!Files.exists(f)) {
         return null;
      } else {
         try {
            Type t = (new TypeToken<Store.Data>() {}).getType();
            return (Store.Data)GSON.fromJson(Files.readString(f), t);
         } catch (Exception var4) {
            System.err.println("[relay] could not read " + f + ": " + var4);

            try {
               Files.copy(f, f.resolveSibling(f.getFileName() + ".broken-" + System.currentTimeMillis()));
            } catch (Exception var3) {
            }

            return null;
         }
      }
   }

   public void flush() {
      this.saveIfDirty();
   }

   public void close() {
      this.saver.shutdownNow();
      this.saveIfDirty();
      this.closed = true;
   }

   private void saveIfDirty() {
      if (!this.closed && this.dirty.getAndSet(false)) {
         String json;
         synchronized (this) {
            json = GSON.toJson(this.data);
         }

         try {
            Files.createDirectories(this.file.toAbsolutePath().getParent());
            Path tmp = this.file.resolveSibling(this.file.getFileName() + ".tmp");
            Files.writeString(tmp, json);
            Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (IOException var6) {
            long now = System.currentTimeMillis();
            if (now - this.lastError > 60000L) {
               this.lastError = now;
               System.err.println("[relay] save failed: " + var6);
            }

            this.dirty.set(true);
         }
      }
   }

   private void touch() {
      this.dirty.set(true);
   }

   public synchronized void seen(String uuid, String name) {
      if (!name.equals(this.data.names.get(uuid))) {
         this.data.names.put(uuid, name);
         this.touch();
      }
   }

   public synchronized String name(String uuid) {
      return this.data.names.getOrDefault(uuid, "?");
   }

   public synchronized String nameOf(String uuid) {
      return this.name(uuid);
   }

   public synchronized Map<String, String> allNames() {
      return new HashMap<>(this.data.names);
   }

   public synchronized String uuidByName(String name) {
      for (Entry<String, String> e : this.data.names.entrySet()) {
         if (e.getValue().equalsIgnoreCase(name)) {
            return e.getKey();
         }
      }

      return null;
   }

   public synchronized Set<String> contacts(String uuid) {
      return new HashSet<>(this.data.contacts.getOrDefault(uuid, Set.of()));
   }

   public synchronized boolean shareContact(String a, String b) {
      Set<String> ca = this.data.contacts.getOrDefault(a, Set.of());
      Set<String> cb = this.data.contacts.getOrDefault(b, Set.of());

      for (String c : ca) {
         if (cb.contains(c)) {
            return true;
         }
      }

      return false;
   }

   public synchronized boolean areContacts(String a, String b) {
      return this.data.contacts.getOrDefault(a, Set.of()).contains(b);
   }

   public synchronized Set<String> incomingRequests(String uuid) {
      return new HashSet<>(this.data.requests.getOrDefault(uuid, Set.of()));
   }

   public synchronized Set<String> outgoingRequests(String uuid) {
      Set<String> out = new HashSet<>();

      for (Entry<String, Set<String>> e : this.data.requests.entrySet()) {
         if (e.getValue().contains(uuid)) {
            out.add(e.getKey());
         }
      }

      return out;
   }

   public synchronized boolean request(String from, String to) {
      if (this.areContacts(from, to)) {
         return false;
      } else {
         boolean added = this.data.requests.computeIfAbsent(to, k -> new HashSet<>()).add(from);
         if (added) {
            this.touch();
         }

         return added;
      }
   }

   public synchronized boolean hasRequest(String from, String to) {
      return this.data.requests.getOrDefault(to, Set.of()).contains(from);
   }

   public synchronized void clearRequest(String from, String to) {
      Set<String> s = this.data.requests.get(to);
      if (s != null && s.remove(from)) {
         if (s.isEmpty()) {
            this.data.requests.remove(to);
         }

         this.touch();
      }
   }

   public synchronized void link(String a, String b) {
      this.data.contacts.computeIfAbsent(a, k -> new HashSet<>()).add(b);
      this.data.contacts.computeIfAbsent(b, k -> new HashSet<>()).add(a);
      this.clearRequest(a, b);
      this.clearRequest(b, a);
      this.touch();
   }

   public synchronized boolean claim(String a, String b) {
      if (!a.equals(b) && !this.areContacts(a, b)) {
         Set<String> back = this.data.claims.get(b);
         if (back != null && back.remove(a)) {
            if (back.isEmpty()) {
               this.data.claims.remove(b);
            }

            Set<String> mine = this.data.claims.get(a);
            if (mine != null) {
               mine.remove(b);
               if (mine.isEmpty()) {
                  this.data.claims.remove(a);
               }
            }

            this.link(a, b);
            return true;
         } else {
            if (this.data.claims.computeIfAbsent(a, k -> new HashSet<>()).add(b)) {
               this.touch();
            }

            return false;
         }
      } else {
         return false;
      }
   }

   public synchronized void unlink(String a, String b) {
      Set<String> s = this.data.contacts.get(a);
      if (s != null) {
         s.remove(b);
      }

      s = this.data.contacts.get(b);
      if (s != null) {
         s.remove(a);
      }

      s = this.data.claims.get(a);
      if (s != null) {
         s.remove(b);
      }

      s = this.data.claims.get(b);
      if (s != null) {
         s.remove(a);
      }

      this.touch();
   }

   private Path avatarFile(String uuid) {
      return this.file.resolveSibling("avatars").resolve(uuid.replaceAll("[^0-9a-f-]", "") + ".img");
   }

   public synchronized long avatarVersion(String uuid) {
      Long v = this.data.avatars.get(uuid);
      return v == null ? 0L : v;
   }

   public synchronized byte[] avatar(String uuid) {
      if (this.avatarVersion(uuid) == 0L) {
         return new byte[0];
      } else {
         try {
            return Files.readAllBytes(this.avatarFile(uuid));
         } catch (Exception var3) {
            return new byte[0];
         }
      }
   }

   public synchronized void setAvatar(String uuid, byte[] img) {
      try {
         Path p = this.avatarFile(uuid);
         if (img.length == 0) {
            Files.deleteIfExists(p);
            this.data.avatars.remove(uuid);
         } else {
            Files.createDirectories(p.getParent());
            Files.write(p, img);
            this.data.avatars.put(uuid, System.currentTimeMillis());
         }

         this.touch();
         this.saveIfDirty();
      } catch (Exception var4) {
         System.err.println("[relay] couldn't save picture: " + var4);
      }
   }

   public synchronized void enqueue(String to, String json, byte[] attachment) {
      List<Store.Queued> q = this.data.queue.computeIfAbsent(to, k -> new ArrayList<>());
      Store.Queued m = new Store.Queued();
      m.json = json;
      m.dataB64 = attachment != null && attachment.length != 0 ? Base64.getEncoder().encodeToString(attachment) : null;
      m.ts = System.currentTimeMillis();
      q.add(m);

      while (q.size() > 300) {
         q.remove(0);
      }

      this.touch();
   }

   public synchronized List<Store.Queued> drain(String uuid) {
      List<Store.Queued> q = this.data.queue.remove(uuid);
      if (q != null) {
         this.touch();
      }

      return q == null ? List.of() : q;
   }

   public static final class Data {
      public Map<String, String> names = new HashMap<>();
      public Map<String, Set<String>> contacts = new HashMap<>();
      public Map<String, Set<String>> requests = new HashMap<>();
      public Map<String, List<Store.Queued>> queue = new HashMap<>();
      public Map<String, Long> avatars = new HashMap<>();
      public Map<String, Set<String>> claims = new HashMap<>();
   }

   public static final class Queued {
      public String json;
      public String dataB64;
      public long ts;
   }
}
