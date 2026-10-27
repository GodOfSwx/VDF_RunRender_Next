package dev.archetype.vfx.core.wake;

import java.util.Arrays;

/**
 * Pre-allocated Structure-of-Arrays (SOA) state container capturing a self-contained,
 * bitwise-consistent snapshot of aerodynamic projectile simulation state.
 *
 * Encapsulates:
 * 1. Attached supersonic shockwave geometry and thermodynamic parameters.
 * 2. Continuous sheath polyline tracing the true spatial trajectory arc length.
 * 3. World-anchored wake pulses (domes) with frozen birth states.
 * 4. Simulation tick and lifecycle metadata.
 *
 * Pure Java 21 engine simulation component residing strictly in :core (Iron Rule 1).
 * Zero heap allocation in steady-state copy, capture, and rendering passes (Iron Rule 3).
 */
public final class AerodynamicSnapshot {

    public static final int DEFAULT_MAX_PULSES = 16;
    public static final int DEFAULT_POLYLINE_CAPACITY = 64;

    private final int maxPulses;

    // --- Simulation & Lifecycle Metadata ---
    public long simulationTick = 0;
    public double simulationTime = 0.0;
    public double dt = 0.05;
    public boolean active = false;
    public boolean projectileAlive = false;

    // --- Attached Shockwave Parameters ---
    public ShockRegime regime = ShockRegime.SUBSONIC;
    public double baseRadius = 0.0;
    public double mach = 0.0;
    public double speed = 0.0;
    public double noseBluntness = 0.0;
    public double coneHalfAngleRad = 0.0;
    public double angleOfAttackRad = 0.0;

    public double shockApexX = 0.0;
    public double shockApexY = 0.0;
    public double shockApexZ = 0.0;
    public float shockDirX = 1.0f;
    public float shockDirY = 0.0f;
    public float shockDirZ = 0.0f;

    public double shockKappa = 0.0;
    public double shockEccentricity = 0.0;
    public double shockDetachmentDelta = 0.0;
    public double shockWaveAngleBeta = 0.0;

    // --- Artistic Visual Styling Multipliers ---
    public double visualScaleRadius = 1.0;
    public double visualScaleLength = 1.0;
    public float visualRimBrightness = 1.0f;
    public float visualEdgeSharpness = 1.0f;
    public float visualDecayPower = 1.0f;
    public int stylePresetOrdinal = 0;

    // --- Continuous Sheath Polyline Buffer ---
    public double targetSheathLength = 0.0;
    public final TrajectoryPolyline sheathPolyline;

    // --- World-Anchored Wake Pulses (SOA) ---
    public int activePulseCount = 0;
    public final double[] pulsePosX;
    public final double[] pulsePosY;
    public final double[] pulsePosZ;
    public final float[] pulseDirX;
    public final float[] pulseDirY;
    public final float[] pulseDirZ;
    public final float[] pulseAge;
    public final float[] pulseMaxLifetime;
    public final double[] pulseBirthTime;
    public final float[] pulseBaseRadius;
    public final float[] pulseMach;
    public final byte[] pulseShockRegime;
    public final float[] pulseCurvatureKappa;
    public final float[] pulseEccentricity;
    public final long[] pulseBirthSequenceId;
    public final boolean[] pulseIsDynamic;

    public AerodynamicSnapshot() {
        this(DEFAULT_MAX_PULSES, DEFAULT_POLYLINE_CAPACITY);
    }

    public AerodynamicSnapshot(int maxPulses, int polylineCapacity) {
        if (maxPulses < 1) {
            throw new IllegalArgumentException("maxPulses must be >= 1, got: " + maxPulses);
        }
        this.maxPulses = maxPulses;
        this.sheathPolyline = new TrajectoryPolyline(polylineCapacity);

        this.pulsePosX = new double[maxPulses];
        this.pulsePosY = new double[maxPulses];
        this.pulsePosZ = new double[maxPulses];
        this.pulseDirX = new float[maxPulses];
        this.pulseDirY = new float[maxPulses];
        this.pulseDirZ = new float[maxPulses];
        this.pulseAge = new float[maxPulses];
        this.pulseMaxLifetime = new float[maxPulses];
        this.pulseBirthTime = new double[maxPulses];
        this.pulseBaseRadius = new float[maxPulses];
        this.pulseMach = new float[maxPulses];
        this.pulseShockRegime = new byte[maxPulses];
        this.pulseCurvatureKappa = new float[maxPulses];
        this.pulseEccentricity = new float[maxPulses];
        this.pulseBirthSequenceId = new long[maxPulses];
        this.pulseIsDynamic = new boolean[maxPulses];
    }

