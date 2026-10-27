package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

public class CustomMeshTest {

    @Test
    public void testCustomMeshGeometryModelValidation() {
        // Valid resource identifiers
        var geom = new Model.CustomMeshGeometry("vdfrunrender:models/vdf/slash_crescent.obj");
        assertEquals("vdfrunrender:models/vdf/slash_crescent.obj", geom.resource());

        var geom2 = new Model.CustomMeshGeometry("test_namespace:sub/dir/mesh.obj");
        assertEquals("test_namespace:sub/dir/mesh.obj", geom2.resource());

        // Rejection: null or blank
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry(null));
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry(""));
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("   "));

        // Rejection: missing .obj extension
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("vdfrunrender:models/mesh.fbx"));
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("vdfrunrender:models/mesh"));

        // Rejection: directory traversal '..'
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("vdfrunrender:../mesh.obj"));

        // Rejection: backslash
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("vdfrunrender:models\\mesh.obj"));

        // Rejection: starts with slash after colon
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("vdfrunrender:/models/mesh.obj"));

        // Rejection: uppercase letters
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("Vdfrunrender:models/mesh.obj"));
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry("vdfrunrender:models/Mesh.obj"));

        // Rejection: exceeds 256 characters
        String longPath = "mod:" + "a".repeat(260) + ".obj";
        assertThrows(CoreException.class, () -> new Model.CustomMeshGeometry(longPath));
    }

    @Test
    public void testVdfLoaderCustomMesh() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:custom_mesh_effect",
              "parameters": {},
              "paths": [
                { "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0] }
              ],
              "materials": [
                { "id": "m0", "blend": "ADDITIVE", "lighting": "FULLBRIGHT", "color": [1,1,1,1] }
              ],
              "geometries": [
                { "id": "g0", "kind": "CUSTOM_MESH", "resource": "vdfrunrender:models/vdf/slash.obj" }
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

        var def = VdfLoader.load(json);
        assertNotNull(def);
        var geom = def.geometries().get("g0");
        assertNotNull(geom);
        assertEquals("CUSTOM_MESH", geom.kind());
        assertInstanceOf(Model.CustomMeshGeometry.class, geom.spec());
        assertEquals("vdfrunrender:models/vdf/slash.obj", ((Model.CustomMeshGeometry) geom.spec()).resource());

        // Requires IR v2 and preserves custom mesh resource in IR
        String irJson = CoreCompiler.toIrJson(def);
        var ir = JsonParser.parseString(irJson).getAsJsonObject();
        assertEquals(2, ir.get("irVersion").getAsInt());
        var geometry = ir.getAsJsonObject("geometries").getAsJsonObject("g0");
        assertEquals("CUSTOM_MESH", geometry.get("kind").getAsString());
        assertEquals("vdfrunrender:models/vdf/slash.obj", geometry.get("resource").getAsString());

        // Extra unexpected fields should be rejected
        String badJson = json.replace("\"resource\": \"vdfrunrender:models/vdf/slash.obj\"",
                "\"resource\": \"vdfrunrender:models/vdf/slash.obj\", \"unknown_field\": 123");
        assertThrows(CoreException.class, () -> VdfLoader.load(badJson));

        // Missing resource field in loader should throw CoreException
        String missingResourceJson = json.replace(", \"resource\": \"vdfrunrender:models/vdf/slash.obj\"", "");
        var exMissing = assertThrows(CoreException.class, () -> VdfLoader.load(missingResourceJson));
        assertTrue(exMissing.path().contains("resource"));

        // Invalid non-string type for resource in loader should throw CoreException
        String invalidTypeJson = json.replace("\"resource\": \"vdfrunrender:models/vdf/slash.obj\"", "\"resource\": 123");
        var exType = assertThrows(CoreException.class, () -> VdfLoader.load(invalidTypeJson));
        assertTrue(exType.path().contains("resource"));

        // Blank/empty string for resource in loader should throw CoreException
        String emptyResourceJson = json.replace("\"resource\": \"vdfrunrender:models/vdf/slash.obj\"", "\"resource\": \"\"");
        var exEmpty = assertThrows(CoreException.class, () -> VdfLoader.load(emptyResourceJson));
        assertTrue(exEmpty.path().contains("resource"));
    }

    @Test
    public void testCoreCompilerCustomMeshCapabilities() throws Exception {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:custom_mesh_cap",
              "parameters": {},
              "paths": [
                { "id": "p0", "kind": "LINEAR", "space": "LOCAL", "start": [0,0,0], "end": [0,1,0] }
              ],
              "materials": [
                { "id": "m0", "blend": "ADDITIVE", "lighting": "FULLBRIGHT", "color": [1,1,1,1] }
              ],
              "geometries": [
                { "id": "g0", "kind": "CUSTOM_MESH", "resource": "vdfrunrender:models/vdf/slash.obj" }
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

        var def = VdfLoader.load(json);

        // Load capabilities 0.5 (which has CUSTOM_MESH)
        var cap05Str = Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"));
        var cap05 = CoreCompiler.loadCapabilities(cap05Str);
        var entries05 = CoreCompiler.analyze(def, cap05);
        assertTrue(entries05.stream().noneMatch(e -> e.feature().startsWith("geometry:g0") && "UNSUPPORTED".equals(e.status())),
                "Custom mesh should be SUPPORTED in vdf-runrender-0.5");

        // Load capabilities without CUSTOM_MESH (e.g. neoforge-runtime-v1)
        var capLegacyStr = Files.readString(Path.of("targets/neoforge-runtime-v1.capabilities.json"));
        var capLegacy = CoreCompiler.loadCapabilities(capLegacyStr);
        var entriesLegacy = CoreCompiler.analyze(def, capLegacy);
        assertTrue(entriesLegacy.stream().anyMatch(e -> "geometry:g0:CUSTOM_MESH".equals(e.feature()) && "UNSUPPORTED".equals(e.status())),
                "Custom mesh should be UNSUPPORTED in legacy target");
    }
}
