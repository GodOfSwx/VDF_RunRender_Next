package dev.vdfrunrender.runtime;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.Definition;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import dev.archetype.vfx.core.wake.QuadricProfileMath;
import dev.archetype.vfx.core.wake.WakeSpawnCoordinator;
import dev.vdfrunrender.render.QuadricDomeRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Arrays;
import java.util.List;

/**
 * Runtime playback coordinator for procedural supersonic shockwave domes (Gate C2/C3).
 *
 * Responsibilities:
 * 1. Feeds physical movement segments from projectile motion steps to Core's WakeSpawnCoordinator.
 * 2. Retains immutable presentation history across natural death and FIFO eviction, ensuring
 *    subtick frames earlier in the current interpolation window can render domes that expired
 *    or were replaced later in the tick.
 * 3. Preserves exact source double birth and death timestamps, guaranteeing precise [tBirth, tDeath) boundaries.
 * 4. Performs back-to-front depth sorting along the camera look direction vector (dot(P - C, forward)),
 *    with zero heap allocations during the render loop (Iron Rule 3).
 * 5. Provides bitwise-exact checkpointing and deterministic rewind state restoration.
 * 6. Supports immediate forced purging on stop() / cancel / unload with zero allocations.
 * 7. Manages post-impact lingering tail lifecycle and conservative bounding accumulation.
 */
public final class WakeSequencePlayback implements WakeSpawnCoordinator.SpawnListener {

    public static final String PROFILE = "runrender:wake_sequence";

    /**
     * Checks if the definition opts into the procedural wake sequence presentation.
     */
    public static boolean enabled(Definition definition) {
        if (definition == null) {
            return false;
        }
        String p = definition.metadata().proceduralProfile();
        if (PROFILE.equals(p) || "runrender:supersonic_wake".equals(p)) {
            return true;
        }
        return definition.defaultParameters().containsKey("wake_spacing");
    }

