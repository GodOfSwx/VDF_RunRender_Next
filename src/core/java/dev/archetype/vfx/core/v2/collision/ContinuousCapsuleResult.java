package dev.archetype.vfx.core.v2.collision;

/**
 * Preallocated, reusable query result container for continuous capsule collision queries.
 * Guaranteed zero-allocation during simulation steps.
 */
public final class ContinuousCapsuleResult {
    public QueryStatus status = QueryStatus.SEPARATED;
    public double toi = 1.0;
    public double tIntervalMin = 0.0;
    public double tIntervalMax = 1.0;

    public double witnessCapsuleX = 0.0;
    public double witnessCapsuleY = 0.0;
    public double witnessCapsuleZ = 0.0;

    public double witnessTriangleX = 0.0;
    public double witnessTriangleY = 0.0;
    public double witnessTriangleZ = 0.0;

    public double capsuleU = 0.0;
    public double triW0 = 1.0;
    public double triW1 = 0.0;
    public double triW2 = 0.0;

    public double normalX = 0.0;
    public double normalY = 1.0;
    public double normalZ = 0.0;

    public double distance = Double.POSITIVE_INFINITY;
    public int iterations = 0;
    /** Whole input interval certified separated with an additional roundoff margin. */
    public boolean reusableSeparation;

    public void reset() {
        status = QueryStatus.SEPARATED;
        toi = 1.0;
        tIntervalMin = 0.0;
        tIntervalMax = 1.0;
        witnessCapsuleX = 0.0;
        witnessCapsuleY = 0.0;
        witnessCapsuleZ = 0.0;
        witnessTriangleX = 0.0;
        witnessTriangleY = 0.0;
        witnessTriangleZ = 0.0;
        capsuleU = 0.0;
        triW0 = 1.0;
        triW1 = 0.0;
        triW2 = 0.0;
        normalX = 0.0;
        normalY = 1.0;
        normalZ = 0.0;
        distance = Double.POSITIVE_INFINITY;
        iterations = 0;
        reusableSeparation = false;
    }

    public void copyFrom(ContinuousCapsuleResult other) {
        this.status = other.status;
        this.toi = other.toi;
        this.tIntervalMin = other.tIntervalMin;
        this.tIntervalMax = other.tIntervalMax;
        this.witnessCapsuleX = other.witnessCapsuleX;
        this.witnessCapsuleY = other.witnessCapsuleY;
        this.witnessCapsuleZ = other.witnessCapsuleZ;
        this.witnessTriangleX = other.witnessTriangleX;
        this.witnessTriangleY = other.witnessTriangleY;
        this.witnessTriangleZ = other.witnessTriangleZ;
        this.capsuleU = other.capsuleU;
        this.triW0 = other.triW0;
        this.triW1 = other.triW1;
        this.triW2 = other.triW2;
        this.normalX = other.normalX;
        this.normalY = other.normalY;
        this.normalZ = other.normalZ;
        this.distance = other.distance;
        this.iterations = other.iterations;
        this.reusableSeparation = other.reusableSeparation;
    }
}
