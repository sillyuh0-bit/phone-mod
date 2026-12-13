package dev.phonemod.relay;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Wire format, both directions:
 *   int totalLength | int jsonLength | json (UTF-8) | binary (totalLength - 4 - jsonLength bytes)
 */
public final class Frames {
    public static final int MAX_FRAME = 4 * 1024 * 1024;

    public record Frame(JsonObject json, byte[] data) {
        public String type() { return json.has("t") ? json.get("t").getAsString() : ""; }
        public String str(String k) { return json.has(k) && !json.get(k).isJsonNull() ? json.get(k).getAsString() : null; }
        public boolean bool(String k) { return json.has(k) && json.get(k).getAsBoolean(); }
    }

    private Frames() {}

    public static Frame read(DataInputStream in) throws IOException {
        int total = in.readInt();
        if (total < 4 || total > MAX_FRAME) throw new IOException("bad frame length " + total);
        int jsonLen = in.readInt();
        if (jsonLen < 0 || jsonLen > total - 4) throw new IOException("bad json length " + jsonLen);
        byte[] js = new byte[jsonLen];
        in.readFully(js);
        byte[] data = new byte[total - 4 - jsonLen];
        in.readFully(data);
        JsonObject o = JsonParser.parseString(new String(js, StandardCharsets.UTF_8)).getAsJsonObject();
        return new Frame(o, data);
    }

    public static void write(DataOutputStream out, JsonObject json, byte[] data) throws IOException {
        byte[] js = json.toString().getBytes(StandardCharsets.UTF_8);
        int dl = data == null ? 0 : data.length;
        out.writeInt(4 + js.length + dl);
        out.writeInt(js.length);
        out.write(js);
        if (dl > 0) out.write(data);
        out.flush();
    }
}
