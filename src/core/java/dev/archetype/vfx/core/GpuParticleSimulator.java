package dev.archetype.vfx.core;

/** Deterministic lifetime/appearance control with pluggable spatial ownership for geometry-authored particles. */
public final class GpuParticleSimulator {
    private Model.GpuParticleGeometry spec;
    private final SphFluidSolver fluidSolver;
    private final PositionBasedFluidSolver positionSolver;
    private final BoidsSolver boidsSolver;
    private final SplineTubeField flowField;
    private final BranchingSplineField branchingField;
    private java.util.Map<String,Model.Path> paths;
    private final ToroidalVortexField toroidalField;
    private SdfSurfaceFlow surfaceFlow;
    private long surfaceProjectionFailures;
    private final double[] surfaceState=new double[6];
    private final double[] scratchFlow=new double[3];
    private final float[] scratchCurl = new float[3];
    private final float[] scratchColor = new float[4];
    private long spawnSequence;
    private final double[] emitterState={0,0,0,1,0,0,0,1,0,0,0,1};
    private double surfaceProgress;
    private dev.archetype.vfx.core.compute.ParticleComputeLayout forceLayout;
    private dev.archetype.vfx.core.compute.ComputeBackend forceBackend;
    private final double[] forceAcceleration=new double[3],forceNoise=new double[3];
    private final AffineFieldFrame forceFrame=new AffineFieldFrame();
    public static final class Checkpoint {
        private final long sequence,failures;private final double progress;private final double[] transform;
        private Checkpoint(GpuParticleSimulator s){sequence=s.spawnSequence;failures=s.surfaceProjectionFailures;progress=s.surfaceProgress;transform=s.emitterState.clone();}
    }
    public Checkpoint checkpoint(){return new Checkpoint(this);}
    public void restore(Checkpoint state){spawnSequence=state.sequence;surfaceProjectionFailures=state.failures;setSurfaceProgress(state.progress);var t=state.transform;setEmitterTransform(t[0],t[1],t[2],t[3],t[4],t[5],t[6],t[7],t[8],t[9],t[10],t[11]);}

    public GpuParticleSimulator(Model.GpuParticleGeometry spec) {
        this(spec,java.util.Map.of());
    }
    public GpuParticleSimulator(Model.GpuParticleGeometry spec,java.util.Map<String,Model.Path> paths) {
        this.spec = spec;
        toroidalField=spec!=null&&spec.toroidalVortex()!=null?new ToroidalVortexField(spec.toroidalVortex()):null;
        this.paths=java.util.Map.copyOf(paths);
        this.fluidSolver = spec != null && spec.fluid() != null ? new SphFluidSolver(spec.capacity(), spec.fluid()) : null;
        this.positionSolver=spec!=null&&spec.fluid()!=null?new PositionBasedFluidSolver(spec.capacity(),spec.fluid()):null;
        this.boidsSolver=spec!=null&&spec.boids()!=null?new BoidsSolver(spec.capacity(),spec.boids()):null;
        this.flowField=spec!=null&&spec.flowField()!=null&&spec.flowField().branches().isEmpty()?new SplineTubeField(spec.flowField(),paths.get(spec.flowField().path())):null;
        this.branchingField=spec!=null&&spec.flowField()!=null&&!spec.flowField().branches().isEmpty()?new BranchingSplineField(spec.flowField(),paths):null;
    }

    public void configureSurfaces(java.util.Map<String,Model.Geometry> geometries) {
        if(spec==null||spec.surfaceFlow()==null)return;
        var g=geometries.get(spec.surfaceFlow().geometry());
        if(g==null||!(g.spec() instanceof Model.SdfMeshGeometry sdf))throw new CoreException("CORE_SURFACE_FLOW","geometry","SDF geometry reference required");
        if((long)spec.capacity()*(spec.surfaceFlow().iterations()*14L+6)*CoreCompiler.sdfEvaluationWeight(sdf.expressionTree())>1_000_000)throw new CoreException("CORE_SURFACE_FLOW_BUDGET","surface_flow","Projection work budget exceeded");
        surfaceFlow=new SdfSurfaceFlow(spec.surfaceFlow(),new SdfSampler(sdf.expressionTree()));
    }
    public void setSurfaceProgress(double progress){surfaceProgress=progress;if(surfaceFlow!=null)surfaceFlow.setProgress(progress);}
    public long surfaceProjectionFailures(){return surfaceProjectionFailures;}

