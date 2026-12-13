package dev.phonemod.phone.call;

import com.google.gson.JsonObject;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.apps.CallApp;
import dev.phonemod.phone.data.PhoneData;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.ViewCapture;
import dev.phonemod.phone.render.SelfieView;
import dev.phonemod.phone.net.Frames;
import dev.phonemod.phone.net.RelayClient;
import net.minecraft.sounds.SoundEvents;

import java.util.UUID;

/**
 * One phone/FaceTime call at a time, with one or more people (Group FaceTime: anyone in the call can
 * ring more of their contacts in). Your camera, or your phone's screen, is sent to everyone.
 * Game thread unless noted.
 */
public final class CallManager {
    public enum State { IDLE, OUTGOING, INCOMING, ACTIVE, ENDED }

    private static final CallManager INSTANCE = new CallManager();
    public static CallManager get() { return INSTANCE; }

    /** what we send, by the FaceTime Video setting: size, frames a second, bytes a second, JPEG quality range */
    private record Profile(int w, int h, int fps, int budget, float minQ, float maxQ) {}
    private static final Profile[] PROFILES = {
        new Profile(360, 640, 15, 200_000, 0.35f, 0.72f),  // data saver
        new Profile(432, 768, 24, 430_000, 0.42f, 0.86f),  // standard
        new Profile(540, 960, 24, 820_000, 0.5f, 0.93f),   // HD: only over UDP, where a big picture can't hold up voice
    };
    private volatile Profile profile = PROFILES[1];
    private float jpegQ = 0.72f;
    private double videoTokens;
    private long videoRefill;
    // newest picture from the other phone waiting to be decoded (older ones are skipped, never queued)
    private final java.util.concurrent.atomic.AtomicReference<byte[]> remoteJpg = new java.util.concurrent.atomic.AtomicReference<>();

    private State state = State.IDLE;
    private String callId, peer, peerName;
    private boolean video, incoming;
    private long started, stateSince;
    private String endText;

    // controls
    private boolean muted, speaker, camOn, front, sharing;
    private boolean peerCam, peerMuted;

    /** someone else in the call: their picture, and what they have on */
    public static final class Peer {
        public final String uuid;
        public String name;
        public boolean cam, muted, share, joined, ringing;
        /** their newest frame is of their phone's screen (shown whole, not cropped) */
        public volatile boolean screen;
        volatile Images.Pixels pending;
        volatile long lastFrame;
        final java.util.concurrent.atomic.AtomicReference<byte[]> jpg = new java.util.concurrent.atomic.AtomicReference<>();
        private final DynImage tex;

        Peer(String uuid, String name) {
            this.uuid = uuid;
            this.name = name == null ? "?" : name;
            this.tex = new DynImage("call_peer_" + uuid.substring(0, Math.min(8, uuid.length())), true);
        }

        /** their video (uploading a new frame first), or null when it's off (render thread) */
        public DynImage video() {
            Images.Pixels p = pending;
            if (p != null) { pending = null; tex.set(p.argb(), p.w(), p.h()); }
            boolean on = (cam || share) && System.currentTimeMillis() - lastFrame < 3000;
            return on && tex.ready() ? tex : null;
        }

        void release() { tex.release(); }
    }

    private final java.util.LinkedHashMap<String, Peer> peers = new java.util.LinkedHashMap<>();

    // media
    private ViewCapture.Feed feed;
    private AudioIO audio;
    private final DynImage remote = new DynImage("call_remote", true);
    private final DynImage self = new DynImage("call_self", true);
    private volatile Images.Pixels pendingRemote, pendingSelf;
    private volatile long lastRemoteFrame;
    private int ringTicks;

    private CallManager() {
        RelayClient.get().setMediaSink(this::media);
    }

    // ---------- queries for the UI ----------

    public State state() { return state; }
    public boolean inCall() { return state == State.ACTIVE; }
    public boolean busy() { return state != State.IDLE; }
    public String peer() { return peer; }
    public String peerName() { return peerName; }
    public boolean video() { return video; }
    public boolean incoming() { return incoming; }
    public boolean muted() { return muted; }
    public boolean speaker() { return speaker; }
    public boolean camOn() { return camOn; }
    public boolean front() { return front; }
    public boolean peerCam() {
        Peer p = peers.get(peer);
        if (p != null) return (p.cam || p.share) && System.currentTimeMillis() - p.lastFrame < 3000;
        return peerCam && System.currentTimeMillis() - lastRemoteFrame < 3000;
    }

    /** everyone else in the call (joined, or still being rung), in the order they came in */
    public java.util.List<Peer> peers() { return new java.util.ArrayList<>(peers.values()); }

