package dev.phonemod.relay;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class Frames {
   public static final int MAX_FRAME = 4194304;

   private Frames() {
   }

   public static Frames.Frame read(DataInputStream in) throws IOException {
      int total = in.readInt();
      if (total >= 4 && total <= 4194304) {
         int jsonLen = in.readInt();
         if (jsonLen >= 0 && jsonLen <= total - 4) {
            byte[] js = new byte[jsonLen];
            in.readFully(js);
            byte[] data = new byte[total - 4 - jsonLen];
            in.readFully(data);
            JsonObject o = JsonParser.parseString(new String(js, StandardCharsets.UTF_8)).getAsJsonObject();
            return new Frames.Frame(o, data);
         } else {
            throw new IOException("bad json length " + jsonLen);
         }
      } else {
         throw new IOException("bad frame length " + total);
      }
   }

   public static void write(DataOutputStream out, JsonObject json, byte[] data) throws IOException {
      byte[] js = json.toString().getBytes(StandardCharsets.UTF_8);
      int dl = data == null ? 0 : data.length;
      out.writeInt(4 + js.length + dl);
      out.writeInt(js.length);
      out.write(js);
      if (dl > 0) {
         out.write(data);
      }

      out.flush();
   }

   public record Frame(JsonObject json, byte[] data) {
      public String type() {
         return this.json.has("t") ? this.json.get("t").getAsString() : "";
      }

      public String str(String k) {
         return this.json.has(k) && !this.json.get(k).isJsonNull() ? this.json.get(k).getAsString() : null;
      }

      public boolean bool(String k) {
         return this.json.has(k) && this.json.get(k).getAsBoolean();
      }
   }
}
