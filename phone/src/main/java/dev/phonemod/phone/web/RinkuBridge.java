package dev.phonemod.phone.web;

import de.keksuccino.rinku.Rinku;
import de.keksuccino.rinku.RinkuBrowser;
import net.minecraft.resources.Identifier;

/**
 * The only class that touches Rinku (the Chromium browser mod). It's loaded only when Rinku is
 * installed, so NoxPhone runs fine without it. Use {@link Web} from everywhere else.
 */
final class RinkuBridge implements Web.Engine {
    private RinkuBrowser browser;
    private int w = 1, h = 1;

    @Override
    public boolean ready() { return Rinku.isInitialized(); }

    @Override
    public boolean open() { return browser != null; }

    @Override
    public void load(String url) {
        if (!ready()) return;
        if (browser == null) {
            browser = Rinku.createBrowser(url, false, w, h);
        } else {
            browser.loadURL(url);
        }
        browser.setFocus(true);
    }

    @Override
    public void resize(int width, int height) {
        width = Math.max(1, width);
        height = Math.max(1, height);
        if (width == w && height == h) return;
        w = width;
        h = height;
        if (browser != null) browser.resize(w, h);
    }

    @Override
    public Identifier texture() {
        if (browser == null || !browser.isTextureReady()) return null;
        return browser.getTextureIdentifier();
    }

    @Override public int width() { return w; }

    @Override public int height() { return h; }

    @Override
    public String url() {
        if (browser == null) return "";
        String u = browser.getURL();
        return u == null ? "" : u;
    }

    @Override public boolean loading() { return browser != null && browser.isLoading(); }

    @Override public boolean canGoBack() { return browser != null && browser.canGoBack(); }

    @Override public void back() { if (browser != null) browser.goBack(); }

    @Override public void reload() { if (browser != null) browser.reload(); }

    @Override
    public void js(String code) {
        if (browser != null) browser.executeJavaScript(code, url(), 0);
    }

    @Override public void mouseMove(int x, int y) { if (browser != null) browser.sendMouseMove(x, y); }

    @Override
    public void mousePress(int x, int y, int button) {
        if (browser == null) return;
        browser.sendMouseMove(x, y);
        browser.sendMousePress(x, y, button);
        browser.setFocus(true);
    }

    @Override public void mouseRelease(int x, int y, int button) { if (browser != null) browser.sendMouseRelease(x, y, button); }

    @Override public void wheel(int x, int y, double amount) { if (browser != null) browser.sendMouseWheel(x, y, amount, 0); }

    @Override
    public void key(int key, int modifiers) {
        if (browser == null) return;
        browser.sendKeyPress(key, 0, modifiers);
        browser.sendKeyRelease(key, 0, modifiers);
    }

    @Override public void type(char c) { if (browser != null) browser.sendKeyTyped(c, 0); }

    @Override
    public void close() {
        if (browser == null) return;
        try {
            browser.close();
        } catch (Throwable ignored) {}
        browser = null;
    }
}
