package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class QuickVdfGameplayInputTest {
    private static final String BEAM="""
        {"vdf_version":1,"id":"test:tracked","quick":{"layers":[
          {"id":"beam","shape":{"kind":"SPLINE_MESH","control_points":[[0,0,0],[0,0,1],[0,0,2],[0,0,3]],
           "section":"CIRCLE","section_sides":8,"subdivisions":32,"width":0.2,"depth":0.2},
           "life":3,"track":{"kind":"BEAM","source":"caster","target":"victim","bend":[0,1,0],"loss":"HOLD"}}]}}
        """;
    @Test void trackingGeneratesOwnedRuntimeCoordinatesAndWorldFrame() {
        var definition=VdfLoader.load(BEAM);
        assertEquals(12,definition.parameterSpecs().size());
        var component=definition.components().get("beam");
        assertEquals(Model.Space.WORLD,definition.paths().get(component.path()).space());
        assertEquals(Model.Space.WORLD,component.orientationFrame().space());
        assertTrue(((Model.SplineMeshGeometry)definition.geometries().get(component.geometry()).spec()).hasDynamicControlPoints());
        var input=GameplayInputSpec.fromDefinition(definition).getFirst();
        assertEquals("caster",input.source());assertEquals("victim",input.target());
        assertEquals(4,((Model.SplineMeshGeometry)definition.geometries().get(component.geometry()).spec()).controlPointPrograms().size());
        assertEquals(2,VdfLoader.load(BEAM,Map.of("track_beam_p0_x",2.0)).defaultParameters().get("track_beam_p0_x"));
        assertEquals(definition.parameterSpecs().keySet(),VdfLoader.load(definition.toVdfJson()).parameterSpecs().keySet());
    }
    @Test void routesUseNamedContextAndGraphNodesRequireValidRootedTree() {
        String route=BEAM.replace("\"kind\":\"BEAM\",\"source\":\"caster\",\"target\":\"victim\",\"bend\":[0,1,0]","\"kind\":\"ROUTE\",\"waypoints\":\"route\"");
        assertEquals("route",GameplayInputSpec.fromDefinition(VdfLoader.load(route)).getFirst().waypoints());
        String graph=BEAM.replace("\"kind\":\"BEAM\"","\"kind\":\"GRAPH\",\"graph\":\"tree\",\"root\":\"caster\",\"edge\":\"first\"");
        var definition=VdfLoader.load(graph);
        assertEquals(13,definition.parameterSpecs().size());
        assertEquals(0,definition.defaultParameters().get("track_beam_visible"));
        assertThrows(CoreException.class,()->VdfLoader.load(graph.replace("\"root\":\"caster\"","\"root\":\"absent\"")));
    }
    @Test void graphVisibilityCanReuseAnAuthoredRuntimeParameter() {
        String graph=BEAM.replace("\"quick\":", "\"parameters\":{\"branch_visible\":{\"default\":1,\"min\":0,\"max\":1,\"mutability\":\"RUNTIME\"}},\"quick\":")
                .replace("\"loss\":\"HOLD\"", "\"loss\":\"HIDE\",\"visibility_parameter\":\"branch_visible\"")
                .replace("\"kind\":\"BEAM\"", "\"kind\":\"GRAPH\",\"graph\":\"tree\",\"root\":\"caster\",\"edge\":\"first\"");
        var definition=VdfLoader.load(graph);
        assertEquals("branch_visible",GameplayInputSpec.fromDefinition(definition).getFirst().visibilityParameter());
        assertEquals(13,definition.parameterSpecs().size());
    }
    @Test void trackingRejectsInvalidOwnershipAndUnsupportedTransforms() {
        assertThrows(CoreException.class,()->VdfLoader.load(BEAM.replace("\"life\":3","\"life\":3,\"parent\":\"beam\"")));
        assertThrows(CoreException.class,()->VdfLoader.load(BEAM.replace("\"life\":3","\"life\":3,\"animate\":{\"grow\":{\"from\":0.5,\"to\":1}}")));
        assertThrows(CoreException.class,()->VdfLoader.load(BEAM.replace("\"loss\":\"HOLD\"","\"loss\":\"SKIP_MISSING\"")));
    }
}
