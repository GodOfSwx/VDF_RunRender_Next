package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.SpatialRiftSolver;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Rift cutting on cloth and rod stays correct under large translations and axis permutations.
 *
 * <p>Ported from {@code RiftWakeCouplingRegressionTest} when the six orphan V2 classes were removed.
 * Three of its four cases exercised only {@code V2ClothInstance.sliceWithRift} and
 * {@code V2RodInstance.sliceWithRift} - a behaviour still in production - so they had to survive the
 * cleanup. The fourth case drove {@code V2CoupledClothRodInstance.applyAerodynamicWake}, which no
 * longer exists, and was dropped with it.
 *
 * <p>The invariant these cases protect: cutting must depend on actual geometry, not on how far the
 * mesh sits from the origin. A test at shift 0 alone would not catch a precision regression at
 * 1,000,000 blocks.
 */
class RiftCutRegressionTest {

    static double[] permute(double x, double y, double z, int axis) {
        return switch (axis) {
            case 0 -> new double[]{x, y, z};
            case 1 -> new double[]{z, x, y};
            default -> new double[]{y, z, x};
        };
    }

    static SpatialRiftSolver rift(double shift, int axis, double plane) {
        double[] points = new double[9];
        for (int i = 0; i < 3; i++) {
            var p = permute((i - 1) * 2, 0, shift + plane, axis);
            System.arraycopy(p, 0, points, i * 3, 3);
        }
        var n = permute(0, 0, 1, axis);
        var r = new SpatialRiftSolver(8);
        r.configure(points, 3, n[0], n[1], n[2], .8, .2, .8, 1.2, 6, 50, 0, 60);
        r.setTime(.3);
        return r;
    }

    static V2ClothInstance cloth(double shift, int axis) {
        var c = new V2ClothInstance(128, 128);
        c.initGrid(5, 5, 2, 2, 1, false);
        for (int i = 0; i < c.mesh.vertexCount; i++) {
            var p = permute(c.mesh.posX[i], c.mesh.posY[i] + 1, shift + .005 * c.mesh.posX[i], axis);
            c.mesh.posX[i] = p[0];
            c.mesh.posY[i] = p[1];
            c.mesh.posZ[i] = p[2];
        }
        return c;
    }

    @Test
    void clothRiftDoesNotCutClearanceUnderLargeTranslationOrAxisPermutations() {
        for (int axis = 0; axis < 3; axis++) {
            for (double shift : new double[]{0, 1_000_000}) {
                var c = cloth(shift, axis);
                int vertices = c.mesh.vertexCount, faces = c.mesh.faceCount;
                assertEquals(0, c.sliceWithRift(rift(shift, axis, .01)),
                        "a rift that clears the cloth must cut nothing (axis " + axis + ", shift " + shift + ")");
                assertEquals(vertices, c.mesh.vertexCount);
                assertEquals(faces, c.mesh.faceCount);
            }
        }
    }

    @Test
    void intersectingClothRiftStillCutsWithEquivalentTopologyAtLargeCoordinates() {
        int expected = cloth(0, 0).sliceWithRift(rift(0, 0, .001));
        assertTrue(expected > 0, "the intersecting rift must cut something at the origin");
        for (int axis = 0; axis < 3; axis++) {
            for (double shift : new double[]{0, 1_000_000}) {
                assertEquals(expected, cloth(shift, axis).sliceWithRift(rift(shift, axis, .001)),
                        "the same intersection must produce the same cut count (axis " + axis
                                + ", shift " + shift + ")");
            }
        }
    }

    @Test
    void rodUsesDoubleRiftGeometryForNegativeAndPositiveCuts() {
        for (int axis = 0; axis < 3; axis++) {
            for (double shift : new double[]{0, 1_000_000}) {
                for (boolean intersects : new boolean[]{false, true}) {
                    var rod = new V2RodInstance(16, 16, 4);
                    rod.initChain(5, 2, .5, .001, false);
                    for (int i = 0; i < rod.rod.nodeCount; i++) {
                        double z = intersects ? shift + .005 * (i - 2) : shift;
                        var p = permute(0, rod.rod.posY[i] + 1, z, axis);
                        rod.rod.posX[i] = p[0];
                        rod.rod.posY[i] = p[1];
                        rod.rod.posZ[i] = p[2];
                    }
                    int cuts = rod.sliceWithRift(rift(shift, axis, intersects ? 0 : .01));
                    if (intersects) {
                        assertTrue(cuts > 0, "an intersecting rift must cut the rod (axis " + axis
                                + ", shift " + shift + ")");
                    } else {
                        assertEquals(0, cuts, "a clearing rift must not cut the rod (axis " + axis
                                + ", shift " + shift + ")");
                    }
                }
            }
        }
    }
}
