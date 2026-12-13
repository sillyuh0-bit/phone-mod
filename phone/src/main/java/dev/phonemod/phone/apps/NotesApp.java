package dev.phonemod.phone.apps;

import dev.phonemod.phone.Sounds;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.Json;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.Theme;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Notes, like the iPhone's: a list of notes (newest first), tap one to write in it. */
public final class NotesApp extends BaseApp {
    public static final class Note {
        public String id;
        public String text = "";
        public long edited;
        public boolean pinned;
    }

    private static final int YELLOW = 0xFFE5A50A;
    private List<Note> notes;
    private Note editing;
    private boolean confirmDelete;
    private long caretMoved;

    public NotesApp() { super("notes", "Notes"); }

    @Override public String description() { return "Jot things down"; }

    @Override public boolean supportsLandscape() { return true; }

    @Override public boolean typing() { return editing != null && !confirmDelete; }

    @Override public int splashColor() { return Theme.dark() ? 0xFF000000 : 0xFFF2F2F7; }

    @Override protected int pageDepth() { return editing == null ? 0 : 1; }

    @Override protected Object pageKey() { return editing == null ? "list" : editing.id; }

    private List<Note> notes() {
        if (notes == null) {
            notes = Json.read(Json.dir().resolve("notes.json"), new com.google.gson.reflect.TypeToken<List<Note>>() {}.getType(), null);
            if (notes == null) notes = new ArrayList<>();
        }
        return notes;
    }

    private void save() {
        notes().removeIf(n -> n != editing && n.text.isBlank());
        Json.writeAsync(Json.dir().resolve("notes.json"), new ArrayList<>(notes()));
    }

    private void sort() {
        notes().sort((a, b) -> a.pinned != b.pinned ? (a.pinned ? -1 : 1) : Long.compare(b.edited, a.edited));
    }

    @Override
    public boolean back() {
        if (confirmDelete) { confirmDelete = false; return true; }
        if (editing != null) { closeNote(); return true; }
        return false;
    }

    private void closeNote() {
        if (editing != null && editing.text.isBlank()) notes().remove(editing);
        editing = null;
        sort();
        save();
        scroll = scrollTarget = 0;
    }

    private void newNote() {
        Note n = new Note();
        n.id = Long.toHexString(System.nanoTime());
        n.edited = System.currentTimeMillis();
        notes().add(0, n);
        editing = n;
        scroll = scrollTarget = 0;
    }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        if (editing != null) { drawEditor(g); return; }
        g.fill(0, 0, G.W, G.H, Theme.dark() ? 0xFF000000 : 0xFFF2F2F7);
        viewTop = App.STATUS + 34;
        viewBottom = G.H - 30;
        List<Note> list = notes();
        int y = viewTop + 4 - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        if (!list.isEmpty()) {
            int h = list.size() * 34;
            g.round(10, y, G.W - 20, h, 10, Theme.card());
            for (int i = 0; i < list.size(); i++) {
                Note n = list.get(i);
                int ry = y + i * 34;
                String[] lines = n.text.strip().split("\n", 2);
                String title = lines[0].isBlank() ? "New Note" : lines[0];
                String rest = lines.length > 1 ? lines[1].strip().replace('\n', ' ') : "No additional text";
                g.text(g.ellipsize((n.pinned ? "• " : "") + title, G.W - 44, 0.75f), 20, ry + 7, Theme.text(), 0.75f);
                g.text(when(n.edited) + "  " + g.ellipsize(rest, G.W - 90, 0.55f), 20, ry + 19, Theme.sub(), 0.55f);
                if (i < list.size() - 1) g.hline(20, ry + 33, G.W - 30, Theme.line());
                final Note fn = n;
                hit(10, Math.max(ry, viewTop), G.W - 20, 34, () -> { editing = fn; scroll = scrollTarget = 0; });
            }
            y += h;
        } else {
            g.center("No Notes", G.W / 2f, viewTop + 60, Theme.sub(), 0.9f);
        }
        contentHeight = y + (int) scroll - viewTop + 10;
        g.unclip();

