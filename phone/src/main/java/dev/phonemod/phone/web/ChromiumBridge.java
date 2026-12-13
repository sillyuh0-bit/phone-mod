package dev.phonemod.phone.web;

import net.minecraft.resources.Identifier;

import java.lang.reflect.Method;

/**
 * The browser from Rinku (Keksuccino's Chromium mod), or from his older MCEF fork: both have the
 * same calls. Reached by reflection, so NoxPhone doesn't need either one to build or run.
 */
final class ChromiumBridge implements Web.Engine {
    private final Method isInitialized, createBrowser;
    private final Method loadURL, setFocus, resize, isTextureReady, getTextureIdentifier, getURL, isLoading,
        canGoBack, goBack, reload, executeJavaScript, mouseMove, mousePress, mouseRelease, mouseWheel,
        keyPress, keyRelease, keyTyped, close;
    private Object browser;
    private int w = 1, h = 1;
    private boolean broken;
    private final Method getClient;
    private boolean soundTried, ownSound;
    private volatile boolean pageTyping, pageFullscreen;
    private final WebAudio audio = new WebAudio();

    ChromiumBridge(String mainClass, String browserClass) throws ReflectiveOperationException {
        Class<?> m = Class.forName(mainClass);
        Class<?> b = Class.forName(browserClass);
        isInitialized = m.getMethod("isInitialized");
        Method gc = null;
        try { gc = m.getMethod("getClient"); } catch (NoSuchMethodException ignored) {}
        getClient = gc;
        createBrowser = m.getMethod("createBrowser", String.class, boolean.class, int.class, int.class);
        loadURL = b.getMethod("loadURL", String.class);
        setFocus = b.getMethod("setFocus", boolean.class);
        resize = b.getMethod("resize", int.class, int.class);
        isTextureReady = b.getMethod("isTextureReady");
        getTextureIdentifier = b.getMethod("getTextureIdentifier");
        getURL = b.getMethod("getURL");
        isLoading = b.getMethod("isLoading");
        canGoBack = b.getMethod("canGoBack");
        goBack = b.getMethod("goBack");
        reload = b.getMethod("reload");
        executeJavaScript = b.getMethod("executeJavaScript", String.class, String.class, int.class);
        mouseMove = b.getMethod("sendMouseMove", int.class, int.class);
        mousePress = b.getMethod("sendMousePress", int.class, int.class, int.class);
        mouseRelease = b.getMethod("sendMouseRelease", int.class, int.class, int.class);
        mouseWheel = b.getMethod("sendMouseWheel", int.class, int.class, double.class, int.class);
        keyPress = b.getMethod("sendKeyPress", int.class, long.class, int.class);
        keyRelease = b.getMethod("sendKeyRelease", int.class, long.class, int.class);
        keyTyped = b.getMethod("sendKeyTyped", char.class, int.class);
        close = b.getMethod("close");
    }

    private Object call(Method m, Object... args) {
        if (browser == null || broken) return null;
        try {
            return m.invoke(browser, args);
        } catch (Throwable t) {
            System.err.println("[phone] browser call " + m.getName() + " failed: " + t);
            return null;
        }
    }

    private boolean bool(Object o) { return o instanceof Boolean b && b; }

    @Override
    public boolean ready() {
        if (broken) return false;
        try {
            return (Boolean) isInitialized.invoke(null);
        } catch (Throwable t) {
            return false;
        }
    }

    @Override public boolean open() { return browser != null; }

    @Override
    public void load(String url) {
        if (!ready()) return;
        if (browser == null) {
            try {
                hookSound();
                browser = createBrowser.invoke(null, url, false, w, h);
            } catch (Throwable t) {
                System.err.println("[phone] couldn't open the browser: " + t);
                broken = true;
                return;
            }
        } else call(loadURL, url);
        call(setFocus, true);
    }

    @Override
    public void resize(int width, int height) {
        width = Math.max(1, width);
        height = Math.max(1, height);
        if (width == w && height == h) return;
        w = width;
        h = height;
        call(resize, w, h);
    }

    @Override
    public Identifier texture() {
        if (!bool(call(isTextureReady))) return null;
        return call(getTextureIdentifier) instanceof Identifier id ? id : null;
    }

    @Override public int width() { return w; }

    @Override public int height() { return h; }

    @Override
    public String url() {
        Object u = call(getURL);
        return u == null ? "" : u.toString();
    }

    @Override public boolean loading() { return bool(call(isLoading)); }

    @Override public boolean canGoBack() { return bool(call(canGoBack)); }

    @Override public void back() { call(goBack); }

    @Override public void reload() { call(reload); }

    @Override public void js(String code) { call(executeJavaScript, code, url(), 0); }

    @Override public void mouseMove(int x, int y) { call(mouseMove, x, y); }

    @Override
    public void mousePress(int x, int y, int button) {
        call(mouseMove, x, y);
        call(mousePress, x, y, button);
        call(setFocus, true);
    }

