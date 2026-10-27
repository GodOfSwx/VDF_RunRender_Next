package dev.vdfrunrender.render.compute;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.archetype.vfx.core.DivergenceFreeTurbulence;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.vdfrunrender.VdfRunRenderMod;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL43C;

import java.util.Arrays;

/**
 * OpenGL 4.3+ Compute Shader Backend for GPU particle numerical integration.
 * <p>
 * Offloads gravity, drag, analytical force fields, and lifetime decay to standard SSBOs (std430)
 * on the render thread. Seamlessly falls back to {@link dev.archetype.vfx.core.compute.CpuFallbackComputeBackend}
 * if OpenGL 4.3 is unsupported, headless, or encounters any shader/dispatch error.
 */
public final class Gl43ComputeBackend implements ComputeBackend, AutoCloseable {

    public static final String BACKEND_NAME = "OpenGL 4.3 Compute";
    private static final int INITIAL_GPU_CAPACITY = 2048;

    private boolean initialized;
    private boolean available;
    private boolean failed;
    private boolean dispatchFailureLogged;

    private int program;
    private int posSsbo;
    private int velSsbo;
    private int forceSsbo;
    private int gpuCapacity;

    // Cached uniform locations for particle compute
    private int uParticleCount = -1;
    private int uBaseAcceleration = -1;
    private int uIntegrateAge = -1;
    private int uDampingIsStepFactor = -1;
    private int uDt = -1;
    private final int[] uNoisePhase = new int[ParticleComputeLayout.MAX_FORCE_FIELDS];

    // Dual-pair SSBO handles for fluid simulation
    private final int[] fluidPosDensitySsbo = new int[2];
    private final int[] fluidVelPressureSsbo = new int[2];
    private int fluidGpuCapacity;

    // Fluid Pass 1 Program & Uniforms
    private int fluidDensityPressureProgram;
    private int uFluid1ParticleCount = -1;
    private int uFluid1H = -1;
    private int uFluid1H2 = -1;
    private int uFluid1Poly6 = -1;
    private int uFluid1RestDensity = -1;
    private int uFluid1ParticleMass = -1;
    private int uFluid1SelfDensity = -1;
    private int uFluid1Stiffness = -1;

    // Fluid Pass 2 Program & Uniforms
    private int fluidForcesIntegrateProgram;
    private int uFluid2ParticleCount = -1;
    private int uFluid2H = -1;
    private int uFluid2H2 = -1;
    private int uFluid2Spiky = -1;
    private int uFluid2ViscScale = -1;
    private int uFluid2ParticleMass = -1;
    private int uFluid2SubDt = -1;

    // Zero-allocation GL state restoration cache
    private final int[] prevSsbo = new int[4];
    private final long[] prevOffset = new long[4];
    private final long[] prevSize = new long[4];
    private final int[] scratchInt1 = new int[1];
    private final long[] scratchLong1 = new long[1];

    public Gl43ComputeBackend() {
        Arrays.fill(uNoisePhase, -1);
        if (RenderSystem.isOnRenderThread()) {
            init();
        }
    }

    /**
     * Checks if OpenGL 4.3 capability is supported on current hardware and context.
     *
     * @return true if running on render thread with OpenGL 4.3 capabilities present.
     */
    public boolean checkGl43Supported() {
        return isGl43Supported();
    }

