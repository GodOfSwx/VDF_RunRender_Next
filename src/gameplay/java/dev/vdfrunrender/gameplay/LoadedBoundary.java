package dev.vdfrunrender.gameplay;

import java.util.Objects;

/**
 * Loaded-chunk limit for one swept segment. Chunk occupancy is supplied by the caller so no world,
 * loader or Minecraft type is involved; the runtime binding answers it with a chunk-source query
 * that never loads a chunk.
 *
 * <p>The result is the distance from the segment start to the first point that lies in an unloaded
 * chunk. A start already inside an unloaded chunk yields {@code 0}. A segment that stays loaded
 * yields {@link #NO_BOUNDARY}. The walk visits only the chunk boundaries the segment actually
 * crosses, so it cannot be tricked into probing far-away chunks.
 */
public final class LoadedBoundary {
    public static final double NO_BOUNDARY = Double.POSITIVE_INFINITY;
    public static final double CHUNK_SIZE = 16.0;
    private static final int MAX_CROSSINGS = 64;
    private static final double PROBE_EPSILON = 1.0e-9;

    @FunctionalInterface
    public interface ChunkLoaded {
        boolean loaded(int chunkX, int chunkZ);
    }

    private LoadedBoundary() {}

    public static double limit(double fromX, double fromY, double fromZ,
                               double toX, double toY, double toZ, ChunkLoaded chunks) {
        requireFinite(fromX, "fromX");
        requireFinite(fromY, "fromY");
        requireFinite(fromZ, "fromZ");
        requireFinite(toX, "toX");
        requireFinite(toY, "toY");
        requireFinite(toZ, "toZ");
        Objects.requireNonNull(chunks, "chunks");

        int chunkX = chunk(fromX);
        int chunkZ = chunk(fromZ);
        if (!chunks.loaded(chunkX, chunkZ)) return 0.0;

        double deltaX = toX - fromX;
        double deltaY = toY - fromY;
        double deltaZ = toZ - fromZ;
        double length = Math.sqrt(deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ);
        if (!(length > 0.0)) return NO_BOUNDARY;

        double lastLoaded = 0.0;
        for (int crossing = 0; crossing < MAX_CROSSINGS; crossing++) {
            double nextX = deltaX > 0.0 ? (chunkX + 1) * CHUNK_SIZE - fromX : deltaX < 0.0 ? chunkX * CHUNK_SIZE - fromX : NO_BOUNDARY;
            double nextZ = deltaZ > 0.0 ? (chunkZ + 1) * CHUNK_SIZE - fromZ : deltaZ < 0.0 ? chunkZ * CHUNK_SIZE - fromZ : NO_BOUNDARY;
            double next = Math.min(
                    deltaX == 0.0 ? NO_BOUNDARY : nextX / deltaX,
                    deltaZ == 0.0 ? NO_BOUNDARY : nextZ / deltaZ);
            if (!Double.isFinite(next)) return NO_BOUNDARY;
            if (next >= 1.0) {
                // The segment ends on or before the next chunk face; it never enters a new chunk
                // mid-segment. If the endpoint is exactly on a face, chunk ownership is
                // Minecraft's floor(coordinate / 16): a positive-direction endpoint belongs to
                // the chunk beyond the face (an unloaded face is a real boundary), while a
                // negative-direction endpoint still belongs to the chunk it is leaving (so it
                // must not report a false unload). Using the endpoint chunk also absorbs the
                // floating-point rounding of an exact face touch.
                int endChunkX = chunk(toX);
                int endChunkZ = chunk(toZ);
                if (endChunkX == chunkX && endChunkZ == chunkZ) return NO_BOUNDARY;
                return chunks.loaded(endChunkX, endChunkZ) ? NO_BOUNDARY : length;
            }

            double probe = Math.min(1.0, next + PROBE_EPSILON);
            int nextChunkX = chunk(fromX + deltaX * probe);
            int nextChunkZ = chunk(fromZ + deltaZ * probe);
            if (nextChunkX == chunkX && nextChunkZ == chunkZ) return next * length;
            if (!chunks.loaded(nextChunkX, nextChunkZ)) return next * length;
            lastLoaded = next * length;
            chunkX = nextChunkX;
            chunkZ = nextChunkZ;
        }
        // Gameplay segments are far too short to cross this many chunks. If one somehow does, stop
        // at the last boundary verified as loaded instead of claiming unverified space is loaded.
        return lastLoaded;
    }

    private static int chunk(double coordinate) {
        return (int) Math.floor(coordinate / CHUNK_SIZE);
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException(name + " must be finite");
    }
}