    /** more than one other person */
    public boolean group() { return peers.size() > 1; }

    public boolean sharing() { return sharing; }

    /** the first person's frame is their screen */
    public boolean peerScreen() { Peer p = peers.get(peer); return p != null && p.screen; }

    /** for the island and lists: "Steve" or "Steve & 2 others" */
    public String title() {
        int others = 0;
        for (Peer p : peers.values()) if (!p.uuid.equals(peer)) others++;
        return others == 0 ? peerName : peerName + " & " + others + (others == 1 ? " other" : " others");
    }
    public boolean peerMuted() { return peerMuted; }
    public String endText() { return endText; }
    public String micProblem() { return audio == null ? null : audio.micProblem(); }

    public String durationText() {
        if (state != State.ACTIVE) return "";
        long s = (System.currentTimeMillis() - started) / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    /** remote video texture, uploading any new frame first (render thread) */
    public DynImage remoteVideo() {
        Peer pr = peers.get(peer);
        if (pr != null) return pr.video();
        Images.Pixels p = pendingRemote;
        if (p != null) { pendingRemote = null; remote.set(p.argb(), p.w(), p.h()); }
        return remote.ready() ? remote : null;
    }

    public DynImage selfVideo() {
        Images.Pixels p = pendingSelf;
        if (p != null) { pendingSelf = null; self.set(p.argb(), p.w(), p.h()); }
        return self.ready() && camOn ? self : null;
    }

    // ---------- actions ----------

    public void call(String uuid, String name, boolean withVideo) {
        if (state != State.IDLE && state != State.ENDED) return;
        reset();
        callId = UUID.randomUUID().toString();
        peer = uuid;
        peerName = name;
        peers.put(uuid, new Peer(uuid, name));
        video = withVideo;
        incoming = false;
        camOn = withVideo;
        setState(State.OUTGOING);
        JsonObject o = RelayClient.msg("call");
        o.addProperty("to", uuid);
        o.addProperty("callId", callId);
        o.addProperty("video", withVideo);
        showCallApp(true);
        if (!RelayClient.get().send(o, null)) end("No connection", false);
    }

    public void answer() {
        if (state != State.INCOMING) return;
        JsonObject o = RelayClient.msg("answer");
        o.addProperty("callId", callId);
        RelayClient.get().send(o, null);
        camOn = video;
        showCallApp(true);
    }

    public void decline() {
        if (state == State.INCOMING) {
            JsonObject o = RelayClient.msg("decline_call");
            o.addProperty("callId", callId);
            RelayClient.get().send(o, null);
            log(true, false, 0);
            end("Declined", true);
        } else {
            hangUp();
        }
    }

    public void hangUp() {
        if (state == State.IDLE || state == State.ENDED) return;
        JsonObject o = RelayClient.msg("hangup");
        o.addProperty("callId", callId);
        RelayClient.get().send(o, null);
        if (state == State.ACTIVE) log(incoming, false, (int) ((System.currentTimeMillis() - started) / 1000));
        else log(incoming, false, 0);
        end(state == State.ACTIVE ? "Call ended" : "Cancelled", true);
    }

    /** the phone went in your pocket: FaceTime stops sending your picture (the call keeps going) */
    public void phoneAway() {
        if ((state == State.ACTIVE || state == State.OUTGOING) && camOn) {
            camOn = false;
            updateFeed();
            applyCameraView();
            sendState();
        }
    }

    /** when the call ended (for the "Call Ended" pill) */
    public long stateSince() { return stateSince; }

    public void toggleMute() { muted = !muted; if (audio != null) audio.setMuted(muted); sendState(); }

    public void toggleSpeaker() { speaker = !speaker; if (audio != null) audio.setVolume(speaker ? 1.8f : 1f); }

    public void toggleCamera() {
        camOn = !camOn;
        if (state == State.ACTIVE) updateFeed();
        applyCameraView();
        sendState();
    }

    public void flip() {
        front = !front;
        applyCameraView();
    }

    /** sends your phone's screen instead of your camera (and back) */
    public void toggleShare() {
        if (state != State.ACTIVE) return;
        sharing = !sharing;
        if (sharing) {
            final String id = callId;
            dev.phonemod.phone.media.PhoneCapture.shareSink = px -> sendVideo(id, px, true);
        } else dev.phonemod.phone.media.PhoneCapture.shareSink = null;
        sendState();
    }

    /** Group FaceTime: rings one of your contacts into this call */
    public void addPerson(String uuid, String name) {
        if (state != State.ACTIVE || uuid == null || peers.containsKey(uuid)) return;
        Peer p = new Peer(uuid, name);
        p.ringing = true;
        peers.put(uuid, p);
        JsonObject o = RelayClient.msg("call_add");
        o.addProperty("callId", callId);
        o.addProperty("to", uuid);
        RelayClient.get().send(o, null);
    }

    // ---------- relay events ----------

    public void handle(Frames.Frame f) {
        String id = f.str("callId");
        switch (f.type()) {
            case "ring" -> {
                if (state != State.IDLE && state != State.ENDED) return; // relay already stops this
                reset();
                callId = id;
                peer = f.str("from");
                peerName = f.str("fromName");
                peers.put(peer, new Peer(peer, peerName));
                if (f.bool("group") && f.json().has("names")) {
                    int n = f.json().getAsJsonArray("names").size();
                    if (n > 1) peerName = peerName + " & " + (n - 1) + (n - 1 == 1 ? " other" : " others");
                }
                video = f.bool("video");
                incoming = true;
                setState(State.INCOMING);
                Phone p = Phone.get();
                if (p.mode() != Phone.Mode.AWAY) p.open(CallApp.INSTANCE);
            }
            case "ringing" -> {}
            case "answered" -> {
                if (!id.equals(callId)) return;
                if (f.json().has("members")) {
                    // I picked up: everyone already in the call
                    peers.clear();
                    for (var e : f.json().getAsJsonArray("members")) {
                        var m = e.getAsJsonObject();
                        String u = m.get("uuid").getAsString();
                        if (u.equals(dev.phonemod.phone.net.Net.me())) continue;
                        Peer p = new Peer(u, m.has("name") ? m.get("name").getAsString() : "?");
                        p.joined = true;
                        peers.put(u, p);
                    }
                    if (!peers.containsKey(peer) && !peers.isEmpty()) { Peer first = peers.values().iterator().next(); peer = first.uuid; peerName = first.name; }
                    else if (peers.containsKey(peer)) peerName = peers.get(peer).name;
                }
                for (Peer p : peers.values()) if (!p.ringing) p.joined = true;
                if (state == State.ACTIVE) return;
                setState(State.ACTIVE);
                started = System.currentTimeMillis();
                startMedia();
            }
            case "joined" -> {
                if (!id.equals(callId)) return;
                String u = f.str("uuid");
                Peer p = peers.computeIfAbsent(u, k -> new Peer(k, f.str("name")));
                p.ringing = false;
                p.joined = true;
                if (f.str("name") != null) p.name = f.str("name");
                dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.CONNECT);
                sendState();
            }
            case "adding" -> {
                if (!id.equals(callId)) return;
                String u = f.str("uuid");
                if (u == null || u.equals(dev.phonemod.phone.net.Net.me())) return;
                Peer p = peers.computeIfAbsent(u, k -> new Peer(k, f.str("name")));
                if (!p.joined) p.ringing = true;
            }
            case "left" -> {
                if (!id.equals(callId)) return;
                String u = f.str("uuid");
                Peer p = peers.remove(u);
                if (p == null) return;
                if (audio != null) audio.removeStream(u);
                p.release();
                if (u.equals(peer) && !peers.isEmpty()) { Peer first = peers.values().iterator().next(); peer = first.uuid; peerName = first.name; }
                String r = f.str("reason");
                if (!"ended".equals(r) && !"cancelled".equals(r))
                    Phone.get().notify(p.name, "declined".equals(r) ? "Declined" : "missed".equals(r) ? "Didn't answer" : "Left the call", null, "phone", null);
            }
            case "call_fail" -> {
                if (!id.equals(callId)) return;
                String r = f.str("reason");
                String who = f.str("who");
                if (who != null) {
                    // adding someone to the call didn't work; the call goes on
                    Peer p = peers.remove(who);
                    String n = p == null ? "They" : p.name;
                    Phone.get().notify(n, switch (r == null ? "" : r) {
                        case "offline" -> "is offline";
                        case "busy" -> "is on another call";
                        case "full" -> "The call is full";
                        default -> "couldn't be added";
                    }, null, "phone", null);
                    return;
                }
                String text = switch (r == null ? "" : r) {
                    case "offline" -> peerName + " is offline";
                    case "busy" -> peerName + " is on another call";
                    case "not_contact" -> "Not in your contacts";
                    default -> "Call failed";
                };
                log(false, false, 0);
                end(text, true);
            }
            case "hangup" -> {
                if (!id.equals(callId)) return;
                String r = f.str("reason");
                if (state == State.INCOMING) log(true, true, 0);
                else if (state == State.ACTIVE) log(incoming, false, (int) ((System.currentTimeMillis() - started) / 1000));
                else log(incoming, false, 0);
                String text = switch (r == null ? "" : r) {
                    case "declined" -> "Declined";
                    case "missed" -> incoming ? "Missed call" : "No answer";
                    case "disconnected" -> "Call lost";
                    case "cancelled" -> "Missed call";
                    default -> "Call ended";
                };
                if (state == State.INCOMING && incoming) {
                    String who = peerName, from = peer;
                    Phone.get().notify(who, "Missed " + (video ? "FaceTime" : "call"), UUID.fromString(from), "phone",
                        () -> Phone.get().open("phone"));
                }
                end(text, false);
            }
            case "cstate" -> {
                if (!id.equals(callId)) return;
                String from = f.str("from");
                Peer p = peers.get(from != null ? from : peer);
                if (p != null) { p.cam = f.bool("cam"); p.muted = f.bool("mute"); p.share = f.bool("share"); }
                if (from == null || from.equals(peer)) { peerCam = f.bool("cam"); peerMuted = f.bool("mute"); }
            }
            default -> {}
        }
    }

