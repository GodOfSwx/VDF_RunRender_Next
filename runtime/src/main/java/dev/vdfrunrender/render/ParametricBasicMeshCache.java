package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model.AnnulusGeometry;
import dev.archetype.vfx.core.Model.ArcBladeGeometry;
import dev.archetype.vfx.core.Model.GeometrySpec;
import dev.archetype.vfx.core.Model.RingShellGeometry;

/** Bounded topology cache owned by one render backend. */
public final class ParametricBasicMeshCache {
    public static final long MAX_PAYLOAD_BYTES = 32L * 1024L * 1024L;
    public static final int MAX_ENTRIES = 256;

    private final long payloadLimitBytes;
    private final Entry[] entries;
    private long payloadBytes;
    private int entryCount;

    public ParametricBasicMeshCache() {
        this(MAX_PAYLOAD_BYTES, MAX_ENTRIES);
    }

    /** Test/configuration constructor; requested bounds are clamped to production limits. */
    public ParametricBasicMeshCache(long payloadLimitBytes, int entryLimit) {
        if (payloadLimitBytes < 0 || entryLimit < 0) throw new IllegalArgumentException("Cache bounds cannot be negative");
        this.payloadLimitBytes = Math.min(payloadLimitBytes, MAX_PAYLOAD_BYTES);
        this.entries = new Entry[Math.min(entryLimit, MAX_ENTRIES)];
    }

    /**
     * Returns an existing topology or builds it on an allowed miss. A null result
     * means the entry or coefficient payload budget is full; callers should use
     * {@link ParametricBasicMesh#positionInto(GeometrySpec, int, int, double, double, double[])}.
     */
    public ParametricBasicMesh get(GeometrySpec shape, int detail) {
        int normalizedDetail = ParametricBasicMesh.normalizedDetail(shape, detail);
        for (int i = 0; i < entryCount; i++) {
            Entry entry = entries[i];
            if (entry.matches(shape, normalizedDetail)) return entry.mesh;
        }

        int vertices = ParametricBasicMesh.vertexCount(shape, normalizedDetail);
        long requiredBytes = (long) vertices * 9L * Float.BYTES;
        if (entryCount == entries.length || requiredBytes > payloadLimitBytes - payloadBytes) return null;

        ParametricBasicMesh mesh = new ParametricBasicMesh(shape, normalizedDetail);
        Entry entry = new Entry(shape, normalizedDetail, mesh);
        entries[entryCount++] = entry;
        payloadBytes += requiredBytes;
        return mesh;
    }

    /** Releases all topology payloads and resets accounting. */
    public void clear() {
        for (int i = 0; i < entryCount; i++) entries[i] = null;
        entryCount = 0;
        payloadBytes = 0L;
    }

    /** Coefficient-array payload only; entry metadata is separately bounded by {@link #MAX_ENTRIES}. */
    public long payloadBytes() {
        return payloadBytes;
    }

    public int entryCount() {
        return entryCount;
    }

    private static final class Entry {
        private static final int ANNULUS = 1;
        private static final int ARC_BLADE = 2;
        private static final int RING_SHELL = 3;

        private final int kind;
        private final int detailA;
        private final int detailB;
        private final int plane;
        private final int topology;
        private final boolean closedBottom;
        private final long static0;
        private final long static1;
        private final long static2;
        private final long static3;
        private final long static4;
        private final ParametricBasicMesh mesh;

        Entry(GeometrySpec shape, int detail, ParametricBasicMesh mesh) {
            this.mesh = mesh;
            if (shape instanceof AnnulusGeometry annulus) {
                kind = ANNULUS;
                detailA = detail;
                detailB = 0;
                plane = annulus.plane().ordinal();
                topology = 0;
                closedBottom = false;
                static0 = static1 = static2 = static3 = static4 = 0L;
            } else if (shape instanceof ArcBladeGeometry arc) {
                kind = ARC_BLADE;
                detailA = arc.arcSegments();
                detailB = arc.widthSegments();
                plane = arc.plane().ordinal();
                topology = 0;
                closedBottom = false;
                static0 = Double.doubleToLongBits(arc.startAngleDegrees());
                static1 = Double.doubleToLongBits(arc.arcAngleDegrees());
                static2 = Double.doubleToLongBits(arc.taperStart());
                static3 = Double.doubleToLongBits(arc.taperEnd());
                static4 = Double.doubleToLongBits(arc.thickness());
            } else if (shape instanceof RingShellGeometry shell) {
                kind = RING_SHELL;
                detailA = shell.ringSegments();
                detailB = shell.profileSegments();
                plane = shell.plane().ordinal();
                topology = shell.topology().ordinal();
                closedBottom = shell.closedBottom();
                static0 = Double.doubleToLongBits(shell.height());
                static1 = static2 = static3 = static4 = 0L;
            } else {
                throw new IllegalArgumentException("Unsupported parametric basic geometry: " + shape);
            }
        }

        boolean matches(GeometrySpec shape, int detail) {
            if (shape instanceof AnnulusGeometry annulus) {
                return kind == ANNULUS && detailA == detail && plane == annulus.plane().ordinal();
            }
            if (shape instanceof ArcBladeGeometry arc) {
                return kind == ARC_BLADE
                        && detailA == arc.arcSegments()
                        && detailB == arc.widthSegments()
                        && plane == arc.plane().ordinal()
                        && static0 == Double.doubleToLongBits(arc.startAngleDegrees())
                        && static1 == Double.doubleToLongBits(arc.arcAngleDegrees())
                        && static2 == Double.doubleToLongBits(arc.taperStart())
                        && static3 == Double.doubleToLongBits(arc.taperEnd())
                        && static4 == Double.doubleToLongBits(arc.thickness());
            }
            if (shape instanceof RingShellGeometry shell) {
                return kind == RING_SHELL
                        && detailA == shell.ringSegments()
                        && detailB == shell.profileSegments()
                        && plane == shell.plane().ordinal()
                        && topology == shell.topology().ordinal()
                        && closedBottom == shell.closedBottom()
                        && static0 == Double.doubleToLongBits(shell.height());
            }
            return false;
        }
    }
}
