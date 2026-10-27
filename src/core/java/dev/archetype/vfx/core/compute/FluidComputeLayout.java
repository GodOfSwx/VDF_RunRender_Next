package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.GpuParticleBuffer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Standard GPU Shader Storage Buffer Object (SSBO) layout for SPH / Position-Based Fluid simulation.
 * <p>
 * Layout is 100% compatible with GLSL {@code std430}:
 * <ul>
 *   <li><b>Binding 0 (Positions & Density):</b> {@code vec4 posDensity[N]} (x, y, z, density) -> 16 bytes/particle.</li>
 *   <li><b>Binding 1 (Velocities & Pressure):</b> {@code vec4 velPressure[N]} (vx, vy, vz, pressure) -> 16 bytes/particle.</li>
 *   <li><b>Binding 2 (Spatial Grid Hash):</b> {@code ivec2 gridHash[N]} (cellHash, particleIndex) -> 8 bytes/particle.</li>
 * </ul>
 * Reusable direct native buffers provide zero-heap steady-state simulation transfers.
 */
public final class FluidComputeLayout {

    public static final int BYTES_PER_PARTICLE_POS = 16;
    public static final int BYTES_PER_PARTICLE_VEL = 16;
    public static final int BYTES_PER_PARTICLE_GRID = 8;

    public static final String DENSITY_PRESSURE_SHADER_GLSL = """
            #version 430 core
            layout(local_size_x = 256) in;

            layout(std430, binding = 0) buffer PosDensityBuffer {
                vec4 posDensity[]; // xyz: position, w: density
            };

            layout(std430, binding = 1) buffer VelPressureBuffer {
                vec4 velPressure[]; // xyz: velocity, w: pressure
            };

            uniform uint particleCount;
            uniform float h;
            uniform float h2;
            uniform float poly6;
            uniform float restDensity;
            uniform float particleMass;
            uniform float selfDensity;
            uniform float stiffness;

            void main() {
                uint i = gl_GlobalInvocationID.x;
                if (i >= particleCount) {
                    return;
                }

                vec3 pos_i = posDensity[i].xyz;
                float rho = selfDensity;

                for (uint j = 0u; j < particleCount; ++j) {
                    if (i == j) {
                        continue;
                    }
                    vec3 dr = pos_i - posDensity[j].xyz;
                    float r2 = dot(dr, dr);
                    if (r2 < h2) {
                        float diff = h2 - r2;
                        rho += particleMass * poly6 * diff * diff * diff;
                    }
                }

                rho = max(restDensity * 0.5, rho);
                float pressure = max(0.0, stiffness * (rho - restDensity));

                posDensity[i].w = rho;
                velPressure[i].w = pressure;
            }
            """;

