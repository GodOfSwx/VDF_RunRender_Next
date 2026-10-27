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

class ArcProjectileFlightTest {
    private static String text(String name)throws Exception{return FlightDocuments.resolve(Files.readString(Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json")));}
    private static ArcProjectileRequest request(String name,Vec3 from,Vec3 to,double speed,double height){return new ArcProjectileRequest(ResourceLocation.parse("vdfrunrender:audit/"+name),from,to,speed,height,499);}
    private static VdfInstance shot(ArcProjectileRequest r)throws Exception{return new VdfRuntimeManager(4,1024).playArcProjectileDefinition(VdfLoader.load(text(r.effect().getPath().substring(6))),r);}
    private static Vec3 sample(VdfInstance e,String id,float fraction){e.prepareRender(fraction);for(int i=0;i<e.current.count;i++)if(id.equals(e.current.ids[i])){e.sampleComponent(i,fraction);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new AssertionError(id);}
    private static void near(Vec3 a,Vec3 b,double epsilon){assertEquals(a.x,b.x,epsilon);assertEquals(a.y,b.y,epsilon);assertEquals(a.z,b.z,epsilon);}
    // Independent Simpson quadrature in raw Bezier t, rather than the Core arc table or request formula.
    private static double integrate(double range,double height,double t){
        int n=8192;double step=t/n,sum=0;
        for(int i=0;i<=n;i++){double u=i*step,v=Math.hypot(range,4*height*(1-2*u));sum+=v*(i==0||i==n?1:(i%2==0?2:4));}
        return sum*step/3;
    }
    @Test void analyticTravelDistanceMatchesIndependentIntegrationAndHandlesFlatTinyAndTallArcs(){
        for(double[] dims:new double[][]{{8,3},{24,6},{4096,64},{1,.001},{.01,8},{1,0},{0,0},{8,Double.MIN_VALUE}}) {
            var r=request("projectile_arc_sparks",Vec3.ZERO,new Vec3(0,0,dims[0]),8,dims[1]);
            assertEquals(integrate(dims[0],r.effectiveHeight(),1),r.pathLength(),Math.max(1e-8,r.pathLength()*1e-7));
            assertTrue(Double.isFinite(r.travelSeconds()));assertEquals(r.pathLength()/8,r.travelSeconds(),0);
        }
        assertTrue(ArcProjectileRequest.length(8,3)>8);
    }
    @Test void midpointAndTerminalRespectFullPlacementDirectionAtLargeWorldCoordinates()throws Exception {
        var origin=new Vec3(1e9,80,-1e9);
        for(Vec3 delta:List.of(new Vec3(0,0,8),new Vec3(8,0,0),new Vec3(0,8,0),new Vec3(0,-8,0),new Vec3(-3,4,-8))) {
            var r=request("projectile_arc_sparks",origin,origin.add(delta),8,3);var e=shot(r);e.tick(r.travelSeconds()*.5);
            var f=delta.normalize();var up=new Vec3(0,1,0).subtract(f.scale(f.y));up=up.length()<1e-9?new Vec3(1,0,0):up.normalize();
            near(origin.add(delta.scale(.5)).add(up.scale(3)),sample(e,"head",1),3e-7);
            e.tick(r.travelSeconds()*.5+.01);var p=e.core().snapshot().phaseAnchor();near(r.target(),new Vec3(p.x(),p.y(),p.z()),3e-7);assertEquals("impact",e.current.phaseId);
        }
    }
    @Test void arcLengthSamplingTracksRequestedSpeedAndDoesNotAdvanceCore()throws Exception {
        for(double[] dims:new double[][]{{8,3},{24,6},{1,.25},{8,0},{.01,8},{4096,64}}) {
            var r=request("projectile_arc_sparks",Vec3.ZERO,new Vec3(0,0,dims[0]),8,dims[1]);var e=shot(r);e.tick(r.travelSeconds()*.9);
            String state=e.core().exportCheckpointJson();
            for(int i=1;i<20;i++) {
                float fraction=i/20F;var pos=sample(e,"head",fraction);double elapsed=r.travelSeconds()*.9*fraction;
                double rawT=Math.clamp(pos.z/dims[0],0,1);double actual=integrate(dims[0],dims[1],rawT);
                assertEquals(r.speed()*elapsed,actual,Math.max(5e-4,r.pathLength()*.0005),Arrays.toString(dims));
                assertEquals(4*dims[1]*rawT*(1-rawT),pos.y,1e-7);
            }
            assertEquals(state,e.core().exportCheckpointJson());
        }
    }
    @Test void arrivalIsExactlyOnceAndCoarseFineTicksKeepTheSameParticleRemainder()throws Exception {
        var r=request("projectile_arc_sparks",new Vec3(100,70,-200),new Vec3(96,73,-192),8,3);var a=shot(r);var b=shot(r);
        a.tick(r.travelSeconds()-.001);assertEquals("flight",a.current.phaseId);a.tick(.014);
        double total=r.travelSeconds()+.013;while(total>.05){b.tick(.05);total-=.05;}b.tick(total);
        assertEquals("impact",a.current.phaseId);assertEquals(1,a.current.phaseVisit);assertEquals(28,a.currentParticles.count);assertEquals(a.currentParticles.count,b.currentParticles.count);
        for(int i=0;i<a.currentParticles.count;i++){
            assertEquals(.013,a.currentParticles.age[i],1e-7);assertEquals(a.currentParticles.age[i],b.currentParticles.age[i],1e-7);
            near(new Vec3(a.currentParticles.x[i],a.currentParticles.y[i],a.currentParticles.z[i]),new Vec3(b.currentParticles.x[i],b.currentParticles.y[i],b.currentParticles.z[i]),1e-7);
        }
        near(r.target(),sample(a,"impact_flash",1),1e-8);a.tick(.1);assertEquals(1,a.current.phaseVisit);
        for(var channel:a.ribbons.channels())assertEquals(0,channel.storedPoints());
    }
    @Test void ribbonFollowsTheCurveAndEndsAtTheSubtickHeadWithoutMutatingHistory()throws Exception {
        var r=request("projectile_arc_sparks",Vec3.ZERO,new Vec3(0,0,8),8,3);var e=shot(r);for(int i=0;i<10;i++)e.tick(.05);
        var channel=e.ribbons.channels().get(0);int stored=channel.storedPoints();assertTrue(stored>2);String state=e.core().exportCheckpointJson();
        for(float fraction:new float[]{0,.25F,.5F,.75F,1}) {
            Vec3 head=sample(e,"head",fraction);var trail=e.ribbons.frame(channel,e,fraction);assertTrue(trail.count>2);int end=trail.count-1;
            near(head,new Vec3(trail.x[end],trail.y[end],trail.z[end]),1e-7);
            for(int i=0;i<trail.count;i++)assertEquals(12*(trail.z[i]/8)*(1-trail.z[i]/8),trail.y[i],.001);
            assertTrue(head.distanceTo(new Vec3(trail.x[0],trail.y[0],trail.z[0]))<8*.12+.005);
        }
        assertEquals(stored,channel.storedPoints());assertEquals(state,e.core().exportCheckpointJson());
    }
    @Test void pauseAndStopCoverFlightImpactAndParticleTailWithoutPendingSpawns()throws Exception {
        var r=request("projectile_arc_sparks",Vec3.ZERO,new Vec3(0,0,8),8,3);var d=VdfLoader.load(text("projectile_arc_sparks"));var manager=new VdfRuntimeManager(1,32);
        var e=manager.playArcProjectileDefinition(d,r);manager.tick(.4);e.setPaused(true);manager.tick(5);assertEquals(.4,e.core().effectTimeSeconds(),1e-10);assertEquals("flight",e.current.phaseId);near(sample(e,"head",0),sample(e,"head",1),0);
        e.setPaused(false);manager.tick(r.travelSeconds()-.4+.03);assertEquals("impact",e.current.phaseId);e.setPaused(true);double age=e.currentParticles.age[0];manager.tick(3);assertEquals(age,e.currentParticles.age[0],0);
        e.setPaused(false);manager.tick(.22);assertEquals(Model.EffectStatus.COMPLETED,e.core().status());assertTrue(e.currentParticles.count>0);e.setPaused(true);age=e.currentParticles.age[0];manager.tick(3);assertEquals(age,e.currentParticles.age[0],0);
        e.stop();manager.tick(3);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
        e=manager.playArcProjectileDefinition(d,r);manager.tick(.1);manager.stopAll();manager.tick(5);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
    }
    @Test void zeroHeightMatchesStraightFlightAndCoincidentEndpointsSkipTheArc()throws Exception {
        var from=new Vec3(2,70,3);var target=from.add(3,4,8);var r=request("projectile_arc_sparks",from,target,8,0);var curved=shot(r);
        var direct=new VdfRuntimeManager(1,32).playProjectileDefinition(VdfLoader.load(text("projectile_sparks")),new ProjectileRequest(ResourceLocation.parse("vdfrunrender:audit/projectile_sparks"),from,target,8,499));
        curved.tick(.4);direct.tick(.4);for(float f:new float[]{0,.2F,.5F,1})near(sample(direct,"head",f),sample(curved,"head",f),1e-8);
        r=request("projectile_arc_sparks",from,from,8,64);assertEquals(0,r.pathLength(),0);curved=shot(r);curved.tick(.001);assertEquals("impact",curved.current.phaseId);near(from,sample(curved,"impact_flash",1),0);
    }
    @Test void invalidInputsProfilesClampingAndMidflightStructuralChangesAreRejected()throws Exception {
        var id=ResourceLocation.parse("vdfrunrender:audit/projectile_arc_sparks");
        for(double height:new double[]{-1,65,Double.NaN,Double.POSITIVE_INFINITY})assertThrows(IllegalArgumentException.class,()->new ArcProjectileRequest(id,Vec3.ZERO,new Vec3(0,0,8),8,height));
        assertThrows(IllegalArgumentException.class,()->new ArcProjectileRequest(id,Vec3.ZERO,new Vec3(4097,0,0),8,3));assertThrows(IllegalArgumentException.class,()->new ArcProjectileRequest(id,Vec3.ZERO,new Vec3(0,0,8),0,3));
        var r=request("projectile_arc_sparks",Vec3.ZERO,new Vec3(0,0,8),8,3);var manager=new VdfRuntimeManager(1,32);
        assertThrows(IllegalArgumentException.class,()->manager.playArcProjectileDefinition(VdfLoader.load(text("projectile_sparks")),r));
        var doc=JsonParser.parseString(text("projectile_arc_sparks")).getAsJsonObject();doc.getAsJsonObject("parameters").getAsJsonObject("height").addProperty("max",2);
        assertThrows(IllegalArgumentException.class,()->manager.playArcProjectileDefinition(VdfLoader.load(doc.toString()),r));assertEquals(0,manager.activeCount());
        var wrongPath=JsonParser.parseString(text("projectile_arc_sparks")).getAsJsonObject();wrongPath.getAsJsonObject("quick").getAsJsonObject("paths").getAsJsonObject("flight").addProperty("parameterization","PARAMETRIC");
        assertThrows(IllegalArgumentException.class,()->VdfDefinitionRegistry.validate(VdfLoader.load(wrongPath.toString())));
        var e=shot(r);e.tick(.4);for(String name:List.of("range","height","speed","travel_distance"))assertThrows(CoreException.class,()->e.updateParameters(Map.of(name,1D)));
    }
    @Test void impactKeepsWorldUpBudgetIsReservedAndBothVariantsCleanUp()throws Exception {
        var d=VdfLoader.load(text("projectile_arc_sparks"));var r=request("projectile_arc_sparks",Vec3.ZERO,new Vec3(0,0,8),8,3);
        assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,31).playArcProjectileDefinition(d,r));assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,32,255).playArcProjectileDefinition(d,r));
        var a=shot(request("projectile_arc_explosion",Vec3.ZERO,new Vec3(0,0,8),8,3));var b=shot(request("projectile_arc_explosion",Vec3.ZERO,new Vec3(0,8,0),8,3));
        double time=r.travelSeconds()+.35;while(time>.05){a.tick(.05);b.tick(.05);time-=.05;}a.tick(time);b.tick(time);
        assertEquals(a.currentParticles.count,b.currentParticles.count);assertTrue(a.currentParticles.count>20);
        for(int i=0;i<a.currentParticles.count;i++)near(new Vec3(a.currentParticles.x[i],a.currentParticles.y[i],a.currentParticles.z[i]-8),new Vec3(b.currentParticles.x[i],b.currentParticles.y[i]-8,b.currentParticles.z[i]),1e-7);
        for(String name:List.of("projectile_arc_sparks","projectile_arc_explosion")){
            var manager=new VdfRuntimeManager(1,240);var e=manager.playArcProjectileDefinition(VdfLoader.load(text(name)),request(name,Vec3.ZERO,new Vec3(0,0,8),8,3));
            for(int i=0;i<120;i++)manager.tick(.05);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());assertEquals(0,manager.failureCount());
        }
    }
    @Test void commandTreeAcceptsArcSpeedAndHeightAlongsideExistingStraightAndBeamRoutes(){
        var dispatcher=new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();dev.vdfrunrender.client.VdfCommand.register(dispatcher);
        for(String command:List.of("vdf arc","vdf arc sparks","vdf arc sparks 4 6","vdf arc explosion 12 0","vdf shoot","vdf shoot sparks 4","vdf shoot explosion 12","vdf beam hand")) {
            var parsed=dispatcher.parse(command,null);assertFalse(parsed.getReader().canRead(),command);assertTrue(parsed.getExceptions().isEmpty(),command);assertNotNull(parsed.getContext().getCommand(),command);
        }
        for(String command:List.of("vdf arc sparks 0 3","vdf arc explosion 8 65","vdf arc sparks 8 -1"))assertTrue(dispatcher.parse(command,null).getReader().canRead(),command);
    }
}
