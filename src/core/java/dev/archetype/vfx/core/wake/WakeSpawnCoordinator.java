package dev.archetype.vfx.core.wake;

/**
 * High-performance, zero-allocation coordinator for distance-based procedural wake and shockwave dome spawning.
 * Pure Java 21 engine simulation component residing strictly in :core (Iron Rule 1).
 *
 * Implements:
 * 1. Exact distance sub-stepping with residual distance carry-over across ticks and segments.
 * 2. Multi-segment sub-tick birth timing preserving physical velocity and timestamps within an explicit tick window.
 * 3. Recent-Priority budgeting with strictly bounded O(K) complexity and overflow-immune backwards candidate iteration.
 * 4. FIFO active-slot eviction with deterministic birthSequenceId tie-breaking.
 * 5. Deterministic checkpoint & rewind state restoration with full configuration, array, and timeline validation.
 * 6. Structure-of-Arrays (SOA) pre-allocated memory layout with zero allocation in steady-state hot paths.
 * 7. Dynamic Phase Accumulator with adaptive pulse spacing S_pulse = max(2.5 * 2 * Rb, (v * tau_min) / N_budget).
 * 8. Frozen Birth State preserving base radius, Mach, shock regime, curvature, and eccentricity at spawn time.
 */
public final class WakeSpawnCoordinator {

    public static final double DEFAULT_TAU_MIN = 0.20;
    public static final int DEFAULT_PULSE_BUDGET = 8;
    public static final double MIN_SPACING_RADIUS_FACTOR = 5.0; // 2.5 * 2 * Rb

    private static final ShockRegime[] SHOCK_REGIMES = ShockRegime.values();

    public static ShockRegime regimeFromOrdinal(byte ordinal) {
        int idx = ordinal & 0xFF;
        return (idx >= 0 && idx < SHOCK_REGIMES.length) ? SHOCK_REGIMES[idx] : ShockRegime.SUBSONIC;
    }

    private final double spacing;
    private final int maxSlots;
    private final double maxLifetime;
    private final int maxSpawnsPerTick;
    private final double teleportThreshold;
    private final double minSpacingRadiusFactor;
    private final double explicitAbsoluteSpacing;

    // Continuous simulation timeline and state
    private double timelineTime = 0.0;
    private double residualDistance = 0.0;
    private double residualPhase = 0.0; // Normalized phase in [0.0, 1.0)
    private long globalSequenceCounter = 0;

    // State machine tracking active tick lifecycle
    private boolean inTick = false;
    private double currentTickDt = 0.0;
    private double tickStartTime = 0.0;
    private double tickEndTime = 0.0;
    private double lastSegmentTEnd = 0.0;

    // Pre-allocated Structure of Arrays (SOA) for active dome slots
    private final double[] domePosX;
    private final double[] domePosY;
    private final double[] domePosZ;
    private final float[] domeDirX;
    private final float[] domeDirY;
    private final float[] domeDirZ;
    private final float[] domeAge;
    private final double[] domeBirthTime;
    private final float[] domeMaxLifetime;
    private final long[] domeBirthSequenceId;
    private final boolean[] domeActive;
    private final boolean[] domeIsDynamic;

    // Frozen Birth State SOA
    private final float[] domeBaseRadius;
    private final float[] domeMach;
    private final byte[] domeShockRegime; // 0=SUBSONIC, 1=ATTACHED_CONICAL, 2=DETACHED_BOW
    private final float[] domeCurvatureKappa;
    private final float[] domeEccentricity;

    @FunctionalInterface
    public interface SpawnListener {
        void onSpawn(int slot, long birthSequenceId, double birthTime,
                     double posX, double posY, double posZ,
                     float dirX, float dirY, float dirZ, double maxLifetime);
    }

    @FunctionalInterface
    public interface AerodynamicSpawnListener {
        void onSpawnAerodynamic(int slot, long birthSequenceId, double birthTime,
                                double posX, double posY, double posZ,
                                float dirX, float dirY, float dirZ, double maxLifetime,
                                float baseRadius, float mach, ShockRegime regime,
                                float curvatureKappa, float eccentricity);
    }

    private SpawnListener spawnListener;
    private AerodynamicSpawnListener aerodynamicSpawnListener;

    public void setSpawnListener(SpawnListener listener) {
        this.spawnListener = listener;
    }

    public void setAerodynamicSpawnListener(AerodynamicSpawnListener listener) {
        this.aerodynamicSpawnListener = listener;
    }

    // Pre-allocated circular staging buffer for candidate domes in current tick (size = maxSpawnsPerTick)
    private final double[] stagedPosX;
    private final double[] stagedPosY;
    private final double[] stagedPosZ;
    private final float[] stagedDirX;
    private final float[] stagedDirY;
    private final float[] stagedDirZ;
    private final double[] stagedBirthTime;
    private final float[] stagedBaseRadius;
    private final float[] stagedMach;
    private final byte[] stagedShockRegime;
    private final float[] stagedCurvatureKappa;
    private final float[] stagedEccentricity;
    private final boolean[] stagedIsDynamic;

    private int stagedWriteIndex = 0;
    private int stagedTotalCandidates = 0;

    /**
     * Calculates adaptive pulse spacing according to the approved formula:
     * S_pulse = max(2.5 * 2 * Rb, (v * tau_min) / N_budget)
     * with tau_min = 0.20s and N_budget = 8.
     *
     * @param baseRadius projectile base radius Rb > 0
     * @param velocity projectile speed >= 0
     * @return pulse spacing in meters >= 5.0 * Rb
     */
    public static double computePulseSpacing(double baseRadius, double velocity) {
        return computePulseSpacing(baseRadius, velocity, DEFAULT_TAU_MIN, DEFAULT_PULSE_BUDGET);
    }

    /**
     * Calculates adaptive pulse spacing with explicit tauMin and pulseBudget parameters.
     *
     * @param baseRadius projectile base radius Rb > 0
     * @param velocity projectile speed >= 0
     * @param tauMin minimum visual persistence window (seconds) > 0
     * @param pulseBudget target simultaneous active pulse count > 0
     * @return pulse spacing in meters >= 5.0 * Rb
     */
    public static double computePulseSpacing(double baseRadius, double velocity, double tauMin, int pulseBudget) {
        if (!Double.isFinite(baseRadius) || baseRadius <= 0.0) {
            throw new IllegalArgumentException("baseRadius must be finite and > 0, got: " + baseRadius);
        }
        if (!Double.isFinite(velocity) || velocity < 0.0) {
            throw new IllegalArgumentException("velocity must be finite and >= 0, got: " + velocity);
        }
        if (!Double.isFinite(tauMin) || tauMin <= 0.0) {
            throw new IllegalArgumentException("tauMin must be finite and > 0, got: " + tauMin);
        }
        if (pulseBudget <= 0) {
            throw new IllegalArgumentException("pulseBudget must be > 0, got: " + pulseBudget);
        }

        double minGeometricSpacing = MIN_SPACING_RADIUS_FACTOR * baseRadius; // 2.5 * 2 * Rb = 5.0 * Rb
        double budgetSpacing = (velocity * tauMin) / (double) pulseBudget;
        return Math.max(minGeometricSpacing, budgetSpacing);
    }

