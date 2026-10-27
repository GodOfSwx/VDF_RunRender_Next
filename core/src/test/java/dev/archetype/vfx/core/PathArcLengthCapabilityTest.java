package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class PathArcLengthCapabilityTest {

    private static CoreCompiler.Capabilities targetWithoutArcLength() throws Exception {
        var json = Files.readString(Path.of("targets/neoforge-runtime-v1.capabilities.json"));
        return CoreCompiler.loadCapabilities(json);
    }

    private static CoreCompiler.Capabilities targetWithArcLength() throws Exception {
        var json = Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"));
        return CoreCompiler.loadCapabilities(json);
    }

    @Test
    public void testNoFalsePositiveWhenArcLengthAppearsInMetadataChannel() throws Exception {
        // VDF has metadata.channel = "ARC_LENGTH", but path p0 has NO arc-length parameterization
        String json = """
            {
              "vdf_version": 1,
              "id": "test:false_positive_arc_length",
              "metadata": {
                "channel": "ARC_LENGTH"
              },
              "parameters": {},
              "paths": [
                { "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0] }
              ],
              "materials": [
                { "id": "m0", "blend": "ADDITIVE", "lighting": "FULLBRIGHT", "color": [1,1,1,1] }
              ],
              "geometries": [
                { "id": "g0", "kind": "BILLBOARD", "width": 1.0, "height": 1.0 }
              ],
              "components": [
                {
                  "id": "c0", "role": "CORE", "geometry": "g0", "material": "m0", "path": "p0",
                  "activation_seconds": 0.0,
                  "emission": { "burst_count": 1, "rate_per_second": 0.0, "element_lifetime_seconds": 1.0 },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [
                  { "id": "p", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }
                ],
                "transitions": []
              }
            }
            """;

        Model.Definition def = VdfLoader.load(json);
        assertNotNull(def);
        Model.Path path = def.paths().get("p0");
        assertNotNull(path);
        assertFalse(path.arcLength(), "Path p0 must not have arcLength enabled");

        // The executable JSON contains "ARC_LENGTH" due to metadata.channel
        assertTrue(def.executableJson().contains("\"ARC_LENGTH\""), "JSON raw string does contain ARC_LENGTH in metadata.channel");

        // Analyze against target without arcLength capability
        var target = targetWithoutArcLength();
        assertFalse(target.arcLength(), "Target must not support arcLength");

        var entries = CoreCompiler.analyze(def, target);

        // Verification: MUST NOT report any arc-length capability warnings because no path uses it!
        var arcEntries = entries.stream().filter(e -> e.feature().contains("arc-length")).toList();
        assertTrue(arcEntries.isEmpty(),
                "Must not report false-positive arc-length capability warning when string only appears in metadata.channel: " + arcEntries);
    }

    @Test
    public void testMultiPathSpecificity() throws Exception {
        // VDF has two distinct paths with ARC_LENGTH enabled
        String json = """
            {
              "vdf_version": 1,
              "id": "test:multi_path_arc_length",
              "parameters": {},
              "paths": [
                { "id": "path_alpha", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,5,0], "parameterization": "ARC_LENGTH" },
                { "id": "path_beta", "kind": "LINEAR", "space": "LOCAL", "start": [1,0,0], "end": [1,10,0], "parameterization": "ARC_LENGTH" }
              ],
              "materials": [
                { "id": "m0", "blend": "ADDITIVE", "lighting": "FULLBRIGHT", "color": [1,1,1,1] }
              ],
              "geometries": [
                { "id": "g0", "kind": "BILLBOARD", "width": 1.0, "height": 1.0 }
              ],
              "components": [
                {
                  "id": "c0", "role": "CORE", "geometry": "g0", "material": "m0", "path": "path_alpha",
                  "activation_seconds": 0.0,
                  "emission": { "burst_count": 1, "rate_per_second": 0.0, "element_lifetime_seconds": 1.0 },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [
                  { "id": "p", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }
                ],
                "transitions": []
              }
            }
            """;

        Model.Definition def = VdfLoader.load(json);
        assertTrue(def.paths().get("path_alpha").arcLength(), "path_alpha must have arcLength enabled");
        assertTrue(def.paths().get("path_beta").arcLength(), "path_beta must have arcLength enabled");

        var target = targetWithoutArcLength();
        var entries = CoreCompiler.analyze(def, target);

        var arcEntries = entries.stream().filter(e -> e.feature().contains("arc-length")).toList();
        assertEquals(2, arcEntries.size(), "Must report exactly 2 entries for the two arc-length paths: " + arcEntries);

        assertTrue(arcEntries.stream().anyMatch(e ->
                e.feature().equals("path:path_alpha:arc-length")
                        && "APPROXIMATION_REQUIRED".equals(e.status())
                        && e.reason().contains("path_alpha")),
                "Must report specific entry for path_alpha with path ID in feature and reason");
        var alphaArcEntry = arcEntries.stream()
                .filter(e -> e.feature().equals("path:path_alpha:arc-length"))
                .findFirst().orElseThrow();
        assertEquals("$.paths[?(@.id == \"path_alpha\")].parameterization", alphaArcEntry.location());

        assertTrue(arcEntries.stream().anyMatch(e ->
                e.feature().equals("path:path_beta:arc-length")
                        && "APPROXIMATION_REQUIRED".equals(e.status())
                        && e.reason().contains("path_beta")),
                "Must report specific entry for path_beta with path ID in feature and reason");

        // When analyzed against target WITH arcLength support, no approximation entries should be present
        var targetWithArc = targetWithArcLength();
        var entriesWithArc = CoreCompiler.analyze(def, targetWithArc);
        var arcEntriesSupported = entriesWithArc.stream().filter(e -> e.feature().contains("arc-length")).toList();
        assertTrue(arcEntriesSupported.isEmpty(), "Target supporting arcLength should have no arc-length approximation warnings");
    }

    @Test
    public void testSemanticEquivalence() throws Exception {
        // JSON A: standard field ordering
        String jsonA = """
            {
              "vdf_version": 1,
              "id": "test:semantic_path",
              "parameters": {},
              "paths": [
                {
                  "id": "p0",
                  "kind": "LINEAR",
                  "space": "LOCAL",
                  "start": [0,0,0],
                  "end": [0,1,0],
                  "parameterization": "ARC_LENGTH"
                }
              ],
              "materials": [
                { "id": "m0", "blend": "ADDITIVE", "lighting": "FULLBRIGHT", "color": [1,1,1,1] }
              ],
              "geometries": [
                { "id": "g0", "kind": "BILLBOARD", "width": 1.0, "height": 1.0 }
              ],
              "components": [
                {
                  "id": "c0", "role": "CORE", "geometry": "g0", "material": "m0", "path": "p0",
                  "activation_seconds": 0.0,
                  "emission": { "burst_count": 1, "rate_per_second": 0.0, "element_lifetime_seconds": 1.0 },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [
                  { "id": "p", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }
                ],
                "transitions": []
              }
            }
            """;

        // JSON B: scrambled field ordering and diverse whitespace
        String jsonB = """
            {
              "id": "test:semantic_path",
              "vdf_version": 1,
              "composition": {
                "phases": [
                  { "completion": { "kind": "ALL_COMPONENTS" }, "id": "p", "components": ["c0"] }
                ],
                "transitions": [],
                "initial_phase": "p"
              },
              "paths": [
                {
                  "parameterization": "ARC_LENGTH",
                  "end": [0, 1, 0],
                  "space": "LOCAL",
                  "id": "p0",
                  "start": [0, 0, 0],
                  "kind": "LINEAR"
                }
              ],
              "components": [
                {
                  "role": "CORE",
                  "drivers": [],
                  "id": "c0",
                  "emission": { "rate_per_second": 0.0, "burst_count": 1, "element_lifetime_seconds": 1.0 },
                  "material": "m0",
                  "geometry": "g0",
                  "activation_seconds": 0.0,
                  "path": "p0"
                }
              ],
              "geometries": [
                { "width": 1.0, "height": 1.0, "kind": "BILLBOARD", "id": "g0" }
              ],
              "materials": [
                { "lighting": "FULLBRIGHT", "id": "m0", "blend": "ADDITIVE", "color": [1, 1, 1, 1] }
              ],
              "parameters": {}
            }
            """;

        Model.Definition defA = VdfLoader.load(jsonA);
        Model.Definition defB = VdfLoader.load(jsonB);

        assertTrue(defA.paths().get("p0").arcLength());
        assertTrue(defB.paths().get("p0").arcLength());

        var target = targetWithoutArcLength();
        var entriesA = CoreCompiler.analyze(defA, target);
        var entriesB = CoreCompiler.analyze(defB, target);

        assertEquals(entriesA, entriesB, "Semantically equivalent VDFs must produce identical capability analysis");
    }

    @Test
    public void testArcLengthPathRequiresIrV2() throws Exception {
        // VDF with only basic features + ARC_LENGTH on path
        String jsonWithArc = """
            {
              "vdf_version": 1,
              "id": "test:ir_v2_arc_path",
              "parameters": {},
              "paths": [
                { "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0], "parameterization": "ARC_LENGTH" }
              ],
              "materials": [
                { "id": "m0", "blend": "ADDITIVE", "lighting": "FULLBRIGHT", "color": [1,1,1,1] }
              ],
              "geometries": [
                { "id": "g0", "kind": "BILLBOARD", "width": 1.0, "height": 1.0 }
              ],
              "components": [
                {
                  "id": "c0", "role": "CORE", "geometry": "g0", "material": "m0", "path": "p0",
                  "activation_seconds": 0.0,
                  "emission": { "burst_count": 1, "rate_per_second": 0.0, "element_lifetime_seconds": 1.0 },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [
                  { "id": "p", "components": ["c0"], "completion": { "kind": "ALL_COMPONENTS" } }
                ],
                "transitions": []
              }
            }
            """;

        Model.Definition defWithArc = VdfLoader.load(jsonWithArc);
        assertTrue(defWithArc.paths().get("p0").arcLength());

        String irWithArc = CoreCompiler.toIrJson(defWithArc);
        var irJsonObjWithArc = JsonParser.parseString(irWithArc).getAsJsonObject();
        assertEquals(2, irJsonObjWithArc.get("irVersion").getAsInt(),
                "Path with ARC_LENGTH must mandate IR version 2 in toIrJson()");

        // Contrast: VDF with standard PARAMETRIC path (no v2 features)
        String jsonWithoutArc = jsonWithArc.replace("\"parameterization\": \"ARC_LENGTH\"", "\"parameterization\": \"PARAMETRIC\"");
        Model.Definition defWithoutArc = VdfLoader.load(jsonWithoutArc);
        assertFalse(defWithoutArc.paths().get("p0").arcLength());

        String irWithoutArc = CoreCompiler.toIrJson(defWithoutArc);
        var irJsonObjWithoutArc = JsonParser.parseString(irWithoutArc).getAsJsonObject();
        assertEquals(1, irJsonObjWithoutArc.get("irVersion").getAsInt(),
                "Basic VDF without extended features must retain IR version 1");
    }
}
