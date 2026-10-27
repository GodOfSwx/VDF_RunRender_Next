package dev.archetype.vfx.core;

/** Signed hinge angle and its analytic gradient; the last two vertices form the shared edge. */
public final class DihedralConstraint {
    private DihedralConstraint() { }

    public static double angleAndGradient(double[] p, int oppositeA, int oppositeB, int edgeA, int edgeB, double[] gradient) {
        int a = oppositeA * 3, b = oppositeB * 3, c = edgeA * 3, d = edgeB * 3;
        double ex = p[d] - p[c], ey = p[d + 1] - p[c + 1], ez = p[d + 2] - p[c + 2];
        double length = Math.sqrt(ex * ex + ey * ey + ez * ez);
        double ax = p[c] - p[a], ay = p[c + 1] - p[a + 1], az = p[c + 2] - p[a + 2];
        double bx = p[d] - p[a], by = p[d + 1] - p[a + 1], bz = p[d + 2] - p[a + 2];
        double n1x = ay * bz - az * by, n1y = az * bx - ax * bz, n1z = ax * by - ay * bx;
        ax = p[d] - p[b]; ay = p[d + 1] - p[b + 1]; az = p[d + 2] - p[b + 2];
        bx = p[c] - p[b]; by = p[c + 1] - p[b + 1]; bz = p[c + 2] - p[b + 2];
        double n2x = ay * bz - az * by, n2y = az * bx - ax * bz, n2z = ax * by - ay * bx;
        double area1 = n1x * n1x + n1y * n1y + n1z * n1z;
        double area2 = n2x * n2x + n2y * n2y + n2z * n2z;
        if (length < 1e-12 || area1 < 1e-24 || area2 < 1e-24) return Double.NaN;
        double sin = (ex * (n1y * n2z - n1z * n2y)
                + ey * (n1z * n2x - n1x * n2z) + ez * (n1x * n2y - n1y * n2x)) / length;
        double cos = n1x * n2x + n1y * n2y + n1z * n2z;
        double angle = Math.atan2(sin, cos);
        n1x /= area1; n1y /= area1; n1z /= area1;
        n2x /= area2; n2y /= area2; n2z /= area2;
        double s1 = ((p[a] - p[d]) * ex + (p[a + 1] - p[d + 1]) * ey + (p[a + 2] - p[d + 2]) * ez) / length;
        double s2 = ((p[b] - p[d]) * ex + (p[b + 1] - p[d + 1]) * ey + (p[b + 2] - p[d + 2]) * ez) / length;
        gradient[0] = -length * n1x; gradient[1] = -length * n1y; gradient[2] = -length * n1z;
        gradient[3] = -length * n2x; gradient[4] = -length * n2y; gradient[5] = -length * n2z;
        gradient[6] = -s1 * n1x - s2 * n2x;
        gradient[7] = -s1 * n1y - s2 * n2y;
        gradient[8] = -s1 * n1z - s2 * n2z;
        for (int i = 0; i < 3; i++) gradient[9 + i] = -gradient[i] - gradient[3 + i] - gradient[6 + i];
        return angle;
    }
}
