package dev.phonemod.phone;

import java.net.URI;
import java.nio.file.Path;

/**
 * Opens a link or folder in the system's browser / file manager. The game's own way of doing this has
 * moved between versions, so it's found by name, with SDL and Java's Desktop as fallbacks.
 */
public final class OsOpen {
    private OsOpen() {}

    public static void uri(URI uri) {
        if (call("openUri", URI.class, uri)) return;
        try {
            Class<?> sdl = Class.forName("org.lwjgl.sdl.SDLMisc");
            Object ok = sdl.getMethod("SDL_OpenURL", CharSequence.class).invoke(null, uri.toString());
            if (Boolean.TRUE.equals(ok)) return;
        } catch (Throwable ignored) {}
        try { java.awt.Desktop.getDesktop().browse(uri); } catch (Throwable t) { System.err.println("[phone] can't open " + uri + ": " + t); }
    }

    public static void path(Path p) {
        if (call("openPath", Path.class, p)) return;
        uri(p.toUri());
    }

    private static boolean call(String name, Class<?> type, Object arg) {
        try {
            Object os = Class.forName("net.minecraft.util.Util").getMethod("getPlatform").invoke(null);
            os.getClass().getMethod(name, type).invoke(os, arg);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
