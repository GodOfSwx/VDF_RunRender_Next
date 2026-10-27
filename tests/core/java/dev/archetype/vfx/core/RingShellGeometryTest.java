package dev.archetype.vfx.core;

import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RingShellGeometryTest {

    @Test
    void profileMinimumDependsOnTopology() {
        assertThrows(CoreException.class, () -> new Model.RingShellGeometry(2, .5, .4,
                Model.RingShellTopology.TORUS, false, 32, 2, Model.GeometryPlane.XZ));
        assertDoesNotThrow(() -> new Model.RingShellGeometry(2, .5, .4,
                Model.RingShellTopology.TORUS, false, 32, 3, Model.GeometryPlane.XZ));
        assertDoesNotThrow(() -> new Model.RingShellGeometry(2, .5, .4,
                Model.RingShellTopology.DOME, false, 32, 2, Model.GeometryPlane.XZ));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"ring","kind":"RING_SHELL","topology":"TORUS","profile_segments":2}
                """)));
        assertDoesNotThrow(() -> VdfLoader.load(vdf("""
                {"id":"ring","kind":"RING_SHELL","topology":"TORUS","profile_segments":3}
                """)));
        assertDoesNotThrow(() -> VdfLoader.load(vdf("""
                {"id":"ring","kind":"RING_SHELL","topology":"DOME","profile_segments":2}
                """)));
    }

    private static String vdf(String geometryJson) {
        return """
                {"vdf_version":1,"id":"ring_shell_test","paths":[],
                 "parameters":{"r":{"default":2.0,"min":0.1,"max":10.0,"mutability":"RUNTIME"},
                               "w":{"default":0.5,"min":0.01,"max":5.0,"mutability":"RUNTIME"}},
                 "geometries":[%s],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"ring","material":"m","activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"rate_per_second":1,"element_lifetime_seconds":1.0}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(geometryJson);
    }

    @Test
    void defaultParametersAndJsonParsing() {
        String json = """
                {"id":"ring","kind":"RING_SHELL","centerline_radius":2.5,"width":0.4}
                """;
        var def = VdfLoader.load(vdf(json));
        var geom = def.geometries().get("ring");
        assertNotNull(geom);
        assertTrue(geom.spec() instanceof Model.RingShellGeometry);
        var shell = (Model.RingShellGeometry) geom.spec();

        assertEquals(2.5, shell.centerlineRadius(), 1e-9);
        assertEquals(0.4, shell.width(), 1e-9);
        assertEquals(0.5, shell.height(), 1e-9);
        assertEquals(Model.RingShellTopology.DOME, shell.topology());
        assertFalse(shell.closedBottom());
        assertEquals(32, shell.ringSegments());
        assertEquals(16, shell.profileSegments());
        assertEquals(Model.GeometryPlane.XZ, shell.plane());
    }

    @Test
    void fullParametersTorusAndCustomPlane() {
        String json = """
                {"id":"ring","kind":"RING_SHELL","centerline_radius":3.0,"width":0.8,"height":0.6,
                 "topology":"TORUS","closed_bottom":false,"ring_segments":48,"profile_segments":24,"plane":"XY"}
                """;
        var def = VdfLoader.load(vdf(json));
        var shell = (Model.RingShellGeometry) def.geometries().get("ring").spec();

        assertEquals(3.0, shell.centerlineRadius(), 1e-9);
        assertEquals(0.8, shell.width(), 1e-9);
        assertEquals(0.6, shell.height(), 1e-9);
        assertEquals(Model.RingShellTopology.TORUS, shell.topology());
        assertFalse(shell.closedBottom());
        assertEquals(48, shell.ringSegments());
        assertEquals(24, shell.profileSegments());
        assertEquals(Model.GeometryPlane.XY, shell.plane());
    }

    @Test
    void closedBottomDome() {
        String json = """
                {"id":"ring","kind":"RING_SHELL","centerline_radius":2.0,"width":0.5,"height":0.7,
                 "topology":"DOME","closed_bottom":true,"plane":"YZ"}
                """;
        var def = VdfLoader.load(vdf(json));
        var shell = (Model.RingShellGeometry) def.geometries().get("ring").spec();

        assertEquals(Model.RingShellTopology.DOME, shell.topology());
        assertTrue(shell.closedBottom());
        assertEquals(Model.GeometryPlane.YZ, shell.plane());
    }

    @Test
    void domainInvariantWLessThan2R() {
        // Constructor boundary rejections
        assertThrows(CoreException.class, () -> new Model.RingShellGeometry(1.0, 2.0, 0.5));
        assertThrows(CoreException.class, () -> new Model.RingShellGeometry(1.0, 3.0, 0.5));

        // Valid boundary: W = 1.99, R = 1.0
        var valid = new Model.RingShellGeometry(1.0, 1.99, 0.5);
        assertEquals(1.99, valid.width(), 1e-9);

        // VdfLoader JSON rejection
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"ring","kind":"RING_SHELL","centerline_radius":1.0,"width":2.0}
                """)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"ring","kind":"RING_SHELL","centerline_radius":1.0,"width":4.0}
                """)));

        // Zero or negative radius/width/height
        assertThrows(CoreException.class, () -> new Model.RingShellGeometry(0.0, 0.5, 0.5));
        assertThrows(CoreException.class, () -> new Model.RingShellGeometry(1.0, 0.0, 0.5));
        assertThrows(CoreException.class, () -> new Model.RingShellGeometry(1.0, 0.5, 0.0));
    }

    @Test
    void dynamicParametersRuntimeRebinding() {
        String json = """
                {"id":"ring","kind":"RING_SHELL","centerline_radius":{"parameter":"r"},"width":{"parameter":"w"}}
                """;
        var def = VdfLoader.load(vdf(json));
        var instance = CoreEffectInstance.start(def, Model.Vec3.ZERO);
        instance.advance(0.01);

        assertSame(def, instance.definition());
        var ring0 = (Model.RingShellGeometry) def.geometries().get("ring").spec();
        assertEquals(2.0, ring0.centerlineRadius(), 1e-9);
        assertEquals(0.5, ring0.width(), 1e-9);
        assertNotNull(ring0.centerlineRadiusProgram());
        assertNotNull(ring0.widthProgram());
        assertGeometryPresentation(instance, 2.0, 0.5);

        // Runtime expressions read the live parameter slots without rebuilding the immutable definition.
        instance.updateParameters(Map.of("r", 4.0, "w", 1.2));
        assertSame(def, instance.definition());
        var ring1 = (Model.RingShellGeometry) instance.definition().geometries().get("ring").spec();
        assertEquals(2.0, ring1.centerlineRadius(), 1e-9, "definition keeps the authored/default radius");
        assertEquals(0.5, ring1.width(), 1e-9, "definition keeps the authored/default width");
        assertGeometryPresentation(instance, 4.0, 1.2);

        // Staged parameter validation rejects an invalid radius/width pair without partial mutation.
        long validVersion = instance.parameterVersion();
        String validCheckpoint = instance.exportCheckpointJson();
        CoreException error = assertThrows(CoreException.class,
                () -> instance.updateParameters(Map.of("r", 1.0, "w", 2.5)));
        assertEquals("CORE_RANGE", error.code());
        assertSame(def, instance.definition());
        assertEquals(validVersion, instance.parameterVersion());
        assertEquals(validCheckpoint, instance.exportCheckpointJson());
        assertGeometryPresentation(instance, 4.0, 1.2);
    }

    @Test
    void dynamicBoundsEvaluation() {
        String json = """
                {"id":"ring","kind":"RING_SHELL","centerline_radius":3.0,"width":1.0,"height":0.8,
                 "topology":"DOME"}
                """;
        var def = VdfLoader.load(vdf(json));
        var instance = CoreEffectInstance.start(def, new Model.Vec3(10.0, 20.0, 30.0));
        var frame = instance.newFrameBuffer();
        instance.snapshotInto(frame);

        var bounds = new Bounds3();
        DynamicBoundsEvaluator.evaluateInto(def, frame, null, null, bounds);

        assertTrue(bounds.isComplete());
        // Expected max radius = hypot(3.0 + 1.0/2, 0.8) = hypot(3.5, 0.8) ~ 3.59026
        double expectedRadius = Math.hypot(3.5, 0.8);
        assertEquals(10.0 - expectedRadius, bounds.minX, 1e-5);
        assertEquals(10.0 + expectedRadius, bounds.maxX, 1e-5);
        assertEquals(20.0 - expectedRadius, bounds.minY, 1e-5);
        assertEquals(20.0 + expectedRadius, bounds.maxY, 1e-5);
        assertEquals(30.0 - expectedRadius, bounds.minZ, 1e-5);
        assertEquals(30.0 + expectedRadius, bounds.maxZ, 1e-5);
    }

    private static void assertGeometryPresentation(CoreEffectInstance instance, double radius, double width) {
        var frame = instance.newFrameBuffer();
        instance.snapshotInto(frame);
        assertEquals(1, frame.count);
        assertEquals(radius, frame.geomParam0[0], 1e-9, "frame geomParam0 is evaluated centerline radius");
        assertEquals(width, frame.geomParam1[0], 1e-9, "frame geomParam1 is evaluated width");
    }
}
