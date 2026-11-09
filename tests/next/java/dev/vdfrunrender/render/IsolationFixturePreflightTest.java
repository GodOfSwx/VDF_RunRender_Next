package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.TestScenes;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless preflight for the C2 isolation scene. It calls the SAME
 * {@link DynamicMeshRenderProbe#prepareIsolationScene} helper the real client mode uses, so the
 * capacity/poses/parameters/seeds/ticks that the client really builds are the ones under test —
 * reducing the helper's capacity back to 2 makes this fail with the real budget exception.
 *
 * <p>Fixture shape proven here: the derived spline carries no ordinary particle work, all three
 * instances stay live, and px genuinely moves the DEFORMED SPLINE GEOMETRY (control points), not
 * the component transform. The sample position staying 0 for both instances is expected.</p>
 */
class IsolationFixturePreflightTest {
    private static final Path ROOT = Path.of(System.getProperty("runrender.next.project"));
    private static final String ASSET =
            "src/next/resources/assets/vdfrunrender/vdf/test/spline_texture.vdf.json";
    private static final double FROZEN_AGE_SECONDS = 1.0;

    private static Model.Definition bundledSpline() throws Exception {
        return FlightDocuments.load(TestScenes.read(ROOT.resolve(ASSET)));
    }

    @Test
    void sharedHelperBuildsThreeSplineInstancesWithoutParticleWork() throws Exception {
        var derived = DynamicMeshRenderProbe.isolationDefinition(bundledSpline());
        assertNull(derived.components().get("body").emission().particleSimulation(),
                "the derived spline fixture must not gain an ordinary particle simulation");
        long declaredCapacity = 0L;
        for (var component : derived.components().values()) {
            var simulation = component.emission().particleSimulation();
            if (simulation != null) declaredCapacity += simulation.capacity();
        }
        assertEquals(0L, declaredCapacity,
                "a particle-free spline fixture must declare zero simulated particle capacity");

        var manager = DynamicMeshRenderProbe.prepareIsolationScene(derived);
        try {
            assertEquals(3, manager.activeCount(), "the shared helper must leave all three alive");
            assertEquals(0L, manager.failureCount(), "no tick failure expected: " + manager.lastFailure());
            var effects = manager.active();
            for (int i = 0; i < 3; i++) {
                var instance = effects.get(i);
                assertInstanceOf(Model.SplineMeshGeometry.class,
                        instance.definition().geometries().get("g").spec(),
                        "fixture geometry must remain a spline mesh");
                assertTrue(instance.current.count > 0, "spline component must be live");
                assertNull(instance.definition().components().get("body").emission().particleSimulation(),
                        "no instance may carry ordinary particle work");
                assertEquals(FROZEN_AGE_SECONDS, instance.current.effectTime, 1e-9,
                        "the shared helper freezes the scene at 1.0 s (20 ticks of 0.05)");
            }
        } finally {
            manager.stopAll();
        }
    }

    @Test
    void pxMovesThePreparedSplineGeometryNotTheComponentTransform() throws Exception {
        var derived = DynamicMeshRenderProbe.isolationDefinition(bundledSpline());
        var manager = DynamicMeshRenderProbe.prepareIsolationScene(derived);
        try {
            var effects = manager.active();
            var effectA = effects.get(0);
            var effectB = effects.get(1);
            var renderer = new SplineMeshRenderer();
            double[] matrix = new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
            var boundsA = new RenderBounds();
            var boundsB = new RenderBounds();

            assertPreparedSpline(renderer, effectA, boundsA, matrix, -0.75);
            assertPreparedSpline(renderer, effectB, boundsB, matrix, 0.75);

            // Authored width 0.5: A sits left of x=0, B sits right of x=0, and their centres differ
            // by the 1.5 world-unit px translation.
            assertTrue(boundsA.maxX() < 0.0, "A prepared spline must sit left of the origin");
            assertTrue(boundsB.minX() > 0.0, "B prepared spline must sit right of the origin");
            double centreA = (boundsA.minX() + boundsA.maxX()) / 2.0;
            double centreB = (boundsB.minX() + boundsB.maxX()) / 2.0;
            assertEquals(-0.75, centreA, 1e-6, "A centre must follow px=-0.75");
            assertEquals(0.75, centreB, 1e-6, "B centre must follow px=+0.75");
            assertEquals(1.5, centreB - centreA, 1e-6, "the two prepared splines must be 1.5 apart");
        } finally {
            manager.stopAll();
        }
    }

    private static void assertPreparedSpline(SplineMeshRenderer renderer, VdfInstance instance,
                                             RenderBounds bounds, double[] matrix, double expectedPx) {
        instance.prepareRender(1);
        instance.sampleComponent(0, 1);
        // The component transform is expected to be the same (identity) for both instances.
        assertEquals(0.0, instance.sample.x, 1e-9,
                "px drives spline control points, not the emitter component transform");
        assertTrue(instance.sample.splineControlPointCount >= 2,
                "dynamic control points must be evaluated into the sample");
        assertEquals(expectedPx, instance.sample.splineControlPoints[0], 1e-9,
                "evaluated control point must carry the bound px value");
        renderer.prepare(instance, 0, instance.sample);
        renderer.boundsInto(bounds, instance, 0, instance.sample, matrix);
        assertFalse(bounds.isEmpty(), "prepared spline bounds must be non-empty");
        assertFalse(bounds.isUnknown(), "prepared spline bounds must be known");
    }
}
