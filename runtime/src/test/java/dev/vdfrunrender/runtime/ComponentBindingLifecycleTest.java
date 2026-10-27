package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class ComponentBindingLifecycleTest {

    @Test
    void testBindingLifecycleDoesNotSwitchComponentOnFinish() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:lifecycle_no_switch",
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "warhead", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {}, "aerodynamics": { "enabled": true } },
                { "id": "secondary", "role": "DECORATIVE", "geometry": "g", "material": "m", "drivers": [], "emission": {} }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["warhead", "secondary"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        assertEquals("warhead", instance.getAerodynamicBoundComponentId());

        // Stop instance - bound component ID must remain stable, never switching to secondary
        instance.stop();
        assertEquals("warhead", instance.getAerodynamicBoundComponentId());
    }

    @Test
    void testLegacyAdapterBindsCandidateIdAndPreservesIt() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:legacy_bind_candidate",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "bullet", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {} }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["bullet"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 102L);

        assertEquals("bullet", instance.getAerodynamicBoundComponentId());
    }

    @Test
    void testExplicitDisabledYieldsNullBoundComponentId() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:explicit_disabled_null",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "paths": [], "geometries": [{"id": "g", "kind": "BILLBOARD"}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "head", "role": "CORE", "geometry": "g", "material": "m", "drivers": [], "emission": {}, "aerodynamics": { "enabled": false } }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [{"id": "p", "components": ["head"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 103L);

        assertNull(instance.getAerodynamicBoundComponentId());
    }

    @Test
    void testWarheadBindingIdentityIsolationFromHead() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:isolation_from_head",
              "parameters": {
                "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"}
              },
              "paths": [
                { "id": "p_head", "kind": "LINEAR", "space": "LOCAL", "start": [10, 0, 0], "end": [10, 0, 100] },
                { "id": "p_warhead", "kind": "LINEAR", "space": "LOCAL", "start": [50, 0, 0], "end": [50, 0, 100] }
              ],
              "geometries": [{"id": "g", "kind": "BILLBOARD", "width": 1.0, "height": 1.0}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "head", "role": "DECORATIVE", "geometry": "g", "material": "m", "path": "p_head", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }, "aerodynamics": { "enabled": false } },
                { "id": "warhead", "role": "CORE", "geometry": "g", "material": "m", "path": "p_warhead", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }, "aerodynamics": { "enabled": true, "preset": "high_altitude_hypersonic" } }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head", "warhead"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.5), 104L);

        assertEquals("warhead", instance.getAerodynamicBoundComponentId());

        instance.tick(0.05);
        instance.aerodynamicMailbox.poll();
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();

        // 1. Aerodynamic identity and apex strictly bound to warhead at X=50, not head at X=10
        int boundRow = instance.findBoundOrHeadRow(instance.current);
        assertEquals("warhead", instance.current.ids[boundRow]);
        instance.sampleComponent(boundRow, 1.0f);
        assertEquals(50.0, instance.sample.x, 1e-4);
        assertEquals(50.0, snapshot.shockApexX, 1.0);

        // 2. Effect-wide RenderBounds must enclose both components (head at X=10 and warhead at X=50)
        var bounds = new dev.vdfrunrender.render.RenderBounds();
        bounds.sample(instance, 1.0f);
        assertFalse(bounds.isUnknown(), "RenderBounds must not be unknown");
        assertTrue(bounds.minX() <= 10.0, "RenderBounds minX must enclose head at X=10: got " + bounds.minX());
        assertTrue(bounds.maxX() >= 50.0, "RenderBounds maxX must enclose warhead at X=50: got " + bounds.maxX());
    }

    @Test
    void testBoundComponentDeathPreservesLingeringWithoutFallback() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:death_lingering_no_fallback",
              "parameters": {
                "mach": {"default": 3.0, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
                "wake_spacing": {"default": 2.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
                "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"}
              },
              "paths": [
                { "id": "p_boost", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 50] },
                { "id": "p_cruise", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 50], "end": [0, 0, 100] }
              ],
              "geometries": [{"id": "g", "kind": "BILLBOARD", "width": 1.0, "height": 1.0}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "warhead", "role": "CORE", "geometry": "g", "material": "m", "path": "p_boost", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 0.1 }, "aerodynamics": { "enabled": true, "preset": "high_altitude_hypersonic" } },
                { "id": "secondary", "role": "DECORATIVE", "geometry": "g", "material": "m", "path": "p_cruise", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 } }
              ],
              "composition": {
                "initial_phase": "boost",
                "phases": [
                  {"id": "boost", "components": ["warhead"], "completion": { "kind": "ALL_COMPONENTS" }},
                  {"id": "cruise", "components": ["secondary"], "completion": { "kind": "ALL_COMPONENTS" }}
                ],
                "transitions": [
                  {"id": "arrive", "from": "boost", "to": "cruise", "trigger": { "kind": "PHASE_COMPLETE" }}
                ]
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 3.0), 105L);

        assertEquals("warhead", instance.getAerodynamicBoundComponentId());

        // Step 1: Active during boost phase
        instance.tick(0.05);
        assertTrue(instance.isBoundComponentAlive(instance.current), "warhead must be alive during boost");
        instance.aerodynamicMailbox.poll();
        var snap1 = instance.aerodynamicMailbox.getReaderBuffer();
        assertTrue(snap1.projectileAlive, "projectileAlive must be true during boost");
        assertTrue(snap1.active, "snapshot must be active during boost");

        // Step 2: Advance past 0.1s to trigger phase transition to cruise
        instance.tick(0.08); // Total time = 0.13s, phase is now cruise
        assertEquals("cruise", instance.current.phaseId);

        // Bound component ID is preserved and NEVER switches to secondary
        assertEquals("warhead", instance.getAerodynamicBoundComponentId());
        // In cruise phase, warhead is absent: findBoundOrHeadRow must return -1 without falling back to secondary
        assertEquals(-1, instance.findBoundOrHeadRow(instance.current), "findBoundOrHeadRow must return -1 when bound component is dead, never falling back to secondary");
        assertFalse(instance.isBoundComponentAlive(instance.current), "isBoundComponentAlive must be false after warhead finishes");

        instance.aerodynamicMailbox.poll();
        var snap2 = instance.aerodynamicMailbox.getReaderBuffer();
        assertFalse(snap2.projectileAlive, "projectileAlive must be false when bound component dies");
        // Wake tail lingering preserves active state and prevents premature termination
        assertTrue(snap2.active, "snapshot.active must remain true while wake pulses linger");
        assertTrue(instance.wakePlayback.hasActiveTail(), "wakePlayback must retain active lingering tail");
        assertFalse(instance.isFinished(), "instance must remain alive while wake tail decays");
    }

    @Test
    void testProductionCollisionHostStrictlyFeedsBoundComponentAndPreservesLingering() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:production_collision_isolation",
              "parameters": {
                "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
                "wake_spacing": {"default": 1.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
                "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"}
              },
              "paths": [
                { "id": "p_head", "kind": "LINEAR", "space": "LOCAL", "start": [10, 0, 0], "end": [10, 0, 100] },
                { "id": "p_warhead", "kind": "LINEAR", "space": "LOCAL", "start": [50, 0, 0], "end": [50, 0, 100] }
              ],
              "geometries": [{"id": "g", "kind": "BILLBOARD", "width": 1.0, "height": 1.0}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "head", "role": "DECORATIVE", "geometry": "g", "material": "m", "path": "p_head", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }, "aerodynamics": { "enabled": false } },
                { "id": "warhead", "role": "CORE", "geometry": "g", "material": "m", "path": "p_warhead", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 0.1 }, "aerodynamics": { "enabled": true, "preset": "high_altitude_hypersonic" } }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head", "warhead"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": [
                  { "id": "on_impact", "from": "flight", "to": "flight", "trigger": { "kind": "SIGNAL", "signal": "impact" }, "anchor": { "component": "head", "pose": "CURRENT" } }
                ]
              }
            }
            """;
        var def = VdfLoader.load(json);
        var manager = new VdfRuntimeManager(16, 4096);
        // Custom collision query returning null (distinct from singleton ParticleCollisionQuery.NONE)
        manager.setParticleCollisionQuery((from, to, radius, owner) -> null);

        var instance = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.5), 201L);
        assertEquals("warhead", instance.getAerodynamicBoundComponentId());

        // Step 1: Tick under manager with active warhead
        manager.tick(0.05);

        // Verify trajectory history and wake were recorded strictly at warhead (X=50), never at head (X=10)
        assertNotNull(instance.trajectoryHistory);
        assertTrue(instance.trajectoryHistory.getSampleCount() > 0, "Trajectory history must have recorded samples");
        assertEquals(50.0, instance.trajectoryHistory.getHeadPosX(), 1e-4, "Trajectory history head X must be 50.0, not 10.0");

        // Verify wake pulses are at X=50
        assertNotNull(instance.wakePlayback);
        var coord = instance.wakePlayback.coordinator();
        assertNotNull(coord);
        assertTrue(coord.getActiveDomeCount() > 0, "Wake pulses must have been emitted for warhead");
        for (int i = 0; i < coord.getMaxSlots(); i++) {
            if (coord.isDomeActive(i)) {
                assertEquals(50.0, coord.getDomePosX(i), 1e-4, "Wake pulse X must be 50.0 (warhead), never 10.0 (head)");
            }
        }

        // Step 2: Advance past warhead lifetime (0.1s total -> tick another 0.06s to reach 0.11s)
        // warhead has ended, but head at X=10 continues moving!
        manager.tick(0.06);

        // Warhead is no longer alive
        assertFalse(instance.isBoundComponentAlive(instance.current), "warhead must be inactive/dead after 0.1s");
        // Head is still active at X=10
        int headRow = -1;
        for (int i = 0; i < instance.current.count; i++) {
            if ("head".equals(instance.current.ids[i])) { headRow = i; break; }
        }
        assertTrue(headRow >= 0 && instance.current.states[headRow] == dev.archetype.vfx.core.Model.ComponentStatus.ACTIVE, "head component remains active");

        // Step 3: Tick further while head moves at X=10. No new pulses must be emitted from head!
        manager.tick(0.05);

        for (int i = 0; i < coord.getMaxSlots(); i++) {
            if (coord.isDomeActive(i)) {
                assertEquals(50.0, coord.getDomePosX(i), 1e-4, "No wake pulse may ever originate from head at X=10");
            }
        }

        // Lingering tail lifecycle is maintained
        assertTrue(instance.wakePlayback.hasActiveTail(), "Lingering tail must be maintained while pulses decay");
    }

    @Test
    void testProductionCollisionHitRecordsBoundCoordinatesNotAnchorContact() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:production_collision_hit_isolation",
              "parameters": {
                "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
                "wake_spacing": {"default": 1.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
                "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"}
              },
              "paths": [
                { "id": "p_head", "kind": "LINEAR", "space": "LOCAL", "start": [10, 0, 0], "end": [10, 0, 100] },
                { "id": "p_warhead", "kind": "LINEAR", "space": "LOCAL", "start": [50, 0, 0], "end": [50, 0, 100] }
              ],
              "geometries": [{"id": "g", "kind": "BILLBOARD", "width": 1.0, "height": 1.0}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "head", "role": "DECORATIVE", "geometry": "g", "material": "m", "path": "p_head", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 }, "aerodynamics": { "enabled": false } },
                { "id": "warhead", "role": "CORE", "geometry": "g", "material": "m", "path": "p_warhead", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 0.1 }, "aerodynamics": { "enabled": true } }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["head", "warhead"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": [
                  { "id": "on_impact", "from": "flight", "to": "flight", "trigger": { "kind": "SIGNAL", "signal": "impact" }, "anchor": { "component": "head", "pose": "CURRENT" } }
                ]
              }
            }
            """;
        var def = VdfLoader.load(json);
        var manager = new VdfRuntimeManager(16, 4096);
        // Collision query reports hit along head's path at fraction = 0.5
        manager.setParticleCollisionQuery((from, to, radius, owner) -> {
            if (from.x <= 15.0) { // hit on head anchor
                return new ParticleCollisionQuery.Hit(0.5, from.lerp(to, 0.5), new Vec3(0, 0, -1));
            }
            return null;
        });

        var instance = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.5), 202L);
        manager.tick(0.05);

        // The collision was processed for head (anchor)
        assertEquals(1, instance.particleFeatures.collisions());

        // But aerodynamic feed strictly recorded warhead at X >= 50, never at head contact X=10!
        assertNotNull(instance.trajectoryHistory);
        assertTrue(instance.trajectoryHistory.getHeadPosX() >= 50.0, "Trajectory history head X must be at warhead (>= 50.0), never 10.0 (head hit)");
        var coord = instance.wakePlayback.coordinator();
        assertTrue(coord.getActiveDomeCount() > 0, "Wake pulses must have been emitted for warhead upon hit");
        for (int i = 0; i < coord.getMaxSlots(); i++) {
            if (coord.isDomeActive(i)) {
                assertTrue(coord.getDomePosX(i) >= 50.0, "Wake pulse must be >= 50.0 (warhead), not collision position at X=10");
            }
        }
    }

    @Test
    void testLegacySphereAutoInfersDetachedBowShockRegime() {
        String json = """
            {
              "vdf_version": 1,
              "id": "legacy:sphere_inference",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "parameters": {
                "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"}
              },
              "paths": [
                { "id": "p", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 50] }
              ],
              "geometries": [{"id": "g_sphere", "kind": "SPHERE", "radius": 0.5}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "core_sphere", "role": "CORE", "geometry": "g_sphere", "material": "m", "path": "p", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 } }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["core_sphere"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.5), 203L);

        // GeometryExtractor extracted bluntness = 1.0 and coneHalfAngleRad = PI/2 (90 deg) for Sphere
        assertEquals(1.0, instance.aerodynamicGeometry.bluntness, 1e-6);
        assertEquals(Math.PI * 0.5, instance.aerodynamicGeometry.coneHalfAngleRad, 1e-6);

        // Since legacy spec kept bluntness and cone angle absent, boundGeometry auto-inferred them
        assertNotNull(instance.boundGeometry);
        assertEquals(1.0, instance.boundGeometry.getNoseBluntness(), 1e-6, "Auto-inferred nose bluntness must be 1.0 for sphere");
        assertEquals(Math.PI * 0.5, instance.boundGeometry.getConeHalfAngleRad(), 1e-6, "Auto-inferred cone half angle must be 90 deg for sphere");

        // Tick and verify published shock regime is DETACHED_BOW (not ATTACHED_CONE!)
        instance.tick(0.05);
        instance.aerodynamicMailbox.poll();
        var snapshot = instance.aerodynamicMailbox.getReaderBuffer();
        assertEquals(dev.archetype.vfx.core.wake.ShockRegime.DETACHED_BOW, snapshot.regime,
                "Sphere at Mach 2.5 must classify as DETACHED_BOW shock regime");
    }

    @Test
    void testLegacySphereWithExplicitConeAnglePreservesAuthoredValue() {
        String json = """
            {
              "vdf_version": 1,
              "id": "legacy:sphere_with_override",
              "metadata": { "procedural_profile": "runrender:aerodynamics" },
              "parameters": {
                "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
                "cone_half_angle": {"default": 25.0, "min": 1.0, "max": 90.0, "mutability": "RUNTIME"}
              },
              "paths": [
                { "id": "p", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 50] }
              ],
              "geometries": [{"id": "g_sphere", "kind": "SPHERE", "radius": 0.5}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                { "id": "core_sphere", "role": "CORE", "geometry": "g_sphere", "material": "m", "path": "p", "drivers": [], "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 } }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [{"id": "flight", "components": ["core_sphere"], "completion": { "kind": "ALL_COMPONENTS" }}],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.5), 204L);

        // Authored cone_half_angle of 25 deg must be preserved on boundGeometry
        assertNotNull(instance.boundGeometry);
        assertEquals(Math.toRadians(25.0), instance.boundGeometry.getConeHalfAngleRad(), 1e-6,
                "Explicit authored cone_half_angle of 25 degrees must be preserved");
    }
}
