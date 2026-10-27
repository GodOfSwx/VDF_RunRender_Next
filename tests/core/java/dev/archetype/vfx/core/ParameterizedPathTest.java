package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ParameterizedPathTest {
    private Model.Definition loadExample() throws Exception {
        try(var input=getClass().getResourceAsStream("/examples/parameterized_path.vdf.json")) {
            if(input!=null)return VdfLoader.load(new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
        }
        var modulePath=java.nio.file.Path.of("examples/parameterized_path.vdf.json");
        var rootPath=java.nio.file.Path.of("core/examples/parameterized_path.vdf.json");
        var examplePath=java.nio.file.Files.isRegularFile(modulePath)?modulePath:rootPath;
        return VdfLoader.load(java.nio.file.Files.readString(examplePath));
    }
    private static VectorProgram vector(String x, ParameterLayout layout) {
        return ExpressionCompiler.compileVector(JsonParser.parseString("["+x+",0,0]"), layout, false);
    }

    @Test void linearAndJoinedBezierControlPointsRebuildFromParameters() {
        var layout=ParameterLayout.of(Map.of("x",new Model.ParameterSpec(2,0,10,ParameterMutability.RUNTIME)),null,Map.of("x",2.0));
        var zero=vector("0",layout);
        var end=vector("{\"parameter\":\"x\"}",layout);
        var line=new Model.Path("line","LINEAR",Model.Space.WORLD,new Model.Vec3(0,0,0),new Model.Vec3(2,0,0),java.util.List.of(),
                Model.Vec3.ZERO,0,0,0,0,0,"Y",true,java.util.List.of(zero,end));
        var moved=line.withParameters(new double[]{6},new double[8]);
        assertSame(line,line.withParameters(new double[]{2},new double[8]),"unchanged parameters reuse the existing path cache");
        assertEquals(2,line.end().x());
        assertEquals(6,moved.end().x());
        assertEquals(6,moved.evaluate(1).x());
        double[] tangent=new double[3]; moved.tangentInto(0.5,tangent);
        assertEquals(1,tangent[0],1e-9);

        var points=java.util.List.of(zero,vector("{\"mul\":[{\"parameter\":\"x\"},0.33]}",layout),
                vector("{\"mul\":[{\"parameter\":\"x\"},0.66]}",layout),end,
                end,vector("{\"add\":[{\"parameter\":\"x\"},1]}",layout),vector("{\"add\":[{\"parameter\":\"x\"},2]}",layout),vector("{\"add\":[{\"parameter\":\"x\"},3]}",layout));
        var curve=new Model.Path("curve","CUBIC_BEZIER",Model.Space.WORLD,null,null,
                java.util.List.of(new Model.Segment(new Model.Vec3(0,0,0),new Model.Vec3(.66,0,0),new Model.Vec3(1.32,0,0),new Model.Vec3(2,0,0)),
                        new Model.Segment(new Model.Vec3(2,0,0),new Model.Vec3(3,0,0),new Model.Vec3(4,0,0),new Model.Vec3(5,0,0))),
                Model.Vec3.ZERO,0,0,0,0,0,"Y",true,points);
        var movedCurve=curve.withParameters(new double[]{6},new double[8]);
        assertEquals(9,movedCurve.evaluate(1).x());
        assertEquals(5,curve.evaluate(1).x(),1e-9);
    }

    @Test void pathTracksDynamicControlPointDependencies() {
        var layout=ParameterLayout.of(Map.of("x",new Model.ParameterSpec(2,0,10,ParameterMutability.RUNTIME)),null,Map.of("x",2.0));
        var line=new Model.Path("line","LINEAR",Model.Space.WORLD,new Model.Vec3(0,0,0),new Model.Vec3(2,0,0),java.util.List.of(),
                Model.Vec3.ZERO,0,0,0,0,0,"Y",false,java.util.List.of(vector("0",layout),vector("{\"parameter\":\"x\"}",layout)));
        assertTrue(line.hasDynamicControlPoints());
        assertTrue(line.dependsOnParameter(0));
    }

    @Test void instanceRebuildsPathAfterRuntimeParameterUpdate() throws Exception {
        var instance=CoreEffectInstance.start(loadExample());
        instance.advance(0.5);
        double before=instance.snapshot().components().get(0).worldPosition().x();
        instance.updateParameters(Map.of("destination_x",8.0));
        instance.advance(0.01);
        double after=instance.snapshot().components().get(0).worldPosition().x();
        assertTrue(after>before+0.5,"updated path should move the component toward the new endpoint: "+before+" -> "+after);
    }

    @Test void irPreservesParameterizedPathExpressionsAndReportsAdapterWork() throws Exception {
        var definition=loadExample();
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        var p3=ir.getAsJsonObject("paths").getAsJsonObject("flight").getAsJsonArray("segments")
                .get(0).getAsJsonObject().getAsJsonArray("p3");
        assertTrue(p3.get(0).getAsJsonObject().has("parameter"));
        assertEquals(2,ir.get("irVersion").getAsInt());
        var targetPath=java.nio.file.Path.of("core/targets/vdf-runrender-0.5.capabilities.json");
        if(!java.nio.file.Files.exists(targetPath))targetPath=java.nio.file.Path.of("targets/vdf-runrender-0.5.capabilities.json");
        var target=CoreCompiler.loadCapabilities(java.nio.file.Files.readString(targetPath));
        assertTrue(target.dynamicPathControlPoints());
        assertTrue(CoreCompiler.analyze(definition,target).stream().noneMatch(entry->entry.feature().equals("path:flight:dynamic-control-points")));
        var legacyTarget=CoreCompiler.loadCapabilities("{\"target\":\"legacy\",\"nativePathKinds\":[\"CUBIC_BEZIER\"],\"spaces\":[\"WORLD\"],\"geometryKinds\":[\"BILLBOARD\"],\"propertyDrivers\":[],\"phaseTransitions\":true,\"terminalPoseHandoff\":true,\"irVersion\":2}");
        assertFalse(legacyTarget.dynamicPathControlPoints());
        assertTrue(CoreCompiler.analyze(definition,legacyTarget).stream().anyMatch(entry->entry.feature().equals("path:flight:dynamic-control-points")
                &&entry.status().equals("APPROXIMATION_REQUIRED")));
    }
}
