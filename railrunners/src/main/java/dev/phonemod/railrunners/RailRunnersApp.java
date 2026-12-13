package dev.phonemod.railrunners;

import dev.phonemod.phone.Phone;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.api.PhoneApi;
import dev.phonemod.phone.data.Json;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.media.Skins;
import dev.phonemod.phone.ui.G;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

import java.nio.file.Path;

public final class RailRunnersApp extends App {
    private static final class Save {
        long best;
        int diamonds;
        int keys = 2;
    }

    private final Game game;
    private final DynImage frame = new DynImage("railrunners");
    private long lastNanos;
    private double pressX, pressY;
    private boolean pressed, swiped;
    private final Path saveFile = Json.dir().resolve("railrunners.json");
    private final Save save;

    public RailRunnersApp() {
        game = new Game(G.W * 3 / 2, G.H * 3 / 2, new Game.Sounds() {
            public void coin() { Phone.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4f + (float) Math.random() * 0.2f, 0.35f); }
            public void jump() { Phone.playSound(dev.phonemod.phone.Sounds.TAP, 0.7f, 0.5f); }
            public void crash() { Phone.playSound(SoundEvents.ANVIL_LAND, 1.2f, 0.5f); persist(); }
            public void stumble() { Phone.playSound(SoundEvents.SHIELD_BLOCK.value(), 1.0f, 0.5f); }
            public void key() { Phone.playSound(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.8f, 0.6f); }
        });
        save = Json.read(saveFile, Save.class, new Save());
        game.best = save.best;
        game.totalCoins = save.diamonds;
        game.keys = save.keys;
    }

    private void persist() {
        save.best = Math.max(save.best, game.best);
        save.diamonds = game.totalCoins;
        save.keys = game.keys;
        Json.writeAsync(saveFile, save);
    }

    @Override public String id() { return "railrunners"; }
    @Override public String name() { return "Rail Runners"; }
    @Override public Identifier icon() { return Identifier.fromNamespaceAndPath("railrunners", "textures/icon.png"); }
    @Override public String developer() { return "Rail Runners Studio"; }
    @Override public String description() {
        return "Dash down the tracks, dodge trains, jump barriers and grab diamonds before the zombie catches you. "
            + "Arrow keys or swipe.";
    }
    @Override public boolean fullscreen() { return true; }
    @Override public boolean lightStatusBar() { return true; }

    @Override
    public void onClose() {
        if (game.state == Game.State.RUNNING) game.togglePause();
        persist();
    }

    // ---------- controls ----------

    @Override public boolean wantsHeldKeys() { return true; }

    @Override
    public void heldKey(int key) { keyPressed(key, 0); }

    @Override
    public boolean keyPressed(int key, int mods) {
        switch (key) {
            case com.mojang.blaze3d.platform.InputConstants.KEY_LEFT, com.mojang.blaze3d.platform.InputConstants.KEY_A -> game.left();
            case com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT, com.mojang.blaze3d.platform.InputConstants.KEY_D -> game.right();
            case com.mojang.blaze3d.platform.InputConstants.KEY_UP, com.mojang.blaze3d.platform.InputConstants.KEY_W, com.mojang.blaze3d.platform.InputConstants.KEY_SPACE -> {
                if (game.state == Game.State.OVER) game.start();
                else if (game.state == Game.State.PAUSED) game.togglePause();
                else game.up();
            }
            case com.mojang.blaze3d.platform.InputConstants.KEY_DOWN, com.mojang.blaze3d.platform.InputConstants.KEY_S -> game.down();
            case com.mojang.blaze3d.platform.InputConstants.KEY_P -> game.togglePause();
            case com.mojang.blaze3d.platform.InputConstants.KEY_RETURN -> {
                if (game.state == Game.State.REVIVE) game.revive();
                else if (game.state == Game.State.OVER || game.state == Game.State.READY) game.start();
            }
            default -> { return false; }
        }
        return true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        pressX = x; pressY = y; pressed = true; swiped = false;
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (!pressed || swiped) return true;
        double ddx = x - pressX, ddy = y - pressY;
        if (Math.abs(ddx) > 14 || Math.abs(ddy) > 14) {
            swiped = true;
            if (Math.abs(ddx) > Math.abs(ddy)) { if (ddx < 0) game.left(); else game.right(); }
            else { if (ddy < 0) game.up(); else game.down(); }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (!pressed) return true;
        pressed = false;
        if (!swiped) tap(x, y);
        return true;
    }

    private void tap(double x, double y) {
        switch (game.state) {
            case READY -> game.start();
            case RUNNING -> { if (G.in(x, y, 4, 4, 22, 20)) game.togglePause(); }
            case PAUSED -> {
                if (G.in(x, y, G.W / 2 - 50, G.H / 2 + 22, 100, 20)) { game.state = Game.State.OVER; game.giveUp(); }
                else game.togglePause();
            }
            case REVIVE -> {
                if (G.in(x, y, G.W / 2 - 50, G.H / 2 - 10, 100, 28)) game.revive();
                else if (y > G.H / 2 + 30) game.giveUp();
            }
            case OVER -> { if (game.stateTime > 0.5f) game.start(); }
            default -> {}
        }
    }

    // ---------- drawing ----------

    @Override
    public void render(G g, int mx, int my, float pt) {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0 : Math.min(0.05f, (now - lastNanos) / 1e9f);
        lastNanos = now;

        Skins.Skin skin = Skins.get(PhoneApi.me());
        if (skin != null) { game.skin = skin.pixels; game.slim = skin.slim; }

        // fixed steps keep the physics steady whatever the frame rate
        while (dt > 0) {
            float step = Math.min(dt, 1 / 60f);
            game.update(step);
            dt -= step;
        }
        if (game.state == Game.State.OVER && save.best < game.best) persist();
        game.render();
        frame.set(game.r.color, game.r.w, game.r.h);
        g.image(frame.id, 0, 0, G.W, G.H, game.r.w, game.r.h);
        hud(g);
    }

    private void hud(G g) {
        int white = 0xFFFFFFFF;
        switch (game.state) {
            case READY -> {
                g.fill(0, 0, G.W, G.H, 0x40000000);
                g.center("RAIL", G.W / 2f + 1, 61, 0xFF7A3F00, 3f);
                g.center("RAIL", G.W / 2f, 60, 0xFFFFD21F, 3f);
                g.center("RUNNERS", G.W / 2f + 1, 87, 0xFF7A3F00, 2.2f);
                g.center("RUNNERS", G.W / 2f, 86, 0xFF4FC3FF, 2.2f);
                g.center("Best " + game.best, G.W / 2f, 120, white, 0.8f);
                diamondsBadge(g, G.W / 2 - 34, 134, game.totalCoins);
                keyBadge(g, G.W / 2 + 4, 134, game.keys);
                if ((System.currentTimeMillis() / 500) % 2 == 0) g.center("Tap or press Up to run", G.W / 2f, G.H - 70, white, 0.75f);
                g.center("Left/Right: switch lanes", G.W / 2f, G.H - 52, 0xCCFFFFFF, 0.55f);
                g.center("Up: jump   Down: roll", G.W / 2f, G.H - 44, 0xCCFFFFFF, 0.55f);
                return;
            }
            default -> {}
        }

        // top bar: pause, score, diamonds, multiplier
        g.round(5, 6, 18, 16, 4, 0x99000000);
        g.fill(10, 10, 2, 8, white);
        g.fill(15, 10, 2, 8, white);
        String score = String.format("%06d", Math.min(999999, game.score));
        g.round(G.W / 2 - 34, 6, 68, 16, 4, 0x99000000);
        g.center(score, G.W / 2f, 9.5f, white, 0.95f);
        diamondsBadge(g, G.W - 62, 6, game.coins);
        g.round(G.W - 22, 6, 18, 16, 4, 0xCC1E88E5);
        g.center("x" + game.multiplier, G.W - 13, 10, white, 0.75f);

        switch (game.state) {
            case PAUSED -> {
                g.fill(0, 0, G.W, G.H, 0x88000000);
                g.center("Paused", G.W / 2f, G.H / 2f - 30, white, 1.6f);
                g.center("Tap to resume", G.W / 2f, G.H / 2f, 0xDDFFFFFF, 0.75f);
                g.round(G.W / 2 - 50, G.H / 2 + 22, 100, 20, 6, 0xFFD4202A);
                g.center("End run", G.W / 2f, G.H / 2f + 28, white, 0.8f);
            }
            case REVIVE -> {
                g.fill(0, 0, G.W, G.H, 0x99000000);
                g.center("Revive?", G.W / 2f, G.H / 2f - 46, white, 1.5f);
                int cost = game.reviveCost();
                boolean can = game.keys >= cost;
                g.round(G.W / 2 - 50, G.H / 2 - 10, 100, 28, 8, can ? 0xFFFFC107 : 0xFF666666);
                g.center("Use " + cost + " key" + (cost > 1 ? "s" : ""), G.W / 2f, G.H / 2f - 1, 0xFF3A2500, 0.9f);
                g.center("You have " + game.keys, G.W / 2f, G.H / 2f + 24, 0xDDFFFFFF, 0.6f);
                float left = Math.max(0, 5f - game.stateTime);
                g.round(G.W / 2 - 50, G.H / 2 + 34, (int) (100 * left / 5f), 3, 1, white);
                g.center("Skip", G.W / 2f, G.H / 2f + 46, 0xCCFFFFFF, 0.7f);
            }
            case OVER -> {
                g.fill(0, 0, G.W, G.H, 0xAA000000);
                g.center("Game Over", G.W / 2f, 90, white, 1.6f);
                g.center("Score", G.W / 2f, 124, 0xBBFFFFFF, 0.7f);
                g.center(String.valueOf(game.score), G.W / 2f, 134, 0xFFFFD21F, 1.6f);
                boolean record = game.score >= game.best && game.score > 0;
                g.center(record ? "New best!" : "Best " + game.best, G.W / 2f, 160, record ? 0xFF4FC3FF : 0xBBFFFFFF, 0.75f);
                diamondsBadge(g, G.W / 2 - 34, 178, game.coins);
                keyBadge(g, G.W / 2 + 4, 178, game.keys);
                if (game.stateTime > 0.5f) g.center("Tap to play again", G.W / 2f, G.H - 70, white, 0.8f);
            }
            default -> {}
        }
    }

    private void diamondsBadge(G g, int x, int y, int n) {
        g.round(x, y, 38, 16, 4, 0x99000000);
        drawSprite(g, Sprites.DIAMOND, x + 3, y + 3, 10);
        g.text(String.valueOf(n), x + 16, y + 5, 0xFFFFFFFF, 0.7f);
    }

    private void keyBadge(G g, int x, int y, int n) {
        g.round(x, y, 30, 16, 4, 0x99000000);
        drawSprite(g, Sprites.KEY, x + 3, y + 3, 10);
        g.text(String.valueOf(n), x + 16, y + 5, 0xFFFFFFFF, 0.7f);
    }

    private static void drawSprite(G g, int[] px, int x, int y, int n) {
        for (int i = 0; i < n * n; i++) {
            int c = px[i];
            if ((c >>> 24) < 128) continue;
            g.fill(x + i % n, y + i / n, 1, 1, c);
        }
    }

    @SuppressWarnings("unused")
    private static Minecraft mc() { return Minecraft.getInstance(); }
}
