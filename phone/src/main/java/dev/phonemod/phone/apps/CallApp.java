package dev.phonemod.phone.apps;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.Phone;
import dev.phonemod.phone.call.CallManager;
import dev.phonemod.phone.media.DynImage;
import dev.phonemod.phone.ui.G;
import dev.phonemod.phone.ui.Theme;
import net.minecraft.resources.Identifier;

import java.util.UUID;

/** The in-call screen (voice and FaceTime). Not on the home screen. */
public final class CallApp extends BaseApp {
    public static final CallApp INSTANCE = new CallApp();

    private CallApp() { super("call", "Call"); }

    @Override public Identifier icon() { return Ids.of("textures/app/phone.png"); }
    // the status bar shows, except over their FaceTime picture
    @Override public boolean fullscreen() {
        CallManager cm = CallManager.get();
        return cm.state() == CallManager.State.ACTIVE && (cm.peerCam() || cm.group());
    }
    @Override public boolean lightStatusBar() { return true; }

    @Override
    protected void draw(G g, int mx, int my, float pt) {
        CallManager cm = CallManager.get();
        if (cm.peer() == null) { g.fill(0, 0, G.W, G.H, 0xFF101012); return; }
        UUID peer = UUID.fromString(cm.peer());

        boolean grid = cm.state() == CallManager.State.ACTIVE && cm.group();
        DynImage remote = !grid && cm.state() == CallManager.State.ACTIVE && cm.peerCam() ? cm.remoteVideo() : null;
        if (grid) {
            drawGrid(g, cm);
        } else if (remote != null) {
            if (cm.peerScreen()) {
                // their phone's screen: shown whole on black
                g.fill(0, 0, G.W, G.H, 0xFF000000);
                fit(g, remote, 0, 0, G.W, G.H);
            } else g.cover(remote.id, 0, 0, G.W, G.H, remote.width(), remote.height());
            g.fill(0, 0, G.W, 60, 0x55000000);
        } else {
            // dark, like the iPhone's call screen over a blurred lock screen
            for (int y = 0; y < G.H; y += 4) {
                float t = y / (float) G.H;
                g.fill(0, y, G.W, 4, lerp(0xFF2A2E37, 0xFF15171C, t));
            }
            // the picture breathes gently while it rings
            float pulse = cm.state() == CallManager.State.INCOMING || cm.state() == CallManager.State.OUTGOING
                ? 1f + 0.025f * (float) Math.sin(System.currentTimeMillis() / 260.0) : 1f;
            int sz = Math.round(76 * pulse);
            if (cm.state() == CallManager.State.ENDED) {
                // fades out a little as it closes
                float a = Math.min(1f, (System.currentTimeMillis() - cm.stateSince()) / 1800f);
                sz = Math.round(76 * (1f - 0.06f * a));
            }
            g.faceSquare(peer, cm.peerName(), G.W / 2 - sz / 2, 96 + (76 - sz) / 2, sz);
        }

        if (!grid) g.center(g.ellipsize(cm.title(), G.W - 40, 1.25f), G.W / 2f, 34, 0xFFFFFFFF, 1.25f);
        else g.center(g.ellipsize(cm.title(), G.W - 40, 0.8f), G.W / 2f, 26, 0xFFFFFFFF, 0.8f);
        g.center(statusText(cm), G.W / 2f, grid ? 38 : 52, 0xDDFFFFFF, 0.7f);
        if (cm.peerMuted() && cm.state() == CallManager.State.ACTIVE) g.center("muted", G.W / 2f, 50, 0xFFFF9F0A, 0.6f);
        String mic = cm.micProblem();
        if (mic != null && cm.state() == CallManager.State.ACTIVE) g.center(mic, G.W / 2f, 58, 0xFFFF6B6B, 0.6f);

        DynImage self = cm.state() == CallManager.State.ACTIVE || cm.state() == CallManager.State.OUTGOING ? cm.selfVideo() : null;
        if (cm.sharing()) {
            g.round(G.W - 58, 22, 50, 20, 6, 0xCCFF3B30);
            g.center("Sharing", G.W - 33, 25, 0xFFFFFFFF, 0.5f);
            g.center("screen", G.W - 33, 33, 0xFFFFFFFF, 0.45f);
        } else if (self != null) {
            g.round(G.W - 50, 22, 42, 74, 6, 0xFF000000);
            g.cover(self.id, G.W - 49, 23, 40, 72, self.width(), self.height());
        }

        if (cm.state() == CallManager.State.INCOMING) {
            circleButton(g, 42, G.H - 58, 23, Theme.RED, "decline", "Decline", cm::decline);
            circleButton(g, G.W - 42, G.H - 58, 23, Theme.GREEN, cm.video() ? "camera" : "accept", "Accept", cm::answer);
            return;
        }
        if (cm.state() == CallManager.State.ENDED) {
            return;
        }

        // share your phone's screen, and add people (Group FaceTime)
        if (cm.state() == CallManager.State.ACTIVE) {
            int py = G.H - 152;
            boolean sh = cm.sharing();
            g.round(12, py, 76, 18, 9, sh ? 0xFFFFFFFF : 0x4DFFFFFF);
            g.center(sh ? "Stop Sharing" : "Share Screen", 50, py + 5, sh ? 0xFF1C1C1E : 0xFFFFFFFF, 0.5f);
            hit(12, py, 76, 18, cm::toggleShare);
            g.round(G.W - 88, py, 76, 18, 9, adding ? 0xFFFFFFFF : 0x4DFFFFFF);
            g.center("+ Add People", G.W - 50, py + 5, adding ? 0xFF1C1C1E : 0xFFFFFFFF, 0.5f);
            hit(G.W - 88, py, 76, 18, () -> adding = !adding);
        } else adding = false;

        int y = G.H - 118;
        int[] xs = {22, 56, 90, 124, 158};
        toggle(g, xs[0], y, "mute", "mute", cm.muted(), cm::toggleMute);
        toggle(g, xs[1], y, "speaker", "speaker", cm.speaker(), cm::toggleSpeaker);
        toggle(g, xs[2], y, "camera", "camera", cm.camOn(), cm::toggleCamera);
        toggle(g, xs[3], y, "flip", "flip", cm.front(), cm::flip);
        toggle(g, xs[4], y, "message", "message", false, () -> {
            String p = cm.peer();
            Phone.get().open("messages");
            MessagesApp.INSTANCE.openThread(p);
        });
        circleButton(g, G.W / 2, G.H - 52, 18, Theme.RED, "end", "end", cm::hangUp);

        // volume: tap the speaker by the end button and a slider grows up out of it; drag it up and down
        int vx = G.W / 2 + 40, vy = G.H - 52;
        long now = System.currentTimeMillis();
        float t = Math.min(1f, (now - volumeAt) / 240f);
        float ve = volumeOpen ? 1 - (1 - t) * (1 - t) * (1 - t) : 1 - t * t;
        if (!volumeOpen && t >= 1f) ve = 0;
        if (ve > 0.01f) {
            int pw = 20, full = 96;
            int ph = Math.round(20 + (full - 20) * ve);
            int px = vx - pw / 2, py = vy + 10 - ph;
            g.round(px - 1, py - 1, pw + 2, ph + 2, 11, 0x66FFFFFF);
            g.round(px, py, pw, ph, 10, 0xF02C2C2E);
            float v = dev.phonemod.phone.data.Settings.get().callVolume;
            float f = (v - MIN_V) / (MAX_V - MIN_V);
            int fh = Math.round((ph - 4) * f);
            if (fh > 0) g.round(px + 2, py + ph - 2 - fh, pw - 4, fh, 8, (Math.round(255 * ve) << 24) | 0xFFFFFF);
            if (ve > 0.8f) g.center(Math.round(v * 100) + "%", vx, py - 9, 0xDDFFFFFF, 0.5f);
            sliderX = px; sliderW = pw; sliderY = py + 2; sliderH = ph - 4;
            if (volumeOpen) hit(px, py, pw, ph, () -> {});
        } else {
            sliderH = 0;
        }
        g.circle(vx, vy, 10, volumeOpen ? 0xFFFFFFFF : 0x55FFFFFF);
        g.image(Ids.of("textures/ui/speaker.png"), vx - 6, vy - 6, 12, 12, 64, 64, volumeOpen ? 0xFF000000 : 0xFFFFFFFF);
        hit(vx - 12, vy - 12, 24, 24, () -> { volumeOpen = !volumeOpen; volumeAt = System.currentTimeMillis(); });
        if (adding) drawAdd(g, cm);
    }

