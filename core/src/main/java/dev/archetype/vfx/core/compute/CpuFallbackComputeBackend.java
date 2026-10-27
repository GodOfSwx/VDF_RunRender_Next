package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.DihedralConstraint;
import dev.archetype.vfx.core.SpatialHashGrid;
import dev.archetype.vfx.core.SphFluidSpec;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

/**
 * Pure-Java reference implementation of {@link ComputeBackend}.
 * <p>
 * Provides distance/dihedral XPBD cloth and WCSPH reference passes operating on
 * standard SSBO direct byte buffers without requiring GPU drivers or native OpenGL contexts.
 * Guaranteed zero-heap allocation during steady-state simulation ticks.
 */
public final class CpuFallbackComputeBackend implements ComputeBackend, AutoCloseable {

    public static final CpuFallbackComputeBackend INSTANCE = new CpuFallbackComputeBackend();
    private static final dev.archetype.vfx.core.Model.ParticleForceFieldType[] FORCE_TYPES = dev.archetype.vfx.core.Model.ParticleForceFieldType.values();
    private final double[] particleAcceleration = new double[3], particleNoise = new double[3];

    // Reusable scratch arrays for zero-heap XPBD Cloth solving
    private float[] posX = new float[256];
    private float[] posY = new float[256];
    private float[] posZ = new float[256];
    private float[] prevX = new float[256];
    private float[] prevY = new float[256];
    private float[] prevZ = new float[256];
    private float[] velX = new float[256];
    private float[] velY = new float[256];
    private float[] velZ = new float[256];
    private float[] invMass = new float[256];
    private final double[] hingePositions = new double[12];
    private final double[] hingeGradient = new double[12];

    // Reusable scratch arrays for zero-heap Fluid solving
    private float[] fPosX = new float[512];
    private float[] fPosY = new float[512];
    private float[] fPosZ = new float[512];
    private float[] fVelX = new float[512];
    private float[] fVelY = new float[512];
    private float[] fVelZ = new float[512];
    private float[] fDensity = new float[512];
    private float[] fPressure = new float[512];
    private float[] fAccelX = new float[512];
    private float[] fAccelY = new float[512];
    private float[] fAccelZ = new float[512];
    private float[] fNormX = new float[512];
    private float[] fNormY = new float[512];
    private float[] fNormZ = new float[512];
    private float[] pbfBeforeX = new float[512];
    private float[] pbfBeforeY = new float[512];
    private float[] pbfBeforeZ = new float[512];
    private float[] pbfLambda = new float[512];
    private float[] pbfCorrX = new float[512];
    private float[] pbfCorrY = new float[512];
    private float[] pbfCorrZ = new float[512];
    private float[] fViscWeight = new float[512];
    private FluidParticleForceGatherPool fluidParticleForceGatherPool;

    @Override
    public BackendType backendType() {
        return BackendType.CPU;
    }

    @Override
    public String name() {
        return "CPU-Fallback";
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public synchronized void close() {
        if (fluidParticleForceGatherPool != null) {
            fluidParticleForceGatherPool.close();
            fluidParticleForceGatherPool = null;
        }
    }

    private void ensureClothScratchCapacity(int n) {
        if (posX.length < n) {
            int newCap = Math.max(posX.length * 2, n + 64);
            posX = new float[newCap];
            posY = new float[newCap];
            posZ = new float[newCap];
            prevX = new float[newCap];
            prevY = new float[newCap];
            prevZ = new float[newCap];
            velX = new float[newCap];
            velY = new float[newCap];
            velZ = new float[newCap];
            invMass = new float[newCap];
        }
    }

    private SpatialHashGrid fluidGrid = new SpatialHashGrid(1024);

    private void ensureFluidScratchCapacity(int n) {
        if (fPosX.length < n) {
            int newCap = Math.max(fPosX.length * 2, n + 128);
            fPosX = new float[newCap];
            fPosY = new float[newCap];
            fPosZ = new float[newCap];
            fVelX = new float[newCap];
            fVelY = new float[newCap];
            fVelZ = new float[newCap];
            fDensity = new float[newCap];
            fPressure = new float[newCap];
            fAccelX = new float[newCap];
            fAccelY = new float[newCap];
            fAccelZ = new float[newCap];
            fNormX = new float[newCap];
            fNormY = new float[newCap];
            fNormZ = new float[newCap];
            pbfBeforeX = new float[newCap];
            pbfBeforeY = new float[newCap];
            pbfBeforeZ = new float[newCap];
            pbfLambda = new float[newCap];
            pbfCorrX = new float[newCap];
            pbfCorrY = new float[newCap];
            pbfCorrZ = new float[newCap];
            fViscWeight = new float[newCap];
        }
        if (fluidGrid == null || fluidGrid.capacity() < n) {
            int newCap = Math.max(fluidGrid != null ? fluidGrid.capacity() * 2 : 1024, n + 128);
            fluidGrid = new SpatialHashGrid(newCap);
        }
    }

    @Override
    public synchronized boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
        if (layout == null || layout.vertexCount == 0 || dt <= 0 || substeps <= 0) return true;
        int n = layout.vertexCount;
        ensureClothScratchCapacity(n);

        FloatBuffer posBuf = layout.positionFloatView;
        FloatBuffer prevBuf = layout.prevPositionFloatView;
        FloatBuffer kinBuf = layout.kinematicsFloatView;

        posBuf.position(0);
        prevBuf.position(0);
        kinBuf.position(0);

        for (int i = 0; i < n; i++) {
            posX[i] = posBuf.get();
            posY[i] = posBuf.get();
            posZ[i] = posBuf.get();
            posBuf.get(); // skip pad

            prevX[i] = prevBuf.get();
            prevY[i] = prevBuf.get();
            prevZ[i] = prevBuf.get();
            prevBuf.get();

            invMass[i] = kinBuf.get();
            velX[i] = kinBuf.get();
            velY[i] = kinBuf.get();
            velZ[i] = kinBuf.get();
        }

        float subDt = dt / (float) substeps;
        float subDt2 = subDt * subDt;

        IntBuffer distInts = layout.distanceConstraintsIntView;
        FloatBuffer distFloats = layout.distanceConstraintsFloatView;
        int distCount = layout.distanceConstraintCount;
        FloatBuffer bendFloats = layout.bendingConstraintsFloatView;
        IntBuffer bendInts = layout.bendingConstraintsIntView;
        int bendCount = layout.bendingConstraintCount;

        for (int step = 0; step < substeps; step++) {
            // 1. Predict positions & gravity
            for (int i = 0; i < n; i++) {
                if (invMass[i] == 0.0f) continue;
                prevX[i] = posX[i];
                prevY[i] = posY[i];
                prevZ[i] = posZ[i];

                velY[i] += gravityY * subDt;
                posX[i] += velX[i] * subDt;
                posY[i] += velY[i] * subDt;
                posZ[i] += velZ[i] * subDt;
            }

            // Multipliers live for one substep, across all projection iterations.
            for (int c = 0; c < distCount; c++) distFloats.put(c * 8 + 6, 0);
            for (int c = 0; c < bendCount; c++) bendFloats.put(c * 8 + 6, 0);
            for (int iteration = 0; iteration < Math.max(1, layout.solverIterations); iteration++) {
                // 2. Solve Distance Constraints
                if (distCount > 0 && distInts != null) {
                    for (int c = 0; c < distCount; c++) {
                        int intOffset = c * 8;   // 8 ints = 32 bytes
                        int floatOffset = c * 8; // 8 floats = 32 bytes
    
                        int i1 = distInts.get(intOffset);
                        int i2 = distInts.get(intOffset + 1);
    
                        float w1 = invMass[i1];
                        float w2 = invMass[i2];
                        float wSum = w1 + w2;
                        if (wSum == 0.0f) continue;
    
                        float restLen = distFloats.get(floatOffset + 4);
                        float compliance = distFloats.get(floatOffset + 5);
                        float alphaTilde = compliance / subDt2;
    
                        float dx = posX[i1] - posX[i2];
                        float dy = posY[i1] - posY[i2];
                        float dz = posZ[i1] - posZ[i2];
                        float currentLen = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                        if (currentLen < 1e-7f) continue;
    
                        float constraint = currentLen - restLen;
                        float lambda = distFloats.get(floatOffset + 6);
                        float deltaLambda = (-constraint - alphaTilde * lambda) / (wSum + alphaTilde);
                        distFloats.put(floatOffset + 6, lambda + deltaLambda);
    
                        float invLen = 1.0f / currentLen;
                        float corrX = dx * invLen * deltaLambda;
                        float corrY = dy * invLen * deltaLambda;
                        float corrZ = dz * invLen * deltaLambda;
    
                        posX[i1] += corrX * w1;
                        posY[i1] += corrY * w1;
                        posZ[i1] += corrZ * w1;
    
                        posX[i2] -= corrX * w2;
                        posY[i2] -= corrY * w2;
                        posZ[i2] -= corrZ * w2;
                    }
                }
                for (int c = 0; c < bendCount; c++) solveBending(bendInts, bendFloats, c, subDt2);
            }

            // 3. Update Velocities
            float invSubDt = 1.0f / subDt;
            for (int i = 0; i < n; i++) {
                if (invMass[i] == 0.0f) continue;
                velX[i] = (posX[i] - prevX[i]) * invSubDt;
                velY[i] = (posY[i] - prevY[i]) * invSubDt;
                velZ[i] = (posZ[i] - prevZ[i]) * invSubDt;
            }
        }

        // Write back to direct buffers
        posBuf.position(0);
        prevBuf.position(0);
        kinBuf.position(0);

        for (int i = 0; i < n; i++) {
            posBuf.put(posX[i]).put(posY[i]).put(posZ[i]).put(0.0f);
            prevBuf.put(prevX[i]).put(prevY[i]).put(prevZ[i]).put(0.0f);
            kinBuf.put(invMass[i]).put(velX[i]).put(velY[i]).put(velZ[i]);
        }

        return true;
    }