    public Model.GpuParticleGeometry spec() { return spec; }
    /** Compatible edits preserve all live particles and the deterministic spawn sequence. */
    public void reconfigure(Model.GpuParticleGeometry next) {
        reconfigure(next,paths);
    }
    public void reconfigure(Model.GpuParticleGeometry next,java.util.Map<String,Model.Path> paths) {
        java.util.Objects.requireNonNull(next, "next");
        if (spec == null || next.capacity() != spec.capacity() || (next.fluid() != null) != (spec.fluid() != null)
                ||(next.toroidalVortex()!=null)!=(spec.toroidalVortex()!=null)||(next.surfaceFlow()!=null)!=(spec.surfaceFlow()!=null)
                ||(next.boids()!=null)!=(spec.boids()!=null)||(next.flowField()!=null)!=(spec.flowField()!=null)
                ||next.flowField()!=null&&next.flowField().samples()!=spec.flowField().samples())
            throw new CoreException("CORE_LAYOUT_UPDATE", "gpu_particle", "Particle layout cannot change while running");
        var nextPaths=java.util.Map.copyOf(paths);
        if(flowField!=null)flowField.reconfigure(next.flowField(),nextPaths.get(next.flowField().path()));
        if((branchingField!=null)!=(next.flowField()!=null&&!next.flowField().branches().isEmpty()))throw new CoreException("CORE_LAYOUT_UPDATE","flow_field.branches","Graph mode cannot change live");
        if(branchingField!=null)branchingField.reconfigure(next.flowField(),nextPaths);
        if (fluidSolver != null) fluidSolver.reconfigure(next.fluid());
        if(positionSolver!=null)positionSolver.reconfigure(next.fluid());
        if(boidsSolver!=null)boidsSolver.reconfigure(next.boids());
        if(toroidalField!=null)toroidalField.reconfigure(next.toroidalVortex());
        if(surfaceFlow!=null)surfaceFlow.reconfigure(next.surfaceFlow());
        this.paths=nextPaths;
        spec = next;
    }
    public void setEmitterTransform(double x,double y,double z,double m00,double m01,double m02,double m10,double m11,double m12,double m20,double m21,double m22) {
        forceFrame.set(true,x,y,z,m00,m01,m02,m10,m11,m12,m20,m21,m22);
        emitterState[0]=x;emitterState[1]=y;emitterState[2]=z;emitterState[3]=m00;emitterState[4]=m01;emitterState[5]=m02;emitterState[6]=m10;emitterState[7]=m11;emitterState[8]=m12;emitterState[9]=m20;emitterState[10]=m21;emitterState[11]=m22;
        if(toroidalField!=null)toroidalField.setTransform(x,y,z,m00,m01,m02,m10,m11,m12,m20,m21,m22);
        if(surfaceFlow!=null)surfaceFlow.setTransform(x,y,z,m00,m01,m02,m10,m11,m12,m20,m21,m22);
        if(flowField!=null)flowField.setTransform(x,y,z,m00,m01,m02,m10,m11,m12,m20,m21,m22);
        if(branchingField!=null)branchingField.setTransform(x,y,z,m00,m01,m02,m10,m11,m12,m20,m21,m22);
    }

    public long spawnSequence() { return spawnSequence; }

    public void setSpawnSequence(long sequence) {
        if (sequence < 0L) {
            throw new IllegalArgumentException("Spawn sequence must be >= 0: " + sequence);
        }
        this.spawnSequence = sequence;
    }

    public void clear() {
        spawnSequence = 0L;
        surfaceProjectionFailures=0;
    }

    /** Spawns deterministic particles into a reusable neutral structure-of-arrays buffer (legacy overload defaulting phaseVisit to 0L). */
    public int spawn(
            GpuParticleBuffer pool,
            int count,
            long effectSeed,
            int componentIdHash,
            float baseX, float baseY, float baseZ,
            float m00, float m01, float m02,
            float m10, float m11, float m12,
            float m20, float m21, float m22,
            float baseScale
    ) {
        return spawn(pool, count, effectSeed, componentIdHash, 0L,
                baseX, baseY, baseZ,
                m00, m01, m02, m10, m11, m12, m20, m21, m22,
                baseScale);
    }

