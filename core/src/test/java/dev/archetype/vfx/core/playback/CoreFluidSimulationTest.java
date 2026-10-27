package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.compute.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreFluidSimulationTest {
    @AfterEach void resetBackend(){ComputeRegistry.resetToCpu();}

    private static JsonObject document() {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"core_fluid_clock","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"fluid","role":"CORE","geometry":"g","material":"m","drivers":[],
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[10,0,0],
                       "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0},
                     "particle_simulation":{"capacity":4,"particle_lifetime_seconds":1,
                       "fluid":{"smoothing_radius":0.35,"particle_mass":0.02,"rest_density":1000,
                         "max_step_seconds":0.005,"iterations":2}}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["fluid"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """).getAsJsonObject();
    }
    private static CoreParticlePlayback particles(PlaybackEngine effect)throws Exception {
        return effect.particles;
    }
    private static void assertFramesEqual(PlaybackEngine a,PlaybackEngine b) {
        var x=a.newParticleFrameBuffer();var y=b.newParticleFrameBuffer();a.snapshotParticlesInto(x);b.snapshotParticlesInto(y);
        assertEquals(x.count,y.count);
        for(int i=0;i<x.count;i++) {
            assertEquals(x.spawnIndices[i],y.spawnIndices[i]);assertEquals(x.phaseVisits[i],y.phaseVisits[i]);
            assertEquals(x.x[i],y.x[i],1e-8);assertEquals(x.y[i],y.y[i],1e-8);assertEquals(x.z[i],y.z[i],1e-8);
            assertEquals(x.velocityX[i],y.velocityX[i],1e-8);assertEquals(x.velocityY[i],y.velocityY[i],1e-8);
        }
    }

    @Test void independentFluidComponentsKeepTheirSpecsAndOrdinaryMotion()throws Exception {
        var doc=document();var components=doc.getAsJsonArray("components");
        var second=components.get(0).deepCopy().getAsJsonObject();second.addProperty("id","other_fluid");
        second.getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("fluid").addProperty("smoothing_radius",0.75);
        components.add(second);
        var ordinary=components.get(0).deepCopy().getAsJsonObject();ordinary.addProperty("id","ordinary");
        ordinary.getAsJsonObject("emission").getAsJsonObject("particle_simulation").remove("fluid");components.add(ordinary);
        doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components",JsonParser.parseString("[\"fluid\",\"other_fluid\",\"ordinary\"]"));
        final int[] seen={0};
        ComputeRegistry.register(new ComputeBackend(){
            public BackendType backendType(){return BackendType.CPU;}
            public String name(){return "observed reference";}
            public boolean isAvailable(){return true;}
            public boolean stepCloth(ClothComputeLayout l,float d,int s,float g){return false;}
            public boolean stepParticles(ParticleComputeLayout l,float d){return false;}
            public boolean stepFluid(FluidComputeLayout l,float d,int s,float h,float r,float m,float v){return false;}
            public boolean stepFluid(FluidComputeLayout l,float d,int s,SphFluidSpec spec){
                assertEquals(1,l.particleCount);assertTrue(d/s<=.00500001);
                float h=(float)spec.smoothingRadius();
                if(Math.abs(h-.35f)<1e-6)seen[0]|=1;else if(Math.abs(h-.75f)<1e-6)seen[0]|=2;else fail("Unexpected component radius");
                return CpuFallbackComputeBackend.INSTANCE.stepFluid(l,d,s,spec);
            }
        });
        var effect=PlaybackEngine.start(VdfLoader.load(doc.toString()));effect.advance(.01);
        assertEquals(3,seen[0]);
        var frame=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(frame);
        for(int i=0;i<frame.count;i++) {
            assertEquals(.1,frame.x[i],1e-7);
            if(frame.componentIds[i].equals("ordinary"))assertEquals(0,frame.y[i],1e-12);else assertTrue(frame.y[i]<0);
        }
    }

    @Test void latestHistorySamplesMotionAndInvalidatesAfterStateOrIdentityChanges()throws Exception {
        var effect=PlaybackEngine.start(VdfLoader.load(document().toString()));effect.advance(0);var playback=particles(effect);
        var engine=playback.motion.fluid;engine.advance(0,.005);
        double[] position=new double[3],velocity=new double[3];engine.sample(0,.0025,position,velocity);
        assertEquals(.025,position[0],1e-7);assertEquals(10,velocity[0],1e-7);
        assertTrue(position[1]<0);assertTrue(velocity[1]<0);
        playback.store.particleForceX[0]=99;engine.sample(0,.0025,position,velocity);assertEquals(99,position[0]);
        playback.store.particleForceX[0]=123;playback.store.particleSpawnIndices[0]++;
        engine.sample(0,.0025,position,velocity);assertEquals(123,position[0]);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"WORLD","LOCAL"})
    void fluidContactsPreserveChronologicalHistoryAcrossSpacesAndCheckpoint(String simulationSpace)throws Exception {
        var doc=document();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.getAsJsonObject("motion").add("velocity",JsonParser.parseString("[2,0,0]"));
        var simulation=emission.getAsJsonObject("particle_simulation");
        simulation.addProperty("simulation_space",simulationSpace);
        simulation.add("collision_response",JsonParser.parseString("""
                {"mode":"SLIDE","restitution":0,"friction":0.1}
                """));
        var definition=VdfLoader.load(doc.toString());
        var free=PlaybackEngine.start(definition);
        var collided=PlaybackEngine.start(definition);
        if(simulationSpace.equals("LOCAL")) {
            free.state.phaseState.anchorDirection=new Model.Vec3(.2,.9,.4);
            collided.state.phaseState.anchorDirection=new Model.Vec3(.2,.9,.4);
        }
        var identity=collided.newParticleFrameBuffer();collided.snapshotParticlesInto(identity);
        long spawn=identity.spawnIndices[0],visit=identity.phaseVisits[0];
        double collisionTime=.02,secondCollisionTime=.04,frameEnd=.05,remaining=frameEnd-collisionTime;
        free.advance(frameEnd);collided.advance(frameEnd);

        double[] incoming=fluidState(collided,collisionTime);
        double[] freeEnd=fluidState(free,frameEnd);
        double incomingSpeed=Math.sqrt(incoming[3]*incoming[3]+incoming[4]*incoming[4]+incoming[5]*incoming[5]);
        assertTrue(incomingSpeed>1e-6,"The contact fixture needs an incoming fluid velocity");
        double normalX=-incoming[3]/incomingSpeed,normalY=-incoming[4]/incomingSpeed,normalZ=-incoming[5]/incomingSpeed;
        double deltaX=-incoming[3],deltaY=-incoming[4],deltaZ=-incoming[5];
        collided.reportParticleCollisionAt("fluid",spawn,visit,collisionTime,
                incoming[0],incoming[1],incoming[2],normalX,normalY,normalZ);

        var frame=collided.newParticleFrameBuffer();collided.snapshotParticlesInto(frame);
        assertEquals(freeEnd[0]+deltaX*remaining,frame.x[0],2e-5,
                "The response must update the solved remainder without discarding its motion");
        assertEquals(freeEnd[1]+deltaY*remaining,frame.y[0],2e-5,
                "The response impulse must replace only the post-hit normal motion");
        assertEquals(freeEnd[2]+deltaZ*remaining,frame.z[0],2e-5);
        assertEquals(freeEnd[3]+deltaX,frame.velocityX[0],2e-5);
        assertEquals(freeEnd[4]+deltaY,frame.velocityY[0],2e-5);
        assertEquals(freeEnd[5]+deltaZ,frame.velocityZ[0],2e-5);

        double[] secondIncoming=fluidState(collided,secondCollisionTime);
        double secondSpeed=Math.sqrt(secondIncoming[3]*secondIncoming[3]+secondIncoming[4]*secondIncoming[4]
                +secondIncoming[5]*secondIncoming[5]);
        assertTrue(secondSpeed>1e-6,"The second contact needs a new incoming velocity");
        double secondDeltaX=-secondIncoming[3],secondDeltaY=-secondIncoming[4],secondDeltaZ=-secondIncoming[5];
        collided.reportParticleCollisionAt("fluid",spawn,visit,secondCollisionTime,
                secondIncoming[0],secondIncoming[1],secondIncoming[2],
                -secondIncoming[3]/secondSpeed,-secondIncoming[4]/secondSpeed,-secondIncoming[5]/secondSpeed);
        double afterSecond=frameEnd-secondCollisionTime;
        collided.snapshotParticlesInto(frame);
        assertEquals(freeEnd[0]+deltaX*remaining+secondDeltaX*afterSecond,frame.x[0],3e-5);
        assertEquals(freeEnd[1]+deltaY*remaining+secondDeltaY*afterSecond,frame.y[0],3e-5);
        assertEquals(freeEnd[2]+deltaZ*remaining+secondDeltaZ*afterSecond,frame.z[0],3e-5);
        assertEquals(freeEnd[3]+deltaX+secondDeltaX,frame.velocityX[0],3e-5);
        assertEquals(freeEnd[4]+deltaY+secondDeltaY,frame.velocityY[0],3e-5);
        assertEquals(freeEnd[5]+deltaZ+secondDeltaZ,frame.velocityZ[0],3e-5);

        String checkpoint=collided.exportCheckpointJson();
        var replay=PlaybackEngine.create(definition);replay.restoreCheckpointJson(checkpoint);
        collided.advance(.025);replay.advance(.025);assertFramesEqual(collided,replay);
    }

    @Test void earlyFloorSlideRetainsTangentialFluidMotion()throws Exception {
        var doc=document();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.getAsJsonObject("motion").add("velocity",JsonParser.parseString("[2,0,0]"));
        emission.getAsJsonObject("particle_simulation").add("collision_response",JsonParser.parseString("""
                {"mode":"SLIDE","restitution":0,"friction":0.1}
                """));
        var definition=VdfLoader.load(doc.toString());
        var free=PlaybackEngine.start(definition);var collided=PlaybackEngine.start(definition);
        var identity=collided.newParticleFrameBuffer();collided.snapshotParticlesInto(identity);
        long spawn=identity.spawnIndices[0],visit=identity.phaseVisits[0];
        double collisionTime=.02,frameEnd=.05,remaining=frameEnd-collisionTime;
        free.advance(frameEnd);collided.advance(frameEnd);

        double[] incoming=fluidState(collided,collisionTime),freeEnd=fluidState(free,frameEnd);
        assertTrue(incoming[4]<0,"Gravity must provide an incoming floor-normal velocity");
        double deltaX=-.1*incoming[3],deltaY=-incoming[4];
        collided.reportParticleCollisionAt("fluid",spawn,visit,collisionTime,
                incoming[0],incoming[1],incoming[2],0,1,0);
        var frame=collided.newParticleFrameBuffer();collided.snapshotParticlesInto(frame);
        assertEquals(freeEnd[0]+deltaX*remaining,frame.x[0],2e-5,
                "Tangential motion from the solved remainder must survive an early floor contact");
        assertEquals(freeEnd[1]+deltaY*remaining,frame.y[0],2e-5);
        assertEquals(freeEnd[3]+deltaX,frame.velocityX[0],2e-5);
        assertEquals(freeEnd[4]+deltaY,frame.velocityY[0],2e-5);
        assertTrue(frame.x[0]>incoming[0]+.04,"The particle should continue moving laterally after impact");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"SLIDE","BOUNCE"})
    void fluidCollisionAtSolvedEndpointDoesNotCreateAnEmptyHistoryInterval(String mode)throws Exception {
        var doc=document();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.getAsJsonObject("motion").add("velocity",JsonParser.parseString("[2,0,0]"));
        emission.getAsJsonObject("particle_simulation").add("collision_response",JsonParser.parseString("""
                {"mode":"%s","restitution":0.5,"friction":0.1}
                """.formatted(mode)));
        var effect=PlaybackEngine.start(VdfLoader.load(doc.toString()));
        var identity=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(identity);
        double frameEnd=.05;effect.advance(frameEnd);
        double[] incoming=fluidState(effect,frameEnd);
        double responseX=incoming[3]*.9;
        double responseY=mode.equals("BOUNCE")?-incoming[4]*.5:0;
        effect.reportParticleCollisionAt("fluid",identity.spawnIndices[0],identity.phaseVisits[0],frameEnd,
                incoming[0],incoming[1],incoming[2],0,1,0);
        var frame=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(frame);
        assertEquals(incoming[0],frame.x[0],1e-12);
        assertEquals(incoming[1],frame.y[0],1e-12);
        assertEquals(incoming[2],frame.z[0],1e-12);
        assertEquals(responseX,frame.velocityX[0],2e-5);
        assertEquals(responseY,frame.velocityY[0],2e-5);
        assertTrue(Double.isFinite(frame.x[0])&&Double.isFinite(frame.y[0])
                &&Double.isFinite(frame.velocityX[0])&&Double.isFinite(frame.velocityY[0]));
    }

    private static double[] fluidState(PlaybackEngine effect,double time) {
        double[] position=new double[3],velocity=new double[3];
        var simulation=effect.definition().components().get("fluid").emission().particleSimulation();
        effect.particles.motion.evaluateParticleStateAt(0,time,simulation,position,velocity);
        return new double[]{position[0],position[1],position[2],velocity[0],velocity[1],velocity[2]};
    }

    @Test void checkpointSnapshotAndContinuationDoNotDependOnTransientHistory()throws Exception {
        var definition=VdfLoader.load(document().toString());var original=PlaybackEngine.start(definition);
        original.advance(.05);var restored=PlaybackEngine.create(definition);
        restored.restoreCheckpointJson(original.exportCheckpointJson());assertFramesEqual(original,restored);
        original.advance(.05);restored.advance(.05);assertFramesEqual(original,restored);
    }

    @Test void relativePackingPreservesFarWorldMovement()throws Exception {
        var effect=PlaybackEngine.start(VdfLoader.load(document().toString()),new Model.Vec3(1e9,1e9,1e9));
        effect.advance(.01);var frame=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(frame);
        assertEquals(1e9+.1,frame.x[0],1e-6);assertTrue(frame.y[0]<1e9);
        assertEquals(1e9,frame.z[0],1e-6);
    }

    @Test void tiltedLocalFrameStillReceivesWorldDownGravity()throws Exception {
        var doc=document();var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.getAsJsonObject("motion").add("velocity",JsonParser.parseString("[0,0,0]"));
        emission.getAsJsonObject("particle_simulation").addProperty("simulation_space","LOCAL");
        var effect=PlaybackEngine.start(VdfLoader.load(doc.toString()));
        effect.state.phaseState.anchorDirection=new Model.Vec3(0,1,1);
        effect.advance(.01);var frame=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(frame);
        assertTrue(frame.y[0]<0);assertEquals(0,frame.x[0],1e-9);assertEquals(0,frame.z[0],1e-8);
        assertEquals(-.0981,frame.velocityY[0],1e-6);assertEquals(0,frame.velocityZ[0],1e-7);
    }
}
