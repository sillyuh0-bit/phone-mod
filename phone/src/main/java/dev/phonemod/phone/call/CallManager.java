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

/** One phone/FaceTime call at a time. Game thread unless noted. */
public final class CallManager {
    public enum State { IDLE, OUTGOING, INCOMING, ACTIVE, ENDED }

    private static final CallManager INSTANCE = new CallManager();
    public static CallManager get() { return INSTANCE; }

    public static final int VIDEO_W = 432, VIDEO_H = 768, VIDEO_FPS = 24;
    /** bytes per second of video we send: under the relay's 600 KB/s limit, with room to spare */
    private static final int VIDEO_BUDGET = 430_000;
    private float jpegQ = 0.72f;
    private double videoTokens = VIDEO_BUDGET;
    private long videoRefill;
    // newest picture from the other phone waiting to be decoded (older ones are skipped, never queued)
    private final java.util.concurrent.atomic.AtomicReference<byte[]> remoteJpg = new java.util.concurrent.atomic.AtomicReference<>();

    private State state = State.IDLE;
    private String callId, peer, peerName;
    private boolean video, incoming;
    private long started, stateSince;
    private String endText;

    // controls
    private boolean muted, speaker, camOn, front;
    private boolean peerCam, peerMuted;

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
    public boolean peerCam() { return peerCam && System.currentTimeMillis() - lastRemoteFrame < 3000; }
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
                video = f.bool("video");
                incoming = true;
                setState(State.INCOMING);
                Phone p = Phone.get();
                if (p.mode() != Phone.Mode.AWAY) p.open(CallApp.INSTANCE);
            }
            case "ringing" -> {}
            case "answered" -> {
                if (!id.equals(callId)) return;
                setState(State.ACTIVE);
                started = System.currentTimeMillis();
                startMedia();
            }
            case "call_fail" -> {
                if (!id.equals(callId)) return;
                String r = f.str("reason");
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
                peerCam = f.bool("cam");
                peerMuted = f.bool("mute");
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
        if (f.type().equals("a")) {
            AudioIO a = audio;
            if (a != null) {
                if ("o".equals(f.str("c"))) a.playOpus(f.json().get("s").getAsInt(), f.data());
                else a.play(f.data(), f.json().has("r") ? f.json().get("r").getAsInt() : 16000); // an older phone
            }
        } else if (f.type().equals("v")) {
            // only decode the newest picture: a backlog here is what made calls seconds behind
            if (remoteJpg.getAndSet(f.data()) == null) Images.WORKER.submit(() -> {
                byte[] jpg;
                while ((jpg = remoteJpg.getAndSet(null)) != null) {
                    try {
                        pendingRemote = Images.pixels(Images.decode(jpg));
                        lastRemoteFrame = System.currentTimeMillis();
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
            feed = ViewCapture.open(VIDEO_W, VIDEO_H, VIDEO_FPS, px -> {
                pendingSelf = px;
                try {
                    long now = System.nanoTime();
                    if (videoRefill == 0) videoRefill = now;
                    videoTokens = Math.min(VIDEO_BUDGET / 3.0, videoTokens + (now - videoRefill) / 1e9 * VIDEO_BUDGET);
                    videoRefill = now;
                    if (videoTokens <= 0) return; // over the limit: skip this picture rather than fall behind
                    byte[] jpg = Images.jpeg(Images.fromPixels(px.argb(), px.w(), px.h()), jpegQ);
                    videoTokens -= jpg.length + 64;
                    // steer the picture size toward what fits the limit at full frame rate
                    int want = VIDEO_BUDGET / VIDEO_FPS;
                    if (jpg.length > want * 1.15f) jpegQ = Math.max(0.42f, jpegQ - 0.04f);
                    else if (jpg.length < want * 0.8f) jpegQ = Math.min(0.86f, jpegQ + 0.02f);
                    JsonObject o = RelayClient.msg("v");
                    o.addProperty("callId", id);
                    RelayClient.get().send(o, jpg);
                } catch (Exception ignored) {}
            });
        } else if (!camOn && feed != null) {
            ViewCapture.close(feed);
            feed = null;
        }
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
        RelayClient.get().send(o, null);
    }

    private void end(String text, boolean local) {
        endText = text;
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
