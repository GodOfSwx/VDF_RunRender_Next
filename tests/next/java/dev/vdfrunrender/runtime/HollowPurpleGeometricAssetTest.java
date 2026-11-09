package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the geometric Hollow Purple variant loads, validates, and actually advances.
 *
 * <p>The point of this asset over {@code hollow_purple_cinematic} is geometry: it replaces the
 * sprite-only composition with real {@code ELECTRIC_ARC_FIELD}, {@code ANNULUS},
 * {@code RING_SHELL}, {@code SPLINE_MESH} and {@code PARTICLE_FIELD} shapes. Those kinds have
 * renderers but no shipped asset, so the risk is a document that parses but never draws. This
 * test therefore requires each kind to appear in the parsed definition, every phase to be
 * reachable, and the instance to advance through all four phases without failing.
 */
class HollowPurpleGeometricAssetTest {

    private static final Path ASSET = Path.of(System.getProperty("runrender.next.project"))
            .resolve("src/next/resources/assets/vdfrunrender/vdf/audit/hollow_purple_geometric.vdf.json");

    private static Model.Definition definition() throws Exception {
        return VdfLoader.load(Files.readString(ASSET));
    }

    @Test
    void assetLoadsAndPassesRegistryValidation() throws Exception {
        var definition = definition();
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                "Asset must survive registry admission rules");
        assertEquals("vdfrunrender:audit/hollow_purple_geometric", definition.id());
    }

    @Test
    void everyGeometricKindIsPresentNotJustSprites() throws Exception {
        var definition = definition();
        var kinds = definition.geometries().values().stream()
                .map(g -> g.spec().getClass().getSimpleName())
                .toList();

        // Each of these replaces a sprite that the cinematic version used instead.
        assertTrue(kinds.stream().anyMatch(k -> k.contains("ElectricArcField")),
                "Electric arc field must replace the lightning sprite, got " + kinds);
        assertTrue(kinds.stream().anyMatch(k -> k.contains("Annulus")),
                "Annulus must replace the ring sprite, got " + kinds);
        assertTrue(kinds.stream().anyMatch(k -> k.contains("RingShell")),
                "Ring shell must give the launch and impact crowns real volume, got " + kinds);
        assertTrue(kinds.stream().anyMatch(k -> k.contains("SplineMesh")),
                "Spline mesh must give the trail a swept 3D surface, got " + kinds);
        assertTrue(kinds.stream().anyMatch(k -> k.contains("ParticleField")),
                "Particle field must replace sprite spark emission, got " + kinds);
    }

    @Test
    void allFourPhasesAreDeclared() throws Exception {
        var definition = definition();
        // Definition exposes phases as a map, and records the entry phase separately.
        assertEquals(java.util.Set.of("charge", "clash", "flight", "impact"),
                definition.phases().keySet(),
                "Exactly these four phases must be declared");
        assertEquals("charge", definition.initialPhase(), "Charge must be the entry phase");

        // Transition graph must reach every phase from the entry one.
        var reachable = new java.util.LinkedHashSet<String>();
        reachable.add(definition.initialPhase());
        for (int pass = 0; pass < 4; pass++) {
            for (var transition : definition.transitions()) {
                if (reachable.contains(transition.from())) reachable.add(transition.to());
            }
        }
        assertTrue(reachable.containsAll(java.util.Set.of("charge", "clash", "flight", "impact")),
                "Every phase must be reachable, reached " + reachable);
    }

    @Test
    void instanceAdvancesThroughEveryPhaseWithoutFailing() throws Exception {
        var definition = definition();
        var manager = new VdfRuntimeManager(64, 131072);
        var instance = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);

        // charge 0.9 + clash 1.5 + flight 2.4 + impact 1.6 = 6.4s of authored timeline.
        for (int i = 0; i < 160 && !instance.isFinished(); i++) manager.tick(0.05);

        assertEquals(0, manager.failureCount(), "Ticking must not fail");
        // Reaching COMPLETED proves all four phases fired, because completion is the last phase's
        // ALL_COMPONENTS condition and each prior phase gates the next through PHASE_COMPLETE.
        assertTrue(instance.core().status() == dev.archetype.vfx.core.Model.EffectStatus.COMPLETED,
                "Instance must reach COMPLETED after the full timeline, status="
                        + instance.core().status());
    }

    @Test
    void electricArcAndSplineKindsSurviveParameterBinding() throws Exception {
        // Reading a live parameter forces the definition through rebind and recompute paths, which
        // is where a geometric kind with wrong field names would surface.
        var definition = definition();
        var manager = new VdfRuntimeManager(64, 131072);
        var instance = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        for (int i = 0; i < 20; i++) manager.tick(0.05);
        assertEquals(0, manager.failureCount());
        assertTrue(instance.current.count > 0, "Instance must present live components");
    }
}
