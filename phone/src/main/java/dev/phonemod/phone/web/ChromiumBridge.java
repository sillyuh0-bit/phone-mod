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

    ChromiumBridge(String mainClass, String browserClass) throws ReflectiveOperationException {
        Class<?> m = Class.forName(mainClass);
        Class<?> b = Class.forName(browserClass);
        isInitialized = m.getMethod("isInitialized");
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
    }
}