    /**
     * Resets all fields and buffers to an inactive, clean state without heap allocation.
     */
    public void clear() {
        this.simulationTick = 0;
        this.simulationTime = 0.0;
        this.dt = 0.05;
        this.active = false;
        this.projectileAlive = false;

        this.regime = ShockRegime.SUBSONIC;
        this.baseRadius = 0.0;
        this.mach = 0.0;
        this.speed = 0.0;
        this.noseBluntness = 0.0;
        this.coneHalfAngleRad = 0.0;
        this.angleOfAttackRad = 0.0;

        this.shockApexX = 0.0;
        this.shockApexY = 0.0;
        this.shockApexZ = 0.0;
        this.shockDirX = 1.0f;
        this.shockDirY = 0.0f;
        this.shockDirZ = 0.0f;

        this.shockKappa = 0.0;
        this.shockEccentricity = 0.0;
        this.shockDetachmentDelta = 0.0;
        this.shockWaveAngleBeta = 0.0;

        this.visualScaleRadius = 1.0;
        this.visualScaleLength = 1.0;
        this.visualRimBrightness = 1.0f;
        this.visualEdgeSharpness = 1.0f;
        this.visualDecayPower = 1.0f;
        this.stylePresetOrdinal = 0;

        this.targetSheathLength = 0.0;
        this.sheathPolyline.clear();

        this.activePulseCount = 0;
        Arrays.fill(this.pulsePosX, 0.0);
        Arrays.fill(this.pulsePosY, 0.0);
        Arrays.fill(this.pulsePosZ, 0.0);
        Arrays.fill(this.pulseDirX, 0.0f);
        Arrays.fill(this.pulseDirY, 0.0f);
        Arrays.fill(this.pulseDirZ, 0.0f);
        Arrays.fill(this.pulseAge, 0.0f);
        Arrays.fill(this.pulseMaxLifetime, 0.0f);
        Arrays.fill(this.pulseBirthTime, 0.0);
        Arrays.fill(this.pulseBaseRadius, 0.0f);
        Arrays.fill(this.pulseMach, 0.0f);
        Arrays.fill(this.pulseShockRegime, (byte) 0);
        Arrays.fill(this.pulseCurvatureKappa, 0.0f);
        Arrays.fill(this.pulseEccentricity, 0.0f);
        Arrays.fill(this.pulseBirthSequenceId, 0L);
        Arrays.fill(this.pulseIsDynamic, false);
    }