    /** Spawns deterministic particles into a reusable neutral structure-of-arrays buffer with phase visit metadata. */
    public int spawn(
            GpuParticleBuffer pool,
            int count,
            long effectSeed,
            int componentIdHash,
            long phaseVisit,
            float baseX, float baseY, float baseZ,
            float m00, float m01, float m02,
            float m10, float m11, float m12,
            float m20, float m21, float m22,
            float baseScale
    ) {
        if (pool == null || count <= 0 || spec == null) return 0;
        setEmitterTransform(baseX,baseY,baseZ,m00,m01,m02,m10,m11,m12,m20,m21,m22);
        int remainingSpecCapacity = Math.max(0, spec.capacity() - pool.aliveCount);
        int remainingPoolCapacity = Math.max(0, pool.capacity - pool.aliveCount);
        int spawnCount = Math.min(count, Math.min(remainingSpecCapacity, remainingPoolCapacity));
        if (spawnCount == 0) return 0;

        if (spawnSequence > Long.MAX_VALUE - spawnCount) {
            throw new CoreException("CORE_PARTICLE_SEQUENCE_EXHAUSTED", "spawnSequence",
                    "Spawn sequence exhausted near Long.MAX_VALUE: current=" + spawnSequence + ", requested=" + spawnCount);
        }

        int spawned = 0;
        long baseSeed = effectSeed ^ ((long) componentIdHash * 0x517CC1B727220A95L) ^ spec.seed() ^ (phaseVisit * 0xD1B54A32D192ED03L);
        float lifeMin = (float) spec.lifetimeMin();
        float lifeMax = (float) spec.lifetimeMax();
        float lifeSpan = Math.max(0.0f, lifeMax - lifeMin);
        float vx0 = (float) spec.initialVelocity().x();
        float vy0 = (float) spec.initialVelocity().y();
        float vz0 = (float) spec.initialVelocity().z();
        float varX = (float) spec.velocityVariance().x();
        float varY = (float) spec.velocityVariance().y();
        float varZ = (float) spec.velocityVariance().z();
        Model.ParticleSpawnShape shape = spec.spawnShape() != null
                ? spec.spawnShape() : Model.ParticleSpawnShape.POINT;

        for (int i = 0; i < spawnCount; i++) {
            long nextSeq = spawnSequence + 1;
            long pSeed = mixSeed(baseSeed ^ (nextSeq * 0x9E3779B97F4A7C15L));
            float u0 = unitFloat(pSeed);
            float u1 = unitFloat(pSeed + 0xD1B54A32D192ED03L);
            float u2 = unitFloat(pSeed + 0xABC9838127364519L);
            float lifetime = lifeMin + lifeSpan * u0;

            float lx = 0.0f, ly = 0.0f, lz = 0.0f;
            switch (shape) {
                case POINT -> { }
                case SPHERE -> {
                    float u = signedFloat(pSeed + 1);
                    float theta = (float) (u1 * (Math.PI * 2.0));
                    float radius = (float) StrictMath.cbrt(u2);
                    float radial = (float) Math.sqrt(Math.max(0.0f, 1.0f - u * u)) * radius;
                    lx = (float) Math.cos(theta) * radial;
                    ly = u * radius;
                    lz = (float) Math.sin(theta) * radial;
                }
                case BOX -> {
                    lx = signedFloat(pSeed + 2);
                    ly = signedFloat(pSeed + 3);
                    lz = signedFloat(pSeed + 4);
                }
                case RING -> {
                    float theta = (float) (u1 * (Math.PI * 2.0));
                    lx = (float) Math.cos(theta);
                    ly = signedFloat(pSeed + 5) * 0.05f;
                    lz = (float) Math.sin(theta);
                }
                case CYLINDER -> {
                    float theta = (float) (u1 * (Math.PI * 2.0));
                    float radius = (float) Math.sqrt(u2);
                    lx = (float) Math.cos(theta) * radius;
                    ly = signedFloat(pSeed + 6);
                    lz = (float) Math.sin(theta) * radius;
                }
                case CONE -> {
                    float height = u1;
                    float theta = (float) (u2 * (Math.PI * 2.0));
                    float radius = height * (float) Math.sqrt(unitFloat(pSeed + 7));
                    lx = (float) Math.cos(theta) * radius;
                    ly = height;
                    lz = (float) Math.sin(theta) * radius;
                }
                case DISC -> {
                    float theta = (float) (u1 * (Math.PI * 2.0));
                    float radius = (float) Math.sqrt(u2);
                    lx = (float) Math.cos(theta) * radius;
                    lz = (float) Math.sin(theta) * radius;
                }
            }

            float lvx = vx0 + signedFloat(pSeed + 10) * varX;
            float lvy = vy0 + signedFloat(pSeed + 11) * varY;
            float lvz = vz0 + signedFloat(pSeed + 12) * varZ;
            float wx = baseX + m00 * lx + m01 * ly + m02 * lz;
            float wy = baseY + m10 * lx + m11 * ly + m12 * lz;
            float wz = baseZ + m20 * lx + m21 * ly + m22 * lz;
            float wvx = m00 * lvx + m01 * lvy + m02 * lvz;
            float wvy = m10 * lvx + m11 * lvy + m12 * lvz;
            float wvz = m20 * lvx + m21 * lvy + m22 * lvz;

            float initialSize = baseScale;
            if (spec.sizeOverLife() != null) initialSize *= spec.sizeOverLife().sample(0.0f);
            float initialAlpha = spec.opacityOverLife() != null ? spec.opacityOverLife().sample(0.0f) : 1.0f;
            float red = 1.0f, green = 1.0f, blue = 1.0f;
            if (spec.colorOverLife() != null) {
                spec.colorOverLife().sample(0.0f, scratchColor, 0);
                red = scratchColor[0]; green = scratchColor[1]; blue = scratchColor[2];
                initialAlpha *= scratchColor[3];
            }

            int index = pool.spawn(wx, wy, wz, wvx, wvy, wvz, lifetime, baseScale,
                    red, green, blue, initialAlpha, 1.0f, pSeed, nextSeq, phaseVisit);
            if (index >= 0) {
                spawnSequence = nextSeq;
                pool.size[index] = initialSize;
                spawned++;
            }
            else break;
        }
        return spawned;
    }

