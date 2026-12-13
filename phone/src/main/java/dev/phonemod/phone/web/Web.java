package dev.phonemod.phone.web;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;

/**
 * A real web browser for the Videos app, from the Rinku mod (Chromium in Minecraft) when it's
 * installed. Without Rinku, {@link #engine()} is null and the app explains what to install.
 */
public final class Web {
    /** what the Videos app needs from a browser */
    public interface Engine {
        boolean ready();
        boolean open();
        void load(String url);
        void resize(int width, int height);
        Identifier texture();
        int width();
        int height();
        String url();
        boolean loading();
        boolean canGoBack();
        void back();
        void reload();
        void js(String code);
        void mouseMove(int x, int y);
        void mousePress(int x, int y, int button);
        void mouseRelease(int x, int y, int button);
        void wheel(int x, int y, double amount);
        void key(int key, int modifiers);
        void type(char c);
        void close();
        /** true when the page's sound comes through the phone (so the phone sets its volume) */
        boolean ownSound();
        void volume(float v);
        /** a text box on the page has the keyboard (so keys like O go to it, not the phone) */
        boolean pageTyping();
        /** the page asked for fullscreen (a video's fullscreen button) */
        boolean pageFullscreen();
    }

    public static final String MOD_ID = "rinku";
    public static final String DOWNLOAD = "https://modrinth.com/mod/rinku";

    private static Engine engine;
    private static boolean tried;

    private Web() {}

    public static boolean installed() {
        FabricLoader fl = FabricLoader.getInstance();
        return fl.isModLoaded(MOD_ID) || fl.isModLoaded("mcef");
    }

    /** the browser, or null when Rinku isn't installed (or failed to start) */
    public static Engine engine() {
        if (!tried) {
            tried = true;
            if (installed()) {
                try {
                    engine = FabricLoader.getInstance().isModLoaded(MOD_ID)
                        ? new ChromiumBridge("de.keksuccino.rinku.Rinku", "de.keksuccino.rinku.RinkuBrowser")
                        : new ChromiumBridge("com.cinemamod.mcef.MCEF", "com.cinemamod.mcef.MCEFBrowser");
                } catch (Throwable t) {
                    System.err.println("[phone] couldn't start the browser: " + t);
                }
            }
        }
        return engine;
    }

    /** a link, or a search on YouTube for anything that isn't one */
    public static String toUrl(String input) {
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (s.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) return s;
        if (!s.contains(" ") && s.matches("^[^\\s/]+\\.[a-zA-Z]{2,}(/.*)?$")) return "https://" + s;
        return "https://m.youtube.com/results?search_query=" + java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** the site's name for the address bar (youtube.com, vimeo.com, ...) */
    public static String host(String url) {
        try {
            String h = java.net.URI.create(url).getHost();
            if (h == null) return url;
            for (String p : new String[]{"www.", "m.", "mobile."}) if (h.startsWith(p)) h = h.substring(p.length());
            return h;
        } catch (Exception e) {
            return url;
        }
    }
}