    /**
     * Performs a deep copy from source snapshot into this snapshot with strictly zero heap allocations.
     *
     * @param source source snapshot to copy from
     */
    public void copyFrom(AerodynamicSnapshot source) {
        if (source == null) {
            clear();
            return;
        }

        this.simulationTick = source.simulationTick;
        this.simulationTime = source.simulationTime;
        this.dt = source.dt;
        this.active = source.active;
        this.projectileAlive = source.projectileAlive;

        this.regime = source.regime;
        this.baseRadius = source.baseRadius;
        this.mach = source.mach;
        this.speed = source.speed;
        this.noseBluntness = source.noseBluntness;
        this.coneHalfAngleRad = source.coneHalfAngleRad;
        this.angleOfAttackRad = source.angleOfAttackRad;

        this.shockApexX = source.shockApexX;
        this.shockApexY = source.shockApexY;
        this.shockApexZ = source.shockApexZ;
        this.shockDirX = source.shockDirX;
        this.shockDirY = source.shockDirY;
        this.shockDirZ = source.shockDirZ;

        this.shockKappa = source.shockKappa;
        this.shockEccentricity = source.shockEccentricity;
        this.shockDetachmentDelta = source.shockDetachmentDelta;
        this.shockWaveAngleBeta = source.shockWaveAngleBeta;

        this.visualScaleRadius = source.visualScaleRadius;
        this.visualScaleLength = source.visualScaleLength;
        this.visualRimBrightness = source.visualRimBrightness;
        this.visualEdgeSharpness = source.visualEdgeSharpness;
        this.visualDecayPower = source.visualDecayPower;
        this.stylePresetOrdinal = source.stylePresetOrdinal;

        this.targetSheathLength = source.targetSheathLength;
        this.sheathPolyline.copyFrom(source.sheathPolyline);

        int count = Math.min(this.maxPulses, source.activePulseCount);
        this.activePulseCount = count;
        if (count > 0) {
            System.arraycopy(source.pulsePosX, 0, this.pulsePosX, 0, count);
            System.arraycopy(source.pulsePosY, 0, this.pulsePosY, 0, count);
            System.arraycopy(source.pulsePosZ, 0, this.pulsePosZ, 0, count);
            System.arraycopy(source.pulseDirX, 0, this.pulseDirX, 0, count);
            System.arraycopy(source.pulseDirY, 0, this.pulseDirY, 0, count);
            System.arraycopy(source.pulseDirZ, 0, this.pulseDirZ, 0, count);
            System.arraycopy(source.pulseAge, 0, this.pulseAge, 0, count);
            System.arraycopy(source.pulseMaxLifetime, 0, this.pulseMaxLifetime, 0, count);
            System.arraycopy(source.pulseBirthTime, 0, this.pulseBirthTime, 0, count);
            System.arraycopy(source.pulseBaseRadius, 0, this.pulseBaseRadius, 0, count);
            System.arraycopy(source.pulseMach, 0, this.pulseMach, 0, count);
            System.arraycopy(source.pulseShockRegime, 0, this.pulseShockRegime, 0, count);
            System.arraycopy(source.pulseCurvatureKappa, 0, this.pulseCurvatureKappa, 0, count);
            System.arraycopy(source.pulseEccentricity, 0, this.pulseEccentricity, 0, count);
            System.arraycopy(source.pulseBirthSequenceId, 0, this.pulseBirthSequenceId, 0, count);
            System.arraycopy(source.pulseIsDynamic, 0, this.pulseIsDynamic, 0, count);
        }
        if (count < this.maxPulses) {
            Arrays.fill(this.pulsePosX, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulsePosY, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulsePosZ, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulseDirX, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseDirY, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseDirZ, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseAge, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseMaxLifetime, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseBirthTime, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulseBaseRadius, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseMach, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseShockRegime, count, this.maxPulses, (byte) 0);
            Arrays.fill(this.pulseCurvatureKappa, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseEccentricity, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseBirthSequenceId, count, this.maxPulses, 0L);
            Arrays.fill(this.pulseIsDynamic, count, this.maxPulses, false);
        }
    }