    /** Advances using the legacy semi-implicit Euler and analytical drag integration contract. */
    public void step(GpuParticleBuffer pool, float dt, float effectTime) {
        stepWithBackend(pool, dt, effectTime, null);
    }

    /** Advances a single particle by a sub-step duration without allocating scratch buffers. */
    public void stepParticle(GpuParticleBuffer pool, int index, float dt, float time) {
        if (pool == null || index < 0 || index >= pool.aliveCount || dt <= 0.0f || spec == null) return;
        pool.previousPosX[index] = pool.posX[index];
        pool.previousPosY[index] = pool.posY[index];
        pool.previousPosZ[index] = pool.posZ[index];
        pool.previousAge[index] = pool.age[index];

        boolean dynamics = flowField != null || branchingField != null || boidsSolver != null || toroidalField != null || surfaceFlow != null || !spec.forceFields().isEmpty();
        int steps = Math.max(1, (int) Math.ceil(dt / (dynamics ? 1f / 60 : 0.05f)));
        float subDt = dt / steps;

        for (int s = 0; s < steps; s++) {
            float subTime = time - dt + subDt * (s + 1);
            pool.age[index] += subDt;
            if (pool.age[index] >= pool.lifetime[index]) {
                pool.remove(index);
                return;
            }
            updateParticleAppearance(pool, index);

            float ax0 = (float) spec.acceleration().x();
            float ay0 = (float) spec.acceleration().y();
            float az0 = (float) spec.acceleration().z();
            float drag = (float) spec.drag();
            float damping = drag > 0.0001f ? (float) StrictMath.exp(-drag * subDt) : 1.0f;

            integrateParticlePhysics(pool, index, subDt, subTime, ax0, ay0, az0, drag, damping);
            if (surfaceFlow != null) {
                surfaceState[0] = pool.posX[index]; surfaceState[1] = pool.posY[index]; surfaceState[2] = pool.posZ[index];
                surfaceState[3] = pool.velX[index]; surfaceState[4] = pool.velY[index]; surfaceState[5] = pool.velZ[index];
                if (!surfaceFlow.project(surfaceState)) surfaceProjectionFailures++;
                pool.posX[index] = (float) surfaceState[0]; pool.posY[index] = (float) surfaceState[1]; pool.posZ[index] = (float) surfaceState[2];
                pool.velX[index] = (float) surfaceState[3]; pool.velY[index] = (float) surfaceState[4]; pool.velZ[index] = (float) surfaceState[5];
            }
            if (!spec.colliders().isEmpty()) {
                var colliders = spec.colliders();
                int cCount = colliders.size();
                for (int c = 0; c < cCount; c++) {
                    colliders.get(c).resolveParticle(pool, index, subDt);
                }
            }
        }
    }