    /**
     * Validates wake sequence parameters at asset load time.
     */
    public static void validate(Definition definition) {
        if (!enabled(definition)) {
            return;
        }
        var p = definition.defaultParameters();
        double spacing = p.getOrDefault("wake_spacing", p.getOrDefault("spacing", 1.0));
        double maxSlotsVal = p.getOrDefault("wake_max_slots", p.getOrDefault("max_slots", 16.0));
        double maxLifetime = p.getOrDefault("wake_max_lifetime", p.getOrDefault("max_lifetime", 0.5));
        double maxSpawnsVal = p.getOrDefault("wake_max_spawns_per_tick", p.getOrDefault("max_spawns_per_tick", 8.0));
        double teleportThreshold = p.getOrDefault("wake_teleport_threshold", 10.0);
        double rc = p.getOrDefault("wake_rc", p.getOrDefault("rc", 1.2));
        double eps = p.getOrDefault("wake_epsilon", p.getOrDefault("epsilon", 1.0));
        double len = p.getOrDefault("wake_length", p.getOrDefault("length", 2.0));
        double rimW = p.getOrDefault("wake_rim_width", p.getOrDefault("rim_width", 0.4));
        double ringsVal = p.getOrDefault("wake_rings", p.getOrDefault("rings", 8.0));
        double sectorsVal = p.getOrDefault("wake_sectors", p.getOrDefault("sectors", 16.0));

        if (!Double.isFinite(spacing) || spacing <= 0.0 || spacing > 10_000.0) {
            throw new IllegalArgumentException("Wake sequence requires wake_spacing > 0 and finite, got: " + spacing);
        }
        if (!Double.isFinite(maxSlotsVal) || maxSlotsVal != Math.floor(maxSlotsVal) || maxSlotsVal < 1 || maxSlotsVal > 128) {
            throw new IllegalArgumentException("Wake sequence requires integer wake_max_slots in [1, 128], got: " + maxSlotsVal);
        }
        if (!Double.isFinite(maxLifetime) || maxLifetime <= 0.0 || maxLifetime > 10_000.0) {
            throw new IllegalArgumentException("Wake sequence requires wake_max_lifetime > 0 and finite, got: " + maxLifetime);
        }
        if (!Double.isFinite(maxSpawnsVal) || maxSpawnsVal != Math.floor(maxSpawnsVal) || maxSpawnsVal < 1 || maxSpawnsVal > 128) {
            throw new IllegalArgumentException("Wake sequence requires integer wake_max_spawns_per_tick in [1, 128], got: " + maxSpawnsVal);
        }
        if (!Double.isFinite(teleportThreshold) || teleportThreshold <= 0.0) {
            throw new IllegalArgumentException("Wake sequence requires wake_teleport_threshold > 0, got: " + teleportThreshold);
        }
        if (!Double.isFinite(rc) || rc <= 0.0 || rc > 10_000.0 || !Float.isFinite((float) rc)) {
            throw new IllegalArgumentException("Wake sequence requires rc > 0 and <= 10000, got: " + rc);
        }
        if (!Double.isFinite(eps) || eps < 0.0 || !Float.isFinite((float) eps)) {
            throw new IllegalArgumentException("Wake sequence requires epsilon >= 0 and finite, got: " + eps);
        }
        if (!Double.isFinite(len) || len <= 0.0 || len > 10_000.0 || !Float.isFinite((float) len)) {
            throw new IllegalArgumentException("Wake sequence requires length > 0 and <= 10000, got: " + len);
        }
        if (!Double.isFinite(rimW) || rimW < 0.0 || rimW > len) {
            throw new IllegalArgumentException("Wake sequence requires 0 <= rim_width <= length, got: " + rimW);
        }
        if (!Double.isFinite(ringsVal) || ringsVal != Math.floor(ringsVal)) {
            throw new IllegalArgumentException("Wake sequence requires integer rings, got: " + ringsVal);
        }
        int rings = (int) ringsVal;
        if (rings < 2 || rings > ShockwaveDome.MAX_SUPPORTED_RINGS) {
            throw new IllegalArgumentException("Wake sequence rings must be in [2, " + ShockwaveDome.MAX_SUPPORTED_RINGS + "], got: " + rings);
        }
        if (!Double.isFinite(sectorsVal) || sectorsVal != Math.floor(sectorsVal)) {
            throw new IllegalArgumentException("Wake sequence requires integer sectors, got: " + sectorsVal);
        }
        int sectors = (int) sectorsVal;
        if (sectors < 3 || sectors > ShockwaveDome.MAX_SUPPORTED_SECTORS) {
            throw new IllegalArgumentException("Wake sequence sectors must be in [3, " + ShockwaveDome.MAX_SUPPORTED_SECTORS + "], got: " + sectors);
        }
        if (eps < 1.0) {
            double maxL = rc / (1.0 - eps * eps);
            if (len > maxL + 1e-9) {
                throw new IllegalArgumentException("Wake sequence ellipsoid (epsilon=" + eps + ") flaring length exceeds physical max " + maxL + ": " + len);
            }
        }

        // Validate maximum derived float radius is finite and within supported range
        double maxRadius = QuadricProfileMath.radiusAt(len, rc, eps);
        if (!Double.isFinite(maxRadius) || !Float.isFinite((float) maxRadius) || maxRadius > 10_000.0) {
            throw new IllegalArgumentException("Wake sequence maximum derived radius exceeds supported range: " + maxRadius);
        }

        float bodyA = (float) (double) p.getOrDefault("wake_body_alpha", p.getOrDefault("body_alpha", 0.12));
        float rimA = (float) (double) p.getOrDefault("wake_rim_alpha", p.getOrDefault("rim_alpha", 0.95));
        float cr = (float) (double) p.getOrDefault("wake_color_r", 1.0);
        float cg = (float) (double) p.getOrDefault("wake_color_g", 1.0);
        float cb = (float) (double) p.getOrDefault("wake_color_b", 1.0);
        if (!Float.isFinite(bodyA) || !Float.isFinite(rimA) || !Float.isFinite(cr) || !Float.isFinite(cg) || !Float.isFinite(cb)) {
            throw new IllegalArgumentException("Wake sequence color/alpha parameters must be finite floats");
        }
        float baseAlpha = (float) (double) p.getOrDefault("wake_base_alpha", 1.0);
        if (!Float.isFinite(baseAlpha)) {
            throw new IllegalArgumentException("Wake sequence wake_base_alpha must be finite float, got: " + baseAlpha);
        }
        double scaleRadius = p.getOrDefault("wake_scale_radius", 1.0);
        double scaleLength = p.getOrDefault("wake_scale_length", 1.0);
        if (!Double.isFinite(scaleRadius) || !Float.isFinite((float) scaleRadius) || scaleRadius <= 0.0) {
            throw new IllegalArgumentException("Wake sequence wake_scale_radius must be positive finite float, got: " + scaleRadius);
        }
        if (!Double.isFinite(scaleLength) || !Float.isFinite((float) scaleLength) || scaleLength <= 0.0) {
            throw new IllegalArgumentException("Wake sequence wake_scale_length must be positive finite float, got: " + scaleLength);
        }

        for (String param : List.of("wake_base_alpha", "base_alpha", "wake_body_alpha", "body_alpha", "wake_rim_alpha", "rim_alpha", "wake_color_r", "wake_color_g", "wake_color_b", "wake_scale_radius", "wake_scale_length")) {
            if (p.containsKey(param)) {
                double val = p.get(param);
                if (!Double.isFinite(val) || !Float.isFinite((float) val)) {
                    throw new IllegalArgumentException("Wake sequence parameter " + param + " must be finite as double and float, got: " + val);
                }
            }
        }
    }

