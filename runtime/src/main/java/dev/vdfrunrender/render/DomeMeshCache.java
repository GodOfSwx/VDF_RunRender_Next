package dev.vdfrunrender.render;

import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;

/**
 * P6 (ARCHITECTURE_DEBT_REPAIR_PLAN): the standalone shockwave dome and the
 * wake dome duplicated an 11-field mesh cache — key compare, generateMesh and
 * field copy. This helper owns that responsibility once. The buffer itself is
 * the existing Core {@link QuadricDomeMeshBuffer}; no new mesh representation.
 *
 * Owner: one backend instance owns one cache per dome family. Reset on
 * resource revision clears the cached identity so a stale authored parameter
 * never reuses a previous mesh (P6.3: no stale payload after reload).
 */
final class DomeMeshCache {
    private final QuadricDomeMeshBuffer buffer;
    private double rc, eps, len, rimW;
    private int rings, sectors;
    private float r, g, b, bodyAlpha, rimAlpha;
    private boolean cached;

    DomeMeshCache(int maxRings, int maxSectors) {
        buffer = new QuadricDomeMeshBuffer(maxRings, maxSectors);
    }

    /** Existing buffer for renderers that read the generated mesh. */
    QuadricDomeMeshBuffer buffer() { return buffer; }

    /** Regenerates only when any authored parameter changed since last time. */
    void generateIfChanged(double rc, double eps, double len, double rimW, int rings, int sectors,
                           float r, float g, float b, float bodyAlpha, float rimAlpha) {
        if (cached && this.rc == rc && this.eps == eps && this.len == len && this.rimW == rimW
                && this.rings == rings && this.sectors == sectors && this.r == r && this.g == g
                && this.b == b && this.bodyAlpha == bodyAlpha && this.rimAlpha == rimAlpha) return;
        buffer.generateMesh(rc, eps, len, rimW, rings, sectors, r, g, b, bodyAlpha, rimAlpha);
        this.rc = rc; this.eps = eps; this.len = len; this.rimW = rimW;
        this.rings = rings; this.sectors = sectors; this.r = r; this.g = g; this.b = b;
        this.bodyAlpha = bodyAlpha; this.rimAlpha = rimAlpha;
        cached = true;
    }

    /** Resource revision changed: force the next render to regenerate. */
    void reset() { cached = false; }
}
