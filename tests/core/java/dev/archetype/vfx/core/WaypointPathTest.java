package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaypointPathTest {
    private static String document(String path) {
        return """
                {"vdf_version":1,"id":"waypoints",
                 "parameters":{"destination":{"default":4,"min":-20,"max":20,"mutability":"RUNTIME"}},
                 "paths":[%s],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"route",
                   "orientation":"PATH_FRAME","drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":2}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(path);
    }
    private static Model.Path path(String fields) {
        return VdfLoader.load(document("{\"id\":\"route\",\"space\":\"WORLD\","+fields+"}"))
                .paths().get("route");
    }
    private static void position(Model.Path path,double progress,double x,double y,double z) {
        Model.Vec3 actual=path.evaluate(progress);
        assertEquals(x,actual.x(),1e-9);assertEquals(y,actual.y(),1e-9);assertEquals(z,actual.z(),1e-9);
    }

    @Test void polylineHitsWaypointsAndInterpolatesEachSegmentLinearly() {
        var path=path("\"kind\":\"POLYLINE\",\"points\":[[0,0,0],[2,0,0],[2,4,0]]");
        assertEquals("CUBIC_BEZIER",path.kind());assertEquals(2,path.segments().size());
        position(path,0,0,0,0);position(path,.25,1,0,0);position(path,.5,2,0,0);
        position(path,.75,2,2,0);position(path,1,2,4,0);
    }
    @Test void arcLengthPolylineUsesDistanceRatherThanEqualSegmentTime() {
        var path=path("\"kind\":\"POLYLINE\",\"parameterization\":\"ARC_LENGTH\",\"points\":[[0,0,0],[1,0,0],[10,0,0]]");
        position(path,.1,1,0,0);position(path,.5,5,0,0);position(path,.9,9,0,0);
    }
    @Test void catmullRomMatchesUniformSplineAndJoinsTangents() {
        var path=path("\"kind\":\"CATMULL_ROM\",\"points\":[[0,0,0],[1,1,0],[2,0,0]]");
        position(path,0,0,0,0);position(path,.25,.5,.625,0);position(path,.5,1,1,0);position(path,1,2,0,0);
        double[] left=new double[3],right=new double[3];
        path.tangentInto(.5-1e-7,left);path.tangentInto(.5+1e-7,right);
        assertArrayEquals(left,right,2e-6);assertEquals(1,left[0],1e-9);
    }
    @Test void interiorSplineSegmentUsesAllFourNeighborPoints() {
        var path=path("\"kind\":\"CATMULL_ROM\",\"points\":[[0,0,0],[1,3,0],[4,-1,0],[7,2,0]]");
        // At u=1/2, uniform Catmull-Rom weights are (-1,9,9,-1)/16.
        position(path,.5,2.375,1,0);
    }
    @Test void tensionChangesHandlesAndRemainsBounded() {
        var tight=path("\"kind\":\"CATMULL_ROM\",\"tension\":1,\"points\":[[0,0,0],[1,1,0],[2,0,0]]");
        assertEquals(tight.segments().getFirst().p0(),tight.segments().getFirst().p1());
        assertEquals(tight.segments().getFirst().p3(),tight.segments().getFirst().p2());
        position(tight,.25,.5,.5,0);
        for(String invalid:new String[]{"-0.1","1.1","\"0\"","{\"parameter\":\"destination\"}"})
            assertThrows(CoreException.class,()->path("\"kind\":\"CATMULL_ROM\",\"tension\":"+invalid+",\"points\":[[0,0,0],[1,0,0]]"));
    }
    @Test void closedSplineReturnsToStartWithMatchingTangent() {
        var path=path("\"kind\":\"CATMULL_ROM\",\"closed\":true,\"points\":[[0,0,0],[2,0,0],[2,2,0],[0,2,0]]");
        assertEquals(4,path.segments().size());
        position(path,0,0,0,0);position(path,1,0,0,0);position(path,.25,2,0,0);
        double[] first=new double[3],last=new double[3];path.tangentInto(0,first);path.tangentInto(1,last);
        assertArrayEquals(first,last,1e-9);
    }
    @Test void closedPolylineUsesLastToFirstSegment() {
        var path=path("\"kind\":\"POLYLINE\",\"closed\":true,\"points\":[[0,0,0],[2,0,0],[2,2,0],[0,2,0]]");
        position(path,.875,0,1,0);position(path,1,0,0,0);
    }
    @Test void twoPointSplineIsStraightAndRepeatedPointsStayFinite() {
        var line=path("\"kind\":\"CATMULL_ROM\",\"points\":[[0,0,0],[3,6,9]]");
        position(line,.25,.75,1.5,2.25);
        for(String kind:new String[]{"POLYLINE","CATMULL_ROM"}) {
            var stationary=path("\"kind\":\""+kind+"\",\"parameterization\":\"ARC_LENGTH\",\"points\":[[1,2,3],[1,2,3],[1,2,3]]");
            for(double progress:new double[]{0,.25,.5,.75,1}) {
                position(stationary,progress,1,2,3);
                double[] right=new double[3],up=new double[3],forward=new double[3];
                stationary.frameInto(progress,right,up,forward);
                for(double coordinate:forward)assertTrue(Double.isFinite(coordinate));
            }
        }
    }
    @Test void dynamicWaypointsUpdatePerInstanceAndReplayFromCheckpoints() {
        for(String kind:new String[]{"POLYLINE","CATMULL_ROM"}) {
            var definition=VdfLoader.load(document("""
                    {"id":"route","kind":"%s","space":"WORLD","parameterization":"ARC_LENGTH",
                     "points":[[0,0,0],[1,1,0],[{"parameter":"destination"},0,0]]}
                    """.formatted(kind)));
            assertTrue(definition.paths().get("route").hasDynamicControlPoints());
            assertFalse(definition.dynamicParameters().contains("destination"));
            var effect=CoreEffectInstance.start(definition);var timeline=new CorePlaybackTimeline(effect,2);
            timeline.advance(.5);timeline.updateParameters(Map.of("destination",8.0));timeline.advance(.5);
            var expected=effect.snapshot();timeline.seekTo(0);assertEquals(expected,timeline.seekTo(1));
            var replay=CoreEffectInstance.start(definition);replay.restoreCheckpointJson(effect.exportCheckpointJson());
            effect.advance(.25);replay.advance(.25);assertEquals(effect.snapshot(),replay.snapshot());
            assertEquals(4,definition.defaultParameters().get("destination"));
            position(definition.paths().get("route"),1,4,0,0);
            var rebound=VdfLoader.bind(definition,Map.of("destination",9.0));
            assertEquals(9,CoreEffectInstance.start(rebound).activeParameters().get("destination"));
        }
    }
    @Test void authoredSyntaxRoundTripsAndIrUsesExistingBezierContract() throws Exception {
        var definition=VdfLoader.load(document("""
                {"id":"route","kind":"CATMULL_ROM","space":"WORLD",
                 "points":[[0,0,0],[1,2,0],[{"parameter":"destination"},0,0]]}
                """));
        var source=JsonParser.parseString(definition.toVdfJson()).getAsJsonObject().getAsJsonArray("paths").get(0).getAsJsonObject();
        assertEquals("CATMULL_ROM",source.get("kind").getAsString());assertTrue(source.has("points"));assertFalse(source.has("segments"));
        var roundTrip=VdfLoader.load(definition.toVdfJson());
        assertEquals(definition.paths().get("route").segments(),roundTrip.paths().get("route").segments());
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        var exported=ir.getAsJsonObject("paths").getAsJsonObject("route");
        assertEquals("CUBIC_BEZIER",exported.get("kind").getAsString());assertFalse(exported.has("points"));
        assertTrue(exported.getAsJsonArray("segments").get(1).getAsJsonObject().getAsJsonArray("p3").get(0).isJsonObject());
        var target=CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json")));
        assertTrue(CoreCompiler.analyze(definition,target).stream().allMatch(entry->entry.status().equals("SUPPORTED")));
        var legacy=CoreCompiler.loadCapabilities("""
                {"target":"line_only","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":2}
                """);
        assertTrue(CoreCompiler.analyze(definition,legacy).stream().anyMatch(entry->entry.feature().equals("path:route:CUBIC_BEZIER")
                &&entry.status().equals("APPROXIMATION_REQUIRED")));
    }
    @Test void waypointSchemaRejectsInvalidCountsCoordinatesAndUnknownFields() {
        for(String fields:new String[]{
                "\"kind\":\"POLYLINE\",\"points\":[]",
                "\"kind\":\"CATMULL_ROM\",\"points\":[[0,0,0]]",
                "\"kind\":\"CATMULL_ROM\",\"closed\":true,\"points\":[[0,0,0],[1,0,0]]",
                "\"kind\":\"POLYLINE\",\"points\":[[0,0],[1,0,0]]",
                "\"kind\":\"POLYLINE\",\"points\":[[true,0,0],[1,0,0]]",
                "\"kind\":\"POLYLINE\",\"points\":[[null,0,0],[1,0,0]]",
                "\"kind\":\"POLYLINE\",\"closed\":1,\"points\":[[0,0,0],[1,0,0]]",
                "\"kind\":\"POLYLINE\",\"tension\":0,\"points\":[[0,0,0],[1,0,0]]",
                "\"kind\":\"CATMULL_ROM\",\"typo\":0,\"points\":[[0,0,0],[1,0,0]]",
                "\"kind\":\"CATMULL_ROM\",\"points\":[[{\"time\":\"EFFECT_TIME\"},0,0],[1,0,0]]"})
            assertThrows(CoreException.class,()->path(fields),fields);
    }
    @Test void staticAndDynamicSegmentBudgetsRemainEnforced() {
        var points=new com.google.gson.JsonArray();
        for(int index=0;index<258;index++)points.add(JsonParser.parseString("["+index+",0,0]"));
        assertThrows(CoreException.class,()->path("\"kind\":\"POLYLINE\",\"points\":"+points));
        var dynamic=new com.google.gson.JsonArray();
        for(int index=0;index<34;index++)dynamic.add(JsonParser.parseString("[{\"parameter\":\"destination\"},"+index+",0]"));
        var error=assertThrows(CoreException.class,()->path("\"kind\":\"CATMULL_ROM\",\"points\":"+dynamic));
        assertEquals("CORE_PATH_DYNAMIC_COST",error.code());
    }
    @Test void waypointPathsRetargetWithoutChangingCurrentPosition() {
        var definition=VdfLoader.load(document("""
                {"id":"route","kind":"CATMULL_ROM","space":"WORLD","parameterization":"ARC_LENGTH",
                 "points":[[0,0,0],[1,2,0],[4,0,0]]}
                """));
        var effect=CoreEffectInstance.start(definition);effect.advance(.5);
        var before=effect.snapshot().components().getFirst().worldPosition();
        var destination=new Model.Vec3(8,0,0);effect.updatePathTarget("c",destination);
        assertEquals(before,effect.snapshot().components().getFirst().worldPosition());
        effect.advance(1.5);
        assertEquals(destination,effect.snapshot().components().getFirst().worldPosition());
    }
    @Test void shippedExampleRunsAndStrictCompilesForRunRender() throws Exception {
        var definition=VdfLoader.load(Files.readString(Path.of("examples/waypoint_paths.vdf.json")));
        var target=CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json")));
        assertTrue(CoreCompiler.analyze(definition,target).stream().allMatch(entry->entry.status().equals("SUPPORTED")));
        var effect=CoreEffectInstance.start(definition);effect.advance(4);
        assertEquals(Model.EffectStatus.COMPLETED,effect.status());
        var components=effect.snapshot().components();
        assertEquals(new Model.Vec3(5,0,0),components.get(0).worldPosition());
        assertEquals(new Model.Vec3(5,0,2),components.get(1).worldPosition());
        assertEquals(new Model.Vec3(-1,0,4),components.get(2).worldPosition());
    }
}