    /**
     * Computes the adaptive subdivision resolution for curved/zigzag trajectories.
     * Prevents angular Nyquist cancellation on turns and preserves exact distance travel.
     */
    public static int computeSubSteps(Model.Component comp, Model.Path path, double step, double spacing, boolean hasAttachment) {
        return computeSubSteps(comp, path, step, spacing, 0.0, hasAttachment);
    }

    public static int computeSubSteps(Model.Component comp, Model.Path path, double step, double spacing, double chord, boolean hasAttachment) {
        if (step <= 1e-12) return 1;
        boolean curved = (path != null && !"LINEAR".equals(path.kind())) || hasAttachment;
        if (!curved) return 1;

        double lifetime = comp != null && comp.emission() != null && comp.emission().elementLifetimeSeconds() > 1e-6
                ? comp.emission().elementLifetimeSeconds()
                : Math.max(step, 0.05);
        double spanFrac = Math.clamp(step / lifetime, 0.0, 1.0);

        int subSteps = 16;
        if (path != null) {
            String kind = path.kind();
            if ("HELIX".equals(kind) || "SPIRAL".equals(kind) || "ORBIT".equals(kind)) {
                double turnsInSpan = Math.abs(path.turns()) * spanFrac;
                subSteps = Math.max(subSteps, (int) Math.ceil(turnsInSpan * 32.0));
            } else if ("CUBIC_BEZIER".equals(kind)) {
                int segCount = Math.max(1, path.segments().size());
                double segsInSpan = segCount * spanFrac;
                subSteps = Math.max(subSteps, (int) Math.ceil(segsInSpan * 32.0));
            }
        }
        if (spacing > 1e-6 && chord > 0.0) {
            int chordSteps = (int) Math.ceil(chord / (spacing * 0.25));
            subSteps = Math.max(subSteps, chordSteps);
        }
        if (hasAttachment) {
            subSteps = Math.max(subSteps, (int) Math.ceil(step * 60.0));
        }
        return Math.clamp(subSteps, 1, 1024);
    }

    private final WakeSpawnCoordinator coordinator;
    private final int maxSlots;
    private final int historyCapacity;

    // Simulation tick timeline tracking
    private double currentTickStartTime = 0.0;
    private double currentTickDt = 0.0;

    // Presentation history circular buffer
    private final double[] histPosX;
    private final double[] histPosY;
    private final double[] histPosZ;
    private final float[] histDirX;
    private final float[] histDirY;
    private final float[] histDirZ;
    private final double[] histBirthTime;
    private final double[] histDeathTime;
    private final double[] histEvictionTime;
    private final long[] histBirthSeq;
    private final boolean[] histActive;
    private int histWriteIndex = 0;

    // Logical active dome tracker for strict FIFO capacity management
    private final int[] activeHist;
    private int activeHistCount = 0;

    // Slot-to-history index mapping for slot queries
    private final int[] slotHistIndex;

    // Pre-allocated subtick presentation buffers (zero heap allocation during render)
    private final int[] visibleSlots;
    private int visibleCount = 0;
    private double currentSubtickTime = 0.0;

    // Pre-allocated back-to-front depth sorting buffers
    private final int[] sortedSlots;
    private final double[] sortedDepth;

    public WakeSequencePlayback(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold) {
        this(spacing, maxSlots, maxLifetime, maxSpawnsPerTick, teleportThreshold, WakeSpawnCoordinator.MIN_SPACING_RADIUS_FACTOR, 0.0);
    }