    public void relayLost() {
        if (state == State.ACTIVE || state == State.OUTGOING || state == State.INCOMING) end("Call lost", false);
    }

    /** media frames, on the network thread */
    private void media(Frames.Frame f) {
        String id = f.str("callId");
        if (id == null || !id.equals(callId) || state != State.ACTIVE) return;
        String from = f.str("from");
        String key = from != null ? from : peer;
        if (f.type().equals("a")) {
            AudioIO a = audio;
            if (a != null) {
                if ("o".equals(f.str("c"))) a.playOpus(key, f.json().get("s").getAsInt(), f.data());
                else a.play(key, f.data(), f.json().has("r") ? f.json().get("r").getAsInt() : 16000); // an older phone
            }
        } else if (f.type().equals("v")) {
            Peer pr = peers.get(key);
            if (pr == null) return;
            pr.screen = f.json().has("scr");
            // only decode the newest picture: a backlog here is what made calls seconds behind
            if (pr.jpg.getAndSet(f.data()) == null) Images.WORKER.submit(() -> {
                byte[] jpg;
                while ((jpg = pr.jpg.getAndSet(null)) != null) {
                    try {
                        pr.pending = Images.pixels(Images.decode(jpg));
                        pr.lastFrame = lastRemoteFrame = System.currentTimeMillis();
                    } catch (Exception ignored) {}
                }
            });
        }
    }