    private boolean adding;

    /** pick contacts to ring into the call */
    private void drawAdd(G g, CallManager cm) {
        hits.clear();
        g.fill(0, 0, G.W, G.H, 0xAA000000);
        hit(0, 0, G.W, G.H, () -> adding = false);
        java.util.Set<String> inCall = new java.util.HashSet<>();
        for (CallManager.Peer p : cm.peers()) inCall.add(p.uuid);
        java.util.List<dev.phonemod.phone.data.PhoneData.Person> list = new java.util.ArrayList<>();
        for (var c : dev.phonemod.phone.data.PhoneData.get().contacts.values()) if (!inCall.contains(c.uuid)) list.add(c);
        int h = Math.min(G.H - 80, 40 + Math.max(1, list.size()) * 26);
        int y0 = G.H - h - 10;
        g.round(8, y0, G.W - 16, h, 14, 0xF02C2C2E);
        hit(8, y0, G.W - 16, h, () -> {});
        g.center("Add to call", G.W / 2f, y0 + 9, 0xFFFFFFFF, 0.7f);
        int y = y0 + 26;
        if (list.isEmpty()) g.center("Everyone in your contacts is here.", G.W / 2f, y + 6, 0xAAFFFFFF, 0.5f);
        for (var c : list) {
            if (y > y0 + h - 24) break;
            g.face(c.id(), c.name, 16, y + 2, 18);
            g.text(g.ellipsize(c.name, G.W - 100, 0.65f), 40, y + 7, 0xFFFFFFFF, 0.65f);
            g.round(G.W - 56, y + 3, 40, 15, 7, Theme.GREEN);
            g.center("Ring", G.W - 36, y + 7, 0xFFFFFFFF, 0.5f);
            final var fc = c;
            hit(8, y, G.W - 16, 24, () -> { cm.addPerson(fc.uuid, fc.name); adding = false; });
            y += 26;
        }
    }

