package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.GroundCompressionSpec;
import dev.archetype.vfx.core.wake.GroundCompressionMath;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.state.BlockState;

/** Cached, bounded terrain samples and deterministic timing for the air-tunnel ground response. */
public final class GroundCompressionPlayback {
    private static final Heightmap.Types TERRAIN_HEIGHTMAP = Heightmap.Types.MOTION_BLOCKING;
    public static final int MAX_STATIONS = 64;
    public static final int CROSS_SAMPLES = 5;
    private static final int MAX_SAMPLES = MAX_STATIONS * CROSS_SAMPLES;
    private static final double MAX_TRACK_RANGE = 64.0;
    private static final double[] CROSS_FRACTIONS = {-1.0, -0.82, 0.0, 0.82, 1.0};

    private final double[] x = new double[MAX_SAMPLES];
    private final double[] y = new double[MAX_SAMPLES];
    private final double[] z = new double[MAX_SAMPLES];
    private final float[] red = new float[MAX_SAMPLES];
    private final float[] green = new float[MAX_SAMPLES];
    private final float[] blue = new float[MAX_SAMPLES];
    private final boolean[] valid = new boolean[MAX_SAMPLES];
    private final boolean[] validStation = new boolean[MAX_STATIONS];
    private final boolean[] renderableStation = new boolean[MAX_STATIONS];
    private final boolean[] validSegment = new boolean[MAX_STATIONS - 1];
    private final double[] birthTime = new double[MAX_STATIONS];
    private final AirTunnelPlayback air;
    private final long seed;
    private final GroundCompressionSpec spec;
    private final double timeScale;
    private int stationCount;
    private int validSegments;
    private long samplerCallCount;
    private double width;
    private double radius;
    private double endTime;

    /** Uses the live client world when available; no world means no floating ground effect. */
    public GroundCompressionPlayback(AirTunnelPlayback air, long seed) {
        this(air, seed, minecraftSampler());
    }

    /** Convenience constructor for effect owners that do not retain the spawn seed. */
    public GroundCompressionPlayback(VdfInstance effect) {
        this(effect == null ? null : effect.airTunnelPlayback,
                effect == null ? 0L : seedFrom(effect.airTunnelPlayback), minecraftSampler());
    }

