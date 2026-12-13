package dev.phonemod.phone.map;

import dev.phonemod.phone.media.DynImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/**
 * A top-down map of the loaded world around you, one pixel per block, coloured like a vanilla map
 * (with the same light/dark shading for slopes). Drawn a few rows per tick while Maps is open.
 */
public final class WorldMap {
    public static final int N = 384;
    private static final int[] pixels = new int[N * N];
    private static final int[] heights = new int[N * N];
    private static final DynImage image = new DynImage("phone_world_map", false);
    /** world x/z of the image's top-left pixel */
    private static int originX = Integer.MIN_VALUE, originZ;
    private static int row;
    private static String dim = "";
    private static boolean dirty;
    private static long lastUpload;

    static { java.util.Arrays.fill(heights, Integer.MIN_VALUE); }

    private WorldMap() {}

    public static int originX() { return originX; }

    public static int originZ() { return originZ; }

    public static DynImage image() { return image.ready() ? image : null; }

    /** the ground height at a world column, or Integer.MIN_VALUE when it isn't mapped */
    public static int height(int x, int z) {
        int px = x - originX, pz = z - originZ;
        if (originX == Integer.MIN_VALUE || px < 0 || pz < 0 || px >= N || pz >= N) return Integer.MIN_VALUE;
        return heights[pz * N + px];
    }

    /** a few rows each tick (call while the map is on screen) */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return;
        int pxw = mc.player.getBlockX(), pzw = mc.player.getBlockZ();
        String d = level.dimension().identifier().toString();
        // keep the map centred on you: move it (in whole chunks) when you get near an edge
        if (originX == Integer.MIN_VALUE || !d.equals(dim)
            || Math.abs(pxw - (originX + N / 2)) > N / 4 || Math.abs(pzw - (originZ + N / 2)) > N / 4) {
            int nx = ((pxw - N / 2) >> 4) << 4, nz = ((pzw - N / 2) >> 4) << 4;
            if (d.equals(dim) && originX != Integer.MIN_VALUE) shift(nx - originX, nz - originZ);
            else java.util.Arrays.fill(pixels, 0);
            originX = nx;
            originZ = nz;
            dim = d;
            row = 0;
        }
        boolean ceiling = level.dimensionType().hasCeiling();
        int top = mc.player.getBlockY() + 12;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int k = 0; k < 24; k++) {
            int z = originZ + row;
            for (int i = 0; i < N; i++) {
                int x = originX + i;
                int idx = row * N + i;
                if (!level.hasChunk(x >> 4, z >> 4)) { pixels[idx] = 0; heights[idx] = Integer.MIN_VALUE; continue; }
                int y;
                if (ceiling) {
                    // under a roof (the Nether): look down from just above you
                    y = Math.min(top, level.getMaxY() - 1);
                    while (y > level.getMinY() && !level.getBlockState(pos.set(x, y, z)).isAir()) y--;
                    while (y > level.getMinY() && level.getBlockState(pos.set(x, y, z)).isAir()) y--;
                } else y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                BlockState st = level.getBlockState(pos.set(x, y, z));
                MapColor mcol = st.getMapColor(level, pos);
                int tries = 0;
                while (mcol == MapColor.NONE && y > level.getMinY() && tries++ < 8) {
                    y--;
                    st = level.getBlockState(pos.set(x, y, z));
                    mcol = st.getMapColor(level, pos);
                }
                heights[idx] = y;
                // water: darker the deeper it is
                int depth = 0;
                if (mcol == MapColor.WATER) {
                    int yy = y;
                    while (depth < 10 && yy > level.getMinY() && level.getBlockState(pos.set(x, yy, z)).getFluidState().isSource()) { yy--; depth++; }
                }
                MapColor.Brightness b;
                if (mcol == MapColor.WATER) b = depth > 6 ? MapColor.Brightness.LOW : depth > 2 ? MapColor.Brightness.NORMAL : MapColor.Brightness.HIGH;
                else {
                    int north = row > 0 ? heights[idx - N] : y;
                    b = north == Integer.MIN_VALUE || north == y ? MapColor.Brightness.NORMAL : y > north ? MapColor.Brightness.HIGH : MapColor.Brightness.LOW;
                }
                pixels[idx] = mcol == MapColor.NONE ? 0 : mcol.calculateARGBColor(b) | 0xFF000000;
            }
            row = (row + 1) % N;
            dirty = true;
        }
        long now = System.currentTimeMillis();
        if (dirty && now - lastUpload > 250) {
            image.set(pixels.clone(), N, N);
            lastUpload = now;
            dirty = false;
        }
    }

    /** the map moved by (dx, dz) blocks: keep what's still on it */
    private static void shift(int dx, int dz) {
        int[] np = new int[N * N], nh = new int[N * N];
        java.util.Arrays.fill(nh, Integer.MIN_VALUE);
        for (int z = 0; z < N; z++) {
            int oz = z + dz;
            if (oz < 0 || oz >= N) continue;
            for (int x = 0; x < N; x++) {
                int ox = x + dx;
                if (ox < 0 || ox >= N) continue;
                np[z * N + x] = pixels[oz * N + ox];
                nh[z * N + x] = heights[oz * N + ox];
            }
        }
        System.arraycopy(np, 0, pixels, 0, np.length);
        System.arraycopy(nh, 0, heights, 0, nh.length);
    }

    public static String dimension() { return dim; }
}