    @Override public void mouseRelease(int x, int y, int button) { call(mouseRelease, x, y, button); }

    @Override public void wheel(int x, int y, double amount) { call(mouseWheel, x, y, amount, 0); }

    @Override
    public void key(int key, int modifiers) {
        call(keyPress, key, 0L, modifiers);
        call(keyRelease, key, 0L, modifiers);
    }

    @Override public void type(char c) { call(keyTyped, c, 0); }

    @Override
    public void close() {
        call(close);
        browser = null;
        pageTyping = false;
        pageFullscreen = false;
        audio.stop();
    }

    @Override public boolean ownSound() { return ownSound; }

    @Override public void volume(float v) { WebAudio.volume = Math.max(0f, Math.min(1f, v)); }

    // ---------- sound: Chromium hands us the audio instead of opening the speakers itself ----------

    private void hookSound() {
        if (soundTried || getClient == null) return;
        soundTried = true;
        try {
            Object client = getClient.invoke(null);
            Class<?> handler = Class.forName("org.cef.handler.CefAudioHandler");
            Method add = client.getClass().getMethod("addAudioHandler", handler);
            Class<?> layoutCls = Class.forName("org.cef.misc.CefChannelLayout");
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object stereo = Enum.valueOf((Class) layoutCls, "CEF_CHANNEL_LAYOUT_STEREO");
            Class<?> params = Class.forName("org.cef.misc.CefAudioParameters");
            Method setLayout = params.getMethod("setChannelLayout", layoutCls);
            Method getRate = params.getMethod("getSampleRate");
            Class<?> dp = Class.forName("org.cef.misc.DataPointer");
            Method getData = dp.getMethod("getData", int.class);
            Method getFloat = dp.getMethod("getFloat", int.class);
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(handler.getClassLoader(), new Class<?>[]{handler}, (self, m, args) -> {
                switch (m.getName()) {
                    case "getAudioParameters" -> {
                        if (!ours(args[0])) return false;
                        try { setLayout.invoke(args[1], stereo); } catch (Throwable ignored) {}
                        return true;
                    }
                    case "onAudioStreamStarted" -> {
                        if (ours(args[0])) audio.start((Integer) getRate.invoke(args[1]));
                        return null;
                    }
                    case "onAudioStreamPacket" -> {
                        if (!ours(args[0])) return null;
                        int frames = (Integer) args[2];
                        float[][] ch = new float[2][frames];
                        for (int c = 0; c < 2; c++) {
                            Object chan = getData.invoke(args[1], c);
                            for (int i = 0; i < frames; i++) ch[c][i] = (Float) getFloat.invoke(chan, i);
                        }
                        audio.packet(ch, frames);
                        return null;
                    }
                    case "onAudioStreamStopped" -> {
                        if (ours(args[0])) audio.stop();
                        return null;
                    }
                    case "onAudioStreamError" -> {
                        if (ours(args[0])) System.err.println("[phone] video sound error: " + args[1]);
                        return null;
                    }
                    case "hashCode" -> { return System.identityHashCode(self); }
                    case "equals" -> { return self == args[0]; }
                    case "toString" -> { return "NoxPhoneVideoSound"; }
                    default -> { return null; }
                }
            });
            add.invoke(client, proxy);
            ownSound = true;
        } catch (Throwable t) {
            System.err.println("[phone] video sound stays with the browser: " + t);
        }
        hookDisplay();
    }

    /** the page's console tells us when a text box is focused; fullscreen requests come here too */
    private void hookDisplay() {
        try {
            Object client = getClient.invoke(null);
            Class<?> handler = Class.forName("org.cef.handler.CefDisplayHandler");
            Method add = client.getClass().getMethod("addDisplayHandler", handler);
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(handler.getClassLoader(), new Class<?>[]{handler}, (self, m, args) -> {
                String n = m.getName();
                if (n.equals("hashCode")) return System.identityHashCode(self);
                if (n.equals("equals")) return self == args[0];
                if (n.equals("toString")) return "NoxPhonePageWatcher";
                if (args != null && args.length > 0 && ours(args[0])) {
                    if (n.equals("onConsoleMessage")) {
                        for (Object a : args) {
                            if (a instanceof String s && s.startsWith("__np_focus:")) { pageTyping = s.endsWith("1"); break; }
                        }
                    } else if (n.equals("onFullscreenModeChange") && args.length > 1 && args[1] instanceof Boolean b) {
                        pageFullscreen = b;
                    } else if (n.equals("onAddressChange")) {
                        pageTyping = false;
                    }
                }
                Class<?> r = m.getReturnType();
                return r == boolean.class ? Boolean.FALSE : null;
            });
            add.invoke(client, proxy);
        } catch (Throwable t) {
            System.err.println("[phone] page watcher unavailable: " + t);
        }
    }

    @Override public boolean pageTyping() { return browser != null && pageTyping; }

    @Override public boolean pageFullscreen() { return browser != null && pageFullscreen; }

    private boolean ours(Object b) { return b != null && b == browser; }
}
