package dev.archetype.vfx.core;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;
import static org.junit.jupiter.api.Assertions.*;

public final class CoreUpgradeTest {

    private static JsonObject base() throws Exception {
        return JsonParser.parseString(Files.readString(Path.of("examples/golden_dome.vdf.json"))).getAsJsonObject();
    }

    private static Model.Path path(String fields) throws Exception {
        var d = base();
        d.getAsJsonArray("paths").set(0, JsonParser.parseString("{\"id\":\"projectile_path\"," + fields + "}"));
        return VdfLoader.load(d.toString()).paths().get("projectile_path");
    }

    @Test
    public void testArcLengthOnAllCurves() throws Exception {
        // Orbit path with ARC_LENGTH
        var orbitArc = path("\"kind\":\"ORBIT\",\"center\":[0,0,0],\"radius\":5,\"turns\":1,\"axis\":\"Y\",\"parameterization\":\"ARC_LENGTH\"");
        assertEquals(5.0, orbitArc.evaluate(0.0).x(), 1e-6);
        assertEquals(0.0, orbitArc.evaluate(0.25).x(), 1e-4);
        assertEquals(5.0, orbitArc.evaluate(0.25).z(), 1e-4);

        // Helix path with ARC_LENGTH
        var helixArc = path("\"kind\":\"HELIX\",\"center\":[0,0,0],\"radius\":3,\"height\":10,\"turns\":2,\"axis\":\"Y\",\"parameterization\":\"ARC_LENGTH\"");
        assertEquals(0.0, helixArc.evaluate(0.0).y(), 1e-6);
        assertEquals(5.0, helixArc.evaluate(0.5).y(), 1e-3);
        assertEquals(10.0, helixArc.evaluate(1.0).y(), 1e-6);

        // Spiral path with ARC_LENGTH
        var spiralArc = path("\"kind\":\"SPIRAL\",\"center\":[0,0,0],\"start_radius\":4,\"end_radius\":0,\"turns\":2,\"height\":0,\"axis\":\"Y\",\"parameterization\":\"ARC_LENGTH\"");
        assertEquals(4.0, spiralArc.evaluate(0.0).x(), 1e-6);
        assertEquals(0.0, spiralArc.evaluate(1.0).x(), 1e-6);
        assertEquals(0.0, spiralArc.evaluate(1.0).z(), 1e-6);

        // Unequal Cubic Bezier with ARC_LENGTH
        String segs = "\"segments\":[{\"p0\":[0,0,0],\"p1\":[0,0,0],\"p2\":[20,0,0],\"p3\":[20,0,0]},{\"p0\":[20,0,0],\"p1\":[20,0,0],\"p2\":[22,0,0],\"p3\":[22,0,0]}]";
        var bezierArc = path("\"kind\":\"CUBIC_BEZIER\",\"parameterization\":\"ARC_LENGTH\"," + segs);
        assertEquals(11.0, bezierArc.evaluate(0.5).x(), 1e-4);
        assertEquals(21.78, bezierArc.evaluate(0.99).x(), 1e-3);
    }

    @Test
    public void testSignalPayloadOrientationAndSurfaceNormal() throws Exception {
        var doc = base();
        // Index 1 is dome in impact phase
        doc.getAsJsonArray("components").get(1).getAsJsonObject().addProperty("orientation", "SURFACE_NORMAL");

        var transition = doc.getAsJsonObject("composition").getAsJsonArray("transitions").get(0).getAsJsonObject();
        transition.add("trigger", JsonParser.parseString("{\"kind\":\"SIGNAL\",\"signal\":\"impact\"}"));
        transition.remove("anchor");

        var def = VdfLoader.load(doc.toString());
        var instance = CoreEffectInstance.start(def);

        // Signal collision with vertical wall normal pointing +X and direction -X
        var wallNormal = new Vec3(1, 0, 0);
        var dir = new Vec3(-1, 0, 0);
        var hitPos = new Vec3(10, 5, 2);
        var payload = new CoreEffectInstance.SignalPayload(hitPos, wallNormal, dir, Map.of());

        var frame = instance.signal("impact", payload);
        assertEquals("impact", frame.phaseId());
        assertEquals(hitPos, frame.phaseAnchor());
        assertEquals(wallNormal, instance.anchorNormal());
        assertEquals(dir, instance.anchorDirection());

        // Frame buffer checks
        var buf = instance.newFrameBuffer();
        instance.snapshotInto(buf);
        assertEquals(1.0, buf.anchorNormalX, 1e-6);
        assertEquals(0.0, buf.anchorNormalY, 1e-6);
        assertEquals(0.0, buf.anchorNormalZ, 1e-6);
        assertEquals(-1.0, buf.anchorDirX, 1e-6);

        // Component with SURFACE_NORMAL forward vector should point along wall normal (+X)
        var impactComp = frame.components().getFirst();
        assertEquals(1.0, impactComp.properties().forward().x(), 1e-6);
        assertEquals(0.0, impactComp.properties().forward().y(), 1e-6);
        assertEquals(0.0, impactComp.properties().forward().z(), 1e-6);
    }

