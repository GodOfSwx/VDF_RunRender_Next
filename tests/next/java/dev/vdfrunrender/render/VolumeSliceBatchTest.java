package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VolumeDensity;
import dev.archetype.vfx.core.VolumeOptics;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VolumeSliceBatchTest {
    @Test
    void productionDensityAndOpticsUseTheCoreSampleAndWorldSegment() {
        VolumeSliceInput input = input(99, "c", Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                0.5, 0.2, 0, 1, 0.5, 0.25, 1, 499, 7,
                0, 0, -3, 1, 1, 1);
        VolumeSliceBatch batch = new VolumeSliceBatch();
        VolumeSlicePayload payload = batch.prepare(new VolumeSliceInput[]{input}, 1, camera(identityView(), perspective(90, 1, 0.1f, 100)));

        assertTrue(payload.valid(), payload.diagnostic());
        assertEquals(8, payload.layerCount());
        assertTrue(batch.actualDensityEvaluations() > 0);
        assertTrue(batch.actualDensityEvaluations() <= batch.plannedDensityEvaluations());
        assertTrue(payload.actualIssuedVertices() > 0);

        // O7's independent seed fixture for component hash 99, visit 7 and seed 499.
        double rho = VolumeDensity.sampleDensity(Model.VolumeFieldShape.SPHERE,
                0, 0, 0.875, 1, 2, 0, 1, 0.15, 0.15, 2,
                60.76909028173438, 82.35320024749387, 171.9700535242977);
        double[] expected = new double[4];
        VolumeOptics.integrateRgb(0.5 * rho, 0.2 * rho * 0.5, 0.2 * rho * 0.25,
                0.2 * rho, 0.25, expected, 0);

        int found = -1;
        int start = payload.layerStart(0);
        for (int vertex = start; vertex < start + payload.layerVertexCount(0); vertex++) {
            if (Math.abs(payload.vertexX(vertex)) < 1e-12 && Math.abs(payload.vertexY(vertex)) < 1e-12) {
                found = vertex;
                break;
            }
        }
        assertTrue(found >= 0, "the central node in the first depth slab must be retained");
        assertEquals(expected[0], payload.transmittance(found), 1e-13);
        assertEquals(expected[1], payload.emissionR(found), 1e-13);
        assertEquals(expected[2], payload.emissionG(found), 1e-13);
        assertEquals(expected[3], payload.emissionB(found), 1e-13);
    }

    @Test
    void mixedRowsBuildOneExactUnionLatticeAndRemainCanonicalWhenInputOrderChanges() {
        VolumeSliceInput sphere = input(1, "sphere", Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                0.25, 0.1, 0, 1, 1, 0.25, 0.5, 33, 4, 0, 0, -3, 1, 1, 1);
        VolumeSliceInput cylinder = input(2, "cylinder", Model.VolumeFieldShape.CYLINDER, 1, 2, 10, 12,
                0.4, 0.15, 0.25, 0.8, 0.2, 0.75, 0.4, 44, 9, 0, 0, -3, 1, 1, 1);
        var camera = camera(identityView(), perspective(90, 1, 0.1f, 100));
        var firstBatch = new VolumeSliceBatch();
        var first = firstBatch.prepare(new VolumeSliceInput[]{sphere, cylinder}, 2, camera);
        var secondBatch = new VolumeSliceBatch();
        var second = secondBatch.prepare(new VolumeSliceInput[]{cylinder, sphere}, 2, camera);

        assertTrue(first.valid(), first.diagnostic());
        assertTrue(second.valid(), second.diagnostic());
        // Rectangles share endpoints and their midpoint; 8/10 facets create 17 nodes on each axis.
        // The 8/12 depth partitions share five nodes, producing 16 common layers.
        assertEquals(16, first.layerCount());
        assertEquals(17L * 17L * 16L * 2L, firstBatch.plannedDensityEvaluations());
        assertTrue(firstBatch.actualDensityEvaluations() > 0);
        assertTrue(firstBatch.actualDensityEvaluations() <= firstBatch.plannedDensityEvaluations());
        assertEquals(first.actualIssuedVertices(), first.vertexCount() * 2L);
        assertEquals(first.actualIssuedVertices(), second.actualIssuedVertices());
        assertEquals(first.vertexCount(), second.vertexCount());
        for (int i = 0; i < first.vertexCount(); i++) {
            assertEquals(first.vertexX(i), second.vertexX(i));
            assertEquals(first.vertexY(i), second.vertexY(i));
            assertEquals(first.vertexZ(i), second.vertexZ(i));
            assertEquals(first.transmittance(i), second.transmittance(i));
            assertEquals(first.emissionR(i), second.emissionR(i));
            assertEquals(first.emissionG(i), second.emissionG(i));
            assertEquals(first.emissionB(i), second.emissionB(i));
        }

        double[] offsetsA = new double[3];
        double[] offsetsB = new double[3];
        VolumeDensity.computeOffsets(VolumeDensity.deriveSeed("sphere".hashCode(), 4, 33), offsetsA, 0);
        VolumeDensity.computeOffsets(VolumeDensity.deriveSeed("cylinder".hashCode(), 9, 44), offsetsB, 0);
        double rhoA = VolumeDensity.sampleDensity(Model.VolumeFieldShape.SPHERE,
                0, 0, 11.0 / 12.0, 1, 2, 0, 1, 0.15, 0.15, 2,
                offsetsA[0], offsetsA[1], offsetsA[2]);
        double rhoB = VolumeDensity.sampleDensity(Model.VolumeFieldShape.CYLINDER,
                0, 0, 11.0 / 12.0, 1, 2, 0.25, 0.8, 0.15, 0.15, 2,
                offsetsB[0], offsetsB[1], offsetsB[2]);
        double sigma = 0.25 * rhoA + 0.4 * rhoB;
        double jR = 0.1 * rhoA + 0.15 * rhoB * 0.2;
        double jG = 0.1 * rhoA * 0.25 + 0.15 * rhoB * 0.75;
        double jB = 0.1 * rhoA * 0.5 + 0.15 * rhoB * 0.4;
        double tau = sigma / 6.0;
        double transmittance = StrictMath.exp(-tau);
        double emissionScale = (1.0 / 6.0) * (-StrictMath.expm1(-tau) / tau);
        int center = -1;
        for (int vertex = first.layerStart(0); vertex < first.layerStart(0) + first.layerVertexCount(0); vertex++) {
            if (Math.abs(first.vertexX(vertex)) < 1e-12 && Math.abs(first.vertexY(vertex)) < 1e-12) {
                center = vertex;
                break;
            }
        }
        assertTrue(center >= 0, "the overlap node in the first common slab must be retained");
        assertEquals(transmittance, first.transmittance(center), 1e-13);
        assertEquals(jR * emissionScale, first.emissionR(center), 1e-13);
        assertEquals(jG * emissionScale, first.emissionG(center), 1e-13);
        assertEquals(jB * emissionScale, first.emissionB(center), 1e-13);
    }

    @Test
    void worldLengthUsesViewDepthAndSubmissionIsFarToNearWithBothPassesPerLayer() {
        VolumeSliceInput input = input(7, "wide", Model.VolumeFieldShape.SPHERE, 10, 20, 8, 8,
                0.5, 0.2, 0, 1, 1, 1, 1, 101, 3, 0, 0, -4, 1, 1, 1);
        var projection = perspective(120, 1, 0.1f, 100);
        var batch = new VolumeSliceBatch();
        var payload = batch.prepare(new VolumeSliceInput[]{input}, 1, camera(identityView(), projection));

        assertTrue(payload.valid(), payload.diagnostic());
        assertEquals(8, payload.layerCount());
        // Derive the near plane and edge-ray cosine from the actual float projection matrix.
        double near = projection.m32() / (projection.m22() + projection.m23());
        double deltaDepth = (14.0 - near) / 8.0;
        double firstDepth = near + deltaDepth * 0.5;
        double horizontalSlope = 1.0 / projection.m00();
        double cosine = 1.0 / Math.sqrt(1.0 + horizontalSlope * horizontalSlope);
        double worldLength = deltaDepth / cosine;
        double localX = -horizontalSlope * firstDepth;
        double localZ = 4.0 - firstDepth;
        double[] offsets = new double[3];
        long seed = VolumeDensity.deriveSeed("wide".hashCode(), 3, 101);
        VolumeDensity.computeOffsets(seed, offsets, 0);
        double rho = VolumeDensity.sampleDensity(Model.VolumeFieldShape.SPHERE,
                localX, 0, localZ, 10, 20, 0, 1, 0.15, 0.15, 2,
                offsets[0], offsets[1], offsets[2]);
        double[] expected = new double[4];
        VolumeOptics.integrateRgb(0.5 * rho, 0.2 * rho, 0.2 * rho, 0.2 * rho,
                worldLength, expected, 0);

        int edgeCenter = -1;
        int start = payload.layerStart(0);
        for (int vertex = start; vertex < start + payload.layerVertexCount(0); vertex++) {
            if (Math.abs(payload.vertexX(vertex) + 1.0) < 1e-6 && Math.abs(payload.vertexY(vertex)) < 1e-6) {
                edgeCenter = vertex;
                break;
            }
        }
        assertTrue(edgeCenter >= 0, "near crossing uses the full clipped viewport");
        assertEquals(expected[0], payload.transmittance(edgeCenter), 1e-9,
                "ray cosine 0.5 makes world segment length twice delta view depth");
        assertEquals(expected[1], payload.emissionR(edgeCenter), 1e-9);

        long[] cursor = {0};
        int[] expectedLayer = {payload.layerCount() - 1};
        int[] expectedPass = {0};
        int[] inPass = {0};
        long submitted = batch.submit((layer, pass, x, y, z, r, g, b, alpha) -> {
            assertEquals(expectedLayer[0], layer);
            assertEquals(expectedPass[0] == 0 ? VolumeSliceBatch.Pass.ATTENUATION : VolumeSliceBatch.Pass.EMISSION, pass);
            assertTrue(Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z));
            inPass[0]++;
            cursor[0]++;
            int count = payload.layerVertexCount(expectedLayer[0]);
            if (inPass[0] == count) {
                inPass[0] = 0;
                if (expectedPass[0] == 0) {
                    expectedPass[0] = 1;
                } else {
                    expectedPass[0] = 0;
                    expectedLayer[0]--;
                }
            }
        });
        assertEquals(payload.actualIssuedVertices(), submitted);
        assertEquals(payload.actualIssuedVertices(), cursor[0]);
        assertEquals(-1, expectedLayer[0]);
    }

    @Test
    void nearInsideUsesConservativeViewportFarCullsAndAtomicDensityBudgetClearsOldPayload() {
        var camera = camera(identityView(), perspective(90, 1, 0.1f, 10));
        VolumeSliceBatch batch = new VolumeSliceBatch();
        VolumeSliceInput near = input(1, "near", Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                0.5, 0.2, 0, 1, 1, 1, 1, 5, 1, 0, 0, -0.1, 1, 1, 1);
        VolumeSlicePayload payload = batch.prepare(new VolumeSliceInput[]{near}, 1, camera);
        assertTrue(payload.valid(), payload.diagnostic());
        assertEquals(8, payload.layerCount());
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < payload.vertexCount(); i++) {
            minX = Math.min(minX, payload.vertexX(i)); maxX = Math.max(maxX, payload.vertexX(i));
            minY = Math.min(minY, payload.vertexY(i)); maxY = Math.max(maxY, payload.vertexY(i));
        }
        assertTrue(minX < -0.99 && maxX > 0.99);
        assertTrue(minY < -0.99 && maxY > 0.99);

        VolumeSliceInput behindFar = input(2, "far", Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                0.5, 0.2, 0, 1, 1, 1, 1, 8, 1, 0, 0, -20, 1, 1, 1);
        payload = batch.prepare(new VolumeSliceInput[]{behindFar}, 1, camera);
        assertTrue(payload.valid(), payload.diagnostic());
        assertEquals(0, payload.layerCount());
        assertEquals(0L, payload.actualIssuedVertices());

        VolumeSliceInput[] tooManyWork = new VolumeSliceInput[4];
        for (int i = 0; i < tooManyWork.length; i++) {
            tooManyWork[i] = input(i + 10, "budget-" + i, Model.VolumeFieldShape.SPHERE, 1, 2, 64, 64,
                    0.5, 0.2, 0, 1, 1, 1, 1, i + 10, 2, 0, 0, -3, 1, 1, 1);
        }
        payload = batch.prepare(tooManyWork, tooManyWork.length, camera);
        assertFalse(payload.valid());
        assertEquals(VolumeSlicePayload.Diagnostic.DENSITY_WORK_BUDGET, payload.diagnosticCode());
        assertEquals(0, payload.layerCount());
        assertEquals(0, payload.vertexCount());
        assertEquals(0L, payload.actualIssuedVertices());
        assertEquals(0L, batch.actualDensityEvaluations(), "budget rejection precedes density sampling");
    }

    @Test
    void visibilityClassificationCullsBeforeVisibleRowBudgetWithoutChangingPublishedPayload() {
        var camera = camera(identityView(), perspective(90, 1, 0.1f, 100));
        var batch = new VolumeSliceBatch();
        var visible = input(1, "visible", Model.VolumeFieldShape.SPHERE, 0.5, 1, 8, 8,
                0.5, 0.2, 0, 1, 1, 0.5, 0.25, 51, 2, 0, 0, -5, 1, 1, 1);
        var payload = batch.prepare(new VolumeSliceInput[]{visible}, 1, camera);
        assertTrue(payload.valid(), payload.diagnostic());
        int oldVertexCount = payload.vertexCount();
        int oldLayerCount = payload.layerCount();
        long oldIssuedVertices = payload.actualIssuedVertices();
        double oldX = payload.vertexX(0);
        double oldTransmittance = payload.transmittance(0);

        var geometry = new Model.VolumeFieldGeometry(
                Model.VolumeFieldShape.SPHERE, 0.5, 1, 8, 8, 2.0, 0.5, 0.2, 0);
        var reusable = new VolumeSliceInput();
        for (int i = 0; i < 5; i++) {
            reusable.capture(10 + i, "offscreen-" + i, geometry,
                    1, 1, 0.5, 0.25, 60 + i, 3,
                    100 + i, 0, -5, null, 0, 1, 1, 1);
            assertEquals(VolumeSliceBatch.Visibility.OUTSIDE_VIEW, batch.classify(reusable, camera));
            assertEquals(VolumeSlicePayload.Diagnostic.NONE, batch.classificationDiagnosticCode());
            assertNull(batch.classificationDiagnostic());
        }

        reusable.capture(20, "visible-again", geometry,
                1, 1, 0.5, 0.25, 70, 4,
                0, 0, -5, null, 0, 1, 1, 1);
        assertEquals(VolumeSliceBatch.Visibility.VISIBLE, batch.classify(reusable, camera));
        assertEquals(VolumeSlicePayload.Diagnostic.NONE, batch.classificationDiagnosticCode());

        reusable.capture(21, "unsupported", new Model.VolumeFieldGeometry(
                        Model.VolumeFieldShape.CONE, 0.5, 1, 8, 8, 2.0, 0.5, 0.2, 0),
                1, 1, 0.5, 0.25, 71, 4,
                0, 0, -5, null, 0, 1, 1, 1);
        assertEquals(VolumeSliceBatch.Visibility.INVALID, batch.classify(reusable, camera));
        assertEquals(VolumeSlicePayload.Diagnostic.SUBSET_REJECTED, batch.classificationDiagnosticCode());
        assertNotNull(batch.classificationDiagnostic());

        assertTrue(payload.valid(), "classification must not invalidate the previously published payload");
        assertEquals(oldVertexCount, payload.vertexCount());
        assertEquals(oldLayerCount, payload.layerCount());
        assertEquals(oldIssuedVertices, payload.actualIssuedVertices());
        assertEquals(oldX, payload.vertexX(0));
        assertEquals(oldTransmittance, payload.transmittance(0));
    }

    @Test
    void actualViewTranslationOffCenterProjectionAndLargeWorldOffsetsAreRetained() {
        Matrix4f projection = perspective(80, 1.3f, 0.1f, 100)
                .m20(0.13f).m21(-0.07f).m10(0.03f);
        Matrix4f view = new Matrix4f().translation(1.0f, 0.25f, -0.1f);
        double cameraX = 30_000_000.25, cameraY = -25_000_000.5, cameraZ = 18_000_000.75;
        VolumeSliceInput small = input(3, "offset", Model.VolumeFieldShape.SPHERE, 0.5, 1, 8, 8,
                0.5, 0.2, 0, 1, 1, 0.6, 0.3, 90, 6, 0, 0, -5, 1, 1, 1);
        VolumeSliceInput large = input(3, "offset", Model.VolumeFieldShape.SPHERE, 0.5, 1, 8, 8,
                0.5, 0.2, 0, 1, 1, 0.6, 0.3, 90, 6,
                cameraX, cameraY, cameraZ - 5, 1, 1, 1);
        VolumeSliceBatch smallBatch = new VolumeSliceBatch();
        VolumeSliceBatch largeBatch = new VolumeSliceBatch();
        VolumeSlicePayload smallPayload = smallBatch.prepare(
                new VolumeSliceInput[]{small}, 1, camera(view, projection, 0, 0, 0));
        VolumeSlicePayload largePayload = largeBatch.prepare(
                new VolumeSliceInput[]{large}, 1, camera(view, projection, cameraX, cameraY, cameraZ));
        assertTrue(smallPayload.valid(), smallPayload.diagnostic());
        assertTrue(largePayload.valid(), largePayload.diagnostic());
        assertEquals(smallPayload.vertexCount(), largePayload.vertexCount());
        assertEquals(smallPayload.layerCount(), largePayload.layerCount());
        for (int i = 0; i < smallPayload.vertexCount(); i++) {
            assertEquals(smallPayload.vertexX(i), largePayload.vertexX(i), 1e-8);
            assertEquals(smallPayload.vertexY(i), largePayload.vertexY(i), 1e-8);
            assertEquals(smallPayload.vertexZ(i), largePayload.vertexZ(i), 1e-8);
            assertEquals(smallPayload.transmittance(i), largePayload.transmittance(i), 1e-8);
            assertEquals(smallPayload.emissionR(i), largePayload.emissionR(i), 1e-8);
        }

        Matrix4f untranslatedView = identityView();
        VolumeSliceBatch untranslatedBatch = new VolumeSliceBatch();
        VolumeSlicePayload untranslated = untranslatedBatch.prepare(
                new VolumeSliceInput[]{small}, 1, camera(untranslatedView, projection, 0, 0, 0));
        assertTrue(untranslated.valid(), untranslated.diagnostic());
        assertNotEquals(smallPayload.vertexX(0), untranslated.vertexX(0), 1e-3,
                "the actual view translation must affect projected slice positions");
    }

    @Test
    void orthographicProjectionIsRejectedWithoutPublishingVertices() {
        var camera = new VolumeSliceInput.CameraSnapshot().capture(
                identityView(), new Matrix4f().ortho(-1, 1, -1, 1, 0.1f, 100),
                0, 0, 0, 800, 600);
        VolumeSliceInput input = input(1, "bad-projection", Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                0.5, 0.2, 0, 1, 1, 1, 1, 1, 0, 0, 0, -3, 1, 1, 1);
        var payload = new VolumeSliceBatch().prepare(new VolumeSliceInput[]{input}, 1, camera);
        assertFalse(payload.valid());
        assertEquals(VolumeSlicePayload.Diagnostic.INVALID_CAMERA, payload.diagnosticCode());
        assertEquals(0, payload.vertexCount());
        assertEquals(0L, payload.actualIssuedVertices());
    }

    @Test
    void adaptiveStaggeredRowsStayBoundedAndCanonical() {
        var camera = camera(identityView(), perspective(90, 1, 0.1f, 100));
        VolumeSliceInput[] rows = new VolumeSliceInput[4];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = input(i + 1, "staggered-" + i, Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                    0.5, 0.2, 0, 1, 1, 0.5, 0.25, 12 + i, 1,
                    (i - 1.5) * 0.27, (i - 1.5) * 0.19, -3 - i * 0.13, 1, 1, 1);
        }
        for (int count = 2; count <= 4; count++) {
            var batch = new VolumeSliceBatch();
            var payload = batch.prepareAdaptive(rows, count, camera);
            assertTrue(payload.valid(), payload.diagnostic());
            assertTrue(batch.plannedDensityEvaluations() <= 16_384);
            assertTrue(batch.actualDensityEvaluations() > 0);
            assertTrue(batch.actualDensityEvaluations() <= batch.plannedDensityEvaluations());
            assertTrue(payload.actualIssuedVertices() <= 32_768);
            long submitted = batch.submit((layer, pass, x, y, z, r, g, b, a) -> {});
            assertEquals(payload.actualIssuedVertices(), submitted);
        }
        var exact = new VolumeSliceBatch();
        exact.prepare(rows, rows.length, camera);
        var forward = new VolumeSliceBatch();
        var a = forward.prepareAdaptive(rows, rows.length, camera);
        assertTrue(forward.plannedDensityEvaluations() < exact.plannedDensityEvaluations());
        VolumeSliceInput[] reversed = {rows[3], rows[2], rows[1], rows[0]};
        var b = new VolumeSliceBatch().prepareAdaptive(reversed, reversed.length, camera);
        assertTrue(a.valid(), a.diagnostic());
        assertTrue(b.valid(), b.diagnostic());
        assertEquals(a.vertexCount(), b.vertexCount());
        assertEquals(a.layerCount(), b.layerCount());
        for (int i = 0; i < a.vertexCount(); i++) {
            assertEquals(a.vertexX(i), b.vertexX(i));
            assertEquals(a.vertexY(i), b.vertexY(i));
            assertEquals(a.vertexZ(i), b.vertexZ(i));
            assertEquals(a.transmittance(i), b.transmittance(i));
            assertEquals(a.emissionR(i), b.emissionR(i));
            assertEquals(a.emissionG(i), b.emissionG(i));
            assertEquals(a.emissionB(i), b.emissionB(i));
        }
    }

    @Test
    void adaptiveRetainsAllSixteenOverlappingRowsAndRejectsSeventeen() {
        var camera = camera(identityView(), perspective(90, 1, 0.1f, 100));
        VolumeSliceInput[] rows = new VolumeSliceInput[17];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = input(i + 1, "same", Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                    0.5, 0.2, 0, 1, 1, 0.5, 0.25, 12, 1, 0, 0, -3, 1, 1, 1);
        }
        var single = new VolumeSliceBatch().prepareAdaptive(rows, 1, camera);
        var batch = new VolumeSliceBatch();
        var all = batch.prepareAdaptive(rows, 16, camera);
        assertTrue(single.valid(), single.diagnostic());
        assertTrue(all.valid(), all.diagnostic());
        assertEquals(single.vertexCount(), all.vertexCount());
        assertTrue(batch.plannedDensityEvaluations() <= 16_384);
        assertTrue(all.actualIssuedVertices() <= 32_768);
        int center = -1;
        for (int i = single.layerStart(0); i < single.layerStart(0) + single.layerVertexCount(0); i++) {
            if (Math.abs(single.vertexX(i)) < 1e-12 && Math.abs(single.vertexY(i)) < 1e-12) {
                center = i;
                break;
            }
        }
        assertTrue(center >= 0);
        assertTrue(single.transmittance(center) < 1.0);
        assertEquals(Math.pow(single.transmittance(center), 16), all.transmittance(center), 1e-12);
        assertTrue(all.emissionR(center) > single.emissionR(center));
        var rejected = batch.prepareAdaptive(rows, 17, camera);
        assertFalse(rejected.valid());
        assertEquals(VolumeSlicePayload.Diagnostic.INVALID_INPUT, rejected.diagnosticCode());
        assertEquals(0, rejected.vertexCount());
    }

    @Test
    void adaptiveLatticeKeepsTheContributionOfASmallIsolatedVolume() {
        var large = input(1, "large", Model.VolumeFieldShape.SPHERE, 1, 2, 8, 8,
                .5, .2, 0, 1, 1, 0, 0, 12, 1, 0, 0, -4, 1, 1, 1);
        var small = input(2, "small", Model.VolumeFieldShape.SPHERE, .02, .04, 8, 8,
                .5, .2, 0, 1, 0, 1, 0, 12, 1, .7, .17, -15, 1, 1, 1);
        var batch = new VolumeSliceBatch();
        var payload = batch.prepareAdaptive(new VolumeSliceInput[]{large, small}, 2,
                camera(identityView(), perspective(90, 1, .1f, 100)));
        assertTrue(payload.valid(), payload.diagnostic());
        double red = 0, green = 0;
        for (int vertex = 0; vertex < payload.vertexCount(); vertex++) {
            red = Math.max(red, payload.emissionR(vertex));
            green = Math.max(green, payload.emissionG(vertex));
        }
        assertTrue(red > 0, "large red volume must remain sampled");
        assertTrue(green > 0, "small green volume must not disappear between global grid nodes");
        assertTrue(batch.plannedDensityEvaluations() <= 16_384);
        assertTrue(payload.actualIssuedVertices() <= 32_768);
    }

    private static VolumeSliceInput input(
            long instanceSequence, String componentId, Model.VolumeFieldShape shape,
            double radius, double height, int facets, int steps, double absorption, double emission, double hollow,
            double opacity, double colorR, double colorG, double colorB, long seed, long visit,
            double x, double y, double z, double sx, double sy, double sz
    ) {
        Model.VolumeFieldGeometry geometry = new Model.VolumeFieldGeometry(
                shape, radius, height, facets, steps, 2.0, absorption, emission, hollow);
        return new VolumeSliceInput().capture(instanceSequence, componentId, geometry,
                opacity, colorR, colorG, colorB, seed, visit,
                x, y, z, null, 0, sx, sy, sz);
    }

    private static Matrix4f identityView() { return new Matrix4f().identity(); }

    private static Matrix4f perspective(float fov, float aspect, float near, float far) {
        return new Matrix4f().perspective((float) Math.toRadians(fov), aspect, near, far);
    }

    private static VolumeSliceInput.CameraSnapshot camera(Matrix4f view, Matrix4f projection) {
        return camera(view, projection, 0, 0, 0);
    }

    private static VolumeSliceInput.CameraSnapshot camera(
            Matrix4f view, Matrix4f projection, double x, double y, double z
    ) {
        return new VolumeSliceInput.CameraSnapshot().capture(view, projection, x, y, z, 800, 600);
    }
}
