package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HollowPurpleWakeTest {
    private static final Path SCENES = Path.of(System.getProperty("runrender.next.project"),
            "runtime/src/main/resources/assets/vdfrunrender/vdf/audit");

    @org.junit.jupiter.api.Test
    void cinematicSceneLoadsCleanly() throws Exception {
        var json = Files.readString(SCENES.resolve("hollow_purple_cinematic.vdf.json"));
        var def = VdfLoader.load(json, Map.of());
        VdfDefinitionRegistry.validate(def);
    }

    @ParameterizedTest
    @ValueSource(strings = {"flight_wake", "flight_wind_tunnel"})
    void channelKeepsEmittingWakeNearTheEndOfFlight(String component) throws Exception {
        var effect = start("hollow_purple_channel", Map.of());
        effect.advance(1.95);
        effect.advance(.7);

        assertFreshWake(effect, component);
    }

    @ParameterizedTest
    @CsvSource({"24,28,0.7", "40,20,1.75"})
    void blastKeepsEmittingWakeForItsConfiguredFlight(double range, double speed, double sampleTime) throws Exception {
        var effect = start("hollow_purple_blast", Map.of("range", range, "speed", speed));
        effect.advance(sampleTime);

        assertFreshWake(effect, "spark_wake");
    }

    private static CoreEffectInstance start(String scene, Map<String, Double> parameters) throws Exception {
        var definition = VdfLoader.load(Files.readString(SCENES.resolve(scene + ".vdf.json")), parameters);
        return CoreEffectInstance.start(definition, Model.Vec3.ZERO,
                (space, point, anchor, time) -> anchor.add(point));
    }

    private static void assertFreshWake(CoreEffectInstance effect, String component) {
        var frame = new CoreEffectInstance.FrameBuffer(effect.definition().components().size());
        var particles = new CoreEffectInstance.ParticleFrameBuffer(2048);
        effect.snapshotInto(frame);
        effect.snapshotParticlesInto(particles);

        assertEquals("flight", frame.phaseId);
        boolean fresh = false;
        for (int i = 0; i < particles.count; i++) {
            if (component.equals(particles.componentIds[i]) && particles.age[i] < .1) {
                fresh = true;
                break;
            }
        }
        assertTrue(fresh, component + " must keep spawning fresh particles while the projectile is still flying");
    }
}
