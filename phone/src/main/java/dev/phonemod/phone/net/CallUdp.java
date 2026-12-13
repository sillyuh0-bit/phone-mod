package dev.phonemod.phone.net;

import com.google.gson.JsonObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Call voice and video to and from the relay over UDP. Opened when the relay offers it; if the relay never
 * answers (old relay, or the host blocks UDP) everything stays on the normal connection.
 */
final class CallUdp {
    private final DatagramSocket socket;
    private final InetSocketAddress relay;
    private final long token;
    private volatile boolean ready, closed;
    private volatile long lastHeard;
    private final AtomicInteger ids = new AtomicInteger();
    private final UdpWire.Assembler assembler = new UdpWire.Assembler();
    private final RelayClient.MediaSinkRef sink;

    CallUdp(String host, int port, long token, RelayClient.MediaSinkRef sink) throws Exception {
        this.relay = new InetSocketAddress(InetAddress.getByName(host), port);
        this.token = token;
        this.sink = sink;
        socket = new DatagramSocket();
        socket.setReceiveBufferSize(2 << 20);
        socket.setSendBufferSize(2 << 20);
        Thread r = new Thread(this::receive, "phone-udp");
        r.setDaemon(true);
        r.start();
        Thread k = new Thread(this::keepAlive, "phone-udp-ping");
        k.setDaemon(true);
        k.start();
    }

    boolean ready() { return ready && !closed; }

    void close() {
        closed = true;
        ready = false;
        socket.close();
    }

    private void raw(byte[] b) {
        try { socket.send(new DatagramPacket(b, b.length, relay)); } catch (Exception ignored) {}
    }

    /** hello until the relay answers, then a ping every few seconds so routers keep the way open */
    private void keepAlive() {
        int tries = 0;
        while (!closed) {
            raw(UdpWire.control(ready ? UdpWire.PING : UdpWire.HELLO, token));
            long wait = ready ? 4000 : 500;
            try { Thread.sleep(wait); } catch (InterruptedException e) { return; }
            if (!ready && ++tries == 12) System.out.println("[phone] relay UDP didn't answer, calls use the normal connection");
            // nothing back for a while: fall back until it answers again
            if (ready && System.currentTimeMillis() - lastHeard > 13_000) { ready = false; tries = 0; }
        }
    }

    private void receive() {
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        while (!closed) {
            try {
                socket.receive(p);
                int len = p.getLength();
                int kind = UdpWire.kind(buf, len);
                if (kind < 0 || UdpWire.token(buf) != token) continue;
                lastHeard = System.currentTimeMillis();
                if (kind == UdpWire.HELLO || kind == UdpWire.PING) {
                    if (!ready) System.out.println("[phone] call audio/video over UDP");
                    ready = true;
                    continue;
                }
                if (kind != UdpWire.CHUNK) continue;
                byte[] m = assembler.add(this, buf, len);
                if (m == null) continue;
                UdpWire.Message msg = UdpWire.decode(m);
                if (msg == null) continue;
                RelayClient.MediaSink s = sink.get();
                if (s != null) s.accept(new Frames.Frame(msg.json(), msg.data()));
            } catch (Exception e) {
                if (closed) return;
            }
        }
    }

    /** @return false if it couldn't go this way */
    boolean send(JsonObject json, byte[] data) {
        if (!ready()) return false;
        byte[] m = UdpWire.encode(json, data);
        if (m.length > UdpWire.MAX_MESSAGE) return false;
        for (byte[] pkt : UdpWire.chunks(token, ids.incrementAndGet(), m)) raw(pkt);
        return true;
    }
}