    public WakeSequencePlayback(double spacing, int maxSlots, double maxLifetime, int maxSpawnsPerTick, double teleportThreshold,
                                double minSpacingRadiusFactor, double explicitAbsoluteSpacing) {
        if (maxSlots <= 0) {
            throw new IllegalArgumentException("maxSlots must be positive");
        }
        if (maxSpawnsPerTick <= 0) {
            throw new IllegalArgumentException("maxSpawnsPerTick must be positive");
        }
        this.coordinator = new WakeSpawnCoordinator(spacing, maxSlots, maxLifetime, maxSpawnsPerTick, teleportThreshold, minSpacingRadiusFactor, explicitAbsoluteSpacing);
        this.maxSlots = maxSlots;

        // Bounded dimension arithmetic: reserve capacity for prior live records (maxSlots) plus per-tick birth budget
        // Multiplied by 4 for multi-tick presentation window headroom, bounded to safe limit
        long required = (long) maxSlots * 4L + (long) maxSpawnsPerTick * 4L;
        if (required > 200_000L) {
            throw new IllegalArgumentException("History capacity configuration exceeds limits: " + required);
        }
        this.historyCapacity = (int) Math.max(required, 64L);

        this.histPosX = new double[historyCapacity];
        this.histPosY = new double[historyCapacity];
        this.histPosZ = new double[historyCapacity];
        this.histDirX = new float[historyCapacity];
        this.histDirY = new float[historyCapacity];
        this.histDirZ = new float[historyCapacity];
        this.histBirthTime = new double[historyCapacity];
        this.histDeathTime = new double[historyCapacity];
        this.histEvictionTime = new double[historyCapacity];
        this.histBirthSeq = new long[historyCapacity];
        this.histActive = new boolean[historyCapacity];

        this.activeHist = new int[maxSlots];
        this.activeHistCount = 0;

        this.slotHistIndex = new int[maxSlots];
        Arrays.fill(this.slotHistIndex, -1);

        this.visibleSlots = new int[historyCapacity];
        this.sortedSlots = new int[historyCapacity];
        this.sortedDepth = new double[historyCapacity];

        this.coordinator.setSpawnListener(this);
    }

    /**
     * Begins a simulation tick with the specified start time and delta.
     */
    public void beginTick(double tickStartTime, double dt) {
        this.currentTickStartTime = tickStartTime;
        this.currentTickDt = dt;
        coordinator.beginTick(tickStartTime, dt);
    }

    public double getCurrentTickStartTime() {
        return currentTickStartTime;
    }

    public double getCurrentTickDt() {
        return currentTickDt;
    }

    /**
     * Adds a physical motion segment of the projectile within the current tick window.
     */
    public void addSegment(double x0, double y0, double z0,
                           double x1, double y1, double z1,
                           double tStart, double tEnd) {
        coordinator.addSegment(x0, y0, z0, x1, y1, z1, tStart, tEnd);
    }

    /**
     * Adds a physical motion segment with full aerodynamic dynamics, adaptive pulse spacing,
     * and frozen birth state capturing.
     */
    public void addSegmentWithDynamics(double x0, double y0, double z0,
                                       double x1, double y1, double z1,
                                       double tStart, double tEnd,
                                       double baseRadius, double soundSpeed,
                                       double noseBluntness, double coneHalfAngleRad, double angleOfAttackRad) {
        coordinator.addSegmentWithDynamics(x0, y0, z0, x1, y1, z1, tStart, tEnd,
                baseRadius, soundSpeed, noseBluntness, coneHalfAngleRad, angleOfAttackRad);
    }

    /**
     * Commits all candidate spawns for this tick.
     */
    public void endTick() {
        coordinator.endTick();
    }

    /**
     * Callback from WakeSpawnCoordinator when a candidate dome is committed.
     * Tracks logical active capacity chronologically at birthTime independent of physical storage slot reuse.
     */
    @Override
    public void onSpawn(int slot, long birthSequenceId, double birthTime,
                        double posX, double posY, double posZ,
                        float dirX, float dirY, float dirZ, double maxLifetime) {
        // 1. Write the new dome into the circular presentation history buffer
        int hIdx = histWriteIndex;
        histWriteIndex = (histWriteIndex + 1) % historyCapacity;

        histPosX[hIdx] = posX;
        histPosY[hIdx] = posY;
        histPosZ[hIdx] = posZ;
        histDirX[hIdx] = dirX;
        histDirY[hIdx] = dirY;
        histDirZ[hIdx] = dirZ;
        histBirthTime[hIdx] = birthTime;
        histDeathTime[hIdx] = birthTime + maxLifetime;
        histEvictionTime[hIdx] = Double.POSITIVE_INFINITY;
        histBirthSeq[hIdx] = birthSequenceId;
        histActive[hIdx] = true;

        if (slot >= 0 && slot < maxSlots) {
            slotHistIndex[slot] = hIdx;
        }

        // 2. Prune domes from activeHist that have naturally expired or were already evicted by birthTime,
        // or that occupied the overwritten hIdx in the circular buffer
        int liveCount = 0;
        for (int i = 0; i < activeHistCount; i++) {
            int histIdx = activeHist[i];
            if (histIdx != hIdx && histActive[histIdx]
                    && birthTime < histDeathTime[histIdx]
                    && birthTime < histEvictionTime[histIdx]) {
                activeHist[liveCount++] = histIdx;
            }
        }
        activeHistCount = liveCount;

        // 3. If logical capacity is full, evict the oldest alive dome at this exact birth timestamp
        if (activeHistCount >= maxSlots) {
            int oldestIdx = 0;
            long minSeq = histBirthSeq[activeHist[0]];
            for (int i = 1; i < activeHistCount; i++) {
                long seq = histBirthSeq[activeHist[i]];
                if (seq < minSeq) {
                    minSeq = seq;
                    oldestIdx = i;
                }
            }
            int evictedHistIdx = activeHist[oldestIdx];
            histEvictionTime[evictedHistIdx] = birthTime;

            // Remove evicted dome from activeHist
            for (int i = oldestIdx; i < activeHistCount - 1; i++) {
                activeHist[i] = activeHist[i + 1];
            }
            activeHistCount--;
        }

        // 4. Register newly spawned dome in activeHist
        activeHist[activeHistCount++] = hIdx;
    }