    private void integrateParticlePhysics(GpuParticleBuffer pool, int i, float dt, float time,
                                          float ax0, float ay0, float az0, float drag, float damping) {
        float ax = ax0, ay = ay0, az = az0;
        if (!spec.forceFields().isEmpty() && forceFrame.valid) {
            double[] inv = forceFrame.inverse;
            double dx = pool.posX[i] - emitterState[0], dy = pool.posY[i] - emitterState[1], dz = pool.posZ[i] - emitterState[2];
            ForceFieldSampler.accelerationInto(spec.forceFields(),
                    inv[0] * dx + inv[1] * dy + inv[2] * dz,
                    inv[3] * dx + inv[4] * dy + inv[5] * dz,
                    inv[6] * dx + inv[7] * dy + inv[8] * dz, time, forceAcceleration, forceNoise);
            ax += (float) (emitterState[3] * forceAcceleration[0] + emitterState[4] * forceAcceleration[1] + emitterState[5] * forceAcceleration[2]);
            ay += (float) (emitterState[6] * forceAcceleration[0] + emitterState[7] * forceAcceleration[1] + emitterState[8] * forceAcceleration[2]);
            az += (float) (emitterState[9] * forceAcceleration[0] + emitterState[10] * forceAcceleration[1] + emitterState[11] * forceAcceleration[2]);
        }
        if (fluidSolver != null) {
            ax += (float) fluidSolver.accelerationX(i);
            ay += (float) fluidSolver.accelerationY(i);
            az += (float) fluidSolver.accelerationZ(i);
        }
        float curlStrength = (float) spec.curlStrength();
        if (curlStrength > 0.0001f) {
            float curlScale = (float) spec.curlScale();
            float curlSpeed = (float) spec.curlSpeed();
            ParticleCurlNoise.evaluate(pool.posX[i], pool.posY[i], pool.posZ[i],
                    time * curlSpeed, curlScale, curlStrength, scratchCurl, 0);
            ax += scratchCurl[0]; ay += scratchCurl[1]; az += scratchCurl[2];
        }
        if (boidsSolver != null) {
            ax += (float) boidsSolver.accelerationX(i);
            ay += (float) boidsSolver.accelerationY(i);
            az += (float) boidsSolver.accelerationZ(i);
        }
        if (flowField != null) {
            flowField.accelerationInto(pool.posX[i], pool.posY[i], pool.posZ[i], scratchFlow);
            ax += (float) scratchFlow[0]; ay += (float) scratchFlow[1]; az += (float) scratchFlow[2];
        }
        if (branchingField != null) {
            branchingField.accelerationInto(pool, i, scratchFlow);
            ax += (float) scratchFlow[0]; ay += (float) scratchFlow[1]; az += (float) scratchFlow[2];
        }
        if (toroidalField != null) {
            toroidalField.accelerationInto(pool.posX[i], pool.posY[i], pool.posZ[i], pool.velX[i], pool.velY[i], pool.velZ[i], time, scratchFlow);
            ax += (float) scratchFlow[0]; ay += (float) scratchFlow[1]; az += (float) scratchFlow[2];
        }
        if (drag > 0.0001f) {
            pool.velX[i] = (pool.velX[i] + ax * dt) * damping;
            pool.velY[i] = (pool.velY[i] + ay * dt) * damping;
            pool.velZ[i] = (pool.velZ[i] + az * dt) * damping;
        } else {
            pool.velX[i] += ax * dt;
            pool.velY[i] += ay * dt;
            pool.velZ[i] += az * dt;
        }

        if (boidsSolver != null) clampBoidSpeed(pool, i);
        pool.posX[i] += pool.velX[i] * dt;
        pool.posY[i] += pool.velY[i] * dt;
        pool.posZ[i] += pool.velZ[i] * dt;
    }

