package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineSectionSamplingTest {
    static String document(double step){
        var root=JsonParser.parseString(SplineSurfaceTextureTest.document("SURFACE_WAVE")).getAsJsonObject();
        var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.add("control_points",JsonParser.parseString("[[0,0,0],[0,0,5]]"));g.remove("subdivisions");g.addProperty("section_sides",6);
        g.add("adaptive_sampling",JsonParser.parseString("{\"max_chord_error\":0.01,\"max_section_step_degrees\":"+step+"}"));
        return root.toString();
    }
    @Test void angularBoundIncludesFloatSeamAndPreservesAuthoredMinimum(){
        for(double step:new double[]{5,5.1,7,10,12,15,30,45,90})for(int min:new int[]{3,6,12,32,64}){
            int count=SplineSectionSampling.circleSides(min,step);
            assertTrue(count>=min && count<=73);assertTrue(360./count<=step);
            float previous=0;for(int side=1;side<=count;side++){
                float u=(float)(side/(double)count);assertTrue(360*(double)(u-previous)<=step);previous=u;
            }
            if(count>min){float last=0;boolean violates=false;for(int side=1;side<count;side++){
                float u=(float)(side/(double)(count-1));violates|=360*(double)(u-last)>step;last=u;
            }assertTrue(violates,"Planner selects the least passing count");}
        }
        assertEquals(6,SplineSectionSampling.circleSides(6,0));
        assertEquals(0,new Model.AdaptiveSplineSampling(.01,2,32,30,45).maxSectionStepDegrees());
    }
    @Test void schemaRoundTripAndIr39GateLeaveOldPathsUnchanged() throws Exception {
        var d=VdfLoader.load(document(15));var g=(Model.SplineMeshGeometry)d.geometries().get("g").spec();
        assertEquals(25,SplineSectionSampling.vertexCount(g,Model.SplineSection.CIRCLE));
        assertEquals(g,VdfLoader.load(d.toVdfJson()).geometries().get("g").spec());
        assertEquals(39,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",38);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v39")));
        var root=JsonParser.parseString(document(15)).getAsJsonObject();root.getAsJsonArray("geometries").get(0).getAsJsonObject().getAsJsonObject("adaptive_sampling").remove("max_section_step_degrees");
        var legacy=VdfLoader.load(root.toString());assertEquals(6,SplineSectionSampling.vertexCount((Model.SplineMeshGeometry)legacy.geometries().get("g").spec(),Model.SplineSection.CIRCLE));
        assertEquals(38,JsonParser.parseString(CoreCompiler.toIrJson(legacy)).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void rejectsInvalidShapesAndAnglesInsteadOfRoundingDesignedCorners(){
        for(double step:new double[]{0,4.9,90.1})assertThrows(CoreException.class,()->VdfLoader.load(document(step)));
        for(String shape:new String[]{"STAR","DIAMOND","RIBBON"}){
            var root=JsonParser.parseString(document(15)).getAsJsonObject();root.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("section",shape);
            assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
        }
        var root=JsonParser.parseString(document(15)).getAsJsonObject();root.getAsJsonArray("geometries").get(0).getAsJsonObject().add("section_morph",JsonParser.parseString("[{\"time\":0,\"section\":\"CIRCLE\"},{\"time\":1,\"section\":\"STAR\"}]"));
        assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
    }
    @Test void metricBudgetCountsRefinementAndLegacyMorphFloor(){
        var root=JsonParser.parseString(document(5)).getAsJsonObject();var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.addProperty("wave_amplitude",.1);g.addProperty("wave_frequency",4);
        g.add("adaptive_sampling",JsonParser.parseString("{\"max_chord_error\":0.01,\"min_subdivisions\":256,\"max_subdivisions\":256,\"max_wave_step_degrees\":90,\"max_section_step_degrees\":5}"));
        assertTrue(assertThrows(CoreException.class,()->VdfLoader.load(root.toString())).getMessage().contains("budget"));
        // Four corners are expanded to at least 24 vertices at intermediate morph weights.
        g.addProperty("section","DIAMOND");g.addProperty("wave_frequency",0);
        g.add("control_points",JsonParser.parseString("[[0,0,0],[0,0,1],[0,0,2],[0,0,3]]"));
        g.add("adaptive_sampling",JsonParser.parseString("{\"max_chord_error\":0.01,\"min_subdivisions\":256,\"max_subdivisions\":256,\"max_wave_step_degrees\":90}"));
        assertDoesNotThrow(()->VdfLoader.load(root.toString()));
        g.add("section_morph",JsonParser.parseString("[{\"time\":0,\"section\":\"DIAMOND\"},{\"time\":1,\"section\":\"RIBBON\"}]"));
        assertTrue(assertThrows(CoreException.class,()->VdfLoader.load(root.toString())).getMessage().contains("budget"));
    }
}