    /**
     * Evaluates which domes are active at a continuous subtick timestamp.
     * A dome is visible if and only if tBirth <= tRender < tDeath AND tRender < tEviction.
     */
    public void prepareSubtick(double tRender) {
        this.currentSubtickTime = tRender;
        visibleCount = 0;

        for (int i = 0; i < historyCapacity; i++) {
            if (histActive[i]) {
                double bTime = histBirthTime[i];
                double dTime = histDeathTime[i];
                double eTime = histEvictionTime[i];

                if (tRender >= bTime && tRender < dTime && tRender < eTime) {
                    visibleSlots[visibleCount] = i;
                    sortedSlots[visibleCount] = i;
                    visibleCount++;
                }
            }
        }
    }

    /**
     * Sorts visible domes back-to-front along camera forward look direction (depth = (P - C) . forward).
     * Domes with larger depth (farthest from camera) are ordered first.
     * Zero heap allocation.
     */
    public void sortBackToFront(double cx, double cy, double cz, double fx, double fy, double fz) {
        if (visibleCount <= 1) {
            return;
        }

        double fLenSq = fx * fx + fy * fy + fz * fz;
        if (fLenSq > 1e-12) {
            double invFLen = 1.0 / Math.sqrt(fLenSq);
            fx *= invFLen;
            fy *= invFLen;
            fz *= invFLen;
        } else {
            fx = 0.0; fy = 0.0; fz = 1.0;
        }

        for (int i = 0; i < visibleCount; i++) {
            int hIdx = visibleSlots[i];
            double dx = histPosX[hIdx] - cx;
            double dy = histPosY[hIdx] - cy;
            double dz = histPosZ[hIdx] - cz;
            sortedDepth[i] = dx * fx + dy * fy + dz * fz;
            sortedSlots[i] = hIdx;
        }

        // In-place insertion sort descending by view depth (farthest first)
        for (int i = 1; i < visibleCount; i++) {
            int keySlot = sortedSlots[i];
            double keyDepth = sortedDepth[i];
            int j = i - 1;
            while (j >= 0 && sortedDepth[j] < keyDepth) {
                sortedSlots[j + 1] = sortedSlots[j];
                sortedDepth[j + 1] = sortedDepth[j];
                j--;
            }
            sortedSlots[j + 1] = keySlot;
            sortedDepth[j + 1] = keyDepth;
        }
    }

    /**
     * Sorts visible domes back-to-front using camera position and look direction.
     * Zero heap allocation.
     */
    public void sortBackToFront(Vec3 camera, Vec3 forward) {
        sortBackToFront(camera.x, camera.y, camera.z, forward.x, forward.y, forward.z);
    }

    /**
     * Overload sorting along default camera look direction (+Z) if none specified.
     * Zero heap allocation.
     */
    public void sortBackToFront(Vec3 camera) {
        sortBackToFront(camera.x, camera.y, camera.z, 0.0, 0.0, 1.0);
    }

    /**
     * Submits all currently prepared and sorted domes to the QuadricDomeRenderer.
     */
    public void render(VertexConsumer consumer, QuadricDomeRenderer renderer,
                       QuadricDomeMeshBuffer mesh, Vec3 camera, Matrix4f view,
                       double scaleRadius, double scaleLength, float baseAlpha, boolean wire) {
        for (int i = 0; i < visibleCount; i++) {
            int hIdx = sortedSlots[i];
            double posX = histPosX[hIdx];
            double posY = histPosY[hIdx];
            double posZ = histPosZ[hIdx];
            float dirX = histDirX[hIdx];
            float dirY = histDirY[hIdx];
            float dirZ = histDirZ[hIdx];

            double lifetime = histDeathTime[hIdx] - histBirthTime[hIdx];
            double age = Math.max(0.0, currentSubtickTime - histBirthTime[hIdx]);
            float lifeProgress = lifetime > 0.0 ? (float) Math.clamp(age / lifetime, 0.0, 1.0) : 1.0f;

            // Natural fade-out over lifetime
            float domeAlpha = baseAlpha * (1.0f - lifeProgress);
            if (domeAlpha <= 0.0f) {
                continue;
            }

            // Domes expand slightly as they age (e.g. 1.0 to 1.3x radius)
            double dynamicRadius = scaleRadius * (1.0 + 0.3 * lifeProgress);

            renderer.renderDome(consumer, mesh, posX, posY, posZ, dirX, dirY, dirZ,
                    dynamicRadius, scaleLength, camera, view, domeAlpha, wire);
        }
    }

