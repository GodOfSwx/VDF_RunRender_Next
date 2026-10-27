package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.SpatialRiftSolver;
import dev.archetype.vfx.core.v2.render.DynamicMeshRenderBuffer;

/**
 * High-Level V2 Spatial Rift Runtime Instance.
 * Encapsulates the mathematical and physical SpatialRiftSolver, C1 lifecycle transitions,
 * regularized force field evaluation, and direct-buffer GPU rendering into a unified lifecycle.
 */
public final class V2SpatialRiftInstance {
    public final SpatialRiftSolver solver;
    public final DynamicMeshRenderBuffer renderBuffer;

    public V2SpatialRiftInstance(int maxSamples) {
        this.solver = new SpatialRiftSolver(maxSamples);
        this.renderBuffer = new DynamicMeshRenderBuffer(maxSamples * 2, (maxSamples - 1) * 2);
    }

    /**
     * Configures the spatial rift along a sampled 3D cutting curve.
     */
    public void configure(
            double[] curvePoints, int count,
            double bladeNormX, double bladeNormY, double bladeNormZ,
            double maxWidth,
            double tOpen, double tHold, double tTotal,
            double suctionRadius, double suctionStrength, double swirlStrength, double blastStrength) {

        solver.configure(
                curvePoints, count,
                bladeNormX, bladeNormY, bladeNormZ,
                maxWidth,
                tOpen, tHold, tTotal,
                suctionRadius, suctionStrength, swirlStrength, blastStrength);

        updateRenderBuffer();
    }

    /**
     * Steps simulation time forward by dt and updates GPU render buffer.
     */
    public void update(double dt) {
        solver.step(dt);
        updateRenderBuffer();
    }

    /**
     * Evaluates total acceleration on a particle/entity at position (px, py, pz). Zero heap allocation.
     */
    public void sampleAcceleration(double px, double py, double pz, double[] out) {
        solver.sampleAcceleration(px, py, pz, out);
    }

    /**
     * Evaluates optical distortion vector at point (px, py, pz) for screen refraction shaders. Zero heap allocation.
     */
    public void sampleDistortion(double px, double py, double pz, double[] out) {
        solver.sampleDistortion(px, py, pz, out);
    }

    private void updateRenderBuffer() {
        int vCount = solver.activeVertexCount();
        int iCount = solver.activeIndexCount();
        if (vCount > 0 && iCount > 0) {
            renderBuffer.updateRaw(
                    solver.meshPositions(),
                    solver.meshNormals(),
                    solver.meshUvs(),
                    vCount,
                    solver.meshIndices(),
                    iCount);
        }
    }
}
