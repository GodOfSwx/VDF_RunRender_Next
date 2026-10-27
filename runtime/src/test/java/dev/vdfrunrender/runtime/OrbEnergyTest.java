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

class OrbEnergyTest {
    private static final Path ROOT=Path.of(System.getProperty("runrender.next.project"));
    private static final Vec3 FORWARD=new Vec3(0,0,1);
    private static Model.Definition definition(String name)throws Exception{return FlightDocuments.load(Files.readString(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json")));}
    private static VdfInstance make(Model.Definition d,Vec3 origin){return new VdfInstance(d,origin,FORWARD,Map.of(),499);}
    private static Vec3 head(VdfInstance e,float f){e.prepareRender(f);for(int i=0;i<e.current.count;i++)if("head".equals(e.current.ids[i])){e.sampleComponent(i,f);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new AssertionError("head");}
    private static Vec3 point(VdfInstance e,int row,float f){var p=new double[3];e.sampleParticlePosition(row,f,p);return new Vec3(p[0],p[1],p[2]);}
    @Test void onlyNewCoreTextureIsUsedAndEveryRenderedShapeIsThreeDimensional()throws Exception{
        for(String name:List.of("orb_energy","orb_energy_moving")){
            var d=definition(name);VdfDefinitionRegistry.validate(d);assertTrue(OrbEnergy.enabled(d));assertEquals(4,d.components().size());
            int textures=0;for(var c:d.components().values()){
                assertInstanceOf(Model.SphereGeometry.class,d.geometries().get(c.geometry()).spec());
                String texture=d.materials().get(c.material()).spec().texture();if(texture!=null){textures++;assertEquals("head",c.id());assertEquals("vdfrunrender:textures/vfx/orb_energy_core.png",texture);}
            }assertEquals(1,textures);
        }
    }
    @Test void nativeParticlesMoveRadiallyInwardFromRandomDirectionsAndRepeatBySeed()throws Exception{
        var d=definition("orb_energy");var a=make(d,Vec3.ZERO);var b=make(d,Vec3.ZERO);var directions=new HashSet<Integer>();
        for(int tick=0;tick<30;tick++){
            a.tick(.05);b.tick(.05);assertEquals(a.currentParticles.count,b.currentParticles.count);assertTrue(a.currentParticles.count<=64);
            for(int i=0;i<a.currentParticles.count;i++){
                var p=a.currentParticles;assertEquals(1.25-1.1*p.age[i],point(a,i,1).length(),2e-6);
                assertEquals(point(a,i,1),point(b,i,1));directions.add((p.x[i]>0?1:0)|(p.y[i]>0?2:0)|(p.z[i]>0?4:0));
            }
        }assertEquals(8,directions.size());assertTrue(a.currentParticles.count>=35);
    }
    @Test void allSixMotionsKeepInwardCloudAtTheSubtickHeadEvenAtLargeCoordinates()throws Exception{
        var origin=new Vec3(1e9,80,-1e9);var style=definition("orb_energy");
        for(var motion:List.of(FlightMotion.straight(),FlightMotion.arc(3),FlightMotion.helix(.75,3),FlightMotion.spiral(.75,3),FlightMotion.zigzag(.8,7),FlightMotion.smoothZigzag(.8,7))){
            var request=new MovingEffectRequest(ResourceLocation.parse(style.id()),origin,origin.add(-4,3,8),3,motion,499);
            var d=MovingEffects.prepare(style,request);VdfDefinitionRegistry.validate(d);assertTrue(OrbEnergy.enabled(d));
            var e=new VdfInstance(d,origin,request.direction(),Map.of(),499);for(int t=0;t<35;t++)e.tick(.05);
            var fixed=new VdfInstance(d,origin,request.direction(),Map.of(),499);for(int t=0;t<35;t++)fixed.tick(.05);
            String checkpoint=e.core().exportCheckpointJson();
            for(float f:new float[]{0,.25F,.5F,.9F,1}){
                var center=head(e,f);
                for(int i=0;i<e.currentParticles.count;i++){
                    int before=e.previousParticleIndex.find(e.currentParticles.componentIds[i],e.currentParticles.spawnIndices[i],e.currentParticles.phaseVisits[i]);
                    double age=before<0?e.currentParticles.age[i]:e.previousParticles.age[before]+(e.currentParticles.age[i]-e.previousParticles.age[before])*f;
                    assertEquals(1.25-1.1*age,point(e,i,f).distanceTo(center),3e-6,motion.toString());
                }
            }assertEquals(checkpoint,e.core().exportCheckpointJson());assertEquals(fixed.core().exportCheckpointJson(),checkpoint);
        }
    }
    @Test void attachmentKeepsInflowWithCurrentHandEvenWhenOtherParticlesStayInWorld()throws Exception{
        class Target implements AttachmentTarget {Vec3 position=Vec3.ZERO;public Vec3 position(){return position;}}
        var target=new Target();var d=definition("orb_energy");var attached=new VdfInstance(d,Vec3.ZERO,FORWARD,Map.of(),499,target,ParticleAttachmentMode.STAY_IN_WORLD);var fixed=make(d,Vec3.ZERO);
        attached.tick(.2);fixed.tick(.2);target.position=new Vec3(5,2,-1);attached.tick(.05);fixed.tick(.05);
        for(float f:new float[]{0,.25F,.5F,1}){var delta=target.position.scale(f);assertEquals(0,head(attached,f).distanceTo(head(fixed,f).add(delta)),1e-7);for(int i=0;i<attached.currentParticles.count;i++)assertEquals(0,point(attached,i,f).distanceTo(point(fixed,i,f).add(delta)),1e-7);}
        attached.setPaused(true);var p=point(attached,0,1);String checkpoint=attached.core().exportCheckpointJson();target.position=new Vec3(7,3,0);attached.tick(1);assertEquals(p,point(attached,0,0));assertEquals(checkpoint,attached.core().exportCheckpointJson());
    }
    @Test void budgetPauseTailAndStopFollowNormalRuntimeLifecycle()throws Exception{
        var d=definition("orb_energy_moving");assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,63).playDefinition(d,Vec3.ZERO,FORWARD,Map.of(),499));
        var manager=new VdfRuntimeManager(1,64);var e=manager.playDefinition(d,Vec3.ZERO,FORWARD,Map.of(),499);for(int i=0;i<82;i++)manager.tick(.05);
        assertEquals(Model.EffectStatus.COMPLETED,e.core().status());assertFalse(e.isFinished());assertTrue(e.currentParticles.count>0);
        var end=head(e,1);for(int i=0;i<e.currentParticles.count;i++)assertTrue(point(e,i,1).distanceTo(end)<=1.25+1e-6);
        e.setPaused(true);double age=e.currentParticles.age[0];manager.tick(1);assertEquals(age,e.currentParticles.age[0]);e.setPaused(false);manager.tick(1);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
        e=manager.playDefinition(d,Vec3.ZERO,FORWARD,Map.of(),499);manager.tick(.1);manager.stopAll();assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
    }
    @Test void unsafeProfileOverridesAreRejectedBeforeRendering()throws Exception{
        var doc=JsonParser.parseString(definition("orb_energy").toVdfJson()).getAsJsonObject();
        for(String field:List.of("texture","capacity","space","path","facets")){
            var copy=doc.deepCopy();var q=copy.getAsJsonObject("quick");var inflow=q.getAsJsonArray("phases").get(0).getAsJsonObject().getAsJsonArray("layers").get(3).getAsJsonObject();
            switch(field){
                case "texture"->q.getAsJsonObject("materials").getAsJsonObject("halo").addProperty("texture","vdfrunrender:textures/vfx/orb_energy_core.png");
                case "capacity"->inflow.getAsJsonObject("emit").getAsJsonObject("particles").addProperty("capacity",65);
                case "space"->inflow.getAsJsonObject("emit").getAsJsonObject("particles").addProperty("simulation_space","WORLD");
                case "path"->q.getAsJsonObject("paths").getAsJsonObject("energy_origin").add("end",JsonParser.parseString("[0,0,1]"));
                case "facets"->q.getAsJsonObject("geometries").getAsJsonObject("inflow_particle").addProperty("facets",16);
            }assertThrows(IllegalArgumentException.class,()->VdfDefinitionRegistry.validate(VdfLoader.load(copy.toString())),field);
        }
    }
}