    /**
     * Returns true if there are any active domes in the coordinator or lingering in presentation.
     */
    public boolean hasActiveTail() {
        return keepsAlive() || visibleCount > 0;
    }

    /**
     * Returns true if wake sequence playback should keep the parent VdfInstance alive.
     * Preserves the final subtick interpolation interval when coordinator active count drops to 0.
     */
    public boolean keepsAlive() {
        if (coordinator.getActiveDomeCount() > 0) {
            return true;
        }
        for (int i = 0; i < historyCapacity; i++) {
            if (histActive[i] && histDeathTime[i] > currentTickStartTime && currentTickStartTime < histEvictionTime[i]) {
                return true;
            }
        }
        return false;
    }

    @FunctionalInterface
    public interface BoundsConsumer {
        void includeSphere(double x, double y, double z, double radius);
    }

    /**
     * Accumulates conservative bounding spheres for all currently visible domes.
     * Zero heap allocation.
     */
    public void accumulateBounds(BoundsConsumer consumer, double scaleRadius, double scaleLength, double maxMeshRadius, double meshLength) {
        if (consumer == null || visibleCount == 0 || scaleRadius <= 0.0 || scaleLength <= 0.0) {
            return;
        }
        for (int i = 0; i < visibleCount; i++) {
            int hIdx = visibleSlots[i];
            double posX = histPosX[hIdx];
            double posY = histPosY[hIdx];
            double posZ = histPosZ[hIdx];
            float dirX = histDirX[hIdx];
            float dirY = histDirY[hIdx];
            float dirZ = histDirZ[hIdx];

            double lifetime = histDeathTime[hIdx] - histBirthTime[hIdx];
            double age = Math.max(0.0, currentSubtickTime - histBirthTime[hIdx]);
            float lifeProgress = lifetime > 0.0 ? (float) Math.clamp(age / lifetime, 0.0, 1.0) : 1.0f;
            double dynamicRadius = scaleRadius * (1.0 + 0.3 * lifeProgress);
            double maxR = maxMeshRadius * dynamicRadius;
            double totalLen = meshLength * scaleLength;

            double dirLenSq = (double) dirX * dirX + (double) dirY * dirY + (double) dirZ * dirZ;
            double invDirLen = dirLenSq > 1e-12 ? 1.0 / Math.sqrt(dirLenSq) : 1.0;
            double zx = (dirLenSq > 1e-12 ? dirX : 0.0) * invDirLen;
            double zy = (dirLenSq > 1e-12 ? dirY : 0.0) * invDirLen;
            double zz = (dirLenSq > 1e-12 ? dirZ : 1.0) * invDirLen;

            double bx = posX - zx * totalLen;
            double by = posY - zy * totalLen;
            double bz = posZ - zz * totalLen;

            consumer.includeSphere(posX, posY, posZ, maxR);
            consumer.includeSphere(bx, by, bz, maxR);
        }
    }

    public int getActiveDomeCount() {
        return coordinator.getActiveDomeCount();
    }

    public int getVisibleDomeCount() {
        return visibleCount;
    }

    public double getVisibleDomePosX(int index) {
        checkVisibleIndex(index);
        return histPosX[visibleSlots[index]];
    }

    public double getVisibleDomePosY(int index) {
        checkVisibleIndex(index);
        return histPosY[visibleSlots[index]];
    }

    public double getVisibleDomePosZ(int index) {
        checkVisibleIndex(index);
        return histPosZ[visibleSlots[index]];
    }

    public float getVisibleDomeDirX(int index) {
        checkVisibleIndex(index);
        return histDirX[visibleSlots[index]];
    }

    public float getVisibleDomeDirY(int index) {
        checkVisibleIndex(index);
        return histDirY[visibleSlots[index]];
    }

    public float getVisibleDomeDirZ(int index) {
        checkVisibleIndex(index);
        return histDirZ[visibleSlots[index]];
    }

    public double getVisibleDomeAge(int index) {
        checkVisibleIndex(index);
        return Math.max(0.0, currentSubtickTime - histBirthTime[visibleSlots[index]]);
    }

