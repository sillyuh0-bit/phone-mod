package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.call.CallManager;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.Theme;

import java.util.List;
import java.util.UUID;

/** Phone (voice calls) and FaceTime (video calls) share this; they differ in which kind of call they start. */
public final class PhoneApp extends BaseApp {
    public static long lastSeenCalls;
    private final boolean facetime;
    private int tab; // 0 recents, 1 contacts

    public PhoneApp(boolean facetime) {
        super(facetime ? "facetime" : "phone", facetime ? "FaceTime" : "Phone");
        this.facetime = facetime;
    }

    @Override
    public void onOpen() {
        if (!facetime) lastSeenCalls = System.currentTimeMillis();
    }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        background(g);
        PhoneData d = PhoneData.get();
        viewTop = App.STATUS + 50;
        viewBottom = G.H - 40;
        int y = viewTop - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        if (tab == 0) {
            List<PhoneData.CallEntry> calls = d.calls.stream().filter(c -> !facetime || c.video).toList();
            if (calls.isEmpty()) g.center("No recent calls", G.W / 2f, viewTop + 40, Theme.sub(), 0.8f);
            for (PhoneData.CallEntry c : calls) {
                if (visible(y, 30)) {
                    g.face(UUID.fromString(c.uuid), c.name, 12, y + 5, 20);
                    g.text(g.ellipsize(c.name, 90, 0.8f), 40, y + 6, c.missed ? Theme.RED : Theme.text(), 0.8f);
                    String kind = (c.video ? "FaceTime " : "") + (c.missed ? "Missed" : c.incoming ? "Incoming" : "Outgoing");
                    if (c.seconds > 0) kind += "  " + c.seconds / 60 + ":" + String.format("%02d", c.seconds % 60);
                    g.text(kind, 40, y + 17, Theme.sub(), 0.5f);
                    g.right(ago(c.ts), G.W - 22, y + 11, Theme.sub(), 0.55f);
                    g.image(Ids.of("textures/ui/" + (c.video ? "facetime_blue" : "phone_blue") + ".png"), G.W - 18, y + 9, 10, 10, 64, 64);
                    String uuid = c.uuid, name = d.nameOf(c.uuid).equals("Unknown") ? c.name : d.nameOf(c.uuid);
                    hit(0, Math.max(y, viewTop), G.W, 30, () -> CallManager.get().call(uuid, name, facetime || c.video));
                    g.hline(40, y + 30, G.W - 40, Theme.line());
                }
                y += 31;
            }
            contentHeight = calls.size() * 31;
        } else {
            List<PhoneData.Person> people = d.sortedContacts();
            if (people.isEmpty()) g.center("Add people in Contacts", G.W / 2f, viewTop + 40, Theme.sub(), 0.75f);
            for (PhoneData.Person p : people) {
                if (visible(y, 30)) {
                    g.face(p.id(), p.name, 12, y + 5, 20);
                    dot(g, 31, y + 24, p.online);
                    g.text(g.ellipsize(p.name, 100, 0.8f), 40, y + 7, Theme.text(), 0.8f);
                    dev.phonemod.phone.net.Roles.draw(g, p.uuid, 40.5f + g.width(g.ellipsize(p.name, 100, 0.8f), 0.8f, false), y + 7, 0.8f, G.W - 48);
                    g.text(p.online ? "Online" : "Offline", 40, y + 18, Theme.sub(), 0.5f);
                    g.image(Ids.of("textures/ui/phone_blue.png"), G.W - 42, y + 9, 12, 12, 64, 64);
                    g.image(Ids.of("textures/ui/facetime_blue.png"), G.W - 22, y + 9, 12, 12, 64, 64);
                    String uuid = p.uuid, name = p.name;
                    hit(0, Math.max(y, viewTop), G.W - 50, 30, () -> CallManager.get().call(uuid, name, facetime));
                    hit(G.W - 48, Math.max(y, viewTop), 22, 30, () -> CallManager.get().call(uuid, name, false));
                    hit(G.W - 26, Math.max(y, viewTop), 26, 30, () -> CallManager.get().call(uuid, name, true));
                    g.hline(40, y + 30, G.W - 40, Theme.line());
                }
                y += 31;
            }
            contentHeight = people.size() * 31;
        }
        g.unclip();

        g.fill(0, 0, G.W, viewTop, Theme.bg());
        g.text(facetime ? "FaceTime" : (tab == 0 ? "Recents" : "Contacts"), 12, App.STATUS + 8, Theme.text(), 1.6f);
        if (facetime) {
            g.round(12, App.STATUS + 30, G.W - 24, 16, 6, Theme.GREEN);
            g.center("New FaceTime", G.W / 2f, App.STATUS + 34.5f, 0xFFFFFFFF, 0.7f);
            hit(12, App.STATUS + 30, G.W - 24, 16, () -> { tab = 1; scroll = scrollTarget = 0; });
        }

        // tab bar
        g.fill(0, G.H - 40, G.W, 40, Theme.dark() ? 0xFF121212 : 0xFFF7F7F7);
        g.hline(0, G.H - 40, G.W, Theme.line());
        tabButton(g, 0, "Recents", G.W / 4);
        tabButton(g, 1, "Contacts", G.W * 3 / 4);
    }

    private void tabButton(G g, int i, String label, int cx) {
        int c = tab == i ? Theme.BLUE : Theme.sub();
        g.circle(cx, G.H - 30, 5, c);
        g.center(label, cx, G.H - 22, c, 0.55f);
        hit(cx - 30, G.H - 40, 60, 26, () -> { tab = i; scroll = scrollTarget = 0; });
    }
}