        g.fill(0, 0, G.W, viewTop, Theme.dark() ? 0xFF000000 : 0xFFF2F2F7);
        g.text("Notes", 12, App.STATUS + 8, Theme.text(), 1.6f);
        // bottom bar: count + new note
        g.fill(0, G.H - 30, G.W, 30, Theme.dark() ? 0xF0101010 : 0xF5F8F8F8);
        g.hline(0, G.H - 30, G.W, Theme.line());
        g.center(list.size() + (list.size() == 1 ? " Note" : " Notes"), G.W / 2f, G.H - 21, Theme.sub(), 0.55f);
        drawCompose(g, G.W - 24, G.H - 26);
        hit(G.W - 34, G.H - 30, 34, 24, this::newNote);
    }

    private static void drawCompose(G g, int x, int y) {
        // a square with a pencil, in the Notes yellow
        g.round(x, y + 3, 12, 12, 3, YELLOW);
        g.round(x + 1, y + 4, 10, 10, 2, Theme.dark() ? 0xFF101010 : 0xFFF8F8F8);
        for (int i = 0; i < 7; i++) g.fill(x + 4 + i, y + 10 - i, 2, 2, YELLOW);
    }

    private static String when(long ts) {
        LocalDate d = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate();
        if (d.equals(LocalDate.now())) return Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a"));
        if (d.equals(LocalDate.now().minusDays(1))) return "Yesterday";
        return d.format(DateTimeFormatter.ofPattern("M/d/yy"));
    }

    private void drawEditor(G g) {
        g.fill(0, 0, G.W, G.H, Theme.dark() ? 0xFF000000 : 0xFFFFFFFF);
        viewTop = App.STATUS + 24;
        viewBottom = G.H - 30;
        int top = viewTop;
        g.clip(0, top, G.W, viewBottom - top);
        int y = top + 6 - (int) scroll;
        g.center(Instant.ofEpochMilli(editing.edited).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MMMM d, yyyy 'at' h:mm a")), G.W / 2f, y, Theme.sub(), 0.5f);
        y += 12;
        String[] paras = editing.text.split("\n", -1);
        int lastX = 12, lastY = y;
        boolean first = true;
        for (String para : paras) {
            float size = first ? 1.1f : 0.75f;
            int lh = first ? 13 : 10;
            List<String> lines = para.isEmpty() ? List.of("") : g.wrap(para, G.W - 24, size);
            for (String l : lines) {
                g.text(l, 12, y, Theme.text(), size);
                lastX = 12 + Math.round(g.width(l, size, size >= 1.2f));
                lastY = y;
                y += lh;
            }
            if (first) y += 2;
            first = false;
        }
        if (editing.text.isEmpty()) g.text("Title", 12, top + 18 - (int) scroll, Theme.sub(), 1.1f);
        // blinking caret at the end
        boolean on = (System.currentTimeMillis() - caretMoved) % 1000 < 550;
        if (on) g.fill(editing.text.isEmpty() ? 12 : lastX + 1, lastY - 1, 1, paras.length <= 1 ? 13 : 10, YELLOW);
        contentHeight = y + (int) scroll - top + 10;
        g.unclip();

        // top bar
        g.fill(0, 0, G.W, top, Theme.dark() ? 0xFF000000 : 0xFFFFFFFF);
        g.text("<", 8, App.STATUS + 4, YELLOW, 1.1f);
        g.text("Notes", 17, App.STATUS + 5, YELLOW, 0.8f);
        hit(0, App.STATUS, 60, 18, this::closeNote);
        g.right("Done", G.W - 10, App.STATUS + 5, YELLOW, 0.8f);
        hit(G.W - 40, App.STATUS, 40, 18, this::closeNote);
        // bottom bar: pin, delete
        g.fill(0, G.H - 30, G.W, 30, Theme.dark() ? 0xF0101010 : 0xF5F8F8F8);
        g.hline(0, G.H - 30, G.W, Theme.line());
        g.text(editing.pinned ? "Unpin" : "Pin", 14, G.H - 20, YELLOW, 0.7f);
        hit(0, G.H - 30, 50, 30, () -> { editing.pinned = !editing.pinned; save(); Sounds.play(Sounds.TAP, 1.2f, 0.4f); });
        g.image(dev.phonemod.phone.Ids.of("textures/ui/trash.png"), G.W - 24, G.H - 22, 12, 12, 64, 64, YELLOW);
        hit(G.W - 34, G.H - 30, 34, 30, () -> confirmDelete = true);
        if (confirmDelete) {
            g.fill(0, 0, G.W, G.H, 0x66000000);
            hit(0, 0, G.W, G.H, () -> confirmDelete = false);
            int sy = G.H - 92;
            g.round(8, sy, G.W - 16, 46, 12, Theme.dark() ? 0xF02C2C2E : 0xF8FFFFFF);
            g.center("This note will be deleted.", G.W / 2f, sy + 8, 0xFF8E8E93, 0.55f);
            g.hline(8, sy + 22, G.W - 16, Theme.line());
            g.center("Delete Note", G.W / 2f, sy + 30, Theme.RED, 0.8f);
            hit(8, sy + 22, G.W - 16, 24, () -> { notes().remove(editing); editing = null; confirmDelete = false; save(); });
            g.round(8, sy + 50, G.W - 16, 24, 12, Theme.dark() ? 0xF02C2C2E : 0xF8FFFFFF);
            g.center("Cancel", G.W / 2f, sy + 58, Theme.BLUE, 0.8f);
            hit(8, sy + 50, G.W - 16, 24, () -> confirmDelete = false);
        }
    }

    @Override
    public boolean keyPressed(int key, int mods) {
        if (editing == null || confirmDelete) return false;
        boolean ctrl = (mods & com.mojang.blaze3d.platform.InputConstants.MOD_CONTROL) != 0 || (mods & com.mojang.blaze3d.platform.InputConstants.MOD_SUPER) != 0;
        switch (key) {
            case com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER -> type("\n");
            case com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE -> {
                if (editing.text.isEmpty()) return false; // leaves the note
                int cut = editing.text.offsetByCodePoints(editing.text.length(), -1);
                editing.text = editing.text.substring(0, cut);
                touched();
                Sounds.key(true);
            }
            case com.mojang.blaze3d.platform.InputConstants.KEY_V -> { if (ctrl) { String c = net.minecraft.client.Minecraft.getInstance().keyboardHandler.getClipboard(); if (c != null) type(c); } }
            case com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE -> closeNote();
            default -> {}
        }
        return true;
    }

    @Override
    public boolean charTyped(char c) {
        if (editing == null || confirmDelete || c < 32 || c == 127) return false;
        type(String.valueOf(c));
        Sounds.key(false);
        return true;
    }

    private void type(String s) {
        if (editing.text.length() + s.length() > 5000) return;
        editing.text += s;
        touched();
        scrollToEnd();
    }

    private void touched() {
        editing.edited = System.currentTimeMillis();
        caretMoved = System.currentTimeMillis();
        save();
    }

    @Override
    public void onClose() { if (editing != null) save(); }

    // test hook
    public void demo() {
        if (!notes().isEmpty()) return;
        Note a = new Note(); a.id = "a"; a.text = "Base build list\nBeacon, shulker boxes, 4 stacks of quartz"; a.edited = System.currentTimeMillis(); a.pinned = true;
        Note b = new Note(); b.id = "b"; b.text = "Coords\nStronghold -340 22 1180"; b.edited = System.currentTimeMillis() - 90_000_000L;
        notes().add(a); notes().add(b);
        editing = null;
    }

    public void openDemo() { demo(); editing = notes().get(0); }
}
