package dev.archetype.vfx.core;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import static dev.archetype.vfx.core.Model.*;

/** Contract tests for compact authoring, numeric motion and the reusable frame API. */
public final class AuthoringUpgradeTest {
    static int checks;
    static void check(boolean v,String label){checks++;if(!v)throw new AssertionError(label);}
    static void near(double a,double b,double tolerance){check(Math.abs(a-b)<=tolerance,a+" != "+b);}
    static void rejects(Runnable r,String code){try{r.run();throw new AssertionError("Expected "+code);}catch(CoreException e){check(e.code().equals(code),e.getMessage());}}
    static JsonObject base() throws Exception {return JsonParser.parseString(Files.readString(java.nio.file.Path.of("examples/golden_dome.vdf.json"))).getAsJsonObject();}
    static JsonObject first(JsonObject d){return d.getAsJsonArray("components").get(0).getAsJsonObject();}
    static Model.Path path(String fields) throws Exception {
        var d=base();d.getAsJsonArray("paths").set(0,JsonParser.parseString("{\"id\":\"projectile_path\","+fields+"}"));
        return VdfLoader.load(d.toString()).paths().get("projectile_path");
    }
    public static void main(String[] args) throws Exception {
        var spiral=path("\"kind\":\"SPIRAL\",\"center\":[1,2,3],\"start_radius\":4,\"end_radius\":0,\"turns\":2");
        check(spiral.space()==Space.LOCAL,"Default LOCAL");
        near(spiral.evaluate(0).x(),5,1e-12);near(spiral.evaluate(.5).x(),3,1e-12);
        check(spiral.evaluate(1).equals(new Vec3(1,2,3)),"Spiral convergence");
        var helix=path("\"kind\":\"HELIX\",\"center\":[0,0,0],\"radius\":2,\"turns\":-1,\"height\":5,\"axis\":\"Z\"");
        near(helix.evaluate(.25).y(),-2,1e-12);near(helix.evaluate(1).z(),5,1e-12);
        var orbit=path("\"kind\":\"ORBIT\",\"center\":[0,0,0],\"radius\":3,\"turns\":1,\"axis\":\"X\"");
        near(orbit.evaluate(.25).z(),3,1e-12);near(orbit.evaluate(1).y(),3,1e-12);
        rejects(()->spiral.evaluate(Double.NaN),"CORE_PATH_PROGRESS");
        var d=base();var c=first(d);c.remove("path");c.getAsJsonObject("emission").remove("burst_count");
        c.getAsJsonArray("drivers").add(JsonParser.parseString("{\"property\":\"transform.scale\",\"scalar_keys\":[{\"time\":0,\"value\":0},{\"time\":1,\"value\":2}]}"));
        var definition=VdfLoader.load(d.toString());var instance=CoreEffectInstance.start(definition,new Vec3(7,8,9));
        var frame=instance.update(.5);var comp=frame.components().getFirst();
        check(comp.worldPosition().equals(new Vec3(7,8,9)),"Stationary anchor");
        check(comp.properties().scale().equals(new Vec3(1,1,1)),"Uniform scalar scale");
        check(comp.emittedCount()==1,"Default burst");
        check(CoreEffectInstance.start(definition,new Vec3(7,8,9)).update(1.7).phaseAnchor().equals(new Vec3(7,8,9)),"Stationary terminal handoff");
        for(String none:List.of("null","\"NONE\"","\"\"")){c.add("path",JsonParser.parseString(none));check(VdfLoader.load(d.toString()).components().get("projectile").path()==null,"Stationary spelling");}
        c.addProperty("path","typo");String invalidPath=d.toString();rejects(()->VdfLoader.load(invalidPath),"CORE_REFERENCE");
        check(VdfLoader.load(definition.toVdfJson()).toVdfJson().equals(definition.toVdfJson()),"Compact roundtrip");
        for(var easing:Interpolation.values()) {
            var driver=new Driver("emission.rate",Clock.ELEMENT_AGE,easing,List.of(new ScalarKey(0,2),new ScalarKey(2,10)),List.of());
            double total=0;int steps=10000;
            for(int i=0;i<steps;i++)total+=driver.scalar(-1+(i+.5)*4/steps)*4/steps;
            near(driver.integrate(-1,3),total,1e-6);
            near(driver.integrate(-1,.73)+driver.integrate(.73,3),driver.integrate(-1,3),1e-10);
            var vector=new Driver("transform.scale",Clock.PHASE_TIME,easing,List.of(),List.of(new VectorKey(0,Vec3.ZERO),new VectorKey(1,new Vec3(2,4,6))));
            double[] out=new double[3];vector.vectorInto(.25,out);
            near(out[0],2*easing.apply(.25),1e-12);near(vector.vector(.25).z(),out[2],1e-12);
        }
        // Unequal straight Bezier segments (20m + 2m) should cover 11m halfway in distance mode.
        String segments="\"segments\":[{\"p0\":[0,0,0],\"p1\":[0,0,0],\"p2\":[20,0,0],\"p3\":[20,0,0]},{\"p0\":[20,0,0],\"p1\":[20,0,0],\"p2\":[22,0,0],\"p3\":[22,0,0]}]";
        var arc=path("\"kind\":\"CUBIC_BEZIER\",\"parameterization\":\"ARC_LENGTH\","+segments);
        var legacy=path("\"kind\":\"CUBIC_BEZIER\","+segments);
        near(arc.evaluate(.5).x(),11,1e-4);near(legacy.evaluate(.5).x(),20,1e-12);
        near(arc.evaluate(.99).x(),21.78,1e-4);
        var zero=path("\"kind\":\"CUBIC_BEZIER\",\"parameterization\":\"ARC_LENGTH\",\"segments\":[{\"p0\":[0,0,0],\"p1\":[0,0,0],\"p2\":[0,0,0],\"p3\":[0,0,0]}]");
        check(zero.evaluate(.5).equals(Vec3.ZERO),"Zero-length arc");
        d=base();d.add("parameters",JsonParser.parseString("{\"range\":12,\"speed\":6,\"scale\":1}"));
        d.getAsJsonArray("paths").set(0,JsonParser.parseString("{\"id\":\"projectile_path\",\"kind\":\"LINEAR\",\"space\":\"WORLD\",\"start\":[0,0,0],\"end\":[0,0,{\"parameter\":\"range\"}]}"));
        first(d).getAsJsonObject("emission").add("element_lifetime_seconds",JsonParser.parseString("{\"parameter\":\"range\",\"divisor\":\"speed\"}"));
        first(d).getAsJsonArray("drivers").add(JsonParser.parseString("{\"property\":\"transform.scale\",\"vec3_keys\":[{\"time\":0,\"value\":{\"parameter\":\"scale\"}}]}"));
        var template=VdfLoader.load(d.toString());var params=new HashMap<>(Map.of("range",35.0,"speed",7.0,"scale",1.5));
        var bound=CoreEffectInstance.start(template,Vec3.ZERO,params);params.put("range",100.0);
        near(bound.update(2.5).components().getFirst().worldPosition().z(),17.5,1e-12);
        near(bound.snapshot().components().getFirst().properties().scale().y(),1.5,1e-12);
        near(bound.update(2.5).phaseAnchor().z(),35,1e-12);
        near(template.paths().get("projectile_path").evaluate(1).z(),12,1e-12);
        near(VdfLoader.load(bound.definition().toVdfJson()).paths().get("projectile_path").evaluate(1).z(),35,1e-12);
        rejects(()->CoreEffectInstance.start(template,Vec3.ZERO,Map.of("unknown",1.0)),"CORE_PARAMETER");
        rejects(()->CoreEffectInstance.start(template,Vec3.ZERO,Map.of("speed",0.0)),"CORE_PARAMETER");
        rejects(()->CoreEffectInstance.start(template,Vec3.ZERO,Map.of("range",Double.NaN)),"CORE_PARAMETER");
        check(VdfLoader.load(template.toVdfJson()).toVdfJson().contains("parameter"),"Bindings survive roundtrip");
        // Mutable buffer matches immutable API, including transitions; previously returned snapshots stay unchanged.
        var original=VdfLoader.load(base().toString());var a=CoreEffectInstance.start(original);var b=CoreEffectInstance.start(original);
        var buffer=b.newFrameBuffer();var retained=a.snapshot();
        for(int i=0;i<36;i++) {
            var expected=a.update(.1);b.advance(.1);b.snapshotInto(buffer);
            check(buffer.status==expected.status()&&buffer.phaseId.equals(expected.phaseId()),"Frame metadata");
            for(int j=0;j<buffer.count;j++) {
                var value=expected.components().get(j);near(buffer.x[j],value.worldPosition().x(),1e-12);
                near(buffer.scaleX[j],value.properties().scale().x(),1e-12);
                check(buffer.emitted[j]==value.emittedCount(),"Frame emission");
            }
        }
        near(retained.effectTimeSeconds(),0,0);check(retained.phaseId().equals("travel"),"Immutable retained snapshot");
        var terminal=CoreEffectInstance.start(original);terminal.advance(100);check(terminal.status()==EffectStatus.COMPLETED,"Advance completion");
        check(JsonParser.parseString(CoreCompiler.toIrJson(original)).getAsJsonObject().get("irVersion").getAsInt()==1,"Legacy IR version");
        check(JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt()==2,"Extended IR version");
        var localDefinition=base();localDefinition.getAsJsonArray("paths").get(0).getAsJsonObject().addProperty("space","LOCAL");
        CoreEffectInstance.BufferedSpaceResolver resolver=(space,point,ax,ay,az,time)->{point[0]+=ax+3;point[1]+=ay;point[2]+=az;};
        var local=CoreEffectInstance.start(VdfLoader.load(localDefinition.toString()),Vec3.ZERO,resolver);var localFrame=local.newFrameBuffer();
        local.advance(.2);local.snapshotInto(localFrame);near(localFrame.x[0],3,1e-12);
        var nullClock=JsonParser.parseString(definition.toVdfJson()).getAsJsonObject();
        first(nullClock).getAsJsonArray("drivers").get(0).getAsJsonObject().add("clock",JsonNull.INSTANCE);
        rejects(()->VdfLoader.load(nullClock.toString()),"CORE_TYPE");
        String negativeSpiral=base().toString().replace("\"kind\":\"CUBIC_BEZIER\"","\"kind\":\"UNKNOWN\"");
        rejects(()->VdfLoader.load(negativeSpiral),"CORE_TOKEN");
        // SPHERE geometry check
        var sphereDoc = base();
        sphereDoc.getAsJsonArray("geometries").add(JsonParser.parseString("{\"id\":\"test_sphere\",\"kind\":\"SPHERE\",\"radius\":2.5,\"facets\":32}"));
        var sphereDef = VdfLoader.load(sphereDoc.toString());
        check(sphereDef.geometries().containsKey("test_sphere"), "SPHERE geometry parsed");
        check(sphereDef.geometries().get("test_sphere").kind().equals("SPHERE"), "SPHERE kind");
        check(JsonParser.parseString(CoreCompiler.toIrJson(sphereDef)).getAsJsonObject().get("irVersion").getAsInt()==2,"SPHERE requires IR v2");
        var sphereCapabilities=CoreCompiler.loadCapabilities("{\"target\":\"sphere\",\"nativePathKinds\":[],\"spaces\":[],\"geometryKinds\":[\"SPHERE\"],\"propertyDrivers\":[],\"phaseTransitions\":false,\"terminalPoseHandoff\":false,\"irVersion\":2}");
        check(sphereCapabilities.geometryKinds().contains("SPHERE"),"SPHERE capability accepted");

        var cubeDoc = base();
        cubeDoc.getAsJsonArray("geometries").add(JsonParser.parseString("{\"id\":\"test_cube\",\"kind\":\"CUBE\",\"size\":1.5}"));
        var cubeDef = VdfLoader.load(cubeDoc.toString());
        check(cubeDef.geometries().get("test_cube").spec() instanceof Model.CubeGeometry cube && cube.size() == 1.5,
                "CUBE size survives parsing");
        check(JsonParser.parseString(CoreCompiler.toIrJson(cubeDef)).getAsJsonObject().get("irVersion").getAsInt() == 2,
                "CUBE requires IR v2");
        var invalidCube = base();
        invalidCube.getAsJsonArray("geometries").add(JsonParser.parseString("{\"id\":\"bad_cube\",\"kind\":\"CUBE\",\"size\":0}"));
        rejects(() -> VdfLoader.load(invalidCube.toString()), "CORE_RANGE");

        var pyramidDoc = base();
        pyramidDoc.getAsJsonArray("geometries").add(JsonParser.parseString(
                "{\"id\":\"test_pyramid\",\"kind\":\"PYRAMID\",\"base_size\":2.0,\"height\":3.0}"));
        var pyramidDef = VdfLoader.load(pyramidDoc.toString());
        check(pyramidDef.geometries().get("test_pyramid").spec() instanceof Model.PyramidGeometry pyramid
                        && pyramid.baseSize() == 2.0 && pyramid.height() == 3.0,
                "PYRAMID dimensions survive parsing");
        check(JsonParser.parseString(CoreCompiler.toIrJson(pyramidDef)).getAsJsonObject().get("irVersion").getAsInt() == 2,
                "PYRAMID requires IR v2");
        var invalidPyramid = base();
        invalidPyramid.getAsJsonArray("geometries").add(JsonParser.parseString(
                "{\"id\":\"bad_pyramid\",\"kind\":\"PYRAMID\",\"base_size\":1.0,\"height\":0}"));
        rejects(() -> VdfLoader.load(invalidPyramid.toString()), "CORE_RANGE");

        var coneDoc = base();
        coneDoc.getAsJsonArray("geometries").add(JsonParser.parseString(
                "{\"id\":\"test_cone\",\"kind\":\"CONE\",\"radius\":1.25,\"height\":3.0}"));
        var coneDef = VdfLoader.load(coneDoc.toString());
        check(coneDef.geometries().get("test_cone").spec() instanceof Model.ConeGeometry cone
                        && cone.radius() == 1.25 && cone.height() == 3.0 && cone.facets() == 32,
                "CONE dimensions and default facets survive parsing");
        check(JsonParser.parseString(CoreCompiler.toIrJson(coneDef)).getAsJsonObject().get("irVersion").getAsInt() == 2,
                "CONE requires IR v2");
        var invalidCone = base();
        invalidCone.getAsJsonArray("geometries").add(JsonParser.parseString(
                "{\"id\":\"bad_cone\",\"kind\":\"CONE\",\"radius\":1.0,\"height\":1.0,\"facets\":2}"));
        rejects(() -> VdfLoader.load(invalidCone.toString()), "CORE_RANGE");

        var surfaceArcDoc = base();
        surfaceArcDoc.getAsJsonArray("geometries").add(JsonParser.parseString(
                "{\"id\":\"surface_arc\",\"kind\":\"ELECTRIC_ARC_FIELD\",\"distribution\":\"SPHERE\","
                + "\"min_radius\":0.9,\"max_radius\":1.1,\"surface_follow\":true,\"surface_span\":1.7}"));
        var surfaceArcDef = VdfLoader.load(surfaceArcDoc.toString());
        check(surfaceArcDef.geometries().get("surface_arc").spec() instanceof Model.ElectricArcFieldGeometry surfaceArc
                        && surfaceArc.surfaceFollow() && surfaceArc.surfaceSpan() == 1.7,
                "Electric arcs can follow a spherical surface");
        var invalidSpan = base();
        invalidSpan.getAsJsonArray("geometries").add(JsonParser.parseString(
                "{\"id\":\"bad_arc\",\"kind\":\"ELECTRIC_ARC_FIELD\",\"surface_span\":0}"));
        rejects(() -> VdfLoader.load(invalidSpan.toString()), "CORE_RANGE");

        // repeat_along_path uses physical distance even when Bezier parameter time is non-uniform.
        var repDoc = base();
        repDoc.getAsJsonArray("paths").set(0,JsonParser.parseString("{\"id\":\"projectile_path\",\"kind\":\"CUBIC_BEZIER\",\"space\":\"WORLD\",\"segments\":[{\"p0\":[0,0,0],\"p1\":[0,0,0],\"p2\":[0,0,12],\"p3\":[0,0,12]}]}"));
        repDoc.getAsJsonArray("components").add(JsonParser.parseString(
            "{\"id\":\"wake_ring\",\"role\":\"SECONDARY\",\"geometry\":\"shock_ring\",\"material\":\"projectile_gold\",\"path\":\"projectile_path\"," +
            "\"repeat_along_path\":{\"interval_distance\":3.0,\"speed\":10.0,\"start_distance\":1.0,\"count\":4}," +
            "\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":0.5}," +
            "\"drivers\":[]}"
        ));
        var travelPhase=repDoc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject();
        travelPhase.getAsJsonArray("components").add("wake_ring");
        travelPhase.add("completion",JsonParser.parseString("{\"kind\":\"COMPONENT\",\"component\":\"wake_ring\"}"));
        repDoc.getAsJsonObject("composition").getAsJsonArray("transitions").get(0).getAsJsonObject().getAsJsonObject("anchor").addProperty("component","wake_ring");
        var repDef = VdfLoader.load(repDoc.toString());
        check(repDef.components().containsKey("wake_ring_1"), "wake_ring_1 generated");
        check(repDef.components().containsKey("wake_ring_4"), "wake_ring_4 generated");
        check(repDef.phases().get("travel").components().contains("wake_ring_1"), "wake_ring_1 in travel phase");
        check(repDef.phases().get("travel").components().contains("wake_ring_4"), "wake_ring_4 in travel phase");
        for(int i=1;i<=4;i++) {
            var repeated=repDef.components().get("wake_ring_"+i);
            near(repeated.activationSeconds(),(.1+.3*(i-1)),1e-12);
            near(repDef.paths().get(repeated.path()).start().z(),1+3*(i-1),1e-4);
        }
        check(repDef.phases().get("travel").completionComponent().equals("wake_ring_4"),"Repeated completion resolves to final instance");
        check(repDef.transitions().getFirst().anchorComponent().equals("wake_ring_4"),"Repeated anchor resolves to final instance");
        near(CoreEffectInstance.start(repDef).update(1.5).phaseAnchor().z(),10,1e-4);
        var repIr=JsonParser.parseString(CoreCompiler.toIrJson(repDef)).getAsJsonObject();
        check(repIr.get("irVersion").getAsInt()==2,"Repeat requires IR v2");
        check(repIr.getAsJsonObject("components").has("wake_ring_4"),"IR contains expanded repeated component");
        check(!repIr.getAsJsonObject("components").getAsJsonObject("wake_ring").has("repeatAlongPath"),"IR removes authoring repeat syntax");
        check(repIr.getAsJsonObject("paths").has("path_wake_ring_4"),"IR contains expanded repeated path");
        var irTravel=repIr.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject();
        check(irTravel.getAsJsonArray("components").toString().contains("wake_ring_4"),"IR phase references expanded repeated component");
        check(irTravel.getAsJsonObject("completion").get("component").getAsString().equals("wake_ring_4"),"IR completion references final repeated component");
        var irTransition=repIr.getAsJsonObject("composition").getAsJsonArray("transitions").get(0).getAsJsonObject();
        check(irTransition.getAsJsonObject("anchor").get("component").getAsString().equals("wake_ring_4"),"IR anchor references final repeated component");

