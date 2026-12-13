package dev.phonemod.phone.ui;

import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

/** A one-line text box for the phone. */
public final class TextField {
    public String text = "";
    public String placeholder;
    public boolean focused;
    public int maxLength = 500;
    public Consumer<String> onSubmit = s -> {};
    private int x, y, w, h;

    public TextField(String placeholder) { this.placeholder = placeholder; }

    /** room kept free at the right end of the field (for buttons drawn inside it) */
    public int rightPad;

    public void render(G g, int x, int y, int w, int h, float size) {
        this.x = x; this.y = y; this.w = w; this.h = h;
        g.round(x, y, w, h, h / 2, Theme.field());
        if (focused) g.round(x, y, w, h, h / 2, (Theme.BLUE & 0x00FFFFFF) | 0x22000000);
        int tx = x + 8;
        int ty = (int) (y + (h - 8 * size) / 2f);
        int inner = w - 16 - rightPad;
        if (text.isEmpty() && !focused) {
            g.text(g.ellipsize(placeholder, inner, size), tx, ty, Theme.sub(), size);
            return;
        }
        // show the end of the text if it's too long
        String shown = text;
        while (shown.length() > 0 && g.width(shown, size, false) > inner - 4) shown = shown.substring(shown.offsetByCodePoints(0, 1));
        g.text(shown, tx, ty, Theme.text(), size);
        if (focused && (System.currentTimeMillis() / 500) % 2 == 0) {
            int cx = (int) (tx + g.width(shown, size, false) + 1);
            g.fill(cx, ty - 1, 1, (int) (9 * size) + 1, Theme.BLUE);
        }
    }

    public boolean click(double mx, double my) {
        focused = G.in(mx, my, x, y, w, h);
        return focused;
    }

    public boolean key(int key, int mods) {
        if (!focused) return false;
        boolean ctrl = (mods & com.mojang.blaze3d.platform.InputConstants.MOD_CONTROL) != 0 || (mods & com.mojang.blaze3d.platform.InputConstants.MOD_SUPER) != 0;
        switch (key) {
            case com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE -> { focused = false; return true; }
            case com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER -> {
                if (!text.isBlank()) onSubmit.accept(text.trim());
                return true;
            }
            case com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE -> {
                if (!text.isEmpty()) dev.phonemod.phone.Sounds.key(true);
                if (ctrl) {
                    String t = text.stripTrailing();
                    int i = t.lastIndexOf(' ');
                    text = i < 0 ? "" : t.substring(0, i + 1);
                } else if (!text.isEmpty()) {
                    int cut = text.offsetByCodePoints(text.length(), -1);
                    // also drop a variation selector / joiner left behind
                    while (cut > 0 && Emoji.isJoiner(text.codePointBefore(cut))) cut = text.offsetByCodePoints(cut, -1);
                    text = text.substring(0, cut);
                }
                return true;
            }
            case com.mojang.blaze3d.platform.InputConstants.KEY_V -> {
                if (ctrl) {
                    String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
                    if (clip != null) insert(clip.replace("\n", " "));
                    return true;
                }
                return true;
            }
            case com.mojang.blaze3d.platform.InputConstants.KEY_A -> {
                if (ctrl) { text = ""; return true; }
                return true;
            }
            default -> { return true; }
        }
    }

    public boolean chr(char c) {
        if (!focused) return false;
        if (c < 32 || c == 127) return true;
        dev.phonemod.phone.Sounds.key(false);
        insert(String.valueOf(c));
        return true;
    }

    public void insert(String s) {
        text = (text + s);
        if (text.length() > maxLength) text = text.substring(0, text.offsetByCodePoints(0, Math.min(text.codePointCount(0, text.length()), maxLength)));
    }
}