    /**
     * Constructs a new WakeSpawnCoordinator with pre-allocated buffers.
     *
     * @param spacing distance between consecutive domes (must be > 0 and finite)
     * @param maxSlots maximum capacity of the dome ring buffer (must be > 0)
     * @param maxLifetime maximum lifetime in seconds of each spawned dome (must be > 0 and finite)
     * @param maxSpawnsPerTick maximum domes allowed to spawn in a single tick (must be > 0)
     * @param teleportThreshold distance jump threshold triggering accumulator reset (must be > 0 and finite)
     * @param minSpacingRadiusFactor factor multiplying baseRadius for minimum geometric spacing (default 5.0)
     * @param explicitAbsoluteSpacing explicit absolute spacing override in meters (> 0 to override body factor)
     */
    public WakeSpawnCoordinator(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold,
                                double minSpacingRadiusFactor, double explicitAbsoluteSpacing) {
        if (!Double.isFinite(spacing) || spacing <= 0.0) {
            throw new IllegalArgumentException("spacing must be > 0 and finite, got: " + spacing);
        }
        if (maxSlots <= 0) {
            throw new IllegalArgumentException("maxSlots must be > 0, got: " + maxSlots);
        }
        if (!Double.isFinite(maxLifetime) || maxLifetime <= 0.0) {
            throw new IllegalArgumentException("maxLifetime must be > 0 and finite, got: " + maxLifetime);
        }
        if (maxSpawnsPerTick <= 0) {
            throw new IllegalArgumentException("maxSpawnsPerTick must be > 0, got: " + maxSpawnsPerTick);
        }
        if (!Double.isFinite(teleportThreshold) || teleportThreshold <= 0.0) {
            throw new IllegalArgumentException("teleportThreshold must be > 0 and finite, got: " + teleportThreshold);
        }

        this.spacing = spacing;
        this.maxSlots = maxSlots;
        this.maxLifetime = maxLifetime;
        this.maxSpawnsPerTick = maxSpawnsPerTick;
        this.teleportThreshold = teleportThreshold;
        this.minSpacingRadiusFactor = (Double.isFinite(minSpacingRadiusFactor) && minSpacingRadiusFactor > 0.0)
                ? minSpacingRadiusFactor : MIN_SPACING_RADIUS_FACTOR;
        this.explicitAbsoluteSpacing = (Double.isFinite(explicitAbsoluteSpacing) && explicitAbsoluteSpacing > 0.0)
                ? explicitAbsoluteSpacing : 0.0;

        // Allocate SOA slot buffers
        this.domePosX = new double[maxSlots];
        this.domePosY = new double[maxSlots];
        this.domePosZ = new double[maxSlots];
        this.domeDirX = new float[maxSlots];
        this.domeDirY = new float[maxSlots];
        this.domeDirZ = new float[maxSlots];
        this.domeAge = new float[maxSlots];
        this.domeBirthTime = new double[maxSlots];
        this.domeMaxLifetime = new float[maxSlots];
        this.domeBirthSequenceId = new long[maxSlots];
        this.domeActive = new boolean[maxSlots];
        this.domeIsDynamic = new boolean[maxSlots];

        // Allocate Frozen Birth State SOA
        this.domeBaseRadius = new float[maxSlots];
        this.domeMach = new float[maxSlots];
        this.domeShockRegime = new byte[maxSlots];
        this.domeCurvatureKappa = new float[maxSlots];
        this.domeEccentricity = new float[maxSlots];

        // Allocate circular staging buffer (capped at maxSpawnsPerTick)
        this.stagedPosX = new double[maxSpawnsPerTick];
        this.stagedPosY = new double[maxSpawnsPerTick];
        this.stagedPosZ = new double[maxSpawnsPerTick];
        this.stagedDirX = new float[maxSpawnsPerTick];
        this.stagedDirY = new float[maxSpawnsPerTick];
        this.stagedDirZ = new float[maxSpawnsPerTick];
        this.stagedBirthTime = new double[maxSpawnsPerTick];
        this.stagedBaseRadius = new float[maxSpawnsPerTick];
        this.stagedMach = new float[maxSpawnsPerTick];
        this.stagedShockRegime = new byte[maxSpawnsPerTick];
        this.stagedCurvatureKappa = new float[maxSpawnsPerTick];
        this.stagedEccentricity = new float[maxSpawnsPerTick];
        this.stagedIsDynamic = new boolean[maxSpawnsPerTick];
    }

    public WakeSpawnCoordinator(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold) {
        this(spacing, maxSlots, maxLifetime, maxSpawnsPerTick, teleportThreshold, MIN_SPACING_RADIUS_FACTOR, 0.0);
    }

    public double minSpacingRadiusFactor() {
        return minSpacingRadiusFactor;
    }

    public double explicitAbsoluteSpacing() {
        return explicitAbsoluteSpacing;
    }

    /**
     * Calculates adaptive pulse spacing for this coordinator instance respecting configured
     * precedence: explicit absolute spacing > body factor * baseRadius > velocity budget.
     */
    public double calculatePulseSpacing(double baseRadius, double velocity) {
        if (!Double.isFinite(baseRadius) || baseRadius <= 0.0) {
            throw new IllegalArgumentException("baseRadius must be finite and > 0, got: " + baseRadius);
        }
        if (!Double.isFinite(velocity) || velocity < 0.0) {
            throw new IllegalArgumentException("velocity must be finite and >= 0, got: " + velocity);
        }
        double budgetSpacing = (velocity * DEFAULT_TAU_MIN) / (double) DEFAULT_PULSE_BUDGET;
        if (this.explicitAbsoluteSpacing > 0.0) {
            return Math.max(this.explicitAbsoluteSpacing, budgetSpacing);
        }
        double minGeometricSpacing = this.minSpacingRadiusFactor * baseRadius;
        return Math.max(minGeometricSpacing, budgetSpacing);
    }

    /**
     * Begins a simulation tick advancing from current timelineTime.
     *
     * @param dt tick delta time in seconds (must be finite and >= 0)
     */
    public void beginTick(double dt) {
        beginTick(this.timelineTime, dt);
    }

    /**
     * Begins a simulation tick with an explicitly specified tick start timestamp.
     *
     * @param tickStartTime start timestamp of this tick window (must be finite and >= 0)
     * @param dt tick delta time in seconds (must be finite and >= 0)
     */
    public void beginTick(double tickStartTime, double dt) {
        if (!Double.isFinite(dt) || dt < 0.0) {
            throw new IllegalArgumentException("dt must be finite and >= 0, got: " + dt);
        }
        if (!Double.isFinite(tickStartTime) || tickStartTime < 0.0) {
            throw new IllegalArgumentException("tickStartTime must be finite and >= 0, got: " + tickStartTime);
        }
        if (inTick) {
            throw new IllegalStateException("beginTick called while tick is already in progress; call endTick first");
        }

        this.inTick = true;
        this.currentTickDt = dt;
        this.tickStartTime = tickStartTime;
        this.tickEndTime = tickStartTime + dt;
        this.lastSegmentTEnd = tickStartTime;
        this.stagedWriteIndex = 0;
        this.stagedTotalCandidates = 0;

        // Evaluate dome active state and ages at tickStartTime (current timeline boundary)
        for (int i = 0; i < maxSlots; i++) {
            if (domeBirthSequenceId[i] > 0L) {
                float age = (float) Math.max(0.0, tickStartTime - domeBirthTime[i]);
                domeAge[i] = age;
                domeActive[i] = (age < domeMaxLifetime[i]);
            }
        }
    }

