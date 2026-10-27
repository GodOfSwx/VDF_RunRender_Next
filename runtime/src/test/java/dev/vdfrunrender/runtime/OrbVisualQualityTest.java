package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.api.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OrbVisualQualityTest {
    private static final Path ASSETS=Path.of(System.getProperty("runrender.next.project"),"runtime/src/main/resources/assets/vdfrunrender");
    private static Definition load(String name)throws Exception{return FlightDocuments.load(Files.readString(ASSETS.resolve("vdf/audit/"+name+".vdf.json")));}
    private static Vec3 component(VdfInstance e,String id,float fraction){e.prepareRender(fraction);for(int i=0;i<e.current.count;i++)if(id.equals(e.current.ids[i])){e.sampleComponent(i,fraction);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new AssertionError(id);}
    private static double rotation(VdfInstance e,String id,float fraction){e.prepareRender(fraction);for(int i=0;i<e.current.count;i++)if(id.equals(e.current.ids[i])){e.sampleComponent(i,fraction);return e.sample.rotationY;}throw new AssertionError(id);}

    @Test void sphereLayersRemainCenteredOnTheMovingCoreAtSubtickTimesAndLargeCoordinates()throws Exception{
        Vec3 from=new Vec3(1e9,80,-1e9),to=from.add(3,2,8);
        for(var motion:List.of(FlightMotion.straight(),FlightMotion.arc(2),FlightMotion.helix(.5,2),FlightMotion.spiral(.5,2),FlightMotion.zigzag(.5,4),FlightMotion.smoothZigzag(.5,4))){
            var request=new MovingEffectRequest(ResourceLocation.parse("vdfrunrender:audit/orb_aura"),from,to,2,motion,499);
            var d=MovingEffects.prepare(load("orb_aura"),request);var e=new VdfInstance(d,from,request.direction(),Map.of(),499);
            for(int tick=0;tick<25;tick++){
                e.tick(.05);String checkpoint=e.core().exportCheckpointJson();
                for(float fraction:new float[]{0,.35F,.8F,1}){
                    var head=component(e,"head",fraction);
                    for(String id:List.of("shell","halo"))assertEquals(0,component(e,id,fraction).distanceTo(head),2e-6,id);
                }
                assertEquals(checkpoint,e.core().exportCheckpointJson());
            }
        }
    }
    @Test void surfaceRotationUsesCoreClockAndFreezesWithPause()throws Exception{
        var d=load("orb_core");var e=new VdfInstance(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
        double start=rotation(e,"shell",1);e.tick(.5);assertTrue(Math.abs(start-rotation(e,"shell",1))>.1);
        e.setPaused(true);double held=rotation(e,"shell",1);String checkpoint=e.core().exportCheckpointJson();e.tick(2);
        for(float fraction:new float[]{0,.5F,1})assertEquals(held,rotation(e,"shell",fraction),1e-7);
        assertEquals(checkpoint,e.core().exportCheckpointJson());
    }
    @Test void solidOrbUsesOnlyTexturedSphereMeshesAndKeepsDetachedGasCapacity()throws Exception{
        var base=load("orb_core");var aura=load("orb_aura");int capacity=0;
        assertEquals(3,base.components().size());
        for(var c:base.components().values()){
            assertInstanceOf(SphereGeometry.class,base.geometries().get(c.geometry()).spec());assertNotNull(base.materials().get(c.material()).spec().texture());assertNull(c.emission().particleSimulation());
        }
        for(var c:aura.components().values())if(c.emission().particleSimulation()!=null){var sim=c.emission().particleSimulation();capacity+=sim.capacity();assertEquals(ParticleSimulationSpace.WORLD,sim.simulationSpace());assertFalse(sim.inheritEmitterVelocity());}
        assertEquals(208,capacity);assertEquals(base.components().size()+3,aura.components().size());
    }
    @Test void surfaceTextureIsAFullFrameMapRatherThanAnOrbCutout()throws Exception{
        var image=javax.imageio.ImageIO.read(ASSETS.resolve("textures/vfx/orb_surface.png").toFile());assertNotNull(image);
        int w=image.getWidth(),h=image.getHeight();assertTrue(w>=512&&h>=256);assertTrue(w>h);
        for(int y:new int[]{0,h/2,h-1})for(int x:new int[]{0,w/2,w-1})assertTrue((image.getRGB(x,y)>>>24)>.95*255);
    }
}
