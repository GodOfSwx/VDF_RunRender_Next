package dev.archetype.vfx.core;

import java.lang.management.ManagementFactory;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static dev.archetype.vfx.core.Model.Vec3;

class GeometryDeformationStackTest {
    @Test
    void scaleUsesInverseTransposeForNormals() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Scale(Vec3.ZERO, new Vec3(2, 1, 1))));
        double[] out = vertex(stack, 1, 1, 0, 1, 1, 0, 0);
        assertArrayEquals(new double[]{2, 1, 0}, new double[]{out[0], out[1], out[2]}, 1e-12);
        double inverseSqrtFive = 1 / Math.sqrt(5);
        assertArrayEquals(new double[]{inverseSqrtFive, 2 * inverseSqrtFive, 0},
                new double[]{out[3], out[4], out[5]}, 1e-12);
    }

    @Test
    void twistSupportsArbitraryAxisAndTransformsCrossSectionAndNormal() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Twist(new Vec3(0, 0, 4), Vec3.ZERO, Math.PI / 2)));
        double[] out = vertex(stack, 1, 0, 1, 1, 0, 0, 0);
        assertArrayEquals(new double[]{0, 1, 1}, new double[]{out[0], out[1], out[2]}, 1e-12);
        assertArrayEquals(new double[]{0, 1, 0}, new double[]{out[3], out[4], out[5]}, 1e-12);
        assertEquals(1, Math.hypot(Math.hypot(out[3], out[4]), out[5]), 1e-12);
    }

    @Test
    void bendMapsCenterlineToArcAndRotatesItsNormalFrame() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Bend(Vec3.UP, new Vec3(2, 1, 0), Vec3.ZERO, Math.PI / 2)));
        double[] out = vertex(stack, 0, 1, 0, 0, 1, 0, 0);
        double expected = 2 / Math.PI;
        assertArrayEquals(new double[]{expected, expected, 0}, new double[]{out[0], out[1], out[2]}, 1e-12);
        assertArrayEquals(new double[]{1, 0, 0}, new double[]{out[3], out[4], out[5]}, 1e-12);
    }

    @Test
    void bendRejectsFoldedVerticesInsteadOfReturningInvalidNormals() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Bend(Vec3.UP, Vec3.FORWARD, Vec3.ZERO, 2.0)));
        double[] out = new double[6];
        assertThrows(IllegalArgumentException.class,
                () -> stack.deformVertexInto(0, 1, 0.6, 0, 1, 0, 0, out, 0));
    }

    @Test
    void rippleDisplacesOverTimeAndUsesAnalyticNormalJacobian() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Ripple(new Vec3(2, 0, 0), Vec3.UP, Vec3.ZERO,
                        0.2, 2, 0, 1)));
        double[] atZero = vertex(stack, 0.5, 0, 0, 0, 1, 0, 0);
        double[] later = vertex(stack, 0.5, 0, 0, 0, 1, 0, Math.PI / 2);
        assertEquals(0.2 * Math.sin(1.0), atZero[1], 1e-12);
        assertEquals(0.2 * Math.sin(1.0 + Math.PI / 2), later[1], 1e-12);
        double slope = 0.4 * Math.cos(1.0);
        double inverseLength = 1 / Math.sqrt(1 + slope * slope);
        assertArrayEquals(new double[]{-slope * inverseLength, inverseLength, 0},
                new double[]{atZero[3], atZero[4], atZero[5]}, 1e-12);
    }

    @Test
    void pulseScalesAroundItsPivotAndBoundsTrackTheSameTime() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Pulse(new Vec3(1, 0, 0), 0.4, Math.PI / 2)));
        double[] atPeak = vertex(stack, 2, 0, 0, 1, 0, 0, 1);
        assertArrayEquals(new double[]{2.4, 0, 0}, new double[]{atPeak[0], atPeak[1], atPeak[2]}, 1e-12);
        Bounds3 source = new Bounds3(); source.include(0, -1, -1); source.include(2, 1, 1);
        Bounds3 out = new Bounds3(), scratch = new Bounds3();
        stack.deformBoundsInto(source, 1, out, scratch, stack.newWorkspace());
        assertTrue(out.contains(atPeak[0], atPeak[1], atPeak[2]));
        assertEquals(2.4, out.maxX, 1e-9);
    }

    @Test
    void deformationOrderIsObservableAndExactInPlaceBuffersAreSupported() {
        var scaleThenTwist = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Scale(Vec3.ZERO, new Vec3(2, 1, 1)),
                new GeometryDeformationStack.Twist(Vec3.UP, Vec3.ZERO, Math.PI / 2)));
        var twistThenScale = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Twist(Vec3.UP, Vec3.ZERO, Math.PI / 2),
                new GeometryDeformationStack.Scale(Vec3.ZERO, new Vec3(2, 1, 1))));
        double[] positions = {1, 1, 1};
        double[] normals = {1, 0, 0};
        double[] outA = new double[3], normalA = new double[3];
        double[] outB = new double[3], normalB = new double[3];
        scaleThenTwist.deformMeshInto(positions, normals, 1, 0, outA, normalA, scaleThenTwist.newWorkspace());
        twistThenScale.deformMeshInto(positions, normals, 1, 0, outB, normalB, twistThenScale.newWorkspace());
        assertNotEquals(outA[0], outB[0], 1e-12);

        double[] inPlacePositions = positions.clone(), inPlaceNormals = normals.clone();
        scaleThenTwist.deformMeshInto(inPlacePositions, inPlaceNormals, 1, 0,
                inPlacePositions, inPlaceNormals, scaleThenTwist.newWorkspace());
        assertArrayEquals(outA, inPlacePositions, 1e-12);
        assertArrayEquals(normalA, inPlaceNormals, 1e-12);
    }

    @Test
    void twistIsInvariantUnderCyclicCoordinatePermutation() {
        var original = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Twist(new Vec3(0, 0, 1), Vec3.ZERO, Math.PI / 2)));
        var permuted = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Twist(new Vec3(1, 0, 0), Vec3.ZERO, Math.PI / 2)));
        double[] a = vertex(original, 1, 0, 1, 1, 0, 0, 0);
        double[] b = vertex(permuted, 1, 1, 0, 0, 1, 0, 0);
        assertArrayEquals(new double[]{a[2], a[0], a[1]}, new double[]{b[0], b[1], b[2]}, 1e-12);
        assertArrayEquals(new double[]{a[5], a[3], a[4]}, new double[]{b[3], b[4], b[5]}, 1e-12);
    }

    @Test
    void conservativeBoundsContainSampledVerticesAcrossComposedDeformations() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Scale(new Vec3(0.1, 0, 0), new Vec3(1.2, 0.8, 1.1)),
                new GeometryDeformationStack.Twist(Vec3.UP, Vec3.ZERO, 1.7, 0.3, 2.0),
                new GeometryDeformationStack.Bend(Vec3.UP, Vec3.FORWARD, Vec3.ZERO, 0.18),
                new GeometryDeformationStack.Ripple(Vec3.UP, new Vec3(1, 0.2, 0), Vec3.ZERO, 0.06, 2.5, 0.1, 3.0)));
        Bounds3 source = new Bounds3();
        source.include(-1, -0.7, -0.9);
        source.include(1, 0.8, 0.9);
        Bounds3 bounds = new Bounds3(), scratch = new Bounds3();
        for (double time : new double[]{0, 0.37, 1.2}) {
            stack.deformBoundsInto(source, time, bounds, scratch, stack.newWorkspace());
            assertTrue(bounds.isComplete());
            double[] out = new double[6];
            for (int ix = 0; ix <= 8; ix++) for (int iy = 0; iy <= 8; iy++) for (int iz = 0; iz <= 8; iz++) {
                double x = -1 + ix * 0.25, y = -0.7 + iy * 0.1875, z = -0.9 + iz * 0.225;
                stack.deformVertexInto(x, y, z, 0, 1, 0, time, out, 0);
                assertTrue(bounds.contains(out[0], out[1], out[2]),
                        () -> "Bounds missed transformed point at " + x + "," + y + "," + z + " time=" + time);
            }
        }
    }

    @Test
    void bendBoundsRemainConservativeForNegativeCurvatureSmallCurvatureAndLargeTranslations() {
        Vec3 pivot = new Vec3(1_000_000, -1_000_000, 1_000_000);
        Bounds3 source = new Bounds3();
        source.include(pivot.x() - 1, pivot.y() - 1, pivot.z() - 1);
        source.include(pivot.x() + 1, pivot.y() + 1, pivot.z() + 1);
        for (double curvature : new double[]{-0.2, 1.0e-5}) {
            var stack = new GeometryDeformationStack(List.of(
                    new GeometryDeformationStack.Bend(Vec3.UP, Vec3.FORWARD, pivot, curvature)));
            Bounds3 bounds = new Bounds3(), scratch = new Bounds3();
            var workspace = stack.newWorkspace();
            stack.deformBoundsInto(source, 0, bounds, scratch, workspace);
            double[] output = new double[6];
            for (int ix = 0; ix <= 8; ix++) for (int iy = 0; iy <= 8; iy++) for (int iz = 0; iz <= 8; iz++) {
                double x = pivot.x() - 1 + ix * 0.25;
                double y = pivot.y() - 1 + iy * 0.25;
                double z = pivot.z() - 1 + iz * 0.25;
                stack.deformVertexInto(x, y, z, 0, 1, 0, 0, output, 0);
                assertTrue(bounds.contains(output[0], output[1], output[2]),
                        () -> "Translated bend bound missed point at curvature=" + curvature);
            }
        }
    }

    @Test
    void incompleteBoundsStayIncompleteAndInvalidRippleSlopesAreRejected() {
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Ripple(Vec3.UP, Vec3.FORWARD, Vec3.ZERO, 0.1, 1)));
        Bounds3 source = new Bounds3();
        source.include(-1, -1, -1);
        source.include(1, 1, 1);
        source.markIncomplete();
        Bounds3 output = new Bounds3(), scratch = new Bounds3();
        stack.deformBoundsInto(source, 0, output, scratch, stack.newWorkspace());
        assertFalse(output.isComplete());
        assertThrows(IllegalArgumentException.class, () -> new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Ripple(Vec3.UP, Vec3.FORWARD, Vec3.ZERO, 0.5, 2))));
        assertThrows(IllegalArgumentException.class, () -> new GeometryDeformationStack(
                java.util.Collections.nCopies(GeometryDeformationStack.MAX_OPERATIONS + 1,
                        new GeometryDeformationStack.Scale(Vec3.ZERO, new Vec3(1, 1, 1)))));
    }

    @Test
    void warmedBatchEvaluationAllocatesNoBytes() {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(bean.isThreadAllocatedMemorySupported());
        bean.setThreadAllocatedMemoryEnabled(true);
        var stack = new GeometryDeformationStack(List.of(
                new GeometryDeformationStack.Twist(Vec3.UP, Vec3.ZERO, 0.4),
                new GeometryDeformationStack.Bend(Vec3.UP, Vec3.FORWARD, Vec3.ZERO, 0.03),
                new GeometryDeformationStack.Ripple(Vec3.UP, Vec3.FORWARD, Vec3.ZERO, 0.05, 2)));
        int count = 96;
        double[] positions = new double[count * 3], normals = new double[count * 3];
        double[] outPositions = new double[count * 3], outNormals = new double[count * 3];
        for (int i = 0; i < count; i++) {
            positions[i * 3] = Math.sin(i * 0.1);
            positions[i * 3 + 1] = i * 0.01;
            positions[i * 3 + 2] = Math.cos(i * 0.1);
            normals[i * 3 + 1] = 1;
        }
        var workspace = stack.newWorkspace();
        Bounds3 source = new Bounds3(); source.include(-1, -1, -1); source.include(1, 1, 1);
        Bounds3 bounds = new Bounds3(), boundsScratch = new Bounds3();
        for (int i = 0; i < 20_000; i++) stack.deformMeshInto(positions, normals, count, i * .001,
                outPositions, outNormals, workspace);
        for (int i = 0; i < 20_000; i++) stack.deformBoundsInto(source, i * .001, bounds, boundsScratch, workspace);
        long thread = Thread.currentThread().threadId();
        long before = bean.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 10_000; i++) {
            stack.deformMeshInto(positions, normals, count, i * .001, outPositions, outNormals, workspace);
            stack.deformBoundsInto(source, i * .001, bounds, boundsScratch, workspace);
        }
        long allocated = bean.getThreadAllocatedBytes(thread) - before;
        assertEquals(0, allocated, "Warmed mesh deformation must not allocate per call or per vertex");
        assertTrue(Double.isFinite(outPositions[0] + outNormals[0]));
    }

    private static double[] vertex(GeometryDeformationStack stack,
                                   double x, double y, double z, double nx, double ny, double nz, double time) {
        double[] output = new double[6];
        stack.deformVertexInto(x, y, z, nx, ny, nz, time, output, 0);
        return output;
    }
}
