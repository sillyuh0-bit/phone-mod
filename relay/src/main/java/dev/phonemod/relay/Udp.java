package dev.phonemod.relay;

import com.google.gson.JsonObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Call voice and video over UDP. A phone asks for a token over its normal connection, says hello from its
 * UDP port with it, and from then on its call media comes and goes here. Phones that can't reach the port
 * keep using the normal connection, so nothing breaks if the host blocks UDP.
 */
final class Udp {
    private static final SecureRandom RNG = new SecureRandom();
    private final RelayServer relay;
    final int port;
    private volatile DatagramSocket socket;
    final Map<Long, Conn> byToken = new ConcurrentHashMap<>();
    private final AtomicInteger ids = new AtomicInteger();
    private final UdpWire.Assembler assembler = new UdpWire.Assembler();

    Udp(RelayServer relay, int port) {
        this.relay = relay;
        this.port = port;
    }

    boolean running() { return socket != null; }

    void start() {
        try {
            DatagramSocket s = new DatagramSocket(port);
            s.setReceiveBufferSize(4 << 20);
            s.setSendBufferSize(4 << 20);
            socket = s;
        } catch (Exception e) {
            System.err.println("[relay] UDP port " + port + " not available (" + e.getMessage()
                + "), calls will use the normal connection. Set udp-port in relay.properties.");
            return;
        }
        Thread t = new Thread(this::loop, "relay-udp");
        t.setDaemon(true);
        t.start();
        System.out.println("[relay] call audio/video on UDP port " + port);
    }

    void stop() {
        DatagramSocket s = socket;
        socket = null;
        if (s != null) s.close();
    }

    long tokenFor(Conn c) {
        long t;
        do { t = RNG.nextLong(); } while (t == 0 || byToken.putIfAbsent(t, c) != null);
        return t;
    }

    void forget(Conn c) {
        if (c.udpToken != 0) byToken.remove(c.udpToken, c);
        c.udpAddr = null;
    }

    private void loop() {
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        while (socket != null) {
            try {
                socket.receive(p);
                int len = p.getLength();
                int kind = UdpWire.kind(buf, len);
                if (kind < 0) continue;
                Conn c = byToken.get(UdpWire.token(buf));
                if (c == null || c.uuid == null) continue;
                SocketAddress from = p.getSocketAddress();
                switch (kind) {
                    case UdpWire.HELLO, UdpWire.PING -> {
                        if (c.udpAddr == null) System.out.println("[relay] " + c.name + ": call media over UDP");
                        c.udpAddr = from; // follows the phone if its router changes the port
                        raw(from, UdpWire.control((byte) kind, c.udpToken));
                    }
                    case UdpWire.CHUNK -> {
                        if (!from.equals(c.udpAddr)) continue;
                        byte[] m = assembler.add(c, buf, len);
                        if (m == null) continue;
                        UdpWire.Message msg = UdpWire.decode(m);
                        if (msg != null) c.udpMedia(msg.json(), msg.data());
                    }
                    default -> {}
                }
            } catch (Exception e) {
                if (socket == null) return;
            }
        }
    }

    private void raw(SocketAddress to, byte[] b) {
        DatagramSocket s = socket;
        if (s == null) return;
        try { s.send(new DatagramPacket(b, b.length, to)); } catch (Exception ignored) {}
    }

    /** @return false if this phone has no UDP (use its normal connection) */
    boolean send(Conn to, JsonObject json, byte[] data) {
        SocketAddress a = to.udpAddr;
        if (a == null || socket == null) return false;
        byte[] m = UdpWire.encode(json, data);
        if (m.length > UdpWire.MAX_MESSAGE) return false;
        for (byte[] pkt : UdpWire.chunks(to.udpToken, ids.incrementAndGet(), m)) raw(a, pkt);
        return true;
    }
}
