package dev.phonemod.phone.net;

import com.google.gson.JsonObject;
import dev.phonemod.phone.data.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.function.Consumer;

/**
 * Keeps one connection to the phone relay open in the background, reconnecting as needed.
 * Incoming frames are handed to the listener on the game thread.
 */
public final class RelayClient {
    public enum State { NO_ADDRESS, CONNECTING, CONNECTED, OFFLINE, REJECTED }

    private static final RelayClient INSTANCE = new RelayClient();
    public static RelayClient get() { return INSTANCE; }

    private volatile State state = State.NO_ADDRESS;
    private volatile String stateText = "No relay server set";
    private volatile Socket socket;
    private volatile DataOutputStream out;
    private Thread thread;
    private volatile boolean wake;
    private Consumer<Frames.Frame> listener = f -> {};
    private volatile String myUuid, myName;
    private volatile String status;

    private RelayClient() {}

    public void setListener(Consumer<Frames.Frame> l) { ListenerFix.set(this, l); }
    public State state() { return state; }
    public String stateText() { return stateText; }
    public boolean connected() { return state == State.CONNECTED; }
    public String myUuid() { return myUuid; }

    public synchronized void start() {
        if (thread != null) return;
        thread = new Thread(this::loop, "phone-relay");
        thread.setDaemon(true);
        thread.start();
    }

    /** drop the current connection and connect again (e.g. after the address changed) */
    public void reconnect() {
        wake = true;
        Socket s = socket;
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }

    public void setStatus(String s) {
        if (java.util.Objects.equals(s, status)) return;
        status = s;
        JsonObject o = new JsonObject();
        o.addProperty("t", "status");
        if (s != null) o.addProperty("status", s);
        send(o, null);
    }

    private record Out(JsonObject json, byte[] data) {}
    /** control messages and voice go first; video waits and old video frames are dropped */
    private final java.util.concurrent.LinkedBlockingDeque<Out> voice = new java.util.concurrent.LinkedBlockingDeque<>();
    private final java.util.concurrent.LinkedBlockingDeque<Out> urgent = new java.util.concurrent.LinkedBlockingDeque<>();
    /** big things (uploads, photos, phone screens): after everything else, so they never hold up a call */
    private final java.util.concurrent.LinkedBlockingDeque<Out> bulk = new java.util.concurrent.LinkedBlockingDeque<>();
    private final java.util.concurrent.LinkedBlockingDeque<Out> video = new java.util.concurrent.LinkedBlockingDeque<>();
    private final Object outSignal = new Object();

    /** @return false if not connected (the frame is dropped) */
    public boolean send(JsonObject json, byte[] data) {
        if (out == null || state != State.CONNECTED) return false;
        String t = json.has("t") ? json.get("t").getAsString() : "";
        CallUdp u = udp;
        if ((t.equals("a") || t.equals("v")) && u != null && u.send(json, data)) return true;
        if (t.equals("a")) {
            voice.offer(new Out(json, data));
            while (voice.size() > 25) voice.pollFirst(); // never send voice that's half a second old
        } else if (t.equals("v")) {
            video.offer(new Out(json, data));
            while (video.size() > 1) video.pollFirst();
        } else if (t.equals("pscreen")) {
            bulk.removeIf(o -> "pscreen".equals(o.json().has("t") ? o.json().get("t").getAsString() : ""));
            bulk.offer(new Out(json, data));
        } else if (t.equals("up") || (data != null && data.length > 16 * 1024)) {
            // every piece of an upload in one queue: a small last piece jumping ahead broke longer videos
            bulk.offer(new Out(json, data));
        } else {
            urgent.offer(new Out(json, data));
        }
        synchronized (outSignal) { outSignal.notifyAll(); }
        return true;
    }

    private void writerLoop(Socket s, DataOutputStream o) {
        try {
            while (socket == s && !s.isClosed()) {
                Out next = voice.poll();
                if (next == null) next = urgent.poll();
                if (next == null) next = video.poll();
                if (next == null) next = bulk.poll();
                if (next == null) {
                    synchronized (outSignal) { if (voice.isEmpty() && urgent.isEmpty() && video.isEmpty() && bulk.isEmpty()) outSignal.wait(200); }
                    continue;
                }
                Frames.write(o, next.json(), next.data());
            }
        } catch (Exception e) {
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    public static JsonObject msg(String type) {
        JsonObject o = new JsonObject();
        o.addProperty("t", type);
        return o;
    }

    private void setState(State s, String text) {
        state = s;
        stateText = text;
    }

    private void sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && !wake) {
            try { Thread.sleep(200); } catch (InterruptedException e) { return; }
        }
        wake = false;
    }