    /** Group FaceTime: everyone in tiles (video, or their face), ringing people dimmed */
    private void drawGrid(G g, CallManager cm) {
        g.fill(0, 0, G.W, G.H, 0xFF101012);
        java.util.List<CallManager.Peer> ps = cm.peers();
        int n = ps.size();
        int top = 48, bottom = G.H - 160, gap = 4;
        int cols = n <= 2 ? 1 : 2, rows = (n + cols - 1) / cols;
        int tw = (G.W - 12 - gap * (cols - 1)) / cols, th = (bottom - top - gap * (rows - 1)) / rows;
        for (int i = 0; i < n; i++) {
            CallManager.Peer p = ps.get(i);
            int x = 6 + (i % cols) * (tw + gap), y = top + (i / cols) * (th + gap);
            // the last one alone on its row sits in the middle
            if (cols == 2 && i == n - 1 && n % 2 == 1) x = (G.W - tw) / 2;
            g.round(x, y, tw, th, 10, 0xFF2A2E37);
            DynImage v = p.video();
            if (v != null) {
                g.clip(x, y, tw, th);
                if (p.screen) fit(g, v, x, y, tw, th); else g.cover(v.id, x, y, tw, th, v.width(), v.height());
                g.unclip();
            } else {
                int fs = Math.min(40, Math.min(tw, th) - 30);
                try { g.faceSquare(UUID.fromString(p.uuid), p.name, x + tw / 2 - fs / 2, y + th / 2 - fs / 2 - 6, fs); } catch (Exception ignored) {}
            }
            g.fill(x, y + th - 13, tw, 13, 0x66000000);
            g.text(g.ellipsize(p.name, tw - 30, 0.5f), x + 5, y + th - 10, 0xFFFFFFFF, 0.5f);
            if (p.muted) g.right("muted", x + tw - 5, y + th - 10, 0xFFFF9F0A, 0.45f);
            if (p.ringing) {
                g.fill(x, y, tw, th, 0x88000000);
                g.center("Ringing...", x + tw / 2f, y + th / 2f - 3, 0xDDFFFFFF, 0.55f);
            }
        }
    }