    // ---------- internals ----------

    public void tick() {
        if (state == State.INCOMING) {
            if (ringTicks++ % 10 == 0) ring(true);
        } else if (state == State.OUTGOING) {
            if (ringTicks++ % 80 == 0) { dev.phonemod.phone.Sounds.stop(ringing); ringing = null; ring(false); }
        } else if (state == State.ENDED) {
            if (System.currentTimeMillis() - stateSince > 2200) {
                state = State.IDLE;
                if (Phone.get().current() == CallApp.INSTANCE) Phone.get().back();
            }
        }
        // looking at yourself from outside (F5) switches FaceTime's camera off, like putting the phone away
        if (camOn && (state == State.ACTIVE || state == State.OUTGOING)) {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (!mc.options.getCameraType().isFirstPerson()) phoneAway();
        }
        SelfieView.call = state == State.ACTIVE && camOn && front;
    }

    private net.minecraft.client.resources.sounds.SoundInstance ringing;

    private void ring(boolean in) {
        if (dev.phonemod.phone.Sounds.playing(ringing)) return; // still going (music discs are long)
        ringing = in ? dev.phonemod.phone.Sounds.startRingtone(peer) : dev.phonemod.phone.Sounds.start(dev.phonemod.phone.Sounds.DIALING, 1f, 0.5f);
    }