    /**
     * Adds a physical motion segment of the projectile within the current tick window [tickStartTime, tickEndTime].
     * Uses the coordinator's fixed default spacing for backwards compatibility with baseline tests.
     *
     * @param x0 segment start X (finite)
     * @param y0 segment start Y (finite)
     * @param z0 segment start Z (finite)
     * @param x1 segment end X (finite)
     * @param y1 segment end Y (finite)
     * @param z1 segment end Z (finite)
     * @param tStart start timestamp of this segment (finite, >= tickStartTime, non-decreasing)
     * @param tEnd end timestamp of this segment (finite, >= tStart, <= tickEndTime)
     */
    public void addSegment(double x0, double y0, double z0,
                           double x1, double y1, double z1,
                           double tStart, double tEnd) {
        if (!inTick) {
            throw new IllegalStateException("addSegment called outside of an active tick; call beginTick first");
        }
        if (!Double.isFinite(x0) || !Double.isFinite(y0) || !Double.isFinite(z0) ||
            !Double.isFinite(x1) || !Double.isFinite(y1) || !Double.isFinite(z1)) {
            throw new IllegalArgumentException("Segment coordinates must be finite numbers");
        }
        if (!Double.isFinite(tStart) || !Double.isFinite(tEnd) || tStart < 0.0 || tEnd < tStart) {
            throw new IllegalArgumentException("Segment times must be finite, non-negative, and tStart <= tEnd");
        }

        // Validate segment within tick window boundaries
        if (tStart < this.tickStartTime - 1e-9) {
            throw new IllegalArgumentException("Segment start time " + tStart + " is before tick start time " + this.tickStartTime);
        }
        if (tEnd > this.tickEndTime + 1e-9) {
            throw new IllegalArgumentException("Segment end time " + tEnd + " exceeds tick end time " + this.tickEndTime);
        }
        if (tStart < this.lastSegmentTEnd - 1e-9) {
            throw new IllegalArgumentException("Segment timestamps must be non-decreasing within a tick");
        }
        this.lastSegmentTEnd = tEnd;

        // If dt == 0 (paused time), suppress emission and distance accumulation
        if (this.currentTickDt <= 0.0) {
            return;
        }

        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;
        double segLen = Math.sqrt(dx * dx + dy * dy + dz * dz);

        // Teleport threshold check: jump exceeds threshold -> reset accumulator without spawning ghost trail
        if (segLen > teleportThreshold) {
            residualDistance = 0.0;
            residualPhase = 0.0;
            return;
        }

        // Stationary projectile check
        if (segLen < 1e-9) {
            return;
        }

        float dirX = (float) (dx / segLen);
        float dirY = (float) (dy / segLen);
        float dirZ = (float) (dz / segLen);

        double dTotal = segLen + residualDistance;
        if (dTotal < spacing - 1e-9) {
            residualDistance = dTotal;
            residualPhase = dTotal / spacing;
            return;
        }

        double countDouble = Math.floor(dTotal / spacing + 1e-9);
        long count = countDouble > (double) Long.MAX_VALUE ? Long.MAX_VALUE : (long) countDouble;

        // Compute remainder phase in O(1)
        double rNext = dTotal - countDouble * spacing;
        if (!Double.isFinite(rNext) || rNext < 0.0) {
            rNext = 0.0;
        } else if (rNext >= spacing) {
            rNext = 0.0;
        }

        // O(K) Bounded Backwards Evaluation
        int mCount = (int) Math.min(count, (long) maxSpawnsPerTick);
        double dLast = segLen - rNext;

        float defaultBaseRadius = (float) (spacing / MIN_SPACING_RADIUS_FACTOR);

        // Evaluate from earliest retained candidate (m = mCount - 1) to latest (m = 0)
        for (int m = mCount - 1; m >= 0; m--) {
            double dm = dLast - (double) m * spacing;
            double tau = segLen > 1e-12 ? (dm / segLen) : 1.0;
            if (tau < 0.0) tau = 0.0;
            if (tau > 1.0) tau = 1.0;

            double domeX = x0 + tau * dx;
            double domeY = y0 + tau * dy;
            double domeZ = z0 + tau * dz;
            double birthTime = tStart + tau * (tEnd - tStart);

            stagedPosX[stagedWriteIndex] = domeX;
            stagedPosY[stagedWriteIndex] = domeY;
            stagedPosZ[stagedWriteIndex] = domeZ;
            stagedDirX[stagedWriteIndex] = dirX;
            stagedDirY[stagedWriteIndex] = dirY;
            stagedDirZ[stagedWriteIndex] = dirZ;
            stagedBirthTime[stagedWriteIndex] = birthTime;
            stagedBaseRadius[stagedWriteIndex] = defaultBaseRadius;
            stagedMach[stagedWriteIndex] = 0.0f;
            stagedShockRegime[stagedWriteIndex] = (byte) ShockRegime.SUBSONIC.ordinal();
            stagedCurvatureKappa[stagedWriteIndex] = 0.0f;
            stagedEccentricity[stagedWriteIndex] = 1.0f;
            stagedIsDynamic[stagedWriteIndex] = false;

            stagedWriteIndex = (stagedWriteIndex + 1) % maxSpawnsPerTick;
            if (stagedTotalCandidates < maxSpawnsPerTick) {
                stagedTotalCandidates++;
            }
        }

        residualDistance = rNext;
        residualPhase = rNext / spacing;
    }