    private void loop() {
        long backoff = 2000;
        while (true) {
            String addr = Settings.get().relay == null ? "" : Settings.get().relay.trim();
            if (addr.isEmpty()) {
                setState(State.NO_ADDRESS, "No relay server set");
                sleep(3000);
                continue;
            }
            setState(State.CONNECTING, "Connecting...");
            boolean wasConnected = false;
            try {
                wasConnected = session(addr);
                backoff = 2000;
            } catch (RejectedException e) {
                setState(State.REJECTED, e.getMessage());
            } catch (Exception e) {
                if (state != State.REJECTED) setState(State.OFFLINE, "Can't reach " + addr);
            } finally {
                out = null;
                Socket s = socket;
                socket = null;
                if (s != null) try { s.close(); } catch (IOException ignored) {}
            }
            if (wasConnected) {
                Minecraft.getInstance().execute(() -> listener.accept(new Frames.Frame(msg("disconnected"), new byte[0])));
                if (state == State.CONNECTED) setState(State.OFFLINE, "Reconnecting...");
            }
            sleep(state == State.REJECTED ? 30_000 : backoff);
            backoff = Math.min(backoff * 2, 30_000);
        }
    }

    private static final class RejectedException extends Exception {
        RejectedException(String m) { super(m); }
    }

    /** @return true if we got as far as being logged in */
    private boolean session(String addr) throws Exception {
        String host = addr;
        int port = 25590;
        int colon = addr.lastIndexOf(':');
        if (colon > 0 && addr.indexOf(':') == colon) {
            host = addr.substring(0, colon);
            port = Integer.parseInt(addr.substring(colon + 1).trim());
        }
        Socket s = new Socket();
        socket = s;
        s.connect(new InetSocketAddress(host, port), 8000);
        s.setTcpNoDelay(true);
        s.setSendBufferSize(64 * 1024);
        s.setSoTimeout(60_000);
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
        DataOutputStream o = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));

        User user = Minecraft.getInstance().getUser();
        JsonObject hello = msg("hello");
        hello.addProperty("name", user.getName());
        hello.addProperty("uuid", user.getProfileId().toString());
        hello.addProperty("protocol", 1);
        if (status != null) hello.addProperty("status", status);
        Frames.write(o, hello, null);

        Frames.Frame ch = Frames.read(in);
        if (ch.type().equals("moved")) { moveTo(ch.str("to")); throw new IOException("relay moved"); }
        if (!ch.type().equals("challenge")) throw new IOException("unexpected " + ch.type());
        if (ch.bool("onlineMode")) {
            try {
                Minecraft.getInstance().services().sessionService()
                    .joinServer(user.getProfileId(), user.getAccessToken(), ch.str("serverId"));
            } catch (Exception e) {
                throw new RejectedException("Mojang sign-in failed. Restart Minecraft.");
            }
        }
        Frames.write(o, msg("login"), null);

        Frames.Frame first = Frames.read(in);
        if (first.type().equals("error")) throw new RejectedException(first.str("text"));
        if (!first.type().equals("welcome")) throw new IOException("unexpected " + first.type());
        myUuid = first.str("uuid");
        myName = first.str("name");
        urgent.clear();
        video.clear();
        out = o;
        setState(State.CONNECTED, "Connected");
        Thread writer = new Thread(() -> writerLoop(s, o), "phone-relay-writer");
        writer.setDaemon(true);
        writer.start();
        Minecraft.getInstance().execute(() -> listener.accept(first));

        // keepalive
        Thread pinger = new Thread(() -> {
            while (socket == s && !s.isClosed()) {
                try { Thread.sleep(15_000); } catch (InterruptedException e) { return; }
                send(msg("ping"), null);
            }
        }, "phone-relay-ping");
        pinger.setDaemon(true);
        pinger.start();

        send(msg("udp_req"), null); // an older relay just ignores this
        final String udpHost = host;
        try {
        while (true) {
            Frames.Frame f = Frames.read(in);
            if (f.type().equals("pong")) continue;
            if (f.type().equals("moved")) { moveTo(f.str("to")); throw new IOException("relay moved"); }
            if (f.type().equals("udp")) {
                try {
                    CallUdp old = udp;
                    if (old != null) old.close();
                    udp = new CallUdp(udpHost, Integer.parseInt(f.str("port")), Long.parseLong(f.str("token")), () -> mediaSink);
                } catch (Exception e) {
                    System.out.println("[phone] no UDP for calls: " + e);
                }
                continue;
            }
            // media is high-rate: give it to its handler directly, everything else on the game thread
            if (f.type().equals("v") || f.type().equals("a")) {
                MediaSink sink = mediaSink;
                if (sink != null) sink.accept(f);
                continue;
            }
            Minecraft.getInstance().execute(() -> listener.accept(f));
        }
        } finally {
            CallUdp u = udp;
            udp = null;
            if (u != null) u.close();
        }
    }

    /** the relay told us it lives somewhere else now: remember the new address and go there */
    private void moveTo(String to) {
        if (to == null || to.isBlank()) return;
        String addr = to.trim();
        System.out.println("[phone] relay moved to " + addr);
        Minecraft.getInstance().execute(() -> {
            Settings.get().relay = addr;
            Settings.get().save();
        });
        Settings.get().relay = addr;
        wake = true;
    }

    private volatile CallUdp udp;
    /** true while call voice and video go over UDP */
    public boolean udp() { CallUdp u = udp; return u != null && u.ready(); }
    interface MediaSinkRef { MediaSink get(); }

    public interface MediaSink { void accept(Frames.Frame f); }
    private volatile MediaSink mediaSink;
    public void setMediaSink(MediaSink s) { mediaSink = s; }
}