    /** Injectable surface boundary keeps terrain sampling deterministic in tests. */
    public GroundCompressionPlayback(AirTunnelPlayback air, long seed, SurfaceSampler sampler) {
        this.air = air;
        this.seed = seed;
        this.spec = (air != null && air.profile() != null && air.profile().spec() != null && air.profile().spec().ground() != null)
                ? air.profile().spec().ground()
                : GroundCompressionSpec.DEFAULT;
        this.timeScale = (this.spec.recoverySeconds() == GroundCompressionMath.TAIL_SECONDS)
                ? 1.0
                : (GroundCompressionMath.TAIL_SECONDS / this.spec.recoverySeconds());
        if (air == null || sampler == null || !this.spec.enabled() || this.spec.opacityScale() <= 0.0) {
            endTime = air != null ? air.flightEndTime() : 0.0;
            return;
        }
        double range = air.range();
        double horizontalLength = Math.hypot(air.axisX(), air.axisZ());
        if (!Double.isFinite(range) || range <= 0.0 || range > MAX_TRACK_RANGE
                || !Double.isFinite(horizontalLength) || horizontalLength < 0.05) return;
        radius = Math.clamp(air.radius(), 0.05, 4.0);
        width = Math.clamp(radius * 2.2, 0.25, 8.8) * spec.widthScale();
        stationCount = Math.clamp((int) Math.ceil(range / 0.25) + 1, 2, MAX_STATIONS);
        endTime = air.flightEndTime();
        double sideX = -air.axisZ() / horizontalLength;
        double sideZ = air.axisX() / horizontalLength;
        double maxClearance = maxGroundClearance(radius);
        double maxStep = maxTerrainStep(radius);
        double[] sample = new double[4];
        for (int station = 0; station < stationCount; station++) {
            double fraction = (double) station / (stationCount - 1);
            double distance = range * fraction;
            double flightX = air.originX() + air.axisX() * distance;
            double flightY = air.originY() + air.axisY() * distance;
            double flightZ = air.originZ() + air.axisZ() * distance;
            birthTime[station] = air.launchTime() + air.flightDuration() * fraction;
            int validSamples = 0;
            boolean centerValid = false;
            for (int column = 0; column < CROSS_SAMPLES; column++) {
                int index = index(station, column);
                double offset = CROSS_FRACTIONS[column] * width;
                double sampleX = flightX + sideX * offset;
                double sampleZ = flightZ + sideZ * offset;
                x[index] = sampleX;
                z[index] = sampleZ;
                samplerCallCount++;
                if (!sampler.sample(sampleX, sampleZ, sample)) continue;
                double surfaceY = sample[0];
                double clearance = flightY - surfaceY;
                if (!Double.isFinite(surfaceY) || !Double.isFinite(sample[1]) || !Double.isFinite(sample[2])
                        || !Double.isFinite(sample[3]) || clearance < -0.25 || clearance > maxClearance) continue;
                y[index] = surfaceY;
                red[index] = (float) Math.clamp(sample[1], 0.0, 1.0);
                green[index] = (float) Math.clamp(sample[2], 0.0, 1.0);
                blue[index] = (float) Math.clamp(sample[3], 0.0, 1.0);
                valid[index] = true;
                validSamples++;
                if (column == 2) centerValid = true;
            }
            validStation[station] = centerValid && validSamples >= 3;
            if (validStation[station]) {
                for (int column = 0; column < CROSS_SAMPLES - 1; column++) {
                    if (!valid[index(station, column)] || !valid[index(station, column + 1)]
                            || Math.abs(y[index(station, column)] - y[index(station, column + 1)]) > maxStep) {
                        validStation[station] = false;
                        break;
                    }
                }
            }
            if (!validStation[station]) {
                for (int column = 0; column < CROSS_SAMPLES; column++) valid[index(station, column)] = false;
            }
        }
        for (int station = 0; station + 1 < stationCount; station++) {
            if (!validStation[station] || !validStation[station + 1]) continue;
            boolean smoothJoin = true;
            for (int column = 0; column < CROSS_SAMPLES; column++) {
                if (Math.abs(y[index(station, column)] - y[index(station + 1, column)]) > maxStep) {
                    smoothJoin = false;
                    break;
                }
            }
            if (!smoothJoin) continue;
            validSegment[station] = true;
            renderableStation[station] = true;
            renderableStation[station + 1] = true;
            validSegments++;
            endTime = Math.max(endTime, birthTime[station + 1] + spec.recoverySeconds());
        }
    }

    public boolean enabled() { return validSegments > 0; }
    /** Absolute Core effect age when the final valid terrain station has fully recovered. */
    public double endTime() { return endTime; }
    public boolean keepsAlive(double effectTime) { return enabled() && effectTime < endTime; }
    public int stationCount() { return stationCount; }
    public int validSegments() { return validSegments; }
    /** Number of terrain sampler calls made during setup; rendering never changes it. */
    public long samplerCallCount() { return samplerCallCount; }
    public double width() { return width; }
    public double radius() { return radius; }
    public long seed() { return seed; }
    public AirTunnelPlayback air() { return air; }
    public GroundCompressionSpec spec() { return spec; }
    public double timeScale() { return timeScale; }

    public double normalizedAge(double effectTime, int station) {
        if (station < 0 || station >= stationCount) return 0.0;
        double age = effectTime - birthTime[station];
        if (!Double.isFinite(age) || age < 0.0) return 0.0;
        return (timeScale == 1.0) ? age : age * timeScale;
    }