    public void stepWithBackend(GpuParticleBuffer pool, float dt, float effectTime, ParticleKinematicsBackend backend) {
        stepWithBackend(pool,dt,effectTime,backend,null);
    }
    public void stepWithBackend(GpuParticleBuffer pool,float dt,float effectTime,ParticleKinematicsBackend backend,
            dev.archetype.vfx.core.compute.ComputeBackend forceBackend) {
        this.forceBackend=forceBackend;
        if (!Float.isFinite(dt) || !Float.isFinite(effectTime)) throw new IllegalArgumentException("Finite simulation time required");
        if (pool == null || dt <= 0.0f || spec == null || pool.aliveCount == 0) return;
        if(!spec.forceFields().isEmpty()&&!forceFrame.valid&&backend instanceof ParticleDynamicsBackend dynamics)dynamics.prepareCpuFallback(pool);

        for (int i = 0; i < pool.aliveCount; i++) {
            pool.previousPosX[i] = pool.posX[i];
            pool.previousPosY[i] = pool.posY[i];
            pool.previousPosZ[i] = pool.posZ[i];
            pool.previousAge[i] = pool.age[i];
        }

        if (fluidSolver != null) {
            double elapsed = 0;
            int steps = 0;
            while (elapsed < dt && pool.aliveCount > 0) {
                double remaining=dt-elapsed;
                double step = Math.min(remaining, fluidSolver.stableStep(pool));
                // Float caller clocks (e.g. .05f) are not exact multiples of double solver steps.
                // Absorb a rounding-sized residual rather than project density over a nanosecond
                // and reconstruct a huge artificial velocity from that correction.
                if(remaining-step<=dt*1e-7)step=remaining;
                if (!Double.isFinite(step) || step <= 0 || ++steps > 8192)
                    throw new CoreException("CORE_FLUID_STEP", "fluid", "Fluid timestep exceeded the bounded integration budget");
                elapsed += step;
                stepInternal(pool, (float) step, (float) (effectTime - dt + elapsed), null);
            }
        } else {
            boolean dynamics=flowField!=null||branchingField!=null||boidsSolver!=null||toroidalField!=null||surfaceFlow!=null||!spec.forceFields().isEmpty();
            int steps = Math.max(1, (int) Math.ceil(dt / (dynamics?1f/60:0.05f)));
            if(dynamics&&steps>8192)throw new CoreException("CORE_PARTICLE_STEP","geometry","Particle dynamics exceeded the bounded integration budget");
            float subDt = dt / steps;
            for (int step = 0; step < steps; step++) {
                float subTime = effectTime - dt + subDt * (step + 1);
                stepInternal(pool, subDt, subTime, backend);
            }
        }
    }

    private void updateAppearance(GpuParticleBuffer pool) {
        for(int i=0;i<pool.aliveCount;i++)updateParticleAppearance(pool,i);
    }
    private void updateParticleAppearance(GpuParticleBuffer pool,int i) {
            float t = Math.clamp(pool.age[i] / pool.lifetime[i], 0.0f, 1.0f);
            if (spec.sizeOverLife() != null)
                pool.size[i] = pool.baseSize[i] * spec.sizeOverLife().sample(t);
            float alphaMultiplier = spec.opacityOverLife() != null ? spec.opacityOverLife().sample(t) : 1.0f;
            if (spec.colorOverLife() != null) {
                spec.colorOverLife().sample(t, scratchColor, 0);
                pool.colorR[i] = scratchColor[0];
                pool.colorG[i] = scratchColor[1];
                pool.colorB[i] = scratchColor[2];
                pool.colorA[i] = pool.baseAlpha[i] * scratchColor[3] * alphaMultiplier;
            } else {
                pool.colorR[i] = 1.0f;
                pool.colorG[i] = 1.0f;
                pool.colorB[i] = 1.0f;
                pool.colorA[i] = pool.baseAlpha[i] * alphaMultiplier;
            }
    }

