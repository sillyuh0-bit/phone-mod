package dev.phonemod.phone.ui;

import dev.phonemod.phone.Phone;
import dev.phonemod.phone.PhoneMod;
import dev.phonemod.phone.api.App;
import dev.phonemod.phone.render.PhoneHand;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Open while you're using the phone: gives you a cursor and keyboard. The world keeps going behind it. */
public final class PhoneScreen extends Screen {
    private double pressX, pressY;
    private boolean pressOnBar, dragged;

    public PhoneScreen() {
        super(Component.literal("Phone"));
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractBackground(GuiGraphicsExtractor g) {
        // no dimming or blur: you look at the phone over the world
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        // 26.4: the mouse and frame time aren't passed in any more
        var win = minecraft.getWindow();
        int mouseX = (int) minecraft.mouseHandler.getScaledXPos(win), mouseY = (int) minecraft.mouseHandler.getScaledYPos(win);
        var dt = dev.phonemod.phone.render.PhoneScreenTexture.delta;
        float partialTick = dt == null ? 1f : dt.getGameTimeDeltaPartialTick(false);
        if (minecraft.level == null) {
            // no world (menus): there's no hand to hold it, so show the screen flat in the middle
            float k = height * 0.9f / G.H;
            float x0 = (width - G.W * k) / 2f, y0 = (height - G.H * k) / 2f;
            PhoneHand.corners = new float[][]{{x0, y0}, {x0 + G.W * k, y0}, {x0 + G.W * k, y0 + G.H * k}, {x0, y0 + G.H * k}};
            double[] p = PhoneHand.toPhone(mouseX, mouseY);
            var pose = g.pose();
            pose.pushMatrix();
            pose.translate(x0, y0);
            PhoneRenderer.renderScreen(g, k, p == null ? -1 : (int) p[0], p == null ? -1 : (int) p[1], partialTick);
            pose.popMatrix();
            return;
        }
        double[] p = PhoneHand.toPhone(mouseX, mouseY);
        PhoneHand.mouseX = p == null ? -1 : (int) Math.floor(p[0]);
        PhoneHand.mouseY = p == null ? -1 : (int) Math.floor(p[1]);
        // a second cursor drawn by the game, for when the normal one goes missing (toggle with its key)
        if (dev.phonemod.phone.data.Settings.get().secondCursor) {
            double ms = minecraft.getWindow().getGuiScale();
            float size = (float) (22 / ms);
            g.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, dev.phonemod.phone.Ids.of("textures/ui/cursor.png"),
                mouseX, mouseY, 0, 0, Math.max(4, Math.round(size)), Math.max(4, Math.round(size)), 64, 64, 64, 64);
        }
    }

    private static double[] phone(double x, double y) {
        double[] p = PhoneHand.toPhone(x, y);
        return p == null ? new double[]{-1000, -1000} : p;
    }

    /** phone units per GUI pixel, along the top edge of the screen */
    private static double unitsPerPixel() {
        float[][] c = PhoneHand.corners;
        if (c == null) return 1;
        double len = Math.hypot(c[1][0] - c[0][0], c[1][1] - c[0][1]);
        return len < 1 ? 1 : G.W / len;
    }

    @Override
    public void removed() {
        PhoneHand.mouseX = PhoneHand.mouseY = -1;
        Phone.get().unfocused();
    }

    @Override
    public void onClose() {
        Phone.get().unfocused();
        super.onClose();
    }

    private App app() { return Phone.get().current(); }

