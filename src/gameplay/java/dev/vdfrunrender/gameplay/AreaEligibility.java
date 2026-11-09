package dev.vdfrunrender.gameplay;

/**
 * Caller-owned eligibility rule for one area event. The binding decides source immunity, teams,
 * walls, invulnerability and every other gameplay rule; this interface only lets the selector ask
 * whether an in-radius candidate may take part. Throwing is a caller bug and propagates.
 */
@FunctionalInterface
public interface AreaEligibility {
    boolean eligible(int id, double centerX, double centerY, double centerZ);
}