    @Test
    public void testParameterUpdatePolicies() throws Exception {
        var doc = base();
        doc.add("parameters", JsonParser.parseString("{\"dur\":2.0}"));
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").add("element_lifetime_seconds", JsonParser.parseString("{\"parameter\":\"dur\"}"));
        doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("completion", JsonParser.parseString("{\"kind\":\"COMPONENT\",\"component\":\"projectile\"}"));
        var def = VdfLoader.load(doc.toString());

        // 1. PRESERVE_PROGRESS: duration doubled from 2.0 to 4.0 at phaseTime 1.0 -> phaseTime becomes 2.0
        var instProgress = CoreEffectInstance.start(def);
        instProgress.advance(1.0);
        instProgress.updateParameters(Map.of("dur", 4.0), CoreEffectInstance.ParameterUpdatePolicy.PRESERVE_PROGRESS);
        var snapProgress = instProgress.snapshot();
        assertEquals(2.0, snapProgress.phaseTimeSeconds(), 1e-6);
        assertEquals(0.5, snapProgress.components().getFirst().pathProgress(), 1e-6);

        // 2. PRESERVE_TIME: duration doubled from 2.0 to 4.0 at phaseTime 1.0 -> phaseTime remains 1.0 (progress drops to 0.25)
        var instTime = CoreEffectInstance.start(def);
        instTime.advance(1.0);
        instTime.updateParameters(Map.of("dur", 4.0), CoreEffectInstance.ParameterUpdatePolicy.PRESERVE_TIME);
        var snapTime = instTime.snapshot();
        assertEquals(1.0, snapTime.phaseTimeSeconds(), 1e-6);
        assertEquals(0.25, snapTime.components().getFirst().pathProgress(), 1e-6);

        // 3. RESTART_PHASE: phaseTime resets to 0
        var instRestart = CoreEffectInstance.start(def);
        instRestart.advance(1.0);
        instRestart.updateParameters(Map.of("dur", 4.0), CoreEffectInstance.ParameterUpdatePolicy.RESTART_PHASE);
        var snapRestart = instRestart.snapshot();
        assertEquals(0.0, snapRestart.phaseTimeSeconds(), 1e-6);
        assertEquals(0.0, snapRestart.components().getFirst().pathProgress(), 1e-6);

