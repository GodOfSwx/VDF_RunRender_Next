package dev.vdfrunrender.runtime;
import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RigidAttachmentTest {
    private static final Vec3 ORIGIN=new Vec3(1e9,80,-1e9);
    private static class Target implements AttachmentTarget {
        Vec3 point=ORIGIN,look=new Vec3(0,0,1);
        public Vec3 position(){return point;}public Vec3 direction(){return look;}
    }
    private static Model.Definition load(String name)throws Exception{return VdfLoader.load(dev.vdfrunrender.TestScenes.read(Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json")));}
    private static Vec3 look(double yaw,double pitch){double a=Math.toRadians(yaw),b=Math.toRadians(pitch);return new Vec3(-Math.sin(a)*Math.cos(b),-Math.sin(b),Math.cos(a)*Math.cos(b));}
    private static VdfInstance beam(Target target,Vec3 initial)throws Exception{return new VdfInstance(load("beam_hand"),ORIGIN,initial,Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);}
    @Test void beamAxisAndRootFollowYawAndPitchEvenAtVerticalAndLargeWorldCoordinates()throws Exception {
        var t=new Target();var e=beam(t,t.look);e.tick(.5);
        for(double yaw:new double[]{0,90,179,-179,-90})for(double pitch:new double[]{0,45,-45,89.999,-90,90}) {
            t.look=look(yaw,pitch);t.point=ORIGIN.add(2,1,-3);e.tick(.05);e.sampleComponent(0,1);
            assertEquals(t.point.x,e.sample.x,1e-7);assertEquals(t.point.y,e.sample.y,1e-7);assertEquals(t.point.z,e.sample.z,1e-7);
            double[] basis=new double[9];TransformAssembler.into(e.sample,e.pose.basis,true,basis);e.transformAttachmentBasis(basis,1);
            assertArrayEquals(new double[]{t.look.x,t.look.y,t.look.z},Arrays.copyOfRange(basis,6,9),1e-9);
            assertEquals(8,e.sample.geomParam1*e.sample.scaleZ,1e-8);
        }
    }
    @Test void arbitraryInitialOrientationIsRemovedExactlyOnce()throws Exception {
        var t=new Target();t.look=look(72,-35);var e=beam(t,t.look);e.tick(.5);
        t.look=look(-111,42);e.tick(.05);e.sampleComponent(0,1);
        double[] basis=new double[9];TransformAssembler.into(e.sample,e.pose.basis,true,basis);e.transformAttachmentBasis(basis,1);
        assertArrayEquals(new double[]{t.look.x,t.look.y,t.look.z},Arrays.copyOfRange(basis,6,9),1e-9);
    }
    @Test void interpolationAcrossYawWrapUsesTheShortArc()throws Exception {
        var t=new Target();var e=beam(t,t.look);t.look=look(179,0);e.tick(.1);t.look=look(-179,0);e.tick(.05);
        double[] basis={1,0,0,0,1,0,0,0,1};e.transformAttachmentBasis(basis,.5F);
        assertEquals(0,basis[6],1e-8);assertEquals(-1,basis[8],1e-8);
    }
    @Test void detachedParticlesRetainBirthRotationWhileFollowingParticlesTurnWithSource()throws Exception {
        var doc=JsonParser.parseString(load("endpoint_velocity").toVdfJson()).getAsJsonObject();
        var path=doc.getAsJsonArray("paths").get(0).getAsJsonObject();path.add("start",JsonParser.parseString("[1,0,0]"));path.add("end",JsonParser.parseString("[1,0,0]"));
        var emission=doc.getAsJsonArray("components").get(1).getAsJsonObject().getAsJsonObject("emission");emission.addProperty("rate_per_second",20);
        emission.getAsJsonObject("motion").add("velocity",JsonParser.parseString("[0,0,1]"));emission.getAsJsonObject("particle_simulation").addProperty("inherit_emitter_velocity",false);
        var d=VdfLoader.load(doc.toString());var target=new Target();
        var detached=new VdfInstance(d,ORIGIN,look(0,0),Map.of(),499,target,ParticleAttachmentMode.STAY_IN_WORLD);
        var follow=new VdfInstance(d,ORIGIN,look(0,0),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);
        detached.tick(.1);follow.tick(.1);target.look=look(90,0);detached.tick(.1);follow.tick(.1);
        var actual=new double[3];
        for(int row=0;row<detached.currentParticles.count;row++) {
            double birth=detached.currentParticles.effectTime-detached.currentParticles.age[row],age=detached.currentParticles.age[row];
            double yaw=90*Math.clamp((birth-.1)/.1,0,1);
            var expected=AttachmentMotion.directionRotation(look(yaw,0),new Quaterniond()).transform(new Vector3d(1,0,age));
            detached.sampleParticlePosition(row,1,actual);assertArrayEquals(new double[]{ORIGIN.x+expected.x,80,ORIGIN.z+expected.z},actual,1e-6);
            follow.sampleParticlePosition(row,1,actual);assertArrayEquals(new double[]{ORIGIN.x-age,80,ORIGIN.z+1},actual,1e-6);
        }
    }
    @Test void renderPoseCanFollowSubTickModelMotionWithoutAdvancingCoreAndPauseFreezesIt()throws Exception {
        var target=new Target(){public boolean hasRenderPose(){return true;}public Vec3 position(float fraction){return point.add(fraction*fraction,0,0);}};
        var e=beam(target,target.look);e.tick(.1);String checkpoint=e.core().exportCheckpointJson();
        e.prepareRender(.5F);e.sampleComponent(0,.5F);assertEquals(ORIGIN.x+.25,e.sample.x,1e-7);assertEquals(checkpoint,e.core().exportCheckpointJson());
        e.setPaused(true);target.point=ORIGIN.add(10,0,0);e.prepareRender(.5F);assertEquals(ORIGIN,e.placementPosition(1));
    }
    @Test void handScenesStartAtTheAttachmentAndKeepTheirExistingTextureProfiles()throws Exception {
        var fire=load("fire_hand");var beam=load("beam_hand");assertEquals("runrender:flame_flow",fire.metadata().proceduralProfile());assertEquals("runrender:axial_beam",beam.metadata().proceduralProfile());
        var e=new VdfInstance(fire,ORIGIN,look(0,0),Map.of(),499);e.tick(.5);
        int row=0;while(!e.current.ids[row].equals("flame_body"))row++;
        e.sampleComponent(row,1);assertEquals(80,e.sample.y,1e-10);assertEquals(1.9*.35,e.sample.geomParam1,1e-10);
        assertTrue(beam.components().values().stream().flatMap(c->c.drivers().stream()).noneMatch(d->d.property().equals("transform.rotation")||d.property().equals("transform.position")));
    }
}
