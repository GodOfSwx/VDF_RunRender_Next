package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.StiffnessTensor;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BranchingCosseratRodTest {

    @Test
    void testBranchingRodJunctionBendRestoration() {
        BranchingCosseratRod rod = new BranchingCosseratRod(8, 8);
        // Trunk: n0 -> n1
        int n0 = rod.addNode(0, 0, 0, 1.0, true);
        int n1 = rod.addNode(0, -1, 0, 1.0, false);
        // Fork branches: n1 -> n2 (left) and n1 -> n3 (right)
        int n2 = rod.addNode(-0.5, -2.0, 0, 1.0, false);
        int n3 = rod.addNode(0.5, -2.0, 0, 1.0, false);

        int s0 = rod.addSegment(n0, n1, 0.05);
        int s1 = rod.addSegment(n1, n2, 0.05);
        int s2 = rod.addSegment(n1, n3, 0.05);

        int j1 = rod.addJunction(s0, s1);
        int j2 = rod.addJunction(s0, s2);
        assertTrue(j1 != BranchingCosseratRod.NULL_INDEX);
        assertTrue(j2 != BranchingCosseratRod.NULL_INDEX);

        double restAngle1 = rod.junctionRestAngle[j1];

        // Displace n2 severely to deform junction angle
        rod.posX[n2] = -2.0;
        rod.bendCompliance = 0.0001; // Stiff elasticity
        rod.gravY = 0; // Disable gravity to test pure elasticity

        for (int i = 0; i < 15; i++) {
            rod.step(0.016);
        }

        // Verify angle relaxed back towards rest angle
        double currentAngle = Math.acos(
                ((rod.posX[n0] - rod.posX[n1]) * (rod.posX[n2] - rod.posX[n1]) +
                 (rod.posY[n0] - rod.posY[n1]) * (rod.posY[n2] - rod.posY[n1])) /
                (rod.distance(n0, n1) * rod.distance(n1, n2)));

        assertEquals(restAngle1, currentAngle, 0.15, "Branch bend elasticity must restore rest angle");
    }

    @Test
    void testDynamicStrainRupture() {
        BranchingCosseratRod rod = new BranchingCosseratRod(4, 4);
        int n0 = rod.addNode(0, 0, 0, 1.0, true);
        int n1 = rod.addNode(0, -1, 0, 1.0, false);
        int s0 = rod.addSegment(n0, n1, 0.05);

        rod.tearStrain = 0.5; // Rupture at 50% strain

        // Forcefully displace n1 to cause 200% strain
        rod.posY[n1] = -3.0;

        rod.step(0.016);

        assertFalse(rod.segActive[s0], "Overstrained segment must rupture");
    }

    @Test
    void testSweptBladeSlicingBranch() {
        BranchingCosseratRod rod = new BranchingCosseratRod(4, 4);
        int n0 = rod.addNode(0, 0, 0, 1.0, true);
        int n1 = rod.addNode(0, -2, 0, 1.0, false);
        int s0 = rod.addSegment(n0, n1, 0.05);

        // Blade sweeps through y = -1.0 from front to back
        SweptBladeCutter blade = new SweptBladeCutter(-1.0, -1.0, 0.5, 1.0, -1.0, 0.5);
        blade.updateBlade(-1.0, -1.0, -0.5, 1.0, -1.0, -0.5);

        int cutCount = rod.cut(blade);
        assertEquals(1, cutCount, "Blade sweep must sever intersected rod segment");
        assertFalse(rod.segActive[s0]);

        // Step simulation: severed n1 must drop freely under gravity
        for (int i = 0; i < 30; i++) {
            rod.step(0.016);
        }

        assertEquals(0.0, rod.posY[n0], 1e-6, "Pinned root stays anchored");
        assertTrue(rod.posY[n1] < -2.5, "Severed child node must fall freely under gravity");
    }

    @Test
    void testCollisionWithCapsule() {
        BranchingCosseratRod rod = new BranchingCosseratRod(4, 4);
        int n0 = rod.addNode(0, 0, 0, 1.0, true);
        int n1 = rod.addNode(0, -1.5, 0, 1.0, false);
        rod.addSegment(n0, n1, 0.05);

        // Horizontal capsule collider at y = -1.0, z = 0 with radius 0.3
        V2ContinuousCollider capsule = V2ContinuousCollider.capsule(-1.0, -1.0, 0.0, 1.0, -1.0, 0.0, 0.3, 0.2, 0.0);
        rod.addCollider(capsule);

        for (int i = 0; i < 20; i++) {
            rod.step(0.016);
        }

        // Node n1 must not penetrate inside capsule
        double dy = rod.posY[n1] - (-1.0);
        double dz = rod.posZ[n1];
        double dist = Math.sqrt(dy * dy + dz * dz);
        assertTrue(dist >= 0.28, "Rod node must not penetrate collider radius");
    }

    @Test
    void testBranchingRodAnisotropicStiffnessTensor() {
        // Setup two identical branched structures:
        // Trunk: n0(pinned) -> n1. Branch: n1 -> n2.
        // Rest state lies entirely in XY plane (Z = 0).
        // Rod A: stiff out-of-plane (B2 = 100000.0), compliant in-plane (B1 = 50.0)
        BranchingCosseratRod rodA = new BranchingCosseratRod(4, 4);
        int a0 = rodA.addNode(0, 0, 0, 1.0, true);
        int a1 = rodA.addNode(0, -1, 0, 1.0, false);
        int a2 = rodA.addNode(-0.5, -2, 0, 1.0, false);
        int sa0 = rodA.addSegment(a0, a1, 0.05);
        int sa1 = rodA.addSegment(a1, a2, 0.05);
        StiffnessTensor tensorA = new StiffnessTensor(50.0, 0, 0, 100000.0, 0, 50000.0);
        rodA.addJunction(sa0, sa1, tensorA);
        rodA.materialFrames.pin(sa0,true); // Welded orientation anchor, rather than a point pin.
        rodA.gravY = 0;
        rodA.damping = 12.0;

        // Rod B: compliant out-of-plane (B2 = 20.0), compliant in-plane (B1 = 50.0)
        BranchingCosseratRod rodB = new BranchingCosseratRod(4, 4);
        int b0 = rodB.addNode(0, 0, 0, 1.0, true);
        int b1 = rodB.addNode(0, -1, 0, 1.0, false);
        int b2 = rodB.addNode(-0.5, -2, 0, 1.0, false);
        int sb0 = rodB.addSegment(b0, b1, 0.05);
        int sb1 = rodB.addSegment(b1, b2, 0.05);
        StiffnessTensor tensorB = new StiffnessTensor(50.0, 0, 0, 20.0, 0, 20.0);
        rodB.addJunction(sb0, sb1, tensorB);
        rodB.materialFrames.pin(sb0,true);
        rodB.gravY = 0;
        rodB.damping = 12.0;

        // Severe out-of-plane displacement on child node
        rodA.posZ[a2] = 1.0;
        rodB.posZ[b2] = 1.0;

        for (int i = 0; i < 20; i++) {
            rodA.step(0.016);
            rodB.step(0.016);
        }

        // Rod A with stiff out-of-plane tensor must restore towards Z = 0 much more effectively than Rod B
        double deflA = Math.abs(rodA.posZ[a2]);
        double deflB = Math.abs(rodB.posZ[b2]);

        assertTrue(deflA < 0.20, "Stiff out-of-plane tensor must restore out-of-plane deflection, got: " + deflA);
        assertTrue(deflB > deflA * 2.0, "Compliant out-of-plane tensor should retain much more deflection than stiff tensor: B=" + deflB + " vs A=" + deflA);
    }

    @Test
    void testBranchingRodCoupledTensorStability() {
        BranchingCosseratRod rod = new BranchingCosseratRod(6, 6);
        int n0 = rod.addNode(0, 0, 0, 1.0, true);
        int n1 = rod.addNode(0, -1, 0, 1.0, false);
        int n2 = rod.addNode(0.5, -2, 0, 1.0, false);
        int s0 = rod.addSegment(n0, n1, 0.05);
        int s1 = rod.addSegment(n1, n2, 0.05);

        // Tensor with cross-coupling terms (symmetric positive-definite)
        StiffnessTensor tensor = new StiffnessTensor(5000.0, 500.0, 200.0, 6000.0, 300.0, 7000.0);
        int j = rod.addJunction(s0, s1, tensor);
        assertTrue(j != BranchingCosseratRod.NULL_INDEX);

        // Perturb all 3 axes
        rod.posX[n2] += 0.3;
        rod.posY[n2] -= 0.2;
        rod.posZ[n2] += 0.4;

        for (int i = 0; i < 30; i++) {
            rod.step(0.016);
        }

        // Must remain stable and finite
        assertTrue(Double.isFinite(rod.posX[n2]));
        assertTrue(Double.isFinite(rod.posY[n2]));
        assertTrue(Double.isFinite(rod.posZ[n2]));
        assertTrue(Double.isFinite(rod.velX[n2]));
    }
}