    /**
     * Captures active wake pulses directly from WakeSpawnCoordinator with zero heap allocations.
     *
     * @param coordinator simulation coordinator
     */
    public void capturePulses(WakeSpawnCoordinator coordinator) {
        if (coordinator == null) {
            this.activePulseCount = 0;
            Arrays.fill(this.pulsePosX, 0.0);
            Arrays.fill(this.pulsePosY, 0.0);
            Arrays.fill(this.pulsePosZ, 0.0);
            Arrays.fill(this.pulseDirX, 0.0f);
            Arrays.fill(this.pulseDirY, 0.0f);
            Arrays.fill(this.pulseDirZ, 0.0f);
            Arrays.fill(this.pulseAge, 0.0f);
            Arrays.fill(this.pulseMaxLifetime, 0.0f);
            Arrays.fill(this.pulseBirthTime, 0.0);
            Arrays.fill(this.pulseBaseRadius, 0.0f);
            Arrays.fill(this.pulseMach, 0.0f);
            Arrays.fill(this.pulseShockRegime, (byte) 0);
            Arrays.fill(this.pulseCurvatureKappa, 0.0f);
            Arrays.fill(this.pulseEccentricity, 0.0f);
            Arrays.fill(this.pulseBirthSequenceId, 0L);
            Arrays.fill(this.pulseIsDynamic, false);
            return;
        }

        int maxSlots = coordinator.getMaxSlots();
        int count = 0;

        for (int slot = 0; slot < maxSlots && count < maxPulses; slot++) {
            if (coordinator.isDomeActive(slot)) {
                this.pulsePosX[count] = coordinator.getDomePosX(slot);
                this.pulsePosY[count] = coordinator.getDomePosY(slot);
                this.pulsePosZ[count] = coordinator.getDomePosZ(slot);
                this.pulseDirX[count] = coordinator.getDomeDirX(slot);
                this.pulseDirY[count] = coordinator.getDomeDirY(slot);
                this.pulseDirZ[count] = coordinator.getDomeDirZ(slot);
                this.pulseAge[count] = coordinator.getDomeAge(slot);
                this.pulseMaxLifetime[count] = coordinator.getDomeMaxLifetime(slot);
                this.pulseBirthTime[count] = coordinator.getDomeBirthTime(slot);
                this.pulseBaseRadius[count] = coordinator.getDomeBaseRadius(slot);
                this.pulseMach[count] = coordinator.getDomeMach(slot);
                this.pulseShockRegime[count] = (byte) coordinator.getDomeShockRegime(slot).ordinal();
                this.pulseCurvatureKappa[count] = coordinator.getDomeCurvatureKappa(slot);
                this.pulseEccentricity[count] = coordinator.getDomeEccentricity(slot);
                this.pulseBirthSequenceId[count] = coordinator.getDomeBirthSequenceId(slot);
                this.pulseIsDynamic[count] = coordinator.isDomeDynamic(slot);
                count++;
            }
        }
        this.activePulseCount = count;
        if (count < this.maxPulses) {
            Arrays.fill(this.pulsePosX, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulsePosY, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulsePosZ, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulseDirX, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseDirY, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseDirZ, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseAge, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseMaxLifetime, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseBirthTime, count, this.maxPulses, 0.0);
            Arrays.fill(this.pulseBaseRadius, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseMach, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseShockRegime, count, this.maxPulses, (byte) 0);
            Arrays.fill(this.pulseCurvatureKappa, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseEccentricity, count, this.maxPulses, 0.0f);
            Arrays.fill(this.pulseBirthSequenceId, count, this.maxPulses, 0L);
            Arrays.fill(this.pulseIsDynamic, count, this.maxPulses, false);
        }
    }

    /**
     * Captures continuous sheath from TrajectoryHistory with zero heap allocations.
     * If mach <= 1.0 (subsonic) or baseRadius <= 0, resets targetSheathLength to 0.0 and clears polyline.
     *
     * @param history trajectory history buffer
     * @param baseRadius projectile base radius Rb > 0
     * @param mach Mach number
     */
    public void captureSheath(TrajectoryHistory history, double baseRadius, double mach) {
        if (history == null) {
            this.targetSheathLength = 0.0;
            this.sheathPolyline.clear();
            return;
        }

        this.targetSheathLength = TrajectoryHistory.computeSheathLength(baseRadius, mach);
        if (this.targetSheathLength <= 1e-9) {
            this.sheathPolyline.clear();
            return;
        }
        history.extractSheathPolyline(this.targetSheathLength, this.sheathPolyline);
    }

    /**
     * Captures continuous sheath from TrajectoryHistory starting from an explicit subtick head.
     * If mach <= 1.0 (subsonic) or baseRadius <= 0, resets targetSheathLength to 0.0 and clears polyline.
     *
     * @param history trajectory history buffer
     * @param baseRadius projectile base radius Rb > 0
     * @param mach Mach number
     * @param headX subtick head world X
     * @param headY subtick head world Y
     * @param headZ subtick head world Z
     * @param headTime subtick head timestamp
     * @param headDirX head forward direction X
     * @param headDirY head forward direction Y
     * @param headDirZ head forward direction Z
     */
    public void captureSheathWithHead(TrajectoryHistory history, double baseRadius, double mach,
                                      double headX, double headY, double headZ, double headTime,
                                      float headDirX, float headDirY, float headDirZ) {
        if (history == null) {
            this.targetSheathLength = 0.0;
            this.sheathPolyline.clear();
            return;
        }

        this.targetSheathLength = TrajectoryHistory.computeSheathLength(baseRadius, mach);
        if (this.targetSheathLength <= 1e-9) {
            this.sheathPolyline.clear();
            return;
        }
        history.extractSheathPolylineWithHead(this.targetSheathLength, headX, headY, headZ, headTime,
                headDirX, headDirY, headDirZ, this.sheathPolyline);
    }

    public int getMaxPulses() {
        return maxPulses;
    }

    public int getPolylineCapacity() {
        return sheathPolyline.getCapacity();
    }
}