    private void stepInternal(GpuParticleBuffer pool, float dt, float time, ParticleKinematicsBackend backend) {
        if(spec.surfaceFlow()!=null&&surfaceFlow==null)throw new CoreException("CORE_SURFACE_FLOW","geometry","Configure referenced surfaces before stepping");
        float ax0 = (float) spec.acceleration().x();
        float ay0 = (float) spec.acceleration().y();
        float az0 = (float) spec.acceleration().z();
        float drag = (float) spec.drag();
        float damping = drag > 0.0001f ? (float) StrictMath.exp(-drag * dt) : 1.0f;
        float curlScale = (float) spec.curlScale();
        float curlStrength = (float) spec.curlStrength();
        float curlSpeed = (float) spec.curlSpeed();
        boolean hasCurl = curlStrength > 0.0001f;
        boolean gpuAppearance=backend instanceof ParticleDynamicsBackend dynamics&&dynamics.handlesAppearance();

        for (int i = 0; i < pool.aliveCount; i++) {
            pool.age[i] += dt;
            if (pool.age[i] >= pool.lifetime[i]) {
                pool.remove(i);
                i--;
                continue;
            }
            if(!gpuAppearance)updateParticleAppearance(pool,i);
        }

        if(!spec.forceFields().isEmpty() && forceFrame.valid && !hasCurl && fluidSolver==null&&boidsSolver==null&&flowField==null&&branchingField==null&&toroidalField==null&&surfaceFlow==null&&spec.colliders().isEmpty()) {
            if(backend instanceof ParticleDynamicsBackend dynamics && dynamics.stepWithForces(pool,dt,time,ax0,ay0,az0,damping,spec.forceFields(),emitterState,forceFrame.inverse)) {

                return;
            }
            if(backend instanceof ParticleDynamicsBackend dynamics)dynamics.prepareCpuFallback(pool);
            if(gpuAppearance)updateAppearance(pool);
            stepForceCompute(pool,dt,time,ax0,ay0,az0,drag);return;
        }
        if (spec.forceFields().isEmpty() && !hasCurl && fluidSolver == null && boidsSolver==null&&flowField==null&&branchingField==null&&toroidalField==null&&surfaceFlow==null&&spec.colliders().isEmpty()&&backend != null
                && backend.step(pool, dt, ax0, ay0, az0, damping)) {

            return;
        }
        if(backend instanceof ParticleDynamicsBackend dynamics)dynamics.prepareCpuFallback(pool);
        if(gpuAppearance)updateAppearance(pool);
        if (fluidSolver != null) fluidSolver.evaluate(pool);
        // At sub-microsecond intervals float positions cannot resolve the displacement. Density
        // projection would divide its finite correction by that tiny dt and create artificial velocity.
        boolean pbf=positionSolver!=null&&spec.fluid().solver()==SphFluidSpec.Solver.PBF&&dt>=1e-6f;
        if(pbf)positionSolver.beginPrediction(pool);
        if(boidsSolver!=null)boidsSolver.evaluate(pool);
        for (int i = 0; i < pool.aliveCount; i++) {
            integrateParticlePhysics(pool, i, dt, time, ax0, ay0, az0, drag, damping);
        }
        if(pbf)positionSolver.project(pool,dt);
        if(surfaceFlow!=null)for(int i=0;i<pool.aliveCount;i++){
            surfaceState[0]=pool.posX[i];surfaceState[1]=pool.posY[i];surfaceState[2]=pool.posZ[i];surfaceState[3]=pool.velX[i];surfaceState[4]=pool.velY[i];surfaceState[5]=pool.velZ[i];
            if(!surfaceFlow.project(surfaceState))surfaceProjectionFailures++;
            pool.posX[i]=(float)surfaceState[0];pool.posY[i]=(float)surfaceState[1];pool.posZ[i]=(float)surfaceState[2];pool.velX[i]=(float)surfaceState[3];pool.velY[i]=(float)surfaceState[4];pool.velZ[i]=(float)surfaceState[5];
        }
        if(!spec.colliders().isEmpty()) {
            var colliders = spec.colliders();
            int cCount = colliders.size();
            for(int i=0;i<pool.aliveCount;i++) {
                for(int c=0;c<cCount;c++) {
                    colliders.get(c).resolveParticle(pool,i,dt);
                }
            }
        }
        if(pbf&&boidsSolver!=null)for(int i=0;i<pool.aliveCount;i++)clampBoidSpeed(pool,i);
    }