    /**
     * Adds a physical motion segment with full aerodynamic dynamics, adaptive pulse spacing,
     * and frozen birth state capturing.
     *
     * <p>Sub-tick velocity model: evaluates pulse spacing and emission according to a piecewise-constant
     * average velocity sub-tick model (v = segLen / dtSeg). Spatial coordinates and timestamps of pulses
     * within each segment are interpolated linearly between endpoints. For continuous acceleration,
     * refining trajectories into smaller subsegments per tick provides asymptotic numerical convergence.
     *
     * @param x0 segment start X (finite)
     * @param y0 segment start Y (finite)
     * @param z0 segment start Z (finite)
     * @param x1 segment end X (finite)
     * @param y1 segment end Y (finite)
     * @param z1 segment end Z (finite)
     * @param tStart start timestamp of this segment (finite, >= tickStartTime, non-decreasing)
     * @param tEnd end timestamp of this segment (finite, >= tStart, <= tickEndTime)
     * @param baseRadius projectile base radius Rb in meters > 0
     * @param soundSpeed speed of sound in the current medium in m/s > 0 (e.g. 343.0 in air, 1480.0 in water)
     * @param noseBluntness ratio Rn/Rb in [0.0, 1.0]
     * @param coneHalfAngleRad projectile cone semi-vertex angle in radians in (0, pi/2]
     * @param angleOfAttackRad angle between projectile flight axis and airflow in radians (|AoA| in [0, pi])
     */
    public void addSegmentWithDynamics(double x0, double y0, double z0,
                                       double x1, double y1, double z1,
                                       double tStart, double tEnd,
                                       double baseRadius, double soundSpeed,
                                       double noseBluntness, double coneHalfAngleRad, double angleOfAttackRad) {
        if (!inTick) {
            throw new IllegalStateException("addSegmentWithDynamics called outside of an active tick; call beginTick first");
        }
        if (!Double.isFinite(x0) || !Double.isFinite(y0) || !Double.isFinite(z0) ||
            !Double.isFinite(x1) || !Double.isFinite(y1) || !Double.isFinite(z1)) {
            throw new IllegalArgumentException("Segment coordinates must be finite numbers");
        }
        if (!Double.isFinite(tStart) || !Double.isFinite(tEnd) || tStart < 0.0 || tEnd < tStart) {
            throw new IllegalArgumentException("Segment times must be finite, non-negative, and tStart <= tEnd");
        }
        if (tStart < this.tickStartTime - 1e-9) {
            throw new IllegalArgumentException("Segment start time " + tStart + " is before tick start time " + this.tickStartTime);
        }
        if (tEnd > this.tickEndTime + 1e-9) {
            throw new IllegalArgumentException("Segment end time " + tEnd + " exceeds tick end time " + this.tickEndTime);
        }
        if (tStart < this.lastSegmentTEnd - 1e-9) {
            throw new IllegalArgumentException("Segment timestamps must be non-decreasing within a tick");
        }
        if (!Double.isFinite(baseRadius) || baseRadius <= 0.0) {
            throw new IllegalArgumentException("baseRadius must be finite and > 0, got: " + baseRadius);
        }
        if (!Double.isFinite(soundSpeed) || soundSpeed <= 0.0) {
            throw new IllegalArgumentException("soundSpeed must be finite and > 0, got: " + soundSpeed);
        }
        this.lastSegmentTEnd = tEnd;

        if (this.currentTickDt <= 0.0) {
            return;
        }

        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;
        double segLen = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (segLen > teleportThreshold) {
            residualPhase = 0.0;
            residualDistance = 0.0;
            return;
        }

        if (segLen < 1e-9) {
            return;
        }

        float dirX = (float) (dx / segLen);
        float dirY = (float) (dy / segLen);
        float dirZ = (float) (dz / segLen);

        double dtSeg = tEnd - tStart;
        double velocity = dtSeg > 1e-9 ? (segLen / dtSeg) : 0.0;
        double segSpacing = calculatePulseSpacing(baseRadius, velocity);
        double mach = velocity / soundSpeed;

        ShockRegime regime = ShockRegime.classify(mach, noseBluntness, coneHalfAngleRad, angleOfAttackRad);
        double rn = baseRadius * noseBluntness;
        float curvatureKappa;
        float eccentricity;

        if (regime == ShockRegime.SUBSONIC || mach <= 1.0) {
            curvatureKappa = 0.0f;
            eccentricity = 1.0f;
        } else if (regime == ShockRegime.ATTACHED_CONICAL || rn <= 0.0) {
            curvatureKappa = 0.0f;
            eccentricity = (float) QuadricProfileMath.hyperbolicEccentricity(mach);
        } else {
            curvatureKappa = (float) QuadricProfileMath.billigCurvature(rn, mach);
            eccentricity = (float) QuadricProfileMath.hyperbolicEccentricity(mach);
        }

        // Phase accumulation: dPhi = segLen / segSpacing
        double deltaPhase = segLen / segSpacing;
        double totalPhase = residualPhase + deltaPhase;

        if (totalPhase < 1.0 - 1e-9) {
            residualPhase = totalPhase;
            residualDistance = totalPhase * segSpacing;
            return;
        }

        double countDouble = Math.floor(totalPhase + 1e-9);
        long count = countDouble > (double) Long.MAX_VALUE ? Long.MAX_VALUE : (long) countDouble;

        double rNextPhase = totalPhase - countDouble;
        if (!Double.isFinite(rNextPhase) || rNextPhase < 0.0) {
            rNextPhase = 0.0;
        } else if (rNextPhase >= 1.0) {
            rNextPhase = 0.0;
        }

        int mCount = (int) Math.min(count, (long) maxSpawnsPerTick);
        double dLast = segLen - rNextPhase * segSpacing;

        for (int m = mCount - 1; m >= 0; m--) {
            double dm = dLast - (double) m * segSpacing;
            double tau = segLen > 1e-12 ? (dm / segLen) : 1.0;
            if (tau < 0.0) tau = 0.0;
            if (tau > 1.0) tau = 1.0;

            double domeX = x0 + tau * dx;
            double domeY = y0 + tau * dy;
            double domeZ = z0 + tau * dz;
            double birthTime = tStart + tau * dtSeg;

            stagedPosX[stagedWriteIndex] = domeX;
            stagedPosY[stagedWriteIndex] = domeY;
            stagedPosZ[stagedWriteIndex] = domeZ;
            stagedDirX[stagedWriteIndex] = dirX;
            stagedDirY[stagedWriteIndex] = dirY;
            stagedDirZ[stagedWriteIndex] = dirZ;
            stagedBirthTime[stagedWriteIndex] = birthTime;
            stagedBaseRadius[stagedWriteIndex] = (float) baseRadius;
            stagedMach[stagedWriteIndex] = (float) mach;
            stagedShockRegime[stagedWriteIndex] = (byte) regime.ordinal();
            stagedCurvatureKappa[stagedWriteIndex] = curvatureKappa;
            stagedEccentricity[stagedWriteIndex] = eccentricity;
            stagedIsDynamic[stagedWriteIndex] = true;

            stagedWriteIndex = (stagedWriteIndex + 1) % maxSpawnsPerTick;
            if (stagedTotalCandidates < maxSpawnsPerTick) {
                stagedTotalCandidates++;
            }
        }

        residualPhase = rNextPhase;
        residualDistance = rNextPhase * segSpacing;
    }

    /**
     * Commits all staged candidate domes according to Recent-Priority policy and FIFO slot assignment.
     * Updates timelineTime and resets tick state. Harmless if called repeatedly.
     */
    public void endTick() {
        if (!inTick) {
            return; // Harmless idempotent call
        }
        inTick = false;
        this.timelineTime = this.tickEndTime;

        if (stagedTotalCandidates > 0) {
            int kToCommit = stagedTotalCandidates;
            // Oldest retained candidate in circular buffer starts at:
            int startIdx = (stagedWriteIndex - stagedTotalCandidates + maxSpawnsPerTick) % maxSpawnsPerTick;

            for (int j = 0; j < kToCommit; j++) {
                int bufIdx = (startIdx + j) % maxSpawnsPerTick;

                double candX = stagedPosX[bufIdx];
                double candY = stagedPosY[bufIdx];
                double candZ = stagedPosZ[bufIdx];
                float candDirX = stagedDirX[bufIdx];
                float candDirY = stagedDirY[bufIdx];
                float candDirZ = stagedDirZ[bufIdx];
                double candBirthTime = stagedBirthTime[bufIdx];
                float candBaseRadius = stagedBaseRadius[bufIdx];
                float candMach = stagedMach[bufIdx];
                byte candShockRegime = stagedShockRegime[bufIdx];
                float candCurvatureKappa = stagedCurvatureKappa[bufIdx];
                float candEccentricity = stagedEccentricity[bufIdx];
                boolean candIsDynamic = stagedIsDynamic[bufIdx];

                int slot = findSlotForSpawn(candBirthTime, candIsDynamic);

                domePosX[slot] = candX;
                domePosY[slot] = candY;
                domePosZ[slot] = candZ;
                domeDirX[slot] = candDirX;
                domeDirY[slot] = candDirY;
                domeDirZ[slot] = candDirZ;
                domeBirthTime[slot] = candBirthTime;
                domeAge[slot] = 0.0f;
                domeMaxLifetime[slot] = (float) maxLifetime;
                domeBirthSequenceId[slot] = ++globalSequenceCounter;
                domeActive[slot] = true;
                domeIsDynamic[slot] = candIsDynamic;

                // Frozen Birth State
                domeBaseRadius[slot] = candBaseRadius;
                domeMach[slot] = candMach;
                domeShockRegime[slot] = candShockRegime;
                domeCurvatureKappa[slot] = candCurvatureKappa;
                domeEccentricity[slot] = candEccentricity;

                if (spawnListener != null) {
                    spawnListener.onSpawn(slot, globalSequenceCounter, candBirthTime,
                            candX, candY, candZ, candDirX, candDirY, candDirZ, maxLifetime);
                }
                if (aerodynamicSpawnListener != null) {
                    ShockRegime r = regimeFromOrdinal(candShockRegime);
                    aerodynamicSpawnListener.onSpawnAerodynamic(slot, globalSequenceCounter, candBirthTime,
                            candX, candY, candZ, candDirX, candDirY, candDirZ, maxLifetime,
                            candBaseRadius, candMach, r, candCurvatureKappa, candEccentricity);
                }
            }
        }

        // Finalize dome ages and active status for all slots as of tickEndTime
        for (int i = 0; i < maxSlots; i++) {
            if (domeBirthSequenceId[i] > 0L) {
                float age = (float) Math.max(0.0, tickEndTime - domeBirthTime[i]);
                domeAge[i] = age;
                domeActive[i] = (age < domeMaxLifetime[i]);
            }
        }

        this.stagedWriteIndex = 0;
        this.stagedTotalCandidates = 0;
    }