    public long getVisibleDomeBirthSeq(int index) {
        checkVisibleIndex(index);
        return histBirthSeq[visibleSlots[index]];
    }

    public double getVisibleDomeBirthTime(int index) {
        checkVisibleIndex(index);
        return histBirthTime[visibleSlots[index]];
    }

    public double getVisibleDomeDeathTime(int index) {
        checkVisibleIndex(index);
        return histDeathTime[visibleSlots[index]];
    }

    public double getSortedDomePosX(int index) {
        checkVisibleIndex(index);
        return histPosX[sortedSlots[index]];
    }

    public double getSortedDomePosZ(int index) {
        checkVisibleIndex(index);
        return histPosZ[sortedSlots[index]];
    }

    public long getSlotBirthSequenceId(int slot) {
        checkSlotIndex(slot);
        int h = slotHistIndex[slot];
        return h >= 0 ? histBirthSeq[h] : 0L;
    }

    public double getSlotBirthTime(int slot) {
        checkSlotIndex(slot);
        int h = slotHistIndex[slot];
        return h >= 0 ? histBirthTime[h] : 0.0;
    }

    public boolean isSlotActive(int slot) {
        checkSlotIndex(slot);
        return coordinator.isDomeActive(slot);
    }

    public int getMaxSlots() {
        return maxSlots;
    }

    public WakeSpawnCoordinator coordinator() {
        return coordinator;
    }

    /**
     * Immediately purges all active domes and clears slot state with zero allocations.
     */
    public void clear() {
        coordinator.clear();
        Arrays.fill(activeHist, 0);
        activeHistCount = 0;
        Arrays.fill(histActive, false);
        Arrays.fill(histBirthSeq, 0L);
        Arrays.fill(histBirthTime, 0.0);
        Arrays.fill(histDeathTime, 0.0);
        Arrays.fill(histEvictionTime, 0.0);
        Arrays.fill(slotHistIndex, -1);
        histWriteIndex = 0;
        visibleCount = 0;
        currentTickStartTime = 0.0;
        currentTickDt = 0.0;
        currentSubtickTime = 0.0;
    }

    public int getHistoryCapacity() {
        return historyCapacity;
    }

    private void checkVisibleIndex(int index) {
        if (index < 0 || index >= visibleCount) {
            throw new IndexOutOfBoundsException("Visible index out of range: " + index + ", visibleCount: " + visibleCount);
        }
    }

    private void checkSlotIndex(int slot) {
        if (slot < 0 || slot >= maxSlots) {
            throw new IndexOutOfBoundsException("Slot index out of range: " + slot + ", maxSlots: " + maxSlots);
        }
    }

    /**
     * Checkpoint record capturing bitwise-exact state of the playback system for rewind.
     */
    public record Checkpoint(
            WakeSpawnCoordinator.Checkpoint coordinatorCheckpoint,
            int[] activeHist,
            int activeHistCount,
            int[] slotHistIndex,
            double[] histPosX,
            double[] histPosY,
            double[] histPosZ,
            float[] histDirX,
            float[] histDirY,
            float[] histDirZ,
            double[] histBirthTime,
            double[] histDeathTime,
            double[] histEvictionTime,
            long[] histBirthSeq,
            boolean[] histActive,
            int histWriteIndex,
            double currentTickStartTime,
            double currentTickDt
    ) {
        public Checkpoint {
            activeHist = activeHist.clone();
            slotHistIndex = slotHistIndex.clone();
            histPosX = histPosX.clone();
            histPosY = histPosY.clone();
            histPosZ = histPosZ.clone();
            histDirX = histDirX.clone();
            histDirY = histDirY.clone();
            histDirZ = histDirZ.clone();
            histBirthTime = histBirthTime.clone();
            histDeathTime = histDeathTime.clone();
            histEvictionTime = histEvictionTime.clone();
            histBirthSeq = histBirthSeq.clone();
            histActive = histActive.clone();
        }

        // Backward-compatible constructor without timeline
        public Checkpoint(
                WakeSpawnCoordinator.Checkpoint coordinatorCheckpoint,
                int[] activeHist,
                int activeHistCount,
                int[] slotHistIndex,
                double[] histPosX,
                double[] histPosY,
                double[] histPosZ,
                float[] histDirX,
                float[] histDirY,
                float[] histDirZ,
                double[] histBirthTime,
                double[] histDeathTime,
                double[] histEvictionTime,
                long[] histBirthSeq,
                boolean[] histActive,
                int histWriteIndex
        ) {
            this(coordinatorCheckpoint, activeHist, activeHistCount, slotHistIndex,
                    histPosX, histPosY, histPosZ, histDirX, histDirY, histDirZ,
                    histBirthTime, histDeathTime, histEvictionTime, histBirthSeq, histActive,
                    histWriteIndex, 0.0, 0.0);
        }

        // Backward-compatible constructor without activeHist
        public Checkpoint(
                WakeSpawnCoordinator.Checkpoint coordinatorCheckpoint,
                int[] slotHistIndex,
                double[] histPosX,
                double[] histPosY,
                double[] histPosZ,
                float[] histDirX,
                float[] histDirY,
                float[] histDirZ,
                double[] histBirthTime,
                double[] histDeathTime,
                double[] histEvictionTime,
                long[] histBirthSeq,
                boolean[] histActive,
                int histWriteIndex
        ) {
            this(coordinatorCheckpoint, new int[0], 0, slotHistIndex, histPosX, histPosY, histPosZ,
                    histDirX, histDirY, histDirZ, histBirthTime, histDeathTime, histEvictionTime,
                    histBirthSeq, histActive, histWriteIndex, 0.0, 0.0);
        }

        @Override public int[] activeHist() { return activeHist.clone(); }
        @Override public int[] slotHistIndex() { return slotHistIndex.clone(); }
        @Override public double[] histPosX() { return histPosX.clone(); }
        @Override public double[] histPosY() { return histPosY.clone(); }
        @Override public double[] histPosZ() { return histPosZ.clone(); }
        @Override public float[] histDirX() { return histDirX.clone(); }
        @Override public float[] histDirY() { return histDirY.clone(); }
        @Override public float[] histDirZ() { return histDirZ.clone(); }
        @Override public double[] histBirthTime() { return histBirthTime.clone(); }
        @Override public double[] histDeathTime() { return histDeathTime.clone(); }
        @Override public double[] histEvictionTime() { return histEvictionTime.clone(); }
        @Override public long[] histBirthSeq() { return histBirthSeq.clone(); }
        @Override public boolean[] histActive() { return histActive.clone(); }
    }

