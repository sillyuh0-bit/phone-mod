package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.call.CallManager;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.net.Net;
import dev.phonemod.phone.net.RelayClient;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.TextField;
import dev.phonemod.phone.ui.Theme;

import java.util.List;
import java.util.UUID;

public final class ContactsApp extends BaseApp {
    public static ContactsApp INSTANCE;

    private enum View { LIST, ADD, PERSON, ME, TONE }

    private View view = View.LIST;
    private String person;
    private boolean confirmRemove;
    private final TextField addField = new TextField("Minecraft username");

    public ContactsApp() {
        super("contacts", "Contacts");
        INSTANCE = this;
        addField.maxLength = 16;
        addField.onSubmit = name -> { Net.addContact(name); addField.text = ""; };
    }

    public void testTone(String uuid) { person = uuid; view = View.TONE; }

    public void showPerson(String uuid) {
        person = uuid;
        view = View.PERSON;
        confirmRemove = false;
    }

    @Override public boolean typing() { return addField.focused; }

    @Override
    protected int pageDepth() { return view == View.LIST ? 0 : view == View.TONE ? 2 : 1; }

    @Override
    protected Object pageKey() { return view; }

    @Override
    public boolean back() {
        addField.focused = false;
        if (view == View.TONE) { dev.phonemod.phone.Sounds.stop(tonePreview); tonePreview = null; view = View.PERSON; return true; }
        if (view != View.LIST) { view = View.LIST; return true; }
        return false;
    }

    @Override
    protected void press(double x, double y) {
        if (view == View.ADD) addField.click(x, y);
    }

