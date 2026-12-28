package dev.isomap.client.nav;

import dev.isomap.client.map.ChunkSnapshot;
import dev.isomap.client.map.Surface;
import dev.isomap.client.map.TerrainCache;
import java.util.Map;

/** Reads packed surface types and floors out of collected chunk snapshots; missing chunks are unknown. */
public final class SnapshotSurface implements SurfaceSource {
    private final Map<Long, ChunkSnapshot> snapshots;

    public SnapshotSurface(Map<Long, ChunkSnapshot> snapshots) {
        this.snapshots = snapshots;
    }

    @Override
    public byte surface(int x, int z) {
        ChunkSnapshot snapshot = snapshots.get(TerrainCache.chunkKey(x >> 4, z >> 4));
        if (snapshot == null) {
            return (byte) Surface.UNKNOWN;
        }
        return snapshot.surface[ChunkSnapshot.index(x & 15, z & 15)];
    }

    @Override
    public int floor(int x, int z) {
        ChunkSnapshot snapshot = snapshots.get(TerrainCache.chunkKey(x >> 4, z >> 4));
        if (snapshot == null) {
            return ChunkSnapshot.NO_DATA;
        }
        return snapshot.floors[ChunkSnapshot.index(x & 15, z & 15)];
    }
}
