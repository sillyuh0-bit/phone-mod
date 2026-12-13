package dev.phonemod.phone.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.apps.MessagesApp;
import dev.phonemod.phone.call.CallManager;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.Photos;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Handles everything the relay sends us, and the outgoing contact/message actions. Game thread only. */
public final class Net {
    private Net() {}

    /** the relay's version (null: one from before relays said, i.e. older than 1.10.2) */
    public static String relayVersion;
    public static boolean welcomed;

    /** the relay is at least this version (e.g. "1.10.0") */
    public static boolean relayAtLeast(String v) {
        if (relayVersion == null) return false;
        String[] a = relayVersion.split("\\."), b = v.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? parse(a[i]) : 0, y = i < b.length ? parse(b[i]) : 0;
            if (x != y) return x > y;
        }
        return true;
    }

    private static int parse(String s) { try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; } }

    /** last result of "add contact", shown in the Contacts app */
    public static String addResult;
    public static boolean addResultOk;

    public static void handle(Frames.Frame f) {
        PhoneData d = PhoneData.get();
        switch (f.type()) {
            case "welcome" -> {
                relayVersion = f.str("relayVersion");
                welcomed = true;
                java.util.Set<String> before = new java.util.HashSet<>(d.contacts.keySet());
                d.contacts.clear();
                for (JsonElement e : f.json().getAsJsonArray("contacts")) put(d.contacts, e.getAsJsonObject());
                // contacts this phone remembers but the relay has forgotten (its data was lost or reset):
                // ask for them back; each pair comes back once both phones have asked
                before.removeAll(d.contacts.keySet());
                if (!before.isEmpty()) {
                    JsonObject r = RelayClient.msg("restore");
                    com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
                    for (String u : before) arr.add(u);
                    r.add("uuids", arr);
                    RelayClient.get().send(r, null);
                }
                d.requests.clear();
                for (JsonElement e : f.json().getAsJsonArray("requests")) put(d.requests, e.getAsJsonObject());
                d.outgoing.clear();
                for (JsonElement e : f.json().getAsJsonArray("outgoing")) put(d.outgoing, e.getAsJsonObject());
                d.save();
            }
            case "disconnected" -> {
                for (PhoneData.Person p : d.contacts.values()) p.online = false;
                CallManager.get().relayLost();
            }
            case "presence" -> {
                JsonObject o = f.json();
                PhoneData.Person p = d.contacts.get(o.get("uuid").getAsString());
                if (p != null) {
                    p.online = o.get("online").getAsBoolean();
                    p.status = o.has("status") ? o.get("status").getAsString() : null;
                    p.name = o.get("name").getAsString();
                }
                dev.phonemod.phone.media.Avatars.version(o.get("uuid").getAsString(), o.has("av") ? o.get("av").getAsLong() : 0);
            }
            case "request" -> {
                PhoneData.Person p = person(f.json().getAsJsonObject("from"));
                d.requests.put(p.uuid, p);
                d.save();
                Phone.get().notify(p.name, "Wants to add you as a contact", p.id(), "contacts",
                    () -> Phone.get().open("contacts"));
            }
            case "add_result" -> {
                addResultOk = f.bool("ok");
                if (addResultOk) {
                    PhoneData.Person p = person(f.json().getAsJsonObject("person"));
                    d.outgoing.put(p.uuid, p);
                    d.save();
                    addResult = "Request sent to " + p.name;
                } else {
                    addResult = f.str("text");
                }
            }
            case "contact_added" -> {
                PhoneData.Person p = person(f.json().getAsJsonObject("person"));
                boolean wasOutgoing = d.outgoing.remove(p.uuid) != null;
                d.requests.remove(p.uuid);
                d.contacts.put(p.uuid, p);
                d.save();
                if (wasOutgoing) Phone.get().notify(p.name, "Accepted your contact request", p.id(), "contacts",
                    () -> Phone.get().open("contacts"));
                addResult = null;
            }
            case "contact_removed" -> {
                d.contacts.remove(f.str("uuid"));
                d.save();
            }
            case "msg" -> incoming(f);
            case "sent" -> {
                String id = f.str("id");
                for (PhoneData.Thread t : d.threads.values()) for (PhoneData.Message m : t.messages) {
                    if (id.equals(m.id)) {
                        m.state = f.bool("ok") ? 1 : 2;
                        m.error = f.str("text");
                    }
                }
                d.save();
            }
            case "error" -> Phone.get().notify("Phone", f.str("text"), null, "settings", null);
            case "ring", "ringing", "answered", "call_fail", "hangup", "joined", "left", "adding" -> CallManager.get().handle(f);
            case "cstate" -> CallManager.get().handle(f);
            case "typing" -> {
                PhoneData.Thread t = d.threads.get(f.str("from"));
                if (t == null) t = d.thread(f.str("from"), null);
                t.typingUntil = f.bool("on") ? System.currentTimeMillis() + 8000 : 0;
            }
            case "read" -> {
                PhoneData.Thread t = d.threads.get(f.str("from"));
                if (t != null) {
                    long ts = f.json().get("ts").getAsLong();
                    if (ts > t.readUpTo) {
                        t.readUpTo = ts;
                        t.readAt = f.json().has("at") ? f.json().get("at").getAsLong() : System.currentTimeMillis();
                        d.save();
                    }
                }
            }
            case "avatar" -> dev.phonemod.phone.media.Avatars.received(f.str("uuid"), f.json().get("av").getAsLong(), f.data());
            case "avatar_ok" -> dev.phonemod.phone.media.Avatars.mineSaved(f.json().get("av").getAsLong());
            case "up_ok", "media" -> MediaClient.handle(f.json(), f.data(), f.type());
            case "roles" -> dev.phonemod.phone.net.Roles.handle(f);
            case "s_new", "s_opened", "s_shot", "s_inbox", "s_stories", "s_sent" -> SnapClient.handle(f.json(), f.type());
            case "g_feed", "g_stories", "g_profile", "g_post", "g_posted", "g_img", "g_search", "g_note", "g_activity" -> GramClient.handle(f.json(), f.data(), f.type());
            default -> {}
        }
    }

    private static void put(java.util.Map<String, PhoneData.Person> map, JsonObject o) {
        PhoneData.Person p = person(o);
        map.put(p.uuid, p);
    }

    private static PhoneData.Person person(JsonObject o) {
        PhoneData.Person p = new PhoneData.Person(o.get("uuid").getAsString(), o.get("name").getAsString());
        p.online = o.has("online") && o.get("online").getAsBoolean();
        p.status = o.has("status") ? o.get("status").getAsString() : null;
        p.av = o.has("av") ? o.get("av").getAsLong() : 0;
        dev.phonemod.phone.media.Avatars.version(p.uuid, p.av);
        return p;
    }

    private static void incoming(Frames.Frame f) {
        String from = f.str("from");
        String name = f.str("fromName");
        String group = f.str("group");
        String threadId = group != null ? "g:" + group : from;
        PhoneData d0 = PhoneData.get();
        if (group != null) {
            // a group chat: make sure we know it and who's in it
            PhoneData.Thread gt = d0.thread(threadId, null);
            String gname = f.str("gname");
            if (gname != null && !gname.isBlank()) gt.name = gname;
            java.util.List<String> mem = new java.util.ArrayList<>();
            String me = me();
            if (f.json().has("members")) for (JsonElement e : f.json().getAsJsonArray("members")) {
                String u = e.getAsString();
                if (!u.equals(me) && !mem.contains(u)) mem.add(u);
            }
            if (!mem.contains(from)) mem.add(from);
            gt.members = mem;
            if (gt.name == null || gt.name.equals("Unknown")) gt.name = "Group";
            memberNames.put(from, name);
        }
        if (f.str("react") != null) {
            // a tapback on one of the messages
            PhoneData.Thread t = d0.thread(threadId, group != null ? null : name);
            String target = f.str("react"), emoji = f.str("emoji");
            for (PhoneData.Message old : t.messages) {
                if (!old.id.equals(target)) continue;
                if (old.reactions == null) old.reactions = new java.util.HashMap<>();
                if (emoji == null || emoji.isEmpty()) old.reactions.remove(from); else old.reactions.put(from, emoji);
                d0.save();
                if (emoji != null && !emoji.isEmpty() && old.mine && !(MessagesApp.INSTANCE != null && MessagesApp.INSTANCE.isReading(threadId))) {
                    String what = old.voice != null ? "a voice message" : old.image != null && (old.text == null || old.text.isEmpty()) ? "a photo" : "\u201c" + old.text + "\u201d";
                    Phone.get().notify(group != null ? t.name : name, (group != null ? name + " " : "") + "reacted " + emoji + " to " + what,
                        UUID.fromString(from), "messages", () -> { Phone.get().open("messages"); MessagesApp.INSTANCE.openThread(threadId); });
                }
                break;
            }
            return;
        }
        PhoneData.Message m = new PhoneData.Message();
        m.replyTo = f.str("reply");
        if (group != null) { m.from = from; m.fromName = name; }
        m.id = f.str("id");
        m.mine = false;
        m.text = f.str("text");
        m.ts = f.json().get("ts").getAsLong();
        if (f.data().length > 0 && f.json().has("voice")) {
            String file = m.id.replaceAll("[^a-zA-Z0-9-]", "") + ".ulaw";
            m.voice = file;
            m.voiceMs = f.json().get("voice").getAsInt();
            byte[] bytes = f.data();
            Images.WORKER.submit(() -> {
                try { Files.write(Photos.mediaDir().resolve(file), bytes); } catch (Exception ignored) {}
            });
        } else if (f.data().length > 0) {
            if (f.str("video") != null) {
                m.video = f.str("video");
                m.videoMs = f.json().has("vms") ? f.json().get("vms").getAsLong() : 0;
            }
            String file = m.id.replaceAll("[^a-zA-Z0-9-]", "") + ".jpg";
            m.image = file;
            byte[] bytes = f.data();
            Images.WORKER.submit(() -> {
                try { Files.write(Photos.mediaDir().resolve(file), bytes); } catch (Exception ignored) {}
            });
        }
        PhoneData d = PhoneData.get();
        PhoneData.Thread t = d.thread(threadId, group != null ? null : name);
        for (PhoneData.Message old : t.messages) if (old.id.equals(m.id)) return; // duplicate
        t.typingUntil = 0;
        t.messages.add(m);
        boolean reading = MessagesApp.INSTANCE != null && MessagesApp.INSTANCE.isReading(threadId);
        if (!reading) t.unread++;
        d.save();
        if (!reading) {
            String body = m.voice != null ? "Voice message" : m.image != null && (m.text == null || m.text.isEmpty()) ? "Sent a photo" : m.text;
            Phone.get().notify(group != null ? t.name : name, group != null ? name + ": " + body : body, UUID.fromString(from), "messages", () -> {
                Phone.get().open("messages");
                MessagesApp.INSTANCE.openThread(threadId);
            });
        } else {
            dev.phonemod.phone.Sounds.notifySound(0.6f);
            if (group == null) Net.read(from, m.ts);
        }
    }

    // ---------- actions ----------

    public static void addContact(String name) {
        JsonObject o = RelayClient.msg("add");
        o.addProperty("name", name);
        if (!RelayClient.get().send(o, null)) {
            addResult = "Not connected to the relay";
            addResultOk = false;
        } else {
            addResult = "Looking up " + name + "...";
            addResultOk = true;
        }
    }

    public static void accept(String uuid) {
        JsonObject o = RelayClient.msg("accept");
        o.addProperty("uuid", uuid);
        RelayClient.get().send(o, null);
    }

    public static void decline(String uuid) {
        JsonObject o = RelayClient.msg("decline");
        o.addProperty("uuid", uuid);
        RelayClient.get().send(o, null);
        PhoneData.get().requests.remove(uuid);
        PhoneData.get().save();
    }

    public static void cancel(String uuid) {
        JsonObject o = RelayClient.msg("cancel");
        o.addProperty("uuid", uuid);
        RelayClient.get().send(o, null);
        PhoneData.get().outgoing.remove(uuid);
        PhoneData.get().save();
    }

    public static void remove(String uuid) {
        JsonObject o = RelayClient.msg("remove");
        o.addProperty("uuid", uuid);
        RelayClient.get().send(o, null);
        PhoneData.get().contacts.remove(uuid);
        PhoneData.get().save();
    }

    private static final java.util.Map<String, Long> typingSent = new java.util.HashMap<>();

    /** tells them you're typing (sent at most every few seconds) or that you stopped */
    public static void typing(String to, boolean on) {
        if (to == null || to.startsWith("g:")) return;
        long now = System.currentTimeMillis();
        Long last = typingSent.get(to);
        if (on && last != null && last > 0 && now - last < 4000) return;
        if (!on && (last == null || last == 0)) return;
        typingSent.put(to, on ? now : 0L);
        JsonObject o = RelayClient.msg("typing");
        o.addProperty("to", to);
        o.addProperty("on", on);
        RelayClient.get().send(o, null);
    }

    private static final java.util.Map<String, Long> readSent = new java.util.HashMap<>();

    /** tells them you've read their messages up to ts */
    public static void read(String to, long ts) {
        if (to == null || to.startsWith("g:")) return;
        Long last = readSent.get(to);
        if (last != null && last >= ts) return;
        readSent.put(to, ts);
        JsonObject o = RelayClient.msg("read");
        o.addProperty("to", to);
        o.addProperty("ts", ts);
        RelayClient.get().send(o, null);
    }

    public static void sendText(String to, String text) {
        typing(to, false);
        PhoneData.Message m = newMine(to);
        m.text = text;
        transmit(to, m, null);
    }

    /** sends a photo from the camera roll: shrinks it first, off the game thread */
    public static void sendPhoto(String to, Path photo) {
        Images.WORKER.submit(() -> {
            try {
                byte[] jpg = Images.jpeg(Images.fit(Images.decode(Files.readAllBytes(photo)), 720), 0.82f);
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    PhoneData.Message m = newMine(to);
                    String file = m.id + ".jpg";
                    m.image = file;
                    Images.WORKER.submit(() -> {
                        try { Files.write(Photos.mediaDir().resolve(file), jpg); } catch (Exception ignored) {}
                    });
                    transmit(to, m, jpg);
                });
            } catch (Exception e) {
                System.err.println("[phone] could not send photo: " + e);
            }
        });
    }

    /** send a video from the camera roll: uploaded in pieces first, then the message (with its first frame) */
    public static void sendVideo(String to, Path video) {
        Images.WORKER.submit(() -> {
            try {
                byte[] jpg = Images.jpeg(Images.fit(Images.decode(dev.phonemod.phone.media.Video.poster(video)), 480), 0.82f);
                long ms = dev.phonemod.phone.media.Video.readDuration(video);
                net.minecraft.client.Minecraft.getInstance().execute(() -> {
                    PhoneData.Message m = newMine(to);
                    String file = m.id + ".jpg";
                    m.image = file;
                    m.videoMs = ms;
                    m.state = 0;
                    Images.WORKER.submit(() -> {
                        try { Files.write(Photos.mediaDir().resolve(file), jpg); } catch (Exception ignored) {}
                    });
                    PhoneData.get().save();
                    MediaClient.upload(video, (id, err) -> {
                        if (id == null) {
                            m.state = 2;
                            m.error = err == null ? "Not delivered" : err;
                            PhoneData.get().save();
                            return;
                        }
                        m.video = id;
                        transmit(to, m, jpg);
                    });
                });
            } catch (Exception e) {
                System.err.println("[phone] could not send video: " + e);
            }
        });
    }

    private static PhoneData.Message newMine(String to) {
        PhoneData.Message m = new PhoneData.Message();
        m.id = UUID.randomUUID().toString();
        m.mine = true;
        m.ts = System.currentTimeMillis();
        m.state = 0;
        PhoneData.get().thread(to, null).messages.add(m);
        return m;
    }

    /** send a recorded voice message (mu-law bytes from VoiceNotes) */
    public static void sendVoice(String to, byte[] ulaw) {
        PhoneData.Message m = newMine(to);
        m.voice = m.id + ".ulaw";
        m.voiceMs = dev.phonemod.phone.media.VoiceNotes.durationMs(ulaw);
        try { Files.write(Photos.mediaDir().resolve(m.voice), ulaw); } catch (Exception ignored) {}
        transmit(to, m, ulaw);
        dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.SEND);
    }

    private static void transmit(String to, PhoneData.Message m, byte[] image) {
        JsonObject o = RelayClient.msg("msg");
        o.addProperty("id", m.id);
        o.addProperty("text", m.text == null ? "" : m.text);
        if (m.voice != null) o.addProperty("voice", m.voiceMs);
        if (m.replyTo != null) o.addProperty("reply", m.replyTo);
        if (m.video != null) { o.addProperty("video", m.video); o.addProperty("vms", m.videoMs); }
        if (!sendTo(to, o, image)) {
            m.state = 2;
            m.error = "Not delivered: no connection";
        }
        PhoneData.get().save();
    }

    /** names of people seen in group chats (who may not be your contacts) */
    public static final java.util.Map<String, String> memberNames = new java.util.HashMap<>();

    public static String me() {
        var u = net.minecraft.client.Minecraft.getInstance().getUser().getProfileId();
        return u == null ? "" : u.toString();
    }

    /** sends a frame to a person, or to everyone in a group chat ("g:..." ids) */
    private static boolean sendTo(String to, JsonObject o, byte[] data) {
        PhoneData.Thread t = PhoneData.get().threads.get(to);
        if (t == null || !t.group()) {
            o.addProperty("to", to);
            return RelayClient.get().send(o, data);
        }
        com.google.gson.JsonArray mem = new com.google.gson.JsonArray();
        mem.add(me());
        for (String u : t.members) mem.add(u);
        boolean ok = true;
        for (String u : t.members) {
            JsonObject c = o.deepCopy();
            c.addProperty("to", u);
            c.addProperty("group", to.substring(2));
            c.addProperty("gname", t.name == null ? "" : t.name);
            c.add("members", mem);
            ok &= RelayClient.get().send(c, data);
        }
        return ok;
    }

    /** a tapback on a message (the same emoji again takes it off) */
    public static void react(String thread, PhoneData.Message target, String emoji) {
        if (target.reactions == null) target.reactions = new java.util.HashMap<>();
        boolean off = emoji.equals(target.reactions.get("me"));
        if (off) target.reactions.remove("me"); else target.reactions.put("me", emoji);
        JsonObject o = RelayClient.msg("msg");
        o.addProperty("id", UUID.randomUUID().toString());
        o.addProperty("text", "");
        o.addProperty("react", target.id);
        o.addProperty("emoji", off ? "" : emoji);
        sendTo(thread, o, null);
        PhoneData.get().save();
    }

    /** starts a group chat with these contacts */
    public static String newGroup(String name, java.util.List<String> members) {
        String id = "g:" + UUID.randomUUID().toString().substring(0, 13);
        PhoneData.Thread t = PhoneData.get().thread(id, name == null || name.isBlank() ? null : name);
        t.members = new java.util.ArrayList<>(members);
        if (t.name == null || t.name.equals("Unknown")) {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (String u : members) names.add(PhoneData.get().nameOf(u));
            t.name = String.join(", ", names);
        }
        PhoneData.get().save();
        return id;
    }

    /** text with a reply to another message */
    public static void sendReply(String to, String text, String replyTo) {
        typing(to, false);
        PhoneData.Message m = newMine(to);
        m.text = text;
        m.replyTo = replyTo;
        transmit(to, m, null);
    }

    /** retry a failed message */
    public static void resend(String to, PhoneData.Message m) {
        m.state = 0;
        m.error = null;
        byte[] img = null;
        if (m.image != null || m.voice != null) {
            try { img = Files.readAllBytes(Photos.mediaDir().resolve(m.image != null ? m.image : m.voice)); } catch (Exception ignored) {}
        }
        transmit(to, m, img);
    }

    @SuppressWarnings("unused")
    private static JsonArray none() { return new JsonArray(); }
}
