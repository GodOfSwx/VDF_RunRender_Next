package dev.vdfrunrender.network;

import dev.archetype.vfx.core.*;
import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class MultiplayerTest{
    private static final ResourceLocation DIM=ResourceLocation.parse("minecraft:overworld"),OTHER=ResourceLocation.parse("minecraft:the_nether"),EFFECT=ResourceLocation.parse("vdfrunrender:audit/orb_energy");
    private static final Vec3 FORWARD=new Vec3(0,0,1);
    private static EffectSpawn fixed(){return EffectSpawn.fixed(new EffectRequest(EFFECT,new Vec3(2,80,3),FORWARD,Map.of("test",.7),499));}
    private static VfxPayloads.Start start(UUID id,long from,long to){return new VfxPayloads.Start(id,DIM,from,to,fixed());}
    private static VfxPayloads.Start start(){return start(UUID.randomUUID(),100,400);}
    private static Model.Definition definition()throws Exception{return FlightDocuments.load(Files.readString(Path.of(System.getProperty("runrender.next.project"),"runtime/src/main/resources/assets/vdfrunrender/vdf/audit/orb_energy.vdf.json")));}
    private static class Fake implements SyncClientScene.Playback{int steps;boolean stopped,visible;int finish=Integer.MAX_VALUE;public void tick(){steps++;}public void stop(){stopped=true;}public boolean finished(){return stopped||steps>=finish;}public void visible(boolean v){visible=v;}}
    private static SyncClientScene scene(SyncClientScene.Factory factory){var s=new SyncClientScene(factory,(id,error)->fail(error));s.reset(DIM);return s;}
    @Test void codecRoundTripsEveryLaunchAndAllSixMotionsWithoutLosingSeedParametersOrAnchor(){
        var spawns=new ArrayList<EffectSpawn>();spawns.add(fixed());
        for(var motion:List.of(FlightMotion.straight(),FlightMotion.arc(3),FlightMotion.helix(.7,-3),FlightMotion.spiral(.5,2),FlightMotion.zigzag(.8,7),FlightMotion.smoothZigzag(.8,7)))spawns.add(EffectSpawn.moving(new MovingEffectRequest(EFFECT,new Vec3(1,80,2),new Vec3(-3,83,10),4,motion,Long.MIN_VALUE)));
        spawns.add(EffectSpawn.attached(new EffectRequest(EFFECT,Vec3.ZERO,FORWARD,Map.of(),1499),new EffectSpawn.Anchor(52,UUID.randomUUID(),AttachmentPoint.RIGHT_HAND,AttachmentOrientation.FOLLOW_LOOK,ParticleAttachmentMode.STAY_IN_WORLD,new VdfAttachmentTransform(.1,.2,-.3),72)));
        for(var spawn:spawns){var p=new VfxPayloads.Start(UUID.randomUUID(),DIM,102,1302,spawn);var b=new FriendlyByteBuf(Unpooled.buffer());try{VfxPayloads.Start.CODEC.encode(b,p);assertTrue(b.readableBytes()<2300);assertEquals(p,VfxPayloads.Start.CODEC.decode(b));assertEquals(0,b.readableBytes());var stop=new VfxPayloads.Stop(p.id(),DIM);VfxPayloads.Stop.CODEC.encode(b,stop);assertEquals(stop,VfxPayloads.Stop.CODEC.decode(b));}finally{b.release();}}
    }
    @Test void malformedCoordinatesParametersLifetimeAndMotionAreRejected(){
        assertThrows(IllegalArgumentException.class,()->EffectSpawn.fixed(new EffectRequest(EFFECT,new Vec3(Double.NaN,0,0),FORWARD)));
        assertThrows(IllegalArgumentException.class,()->EffectSpawn.fixed(new EffectRequest(EFFECT,Vec3.ZERO,Vec3.ZERO)));
        assertThrows(IllegalArgumentException.class,()->EffectSpawn.fixed(new EffectRequest(EFFECT,Vec3.ZERO,FORWARD,Map.of("x",Double.POSITIVE_INFINITY),0)));
        var params=new HashMap<String,Double>();for(int i=0;i<17;i++)params.put("p"+i,1.0);assertThrows(IllegalArgumentException.class,()->EffectSpawn.fixed(new EffectRequest(EFFECT,Vec3.ZERO,FORWARD,params,0)));
        assertThrows(IllegalArgumentException.class,()->start(UUID.randomUUID(),0,1201));assertThrows(IllegalArgumentException.class,()->start(UUID.randomUUID(),100,100));assertThrows(IllegalArgumentException.class,()->start(UUID.randomUUID(),-1,20));
        var p=start();var b=new FriendlyByteBuf(Unpooled.buffer());try{VfxPayloads.Start.CODEC.encode(b,p);b.writerIndex(b.writerIndex()-1);assertThrows(RuntimeException.class,()->VfxPayloads.Start.CODEC.decode(b));}finally{b.release();}
        var malformed=new FriendlyByteBuf(Unpooled.buffer());try{
            malformed.writeUUID(UUID.randomUUID()).writeUtf(DIM.toString()).writeLong(0).writeLong(100).writeEnum(EffectSpawn.Kind.FIXED).writeUtf(EFFECT.toString());for(int i=0;i<6;i++)malformed.writeDouble(1);malformed.writeLong(499).writeVarInt(17);
            assertThrows(IllegalArgumentException.class,()->VfxPayloads.Start.CODEC.decode(malformed));
        }finally{malformed.release();}
    }
    @Test void serverSendsOnceThenReplaysOnlyToLateJoinersAndDimensionReturners(){
        var state=new SyncServerState();var p=start();state.add(p);var a=new SyncServerState.Viewer(UUID.randomUUID(),DIM);var b=new SyncServerState.Viewer(UUID.randomUUID(),DIM);var outsider=new SyncServerState.Viewer(UUID.randomUUID(),OTHER);
        assertEquals(List.of(new SyncServerState.Delivery(a.player(),p)),state.tick(Map.of(DIM,101L),List.of(a,outsider)));
        assertTrue(state.tick(Map.of(DIM,102L),List.of(a,outsider)).isEmpty());
        assertEquals(List.of(new SyncServerState.Delivery(b.player(),p)),state.tick(Map.of(DIM,150L),List.of(a,b,outsider)));
        state.tick(Map.of(DIM,151L),List.of(b,new SyncServerState.Viewer(a.player(),OTHER)));
        assertEquals(List.of(new SyncServerState.Delivery(a.player(),p)),state.tick(Map.of(DIM,152L),List.of(a,b)));
        assertEquals(2,state.stop(p.id()).size());assertEquals(0,state.size());assertTrue(state.stop(p.id()).isEmpty());
    }
    @Test void serverExpiryBudgetAndSameAssetIdsRemainIndependent(){
        var state=new SyncServerState();var first=start();var second=start();state.add(first);state.add(second);var viewer=new SyncServerState.Viewer(UUID.randomUUID(),DIM);state.tick(Map.of(DIM,110L),List.of(viewer));
        assertEquals(1,state.stop(first.id()).size());assertEquals(second.id(),state.active().getFirst().id());assertEquals(1,state.tick(Map.of(DIM,400L),List.of(viewer)).size());assertEquals(0,state.size());
        for(int i=0;i<64;i++)state.add(start());assertThrows(IllegalStateException.class,()->state.add(start()));assertThrows(IllegalArgumentException.class,()->state.add(state.active().getFirst()));assertTrue(state.stopAll().isEmpty());assertEquals(0,state.size());
    }
    @Test void clientSchedulesFutureStartsAndDuplicatesOrLateStopCannotRestartThem(){
        var created=new ArrayList<Fake>();var scene=scene(p->{var f=new Fake();created.add(f);return f;});var p=start();scene.receive(p);scene.tick(99);assertTrue(created.isEmpty());scene.tick(100);assertTrue(created.getFirst().visible);assertEquals(0,created.getFirst().steps);
        scene.tick(105);assertEquals(5,created.getFirst().steps);scene.receive(p);scene.tick(105);assertEquals(1,created.size());assertEquals(5,created.getFirst().steps);
        scene.receive(new VfxPayloads.Stop(p.id(),OTHER));assertFalse(created.getFirst().stopped);scene.receive(new VfxPayloads.Stop(p.id(),DIM));assertTrue(created.getFirst().stopped);scene.receive(p);scene.tick(110);assertEquals(1,created.size());assertEquals(0,scene.size());
    }
    @Test void catchupIsBoundedHiddenUntilReadyAndWorldUnloadStopsEverything(){
        var created=new ArrayList<Fake>();var scene=scene(p->{var f=new Fake();created.add(f);return f;});for(int i=0;i<8;i++)scene.receive(start());
        scene.tick(300);assertEquals(160,created.stream().mapToInt(f->f.steps).sum());assertTrue(created.stream().noneMatch(f->f.visible));
        for(int i=0;i<12;i++)scene.tick(300);assertTrue(created.stream().allMatch(f->f.steps==200&&f.visible));
        scene.tick(290);assertTrue(created.stream().allMatch(f->f.steps==200));scene.reset(OTHER);assertTrue(created.stream().allMatch(f->f.stopped));assertEquals(0,scene.size());scene.receive(start());assertEquals(0,scene.size());
    }
    @Test void missingEntityCanResolveLaterButMissingAssetAndFinishedEffectDoNotRetryForever(){
        var available=new AtomicBoolean();var calls=new AtomicInteger();var created=new Fake();var scene=scene(p->{calls.incrementAndGet();return available.get()?created:null;});var p=start();scene.receive(p);scene.tick(120);scene.tick(121);assertEquals(2,calls.get());available.set(true);scene.tick(125);assertEquals(25,created.steps);created.finish=26;scene.tick(126);scene.tick(150);scene.receive(p);assertEquals(3,calls.get());scene.tick(400);assertEquals(0,scene.size());
        var errors=new AtomicInteger();var fail=new SyncClientScene(s->{throw new IllegalArgumentException("missing");},(id,e)->errors.incrementAndGet());fail.reset(DIM);fail.receive(start());fail.tick(110);fail.tick(111);assertEquals(1,errors.get());fail.tick(400);assertEquals(0,fail.size());
    }
    @Test void twoClientsReceivingAtDifferentTimesReachIdenticalCoreAndParticleState()throws Exception{
        var d=definition();var p=new VfxPayloads.Start(UUID.randomUUID(),DIM,100,500,EffectSpawn.fixed(new EffectRequest(EFFECT,Vec3.ZERO,FORWARD,Map.of(),499)));
        var instances=new ArrayList<VdfInstance>();SyncClientScene.Factory factory=spawn->{var e=new VdfInstance(d,spawn.origin(),spawn.direction(),spawn.parameters(),spawn.seed());instances.add(e);return new SyncClientScene.Playback(){public void tick(){e.tick(.05);}public void stop(){e.stop();}public boolean finished(){return e.isFinished();}public void visible(boolean v){e.setPresentationReady(v);}};};
        var early=scene(factory);early.receive(p);for(int tick=100;tick<=220;tick++)early.tick(tick);var late=scene(factory);late.receive(p);for(int i=0;i<4;i++)late.tick(220);
        var a=instances.get(0);var b=instances.get(1);assertEquals(a.core().exportCheckpointJson(),b.core().exportCheckpointJson());assertEquals(a.currentParticles.count,b.currentParticles.count);for(int i=0;i<a.currentParticles.count;i++){assertEquals(a.currentParticles.spawnIndices[i],b.currentParticles.spawnIndices[i]);assertEquals(a.currentParticles.x[i],b.currentParticles.x[i],0);assertEquals(a.currentParticles.opacity[i],b.currentParticles.opacity[i]);}assertTrue(b.isPresentationReady());
    }
    @Test void managerDoesNotDoubleTickSyncedEffectsOrBreakLocalPlaybackAndBudget()throws Exception{
        var d=definition();var manager=new VdfRuntimeManager(2,128);var local=manager.playDefinition(d,Vec3.ZERO,FORWARD,Map.of(),499);var network=manager.playDefinition(d,Vec3.ZERO,FORWARD,Map.of(),499);manager.useExternalClock(network);network.tick(.05);manager.tick(.05);assertEquals(.05,local.core().effectTimeSeconds(),1e-9);assertEquals(.05,network.core().effectTimeSeconds(),1e-9);
        assertThrows(IllegalStateException.class,()->manager.playDefinition(d,Vec3.ZERO,FORWARD,Map.of(),499));manager.stopAll();assertTrue(network.isFinished());assertEquals(0,manager.activeCount());var again=manager.playDefinition(d,Vec3.ZERO,FORWARD,Map.of(),499);manager.tick(.05);assertEquals(.05,again.core().effectTimeSeconds(),1e-9);
    }
    @Test void untrackedEntityCanBeRecreatedAndReplayedWhenTrackingReturns(){
        var lost=new AtomicBoolean();var created=new ArrayList<Fake>();var scene=scene(p->{if(lost.get())return null;var f=new Fake(){public boolean retryWhenFinished(){return lost.get();}};created.add(f);return f;});
        scene.receive(start());scene.tick(105);lost.set(true);created.getFirst().stopped=true;scene.tick(106);scene.tick(110);assertEquals(1,created.size());lost.set(false);scene.tick(115);assertEquals(2,created.size());assertEquals(15,created.getLast().steps);assertTrue(created.getLast().visible);
    }
    @Test void firstBurstStartsAtCurrentAttachmentRatherThanOldServerOrigin()throws Exception{
        Vec3 origin=new Vec3(2,80,3),target=origin.add(5,1,-2);AttachmentTarget anchor=()->target;
        var e=new VdfInstance(definition(),origin,FORWARD,Map.of(),499,anchor,ParticleAttachmentMode.STAY_IN_WORLD);
        var out=new double[3];for(int i=0;i<e.currentParticles.count;i++){e.sampleParticlePosition(i,1,out);assertEquals(1.25,new Vec3(out[0],out[1],out[2]).distanceTo(target),1e-6);}
        e.tick(.05);e.sampleParticlePosition(0,1,out);assertEquals(1.25-1.1*.05,new Vec3(out[0],out[1],out[2]).distanceTo(target),1e-6);
    }
    @Test void serverCommandsHaveIndependentNamespaceAndUsefulTestInputs(){
        var d=new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();VfxServerCommand.register(d);
        for(String command:List.of("vdfserver play vdfrunrender:audit/orb_energy","vdfserver play vdfrunrender:audit/orb_energy 30","vdfserver hand vdfrunrender:audit/orb_energy 10","vdfserver attach vdfrunrender:audit/aura_flow TestPlayer 5","vdfserver move vdfrunrender:audit/orb_energy 3","vdfserver stop 00000000-0000-0000-0000-000000000001","vdfserver stopall","vdfserver status")){
            // Parsing requirements are exercised with a source-independent copy of the command root.
            var root=d.getRoot().getChild("vdfserver");var wrapper=com.mojang.brigadier.builder.LiteralArgumentBuilder.<net.minecraft.commands.CommandSourceStack>literal("vdfserver");for(var child:root.getChildren())wrapper.then(child);var parser=new com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack>();parser.register(wrapper);
            var parsed=parser.parse(command,null);assertFalse(parsed.getReader().canRead(),command);assertTrue(parsed.getExceptions().isEmpty(),command);assertNotNull(parsed.getContext().getCommand());
        }
    }
}
