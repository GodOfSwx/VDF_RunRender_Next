package dev.vdfrunrender.runtime;

import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.api.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SharedFlightTest {
    private static final Path ROOT=Path.of(System.getProperty("runrender.next.project"));
    private static final List<String> PRESETS=List.of("projectile_sparks","projectile_explosion","projectile_arc_sparks","projectile_arc_explosion","motion_spiral","motion_helix","motion_zigzag","motion_zigzag_smooth");
    private static String text(String name)throws Exception{return Files.readString(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));}
    private static dev.archetype.vfx.core.Model.Definition style(String name)throws Exception{return FlightDocuments.load(text(name));}
    private static MovingEffectRequest request(String style,Vec3 a,Vec3 b,double speed,FlightMotion motion){return new MovingEffectRequest(ResourceLocation.parse("vdfrunrender:audit/"+style),a,b,speed,motion,499);}
    private static VdfInstance moving(MovingEffectRequest request)throws Exception{return new VdfRuntimeManager(4,1024).playMovingDefinition(style(request.effect().getPath().substring(6)),request);}
    private static Vec3 head(VdfInstance e,float f){e.prepareRender(f);for(int i=0;i<e.current.count;i++)if("head".equals(e.current.ids[i])){e.sampleComponent(i,f);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new AssertionError("head");}
    private static double duration(VdfInstance e){return e.core().componentLifetimeSeconds("head");}
    private static List<FlightMotion> motions(){return List.of(FlightMotion.straight(),FlightMotion.arc(3),FlightMotion.helix(.75,3),FlightMotion.spiral(.75,3),FlightMotion.zigzag(.8,7),FlightMotion.smoothZigzag(.8,7));}

    @Test void eightShortReferencesExpandToOrdinaryCoreQuickAndReuseOneTemplate()throws Exception{
        for(String name:PRESETS){String json=text(name);assertTrue(json.lines().count()<=10,name);var resolved=JsonParser.parseString(FlightDocuments.resolve(json)).getAsJsonObject();assertFalse(resolved.has("runrender"));assertTrue(resolved.has("quick"));VdfDefinitionRegistry.validate(VdfLoader.load(resolved.toString()));}
    }
    @Test void sharedQuickTemplatePreservesPreviousVisualsSimulationAndImpacts()throws Exception{
        for(String name:PRESETS){
            String before;try(var in=getClass().getResourceAsStream("/flight-baseline/"+name+".vdf.json")){assertNotNull(in);before=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
            var old=VdfLoader.load(before);var current=style(name);
            assertEquals(old.geometries().keySet(),current.geometries().keySet(),name);assertEquals(old.materials().keySet(),current.materials().keySet(),name);assertEquals(old.components().keySet(),current.components().keySet(),name);
            for(var id:old.geometries().keySet())assertEquals(JsonParser.parseString(old.geometries().get(id).json()),JsonParser.parseString(current.geometries().get(id).json()),name+":"+id);
            for(var id:old.materials().keySet())assertEquals(JsonParser.parseString(old.materials().get(id).json()),JsonParser.parseString(current.materials().get(id).json()),name+":"+id);
            var a=new VdfInstance(old,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);var b=new VdfInstance(current,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
            for(int tick=0;tick<65;tick++){
                a.tick(.05);b.tick(.05);assertEquals(a.current.phaseId,b.current.phaseId,name);assertEquals(a.currentParticles.count,b.currentParticles.count,name);
                for(int row=0;row<a.current.count;row++){assertEquals(a.current.ids[row],b.current.ids[row]);assertEquals(a.current.states[row],b.current.states[row]);assertEquals(a.current.x[row],b.current.x[row],2e-5,name);assertEquals(a.current.y[row],b.current.y[row],2e-5,name);assertEquals(a.current.z[row],b.current.z[row],2e-5,name);assertEquals(a.current.opacity[row],b.current.opacity[row],2e-5,name);}
                for(int i=0;i<a.currentParticles.count;i++){assertEquals(a.currentParticles.componentIds[i],b.currentParticles.componentIds[i]);assertEquals(a.currentParticles.spawnIndices[i],b.currentParticles.spawnIndices[i]);assertEquals(a.currentParticles.x[i],b.currentParticles.x[i],2e-5,name);assertEquals(a.currentParticles.y[i],b.currentParticles.y[i],2e-5,name);assertEquals(a.currentParticles.z[i],b.currentParticles.z[i],2e-5,name);}
            }
            assertTrue(a.isFinished());assertTrue(b.isFinished());
        }
    }
    @Test void everyMotionStartsAtAAndHandsOffExactlyAtBForLargeSlopedAndVerticalCoordinates()throws Exception{
        var a=new Vec3(1e9,80,-1e9);
        for(FlightMotion motion:motions())for(Vec3 delta:List.of(new Vec3(0,0,8),new Vec3(0,8,0),new Vec3(-4,3,8))){
            var request=request("projectile_sparks",a,a.add(delta),8,motion);var e=moving(request);assertEquals(0,head(e,1).distanceTo(a),1e-7);
            double time=duration(e);assertTrue(time>0);e.tick(time+.013);assertEquals("impact",e.current.phaseId);assertEquals(1,e.current.phaseVisit);
            var anchor=e.core().snapshot().phaseAnchor();assertEquals(0,new Vec3(anchor.x(),anchor.y(),anchor.z()).distanceTo(request.target()),3e-7,motion.toString());assertEquals(28,e.currentParticles.count);
            for(int i=0;i<e.currentParticles.count;i++)assertEquals(.013,e.currentParticles.age[i],1e-7);
        }
    }
    @Test void curvesHaveCorrectClockSpeedDirectionAndImmutableSubtickSampling()throws Exception{
        for(FlightMotion motion:motions()){
            var request=request("projectile_sparks",Vec3.ZERO,new Vec3(0,0,8),8,motion);var e=moving(request);double time=duration(e);
            var path=e.core().resolvedPath("flight");assertFalse(path.hasDynamicControlPoints());assertEquals(MotionPaths.between(8,motion).length()/8,time,1e-10);
            e.tick(time*.4);e.tick(time*.2);String checkpoint=e.core().exportCheckpointJson();
            for(float f:new float[]{0,.2F,.5F,.9F,1}){var point=path.evaluate(.4+.2*f);assertEquals(0,head(e,f).distanceTo(new Vec3(point.x(),point.y(),point.z())),1e-7);}
            assertEquals(checkpoint,e.core().exportCheckpointJson());
        }
    }
    @Test void spiralClosesOntoBAndReversedHelixAlsoCloses()throws Exception{
        for(int turns:new int[]{-3,1,3,16}){
            for(var motion:List.of(FlightMotion.spiral(.75,turns),FlightMotion.helix(.75,turns))){var plan=MotionPaths.between(8,motion);var p=MotionPaths.nativePath(plan.path());assertEquals(0,p.evaluate(0).length(),1e-8);assertEquals(0,p.evaluate(1).subtract(new dev.archetype.vfx.core.Model.Vec3(0,0,8)).length(),1e-8);assertTrue(plan.length()>=8);}
        }
    }
    @Test void zeroDistanceSkipsEveryPathAndZeroAmplitudeProducesStraightTravel()throws Exception{
        for(var motion:motions()){var e=moving(request("projectile_sparks",new Vec3(3,70,4),new Vec3(3,70,4),8,motion));assertEquals(0,duration(e),0);e.tick(.001);assertEquals("impact",e.current.phaseId);assertEquals(28,e.currentParticles.count);}
        for(var motion:List.of(FlightMotion.arc(0),FlightMotion.helix(0,3),FlightMotion.spiral(0,3),FlightMotion.zigzag(0,7),FlightMotion.smoothZigzag(0,7))){var e=moving(request("projectile_sparks",Vec3.ZERO,new Vec3(0,0,8),8,motion));assertEquals(1,duration(e),1e-8);e.tick(.5);assertEquals(0,head(e,1).distanceTo(new Vec3(0,0,4)),1e-7);}
    }
    @Test void selectingHardZigzagDoesNotModifyExplosionSparkRibbons()throws Exception{
        var e=moving(request("projectile_explosion",Vec3.ZERO,new Vec3(0,0,8),8,FlightMotion.zigzag(.8,7)));
        var jet=(dev.archetype.vfx.core.Model.RibbonGeometry)e.definition().geometries().get("impact_jet").spec();assertTrue(jet.smooth());assertEquals(.2,jet.lifetime(),0);
        var tail=(dev.archetype.vfx.core.Model.RibbonGeometry)e.definition().geometries().get("tail_glow").spec();assertFalse(tail.smooth());assertEquals(.12,tail.lifetime(),0);
    }
    @Test void budgetsPauseTailStopAllAndNaturalCleanupApplyToWholeMovingChain()throws Exception{
        var request=request("projectile_explosion",Vec3.ZERO,new Vec3(0,0,8),8,FlightMotion.helix(.75,3));var style=style("projectile_explosion");
        assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,239).playMovingDefinition(style,request));assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,240,703).playMovingDefinition(style,request));
        var manager=new VdfRuntimeManager(1,240);var e=manager.playMovingDefinition(style,request);manager.tick(.3);e.setPaused(true);manager.tick(5);assertEquals("flight",e.current.phaseId);assertEquals(.3,e.core().effectTimeSeconds(),1e-9);e.setPaused(false);
        manager.tick(duration(e)-.3+.08);assertEquals("impact",e.current.phaseId);e.setPaused(true);double age=e.currentParticles.age[0];manager.tick(5);assertEquals(age,e.currentParticles.age[0],0);e.setPaused(false);manager.tick(3);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
        e=manager.playMovingDefinition(style,request);manager.tick(.2);manager.stopAll();manager.tick(10);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
    }
    @Test void missingInvalidAndChangedDependenciesAreHandledAtAuthoringTime()throws Exception{
        String json=text("projectile_sparks");var templateId=ResourceLocation.parse("vdfrunrender:vfx_templates/projectile_blue.json");String template=FlightDocuments.bundled(templateId);
        assertThrows(IllegalArgumentException.class,()->FlightDocuments.resolve(json,id->{throw new IllegalArgumentException("missing "+id);}));
        var changed=JsonParser.parseString(template).getAsJsonObject();changed.getAsJsonObject("quick").getAsJsonObject("materials").getAsJsonObject("head").add("color",JsonParser.parseString("[1,0,0,1]"));
        var before=style("projectile_sparks");var after=VdfLoader.load(FlightDocuments.resolve(json,id->changed.toString()));assertNotEquals(before.materials().get("head").json(),after.materials().get("head").json());assertEquals(template,FlightDocuments.bundled(templateId));
        var call=JsonParser.parseString(json).getAsJsonObject();call.getAsJsonObject("runrender").getAsJsonObject("motion").addProperty("typo",1);assertThrows(IllegalArgumentException.class,()->FlightDocuments.resolve(call.toString()));
        assertThrows(IllegalArgumentException.class,()->FlightMotion.helix(1,0));assertThrows(IllegalArgumentException.class,()->FlightMotion.spiral(1,17));assertThrows(IllegalArgumentException.class,()->FlightMotion.zigzag(Double.NaN,7));assertThrows(IllegalArgumentException.class,()->FlightMotion.smoothZigzag(1,33));
    }
    @Test void unifiedCommandSyntaxCoexistsWithAllOldCommands(){
        var dispatcher=new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();dev.vdfrunrender.client.VdfCommand.register(dispatcher);
        for(String command:List.of("vdf move helix","vdf move helix sparks 8 0.75 3","vdf move spiral explosion 12 1 4","vdf move zigzag sparks 8 0.8 7","vdf move smooth sparks 8 0.8 7","vdf move straight sparks 8","vdf move arc explosion 8 3","vdf shoot sparks 4","vdf arc explosion 12 4","vdf beam hand")){
            var parse=dispatcher.parse(command,null);assertFalse(parse.getReader().canRead(),command);assertTrue(parse.getExceptions().isEmpty(),command);assertNotNull(parse.getContext().getCommand(),command);
        }
        for(String command:List.of("vdf move helix sparks 8 .75 0","vdf move spiral sparks 8 1 17","vdf move zigzag sparks 8 1 33","vdf move helix sparks 0"))assertTrue(dispatcher.parse(command,null).getReader().canRead(),command);
    }
}