    /**
     * Selects slot for new candidate dome at candBirthTime.
     *
     * Enforces the Hard Pulse Budget (N_budget = 8):
     * - For dynamic aerodynamic pulses (isDynamic = true): the number of active dynamic pulses
     *   is strictly capped at DEFAULT_PULSE_BUDGET (8), regardless of whether maxSlots is 16 or 32.
     *   If activeDynamicCount >= DEFAULT_PULSE_BUDGET, strict FIFO eviction reclaims the slot of the
     *   oldest active dynamic pulse (minimum domeBirthSequenceId).
     * - For legacy wake domes (isDynamic = false): unconstrained by the 8-pulse budget, can utilize
     *   up to maxSlots, preserving legacy C1-C4 behavior.
     * - Fallback across all domes: uninitialized slots -> inactive/expired slots -> oldest FIFO slot.
     */
    private int findSlotForSpawn(double candBirthTime, boolean isDynamic) {
        if (isDynamic) {
            int activeDynamicCount = 0;
            int oldestDynamicSlot = -1;
            long minDynamicSeq = Long.MAX_VALUE;

            for (int i = 0; i < maxSlots; i++) {
                if (domeBirthSequenceId[i] > 0L && domeActive[i] && domeIsDynamic[i]
                        && candBirthTime < domeBirthTime[i] + domeMaxLifetime[i]) {
                    activeDynamicCount++;
                    if (domeBirthSequenceId[i] < minDynamicSeq) {
                        minDynamicSeq = domeBirthSequenceId[i];
                        oldestDynamicSlot = i;
                    }
                }
            }

            if (activeDynamicCount >= DEFAULT_PULSE_BUDGET && oldestDynamicSlot >= 0) {
                return oldestDynamicSlot;
            }
        }

        for (int i = 0; i < maxSlots; i++) {
            if (domeBirthSequenceId[i] == 0L) {
                return i;
            }
        }

        for (int i = 0; i < maxSlots; i++) {
            if (!domeActive[i] || candBirthTime >= domeBirthTime[i] + domeMaxLifetime[i]) {
                return i;
            }
        }

        int oldestSlot = 0;
        long minSeq = Long.MAX_VALUE;
        for (int i = 0; i < maxSlots; i++) {
            if (domeBirthSequenceId[i] < minSeq) {
                minSeq = domeBirthSequenceId[i];
                oldestSlot = i;
            }
        }
        return oldestSlot;
    }

    public int getActiveDomeCount() {
        int count = 0;
        for (int i = 0; i < maxSlots; i++) {
            if (domeActive[i]) count++;
        }
        return count;
    }

    public double getTimelineTime() {
        return timelineTime;
    }

    public double getResidualDistance() {
        return residualDistance;
    }

    public double getResidualPhase() {
        return residualPhase;
    }

    public double getDomePosX(int slot) {
        checkSlotIndex(slot);
        return domePosX[slot];
    }

    public double getDomePosY(int slot) {
        checkSlotIndex(slot);
        return domePosY[slot];
    }

    public double getDomePosZ(int slot) {
        checkSlotIndex(slot);
        return domePosZ[slot];
    }

    public float getDomeDirX(int slot) {
        checkSlotIndex(slot);
        return domeDirX[slot];
    }

    public float getDomeDirY(int slot) {
        checkSlotIndex(slot);
        return domeDirY[slot];
    }

    public float getDomeDirZ(int slot) {
        checkSlotIndex(slot);
        return domeDirZ[slot];
    }

    public float getDomeAge(int slot) {
        checkSlotIndex(slot);
        return domeAge[slot];
    }

    public float getDomeMaxLifetime(int slot) {
        checkSlotIndex(slot);
        return domeMaxLifetime[slot];
    }

    public double getDomeBirthTime(int slot) {
        checkSlotIndex(slot);
        return domeBirthTime[slot];
    }

    public long getDomeBirthSequenceId(int slot) {
        checkSlotIndex(slot);
        return domeBirthSequenceId[slot];
    }

    public boolean isDomeActive(int slot) {
        checkSlotIndex(slot);
        return domeActive[slot];
    }

    public float getDomeBaseRadius(int slot) {
        checkSlotIndex(slot);
        return domeBaseRadius[slot];
    }

    public float getDomeMach(int slot) {
        checkSlotIndex(slot);
        return domeMach[slot];
    }

    public ShockRegime getDomeShockRegime(int slot) {
        checkSlotIndex(slot);
        return regimeFromOrdinal(domeShockRegime[slot]);
    }

    public float getDomeCurvatureKappa(int slot) {
        checkSlotIndex(slot);
        return domeCurvatureKappa[slot];
    }

    public float getDomeEccentricity(int slot) {
        checkSlotIndex(slot);
        return domeEccentricity[slot];
    }

    public int getMaxSlots() {
        return maxSlots;
    }

    public double getSpacing() {
        return spacing;
    }

    public double spacing() {
        return spacing;
    }

    public double getMaxLifetime() {
        return maxLifetime;
    }

    public int getMaxSpawnsPerTick() {
        return maxSpawnsPerTick;
    }

    public double getTeleportThreshold() {
        return teleportThreshold;
    }

    public long getGlobalSequenceCounter() {
        return globalSequenceCounter;
    }

    /**
     * Resets the coordinator to an empty state with zero heap allocations.
     */
    public void clear() {
        this.inTick = false;
        this.currentTickDt = 0.0;
        this.tickStartTime = 0.0;
        this.tickEndTime = 0.0;
        this.lastSegmentTEnd = 0.0;
        this.stagedWriteIndex = 0;
        this.stagedTotalCandidates = 0;
        this.timelineTime = 0.0;
        this.residualDistance = 0.0;
        this.residualPhase = 0.0;
        this.globalSequenceCounter = 0L;
        java.util.Arrays.fill(this.domeActive, false);
        java.util.Arrays.fill(this.domeAge, 0.0f);
        java.util.Arrays.fill(this.domeBirthTime, 0.0);
        java.util.Arrays.fill(this.domeBirthSequenceId, 0L);
        java.util.Arrays.fill(this.domeBaseRadius, 0.0f);
        java.util.Arrays.fill(this.domeMach, 0.0f);
        java.util.Arrays.fill(this.domeShockRegime, (byte) 0);
        java.util.Arrays.fill(this.domeCurvatureKappa, 0.0f);
        java.util.Arrays.fill(this.domeEccentricity, 1.0f);
        java.util.Arrays.fill(this.domeIsDynamic, false);
    }

    public boolean isDomeDynamic(int slot) {
        checkSlotIndex(slot);
        return domeIsDynamic[slot];
    }

    public int getActiveDynamicDomeCount() {
        int count = 0;
        for (int i = 0; i < maxSlots; i++) {
            if (domeActive[i] && domeIsDynamic[i]) count++;
        }
        return count;
    }

    private void checkSlotIndex(int slot) {
        if (slot < 0 || slot >= maxSlots) {
            throw new IndexOutOfBoundsException("Slot index out of range: " + slot + ", maxSlots: " + maxSlots);
        }
    }

    public static final int VERSION_LEGACY = 1;
    public static final int VERSION_DYNAMIC = 2;