    private void solveBending(IntBuffer indices, FloatBuffer parameters, int constraint, float dt2) {
        int offset = constraint * 8;
        // Layout stores shared edge first, followed by the two opposite vertices.
        for (int v = 0; v < 4; v++) {
            int node = indices.get(offset + v);
            hingePositions[v * 3] = posX[node];
            hingePositions[v * 3 + 1] = posY[node];
            hingePositions[v * 3 + 2] = posZ[node];
        }
        double angle = DihedralConstraint.angleAndGradient(hingePositions, 2, 3, 0, 1, hingeGradient);
        if (!Double.isFinite(angle)) return;
        double error = Math.atan2(Math.sin(angle - parameters.get(offset + 4)), Math.cos(angle - parameters.get(offset + 4)));
        double alpha = parameters.get(offset + 5) / dt2;
        double denominator = alpha;
        for (int v = 0; v < 4; v++) {
            int node = indices.get(offset + (v + 2) % 4), g = v * 3;
            denominator += invMass[node] * (hingeGradient[g] * hingeGradient[g]
                    + hingeGradient[g + 1] * hingeGradient[g + 1] + hingeGradient[g + 2] * hingeGradient[g + 2]);
        }
        if (denominator <= 1e-20) return;
        double lambda = parameters.get(offset + 6);
        double delta = (-error - alpha * lambda) / denominator;
        parameters.put(offset + 6, (float) (lambda + delta));
        for (int v = 0; v < 4; v++) {
            int node = indices.get(offset + (v + 2) % 4), g = v * 3;
            double scale = invMass[node] * delta;
            posX[node] += (float) (scale * hingeGradient[g]);
            posY[node] += (float) (scale * hingeGradient[g + 1]);
            posZ[node] += (float) (scale * hingeGradient[g + 2]);
        }
    }

