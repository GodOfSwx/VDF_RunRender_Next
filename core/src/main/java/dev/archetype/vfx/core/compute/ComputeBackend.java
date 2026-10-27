package dev.archetype.vfx.core.compute;

/**
 * Common execution backend interface for physical compute simulations (XPBD Cloth and SPH Fluid).
 * <p>
 * Allows swapping between pure-Java CPU execution and GPU Compute Shader offloading (e.g. OpenGL 4.3 / Vulkan).
 * If a GPU backend fails or is unsupported, simulation transparently falls back to CPU execution.
 * Registry dispatches operate on reusable staging layouts. A backend must finish all writes/readback
 * synchronously before returning and must not retain or write the layout after return. It must not
 * change topology/counts or solver configuration. Only successful results are committed.
 */
public interface ComputeBackend {

    enum BackendType { CPU, GPU }

    /**
     * Returns whether this backend is CPU or GPU.
     */
    BackendType backendType();

    /**
     * Unique display name of the backend.
     */
    String name();

    /**
     * Returns true if the compute backend is ready and available on current hardware.
     */
    boolean isAvailable();

    /**
     * Executes an XPBD cloth simulation pass using standard SSBO layouts.
     *
     * @param layout direct buffers containing positions, previous positions, kinematics, and constraints
     * @param dt timestep in seconds
     * @param substeps number of XPBD substeps
     * @param gravityY gravity acceleration along Y
     * @return true if compute pass succeeded, false if caller should fall back to CPU
     */
    boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY);

    /**
     * Executes an SPH fluid simulation pass using standard SSBO layouts.
     *
     * @param layout direct buffers containing particle positions, densities, velocities, and pressures
     * @param dt timestep in seconds
     * @param substeps number of fluid substeps
     * @param smoothingRadius SPH smoothing kernel radius h
     * @param restDensity rest density rho_0
     * @param particleMass mass per fluid particle
     * @param viscosity dynamic viscosity coefficient
     * @return true if compute pass succeeded, false if caller should fall back to CPU
     */
    boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                      float smoothingRadius, float restDensity, float particleMass, float viscosity);

    /**
     * Executes an SPH / PBF fluid simulation pass with the complete authored fluid specification.
     *
     * @param layout direct buffers containing particle positions, densities, velocities, and pressures
     * @param dt timestep in seconds
     * @param substeps number of numerical integration substeps
     * @param spec complete authored fluid specification including stiffness, solver type, and surface tension
     * @return true if compute pass succeeded, false if caller should fall back to CPU
     */
    default boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, dev.archetype.vfx.core.SphFluidSpec spec) {
        return false;
    }

    /**
     * Executes a GPU particle simulation pass using standard SSBO layouts and force fields.
     *
     * @param layout direct buffers containing particle positions, velocities, and std430 force fields
     * @param dt timestep in seconds
     * @return true if compute pass succeeded, false if caller should fall back to CPU
     */
    default boolean stepParticles(ParticleComputeLayout layout, float dt) {
        return false;
    }
}

