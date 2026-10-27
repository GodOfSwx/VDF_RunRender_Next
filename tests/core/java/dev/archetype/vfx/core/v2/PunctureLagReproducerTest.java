package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import org.junit.jupiter.api.Test;

public class PunctureLagReproducerTest {
    @Test
    void testPunctureLag() {
        V2ClothInstance instance = new V2ClothInstance(2048, 4096);
        instance.initGrid(14, 14, 2.8, 2.8, 1.2, true);
        instance.solver.stretchCompliance = 0.0;
        instance.solver.bendCompliance = 0.02;
        instance.solver.damping = 1.2;
        instance.solver.drag = 0.8;
        instance.solver.lift = 0.3;
        instance.solver.iterations = 16;
        instance.solver.gravX = 0;
        instance.solver.gravY = -9.81;
        instance.solver.gravZ = 0;
        instance.solver.tearStrain = 2.5;

        instance.addCollider(V2ContinuousCollider.sphere(0.3, -1.4, 0.2, 0.6, 0.4, 0.0));

        // Warm up 10 steps
        for (int i = 0; i < 10; i++) {
            instance.step(0.05);
        }

        System.out.println("Before puncture: vertices=" + instance.mesh.vertexCount + ", faces=" + instance.mesh.faceCount + ", constraints=" + instance.solver.getConstraintCount());

        long t0 = System.nanoTime();
        var cutter = new BallisticPunctureCutter(0.2, -1.4, 0.0, 0.0, 0.0, 1.0, 0.25, 0.6);
        int mods = instance.puncture(cutter);
        long tPuncture = System.nanoTime() - t0;
        org.junit.jupiter.api.Assertions.assertTrue(tPuncture < 200_000_000L, "Puncture cut operation must be fast (< 200ms)");

        // Now profile each phase of step and assert no freeze spikes
        for (int i = 0; i < 15; i++) {
            long p0 = System.nanoTime();
            instance.rebuildConstraintsIfNeeded();
            long tRebuild = System.nanoTime() - p0;

            long p1 = System.nanoTime();
            instance.solver.substepPredict(0.05 / 3.0);
            long tPredict = System.nanoTime() - p1;

            long p2 = System.nanoTime();
            instance.solver.resetLambdas();
            for (int it = 0; it < instance.solver.iterations; it++) {
                instance.solver.solveConstraintsIteration(0, 0);
            }
            long tSolve = System.nanoTime() - p2;

            long p3 = System.nanoTime();
            instance.solver.substepResolveCollisions(0.05 / 3.0, 0, 1.0 / 3.0);
            long tCol = System.nanoTime() - p3;

            long p4 = System.nanoTime();
            instance.solver.substepUpdateVelocities(0.05 / 3.0);
            long tVel = System.nanoTime() - p4;

            long p5 = System.nanoTime();
            instance.updateRenderBuffer();
            long tRender = System.nanoTime() - p5;

            org.junit.jupiter.api.Assertions.assertTrue(tCol < 150_000_000L,
                    "Substep collision resolution must not freeze frame (< 150ms), got " + (tCol / 1e6) + " ms at step " + i);
        }
    }
}
