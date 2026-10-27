package dev.vdfrunrender.render;

import com.google.gson.*;
import com.mojang.blaze3d.platform.NativeImage;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.*;
import java.nio.file.*;
import java.util.*;

/** Isolated native path/image checks, excluded from production. */
@EventBusSubscriber(modid="vdfrunrender",value=Dist.CLIENT)
public final class MotionPathRenderProbe {
    private static final Path OUTPUT=Path.of("../runtime/build/reports/motion-path-probe");
    private static final List<String> NAMES=List.of("spiral","helix","zigzag","zigzag_smooth");
    private static final double[][] WAYPOINTS={{0,0},{.8,1},{-.8,2},{.8,3},{-.8,4},{.8,5},{-.8,6},{.8,7},{0,8}};
    private static boolean done;private static int ticks;
    @SubscribeEvent public static void tick(ClientTickEvent.Post e){if(Boolean.getBoolean("vdfrunrender.motionPathProbe")){var mc=Minecraft.getInstance();mc.options.pauseOnLostFocus=false;if(mc.player!=null)ticks++;}}
    @SubscribeEvent public static void render(RenderFrameEvent.Post event){
        if(!Boolean.getBoolean("vdfrunrender.motionPathProbe")||done||ticks<20)return;
        var mc=Minecraft.getInstance();var registry=VdfDefinitionRegistry.INSTANCE.snapshot();if(mc.level==null||mc.getOverlay()!=null||registry.revision()==0)return;
        done=true;var report=new LinkedHashMap<String,Object>();
        try {
            Files.createDirectories(OUTPUT);if(!registry.errors().isEmpty())throw new IllegalStateException(registry.errors().toString());
            var captures=new ArrayList<Map<String,Object>>();var paths=new ArrayList<Map<String,Object>>();
            for(String name:NAMES){
                String json=text(name);var definition=FlightDocuments.load(json);var path=definition.paths().get("flight");
                double length=definition.defaultParameters().get("travel_distance"),duration=length/8;
                var initial=instance(json);if(head(initial,1).length()>1e-8)throw new IllegalStateException("Does not start at placement: "+name);
                if(path.hasDynamicControlPoints())throw new IllegalStateException("Path must allow immutable Core refinement: "+name);
                for(double time:new double[]{duration*.15,duration*.35,duration*.5,duration*.7,duration*.9,duration+.08,duration+.35,duration+.9}){
                    String file=name+"-"+String.format(Locale.ROOT,"%.4f",time)+".png";
                    int pixels=SceneRenderProbe.render(json,file,new Vec3(5,3,10),new Vec3(-.3,0,4),time,OUTPUT);
                    if(time<duration+.1&&pixels<15)throw new IllegalStateException("Missing path/impact: "+file);
                    if(time==duration+.9&&pixels!=0)throw new IllegalStateException("Leaked visual: "+file);
                    captures.add(Map.of("name",name,"time",time,"pixels",pixels));
                }
                var e=instance(json);e.tick(duration*.6);String state=e.core().exportCheckpointJson();var seen=new HashSet<Integer>();
                for(int i=0;i<4;i++){
                    float f=i/3F;var p=head(e,f);shape(name,p);String file=name+"-partial-"+i+".png";
                    SceneRenderProbe.render(e,file,new Vec3(5,3,10),new Vec3(-.3,0,4),f,OUTPUT);seen.add(Arrays.hashCode(pixels(file)));
                }
                if(seen.size()!=4||!state.equals(e.core().exportCheckpointJson()))throw new IllegalStateException("Subtick frozen or advances state: "+name);
                // Independently integrate the Core-evaluated immutable curve to check the authored distance/time.
                var a=path.evaluate(0);double measured=0;
                for(int i=1;i<=16384;i++){var b=path.evaluate(i/16384.0);measured+=b.subtract(a).length();a=b;}
                if(Math.abs(measured-length)>Math.max(.001,length*.0005))throw new IllegalStateException("Wrong travel distance: "+name+" "+measured+" / "+length);
                int index=0;for(var eye:List.of(new Vec3(-4,2,4),new Vec3(3,7,4),new Vec3(0,0,12))){if(SceneRenderProbe.render(e,name+"-view-"+index+++".png",eye,new Vec3(-.3,0,4),.9F,OUTPUT)<15)throw new IllegalStateException("Missing side view");}
                // Default tick-sized ribbon histories must remain read-only while changing camera/partial.
                var ribbon=instance(json);for(int i=0;i<8;i++)ribbon.tick(.05);var channel=ribbon.ribbons.channels().get(0);int count=channel.storedPoints();String before=ribbon.core().exportCheckpointJson();
                for(float f:new float[]{.1F,.4F,.9F}){var p=head(ribbon,f);var trail=ribbon.ribbons.frame(channel,ribbon,f);if(trail.count<2)throw new IllegalStateException("No tail");int last=trail.count-1;if(p.distanceTo(new Vec3(trail.x[last],trail.y[last],trail.z[last]))>1e-6)throw new IllegalStateException("Tail detached");}
                if(count!=channel.storedPoints()||!before.equals(ribbon.core().exportCheckpointJson()))throw new IllegalStateException("Render changes ribbon/Core");
                e.setPaused(true);SceneRenderProbe.render(e,name+"-paused-a.png",new Vec3(5,3,10),new Vec3(-.3,0,4),.1F,OUTPUT);SceneRenderProbe.render(e,name+"-paused-b.png",new Vec3(5,3,10),new Vec3(-.3,0,4),.9F,OUTPUT);
                if(!Arrays.equals(pixels(name+"-paused-a.png"),pixels(name+"-paused-b.png")))throw new IllegalStateException("Paused image changes");e.setPaused(false);
                var arrival=instance(json);arrival.tick(duration+.013);if(!"impact".equals(arrival.current.phaseId)||arrival.current.phaseVisit!=1||arrival.currentParticles.count!=28)throw new IllegalStateException("Missing single impact");
                var end=path.evaluate(1);var actual=arrival.core().snapshot().phaseAnchor();if(end.subtract(actual).length()>1e-7)throw new IllegalStateException("Impact misses native terminal");
                for(int i=0;i<arrival.currentParticles.count;i++)if(Math.abs(arrival.currentParticles.age[i]-.013)>1e-7)throw new IllegalStateException("Wrong partial-tick impact age");
                arrival.tick(2);if(!arrival.isFinished())throw new IllegalStateException("Lifecycle leaked");
                var at=new Vec3(1e9,80,-1e9);var rotated=new VdfInstance(definition,at,new Vec3(1,0,0),Map.of(),499);rotated.tick(duration+.013);var anchor=rotated.core().snapshot().phaseAnchor();
                if(new Vec3(anchor.x(),anchor.y(),anchor.z()).distanceTo(at.add(end.z(),end.y(),-end.x()))>3e-7)throw new IllegalStateException("Wrong placement orientation");
                paths.add(Map.of("name",name,"corePathKind",path.kind(),"length",length,"sampledCoreLength",measured,"flightSeconds",duration,"start",List.of(0,0,0),"end",List.of(end.x(),end.y(),end.z()),"distinctSubtickImages",seen.size(),"storedRibbonPoints",count));
            }
            var manager=new VdfRuntimeManager(1,32);var stopped=manager.playDefinition(FlightDocuments.load(text("helix")),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);manager.tick(.3);manager.stopAll();manager.tick(5);if(!stopped.isFinished()||manager.activeCount()!=0)throw new IllegalStateException("StopAll left pending impact");
            report.put("definitions",registry.definitions().size());report.put("paths",paths);report.put("captures",captures);report.put("renderDoesNotAdvanceCoreOrRibbon",true);report.put("pauseFreezesImages",true);report.put("exactTerminalHandoffOnce",true);report.put("largeCoordinatePlacement",true);report.put("stopAllAndLifecycleComplete",true);report.put("success",true);
        }catch(Throwable failure){report.put("success",false);report.put("failure",failure.toString());VdfRunRenderMod.LOGGER.error("Motion path probe failed",failure);}
        try{Files.writeString(OUTPUT.resolve("result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));}catch(Exception error){VdfRunRenderMod.LOGGER.error("Cannot save motion report",error);}
        VdfRunRenderMod.LOGGER.info("MOTION_PATH_PROBE {}",report);mc.stop();
    }
    private static void shape(String name,Vec3 p){
        if(name.equals("helix")&&Math.abs(Math.hypot(p.x+.75,p.y)-.75)>1e-7)throw new IllegalStateException("Wrong helix radius");
        if(name.equals("spiral")&&Math.abs(Math.hypot(p.x+.75,p.y)-.75*(1-p.z/8))>1e-7)throw new IllegalStateException("Wrong spiral taper");
        if(name.equals("zigzag")){
            int i=Math.min(7,Math.max(0,(int)Math.floor(p.z)));double t=p.z-i;double expected=WAYPOINTS[i][0]*(1-t)+WAYPOINTS[i+1][0]*t;
            if(Math.abs(p.x-expected)>1e-7||Math.abs(p.y)>1e-7)throw new IllegalStateException("Zigzag is being rounded");
        }
    }
    private static VdfInstance instance(String json){return new VdfInstance(FlightDocuments.load(json),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);}
    private static Vec3 head(VdfInstance e,float f){e.prepareRender(f);for(int row=0;row<e.current.count;row++)if("head".equals(e.current.ids[row])){e.sampleComponent(row,f);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new IllegalStateException("No head");}
    private static String text(String name)throws Exception{return Files.readString(Path.of("../runtime/build/resources/main/assets/vdfrunrender/vdf/audit/motion_"+name+".vdf.json"));}
    private static int[] pixels(String name)throws Exception{try(var input=Files.newInputStream(OUTPUT.resolve(name));var image=NativeImage.read(input)){return image.getPixelsRGBA();}}
}
