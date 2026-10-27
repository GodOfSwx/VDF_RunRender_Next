package dev.archetype.vfx.core.wake;

/**
 * Encapsulates the physical geometry and 3D transform orientation of the bound component.
 *
 * Implements the Projected-Area-Equivalent Radius Proxy:
 *   Rb = R_local * [ (sy * sz)^2 * dx^2 + (sz * sx)^2 * dy^2 + (sx * sy)^2 * dz^2 ]^(1/4)
 *
 * Guaranteed 0-byte heap allocation during active evaluation.
 */
public final class BoundComponentGeometry {

    private double localBaseRadius = 0.35;
    private double noseBluntness = 0.1;
    private double coneHalfAngleRad = Math.toRadians(15.0);

    private double scaleX = 1.0;
    private double scaleY = 1.0;
    private double scaleZ = 1.0;

    /**
     * Orthogonal 3x3 orientation basis in row-major order:
     * basis[0..2] = Right vector
     * basis[3..5] = Up vector
     * basis[6..8] = Forward vector
     */
    private final double[] basis = new double[] {
        1.0, 0.0, 0.0,
        0.0, 1.0, 0.0,
        0.0, 0.0, 1.0
    };

    public BoundComponentGeometry() {}

    public void setLocalGeometry(double baseRadius, double bluntness, double coneHalfAngleRad) {
        this.localBaseRadius = Double.isFinite(baseRadius) ? Math.max(1e-4, baseRadius) : 0.35;
        this.noseBluntness = Double.isFinite(bluntness) ? Math.max(0.0, bluntness) : 0.1;
        this.coneHalfAngleRad = Double.isFinite(coneHalfAngleRad) ? coneHalfAngleRad : Math.toRadians(15.0);
    }

    public void setScale(double sx, double sy, double sz) {
        this.scaleX = Double.isFinite(sx) ? sx : 1.0;
        this.scaleY = Double.isFinite(sy) ? sy : 1.0;
        this.scaleZ = Double.isFinite(sz) ? sz : 1.0;
    }

    public void setOrientationBasis(double[] newBasis) {
        if (newBasis != null && newBasis.length >= 9) {
            boolean valid = true;
            for (int i = 0; i < 9; i++) {
                if (!Double.isFinite(newBasis[i])) {
                    valid = false;
                    break;
                }
            }
            if (valid) {
                double fwdLenSq = newBasis[6] * newBasis[6] + newBasis[7] * newBasis[7] + newBasis[8] * newBasis[8];
                if (fwdLenSq > 1e-12) {
                    System.arraycopy(newBasis, 0, this.basis, 0, 9);
                }
            }
        }
    }

    public void copyOrientationBasisInto(double[] dest) {
        if (dest != null && dest.length >= 9) {
            System.arraycopy(this.basis, 0, dest, 0, 9);
        }
    }

    /**
     * Computes the projected-area-equivalent radius Rb for the given world motion direction.
     * World direction is transformed to local space via Basis^T, and normalized.
     * Zero-allocation.
     *
     * @param dirX world motion direction X
     * @param dirY world motion direction Y
     * @param dirZ world motion direction Z
     * @return physical projected cross-sectional radius Rb
     */
    public double computeEffectiveRadius(double dirX, double dirY, double dirZ) {
        double lenSq = dirX * dirX + dirY * dirY + dirZ * dirZ;
        if (lenSq < 1e-12 || !Double.isFinite(lenSq)) {
            // Fall back to local forward vector transformed to world space:
            // Forward in world space is basis[6..8]
            dirX = basis[6];
            dirY = basis[7];
            dirZ = basis[8];
            lenSq = dirX * dirX + dirY * dirY + dirZ * dirZ;
            if (lenSq < 1e-12 || !Double.isFinite(lenSq)) {
                dirX = 0.0;
                dirY = 0.0;
                dirZ = 1.0;
                lenSq = 1.0;
            }
        }

        double invLen = 1.0 / Math.sqrt(lenSq);
        double worldDx = dirX * invLen;
        double worldDy = dirY * invLen;
        double worldDz = dirZ * invLen;

        // Transform world direction to local via Basis^T:
        // d_local.x = Right . D_world
        // d_local.y = Up . D_world
        // d_local.z = Forward . D_world
        double dx = basis[0] * worldDx + basis[1] * worldDy + basis[2] * worldDz;
        double dy = basis[3] * worldDx + basis[4] * worldDy + basis[5] * worldDz;
        double dz = basis[6] * worldDx + basis[7] * worldDy + basis[8] * worldDz;

        double locLenSq = dx * dx + dy * dy + dz * dz;
        if (locLenSq > 1e-12 && Double.isFinite(locLenSq)) {
            double invLoc = 1.0 / Math.sqrt(locLenSq);
            dx *= invLoc;
            dy *= invLoc;
            dz *= invLoc;
        } else {
            dx = 0.0;
            dy = 0.0;
            dz = 1.0;
        }

        double sx = Math.max(1e-6, Double.isFinite(scaleX) ? Math.abs(scaleX) : 1.0);
        double sy = Math.max(1e-6, Double.isFinite(scaleY) ? Math.abs(scaleY) : 1.0);
        double sz = Math.max(1e-6, Double.isFinite(scaleZ) ? Math.abs(scaleZ) : 1.0);

        double sysz = sy * sz;
        double szsx = sz * sx;
        double sxsy = sx * sy;

        double termX = (sysz * sysz) * (dx * dx);
        double termY = (szsx * szsx) * (dy * dy);
        double termZ = (sxsy * sxsy) * (dz * dz);

        double sum = termX + termY + termZ;
        if (!Double.isFinite(sum) || sum <= 0.0) {
            sum = 1.0;
        }
        double transverseScale = Math.pow(Math.max(1e-16, sum), 0.25);
        if (!Double.isFinite(transverseScale) || transverseScale <= 0.0) {
            transverseScale = 1.0;
        }

        return localBaseRadius * transverseScale;
    }

    public double getLocalBaseRadius() { return localBaseRadius; }
    public double getNoseBluntness() { return noseBluntness; }
    public double getConeHalfAngleRad() { return coneHalfAngleRad; }
    public double getScaleX() { return scaleX; }
    public double getScaleY() { return scaleY; }
    public double getScaleZ() { return scaleZ; }
    public double[] getBasisInternal() { return basis; }
}
