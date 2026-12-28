package dev.isomap.client.map;

/**
 * Packed surface type of one map column, stored in {@link ChunkSnapshot#surface}.
 *
 * <p>Bits 0-2 hold the kind, bit 3 marks a blocked column and bits 4-7 hold the water depth.
 */
public final class Surface {
    /** Nothing is known about the column, or it has no floor. */
    public static final int UNKNOWN = 0;
    /** Walkable ground. */
    public static final int LAND = 1;
    /** Water, with the depth in the high bits. */
    public static final int WATER = 2;
    /** Ice. */
    public static final int ICE = 3;
    /** Lava. */
    public static final int LAVA = 4;
    /** Something that hurts or blocks a mount. */
    public static final int HAZARD = 5;
    /** A block with collision sits in one of the two blocks above the floor. */
    public static final int BLOCKED = 0x08;
    private static final int KIND_MASK = 0x07;
    private static final int DEPTH_SHIFT = 4;
    private static final int MAX_DEPTH = 15;

    private Surface() {}

    public static int kind(byte s) {
        return s & KIND_MASK;
    }

    public static boolean blocked(byte s) {
        return (s & BLOCKED) != 0;
    }

    public static int waterDepth(byte s) {
        return (s >>> DEPTH_SHIFT) & 0x0F;
    }

    public static byte pack(int kind, boolean blocked, int depth) {
        int clampedDepth = Math.max(0, Math.min(MAX_DEPTH, depth));
        return (byte) ((kind & KIND_MASK) | (blocked ? BLOCKED : 0) | (clampedDepth << DEPTH_SHIFT));
    }
}
