package dev.phonemod.phone.net;

import com.google.gson.JsonObject;
import dev.phonemod.phone.media.Photos;
import net.minecraft.client.Minecraft;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Sends videos to the relay in pieces and fetches them back (kept as media_<id>.pvid). */
public final class MediaClient {
    /** small pieces, so an upload never holds up a call's voice for long */
    private static final int CHUNK = 32 * 1024;
    private static final Map<String, BiConsumer<String, String>> uploads = new HashMap<>();
    private static final Map<String, ByteArrayOutputStream> downloads = new HashMap<>();
    private static final Map<String, Float> progress = new HashMap<>();
    private static final java.util.Set<String> missing = new java.util.HashSet<>();

    private MediaClient() {}

    public static Path cached(String id) { return Photos.mediaDir().resolve("media_" + id.replaceAll("[^0-9a-zA-Z-]", "") + ".pvid"); }

    /** uploads a file; done gets (media id, null) or (null, error) on the game thread */
    public static void upload(Path file, BiConsumer<String, String> done) {
        dev.phonemod.phone.media.Images.WORKER.submit(() -> {
            byte[] b;
            // made small enough for the relay (default limit 16 MB); your camera roll keeps the full one
            try { b = dev.phonemod.phone.media.Video.isVideo(file) ? dev.phonemod.phone.media.Video.forSending(file, 15L * 1024 * 1024) : Files.readAllBytes(file); } catch (Exception e) {
                Minecraft.getInstance().execute(() -> done.accept(null, "Couldn't read the video."));
                return;
            }
            Minecraft.getInstance().execute(() -> {
                String uid = UUID.randomUUID().toString();
                uploads.put(uid, (id, err) -> {
                    if (id != null) {
                        // keep our own copy under its relay id, so it plays without downloading
                        try { Files.write(cached(id), b); } catch (Exception ignored) {}
                    }
                    done.accept(id, err);
                });
                int total = Math.max(1, (b.length + CHUNK - 1) / CHUNK);
                for (int i = 0; i < total; i++) {
                    JsonObject o = RelayClient.msg("up");
                    o.addProperty("uid", uid);
                    o.addProperty("idx", i);
                    o.addProperty("total", total);
                    if (!RelayClient.get().send(o, java.util.Arrays.copyOfRange(b, i * CHUNK, Math.min(b.length, (i + 1) * CHUNK)))) {
                        uploads.remove(uid);
                        done.accept(null, "No connection");
                        return;
                    }
                }
            });
        });
    }

    /** the video for a media id once it's here (starts downloading it the first time) */
    public static Path get(String id) {
        if (id == null) return null;
        Path p = cached(id);
        if (Files.exists(p)) return p;
        if (!downloads.containsKey(id) && !missing.contains(id)) {
            downloads.put(id, new ByteArrayOutputStream());
            progress.put(id, 0f);
            JsonObject o = RelayClient.msg("media_get");
            o.addProperty("id", id);
            if (!RelayClient.get().send(o, null)) downloads.remove(id);
        }
        return null;
    }

    /** 0..1 while downloading */
    public static float progress(String id) { return progress.getOrDefault(id, 0f); }

    public static boolean gone(String id) { return missing.contains(id); }

    public static void handle(JsonObject j, byte[] data, String type) {
        if (type.equals("up_ok")) {
            var cb = uploads.remove(j.get("uid").getAsString());
            if (cb != null) cb.accept(j.has("media") ? j.get("media").getAsString() : null, j.has("error") ? j.get("error").getAsString() : null);
            return;
        }
        String id = j.get("id").getAsString();
        if (j.has("missing")) { missing.add(id); downloads.remove(id); return; }
        ByteArrayOutputStream buf = downloads.get(id);
        if (buf == null) return;
        buf.writeBytes(data);
        int idx = j.get("idx").getAsInt(), total = j.get("total").getAsInt();
        progress.put(id, (idx + 1) / (float) total);
        if (idx == total - 1) {
            downloads.remove(id);
            byte[] all = buf.toByteArray();
            dev.phonemod.phone.media.Images.WORKER.submit(() -> {
                try { Files.write(cached(id), all); } catch (Exception ignored) {}
            });
        }
    }
}
