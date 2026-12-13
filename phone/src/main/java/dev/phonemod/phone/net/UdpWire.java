package dev.phonemod.phone.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Call voice and video over UDP (same in the phone and the relay). A late or lost packet is just skipped
 * instead of holding up everything behind it like TCP does.
 *
 * Packet: 'N' 'P' version kind | token (8) | then for CHUNK: msgId int | index short | count short | bytes.
 * A message is the same json + binary as a TCP frame, cut into chunks that fit in one packet.
 */
public final class UdpWire {
    public static final byte VERSION = 1;
    public static final byte HELLO = 1, PING = 2, CHUNK = 3;
    public static final int HEADER = 12, CHUNK_HEADER = HEADER + 8, CHUNK_BYTES = 1180;
    public static final int MAX_MESSAGE = 512 * 1024;

    private UdpWire() {}

    public static byte[] control(byte kind, long token) {
        ByteBuffer b = ByteBuffer.allocate(HEADER);
        b.put((byte) 'N').put((byte) 'P').put(VERSION).put(kind).putLong(token);
        return b.array();
    }

    /** @return the kind, or -1 if this isn't one of ours */
    public static int kind(byte[] p, int len) {
        if (len < HEADER || p[0] != 'N' || p[1] != 'P' || p[2] != VERSION) return -1;
        return p[3];
    }

    public static long token(byte[] p) { return ByteBuffer.wrap(p, 4, 8).getLong(); }

    public static byte[] encode(JsonObject json, byte[] data) {
        byte[] js = json.toString().getBytes(StandardCharsets.UTF_8);
        int dl = data == null ? 0 : data.length;
        ByteBuffer b = ByteBuffer.allocate(4 + js.length + dl);
        b.putInt(js.length).put(js);
        if (dl > 0) b.put(data);
        return b.array();
    }

    /** a message cut into packets */
    public static List<byte[]> chunks(long token, int msgId, byte[] msg) {
        int count = Math.max(1, (msg.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
        List<byte[]> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int off = i * CHUNK_BYTES, n = Math.min(CHUNK_BYTES, msg.length - off);
            ByteBuffer b = ByteBuffer.allocate(CHUNK_HEADER + n);
            b.put((byte) 'N').put((byte) 'P').put(VERSION).put(CHUNK).putLong(token);
            b.putInt(msgId).putShort((short) i).putShort((short) count);
            b.put(msg, off, n);
            out.add(b.array());
        }
        return out;
    }

    public record Message(JsonObject json, byte[] data) {}

    public static Message decode(byte[] msg) {
        try {
            ByteBuffer b = ByteBuffer.wrap(msg);
            int jl = b.getInt();
            if (jl < 0 || jl > msg.length - 4) return null;
            JsonObject o = JsonParser.parseString(new String(msg, 4, jl, StandardCharsets.UTF_8)).getAsJsonObject();
            byte[] data = new byte[msg.length - 4 - jl];
            System.arraycopy(msg, 4 + jl, data, 0, data.length);
            return new Message(o, data);
        } catch (Exception e) {
            return null;
        }
    }

    /** puts chunks back together; a message missing a piece for too long is given up on (one thread) */
    public static final class Assembler {
        private static final class Part {
            final byte[][] pieces;
            int got, size;
            final long born = System.nanoTime();
            Part(int n) { pieces = new byte[n][]; }
        }
        private final Map<Long, Part> parts = new LinkedHashMap<>();

        /** @return a whole message once its last piece arrives, else null */
        public byte[] add(Object who, byte[] p, int len) {
            if (len < CHUNK_HEADER) return null;
            ByteBuffer b = ByteBuffer.wrap(p, HEADER, 8);
            int id = b.getInt(), idx = b.getShort() & 0xFFFF, count = b.getShort() & 0xFFFF;
            if (count == 0 || idx >= count || count > MAX_MESSAGE / CHUNK_BYTES + 1) return null;
            int n = len - CHUNK_HEADER;
            if (count == 1) {
                byte[] m = new byte[n];
                System.arraycopy(p, CHUNK_HEADER, m, 0, n);
                return m;
            }
            long key = ((long) System.identityHashCode(who) << 32) ^ (id & 0xFFFFFFFFL);
            long now = System.nanoTime();
            for (Iterator<Part> it = parts.values().iterator(); it.hasNext(); ) {
                Part old = it.next();
                if (now - old.born > 600_000_000L || parts.size() > 96) it.remove(); else break;
            }
            Part part = parts.get(key);
            if (part == null) { part = new Part(count); parts.put(key, part); }
            if (part.pieces.length != count || part.pieces[idx] != null) return null;
            byte[] piece = new byte[n];
            System.arraycopy(p, CHUNK_HEADER, piece, 0, n);
            part.pieces[idx] = piece;
            part.got++;
            part.size += n;
            if (part.got < count) return null;
            parts.remove(key);
            byte[] m = new byte[part.size];
            int off = 0;
            for (byte[] x : part.pieces) { System.arraycopy(x, 0, m, off, x.length); off += x.length; }
            return m;
        }
    }
}