    @Override public boolean keyPressed(int key, int mods) { return addField.key(key, mods); }
    @Override public boolean charTyped(char c) { return addField.chr(c); }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        background(g);
        switch (view) {
            case LIST -> drawList(g);
            case ADD -> drawAdd(g);
            case PERSON -> drawPerson(g);
            case ME -> drawMe(g);
            case TONE -> drawTone(g);
        }
    }

    private long savedAt;

    /** My Card: pick the picture other players see for you */
    private void drawMe(G g) {
        bar(g, "My Card", "Contacts", null);
        UUID me = net.minecraft.client.Minecraft.getInstance().getUser().getProfileId();
        String myName = net.minecraft.client.Minecraft.getInstance().getUser().getName();
        int y = App.STATUS + 34;
        g.face(me, myName, G.W / 2 - 32, y, 64);
        g.center(myName, G.W / 2f, y + 70, Theme.text(), 1.1f);
        g.center("This is the picture your contacts see.", G.W / 2f, y + 84, Theme.sub(), 0.5f);
        if (System.currentTimeMillis() - savedAt < 2500) g.center("Picture updated", G.W / 2f, y + 93, Theme.GREEN, 0.55f);
        int by = y + 104;
        button(g, "Use Minecraft skin", 14, by, G.W - 28, 17, Theme.field(), Theme.BLUE, () -> {
            dev.phonemod.phone.media.Avatars.setMine(null);
            savedAt = System.currentTimeMillis();
        });
        g.text("CHOOSE FROM PHOTOS", 14, by + 26, Theme.sub(), 0.55f);
        List<java.nio.file.Path> photos = dev.phonemod.phone.media.Photos.images();
        int top = by + 36;
        viewTop = top;
        viewBottom = G.H - 8;
        if (photos.isEmpty()) {
            g.center("No photos yet. Take one with the Camera.", G.W / 2f, top + 10, Theme.sub(), 0.55f);
            return;
        }
        int cell = (G.W - 28 - 6) / 3;
        g.clip(0, top, G.W, viewBottom - top);
        int yy = top - (int) scroll;
        for (int i = 0; i < photos.size(); i++) {
            int cx = 14 + (i % 3) * (cell + 3), cy = yy + (i / 3) * (cell + 3);
            if (cy + cell < top || cy > viewBottom) continue;
            java.nio.file.Path ph = photos.get(i);
            dev.phonemod.phone.media.DynImage img = dev.phonemod.phone.media.Images.file(ph, 320);
            if (img != null) g.cover(img.id, cx, cy, cell, cell, img.width(), img.height());
            else g.fill(cx, cy, cell, cell, Theme.field());
            hit(cx, Math.max(cy, top), cell, cell, () -> {
                dev.phonemod.phone.media.Avatars.setMine(ph);
                savedAt = System.currentTimeMillis();
                scroll = scrollTarget = 0;
            });
        }
        g.unclip();
        contentHeight = ((photos.size() + 2) / 3) * (cell + 3);
    }

    private void drawList(G g) {
        PhoneData d = PhoneData.get();
        viewTop = App.STATUS + 34;
        viewBottom = G.H - 10;
        int y = viewTop + 4 - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);

        // my card
        UUID me = net.minecraft.client.Minecraft.getInstance().getUser().getProfileId();
        String myName = net.minecraft.client.Minecraft.getInstance().getUser().getName();
        g.face(me, myName, 12, y + 2, 30);
        g.text(myName, 50, y + 6, Theme.text(), 0.9f);
        g.text("My Card", 50, y + 18, Theme.sub(), 0.6f);
        hit(0, Math.max(y, viewTop), G.W, 36, () -> { view = View.ME; scroll = scrollTarget = 0; });
        y += 40;
        g.hline(12, y - 4, G.W - 12, Theme.line());

        if (!d.requests.isEmpty()) {
            g.text("CONTACT REQUESTS", 12, y + 2, Theme.sub(), 0.55f);
            y += 12;
            for (PhoneData.Person p : List.copyOf(d.requests.values())) {
                g.face(p.id(), p.name, 12, y + 4, 22);
                g.text(g.ellipsize(p.name, 60, 0.75f), 40, y + 6, Theme.text(), 0.75f);
                dev.phonemod.phone.net.Roles.draw(g, p.uuid, 40.5f + g.width(g.ellipsize(p.name, 60, 0.75f), 0.75f, false), y + 6, 0.75f, G.W - 96);
                g.text("wants to add you", 40, y + 16, Theme.sub(), 0.5f);
                String id = p.uuid;
                button(g, "Accept", G.W - 92, y + 7, 42, 15, Theme.BLUE, 0xFFFFFFFF, () -> Net.accept(id));
                button(g, "Decline", G.W - 46, y + 7, 40, 15, Theme.field(), Theme.text(), () -> Net.decline(id));
                y += 30;
            }
            y += 4;
        }
        if (!d.outgoing.isEmpty()) {
            g.text("WAITING FOR THEM TO ACCEPT", 12, y + 2, Theme.sub(), 0.55f);
            y += 12;
            for (PhoneData.Person p : List.copyOf(d.outgoing.values())) {
                g.face(p.id(), p.name, 12, y + 4, 18);
                g.text(g.ellipsize(p.name, 90, 0.7f), 36, y + 9, Theme.sub(), 0.7f);
                String id = p.uuid;
                button(g, "Cancel", G.W - 46, y + 6, 40, 14, Theme.field(), Theme.RED, () -> Net.cancel(id));
                y += 26;
            }
            y += 4;
        }

        List<PhoneData.Person> people = d.sortedContacts();
        if (people.isEmpty()) {
            g.center("No contacts yet", G.W / 2f, y + 20, Theme.sub(), 0.8f);
            g.center("Tap + to add someone by their username.", G.W / 2f, y + 34, Theme.sub(), 0.55f);
            g.center("They need the phone mod too.", G.W / 2f, y + 42, Theme.sub(), 0.55f);
        }
        char letter = 0;
        for (PhoneData.Person p : people) {
            char first = p.online ? '*' : Character.toUpperCase(p.name.charAt(0));
            if (first != letter) {
                letter = first;
                g.fill(0, y, G.W, 11, Theme.bg2());
                g.text(first == '*' ? "ONLINE" : String.valueOf(first), 12, y + 2, Theme.sub(), 0.6f);
                y += 11;
            }
            g.face(p.id(), p.name, 12, y + 4, 20);
            dot(g, 31, y + 23, p.online);
            String shown = g.ellipsize(p.name, G.W - 50, 0.8f);
            g.text(shown, 40, y + 6, Theme.text(), 0.8f);
            dev.phonemod.phone.net.Roles.draw(g, p.uuid, 40.5f + g.width(shown, 0.8f, false), y + 6, 0.8f, G.W - 8);
            String sub = p.online ? (p.status == null ? "Online" : p.status) : "Offline";
            g.text(g.ellipsize(sub, G.W - 50, 0.5f), 40, y + 17, Theme.sub(), 0.5f);
            String id = p.uuid;
            hit(0, Math.max(y, viewTop), G.W, 28, () -> showPerson(id));
            g.hline(40, y + 28, G.W - 40, Theme.line());
            y += 29;
        }
        contentHeight = y + (int) scroll - viewTop + 10;
        g.unclip();

        g.fill(0, 0, G.W, viewTop, Theme.bg());
        g.text("Contacts", 12, App.STATUS + 8, Theme.text(), 1.6f);
        g.text("+", G.W - 20, App.STATUS + 6, Theme.BLUE, 1.8f);
        hit(G.W - 30, App.STATUS, 30, 30, () -> { view = View.ADD; addField.focused = true; Net.addResult = null; });
        if (!RelayClient.get().connected())
            g.center(RelayClient.get().stateText(), G.W / 2f, G.H - 20, Theme.RED, 0.6f);
    }

    private void drawAdd(G g) {
        bar(g, "Add Contact", "Contacts", null);
        int y = App.STATUS + 40;
        g.text("Their Minecraft username", 14, y, Theme.sub(), 0.6f);
        addField.render(g, 12, y + 10, G.W - 24, 18, 0.8f);
        button(g, "Send request", 12, y + 36, G.W - 24, 18, Theme.BLUE, 0xFFFFFFFF, () -> {
            if (!addField.text.isBlank()) { Net.addContact(addField.text.trim()); addField.text = ""; }
        });
        if (Net.addResult != null) {
            int ty = y + 62;
            for (String l : g.wrap(Net.addResult, G.W - 28, 0.65f)) {
                g.text(l, 14, ty, Net.addResultOk ? Theme.GREEN : Theme.RED, 0.65f);
                ty += 9;
            }
        }
        int ty = y + 100;
        for (String l : g.wrap("They'll get a notification and have to accept before you can text or call each other. "
            + "Works across servers: you just both need the phone mod and the same relay.", G.W - 28, 0.55f)) {
            g.text(l, 14, ty, Theme.sub(), 0.55f);
            ty += 8;
        }
    }

    private net.minecraft.client.resources.sounds.SoundInstance tonePreview;

    /** pick a ringtone just for this person */
    private void drawTone(G g) {
        PhoneData.Person p = PhoneData.get().contacts.get(person);
        if (p == null) { view = View.LIST; return; }
        viewTop = App.STATUS + 24;
        viewBottom = G.H - 6;
        java.util.List<String[]> opts = new java.util.ArrayList<>();
        opts.add(new String[]{null, "Default (" + dev.phonemod.phone.Sounds.ringtoneName(Settings.get().ringtone) + ")"});
        for (var f : dev.phonemod.phone.media.CustomTones.list()) {
            String id = dev.phonemod.phone.media.CustomTones.id(f);
            opts.add(new String[]{id, dev.phonemod.phone.media.CustomTones.name(id)});
        }
        for (String[] r : dev.phonemod.phone.Sounds.RINGTONES) opts.add(r);
        String cur = Settings.get().contactRingtones.get(p.uuid);
        int y = viewTop + 6 - (int) scroll;
        g.clip(0, viewTop, G.W, viewBottom - viewTop);
        g.round(10, y, G.W - 20, opts.size() * 20, 10, Theme.card());
        for (int i = 0; i < opts.size(); i++) {
            int ry = y + i * 20;
            String id = opts.get(i)[0];
            boolean on = java.util.Objects.equals(id, cur);
            if (on) g.text("\u2713", 18, ry + 6, Theme.BLUE, 0.75f);
            g.text(g.ellipsize(opts.get(i)[1], G.W - 50, 0.68f), 30, ry + 6, Theme.text(), 0.68f);
            if (i < opts.size() - 1) g.hline(30, ry + 19, G.W - 40, Theme.line());
            hit(10, Math.max(ry, viewTop), G.W - 20, 20, () -> {
                if (id == null) Settings.get().contactRingtones.remove(p.uuid);
                else Settings.get().contactRingtones.put(p.uuid, id);
                Settings.get().save();
                dev.phonemod.phone.Sounds.stop(tonePreview);
                String play = id == null ? Settings.get().ringtone : id;
                tonePreview = dev.phonemod.phone.media.CustomTones.isCustom(play) ? dev.phonemod.phone.Sounds.startCustom(play, 0.8f)
                    : dev.phonemod.phone.Sounds.start(dev.phonemod.phone.Sounds.ringtone(play), 1f, 0.8f);
            });
        }
        g.unclip();
        contentHeight = opts.size() * 20 + 16;
        g.fill(0, 0, G.W, viewTop, Theme.bg2());
        backButton(g, p.name, App.STATUS + 4, () -> { dev.phonemod.phone.Sounds.stop(tonePreview); tonePreview = null; view = View.PERSON; });
        g.center("Ringtone", G.W / 2f, App.STATUS + 6, Theme.text(), 0.75f);
    }

    private void drawPerson(G g) {
        PhoneData.Person p = PhoneData.get().contacts.get(person);
        if (p == null) { view = View.LIST; return; }
        g.fill(0, 0, G.W, 150, Theme.bg2());
        backButton(g, "Contacts", App.STATUS + 4, () -> view = View.LIST);
        g.face(p.id(), p.name, G.W / 2 - 30, App.STATUS + 22, 60);
        g.center(p.name, G.W / 2f, App.STATUS + 88, Theme.text(), 1.2f);
        g.center(p.online ? (p.status == null ? "Online" : p.status) : "Offline", G.W / 2f, App.STATUS + 103,
            p.online ? Theme.GREEN : Theme.sub(), 0.6f);
        dev.phonemod.phone.net.Roles.drawCentered(g, p.uuid, G.W / 2f, App.STATUS + 113, 0.75f);

        int by = 140;
        String[] labels = {"message", "call", "video"};
        String[] icons = {"message_blue", "phone_blue", "facetime_blue"};
        int bw = 48;
        for (int i = 0; i < 3; i++) {
            int bx = 12 + i * (bw + 6);
            g.round(bx, by, bw, 32, 7, Theme.card());
            g.image(Ids.of("textures/ui/" + icons[i] + ".png"), bx + bw / 2f - 6, by + 5, 12, 12, 64, 64);
            g.center(labels[i], bx + bw / 2f, by + 21, Theme.BLUE, 0.55f);
            final int k = i;
            hit(bx, by, bw, 32, () -> {
                switch (k) {
                    case 0 -> { Phone.get().open("messages"); MessagesApp.INSTANCE.openThread(p.uuid); }
                    case 1 -> CallManager.get().call(p.uuid, p.name, false);
                    default -> CallManager.get().call(p.uuid, p.name, true);
                }
            });
        }

        int y = by + 44;
        g.round(10, y, G.W - 20, 60, 8, Theme.card());
        g.text("Username", 18, y + 7, Theme.sub(), 0.55f);
        g.text(p.name, 18, y + 16, Theme.text(), 0.75f);
        g.hline(18, y + 29, G.W - 36, Theme.line());
        g.text("UUID", 18, y + 34, Theme.sub(), 0.55f);
        g.text(g.ellipsize(p.uuid, G.W - 40, 0.5f), 18, y + 44, Theme.text(), 0.5f);

        y += 66;
        // their own ringtone
        String tone = Settings.get().contactRingtones.get(p.uuid);
        g.round(10, y, G.W - 20, 20, 8, Theme.card());
        g.text("Ringtone", 18, y + 6, Theme.text(), 0.68f);
        g.right((tone == null ? "Default" : dev.phonemod.phone.Sounds.ringtoneName(tone)) + "  >", G.W - 18, y + 6, Theme.sub(), 0.6f);
        hit(10, y, G.W - 20, 20, () -> { view = View.TONE; scroll = scrollTarget = 0; });
        y += 28;
        if (!confirmRemove) {
            button(g, "Remove Contact", 10, y, G.W - 20, 20, Theme.card(), Theme.RED, () -> confirmRemove = true);
        } else {
            g.center("Remove " + p.name + "?", G.W / 2f, y, Theme.text(), 0.7f);
            button(g, "Remove", 10, y + 12, (G.W - 26) / 2, 18, Theme.RED, 0xFFFFFFFF, () -> {
                Net.remove(p.uuid);
                view = View.LIST;
            });
            button(g, "Keep", 16 + (G.W - 26) / 2, y + 12, (G.W - 26) / 2, 18, Theme.card(), Theme.text(), () -> confirmRemove = false);
        }
    }
}