    public double normalizedAge(double effectTime, double stationBirth) {
        double age = effectTime - stationBirth;
        if (!Double.isFinite(age) || age < 0.0) return 0.0;
        return (timeScale == 1.0) ? age : age * timeScale;
    }
    public boolean validStation(int station) { return renderableStation[station]; }
    public boolean validSegment(int station) { return validSegment[station]; }
    public boolean validSample(int station, int column) { return valid[index(station, column)]; }
    public double sampleX(int station, int column) { return x[index(station, column)]; }
    public double sampleY(int station, int column) { return y[index(station, column)]; }
    public double sampleZ(int station, int column) { return z[index(station, column)]; }
    public float sampleRed(int station, int column) { return red[index(station, column)]; }
    public float sampleGreen(int station, int column) { return green[index(station, column)]; }
    public float sampleBlue(int station, int column) { return blue[index(station, column)]; }
    public double stationBirthTime(int station) { return birthTime[station]; }
    public static double crossFraction(int column) { return CROSS_FRACTIONS[column]; }
    public static double maxGroundClearance(double radius) { return Math.clamp(radius * 8.0, 1.0, 16.0); }
    public static double maxTerrainStep(double radius) { return Math.clamp(radius * 1.5, 0.75, 3.0); }

    private static int index(int station, int column) {
        if (station < 0 || station >= MAX_STATIONS || column < 0 || column >= CROSS_SAMPLES) {
            throw new IndexOutOfBoundsException("ground sample " + station + "," + column);
        }
        return station * CROSS_SAMPLES + column;
    }

    private static long seedFrom(AirTunnelPlayback air) {
        if (air == null) return 0L;
        long value = Double.doubleToLongBits(air.originX());
        value = Long.rotateLeft(value ^ Double.doubleToLongBits(air.originY()), 17);
        value = Long.rotateLeft(value ^ Double.doubleToLongBits(air.originZ()), 31);
        return value ^ Double.doubleToLongBits(air.range()) ^ Double.doubleToLongBits(air.speed());
    }

    private static SurfaceSampler minecraftSampler() {
        Minecraft minecraft;
        try {
            minecraft = Minecraft.getInstance();
        } catch (RuntimeException notInitialized) {
            return null;
        }
        if (minecraft == null || minecraft.level == null) return null;
        ClientLevel level = minecraft.level;
        BlockPos.MutableBlockPos block = new BlockPos.MutableBlockPos();
        return new SurfaceSampler() {
            @Override public boolean sample(double x, double z, double[] out) {
                int blockX = (int) Math.floor(x);
                int blockZ = (int) Math.floor(z);
                block.set(blockX, level.getMinBuildHeight(), blockZ);
                // LevelReader.hasChunkAt(BlockPos) is deprecated; the chunk-source form is what the
                // projectile and laser adapters already use, and it is not deprecated.
                if (!level.getChunkSource().hasChunk(blockX >> 4, blockZ >> 4)) return false;
                int surface = level.getHeight(terrainHeightmapType(), blockX, blockZ);
                if (surface <= level.getMinBuildHeight()) return false;
                block.set(blockX, surface - 1, blockZ);
                BlockState state = level.getBlockState(block);
                if (!state.isSolidRender(level, block)) return false;
                int color = minecraft.getBlockColors().getColor(state, level, block, 0);
                if (color < 0) color = state.getMapColor(level, block).col;
                out[0] = surface;
                out[1] = ((color >>> 16) & 0xff) / 255.0;
                out[2] = ((color >>> 8) & 0xff) / 255.0;
                out[3] = (color & 0xff) / 255.0;
                return true;
            }
        };
    }

    /** Uses the heightmap included in client chunk data; the no-leaves map is not sent to clients. */
    static Heightmap.Types terrainHeightmapType() {
        return TERRAIN_HEIGHTMAP;
    }

    @FunctionalInterface
    public interface SurfaceSampler {
        /** Writes surface Y and normalized red, green and blue to out[0..3]. */
        boolean sample(double x, double z, double[] out);
    }
}