    /** true while a mouse button is held (the pointer shrinks a little) */
    public static boolean mouseDown;
    private Phone.Banner heldBanner;

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        mouseDown = true;
        double[] pp = phone(e.x(), e.y());
        double px = pp[0], py = pp[1];
        pressX = px;
        pressY = py;
        dragged = false;
        if (!PhoneHand.over(e.x(), e.y())) {
            onClose();
            return true;
        }
        if (e.button() == 1) { Phone.get().back(); return true; }
        if (e.button() == 3) { Phone.get().back(); return true; }
        // the island shows a call that's still going: tap it to get back to the call
        dev.phonemod.phone.call.CallManager cm = dev.phonemod.phone.call.CallManager.get();
        if (cm.busy() && Phone.get().current() != dev.phonemod.phone.apps.CallApp.INSTANCE && !Phone.get().locked()
            && py >= 2 && py <= 22 && px > G.W / 2f - 46 && px < G.W / 2f + 46) {
            Phone.get().open(dev.phonemod.phone.apps.CallApp.INSTANCE);
            return true;
        }
        if (dev.phonemod.phone.media.PhoneCapture.tapThumb(px, py)) return true;
        Phone.Banner b = PhoneRenderer.bannerAt(px, py);
        if (b != null) {
            // held: drag it up or sideways to clear it, or let go to open it
            heldBanner = b;
            b.held = true;
            b.dragX = b.dragY = 0;
            return true;
        }
        if (!Switcher.isOpen() && ControlCenter.mouseClicked(px, py)) return true;
        pressOnBar = py >= G.H - 14 && px > G.W / 2f - 50 && px < G.W / 2f + 50;
        if (pressOnBar) return true;
        if (Switcher.isOpen()) { Switcher.mouseClicked(px, py); return true; }
        app().mouseClicked(px, py, e.button());
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        double[] pp = phone(e.x(), e.y());
        double px = pp[0], py = pp[1];
        if (Math.abs(px - pressX) + Math.abs(py - pressY) > 4) dragged = true;
        if (heldBanner != null) {
            heldBanner.dragX = (float) (px - pressX);
            heldBanner.dragY = (float) (py - pressY);
            return true;
        }
        if (ControlCenter.mouseDragged(px, py)) return true;
        if (pressOnBar) return true;
        if (Switcher.isOpen()) { Switcher.mouseDragged(px, py); return true; }
        double u = unitsPerPixel();
        app().mouseDragged(px, py, dx * u, dy * u);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        mouseDown = false;
        double[] pp = phone(e.x(), e.y());
        double px = pp[0], py = pp[1];
        if (heldBanner != null) {
            Phone.Banner b = heldBanner;
            heldBanner = null;
            b.held = false;
            if (b.dragY < -12) b.fling(2);
            else if (Math.abs(b.dragX) > 45) b.fling(b.dragX < 0 ? -1 : 1);
            else if (!dragged) { Phone.get().dismissBanner(b); if (b.onClick != null) b.onClick.run(); }
            else b.dragX = b.dragY = 0; // not far enough: it springs back
            return true;
        }
        if (ControlCenter.mouseReleased(px, py)) return true;
        if (pressOnBar) {
            pressOnBar = false;
            // swipe up on the home bar: the app switcher; a tap goes home (and unlocks)
            if (Switcher.isOpen()) Switcher.close(null);
            else if (dragged && py < pressY - 20 && !Phone.get().locked()) { if (!Switcher.show()) homeGesture(); }
            else if (!dragged || py < pressY - 20) homeGesture();
            return true;
        }
        if (Switcher.isOpen()) { Switcher.mouseReleased(px, py); return true; }
        app().mouseReleased(px, py, e.button());
        return true;
    }

    private void homeGesture() {
        Phone p = Phone.get();
        if (p.locked()) p.unlock();
        else p.goHome();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        double[] pp = phone(x, y);
        app().mouseScrolled(pp[0], pp[1], scrollY);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        int key = e.key();
        if (PhoneMod.LANDSCAPE_KEY.matches(e) && !app().typing()) {
            Phone.get().toggleLandscape();
            return true;
        }
        if (PhoneMod.SHOT_KEY.matches(e)) { dev.phonemod.phone.media.PhoneCapture.screenshot(0); return true; }
        if (PhoneMod.RECORD_KEY.matches(e)) { dev.phonemod.phone.media.PhoneCapture.toggleRecording(); return true; }
        if (PhoneMod.POINTER_KEY.matches(e)) {
            var st = dev.phonemod.phone.data.Settings.get();
            st.secondCursor = !st.secondCursor;
            st.save();
            return true;
        }
        App app = app();
        if (app.typing()) {
            if (app.keyPressed(key, e.modifiers())) return true;
            if (key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) { onClose(); return true; }
            return true;
        }
        if (app.keyPressed(key, e.modifiers())) return true;
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) { onClose(); return true; }
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE) { Phone.get().back(); return true; }
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_HOME || key == com.mojang.blaze3d.platform.InputConstants.KEY_H) { homeGesture(); return true; }
        if (PhoneMod.PHONE_KEY.matches(e)) {
            Phone.get().putAway();
            return true;
        }
        if (PhoneMod.USE_KEY.matches(e)) {
            // J while the cursor is out in the hand: raise it; while raised: lower it
            if (Phone.get().mode() == Phone.Mode.HELD) Phone.get().focus(); else onClose();
            return true;
        }
        if (PhoneMod.CURSOR_KEY.matches(e)) { onClose(); return true; }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        int cp = e.codepoint();
        if (Character.isBmpCodePoint(cp)) app().charTyped((char) cp);
        return true;
    }
}
