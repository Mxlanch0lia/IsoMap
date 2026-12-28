package dev.isomap.client.nav;

/** Packed surface and floor of map columns; implemented over the explored map or a test grid. */
public interface SurfaceSource {
    /** Packed surface byte of a column, as in {@link dev.isomap.client.map.Surface}. */
    byte surface(int x, int z);

    /** Y of the floor block of a column, or {@code Short.MIN_VALUE} when unknown. */
    int floor(int x, int z);
}
