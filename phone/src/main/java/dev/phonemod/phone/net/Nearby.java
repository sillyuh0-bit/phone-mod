package dev.phonemod.phone.net;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.data.Settings;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Images;
import dev.phonemod.phone.media.ViewCapture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Phones are seen and heard by the players around you (on the same server): a small live picture of
 * your screen goes to them a few times a second, and your phone's sounds (texts, ringtone, camera...)
 * play from where you stand. Calls themselves are never shared.
 */
public final class Nearby {
    private static final int SW = 108, SH = 228;
    private static final Map<UUID, Screen> SCREENS = new ConcurrentHashMap<>();
    private static final Map<String, SoundInstance> PLAYING = new ConcurrentHashMap<>();
    private static TextureTarget readback;
    private static volatile boolean busy;
    private static long lastSent;

    private record Screen(DynImage img, long at) {}

    private Nearby() {}

    // ---------- their screens ----------

    /** a fresh picture of this player's phone screen, or null */
    public static Identifier screen(UUID who) {
        Screen s = who == null ? null : SCREENS.get(who);
        if (s == null || System.currentTimeMillis() - s.at > 4000 || !s.img.ready()) return null;
        return s.img.id;
    }

    /** someone is close enough to see your phone */
    private static boolean anyoneNear() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return false;
        for (Player p : mc.level.players()) if (p != mc.player && p.distanceToSqr(mc.player) < 32 * 32) return true;
        return false;
    }

    /** called right after the phone screen texture was drawn (render thread) */
    public static void afterScreen(GpuTexture tex, int w, int h) {
        long now = System.currentTimeMillis();
        int gap = Settings.get().performance ? 600 : 300;
        if (busy || now - lastSent < gap || !RelayClient.get().connected() || !anyoneNear()) return;
        lastSent = now;
        try {
            if (readback == null || readback.width != w || readback.height != h) {
                if (readback != null) readback.destroyBuffers();
                readback = new TextureTarget("Phone screen share", w, h, com.mojang.renderpearl.api.GpuFormat.RGBA8_UNORM, null);
            }
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(tex, readback.getColorTexture(), 0, 0, 0, 0, 0, w, h);
            busy = true;
            Screenshot.takeScreenshot(readback, image -> Images.WORKER.submit(() -> {
                try {
                    Images.Pixels px = ViewCapture.sample(image, SW, SH);
                    byte[] jpg = Images.jpeg(Images.fromPixels(px.argb(), px.w(), px.h()), 0.6f);
                    Minecraft.getInstance().execute(() -> RelayClient.get().send(RelayClient.msg("pscreen"), jpg));
                } catch (Exception ignored) {
                } finally {
                    image.close();
                    busy = false;
                }
            }));
        } catch (Throwable t) {
            busy = false;
        }
    }

    // ---------- sounds ----------

    /** let the players around hear one of your phone's sounds */
    public static void share(SoundEvent s, float pitch, float volume, String key) {
        if (!RelayClient.get().connected() || Minecraft.getInstance().level == null || !anyoneNear()) return;
        JsonObject o = RelayClient.msg("psound");
        o.addProperty("id", s.location().toString());
        o.addProperty("p", pitch);
        o.addProperty("v", volume);
        if (key != null) o.addProperty("k", key);
        RelayClient.get().send(o, null);
    }

    public static void shareStop(String key) {
        if (!RelayClient.get().connected()) return;
        JsonObject o = RelayClient.msg("psound_stop");
        o.addProperty("k", key);
        RelayClient.get().send(o, null);
    }

    public static void handle(Frames.Frame f) {
        switch (f.type()) {
            case "pscreen" -> {
                UUID who = UUID.fromString(f.str("uuid"));
                byte[] data = f.data();
                Images.WORKER.submit(() -> {
                    try {
                        Images.Pixels px = Images.pixels(Images.decode(data));
                        Minecraft.getInstance().execute(() -> {
                            Screen s = SCREENS.get(who);
                            DynImage img = s != null ? s.img : new DynImage("pscreen_" + who.toString().substring(0, 8), true);
                            img.set(px.argb(), px.w(), px.h());
                            SCREENS.put(who, new Screen(img, System.currentTimeMillis()));
                        });
                    } catch (Exception ignored) {}
                });
            }
            case "psound" -> Minecraft.getInstance().execute(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level == null || !Settings.get().sounds) return;
                Player p = mc.level.getPlayerByUUID(UUID.fromString(f.str("uuid")));
                if (p == null || p == mc.player) return;
                try {
                    SoundEvent ev = SoundEvent.createVariableRangeEvent(Identifier.parse(f.str("id")));
                    float vol = f.json().has("v") ? f.json().get("v").getAsFloat() : 1f;
                    float pitch = f.json().has("p") ? f.json().get("p").getAsFloat() : 1f;
                    // quieter than in your own hand, and it fades out over ~12 blocks
                    SoundInstance inst = new EntityBoundSoundInstance(ev, SoundSource.PLAYERS, Math.min(0.75f, vol * 0.75f), pitch, p, p.getRandom().nextLong());
                    String key = f.str("k");
                    if (key != null) {
                        SoundInstance old = PLAYING.remove(f.str("uuid") + key);
                        if (old != null) mc.getSoundManager().stop(old);
                        PLAYING.put(f.str("uuid") + key, inst);
                    }
                    mc.getSoundManager().play(inst);
                } catch (Exception ignored) {}
            });
            case "psound_stop" -> Minecraft.getInstance().execute(() -> {
                SoundInstance old = PLAYING.remove(f.str("uuid") + f.str("k"));
                if (old != null) Minecraft.getInstance().getSoundManager().stop(old);
            });
            case "disconnected" -> SCREENS.clear();
            default -> {}
        }
    }

    @SuppressWarnings("unused")
    private static boolean visible() { return Phone.get().visible(); }
}
