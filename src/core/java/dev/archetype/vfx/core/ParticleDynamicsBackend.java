package dev.archetype.vfx.core;

import java.util.List;

/** Optional owner of spatial state, including emitter-local force integration.
 * Inputs are borrowed read-only for this call. Returning false leaves state unchanged.
 * CPU lifecycle remains in {@link GpuParticleSimulator}; successful backends may also own appearance evaluation.
 */
public interface ParticleDynamicsBackend extends ParticleKinematicsBackend {
    /**
     * True only when a successful dynamics dispatch also evaluates size, color and opacity from
     * the current particle age. A false dispatch still leaves CPU appearance bookkeeping active.
     */
    default boolean handlesAppearance() { return false; }

    /** Materialize and relinquish owned state before a CPU fallback touches the pool. */
    default void prepareCpuFallback(GpuParticleBuffer pool) { }
    boolean stepWithForces(GpuParticleBuffer pool, float dt, float time,
            float ax, float ay, float az, float damping,
            List<Model.ParticleForceField> fields, double[] emitter, double[] inverse);
}
