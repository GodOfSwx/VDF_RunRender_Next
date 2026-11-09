package dev.vdfrunrender.render;

import dev.archetype.vfx.core.CoreCompiler;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class VolumeIntegrationRegressionTest {
    private static final double CAMERA_X = 30_000_000.25;
    private static final double CAMERA_Y = -25_000_000.5;
    private static final double CAMERA_Z = 18_000_000.75;

    @Test
    void fourBundledEffectsIncludingOverlapPrepareAllFiveVolumeComponents() {
        var manager = manager(VdfDefinitionRegistry.capabilities().withGeometryKind("VOLUME_FIELD"));
        var backend = new BasicRenderBackend();
        try {
            int offset = 0;
            for (String name : new String[]{"sphere", "cylinder", "overlap", "hollow"}) {
                var file = ResourceLocation.parse("vdfrunrender:vdf/volume_test/" + name + ".vdf.json");
                var definition = VdfLoader.load(dev.vdfrunrender.runtime.FlightDocuments.bundled(file));
                manager.playDefinition(definition, new Vec3(CAMERA_X + offset++ * .3, CAMERA_Y, CAMERA_Z - 5),
                        new Vec3(0, 0, 1), Map.of(), 499);
            }
            manager.tick(.05);
            assertEquals(4, manager.activeCount());
            backend.volumePipelineForTest().beginFrame();
            var payload = backend.prepareVolumeRows(manager.active(), 1, new Matrix4f(), perspective(),
                    CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(payload);
            assertTrue(payload.valid(), payload.diagnostic());
            assertEquals(5, backend.volumePipelineForTest().visibleRowCount());
            assertEquals(0, backend.volumePipelineForTest().omittedRowCount());
            assertTrue(backend.volumePipelineForTest().plannedDensityEvaluations() <= 16_384);
            System.out.println("FOUR_VOLUME_EFFECTS rows=5 plannedDensity="
                    + backend.volumePipelineForTest().plannedDensityEvaluations()
                    + " sampledDensity=" + backend.volumePipelineForTest().actualDensityEvaluations()
                    + " issuedVertices=" + payload.actualIssuedVertices());
            assertTrue(payload.actualIssuedVertices() > 0);
            backend.quality().prepare(manager.active(), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    1, perspective(), 600, 1);
            assertTrue(backend.quality().volumeBatchAdmitted());
            long submitted = backend.volumePipelineForTest().submitRecording((layer, pass, x, y, z, r, g, b, a) -> {}, true);
            assertEquals(payload.actualIssuedVertices(), submitted);
            assertEquals(submitted, backend.quality().volumeBatchReservedVertices());
        } finally {
            backend.close();
            manager.stopAll();
        }
    }

    @Test
    void rowCapacitySelectionDoesNotChangeWhenVisibleEffectsAreReordered() {
        var manager = manager(VdfDefinitionRegistry.capabilities().withGeometryKind("VOLUME_FIELD"));
        var backend = new BasicRenderBackend();
        try {
            var definition = VdfLoader.load(document("test:volume_capacity", 1, 8, 8, false));
            for (int i = 0; i < 15; i++) {
                manager.playDefinition(definition, new Vec3(CAMERA_X + i * .05, CAMERA_Y, CAMERA_Z - 5),
                        new Vec3(0, 0, 1), Map.of(), 499);
            }
            play(manager, VdfLoader.load(document("test:volume_two", 2, 8, 8, false)));
            manager.tick(.05);
            backend.volumePipelineForTest().beginFrame();
            var forward = backend.prepareVolumeRows(manager.active(), 1, new Matrix4f(), perspective(),
                    CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(forward.valid(), forward.diagnostic());
            assertEquals(16, backend.volumePipelineForTest().visibleRowCount());
            assertEquals(1, backend.volumePipelineForTest().omittedRowCount());
            double[] image = payloadImage(forward);
            var reversed = new java.util.ArrayList<>(manager.active());
            java.util.Collections.reverse(reversed);
            backend.volumePipelineForTest().beginFrame();
            var backward = backend.prepareVolumeRows(reversed, 1, new Matrix4f(), perspective(),
                    CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(backward.valid(), backward.diagnostic());
            assertArrayEquals(image, payloadImage(backward), 0);
        } finally {
            backend.close();
            manager.stopAll();
        }
    }

    @Test
    void normalCapabilitiesStayOffWhileScopedManagerAndBackendBridgeAgreeOnPreparedReservedAndIssued() {
        String json = document("test:volume_bridge", 1, 24, 32, false);
        Model.Definition definition = VdfLoader.load(json);
        CoreCompiler.Capabilities shipped = VdfDefinitionRegistry.capabilities();
        assertFalse(shipped.geometryKinds().contains("VOLUME_FIELD"));
        assertFalse(shipped.volumeFieldV2());
        assertFalse(shipped.distortionVectorBuffer());
        assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition));
        var parsed = VdfDefinitionRegistry.parse(Map.of(ResourceLocation.parse("test:volume_bridge"), json), 91);
        assertFalse(parsed.definitions().containsKey(ResourceLocation.parse("test:volume_bridge")));
        assertTrue(parsed.errors().get(ResourceLocation.parse("test:volume_bridge")).contains("VOLUME_FIELD"));

        CoreCompiler.Capabilities scoped = shipped.withGeometryKind("VOLUME_FIELD");
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition, VdfDefinitionRegistry.INSTANCE.snapshot(), scoped));
        VdfRuntimeManager manager = manager(scoped);
        VdfInstance effect = play(manager, definition);
        manager.tick(0.05);
        effect.prepareRender(0.5f);
        String checkpoint = effect.core().exportCheckpointJson();

        BasicRenderBackend backend = new BasicRenderBackend();
        BasicRenderBackend secondBackend = new BasicRenderBackend();
        try {
            assertNotSame(backend.volumePipelineForTest(), secondBackend.volumePipelineForTest());
            assertFalse(backend.volumePipelineForTest().hasCpuBatch(), "non-volume startup must not allocate the bounded batch");
            assertFalse(backend.volumePipelineForTest().hasGlPass(), "non-volume startup must not allocate GL staging");
            Matrix4f view = new Matrix4f().identity();
            Matrix4f projection = perspective();
            backend.volumePipelineForTest().beginFrame();
            VolumeSlicePayload payload = backend.prepareVolumeRows(List.of(effect), 0.5f,
                    view, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(payload);
            assertTrue(payload.valid(), payload.diagnostic());
            long prepared = payload.actualIssuedVertices();
            assertTrue(prepared > 0);

            backend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertTrue(backend.quality().volumeBatchAdmitted());
            assertEquals(prepared, backend.quality().volumeBatchReservedVertices());
            long recorded = backend.volumePipelineForTest().submitRecording((layer, pass, x, y, z, r, g, b, a) -> {},
                    backend.quality().volumeBatchAdmitted());
            assertEquals(prepared, recorded);
            assertEquals(checkpoint, effect.core().exportCheckpointJson(), "render preparation must not advance Core");

            secondBackend.volumePipelineForTest().beginFrame();
            var secondPayload = secondBackend.prepareVolumeRows(List.of(effect), 0.5f,
                    view, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(secondPayload);
            assertTrue(secondPayload.valid(), secondPayload.diagnostic());
            secondBackend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertTrue(secondBackend.quality().volumeBatchAdmitted(), "each backend must reserve only its own prepared batch");
            assertTrue(backend.quality().volumeBatchAdmitted(),
                    "a second backend must not replace the first backend's admission provider");
        } finally {
            backend.close();
            secondBackend.close();
            manager.stopAll();
        }
    }

    @Test
    void componentProjectionCullsBeforeRowCapacityAndExcessRowsDoNotEraseTheAcceptedBatch() {
        int capacity = VolumeSliceBatch.MAX_ROWS;
        Model.Definition definition = VdfLoader.load(document("test:volume_many", capacity + 1, 8, 8, false));
        VdfRuntimeManager manager = manager(VdfDefinitionRegistry.capabilities().withGeometryKind("VOLUME_FIELD"));
        VdfInstance effect = play(manager, definition);
        manager.tick(0.05);
        for (int row = 0; row < effect.current.count; row++) {
            effect.previous.x[row] = effect.current.x[row] = row < capacity ? CAMERA_X + 10_000 : CAMERA_X;
            effect.previous.y[row] = effect.current.y[row] = CAMERA_Y;
            effect.previous.z[row] = effect.current.z[row] = CAMERA_Z - 5;
        }
        effect.prepareRender(0.5f);
        BasicRenderBackend backend = new BasicRenderBackend();
        try {
            Matrix4f projection = perspective();
            backend.volumePipelineForTest().beginFrame();
            VolumeSlicePayload visibleOnly = backend.prepareVolumeRows(List.of(effect), 0.5f,
                    new Matrix4f().identity(), projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(visibleOnly);
            assertTrue(visibleOnly.valid(), visibleOnly.diagnostic());
            assertEquals(1, backend.volumePipelineForTest().visibleRowCount());
            assertTrue(visibleOnly.actualIssuedVertices() > 0);

            for (int row = 0; row < effect.current.count; row++) {
                effect.previous.x[row] = effect.current.x[row] = CAMERA_X;
            }
            backend.volumePipelineForTest().beginFrame();
            VolumeSlicePayload overVisibleLimit = backend.prepareVolumeRows(List.of(effect), 0.5f,
                    new Matrix4f().identity(), projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(overVisibleLimit);
            assertTrue(overVisibleLimit.valid(), overVisibleLimit.diagnostic());
            assertEquals(capacity, backend.volumePipelineForTest().visibleRowCount());
            assertEquals(1, backend.volumePipelineForTest().omittedRowCount());
            assertTrue(backend.volumePipelineForTest().lastDiagnostic().contains("omitted"));
            assertTrue(overVisibleLimit.vertexCount() > 0);
            backend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertTrue(backend.quality().volumeBatchAdmitted());
            assertEquals(overVisibleLimit.actualIssuedVertices(), backend.quality().volumeBatchReservedVertices());
        } finally {
            backend.close();
            manager.stopAll();
        }
    }

    @Test
    void qualityPressureRejectsTheWholePreparedBatchButDisabledQualityStillHonorsHardGuards() {
        Model.Definition mixed = VdfLoader.load(document("test:volume_quality", 1, 24, 32, true));
        CoreCompiler.Capabilities scoped = VdfDefinitionRegistry.capabilities().withGeometryKind("VOLUME_FIELD");
        VdfRuntimeManager manager = manager(scoped);
        VdfInstance effect = play(manager, mixed);
        manager.tick(0.05);
        effect.prepareRender(0.5f);
        BasicRenderBackend backend = new BasicRenderBackend();
        try {
            Matrix4f projection = perspective();
            backend.quality().budgets(4096, 4096);
            backend.volumePipelineForTest().beginFrame();
            VolumeSlicePayload payload = backend.prepareVolumeRows(List.of(effect), 0.5f,
                    new Matrix4f().identity(), projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(payload);
            assertTrue(payload.valid(), payload.diagnostic());
            assertTrue(payload.actualIssuedVertices() > 4096);
            backend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertFalse(backend.quality().volumeBatchAdmitted(), "volume admission is all-or-nothing under soft pressure");
            assertEquals(0, backend.quality().volumeBatchReservedVertices());
            int cubeRow = row(effect, "cube");
            assertTrue(backend.quality().component(effect, cubeRow), "ordinary geometry reservation survives volume rejection");
            assertEquals(0L, backend.volumePipelineForTest().submitRecording((layer, pass, x, y, z, r, g, b, a) -> {}, false));

            backend.quality().setEnabled(false);
            backend.volumePipelineForTest().beginFrame();
            payload = backend.prepareVolumeRows(List.of(effect), 0.5f,
                    new Matrix4f().identity(), projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(payload.valid(), payload.diagnostic());
            backend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertTrue(backend.quality().volumeBatchAdmitted());
            assertEquals(payload.actualIssuedVertices(), backend.quality().volumeBatchReservedVertices());
            assertEquals(payload.actualIssuedVertices(), backend.volumePipelineForTest().submitRecording(
                    (layer, pass, x, y, z, r, g, b, a) -> {}, true));

            Model.Definition tooMuchWork = VdfLoader.load(document("test:volume_hard_limit", 1, 64, 64, false));
            VdfRuntimeManager hardManager = manager(scoped);
            VdfInstance hardEffect = play(hardManager, tooMuchWork);
            hardManager.tick(0.05);
            hardEffect.prepareRender(0.5f);
            backend.volumePipelineForTest().beginFrame();
            VolumeSlicePayload invalid = backend.prepareVolumeRows(List.of(hardEffect), 0.5f,
                    new Matrix4f().identity(), new Matrix4f().zero(), CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertFalse(invalid.valid(), "quality OFF cannot bypass invalid camera guards");
            backend.quality().prepare(List.of(hardEffect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertFalse(backend.quality().volumeBatchAdmitted());
            assertEquals(0, backend.quality().volumeBatchReservedVertices());
            assertEquals(0L, backend.volumePipelineForTest().submitRecording((layer, pass, x, y, z, r, g, b, a) -> {}, false));
            hardManager.stopAll();
        } finally {
            backend.close();
            manager.stopAll();
        }
    }

    @Test
    void volumeBoundsEncloseSignedNonuniformRotatedSupportAtLargeWorldCoordinates() {
        Model.Definition definition = VdfLoader.load(document("test:volume_bounds", 1, 8, 8, false));
        VdfRuntimeManager manager = manager(VdfDefinitionRegistry.capabilities().withGeometryKind("VOLUME_FIELD"));
        VdfInstance effect = play(manager, definition);
        manager.tick(0.05);
        effect.previous.scaleX[0] = effect.current.scaleX[0] = -1.75;
        effect.previous.scaleY[0] = effect.current.scaleY[0] = 0.35;
        effect.previous.scaleZ[0] = effect.current.scaleZ[0] = 2.2;
        effect.previous.rotationX[0] = effect.current.rotationX[0] = 0.31;
        effect.previous.rotationY[0] = effect.current.rotationY[0] = -0.47;
        effect.previous.rotationZ[0] = effect.current.rotationZ[0] = 0.18;
        effect.prepareRender(1.0f);
        effect.sampleComponent(0, 1.0f);
        var sample = effect.sample;
        var component = definition.components().get("volume0");
        double[] basis = new double[9];
        dev.vdfrunrender.runtime.TransformAssembler.into(sample, effect.pose.basis,
                effect.core().orientationSpace(component) != Model.Space.WORLD, basis);
        effect.transformAttachmentBasis(basis, 1.0f);
        var bounds = new RenderBounds();
        bounds.sample(effect, 1.0f);
        assertFalse(bounds.isUnknown());
        assertFalse(bounds.isEmpty());
        for (int corner = 0; corner < 8; corner++) {
            double lx = ((corner & 1) == 0 ? -1 : 1) * sample.scaleX;
            double ly = ((corner & 2) == 0 ? -1 : 1) * sample.scaleY;
            double lz = ((corner & 4) == 0 ? -1 : 1) * sample.scaleZ;
            double wx = sample.x + basis[0] * lx + basis[3] * ly + basis[6] * lz;
            double wy = sample.y + basis[1] * lx + basis[4] * ly + basis[7] * lz;
            double wz = sample.z + basis[2] * lx + basis[5] * ly + basis[8] * lz;
            assertTrue(wx >= bounds.minX() - 1e-8 && wx <= bounds.maxX() + 1e-8);
            assertTrue(wy >= bounds.minY() - 1e-8 && wy <= bounds.maxY() + 1e-8);
            assertTrue(wz >= bounds.minZ() - 1e-8 && wz <= bounds.maxZ() + 1e-8);
        }
        manager.stopAll();
    }

    @Test
    void coreRestoreFractionCameraAndSkippedOrFailedFramesNeverReuseVolumeAdmission() {
        String animatedJson = document("test:volume_lifecycle", 1, 8, 8, false).replace(
                "\"drivers\":[]",
                "\"drivers\":[{\"property\":\"transform.position\",\"clock\":\"EFFECT_TIME\",\"interpolation\":\"LINEAR\","
                        + "\"keys\":[{\"time\":0,\"value\":[0,0,0]},{\"time\":0.1,\"value\":[1,0,0]}]}]");
        Model.Definition definition = VdfLoader.load(animatedJson);
        VdfRuntimeManager manager = manager(VdfDefinitionRegistry.capabilities().withGeometryKind("VOLUME_FIELD"));
        VdfInstance effect = play(manager, definition);
        manager.tick(0.05);
        effect.prepareRender(0.5f);
        var checkpoint = effect.core().checkpoint();
        String checkpointJson = effect.core().exportCheckpointJson();
        BasicRenderBackend backend = new BasicRenderBackend();
        try {
            Matrix4f projection = perspective();
            Matrix4f identityView = new Matrix4f().identity();

            backend.volumePipelineForTest().beginFrame();
            VolumeSlicePayload payload = backend.prepareVolumeRows(List.of(effect), 0.25f,
                    identityView, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(payload);
            assertTrue(payload.valid(), payload.diagnostic());
            double[] earlyFraction = payloadImage(payload);

            backend.volumePipelineForTest().beginFrame();
            payload = backend.prepareVolumeRows(List.of(effect), 0.75f,
                    identityView, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(payload.valid(), payload.diagnostic());
            assertFalse(Arrays.equals(earlyFraction, payloadImage(payload)),
                    "Core-authored transform drivers must be resampled at the requested render fraction");

            backend.volumePipelineForTest().beginFrame();
            payload = backend.prepareVolumeRows(List.of(effect), 1.0f,
                    identityView, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(payload.valid(), payload.diagnostic());
            double[] checkpointFrame = payloadImage(payload);

            backend.volumePipelineForTest().beginFrame();
            payload = backend.prepareVolumeRows(List.of(effect), 1.0f,
                    new Matrix4f().rotationY(0.23f), projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(payload.valid(), payload.diagnostic());
            assertFalse(Arrays.equals(checkpointFrame, payloadImage(payload)),
                    "Each frame must use the current view matrix when preparing its projection");

            manager.tick(0.05);
            effect.prepareRender(1.0f);
            effect.restore(checkpoint);
            assertEquals(checkpointJson, effect.core().exportCheckpointJson(),
                    "Core checkpoint restore must return to the same simulation age and state");
            effect.prepareRender(0.25f);
            backend.volumePipelineForTest().beginFrame();
            payload = backend.prepareVolumeRows(List.of(effect), 0.25f,
                    identityView, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(payload.valid(), payload.diagnostic());
            assertArrayEquals(checkpointFrame, payloadImage(payload),
                    "The same restored Core age must yield the same volume sample regardless of interpolation fraction");
            backend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.25f, projection, 600, 1.0f);
            assertTrue(backend.quality().volumeBatchAdmitted());
            VolumeSlicePayload previousFramePayload = payload;

            // Match BasicRenderBackend's finally cleanup after successful or failed rendering.
            backend.quality().release();
            backend.volumePipelineForTest().finishFrame();
            assertFalse(previousFramePayload.valid(), "The prior frame payload cannot survive frame cleanup");
            assertFalse(backend.volumePipelineForTest().preparedValid());
            assertFalse(backend.quality().volumeBatchAdmitted());
            assertEquals(0L, backend.quality().volumeBatchReservedVertices());

            backend.volumePipelineForTest().beginFrame();
            assertNull(backend.prepareVolumeRows(List.of(), 0.5f,
                    identityView, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600));
            backend.quality().prepare(List.of(), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertFalse(backend.quality().volumeBatchAdmitted(), "A skipped volume frame cannot reuse old admission");
            assertEquals(0L, backend.volumePipelineForTest().submitRecording(
                    (layer, pass, x, y, z, r, g, b, a) -> {}, backend.quality().volumeBatchAdmitted()));

            backend.volumePipelineForTest().beginFrame();
            VolumeSlicePayload failedFrame = backend.prepareVolumeRows(List.of(effect), 0.5f,
                    null, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertNotNull(failedFrame);
            assertFalse(failedFrame.valid(), "Invalid frame camera must invalidate, not retain, prior payload data");
            backend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertFalse(backend.quality().volumeBatchAdmitted(), "A failed frame cannot reserve stale vertices");
            assertEquals(0L, backend.volumePipelineForTest().submitRecording(
                    (layer, pass, x, y, z, r, g, b, a) -> {}, backend.quality().volumeBatchAdmitted()));

            backend.volumePipelineForTest().beginFrame();
            payload = backend.prepareVolumeRows(List.of(effect), 0.5f,
                    identityView, projection, CAMERA_X, CAMERA_Y, CAMERA_Z, 800, 600);
            assertTrue(payload.valid(), payload.diagnostic());
            backend.quality().prepare(List.of(effect), new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z),
                    0.5f, projection, 600, 1.0f);
            assertTrue(backend.quality().volumeBatchAdmitted());
            backend.resetWorld();
            assertFalse(payload.valid(), "World reset invalidates payload before backend reuse");
            assertFalse(backend.volumePipelineForTest().preparedValid());
            assertFalse(backend.quality().volumeBatchAdmitted());
            assertEquals(0L, backend.quality().volumeBatchReservedVertices());
        } finally {
            backend.close();
            manager.stopAll();
        }
    }

    private static double[] payloadImage(VolumeSlicePayload payload) {
        double[] image = new double[payload.vertexCount() * 7];
        for (int vertex = 0; vertex < payload.vertexCount(); vertex++) {
            int offset = vertex * 7;
            image[offset] = payload.vertexX(vertex);
            image[offset + 1] = payload.vertexY(vertex);
            image[offset + 2] = payload.vertexZ(vertex);
            image[offset + 3] = payload.transmittance(vertex);
            image[offset + 4] = payload.emissionR(vertex);
            image[offset + 5] = payload.emissionG(vertex);
            image[offset + 6] = payload.emissionB(vertex);
        }
        return image;
    }

    private static int row(VdfInstance effect, String componentId) {
        for (int row = 0; row < effect.current.count; row++) if (componentId.equals(effect.current.ids[row])) return row;
        throw new AssertionError("Missing component row " + componentId);
    }

    private static VdfRuntimeManager manager(CoreCompiler.Capabilities capabilities) {
        var manager = new VdfRuntimeManager(16, 8192);
        manager.setCapabilitiesOverrideForTest(capabilities);
        return manager;
    }

    private static VdfInstance play(VdfRuntimeManager manager, Model.Definition definition) {
        return manager.playDefinition(definition, new Vec3(CAMERA_X, CAMERA_Y, CAMERA_Z - 5),
                new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static Matrix4f perspective() {
        return new Matrix4f().perspective((float) Math.toRadians(90), 4.0f / 3.0f, 0.1f, 1000.0f);
    }

    private static String document(String id, int volumeCount, int facets, int steps, boolean includeCube) {
        StringBuilder geometries = new StringBuilder();
        StringBuilder components = new StringBuilder();
        StringBuilder phaseComponents = new StringBuilder();
        for (int i = 0; i < volumeCount; i++) {
            if (i > 0) { geometries.append(','); components.append(','); phaseComponents.append(','); }
            String geometryId = "g" + i;
            String componentId = "volume" + i;
            geometries.append("{\"id\":\"").append(geometryId).append("\",\"kind\":\"VOLUME_FIELD\",\"shape\":\"SPHERE\",\"radius\":1,\"height\":2,\"facets\":")
                    .append(facets).append(",\"steps\":").append(steps)
                    .append(",\"noise_scale\":2,\"absorption\":0.5,\"emission\":0.2,\"hollow\":0}");
            components.append(component(componentId, "CORE", geometryId));
            phaseComponents.append('"').append(componentId).append('"');
        }
        if (includeCube) {
            if (volumeCount > 0) { geometries.append(','); components.append(','); phaseComponents.append(','); }
            geometries.append("{\"id\":\"cube_geom\",\"kind\":\"CUBE\",\"size\":1}");
            components.append(component("cube", "SECONDARY", "cube_geom"));
            phaseComponents.append("\"cube\"");
        }
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[%s],
                 "materials":[{"id":"m","color":[0.8,0.6,0.4,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[%s],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":[%s],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(id, geometries, components, phaseComponents);
    }

    private static String component(String id, String role, String geometry) {
        return "{\"id\":\"" + id + "\",\"role\":\"" + role + "\",\"geometry\":\"" + geometry
                + "\",\"material\":\"m\",\"activation_seconds\":0,\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":10},\"drivers\":[]}";
    }
}
