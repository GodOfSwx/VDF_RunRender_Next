package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Task 3: Visual Scale Independence Tests")
class AerodynamicVisualScaleIndependenceTest {

    private static class RecordedVertexConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        void clear() {
            positions.clear();
            colors.clear();
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f}); return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { colors.add(new float[]{r, g, b, a}); return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static double computeMaxRadialExtent(List<float[]> positions) {
        double maxRho = 0.0;
        for (float[] p : positions) {
            double rho = Math.hypot(p[0], p[1]);
            if (rho > maxRho) maxRho = rho;
        }
        return maxRho;
    }

    private static double computeAxialExtent(List<float[]> positions) {
        float minZ = Float.MAX_VALUE;
        float maxZ = -Float.MAX_VALUE;
        for (float[] p : positions) {
            if (p[2] < minZ) minZ = p[2];
            if (p[2] > maxZ) maxZ = p[2];
        }
        return maxZ - minZ;
    }

    @Test
    @DisplayName("Detached bow: changing scale_radius must NOT scale axial length")
    void testDetachedBowRadiusScaleDoesNotAffectLength() {
        var snapshot = new AerodynamicSnapshot();
        snapshot.regime = ShockRegime.DETACHED_BOW;
        snapshot.baseRadius = 0.5;
        snapshot.visualScaleLength = 1.0;

        // With scale_radius = 1.0
        snapshot.visualScaleRadius = 1.0;
        double physLen = snapshot.baseRadius * 2.0; // 1.0m
        double len1 = AttachedShockRenderer.computeDetachedBowLength(snapshot);

        // With scale_radius = 3.0
        snapshot.visualScaleRadius = 3.0;
        double len2 = AttachedShockRenderer.computeDetachedBowLength(snapshot);

        assertEquals(physLen, len1, 1e-6);
        assertEquals(physLen, len2, 1e-6, "Scaling radius must NOT alter axial length");
    }

    @Test
    @DisplayName("Detached bow: changing scale_length must NOT scale transverse radius")
    void testDetachedBowLengthScaleDoesNotAffectRadius() {
        var snapshot = new AerodynamicSnapshot();
        snapshot.regime = ShockRegime.DETACHED_BOW;
        snapshot.baseRadius = 0.5;
        snapshot.visualScaleRadius = 1.0;

        // With scale_length = 1.0
        snapshot.visualScaleLength = 1.0;
        double rb1 = AttachedShockRenderer.computeDetachedBowRadius(snapshot);

        // With scale_length = 4.0
        snapshot.visualScaleLength = 4.0;
        double rb2 = AttachedShockRenderer.computeDetachedBowRadius(snapshot);

        assertEquals(0.5, rb1, 1e-6);
        assertEquals(0.5, rb2, 1e-6, "Scaling length must NOT alter transverse radius");
    }

    @Test
    @DisplayName("Conical shock: scale_radius and scale_length are strictly independent")
    void testConicalShockScaleIndependence() {
        var snapshot = new AerodynamicSnapshot();
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.baseRadius = 0.4;
        snapshot.mach = 2.0;
        snapshot.shockWaveAngleBeta = Math.toRadians(35.0);

        // Changing scale_radius from 1.0 to 3.0 does not change shockLen
        snapshot.visualScaleLength = 1.0;
        snapshot.visualScaleRadius = 1.0;
        double len1 = AttachedShockRenderer.computeConicalShockLength(snapshot);

        snapshot.visualScaleRadius = 3.0;
        double len2 = AttachedShockRenderer.computeConicalShockLength(snapshot);

        assertEquals(len1, len2, 1e-6, "Scaling radius must NOT alter conical shock length");

        // Changing scale_length from 1.0 to 3.0 does not change base opening radius
        snapshot.visualScaleRadius = 1.0;
        snapshot.visualScaleLength = 1.0;
        double r1 = AttachedShockRenderer.computeConicalShockBaseRadius(snapshot);

        snapshot.visualScaleLength = 3.0;
        double r2 = AttachedShockRenderer.computeConicalShockBaseRadius(snapshot);

        assertEquals(r1, r2, 1e-6, "Scaling length must NOT alter conical base opening radius");
    }

    @Test
    @DisplayName("Vertex Level: Detached bow real vertex radial and axial extents scale independently")
    void testDetachedBowVertexExtentsScaleIndependently() {
        var renderer = new AttachedShockRenderer();

        // Baseline: scale_radius = 1.0, scale_length = 1.0
        var snapBase = new AerodynamicSnapshot();
        snapBase.active = true;
        snapBase.projectileAlive = true;
        snapBase.regime = ShockRegime.DETACHED_BOW;
        snapBase.baseRadius = 0.5;
        snapBase.mach = 2.0;
        snapBase.shockDirX = 0.0f; snapBase.shockDirY = 0.0f; snapBase.shockDirZ = 1.0f;
        snapBase.shockApexX = 0.0; snapBase.shockApexY = 0.0; snapBase.shockApexZ = 0.0;
        snapBase.shockDetachmentDelta = 0.0;
        snapBase.visualScaleRadius = 1.0;
        snapBase.visualScaleLength = 1.0;

        var consBase = new RecordedVertexConsumer();
        renderer.renderShock(consBase, snapBase, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertFalse(consBase.positions.isEmpty());
        double baseRho = computeMaxRadialExtent(consBase.positions);
        double baseLen = computeAxialExtent(consBase.positions);

        // Test 1: Double radius (sRadius = 2.0, sLength = 1.0)
        var snapRadius2 = new AerodynamicSnapshot();
        snapRadius2.active = true;
        snapRadius2.projectileAlive = true;
        snapRadius2.regime = ShockRegime.DETACHED_BOW;
        snapRadius2.baseRadius = 0.5;
        snapRadius2.mach = 2.0;
        snapRadius2.shockDirX = 0.0f; snapRadius2.shockDirY = 0.0f; snapRadius2.shockDirZ = 1.0f;
        snapRadius2.shockApexX = 0.0; snapRadius2.shockApexY = 0.0; snapRadius2.shockApexZ = 0.0;
        snapRadius2.shockDetachmentDelta = 0.0;
        snapRadius2.visualScaleRadius = 2.0;
        snapRadius2.visualScaleLength = 1.0;

        var consRadius2 = new RecordedVertexConsumer();
        renderer.renderShock(consRadius2, snapRadius2, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        double r2Rho = computeMaxRadialExtent(consRadius2.positions);
        double r2Len = computeAxialExtent(consRadius2.positions);

        assertEquals(baseRho * 2.0, r2Rho, 1e-4, "Vertex radial extent must exactly double when scale_radius = 2.0");
        assertEquals(baseLen, r2Len, 1e-4, "Vertex axial length must remain unchanged when scale_radius = 2.0");

        // Test 2: Double length (sRadius = 1.0, sLength = 2.0)
        var snapLen2 = new AerodynamicSnapshot();
        snapLen2.active = true;
        snapLen2.projectileAlive = true;
        snapLen2.regime = ShockRegime.DETACHED_BOW;
        snapLen2.baseRadius = 0.5;
        snapLen2.mach = 2.0;
        snapLen2.shockDirX = 0.0f; snapLen2.shockDirY = 0.0f; snapLen2.shockDirZ = 1.0f;
        snapLen2.shockApexX = 0.0; snapLen2.shockApexY = 0.0; snapLen2.shockApexZ = 0.0;
        snapLen2.shockDetachmentDelta = 0.0;
        snapLen2.visualScaleRadius = 1.0;
        snapLen2.visualScaleLength = 2.0;

        var consLen2 = new RecordedVertexConsumer();
        renderer.renderShock(consLen2, snapLen2, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        double l2Rho = computeMaxRadialExtent(consLen2.positions);
        double l2Len = computeAxialExtent(consLen2.positions);

        assertEquals(baseRho, l2Rho, 1e-4, "Vertex radial extent must remain unchanged when scale_length = 2.0");
        assertEquals(baseLen * 2.0, l2Len, 1e-4, "Vertex axial length must exactly double when scale_length = 2.0");
    }

    @Test
    @DisplayName("Vertex Level: Crescent pulse real vertex radial and axial extents scale independently")
    void testCrescentPulseVertexExtentsScaleIndependently() {
        var renderer = new CrescentArcRenderer(8, 16);

        // Baseline: scale_radius = 1.0, scale_length = 1.0
        var snapBase = new AerodynamicSnapshot();
        snapBase.active = true;
        snapBase.projectileAlive = true;
        snapBase.activePulseCount = 1;
        snapBase.pulsePosX[0] = 0.0; snapBase.pulsePosY[0] = 0.0; snapBase.pulsePosZ[0] = 0.0;
        snapBase.pulseDirX[0] = 0.0f; snapBase.pulseDirY[0] = 0.0f; snapBase.pulseDirZ[0] = 1.0f;
        snapBase.pulseAge[0] = 0.1f; snapBase.pulseMaxLifetime[0] = 0.5f;
        snapBase.pulseBaseRadius[0] = 0.5f;
        snapBase.pulseMach[0] = 2.0f;
        snapBase.pulseShockRegime[0] = (byte) ShockRegime.ATTACHED_CONICAL.ordinal();
        snapBase.pulseCurvatureKappa[0] = 1.0f;
        snapBase.pulseEccentricity[0] = 1.0f;
        snapBase.visualScaleRadius = 1.0;
        snapBase.visualScaleLength = 1.0;

        var consBase = new RecordedVertexConsumer();
        renderer.renderPulses(consBase, snapBase, Vec3.ZERO, new Matrix4f(), 1.0f, false, false);
        assertFalse(consBase.positions.isEmpty());
        double baseRho = computeMaxRadialExtent(consBase.positions);
        double baseLen = computeAxialExtent(consBase.positions);

        // Test 1: Double radius (sRadius = 2.0, sLength = 1.0)
        var snapRadius2 = new AerodynamicSnapshot();
        snapRadius2.active = true;
        snapRadius2.projectileAlive = true;
        snapRadius2.activePulseCount = 1;
        snapRadius2.pulsePosX[0] = 0.0; snapRadius2.pulsePosY[0] = 0.0; snapRadius2.pulsePosZ[0] = 0.0;
        snapRadius2.pulseDirX[0] = 0.0f; snapRadius2.pulseDirY[0] = 0.0f; snapRadius2.pulseDirZ[0] = 1.0f;
        snapRadius2.pulseAge[0] = 0.1f; snapRadius2.pulseMaxLifetime[0] = 0.5f;
        snapRadius2.pulseBaseRadius[0] = 0.5f;
        snapRadius2.pulseMach[0] = 2.0f;
        snapRadius2.pulseShockRegime[0] = (byte) ShockRegime.ATTACHED_CONICAL.ordinal();
        snapRadius2.pulseCurvatureKappa[0] = 1.0f;
        snapRadius2.pulseEccentricity[0] = 1.0f;
        snapRadius2.visualScaleRadius = 2.0;
        snapRadius2.visualScaleLength = 1.0;

        var consRadius2 = new RecordedVertexConsumer();
        renderer.renderPulses(consRadius2, snapRadius2, Vec3.ZERO, new Matrix4f(), 1.0f, false, false);
        double r2Rho = computeMaxRadialExtent(consRadius2.positions);
        double r2Len = computeAxialExtent(consRadius2.positions);

        assertEquals(baseRho * 2.0, r2Rho, 1e-4, "Crescent pulse vertex radial extent must double when scale_radius = 2.0");
        assertEquals(baseLen, r2Len, 1e-4, "Crescent pulse vertex axial length must remain unchanged when scale_radius = 2.0");

        // Test 2: Double length (sRadius = 1.0, sLength = 2.0)
        var snapLen2 = new AerodynamicSnapshot();
        snapLen2.active = true;
        snapLen2.projectileAlive = true;
        snapLen2.activePulseCount = 1;
        snapLen2.pulsePosX[0] = 0.0; snapLen2.pulsePosY[0] = 0.0; snapLen2.pulsePosZ[0] = 0.0;
        snapLen2.pulseDirX[0] = 0.0f; snapLen2.pulseDirY[0] = 0.0f; snapLen2.pulseDirZ[0] = 1.0f;
        snapLen2.pulseAge[0] = 0.1f; snapLen2.pulseMaxLifetime[0] = 0.5f;
        snapLen2.pulseBaseRadius[0] = 0.5f;
        snapLen2.pulseMach[0] = 2.0f;
        snapLen2.pulseShockRegime[0] = (byte) ShockRegime.ATTACHED_CONICAL.ordinal();
        snapLen2.pulseCurvatureKappa[0] = 1.0f;
        snapLen2.pulseEccentricity[0] = 1.0f;
        snapLen2.visualScaleRadius = 1.0;
        snapLen2.visualScaleLength = 2.0;

        var consLen2 = new RecordedVertexConsumer();
        renderer.renderPulses(consLen2, snapLen2, Vec3.ZERO, new Matrix4f(), 1.0f, false, false);
        double l2Rho = computeMaxRadialExtent(consLen2.positions);
        double l2Len = computeAxialExtent(consLen2.positions);

        assertEquals(baseRho, l2Rho, 1e-4, "Crescent pulse vertex radial extent must remain unchanged when scale_length = 2.0");
        assertEquals(baseLen * 2.0, l2Len, 1e-4, "Crescent pulse vertex axial length must double when scale_length = 2.0");
    }

    @Test
    @DisplayName("Vertex Level: Attached conical shock real vertex radial and axial extents scale independently")
    void testAttachedConicalShockVertexExtentsScaleIndependently() {
        var renderer = new AttachedShockRenderer();

        // Baseline: scale_radius = 1.0, scale_length = 1.0
        var snapBase = new AerodynamicSnapshot();
        snapBase.active = true;
        snapBase.projectileAlive = true;
        snapBase.regime = ShockRegime.ATTACHED_CONICAL;
        snapBase.baseRadius = 0.4;
        snapBase.mach = 2.0;
        snapBase.shockWaveAngleBeta = Math.toRadians(35.0);
        snapBase.shockDirX = 0.0f; snapBase.shockDirY = 0.0f; snapBase.shockDirZ = 1.0f;
        snapBase.shockApexX = 0.0; snapBase.shockApexY = 0.0; snapBase.shockApexZ = 0.0;
        snapBase.visualScaleRadius = 1.0;
        snapBase.visualScaleLength = 1.0;

        var consBase = new RecordedVertexConsumer();
        renderer.renderShock(consBase, snapBase, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertFalse(consBase.positions.isEmpty());
        double baseRho = computeMaxRadialExtent(consBase.positions);
        double baseLen = computeAxialExtent(consBase.positions);

        // Double radius
        var snapRadius2 = new AerodynamicSnapshot();
        snapRadius2.active = true;
        snapRadius2.projectileAlive = true;
        snapRadius2.regime = ShockRegime.ATTACHED_CONICAL;
        snapRadius2.baseRadius = 0.4;
        snapRadius2.mach = 2.0;
        snapRadius2.shockWaveAngleBeta = Math.toRadians(35.0);
        snapRadius2.shockDirX = 0.0f; snapRadius2.shockDirY = 0.0f; snapRadius2.shockDirZ = 1.0f;
        snapRadius2.shockApexX = 0.0; snapRadius2.shockApexY = 0.0; snapRadius2.shockApexZ = 0.0;
        snapRadius2.visualScaleRadius = 2.0;
        snapRadius2.visualScaleLength = 1.0;

        var consRadius2 = new RecordedVertexConsumer();
        renderer.renderShock(consRadius2, snapRadius2, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        double r2Rho = computeMaxRadialExtent(consRadius2.positions);
        double r2Len = computeAxialExtent(consRadius2.positions);

        assertEquals(baseRho * 2.0, r2Rho, 1e-4, "Conical vertex radial extent must double when scale_radius = 2.0");
        assertEquals(baseLen, r2Len, 1e-4, "Conical vertex axial length must remain unchanged when scale_radius = 2.0");

        // Double length
        var snapLen2 = new AerodynamicSnapshot();
        snapLen2.active = true;
        snapLen2.projectileAlive = true;
        snapLen2.regime = ShockRegime.ATTACHED_CONICAL;
        snapLen2.baseRadius = 0.4;
        snapLen2.mach = 2.0;
        snapLen2.shockWaveAngleBeta = Math.toRadians(35.0);
        snapLen2.shockDirX = 0.0f; snapLen2.shockDirY = 0.0f; snapLen2.shockDirZ = 1.0f;
        snapLen2.shockApexX = 0.0; snapLen2.shockApexY = 0.0; snapLen2.shockApexZ = 0.0;
        snapLen2.visualScaleRadius = 1.0;
        snapLen2.visualScaleLength = 2.0;

        var consLen2 = new RecordedVertexConsumer();
        renderer.renderShock(consLen2, snapLen2, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        double l2Rho = computeMaxRadialExtent(consLen2.positions);
        double l2Len = computeAxialExtent(consLen2.positions);

        assertEquals(baseRho, l2Rho, 1e-4, "Conical vertex radial extent must remain unchanged when scale_length = 2.0");
        assertEquals(baseLen * 2.0, l2Len, 1e-4, "Conical vertex axial length must double when scale_length = 2.0");
    }
}
