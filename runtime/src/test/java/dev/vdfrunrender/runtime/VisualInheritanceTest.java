package dev.vdfrunrender.runtime;

import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.api.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class VisualInheritanceTest {
    private static final Path ASSETS=Path.of(System.getProperty("runrender.next.project"),"runtime/src/main/resources/assets/vdfrunrender");
    private static String scene(String name)throws Exception{return Files.readString(ASSETS.resolve("vdf/audit/"+name+".vdf.json"));}
    private static Definition load(String name)throws Exception{return FlightDocuments.load(scene(name));}
    private static String preset(String template,String fields){return "{\"vdf_version\":1,\"id\":\"vdfrunrender:audit/test\",\"runrender\":{\"template\":\"vdfrunrender:"+template+"\""+fields+"}}";}
    private static JsonObject json(String text){return JsonParser.parseString(text).getAsJsonObject();}
    private static VdfInstance effect(Definition d){return new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);}
    private static Vec3 head(VdfInstance e){e.prepareRender(1);for(int i=0;i<e.current.count;i++)if(e.current.ids[i].equals("head")){e.sampleComponent(i,1);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new AssertionError("head");}
    private static Vec3 particle(VdfInstance e,int row){double[] p=new double[3];e.sampleParticlePosition(row,1,p);return new Vec3(p[0],p[1],p[2]);}
    private static int row(VdfInstance e,String id,long spawn){for(int i=0;i<e.currentParticles.count;i++)if(id.equals(e.currentParticles.componentIds[i])&&spawn==e.currentParticles.spawnIndices[i])return i;throw new AssertionError(id+":"+spawn);}

    @Test void inheritedOrbAddsGasWithoutDuplicatingOrChangingItsCoreAndShell()throws Exception{
        var base=load("orb_core");var aura=load("orb_aura");
        assertEquals(3,base.components().size());assertEquals(base.components().size()+3,aura.components().size());
        assertInstanceOf(SphereGeometry.class,base.geometries().get("core").spec());assertInstanceOf(SphereGeometry.class,base.geometries().get("shell").spec());
        for(String id:List.of("head","shell")){assertEquals(base.components().get(id),aura.components().get(id));assertEquals(base.materials().get(id.equals("head")?"core":"shell").json(),aura.materials().get(id.equals("head")?"core":"shell").json());}
        assertNotEquals(base.materials().get("halo").json(),aura.materials().get("halo_material").json());
        for(String id:List.of("body_gas","flowing_wisps","outward_haze")){
            var sim=aura.components().get(id).emission().particleSimulation();assertEquals(ParticleSimulationSpace.WORLD,sim.simulationSpace());assertFalse(sim.inheritEmitterVelocity());
        }
        for(String name:List.of("orb_core","orb_aura","orb_aura_moving"))VdfDefinitionRegistry.validate(load(name));
    }
    @Test void materialOverridesInheritTextureBlendAndLightingAndRemainIndependent()throws Exception{
        String before=FlightDocuments.bundled(ResourceLocation.parse("vdfrunrender:vfx_templates/projectile_blue.json"));
        var changed=FlightDocuments.load(preset("projectile_blue",",\"overrides\":{\"head_glow\":{\"material\":{\"color\":[1,0.1,0.05,0.5]}}}"));
        var material=json(changed.materials().get("head_glow_material").json());
        assertEquals("vdfrunrender:textures/vfx/smoke_soft.png",material.get("texture").getAsString());assertEquals("ADDITIVE",material.get("blend").getAsString());assertEquals(1,material.getAsJsonArray("color").get(0).getAsDouble());
        assertEquals(before,FlightDocuments.bundled(ResourceLocation.parse("vdfrunrender:vfx_templates/projectile_blue.json")));
        assertEquals(json(before).getAsJsonObject("quick").getAsJsonObject("materials").get("head_glow"),json(FlightDocuments.resolve(preset("projectile_blue",""))).getAsJsonObject("quick").getAsJsonObject("materials").get("head_glow"));
    }
    @Test void grandchildOverridesTakePrecedenceAndCanDisableDecorativeLayers()throws Exception{
        var d=FlightDocuments.load(preset("orb_aura",",\"overrides\":{\"halo\":{\"material\":{\"color\":[1,0,0,0.4]}},\"outward_haze\":{\"enabled\":false},\"head\":{\"scale\":[0.5,0.5,0.5]}}"));
        assertEquals(load("orb_aura").components().size()-1,d.components().size());assertFalse(d.components().containsKey("outward_haze"));assertEquals(1,json(d.materials().get("halo_material").json()).getAsJsonArray("color").get(0).getAsDouble());
        assertEquals(.5,d.components().get("head").staticScale().x());VdfDefinitionRegistry.validate(d);
        assertThrows(RuntimeException.class,()->FlightDocuments.load(preset("orb_core",",\"overrides\":{\"head\":{\"enabled\":false}}")));
    }
    @Test void partialEmissionOverridesRetainPhysicsAndAnimationsMergeByProperty()throws Exception{
        var d=FlightDocuments.load(preset("orb_aura",",\"overrides\":{\"flowing_wisps\":{\"emit\":{\"rate\":12},\"animate\":{\"material.opacity\":{\"keys\":[{\"time\":0,\"value\":0.5},{\"time\":12,\"value\":0}]}}}}"));
        var e=d.components().get("flowing_wisps").emission();assertEquals(12,e.ratePerSecond());assertNotNull(e.particleSimulation());assertEquals(ParticleSimulationSpace.WORLD,e.particleSimulation().simulationSpace());
        var changed=FlightDocuments.load(preset("projectile_blue",",\"overrides\":{\"impact_flash\":{\"animate\":{\"material.opacity\":{\"keys\":[{\"time\":0,\"value\":0.5},{\"time\":0.22,\"value\":0}]}}}}"));
        assertEquals(2,changed.components().get("impact_flash").drivers().size());
    }
    @Test void additionalLayersWorkForSinglePhaseQuickDocumentsAndDuplicateIdsFail(){
        String simple="{\"vdf_version\":1,\"id\":\"vdfrunrender:templates/simple\",\"quick\":{\"layers\":[{\"id\":\"a\",\"shape\":{\"kind\":\"SPHERE\",\"radius\":0.1,\"facets\":8}}]}}";
        String patch=",\"add_layers\":{\"active\":[{\"id\":\"b\",\"shape\":{\"kind\":\"SPHERE\",\"radius\":0.2,\"facets\":8}}]},\"overrides\":{\"b\":{\"scale\":[2,2,2]}}";
        var d=VdfLoader.load(FlightDocuments.resolve(preset("simple",patch),id->simple));assertEquals(2,d.components().size());
        assertThrows(RuntimeException.class,()->FlightDocuments.resolve(preset("simple",patch.replace("\"b\"","\"a\"")),id->simple));
    }
    @Test void materialPatchAlsoInheritsMaterialDeclaredByACoreLayerTemplate()throws Exception{
        var base=json(FlightDocuments.bundled(ResourceLocation.parse("vdfrunrender:vfx_templates/orb_core.json")));
        var quick=base.getAsJsonObject("quick");var head=quick.getAsJsonArray("phases").get(0).getAsJsonObject().getAsJsonArray("layers").get(0).getAsJsonObject();
        quick.getAsJsonObject("templates").getAsJsonObject("orb_layer").add("material",head.remove("material"));
        var d=VdfLoader.load(FlightDocuments.resolve(preset("orb_core",",\"overrides\":{\"head\":{\"material\":{\"color\":[1,0,0,1]}}}"),id->base.toString()));
        var m=json(d.materials().get("head_material").json());assertEquals("OPAQUE",m.get("blend").getAsString());assertEquals("FULLBRIGHT",m.get("lighting").getAsString());
    }
    @Test void invalidReferencesAndOverridesFailBeforePlaying()throws Exception{
        for(String patch:List.of(
            ",\"overrides\":{\"typo\":{\"enabled\":false}}",
            ",\"overrides\":{\"head\":{\"colro\":[1,0,0,1]}}",
            ",\"overrides\":{\"head\":{\"scale\":null}}",
            ",\"add_layers\":{\"missing\":[]}",
            ",\"overrides\":{\"head\":{\"material\":{\"colro\":[1,0,0,1]}}}",
            ",\"tail_seconds\":0.2"))assertThrows(RuntimeException.class,()->FlightDocuments.load(preset("orb_core",patch)),patch);
        assertThrows(RuntimeException.class,()->FlightDocuments.resolve(preset("missing",""),id->{throw new IllegalArgumentException("missing "+id);}));
        assertThrows(RuntimeException.class,()->FlightDocuments.resolve(preset("cycle",""),id->preset("cycle","")));
        assertThrows(RuntimeException.class,()->FlightDocuments.resolve(preset("expanded",""),id->"{\"vdf_version\":1,\"id\":\"test\"}"));
    }
    @Test void inheritanceDepthIsBoundedAndParentChangesAppearOnNextResolution()throws Exception{
        String base=FlightDocuments.bundled(ResourceLocation.parse("vdfrunrender:vfx_templates/orb_core.json"));
        FlightDocuments.Resources chain=id->{int n=Integer.parseInt(id.getPath().replace("vfx_templates/t","").replace(".json",""));return n==15?base:preset("t"+(n+1),"");};
        assertNotNull(VdfLoader.load(FlightDocuments.resolve(preset("t0",""),chain)));
        assertThrows(RuntimeException.class,()->FlightDocuments.resolve(preset("t0",""),id->{int n=Integer.parseInt(id.getPath().replace("vfx_templates/t","").replace(".json",""));return n==16?base:preset("t"+(n+1),"");}));
        var modified=json(base);modified.getAsJsonObject("quick").getAsJsonObject("geometries").getAsJsonObject("core").addProperty("radius",.25);
        var next=VdfLoader.load(FlightDocuments.resolve(preset("orb_core",""),id->modified.toString()));assertEquals(.25,((SphereGeometry)next.geometries().get("core").spec()).radius());assertEquals(.32,((SphereGeometry)load("orb_core").geometries().get("core").spec()).radius());
    }
    private static Definition stillGas()throws Exception{
        var doc=json(FlightDocuments.resolve(scene("orb_aura_moving")));
        for(var value:doc.getAsJsonObject("quick").getAsJsonArray("phases").get(0).getAsJsonObject().getAsJsonArray("layers")){
            var layer=value.getAsJsonObject();if(!layer.has("emit"))continue;
            var emit=layer.getAsJsonObject("emit");var motion=emit.getAsJsonObject("motion");
            for(String key:List.of("dimensions","velocity","velocity_variation","acceleration"))motion.add(key,JsonParser.parseString("[0,0,0]"));motion.addProperty("radial_speed",0);motion.addProperty("drag",0);
            var sim=emit.getAsJsonObject("particles");sim.add("force_fields",new JsonArray());sim.addProperty("particle_lifetime_seconds",3);sim.addProperty("particle_lifetime_variation",0);sim.addProperty("capacity",256);
        }
        return VdfLoader.load(doc.toString());
    }
    @Test void movingEmitterLeavesOldParticlesAtTheirBirthPositionsAndNewBirthsUseNewPositions()throws Exception{
        var e=effect(stillGas());for(int t=0;t<10;t++)e.tick(.05);var old=new LinkedHashMap<String,Vec3>();
        for(int i=0;i<e.currentParticles.count;i++)old.put(e.currentParticles.componentIds[i]+":"+e.currentParticles.spawnIndices[i],particle(e,i));
        for(int t=0;t<10;t++)e.tick(.05);assertEquals(2,head(e).z,1e-7);assertTrue(e.currentParticles.count>old.size());
        for(int i=0;i<e.currentParticles.count;i++){
            String key=e.currentParticles.componentIds[i]+":"+e.currentParticles.spawnIndices[i];double birth=e.currentParticles.effectTime-e.currentParticles.age[i];var p=particle(e,i);
            assertEquals(2*birth,p.z,1e-6,key);if(old.containsKey(key))assertEquals(0,p.distanceTo(old.get(key)),1e-7,key);
        }
        String checkpoint=e.core().exportCheckpointJson();for(float f:new float[]{0,.2F,.8F,1}){e.prepareRender(f);double[] out=new double[3];for(int i=0;i<e.currentParticles.count;i++)e.sampleParticlePosition(i,f,out);}assertEquals(checkpoint,e.core().exportCheckpointJson());
    }
    @Test void attachedOrbMovesItsCoreButLeavesEmittedGasInWorld()throws Exception{
        var d=stillGas();var authored=json(d.toVdfJson());authored.getAsJsonObject("quick").getAsJsonObject("paths").getAsJsonObject("flight").add("end",JsonParser.parseString("[0,0,0]"));
        class Target implements AttachmentTarget {Vec3 p=Vec3.ZERO;public Vec3 position(){return p;}}
        var target=new Target();var e=new VdfInstance(VdfLoader.load(authored.toString()),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.STAY_IN_WORLD);
        e.tick(.1);String id=e.currentParticles.componentIds[0];long spawn=e.currentParticles.spawnIndices[0];var p=particle(e,0);
        target.p=new Vec3(4,0,0);e.tick(.1);assertEquals(4,head(e).x,1e-7);assertEquals(0,p.distanceTo(particle(e,row(e,id,spawn))),1e-7);
        assertTrue(java.util.stream.IntStream.range(0,e.currentParticles.count).anyMatch(i->particle(e,i).x>0));
    }
    @Test void gasTailPausesDrainsNaturallyAndStopAllReleasesTheWholeEffect()throws Exception{
        var d=load("orb_aura_moving");var manager=new VdfRuntimeManager(2,1024);var e=manager.playDefinition(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
        for(int t=0;t<85;t++)manager.tick(.05);assertEquals(EffectStatus.COMPLETED,e.core().status());assertTrue(e.currentParticles.count>0);assertFalse(e.isFinished());
        e.setPaused(true);String checkpoint=e.core().exportCheckpointJson();manager.tick(2);assertEquals(checkpoint,e.core().exportCheckpointJson());e.setPaused(false);manager.tick(3);assertEquals(0,manager.activeCount());
        e=manager.playDefinition(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);manager.tick(.5);manager.stopAll();assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
        assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,100).playDefinition(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499));
    }
    @Test void unifiedApiAcceptsTheInheritedStyleAndCommandsExposeIt()throws Exception{
        for(var motion:List.of(FlightMotion.straight(),FlightMotion.arc(2),FlightMotion.helix(.5,2),FlightMotion.spiral(.5,2),FlightMotion.zigzag(.5,4),FlightMotion.smoothZigzag(.5,4))){
            var request=new MovingEffectRequest(ResourceLocation.parse("vdfrunrender:audit/orb_aura"),Vec3.ZERO,new Vec3(3,2,8),3,motion);
            var prepared=MovingEffects.prepare(load("orb_aura"),request);var e=new VdfInstance(prepared,request.source(),request.direction(),Map.of(),499);assertEquals(load("orb_aura").components().size(),e.definition().components().size());
            double time=e.core().componentLifetimeSeconds("head");assertEquals(time,e.core().componentLifetimeSeconds("flowing_wisps"),1e-9);
            e.tick(time-.001);assertTrue(head(e).distanceTo(request.target())<.004,motion.toString());assertTrue(e.currentParticles.count>0);
        }
        var dispatcher=new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();dev.vdfrunrender.client.VdfCommand.register(dispatcher);
        for(String command:List.of("vdf orb hand","vdf move straight orb_aura 3","vdf move helix orb 4 0.5 2","vdf move spiral orb_aura 3 0.5 2")){
            var result=dispatcher.parse(command,null);assertFalse(result.getReader().canRead(),command);assertTrue(result.getExceptions().isEmpty());assertNotNull(result.getContext().getCommand());
        }
    }
}
