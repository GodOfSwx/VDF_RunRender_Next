package dev.archetype.vfx.core;

import dev.archetype.vfx.core.definition.InstanceLayoutContract;

import com.google.gson.JsonParser;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ArcBladeGeometryTest {

    private static String vdf(String geometryJson) {
        return """
                {"vdf_version":1,"id":"arc_blade_test","paths":[],
                 "parameters":{"r":{"default":2.0,"min":0.1,"max":10.0,"mutability":"RUNTIME"},
                               "w":{"default":0.5,"min":0.01,"max":5.0,"mutability":"RUNTIME"}},
                 "geometries":[%s],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"blade","material":"m","activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"rate_per_second":1,"element_lifetime_seconds":1.0}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(geometryJson);
    }

    @Test
    void defaultParametersAndJsonParsing() {
        String json = """
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.5,"width":0.4}
                """;
        var def = VdfLoader.load(vdf(json));
        var geom = def.geometries().get("blade");
        assertNotNull(geom);
        assertTrue(geom.spec() instanceof Model.ArcBladeGeometry);
        var blade = (Model.ArcBladeGeometry) geom.spec();

        assertEquals(2.5, blade.centerlineRadius(), 1e-9);
        assertEquals(0.4, blade.width(), 1e-9);
        assertEquals(0.0, blade.startAngleDegrees(), 1e-9);
        assertEquals(90.0, blade.arcAngleDegrees(), 1e-9);
        assertEquals(32, blade.arcSegments());
        assertEquals(1, blade.widthSegments());
        assertEquals(0.2, blade.taperStart(), 1e-9);
        assertEquals(0.2, blade.taperEnd(), 1e-9);
        assertEquals(0.0, blade.thickness(), 1e-9);
        assertEquals(Model.GeometryPlane.XY, blade.plane());
    }

    @Test
    void fullParametersAndCustomPlane() {
        String json = """
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":3.0,"width":0.8,
                 "start_angle_degrees":45.0,"arc_angle_degrees":180.0,"arc_segments":64,"width_segments":4,
                 "taper_start":0.15,"taper_end":0.25,"thickness":0.05,"plane":"XZ"}
                """;
        var def = VdfLoader.load(vdf(json));
        var blade = (Model.ArcBladeGeometry) def.geometries().get("blade").spec();

        assertEquals(3.0, blade.centerlineRadius(), 1e-9);
        assertEquals(0.8, blade.width(), 1e-9);
        assertEquals(45.0, blade.startAngleDegrees(), 1e-9);
        assertEquals(180.0, blade.arcAngleDegrees(), 1e-9);
        assertEquals(64, blade.arcSegments());
        assertEquals(4, blade.widthSegments());
        assertEquals(0.15, blade.taperStart(), 1e-9);
        assertEquals(0.25, blade.taperEnd(), 1e-9);
        assertEquals(0.05, blade.thickness(), 1e-9);
        assertEquals(Model.GeometryPlane.XZ, blade.plane());
    }

    @Test
    void dynamicParametersRuntimeRebinding() {
        String json = """
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":{"parameter":"r"},"width":{"parameter":"w"}}
                """;
        var def = VdfLoader.load(vdf(json));
        var instance = CoreEffectInstance.start(def, Model.Vec3.ZERO);
        instance.advance(0.01);

        assertSame(def, instance.definition());
        var blade0 = (Model.ArcBladeGeometry) def.geometries().get("blade").spec();
        assertEquals(2.0, blade0.centerlineRadius(), 1e-9);
        assertEquals(0.5, blade0.width(), 1e-9);
        assertNotNull(blade0.centerlineRadiusProgram());
        assertNotNull(blade0.widthProgram());
        assertGeometryPresentation(instance, 2.0, 0.5);

        // Runtime expressions read the live parameter slots without rebuilding the immutable definition.
        instance.updateParameters(Map.of("r", 4.0, "w", 1.2));
        assertSame(def, instance.definition());
        var blade1 = (Model.ArcBladeGeometry) instance.definition().geometries().get("blade").spec();
        assertEquals(2.0, blade1.centerlineRadius(), 1e-9, "definition keeps the authored/default radius");
        assertEquals(0.5, blade1.width(), 1e-9, "definition keeps the authored/default width");
        assertGeometryPresentation(instance, 4.0, 1.2);
    }

    @Test
    void validationRejectsIllegalGeometry() {
        // Radius <= 0
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":0.0,"width":0.5}
                """)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":-1.0,"width":0.5}
                """)));

        // Width <= 0
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.0}
                """)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":-0.2}
                """)));

        // Arc angle <= 0 or > 360
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"arc_angle_degrees":0.0}
                """)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"arc_angle_degrees":361.0}
                """)));

        // Taper out of range [0, 1)
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"taper_start":1.0}
                """)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"taper_end":-0.1}
                """)));

        // Taper sum > 1.0
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"taper_start":0.6,"taper_end":0.5}
                """)));

        // Thickness < 0
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"thickness":-0.1}
                """)));

        // Width >= 2 * radius (inner radius <= 0, causes geometry folding)
        assertThrows(CoreException.class, () -> new Model.ArcBladeGeometry(1.0, 4.0, 0.0, 90.0));
        assertThrows(CoreException.class, () -> new Model.ArcBladeGeometry(2.0, 4.0, 0.0, 90.0));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":1.0,"width":4.0}
                """)));
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":4.0}
                """)));

        // Invalid plane
        assertThrows(CoreException.class, () -> VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"plane":"CAMERA_ALIGNED"}
                """)));
    }

    @Test
    void stagedParametersRejectsFoldedArcBladeWithAtomicRollback() {
        String json = """
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":{"parameter":"r"},"width":{"parameter":"w"}}
                """;
        var def = VdfLoader.load(vdf(json));
        var instance = CoreEffectInstance.start(def, Model.Vec3.ZERO);
        instance.advance(0.01);
        var originalDefinition = instance.definition();

        // Valid update changes evaluated geometry while preserving the definition and compiled programs.
        instance.updateParameters(Map.of("r", 3.0, "w", 1.0));
        assertSame(originalDefinition, instance.definition());
        var blade = (Model.ArcBladeGeometry) originalDefinition.geometries().get("blade").spec();
        assertEquals(2.0, blade.centerlineRadius(), 1e-9);
        assertEquals(0.5, blade.width(), 1e-9);
        assertGeometryPresentation(instance, 3.0, 1.0);
        long validVersion = instance.parameterVersion();
        String validCheckpoint = instance.exportCheckpointJson();

        // Attempt invalid update: r=1.0, w=3.0 (w=3.0 >= 2 * 1.0 = 2.0) -> must throw CORE_RANGE
        CoreException ex = assertThrows(CoreException.class, () -> instance.updateParameters(Map.of("r", 1.0, "w", 3.0)));
        assertEquals("CORE_RANGE", ex.code());

        // Verifying atomic rollback: previous valid state (3.0, 1.0) must be preserved intact
        assertSame(originalDefinition, instance.definition());
        assertEquals(validVersion, instance.parameterVersion());
        assertEquals(validCheckpoint, instance.exportCheckpointJson());
        assertGeometryPresentation(instance, 3.0, 1.0);
    }

    @Test
    void temporalExpressionExceedingAnnularDomainThrowsCoreRange() {
        // Starts valid at t=0: r=2.0, w=0.4 < 4.0. At t=4.0: w=0.4 + 4.0 = 4.4 >= 2 * 2.0 -> throws CORE_RANGE
        String json = """
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":{"add":[0.4,{"time":"EFFECT_TIME"}]}}
                """;
        var def = VdfLoader.load(vdf(json));
        var instance = CoreEffectInstance.start(def, Model.Vec3.ZERO);
        instance.advance(1.0); // t=1: w=1.4 < 4.0 -> valid
        var frame = instance.newFrameBuffer();
        instance.snapshotInto(frame);
        assertEquals(1.4, frame.geomParam1[0], 1e-5);

        // At t=4.0: w = 4.4 >= 4.0 -> advance evaluates expressions and throws CORE_RANGE
        assertThrows(CoreException.class, () -> instance.advance(3.0));
    }

    @Test
    void dynamicBoundsEvaluatorEnclosesArcBlade() {
        String json = """
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":4.0,"width":1.0,"thickness":0.6}
                """;
        var def = VdfLoader.load(vdf(json));
        var instance = CoreEffectInstance.start(def, new Model.Vec3(10.0, 20.0, 30.0));
        var frame = instance.newFrameBuffer();
        instance.snapshotInto(frame);

        var bounds = new Bounds3();
        DynamicBoundsEvaluator.evaluateInto(def, frame, null, null, bounds);

        assertTrue(bounds.isComplete());
        // Max outer radius = centerlineRadius + width / 2.0 = 4.0 + 0.5 = 4.5
        // Thickness half = 0.3
        // Radius = hypot(4.5, 0.3)
        double expectedRadius = Math.hypot(4.5, 0.3);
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

    @Test
    void instanceLayoutContractAndCompilerAnalysis() throws Exception {
        var def1 = VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5}
                """));
        var defSameLayout = VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":3.0,"width":0.8}
                """));
        assertNull(InstanceLayoutContract.firstMismatch(def1, defSameLayout));

        var defDifferentTopology = VdfLoader.load(vdf("""
                {"id":"blade","kind":"ARC_BLADE","centerline_radius":2.0,"width":0.5,"arc_segments":64}
                """));
        assertNotNull(InstanceLayoutContract.firstMismatch(def1, defDifferentTopology));

        var caps = CoreCompiler.loadCapabilities(java.nio.file.Files.readString(java.nio.file.Path.of("targets/vdf-runrender-0.5.capabilities.json")));
        var analysis = CoreCompiler.analyze(def1, caps);
        assertTrue(analysis.stream().noneMatch(c -> "UNSUPPORTED".equals(c.status())),
                "ARC_BLADE should be supported by target capabilities");

        String irJson = CoreCompiler.toIrJson(def1);
        assertTrue(irJson.contains("ARC_BLADE"));
    }
}
