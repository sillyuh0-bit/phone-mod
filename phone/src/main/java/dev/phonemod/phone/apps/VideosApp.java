package dev.phonemod.phone.apps;

import dev.phonemod.phone.Phone;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.Theme;
import dev.phonemod.phone.web.Web;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.util.List;

/**
 * Videos: paste a link (or search) and watch it right on the phone, in a real browser. The browser
 * comes from the Rinku mod (Chromium); without it the app says what to install.
 * Swipe on the page to scroll, tap to click, turn the phone sideways for a bigger picture.
 */
public final class VideosApp extends BaseApp {
    public static VideosApp INSTANCE;

    private static final String[][] SITES = {
        {"YouTube", "https://m.youtube.com", "FFFF3B30"},
        {"Vimeo", "https://vimeo.com", "FF1AB7EA"},
    };
    private static final String PAUSE_ALL = "document.querySelectorAll('video,audio').forEach(function(m){try{m.pause()}catch(e){}});";

    private boolean browsing;
    /** the address bar being typed in (null when not) */
    private String editing;
    private long caretMoved, leftAt;
    private boolean pausedAway;
    private int soundTicks;
    private boolean lastFullscreen;

    // a finger on the page: a tap clicks, a swipe scrolls (and glides on, like iOS)
    private boolean pagePress, pageScroll;
    private double pressPX, pressPY, lastPY;
    private float glide;
    private long lastDragAt;

    public VideosApp() {
        super("videos", "Videos");
        INSTANCE = this;
    }

    @Override public String description() { return "Paste a link and watch it on your phone"; }

    @Override public int splashColor() { return 0xFF0B0B0F; }

    @Override public boolean lightStatusBar() { return true; }

    @Override public boolean supportsLandscape() { return true; }

    /** sideways while watching: the page gets the whole screen */
    @Override public boolean fullscreen() { return browsing && G.W > G.H; }

    /** typing in the address bar, or in a text box on the page (then O and other keys go there) */
    @Override public boolean typing() {
        if (editing != null) return true;
        Web.Engine web = Web.engine();
        return browsing && web != null && web.open() && web.pageTyping();
    }

    // ---------- layout ----------

    private boolean bar() { return !(browsing && G.W > G.H); }

    private int top() { return bar() ? App.STATUS + 28 : 0; }

    private int bottom() { return G.H - (G.W > G.H ? 0 : 14); }

    /** browser pixels for each phone unit: sharp text, and a phone-sized (mobile) page */
    private float scale() { return G.W > G.H ? 2.4f : 3f; }

    private int bx(double x) { return (int) Math.round(x * scale()); }

    private int by(double y) { return (int) Math.round((y - top()) * scale()); }

