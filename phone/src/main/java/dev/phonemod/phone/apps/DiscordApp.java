package dev.phonemod.phone.apps;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.net.Roles;
import dev.phonemod.phone.ui.G;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Util;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * The server's Discord: shows the server (name, picture, how many are online) from its invite link and a
 * Join button that opens it in Discord or the browser. The link is set by the server owner on the relay:
 * /phonerelay discord <invite link>
 */
public final class DiscordApp extends BaseApp {
    private static final int BLURPLE = 0xFF5865F2, BG = 0xFF313338, CARD = 0xFF2B2D31, SUB = 0xFFB5BAC1;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    private String loadedFor;
    private volatile String guild, guildId;
    private volatile int members = -1, online = -1;
    private volatile boolean failed;
    private final DynImage icon = new DynImage("discord_server", true);
    private long joinedAt;

    public DiscordApp() { super("discord", "Discord"); }

    @Override public String description() { return "Join the server's Discord"; }

    @Override public boolean lightStatusBar() { return true; }

    @Override public int splashColor() { return BLURPLE; }

    /** the invite's code, from discord.gg/abc, discord.com/invite/abc or just abc */
    static String code(String link) {
        if (link == null) return null;
        String s = link.trim();
        if (s.isEmpty()) return null;
        s = s.replaceFirst("^https?://", "").replaceFirst("^(www\\.)?", "");
        for (String pre : new String[]{"discord.gg/", "discord.com/invite/", "discordapp.com/invite/"})
            if (s.startsWith(pre)) s = s.substring(pre.length());
        int q = s.indexOf('?');
        if (q >= 0) s = s.substring(0, q);
        if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.matches("[A-Za-z0-9-]{2,40}") ? s : null;
    }

    static String url(String link) {
        String c = code(link);
        return c == null ? null : "https://discord.gg/" + c;
    }

    private void load(String link) {
        loadedFor = link;
        guild = null; guildId = null; members = online = -1; failed = false;
        String c = code(link);
        if (c == null) return;
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://discord.com/api/v10/invites/" + c + "?with_counts=true"))
            .timeout(Duration.ofSeconds(10)).header("User-Agent", "NoxPhone").GET().build();
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).thenAccept(res -> {
            if (res.statusCode() != 200) { failed = true; return; }
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
            if (o.has("approximate_member_count")) members = o.get("approximate_member_count").getAsInt();
            if (o.has("approximate_presence_count")) online = o.get("approximate_presence_count").getAsInt();
            if (o.has("guild") && o.get("guild").isJsonObject()) {
                JsonObject gd = o.getAsJsonObject("guild");
                guild = gd.has("name") ? gd.get("name").getAsString() : null;
                guildId = gd.has("id") ? gd.get("id").getAsString() : null;
                if (guildId != null && gd.has("icon") && !gd.get("icon").isJsonNull()) loadIcon(guildId, gd.get("icon").getAsString());
            }
        }).exceptionally(t -> { failed = true; return null; });
    }

    private void loadIcon(String id, String hash) {
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://cdn.discordapp.com/icons/" + id + "/" + hash + ".png?size=128"))
            .timeout(Duration.ofSeconds(10)).GET().build();
        HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofByteArray()).thenAccept(res -> {
            if (res.statusCode() != 200) return;
            try {
                Images.Pixels px = Images.pixels(Images.decode(res.body()));
                Minecraft.getInstance().execute(() -> icon.set(px.argb(), px.w(), px.h()));
            } catch (Exception ignored) {}
        });
    }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        String link = Roles.discord;
        if (!java.util.Objects.equals(link, loadedFor)) load(link);
        g.fill(0, 0, G.W, G.H, BG);
        // header
        g.fill(0, 0, G.W, 64, BLURPLE);
        g.image(Ids.of("textures/app/discord.png"), 12, 26, 22, 22, 128, 128);
        g.bold("Discord", 40, 31, 0xFFFFFFFF, 1.1f);
        String url = url(link);
        int y = 80;
        if (url == null) {
            g.center("No Discord link yet", G.W / 2f, y + 30, 0xFFFFFFFF, 0.85f);
            for (String l : g.wrap("The server owner can add one with  /phonerelay discord <invite link>", G.W - 40, 0.55f)) {
                g.center(l, G.W / 2f, y + 46, SUB, 0.55f);
                y += 9;
            }
            return;
        }
        // the server card
        int ch = 156;
        g.round(12, y, G.W - 24, ch, 10, CARD);
        g.round(12, y, G.W - 24, 34, 10, BLURPLE);
        g.fill(12, y + 24, G.W - 24, 10, BLURPLE);
        int is = 46, ix = G.W / 2 - is / 2, iy = y + 10;
        g.round(ix - 3, iy - 3, is + 6, is + 6, 15, CARD);
        if (icon.ready()) g.roundCover(icon.id, ix, iy, is, is, icon.width(), icon.height(), 13, 0xFFFFFFFF);
        else {
            g.round(ix, iy, is, is, 13, BLURPLE);
            String n = guild == null ? "#" : initials(guild);
            g.center(n, G.W / 2f, iy + is / 2f - 5, 0xFFFFFFFF, 1.1f);
        }
        y = iy + is + 8;
        String title = guild != null ? guild : failed ? "Discord server" : "Loading...";
        g.center(g.ellipsize(title, G.W - 40, 0.85f), G.W / 2f, y, 0xFFFFFFFF, 0.85f);
        y += 12;
        if (online >= 0 || members >= 0) {
            String on = (online >= 0 ? fmt(online) : "?") + " Online", all = (members >= 0 ? fmt(members) : "?") + " Members";
            float w1 = g.width(on, 0.5f, false), w2 = g.width(all, 0.5f, false);
            float sx = G.W / 2f - (w1 + w2 + 22) / 2f;
            g.circle(Math.round(sx + 2), y + 3, 2, 0xFF23A55A);
            g.text(on, sx + 7, y, SUB, 0.5f);
            g.circle(Math.round(sx + 15 + w1), y + 3, 2, 0xFF80848E);
            g.text(all, sx + 20 + w1, y, SUB, 0.5f);
        }
        y += 14;
        g.center(url.replace("https://", ""), G.W / 2f, y, SUB, 0.5f);
        y += 14;
        boolean just = System.currentTimeMillis() - joinedAt < 2500;
        button(g, just ? "Opening Discord..." : "Join Server", 24, y, G.W - 48, 22, just ? 0xFF248046 : 0xFF248046, 0xFFFFFFFF, () -> join(url));
        y = 80 + ch + 14;
        for (String l : g.wrap("Opens in the Discord app, or your browser if you don't have it.", G.W - 40, 0.5f)) {
            g.center(l, G.W / 2f, y, SUB, 0.5f);
            y += 8;
        }
    }

    private void join(String url) {
        Sounds.play(Sounds.TAP);
        joinedAt = System.currentTimeMillis();
        lastOpened = url;
        try { dev.phonemod.phone.OsOpen.uri(URI.create(url)); } catch (Exception e) {
            Phone.get().notify("Discord", "Couldn't open " + url, null, "discord", null);
        }
    }

    /** test hook: what Join last opened */
    public static volatile String lastOpened;

    private static String initials(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.trim().split("\\s+")) if (!w.isEmpty() && b.length() < 3) b.append(Character.toUpperCase(w.charAt(0)));
        return b.length() == 0 ? "#" : b.toString();
    }

    private static String fmt(int n) {
        if (n >= 1_000_000) return String.format("%.1fM", n / 1e6);
        if (n >= 10_000) return (n / 1000) + "K";
        return String.format("%,d", n);
    }
}