    /**
     * Checkpoint record capturing bitwise-exact state of coordinator for deterministic rewind.
     * Supports both dynamic phase accumulator, frozen birth state, and legacy backward compatibility.
     * Contains an explicit version discriminator: VERSION_LEGACY (1) or VERSION_DYNAMIC (2).
     */
    public record Checkpoint(
            int version,
            double spacing,
            int maxSlots,
            double maxLifetime,
            int maxSpawnsPerTick,
            double teleportThreshold,
            double timelineTime,
            double residualDistance,
            double residualPhase,
            long globalSequenceCounter,
            double[] domePosX,
            double[] domePosY,
            double[] domePosZ,
            float[] domeDirX,
            float[] domeDirY,
            float[] domeDirZ,
            float[] domeAge,
            float[] domeMaxLifetime,
            long[] domeBirthSequenceId,
            boolean[] domeActive,
            double[] domeBirthTime,
            float[] domeBaseRadius,
            float[] domeMach,
            byte[] domeShockRegime,
            float[] domeCurvatureKappa,
            float[] domeEccentricity,
            boolean[] domeIsDynamic
    ) {
        private static float[] defaultBaseRadiusArray(double spacing, int slots) {
            float[] arr = new float[slots];
            java.util.Arrays.fill(arr, (float) (spacing / MIN_SPACING_RADIUS_FACTOR));
            return arr;
        }

        private static float[] defaultEccentricityArray(int slots) {
            float[] arr = new float[slots];
            java.util.Arrays.fill(arr, 1.0f);
            return arr;
        }

        public Checkpoint {
            if (domePosX == null || domePosY == null || domePosZ == null
                    || domeDirX == null || domeDirY == null || domeDirZ == null
                    || domeAge == null || domeMaxLifetime == null
                    || domeBirthSequenceId == null || domeActive == null) {
                throw new IllegalArgumentException("Core checkpoint arrays cannot be null");
            }
            if (version == VERSION_DYNAMIC) {
                if (domeBirthTime == null || domeBaseRadius == null || domeMach == null
                        || domeShockRegime == null || domeCurvatureKappa == null
                        || domeEccentricity == null || domeIsDynamic == null) {
                    throw new IllegalArgumentException("Version 2 checkpoint requires complete aerodynamic arrays; null arrays are not permitted");
                }
                if (domeBirthTime.length != domePosX.length || domeBaseRadius.length != domePosX.length
                        || domeMach.length != domePosX.length || domeShockRegime.length != domePosX.length
                        || domeCurvatureKappa.length != domePosX.length || domeEccentricity.length != domePosX.length
                        || domeIsDynamic.length != domePosX.length) {
                    throw new IllegalArgumentException("Version 2 checkpoint array dimensions mismatch");
                }
                for (int i = 0; i < domeActive.length; i++) {
                    if (domeActive[i]) {
                        if (!Float.isFinite(domeDirX[i]) || !Float.isFinite(domeDirY[i]) || !Float.isFinite(domeDirZ[i])) {
                            throw new IllegalArgumentException("Active dome direction must be finite at slot " + i);
                        }
                        if (!Float.isFinite(domeCurvatureKappa[i]) || domeCurvatureKappa[i] < 0.0f) {
                            throw new IllegalArgumentException("Active dome curvatureKappa must be finite and non-negative at slot " + i);
                        }
                        if (!Float.isFinite(domeEccentricity[i]) || domeEccentricity[i] < 0.0f) {
                            throw new IllegalArgumentException("Active dome eccentricity must be finite and non-negative at slot " + i);
                        }
                        if (domeShockRegime[i] < 0 || domeShockRegime[i] >= ShockRegime.values().length) {
                            throw new IllegalArgumentException("Active dome shock regime ordinal invalid at slot " + i);
                        }
                    }
                }
            }
            domePosX = domePosX.clone();
            domePosY = domePosY.clone();
            domePosZ = domePosZ.clone();
            domeDirX = domeDirX.clone();
            domeDirY = domeDirY.clone();
            domeDirZ = domeDirZ.clone();
            domeAge = domeAge.clone();
            domeMaxLifetime = domeMaxLifetime.clone();
            domeBirthSequenceId = domeBirthSequenceId.clone();
            domeActive = domeActive.clone();
            domeBirthTime = domeBirthTime == null ? new double[domePosX.length] : domeBirthTime.clone();
            domeBaseRadius = domeBaseRadius == null ? defaultBaseRadiusArray(spacing, domePosX.length) : domeBaseRadius.clone();
            domeMach = domeMach == null ? new float[domePosX.length] : domeMach.clone();
            domeShockRegime = domeShockRegime == null ? new byte[domePosX.length] : domeShockRegime.clone();
            domeCurvatureKappa = domeCurvatureKappa == null ? new float[domePosX.length] : domeCurvatureKappa.clone();
            domeEccentricity = domeEccentricity == null ? defaultEccentricityArray(domePosX.length) : domeEccentricity.clone();
            domeIsDynamic = domeIsDynamic == null ? new boolean[domePosX.length] : domeIsDynamic.clone();
        }

        // Backward compatibility constructor: 26 parameters (without version, defaults to VERSION_DYNAMIC)
        public Checkpoint(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold,
                          double timelineTime, double residualDistance, double residualPhase, long globalSequenceCounter,
                          double[] domePosX, double[] domePosY, double[] domePosZ,
                          float[] domeDirX, float[] domeDirY, float[] domeDirZ,
                          float[] domeAge, float[] domeMaxLifetime, long[] domeBirthSequenceId, boolean[] domeActive,
                          double[] domeBirthTime, float[] domeBaseRadius, float[] domeMach,
                          byte[] domeShockRegime, float[] domeCurvatureKappa, float[] domeEccentricity,
                          boolean[] domeIsDynamic) {
            this(VERSION_DYNAMIC, spacing, maxSlots, maxLifetime, maxSpawnsPerTick, teleportThreshold, timelineTime,
                    residualDistance, residualPhase, globalSequenceCounter,
                    domePosX, domePosY, domePosZ, domeDirX, domeDirY, domeDirZ,
                    domeAge, domeMaxLifetime, domeBirthSequenceId, domeActive,
                    domeBirthTime, domeBaseRadius, domeMach, domeShockRegime, domeCurvatureKappa, domeEccentricity,
                    domeIsDynamic);
        }

        // Backward compatibility constructor: 24 parameters (without domeIsDynamic, defaults to VERSION_DYNAMIC)
        public Checkpoint(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold,
                          double timelineTime, double residualDistance, double residualPhase, long globalSequenceCounter,
                          double[] domePosX, double[] domePosY, double[] domePosZ,
                          float[] domeDirX, float[] domeDirY, float[] domeDirZ,
                          float[] domeAge, float[] domeMaxLifetime, long[] domeBirthSequenceId, boolean[] domeActive,
                          double[] domeBirthTime, float[] domeBaseRadius, float[] domeMach,
                          byte[] domeShockRegime, float[] domeCurvatureKappa, float[] domeEccentricity) {
            this(VERSION_DYNAMIC, spacing, maxSlots, maxLifetime, maxSpawnsPerTick, teleportThreshold, timelineTime,
                    residualDistance, residualPhase, globalSequenceCounter,
                    domePosX, domePosY, domePosZ, domeDirX, domeDirY, domeDirZ,
                    domeAge, domeMaxLifetime, domeBirthSequenceId, domeActive,
                    domeBirthTime, domeBaseRadius, domeMach, domeShockRegime, domeCurvatureKappa, domeEccentricity,
                    new boolean[maxSlots]);
        }

        // Legacy constructor: 17 parameters (VERSION_LEGACY)
        public Checkpoint(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold,
                          double timelineTime, double residualDistance, long globalSequenceCounter,
                          double[] domePosX, double[] domePosY, double[] domePosZ,
                          float[] domeDirX, float[] domeDirY, float[] domeDirZ,
                          float[] domeAge, float[] domeMaxLifetime, long[] domeBirthSequenceId, boolean[] domeActive) {
            this(VERSION_LEGACY, spacing, maxSlots, maxLifetime, maxSpawnsPerTick, teleportThreshold, timelineTime,
                    residualDistance, spacing > 0.0 ? (residualDistance / spacing) : 0.0, globalSequenceCounter,
                    domePosX, domePosY, domePosZ, domeDirX, domeDirY, domeDirZ, domeAge, domeMaxLifetime, domeBirthSequenceId, domeActive,
                    new double[maxSlots], defaultBaseRadiusArray(spacing, maxSlots), new float[maxSlots], new byte[maxSlots], new float[maxSlots], defaultEccentricityArray(maxSlots),
                    new boolean[maxSlots]);
        }

        // Legacy constructor: 18 parameters with domeBirthTime (VERSION_LEGACY)
        public Checkpoint(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold,
                          double timelineTime, double residualDistance, long globalSequenceCounter,
                          double[] domePosX, double[] domePosY, double[] domePosZ,
                          float[] domeDirX, float[] domeDirY, float[] domeDirZ,
                          float[] domeAge, float[] domeMaxLifetime, long[] domeBirthSequenceId, boolean[] domeActive,
                          double[] domeBirthTime) {
            this(VERSION_LEGACY, spacing, maxSlots, maxLifetime, maxSpawnsPerTick, teleportThreshold, timelineTime,
                    residualDistance, spacing > 0.0 ? (residualDistance / spacing) : 0.0, globalSequenceCounter,
                    domePosX, domePosY, domePosZ, domeDirX, domeDirY, domeDirZ, domeAge, domeMaxLifetime, domeBirthSequenceId, domeActive,
                    domeBirthTime, defaultBaseRadiusArray(spacing, maxSlots), new float[maxSlots], new byte[maxSlots], new float[maxSlots], defaultEccentricityArray(maxSlots),
                    new boolean[maxSlots]);
        }

        @Override public double[] domePosX() { return domePosX.clone(); }
        @Override public double[] domePosY() { return domePosY.clone(); }
        @Override public double[] domePosZ() { return domePosZ.clone(); }
        @Override public float[] domeDirX() { return domeDirX.clone(); }
        @Override public float[] domeDirY() { return domeDirY.clone(); }
        @Override public float[] domeDirZ() { return domeDirZ.clone(); }
        @Override public float[] domeAge() { return domeAge.clone(); }
        @Override public float[] domeMaxLifetime() { return domeMaxLifetime.clone(); }
        @Override public long[] domeBirthSequenceId() { return domeBirthSequenceId.clone(); }
        @Override public boolean[] domeActive() { return domeActive.clone(); }
        @Override public double[] domeBirthTime() { return domeBirthTime.clone(); }
        @Override public float[] domeBaseRadius() { return domeBaseRadius.clone(); }
        @Override public float[] domeMach() { return domeMach.clone(); }
        @Override public byte[] domeShockRegime() { return domeShockRegime.clone(); }
        @Override public float[] domeCurvatureKappa() { return domeCurvatureKappa.clone(); }
        @Override public float[] domeEccentricity() { return domeEccentricity.clone(); }
        @Override public boolean[] domeIsDynamic() { return domeIsDynamic == null ? new boolean[maxSlots] : domeIsDynamic.clone(); }
    }

