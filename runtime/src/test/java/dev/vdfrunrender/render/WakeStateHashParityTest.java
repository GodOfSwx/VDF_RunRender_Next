package dev.vdfrunrender.render;

import dev.vdfrunrender.network.WakeStateProbeHelper;
import dev.vdfrunrender.runtime.WakeSequencePlayback;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WakeStateHashParityTest {

    @Test
    @DisplayName("Quantization handles precision, rounding, and rejects non-finite/out-of-range inputs")
    void testQuantization() {
        assertEquals(10000L, WakeStateProbeHelper.quantize(1.0));
        assertEquals(12345L, WakeStateProbeHelper.quantize(1.23454));
        assertEquals(12346L, WakeStateProbeHelper.quantize(1.23456));
        assertEquals(-25000L, WakeStateProbeHelper.quantize(-2.5));
        assertEquals(0L, WakeStateProbeHelper.quantize(0.00001));

        assertThrows(IllegalArgumentException.class, () -> WakeStateProbeHelper.quantize(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> WakeStateProbeHelper.quantize(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> WakeStateProbeHelper.quantize(Double.NEGATIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> WakeStateProbeHelper.quantize(1e15));
    }

    @Test
    @DisplayName("Extraction sorts domes strictly by birthSequenceId ascending (camera-independent)")
    void testExtractionSortsByBirthSequenceId() {
        var wake = new WakeSequencePlayback(1.0, 8, 1.0, 8, 20.0);
        wake.beginTick(0.0, 0.05);
        // Add segments creating domes
        wake.addSegment(0, 0, 0, 0, 0, 4, 0.0, 0.05);
        wake.endTick();

        wake.prepareSubtick(0.05);
        var canonical = WakeStateProbeHelper.extract(wake, 0.05);
        assertTrue(canonical.size() >= 3, "Expected at least 3 domes spawned");

        for (int i = 1; i < canonical.size(); i++) {
            assertTrue(canonical.get(i).birthSeq() > canonical.get(i - 1).birthSeq(),
                    "Domes must be strictly sorted by birthSeq ascending: " + canonical.get(i - 1).birthSeq() + " vs " + canonical.get(i).birthSeq());
        }
    }

    @Test
    @DisplayName("Camera look orientation (sortBackToFront) does NOT alter canonical hash")
    void testCameraOrientationDoesNotAlterCanonicalHash() {
        var wake = new WakeSequencePlayback(1.0, 8, 1.0, 8, 20.0);
        wake.beginTick(0.0, 0.05);
        wake.addSegment(0, 0, 0, 0, 0, 5, 0.0, 0.05);
        wake.endTick();

        wake.prepareSubtick(0.05);
        var hashInitial = WakeStateProbeHelper.computeStateHash(WakeStateProbeHelper.extract(wake, 0.05));

        // Camera in front looking back
        wake.sortBackToFront(new Vec3(0, 0, 10), new Vec3(0, 0, -1));
        var hashFront = WakeStateProbeHelper.computeStateHash(WakeStateProbeHelper.extract(wake, 0.05));

        // Camera behind looking forward
        wake.sortBackToFront(new Vec3(0, 0, -10), new Vec3(0, 0, 1));
        var hashBehind = WakeStateProbeHelper.computeStateHash(WakeStateProbeHelper.extract(wake, 0.05));

        // Camera to the side looking inward
        wake.sortBackToFront(new Vec3(10, 0, 2.5), new Vec3(-1, 0, 0));
        var hashSide = WakeStateProbeHelper.computeStateHash(WakeStateProbeHelper.extract(wake, 0.05));

        assertEquals(hashInitial, hashFront, "Front look camera must produce identical canonical hash");
        assertEquals(hashInitial, hashBehind, "Behind look camera must produce identical canonical hash");
        assertEquals(hashInitial, hashSide, "Side look camera must produce identical canonical hash");
    }

    @Test
    @DisplayName("Diff generator pinpoints exact mismatched field")
    void testDiffGeneratorPinpointsMismatchedField() {
        var domeA = new WakeStateProbeHelper.CanonicalDome(
                1L, 0.0, 1.0, 10.2000, 0.0f, 0.0f, 1.0f, 0.1, 0.05, 1.2, 2.0, 0.12f, 0.95f, 1.0f
        );
        var domeB = new WakeStateProbeHelper.CanonicalDome(
                1L, 0.0, 1.0, 10.2050, 0.0f, 0.0f, 1.0f, 0.1, 0.05, 1.2, 2.0, 0.12f, 0.95f, 1.0f
        );

        String diff = WakeStateProbeHelper.generateDiff(List.of(domeA), List.of(domeB));
        assertNotNull(diff);
        assertTrue(diff.contains("posZ"), "Diff must pinpoint posZ mismatch: " + diff);
        assertTrue(diff.contains("10.2000") || diff.contains("10.2"), "Diff must show dome A value: " + diff);
        assertTrue(diff.contains("10.2050") || diff.contains("10.205"), "Diff must show dome B value: " + diff);

        // Identical domes produce empty diff
        String noDiff = WakeStateProbeHelper.generateDiff(List.of(domeA), List.of(domeA));
        assertTrue(noDiff.isEmpty() || noDiff.contains("MATCH"), "Identical domes must show match: " + noDiff);
    }

    private static final class EmittedVertex {
        final float x, y, z;
        final float r, g, b, a;
        EmittedVertex(float x, float y, float z, float r, float g, float b, float a) {
            this.x = x; this.y = y; this.z = z;
            this.r = r; this.g = g; this.b = b; this.a = a;
        }
    }

    private static final class VertexCaptureConsumer implements com.mojang.blaze3d.vertex.VertexConsumer {
        final List<EmittedVertex> vertices = new ArrayList<>();
        private float curX, curY, curZ;
        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { curX = x; curY = y; curZ = z; return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(org.joml.Matrix4f pose, float x, float y, float z) { curX = x; curY = y; curZ = z; return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) {
            vertices.add(new EmittedVertex(curX, curY, curZ, r / 255f, g / 255f, b / 255f, a / 255f));
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(float r, float g, float b, float a) {
            vertices.add(new EmittedVertex(curX, curY, curZ, r, g, b, a));
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Oracle test: canonical scale and alpha match emitted vertex geometry and color for non-default configs")
    void testCanonicalScaleAlphaMatchesEmittedVertices() {
        double[][] configs = {
                // scaleRadius, scaleLength, bodyA, rimA, baseAlpha
                { 2.5, 3.5, 0.25, 0.85, 0.80 },
                { 0.8, 1.4, 0.08, 0.65, 0.90 }
        };

        var renderer = new QuadricDomeRenderer();
        var mesh = new dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer(8, 16);
        double meshLength = 2.0;
        double meshRc = 1.2;
        double meshEps = 1.0;
        double meshRimW = 0.4;

        for (var cfg : configs) {
            double scaleRadius = cfg[0];
            double scaleLength = cfg[1];
            float bodyA = (float) cfg[2];
            float rimA = (float) cfg[3];
            float baseAlpha = (float) cfg[4];

            mesh.generateMesh(meshRc, meshEps, meshLength, meshRimW, 8, 16, 1.0f, 1.0f, 1.0f, bodyA, rimA);

            var wake = new WakeSequencePlayback(1.0, 8, 1.0, 8, 20.0);
            wake.beginTick(0.0, 0.05);
            // Straight travel along +Z
            wake.addSegment(0, 0, 0, 0, 0, 1, 0.0, 0.05);
            wake.endTick();

            double queryTime = 0.05;
            wake.prepareSubtick(queryTime);

            var canonicalList = WakeStateProbeHelper.extract(wake, queryTime, scaleRadius, scaleLength, bodyA, rimA, baseAlpha);
            assertEquals(1, canonicalList.size(), "Expected 1 dome spawned");
            var dome = canonicalList.getFirst();

            // Render dome directly through QuadricDomeRenderer with zero camera translation
            var capture = new VertexCaptureConsumer();
            var identityView = new org.joml.Matrix4f().identity();
            wake.render(capture, renderer, mesh, Vec3.ZERO, identityView, scaleRadius, scaleLength, baseAlpha, false);

            assertFalse(capture.vertices.isEmpty(), "Renderer must emit vertices");

            // Verify canonical dynamic scale length matches physical rearward extension
            // Travel is +Z, rearward basis points in -Z.
            // Apex is at (ox, oy, oz). Rim base is at local z = meshLength * scaleLength rearward (-Z).
            double expectedRimZ = dome.z() - (meshLength * dome.scaleLength());
            double minObservedZ = capture.vertices.stream().mapToDouble(v -> v.z).min().orElseThrow();
            assertEquals(expectedRimZ, minObservedZ, 1e-4, "Min Z vertex must match dome apex minus (meshLength * scaleLength)");

            // Verify apex vertex position matches canonical apex position
            double maxObservedZ = capture.vertices.stream().mapToDouble(v -> v.z).max().orElseThrow();
            assertEquals(dome.z(), maxObservedZ, 1e-4, "Max Z vertex must match dome apex Z");

            // Verify apex vertex alpha matches canonical effBodyAlpha (within 8-bit precision)
            var apexVert = capture.vertices.stream().filter(v -> Math.abs(v.z - dome.z()) < 1e-4).findFirst().orElseThrow();
            float expectedApexAlpha = (Math.round(bodyA * 255.0f) / 255.0f) * (baseAlpha * (1.0f - (float)(dome.age() / 1.0)));
            assertEquals(expectedApexAlpha, apexVert.a, 2.0f / 255.0f, "Apex vertex alpha must match canonical effBodyAlpha");

            // Verify rim vertex alpha matches canonical effRimAlpha
            var rimVert = capture.vertices.stream().filter(v -> Math.abs(v.z - expectedRimZ) < 1e-4).findFirst().orElseThrow();
            float expectedRimAlpha = (Math.round(rimA * 255.0f) / 255.0f) * (baseAlpha * (1.0f - (float)(dome.age() / 1.0)));
            assertEquals(expectedRimAlpha, rimVert.a, 2.0f / 255.0f, "Rim vertex alpha must match canonical effRimAlpha");
        }
    }
}

