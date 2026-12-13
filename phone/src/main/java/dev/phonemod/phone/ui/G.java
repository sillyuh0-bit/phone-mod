package dev.phonemod.phone.ui;

import dev.phonemod.phone.Ids;
import dev.phonemod.phone.media.Skins;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Drawing helper in "phone units". The phone screen is {@link #W} x {@link #H} units;
 * the caller sets up the pose so that unit (0,0) is the top-left of the screen.
 * Text uses the Inter font (smooth, not the pixel font) and draws emoji inline.
 * Rounded shapes use an anti-aliased circle texture, so edges stay smooth at any size.
 */
public final class G {
    /** the phone screen in portrait (the physical screen's shape) */
    public static final int PW = 180, PH = 380;
    /** the screen as apps see it right now: 180 x 380, or 380 x 180 in landscape */
    public static int W = PW;
    public static int H = PH;

    /** switch the app layout between portrait and landscape */
    public static void layout(boolean landscape) {
        W = landscape ? PH : PW;
        H = landscape ? PW : PH;
    }

    private static final Identifier CIRCLE = Ids.of("textures/ui/circle.png");
    private static final Identifier MASK = Ids.of("textures/ui/corner_mask.png");
    /** the font comes in several sharpness levels; we pick the one closest to 1:1 on screen */
    private static final int[] OVERSAMPLE = {2, 3, 4, 5, 6, 8};
    private static final Style[] TEXT = new Style[OVERSAMPLE.length], BOLD = new Style[OVERSAMPLE.length];
    static {
        for (int i = 0; i < OVERSAMPLE.length; i++) {
            // the phone's text is in Minecraft's own font (bold where it used to be semibold)
            TEXT[i] = Style.EMPTY;
            BOLD[i] = Style.EMPTY.withBold(true);
        }
    }
    /** index into OVERSAMPLE for the text being drawn right now */
    private int sharp = 3;
    /** emoji box size and advance relative to the text size */
    private static final float EMOJI = 9.5f, EMOJI_ADV = 10.5f;

    public final GuiGraphicsExtractor g;
    public final Font font;
    /** how many GUI pixels one phone unit is */
    public final float scale;

    public G(GuiGraphicsExtractor g, float scale) {
        this.g = g;
        this.font = Minecraft.getInstance().font;
        this.scale = scale;
    }

    // ---------- shapes ----------

    public void fill(int x, int y, int w, int h, int argb) {
        if (w <= 0 || h <= 0) return;
        g.fill(x, y, x + w, y + h, argb);
    }

    /** rounded rectangle with smooth (anti-aliased) corners */
    public void round(int x, int y, int w, int h, int r, int argb) {
        if (w <= 0 || h <= 0) return;
        r = Math.min(r, Math.min(w, h) / 2);
        if (r <= 0) { fill(x, y, w, h, argb); return; }
        corner(x, y, r, 0, 0, argb);
        corner(x + w - r, y, r, 128, 0, argb);
        corner(x, y + h - r, r, 0, 128, argb);
        corner(x + w - r, y + h - r, r, 128, 128, argb);
        g.fill(x + r, y, x + w - r, y + h, argb);
        g.fill(x, y + r, x + r, y + h - r, argb);
        g.fill(x + w - r, y + r, x + w, y + h - r, argb);
    }

    /** paints argb just outside the rounded corners of the rect, rounding off whatever is under it */
    public void roundCorners(float x, float y, float w, float h, float r, int argb) {
        var pose = g.pose();
        float[][] at = {{x, y, 0, 0}, {x + w - r, y, 128, 0}, {x, y + h - r, 0, 128}, {x + w - r, y + h - r, 128, 128}};
        for (float[] c : at) {
            pose.pushMatrix();
            pose.translate(c[0], c[1]);
            pose.scale(r / 128f, r / 128f);
            g.blit(RenderPipelines.GUI_TEXTURED, MASK, 0, 0, c[2], c[3], 128, 128, 128, 128, 256, 256, argb);
            pose.popMatrix();
        }
    }

    private void corner(int x, int y, int r, int u, int v, int argb) {
        g.blit(RenderPipelines.GUI_TEXTURED, CIRCLE, x, y, (float) u, (float) v, r, r, 128, 128, 256, 256, argb);
    }

    public void circle(int cx, int cy, int r, int argb) {
        if (r <= 0) return;
        g.blit(RenderPipelines.GUI_TEXTURED, CIRCLE, cx - r, cy - r, 0f, 0f, r * 2, r * 2, 256, 256, 256, 256, argb);
    }

    public void hline(int x, int y, int w, int argb) { fill(x, y, w, 1, argb); }

    // ---------- text ----------

    private Component run(String s, boolean bold) {
        return Component.literal(s).withStyle(bold ? BOLD[sharp] : TEXT[sharp]);
    }

    /** real screen pixels per text unit, for picking the font sharpness */
    private void pickSharpness(float size) {
        double px = scale * size * Minecraft.getInstance().getWindow().getGuiScale();
        int best = 0;
        for (int i = 1; i < OVERSAMPLE.length; i++) if (Math.abs(OVERSAMPLE[i] - px) < Math.abs(OVERSAMPLE[best] - px)) best = i;
        sharp = best;
    }

    /** width at size 1 */
    public int textWidth(String s) { return (int) Math.ceil(width(s, 1f, false)); }

    public float width(String s, float size) { return width(s, size, size >= 1.2f); }

    public float width(String s, float size, boolean bold) {
        float w = 0;
        StringBuilder runText = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Emoji.isJoiner(cp)) continue;
            Emoji.Entry e = cp > 0xFF ? Emoji.get(cp) : null;
            if (e != null) {
                if (!runText.isEmpty()) { w += font.width(run(runText.toString(), bold)); runText.setLength(0); }
                w += EMOJI_ADV;
            } else {
                runText.appendCodePoint(cp);
            }
        }
        if (!runText.isEmpty()) w += font.width(run(runText.toString(), bold));
        return w * size;
    }

    public void text(String s, int x, int y, int argb) { text(s, (float) x, (float) y, argb, 1f); }

    /** text at a size (1 = normal); sizes from 1.2 up use the semibold face */
    public void text(String s, float x, float y, int argb, float size) {
        draw(s, x, y, argb, size, size >= 1.2f);
    }

    public void bold(String s, float x, float y, int argb, float size) { draw(s, x, y, argb, size, true); }

    private void draw(String s, float x, float y, int argb, float size, boolean bold) {
        pickSharpness(size);
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(size, size);
        float cx = 0;
        StringBuilder runText = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Emoji.isJoiner(cp)) continue;
            Emoji.Entry e = cp > 0xFF ? Emoji.get(cp) : null;
            if (e != null) {
                if (!runText.isEmpty()) cx += drawRun(runText, cx, argb, bold);
                Emoji.draw(this, e, cx + 0.5f, -1.2f, EMOJI);
                cx += EMOJI_ADV;
            } else {
                runText.appendCodePoint(cp);
            }
        }
        if (!runText.isEmpty()) drawRun(runText, cx, argb, bold);
        pose.popMatrix();
    }

    private float drawRun(StringBuilder sb, float cx, int argb, boolean bold) {
        Component c = run(sb.toString(), bold);
        sb.setLength(0);
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(cx, 0);
        g.drawString(font, c, 0, 0, argb, false);
        pose.popMatrix();
        return font.width(c);
    }

    // ---------- the lock screen clock's fonts ----------

    public static final String[] CLOCK_FONTS = {"classic", "thin", "light", "heavy", "condensed", "serif", "pixel"};
    public static final String[] CLOCK_FONT_NAMES = {"Classic", "Thin", "Light", "Heavy", "Tall", "Serif", "Pixel"};
    private static final Style[] CLOCK = new Style[CLOCK_FONTS.length];
    static {
        for (int i = 0; i < CLOCK_FONTS.length; i++)
            CLOCK[i] = CLOCK_FONTS[i].equals("pixel") ? Style.EMPTY
                : CLOCK_FONTS[i].equals("classic") ? Style.EMPTY.withBold(true)
                : Style.EMPTY.withFont(new FontDescription.Resource(Ids.of("clock_" + CLOCK_FONTS[i])));
    }

    private static Component clockRun(String s, int font) {
        return Component.literal(s).withStyle(CLOCK[Math.max(0, Math.min(CLOCK.length - 1, font))]);
    }

    public float clockWidth(String s, int font, float size) { return font(clockRun(s, font)) * size; }

    private float font(Component c) { return this.font.width(c); }

    /** big clock text in one of the clock fonts, centred on cx */
    public void clockText(String s, float cx, float y, int argb, float size, int font) {
        Component c = clockRun(s, font);
        float w = this.font.width(c) * size;
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(cx - w / 2f, y);
        pose.scale(size, size);
        g.drawString(this.font, c, 0, 0, argb, false);
        pose.popMatrix();
    }

    public void center(String s, float cx, float y, int argb, float size) {
        text(s, cx - width(s, size) / 2f, y, argb, size);
    }

    public void right(String s, float rx, float y, int argb, float size) {
        text(s, rx - width(s, size), y, argb, size);
    }

    /** cuts a string to fit maxWidth units at the given size, adding "..." */
    public String ellipsize(String s, int maxWidth, float size) {
        if (width(s, size) <= maxWidth) return s;
        String dots = "...";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            String next = b.toString() + new String(Character.toChars(cp));
            if (width(next + dots, size) > maxWidth) break;
            b.appendCodePoint(cp);
            i += Character.charCount(cp);
        }
        return b + dots;
    }

    /** word-wraps text into lines no wider than maxWidth units at the given size */
    public List<String> wrap(String s, int maxWidth, float size) {
        List<String> lines = new ArrayList<>();
        for (String para : s.split("\n", -1)) {
            StringBuilder line = new StringBuilder();
            for (String word : para.split(" ", -1)) {
                String cand = line.isEmpty() ? word : line + " " + word;
                if (width(cand, size) <= maxWidth) { line.setLength(0); line.append(cand); continue; }
                if (!line.isEmpty()) { lines.add(line.toString()); line.setLength(0); }
                String w = word;
                while (width(w, size) > maxWidth && w.codePointCount(0, w.length()) > 1) {
                    int n = w.length();
                    while (n > 1 && width(w.substring(0, n), size) > maxWidth) n = w.offsetByCodePoints(n, -1);
                    lines.add(w.substring(0, n));
                    w = w.substring(n);
                }
                line.append(w);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    // ---------- images ----------

    /** draws the whole texture (texW x texH pixels) stretched into the rect */
    public void image(Identifier tex, float x, float y, float w, float h, int texW, int texH) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(w / texW, h / texH);
        g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 0f, 0f, texW, texH, texW, texH);
        pose.popMatrix();
    }

    /** same, tinted */
    public void image(Identifier tex, float x, float y, float w, float h, int texW, int texH, int argb) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(w / texW, h / texH);
        g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, 0f, 0f, texW, texH, texW, texH, texW, texH, argb);
        pose.popMatrix();
    }

    /** draws a region (u,v,rw,rh) of the texture stretched into the rect */
    public void region(Identifier tex, float x, float y, float w, float h, int u, int v, int rw, int rh, int texW, int texH) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(w / rw, h / rh);
        g.blit(RenderPipelines.GUI_TEXTURED, tex, 0, 0, (float) u, (float) v, rw, rh, texW, texH);
        pose.popMatrix();
    }

    /** the texture's (u0,v0)-(u1,v1) part (0..1, may be flipped) stretched into the rect */
    public void imageUV(Identifier tex, float x, float y, float w, float h, float u0, float u1, float v0, float v1) {
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(x, y);
        pose.scale(w / 1000f, h / 1000f);
        g.blit(tex, 0, 0, 1000, 1000, u0, u1, v0, v1);
        pose.popMatrix();
    }

    /** like {@link #imageUV} but cropped to fill the rect, for a texture of aspect texW:texH */
    public void coverUV(Identifier tex, float x, float y, float w, float h, float texW, float texH, boolean flipV) {
        float s = Math.max(w / texW, h / texH);
        float du = (1 - w / s / texW) / 2, dv = (1 - h / s / texH) / 2;
        float v0 = dv, v1 = 1 - dv;
        imageUV(tex, x, y, w, h, du, 1 - du, flipV ? v1 : v0, flipV ? v0 : v1);
    }

    /** image cropped to fill the rect (like CSS object-fit: cover) */
    public void cover(Identifier tex, int x, int y, int w, int h, int texW, int texH) {
        float sx = (float) w / texW, sy = (float) h / texH;
        float s = Math.max(sx, sy);
        int rw = Math.round(w / s), rh = Math.round(h / s);
        int u = (texW - rw) / 2, v = (texH - rh) / 2;
        region(tex, x, y, w, h, u, v, rw, rh, texW, texH);
    }

    /** a picture cropped to fill a rounded rect (the corners drawn row by row so they come out round), tinted argb */
    public void roundCover(Identifier tex, int x, int y, int w, int h, int texW, int texH, int r, int argb) {
        if (w <= 0 || h <= 0) return;
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        float s = Math.max((float) w / texW, (float) h / texH);
        int rw = Math.max(1, Math.round(w / s)), rh = Math.max(1, Math.round(h / s));
        float u = (texW - rw) / 2f, v = (texH - rh) / 2f;
        clip(x, y + r, w, h - 2 * r);
        g.blit(RenderPipelines.GUI_TEXTURED, tex, x, y, u, v, w, h, rw, rh, texW, texH, argb);
        unclip();
        for (int j = 0; j < r; j++) {
            float dy = r - j - 0.5f;
            int ix = Math.round(r - (float) Math.sqrt(Math.max(0, r * r - dy * dy)));
            for (int row : new int[]{y + j, y + h - 1 - j}) {
                clip(x + ix, row, w - 2 * ix, 1);
                g.blit(RenderPipelines.GUI_TEXTURED, tex, x, y, u, v, w, h, rw, rh, texW, texH, argb);
                unclip();
            }
        }
    }

    /** a player's face (with hat layer), size x size units */
    /** a player's round profile picture (their chosen photo, or their skin's face) */
    public void face(UUID uuid, String name, int x, int y, int size) {
        Identifier pic = dev.phonemod.phone.media.Avatars.round(uuid);
        if (pic == null) {
            int hue = name == null ? 0 : Math.abs(name.hashCode());
            int c = 0xFF000000 | java.awt.Color.HSBtoRGB((hue % 360) / 360f, 0.45f, 0.75f);
            circle(x + size / 2, y + size / 2, size / 2, c);
            String ini = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
            float ts = size / 13f;
            center(ini, x + size / 2f, y + size / 2f - 4 * ts, 0xFFFFFFFF, ts);
            return;
        }
        image(pic, x, y, size, size, 128, 128);
    }

    /** a player's picture as a rounded square (call screens), with initials while it loads */
    public void faceSquare(UUID uuid, String name, int x, int y, int size) {
        Identifier pic = dev.phonemod.phone.media.Avatars.square(uuid);
        if (pic == null) {
            int hue = name == null ? 0 : Math.abs(name.hashCode());
            round(x, y, size, size, Math.max(2, size / 7), 0xFF000000 | java.awt.Color.HSBtoRGB((hue % 360) / 360f, 0.45f, 0.75f));
            String ini = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
            float ts = size / 13f;
            center(ini, x + size / 2f, y + size / 2f - 4 * ts, 0xFFFFFFFF, ts);
            return;
        }
        image(pic, x, y, size, size, 128, 128);
    }

    // ---------- clipping ----------

    public void clip(int x, int y, int w, int h) { g.enableScissor(x, y, x + w, y + h); }

    public void unclip() { g.disableScissor(); }

    public static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && my >= y && mx < x + w && my < y + h;
    }
}
