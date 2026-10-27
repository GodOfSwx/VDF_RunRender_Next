package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class CurveSpecContractTest {
    private static String particleFixture() throws Exception {
        return Files.readString(Path.of("examples/particle_simulation.vdf.json"));
    }

    @Test void canonicalDriverKeysMatchLegacyTypedAliasesAndApplyDefaults() throws Exception {
        var oldDoc = JsonParser.parseString(Files.readString(Path.of("examples/golden_dome.vdf.json"))).getAsJsonObject();
        var newDoc = oldDoc.deepCopy();
        String aliases = "[{\"property\":\"material.emission\",\"scalar_keys\":[[0,1],[2,5]]},"
                + "{\"property\":\"transform.scale\",\"scalar_keys\":[[0,0.5],[2,2]]}]";
        String canonical = "[{\"property\":\"material.emission\",\"keys\":[{\"time\":0,\"value\":1},{\"time\":2,\"value\":5}]},"
                + "{\"property\":\"transform.scale\",\"keys\":[{\"time\":0,\"value\":[0.5,0.5,0.5]},{\"time\":2,\"value\":[2,2,2]}]}]";
        oldDoc.getAsJsonArray("components").get(0).getAsJsonObject().add("drivers", JsonParser.parseString(aliases));
        newDoc.getAsJsonArray("components").get(0).getAsJsonObject().add("drivers", JsonParser.parseString(canonical));

        var legacy = VdfLoader.load(oldDoc.toString()).components().get("projectile").drivers();
        var current = VdfLoader.load(newDoc.toString()).components().get("projectile").drivers();
        assertEquals(2, current.size());
        assertEquals(Model.Clock.PHASE_TIME, current.get(0).clock());
        assertEquals(Model.Interpolation.LINEAR, current.get(0).interpolation());
        assertEquals(legacy.get(0).scalar(1), current.get(0).scalar(1), 1e-12);
        assertEquals(legacy.get(1).vector(1), current.get(1).vector(1));
        assertEquals(3.0, current.get(0).scalar(1), 1e-12);
        assertEquals(new Model.Vec3(1.25, 1.25, 1.25), current.get(1).vector(1));
        assertEquals(1.0, current.get(0).scalar(-10), 1e-12);
        assertEquals(5.0, current.get(0).scalar(10), 1e-12);
    }

    @Test void migrationCanonicalizesLegacyParticleColorAndDriverCurvesWithoutChangingSamples() throws Exception {
        String source = particleFixture();
        var sourceDoc = JsonParser.parseString(source).getAsJsonObject();
        var particleInput = sourceDoc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        particleInput.add("size_over_life", JsonParser.parseString("{\"interpolation\":\"EASE_IN\","
                + "\"keyframes\":[{\"time\":0,\"value\":0.5},{\"time\":1,\"value\":1}]}"));
        sourceDoc.getAsJsonArray("components").get(0).getAsJsonObject().add("drivers", JsonParser.parseString(
                "[{\"property\":\"material.emission\",\"scalar_keys\":[[0,1],[2,5]]}]"));
        source = sourceDoc.toString();

        var before = VdfLoader.load(source);
        var result = VdfCurveMigration.migrate(source);
        var after = VdfLoader.load(result.json());
        var beforeSimulation = before.components().get("spark_emitter").emission().particleSimulation();
        var afterSimulation = after.components().get("spark_emitter").emission().particleSimulation();
        assertEquals(beforeSimulation.sizeOverLife().sample(0.35f), afterSimulation.sizeOverLife().sample(0.35f), 1e-6);
        assertEquals(beforeSimulation.opacityOverLife().sample(0.8f), afterSimulation.opacityOverLife().sample(0.8f), 1e-6);
        float[] beforeColor = new float[4], afterColor = new float[4];
        beforeSimulation.colorOverLife().sample(0.42f, beforeColor, 0);
        afterSimulation.colorOverLife().sample(0.42f, afterColor, 0);
        assertArrayEquals(beforeColor, afterColor, 1e-6f);
        assertEquals(before.components().get("spark_emitter").drivers().getFirst().scalar(1),
                after.components().get("spark_emitter").drivers().getFirst().scalar(1), 1e-12);

        assertTrue(result.changes().stream().anyMatch(change -> change.action().equals("PAIR_TO_KEY_OBJECT")));
        assertTrue(result.changes().stream().anyMatch(change -> change.action().equals("COLOR_KEY_TO_VALUE")));
        assertTrue(result.changes().stream().anyMatch(change -> change.action().equals("DRIVER_KEYS_TO_CANONICAL")));
        assertTrue(result.changes().stream().anyMatch(change -> change.action().equals("ALIAS_TO_CANONICAL")));
        var migrated = JsonParser.parseString(result.json()).getAsJsonObject();
        var particle = migrated.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        assertTrue(particle.getAsJsonObject("size_over_life").getAsJsonArray("keys").get(0).isJsonObject());
        assertTrue(particle.getAsJsonObject("color_over_life").getAsJsonArray("keys")
                .get(0).getAsJsonObject().has("value"));
        assertTrue(migrated.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonArray("drivers").get(0).getAsJsonObject().has("keys"));
    }

    @Test void everyLegacyParticleExampleStillLoadsAfterExplicitMigration() throws Exception {
        for (String fixture : new String[]{"particle_simulation.vdf.json", "particle_simulation_v2.vdf.json",
                "particle_trails.vdf.json"}) {
            String source = Files.readString(Path.of("examples", fixture));
            var migration = VdfCurveMigration.migrate(source);
            assertFalse(migration.changes().isEmpty(), fixture);
            assertDoesNotThrow(() -> VdfLoader.load(migration.json()), fixture);
        }
    }

    @Test void migrationRejectsConflictingAliasesInsteadOfSilentlyChoosingOne() throws Exception {
        var doc = JsonParser.parseString(particleFixture()).getAsJsonObject();
        var simulation = doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.add("size_over_life", JsonParser.parseString("{\"keys\":[{\"time\":0,\"value\":1}],"
                + "\"keyframes\":[{\"time\":0,\"value\":1}]}"));
        assertThrows(CoreException.class, () -> VdfCurveMigration.migrate(doc.toString()));
    }
}