    private void setState(State s) {
        if (s != state) {
            dev.phonemod.phone.Sounds.stop(ringing);
            ringing = null;
            if (s == State.ACTIVE) dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.CONNECT);
            if (s == State.ENDED && (state == State.ACTIVE || state == State.OUTGOING)) dev.phonemod.phone.Sounds.play(dev.phonemod.phone.Sounds.END);
        }
        state = s;
        stateSince = System.currentTimeMillis();
        ringTicks = 0;
    }

    private void showCallApp(boolean focus) {
        Phone p = Phone.get();
        if (focus) p.focus();
        p.open(CallApp.INSTANCE);
    }

    private void startMedia() {
        final String id = callId;
        audio = new AudioIO((seq, opus) -> {
            JsonObject o = RelayClient.msg("a");
            o.addProperty("callId", id);
            o.addProperty("c", "o"); // Opus
            o.addProperty("s", seq);
            RelayClient.get().send(o, opus);
        });
        audio.setMuted(muted);
        audio.setVolume(speaker ? 1.8f : 1f);
        audio.start();
        updateFeed();
        applyCameraView();
        sendState();
    }

    private void updateFeed() {
        if (camOn && feed == null) {
            final String id = callId;
            int q = dev.phonemod.phone.data.Settings.get().callQ();
            // HD needs the UDP path: over the normal connection big pictures would delay the voice
            if (q == 2 && !RelayClient.get().udp()) q = 1;
            Profile pf = profile = PROFILES[q];
            jpegQ = (pf.minQ() + pf.maxQ()) / 2;
            feed = ViewCapture.open(pf.w(), pf.h(), pf.fps(), px -> {
                pendingSelf = px;
                if (!sharing) sendVideo(id, px, false);
            });
        } else if (!camOn && feed != null) {
            ViewCapture.close(feed);
            feed = null;
        }
    }

    /** one picture to everyone in the call, kept under the relay's limit (any thread) */
    private synchronized void sendVideo(String id, Images.Pixels px, boolean screen) {
        try {
            long now = System.nanoTime();
            if (videoRefill == 0) videoRefill = now;
            Profile pf = profile;
            int budget = pf.budget();
            videoTokens = Math.min(budget / 3.0, videoTokens + (now - videoRefill) / 1e9 * budget);
            videoRefill = now;
            if (videoTokens <= 0) return; // over the limit: skip this picture rather than fall behind
            byte[] jpg = Images.jpeg(Images.fromPixels(px.argb(), px.w(), px.h()), screen ? Math.max(pf == PROFILES[2] ? 0.8f : 0.6f, jpegQ) : jpegQ);
            videoTokens -= jpg.length + 64;
            // steer the picture size toward what fits the limit at full frame rate
            int want = budget / pf.fps();
            if (!screen) {
                if (jpg.length > want * 1.15f) jpegQ = Math.max(pf.minQ(), jpegQ - 0.04f);
                else if (jpg.length < want * 0.8f) jpegQ = Math.min(pf.maxQ(), jpegQ + 0.02f);
            }
            JsonObject o = RelayClient.msg("v");
            o.addProperty("callId", id);
            if (screen) o.addProperty("scr", 1);
            RelayClient.get().send(o, jpg);
        } catch (Exception ignored) {}
    }

    private void applyCameraView() {
        SelfieView.call = state == State.ACTIVE && camOn && front;
    }

    private void sendState() {
        if (state != State.ACTIVE) return;
        JsonObject o = RelayClient.msg("cstate");
        o.addProperty("callId", callId);
        o.addProperty("cam", camOn);
        o.addProperty("mute", muted);
        o.addProperty("share", sharing);
        RelayClient.get().send(o, null);
    }

    private void end(String text, boolean local) {
        endText = text;
        sharing = false;
        dev.phonemod.phone.media.PhoneCapture.shareSink = null;
        ViewCapture.close(feed);
        feed = null;
        if (audio != null) { audio.stop(); audio = null; }
        State before = state;
        setState(State.ENDED);
        applyCameraView();
        // the call ended while the phone is out in another app: show "Call Ended" for a moment
        Phone ph = Phone.get();
        if ((before == State.ACTIVE || before == State.OUTGOING) && ph.mode() != Phone.Mode.AWAY && ph.current() != CallApp.INSTANCE)
            ph.open(CallApp.INSTANCE);
        if (before == State.INCOMING && !local && Phone.get().current() != CallApp.INSTANCE) state = State.IDLE;
    }

    private void reset() {
        for (Peer p : peers.values()) p.release();
        peers.clear();
        sharing = false;
        muted = speaker = front = peerCam = peerMuted = false;
        camOn = false;
        endText = null;
        pendingRemote = pendingSelf = null;
        lastRemoteFrame = 0;
        remote.release();
        self.release();
    }

    private boolean logged;

    private void log(boolean wasIncoming, boolean missed, int seconds) {
        if (peer == null) return;
        PhoneData.CallEntry e = new PhoneData.CallEntry();
        e.uuid = peer;
        e.name = peerName;
        e.ts = System.currentTimeMillis();
        e.incoming = wasIncoming;
        e.video = video;
        e.missed = missed;
        e.seconds = seconds;
        PhoneData.get().logCall(e);
        logged = true;
    }
}
