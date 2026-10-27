package dev.archetype.vfx.core;

import java.nio.file.*;
import java.nio.file.Path;
import java.util.*;
import com.google.gson.*;
import static dev.archetype.vfx.core.Model.*;

/** Executable behavior tests. Runs under Gradle check, without Minecraft or Node. */
public final class CoreAcceptanceTest {
    private static int assertions;
    private static String source;
    private static void check(boolean value,String message) { assertions++; if(!value) throw new AssertionError(message); }
    private static void near(double actual,double expected,String message) { check(Math.abs(actual-expected)<1e-9,message+": "+actual+" != "+expected); }
    private static void reject(Runnable action,String message) { try { action.run(); } catch(CoreException e) { assertions++; return; } throw new AssertionError(message); }
    private static ComponentSnapshot component(Snapshot s,String id) { return s.components().stream().filter(c->c.id().equals(id)).findFirst().orElseThrow(); }
    private static JsonObject raw() { return JsonParser.parseString(source).getAsJsonObject(); }
    private static JsonObject projectile(JsonObject root) { return root.getAsJsonArray("components").get(0).getAsJsonObject(); }
    private static JsonObject transition(JsonObject root) { return root.getAsJsonObject("composition").getAsJsonArray("transitions").get(0).getAsJsonObject(); }
    private static CoreEffectInstance instance(JsonObject raw) { return CoreEffectInstance.start(VdfLoader.load(raw.toString())); }
    public static void main(String[] args) throws Exception {
        source=Files.readString(Path.of("examples/golden_dome.vdf.json"));
        var d=VdfLoader.load(source);
        check(VdfLoader.load(d.toVdfJson()).toVdfJson().equals(d.toVdfJson()),"VDF roundtrip");
        var path=d.paths().get("projectile_path");
        near(path.evaluate(.5).y(),3.7,"Parabola apex"); near(path.evaluate(.5).z(),6,"Parabola distance");
        check(path.sample(16).getLast().equals(new Vec3(0,0,12)),"Path endpoint");
        reject(()->path.evaluate(Double.NaN),"Reject NaN progress"); reject(()->path.sample(0),"Reject zero samples");
        try { d.paths().clear(); throw new AssertionError("Mutable definition"); } catch(UnsupportedOperationException expected) { assertions++; }
        var effect=CoreEffectInstance.start(d,new Vec3(10,0,20));
        check(component(effect.snapshot(),"projectile").worldPosition().equals(new Vec3(10,1.4,20)),"Root offset");
        near(component(effect.snapshot(),"projectile").properties().opacity(),.95,"Material alpha");
        var hit=effect.update(1.7);
        check(hit.phaseId().equals("impact"),"Projectile enters impact"); near(hit.phaseTimeSeconds(),.1,"Remaining delta after transition");
        check(hit.phaseAnchor().equals(new Vec3(10,0,32)),"Terminal position handoff");
        check(hit.transitionsTaken().equals(List.of("projectile_hits")),"One transition");
        var split=CoreEffectInstance.start(d,new Vec3(10,0,20)); split.update(.8); split.update(.8);
        check(split.update(.1).equals(hit),"Partitioned updates produce identical snapshots");
        near(component(effect.update(1.1),"dome").properties().scale().x(),1,"Full dome scale");
        near(component(effect.update(.4),"dome").properties().dissolve(),.5,"Dissolve interpolation");
        check(effect.update(.4).status()==EffectStatus.COMPLETED,"End of effect");
        reject(()->effect.update(.1),"Terminal update"); check(effect.signal("hit").status()==EffectStatus.COMPLETED,"Terminal signal handled safely");
        var overshoot=CoreEffectInstance.start(d).update(100);
        near(overshoot.effectTimeSeconds(),3.6,"Large delta clamps to true completion time");
        near(overshoot.phaseTimeSeconds(),2,"Terminal phase clock does not overrun");
        check(CoreEffectInstance.start(d).stop().status()==EffectStatus.STOPPED,"Explicit stop");
        reject(()->CoreEffectInstance.start(d).update(-1),"Negative time");
        reject(()->CoreEffectInstance.start(d).update(Double.NaN),"NaN time");
        var delayed=raw(); projectile(delayed).addProperty("activation_seconds",.5);
        var delayedEffect=instance(delayed);
        check(component(delayedEffect.update(.25),"projectile").emittedCount()==0,"No preactivation burst");
        check(component(delayedEffect.update(.25),"projectile").emittedCount()==1,"Burst at activation");

        var signaled=raw(); transition(signaled).add("trigger",JsonParser.parseString("{\"kind\":\"SIGNAL\",\"signal\":\"hit\"}"));
        transition(signaled).getAsJsonObject("anchor").addProperty("pose","CURRENT");
        var signalEffect=instance(signaled); var before=signalEffect.update(.4);
        check(signalEffect.signal("unrelated").phaseId().equals("travel"),"Unknown signals discarded");
        var signaledHit=signalEffect.signal("hit");
        check(signaledHit.phaseAnchor().equals(component(before,"projectile").worldPosition()),"Signal transfers current position");
        near(signaledHit.phaseTimeSeconds(),0,"Signal resets phase clock");
        var factual=instance(signaled); factual.update(.4);
        check(factual.signal("hit",new Vec3(2,3,4)).phaseAnchor().equals(new Vec3(2,3,4)),"Runtime collision position overrides authored path anchor");
        var timed=raw(); transition(timed).add("trigger",JsonParser.parseString("{\"kind\":\"TIME_REACHED\",\"seconds\":2}"));
        var timer=instance(timed); check(timer.update(1.8).status()==EffectStatus.RUNNING,"Wait for authored later transition");
        near(timer.update(.3).phaseTimeSeconds(),.1,"Later time boundary");

        for(String clock:List.of("ELEMENT_AGE","PHASE_TIME","EFFECT_TIME")) {
            var rate=raw(); transition(rate).add("trigger",JsonParser.parseString("{\"kind\":\"SIGNAL\",\"signal\":\"hit\"}"));
            projectile(rate).addProperty("activation_seconds",.5);
            projectile(rate).getAsJsonObject("emission").addProperty("element_lifetime_seconds",1);
            projectile(rate).getAsJsonArray("drivers").add(JsonParser.parseString("{\"property\":\"emission.rate\",\"clock\":\""+clock+"\",\"interpolation\":\"LINEAR\",\"scalar_keys\":[{\"time\":0,\"value\":0},{\"time\":10,\"value\":40}]}"));
            var r=instance(rate); long count=component(r.update(1.5),"projectile").emittedCount();
            check(count==(clock.equals("ELEMENT_AGE")?3:5),"Integrated rate and delayed activation: "+clock);
            check(component(r.update(2),"projectile").emittedCount()==count,"Emission count frozen after completion: "+clock);
        }
        for(String clock:List.of("ELEMENT_AGE","PHASE_TIME","EFFECT_TIME")) {
            var rate=raw(); var dome=rate.getAsJsonArray("components").get(1).getAsJsonObject();
            dome.addProperty("activation_seconds",.3); dome.getAsJsonObject("emission").addProperty("element_lifetime_seconds",.5);
            dome.getAsJsonArray("drivers").add(JsonParser.parseString("{\"property\":\"emission.rate\",\"clock\":\""+clock+"\",\"interpolation\":\"LINEAR\",\"scalar_keys\":[{\"time\":0,\"value\":0},{\"time\":10,\"value\":40}]}"));
            var r=instance(rate); var count=component(r.update(2.4),"dome").emittedCount();
            check(count==switch(clock){case "ELEMENT_AGE"->1;case "PHASE_TIME"->2;default->5;},"Clock origin after a phase transition: "+clock);
            check(component(r.update(.5),"dome").emittedCount()==count,"Frozen second-phase emission: "+clock);
        }
        var stepped=raw(); projectile(stepped).getAsJsonArray("drivers").add(JsonParser.parseString("{\"property\":\"emission.rate\",\"clock\":\"ELEMENT_AGE\",\"interpolation\":\"CONSTANT\",\"scalar_keys\":[{\"time\":0,\"value\":2},{\"time\":0.5,\"value\":4}]}"));
        check(component(instance(stepped).update(1),"projectile").emittedCount()==4,"Piecewise constant integral");
        var cycle=raw(); transition(cycle).add("trigger",JsonParser.parseString("{\"kind\":\"TIME_REACHED\",\"seconds\":0}"));
        transition(cycle).remove("anchor");
        cycle.getAsJsonObject("composition").getAsJsonArray("transitions").add(JsonParser.parseString("{\"id\":\"return\",\"from\":\"impact\",\"to\":\"travel\",\"trigger\":{\"kind\":\"TIME_REACHED\",\"seconds\":0}}"));
        var looping=instance(cycle); reject(()->looping.update(0),"Zero-time transition cycle is bounded");
        check(looping.snapshot().status()==EffectStatus.FAILED,"Failed transition loop becomes terminal");
        reject(()->looping.update(0),"Failed effect cannot keep looping");
        try { hit.components().clear(); throw new AssertionError("Mutable snapshot"); } catch(UnsupportedOperationException expected) { assertions++; }
        var local=raw(); local.getAsJsonArray("paths").get(0).getAsJsonObject().addProperty("space","LOCAL");
        var localDef=VdfLoader.load(local.toString());
        reject(()->CoreEffectInstance.start(localDef),"Do not silently treat LOCAL as WORLD");
        var resolved=CoreEffectInstance.start(localDef,Vec3.ZERO,(space,p,anchor,time)->anchor.add(p).add(new Vec3(3,0,0)));
        near(component(resolved.snapshot(),"projectile").worldPosition().x(),3,"Custom coordinate resolver");

        reject(()->VdfLoader.load(source.replace("\"vdf_version\": 1","\"vdf_version\": 2")),"Unsupported version");
        reject(()->VdfLoader.load(source.replace("\"vdf_version\": 1","\"vdf_version\": 1, \"unexpected\": true")),"Unknown root field");
        reject(()->VdfLoader.load(source.replace("\"width\": 1","\"width\": \"1\"")),"Reject numeric strings");
        reject(()->VdfLoader.load(source.replace("\"width\": 1","\"width\": 1, \"typo\": 5")),"Unknown nested field");
        reject(()->VdfLoader.load(source.replace("\"width\": 1","\"width\": 1, \"width\": 2")),"Duplicate JSON keys");
        reject(()->VdfLoader.load(source+" true"),"Trailing JSON");
        reject(()->VdfLoader.load("/* comment */"+source),"Comments are not JSON");
        var wrongRef=raw(); projectile(wrongRef).addProperty("material","missing"); reject(()->instance(wrongRef),"Unresolved material");
        var wrongAnchor=raw(); transition(wrongAnchor).getAsJsonObject("anchor").addProperty("component","dome"); reject(()->instance(wrongAnchor),"Foreign anchor");
        var wrongCurve=raw(); var drivers=wrongCurve.getAsJsonArray("components").get(1).getAsJsonObject().getAsJsonArray("drivers"); drivers.add(drivers.get(0).deepCopy()); reject(()->instance(wrongCurve),"Duplicate drivers");
        var target=CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/neoforge-runtime-v1.capabilities.json")));
        check(CoreCompiler.analyze(d,target).stream().anyMatch(e->e.feature().equals("material:dome_gold:V4")&&e.status().equals("UNSUPPORTED")),"Report material limitations");
        var currentTarget=CoreCompiler.loadCapabilities(Files.readString(Path.of("targets/vdf-runrender-0.4.capabilities.json")));
        check(currentTarget.irVersion()==2&&currentTarget.particleMotion()&&currentTarget.uvScroll()&&currentTarget.easing()&&currentTarget.arcLength()&&currentTarget.componentParenting()&&currentTarget.pathTangent()&&currentTarget.geometryPlane()&&currentTarget.geometryPivot(),"Current Runtime declares exact and approximated extended support");
        reject(()->CoreCompiler.loadCapabilities("{}"),"Missing capability fields");
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject();
        check(ir.get("irVersion").getAsInt()==1,"IR version");
        check(ir.getAsJsonObject("components").getAsJsonObject("projectile").has("activationSeconds"),"IR retains camelCase contract");
        if(args.length>0) parity(Path.of(args[0]));
        System.out.println("PASS: "+assertions+" Java Core acceptance checks");
    }
    private static void parity(Path file) throws Exception {
        var expected=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var gson=new Gson(); var definition=VdfLoader.load(source);
        compare(JsonParser.parseString(CoreCompiler.toIrJson(definition)),expected.get("ir"),"ir");
        for(var checkpoint:expected.getAsJsonArray("checkpoints")) {
            var c=checkpoint.getAsJsonObject(); var effect=CoreEffectInstance.start(definition,new Vec3(10,0,20));
            var actual=gson.toJsonTree(effect.update(c.get("seconds").getAsDouble()));
            compare(actual,c.get("snapshot"),"snapshot");
        }
        System.out.println("PASS: TypeScript/Java IR and playback parity");
    }
    private static void compare(JsonElement actual,JsonElement expected,String path) {
        if(actual.isJsonObject()&&expected.isJsonArray()&&actual.getAsJsonObject().keySet().equals(Set.of("x","y","z"))) {
            var a=actual.getAsJsonObject(); var vector=new JsonArray(); vector.add(a.get("x")); vector.add(a.get("y")); vector.add(a.get("z")); compare(vector,expected,path); return;
        }
        if(actual.isJsonObject()&&expected.isJsonObject()) {
            var a=actual.getAsJsonObject(); var b=expected.getAsJsonObject(); check(a.keySet().equals(b.keySet()),path+" keys");
            for(var key:a.keySet()) compare(a.get(key),b.get(key),path+"."+key); return;
        }
        if(actual.isJsonArray()&&expected.isJsonArray()) {
            var a=actual.getAsJsonArray(); var b=expected.getAsJsonArray(); check(a.size()==b.size(),path+" length");
            for(int i=0;i<a.size();i++) compare(a.get(i),b.get(i),path+"["+i+"]"); return;
        }
        if(actual.isJsonPrimitive()&&expected.isJsonPrimitive()&&actual.getAsJsonPrimitive().isNumber()&&expected.getAsJsonPrimitive().isNumber()) near(actual.getAsDouble(),expected.getAsDouble(),path);
        else check(actual.equals(expected),path+": "+actual+" != "+expected);
    }
}