    /**
     * Captures a snapshot of current simulation state including dynamic phase and frozen birth attributes.
     */
    public Checkpoint createCheckpoint() {
        return new Checkpoint(
                VERSION_DYNAMIC,
                this.spacing,
                this.maxSlots,
                this.maxLifetime,
                this.maxSpawnsPerTick,
                this.teleportThreshold,
                this.timelineTime,
                this.residualDistance,
                this.residualPhase,
                this.globalSequenceCounter,
                this.domePosX,
                this.domePosY,
                this.domePosZ,
                this.domeDirX,
                this.domeDirY,
                this.domeDirZ,
                this.domeAge,
                this.domeMaxLifetime,
                this.domeBirthSequenceId,
                this.domeActive,
                this.domeBirthTime,
                this.domeBaseRadius,
                this.domeMach,
                this.domeShockRegime,
                this.domeCurvatureKappa,
                this.domeEccentricity,
                this.domeIsDynamic
        );
    }

    /**
     * Restores state exactly from a checkpoint. Restores into pre-allocated arrays with zero new allocation.
     * Enforces strict validation of configuration, dimensions, version, and numerical bounds before mutating state.
     * Supports both modern dynamic phase checkpoints (VERSION_DYNAMIC) and legacy checkpoints (VERSION_LEGACY) seamlessly.
     */
    public void restoreCheckpoint(Checkpoint cp) {
        if (cp == null) {
            throw new IllegalArgumentException("Checkpoint cannot be null");
        }
        if (cp.version() != VERSION_LEGACY && cp.version() != VERSION_DYNAMIC) {
            throw new IllegalArgumentException("Unsupported checkpoint version: " + cp.version());
        }
        if (Double.compare(cp.spacing(), this.spacing) != 0) {
            throw new IllegalArgumentException("Incompatible spacing: checkpoint has " + cp.spacing() + ", coordinator has " + this.spacing);
        }
        if (cp.maxSlots() != this.maxSlots) {
            throw new IllegalArgumentException("Incompatible maxSlots: checkpoint has " + cp.maxSlots() + ", coordinator has " + this.maxSlots);
        }
        if (Double.compare(cp.maxLifetime(), this.maxLifetime) != 0) {
            throw new IllegalArgumentException("Incompatible maxLifetime: checkpoint has " + cp.maxLifetime() + ", coordinator has " + this.maxLifetime);
        }
        if (cp.maxSpawnsPerTick() != this.maxSpawnsPerTick) {
            throw new IllegalArgumentException("Incompatible maxSpawnsPerTick: checkpoint has " + cp.maxSpawnsPerTick() + ", coordinator has " + this.maxSpawnsPerTick);
        }
        if (Double.compare(cp.teleportThreshold(), this.teleportThreshold) != 0) {
            throw new IllegalArgumentException("Incompatible teleportThreshold: checkpoint has " + cp.teleportThreshold() + ", coordinator has " + this.teleportThreshold);
        }

        if (cp.domePosX == null || cp.domePosX.length != maxSlots ||
            cp.domePosY == null || cp.domePosY.length != maxSlots ||
            cp.domePosZ == null || cp.domePosZ.length != maxSlots ||
            cp.domeDirX == null || cp.domeDirX.length != maxSlots ||
            cp.domeDirY == null || cp.domeDirY.length != maxSlots ||
            cp.domeDirZ == null || cp.domeDirZ.length != maxSlots ||
            cp.domeAge == null || cp.domeAge.length != maxSlots ||
            cp.domeMaxLifetime == null || cp.domeMaxLifetime.length != maxSlots ||
            cp.domeBirthSequenceId == null || cp.domeBirthSequenceId.length != maxSlots ||
            cp.domeActive == null || cp.domeActive.length != maxSlots) {
            throw new IllegalArgumentException("Incompatible checkpoint array dimensions");
        }

        if (!Double.isFinite(cp.timelineTime()) || cp.timelineTime() < 0.0) {
            throw new IllegalArgumentException("Invalid timelineTime in checkpoint: " + cp.timelineTime());
        }

        if (cp.version() == VERSION_LEGACY) {
            if (!Double.isFinite(cp.residualDistance()) || cp.residualDistance() < 0.0 || cp.residualDistance() >= this.spacing) {
                throw new IllegalArgumentException("Invalid legacy residual distance in checkpoint: " + cp.residualDistance() + ", spacing: " + this.spacing);
            }
        } else {
            // VERSION_DYNAMIC
            if (!Double.isFinite(cp.residualDistance()) || cp.residualDistance() < 0.0) {
                throw new IllegalArgumentException("Invalid dynamic residual distance in checkpoint: " + cp.residualDistance());
            }
            if (!Double.isFinite(cp.residualPhase()) || cp.residualPhase() < 0.0 || cp.residualPhase() >= 1.0) {
                throw new IllegalArgumentException("Invalid dynamic residual phase in checkpoint: " + cp.residualPhase() + ", must be in [0.0, 1.0)");
            }
            if (cp.domeBirthTime == null || cp.domeBirthTime.length != maxSlots ||
                cp.domeBaseRadius == null || cp.domeBaseRadius.length != maxSlots ||
                cp.domeMach == null || cp.domeMach.length != maxSlots ||
                cp.domeShockRegime == null || cp.domeShockRegime.length != maxSlots ||
                cp.domeCurvatureKappa == null || cp.domeCurvatureKappa.length != maxSlots ||
                cp.domeEccentricity == null || cp.domeEccentricity.length != maxSlots ||
                cp.domeIsDynamic == null || cp.domeIsDynamic.length != maxSlots) {
                throw new IllegalArgumentException("Incompatible dynamic aerodynamic checkpoint array dimensions");
            }
        }

        // Validate active dome elements
        for (int i = 0; i < maxSlots; i++) {
            if (cp.domeActive[i]) {
                if (!Double.isFinite(cp.domePosX[i]) || !Double.isFinite(cp.domePosY[i]) || !Double.isFinite(cp.domePosZ[i])) {
                    throw new IllegalArgumentException("Active dome position must be finite at slot " + i);
                }
                if (cp.version() == VERSION_DYNAMIC) {
                    if (!Float.isFinite(cp.domeDirX[i]) || !Float.isFinite(cp.domeDirY[i]) || !Float.isFinite(cp.domeDirZ[i])) {
                        throw new IllegalArgumentException("Active dome direction must be finite at slot " + i);
                    }
                    float dirLenSq = cp.domeDirX[i] * cp.domeDirX[i] + cp.domeDirY[i] * cp.domeDirY[i] + cp.domeDirZ[i] * cp.domeDirZ[i];
                    if (dirLenSq > 1e-6f && Math.abs(dirLenSq - 1.0f) > 0.05f) {
                        throw new IllegalArgumentException("Active dome direction must be unit length at slot " + i);
                    }
                    if (!Float.isFinite(cp.domeAge[i]) || cp.domeAge[i] < 0.0f || cp.domeAge[i] > cp.domeMaxLifetime[i] + 0.05f) {
                        throw new IllegalArgumentException("Active dome age out of bounds at slot " + i);
                    }
                    if (!Float.isFinite(cp.domeMaxLifetime[i]) || cp.domeMaxLifetime[i] <= 0.0f) {
                        throw new IllegalArgumentException("Active dome maxLifetime must be positive at slot " + i);
                    }
                    if (cp.domeBirthTime != null && (!Double.isFinite(cp.domeBirthTime[i]) || cp.domeBirthTime[i] < 0.0 || cp.domeBirthTime[i] > cp.timelineTime() + 0.05)) {
                        throw new IllegalArgumentException("Active dome birthTime out of bounds at slot " + i);
                    }
                    if (cp.domeBaseRadius != null && (!Float.isFinite(cp.domeBaseRadius[i]) || cp.domeBaseRadius[i] <= 0.0f)) {
                        throw new IllegalArgumentException("Active dome baseRadius must be positive at slot " + i);
                    }
                    if (cp.domeMach != null && (!Float.isFinite(cp.domeMach[i]) || cp.domeMach[i] < 0.0f)) {
                        throw new IllegalArgumentException("Active dome Mach must be non-negative at slot " + i);
                    }
                    if (cp.domeCurvatureKappa != null && (!Float.isFinite(cp.domeCurvatureKappa[i]) || cp.domeCurvatureKappa[i] < 0.0f)) {
                        throw new IllegalArgumentException("Active dome curvatureKappa must be finite and non-negative at slot " + i);
                    }
                    if (cp.domeEccentricity != null && (!Float.isFinite(cp.domeEccentricity[i]) || cp.domeEccentricity[i] < 0.0f)) {
                        throw new IllegalArgumentException("Active dome eccentricity must be finite and non-negative at slot " + i);
                    }
                    if (cp.domeShockRegime != null && (cp.domeShockRegime[i] < 0 || cp.domeShockRegime[i] >= ShockRegime.values().length)) {
                        throw new IllegalArgumentException("Active dome shock regime ordinal invalid at slot " + i);
                    }
                }
            }
        }

        // Apply state safely only after all validations have passed
        this.inTick = false;
        this.stagedWriteIndex = 0;
        this.stagedTotalCandidates = 0;
        this.timelineTime = cp.timelineTime();
        this.residualDistance = cp.residualDistance();

        if (cp.version() == VERSION_LEGACY) {
            this.residualPhase = (this.spacing > 0.0) ? (cp.residualDistance() / this.spacing) : 0.0;
        } else {
            this.residualPhase = cp.residualPhase();
        }

        this.globalSequenceCounter = cp.globalSequenceCounter();
        System.arraycopy(cp.domePosX, 0, this.domePosX, 0, maxSlots);
        System.arraycopy(cp.domePosY, 0, this.domePosY, 0, maxSlots);
        System.arraycopy(cp.domePosZ, 0, this.domePosZ, 0, maxSlots);
        System.arraycopy(cp.domeDirX, 0, this.domeDirX, 0, maxSlots);
        System.arraycopy(cp.domeDirY, 0, this.domeDirY, 0, maxSlots);
        System.arraycopy(cp.domeDirZ, 0, this.domeDirZ, 0, maxSlots);
        System.arraycopy(cp.domeAge, 0, this.domeAge, 0, maxSlots);
        System.arraycopy(cp.domeMaxLifetime, 0, this.domeMaxLifetime, 0, maxSlots);
        System.arraycopy(cp.domeBirthSequenceId, 0, this.domeBirthSequenceId, 0, maxSlots);
        System.arraycopy(cp.domeActive, 0, this.domeActive, 0, maxSlots);

        if (cp.domeBirthTime != null && cp.domeBirthTime.length == maxSlots) {
            System.arraycopy(cp.domeBirthTime, 0, this.domeBirthTime, 0, maxSlots);
        } else {
            java.util.Arrays.fill(this.domeBirthTime, 0.0);
        }

        if (cp.domeBaseRadius != null && cp.domeBaseRadius.length == maxSlots) {
            System.arraycopy(cp.domeBaseRadius, 0, this.domeBaseRadius, 0, maxSlots);
        } else {
            java.util.Arrays.fill(this.domeBaseRadius, (float) (this.spacing / MIN_SPACING_RADIUS_FACTOR));
        }

        if (cp.domeMach != null && cp.domeMach.length == maxSlots) {
            System.arraycopy(cp.domeMach, 0, this.domeMach, 0, maxSlots);
        } else {
            java.util.Arrays.fill(this.domeMach, 0.0f);
        }

        if (cp.domeShockRegime != null && cp.domeShockRegime.length == maxSlots) {
            System.arraycopy(cp.domeShockRegime, 0, this.domeShockRegime, 0, maxSlots);
        } else {
            java.util.Arrays.fill(this.domeShockRegime, (byte) ShockRegime.SUBSONIC.ordinal());
        }

        if (cp.domeCurvatureKappa != null && cp.domeCurvatureKappa.length == maxSlots) {
            System.arraycopy(cp.domeCurvatureKappa, 0, this.domeCurvatureKappa, 0, maxSlots);
        } else {
            java.util.Arrays.fill(this.domeCurvatureKappa, 0.0f);
        }

        if (cp.domeEccentricity != null && cp.domeEccentricity.length == maxSlots) {
            System.arraycopy(cp.domeEccentricity, 0, this.domeEccentricity, 0, maxSlots);
        } else {
            java.util.Arrays.fill(this.domeEccentricity, 1.0f);
        }

        if (cp.domeIsDynamic != null && cp.domeIsDynamic.length == maxSlots) {
            System.arraycopy(cp.domeIsDynamic, 0, this.domeIsDynamic, 0, maxSlots);
        } else {
            java.util.Arrays.fill(this.domeIsDynamic, false);
        }
    }
}