        var overrun=repDoc.deepCopy();
        overrun.getAsJsonArray("components").get(3).getAsJsonObject().getAsJsonObject("repeat_along_path").addProperty("count",5);
        rejects(()->VdfLoader.load(overrun.toString()),"CORE_REPEAT_RANGE");
        var collision=repDoc.deepCopy();
        collision.getAsJsonArray("paths").add(JsonParser.parseString("{\"id\":\"path_wake_ring_1\",\"kind\":\"LINEAR\",\"space\":\"WORLD\",\"start\":[0,0,0],\"end\":[0,0,1]}"));
        rejects(()->VdfLoader.load(collision.toString()),"CORE_DUPLICATE");

        // Typed render data removes adapter-side JSON decoding while preserving serialized VDF.
        var typed=VdfLoader.load(base().toString());
        var placementDoc=base();
        placementDoc.getAsJsonArray("geometries").get(1).getAsJsonObject().addProperty("pivot","CENTER");
        placementDoc.getAsJsonArray("geometries").get(2).getAsJsonObject().addProperty("plane","XZ");
        var placed=VdfLoader.load(placementDoc.toString());
        check(((DirectionalHullGeometry)placed.geometries().get("dome_hull").spec()).pivot()==GeometryPivot.CENTER,"Directional hull pivot metadata");
        check(((AnnulusGeometry)placed.geometries().get("shock_ring").spec()).plane()==GeometryPlane.XZ,"Annulus plane metadata");
        check(typed.geometries().get("projectile_quad").spec() instanceof BillboardGeometry billboard
                && billboard.width()==1&&billboard.height()==1,"Typed billboard geometry");
        var typedMaterial=typed.materials().get("dome_gold").spec();
        check(typedMaterial.color().alpha()==.34&&typedMaterial.blend()==Blend.ALPHA
                && typedMaterial.surface()!=null&&typedMaterial.surface().noise().seed()==42,"Typed Material Surface");