    /**
     * Static capability check for OpenGL 4.3 support.
     */
    public static boolean isGl43Supported() {
        try {
            if (!RenderSystem.isOnRenderThread()) {
                return false;
            }
            return GL.getCapabilities().OpenGL43;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Initializes the OpenGL 4.3 compute shader program and SSBO buffer allocations.
     *
     * @return true if initialization succeeded, false otherwise.
     */
    public synchronized boolean init() {
        if (initialized) {
            return available && !failed;
        }
        if (failed) {
            return false;
        }
        if (!checkGl43Supported()) {
            failed = true;
            available = false;
            return false;
        }

        try {
            if (!createProgram() || !createFluidPrograms()) {
                failed = true;
                available = false;
                return false;
            }
            createBuffers();
            createFluidBuffers();
            initialized = true;
            available = true;
            return true;
        } catch (Throwable t) {
            VdfRunRenderMod.LOGGER.warn("Failed to initialize OpenGL 4.3 Compute Backend: {}", t.getMessage());
            destroyResourcesNow();
            failed = true;
            available = false;
            return false;
        }
    }

    private int compileComputeProgram(String source, String name) {
        int shader = GL20C.glCreateShader(GL43C.GL_COMPUTE_SHADER);
        if (shader == 0) {
            VdfRunRenderMod.LOGGER.warn("Failed to create {} compute shader object (glCreateShader returned 0)", name);
            return 0;
        }

        GL20C.glShaderSource(shader, source);
        GL20C.glCompileShader(shader);
        if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == GL11C.GL_FALSE) {
            String log = GL20C.glGetShaderInfoLog(shader);
            VdfRunRenderMod.LOGGER.warn("{} compute shader compilation failed: {}", name, log);
            GL20C.glDeleteShader(shader);
            return 0;
        }

        int prog = GL20C.glCreateProgram();
        if (prog == 0) {
            VdfRunRenderMod.LOGGER.warn("Failed to create {} compute program object (glCreateProgram returned 0)", name);
            GL20C.glDeleteShader(shader);
            return 0;
        }

        GL20C.glAttachShader(prog, shader);
        GL20C.glLinkProgram(prog);
        if (GL20C.glGetProgrami(prog, GL20C.GL_LINK_STATUS) == GL11C.GL_FALSE) {
            String log = GL20C.glGetProgramInfoLog(prog);
            VdfRunRenderMod.LOGGER.warn("{} compute program linking failed: {}", name, log);
            GL20C.glDetachShader(prog, shader);
            GL20C.glDeleteProgram(prog);
            GL20C.glDeleteShader(shader);
            return 0;
        }

        GL20C.glDetachShader(prog, shader);
        GL20C.glDeleteShader(shader);
        return prog;
    }

    private boolean createProgram() {
        int prog = compileComputeProgram(ParticleComputeLayout.COMPUTE_SHADER_GLSL, "Particle");
        if (prog == 0) {
            return false;
        }
        this.program = prog;

        // Cache uniform locations
        uParticleCount = GL20C.glGetUniformLocation(prog, "particleCount");
        uBaseAcceleration = GL20C.glGetUniformLocation(prog, "baseAcceleration");
        uIntegrateAge = GL20C.glGetUniformLocation(prog, "integrateAge");
        uDampingIsStepFactor = GL20C.glGetUniformLocation(prog, "dampingIsStepFactor");
        uDt = GL20C.glGetUniformLocation(prog, "dt");

        for (int i = 0; i < ParticleComputeLayout.MAX_FORCE_FIELDS; i++) {
            uNoisePhase[i] = GL20C.glGetUniformLocation(prog, "noisePhase[" + i + "]");
        }

        return true;
    }

    private boolean createFluidPrograms() {
        fluidDensityPressureProgram = compileComputeProgram(
                FluidComputeLayout.DENSITY_PRESSURE_SHADER_GLSL, "Fluid Pass 1 (Density/Pressure)");
        if (fluidDensityPressureProgram == 0) {
            return false;
        }

        uFluid1ParticleCount = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "particleCount");
        uFluid1H = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "h");
        uFluid1H2 = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "h2");
        uFluid1Poly6 = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "poly6");
        uFluid1RestDensity = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "restDensity");
        uFluid1ParticleMass = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "particleMass");
        uFluid1SelfDensity = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "selfDensity");
        uFluid1Stiffness = GL20C.glGetUniformLocation(fluidDensityPressureProgram, "stiffness");

        fluidForcesIntegrateProgram = compileComputeProgram(
                FluidComputeLayout.FORCES_INTEGRATE_SHADER_GLSL, "Fluid Pass 2 (Forces/Integrate)");
        if (fluidForcesIntegrateProgram == 0) {
            return false;
        }

        uFluid2ParticleCount = GL20C.glGetUniformLocation(fluidForcesIntegrateProgram, "particleCount");
        uFluid2H = GL20C.glGetUniformLocation(fluidForcesIntegrateProgram, "h");
        uFluid2H2 = GL20C.glGetUniformLocation(fluidForcesIntegrateProgram, "h2");
        uFluid2Spiky = GL20C.glGetUniformLocation(fluidForcesIntegrateProgram, "spiky");
        uFluid2ViscScale = GL20C.glGetUniformLocation(fluidForcesIntegrateProgram, "viscScale");
        uFluid2ParticleMass = GL20C.glGetUniformLocation(fluidForcesIntegrateProgram, "particleMass");
        uFluid2SubDt = GL20C.glGetUniformLocation(fluidForcesIntegrateProgram, "subDt");

        return true;
    }

    private void createBuffers() {
        gpuCapacity = INITIAL_GPU_CAPACITY;
        posSsbo = GL15C.glGenBuffers();
        velSsbo = GL15C.glGenBuffers();
        forceSsbo = GL15C.glGenBuffers();

        if (posSsbo == 0 || velSsbo == 0 || forceSsbo == 0) {
            throw new IllegalStateException("OpenGL returned 0 when generating SSBO handles");
        }

        long posBytes = (long) gpuCapacity * ParticleComputeLayout.BYTES_PER_PARTICLE_POS;
        long velBytes = (long) gpuCapacity * ParticleComputeLayout.BYTES_PER_PARTICLE_VEL;

        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, posSsbo);
        GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, posBytes, GL15C.GL_DYNAMIC_DRAW);

        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, velSsbo);
        GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, velBytes, GL15C.GL_DYNAMIC_DRAW);

        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, forceSsbo);
        GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, ParticleComputeLayout.FORCE_FIELD_BUFFER_BYTES, GL15C.GL_DYNAMIC_DRAW);

        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
    }

    private void createFluidBuffers() {
        fluidGpuCapacity = INITIAL_GPU_CAPACITY;
        long bytes = (long) fluidGpuCapacity * FluidComputeLayout.BYTES_PER_PARTICLE_POS;

        for (int i = 0; i < 2; i++) {
            fluidPosDensitySsbo[i] = GL15C.glGenBuffers();
            fluidVelPressureSsbo[i] = GL15C.glGenBuffers();

            if (fluidPosDensitySsbo[i] == 0 || fluidVelPressureSsbo[i] == 0) {
                throw new IllegalStateException("OpenGL returned 0 when generating fluid SSBO handles at index " + i);
            }

            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidPosDensitySsbo[i]);
            GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, bytes, GL15C.GL_DYNAMIC_DRAW);

            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidVelPressureSsbo[i]);
            GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, bytes, GL15C.GL_DYNAMIC_DRAW);
        }
        GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
    }

    private void ensureFluidGpuCapacity(int particleCount) {
        if (particleCount > fluidGpuCapacity || fluidPosDensitySsbo[0] == 0) {
            int newCap = (int) Math.min(Integer.MAX_VALUE / 16, Math.max((long) fluidGpuCapacity * 2, (long) particleCount + 256));
            fluidGpuCapacity = newCap;
            long bytes = (long) fluidGpuCapacity * FluidComputeLayout.BYTES_PER_PARTICLE_POS;

            for (int i = 0; i < 2; i++) {
                if (fluidPosDensitySsbo[i] != 0) {
                    try { GL15C.glDeleteBuffers(fluidPosDensitySsbo[i]); } catch (Throwable ignored) {}
                    fluidPosDensitySsbo[i] = 0;
                }
                if (fluidVelPressureSsbo[i] != 0) {
                    try { GL15C.glDeleteBuffers(fluidVelPressureSsbo[i]); } catch (Throwable ignored) {}
                    fluidVelPressureSsbo[i] = 0;
                }

                fluidPosDensitySsbo[i] = GL15C.glGenBuffers();
                fluidVelPressureSsbo[i] = GL15C.glGenBuffers();

                if (fluidPosDensitySsbo[i] == 0 || fluidVelPressureSsbo[i] == 0) {
                    throw new IllegalStateException("Failed to generate fluid SSBO handles during expansion at index " + i);
                }

                GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidPosDensitySsbo[i]);
                GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, bytes, GL15C.GL_DYNAMIC_DRAW);

                GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidVelPressureSsbo[i]);
                GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, bytes, GL15C.GL_DYNAMIC_DRAW);
            }
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
        }
    }

    private void ensureGpuCapacity(int particleCount) {
        if (particleCount > gpuCapacity) {
            int newCap = (int) Math.min(Integer.MAX_VALUE / 16, Math.max((long) gpuCapacity * 2, (long) particleCount + 256));
            gpuCapacity = newCap;
            long posBytes = (long) gpuCapacity * ParticleComputeLayout.BYTES_PER_PARTICLE_POS;
            long velBytes = (long) gpuCapacity * ParticleComputeLayout.BYTES_PER_PARTICLE_VEL;

            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, posSsbo);
            GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, posBytes, GL15C.GL_DYNAMIC_DRAW);

            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, velSsbo);
            GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, velBytes, GL15C.GL_DYNAMIC_DRAW);
        }
    }

    @Override
    public BackendType backendType() {
        return BackendType.GPU;
    }

    @Override
    public String name() {
        return BACKEND_NAME;
    }

    @Override
    public boolean isAvailable() {
        if (!initialized && !failed && RenderSystem.isOnRenderThread()) {
            init();
        }
        return available && !failed && initialized;
    }

    @Override
    public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
        return false;
    }

    @Override
    public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, dev.archetype.vfx.core.SphFluidSpec spec) {
        if (!supportsFluidSpec(spec)) return false;
        return stepFluidInternal(layout, dt, substeps,
                (float) spec.smoothingRadius(), (float) spec.restDensity(),
                (float) spec.particleMass(), (float) spec.viscosity(), (float) spec.stiffness());
    }

    static boolean supportsFluidSpec(dev.archetype.vfx.core.SphFluidSpec spec) {
        return spec != null
                && spec.solver() == dev.archetype.vfx.core.SphFluidSpec.Solver.WCSPH
                && spec.surfaceTension() <= 0.0
                && spec.viscosity() <= 0.0;
    }

    @Override
    public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                             float smoothingRadius, float restDensity, float particleMass, float viscosity) {
        float defaultStiffness = 200.0f / (restDensity > 1e-4f ? restDensity : 1.0f);
        return stepFluidInternal(layout, dt, substeps, smoothingRadius, restDensity, particleMass, viscosity, defaultStiffness);
    }

    private boolean stepFluidInternal(FluidComputeLayout layout, float dt, int substeps,
                                     float smoothingRadius, float restDensity, float particleMass, float viscosity, float stiffness) {
        if (!isAvailable() || !RenderSystem.isOnRenderThread()) {
            return false;
        }
        if (layout == null) {
            return true;
        }
        if (layout.particleCount == 0 || dt <= 0.0f || substeps <= 0) {
            return true;
        }
        if (layout.particleCount < 0) {
            return false;
        }

        int particleCount = layout.particleCount;
        int bytes = particleCount * FluidComputeLayout.BYTES_PER_PARTICLE_POS;

        // Validate staging direct buffers
        if (layout.positionBuffer == null || layout.velocityBuffer == null ||
            !layout.positionBuffer.isDirect() || !layout.velocityBuffer.isDirect() ||
            layout.positionBuffer.capacity() < bytes || layout.velocityBuffer.capacity() < bytes) {
            return false;
        }

        int previousProgram = 0;
        int previousGenericSsbo = 0;
        try {
            GL11C.glGetIntegerv(GL20C.GL_CURRENT_PROGRAM, scratchInt1);
            previousProgram = scratchInt1[0];
        } catch (Throwable ignored) {}
        try {
            GL11C.glGetIntegerv(GL43C.GL_SHADER_STORAGE_BUFFER_BINDING, scratchInt1);
            previousGenericSsbo = scratchInt1[0];
        } catch (Throwable ignored) {}
        for (int i = 0; i < 4; i++) {
            try {
                GL30C.glGetIntegeri_v(GL43C.GL_SHADER_STORAGE_BUFFER_BINDING, i, scratchInt1);
                prevSsbo[i] = scratchInt1[0];
            } catch (Throwable ignored) {
                prevSsbo[i] = 0;
            }
            try {
                GL32C.glGetInteger64i_v(GL43C.GL_SHADER_STORAGE_BUFFER_START, i, scratchLong1);
                prevOffset[i] = scratchLong1[0];
            } catch (Throwable ignored) {
                prevOffset[i] = 0;
            }
            try {
                GL32C.glGetInteger64i_v(GL43C.GL_SHADER_STORAGE_BUFFER_SIZE, i, scratchLong1);
                prevSize[i] = scratchLong1[0];
            } catch (Throwable ignored) {
                prevSize[i] = 0;
            }
        }

        try {
            ensureFluidGpuCapacity(particleCount);

            // 1. Initial upload into buffer pair 0
            layout.positionBuffer.position(0);
            layout.positionBuffer.limit(bytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidPosDensitySsbo[0]);
            GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.positionBuffer);

            layout.velocityBuffer.position(0);
            layout.velocityBuffer.limit(bytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidVelPressureSsbo[0]);
            GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.velocityBuffer);

            // 2. Precompute kernel factors matching CpuFallbackComputeBackend
            float h = smoothingRadius > 1e-4f ? smoothingRadius : 0.2f;
            float h2 = h * h;
            float subDt = dt / (float) substeps;
            float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
            float spiky = -45.0f / ((float) Math.PI * (float) Math.pow(h, 6));
            float selfDensity = particleMass * poly6 * (float) Math.pow(h2, 3);
            float viscScale = viscosity * particleMass * (45.0f / ((float) Math.PI * (float) Math.pow(h, 6)));

            int numGroupsX = (particleCount + 255) / 256;
            int readIdx = 0;
            int writeIdx = 1;

            // 3. Substep Ping-Pong Loop
            for (int step = 0; step < substeps; step++) {
                // Pass 1: densityPressure(readIdx)
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 0, fluidPosDensitySsbo[readIdx]);
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 1, fluidVelPressureSsbo[readIdx]);

                GL20C.glUseProgram(fluidDensityPressureProgram);
                if (uFluid1ParticleCount != -1) GL30C.glUniform1ui(uFluid1ParticleCount, particleCount);
                if (uFluid1H != -1) GL20C.glUniform1f(uFluid1H, h);
                if (uFluid1H2 != -1) GL20C.glUniform1f(uFluid1H2, h2);
                if (uFluid1Poly6 != -1) GL20C.glUniform1f(uFluid1Poly6, poly6);
                if (uFluid1RestDensity != -1) GL20C.glUniform1f(uFluid1RestDensity, restDensity);
                if (uFluid1ParticleMass != -1) GL20C.glUniform1f(uFluid1ParticleMass, particleMass);
                if (uFluid1SelfDensity != -1) GL20C.glUniform1f(uFluid1SelfDensity, selfDensity);
                if (uFluid1Stiffness != -1) GL20C.glUniform1f(uFluid1Stiffness, stiffness);

                GL43C.glDispatchCompute(numGroupsX, 1, 1);
                ComputeRegistry.recordGlDispatch();
                GL43C.glMemoryBarrier(GL43C.GL_SHADER_STORAGE_BARRIER_BIT);

                // Pass 2: forcesIntegrate(readIdx -> writeIdx)
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 0, fluidPosDensitySsbo[readIdx]);
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 1, fluidVelPressureSsbo[readIdx]);
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 2, fluidPosDensitySsbo[writeIdx]);
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 3, fluidVelPressureSsbo[writeIdx]);

                GL20C.glUseProgram(fluidForcesIntegrateProgram);
                if (uFluid2ParticleCount != -1) GL30C.glUniform1ui(uFluid2ParticleCount, particleCount);
                if (uFluid2H != -1) GL20C.glUniform1f(uFluid2H, h);
                if (uFluid2H2 != -1) GL20C.glUniform1f(uFluid2H2, h2);
                if (uFluid2Spiky != -1) GL20C.glUniform1f(uFluid2Spiky, spiky);
                if (uFluid2ViscScale != -1) GL20C.glUniform1f(uFluid2ViscScale, viscScale);
                if (uFluid2ParticleMass != -1) GL20C.glUniform1f(uFluid2ParticleMass, particleMass);
                if (uFluid2SubDt != -1) GL20C.glUniform1f(uFluid2SubDt, subDt);

                GL43C.glDispatchCompute(numGroupsX, 1, 1);
                ComputeRegistry.recordGlDispatch();
                GL43C.glMemoryBarrier(GL43C.GL_SHADER_STORAGE_BARRIER_BIT);

                // Swap indices
                int temp = readIdx;
                readIdx = writeIdx;
                writeIdx = temp;
            }

            // 4. Memory barrier for CPU readback visibility
            GL43C.glMemoryBarrier(GL43C.GL_SHADER_STORAGE_BARRIER_BIT | GL43C.GL_BUFFER_UPDATE_BARRIER_BIT);

            // 5. Readback from readIdx (always holds latest state)
            layout.positionBuffer.position(0);
            layout.positionBuffer.limit(bytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidPosDensitySsbo[readIdx]);
            GL15C.glGetBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.positionBuffer);

            layout.velocityBuffer.position(0);
            layout.velocityBuffer.limit(bytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, fluidVelPressureSsbo[readIdx]);
            GL15C.glGetBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.velocityBuffer);

            // Reset buffer limits and positions to capacity
            layout.positionBuffer.clear();
            layout.velocityBuffer.clear();
            if (layout.positionFloatView != null) layout.positionFloatView.clear();
            if (layout.velocityFloatView != null) layout.velocityFloatView.clear();

            return true;
        } catch (Throwable t) {
            if (!dispatchFailureLogged) {
                dispatchFailureLogged = true;
                VdfRunRenderMod.LOGGER.warn("OpenGL 4.3 fluid compute dispatch failed; falling back to CPU", t);
            }
            return false;
        } finally {
            if (layout != null) {
                if (layout.positionBuffer != null) try { layout.positionBuffer.clear(); } catch (Throwable ignored) {}
                if (layout.velocityBuffer != null) try { layout.velocityBuffer.clear(); } catch (Throwable ignored) {}
                if (layout.positionFloatView != null) try { layout.positionFloatView.clear(); } catch (Throwable ignored) {}
                if (layout.velocityFloatView != null) try { layout.velocityFloatView.clear(); } catch (Throwable ignored) {}
            }
            for (int i = 0; i < 4; i++) {
                int bId = prevSsbo[i];
                long bOff = prevOffset[i];
                long bSz = prevSize[i];
                try {
                    if (bId == 0) {
                        GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, i, 0);
                    } else if (bSz > 0) {
                        GL30C.glBindBufferRange(GL43C.GL_SHADER_STORAGE_BUFFER, i, bId, bOff, bSz);
                    } else {
                        GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, i, bId);
                    }
                } catch (Throwable ignored) {}
            }
            try {
                GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, Math.max(0, previousGenericSsbo));
            } catch (Throwable ignored) {}
            try {
                GL20C.glUseProgram(Math.max(0, previousProgram));
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public boolean stepParticles(ParticleComputeLayout layout, float dt) {
        if (layout == null) {
            return true;
        }
        if (layout.particleCount == 0 || dt <= 0.0f) {
            return true;
        }
        if (layout.particleCount < 0 || !isAvailable() || !RenderSystem.isOnRenderThread()) {
            return false;
        }

        int previousProgram = 0;
        try {
            GL11C.glGetIntegerv(GL20C.GL_CURRENT_PROGRAM, scratchInt1);
            previousProgram = scratchInt1[0];
        } catch (Throwable ignored) {
        }

        try {
            int particleCount = layout.particleCount;
            int posBytes = particleCount * ParticleComputeLayout.BYTES_PER_PARTICLE_POS;
            int velBytes = particleCount * ParticleComputeLayout.BYTES_PER_PARTICLE_VEL;

            ensureGpuCapacity(particleCount);

            // Upload position buffer
            layout.positionBuffer.position(0);
            layout.positionBuffer.limit(posBytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, posSsbo);
            GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.positionBuffer);

            // Upload velocity buffer
            layout.velocityBuffer.position(0);
            layout.velocityBuffer.limit(velBytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, velSsbo);
            GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.velocityBuffer);

            // Explicitly sync timestep dt into the SSBO header (offset 8 / float index 2)
            if (layout.forceFieldFloatView != null && layout.forceFieldFloatView.capacity() > 2) {
                layout.forceFieldFloatView.put(2, dt);
            } else if (layout.forceFieldBuffer != null && layout.forceFieldBuffer.capacity() >= 12) {
                layout.forceFieldBuffer.putFloat(8, dt);
            }

            // Upload force field buffer
            layout.forceFieldBuffer.position(0);
            layout.forceFieldBuffer.limit(ParticleComputeLayout.FORCE_FIELD_BUFFER_BYTES);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, forceSsbo);
            GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.forceFieldBuffer);

            // Bind buffers to base indices
            GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 0, posSsbo);
            GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 1, velSsbo);
            GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 2, forceSsbo);

            // Activate compute shader program
            GL20C.glUseProgram(program);

            // Upload uniforms
            if (uParticleCount != -1) {
                GL30C.glUniform1ui(uParticleCount, particleCount);
            }
            if (uBaseAcceleration != -1) {
                GL20C.glUniform3f(uBaseAcceleration, layout.accelerationX, layout.accelerationY, layout.accelerationZ);
            }
            if (uIntegrateAge != -1) {
                GL20C.glUniform1i(uIntegrateAge, layout.integrateAge ? 1 : 0);
            }
            if (uDampingIsStepFactor != -1) {
                GL20C.glUniform1i(uDampingIsStepFactor, layout.dampingIsStepFactor ? 1 : 0);
            }
            if (uDt != -1) {
                GL20C.glUniform1f(uDt, dt);
            }

            int rawFieldCount = layout.forceFieldIntView.get(0);
            int activeFields = Math.min(Math.max(0, rawFieldCount), ParticleComputeLayout.MAX_FORCE_FIELDS);
            for (int f = 0; f < activeFields; f++) {
                int seed = layout.forceFieldIntView.get(4 + f * 12 + 11);
                float px = (float) DivergenceFreeTurbulence.phase(seed, 0);
                float py = (float) DivergenceFreeTurbulence.phase(seed, 1);
                float pz = (float) DivergenceFreeTurbulence.phase(seed, 2);
                if (uNoisePhase[f] != -1) {
                    GL20C.glUniform3f(uNoisePhase[f], px, py, pz);
                }
            }

            // Dispatch compute
            int numGroupsX = (particleCount + 255) / 256;
            GL43C.glDispatchCompute(numGroupsX, 1, 1);
            ComputeRegistry.recordGlDispatch();

            // Synchronization barrier
            GL43C.glMemoryBarrier(GL43C.GL_SHADER_STORAGE_BARRIER_BIT | GL43C.GL_BUFFER_UPDATE_BARRIER_BIT);

            // Readback
            layout.positionBuffer.position(0);
            layout.positionBuffer.limit(posBytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, posSsbo);
            GL15C.glGetBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.positionBuffer);

            layout.velocityBuffer.position(0);
            layout.velocityBuffer.limit(velBytes);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, velSsbo);
            GL15C.glGetBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, layout.velocityBuffer);

            // Reset buffer positions and limits to capacity so checkCopy passes in commitDispatch
            layout.positionBuffer.clear();
            layout.velocityBuffer.clear();
            if (layout.positionFloatView != null) layout.positionFloatView.clear();
            if (layout.velocityFloatView != null) layout.velocityFloatView.clear();
            if (layout.forceFieldBuffer != null) layout.forceFieldBuffer.clear();
            if (layout.forceFieldFloatView != null) layout.forceFieldFloatView.clear();
            if (layout.forceFieldIntView != null) layout.forceFieldIntView.clear();

            return true;
        } catch (Throwable t) {
            if (!dispatchFailureLogged) {
                dispatchFailureLogged = true;
                VdfRunRenderMod.LOGGER.warn("OpenGL 4.3 particle compute dispatch failed; falling back to CPU", t);
            }
            return false;
        } finally {
            if (layout != null) {
                if (layout.positionBuffer != null) try { layout.positionBuffer.clear(); } catch (Throwable ignored) {}
                if (layout.velocityBuffer != null) try { layout.velocityBuffer.clear(); } catch (Throwable ignored) {}
                if (layout.positionFloatView != null) try { layout.positionFloatView.clear(); } catch (Throwable ignored) {}
                if (layout.velocityFloatView != null) try { layout.velocityFloatView.clear(); } catch (Throwable ignored) {}
                if (layout.forceFieldBuffer != null) try { layout.forceFieldBuffer.clear(); } catch (Throwable ignored) {}
                if (layout.forceFieldFloatView != null) try { layout.forceFieldFloatView.clear(); } catch (Throwable ignored) {}
                if (layout.forceFieldIntView != null) try { layout.forceFieldIntView.clear(); } catch (Throwable ignored) {}
            }
            try { GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 0, 0); } catch (Throwable ignored) {}
            try { GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 1, 0); } catch (Throwable ignored) {}
            try { GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 2, 0); } catch (Throwable ignored) {}
            try { GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0); } catch (Throwable ignored) {}
            try {
                GL20C.glUseProgram(Math.max(0, previousProgram));
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void close() {
        available = false;
        if (RenderSystem.isOnRenderThread()) {
            destroyResourcesNow();
        } else {
            RenderSystem.recordRenderCall(this::destroyResourcesNow);
        }
    }

    private synchronized void destroyResourcesNow() {
        if (posSsbo != 0) {
            try { GL15C.glDeleteBuffers(posSsbo); } catch (Throwable ignored) {}
            posSsbo = 0;
        }
        if (velSsbo != 0) {
            try { GL15C.glDeleteBuffers(velSsbo); } catch (Throwable ignored) {}
            velSsbo = 0;
        }
        if (forceSsbo != 0) {
            try { GL15C.glDeleteBuffers(forceSsbo); } catch (Throwable ignored) {}
            forceSsbo = 0;
        }
        if (program != 0) {
            try { GL20C.glDeleteProgram(program); } catch (Throwable ignored) {}
            program = 0;
        }

        for (int i = 0; i < 2; i++) {
            if (fluidPosDensitySsbo[i] != 0) {
                try { GL15C.glDeleteBuffers(fluidPosDensitySsbo[i]); } catch (Throwable ignored) {}
                fluidPosDensitySsbo[i] = 0;
            }
            if (fluidVelPressureSsbo[i] != 0) {
                try { GL15C.glDeleteBuffers(fluidVelPressureSsbo[i]); } catch (Throwable ignored) {}
                fluidVelPressureSsbo[i] = 0;
            }
        }
        if (fluidDensityPressureProgram != 0) {
            try { GL20C.glDeleteProgram(fluidDensityPressureProgram); } catch (Throwable ignored) {}
            fluidDensityPressureProgram = 0;
        }
        if (fluidForcesIntegrateProgram != 0) {
            try { GL20C.glDeleteProgram(fluidForcesIntegrateProgram); } catch (Throwable ignored) {}
            fluidForcesIntegrateProgram = 0;
        }

        initialized = false;
        available = false;
        gpuCapacity = 0;
        fluidGpuCapacity = 0;
        uParticleCount = -1;
        uBaseAcceleration = -1;
        uIntegrateAge = -1;
        uDampingIsStepFactor = -1;
        uDt = -1;
        Arrays.fill(uNoisePhase, -1);

        uFluid1ParticleCount = -1;
        uFluid1H = -1;
        uFluid1H2 = -1;
        uFluid1Poly6 = -1;
        uFluid1RestDensity = -1;
        uFluid1ParticleMass = -1;
        uFluid1SelfDensity = -1;

        uFluid2ParticleCount = -1;
        uFluid2H = -1;
        uFluid2H2 = -1;
        uFluid2Spiky = -1;
        uFluid2ViscScale = -1;
        uFluid2ParticleMass = -1;
        uFluid2SubDt = -1;
    }

    public int getProgram() {
        return program;
    }

    public int getGpuCapacity() {
        return gpuCapacity;
    }

    public int[] getFluidPosDensitySsbo() {
        return fluidPosDensitySsbo;
    }

    public int[] getFluidVelPressureSsbo() {
        return fluidVelPressureSsbo;
    }

    public int getFluidDensityPressureProgram() {
        return fluidDensityPressureProgram;
    }

    public int getFluidForcesIntegrateProgram() {
        return fluidForcesIntegrateProgram;
    }

    public int getFluidGpuCapacity() {
        return fluidGpuCapacity;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public boolean isFailed() {
        return failed;
    }
}
