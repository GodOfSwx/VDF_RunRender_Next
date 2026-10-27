package dev.archetype.vfx.core.v2.collision;

/**
 * Reusable workspace memory for continuous capsule queries.
 * Prevents heap allocation during continuous collision queries and solver steps.
 */
public final class ContinuousCapsuleWorkspace {
    public static final int MAX_STACK_DEPTH = 256;

    public final double[] tMinStack = new double[MAX_STACK_DEPTH];
    public final double[] tMaxStack = new double[MAX_STACK_DEPTH];
    public int stackPtr = 0;

    public final double[] scratch = new double[32];
    public final ContinuousCapsuleResult tempResult = new ContinuousCapsuleResult();
    final ProjectedCapsuleBound.PreparedMotion projectionMotion = new ProjectedCapsuleBound.PreparedMotion();

    public boolean trackEvaluations = false;
    public int distanceEvaluations = 0;

    public long pathAabb, pathImmContact, pathSeparatedUntil, pathFallthrough;
    public long sepZero, sepPartial;
    public long finalContact, finalSeparated, finalUnresolved;
    public long pathBoxDistance;

    public void resetPathCounters() {
        pathAabb = pathImmContact = pathSeparatedUntil = pathFallthrough = 0;
        sepZero = sepPartial = 0;
        finalContact = finalSeparated = finalUnresolved = 0;
        pathBoxDistance = 0;
    }

    public void reset() {
        stackPtr = 0;
        distanceEvaluations = 0;
        tempResult.reset();
    }

    public void pushInterval(double tMin, double tMax) {
        if (stackPtr < MAX_STACK_DEPTH) {
            tMinStack[stackPtr] = tMin;
            tMaxStack[stackPtr] = tMax;
            stackPtr++;
        }
    }
}