        // Parameter binding reuses a bounded compiled variant and live updates retain clocks/state.
        var cachedA=VdfLoader.bind(template,Map.of("range",24.0,"speed",6.0,"scale",2.0));
        var cachedB=VdfLoader.bind(template,Map.of("scale",2.0,"speed",6.0,"range",24.0));
        check(cachedA==cachedB,"Equivalent parameter maps reuse compiled bound definition");
        var live=CoreEffectInstance.start(template,Vec3.ZERO);
        live.advance(1);near(live.snapshot().components().getFirst().worldPosition().z(),6,1e-12);
        live.updateParameters(Map.of("range",24.0,"speed",6.0,"scale",2.0));
        live.advance(1);var liveComponent=live.snapshot().components().getFirst();
        near(liveComponent.worldPosition().z(),12,1e-12);near(liveComponent.properties().scale().x(),2,1e-12);

        // Path tangent orientation, authored Euler rotation and live component parenting.
        var orientedDoc=base();var orientedComponent=first(orientedDoc);
        orientedComponent.addProperty("orientation","PATH_TANGENT");
        orientedComponent.getAsJsonArray("drivers").add(JsonParser.parseString(
                "{\"property\":\"transform.rotation\",\"clock\":\"PHASE_TIME\",\"interpolation\":\"LINEAR\",\"vec3_keys\":[{\"time\":0,\"value\":[0,0,0]},{\"time\":1,\"value\":[0,2,0]}]}"));
        orientedDoc.getAsJsonArray("components").add(JsonParser.parseString(
                "{\"id\":\"child_aura\",\"role\":\"SECONDARY\",\"geometry\":\"projectile_quad\",\"material\":\"projectile_gold\",\"parent\":\"projectile\",\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":1.6},\"drivers\":[]}"));
        orientedDoc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().getAsJsonArray("components").add("child_aura");
        var oriented=CoreEffectInstance.start(VdfLoader.load(orientedDoc.toString()));var orientedFrame=oriented.update(.5);
        var projectile=orientedFrame.components().stream().filter(value->value.id().equals("projectile")).findFirst().orElseThrow();
        var child=orientedFrame.components().stream().filter(value->value.id().equals("child_aura")).findFirst().orElseThrow();
        near(Math.sqrt(projectile.properties().forward().x()*projectile.properties().forward().x()+projectile.properties().forward().y()*projectile.properties().forward().y()+projectile.properties().forward().z()*projectile.properties().forward().z()),1,1e-12);check(projectile.properties().forward().z()>0,"Path tangent points along path");near(projectile.properties().rotation().y(),1,1e-12);
        check(child.worldPosition().equals(projectile.worldPosition()),"Stationary child follows live parent position");
        var parentCycle=orientedDoc.deepCopy();parentCycle.getAsJsonArray("components").get(0).getAsJsonObject().addProperty("parent","child_aura");
        rejects(()->VdfLoader.load(parentCycle.toString()),"CORE_PARENT_CYCLE");

        // Typed emitter motion is parsed once and exposed without renderer-side JSON decoding.
        var emitterDoc=base();var emitterJson=first(emitterDoc).getAsJsonObject("emission");
        emitterJson.add("motion",JsonParser.parseString("{\"spawn_shape\":\"SPHERE\",\"dimensions\":[1,2,3],\"velocity\":[0,1,0],\"velocity_variation\":[0.1,0.2,0.3],\"acceleration\":[0,-0.2,0],\"drag\":0.05,\"seed\":17}"));
        var motion=VdfLoader.load(emitterDoc.toString()).components().get("projectile").emission().motion();
        check(motion.spawnShape()==SpawnShape.SPHERE&&motion.dimensions().equals(new Vec3(1,2,3))
                &&motion.velocity().y()==1&&motion.drag()==.05&&motion.seed()==17,"Typed emitter motion");
        var invalidMotion=emitterDoc.deepCopy();first(invalidMotion).getAsJsonObject("emission").getAsJsonObject("motion")
                .add("velocity_variation",JsonParser.parseString("[-1,0,0]"));
        rejects(()->VdfLoader.load(invalidMotion.toString()),"CORE_EMITTER_RANGE");

        // Semantic signals can carry authoritative pose vectors and live numeric parameters atomically.
        var signalDoc=JsonParser.parseString(template.toVdfJson()).getAsJsonObject();
        var signalTransition=signalDoc.getAsJsonObject("composition").getAsJsonArray("transitions").get(0).getAsJsonObject();
        signalTransition.add("trigger",JsonParser.parseString("{\"kind\":\"SIGNAL\",\"signal\":\"impact\"}"));
        signalTransition.remove("anchor");
        var signaled=CoreEffectInstance.start(VdfLoader.load(signalDoc.toString()));
        var payload=new CoreEffectInstance.SignalPayload(new Vec3(4,5,6),new Vec3(0,1,0),new Vec3(0,0,1),
                Map.of("range",24.0,"speed",6.0,"scale",2.0));
        var signalFrame=signaled.signal("impact",payload);
        check(signalFrame.phaseId().equals("impact")&&signalFrame.phaseAnchor().equals(new Vec3(4,5,6)),"Signal payload position anchors target phase");
        check(signaled.lastSignal().normal().equals(new Vec3(0,1,0))&&signaled.definition().paths().get("projectile_path").end().z()==24,
                "Signal payload retains factual vectors and applies parameters");

        // Long-running cyclic compositions retain a bounded diagnostic history.
        var bounded=base();var outbound=bounded.getAsJsonObject("composition").getAsJsonArray("transitions").get(0).getAsJsonObject();
        outbound.add("trigger",JsonParser.parseString("{\"kind\":\"TIME_REACHED\",\"seconds\":0.001}"));outbound.remove("anchor");
        bounded.getAsJsonObject("composition").getAsJsonArray("transitions").add(JsonParser.parseString(
                "{\"id\":\"return\",\"from\":\"impact\",\"to\":\"travel\",\"trigger\":{\"kind\":\"TIME_REACHED\",\"seconds\":0.001}}"));
        var boundedInstance=CoreEffectInstance.start(VdfLoader.load(bounded.toString()));boundedInstance.advance(.6);
        check(boundedInstance.transitionCount()>=599&&boundedInstance.snapshot().transitionsTaken().size()==256,
                "Transition diagnostics use a bounded history with an unbounded total counter");

        System.out.println("PASS: "+checks+" authoring upgrade checks");
    }
}