    @Override
    public synchronized boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                             float smoothingRadius, float restDensity, float particleMass, float viscosity) {
        if (layout == null || layout.particleCount == 0 || dt <= 0 || substeps <= 0) return true;
        int n = layout.particleCount;
        ensureFluidScratchCapacity(n);

        FloatBuffer posBuf = layout.positionFloatView;
        FloatBuffer velBuf = layout.velocityFloatView;

        posBuf.position(0);
        velBuf.position(0);

        for (int i = 0; i < n; i++) {
            fPosX[i] = posBuf.get();
            fPosY[i] = posBuf.get();
            fPosZ[i] = posBuf.get();
            fDensity[i] = posBuf.get();

            fVelX[i] = velBuf.get();
            fVelY[i] = velBuf.get();
            fVelZ[i] = velBuf.get();
            fPressure[i] = velBuf.get();
        }

        float h = smoothingRadius > 1e-4f ? smoothingRadius : 0.2f;
        float h2 = h * h;
        float subDt = dt / (float) substeps;
        float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
        float spiky = -45.0f / ((float) Math.PI * (float) Math.pow(h, 6));

        for (int step = 0; step < substeps; step++) {
            // 1. Compute SPH Densities and Pressures
            for (int i = 0; i < n; i++) {
                float rho = particleMass * poly6 * (float) Math.pow(h2, 3);
                for (int j = 0; j < n; j++) {
                    if (i == j) continue;
                    float dx = fPosX[i] - fPosX[j];
                    float dy = fPosY[i] - fPosY[j];
                    float dz = fPosZ[i] - fPosZ[j];
                    float r2 = dx * dx + dy * dy + dz * dz;
                    if (r2 < h2) {
                        float diff = h2 - r2;
                        rho += particleMass * poly6 * diff * diff * diff;
                    }
                }
                fDensity[i] = Math.max(restDensity * 0.5f, rho);
                // Tait equation of state: P = B * ( (rho / rho_0)^gamma - 1 )
                float ratio = fDensity[i] / restDensity;
                fPressure[i] = Math.max(0.0f, 200.0f * (ratio - 1.0f));
            }

            // 2. All forces read the same positions/velocities at the start of the substep.
            for (int i = 0; i < n; i++) {
                float fx = 0.0f, fy = -9.81f * fDensity[i], fz = 0.0f;
                for (int j = 0; j < n; j++) {
                    if (i == j) continue;
                    float dx = fPosX[i] - fPosX[j];
                    float dy = fPosY[i] - fPosY[j];
                    float dz = fPosZ[i] - fPosZ[j];
                    float r2 = dx * dx + dy * dy + dz * dz;
                    if (r2 < h2 && r2 > 1e-8f) {
                        float r = (float) Math.sqrt(r2);
                        float hr = h - r;
                        // Spiky kernel gradient: gradW = spiky * (h - r)^2 * (dr / r)
                        float gradW = spiky * hr * hr / r;
                        float pressureFactor = -particleMass * (fPressure[i] + fPressure[j]) / (2.0f * fDensity[j]) * gradW;
                        fx += pressureFactor * dx;
                        fy += pressureFactor * dy;
                        fz += pressureFactor * dz;

                        // Viscosity
                        float viscFactor = viscosity * particleMass * (45.0f / ((float) Math.PI * (float) Math.pow(h, 6))) * hr / fDensity[j];
                        fx += viscFactor * (fVelX[j] - fVelX[i]);
                        fy += viscFactor * (fVelY[j] - fVelY[i]);
                        fz += viscFactor * (fVelZ[j] - fVelZ[i]);
                    }
                }

                // Acceleration = force / density
                float invRho = 1.0f / fDensity[i];
                fAccelX[i] = fx * invRho;
                fAccelY[i] = fy * invRho;
                fAccelZ[i] = fz * invRho;
            }
            // 3. Integrate only after all accelerations have been computed.
            for (int i = 0; i < n; i++) {
                fVelX[i] += fAccelX[i] * subDt;
                fVelY[i] += fAccelY[i] * subDt;
                fVelZ[i] += fAccelZ[i] * subDt;

                fPosX[i] += fVelX[i] * subDt;
                fPosY[i] += fVelY[i] * subDt;
                fPosZ[i] += fVelZ[i] * subDt;
            }
        }

        // Write back to direct buffers
        posBuf.position(0);
        velBuf.position(0);

        for (int i = 0; i < n; i++) {
            posBuf.put(fPosX[i]).put(fPosY[i]).put(fPosZ[i]).put(fDensity[i]);
            velBuf.put(fVelX[i]).put(fVelY[i]).put(fVelZ[i]).put(fPressure[i]);
        }

        return true;
    }

    @Override
    public synchronized boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, SphFluidSpec spec) {
        if (layout == null || layout.particleCount == 0 || dt <= 0 || substeps <= 0 || spec == null) return true;
        int n = layout.particleCount;
        ensureFluidScratchCapacity(n);

        FloatBuffer posBuf = layout.positionFloatView;
        FloatBuffer velBuf = layout.velocityFloatView;

        posBuf.position(0);
        velBuf.position(0);

        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

        for (int i = 0; i < n; i++) {
            float px = posBuf.get();
            float py = posBuf.get();
            float pz = posBuf.get();
            fPosX[i] = px;
            fPosY[i] = py;
            fPosZ[i] = pz;
            fDensity[i] = posBuf.get();
            if (px < minX) minX = px;
            if (px > maxX) maxX = px;
            if (py < minY) minY = py;
            if (py > maxY) maxY = py;
            if (pz < minZ) minZ = pz;
            if (pz > maxZ) maxZ = pz;

            fVelX[i] = velBuf.get();
            fVelY[i] = velBuf.get();
            fVelZ[i] = velBuf.get();
            fPressure[i] = velBuf.get();
        }

        float h = spec.smoothingRadius() > 1e-4 ? (float) spec.smoothingRadius() : 0.2f;
        float h2 = h * h;
        float subDt = dt / (float) substeps;
        float mass = (float) spec.particleMass();
        float restDensity = (float) spec.restDensity();
        float viscosity = (float) spec.viscosity();
        float stiffness = (float) spec.stiffness();
        float surfaceTension = (float) spec.surfaceTension();

        float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
        float spiky = 45.0f / ((float) Math.PI * (float) Math.pow(h, 6));
        float selfDensity = mass * poly6 * (float) Math.pow(h2, 3);
        float cohesionScale = 32.0f / ((float) Math.PI * (float) Math.pow(h, 9));
        float cohesionOffset = cohesionScale * (float) Math.pow(h, 6) / 64.0f;

        float spanX = Math.max(0.0f, maxX - minX);
        float spanY = Math.max(0.0f, maxY - minY);
        float spanZ = Math.max(0.0f, maxZ - minZ);
        float cellsX = Math.max(1.0f, spanX / h);
        float cellsY = Math.max(1.0f, spanY / h);
        float cellsZ = Math.max(1.0f, spanZ / h);
        float cellVolume = cellsX * cellsY * cellsZ;

        boolean useSpatialHash = (n > 256) && (cellVolume >= 150.0f);
        boolean densityAlwaysAtFloor = spec.solver() == SphFluidSpec.Solver.WCSPH
                && canProveDensityAtFloor(n, h2, mass, poly6, selfDensity, restDensity);
        boolean viscosityWeightsAlwaysOne = spec.solver() == SphFluidSpec.Solver.WCSPH && viscosity > 0.0f
                && canProveViscosityWeightsOne(n, h, mass, spiky, restDensity, viscosity, subDt);

        if (spec.solver() == SphFluidSpec.Solver.PBF) {
            float rho0 = restDensity;
            float relaxation = (float) spec.relaxation();
            float artificialPressure = (float) spec.artificialPressure();
            float reference = poly6 * (float) Math.pow(h2 - 0.09f * h2, 3);
            int iterations = spec.iterations();
            if (useSpatialHash) {
                stepPbfSpatialHash(n, substeps, subDt, h, h2, mass, poly6, spiky, selfDensity, rho0, relaxation,
                        artificialPressure, reference, iterations, viscosity, surfaceTension, cohesionScale, cohesionOffset);
            } else {
                stepPbfAllPairs(n, substeps, subDt, h, h2, mass, poly6, spiky, selfDensity, rho0, relaxation,
                        artificialPressure, reference, iterations, viscosity, surfaceTension, cohesionScale, cohesionOffset);
            }
        } else {
            if (useSpatialHash) {
                stepWcsphSpatialHash(n, substeps, subDt, h, h2, mass, poly6, spiky, selfDensity, restDensity,
                        stiffness, viscosity, surfaceTension, cohesionScale, cohesionOffset,
                        densityAlwaysAtFloor, viscosityWeightsAlwaysOne);
            } else {
                stepWcsphAllPairs(n, substeps, subDt, h, h2, mass, poly6, spiky, selfDensity, restDensity,
                        stiffness, viscosity, surfaceTension, cohesionScale, cohesionOffset,
                        densityAlwaysAtFloor, viscosityWeightsAlwaysOne);
            }
        }

        posBuf.position(0);
        velBuf.position(0);

        for (int i = 0; i < n; i++) {
            posBuf.put(fPosX[i]).put(fPosY[i]).put(fPosZ[i]).put(fDensity[i]);
            velBuf.put(fVelX[i]).put(fVelY[i]).put(fVelZ[i]).put(fPressure[i]);
        }

        return true;
    }

    private void integrateEuler(int n, float subDt) {
        for (int i = 0; i < n; i++) {
            fVelX[i] += fAccelX[i] * subDt;
            fVelY[i] += fAccelY[i] * subDt;
            fVelZ[i] += fAccelZ[i] * subDt;

            fPosX[i] += fVelX[i] * subDt;
            fPosY[i] += fVelY[i] * subDt;
            fPosZ[i] += fVelZ[i] * subDt;
        }
    }

    private void computeNormalsAllPairs(int n, float h, float h2, float mass, float poly6) {
        Arrays.fill(fNormX, 0, n, 0.0f);
        Arrays.fill(fNormY, 0, n, 0.0f);
        Arrays.fill(fNormZ, 0, n, 0.0f);
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                float q = h2 - r2;
                if (q <= 0.0f || r2 < 1e-12f) continue;
                float g = 6.0f * h * mass * poly6 * q * q;
                float wi = g / fDensity[j], wj = g / fDensity[i];
                fNormX[i] += wi * rx; fNormY[i] += wi * ry; fNormZ[i] += wi * rz;
                fNormX[j] -= wj * rx; fNormY[j] -= wj * ry; fNormZ[j] -= wj * rz;
            }
        }
    }

    private void computeNormalsSpatialHash(int n, float h, float h2, float mass, float poly6) {
        Arrays.fill(fNormX, 0, n, 0.0f);
        Arrays.fill(fNormY, 0, n, 0.0f);
        Arrays.fill(fNormZ, 0, n, 0.0f);
        for (int i = 0; i < n; i++) {
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (j <= i || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            float q = h2 - r2;
                            if (q <= 0.0f || r2 < 1e-12f) continue;
                            float g = 6.0f * h * mass * poly6 * q * q;
                            float wi = g / fDensity[j], wj = g / fDensity[i];
                            fNormX[i] += wi * rx; fNormY[i] += wi * ry; fNormZ[i] += wi * rz;
                            fNormX[j] -= wj * rx; fNormY[j] -= wj * ry; fNormZ[j] -= wj * rz;
                        }
                    }
                }
            }
        }
    }

    private void computeViscosityWeightsAllPairs(int n, float h, float h2, float mass, float spiky, float viscosity, float subDt) {
        Arrays.fill(fViscWeight, 0, n, 0.0f);
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 < h2 && r2 > 1e-8f) {
                    float r = (float) Math.sqrt(r2);
                    float hr = h - r;
                    float w = viscosity * mass * spiky * hr / (fDensity[i] * fDensity[j]);
                    fViscWeight[i] += w;
                    fViscWeight[j] += w;
                }
            }
        }
        for (int i = 0; i < n; i++) {
            float sw = fViscWeight[i] * subDt;
            fViscWeight[i] = sw > 0.5f ? 0.5f / sw : 1.0f;
        }
    }

    private void computeViscosityWeightsSpatialHash(int n, float h, float h2, float mass, float spiky, float viscosity, float subDt) {
        Arrays.fill(fViscWeight, 0, n, 0.0f);
        for (int i = 0; i < n; i++) {
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (j <= i || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            if (r2 < h2 && r2 > 1e-8f) {
                                float r = (float) Math.sqrt(r2);
                                float hr = h - r;
                                float w = viscosity * mass * spiky * hr / (fDensity[i] * fDensity[j]);
                                fViscWeight[i] += w;
                                fViscWeight[j] += w;
                            }
                        }
                    }
                }
            }
        }
        for (int i = 0; i < n; i++) {
            float sw = fViscWeight[i] * subDt;
            fViscWeight[i] = sw > 0.5f ? 0.5f / sw : 1.0f;
        }
    }

    private void computeWcsphDensityAllPairs(int n, float h2, float mass, float poly6, float selfDensity, float restDensity, float stiffness) {
        Arrays.fill(fDensity, 0, n, selfDensity);
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 < h2) {
                    float diff = h2 - r2;
                    float contrib = mass * poly6 * diff * diff * diff;
                    fDensity[i] += contrib;
                    fDensity[j] += contrib;
                }
            }
        }
        for (int i = 0; i < n; i++) {
            fDensity[i] = Math.max(restDensity * 0.5f, fDensity[i]);
            fPressure[i] = stiffness == 0.0f ? 0.0f : Math.max(0.0f, stiffness * (fDensity[i] - restDensity));
        }
    }

    private void computeWcsphDensitySpatialHash(int n, float h, float h2, float mass, float poly6, float selfDensity, float restDensity, float stiffness) {
        Arrays.fill(fDensity, 0, n, selfDensity);
        for (int i = 0; i < n; i++) {
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (j <= i || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            if (r2 < h2) {
                                float diff = h2 - r2;
                                float contrib = mass * poly6 * diff * diff * diff;
                                fDensity[i] += contrib;
                                fDensity[j] += contrib;
                            }
                        }
                    }
                }
            }
        }
        for (int i = 0; i < n; i++) {
            fDensity[i] = Math.max(restDensity * 0.5f, fDensity[i]);
            fPressure[i] = stiffness == 0.0f ? 0.0f : Math.max(0.0f, stiffness * (fDensity[i] - restDensity));
        }
    }

    private void computeWcsphForcesAllPairs(int n, float h, float h2, float mass, float spiky, float viscosity,
                                           float surfaceTension, float restDensity, float cohesionScale, float cohesionOffset) {
        Arrays.fill(fAccelX, 0, n, 0.0f);
        Arrays.fill(fAccelY, 0, n, -9.81f);
        Arrays.fill(fAccelZ, 0, n, 0.0f);

        boolean hasSurfaceTension = surfaceTension > 0.0f;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 < h2 && r2 > 1e-8f) {
                    float r = (float) Math.sqrt(r2);
                    float hr = h - r;
                    float gradW = spiky * hr * hr / r;
                    float force = mass * (fPressure[i] + fPressure[j]) / (2.0f * fDensity[i] * fDensity[j]) * gradW;
                    float visc = viscosity > 0.0f ? (viscosity * mass * spiky * hr / (fDensity[i] * fDensity[j])) * Math.min(fViscWeight[i], fViscWeight[j]) : 0.0f;
                    float fx = force * rx + visc * (fVelX[j] - fVelX[i]);
                    float fy = force * ry + visc * (fVelY[j] - fVelY[i]);
                    float fz = force * rz + visc * (fVelZ[j] - fVelZ[i]);

                    if (hasSurfaceTension && r > 1e-6f) {
                        float q = hr;
                        float kernel = cohesionScale * q * q * q * r * r * r;
                        if (r <= h * 0.5f) kernel = 2.0f * kernel - cohesionOffset;
                        float gamma = surfaceTension * 2.0f * restDensity / (fDensity[i] + fDensity[j]);
                        fx -= gamma * (mass * kernel * rx / r + (fNormX[i] - fNormX[j]));
                        fy -= gamma * (mass * kernel * ry / r + (fNormY[i] - fNormY[j]));
                        fz -= gamma * (mass * kernel * rz / r + (fNormZ[i] - fNormZ[j]));
                    }

                    fAccelX[i] += fx; fAccelY[i] += fy; fAccelZ[i] += fz;
                    fAccelX[j] -= fx; fAccelY[j] -= fy; fAccelZ[j] -= fz;
                }
            }
        }
    }

    private void computeUniformDensityViscousForcesAllPairs(int n, float h, float h2, float mass,
                                                            float spiky, float viscosity, float restDensity) {
        Arrays.fill(fAccelX, 0, n, 0.0f);
        Arrays.fill(fAccelY, 0, n, -9.81f);
        Arrays.fill(fAccelZ, 0, n, 0.0f);

        float viscosityScale = viscosity * mass * spiky;
        float densityFloor = restDensity * 0.5f;
        float densityProduct = densityFloor * densityFloor;
        FluidParticleForceGatherPool gatherPool = fluidGatherPoolFor(n);
        if (gatherPool != null && gatherPool.gatherAndAccumulate(n, fPosX, fPosY, fPosZ, fVelX, fVelY, fVelZ,
                fAccelX, fAccelY, fAccelZ, h, h2, viscosityScale, densityProduct)) {
            return;
        }
        float[] positionX = fPosX;
        float[] positionY = fPosY;
        float[] positionZ = fPosZ;
        float[] velocityX = fVelX;
        float[] velocityY = fVelY;
        float[] velocityZ = fVelZ;
        float[] accelerationX = fAccelX;
        float[] accelerationY = fAccelY;
        float[] accelerationZ = fAccelZ;
        for (int i = 0; i < n; i++) {
            float positionXi = positionX[i];
            float positionYi = positionY[i];
            float positionZi = positionZ[i];
            float velocityXi = velocityX[i];
            float velocityYi = velocityY[i];
            float velocityZi = velocityZ[i];
            float accelerationXi = accelerationX[i];
            float accelerationYi = accelerationY[i];
            float accelerationZi = accelerationZ[i];
            for (int j = i + 1; j < n; j++) {
                float rx = positionXi - positionX[j];
                float ry = positionYi - positionY[j];
                float rz = positionZi - positionZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 < h2 && r2 > 1e-8f) {
                    float r = (float) Math.sqrt(r2);
                    float hr = h - r;
                    float viscosityNumerator = viscosityScale * hr;
                    float visc = viscosityNumerator / densityProduct;
                    float fx = 0.0f * rx + visc * (velocityX[j] - velocityXi);
                    float fy = 0.0f * ry + visc * (velocityY[j] - velocityYi);
                    float fz = 0.0f * rz + visc * (velocityZ[j] - velocityZi);

                    accelerationXi += fx; accelerationYi += fy; accelerationZi += fz;
                    accelerationX[j] -= fx; accelerationY[j] -= fy; accelerationZ[j] -= fz;
                }
            }
            accelerationX[i] = accelerationXi;
            accelerationY[i] = accelerationYi;
            accelerationZ[i] = accelerationZi;
        }
    }

    private FluidParticleForceGatherPool fluidGatherPoolFor(int n) {
        int workerCount = FluidParticleForceGatherPool.recommendedWorkerCount();
        if (n < FluidParticleForceGatherPool.MIN_PARTICLES || n > FluidParticleForceGatherPool.MAX_PARTICLES
                || workerCount == 0) {
            return null;
        }
        if (fluidParticleForceGatherPool == null) {
            fluidParticleForceGatherPool = new FluidParticleForceGatherPool(workerCount);
        }
        return fluidParticleForceGatherPool;
    }

    private void computeWcsphForcesSpatialHash(int n, float h, float h2, float mass, float spiky, float viscosity,
                                              float surfaceTension, float restDensity, float cohesionScale, float cohesionOffset) {
        Arrays.fill(fAccelX, 0, n, 0.0f);
        Arrays.fill(fAccelY, 0, n, -9.81f);
        Arrays.fill(fAccelZ, 0, n, 0.0f);

        boolean hasSurfaceTension = surfaceTension > 0.0f;
        for (int i = 0; i < n; i++) {
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (j <= i || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            if (r2 < h2 && r2 > 1e-8f) {
                                float r = (float) Math.sqrt(r2);
                                float hr = h - r;
                                float gradW = spiky * hr * hr / r;
                                float force = mass * (fPressure[i] + fPressure[j]) / (2.0f * fDensity[i] * fDensity[j]) * gradW;
                                float visc = viscosity > 0.0f ? (viscosity * mass * spiky * hr / (fDensity[i] * fDensity[j])) * Math.min(fViscWeight[i], fViscWeight[j]) : 0.0f;
                                float fx = force * rx + visc * (fVelX[j] - fVelX[i]);
                                float fy = force * ry + visc * (fVelY[j] - fVelY[i]);
                                float fz = force * rz + visc * (fVelZ[j] - fVelZ[i]);

                                if (hasSurfaceTension && r > 1e-6f) {
                                    float q = hr;
                                    float kernel = cohesionScale * q * q * q * r * r * r;
                                    if (r <= h * 0.5f) kernel = 2.0f * kernel - cohesionOffset;
                                    float gamma = surfaceTension * 2.0f * restDensity / (fDensity[i] + fDensity[j]);
                                    fx -= gamma * (mass * kernel * rx / r + (fNormX[i] - fNormX[j]));
                                    fy -= gamma * (mass * kernel * ry / r + (fNormY[i] - fNormY[j]));
                                    fz -= gamma * (mass * kernel * rz / r + (fNormZ[i] - fNormZ[j]));
                                }

                                fAccelX[i] += fx; fAccelY[i] += fy; fAccelZ[i] += fz;
                                fAccelX[j] -= fx; fAccelY[j] -= fy; fAccelZ[j] -= fz;
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean canProveDensityAtFloor(int n, float h2, float mass, float poly6,
                                                   float selfDensity, float restDensity) {
        float floor = restDensity * 0.5f;
        if (!Float.isFinite(floor) || floor <= 0.0f || !Float.isFinite(selfDensity) || selfDensity < 0.0f) {
            return false;
        }
        float maxContribution = mass * poly6;
        maxContribution *= h2;
        maxContribution *= h2;
        maxContribution *= h2;
        if (!Float.isFinite(maxContribution) || maxContribution < 0.0f) return false;

        float densityUpperBound = selfDensity;
        for (int neighbor = 1; neighbor < n; neighbor++) {
            // Each float addition rounds monotonically; nextUp keeps the bound conservative.
            densityUpperBound = Math.nextUp(densityUpperBound + maxContribution);
            if (!Float.isFinite(densityUpperBound) || densityUpperBound >= floor) return false;
        }
        return densityUpperBound < floor;
    }

    private static boolean canProveViscosityWeightsOne(int n, float h, float mass, float spiky,
                                                        float restDensity, float viscosity, float subDt) {
        float densityFloor = restDensity * 0.5f;
        float densityProductFloor = densityFloor * densityFloor;
        if (!Float.isFinite(densityProductFloor) || densityProductFloor <= 0.0f
                || !Float.isFinite(subDt) || subDt <= 0.0f) return false;

        float maxWeight = viscosity * mass;
        maxWeight *= spiky;
        maxWeight *= h;
        maxWeight /= densityProductFloor;
        if (!Float.isFinite(maxWeight) || maxWeight < 0.0f) return false;
        if (maxWeight == 0.0f) return true;

        float rowWeightUpperBound = 0.0f;
        for (int neighbor = 1; neighbor < n; neighbor++) {
            // hr <= h and density is at least restDensity/2 for every particle.
            rowWeightUpperBound = Math.nextUp(rowWeightUpperBound + maxWeight);
            if (!Float.isFinite(rowWeightUpperBound)) return false;
        }
        float scaledWeightUpperBound = Math.nextUp(rowWeightUpperBound * subDt);
        return Float.isFinite(scaledWeightUpperBound) && scaledWeightUpperBound <= 0.5f;
    }

    private void setWcsphDensityAtFloor(int n, float restDensity, float stiffness) {
        float densityFloor = restDensity * 0.5f;
        Arrays.fill(fDensity, 0, n, densityFloor);
        float pressure = stiffness == 0.0f ? 0.0f : Math.max(0.0f, stiffness * (densityFloor - restDensity));
        Arrays.fill(fPressure, 0, n, pressure);
    }

    private void stepWcsphAllPairs(int n, int substeps, float subDt, float h, float h2, float mass, float poly6,
                                   float spiky, float selfDensity, float restDensity, float stiffness,
                                   float viscosity, float surfaceTension, float cohesionScale, float cohesionOffset,
                                   boolean densityAlwaysAtFloor, boolean viscosityWeightsAlwaysOne) {
        for (int step = 0; step < substeps; step++) {
            if (densityAlwaysAtFloor) setWcsphDensityAtFloor(n, restDensity, stiffness);
            else computeWcsphDensityAllPairs(n, h2, mass, poly6, selfDensity, restDensity, stiffness);
            if (surfaceTension > 0.0f) {
                computeNormalsAllPairs(n, h, h2, mass, poly6);
            }
            if (viscosity > 0.0f) {
                if (viscosityWeightsAlwaysOne) Arrays.fill(fViscWeight, 0, n, 1.0f);
                else computeViscosityWeightsAllPairs(n, h, h2, mass, spiky, viscosity, subDt);
            }
            if (densityAlwaysAtFloor && surfaceTension == 0.0f && viscosity > 0.0f && viscosityWeightsAlwaysOne) {
                computeUniformDensityViscousForcesAllPairs(n, h, h2, mass, spiky, viscosity, restDensity);
            } else {
                computeWcsphForcesAllPairs(n, h, h2, mass, spiky, viscosity, surfaceTension, restDensity, cohesionScale, cohesionOffset);
            }
            integrateEuler(n, subDt);
        }
    }

    private void stepWcsphSpatialHash(int n, int substeps, float subDt, float h, float h2, float mass, float poly6,
                                      float spiky, float selfDensity, float restDensity, float stiffness,
                                      float viscosity, float surfaceTension, float cohesionScale, float cohesionOffset,
                                      boolean densityAlwaysAtFloor, boolean viscosityWeightsAlwaysOne) {
        for (int step = 0; step < substeps; step++) {
            // The density pass used to own grid construction. Keep the grid lifecycle here so
            // density shortcuts still leave valid buckets for normals, viscosity and forces.
            fluidGrid.rebuild(n, fPosX, fPosY, fPosZ, h);
            if (densityAlwaysAtFloor) setWcsphDensityAtFloor(n, restDensity, stiffness);
            else computeWcsphDensitySpatialHash(n, h, h2, mass, poly6, selfDensity, restDensity, stiffness);
            if (surfaceTension > 0.0f) {
                computeNormalsSpatialHash(n, h, h2, mass, poly6);
            }
            if (viscosity > 0.0f) {
                if (viscosityWeightsAlwaysOne) Arrays.fill(fViscWeight, 0, n, 1.0f);
                else computeViscosityWeightsSpatialHash(n, h, h2, mass, spiky, viscosity, subDt);
            }
            computeWcsphForcesSpatialHash(n, h, h2, mass, spiky, viscosity, surfaceTension, restDensity, cohesionScale, cohesionOffset);
            integrateEuler(n, subDt);
        }
    }

    private void computePbfPrepassDensityAllPairs(int n, float h2, float mass, float poly6, float selfDensity) {
        Arrays.fill(fDensity, 0, n, selfDensity);
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 < h2) {
                    float diff = h2 - r2;
                    float contrib = mass * poly6 * diff * diff * diff;
                    fDensity[i] += contrib;
                    fDensity[j] += contrib;
                }
            }
        }
    }

    private void computePbfPrepassDensitySpatialHash(int n, float h, float h2, float mass, float poly6, float selfDensity) {
        fluidGrid.rebuild(n, fPosX, fPosY, fPosZ, h);
        Arrays.fill(fDensity, 0, n, selfDensity);
        for (int i = 0; i < n; i++) {
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (j <= i || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            if (r2 < h2) {
                                float diff = h2 - r2;
                                float contrib = mass * poly6 * diff * diff * diff;
                                fDensity[i] += contrib;
                                fDensity[j] += contrib;
                            }
                        }
                    }
                }
            }
        }
    }

    private void computePbfPrepassForcesAllPairs(int n, float h, float h2, float mass, float spiky, float viscosity,
                                                 float surfaceTension, float restDensity, float cohesionScale, float cohesionOffset) {
        boolean hasSurfaceTension = surfaceTension > 0.0f;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 < h2 && r2 > 1e-12f) {
                    float r = (float) Math.sqrt(r2);
                    float hr = h - r;
                    float fx = 0.0f, fy = 0.0f, fz = 0.0f;
                    if (viscosity > 0.0f) {
                        float visc = (viscosity * mass * spiky * hr / (fDensity[i] * fDensity[j])) * Math.min(fViscWeight[i], fViscWeight[j]);
                        fx += visc * (fVelX[j] - fVelX[i]);
                        fy += visc * (fVelY[j] - fVelY[i]);
                        fz += visc * (fVelZ[j] - fVelZ[i]);
                    }
                    if (hasSurfaceTension) {
                        float q = hr;
                        float kernel = cohesionScale * q * q * q * r * r * r;
                        if (r <= h * 0.5f) kernel = 2.0f * kernel - cohesionOffset;
                        float gamma = surfaceTension * 2.0f * restDensity / (fDensity[i] + fDensity[j]);
                        fx -= gamma * (mass * kernel * rx / r + (fNormX[i] - fNormX[j]));
                        fy -= gamma * (mass * kernel * ry / r + (fNormY[i] - fNormY[j]));
                        fz -= gamma * (mass * kernel * rz / r + (fNormZ[i] - fNormZ[j]));
                    }
                    fAccelX[i] += fx; fAccelY[i] += fy; fAccelZ[i] += fz;
                    fAccelX[j] -= fx; fAccelY[j] -= fy; fAccelZ[j] -= fz;
                }
            }
        }
    }

    private void computePbfPrepassForcesSpatialHash(int n, float h, float h2, float mass, float spiky, float viscosity,
                                                   float surfaceTension, float restDensity, float cohesionScale, float cohesionOffset) {
        boolean hasSurfaceTension = surfaceTension > 0.0f;
        for (int i = 0; i < n; i++) {
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (j <= i || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            if (r2 < h2 && r2 > 1e-12f) {
                                float r = (float) Math.sqrt(r2);
                                float hr = h - r;
                                float fx = 0.0f, fy = 0.0f, fz = 0.0f;
                                if (viscosity > 0.0f) {
                                    float visc = (viscosity * mass * spiky * hr / (fDensity[i] * fDensity[j])) * Math.min(fViscWeight[i], fViscWeight[j]);
                                    fx += visc * (fVelX[j] - fVelX[i]);
                                    fy += visc * (fVelY[j] - fVelY[i]);
                                    fz += visc * (fVelZ[j] - fVelZ[i]);
                                }
                                if (hasSurfaceTension) {
                                    float q = hr;
                                    float kernel = cohesionScale * q * q * q * r * r * r;
                                    if (r <= h * 0.5f) kernel = 2.0f * kernel - cohesionOffset;
                                    float gamma = surfaceTension * 2.0f * restDensity / (fDensity[i] + fDensity[j]);
                                    fx -= gamma * (mass * kernel * rx / r + (fNormX[i] - fNormX[j]));
                                    fy -= gamma * (mass * kernel * ry / r + (fNormY[i] - fNormY[j]));
                                    fz -= gamma * (mass * kernel * rz / r + (fNormZ[i] - fNormZ[j]));
                                }
                                fAccelX[i] += fx; fAccelY[i] += fy; fAccelZ[i] += fz;
                                fAccelX[j] -= fx; fAccelY[j] -= fy; fAccelZ[j] -= fz;
                            }
                        }
                    }
                }
            }
        }
    }

    private void pbfPredictPositions(int n, float subDt) {
        for (int i = 0; i < n; i++) {
            pbfBeforeX[i] = fPosX[i];
            pbfBeforeY[i] = fPosY[i];
            pbfBeforeZ[i] = fPosZ[i];

            fVelX[i] += fAccelX[i] * subDt;
            fVelY[i] += fAccelY[i] * subDt;
            fVelZ[i] += fAccelZ[i] * subDt;

            fPosX[i] += fVelX[i] * subDt;
            fPosY[i] += fVelY[i] * subDt;
            fPosZ[i] += fVelZ[i] * subDt;
        }
    }

    private void pbfSolveLambdaAllPairs(int n, float h, float h2, float mass, float poly6, float spiky,
                                        float rho0, float relaxation, float selfDensity) {
        for (int i = 0; i < n; i++) {
            float rho = selfDensity;
            float gx = 0.0f, gy = 0.0f, gz = 0.0f, sum = 0.0f;
            for (int j = 0; j < n; j++) {
                if (i == j) continue;
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 >= h2) continue;
                float q = h2 - r2;
                rho += mass * poly6 * q * q * q;
                float r = (float) Math.sqrt(r2);
                float g = r > 1e-6f ? -mass / rho0 * spiky * (h - r) * (h - r) / r : 0.0f;
                float xg = g * rx, yg = g * ry, zg = g * rz;
                gx += xg; gy += yg; gz += zg;
                sum += xg * xg + yg * yg + zg * zg;
            }
            fDensity[i] = Math.max(rho0 * 0.5f, rho);
            fPressure[i] = 0.0f;
            float constraint = Math.max(0.0f, rho / rho0 - 1.0f);
            pbfLambda[i] = -constraint / (sum + gx * gx + gy * gy + gz * gz + relaxation);
        }
    }

    private void pbfSolveLambdaSpatialHash(int n, float h, float h2, float mass, float poly6, float spiky,
                                           float rho0, float relaxation, float selfDensity) {
        for (int i = 0; i < n; i++) {
            float rho = selfDensity;
            float gx = 0.0f, gy = 0.0f, gz = 0.0f, sum = 0.0f;
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (i == j || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            if (r2 >= h2) continue;
                            float q = h2 - r2;
                            rho += mass * poly6 * q * q * q;
                            float r = (float) Math.sqrt(r2);
                            float g = r > 1e-6f ? -mass / rho0 * spiky * (h - r) * (h - r) / r : 0.0f;
                            float xg = g * rx, yg = g * ry, zg = g * rz;
                            gx += xg; gy += yg; gz += zg;
                            sum += xg * xg + yg * yg + zg * zg;
                        }
                    }
                }
            }
            fDensity[i] = Math.max(rho0 * 0.5f, rho);
            fPressure[i] = 0.0f;
            float constraint = Math.max(0.0f, rho / rho0 - 1.0f);
            pbfLambda[i] = -constraint / (sum + gx * gx + gy * gy + gz * gz + relaxation);
        }
    }

    private void pbfSolveCorrectionsAllPairs(int n, float h, float h2, float mass, float poly6, float spiky,
                                             float rho0, float artificialPressure, float reference) {
        float limit = 0.25f * h;
        for (int i = 0; i < n; i++) {
            float cxCorrection = 0.0f, cyCorrection = 0.0f, czCorrection = 0.0f;
            for (int j = 0; j < n; j++) {
                if (i == j) continue;
                float rx = fPosX[i] - fPosX[j];
                float ry = fPosY[i] - fPosY[j];
                float rz = fPosZ[i] - fPosZ[j];
                float r2 = rx * rx + ry * ry + rz * rz;
                if (r2 >= h2 || r2 < 1e-12f) continue;
                float r = (float) Math.sqrt(r2);
                float ratio = poly6 * (float) Math.pow(h2 - r2, 3) / reference;
                float scorr = -artificialPressure * (float) Math.pow(ratio, 4);
                float g = -mass / rho0 * spiky * (h - r) * (h - r) / r * (pbfLambda[i] + pbfLambda[j] + scorr);
                cxCorrection += g * rx; cyCorrection += g * ry; czCorrection += g * rz;
            }
            float len = (float) Math.sqrt(cxCorrection * cxCorrection + cyCorrection * cyCorrection + czCorrection * czCorrection);
            if (len > limit) {
                float scale = limit / len;
                cxCorrection *= scale; cyCorrection *= scale; czCorrection *= scale;
            }
            pbfCorrX[i] = cxCorrection; pbfCorrY[i] = cyCorrection; pbfCorrZ[i] = czCorrection;
        }
    }

    private void pbfSolveCorrectionsSpatialHash(int n, float h, float h2, float mass, float poly6, float spiky,
                                                float rho0, float artificialPressure, float reference) {
        float limit = 0.25f * h;
        for (int i = 0; i < n; i++) {
            float cxCorrection = 0.0f, cyCorrection = 0.0f, czCorrection = 0.0f;
            int cx0 = fluidGrid.x(i), cy0 = fluidGrid.y(i), cz0 = fluidGrid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = fluidGrid.head(cx, cy, cz); j >= 0; j = fluidGrid.next(j)) {
                            if (i == j || !fluidGrid.matches(j, cx, cy, cz)) continue;
                            float rx = fPosX[i] - fPosX[j];
                            float ry = fPosY[i] - fPosY[j];
                            float rz = fPosZ[i] - fPosZ[j];
                            float r2 = rx * rx + ry * ry + rz * rz;
                            if (r2 >= h2 || r2 < 1e-12f) continue;
                            float r = (float) Math.sqrt(r2);
                            float ratio = poly6 * (float) Math.pow(h2 - r2, 3) / reference;
                            float scorr = -artificialPressure * (float) Math.pow(ratio, 4);
                            float g = -mass / rho0 * spiky * (h - r) * (h - r) / r * (pbfLambda[i] + pbfLambda[j] + scorr);
                            cxCorrection += g * rx; cyCorrection += g * ry; czCorrection += g * rz;
                        }
                    }
                }
            }
            float len = (float) Math.sqrt(cxCorrection * cxCorrection + cyCorrection * cyCorrection + czCorrection * czCorrection);
            if (len > limit) {
                float scale = limit / len;
                cxCorrection *= scale; cyCorrection *= scale; czCorrection *= scale;
            }
            pbfCorrX[i] = cxCorrection; pbfCorrY[i] = cyCorrection; pbfCorrZ[i] = czCorrection;
        }
    }

    private void pbfApplyCorrections(int n) {
        for (int i = 0; i < n; i++) {
            fPosX[i] += pbfCorrX[i];
            fPosY[i] += pbfCorrY[i];
            fPosZ[i] += pbfCorrZ[i];
        }
    }

    private void pbfUpdateVelocities(int n, float subDt) {
        for (int i = 0; i < n; i++) {
            fVelX[i] = (fPosX[i] - pbfBeforeX[i]) / subDt;
            fVelY[i] = (fPosY[i] - pbfBeforeY[i]) / subDt;
            fVelZ[i] = (fPosZ[i] - pbfBeforeZ[i]) / subDt;
        }
    }

    private void stepPbfAllPairs(int n, int substeps, float subDt, float h, float h2, float mass, float poly6,
                                 float spiky, float selfDensity, float rho0, float relaxation,
                                 float artificialPressure, float reference, int iterations,
                                 float viscosity, float surfaceTension, float cohesionScale, float cohesionOffset) {
        for (int step = 0; step < substeps; step++) {
            Arrays.fill(fAccelX, 0, n, 0.0f);
            Arrays.fill(fAccelY, 0, n, -9.81f);
            Arrays.fill(fAccelZ, 0, n, 0.0f);

            if (viscosity > 0.0f || surfaceTension > 0.0f) {
                computePbfPrepassDensityAllPairs(n, h2, mass, poly6, selfDensity);
                if (surfaceTension > 0.0f) {
                    computeNormalsAllPairs(n, h, h2, mass, poly6);
                }
                if (viscosity > 0.0f) {
                    computeViscosityWeightsAllPairs(n, h, h2, mass, spiky, viscosity, subDt);
                }
                computePbfPrepassForcesAllPairs(n, h, h2, mass, spiky, viscosity, surfaceTension, rho0, cohesionScale, cohesionOffset);
            }

            pbfPredictPositions(n, subDt);

            for (int iter = 0; iter < iterations; iter++) {
                pbfSolveLambdaAllPairs(n, h, h2, mass, poly6, spiky, rho0, relaxation, selfDensity);
                pbfSolveCorrectionsAllPairs(n, h, h2, mass, poly6, spiky, rho0, artificialPressure, reference);
                pbfApplyCorrections(n);
            }

            pbfUpdateVelocities(n, subDt);
        }
    }

    private void stepPbfSpatialHash(int n, int substeps, float subDt, float h, float h2, float mass, float poly6,
                                    float spiky, float selfDensity, float rho0, float relaxation,
                                    float artificialPressure, float reference, int iterations,
                                    float viscosity, float surfaceTension, float cohesionScale, float cohesionOffset) {
        for (int step = 0; step < substeps; step++) {
            Arrays.fill(fAccelX, 0, n, 0.0f);
            Arrays.fill(fAccelY, 0, n, -9.81f);
            Arrays.fill(fAccelZ, 0, n, 0.0f);

            if (viscosity > 0.0f || surfaceTension > 0.0f) {
                computePbfPrepassDensitySpatialHash(n, h, h2, mass, poly6, selfDensity);
                if (surfaceTension > 0.0f) {
                    computeNormalsSpatialHash(n, h, h2, mass, poly6);
                }
                if (viscosity > 0.0f) {
                    computeViscosityWeightsSpatialHash(n, h, h2, mass, spiky, viscosity, subDt);
                }
                computePbfPrepassForcesSpatialHash(n, h, h2, mass, spiky, viscosity, surfaceTension, rho0, cohesionScale, cohesionOffset);
            }

            pbfPredictPositions(n, subDt);

            for (int iter = 0; iter < iterations; iter++) {
                fluidGrid.rebuild(n, fPosX, fPosY, fPosZ, h);
                pbfSolveLambdaSpatialHash(n, h, h2, mass, poly6, spiky, rho0, relaxation, selfDensity);
                pbfSolveCorrectionsSpatialHash(n, h, h2, mass, poly6, spiky, rho0, artificialPressure, reference);
                pbfApplyCorrections(n);
            }

            pbfUpdateVelocities(n, subDt);
        }
    }

    // Reusable scratch arrays for zero-heap Particle solving
    private float[] pPosX = new float[1024];
    private float[] pPosY = new float[1024];
    private float[] pPosZ = new float[1024];
    private float[] pAge = new float[1024];
    private float[] pVelX = new float[1024];
    private float[] pVelY = new float[1024];
    private float[] pVelZ = new float[1024];
    private float[] pLife = new float[1024];

    private void ensureParticleScratchCapacity(int n) {
        if (pPosX.length < n) {
            int cap = Math.max(pPosX.length * 2, n + 512);
            pPosX = new float[cap]; pPosY = new float[cap]; pPosZ = new float[cap]; pAge = new float[cap];
            pVelX = new float[cap]; pVelY = new float[cap]; pVelZ = new float[cap]; pLife = new float[cap];
        }
    }

    @Override
    public synchronized boolean stepParticles(ParticleComputeLayout layout, float dt) {
        if (layout == null || layout.particleCount == 0 || dt <= 0.0f) return true;
        int n = layout.particleCount;
        ensureParticleScratchCapacity(n);

        var posBuf = layout.positionFloatView;
        var velBuf = layout.velocityFloatView;
        var fieldInt = layout.forceFieldIntView;
        var fieldFloat = layout.forceFieldFloatView;

        posBuf.position(0);
        velBuf.position(0);

        for (int i = 0; i < n; i++) {
            pPosX[i] = posBuf.get();
            pPosY[i] = posBuf.get();
            pPosZ[i] = posBuf.get();
            pAge[i] = posBuf.get();

            pVelX[i] = velBuf.get();
            pVelY[i] = velBuf.get();
            pVelZ[i] = velBuf.get();
            pLife[i] = velBuf.get();
        }

        int fieldCount = fieldInt.get(0);
        float globalTime = fieldFloat.get(1);
        float damping = fieldFloat.get(3);
        float dampFactor = layout.dampingIsStepFactor ? damping : (damping > 0.0f ? (float) Math.pow(damping, dt) : 1.0f);

        for (int i = 0; i < n; i++) {
            if (pAge[i] >= pLife[i] && pLife[i] > 0.0f) continue;

            float px = pPosX[i], py = pPosY[i], pz = pPosZ[i];
            float ax = 0.0f, ay = 0.0f, az = 0.0f;

            particleAcceleration[0] = particleAcceleration[1] = particleAcceleration[2] = 0;
            for (int f = 0; f < fieldCount; f++) {
                int base = 4 + f * 12;
                int type = (int) fieldFloat.get(base);
                if (type < 1 || type > FORCE_TYPES.length) throw new IllegalArgumentException("Unknown particle force type");
                dev.archetype.vfx.core.ForceFieldSampler.accumulateAcceleration(FORCE_TYPES[type - 1],
                        fieldFloat.get(base + 4) - (double) px, fieldFloat.get(base + 5) - (double) py,
                        fieldFloat.get(base + 6) - (double) pz, globalTime,
                        fieldFloat.get(base + 8), fieldFloat.get(base + 9), fieldFloat.get(base + 10),
                        fieldFloat.get(base + 1), fieldFloat.get(base + 2), fieldFloat.get(base + 3),
                        fieldFloat.get(base + 7), fieldInt.get(base + 11), particleAcceleration, particleNoise);
            }
            ax = (float) particleAcceleration[0];
            ay = (float) particleAcceleration[1];
            az = (float) particleAcceleration[2];
            ax += layout.accelerationX;ay += layout.accelerationY;az += layout.accelerationZ;
            pVelX[i] = (pVelX[i] + ax * dt) * dampFactor;
            pVelY[i] = (pVelY[i] + ay * dt) * dampFactor;
            pVelZ[i] = (pVelZ[i] + az * dt) * dampFactor;

            pPosX[i] += pVelX[i] * dt;
            pPosY[i] += pVelY[i] * dt;
            pPosZ[i] += pVelZ[i] * dt;
            if (layout.integrateAge) pAge[i] += dt;
        }

        posBuf.position(0);
        velBuf.position(0);

        for (int i = 0; i < n; i++) {
            posBuf.put(pPosX[i]).put(pPosY[i]).put(pPosZ[i]).put(pAge[i]);
            velBuf.put(pVelX[i]).put(pVelY[i]).put(pVelZ[i]).put(pLife[i]);
        }

        return true;
    }
}