    public static final String FORCES_INTEGRATE_SHADER_GLSL = """
            #version 430 core
            layout(local_size_x = 256) in;

            layout(std430, binding = 0) readonly buffer InPosDensityBuffer {
                vec4 inPosDensity[];
            };

            layout(std430, binding = 1) readonly buffer InVelPressureBuffer {
                vec4 inVelPressure[];
            };

            layout(std430, binding = 2) writeonly buffer OutPosDensityBuffer {
                vec4 outPosDensity[];
            };

            layout(std430, binding = 3) writeonly buffer OutVelPressureBuffer {
                vec4 outVelPressure[];
            };

            uniform uint particleCount;
            uniform float h;
            uniform float h2;
            uniform float spiky;
            uniform float viscScale;
            uniform float particleMass;
            uniform float subDt;

            void main() {
                uint i = gl_GlobalInvocationID.x;
                if (i >= particleCount) {
                    return;
                }

                vec4 pDensity_i = inPosDensity[i];
                vec4 vPressure_i = inVelPressure[i];

                vec3 pos_i = pDensity_i.xyz;
                float rho_i = pDensity_i.w;
                vec3 vel_i = vPressure_i.xyz;
                float P_i = vPressure_i.w;

                vec3 f = vec3(0.0, -9.81 * rho_i, 0.0);
                vec3 f_visc = vec3(0.0);
                float viscWeightSum = 0.0;

                for (uint j = 0u; j < particleCount; ++j) {
                    if (i == j) {
                        continue;
                    }

                    vec3 pos_j = inPosDensity[j].xyz;
                    vec3 dr = pos_i - pos_j;
                    float r2 = dot(dr, dr);

                    if (r2 < h2 && r2 > 1e-8) {
                        float r = sqrt(r2);
                        float hr = h - r;
                        float rho_j = inPosDensity[j].w;

                        vec4 vPressure_j = inVelPressure[j];
                        float P_j = vPressure_j.w;
                        vec3 vel_j = vPressure_j.xyz;

                        float gradW = spiky * hr * hr / r;
                        float pressureFactor = -particleMass * (P_i + P_j) / (2.0 * rho_j) * gradW;
                        f += pressureFactor * dr;

                        float viscFactor = viscScale * hr / rho_j;
                        f += viscFactor * (vel_j - vel_i);
                    }
                }

                float invRho = 1.0 / rho_i;
                vec3 accel = f * invRho;

                vec3 newVel = vel_i + accel * subDt;
                vec3 newPos = pos_i + newVel * subDt;

                outPosDensity[i] = vec4(newPos, rho_i);
                outVelPressure[i] = vec4(newVel, P_i);
            }
            """;

    public int particleCount;
    private FluidComputeLayout dispatchLayout;
    public ByteBuffer positionBuffer;
    public ByteBuffer velocityBuffer;
    public ByteBuffer gridBuffer;

    public FloatBuffer positionFloatView;
    public FloatBuffer velocityFloatView;
    public IntBuffer gridIntView;

    private int particleCapacity = 0;

    public FluidComputeLayout() {
        this(1024);
    }

    public FluidComputeLayout(int initialCapacity) {
        ensureCapacity(initialCapacity);
    }

    public void ensureCapacity(int reqCapacity) {
        if (particleCapacity < reqCapacity || positionBuffer == null) {
            particleCapacity = Math.max(particleCapacity * 2, reqCapacity + 128);

            int posBytes = particleCapacity * BYTES_PER_PARTICLE_POS;
            int velBytes = particleCapacity * BYTES_PER_PARTICLE_VEL;
            int gridBytes = particleCapacity * BYTES_PER_PARTICLE_GRID;

            positionBuffer = ComputeBufferLayout.allocateDirectBuffer(posBytes);
            positionFloatView = positionBuffer.asFloatBuffer();

            velocityBuffer = ComputeBufferLayout.allocateDirectBuffer(velBytes);
            velocityFloatView = velocityBuffer.asFloatBuffer();

            gridBuffer = ComputeBufferLayout.allocateDirectBuffer(gridBytes);
            gridIntView = gridBuffer.asIntBuffer();
        }
    }

    FluidComputeLayout stageDispatch() {
        if (dispatchLayout == null) dispatchLayout = new FluidComputeLayout(particleCount);
        dispatchLayout.ensureCapacity(particleCount);
        dispatchLayout.particleCount = particleCount;
        dispatchLayout.copyStateFrom(this);
        return dispatchLayout;
    }

    void commitDispatch(FluidComputeLayout result) {
        if (result.particleCount != particleCount) throw new IllegalArgumentException("Compute backend changed fluid topology");
        copyStateFrom(result);
    }

