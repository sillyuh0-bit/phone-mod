package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.Photos;
import dev.phonemod.phone.net.Net;
import dev.phonemod.phone.net.RelayClient;
import dev.phonemod.phone.ui.Emoji;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.TextField;
import dev.phonemod.phone.ui.Theme;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

public final class MessagesApp extends BaseApp {
    public static MessagesApp INSTANCE;

    private enum View { LIST, THREAD, NEW, PICKER, IMAGE, GROUP }

    private View view = View.LIST;
    private String thread;
    private Path viewing;
    private final TextField input = new TextField("iMessage");
    private final TextField search = new TextField("Search");
    private int lastCount = -1;
    private boolean emojiOpen;
    private float emojiAnim;
    private long emojiStep;
    private float emojiScroll;
    private String emojiJump;
    private final TextField emojiSearch = new TextField("Search Emoji");
    private static final int EMOJI_H = 172;
    private float pickerScroll;

    public MessagesApp() {
        super("messages", "Messages");
        INSTANCE = this;
        input.onSubmit = text -> {
            if (thread != null) {
                if (replyTo != null) { Net.sendReply(thread, text, replyTo.id); replyTo = null; }
                else Net.sendText(thread, text);
                dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.SEND);
                input.text = "";
                scrollToEndNext = true;
            }
        };
    }

    private boolean scrollToEndNext;
    private boolean wasTyping;
    private String lastTyped = "";

    public boolean isReading(String uuid) {
        return Phone.get().mode() != Phone.Mode.AWAY && Phone.get().current() == this
            && (view == View.THREAD || view == View.PICKER) && uuid.equals(thread);
    }

    /** opens the emoji keyboard (used by the in-game test) */
    public void openEmoji() { emojiOpen = true; emojiScroll = 0; }

    /** when each message first showed, for its pop-in */
    private final java.util.Map<String, Long> seen = new java.util.HashMap<>();
    private boolean seenAll;

    /** ease out with a little overshoot, like iOS' bubbles */
    private static float backOut(float t) {
        t = Math.min(1f, t);
        float c1 = 1.5f, c3 = c1 + 1;
        float u = t - 1;
        return 1 + c3 * u * u * u + c1 * u * u;
    }

    /** test hook: a group's info page */
    public void testGroupInfo(String id) { thread = id; view = View.GROUP; adding = false; }

    public void openThread(String uuid) {
        thread = uuid;
        view = View.THREAD;
        PhoneData.Thread t = PhoneData.get().thread(uuid, null);
        t.unread = 0;
        PhoneData.get().save();
        scroll = scrollTarget = 0;
        scrollToEndNext = true;
        lastCount = -1;
        seen.clear();
        seenAll = false;
        menuMsg = null;
        replyTo = null;
        groupMode = false;
        picked.clear();
        input.focused = true;
    }

    @Override
    public void onOpen() {
        if (view == View.THREAD && thread != null) {
            PhoneData.get().thread(thread, null).unread = 0;
            scrollToEndNext = true;
        }
    }

    @Override
    public boolean typing() { return input.focused || search.focused || emojiSearch.focused || groupName.focused; }

    @Override
    protected int pageDepth() { return switch (view) { case LIST -> 0; case THREAD, NEW -> 1; default -> 2; }; }

    @Override
    protected Object pageKey() { return view + ":" + thread; }

    @Override
    public void onClose() { if (videoPlayer != null) { videoPlayer.close(); videoPlayer = null; } }

    @Override
    public boolean back() {
        if (viewingVideo != null) { closeVideo(); return true; }
        if (menuMsg != null) { menuMsg = null; return true; }
        if (replyTo != null && view == View.THREAD) { replyTo = null; return true; }
        if (groupMode && view == View.NEW) { groupMode = false; picked.clear(); return true; }
        if (dev.phonemod.phone.media.VoiceNotes.recording()) { dev.phonemod.phone.media.VoiceNotes.cancel(); return true; }
        if (emojiOpen) { emojiOpen = false; emojiSearch.focused = false; return true; }
        input.focused = false;
        if (thread != null && view == View.THREAD) { Net.typing(thread, false); lastTyped = ""; input.text = ""; }
        search.focused = false;
        switch (view) {
            case THREAD, NEW -> { view = View.LIST; scroll = scrollTarget = 0; return true; }
            case PICKER, IMAGE -> { view = View.THREAD; return true; }
            case GROUP -> { if (adding) { adding = false; toAdd.clear(); } else view = View.THREAD; return true; }
            default -> { return false; }
        }
    }

    @Override
    protected void press(double x, double y) {
        if (view == View.THREAD) {
            boolean wasSearch = emojiSearch.focused;
            if (emojiOpen) emojiSearch.click(x, y);
            if (!emojiSearch.focused) input.click(x, y);
            if (emojiSearch.focused) input.focused = false;
            if (wasSearch && !emojiSearch.focused && !input.focused && y > G.H - EMOJI_H) emojiSearch.focused = false;
        }
        if (view == View.LIST) search.click(x, y);
        if (view == View.NEW && groupMode) groupName.click(x, y);
    }

    @Override
    public boolean keyPressed(int key, int mods) {
        if (groupName.key(key, mods)) return true;
        if (emojiSearch.key(key, mods)) return true;
        if (input.key(key, mods)) return true;
        return search.key(key, mods);
    }

    @Override
    public boolean charTyped(char c) {
        if (groupName.chr(c)) return true;
        if (emojiSearch.chr(c)) { emojiScroll = 0; return true; }
        if (input.chr(c)) return true;
        return search.chr(c);
    }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        background(g);
        switch (view) {
            case LIST -> drawList(g);
            case NEW -> drawNew(g);
            case THREAD -> drawThread(g, mx, my);
            case PICKER -> { drawThread(g, mx, my); drawPicker(g); }
            case IMAGE -> drawImage(g);
            case GROUP -> drawGroup(g);
        }
    }

    // ---------- a group chat's info: who's in it, and adding people ----------
    private boolean adding;
    private final java.util.Set<String> toAdd = new java.util.LinkedHashSet<>();

    private void drawGroup(G g) {
        PhoneData.Thread t = PhoneData.get().thread(thread, null);
        int top = App.STATUS + 26;
        viewTop = top;
        viewBottom = G.H - 14;
        int y = top + 8 - (int) scroll;
        g.clip(0, top, G.W, viewBottom - top);
        String me = Net.me();
        if (!adding) {
            avatar(g, t, G.W / 2 - 24, y, 48);
            g.center(g.ellipsize(t.name == null ? "Group" : t.name, G.W - 30, 0.8f), G.W / 2f, y + 54, Theme.text(), 0.8f);
            g.center((t.members.size() + 1) + " people", G.W / 2f, y + 66, Theme.sub(), 0.5f);
            y += 80;
            g.round(10, y, G.W - 20, 26, 10, Theme.card());
            g.circle(26, y + 13, 8, Theme.BLUE);
            g.center("+", 26, y + 7, 0xFFFFFFFF, 0.8f);
            g.text("Add People", 40, y + 9, Theme.BLUE, 0.7f);
            hit(10, Math.max(y, top), G.W - 20, 26, () -> { adding = true; toAdd.clear(); scroll = scrollTarget = 0; });
            y += 34;
            List<String> everyone = new java.util.ArrayList<>();
            everyone.add(me);
            everyone.addAll(t.members);
            int h = everyone.size() * 28;
            g.round(10, y, G.W - 20, h, 10, Theme.card());
            for (int i = 0; i < everyone.size(); i++) {
                String u = everyone.get(i);
                int ry = y + i * 28;
                String n = u.equals(me) ? "You" : PhoneData.get().nameOf(u);
                if (n == null || n.equals("Unknown")) n = Net.memberNames.getOrDefault(u, "Someone");
                try { g.face(java.util.UUID.fromString(u), n, 18, ry + 5, 18); } catch (Exception ignored) {}
                g.text(g.ellipsize(n, G.W - 70, 0.65f), 44, ry + 10, Theme.text(), 0.65f);
                if (i > 0) g.hline(44, ry, G.W - 54, Theme.line());
            }
            y += h + 10;
        } else {
            // pick contacts who aren't in it yet
            g.text("Add to " + g.ellipsize(t.name == null ? "the group" : t.name, G.W - 80, 0.6f), 12, y, Theme.sub(), 0.6f);
            y += 14;
            int n = 0;
            for (PhoneData.Person p : PhoneData.get().contacts.values()) {
                if (t.members.contains(p.uuid) || p.uuid.equals(me)) continue;
                n++;
                boolean on = toAdd.contains(p.uuid);
                g.face(p.id(), p.name, 14, y + 5, 20);
                g.text(g.ellipsize(p.name, G.W - 80, 0.7f), 42, y + 11, Theme.text(), 0.7f);
                dev.phonemod.phone.net.Roles.draw(g, p.uuid, 42.5f + g.width(g.ellipsize(p.name, G.W - 80, 0.7f), 0.7f, false), y + 11, 0.7f, G.W - 34);
                g.circle(G.W - 22, y + 15, 7, on ? Theme.BLUE : Theme.line());
                if (!on) g.circle(G.W - 22, y + 15, 6, Theme.bg());
                final String u = p.uuid;
                hit(0, Math.max(y, top), G.W, 30, () -> { if (!toAdd.remove(u)) toAdd.add(u); });
                y += 30;
            }
            if (n == 0) g.center("Everyone in your contacts is already here.", G.W / 2f, y + 10, Theme.sub(), 0.55f);
        }
        contentHeight = y + (int) scroll - top + 10;
        g.unclip();
        g.fill(0, 0, G.W, top, Theme.bg());
        backButton(g, adding ? "Cancel" : "", App.STATUS + 6, () -> back());
        g.center(adding ? "Add People" : "Group Info", G.W / 2f, App.STATUS + 8, Theme.text(), 0.7f);
        if (adding) {
            g.right("Add", G.W - 10, App.STATUS + 8, toAdd.isEmpty() ? Theme.sub() : Theme.BLUE, 0.7f);
            hit(G.W - 40, App.STATUS, 40, 24, () -> addPeople(t));
        }
        g.hline(0, top, G.W, Theme.line());
    }

    private void addPeople(PhoneData.Thread t) {
        if (toAdd.isEmpty()) return;
        List<String> names = new java.util.ArrayList<>();
        for (String u : toAdd) { if (!t.members.contains(u)) t.members.add(u); names.add(PhoneData.get().nameOf(u)); }
        PhoneData.get().save();
        // tells everyone (the new people too): the message carries the new member list
        Net.sendText(thread, "added " + String.join(", ", names) + " to the group");
        toAdd.clear();
        adding = false;
        view = View.THREAD;
        scrollToEndNext = true;
    }

    // ---------- conversation list ----------

    private void drawList(G g) {
        viewTop = App.STATUS + 58;
        viewBottom = G.H - 10;
        PhoneData d = PhoneData.get();
        String q = search.text.trim().toLowerCase();
        List<PhoneData.Thread> threads = d.sortedThreads().stream()
            .filter(t -> q.isEmpty() || (t.name != null && t.name.toLowerCase().contains(q))).toList();

        int y = viewTop - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        if (threads.isEmpty()) {
            g.center(q.isEmpty() ? "No messages yet" : "No results", G.W / 2f, viewTop + 40, Theme.sub(), 0.8f);
            if (q.isEmpty()) g.center("Tap the pencil to text a contact", G.W / 2f, viewTop + 54, Theme.sub(), 0.6f);
        }
        for (PhoneData.Thread t : threads) {
            if (visible(y, 40)) {
                PhoneData.Person p = d.contacts.get(t.uuid);
                if (t.unread > 0) g.circle(6, y + 18, 3, Theme.BLUE);
                avatar(g, t, 12, y + 6, 26);
                if (p != null && p.online) g.circle(36, y + 30, 3, Theme.GREEN);
                String tn = g.ellipsize(t.name == null ? "?" : t.name, 90, 0.8f);
                g.text(tn, 44, y + 7, Theme.text(), 0.8f);
                if (!t.group()) dev.phonemod.phone.net.Roles.draw(g, t.uuid, 44.5f + g.width(tn, 0.8f, false), y + 7, 0.8f, G.W - 40);
                PhoneData.Message last = t.last();
                g.right(ago(last.ts) + " >", G.W - 8, y + 8, Theme.sub(), 0.6f);
                String preview = last.voice != null ? "Voice message" : last.image != null && (last.text == null || last.text.isEmpty()) ? "Photo" : last.text;
                if (last.mine) preview = (last.state == 2 ? "Not delivered: " : "You: ") + preview;
                g.text(g.ellipsize(preview == null ? "" : preview, G.W - 56, 0.65f), 44, y + 20, Theme.sub(), 0.65f);
                g.hline(44, y + 39, G.W - 44, Theme.line());
                String id = t.uuid;
                hit(0, Math.max(y, viewTop), G.W, 40, () -> openThread(id));
            }
            y += 40;
        }
        g.unclip();
        contentHeight = threads.size() * 40;

        // header drawn last so the list scrolls under it
        g.fill(0, 0, G.W, viewTop, Theme.bg());
        g.text("Messages", 12, App.STATUS + 12, Theme.text(), 1.6f);
        // compose button
        g.round(G.W - 26, App.STATUS + 10, 16, 16, 4, Theme.BLUE);
        g.center("+", G.W - 18, App.STATUS + 14, 0xFFFFFFFF, 1f);
        hit(G.W - 30, App.STATUS + 6, 26, 24, () -> { view = View.NEW; scroll = scrollTarget = 0; });
        search.render(g, 10, App.STATUS + 36, G.W - 20, 16, 0.7f);
        if (!RelayClient.get().connected()) {
            g.center(RelayClient.get().stateText(), G.W / 2f, G.H - 20, Theme.RED, 0.6f);
        }
    }

    private void drawNew(G g) {
        bar(g, groupMode ? "New Group" : "New Message", groupMode ? "Cancel" : "Back", () -> {
            if (groupMode) { groupMode = false; picked.clear(); } else view = View.LIST;
        });
        viewTop = App.STATUS + 24;
        int y = viewTop + 6 - (int) scroll;
        List<PhoneData.Person> people = PhoneData.get().sortedContacts();
        if (groupMode) {
            groupName.render(g, 10, y, G.W - 20, 16, 0.7f);
            y += 22;
            g.text("Pick at least two people", 10, y, Theme.sub(), 0.55f);
            y += 10;
        } else {
            g.text("To:", 10, y + 2, Theme.sub(), 0.75f);
            y += 16;
            if (people.size() >= 2) {
                g.circle(23, y + 15, 11, Theme.BLUE);
                g.center("+", 23, y + 10, 0xFFFFFFFF, 1f);
                g.text("New Group", 42, y + 10, Theme.BLUE, 0.8f);
                hit(0, y, G.W, 30, () -> { groupMode = true; picked.clear(); groupName.text = ""; });
                g.hline(42, y + 30, G.W - 42, Theme.line());
                y += 31;
            }
        }
        if (people.isEmpty()) {
            g.center("No contacts yet", G.W / 2f, y + 20, Theme.sub(), 0.8f);
            button(g, "Add contacts", G.W / 2 - 45, y + 38, 90, 18, Theme.BLUE, 0xFFFFFFFF, () -> Phone.get().open("contacts"));
        }
        for (PhoneData.Person p : people) {
            g.face(p.id(), p.name, 12, y + 4, 22);
            dot(g, 32, y + 24, p.online);
            g.text(p.name, 42, y + 10, Theme.text(), 0.8f);
            dev.phonemod.phone.net.Roles.draw(g, p.uuid, 42.5f + g.width(p.name, 0.8f, false), y + 10, 0.8f, G.W - 30);
            String id = p.uuid;
            if (groupMode) {
                boolean on = picked.contains(id);
                g.circle(G.W - 20, y + 15, 7, on ? Theme.BLUE : Theme.line());
                if (!on) g.circle(G.W - 20, y + 15, 6, Theme.bg());
                else g.center("\u2713", G.W - 20, y + 11, 0xFFFFFFFF, 0.7f);
                hit(0, y, G.W, 30, () -> { if (!picked.remove(id)) picked.add(id); });
            } else hit(0, y, G.W, 30, () -> openThread(id));
            g.hline(42, y + 30, G.W - 42, Theme.line());
            y += 31;
        }
        contentHeight = y + (int) scroll - viewTop + 40;
        if (groupMode && picked.size() >= 2) {
            button(g, "Create Group (" + (picked.size() + 1) + ")", 20, G.H - 34, G.W - 40, 20, Theme.BLUE, 0xFFFFFFFF, () -> {
                String id = Net.newGroup(groupName.text.trim(), new java.util.ArrayList<>(picked));
                groupName.focused = false;
                openThread(id);
            });
        }
    }

    // ---------- a conversation ----------

    private record Laid(PhoneData.Message m, int y, int h, List<String> lines, int bw, int imgW, int imgH, DynImage img, boolean stamp,
                        int pre, String sender, String quote) {}

    // ---------- tapbacks, replies, group chats ----------
    private static final String[] TAPBACKS = {"\u2764\uFE0F", "\uD83D\uDC4D", "\uD83D\uDC4E", "\uD83D\uDE02", "\u203C\uFE0F", "\u2753"};
    /** the message whose tapback menu is open (held down), and when it opened */
    private PhoneData.Message menuMsg;
    private long menuAt;
    private float[] menuRect;
    /** answering this message (shown over the input) */
    private PhoneData.Message replyTo;
    private long holdAt;
    private double holdX, holdY;
    private boolean swallowRelease;
    private final List<Object[]> bubbleRects = new java.util.ArrayList<>();
    // making a group chat
    private boolean groupMode;
    private final java.util.LinkedHashSet<String> picked = new java.util.LinkedHashSet<>();
    private final TextField groupName = new TextField("Group name (optional)");

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (menuMsg != null) {
            swallowRelease = false;
            return super.mouseClicked(x, y, button);
        }
        if (view == View.THREAD) { holdAt = System.currentTimeMillis(); holdX = x; holdY = y; }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        holdAt = 0;
        if (swallowRelease) { swallowRelease = false; cancelPress(); return true; }
        return super.mouseReleased(x, y, button);
    }

    /** test hook: opens the menu on the newest bubble on screen */
    public void testMenu() {
        if (bubbleRects.isEmpty()) return;
        Object[] br = bubbleRects.get(bubbleRects.size() - 1);
        menuMsg = (PhoneData.Message) br[0];
        menuRect = (float[]) br[1];
        menuAt = System.currentTimeMillis() - 1000;
    }

    /** test hook */
    public void testReply(PhoneData.Message m) { replyTo = m; }

    /** a group chat's picture: two faces overlapping, or a grey circle */
    private void avatar(G g, PhoneData.Thread t, int x, int y, int size) {
        if (t != null && t.group()) {
            g.circle(x + size / 2, y + size / 2, size / 2, Theme.dark() ? 0xFF3A3A3C : 0xFFD1D1D6);
            int s2 = Math.round(size * 0.55f);
            List<String> mem = t.members;
            if (mem.size() > 0) faceOf(g, mem.get(0), x + 1, y + 2, s2);
            if (mem.size() > 1) faceOf(g, mem.get(1), x + size - s2 - 1, y + size - s2 - 2, s2);
            return;
        }
        String id = t == null ? thread : t.uuid;
        try { g.face(UUID.fromString(id), t == null ? "?" : t.name, x, y, size); } catch (Exception e) { g.circle(x + size / 2, y + size / 2, size / 2, 0xFF8E8E93); }
    }

    private static void faceOf(G g, String uuid, int x, int y, int size) {
        String n = PhoneData.get().contacts.containsKey(uuid) ? PhoneData.get().nameOf(uuid) : Net.memberNames.getOrDefault(uuid, "?");
        try { g.face(UUID.fromString(uuid), n, x, y, size); } catch (Exception ignored) {}
    }

    private static String previewOf(PhoneData.Message m) {
        if (m.voice != null) return "Voice message";
        if (dev.phonemod.phone.net.GramClient.sharedId(m.text) != null) return "Shared a post";
        if (m.image != null && (m.text == null || m.text.isEmpty())) return "Photo";
        return m.text == null ? "" : m.text;
    }

    private PhoneData.Message find(PhoneData.Thread t, String id) {
        if (id == null) return null;
        for (int i = t.messages.size() - 1; i >= 0; i--) if (id.equals(t.messages.get(i).id)) return t.messages.get(i);
        return null;
    }

    /** the held message's menu: a row of tapbacks over it, Reply / Copy under it (like iOS) */
    private void drawMenu(G g, PhoneData.Thread t) {
        float a = Math.min(1f, (System.currentTimeMillis() - menuAt) / 180f);
        float e = 1 - (1 - a) * (1 - a);
        g.fill(0, 0, G.W, G.H, ((int) (e * 150) << 24) | 0x000000);
        hit(0, 0, G.W, G.H, () -> menuMsg = null);
        float[] r = menuRect;
        PhoneData.Message m = menuMsg;
        boolean mine = m.mine;
        // tapback bar
        int bw = 6 * 20 + 8, bh = 24;
        int bx = Math.round(Math.max(6, Math.min(G.W - 6 - bw, mine ? r[0] + r[2] - bw : r[0])));
        int byy = Math.round(Math.max(App.STATUS + 4, r[1] - bh - 6));
        var pose = g.g.pose();
        pose.pushMatrix();
        float sc = 0.6f + 0.4f * e;
        pose.translate(bx + (mine ? bw : 0), byy + bh);
        pose.scale(sc, sc);
        pose.translate(-(bx + (mine ? bw : 0)), -(byy + bh));
        g.round(bx, byy, bw, bh, 12, Theme.dark() ? 0xFF2C2C2E : 0xFFFFFFFF);
        String mineR = m.reactions == null ? null : m.reactions.get("me");
        for (int i = 0; i < TAPBACKS.length; i++) {
            int cx = bx + 4 + i * 20 + 10;
            if (TAPBACKS[i].equals(mineR)) g.circle(cx, byy + bh / 2, 10, Theme.BLUE);
            g.center(TAPBACKS[i], cx, byy + 7, 0xFFFFFFFF, 0.9f);
            final String em = TAPBACKS[i];
            hit(cx - 10, byy, 20, bh, () -> {
                Net.react(thread, m, em);
                dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 1.4f, 0.5f);
                menuMsg = null;
            });
        }
        pose.popMatrix();
        // the bubble itself stays lit on top of the dimming
        g.round(Math.round(r[0]) - 1, Math.round(r[1]) - 1, Math.round(r[2]) + 2, Math.round(r[3]) + 2, 9, 0x22FFFFFF);
        // actions
        int mw = 96, mh = m.text != null && !m.text.isEmpty() ? 44 : 22;
        int mx = Math.round(Math.max(6, Math.min(G.W - 6 - mw, mine ? r[0] + r[2] - mw : r[0])));
        int my = Math.round(Math.min(G.H - mh - 40, r[1] + r[3] + 6));
        g.round(mx, my, mw, mh, 10, Theme.dark() ? 0xF02C2C2E : 0xF8FFFFFF);
        g.text("Reply", mx + 10, my + 7, Theme.text(), 0.7f);
        g.right("\u21A9", mx + mw - 10, my + 6, Theme.text(), 0.8f);
        hit(mx, my, mw, 22, () -> { replyTo = m; menuMsg = null; input.focused = true; });
        if (mh > 22) {
            g.hline(mx, my + 22, mw, Theme.line());
            g.text("Copy", mx + 10, my + 29, Theme.text(), 0.7f);
            hit(mx, my + 22, mw, 22, () -> {
                net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(m.text);
                menuMsg = null;
            });
        }
    }

    private void drawThread(G g, int mx, int my) {
        PhoneData d = PhoneData.get();
        PhoneData.Thread t = d.thread(thread, null);
        if (t.unread > 0 && Phone.get().mode() != Phone.Mode.AWAY) { t.unread = 0; d.save(); }
        PhoneData.Person person = d.contacts.get(thread);

        int top = App.STATUS + 42;
        // the emoji keyboard slides up (and the chat with it)
        long kn = System.nanoTime();
        float kdt = emojiStep == 0 ? 1f : Math.min(4f, (kn - emojiStep) / 16_666_666f);
        emojiStep = kn;
        emojiAnim += ((emojiOpen ? 1f : 0f) - emojiAnim) * (1 - (float) Math.pow(0.72, kdt));
        if (Math.abs((emojiOpen ? 1f : 0f) - emojiAnim) < 0.01f) emojiAnim = emojiOpen ? 1f : 0f;
        int bottom = G.H - 34 - Math.round(emojiAnim * (EMOJI_H - 10));
        viewTop = top;
        viewBottom = bottom;

        // lay out
        List<PhoneData.Message> msgs = t.messages;
        int from = Math.max(0, msgs.size() - 200);
        java.util.ArrayList<Laid> laid = new java.util.ArrayList<>();
        int y = 6;
        long prevTs = 0;
        int maxW = 118;
        for (int i = from; i < msgs.size(); i++) {
            PhoneData.Message m = msgs.get(i);
            boolean stamp = m.ts - prevTs > 3600_000L;
            prevTs = m.ts;
            if (stamp) y += 14;
            int h = 0, bw = 0, iw = 0, ih = 0;
            List<String> lines = List.of();
            DynImage img = null;
            int pre = 0;
            String sender = null, quote = null;
            if (t.group() && !m.mine) {
                PhoneData.Message prev = i > from ? msgs.get(i - 1) : null;
                if (prev == null || prev.mine || prev.from == null || !prev.from.equals(m.from) || stamp) {
                    sender = m.fromName != null ? m.fromName : "?";
                    pre += 9;
                }
            }
            if (m.replyTo != null) {
                PhoneData.Message orig = find(t, m.replyTo);
                quote = orig == null ? "Reply" : previewOf(orig);
                pre += 15;
            }
            if (m.reactions != null && !m.reactions.isEmpty()) pre += 7;
            h += pre;
            if (m.image != null) {
                img = Images.file(Photos.mediaDir().resolve(m.image), 480);
                if (img != null) {
                    iw = 90;
                    ih = Math.min(140, Math.round(90f * img.height() / img.width()));
                } else { iw = 90; ih = 90; }
                h += ih + 2;
            }
            if (m.voice != null) {
                bw = 118;
                h += 24;
            }
            if (dev.phonemod.phone.net.GramClient.sharedId(m.text) != null) {
                // a shared Instacraft post: shown as a card
                iw = 108;
                ih = 146;
                h += 148;
            } else if (m.text != null && !m.text.isEmpty()) {
                lines = g.wrap(m.text, maxW - 12, 0.75f);
                int tw = 0;
                for (String l : lines) tw = Math.max(tw, (int) Math.ceil(g.textWidth(l) * 0.75f));
                bw = tw + 13;
                h += lines.size() * 9 + 8;
            }
            laid.add(new Laid(m, y, h, lines, bw, iw, ih, img, stamp, pre, sender, quote));
            y += h + 3;
        }
        PhoneData.Message lastMine = null;
        for (int i = msgs.size() - 1; i >= 0; i--) if (msgs.get(i).mine) { lastMine = msgs.get(i); break; }
        if (lastMine != null) y += 10;
        // they're typing: an animated bubble on their side
        boolean typing = t.typingUntil > System.currentTimeMillis();
        int typingY = y;
        if (typing) y += 22;
        if (typing != wasTyping) { if (typing && scrollTarget >= contentHeight - (bottom - top) - 60) scrollToEndNext = true; wasTyping = typing; }
        // tell them we've read what they sent
        if (Phone.get().mode() != Phone.Mode.AWAY) {
            for (int i = msgs.size() - 1; i >= 0; i--) if (!msgs.get(i).mine) { Net.read(thread, msgs.get(i).ts); break; }
        }
        // and that we're typing
        String typed = input.text;
        if (!typed.equals(lastTyped)) {
            Net.typing(thread, !typed.isBlank());
            lastTyped = typed;
        }
        contentHeight = y + 4;
        if (scrollToEndNext || (lastCount >= 0 && msgs.size() != lastCount && scrollTarget >= contentHeight - (bottom - top) - 120)) {
            scrollToEnd();
            scroll = scrollTarget;
            scrollToEndNext = false;
        }
        lastCount = msgs.size();

        g.clip(0, top, G.W, bottom - top);
        bubbleRects.clear();
        int base = top - (int) scroll;
        long nowMs = System.currentTimeMillis();
        for (Laid l : laid) {
            int by = base + l.y;
            if (l.stamp) g.center(dayStamp(l.m.ts), G.W / 2f, by - 11, Theme.sub(), 0.55f);
            // new bubbles pop up into place (the ones already there when you opened the chat don't)
            Long born = seen.get(l.m.id);
            if (born == null) { born = seenAll ? nowMs : 0L; seen.put(l.m.id, born); }
            float age = (nowMs - born) / 380f;
            if (!visible(by, l.h)) continue;
            boolean mine = l.m.mine;
            if (l.sender != null) g.text(l.sender, 14, by, Theme.sub(), 0.5f);
            if (l.quote != null) {
                int qy = by + (l.sender != null ? 9 : 0);
                String q = g.ellipsize(l.quote, 100, 0.55f);
                int qw = Math.round(g.width(q, 0.55f, false)) + 12;
                int qx = mine ? G.W - 8 - qw : 8;
                g.round(qx, qy, qw, 12, 6, Theme.dark() ? 0xFF2C2C2E : 0xFFE9E9EB);
                g.text(q, qx + 6, qy + 3, Theme.sub(), 0.55f);
                g.fill(mine ? G.W - 14 : 14, qy + 12, 1, 3, Theme.line());
            }
            var pz = g.g.pose();
            pz.pushMatrix();
            if (age < 1f) {
                float e = backOut(Math.max(0f, age));
                float ax = mine ? G.W - 8 : 8, ay = by + l.h;
                pz.translate(0, (1 - Math.min(1f, age * 1.6f)) * 14f);
                pz.translate(ax, ay);
                float sc = 0.55f + 0.45f * e;
                pz.scale(sc, sc);
                pz.translate(-ax, -ay);
            }
            int cy = by + l.pre;
            {
                int bwid = Math.max(l.bw, l.imgW), bhgt = l.h - l.pre;
                int bx0 = mine ? G.W - 8 - bwid : 8;
                bubbleRects.add(new Object[]{l.m, new float[]{bx0, cy, bwid, bhgt}});
            }
            if (l.m.image != null) {
                int ix = mine ? G.W - 8 - l.imgW : 8;
                if (l.img != null) {
                    g.round(ix - 1, cy - 1, l.imgW + 2, l.imgH + 2, 6, Theme.line());
                    g.image(l.img.id, ix, cy, l.imgW, l.imgH, l.img.width(), l.img.height());
                    Path file = Photos.mediaDir().resolve(l.m.image);
                    if (l.m.video != null || l.m.videoMs > 0) {
                        // a video: play button and its length over the first frame
                        g.circle(ix + l.imgW / 2, cy + l.imgH / 2, 11, 0x88000000);
                        MusicApp.playIcon(g, ix + l.imgW / 2 + 1, cy + l.imgH / 2, 5, 0xFFFFFFFF, true);
                        String len = l.m.videoMs / 60000 + ":" + String.format("%02d", (l.m.videoMs / 1000) % 60);
                        g.right(len, ix + l.imgW - 4, cy + l.imgH - 9, 0xFFFFFFFF, 0.5f);
                        if (l.m.video == null) g.text("Sending...", ix + 4, cy + l.imgH - 9, 0xFFFFFFFF, 0.5f);
                        final PhoneData.Message vm = l.m;
                        hit(ix, Math.max(cy, top), l.imgW, l.imgH, () -> { if (vm.video != null) { viewingVideo = vm.video; viewing = null; view = View.IMAGE; } });
                    } else
                    hit(ix, Math.max(cy, top), l.imgW, l.imgH, () -> { viewing = file; view = View.IMAGE; });
                } else {
                    g.round(ix, cy, l.imgW, l.imgH, 6, Theme.bg2());
                    g.center("...", ix + l.imgW / 2f, cy + l.imgH / 2f - 3, Theme.sub(), 0.8f);
                }
                cy += l.imgH + 2;
            }
            if (l.m.voice != null) {
                int bx = mine ? G.W - 8 - l.bw : 8, bh = 22;
                int bg = mine ? (l.m.state == 2 ? 0xFF8AB8F0 : Theme.BLUE) : Theme.bubbleOther();
                int fg = mine ? 0xFFFFFFFF : Theme.bubbleOtherText();
                int dim = (fg & 0xFFFFFF) | 0x66000000;
                g.round(bx, cy, l.bw, bh, 11, bg);
                Path file = Photos.mediaDir().resolve(l.m.voice);
                boolean on = dev.phonemod.phone.media.VoiceNotes.playing(l.m.id);
                g.image(Ids.of(on ? "textures/ui/msg_pause.png" : "textures/ui/msg_play.png"), bx + 6, cy + 6, 10, 10, 64, 64, fg);
                float[] wave = dev.phonemod.phone.media.VoiceNotes.wave(l.m.id, file, 26);
                float prog = dev.phonemod.phone.media.VoiceNotes.progress(l.m.id);
                for (int i = 0; i < wave.length; i++) {
                    int bar = Math.max(2, Math.round(wave[i] * 12));
                    boolean played = on && i < prog * wave.length;
                    g.round(bx + 21 + i * 3, cy + 11 - bar / 2, 2, bar, 1, on && !played ? dim : fg);
                }
                int secs = Math.max(1, Math.round((on ? l.m.voiceMs * (1 - prog) : l.m.voiceMs) / 1000f));
                g.right(secs / 60 + ":" + String.format("%02d", secs % 60), bx + l.bw - 7, cy + 7, fg, 0.6f);
                String vid = l.m.id;
                hit(bx, Math.max(cy, top), l.bw, bh, () -> dev.phonemod.phone.media.VoiceNotes.toggle(vid, file));
                cy += bh + 2;
            }
            String sharedPost = dev.phonemod.phone.net.GramClient.sharedId(l.m.text);
            if (sharedPost != null) {
                int sx = mine ? G.W - 8 - 108 : 8;
                GramApp.drawSharedCard(g, sharedPost, sx, cy, 108);
                hit(sx, Math.max(cy, top), 108, 146, () -> { if (GramApp.INSTANCE != null) GramApp.INSTANCE.openShared(sharedPost); });
            }
            if (!l.lines.isEmpty()) {
                int bh = l.lines.size() * 9 + 6;
                int bx = mine ? G.W - 8 - l.bw : 8;
                int bg = mine ? (l.m.state == 2 ? 0xFF8AB8F0 : Theme.BLUE) : Theme.bubbleOther();
                int fg = mine ? 0xFFFFFFFF : Theme.bubbleOtherText();
                g.round(bx, cy, l.bw, bh, Math.min(8, bh / 2), bg);
                int ly = cy + 4;
                for (String s : l.lines) { g.text(s, bx + 6, ly, fg, 0.75f); ly += 9; }
            }
            if (l.m == lastMine) {
                String st = switch (lastMine.state) {
                    case 0 -> "Sending...";
                    case 2 -> lastMine.error != null ? lastMine.error : "Not delivered";
                    default -> t.readUpTo >= lastMine.ts ? "Read " + clock(t.readAt) : "Delivered";
                };
                int sy = by + l.h + 2;
                g.right(g.ellipsize(st, 150, 0.55f), G.W - 9, sy, lastMine.state == 2 ? Theme.RED : Theme.sub(), 0.55f);
                if (lastMine.state == 2) {
                    PhoneData.Message lm = lastMine;
                    hit(40, sy - 2, G.W - 40, 10, () -> Net.resend(thread, lm));
                }
            }
            if (l.m.reactions != null && !l.m.reactions.isEmpty()) {
                // tapback badges on the bubble's top corner
                int bwid = Math.max(l.bw, l.imgW);
                java.util.LinkedHashSet<String> ems = new java.util.LinkedHashSet<>(l.m.reactions.values());
                int bwidth = 8 + ems.size() * 10;
                // over the bubble's inner top corner (the side facing the middle of the screen)
                int left = mine ? G.W - 8 - bwid : 8, right = left + bwid;
                int rx = mine ? left + 14 - bwidth : right - 14;
                rx = Math.max(2, Math.min(G.W - 2 - bwidth, rx));
                int ry = by + l.pre - 8;
                g.round(rx - 1, ry - 1, bwidth + 2, 14, 7, Theme.bg());
                g.round(rx, ry, bwidth, 12, 6, l.m.reactions.containsKey("me") ? Theme.BLUE : (Theme.dark() ? 0xFF3A3A3C : 0xFFE9E9EB));
                int ex = rx + 4;
                for (String em : ems) { g.text(em, ex, ry + 2, 0xFFFFFFFF, 0.6f); ex += 10; }
            }
            pz.popMatrix();
        }
        seenAll = true;
        if (typing) {
            int by = base + typingY;
            g.round(8, by, 34, 17, 8, Theme.bubbleOther());
            g.circle(8, by + 16, 3, Theme.bubbleOther());
            g.circle(5, by + 19, 1, Theme.bubbleOther());
            long now = System.currentTimeMillis();
            for (int i = 0; i < 3; i++) {
                float ph = (float) Math.sin((now / 1000.0 * 2 * Math.PI * 1.2) - i * 0.9);
                int a = (int) (110 + 90 * Math.max(0, ph));
                int c = Theme.dark() ? (a << 24) | 0xFFFFFF : (a << 24) | 0x3C3C43;
                g.circle(17 + i * 8, by + 8 - (ph > 0 ? Math.round(ph * 1.5f) : 0), 2, c);
            }
        }
        g.unclip();

        // header
        g.fill(0, 0, G.W, top, Theme.dark() ? 0xF2101010 : 0xF7F7F7F7);
        g.hline(0, top, G.W, Theme.line());
        backButton(g, "", App.STATUS + 8, () -> back());
        avatar(g, t, G.W / 2 - 10, App.STATUS + 1, 20);
        if (person != null && person.online) {
            g.circle(G.W / 2 + 7, App.STATUS + 18, 3, Theme.dark() ? 0xFF101010 : 0xFFF7F7F7);
            g.circle(G.W / 2 + 7, App.STATUS + 18, 2, Theme.GREEN);
        }
        String name = t.name == null ? "?" : t.name;
        g.center(g.ellipsize(name, 100, 0.6f) + " >", G.W / 2f, App.STATUS + 23, Theme.text(), 0.6f);
        boolean tagged = !t.group() && !dev.phonemod.phone.net.Roles.of(t.uuid).isEmpty();
        if (tagged) dev.phonemod.phone.net.Roles.drawCentered(g, t.uuid, G.W / 2f, App.STATUS + 31, 0.5f);
        else if (person != null && person.status != null && person.online)
            g.center(g.ellipsize(person.status, 120, 0.45f), G.W / 2f, App.STATUS + 31, Theme.sub(), 0.45f);
        if (t.group()) {
            g.center((t.members.size() + 1) + " people", G.W / 2f, App.STATUS + 31, Theme.sub(), 0.45f);
            // the group's picture and name open its info (members, Add People)
            hit(G.W / 2 - 50, App.STATUS, 100, 36, () -> { view = View.GROUP; adding = false; scroll = scrollTarget = 0; });
        }
        if (!t.group()) {
        // call + facetime buttons
        g.image(dev.phonemod.phone.Ids.of("textures/ui/facetime_blue.png"), G.W - 42, App.STATUS + 6, 14, 14, 64, 64);
        g.image(dev.phonemod.phone.Ids.of("textures/ui/phone_blue.png"), G.W - 22, App.STATUS + 6, 14, 14, 64, 64);
        String tid = thread;
        hit(G.W - 44, App.STATUS + 2, 18, 22, () -> dev.phonemod.phone.call.CallManager.get().call(tid, name, true));
        hit(G.W - 24, App.STATUS + 2, 18, 22, () -> dev.phonemod.phone.call.CallManager.get().call(tid, name, false));
        hit(G.W / 2 - 40, App.STATUS, 80, 36, () -> {
            Phone.get().open("contacts");
            ContactsApp.INSTANCE.showPerson(tid);
        });
        }

        // held down on a bubble: its tapback menu opens
        if (holdAt > 0 && menuMsg == null && dev.phonemod.phone.ui.PhoneScreen.mouseDown && System.currentTimeMillis() - holdAt > 420) {
            holdAt = 0;
            for (Object[] br : bubbleRects) {
                float[] r = (float[]) br[1];
                if (G.in(holdX, holdY, (int) r[0], (int) r[1], (int) r[2], (int) r[3]) && holdY > top && holdY < bottom) {
                    menuMsg = (PhoneData.Message) br[0];
                    menuRect = r;
                    menuAt = System.currentTimeMillis();
                    swallowRelease = true;
                    dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.TAP, 0.8f, 0.5f);
                    break;
                }
            }
        }

        // replying: what you're answering, above the input
        if (replyTo != null) {
            g.fill(0, bottom - 16, G.W, 16, Theme.dark() ? 0xF2161618 : 0xF7F2F2F7);
            g.fill(8, bottom - 13, 2, 10, Theme.BLUE);
            String who = replyTo.mine ? "yourself" : replyTo.fromName != null ? replyTo.fromName : t.name;
            g.text(g.ellipsize("Replying to " + who + ": " + previewOf(replyTo), G.W - 40, 0.55f), 14, bottom - 11, Theme.sub(), 0.55f);
            g.center("\u00d7", G.W - 12, bottom - 13, Theme.sub(), 0.9f);
            hit(G.W - 22, bottom - 16, 22, 16, () -> replyTo = null);
        }

        // input row (like Messages): emoji button, the field with photo and mic buttons inside it
        g.fill(0, bottom, G.W, G.H - bottom, Theme.bg());
        boolean rec = dev.phonemod.phone.media.VoiceNotes.recording();
        if (rec) {
            drawRecording(g, bottom);
        } else {
            g.image(Ids.of("textures/ui/msg_emoji.png"), 7, bottom + 6, 15, 15, 64, 64, emojiOpen ? Theme.BLUE : Theme.sub());
            hit(4, bottom + 3, 22, 22, () -> { emojiOpen = !emojiOpen; emojiScroll = 0; if (emojiOpen) input.focused = true; });
            input.placeholder = "Text Message";
            input.rightPad = 26;
            input.render(g, 27, bottom + 4, G.W - 33, 19, 0.75f);
            int fx = G.W - 6;
            g.image(Ids.of("textures/ui/msg_image.png"), fx - 31, bottom + 8, 11, 11, 64, 64, Theme.sub());
            hit(fx - 34, bottom + 4, 16, 19, () -> { view = View.PICKER; pickerScroll = 0; input.focused = false; emojiOpen = false; });
            boolean canSend = !input.text.isBlank();
            if (canSend) {
                g.circle(fx - 9, bottom + 13, 7, Theme.BLUE);
                g.center("\u2191", fx - 9, bottom + 9f, 0xFFFFFFFF, 0.9f);
                hit(fx - 17, bottom + 4, 17, 19, () -> input.onSubmit.accept(input.text.trim()));
            } else {
                g.image(Ids.of("textures/ui/msg_mic.png"), fx - 15, bottom + 7, 12, 12, 64, 64, Theme.sub());
                hit(fx - 17, bottom + 4, 17, 19, () -> {
                    dev.phonemod.phone.media.VoiceNotes.start();
                    emojiOpen = false;
                    input.focused = false;
                    Net.typing(thread, true);
                });
            }
            String err = dev.phonemod.phone.media.VoiceNotes.error();
            if (err != null) g.center(err, G.W / 2f, bottom - 8, Theme.RED, 0.55f);
        }

        if (emojiAnim > 0.01f) drawEmoji(g, bottom + 26);
        if (menuMsg != null) drawMenu(g, t);
    }

    /** recording a voice message: cancel, the live waveform, the time and the stop (send) button */
    private void drawRecording(G g, int bottom) {
        int cy = bottom + 13;
        g.circle(15, cy, 9, Theme.field());
        g.center("\u00d7", 15, cy - 4.5f, Theme.sub(), 0.95f);
        hit(5, bottom + 3, 20, 20, () -> { dev.phonemod.phone.media.VoiceNotes.cancel(); Net.typing(thread, false); });
        int px = 28, pw = G.W - 34;
        // the pill grows out of the mic button, then the waveform and timer appear
        long ms0 = dev.phonemod.phone.media.VoiceNotes.recordedMs();
        float grow = Math.min(1f, ms0 / 280f);
        grow = 1 - (1 - grow) * (1 - grow) * (1 - grow);
        if (grow < 1f) {
            int w = Math.round(19 + (pw - 19) * grow);
            g.round(px + pw - w, bottom + 4, w, 19, 9, 0xFFFFD9D9);
            g.circle(px + pw - 10, cy, 7, 0xFFFF3B30);
            g.round(px + pw - 13, cy - 3, 6, 6, 1, 0xFFFFFFFF);
            return;
        }
        g.round(px, bottom + 4, pw, 19, 9, 0xFFFFD9D9);
        // waveform: the newest sound on the right, scrolling left
        java.util.List<Float> lv;
        synchronized (dev.phonemod.phone.media.VoiceNotes.LEVELS) { lv = new java.util.ArrayList<>(dev.phonemod.phone.media.VoiceNotes.LEVELS); }
        int right = px + pw - 46, bars = (right - px - 8) / 3;
        for (int i = 0; i < bars; i++) {
            int idx = lv.size() - bars + i;
            float v = idx >= 0 ? lv.get(idx) : 0f;
            int h = idx >= 0 ? Math.max(1, Math.round(Math.min(1f, v * 1.6f) * 12)) : 1;
            g.round(px + 8 + i * 3, cy - h / 2, 2, h, 1, idx >= 0 ? 0xFFFF3B30 : 0x66FF3B30);
        }
        long ms = dev.phonemod.phone.media.VoiceNotes.recordedMs();
        int secs = (int) (ms / 1000);
        g.right(secs / 60 + ":" + String.format("%02d", secs % 60), px + pw - 22, cy - 3, 0xFFFF3B30, 0.65f);
        g.circle(px + pw - 10, cy, 7, 0xFFFF3B30);
        g.round(px + pw - 13, cy - 3, 6, 6, 1, 0xFFFFFFFF);
        hit(px + pw - 20, bottom + 3, 20, 20, () -> {
            byte[] data = dev.phonemod.phone.media.VoiceNotes.stop();
            if (data != null) { Net.sendVoice(thread, data); scrollToEndNext = true; }
            Net.typing(thread, false);
        });
    }

    // ---------- emoji keyboard ----------

    private void drawEmoji(G g, int top) {
        int h = G.H - top;
        g.fill(0, top, G.W, h, Theme.dark() ? 0xFF1C1C1E : 0xFFF2F2F6);
        g.hline(0, top, G.W, Theme.line());
        emojiSearch.render(g, 8, top + 5, G.W - 16, 15, 0.7f);

        int gridX = 24, gridTop = top + 25, gridBottom = G.H - 12;
        int cols = 8;
        float cell = (G.W - gridX - 6) / (float) cols;

        // category rail
        int[] railIcons = {0x1F552, 0x1F600, 0x1F44B, 0x2764, 0x1F43B, 0x1F354, 0x26BD};
        for (int i = 0; i < Emoji.CATEGORIES.size(); i++) {
            int ry = gridTop + 2 + i * 17;
            Emoji.Entry e = Emoji.get(railIcons[i]);
            String cat = Emoji.CATEGORIES.get(i);
            if (e != null) Emoji.draw(g, e, 6, ry, 12);
            else g.center("\u25F7", 12, ry + 2, Theme.sub(), 1f);
            hit(2, ry - 2, 20, 16, () -> { emojiJump = cat; emojiSearch.text = ""; });
        }

        // grid content: sections, or search results
        java.util.List<Object> items = new java.util.ArrayList<>(); // String = section title, Entry = emoji
        String q = emojiSearch.text.trim();
        if (!q.isEmpty()) {
            items.add("RESULTS");
            items.addAll(Emoji.search(q));
        } else {
            java.util.List<Emoji.Entry> recent = new java.util.ArrayList<>();
            for (int cp : dev.phonemod.phone.data.Settings.get().recentEmoji) { Emoji.Entry e = Emoji.get(cp); if (e != null) recent.add(e); }
            if (recent.isEmpty()) for (int cp : new int[]{0x1F62D, 0x1F602, 0x1F60D, 0x2764, 0x1F480, 0x1F525, 0x1F64F, 0x1F44D, 0x2728, 0x1F440, 0x1F4AF, 0x1F389, 0x1F923, 0x1F97A, 0x1F60E, 0x1F914}) {
                Emoji.Entry e = Emoji.get(cp); if (e != null) recent.add(e);
            }
            items.add("recent");
            items.addAll(recent);
            for (String c : Emoji.CATEGORIES) {
                if (c.equals("recent")) continue;
                items.add(c);
                items.addAll(Emoji.category(c));
            }
        }

        // lay out to find section offsets (for jumping) and total height
        float y = 0;
        int col = 0;
        java.util.Map<String, Float> sectionY = new java.util.HashMap<>();
        java.util.List<float[]> pos = new java.util.ArrayList<>();
        for (Object o : items) {
            if (o instanceof String sec) {
                if (col != 0) { y += cell; col = 0; }
                sectionY.put(sec, y);
                pos.add(new float[]{0, y});
                y += 12;
            } else {
                pos.add(new float[]{col * cell, y});
                if (++col == cols) { col = 0; y += cell; }
            }
        }
        float total = y + (col != 0 ? cell : 0);
        float maxScroll = Math.max(0, total - (gridBottom - gridTop));
        if (emojiJump != null) { Float sy = sectionY.get(emojiJump); if (sy != null) emojiScroll = sy; emojiJump = null; }
        emojiScroll = Math.max(0, Math.min(maxScroll, emojiScroll));

        g.clip(gridX, gridTop, G.W - gridX, gridBottom - gridTop);
        for (int i = 0; i < items.size(); i++) {
            float[] p = pos.get(i);
            float ey = gridTop + p[1] - emojiScroll;
            if (ey > gridBottom || ey + cell < gridTop) continue;
            Object o = items.get(i);
            if (o instanceof String sec) {
                g.text(Emoji.TITLES.getOrDefault(sec, sec), gridX + 2, ey + 2, Theme.sub(), 0.55f);
            } else {
                Emoji.Entry e = (Emoji.Entry) o;
                float ex = gridX + p[0];
                Emoji.draw(g, e, ex + 2, ey + 2, cell - 4);
                if (ey >= gridTop - 2) hit((int) ex, (int) ey, (int) cell, (int) cell, () -> useEmoji(e));
            }
        }
        g.unclip();
    }

    private void useEmoji(Emoji.Entry e) {
        input.focused = true;
        input.insert(e.text());
        java.util.List<Integer> r = dev.phonemod.phone.data.Settings.get().recentEmoji;
        r.remove((Integer) e.codepoint());
        r.add(0, e.codepoint());
        while (r.size() > 24) r.remove(r.size() - 1);
        dev.phonemod.phone.data.Settings.get().save();
    }

    private static String dayStamp(long ts) {
        java.time.LocalDate d = java.time.Instant.ofEpochMilli(ts).atZone(java.time.ZoneId.systemDefault()).toLocalDate();
        String day = d.equals(java.time.LocalDate.now()) ? "Today" : ago(ts);
        return day + " " + clock(ts);
    }

    // ---------- photo picker ----------

    private void drawPicker(G g) {
        int top = G.H / 2 - 20;
        g.fill(0, 0, G.W, top, 0x66000000);
        hits.clear();
        hit(0, 0, G.W, top, () -> view = View.THREAD);
        g.round(0, top, G.W, G.H - top + 20, 14, Theme.bg2());
        g.text("Send a photo or video", 12, top + 10, Theme.text(), 0.85f);
        g.text("Take them with the Camera app", 12, top + 21, Theme.sub(), 0.55f);
        List<Path> photos = Photos.list();
        int cell = (G.W - 8) / 4;
        int gy = top + 34;
        int maxScroll = Math.max(0, ((photos.size() + 3) / 4) * cell - (G.H - gy - 10));
        pickerScroll = Math.max(0, Math.min(maxScroll, pickerScroll));
        g.clip(0, gy, G.W, G.H - gy - 10);
        if (photos.isEmpty()) g.center("No photos yet", G.W / 2f, gy + 30, Theme.sub(), 0.75f);
        for (int i = 0; i < photos.size(); i++) {
            int x = 4 + (i % 4) * cell, y = gy + (i / 4) * cell - (int) pickerScroll;
            if (y + cell < gy || y > G.H) continue;
            DynImage img = Images.file(photos.get(i), 256);
            if (img != null) g.cover(img.id, x + 1, y + 1, cell - 2, cell - 2, img.width(), img.height());
            else g.fill(x + 1, y + 1, cell - 2, cell - 2, Theme.line());
            Path p = photos.get(i);
            boolean vid = dev.phonemod.phone.media.Video.isVideo(p);
            if (vid) {
                long vms = dev.phonemod.phone.media.Video.durationMs(p);
                g.fill(x + 1, y + cell - 11, cell - 2, 10, 0x55000000);
                g.right(vms / 60000 + ":" + String.format("%02d", (vms / 1000) % 60), x + cell - 3, y + cell - 9, 0xFFFFFFFF, 0.45f);
            }
            hit(x, Math.max(y, gy), cell, cell, () -> {
                if (vid) Net.sendVideo(thread, p); else Net.sendPhoto(thread, p);
                dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.SEND);
                view = View.THREAD;
                scrollToEndNext = true;
            });
        }
        g.unclip();
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (Math.abs(x - holdX) + Math.abs(y - holdY) > 4) holdAt = 0;
        if (emojiOpen && y > G.H - EMOJI_H) {
            emojiScroll -= (float) dy;
            super.mouseDragged(x, y, 0, 0); // still counts as movement so it isn't a tap
            return true;
        }
        return super.mouseDragged(x, y, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (view == View.PICKER) { pickerScroll -= (float) amount * 20; return true; }
        if (emojiOpen && y > G.H - EMOJI_H) { emojiScroll -= (float) amount * 22; return true; }
        return super.mouseScrolled(x, y, amount);
    }

    /** a video message being watched (its media id), and its player */
    private String viewingVideo;
    private dev.phonemod.phone.media.Video.Player videoPlayer;

    private void drawVideo(G g) {
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        Path file = dev.phonemod.phone.net.MediaClient.get(viewingVideo);
        if (file == null) {
            if (dev.phonemod.phone.net.MediaClient.gone(viewingVideo)) g.center("This video is no longer available", G.W / 2f, G.H / 2f, 0xFFAAAAAA, 0.6f);
            else {
                // downloading: a ring filling up
                float f = dev.phonemod.phone.net.MediaClient.progress(viewingVideo);
                g.center("Loading video... " + Math.round(f * 100) + "%", G.W / 2f, G.H / 2f, 0xFFFFFFFF, 0.65f);
                g.round(G.W / 2 - 40, G.H / 2 + 12, 80, 3, 2, 0x44FFFFFF);
                g.round(G.W / 2 - 40, G.H / 2 + 12, Math.max(3, Math.round(80 * f)), 3, 2, 0xFFFFFFFF);
            }
        } else {
            if (videoPlayer == null || !videoPlayer.path.equals(file)) {
                if (videoPlayer != null) videoPlayer.close();
                videoPlayer = new dev.phonemod.phone.media.Video.Player(file);
            }
            videoPlayer.update();
            videoPlayer.draw(g, 0, App.STATUS + 20, G.W, G.H - App.STATUS - 70, false);
            if (videoPlayer.ready) {
                float f = videoPlayer.durationMs() == 0 ? 0 : videoPlayer.position() / (float) videoPlayer.durationMs();
                g.round(14, G.H - 40, G.W - 28, 3, 2, 0x55FFFFFF);
                g.round(14, G.H - 40, Math.max(3, Math.round((G.W - 28) * f)), 3, 2, 0xFFFFFFFF);
                if (!videoPlayer.playing()) {
                    g.circle(G.W / 2, G.H / 2, 18, 0x88000000);
                    MusicApp.playIcon(g, G.W / 2 + 2, G.H / 2, 9, 0xFFFFFFFF, true);
                }
            }
        }
        g.text("< Done", 10, App.STATUS + 4, 0xFFFFFFFF, 0.8f);
        hit(0, 0, G.W, G.H, () -> { if (videoPlayer != null) videoPlayer.toggle(); });
        hit(0, App.STATUS, 70, 18, this::closeVideo);
        if (file != null) button(g, "Save to Photos", G.W / 2 - 45, G.H - 36, 90, 16, 0x44FFFFFF, 0xFFFFFFFF, () -> {
            try {
                String base = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
                java.nio.file.Files.copy(file, Photos.dir().resolve(base + ".pvid"));
                Photos.refresh();
                Phone.get().notify("Photos", "Video saved", null, "photos", null);
            } catch (Exception ignored) {}
        });
    }

    private void closeVideo() {
        if (videoPlayer != null) { videoPlayer.close(); videoPlayer = null; }
        viewingVideo = null;
        view = View.THREAD;
    }

    private void drawImage(G g) {
        if (viewingVideo != null) { drawVideo(g); return; }
        g.fill(0, 0, G.W, G.H, 0xFF000000);
        DynImage img = viewing == null ? null : Images.file(viewing, 1080);
        if (img != null) {
            float s = Math.min((float) G.W / img.width(), (float) (G.H - 60) / img.height());
            int w = Math.round(img.width() * s), h = Math.round(img.height() * s);
            g.image(img.id, (G.W - w) / 2f, (G.H - h) / 2f, w, h, img.width(), img.height());
        }
        g.text("< Done", 10, App.STATUS + 4, 0xFFFFFFFF, 0.8f);
        hit(0, 0, G.W, G.H, () -> view = View.THREAD);
        button(g, "Save to Photos", G.W / 2 - 45, G.H - 36, 90, 16, 0x44FFFFFF, 0xFFFFFFFF, () -> {
            Path src = viewing;
            Images.WORKER.submit(() -> {
                try {
                    Photos.save(Images.pixels(Images.decode(java.nio.file.Files.readAllBytes(src))));
                    net.minecraft.client.Minecraft.getInstance().execute(() ->
                        Phone.get().notify("Photos", "Saved to your library", null, "photos", null));
                } catch (Exception ignored) {}
            });
        });
    }

    @Override
    public boolean lightStatusBar() { return view == View.IMAGE || Theme.dark(); }
}
