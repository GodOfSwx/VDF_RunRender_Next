package dev.vdfrunrender.runtime;
import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ParticleFeaturesTest {
    static String text(String name)throws Exception{return Files.readString(java.nio.file.Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/test/resources/particle-features/"+name+".json"));}
    static Definition definition(String name)throws Exception{return VdfLoader.load(text(name));}
    static VdfRuntimeManager manager()throws Exception{var m=new VdfRuntimeManager(64,131072);var child=definition("child");m.setSubEmitterResolver(id->id.toString().equals(child.id())?child:null);return m;}
    static ParticleCollisionQuery floor(){return (a,b,r,owner)->{if(a.y>=0&&b.y<0){double t=a.y/(a.y-b.y);return new ParticleCollisionQuery.Hit(t,a.lerp(b,t).add(0,1e-6,0),new Vec3(0,1,0));}return null;};}
    static VdfInstance play(VdfRuntimeManager m,Definition d){return m.playDefinition(d,new Vec3(0,.1,0),new Vec3(0,0,1),Map.of(),499);}
    static Definition patch(String json,String mode,String triggers)throws Exception{var doc=JsonParser.parseString(json).getAsJsonObject();var s=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation");s.getAsJsonObject("collision_response").addProperty("mode",mode);s.add("sub_emitters",JsonParser.parseString(triggers));return VdfLoader.load(doc.toString());}
    @Test void collisionBouncesThroughCoreAndStartsChildAtItsActualAge()throws Exception{
        var m=manager();m.setParticleCollisionQuery(floor());var e=play(m,definition("parent"));m.tick(.05);
        assertEquals(1,e.particleFeatures.collisions());assertTrue(e.currentParticles.velocityY[0]>0);assertTrue(e.currentParticles.y[0]>=0);assertEquals(2,m.activeCount());
        var child=m.active().stream().filter(c->c!=e).findFirst().orElseThrow();assertEquals(.025,child.core().effectTimeSeconds(),1e-6);assertEquals(4,child.core().parameter("event_speed",0),1e-6);
        m.tick(.05);assertEquals(.075,child.core().effectTimeSeconds(),1e-6);assertEquals(0,m.failureCount());
    }
    @Test void slideRemovesNormalVelocityAndKeepsFrictionScaledTangent()throws Exception{
        var doc=JsonParser.parseString(text("parent")).getAsJsonObject();doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("motion").add("velocity",JsonParser.parseString("[2,-4,0]"));
        var d=patch(doc.toString(),"SLIDE","{}");var m=manager();m.setParticleCollisionQuery(floor());var e=play(m,d);m.tick(.05);assertEquals(0,e.currentParticles.velocityY[0],1e-8);assertEquals(1.8,e.currentParticles.velocityX[0],1e-6);
    }
    private static Definition gravitySlide()throws Exception{
        var doc=JsonParser.parseString(text("parent")).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.getAsJsonObject("motion").add("velocity",JsonParser.parseString("[2,-4,0]"));
        emission.getAsJsonObject("motion").add("acceleration",JsonParser.parseString("[0,-9.81,0]"));
        emission.getAsJsonObject("particle_simulation").addProperty("particle_lifetime_seconds",2);
        emission.getAsJsonObject("particle_simulation").getAsJsonObject("collision_response").addProperty("friction",0);
        return patch(doc.toString(),"SLIDE","{}");
    }
    @Test void slideUnderGravityStaysOnAnExistingFloor()throws Exception{
        var m=manager();m.setParticleCollisionQuery(floor());var e=play(m,gravitySlide());
        for(int i=0;i<6;i++){
            m.tick(.05);
            assertTrue(e.currentParticles.y[0]>=-1e-6,"SLIDE sank below its supporting floor");
            assertEquals(0,e.currentParticles.velocityY[0],1e-6);
        }
        assertEquals(0,m.failureCount());assertEquals(.6,e.currentParticles.x[0],1e-6);
    }
    @Test void slideReleasesGravityWhenItLeavesTheFiniteFloor()throws Exception{
        var m=manager();m.setParticleCollisionQuery((a,b,r,owner)->{
            var hit=floor().sweep(a,b,r,owner);
            return hit!=null&&hit.position().x<=.25?hit:null;
        });var e=play(m,gravitySlide());
        m.tick(.05);m.tick(.05);assertTrue(e.currentParticles.y[0]>=-1e-6);
        for(int i=0;i<4;i++)m.tick(.05);
        assertTrue(e.currentParticles.x[0]>.25);
        assertTrue(e.currentParticles.y[0]<-.02,"Particle must fall after leaving its support");
        assertTrue(e.currentParticles.velocityY[0]<-.5);assertEquals(0,m.failureCount());
    }
    @Test void newbornParticleCollidesBeforeItsFirstWholeTick()throws Exception{
        var m=manager();m.setParticleCollisionQuery(floor());var e=play(m,definition("parent"));assertEquals(0,e.currentParticles.age[0],1e-9);m.tick(.05);assertEquals(1,e.particleFeatures.collisions());
    }
    @Test void childTreesPauseHideAndStopWithParent()throws Exception{
        var m=manager();var d=patch(text("parent"),"NONE","{\"on_birth\":\"vdfrunrender:test/child\"}");var e=play(m,d);assertEquals(2,m.activeCount());var child=m.active().get(1);
        e.setPresentationReady(false);assertFalse(child.isPresentationReady());e.setPresentationReady(true);assertTrue(child.isPresentationReady());
        m.tick(.05);e.setPaused(true);String state=child.core().exportCheckpointJson();for(int i=0;i<5;i++)m.tick(.05);assertEquals(state,child.core().exportCheckpointJson());assertTrue(child.isPaused());
        e.setPaused(false);m.tick(.05);assertNotEquals(state,child.core().exportCheckpointJson());e.stop();assertTrue(child.isFinished());m.tick(.05);assertEquals(0,m.activeCount());
    }
    @Test void terminalCoreStatusCleansUpExternallyClockedChildren()throws Exception{
        var d=patch(text("parent"),"NONE","{\"on_birth\":\"vdfrunrender:test/child\"}");
        for(boolean cleanupDuringCreate:new boolean[]{false,true}){
            var m=manager();var parent=play(m,d);var child=m.active().get(1);
            parent.core().cancelInto(parent.current);
            if(cleanupDuringCreate)play(m,definition("child"));else m.tick(.05);
            assertTrue(child.isFinished());m.tick(.05);m.tick(.05);
            assertFalse(m.active().contains(parent));assertFalse(m.active().contains(child));m.stopAll();
        }
    }
    @Test void recursiveSubEmitterCyclesAreBoundedByDepthAndSceneBudget()throws Exception{
        var d=patch(text("parent"),"NONE","{\"on_birth\":\"vdfrunrender:test/parent\"}");var m=manager();m.setSubEmitterResolver(id->d);var e=play(m,d);
        assertEquals(5,m.activeCount());assertTrue(m.subEmitterDrops()>0);assertFalse(e.isFinished());m.stopAll();assertEquals(0,m.activeCount());
        var tiny=new VdfRuntimeManager(2,16);tiny.setSubEmitterResolver(id->d);play(tiny,d);assertEquals(2,tiny.activeCount());assertTrue(tiny.subEmitterDrops()>0);
    }
    @Test void missingChildAndFullBudgetDoNotKillParent()throws Exception{
        var m=manager();m.setSubEmitterResolver(id->null);var d=patch(text("parent"),"NONE","{\"on_birth\":\"missing:child\"}");var e=play(m,d);assertEquals(1,m.activeCount());assertEquals(1,m.subEmitterDrops());assertFalse(e.isFinished());assertEquals(0,m.failureCount());
    }
    @Test void trailsSurviveParticleDeathThenReleaseTheScene()throws Exception{
        var m=manager();var e=play(m,patch(text("parent"),"NONE","{}"));for(int i=0;i<9;i++)m.tick(.05);
        assertEquals(0,e.currentParticles.count);assertTrue(e.trails.pointCount>0);assertFalse(e.isFinished());for(int i=0;i<12;i++)m.tick(.05);assertTrue(e.isFinished());assertEquals(0,m.activeCount());
    }
    @Test void trailSamplingFiltersFuturePointsAndDoesNotMutateCoreOrHistory()throws Exception{
        var m=manager();var e=play(m,patch(text("parent"),"NONE","{}"));m.tick(.05);m.tick(.05);String state=e.core().exportCheckpointJson();int stored=e.trails.pointCount;
        for(float f:new float[]{0,.25F,.5F,.75F,1}){e.prepareRender(f);var trail=e.particleFeatures.trail(0,f);assertTrue(trail.count>=2);for(int i=0;i<trail.count;i++)assertTrue(trail.y[i]>=.1-4*(.05+.05*f)-1e-6);}
        assertEquals(state,e.core().exportCheckpointJson());assertEquals(stored,e.trails.pointCount);
    }
    @Test void detachedTrailKeepsBirthPoseAfterSourceMovesAndParticleDies()throws Exception{
        class Target implements AttachmentTarget{Vec3 p=new Vec3(1e9,80,-1e9);public Vec3 position(){return p;}}
        var target=new Target();var m=manager();var e=m.playDefinition(patch(text("parent"),"NONE","{}"),target.p,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.STAY_IN_WORLD);
        m.tick(.1);target.p=target.p.add(10,0,0);for(int i=0;i<7;i++)m.tick(.05);assertEquals(0,e.currentParticles.count);assertTrue(e.particleFeatures.retainedBirthPoses()>0);
        var frame=e.particleFeatures.trail(0,1);for(int i=0;i<frame.count;i++)assertEquals(1e9,frame.x[i],1e-5);for(int i=0;i<10;i++)m.tick(.05);assertEquals(0,e.particleFeatures.retainedBirthPoses());
    }
    @Test void followingTrailUsesTheSameSourceTranslationAsItsHead()throws Exception{
        class Target implements AttachmentTarget{Vec3 p=new Vec3(0,2,0);public Vec3 position(){return p;}}
        var target=new Target();var m=manager();var e=m.playDefinition(patch(text("parent"),"NONE","{}"),target.p,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);m.tick(.05);target.p=target.p.add(2,0,0);m.tick(.05);e.prepareRender(.5F);var trail=e.particleFeatures.trail(0,.5F);for(int i=0;i<trail.count;i++)assertEquals(1,trail.x[i],1e-6);
    }
    @Test void attachedCollisionFactsAreConvertedBackIntoCoreCoordinates()throws Exception{
        class Target implements AttachmentTarget{Vec3 p=new Vec3(0,1,0);public Vec3 position(){return p;}}
        var target=new Target();var m=manager();m.setParticleCollisionQuery(floor());var e=m.playDefinition(definition("parent"),target.p,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);
        target.p=new Vec3(0,.1,0);m.tick(.05);assertTrue(e.particleFeatures.collisions()>0);assertTrue(e.currentParticles.velocityY[0]>0);
    }
    @Test void externallyClockedReplayProducesEqualChildStatesAndNeverDoubleTicks()throws Exception{
        var d=patch(text("parent"),"NONE","{\"on_death\":\"vdfrunrender:test/child\"}");var a=manager();var b=manager();var rootA=play(a,d);var rootB=play(b,d);a.useExternalClock(rootA);b.useExternalClock(rootB);
        for(int i=0;i<9;i++){rootA.tick(.05);a.tick(.05);}for(int i=0;i<9;i++)rootB.tick(.05);b.tick(.05);
        var childA=a.active().stream().filter(e->e!=rootA).findFirst().orElseThrow();var childB=b.active().stream().filter(e->e!=rootB).findFirst().orElseThrow();assertEquals(childA.core().exportCheckpointJson(),childB.core().exportCheckpointJson());assertEquals(.05,childA.core().effectTimeSeconds(),1e-7);
    }
    @Test void trailCapacityIsIncludedInTheGlobalPreallocationBudget()throws Exception{
        var m=new VdfRuntimeManager(4,100,100);assertThrows(IllegalStateException.class,()->play(m,definition("parent")));assertEquals(0,m.activeCount());
    }
    @Test void syncLateJoinReplaysChildrenAndAuthoritativeStopRemovesWholeTree()throws Exception{
        var d=patch(text("parent"),"NONE","{\"on_death\":\"vdfrunrender:test/child\"}");var dim=net.minecraft.resources.ResourceLocation.parse("minecraft:overworld");
        class Client {
            final VdfRuntimeManager manager;final dev.vdfrunrender.network.SyncClientScene scene;
            Client()throws Exception{manager=manager();scene=new dev.vdfrunrender.network.SyncClientScene(spawn->{var e=manager.playDefinition(d,spawn.origin(),spawn.direction(),spawn.parameters(),spawn.seed());manager.useExternalClock(e);return new dev.vdfrunrender.network.SyncClientScene.Playback(){public void tick(){e.tick(.05);}public void stop(){e.stop();}public boolean finished(){return e.isFinished();}public void visible(boolean v){e.setPresentationReady(v);}public void pause(boolean v){e.setPaused(v);}};},(id,error)->fail(error));scene.reset(dim);}
            void tick(long clock){scene.tick(clock);manager.tick(.05);}
        }
        var a=new Client();var b=new Client();var id=UUID.randomUUID();var spawn=dev.vdfrunrender.network.EffectSpawn.fixed(new dev.vdfrunrender.api.EffectRequest(net.minecraft.resources.ResourceLocation.parse(d.id()),new Vec3(0,.1,0),new Vec3(0,0,1),Map.of(),499));
        var start=new dev.vdfrunrender.network.VfxPayloads.Start(id,dim,100,300,spawn);a.scene.receive(start);for(int t=100;t<=109;t++)a.tick(t);b.scene.receive(start);b.tick(109);
        var childA=a.manager.active().stream().filter(e->e.definition().id().equals("vdfrunrender:test/child")).findFirst().orElseThrow();var childB=b.manager.active().stream().filter(e->e.definition().id().equals("vdfrunrender:test/child")).findFirst().orElseThrow();assertEquals(childA.core().exportCheckpointJson(),childB.core().exportCheckpointJson());assertTrue(childB.isPresentationReady());
        var stop=new dev.vdfrunrender.network.VfxPayloads.Stop(id,dim);a.scene.receive(stop);b.scene.receive(stop);a.manager.tick(.05);b.manager.tick(.05);assertEquals(0,a.manager.activeCount());assertEquals(0,b.manager.activeCount());
    }
    @Test void projectileHitsObstacleMidFlightAndTriggersImpactImmediately()throws Exception{
        var m=manager();
        ParticleCollisionQuery wall=(a,b,r,owner)->{
            if(a.z<3.0&&b.z>=3.0){
                double t=(3.0-a.z)/(b.z-a.z);
                return new ParticleCollisionQuery.Hit(t,a.lerp(b,t),new Vec3(0,0,-1));
            }
            return null;
        };
        m.setParticleCollisionQuery(wall);
        var projectile=FlightDocuments.load("{\"vdf_version\":1,\"id\":\"test:proj_hit\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":10,\"speed\":10}}}");
        var e=m.playDefinition(projectile,new Vec3(0,1,0),new Vec3(0,0,1),Map.of(),499);
        m.tick(0.1);
        assertEquals("flight",e.current.phaseId);
        assertEquals(0,e.particleFeatures.collisions());
        m.tick(0.3);
        assertEquals("impact",e.current.phaseId);
        assertEquals(1,e.particleFeatures.collisions());
        var anchor=e.core().snapshot().phaseAnchor();
        assertEquals(3.0,anchor.z(),1e-5);
    }
    private static Definition collisionProjectile(){return FlightDocuments.load("{\"vdf_version\":1,\"id\":\"test:collision_projectile\",\"runrender\":{\"template\":\"vdfrunrender:projectile_blue\",\"motion\":{\"kind\":\"LINEAR\",\"range\":10,\"speed\":10}}}");}
    private static ParticleCollisionQuery wallAt(double z){return (a,b,r,owner)->{if(a.z<z&&b.z>=z){double t=(z-a.z)/(b.z-a.z);return new ParticleCollisionQuery.Hit(t,a.lerp(b,t),new Vec3(0,0,-1));}return null;};}
    @Test void projectileSweepsItsExactTerminalBoundary()throws Exception{
        var m=manager();m.setParticleCollisionQuery(wallAt(10));var e=play(m,collisionProjectile());m.tick(1);
        assertEquals(1,e.particleFeatures.collisions());assertEquals("impact",e.current.phaseId);assertEquals(10,e.current.anchorZ,1e-8);assertEquals(0,e.current.phaseTime,1e-8);
    }
    @Test void projectileSweepsFinalFlightSegmentAndAdvancesImpactRemainder()throws Exception{
        var m=manager();m.setParticleCollisionQuery(wallAt(9.8));var e=play(m,collisionProjectile());m.tick(.95);m.tick(.1);
        assertEquals(1,e.particleFeatures.collisions());assertEquals(9.8,e.current.anchorZ,1e-8);assertEquals(.07,e.current.phaseTime,1e-8);assertEquals(1.05,e.core().effectTimeSeconds(),1e-8);
    }
    @Test void projectileCollisionStateIsIndependentOfTickPartition()throws Exception{
        var a=manager();var b=manager();a.setParticleCollisionQuery(wallAt(3));b.setParticleCollisionQuery(wallAt(3));var x=play(a,collisionProjectile());var y=play(b,collisionProjectile());
        a.tick(.4);b.tick(.1);b.tick(.3);
        assertEquals(.1,x.current.phaseTime,1e-8);assertEquals(x.core().exportCheckpointJson(),y.core().exportCheckpointJson());
    }
    @Test void attachedProjectileImpactUsesWorldHitExactlyOnce()throws Exception{
        class Target implements AttachmentTarget{Vec3 p=new Vec3(0,1,0);public Vec3 position(){return p;}}
        var target=new Target();var m=manager();m.setParticleCollisionQuery(wallAt(3));var e=m.playDefinition(collisionProjectile(),target.p,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);
        m.tick(.1);target.p=new Vec3(0,1,2);m.tick(.1);assertEquals(1,e.particleFeatures.collisions());
        for(int row=0;row<e.current.count;row++)if("impact_flash".equals(e.current.ids[row]))for(float fraction:new float[]{0,.25F,.5F,.75F,1}){e.sampleComponent(row,fraction);assertEquals(3,e.sample.z,1e-8,"Impact must stay at the contact across render fractions");}
    }
    @Test void attachedProjectileImpactStaysAtWorldContactAfterSourceMovesOrDisappears()throws Exception{
        class Target implements AttachmentTarget{Vec3 p=new Vec3(0,1,0),direction=new Vec3(0,0,1);public Vec3 position(){return p;}public Vec3 direction(){return direction;}}
        var target=new Target();var m=manager();Vec3[] contact={null};m.setParticleCollisionQuery((a,b,r,owner)->{if(a.x<1&&b.x>=1){double t=(1-a.x)/(b.x-a.x);contact[0]=a.lerp(b,t);return new ParticleCollisionQuery.Hit(t,contact[0],new Vec3(-1,0,0));}return null;});
        var e=m.playDefinition(collisionProjectile(),target.p,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);
        m.tick(.1);target.p=new Vec3(0,1,1);target.direction=new Vec3(1,0,0);m.tick(.1);assertEquals(1,e.particleFeatures.collisions());assertNotNull(contact[0]);
        target.p=null;e.updateParameters(Map.of());for(int row=0;row<e.current.count;row++)if("impact_flash".equals(e.current.ids[row])){e.sampleComponent(row,1);assertEquals(contact[0].x,e.sample.x,1e-8);assertEquals(contact[0].z,e.sample.z,1e-8);}e.setPaused(true);e.setPaused(false);m.tick(.02);assertFalse(e.isFinished());
        for(int row=0;row<e.current.count;row++)if("impact_flash".equals(e.current.ids[row])){e.prepareRender(1);e.sampleComponent(row,1);assertEquals(contact[0].x,e.sample.x,1e-8);assertEquals(contact[0].y,e.sample.y,1e-8);assertEquals(contact[0].z,e.sample.z,1e-8);}
        var anchorNormal=e.core().anchorNormal();double[] frame=new double[7];e.attachment().particlePose(-1,1,frame);var q=new org.joml.Quaterniond(frame[3],frame[4],frame[5],frame[6]);var normal=q.transform(new org.joml.Vector3d(anchorNormal.x(),anchorNormal.y(),anchorNormal.z()));assertEquals(-1,normal.x,1e-8);assertEquals(0,normal.z,1e-8);
    }
}


