package dev.phonemod.relay;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.stream.Stream;

/**
 * Keeps a copy of everything the relay stores (players, contacts, Instacraft, Snapcraft, games,
 * pictures and videos) in a folder next to the plugin's own: plugins/PhoneRelay-backup.
 * Updating the plugin never touches it, so if relay-data is ever missing (a deleted folder, a fresh
 * install) everything comes back from it on the next start.
 */
final class Backup {
    private final Path base, dir;

    Backup(Path base) {
        this.base = base.toAbsolutePath().normalize();
        Path parent = this.base.getParent();
        this.dir = (parent != null ? parent : this.base).resolve(this.base.getFileName() + "-backup");
    }

    Path dir() { return dir; }

    /** a file of the backup, e.g. relay-data/gram.json */
    Path file(String rel) { return dir.resolve(rel); }

    /** before loading: bring back anything missing from relay-data (the main file first) */
    void restoreIfNeeded() {
        try {
            if (!Files.isDirectory(dir)) return;
            boolean missing = !Files.exists(base.resolve("relay-data").resolve("data.json"))
                || !Files.exists(base.resolve("relay-data").resolve("gram.json")) && Files.exists(dir.resolve("relay-data").resolve("gram.json"));
            if (!missing) return;
            int[] n = {0};
            try (Stream<Path> s = Files.walk(dir)) {
                s.filter(Files::isRegularFile).forEach(p -> {
                    Path dest = base.resolve(dir.relativize(p).toString());
                    if (Files.exists(dest)) return;
                    try {
                        Files.createDirectories(dest.getParent());
                        Files.copy(p, dest);
                        n[0]++;
                    } catch (IOException ignored) {}
                });
            }
            if (n[0] > 0) System.out.println("[relay] restored " + n[0] + " files from " + dir + " (relay-data was missing)");
        } catch (Exception e) {
            System.err.println("[relay] couldn't restore from backup: " + e);
        }
    }

    /** copies what changed into the backup (called every few minutes and on shutdown) */
    synchronized void sync() {
        try {
            Path data = base.resolve("relay-data");
            if (!Files.exists(data.resolve("data.json"))) return; // nothing real to back up yet
            Files.createDirectories(dir);
            copyTree(data, dir.resolve("relay-data"));
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(base, "games-*.json")) {
                for (Path p : ds) copyIfChanged(p, dir.resolve(p.getFileName().toString()));
            }
            // pictures and videos that were deleted on purpose go from the backup too
            try (Stream<Path> s = Files.walk(dir.resolve("relay-data"))) {
                s.filter(Files::isRegularFile).filter(p -> !p.getFileName().toString().endsWith(".json")).forEach(p -> {
                    Path src = data.resolve(dir.resolve("relay-data").relativize(p).toString());
                    if (!Files.exists(src)) try { Files.delete(p); } catch (IOException ignored) {}
                });
            }
        } catch (Exception e) {
            System.err.println("[relay] backup failed: " + e);
        }
    }

    private static void copyTree(Path from, Path to) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                String name = f.getFileName().toString();
                if (name.endsWith(".tmp")) return FileVisitResult.CONTINUE;
                copyIfChanged(f, to.resolve(from.relativize(f).toString()));
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void copyIfChanged(Path src, Path dest) throws IOException {
        if (Files.exists(dest) && Files.size(dest) == Files.size(src)
            && Files.getLastModifiedTime(dest).toMillis() >= Files.getLastModifiedTime(src).toMillis()) return;
        Files.createDirectories(dest.getParent());
        Path tmp = dest.resolveSibling(dest.getFileName() + ".part");
        Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
        Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
    }
}