    public Checkpoint createCheckpoint() {
        return new Checkpoint(
                coordinator.createCheckpoint(),
                activeHist,
                activeHistCount,
                slotHistIndex,
                histPosX, histPosY, histPosZ,
                histDirX, histDirY, histDirZ,
                histBirthTime, histDeathTime, histEvictionTime,
                histBirthSeq, histActive,
                histWriteIndex,
                currentTickStartTime,
                currentTickDt
        );
    }

    public void restoreCheckpoint(Checkpoint cp) {
        if (cp == null) {
            throw new IllegalArgumentException("Checkpoint cannot be null");
        }
        coordinator.restoreCheckpoint(cp.coordinatorCheckpoint());
        if (cp.activeHist() != null && cp.activeHist().length > 0) {
            int toCopy = Math.min(cp.activeHistCount(), this.activeHist.length);
            System.arraycopy(cp.activeHist(), 0, this.activeHist, 0, toCopy);
            this.activeHistCount = toCopy;
        } else {
            this.activeHistCount = 0;
        }
        if (cp.slotHistIndex() != null) {
            System.arraycopy(cp.slotHistIndex(), 0, this.slotHistIndex, 0, Math.min(cp.slotHistIndex().length, maxSlots));
        }
        int copyHistLen = Math.min(cp.histPosX().length, historyCapacity);
        System.arraycopy(cp.histPosX(), 0, this.histPosX, 0, copyHistLen);
        System.arraycopy(cp.histPosY(), 0, this.histPosY, 0, copyHistLen);
        System.arraycopy(cp.histPosZ(), 0, this.histPosZ, 0, copyHistLen);
        System.arraycopy(cp.histDirX(), 0, this.histDirX, 0, copyHistLen);
        System.arraycopy(cp.histDirY(), 0, this.histDirY, 0, copyHistLen);
        System.arraycopy(cp.histDirZ(), 0, this.histDirZ, 0, copyHistLen);
        System.arraycopy(cp.histBirthTime(), 0, this.histBirthTime, 0, copyHistLen);
        System.arraycopy(cp.histDeathTime(), 0, this.histDeathTime, 0, copyHistLen);
        System.arraycopy(cp.histEvictionTime(), 0, this.histEvictionTime, 0, copyHistLen);
        System.arraycopy(cp.histBirthSeq(), 0, this.histBirthSeq, 0, copyHistLen);
        System.arraycopy(cp.histActive(), 0, this.histActive, 0, copyHistLen);
        this.histWriteIndex = cp.histWriteIndex() % historyCapacity;
        this.currentTickStartTime = cp.currentTickStartTime();
        this.currentTickDt = cp.currentTickDt();
        visibleCount = 0;
    }
}
