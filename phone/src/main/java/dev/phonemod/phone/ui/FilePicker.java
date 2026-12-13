package dev.phonemod.phone.ui;

import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/** The computer's own "open file" window (from LWJGL's tiny file dialogs), opened off the game thread. */
public final class FilePicker {
    private static volatile boolean open;

    private FilePicker() {}

    public static boolean busy() { return open; }

    /**
     * @param patterns like "*.png"
     * @param done     gets the chosen file on the game thread (never called if you cancel)
     * @param failed   run (on the game thread) if no window could be shown at all
     */
    public static void open(String title, String[] patterns, String description, Consumer<Path> done, Runnable failed) {
        if (open) return;
        open = true;
        Thread t = new Thread(() -> {
            String chosen = null;
            boolean ok = true;
            try (var stack = org.lwjgl.system.MemoryStack.stackPush()) {
                var filters = stack.mallocPointer(patterns.length);
                for (String p : patterns) filters.put(stack.UTF8(p));
                filters.flip();
                String home = System.getProperty("user.home") + java.io.File.separator;
                // tinyfd isn't in every version of the game: found by name, and if it's missing the caller's fallback runs
                Class<?> fd = Class.forName("org.lwjgl.util.tinyfd.TinyFileDialogs");
                chosen = (String) fd.getMethod("tinyfd_openFileDialog", CharSequence.class, CharSequence.class,
                    org.lwjgl.PointerBuffer.class, CharSequence.class, boolean.class).invoke(null, title, home, filters, description, false);
            } catch (Throwable e) {
                ok = false;
                System.err.println("[phone] file picker: " + e);
            } finally {
                open = false;
            }
            final String path = chosen;
            final boolean worked = ok;
            Minecraft.getInstance().execute(() -> {
                if (!worked) { if (failed != null) failed.run(); return; }
                if (path == null) return;
                Path p = Path.of(path);
                if (Files.isRegularFile(p)) done.accept(p);
            });
        }, "phone-file-picker");
        t.setDaemon(true);
        t.start();
    }

    /** shows a folder in the computer's file browser */
    public static void reveal(Path dir) {
        try { dev.phonemod.phone.OsOpen.path(dir); } catch (Throwable ignored) {}
    }
}
