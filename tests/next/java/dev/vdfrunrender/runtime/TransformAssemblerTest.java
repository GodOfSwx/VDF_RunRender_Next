package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class TransformAssemblerTest {

    @Test
    void testAssembleBasisIdentity() {
        double[] root = {
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0
        };
        double[] out = new double[9];

        TransformAssembler.assembleBasis(
                0.0, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
                root, true, out
        );

        assertArrayEquals(root, out, 1e-9, "Identity inputs must yield identity basis");
    }

    @Test
    void testAssembleBasisEulerComposition() {
        double[] root = {
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0
        };
        double[] out = new double[9];

        // 90 degrees yaw (rotation around Y):
        // cos(90) = 0, sin(90) = 1
        TransformAssembler.assembleBasis(
                0.0, Math.PI * 0.5, 0.0,
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
                root, false, out
        );

        // After 90-degree Y rotation:
        // Right (X) rotates to (0, 0, -1)
        // Up (Y) remains (0, 1, 0)
        // Forward (Z) rotates to (1, 0, 0)
        assertEquals(0.0, out[0], 1e-9);
        assertEquals(0.0, out[1], 1e-9);
        assertEquals(-1.0, out[2], 1e-9);

        assertEquals(0.0, out[3], 1e-9);
        assertEquals(1.0, out[4], 1e-9);
        assertEquals(0.0, out[5], 1e-9);

        assertEquals(1.0, out[6], 1e-9);
        assertEquals(0.0, out[7], 1e-9);
        assertEquals(0.0, out[8], 1e-9);
    }

    @Test
    void testAssembleBasisRootPlacementTransform() {
        // Root pose rotated 90 degrees around Z:
        // X' = (0, 1, 0), Y' = (-1, 0, 0), Z' = (0, 0, 1)
        double[] root = {
            0.0, -1.0, 0.0,
            1.0,  0.0, 0.0,
            0.0,  0.0, 1.0
        };
        double[] out = new double[9];

        TransformAssembler.assembleBasis(
                0.0, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
                root, true, out
        );

        // out should equal root matrix
        assertArrayEquals(root, out, 1e-9, "Local basis multiplied by root matrix must match root");
    }

    @Test
    void testIntoDelegatesToAssembleBasisConsistently() {
        ComponentSample sample = new ComponentSample();
        sample.rotationX = 0.2;
        sample.rotationY = -0.5;
        sample.rotationZ = 1.1;
        sample.rightX = 0.9; sample.rightY = 0.1; sample.rightZ = 0.0;
        sample.upX = -0.1; sample.upY = 0.9; sample.upZ = 0.0;
        sample.forwardX = 0.0; sample.forwardY = 0.0; sample.forwardZ = 1.0;

        double[] root = {
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0
        };

        double[] out1 = new double[9];
        double[] out2 = new double[9];

        TransformAssembler.into(sample, root, true, out1);
        TransformAssembler.assembleBasis(
                sample.rotationX, sample.rotationY, sample.rotationZ,
                sample.rightX, sample.rightY, sample.rightZ,
                sample.upX, sample.upY, sample.upZ,
                sample.forwardX, sample.forwardY, sample.forwardZ,
                root, true, out2
        );

        assertArrayEquals(out1, out2, 1e-12, "ComponentSample into() and assembleBasis() must yield identical outputs");
    }
}