    /** the whole picture inside the box (black bars), for shared screens */
    private static void fit(G g, DynImage img, int x, int y, int w, int h) {
        float k = Math.min(w / (float) img.width(), h / (float) img.height());
        float iw = img.width() * k, ih = img.height() * k;
        g.image(img.id, x + (w - iw) / 2f, y + (h - ih) / 2f, iw, ih, img.width(), img.height());
    }

    private static final float MIN_V = 0.2f, MAX_V = 3f;
    private boolean volumeOpen, dragging;
    private long volumeAt;
    private int sliderX, sliderW, sliderY, sliderH;

    private void setVolumeAt(double y) {
        if (sliderH <= 0) return;
        float f = (float) Math.max(0, Math.min(1, (sliderY + sliderH - y) / sliderH));
        dev.phonemod.phone.data.Settings.get().callVolume = Math.round((MIN_V + f * (MAX_V - MIN_V)) * 20) / 20f;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (volumeOpen && sliderH > 0 && x > sliderX - 6 && x < sliderX + sliderW + 6 && y > sliderY - 6 && y < sliderY + sliderH + 6) {
            dragging = true;
            setVolumeAt(y);
            return true;
        }
        if (volumeOpen) {
            // a tap anywhere else (not on the speaker) folds it away
            int vx = G.W / 2 + 40, vy = G.H - 52;
            if (Math.abs(x - vx) > 12 || Math.abs(y - vy) > 12) { volumeOpen = false; volumeAt = System.currentTimeMillis(); }
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseDragged(double x, double y, double dx, double dy) {
        if (dragging) { setVolumeAt(y); return true; }
        return super.mouseDragged(x, y, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (dragging) {
            dragging = false;
            dev.phonemod.phone.data.Settings.get().save();
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    private String statusText(CallManager cm) {
        return switch (cm.state()) {
            case OUTGOING -> cm.video() ? "FaceTime Video..." : "calling...";
            case INCOMING -> cm.video() ? "FaceTime Video" : "Phone Call";
            case ACTIVE -> cm.durationText();
            case ENDED -> cm.endText() == null || cm.endText().equals("Call ended") ? "Call Ended" : cm.endText();
            default -> "";
        };
    }

    private void toggle(G g, int cx, int cy, String icon, String label, boolean on, Runnable r) {
        // frosted circles like FaceTime; white with a dark icon when switched on
        g.circle(cx, cy, 13, on ? 0xFFFFFFFF : 0x4DFFFFFF);
        g.image(Ids.of("textures/ui/" + icon + ".png"), cx - 7, cy - 7, 14, 14, 64, 64, on ? 0xFF1C1C1E : 0xFFFFFFFF);
        g.center(label, cx, cy + 16, 0xDDFFFFFF, 0.5f);
        hit(cx - 14, cy - 14, 28, 34, r);
    }

    private void circleButton(G g, int cx, int cy, int r, int color, String icon, String label, Runnable run) {
        g.circle(cx, cy, r, color);
        g.image(Ids.of("textures/ui/" + icon + ".png"), cx - r * 0.6f, cy - r * 0.6f, r * 1.2f, r * 1.2f, 64, 64);
        g.center(label, cx, cy + r + 3, 0xDDFFFFFF, 0.55f);
        hit(cx - r, cy - r, r * 2, r * 2 + 10, run);
    }

    private static int lerp(int a, int b, float t) {
        int ar = a >> 16 & 255, ag = a >> 8 & 255, ab = a & 255;
        int br = b >> 16 & 255, bg = b >> 8 & 255, bb = b & 255;
        return 0xFF000000 | (int) (ar + (br - ar) * t) << 16 | (int) (ag + (bg - ag) * t) << 8 | (int) (ab + (bb - ab) * t);
    }

    @Override
    public boolean back() {
        // leaving the call screen keeps the call going (island shows the timer)
        return false;
    }
}
