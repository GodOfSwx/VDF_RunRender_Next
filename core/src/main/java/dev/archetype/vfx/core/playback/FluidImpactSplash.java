package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.FluidImpactSplashSpec;

/** Deterministic, energy-bounded redirection of fluid impact energy into a tangent spray. */
final class FluidImpactSplash {
    private static final double MIN_TANGENT_LENGTH = 1e-12;
    private static final double MAX_TANGENT_TURN_RADIANS = 0.25;
    private static final long PHASE_MIX = 0xD1B54A32D192ED03L;

    private FluidImpactSplash() {}

    /** Copies the base response into out and returns true only when a splash impulse was added. */
    static boolean apply(double incomingX, double incomingY, double incomingZ,
                         double responseX, double responseY, double responseZ,
                         double normalX, double normalY, double normalZ,
                         FluidImpactSplashSpec spec, long seed, long spawnIndex, long phaseVisit,
                         double[] out) {
        out[0] = responseX;
        out[1] = responseY;
        out[2] = responseZ;
        if (spec == null || spec.strength() <= 0.0) return false;

        double incomingNormal = incomingX * normalX + incomingY * normalY + incomingZ * normalZ;
        if (!(incomingNormal < -spec.minSpeed())) return false;

        double responseNormal = responseX * normalX + responseY * normalY + responseZ * normalZ;
        double normalSpeed = -incomingNormal;
        double lostNormalEnergy = (normalSpeed - Math.abs(responseNormal))
                * (normalSpeed + Math.abs(responseNormal));
        if (!(lostNormalEnergy > 0.0)) return false;
        double extraEnergy = spec.strength() * spec.strength() * lostNormalEnergy;
        if (!(extraEnergy > 0.0) || !Double.isFinite(extraEnergy)) return false;

        double tangentX = incomingX - incomingNormal * normalX;
        double tangentY = incomingY - incomingNormal * normalY;
        double tangentZ = incomingZ - incomingNormal * normalZ;
        double tangentLength = Math.hypot(Math.hypot(tangentX, tangentY), tangentZ);
        long keyedSeed = seed ^ (PHASE_MIX * (phaseVisit + 1L));
        double randomTurn = CoreParticlePlayback.randomUnit(keyedSeed, spawnIndex, 20);
        double directionX, directionY, directionZ;
        if (tangentLength > MIN_TANGENT_LENGTH) {
            tangentX /= tangentLength;
            tangentY /= tangentLength;
            tangentZ /= tangentLength;
            double bitangentX = normalY * tangentZ - normalZ * tangentY;
            double bitangentY = normalZ * tangentX - normalX * tangentZ;
            double bitangentZ = normalX * tangentY - normalY * tangentX;
            double angle = (2.0 * randomTurn - 1.0) * MAX_TANGENT_TURN_RADIANS;
            double cosine = Math.cos(angle), sine = Math.sin(angle);
            directionX = tangentX * cosine + bitangentX * sine;
            directionY = tangentY * cosine + bitangentY * sine;
            directionZ = tangentZ * cosine + bitangentZ * sine;
        } else {
            double randomAngle = 2.0 * Math.PI * CoreParticlePlayback.randomUnit(keyedSeed, spawnIndex, 21);
            double referenceX = Math.abs(normalY) < 0.9 ? 0.0 : 1.0;
            double referenceY = Math.abs(normalY) < 0.9 ? 1.0 : 0.0;
            double referenceZ = 0.0;
            double basisX = normalY * referenceZ - normalZ * referenceY;
            double basisY = normalZ * referenceX - normalX * referenceZ;
            double basisZ = normalX * referenceY - normalY * referenceX;
            double basisLength = Math.hypot(Math.hypot(basisX, basisY), basisZ);
            basisX /= basisLength;
            basisY /= basisLength;
            basisZ /= basisLength;
            directionX = basisX * Math.cos(randomAngle) + (normalY * basisZ - normalZ * basisY) * Math.sin(randomAngle);
            directionY = basisY * Math.cos(randomAngle) + (normalZ * basisX - normalX * basisZ) * Math.sin(randomAngle);
            directionZ = basisZ * Math.cos(randomAngle) + (normalX * basisY - normalY * basisX) * Math.sin(randomAngle);
        }

        double responseTangentX = responseX - responseNormal * normalX;
        double responseTangentY = responseY - responseNormal * normalY;
        double responseTangentZ = responseZ - responseNormal * normalZ;
        double alignment = responseTangentX * directionX + responseTangentY * directionY + responseTangentZ * directionZ;
        double root = Math.hypot(alignment, Math.sqrt(extraEnergy));
        double addedSpeed = alignment >= 0.0
                ? extraEnergy / (root + alignment)
                : root - alignment;
        if (!(addedSpeed > 0.0) || !Double.isFinite(addedSpeed)) return false;
        out[0] += directionX * addedSpeed;
        out[1] += directionY * addedSpeed;
        out[2] += directionZ * addedSpeed;
        return true;
    }
}
