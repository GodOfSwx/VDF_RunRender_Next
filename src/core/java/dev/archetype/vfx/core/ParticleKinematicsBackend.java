package dev.archetype.vfx.core;

/** Optional adapter acceleration. A false result MUST leave positions and velocities unchanged. */
@FunctionalInterface
public interface ParticleKinematicsBackend {
    boolean step(GpuParticleBuffer particles, float dt, float ax, float ay, float az, float damping);
}
