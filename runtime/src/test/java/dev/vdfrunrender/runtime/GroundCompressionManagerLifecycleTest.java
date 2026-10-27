package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.api.ProjectileRequest;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GroundCompressionManagerLifecycleTest {
    private static final String ASSET = "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/aero_sphere.vdf.json";
    private static final ResourceLocation ID = ResourceLocation.parse("vdfrunrender:audit/aero_sphere");

    @Test
    void managerRetainsAndRemovesProjectileAtTheLaterAirOrGroundDeadline() throws Exception {
        var cases = new DeadlineCase[]{
                new DeadlineCase(0.10, 0.19, 0.53, 0.69),
                new DeadlineCase(2.50, 0.19, 0.53, 2.66),
                new DeadlineCase(2.50, 0.40, 4.00, 4.16),
                new DeadlineCase(8.00, 0.40, 4.00, 8.16)
        };

        for (int index = 0; index < cases.length; index++) {
            var deadline = cases[index];
            int[] sampleCalls = {0};
            var manager = manager(sampleCalls);
            var effect = launch(manager, definition(true, 1.0, deadline.recoverySeconds,
                    deadline.fadeStart, deadline.fadeEnd), 100L + index);

            assertNotNull(effect.groundCompressionPlayback);
            assertTrue(effect.groundCompressionPlayback.enabled());
            assertTrue(effect.groundCompressionPlayback.samplerCallCount() > 0);
            long setupSamples = effect.groundCompressionPlayback.samplerCallCount();
            assertEquals(setupSamples, sampleCalls[0]);
            assertEquals(deadline.expectedEnd, Math.max(effect.airTunnelPlayback.endTime(),
                    effect.groundCompressionPlayback.endTime()), 1e-9);

            advanceTo(manager, effect, deadline.expectedEnd - 0.01);
            assertEquals(0, manager.failureCount(), "manager must not hide a tick failure by removing the effect");
            assertEquals(setupSamples, effect.groundCompressionPlayback.samplerCallCount(),
                    "manager ticks must not resample terrain");
            assertEquals(setupSamples, sampleCalls[0], "manager ticks must not invoke the sampler after setup");
            assertEquals(1, manager.activeCount(), "effect must remain active just before the later deadline");
            assertFalse(effect.isFinished());

            advanceTo(manager, effect, deadline.expectedEnd + 0.01);
            assertEquals(0, manager.failureCount(), "normal tail completion must not be caused by a manager failure");
            assertEquals(setupSamples, effect.groundCompressionPlayback.samplerCallCount(),
                    "manager ticks must not resample terrain");
            assertEquals(setupSamples, sampleCalls[0], "manager ticks must not invoke the sampler after setup");
            assertEquals(0, manager.activeCount(), "manager must remove effect after the later deadline");
            assertTrue(effect.isFinished());
        }
    }

    @Test
    void pausingCompletedBodyRetainsGroundTailUntilResumedDeadline() throws Exception {
        int[] sampleCalls = {0};
        var manager = manager(sampleCalls);
        var effect = launch(manager, definition(true, 1.0, 2.50, 0.19, 0.53), 201L);
        assertNotNull(effect.groundCompressionPlayback);
        long setupSamples = effect.groundCompressionPlayback.samplerCallCount();
        assertTrue(setupSamples > 0);
        assertEquals(setupSamples, sampleCalls[0]);
        double tailEnd = Math.max(effect.airTunnelPlayback.endTime(), effect.groundCompressionPlayback.endTime());
        assertEquals(2.66, tailEnd, 1e-9);

        advanceTo(manager, effect, 0.80);
        assertEquals(1, manager.activeCount());
        double pausedAt = effect.core().effectTimeSeconds();
        effect.setPaused(true);
        manager.tick(5.0);
        assertEquals(0, manager.failureCount());
        assertEquals(setupSamples, effect.groundCompressionPlayback.samplerCallCount(), "pause must not resample terrain");
        assertEquals(setupSamples, sampleCalls[0], "pause must not invoke the terrain sampler");
        assertEquals(pausedAt, effect.core().effectTimeSeconds(), 1e-12);
        assertEquals(1, manager.activeCount(), "a paused ground tail remains retained across manager ticks");
        assertFalse(effect.isFinished());

        effect.setPaused(false);
        advanceTo(manager, effect, tailEnd + 0.01);
        assertEquals(0, manager.failureCount());
        assertEquals(setupSamples, effect.groundCompressionPlayback.samplerCallCount(), "resume must not resample terrain");
        assertEquals(setupSamples, sampleCalls[0], "resume must not invoke the terrain sampler");
        assertEquals(0, manager.activeCount());
        assertTrue(effect.isFinished());
    }

    @Test
    void stopAllImmediatelyRemovesAnActiveGroundTail() throws Exception {
        int[] sampleCalls = {0};
        var manager = manager(sampleCalls);
        var effect = launch(manager, definition(true, 1.0, 2.50, 0.19, 0.53), 301L);
        assertNotNull(effect.groundCompressionPlayback);
        assertTrue(sampleCalls[0] > 0);

        manager.stopAll();

        assertEquals(0, manager.failureCount());
        assertEquals(0, manager.activeCount());
        assertTrue(effect.isFinished());
    }

    @Test
    void disabledAndInvisibleGroundDoNotSampleOrExtendManagerLifetime() throws Exception {
        for (boolean enabled : new boolean[]{false, true}) {
            int[] sampleCalls = {0};
            var manager = manager(sampleCalls);
            double opacity = enabled ? 0.0 : 1.0;
            var effect = launch(manager, definition(enabled, opacity, 8.0, 0.19, 0.53), enabled ? 402L : 401L);

            assertNull(effect.groundCompressionPlayback,
                    "disabled or zero-opacity ground must not create a playback tail");
            assertEquals(0, sampleCalls[0], "disabled or zero-opacity ground must not sample terrain");
            advanceTo(manager, effect, effect.airTunnelPlayback.endTime() + 0.01);
            assertEquals(0, manager.failureCount());
            assertEquals(0, manager.activeCount(), "without visible ground, only the air-tunnel deadline retains the effect");
            assertTrue(effect.isFinished());
        }
    }

    private static VdfRuntimeManager manager(int[] sampleCalls) {
        GroundCompressionPlayback.SurfaceSampler sampler = (x, z, out) -> {
            sampleCalls[0]++;
            out[0] = 64.0;
            out[1] = 0.45;
            out[2] = 0.35;
            out[3] = 0.25;
            return true;
        };
        return new VdfRuntimeManager(2, 64, VdfRuntimeManager.MAX_RIBBON_POINTS, sampler);
    }

    private static VdfInstance launch(VdfRuntimeManager manager, Model.Definition definition, long seed) {
        var request = new ProjectileRequest(ID, new Vec3(4, 64.5, -12), new Vec3(4, 64.5, 0), 75.0, seed);
        return manager.playProjectileDefinition(definition, request);
    }

    private static Model.Definition definition(boolean enabled, double opacityScale, double recoverySeconds,
                                               double fadeStart, double fadeEnd) throws Exception {
        var root = Path.of(System.getProperty("runrender.next.project"));
        var doc = JsonParser.parseString(Files.readString(root.resolve(ASSET))).getAsJsonObject();
        var aero = doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("aerodynamics");
        var overrides = new JsonObject();
        var tunnel = new JsonObject();
        tunnel.addProperty("wake_fade_start_after_flight_seconds", fadeStart);
        tunnel.addProperty("wake_fade_end_after_flight_seconds", fadeEnd);
        var ground = new JsonObject();
        ground.addProperty("enabled", enabled);
        ground.addProperty("opacity_scale", opacityScale);
        ground.addProperty("recovery_seconds", recoverySeconds);
        tunnel.add("ground", ground);
        overrides.add("air_tunnel", tunnel);
        aero.add("overrides", overrides);
        return VdfLoader.load(doc.toString());
    }

    private static void advanceTo(VdfRuntimeManager manager, VdfInstance effect, double targetTime) {
        int safety = 0;
        while (manager.activeCount() > 0 && effect.core().effectTimeSeconds() + 1e-12 < targetTime) {
            if (++safety > 2000) fail("manager did not advance to timeline " + targetTime);
            double remaining = targetTime - effect.core().effectTimeSeconds();
            manager.tick(Math.min(0.01, remaining));
        }
    }

    private record DeadlineCase(double recoverySeconds, double fadeStart, double fadeEnd, double expectedEnd) { }
}