    private void clampBoidSpeed(GpuParticleBuffer pool,int i) {
        double speed=Math.sqrt((double)pool.velX[i]*pool.velX[i]+(double)pool.velY[i]*pool.velY[i]+(double)pool.velZ[i]*pool.velZ[i]);
        if(speed>spec.boids().maxSpeed()) {
            float f=(float)(spec.boids().maxSpeed()/speed);
            pool.velX[i]*=f;pool.velY[i]*=f;pool.velZ[i]*=f;
        }
    }

    private void stepForceCompute(GpuParticleBuffer pool,float dt,float time,float ax,float ay,float az,float drag) {
        if(forceLayout==null)forceLayout=new dev.archetype.vfx.core.compute.ParticleComputeLayout(spec.capacity());
        double[] inv=forceFrame.inverse;
        forceLayout.particleCount=pool.aliveCount;
        forceLayout.integrateAge=false; // Birth/death/appearance were already advanced above.
        forceLayout.accelerationX=(float)(inv[0]*ax+inv[1]*ay+inv[2]*az);
        forceLayout.accelerationY=(float)(inv[3]*ax+inv[4]*ay+inv[5]*az);
        forceLayout.accelerationZ=(float)(inv[6]*ax+inv[7]*ay+inv[8]*az);
        forceLayout.dampingIsStepFactor=true;
        forceLayout.packForceFields(spec.forceFields(),time,dt,drag>.0001f?(float)StrictMath.exp(-drag*dt):1);
        for(int i=0;i<pool.aliveCount;i++) {
            int p=i*4;
            double x=pool.posX[i]-emitterState[0],y=pool.posY[i]-emitterState[1],z=pool.posZ[i]-emitterState[2];
            forceLayout.positionFloatView.put(p,(float)(inv[0]*x+inv[1]*y+inv[2]*z));
            forceLayout.positionFloatView.put(p+1,(float)(inv[3]*x+inv[4]*y+inv[5]*z));
            forceLayout.positionFloatView.put(p+2,(float)(inv[6]*x+inv[7]*y+inv[8]*z)).put(p+3,pool.age[i]);
            x=pool.velX[i];y=pool.velY[i];z=pool.velZ[i];
            forceLayout.velocityFloatView.put(p,(float)(inv[0]*x+inv[1]*y+inv[2]*z));
            forceLayout.velocityFloatView.put(p+1,(float)(inv[3]*x+inv[4]*y+inv[5]*z));
            forceLayout.velocityFloatView.put(p+2,(float)(inv[6]*x+inv[7]*y+inv[8]*z)).put(p+3,pool.lifetime[i]);
        }
        dev.archetype.vfx.core.compute.ComputeRegistry.stepParticles(forceLayout,dt,forceBackend);
        for(int i=0;i<pool.aliveCount;i++) {
            int p=i*4;
            double x=forceLayout.positionFloatView.get(p),y=forceLayout.positionFloatView.get(p+1),z=forceLayout.positionFloatView.get(p+2);
            pool.posX[i]=(float)(emitterState[0]+emitterState[3]*x+emitterState[4]*y+emitterState[5]*z);
            pool.posY[i]=(float)(emitterState[1]+emitterState[6]*x+emitterState[7]*y+emitterState[8]*z);
            pool.posZ[i]=(float)(emitterState[2]+emitterState[9]*x+emitterState[10]*y+emitterState[11]*z);
            x=forceLayout.velocityFloatView.get(p);y=forceLayout.velocityFloatView.get(p+1);z=forceLayout.velocityFloatView.get(p+2);
            pool.velX[i]=(float)(emitterState[3]*x+emitterState[4]*y+emitterState[5]*z);
            pool.velY[i]=(float)(emitterState[6]*x+emitterState[7]*y+emitterState[8]*z);
            pool.velZ[i]=(float)(emitterState[9]*x+emitterState[10]*y+emitterState[11]*z);
        }
    }
    private static long mixSeed(long value) {
        value ^= value >>> 30;
        value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27;
        value *= 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }

    private static float unitFloat(long seed) {
        return (float) ((mixSeed(seed) >>> 40) * 0x1.0p-24);
    }

    private static float signedFloat(long seed) {
        return unitFloat(seed) * 2.0f - 1.0f;
    }
}
