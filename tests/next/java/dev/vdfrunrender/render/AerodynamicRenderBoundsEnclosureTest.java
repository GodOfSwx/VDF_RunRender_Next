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

@DisplayName("Task 3: RenderBounds Visual Enclosure Tests")
class AerodynamicRenderBoundsEnclosureTest {

    private static class RecordedVertexConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }

        @Override
        public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Detached bow: RenderBounds strictly encloses apex and rearward base under visual scaling")
    void testRenderBoundsEnclosesScaledDetachedBow() {
        var snapshot = new AerodynamicSnapshot();
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.5;
        snapshot.regime = ShockRegime.DETACHED_BOW;
        snapshot.baseRadius = 0.5;
        snapshot.shockApexX = 10.0;
        snapshot.shockApexY = 20.0;
        snapshot.shockApexZ = 30.0;
        snapshot.shockDirX = 0.0f;
        snapshot.shockDirY = 0.0f;
        snapshot.shockDirZ = 1.0f;
        snapshot.shockDetachmentDelta = 0.2;
        snapshot.shockKappa = 2.0;
        snapshot.shockEccentricity = 1.2;

        snapshot.visualScaleRadius = 2.0;
        snapshot.visualScaleLength = 2.5;

        RenderBounds bounds = new RenderBounds();
        bounds.accumulateAerodynamicSnapshot(snapshot, 1.0f);

        assertFalse(bounds.isEmpty());

        double len = AttachedShockRenderer.computeDetachedBowLength(snapshot);
        double rb = AttachedShockRenderer.computeDetachedBowRadius(snapshot);

        // Apex is forward at Z = 30.0 + 0.2 = 30.2
        double apexZ = 30.2;
        // Base is rearward at Z = 30.2 - len
        double baseZ = apexZ - len;

        // Verify bounds enclose apex and base along Z
        assertTrue(bounds.maxZ() >= apexZ, "Bounds must enclose bow apex: maxZ=" + bounds.maxZ() + " >= apexZ=" + apexZ);
        assertTrue(bounds.minZ() <= baseZ, "Bounds must enclose bow base: minZ=" + bounds.minZ() + " <= baseZ=" + baseZ);

        // Verify transverse bounds enclose radius
        assertTrue(bounds.maxX() >= 10.0 + rb, "Bounds must enclose transverse radius X");
        assertTrue(bounds.minX() <= 10.0 - rb, "Bounds must enclose transverse radius X");
    }

    @Test
    @DisplayName("Conical shock: RenderBounds strictly encloses scaled shockwave cone")
    void testRenderBoundsEnclosesScaledConicalShock() {
        var snapshot = new AerodynamicSnapshot();
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.0;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.baseRadius = 0.4;
        snapshot.shockApexX = 0.0;
        snapshot.shockApexY = 0.0;
        snapshot.shockApexZ = 0.0;
        snapshot.shockDirX = 1.0f;
        snapshot.shockDirY = 0.0f;
        snapshot.shockDirZ = 0.0f;
        snapshot.shockWaveAngleBeta = Math.toRadians(35.0);

        snapshot.visualScaleRadius = 1.5;
        snapshot.visualScaleLength = 2.0;

        RenderBounds bounds = new RenderBounds();
        bounds.accumulateAerodynamicSnapshot(snapshot, 1.0f);

        assertFalse(bounds.isEmpty());

        double shockLen = AttachedShockRenderer.computeConicalShockLength(snapshot);
        double baseR = AttachedShockRenderer.computeConicalShockBaseRadius(snapshot);

        // Cone apex at X=0, points +X -> rearward base at X = -shockLen
        assertTrue(bounds.maxX() >= 0.0, "Bounds must enclose cone apex");
        assertTrue(bounds.minX() <= -shockLen, "Bounds must enclose rearward cone base");

        // Transverse bounds at Y and Z
        assertTrue(bounds.maxY() >= baseR, "Bounds must enclose opening radius Y");
        assertTrue(bounds.minY() <= -baseR, "Bounds must enclose opening radius Y");
    }

    @Test
    @DisplayName("P1 Regression: Codex counterexample (Rb=10, M=2, S_L=20, S_R=5, arbitrary orientation) - 100% of emitted vertices enclosed in RenderBounds")
    void testCodexCounterexampleBoundsEnclosure() {
        var snapshot = new AerodynamicSnapshot();
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.0;
        snapshot.regime = ShockRegime.DETACHED_BOW;
        snapshot.baseRadius = 10.0;
        snapshot.shockApexX = 100.0;
        snapshot.shockApexY = 50.0;
        snapshot.shockApexZ = 200.0;

        // Normalized arbitrary direction normalize(1, 2, 3)
        double len = Math.sqrt(1.0 + 4.0 + 9.0);
        snapshot.shockDirX = (float) (1.0 / len);
        snapshot.shockDirY = (float) (2.0 / len);
        snapshot.shockDirZ = (float) (3.0 / len);

        snapshot.shockDetachmentDelta = 0.5;
        snapshot.shockKappa = 1.0;
        snapshot.shockEccentricity = 1.1;

        snapshot.visualScaleRadius = 5.0;
        snapshot.visualScaleLength = 20.0;
        snapshot.stylePresetOrdinal = 0; // SUBTLE_REALISTIC
        snapshot.visualRimBrightness = 1.0f;
        snapshot.visualEdgeSharpness = 1.0f;

        RenderBounds bounds = new RenderBounds();
        bounds.accumulateAerodynamicSnapshot(snapshot, 1.0f);
        assertFalse(bounds.isEmpty(), "RenderBounds must not be empty");

        // Verify computed visual length is 400.0 (physLen = 20, sLength = 20)
        double physLen = AttachedShockRenderer.computeDetachedBowPhysicalLength(snapshot);
        double visLen = AttachedShockRenderer.computeDetachedBowLength(snapshot);
        assertEquals(20.0, physLen, 1e-6);
        assertEquals(400.0, visLen, 1e-6, "Visual length must be exactly physLen * scaleLength = 400.0m");

        // Render actual vertices using AttachedShockRenderer with camera at origin and identity view
        AttachedShockRenderer renderer = new AttachedShockRenderer();
        RecordedVertexConsumer consumer = new RecordedVertexConsumer();
        renderer.renderShock(consumer, snapshot, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.positions.isEmpty(), "Shock renderer must emit vertices");

        // Verify EVERY SINGLE emitted vertex is strictly enclosed in RenderBounds (with epsilon for float precision)
        double eps = 1e-3;
        for (float[] pos : consumer.positions) {
            double vx = pos[0];
            double vy = pos[1];
            double vz = pos[2];

            assertTrue(vx >= bounds.minX() - eps && vx <= bounds.maxX() + eps,
                    "Vertex X=" + vx + " must be inside bounds [" + bounds.minX() + ", " + bounds.maxX() + "]");
            assertTrue(vy >= bounds.minY() - eps && vy <= bounds.maxY() + eps,
                    "Vertex Y=" + vy + " must be inside bounds [" + bounds.minY() + ", " + bounds.maxY() + "]");
            assertTrue(vz >= bounds.minZ() - eps && vz <= bounds.maxZ() + eps,
                    "Vertex Z=" + vz + " must be inside bounds [" + bounds.minZ() + ", " + bounds.maxZ() + "]");
        }
    }
}
