package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParticleMotionSamplerTest {
    @Test void boxSamplingPreservesLegacySeededPositionAndVelocitySequence() {
        var motion = new Model.ParticleMotion(Model.SpawnShape.BOX,
                new Model.Vec3(2.0, 3.0, 4.0), new Model.Vec3(1.0, 0.0, 0.0),
                new Model.Vec3(0.5, 0.5, 0.5), Model.Vec3.ZERO, 0.0, 42L,
                Model.DEFAULT_PARTICLE_TYPE_ID);
        double[] sample = new double[6];

        ParticleMotionSampler.sampleInto(motion, new Random(42L), sample);

        assertArrayEquals(new double[]{
                0.9102547201314724, 1.0993408305590724, -1.5302443573387219,
                0.7770784900741367, 0.1655489517945736, 0.4033722646721782
        }, sample, 1.0e-12);
    }

    @Test void resolvedDimensionsOverrideAuthoredDimensions() {
        var motion = new Model.ParticleMotion(Model.SpawnShape.BOX,
                new Model.Vec3(1.0, 1.0, 1.0), Model.Vec3.ZERO,
                Model.Vec3.ZERO, Model.Vec3.ZERO, 0.0, 1L,
                Model.DEFAULT_PARTICLE_TYPE_ID);
        double[] sample = new double[6];

        ParticleMotionSampler.sampleInto(motion, new Random(42L), sample, 7.0, 8.0, 9.0);

        assertArrayEquals(new double[]{
                3.1858915204601534, 2.9315755481575264, -3.4430498040121242,
                0.0, 0.0, 0.0
        }, sample, 1.0e-12);
    }

    @Test void samplesCylinderConeAndDiscWithinTheirAuthoredBounds() {
        var dimensions = new Model.Vec3(2.0, 4.0, 6.0);
        double[] sample = new double[6];
        for (var shape : new Model.SpawnShape[]{
                Model.SpawnShape.CYLINDER, Model.SpawnShape.CONE, Model.SpawnShape.DISC}) {
            var motion = new Model.ParticleMotion(shape, dimensions,
                    Model.Vec3.ZERO, Model.Vec3.ZERO, Model.Vec3.ZERO, 0.0, 1L,
                    Model.DEFAULT_PARTICLE_TYPE_ID);
            var random = new Random(42L);
            int nonOriginSamples = 0;
            for (int i = 0; i < 128; i++) {
                ParticleMotionSampler.sampleInto(motion, random, sample);
                double radialX = sample[0] / (dimensions.x() * 0.5);
                double radialZ = sample[2] / (dimensions.z() * 0.5);
                double radius = Math.hypot(radialX, radialZ);
                assertTrue(Math.abs(sample[0]) <= dimensions.x() * 0.5 + 1.0e-12);
                assertTrue(Math.abs(sample[2]) <= dimensions.z() * 0.5 + 1.0e-12);
                switch (shape) {
                    case CYLINDER -> {
                        assertTrue(radius <= 1.0 + 1.0e-12);
                        assertTrue(Math.abs(sample[1]) <= dimensions.y() + 1.0e-12);
                    }
                    case CONE -> {
                        assertTrue(Math.abs(sample[1]) <= dimensions.y() * 0.5 + 1.0e-12);
                        assertTrue(radius <= (0.5 - sample[1] / dimensions.y()) + 1.0e-12);
                    }
                    case DISC -> assertEquals(0.0, sample[1], 0.0);
                    default -> throw new AssertionError("Unexpected shape: " + shape);
                }
                if (sample[0] != 0.0 || sample[1] != 0.0 || sample[2] != 0.0) nonOriginSamples++;
            }
            assertTrue(nonOriginSamples > 100,
                    shape + " should produce non-degenerate positions for seeded nonzero samples");
        }
    }
}