    private void copyStateFrom(FluidComputeLayout source) {
        int particles = Math.multiplyExact(particleCount, BYTES_PER_PARTICLE_POS);
        int grid = Math.multiplyExact(particleCount, BYTES_PER_PARTICLE_GRID);
        ComputeBufferLayout.checkCopy(source.positionBuffer, positionBuffer, particles);
        ComputeBufferLayout.checkCopy(source.velocityBuffer, velocityBuffer, particles);
        ComputeBufferLayout.checkCopy(source.gridBuffer, gridBuffer, grid);
        ComputeBufferLayout.copy(source.positionBuffer, positionBuffer, particles);
        ComputeBufferLayout.copy(source.velocityBuffer, velocityBuffer, particles);
        ComputeBufferLayout.copy(source.gridBuffer, gridBuffer, grid);
        positionFloatView.clear(); velocityFloatView.clear(); gridIntView.clear();
    }

    /**
     * Packs GpuParticleBuffer into SSBO direct buffers.
     */
    public void pack(GpuParticleBuffer pool) {
        if (pool == null) return;
        ensureCapacity(pool.aliveCount);
        this.particleCount = pool.aliveCount;

        positionFloatView.clear();
        velocityFloatView.clear();

        for (int i = 0; i < pool.aliveCount; i++) {
            positionFloatView.put(pool.posX[i]).put(pool.posY[i]).put(pool.posZ[i]).put(1000.0f); // Default rest density
            velocityFloatView.put(pool.velX[i]).put(pool.velY[i]).put(pool.velZ[i]).put(0.0f);    // Default pressure
        }

        positionBuffer.position(0).limit(pool.aliveCount * BYTES_PER_PARTICLE_POS);
        velocityBuffer.position(0).limit(pool.aliveCount * BYTES_PER_PARTICLE_VEL);
        gridBuffer.clear().limit(pool.aliveCount * BYTES_PER_PARTICLE_GRID);
    }

    /**
     * Packs raw primitive float arrays into SSBO direct buffers.
     */
    public void pack(float[] posX, float[] posY, float[] posZ,
                     float[] velX, float[] velY, float[] velZ, int count) {
        ensureCapacity(count);
        this.particleCount = count;

        positionFloatView.clear();
        velocityFloatView.clear();

        for (int i = 0; i < count; i++) {
            positionFloatView.put(posX[i]).put(posY[i]).put(posZ[i]).put(1000.0f);
            velocityFloatView.put(velX[i]).put(velY[i]).put(velZ[i]).put(0.0f);
        }

        positionBuffer.position(0).limit(count * BYTES_PER_PARTICLE_POS);
        velocityBuffer.position(0).limit(count * BYTES_PER_PARTICLE_VEL);
        gridBuffer.clear().limit(count * BYTES_PER_PARTICLE_GRID);
    }

    /**
     * Unpacks simulated positions and velocities back into GpuParticleBuffer.
     */
    public void unpack(GpuParticleBuffer pool) {
        if (pool == null || particleCount == 0) return;
        positionFloatView.position(0);
        velocityFloatView.position(0);

        int count = Math.min(particleCount, pool.capacity);
        for (int i = 0; i < count; i++) {
            pool.posX[i] = positionFloatView.get();
            pool.posY[i] = positionFloatView.get();
            pool.posZ[i] = positionFloatView.get();
            positionFloatView.get(); // skip density

            pool.velX[i] = velocityFloatView.get();
            pool.velY[i] = velocityFloatView.get();
            pool.velZ[i] = velocityFloatView.get();
            velocityFloatView.get(); // skip pressure
        }
    }

    /**
     * Unpacks simulated positions and velocities back into raw float arrays.
     */
    public void unpack(float[] posX, float[] posY, float[] posZ,
                       float[] velX, float[] velY, float[] velZ, int count) {
        positionFloatView.position(0);
        velocityFloatView.position(0);

        int n = Math.min(particleCount, count);
        for (int i = 0; i < n; i++) {
            posX[i] = positionFloatView.get();
            posY[i] = positionFloatView.get();
            posZ[i] = positionFloatView.get();
            positionFloatView.get();

            velX[i] = velocityFloatView.get();
            velY[i] = velocityFloatView.get();
            velZ[i] = velocityFloatView.get();
            velocityFloatView.get();
        }
    }
}
