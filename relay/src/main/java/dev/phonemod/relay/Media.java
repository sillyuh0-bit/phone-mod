package dev.phonemod.relay;

import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Videos sent in Messages and posted on Instacraft. They're too big for one frame, so phones upload
 * them in pieces ("up" frames) and fetch them in pieces ("media" frames). Kept in relay-data/media/.
 * Limits (relay.properties): max-video-mb (one video), media-max-mb (all of them; the oldest go first).
 */
public final class Media {
    static final int CHUNK = 512 * 1024;
    private final Path dir;
    final long maxVideo, maxTotal;

    Media(RelayServer relay, Path dataDir) {
        this.dir = dataDir.resolve("media");
        maxVideo = Long.parseLong(relay.config.getProperty("max-video-mb", "16").trim()) * 1024 * 1024;
        maxTotal = Long.parseLong(relay.config.getProperty("media-max-mb", "2000").trim()) * 1024 * 1024;
    }

    private Path file(String id) { return dir.resolve(id.replaceAll("[^0-9a-zA-Z-]", "") + ".pvid"); }

    public boolean exists(String id) { return id != null && Files.exists(file(id)); }

    /** uploads in progress, per connection */
    static final class Upload {
        final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int next;
    }

    void onUp(Conn c, Frames.Frame f) {
        String uid = f.str("uid");
        if (uid == null) return;
        int idx = f.json().get("idx").getAsInt(), total = f.json().get("total").getAsInt();
        Upload u = c.uploads.computeIfAbsent(uid, k -> new Upload());
        if (idx != u.next) { c.uploads.remove(uid); fail(c, uid, "Upload went wrong. Try again."); return; }
        u.next++;
        u.buf.writeBytes(f.data());
        if (u.buf.size() > maxVideo) { c.uploads.remove(uid); fail(c, uid, "That video is too long to send."); return; }
        if (idx < total - 1) return;
        c.uploads.remove(uid);
        String id = UUID.randomUUID().toString();
        try {
            Files.createDirectories(dir);
            Files.write(file(id), u.buf.toByteArray());
            trim();
        } catch (Exception e) { fail(c, uid, "Couldn't save the video."); return; }
        JsonObject ok = Conn.msg("up_ok");
        ok.addProperty("uid", uid);
        ok.addProperty("media", id);
        c.send(ok, null);
    }

    private void fail(Conn c, String uid, String text) {
        JsonObject o = Conn.msg("up_ok");
        o.addProperty("uid", uid);
        o.addProperty("error", text);
        c.send(o, null);
    }

    void onGet(Conn c, Frames.Frame f) {
        String id = f.str("id");
        if (id == null) return;
        byte[] b;
        try { b = Files.readAllBytes(file(id)); } catch (Exception e) {
            JsonObject o = Conn.msg("media");
            o.addProperty("id", id);
            o.addProperty("missing", true);
            c.send(o, null);
            return;
        }
        int total = Math.max(1, (b.length + CHUNK - 1) / CHUNK);
        for (int i = 0; i < total; i++) {
            JsonObject o = Conn.msg("media");
            o.addProperty("id", id);
            o.addProperty("idx", i);
            o.addProperty("total", total);
            c.send(o, Arrays.copyOfRange(b, i * CHUNK, Math.min(b.length, (i + 1) * CHUNK)));
        }
    }

    public synchronized void delete(String id) {
        try { Files.deleteIfExists(file(id)); } catch (Exception ignored) {}
    }

    private synchronized void trim() {
        try (var s = Files.list(dir)) {
            List<Path> all = new ArrayList<>(s.toList());
            all.sort(Comparator.comparingLong(p -> p.toFile().lastModified()));
            long total = 0;
            for (Path p : all) total += Files.size(p);
            for (Path p : all) {
                if (total <= maxTotal) break;
                total -= Files.size(p);
                Files.deleteIfExists(p);
            }
        } catch (Exception ignored) {}
    }
}
