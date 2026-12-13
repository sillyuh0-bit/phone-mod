package dev.phonemod.phone.media;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.data.Json;
import dev.phonemod.phone.data.Settings;
import net.minecraft.client.Minecraft;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Saved Spotify playlists (and albums, artists): you paste a link once; its name and cover come from
 * Spotify's public link preview (no login), and tapping it opens it in the Spotify app on your computer.
 */
public final class SpotifyLinks {
    /** kind = playlist / album / artist / track */
    public record Link(String kind, String id, String title, String cover) {
        public String uri() { return "spotify:" + kind + ":" + id; }
        public String url() { return "https://open.spotify.com/" + kind + "/" + id; }
    }

    private static final Pattern URL = Pattern.compile("open\\.spotify\\.com/(?:intl-[a-z]{2}(?:-[A-Za-z]{2})?/)?(playlist|album|artist|track)/([A-Za-z0-9]{10,40})");
    private static final Pattern URI_P = Pattern.compile("spotify:(playlist|album|artist|track):([A-Za-z0-9]{10,40})");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
    /** a link being looked up (shown as "Adding...") */
    public static volatile int adding;

    private SpotifyLinks() {}

    public static List<Link> all() {
        List<Link> out = new ArrayList<>();
        for (String s : Settings.get().spotifyLinks) {
            String[] p = s.split("\t", -1);
            if (p.length >= 2) out.add(new Link(p[0], p[1], p.length > 2 ? p[2] : "", p.length > 3 ? p[3] : ""));
        }
        return out;
    }

    /** kind and id from a pasted link, or null */
    public static String[] parse(String input) {
        if (input == null) return null;
        Matcher m = URL.matcher(input);
        if (m.find()) return new String[]{m.group(1), m.group(2)};
        m = URI_P.matcher(input);
        if (m.find()) return new String[]{m.group(1), m.group(2)};
        return null;
    }

    /** adds a pasted link; false if it isn't a Spotify link */
    public static boolean add(String input) {
        String[] k = parse(input);
        if (k == null) return false;
        for (Link l : all()) if (l.id().equals(k[1])) { Phone.get().notify("Music", "That one's already saved", null, "music", null); return true; }
        adding++;
        Images.WORKER.submit(() -> {
            String title = cap(k[0]) , cover = "";
            try {
                String oembed = "https://open.spotify.com/oembed?url=" + java.net.URLEncoder.encode("https://open.spotify.com/" + k[0] + "/" + k[1], java.nio.charset.StandardCharsets.UTF_8);
                HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(oembed)).timeout(Duration.ofSeconds(10))
                    .header("User-Agent", "NoxPhone").GET().build(), HttpResponse.BodyHandlers.ofString());
                if (r.statusCode() == 200) {
                    JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
                    if (o.has("title")) title = o.get("title").getAsString();
                    if (o.has("thumbnail_url")) {
                        HttpResponse<byte[]> img = HTTP.send(HttpRequest.newBuilder(URI.create(o.get("thumbnail_url").getAsString())).timeout(Duration.ofSeconds(10))
                            .header("User-Agent", "NoxPhone").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                        if (img.statusCode() == 200) {
                            Path f = coverFile(k[1]);
                            Files.write(f, img.body());
                            cover = f.getFileName().toString();
                        }
                    }
                }
            } catch (Exception e) {
                System.err.println("[phone] spotify link preview failed: " + e);
            }
            String t = title.replace('\t', ' ').replace('\n', ' '), c = cover;
            Minecraft.getInstance().execute(() -> {
                adding = Math.max(0, adding - 1);
                Settings.get().spotifyLinks.add(0, k[0] + "\t" + k[1] + "\t" + t + "\t" + c);
                Settings.get().save();
            });
        });
        return true;
    }

    public static void remove(Link l) {
        Settings.get().spotifyLinks.removeIf(s -> s.split("\t", -1).length > 1 && s.split("\t", -1)[1].equals(l.id()));
        Settings.get().save();
        try { Files.deleteIfExists(coverFile(l.id())); } catch (Exception ignored) {}
    }

    /** opens it in the Spotify app on this computer (or the website when there's no app) */
    public static void open(Link l) {
        try {
            net.minecraft.util.Util.getPlatform().openUri(URI.create(l.uri()));
        } catch (Exception e) {
            try { net.minecraft.util.Util.getPlatform().openUri(URI.create(l.url())); } catch (Exception ignored) {}
        }
        NowPlaying.wake();
    }

    public static Path coverFile(String id) { return Json.dir("spotify").resolve(id.replaceAll("[^A-Za-z0-9]", "") + ".jpg"); }

    /** the cover picture (small), or null */
    public static DynImage cover(Link l) {
        if (l.cover() == null || l.cover().isEmpty()) return null;
        Path f = Json.dir("spotify").resolve(l.cover());
        return Files.exists(f) ? Images.file(f, 256) : null;
    }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
}
