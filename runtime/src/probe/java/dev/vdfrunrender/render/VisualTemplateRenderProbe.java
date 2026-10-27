package dev.vdfrunrender.render;

import com.google.gson.*;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import java.nio.file.*;
import java.util.*;

/** Private stock-shader captures of inherited sphere visuals and detached gas. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class VisualTemplateRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/visual-template-probe");
    private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(Boolean.getBoolean("vdfrunrender.visualTemplateProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void frame(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.visualTemplateProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.player==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try{
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            var captures=new ArrayList<Map<String,Object>>();
            for(String name:List.of("orb_core","orb_aura","orb_energy")){
                String json=Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));
                int front=SceneRenderProbe.render(json,name+"-front.png",new Vec3(0,1,3),new Vec3(0,.1,0),1.6,OUTPUT);
                int side=SceneRenderProbe.render(json,name+"-side.png",new Vec3(3,1,0),new Vec3(0,.1,0),1.6,OUTPUT);
                if(front<30||side<30)throw new IllegalStateException("Invisible sphere "+name);
                captures.add(Map.of("name",name,"frontPixels",front,"sidePixels",side));
            }
            var sphereViews=new ArrayList<Map<String,Object>>();
            for(String name:List.of("orb_core","orb_aura","orb_energy")){
                var d=registry.definitions().get(ResourceLocation.parse("vdfrunrender:audit/"+name));
                if(name.equals("orb_core"))for(var component:d.components().values())if(!(d.geometries().get(component.geometry()).spec() instanceof dev.archetype.vfx.core.Model.SphereGeometry))throw new IllegalStateException("Solid orb contains a billboard");
                var fixed=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int tick=0;tick<32;tick++)fixed.tick(.05);fixed.setPaused(true);
                String checkpoint=fixed.core().exportCheckpointJson();int[] front=null;int minChanged=Integer.MAX_VALUE;
                for(int angle=0;angle<10;angle++){
                    Vec3 eye=angle<8?new Vec3(3*Math.sin(angle*Math.PI/4),.35,3*Math.cos(angle*Math.PI/4)):new Vec3(0,angle==8?3:-3,0);
                    String file=name+"-view-"+angle+".png";int visible=SceneRenderProbe.render(fixed,file,eye,Vec3.ZERO,1,OUTPUT);if(visible<30)throw new IllegalStateException("Sphere invisible from view "+angle);
                    int[] pixels;try(var in=Files.newInputStream(OUTPUT.resolve(file));var image=com.mojang.blaze3d.platform.NativeImage.read(in)){pixels=image.getPixelsRGBA();}
                    int changed=0;if(front==null)front=pixels;else{for(int i=0;i<pixels.length;i++)if(pixels[i]!=front[i])changed++;minChanged=Math.min(minChanged,changed);}
                    sphereViews.add(Map.of("name",name,"view",angle,"pixels",visible,"changedFromFront",changed));
                    if(!checkpoint.equals(fixed.core().exportCheckpointJson()))throw new IllegalStateException("Observer changes sphere simulation");
                }
                if((name.equals("orb_core")||name.equals("orb_energy"))&&minChanged<100)throw new IllegalStateException("Orb surface appears locked to camera");
                SceneRenderProbe.render(fixed,name+"-view-0-repeat.png",new Vec3(0,.35,3),Vec3.ZERO,.25F,OUTPUT);
                try(var in=Files.newInputStream(OUTPUT.resolve(name+"-view-0-repeat.png"));var image=com.mojang.blaze3d.platform.NativeImage.read(in)){if(!Arrays.equals(front,image.getPixelsRGBA()))throw new IllegalStateException("Other observers changed the original view");}
            }
            report.put("sphereViews",sphereViews);report.put("sameTimeMultipleObservers",true);
            var quality=new ArrayList<Map<String,Object>>();
            for(String name:List.of("orb_core","orb_aura","orb_energy")){
                var d=registry.definitions().get(ResourceLocation.parse("vdfrunrender:audit/"+name));
                for(double age:new double[]{.1,.55,1.6,2.1}){
                    var sample=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int tick=0;tick<(int)Math.round(age/.05);tick++)sample.tick(.05);
                    String file=name+"-quality-"+age+".png";
                    int pixels=SceneRenderProbe.render(sample,file,new Vec3(0,.6,3),Vec3.ZERO,1,OUTPUT);
                    quality.add(Map.of("name",name,"age",age,"visiblePixels",pixels));
                }
                var sample=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);for(int tick=0;tick<32;tick++)sample.tick(.05);
                int day=SceneRenderProbe.render(sample,name+"-day.png",new Vec3(0,.6,3),Vec3.ZERO,1,OUTPUT,new Vec3(.45,.5,.56));
                int far=SceneRenderProbe.render(sample,name+"-10blocks.png",new Vec3(0,.6,10),Vec3.ZERO,1,OUTPUT);if(day<30||far<15)throw new IllegalStateException("Orb loses visibility in daylight/distance");
            }
            report.put("qualityFrames",quality);
            VdfRuntimeManager.INSTANCE.stopAll();
            var id=ResourceLocation.parse("vdfrunrender:audit/orb_aura");var from=Vec3.ZERO;var to=new Vec3(0,0,8);
            var handle=VfxPlayback.playMoving(new MovingEffectRequest(id,from,to,2,FlightMotion.straight(),499));var e=VdfRuntimeManager.INSTANCE.active().getFirst();
            for(int i=0;i<40;i++)VdfRuntimeManager.INSTANCE.tick(.05);
            int moving=SceneRenderProbe.render(e,"orb-aura-moving.png",new Vec3(5,2,6),new Vec3(0,.2,3),1,OUTPUT);
            int particles=e.currentParticles.count;if(particles==0||moving<30)throw new IllegalStateException("No emitted moving gas");
            double min=Double.POSITIVE_INFINITY,max=Double.NEGATIVE_INFINITY;for(int i=0;i<particles;i++){min=Math.min(min,e.currentParticles.z[i]);max=Math.max(max,e.currentParticles.z[i]);}
            if(min>3)throw new IllegalStateException("Gas follows the head instead of remaining behind");
            String checkpoint=e.core().exportCheckpointJson();SceneRenderProbe.render(e,"orb-aura-moving-partial.png",new Vec3(5,2,6),new Vec3(0,.2,3),.4F,OUTPUT);if(!checkpoint.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Render advances Core");
            handle.pause();String paused=e.core().exportCheckpointJson();VdfRuntimeManager.INSTANCE.tick(1);if(!paused.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Pause advances Core");handle.resume();
            for(int i=0;i<45;i++)VdfRuntimeManager.INSTANCE.tick(.05);
            int tail=SceneRenderProbe.render(e,"orb-aura-tail.png",new Vec3(4,2,10),new Vec3(0,.3,7),1,OUTPUT);if(e.currentParticles.count==0||e.isFinished())throw new IllegalStateException("Gas tail vanished with source");
            VdfRuntimeManager.INSTANCE.tick(3);if(handle.isAlive())throw new IllegalStateException("Gas tail never finishes");
            VdfRuntimeManager.INSTANCE.stopAll();
            var attached=VfxPlayback.playAttached(id,mc.player,VdfAttachmentTransform.IDENTITY,AttachmentPoint.RIGHT_HAND,AttachmentOrientation.KEEP_INITIAL,ParticleAttachmentMode.STAY_IN_WORLD);
            for(int i=0;i<24;i++)VdfRuntimeManager.INSTANCE.tick(.05);var held=VdfRuntimeManager.INSTANCE.active().getFirst();var feet=mc.player.position();
            int hand=HandRenderProbe.capture(mc.player,held,feet.add(3,2,4),feet.add(0,.9,0),"orb-aura-hand.png",OUTPUT,1);if(hand<15)throw new IllegalStateException("Held sphere invisible");
            attached.stop();VdfRuntimeManager.INSTANCE.stopAll();
            var energyId=ResourceLocation.parse("vdfrunrender:audit/orb_energy");
            var energyHandle=VfxPlayback.playMoving(new MovingEffectRequest(energyId,Vec3.ZERO,new Vec3(0,0,8),2,FlightMotion.helix(.5,2),499));
            for(int tick=0;tick<40;tick++)VdfRuntimeManager.INSTANCE.tick(.05);
            var energy=VdfRuntimeManager.INSTANCE.active().getFirst();Vec3 center=Vec3.ZERO;
            for(int row=0;row<energy.current.count;row++)if("head".equals(energy.current.ids[row])){energy.sampleComponent(row,.4F);center=new Vec3(energy.sample.x,energy.sample.y,energy.sample.z);}
            double maxRadius=0;var point=new double[3];for(int row=0;row<energy.currentParticles.count;row++){energy.sampleParticlePosition(row,.4F,point);maxRadius=Math.max(maxRadius,new Vec3(point[0],point[1],point[2]).distanceTo(center));}
            int energyMoving=SceneRenderProbe.render(energy,"orb-energy-moving.png",center.add(3,1,3),center,.4F,OUTPUT);
            if(maxRadius>1.251||energy.currentParticles.count<30||energyMoving<30)throw new IllegalStateException("Energy cloud detached from moving head");
            energyHandle.pause();String energyState=energy.core().exportCheckpointJson();SceneRenderProbe.render(energy,"orb-energy-paused.png",center.add(3,1,3),center,.1F,OUTPUT);VdfRuntimeManager.INSTANCE.tick(1);if(!energyState.equals(energy.core().exportCheckpointJson()))throw new IllegalStateException("Energy pause changed simulation");
            energyHandle.stop();VdfRuntimeManager.INSTANCE.stopAll();
            var energyHeldHandle=VfxPlayback.playAttached(energyId,mc.player,VdfAttachmentTransform.IDENTITY,AttachmentPoint.RIGHT_HAND,AttachmentOrientation.KEEP_INITIAL,ParticleAttachmentMode.STAY_IN_WORLD);
            for(int tick=0;tick<24;tick++)VdfRuntimeManager.INSTANCE.tick(.05);
            var energyHeld=VdfRuntimeManager.INSTANCE.active().getFirst();
            int energyHand=HandRenderProbe.capture(mc.player,energyHeld,feet.add(3,2,4),feet.add(0,.9,0),"orb-energy-hand.png",OUTPUT,1);if(energyHand<15)throw new IllegalStateException("Held energy invisible");
            energyHeldHandle.stop();VdfRuntimeManager.INSTANCE.stopAll();
            report.put("energyMovingPixels",energyMoving);report.put("energyMaxPresentedRadius",maxRadius);report.put("energyHandAddedPixels",energyHand);report.put("energyTextures",1);
            report.put("definitions",registry.definitions().size());report.put("captures",captures);report.put("movingParticles",particles);report.put("movingGasMinZ",min);report.put("movingGasMaxZ",max);report.put("movingHeadZ",4);report.put("movingPixels",moving);report.put("tailPixels",tail);report.put("handAddedPixels",hand);report.put("pauseAndRenderPurity",true);report.put("naturalTailCleanup",true);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Visual template probe failed",failure);}
        finally{VdfRuntimeManager.INSTANCE.stopAll();}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception failure){VdfRunRenderMod.LOGGER.error("Cannot save visual template report",failure);}
        VdfRunRenderMod.LOGGER.info("VISUAL_TEMPLATE_PROBE {}",report);mc.stop();
    }
}
