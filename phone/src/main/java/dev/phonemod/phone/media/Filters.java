package dev.phonemod.phone.media;

/** Photo filters for posting: simple colour grades, each a small change per pixel. */
public final class Filters {
    public static final String[] NAMES = {"Normal", "Vivid", "Warm", "Cool", "Fade", "Mono", "Noir", "Dream"};

    private Filters() {}

    /** a filtered copy (0 = as it is) */
    public static Images.Pixels apply(Images.Pixels p, int f) {
        if (f <= 0 || f >= NAMES.length) return p;
        int[] in = p.argb(), out = new int[in.length];
        int w = p.w(), h = p.h();
        float cx = w / 2f, cy = h / 2f, maxD = cx * cx + cy * cy;
        for (int i = 0; i < in.length; i++) {
            int c = in[i];
            float r = (c >> 16 & 255) / 255f, g = (c >> 8 & 255) / 255f, b = (c & 255) / 255f;
            float l = 0.299f * r + 0.587f * g + 0.114f * b;
            switch (f) {
                case 1 -> { // Vivid: more colour and contrast
                    r = contrast(l + (r - l) * 1.35f, 1.12f); g = contrast(l + (g - l) * 1.35f, 1.12f); b = contrast(l + (b - l) * 1.35f, 1.12f);
                }
                case 2 -> { // Warm: golden
                    r = r * 1.08f + 0.03f; g = g * 1.02f + 0.01f; b = b * 0.88f;
                }
                case 3 -> { // Cool: blue shadows
                    r = r * 0.92f; g = g * 0.99f; b = b * 1.08f + 0.04f;
                }
                case 4 -> { // Fade: lifted blacks, softer colour
                    r = 0.12f + (l + (r - l) * 0.75f) * 0.82f; g = 0.12f + (l + (g - l) * 0.75f) * 0.82f; b = 0.14f + (l + (b - l) * 0.75f) * 0.8f;
                }
                case 5 -> { r = g = b = l; } // Mono
                case 6 -> { r = g = b = contrast(l, 1.45f); } // Noir: hard black and white
                case 7 -> { // Dream: soft pink glow
                    r = 0.08f + r * 0.95f + 0.05f; g = 0.05f + g * 0.9f; b = 0.1f + b * 0.92f;
                }
                default -> {}
            }
            // a light vignette on the stronger looks
            if (f == 1 || f == 6 || f == 7) {
                int x = i % w, y = i / w;
                float d = ((x - cx) * (x - cx) + (y - cy) * (y - cy)) / maxD;
                float v = 1f - 0.28f * d * d;
                r *= v; g *= v; b *= v;
            }
            out[i] = (c & 0xFF000000) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
        }
        return new Images.Pixels(out, w, h);
    }

    private static float contrast(float v, float k) { return (v - 0.5f) * k + 0.5f; }

    private static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }
}
