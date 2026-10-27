package dev.vdfrunrender.runtime;
import dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample;
/** Component Euler angles are radians and are applied once before its orientation basis. */
public final class TransformAssembler {
    private TransformAssembler(){}

    public static void assembleBasis(
            double rotX, double rotY, double rotZ,
            double rightX, double rightY, double rightZ,
            double upX, double upY, double upZ,
            double forwardX, double forwardY, double forwardZ,
            double[] root, boolean local, double[] out) {
        double sx = Math.sin(rotX), cx = Math.cos(rotX);
        double sy = Math.sin(rotY), cy = Math.cos(rotY);
        double sz = Math.sin(rotZ), cz = Math.cos(rotZ);
        double[] b = out;
        b[0] = rightX; b[1] = rightY; b[2] = rightZ;
        b[3] = upX;    b[4] = upY;    b[5] = upZ;
        b[6] = forwardX; b[7] = forwardY; b[8] = forwardZ;
        double r00 = cy * cz, r01 = -cy * sz, r02 = sy;
        double r10 = sx * sy * cz + cx * sz, r11 = -sx * sy * sz + cx * cz, r12 = -sx * cy;
        double r20 = -cx * sy * cz + sx * sz, r21 = cx * sy * sz + sx * cz, r22 = cx * cy;
        double b0 = b[0], b1 = b[1], b2 = b[2], b3 = b[3], b4 = b[4], b5 = b[5], b6 = b[6], b7 = b[7], b8 = b[8];
        b[0] = b0 * r00 + b3 * r10 + b6 * r20; b[1] = b1 * r00 + b4 * r10 + b7 * r20; b[2] = b2 * r00 + b5 * r10 + b8 * r20;
        b[3] = b0 * r01 + b3 * r11 + b6 * r21; b[4] = b1 * r01 + b4 * r11 + b7 * r21; b[5] = b2 * r01 + b5 * r11 + b8 * r21;
        b[6] = b0 * r02 + b3 * r12 + b6 * r22; b[7] = b1 * r02 + b4 * r12 + b7 * r22; b[8] = b2 * r02 + b5 * r12 + b8 * r22;
        if (local && root != null) {
            for (int c = 0; c < 9; c += 3) {
                double x = b[c], y = b[c + 1], z = b[c + 2];
                b[c] = root[0] * x + root[3] * y + root[6] * z;
                b[c + 1] = root[1] * x + root[4] * y + root[7] * z;
                b[c + 2] = root[2] * x + root[5] * y + root[8] * z;
            }
        }
    }

    public static void into(ComponentSample s, double[] root, boolean local, double[] out) {
        assembleBasis(
                s.rotationX, s.rotationY, s.rotationZ,
                s.rightX, s.rightY, s.rightZ,
                s.upX, s.upY, s.upZ,
                s.forwardX, s.forwardY, s.forwardZ,
                root, local, out
        );
    }
}