    // ---------- drawing ----------

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        g.fill(0, 0, G.W, G.H, 0xFF0B0B0F);
        Web.Engine web = Web.engine();
        if (browsing && web != null && web.open()) drawPage(g, web, mx, my);
        else {
            browsing = false;
            drawStart(g, web);
        }
        if (bar()) drawBar(g, web);
    }

    private void drawPage(G g, Web.Engine web, int mx, int my) {
        int t = top(), h = bottom() - t;
        web.resize(Math.round(G.W * scale()), Math.round(h * scale()));
        Identifier tex = web.texture();
        if (tex != null) g.image(tex, 0, t, G.W, h, web.width(), web.height());
        else g.center("Loading...", G.W / 2f, t + h / 2f - 4, 0x99FFFFFF, 0.7f);
        // the pointer, so things on the page light up under it
        if (!pagePress && my >= t && my < t + h) web.mouseMove(bx(mx), by(my));
        // a swipe keeps gliding after you let go
        if (!pagePress && Math.abs(glide) > 0.6f) {
            web.js("window.scrollBy(0," + Math.round(glide * scale()) + ");");
            glide *= 0.92f;
        } else if (!pagePress) glide = 0;
        if (web.loading()) {
            float f = (System.currentTimeMillis() % 1200) / 1200f;
            int w = G.W / 3;
            g.fill(Math.round(-w + f * (G.W + w)), t, w, 1, 0xFF0A84FF);
        }
    }

    private void drawBar(G g, Web.Engine web) {
        int y = App.STATUS + 3;
        g.fill(0, 0, G.W, App.STATUS + 28, 0xF20B0B0F);
        int x0 = 8, w = G.W - 16;
        if (browsing && editing == null) {
            // back, the address, reload
            boolean back = web != null && web.canGoBack();
            g.text("<", 9, y + 5, 0xFF0A84FF, 1.1f);
            hit(0, y - 2, 22, 24, () -> { if (back) web.back(); else home(); });
            x0 = 24;
            w = G.W - 24 - 26;
            g.text("x", G.W - 16, y + 5, 0xFF8E8E93, 0.9f);
            hit(G.W - 24, y - 2, 24, 24, this::home);
        }
        g.round(x0, y, w, 20, 10, 0xFF1C1C1E);
        if (editing != null) {
            String shown = tail(g, editing, w - 20, 0.6f);
            if (editing.isEmpty()) g.text("Search or paste a link", x0 + 10, y + 7, 0xFF6E6E73, 0.6f);
            g.text(shown, x0 + 10, y + 7, 0xFFFFFFFF, 0.6f);
            boolean on = (System.currentTimeMillis() - caretMoved) % 1000 < 550;
            if (on) g.fill(Math.round(x0 + 10 + g.width(shown, 0.6f)) + 1, y + 5, 1, 10, 0xFF0A84FF);
            hit(x0, y, w, 20, () -> {});
        } else {
            String label = browsing && web != null ? Web.host(web.url()) : "Search or paste a link";
            int col = browsing ? 0xFFFFFFFF : 0xFF6E6E73;
            if (browsing) g.center(g.ellipsize(label, w - 16, 0.6f), x0 + w / 2f, y + 7, col, 0.6f);
            else g.text(label, x0 + 10, y + 7, col, 0.6f);
            hit(x0, y, w, 20, () -> {
                editing = browsing && web != null ? web.url() : "";
                caretMoved = System.currentTimeMillis();
            });
        }
    }

    private void drawStart(G g, Web.Engine web) {
        int y = App.STATUS + 40;
        g.bold("Videos", 12, y, 0xFFFFFFFF, 1.6f);
        y += 26;
        if (!Web.installed()) {
            // what to install
            g.round(10, y, G.W - 20, 112, 14, 0xFF1C1C1E);
            g.bold("One more mod needed", 22, y + 12, 0xFFFFFFFF, 0.8f);
            String[] lines = {"Videos plays links in a real", "browser. Install the Rinku mod", "(by Keksuccino) next to NoxPhone,", "then restart Minecraft."};
            for (int i = 0; i < lines.length; i++) g.text(lines[i], 22, y + 28 + i * 11, 0xFFAEAEB2, 0.6f);
            g.round(22, y + 80, G.W - 44, 22, 11, 0xFF0A84FF);
            g.center("Get Rinku", G.W / 2f, y + 87, 0xFFFFFFFF, 0.7f);
            hit(22, y + 80, G.W - 44, 22, () -> openOutside(Web.DOWNLOAD));
            return;
        }
        if (web == null || !web.ready()) {
            g.round(10, y, G.W - 20, 58, 14, 0xFF1C1C1E);
            g.bold("Getting the browser ready", 22, y + 12, 0xFFFFFFFF, 0.75f);
            g.text("Rinku sets up Chromium the first", 22, y + 28, 0xFFAEAEB2, 0.6f);
            g.text("time. This only happens once.", 22, y + 39, 0xFFAEAEB2, 0.6f);
            return;
        }
        // shortcuts
        int tw = (G.W - 20 - 8) / 2;
        for (int i = 0; i < SITES.length; i++) {
            String[] s = SITES[i];
            int tx = 10 + (i % 2) * (tw + 8), ty = y + (i / 2) * 44;
            g.round(tx, ty, tw, 38, 12, 0xFF1C1C1E);
            g.round(tx + 9, ty + 11, 16, 16, 5, (int) Long.parseLong(s[2], 16));
            playMark(g, tx + 17, ty + 19);
            g.text(s[0], tx + 31, ty + 15, 0xFFFFFFFF, 0.7f);
            final String url = s[1];
            hit(tx, ty, tw, 38, () -> go(url));
        }
        y += 44 * ((SITES.length + 1) / 2) + 10;
        List<String> recent = Settings.get().videoRecent;
        if (!recent.isEmpty()) {
            g.bold("Recent", 12, y, 0xFFFFFFFF, 0.85f);
            y += 16;
            for (int i = 0; i < Math.min(6, recent.size()); i++) {
                String[] parts = recent.get(i).split("\t", 2);
                String url = parts[0];
                g.round(10, y, G.W - 20, 30, 10, 0xFF1C1C1E);
                g.text(g.ellipsize(Web.host(url), G.W - 44, 0.65f), 20, y + 6, 0xFFFFFFFF, 0.65f);
                g.text(g.ellipsize(url.replaceFirst("^https?://", ""), G.W - 44, 0.5f), 20, y + 17, 0xFF8E8E93, 0.5f);
                hit(10, y, G.W - 20, 30, () -> go(url));
                y += 34;
                if (y > G.H - 50) break;
            }
        } else {
            g.text("Paste a video link in the bar above,", 12, y, 0xFF8E8E93, 0.6f);
            g.text("or type something to search YouTube.", 12, y + 11, 0xFF8E8E93, 0.6f);
        }
    }

    private static void playMark(G g, int cx, int cy) {
        for (int i = 0; i < 6; i++) {
            int hh = Math.max(1, 9 - i * 3 / 2);
            g.fill(cx - 2 + i, cy - hh / 2, 1, hh, 0xFFFFFFFF);
        }
    }

    /** the end of a long string that fits (so you see what you're typing) */
    private static String tail(G g, String s, int maxW, float size) {
        if (g.width(s, size) <= maxW) return s;
        int i = 0;
        while (i < s.length() && g.width("..." + s.substring(i), size) > maxW) i++;
        return "..." + s.substring(i);
    }

    // ---------- going places ----------

    /** opens a link, or searches for what was typed */
    public void go(String input) {
        String url = Web.toUrl(input);
        if (url == null) return;
        Web.Engine web = Web.engine();
        if (web == null || !web.ready()) return;
        editing = null;
        browsing = true;
        glide = 0;
        web.load(url);
        remember(url);
    }

    private void home() {
        Web.Engine web = Web.engine();
        if (web != null) web.close();
        browsing = false;
        editing = null;
    }

    private static void remember(String url) {
        List<String> r = Settings.get().videoRecent;
        r.removeIf(s -> s.split("\t", 2)[0].equals(url));
        r.add(0, url);
        while (r.size() > 12) r.remove(r.size() - 1);
        Settings.get().save();
    }

    private static void openOutside(String url) {
        try {
            dev.phonemod.phone.OsOpen.uri(java.net.URI.create(url));
        } catch (Exception ignored) {}
    }

    // ---------- life ----------

    @Override
    public void onClose() {
        // leaving the app pauses what's playing (like iOS)
        Web.Engine web = Web.engine();
        if (web != null && web.open()) web.js(PAUSE_ALL);
        leftAt = System.currentTimeMillis();
        editing = null;
    }

    @Override
    public void onOpen() { leftAt = 0; pausedAway = false; }

    @Override
    public void tick() {
        Web.Engine web = Web.engine();
        if (web == null || !web.open()) return;
        Phone p = Phone.get();
        boolean here = p.current() == this;
        // put the phone away: pause; leave it a while: close the browser to free its memory
        if (here && !p.visible()) {
            if (!pausedAway) { web.js(PAUSE_ALL); pausedAway = true; }
        } else pausedAway = false;
        // the page's fullscreen button turns the phone sideways (and back)
        boolean fs = web.pageFullscreen();
        if (here && fs != lastFullscreen) {
            lastFullscreen = fs;
            if (fs != (G.W > G.H)) Phone.get().toggleLandscape();
        }
        // sound on: mobile sites start videos muted; the phone's volume sets how loud
        if (here && p.visible() && browsing && ++soundTicks % 10 == 0) {
            // tell us when a text box on the page has the keyboard
            web.js("if(!window.__npf){window.__npf=1;var f=function(e){var t=document.activeElement;"
                + "var ed=t&&(t.tagName=='INPUT'||t.tagName=='TEXTAREA'||t.isContentEditable);console.log('__np_focus:'+(ed?1:0));};"
                + "document.addEventListener('focusin',f,true);document.addEventListener('focusout',function(){setTimeout(f,0);},true);f();}");
            float phoneVol = Math.max(0f, Math.min(1f, Settings.get().volume));
            web.volume(phoneVol * Minecraft.getInstance().options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER));
            // sound through the phone: the page plays at full and the phone sets the volume
            float v = web.ownSound() ? 1f : phoneVol;
            // unmute each video once (not every tick: fighting the site's own mute made sound cut in and out),
            // and only touch the volume when the phone's volume changes. YouTube goes through its own player.
            web.js("(function(v){try{var p=document.getElementById('movie_player');"
                + "if(p&&p.unMute&&p.getVideoData){var id=(p.getVideoData()||{}).video_id;"
                + "if(id&&window.__npVid!==id){window.__npVid=id;if(p.isMuted())p.unMute();p.setVolume(Math.round(v*100));}"
                + "else if(window.__npVol!==v){p.setVolume(Math.round(v*100));}window.__npVol=v;return;}"
                + "var all=document.querySelectorAll('video,audio');for(var i=0;i<all.length;i++){var m=all[i];"
                + "if(!m.__np){m.__np=1;m.muted=false;m.volume=v;}else if(window.__npVol!==v){m.volume=v;}}window.__npVol=v;"
                + "}catch(e){}})(" + v + ");");
        }
        if (!here && leftAt > 0 && System.currentTimeMillis() - leftAt > 90_000) {
            web.close();
            browsing = false;
        }
    }

    @Override
    public boolean back() {
        if (editing != null) { editing = null; return true; }
        Web.Engine web = Web.engine();
        if (browsing && web != null && web.canGoBack()) { web.back(); return true; }
        if (browsing) { home(); return true; }
        return false;
    }

    // ---------- touch on the page ----------

    private boolean onPage(double x, double y) {
        Web.Engine web = Web.engine();
        return browsing && editing == null && web != null && web.open() && y >= top() && y < bottom();
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (onPage(x, y)) {
            if (button != 0) { Web.engine().mousePress(bx(x), by(y), button); return true; }
            pagePress = true;
            pageScroll = false;
            pressPX = x;
            pressPY = lastPY = y;
            glide = 0;
            return true;
        }
        if (editing != null && !(y >= App.STATUS && y < App.STATUS + 26)) editing = null; // tapped away
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (pagePress) {
            if (!pageScroll && Math.abs(y - pressPY) + Math.abs(x - pressPX) > 5) pageScroll = true;
            if (pageScroll) {
                double d = lastPY - y;
                lastPY = y;
                Web.engine().js("window.scrollBy(0," + Math.round(d * scale()) + ");");
                long now = System.currentTimeMillis();
                glide = now - lastDragAt > 80 ? (float) d : glide * 0.5f + (float) d * 0.5f;
                lastDragAt = now;
            }
            return true;
        }
        return super.mouseDragged(x, y, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (pagePress) {
            pagePress = false;
            Web.Engine web = Web.engine();
            if (!pageScroll && web != null) {
                web.mousePress(bx(pressPX), by(pressPY), 0);
                web.mouseRelease(bx(pressPX), by(pressPY), 0);
            }
            if (System.currentTimeMillis() - lastDragAt > 90) glide = 0;
            return true;
        }
        if (button != 0 && onPage(x, y)) { Web.engine().mouseRelease(bx(x), by(y), button); return true; }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (onPage(x, y)) { Web.engine().wheel(bx(x), by(y), amount); return true; }
        return super.mouseScrolled(x, y, amount);
    }

    // ---------- keys ----------

    @Override
    public boolean keyPressed(int key, int mods) {
        if (editing != null) {
            boolean ctrl = (mods & (com.mojang.blaze3d.platform.InputConstants.MOD_CONTROL | com.mojang.blaze3d.platform.InputConstants.MOD_SUPER)) != 0;
            switch (key) {
                case com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER -> go(editing);
                case com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE -> {
                    if (ctrl) editing = "";
                    else if (!editing.isEmpty()) editing = editing.substring(0, editing.length() - 1);
                }
                case com.mojang.blaze3d.platform.InputConstants.KEY_V -> {
                    if (ctrl) {
                        String c = Minecraft.getInstance().keyboardHandler.getClipboard();
                        if (c != null) editing += c.replace("\n", " ").trim();
                    }
                }
                case com.mojang.blaze3d.platform.InputConstants.KEY_A -> { if (ctrl) editing = ""; }
                case com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE -> editing = null;
                default -> {}
            }
            caretMoved = System.currentTimeMillis();
            return true;
        }
        Web.Engine web = Web.engine();
        if (browsing && web != null && web.open() && key != com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
            web.key(key, mods);
            return true;
        }
        return false;
    }

    @Override
    public boolean charTyped(char c) {
        if (editing != null) {
            if (c >= 32) editing += c;
            caretMoved = System.currentTimeMillis();
            return true;
        }
        Web.Engine web = Web.engine();
        if (browsing && web != null && web.open()) { web.type(c); return true; }
        return false;
    }

    /** test hook: what the app shows right now */
    public String testState() {
        Web.Engine web = Web.engine();
        return "installed=" + Web.installed() + " engine=" + (web != null) + " browsing=" + browsing;
    }

    public void testType(String s) { editing = s; }
}
