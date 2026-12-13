package dev.phonemod.phone.apps;

import dev.phonemod.phone.api.App;
import dev.phonemod.phone.ui.G;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Weather, like the iPhone's, for where you're standing in the Minecraft world: the biome, a
 * temperature from it, rain / thunder / snow, the time of day and moon. The sky behind follows the
 * real sky (day, sunset, night), with rain or snow falling when it's coming down.
 */
public final class WeatherApp extends BaseApp {
    private static final String[] MOON = {"Full Moon", "Waning Gibbous", "Last Quarter", "Waning Crescent",
        "New Moon", "Waxing Crescent", "First Quarter", "Waxing Gibbous"};

    public WeatherApp() { super("weather", "Weather"); }

    @Override public String description() { return "The weather where you are"; }

    @Override public boolean lightStatusBar() { return true; }

    @Override public int splashColor() { return 0xFF3A7BD5; }

    public record Now(String place, int temp, String cond, boolean rain, boolean thunder, boolean snow,
                       double hour, long day, int moon, String dim) {}

    public static Now now() { return read(); }

    private static Now read() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return new Now("Nowhere", 70, "Clear", false, false, false, 12, 1, 0, "overworld");
        Level lv = mc.level;
        BlockPos pos = mc.player.blockPosition();
        var biome = lv.getBiome(pos);
        String place = biome.unwrapKey().map(k -> pretty(k.identifier().getPath())).orElse("Somewhere");
        float t = biome.value().getBaseTemperature();
        // higher up is colder, like the game's own snow line
        float height = Math.max(0, pos.getY() - 80) * 0.00125f;
        int temp = Math.round(30 + (t - height) * 52);
        boolean rain = lv.isRaining(), thunder = lv.isThundering();
        boolean snow = rain && t - height < 0.15f;
        boolean dry = t > 1.5f; // deserts, savannas, badlands never get rain
        if (dry) { rain = false; snow = false; thunder = false; }
        String dim = lv.dimension().identifier().getPath();
        long dt = lv.getOverworldClockTime();
        double hour = ((dt + 6000) % 24000) / 1000.0;
        int moon = (int) ((dt / 24000) % 8);
        String cond = thunder ? "Thunderstorms" : snow ? "Snow" : rain ? "Rain" : (hour > 6 && hour < 18.5 ? "Sunny" : "Clear");
        if (!dim.equals("overworld")) {
            cond = dim.equals("the_nether") ? "Scorching" : "Void";
            temp = dim.equals("the_nether") ? 140 : -20;
        }
        return new Now(place, temp, cond, rain, thunder, snow, hour, dt / 24000 + 1, moon, dim);
    }

    private static String pretty(String id) {
        StringBuilder b = new StringBuilder();
        for (String w : id.split("_")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    /** the sky colour (top, bottom) for an hour of the day */
    private static int[] sky(double h, boolean rain, String dim) {
        if (dim.equals("the_nether")) return new int[]{0xFF4A0E0E, 0xFF8A2A10};
        if (dim.equals("the_end")) return new int[]{0xFF120A1E, 0xFF2A1A3E};
        int[] day = {0xFF2E78D2, 0xFF7DB5EC}, dusk = {0xFF3B3B7A, 0xFFE8855A}, night = {0xFF070B1E, 0xFF1A2550};
        int[] a, b;
        float t;
        if (h >= 7 && h < 17.5) { a = day; b = day; t = 0; }
        else if (h >= 17.5 && h < 19) { a = day; b = dusk; t = (float) ((h - 17.5) / 1.5); }
        else if (h >= 19 && h < 20.5) { a = dusk; b = night; t = (float) ((h - 19) / 1.5); }
        else if (h >= 4.5 && h < 5.5) { a = night; b = dusk; t = (float) (h - 4.5); }
        else if (h >= 5.5 && h < 7) { a = dusk; b = day; t = (float) ((h - 5.5) / 1.5); }
        else { a = night; b = night; t = 0; }
        int top = mix(a[0], b[0], t), bot = mix(a[1], b[1], t);
        if (rain) { top = mix(top, 0xFF3A4250, 0.6f); bot = mix(bot, 0xFF5A6470, 0.6f); }
        return new int[]{top, bot};
    }

    private static int mix(int a, int b, float t) {
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        Now n = read();
        int[] sky = sky(n.hour, n.rain, n.dim);
        for (int y = 0; y < G.H; y += 4) g.fill(0, y, G.W, 4, mix(sky[0], sky[1], y / (float) G.H));
        long ms = System.currentTimeMillis();
        boolean night = n.hour < 5.5 || n.hour > 19.5;
        if (night && !n.rain && n.dim.equals("overworld")) {
            // twinkling stars
            for (int i = 0; i < 40; i++) {
                int sx = (i * 73) % G.W, sy = (i * 131) % 170 + 4;
                int a = (int) (120 + 120 * Math.sin(ms / 600.0 + i));
                g.fill(sx, sy, 1, 1, (Math.max(30, Math.min(255, a)) << 24) | 0xFFFFFF);
            }
        }
        if (n.rain || n.snow) {
            // falling rain / snow
            for (int i = 0; i < 60; i++) {
                float speed = n.snow ? 0.02f : 0.18f;
                float fx = ((i * 37) % G.W + (n.snow ? (float) Math.sin(ms / 900.0 + i) * 6 : -(ms * speed * 0.25f) % 40)) % G.W;
                float fy = ((i * 97) % G.H + ms * speed) % G.H;
                if (n.snow) g.fill(Math.round((fx + G.W) % G.W), Math.round(fy), 2, 2, 0xCCFFFFFF);
                else g.fill(Math.round((fx + G.W) % G.W), Math.round(fy), 1, 6, 0x88D0E0FF);
            }
            if (n.thunder && (ms / 100) % 47 == 0) g.fill(0, 0, G.W, G.H, 0x55FFFFFF);
        }

        int y = App.STATUS + 22;
        g.center("MY LOCATION", G.W / 2f, y, 0xDDFFFFFF, 0.5f);
        g.center(n.place, G.W / 2f, y + 8, 0xFFFFFFFF, 1.1f);
        g.center(n.temp + "°", G.W / 2f + 4, y + 22, 0xFFFFFFFF, 5.0f);
        g.center(n.cond, G.W / 2f, y + 66, 0xEEFFFFFF, 0.8f);
        g.center("H:" + (n.temp + 6) + "°  L:" + (n.temp - 9) + "°", G.W / 2f, y + 77, 0xEEFFFFFF, 0.7f);

        // hourly strip (the next game hours)
        int cy = y + 96;
        card(g, cy, 62);
        g.text(nextChange(n), 18, cy + 6, 0xDDFFFFFF, 0.5f);
        g.hline(18, cy + 16, G.W - 36, 0x33FFFFFF);
        int cells = 6, cw = (G.W - 32) / cells;
        for (int i = 0; i < cells; i++) {
            double h = (Math.floor(n.hour) + i) % 24;
            int cx = 16 + i * cw + cw / 2;
            String lbl = i == 0 ? "Now" : (dev.phonemod.phone.data.Settings.get().use24h ? String.valueOf((int) h) : ((int) h % 12 == 0 ? 12 : (int) h % 12) + (h < 12 ? "AM" : "PM"));
            g.center(lbl, cx, cy + 21, 0xFFFFFFFF, 0.5f);
            weatherIcon(g, cx, cy + 37, n, h);
            int temp = n.temp + (int) Math.round(4 * Math.sin((h - 9) / 24 * Math.PI * 2));
            g.center(temp + "°", cx, cy + 49, 0xFFFFFFFF, 0.6f);
        }

        // details: moon, day, time in the world
        int dy = cy + 68;
        int half = (G.W - 28) / 2;
        smallCard(g, 10, dy, half, "MOON", MOON[n.moon], moonIcon(n.moon));
        smallCard(g, 18 + half, dy, half, "DAY", String.valueOf(n.day), null);
        int dy2 = dy + 50;
        int sunset = 18, sunrise = 6;
        boolean up = n.hour >= sunrise && n.hour < sunset;
        smallCard(g, 10, dy2, half, up ? "SUNSET" : "SUNRISE", ClockApp.fmtTime(up ? 18 : 6, up ? 30 : 0), null);
        smallCard(g, 18 + half, dy2, half, "FEELS LIKE", (n.temp + (n.rain ? -4 : 2)) + "°", null);
        contentHeight = 0;
    }

    private void card(G g, int y, int h) { g.round(10, y, G.W - 20, h, 12, 0x33000000); }

    private void smallCard(G g, int x, int y, int w, String title, String value, int[] moon) {
        g.round(x, y, w, 44, 12, 0x33000000);
        g.text(title, x + 8, y + 6, 0xBBFFFFFF, 0.45f);
        g.text(value, x + 8, y + 18, 0xFFFFFFFF, value.length() > 8 ? 0.7f : 1.2f);
        if (moon != null) {
            int cx = x + w - 14, cy = y + 30;
            g.circle(cx, cy, 7, 0xFF3A3F4A);
            // lit part: a shifted dark disc over a light one
            g.circle(cx, cy, 7, 0xFFE8E4D8);
            if (moon[0] != 0) g.circle(cx + moon[0], cy, 7, 0xFF2B303A);
        }
    }

    /** offset of the shadow disc for each phase (0 = full) */
    private static int[] moonIcon(int phase) {
        int[] off = {0, 9, 7, 4, 1, -4, -7, -9};
        return new int[]{phase == 0 ? 0 : off[phase]};
    }

    private static String nextChange(Now n) {
        if (!n.dim.equals("overworld")) return n.dim.equals("the_nether") ? "No weather down here, just heat." : "Nothing changes in the End.";
        if (n.thunder) return "Thunderstorms right now. Stay under cover.";
        if (n.snow) return "Snow is falling here.";
        if (n.rain) return "Rain right now.";
        double toNight = n.hour < 18.5 ? 18.5 - n.hour : 24 - n.hour + 18.5;
        int realMin = (int) Math.round(toNight * 50 / 60);
        return n.hour >= 6 && n.hour < 18.5 ? "Clear. Mobs come out in about " + realMin + " min." : "Clear night. Watch for mobs.";
    }

    public static void weatherIcon(G g, int cx, int cy, Now n, double h) {
        boolean day = h >= 6 && h < 18.5;
        if (n.rain || n.snow) {
            cloud(g, cx, cy - 2, 0xFFE8EEF4);
            for (int i = -1; i <= 1; i++) g.fill(cx + i * 3, cy + 3, 1, n.snow ? 1 : 3, n.snow ? 0xFFFFFFFF : 0xFF5AC8FA);
        } else if (day) {
            g.circle(cx, cy, 4, 0xFFFFD60A);
        } else {
            g.circle(cx, cy, 4, 0xFFE8E4D8);
            g.circle(cx + 2, cy - 1, 4, 0xFF1A2550);
        }
    }

    private static void cloud(G g, int cx, int cy, int c) {
        g.circle(cx - 3, cy + 1, 3, c);
        g.circle(cx + 1, cy - 1, 4, c);
        g.circle(cx + 4, cy + 1, 3, c);
        g.fill(cx - 5, cy + 1, 11, 3, c);
    }
}