        // A TIME_REACHED transition can end a COMPONENT-completed phase earlier than the
        // component lifetime. Preserve progress against the actual deterministic exit.
        var timedDoc = base();
        timedDoc.add("parameters", JsonParser.parseString("{\"gate\":2.0}"));
        timedDoc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").addProperty("element_lifetime_seconds", 10.0);
        timedDoc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject()
                .add("completion", JsonParser.parseString("{\"kind\":\"COMPONENT\",\"component\":\"projectile\"}"));
        timedDoc.getAsJsonObject("composition").getAsJsonArray("transitions").get(0).getAsJsonObject()
                .add("trigger", JsonParser.parseString("{\"kind\":\"TIME_REACHED\",\"seconds\":{\"parameter\":\"gate\"}}"));
        var timedDef = VdfLoader.load(timedDoc.toString());
        var timedInstance = CoreEffectInstance.start(timedDef);
        timedInstance.advance(0.5);
        timedInstance.updateParameters(Map.of("gate", 4.0), CoreEffectInstance.ParameterUpdatePolicy.PRESERVE_PROGRESS);
        assertEquals(1.0, timedInstance.snapshot().phaseTimeSeconds(), 1e-6);
    }

    @Test
    public void testExtendedDrivers() throws Exception {
        var doc = base();
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        comp.remove("path");
        var drivers = comp.getAsJsonArray("drivers");
        drivers.add(JsonParser.parseString("{\"property\":\"transform.position\",\"vec3_keys\":[{\"time\":0,\"value\":[0,0,0]},{\"time\":1,\"value\":[1,2,3]}]}"));
        drivers.add(JsonParser.parseString("{\"property\":\"material.color\",\"vec3_keys\":[{\"time\":0,\"value\":[1,0,0]},{\"time\":1,\"value\":[0,1,0]}]}"));
        drivers.add(JsonParser.parseString("{\"property\":\"material.emission\",\"scalar_keys\":[{\"time\":0,\"value\":1.0},{\"time\":1,\"value\":5.0}]}"));

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def, new Vec3(10, 20, 30));
        var snap = inst.update(0.5);
        var c = snap.components().getFirst();

        // transform.position interpolated
        assertEquals(10.5, c.worldPosition().x(), 1e-6);
        assertEquals(21.0, c.worldPosition().y(), 1e-6);
        assertEquals(31.5, c.worldPosition().z(), 1e-6);

        // material.color interpolated (0.5, 0.5, 0)
        assertEquals(0.5, c.properties().color().x(), 1e-6);
        assertEquals(0.5, c.properties().color().y(), 1e-6);
        assertEquals(0.0, c.properties().color().z(), 1e-6);

        // material.emission interpolated (3.0)
        assertEquals(3.0, c.properties().emission(), 1e-6);

        // FrameBuffer receives color and emission
        var buf = inst.newFrameBuffer();
        inst.snapshotInto(buf);
        assertEquals(0.5, buf.colorR[0], 1e-6);
        assertEquals(0.5, buf.colorG[0], 1e-6);
        assertEquals(3.0, buf.emission[0], 1e-6);
    }

    @Test
    public void testStaticComponentTransform() throws Exception {
        var doc = base();
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        comp.remove("path");
        comp.add("offset", JsonParser.parseString("[2.0, 3.0, 4.0]"));
        comp.add("scale", JsonParser.parseString("[1.5, 2.5, 3.5]"));
        comp.add("rotation", JsonParser.parseString("[0.1, 0.2, 0.3]"));

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def, new Vec3(10, 10, 10));
        var snap = inst.update(0.1);
        var c = snap.components().getFirst();

        assertEquals(12.0, c.worldPosition().x(), 1e-6);
        assertEquals(13.0, c.worldPosition().y(), 1e-6);
        assertEquals(14.0, c.worldPosition().z(), 1e-6);

        assertEquals(1.5, c.properties().scale().x(), 1e-6);
        assertEquals(2.5, c.properties().scale().y(), 1e-6);
        assertEquals(3.5, c.properties().scale().z(), 1e-6);

        assertEquals(0.1, c.properties().rotation().x(), 1e-6);
        assertEquals(0.2, c.properties().rotation().y(), 1e-6);
        assertEquals(0.3, c.properties().rotation().z(), 1e-6);
    }

    @Test
    public void testExtendedParameterExpressions() throws Exception {
        var doc = base();
        doc.add("parameters", JsonParser.parseString("{\"val\":10.0}"));
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();

        // 1. offset
        comp.getAsJsonObject("emission").add("element_lifetime_seconds", JsonParser.parseString("{\"parameter\":\"val\",\"offset\":5.0}"));
        var def1 = VdfLoader.load(doc.toString());
        assertEquals(15.0, def1.components().get("projectile").emission().elementLifetimeSeconds(), 1e-6);

        // 2. min
        comp.getAsJsonObject("emission").add("element_lifetime_seconds", JsonParser.parseString("{\"parameter\":\"val\",\"min\":20.0}"));
        var def2 = VdfLoader.load(doc.toString());
        assertEquals(20.0, def2.components().get("projectile").emission().elementLifetimeSeconds(), 1e-6);

        // 3. max
        comp.getAsJsonObject("emission").add("element_lifetime_seconds", JsonParser.parseString("{\"parameter\":\"val\",\"max\":5.0}"));
        var def3 = VdfLoader.load(doc.toString());
        assertEquals(5.0, def3.components().get("projectile").emission().elementLifetimeSeconds(), 1e-6);

        // 4. clamp
        comp.getAsJsonObject("emission").add("element_lifetime_seconds", JsonParser.parseString("{\"parameter\":\"val\",\"factor\":3.0,\"clamp\":[5.0,25.0]}"));
        var def4 = VdfLoader.load(doc.toString());
        // 10.0 * 3.0 = 30.0 -> clamped to 25.0
        assertEquals(25.0, def4.components().get("projectile").emission().elementLifetimeSeconds(), 1e-6);
    }

    @Test
    public void testPhaseSoundSpecParsing() throws Exception {
        var doc = base();
        var phases = doc.getAsJsonObject("composition").getAsJsonArray("phases");
        var travelPhase = phases.get(0).getAsJsonObject();

        var sounds = new JsonArray();
        var s1 = new JsonObject();
        s1.addProperty("id", "minecraft:block.beacon.ambient");
        s1.addProperty("trigger", "PHASE_START");
        s1.addProperty("loop", true);
        s1.addProperty("delay", 0.0);
        s1.addProperty("volume", 0.8);
        s1.addProperty("pitch", 1.2);
        s1.addProperty("pitch_variation", 0.05);
        s1.addProperty("attenuation_distance", 24.0);
        sounds.add(s1);

        var s2 = new JsonObject();
        s2.addProperty("id", "minecraft:entity.generic.explode");
        s2.addProperty("trigger", "PHASE_END");
        sounds.add(s2);

        travelPhase.add("sounds", sounds);

        var def = VdfLoader.load(doc.toString());
        var phase = def.phases().get(travelPhase.get("id").getAsString());
        assertNotNull(phase);
        assertEquals(2, phase.sounds().size());

        var spec1 = phase.sounds().get(0);
        assertEquals("minecraft:block.beacon.ambient", spec1.id());
        assertEquals("PHASE_START", spec1.trigger());
        assertTrue(spec1.loop());
        assertEquals(0.0, spec1.delay(), 1e-6);
        assertEquals(0.8, spec1.volume(), 1e-6);
        assertEquals(1.2, spec1.pitch(), 1e-6);
        assertEquals(0.05, spec1.pitchVariation(), 1e-6);
        assertEquals(24.0, spec1.attenuationDistance(), 1e-6);

        var spec2 = phase.sounds().get(1);
        assertEquals("minecraft:entity.generic.explode", spec2.id());
        assertEquals("PHASE_END", spec2.trigger());
        assertFalse(spec2.loop());
        assertEquals(0.0, spec2.delay(), 1e-6);
        assertEquals(1.0, spec2.volume(), 1e-6);
        assertEquals(1.0, spec2.pitch(), 1e-6);
        assertEquals(32.0, spec2.attenuationDistance(), 1e-6);

        var impactPhase = phases.get(1).getAsJsonObject();
        var defWithout = VdfLoader.load(doc.toString());
        var p2 = defWithout.phases().get(impactPhase.get("id").getAsString());
        assertNotNull(p2.sounds());
        assertTrue(p2.sounds().isEmpty());
    }

    @Test
    public void testMetadataPresentationRoleAndSmokeParsing() throws Exception {
        var doc = base();
        // Add metadata
        var meta = new JsonObject();
        meta.addProperty("effect_kind", "AURA");
        var pres = new JsonArray();
        pres.add("ENTITY_MANTLE");
        meta.add("presentation", pres);
        meta.addProperty("procedural_profile", "ENERGY_VEIL");
        doc.add("metadata", meta);

        // Add parameters
        var params = new JsonObject();
        params.addProperty("wave_count", 4.0);
        params.addProperty("intensity", 1.5);
        doc.add("parameters", params);

        // Add smoke material
        var mats = doc.getAsJsonArray("materials");
        var smokeMat = new JsonObject();
        smokeMat.addProperty("id", "smoke_test");
        var col = new JsonArray();
        col.add(0.2); col.add(0.4); col.add(0.8); col.add(0.7);
        smokeMat.add("color", col);
        smokeMat.addProperty("blend", "ALPHA");
        smokeMat.addProperty("lighting", "FULLBRIGHT");
        var smokeObj = new JsonObject();
        smokeObj.addProperty("mapping", "CYLINDRICAL");
        smokeObj.addProperty("scale", 2.0);
        var stretch = new JsonArray(); stretch.add(1.0); stretch.add(2.0); stretch.add(1.0);
        smokeObj.add("stretch", stretch);
        var flow = new JsonArray(); flow.add(0.0); flow.add(0.5); flow.add(0.0);
        smokeObj.add("flow", flow);
        smokeObj.addProperty("density", 1.2);
        smokeObj.addProperty("threshold", 0.3);
        smokeObj.addProperty("softness", 0.1);
        smokeObj.addProperty("warp", 1.0);
        smokeObj.addProperty("evolution", 2.0);
        smokeObj.addProperty("swirl", 0.5);
        smokeObj.addProperty("octaves", 3);
        smokeObj.addProperty("seed", 12345);
        smokeObj.addProperty("edge_fade", 0.2);
        smokeMat.add("smoke", smokeObj);
        mats.add(smokeMat);

        // Update component with presentation_role
        var comp = doc.getAsJsonArray("components").get(0).getAsJsonObject();
        comp.addProperty("presentation_role", "ENTITY_MANTLE");

        var def = VdfLoader.load(doc.toString());
        assertEquals(Model.EffectKind.AURA, def.metadata().effectKind());
        assertEquals(List.of(Model.PresentationRole.ENTITY_MANTLE), def.metadata().presentation());
        assertEquals("ENERGY_VEIL", def.metadata().proceduralProfile());

        assertEquals(4.0, def.defaultParameters().get("wave_count"), 1e-6);
        assertEquals(1.5, def.defaultParameters().get("intensity"), 1e-6);

        var c = def.components().get("projectile");
        assertEquals(Model.PresentationRole.ENTITY_MANTLE, c.presentationRole());

        var mat = def.materials().get("smoke_test");
        assertNotNull(mat.spec().smoke());
        assertEquals(SmokeMaterial.Mapping.CYLINDRICAL, mat.spec().smoke().mapping());
        assertEquals(2.0, mat.spec().smoke().scale(), 1e-6);

        // Test CoreEffectInstance parameter queries
        var inst = CoreEffectInstance.start(def);
        assertEquals(4.0, inst.parameter("wave_count", 0.0), 1e-6);
        assertEquals(1.5, inst.parameter("intensity", 0.0), 1e-6);
        assertEquals(99.0, inst.parameter("non_existent", 99.0), 1e-6);

        inst.updateParameters(Map.of("wave_count", 8.0));
        assertEquals(8.0, inst.parameter("wave_count", 0.0), 1e-6);
        assertEquals(8.0, inst.activeParameters().get("wave_count"), 1e-6);
        assertEquals(4.0, inst.definition().defaultParameters().get("wave_count"), 1e-6);

        // Test rejection when both parameters and default_parameters are present
        var conflictDoc = base();
        conflictDoc.add("parameters", params);
        conflictDoc.add("default_parameters", params);
        assertThrows(CoreException.class, () -> VdfLoader.load(conflictDoc.toString()));
    }

    @Test
    public void testParameterSpecsAndMetadataChannelPriority() throws Exception {
        var doc = base();
        var meta = new JsonObject();
        meta.addProperty("effect_kind", "AURA");
        meta.addProperty("channel", "ARMOR_BUFF");
        meta.addProperty("priority", 150);
        doc.add("metadata", meta);

        var params = new JsonObject();
        var p1 = new JsonObject();
        p1.addProperty("default", 0.85);
        p1.addProperty("min", 0.1);
        p1.addProperty("max", 5.0);
        params.add("wave_period", p1);
        params.addProperty("flat_scale", 2.5);
        doc.add("parameters", params);

        var def = VdfLoader.load(doc.toString());
        assertEquals("ARMOR_BUFF", def.metadata().channel());
        assertEquals(150, def.metadata().priority());

        var spec = def.parameterSpecs().get("wave_period");
        assertNotNull(spec);
        assertEquals(0.85, spec.defaultValue(), 1e-6);
        assertEquals(0.1, spec.min(), 1e-6);
        assertEquals(5.0, spec.max(), 1e-6);

        var flatSpec = def.parameterSpecs().get("flat_scale");
        assertNotNull(flatSpec);
        assertEquals(2.5, flatSpec.defaultValue(), 1e-6);

        var inst = CoreEffectInstance.start(def);
        // Test clamping on update: -10.0 should be clamped to min (0.1), 100.0 clamped to max (5.0)
        inst.updateParameters(Map.of("wave_period", -10.0));
        assertEquals(0.1, inst.parameter("wave_period", 0.0), 1e-6);

        inst.updateParameters(Map.of("wave_period", 100.0));
        assertEquals(5.0, inst.parameter("wave_period", 0.0), 1e-6);
    }

    @Test
    public void testParameterSpecStrictValidation() throws Exception {
        var doc = base();
        var params = new JsonObject();
        var pTypo = new JsonObject();
        pTypo.addProperty("default", 1.0);
        pTypo.addProperty("mix", 0.0); // typo: "mix" instead of "min"
        pTypo.addProperty("max", 10.0);
        params.add("scale", pTypo);
        doc.add("parameters", params);

        CoreException ce = assertThrows(CoreException.class, () -> VdfLoader.load(doc.toString()));
        assertEquals("CORE_UNKNOWN_FIELD", ce.code());
    }

    @Test
    public void testSmokeAndPhaseSoundsCapabilitiesAndV2() throws Exception {
        var doc = base();
        var mats = doc.getAsJsonArray("materials");
        var smokeMat = new JsonObject();
        smokeMat.addProperty("id", "smoke_test_v2");
        var col = new JsonArray(); col.add(1.0); col.add(1.0); col.add(1.0); col.add(1.0);
        smokeMat.add("color", col);
        smokeMat.addProperty("blend", "ALPHA");
        smokeMat.addProperty("lighting", "FULLBRIGHT");
        var smokeObj = new JsonObject();
        smokeObj.addProperty("mapping", "UV");
        smokeObj.addProperty("scale", 1.0);
        var stretch = new JsonArray(); stretch.add(1.0); stretch.add(1.0); stretch.add(1.0);
        smokeObj.add("stretch", stretch);
        var flow = new JsonArray(); flow.add(0.0); flow.add(0.1); flow.add(0.0);
        smokeObj.add("flow", flow);
        smokeObj.addProperty("density", 1.0);
        smokeObj.addProperty("threshold", 0.5);
        smokeObj.addProperty("softness", 0.2);
        smokeObj.addProperty("warp", 0.5);
        smokeObj.addProperty("evolution", 1.0);
        smokeObj.addProperty("swirl", 0.2);
        smokeObj.addProperty("octaves", 2);
        smokeObj.addProperty("seed", 42);
        smokeObj.addProperty("edge_fade", 0.1);
        smokeMat.add("smoke", smokeObj);
        mats.add(smokeMat);

        var def = VdfLoader.load(doc.toString());
        var irJson = CoreCompiler.toIrJson(def);
        var irObj = VdfLoader.parse(irJson).getAsJsonObject();
        assertEquals(2, irObj.get("irVersion").getAsInt(), "Smoke must trigger IR v2");

        var capsNoSmoke = new CoreCompiler.Capabilities("target-no-smoke", List.of("LINEAR"), List.of("LOCAL"), List.of("BILLBOARD"), List.of(), true, true, 2, false, false, false, false, false, false, false, false, List.of("ALL"), false, false);
        var entries = CoreCompiler.analyze(def, capsNoSmoke);
        assertTrue(entries.stream().anyMatch(e -> e.feature().equals("material:smoke_test_v2:smoke") && "UNSUPPORTED".equals(e.status())));
    }

    @Test
    public void testFastPathParameterImmutability() throws Exception {
        var doc = base();
        var params = new JsonObject();
        params.addProperty("runtime_intensity", 1.5);
        doc.add("parameters", params);

        var def1 = VdfLoader.load(doc.toString());
        assertEquals(1.5, def1.defaultParameters().get("runtime_intensity"), 1e-6);

        var def2 = VdfLoader.bind(def1, Map.of("runtime_intensity", 3.0));
        assertNotSame(def1, def2);
        assertEquals(1.5, def1.defaultParameters().get("runtime_intensity"), 1e-6);
        assertEquals(3.0, def2.defaultParameters().get("runtime_intensity"), 1e-6);
        assertEquals(def1.components(), def2.components());
        assertEquals(def1.paths(), def2.paths());
        assertEquals(def1.geometries(), def2.geometries());
    }

    @Test
    public void testUpdateParametersPreservesPolicy() throws Exception {
        var doc = base();
        var params = new JsonObject();
        params.addProperty("speed", 2.0);
        doc.add("parameters", params);

        var def = VdfLoader.load(doc.toString());
        var inst = CoreEffectInstance.start(def);
        inst.advance(0.5);
        assertTrue(inst.update(0).phaseTimeSeconds() > 0.0);

        inst.updateParameters(Map.of("speed", 2.0), CoreEffectInstance.ParameterUpdatePolicy.RESTART_PHASE);
        assertEquals(0.0, inst.update(0).phaseTimeSeconds(), 1e-6);
    }

    @Test
    public void testSelfTransitionRules() throws Exception {
        var doc = base();
        var comp = doc.getAsJsonObject("composition");
        var transitions = comp.getAsJsonArray("transitions");

        var validSelf = new JsonObject();
        validSelf.addProperty("id", "travel_loop");
        validSelf.addProperty("from", "travel");
        validSelf.addProperty("to", "travel");
        var trigger = new JsonObject();
        trigger.addProperty("kind", "TIME_REACHED");
        trigger.addProperty("seconds", 0.5);
        validSelf.add("trigger", trigger);
        transitions.add(validSelf);

        var def = VdfLoader.load(doc.toString());
        assertNotNull(def.transitions().stream().filter(t -> t.id().equals("travel_loop")).findFirst().orElse(null));

        var docTooFast = base();
        var tTooFast = docTooFast.getAsJsonObject("composition").getAsJsonArray("transitions");
        var fastSelf = new JsonObject();
        fastSelf.addProperty("id", "travel_too_fast");
        fastSelf.addProperty("from", "travel");
        fastSelf.addProperty("to", "travel");
        var fastTrigger = new JsonObject();
        fastTrigger.addProperty("kind", "TIME_REACHED");
        fastTrigger.addProperty("seconds", 0.01);
        fastSelf.add("trigger", fastTrigger);
        tTooFast.add(fastSelf);
        CoreException ce1 = assertThrows(CoreException.class, () -> VdfLoader.load(docTooFast.toString()));
        assertEquals("CORE_TRANSITION", ce1.code());

        var docPhaseComplete = base();
        var tPhaseComplete = docPhaseComplete.getAsJsonObject("composition").getAsJsonArray("transitions");
        var pcSelf = new JsonObject();
        pcSelf.addProperty("id", "travel_pc_self");
        pcSelf.addProperty("from", "travel");
        pcSelf.addProperty("to", "travel");
        var pcTrigger = new JsonObject();
        pcTrigger.addProperty("kind", "PHASE_COMPLETE");
        pcSelf.add("trigger", pcTrigger);
        tPhaseComplete.add(pcSelf);
        CoreException ce2 = assertThrows(CoreException.class, () -> VdfLoader.load(docPhaseComplete.toString()));
        assertEquals("CORE_TRANSITION", ce2.code());
    }
}
