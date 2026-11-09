package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.VdfInstance;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the shared frozen-setup helper against the authored aerodynamic fixture. The initial
 * baseline scored audit/aero_sphere UNAVAILABLE because a generic 1.0 s setup age had already
 * passed the authored 0.16 s head lifetime. This test uses the real asset and the same helper the
 * probe calls, so the measured scene is proven to be live rather than trusted by construction.
 */
class FrozenSetupAeroTest {
    private static final String AERO_ASSET = "/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json";

    private static Model.Definition loadAuthored() throws Exception {
        try (InputStream in = FrozenSetupAeroTest.class.getResourceAsStream(AERO_ASSET)) {
            assertNotNull(in, "Authored aero fixture must be on the test classpath: " + AERO_ASSET);
            return VdfLoader.load(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test void fourSetupTicksLeaveTheAirTunnelLiveWithRealVertexCost() throws Exception {
        var definition = loadAuthored();
        VdfInstance instance = null;
        try {
            instance = DynamicMeshRenderProbe.setupFrozenInstance(definition, 90410L, 4);
            assertNotNull(instance.airTunnelPlayback, "authored aero_sphere must build an air-tunnel playback");
            double effectTime = instance.current.effectTime;
            assertEquals(0.1, effectTime, 1e-9, "4 ticks at 0.025 s is a frozen 0.1 s setup age");
            assertTrue(effectTime < instance.airTunnelPlayback.endTime(),
                    "frozen age " + effectTime + " must be inside the authored air-tunnel window ending at "
                            + instance.airTunnelPlayback.endTime());
            long vertices = new AirTunnelRenderer().vertexCost(instance.airTunnelPlayback, effectTime,
                    true, true, AirTunnelRenderer.DEFAULT_WAKE_SECTORS);
            assertTrue(vertices > 0L, "air tunnel must submit vertices at the frozen measured state, got " + vertices);
        } finally {
            if (instance != null) instance.stop();
        }
    }

    @Test void genericOneSecondSetupWouldExpireTheSameFixture() throws Exception {
        var definition = loadAuthored();
        VdfInstance instance = null;
        try {
            instance = DynamicMeshRenderProbe.setupFrozenInstance(definition, 90410L, 40);
            assertNotNull(instance.airTunnelPlayback);
            assertFalse(1.0 < instance.airTunnelPlayback.endTime(),
                    "the baseline's generic 1.0 s age was outside the air-tunnel window; the fixture reason is real");
        } finally {
            if (instance != null) instance.stop();
        }
    }
}
