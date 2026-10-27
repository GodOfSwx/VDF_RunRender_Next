package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineTextureTest {
    static String json(String fields) {
        return PresentationAnimationTest.JSON.replace("\"kind\":\"SPLINE_MESH\",", "\"kind\":\"SPLINE_MESH\","+fields);
    }
    @Test void metricSettingsRoundTripAndRequireIr24() throws Exception {
        var definition=VdfLoader.load(json("\"texture_repeat_length\":0.5,\"texture_scroll_speed\":-2,"));
        var geometry=(Model.SplineMeshGeometry)definition.geometries().get("g").spec();
        assertTrue(geometry.hasMetricTexture());assertEquals(.5,geometry.textureRepeatLength());assertEquals(-2,geometry.textureScrollSpeed());
        assertEquals(geometry,VdfLoader.load(definition.toVdfJson()).geometries().get("g").spec());
        assertEquals(24,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",23);
        assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v24")));
    }
    @Test void omittedMappingPreservesEarlierIrAndDefaults() {
        var definition=VdfLoader.load(PresentationAnimationTest.JSON);var g=(Model.SplineMeshGeometry)definition.geometries().get("g").spec();
        assertFalse(g.hasMetricTexture());assertEquals(0,g.textureRepeatLength());assertEquals(0,g.textureScrollSpeed());
        assertEquals(21,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void invalidMappingRejectsInsteadOfClamping() {
        for(String fields:new String[]{"\"texture_repeat_length\":0,","\"texture_repeat_length\":-1,",
                "\"texture_repeat_length\":0.0001,","\"texture_repeat_length\":101,",
                "\"texture_scroll_speed\":0,","\"texture_scroll_speed\":2,",
                "\"texture_repeat_length\":1,\"texture_scroll_speed\":101,",
                "\"texture_repeat_length\":{\"time\":\"EFFECT_TIME\"},"})
            assertThrows(CoreException.class,()->VdfLoader.load(json(fields)),fields);
    }
    @Test void metricMappingRequiresSurfaceUvRatherThanTriplanar() {
        String document=json("\"texture_repeat_length\":1,");
        assertThrows(CoreException.class,()->VdfLoader.load(document.replace("\"uv\":{", "\"uv\":{\"projection\":\"TRIPLANAR\",")));
        var root=JsonParser.parseString(document).getAsJsonObject();root.getAsJsonArray("materials").get(0).getAsJsonObject().remove("surface");
        assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
    }
}
