package dev.phonemod.relay;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

public final class Media {
   static final int CHUNK = 524288;
   private final Path dir;
   final long maxVideo;
   final long maxTotal;

   Media(RelayServer relay, Path dataDir) {
      this.dir = dataDir.resolve("media");
      this.maxVideo = Long.parseLong(relay.config.getProperty("max-video-mb", "16").trim()) * 1024L * 1024L;
      this.maxTotal = Long.parseLong(relay.config.getProperty("media-max-mb", "2000").trim()) * 1024L * 1024L;
   }

   private Path file(String id) {
      return this.dir.resolve(id.replaceAll("[^0-9a-zA-Z-]", "") + ".pvid");
   }

   public boolean exists(String id) {
      return id != null && Files.exists(this.file(id));
   }

   void onUp(Conn c, Frames.Frame f) {
      String uid = f.str("uid");
      if (uid != null) {
         int idx = f.json().get("idx").getAsInt();
         int total = f.json().get("total").getAsInt();
         Media.Upload u = c.uploads.computeIfAbsent(uid, k -> new Media.Upload());
         if (idx != u.next) {
            c.uploads.remove(uid);
            this.fail(c, uid, "Upload went wrong. Try again.");
         } else {
            u.next++;
            u.buf.writeBytes(f.data());
            if (u.buf.size() > this.maxVideo) {
               c.uploads.remove(uid);
               this.fail(c, uid, "That video is too long to send.");
            } else if (idx >= total - 1) {
               c.uploads.remove(uid);
               String id = UUID.randomUUID().toString();

               try {
                  Files.createDirectories(this.dir);
                  Files.write(this.file(id), u.buf.toByteArray());
                  this.trim();
               } catch (Exception var9) {
                  this.fail(c, uid, "Couldn't save the video.");
                  return;
               }

               JsonObject ok = Conn.msg("up_ok");
               ok.addProperty("uid", uid);
               ok.addProperty("media", id);
               c.send(ok, null);
            }
         }
      }
   }

   private void fail(Conn c, String uid, String text) {
      JsonObject o = Conn.msg("up_ok");
      o.addProperty("uid", uid);
      o.addProperty("error", text);
      c.send(o, null);
   }

   void onGet(Conn c, Frames.Frame f) {
      String id = f.str("id");
      if (id != null) {
         byte[] b;
         try {
            b = Files.readAllBytes(this.file(id));
         } catch (Exception var8) {
            JsonObject o = Conn.msg("media");
            o.addProperty("id", id);
            o.addProperty("missing", true);
            c.send(o, null);
            return;
         }

         int total = Math.max(1, (b.length + 524288 - 1) / 524288);

         for (int i = 0; i < total; i++) {
            JsonObject o = Conn.msg("media");
            o.addProperty("id", id);
            o.addProperty("idx", i);
            o.addProperty("total", total);
            c.send(o, Arrays.copyOfRange(b, i * 524288, Math.min(b.length, (i + 1) * 524288)));
         }
      }
   }

   public synchronized void delete(String id) {
      try {
         Files.deleteIfExists(this.file(id));
      } catch (Exception var3) {
      }
   }

   private synchronized void trim() {
      try (Stream<Path> s = Files.list(this.dir)) {
         List<Path> all = new ArrayList<>(s.toList());
         all.sort(Comparator.comparingLong(px -> px.toFile().lastModified()));
         long total = 0L;

         for (Path p : all) {
            total += Files.size(p);
         }

         for (Path p : all) {
            if (total <= this.maxTotal) {
               break;
            }

            total -= Files.size(p);
            Files.deleteIfExists(p);
         }
      } catch (Exception var9) {
      }
   }

   static final class Upload {
      final ByteArrayOutputStream buf = new ByteArrayOutputStream();
      int next;
   }
}
