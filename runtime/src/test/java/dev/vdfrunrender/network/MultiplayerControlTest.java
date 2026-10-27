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
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class MultiplayerControlTest{
    private static final ResourceLocation DIM=ResourceLocation.parse("minecraft:overworld"),OTHER=ResourceLocation.parse("minecraft:the_nether"),ORB=ResourceLocation.parse("vdfrunrender:audit/orb_energy");
    private static EffectSpawn spawn(){return EffectSpawn.fixed(new EffectRequest(ORB,Vec3.ZERO,new Vec3(0,0,1),Map.of(),499));}
    private static VfxPayloads.Start start(){return new VfxPayloads.Start(UUID.randomUUID(),DIM,100,400,spawn());}
    private static Model.Definition definition()throws Exception{return FlightDocuments.load(Files.readString(Path.of(System.getProperty("runrender.next.project"),"runtime/src/main/resources/assets/vdfrunrender/vdf/audit/orb_energy.vdf.json")));}
    private static class Fake implements SyncClientScene.Playback{
        int steps;boolean paused,stopped,visible;final List<String> changes=new ArrayList<>();
        public void tick(){assertFalse(paused);steps++;}public void stop(){stopped=true;}public boolean finished(){return stopped;}public void visible(boolean v){visible=v;}public void pause(boolean v){paused=v;}
        public void updateParameters(Map<String,Double> p){changes.add(steps+":"+new TreeMap<>(p));}
    }
    private static SyncClientScene scene(SyncClientScene.Factory f){var scene=new SyncClientScene(f,(id,e)->fail(e));scene.reset(DIM);return scene;}
    private static VfxPayloads.Start snapshot(SyncServerState server,UUID id){return server.get(id);}
    private static void control(SyncClientScene client,SyncServerState server,UUID id){var p=server.get(id);client.receive(new VfxPayloads.Control(id,DIM,p.timeline()));}
    @Test void timelineAndBothFullSnapshotCodecsRoundTripPausedHistory(){
        var timeline=new VfxTimeline(4,500,40,true,List.of(new VfxTimeline.Change(10,Map.of("core_red",.8)),new VfxTimeline.Change(40,Map.of("surface_scale",1.3))));
        var p=start();var snapshot=new VfxPayloads.Start(p.id(),DIM,100,400,p.spawn(),timeline);var control=new VfxPayloads.Control(p.id(),DIM,timeline);var b=new FriendlyByteBuf(Unpooled.buffer());
        try{VfxPayloads.Start.CODEC.encode(b,snapshot);assertEquals(snapshot,VfxPayloads.Start.CODEC.decode(b));VfxPayloads.Control.CODEC.encode(b,control);assertEquals(control,VfxPayloads.Control.CODEC.decode(b));assertEquals(0,b.readableBytes());}finally{b.release();}
    }
    @Test void malformedOrUnboundedTimelinesAndParameterHistoryFailBeforeReplay(){
        assertThrows(IllegalArgumentException.class,()->new VfxTimeline(-1,100,0,false,List.of()));
        assertThrows(IllegalArgumentException.class,()->new VfxTimeline(2,100,10,false,List.of(new VfxTimeline.Change(11,Map.of("x",1.)))));
        assertThrows(IllegalArgumentException.class,()->new VfxTimeline(2,100,10,false,List.of(new VfxTimeline.Change(5,Map.of("x",1.)),new VfxTimeline.Change(4,Map.of("x",2.)))));
        assertThrows(IllegalArgumentException.class,()->new VfxTimeline.Change(0,Map.of("x",Double.NaN)));
        var b=new FriendlyByteBuf(Unpooled.buffer());try{b.writeLong(33).writeLong(100).writeVarInt(10).writeBoolean(true).writeVarInt(33);assertThrows(IllegalArgumentException.class,()->VfxTimeline.read(b));}finally{b.release();}
    }
    @Test void pauseFreezesAgeAndTtlResumeKeepsRemainingTimeAndRepeatedPauseIsIdempotent(){
        var state=new SyncServerState();var p=start();state.add(p);state.pause(p.id(),130,true);long revision=state.get(p.id()).timeline().revision();
        assertEquals(30,state.info(p.id(),5000).ageTicks());assertEquals(270,state.info(p.id(),5000).remainingTicks());state.pause(p.id(),5000,true);assertEquals(revision,state.get(p.id()).timeline().revision());
        state.tick(Map.of(DIM,5000L),List.of());assertEquals(1,state.size());state.pause(p.id(),5000,false);assertEquals(31,state.info(p.id(),5001).ageTicks());assertEquals(1,state.size());state.tick(Map.of(DIM,5270L),List.of());assertEquals(0,state.size());
    }
    @Test void pausedUpdatesAreLoggedAtSameSimulationAgeAndLateViewerGetsAllOfThem(){
        var server=new SyncServerState();var p=start();server.add(p);server.pause(p.id(),120,true);server.update(p.id(),125,Map.of("core_red",.8));server.update(p.id(),500,Map.of("surface_scale",1.2));
        var late=UUID.randomUUID();var deliveries=server.tick(Map.of(DIM,600L),List.of(new SyncServerState.Viewer(late,DIM)));assertEquals(1,deliveries.size());var snapshot=(VfxPayloads.Start)deliveries.getFirst().payload();assertTrue(snapshot.timeline().paused());assertEquals(20,snapshot.timeline().age());assertEquals(List.of(20,20),snapshot.timeline().changes().stream().map(VfxTimeline.Change::age).toList());
        var f=new Fake();var client=scene(s->f);client.receive(snapshot);client.tick(600);assertEquals(20,f.steps);assertTrue(f.paused&&f.visible);assertEquals(2,f.changes.size());client.tick(900);assertEquals(20,f.steps);
    }
    @Test void pauseBeforeScheduledStartAndResumeBeforeStartDoNotStartEarly(){
        var server=new SyncServerState();var p=start();server.add(p);server.pause(p.id(),90,true);server.pause(p.id(),95,false);var f=new Fake();var client=scene(s->f);client.receive(server.get(p.id()));client.tick(99);assertFalse(f.visible);client.tick(100);assertTrue(f.visible);assertEquals(0,f.steps);client.tick(101);assertEquals(1,f.steps);
    }
    @Test void latePauseRewindsOversimulatedClientAndFreezesExactlyAtAuthoritativeAge(){
        var server=new SyncServerState();var p=start();server.add(p);var created=new ArrayList<Fake>();var client=scene(s->{var f=new Fake();created.add(f);return f;});client.receive(p);client.tick(140);assertEquals(40,created.getFirst().steps);
        server.pause(p.id(),130,true);control(client,server,p.id());client.tick(200);assertEquals(2,created.size());assertTrue(created.getFirst().stopped);assertEquals(30,created.getLast().steps);assertTrue(created.getLast().paused);client.tick(1000);assertEquals(30,created.getLast().steps);
        server.pause(p.id(),1000,false);control(client,server,p.id());client.tick(1005);assertEquals(35,created.getLast().steps);assertFalse(created.getLast().paused);
    }
    @Test void staleWrongDimensionDuplicateControlsAndStopCannotResurrectAnEffect(){
        var server=new SyncServerState();var p=start();server.add(p);var f=new Fake();var client=scene(s->f);client.receive(p);client.tick(110);server.pause(p.id(),110,true);var pause=new VfxPayloads.Control(p.id(),DIM,server.get(p.id()).timeline());client.receive(pause);client.tick(111);assertTrue(f.paused);
        client.receive(new VfxPayloads.Control(p.id(),DIM,VfxTimeline.initial(100)));client.receive(new VfxPayloads.Control(p.id(),OTHER,new VfxTimeline(2,120,10,false,List.of())));client.receive(pause);client.tick(200);assertTrue(f.paused);assertEquals(10,f.steps);
        client.receive(new VfxPayloads.Stop(p.id(),DIM));client.receive(pause);client.receive(server.get(p.id()));client.tick(201);assertTrue(f.stopped);assertEquals(0,client.size());
    }
    @Test void historyBudgetRejectsTransactionWithoutChangingServerState(){
        var server=new SyncServerState();var p=start();server.add(p);for(int i=0;i<32;i++)server.update(p.id(),110+i,Map.of("core_red",i/32.));var before=server.get(p.id());assertThrows(IllegalStateException.class,()->server.update(p.id(),150,Map.of("core_red",.2)));assertEquals(before,server.get(p.id()));
    }
    @Test void onlyDeclaredScalarRuntimeParametersAreAcceptedAndMovingRetainsThem()throws Exception{
        var d=definition();assertEquals(Map.of("core_red",.8,"surface_scale",1.2),NetworkParameters.validate(d,Map.of("core_red",.8,"surface_scale",1.2)));
        assertThrows(IllegalArgumentException.class,()->NetworkParameters.validate(d,Map.of("rr_orb_energy",1.)));
        assertThrows(IllegalArgumentException.class,()->NetworkParameters.validate(d,Map.of("surface_scale",99.)));
        assertThrows(IllegalArgumentException.class,()->NetworkParameters.validate(d,Map.of("unknown",.5)));
        var request=new MovingEffectRequest(ORB,Vec3.ZERO,new Vec3(0,0,8),2,FlightMotion.helix(.5,2),499);var moved=MovingEffects.prepare(d,request);assertTrue(moved.parameterSpecs().containsKey("core_red"));NetworkParameters.validate(moved,Map.of("core_blue",.1));assertThrows(IllegalArgumentException.class,()->NetworkParameters.validate(moved,Map.of("speed",4.)));
        var compact=FlightDocuments.load("{\"vdf_version\":1,\"id\":\"test:moving\",\"runrender\":{\"template\":\"vdfrunrender:orb_energy\",\"motion\":{\"kind\":\"LINEAR\",\"range\":8,\"speed\":2}}}");assertTrue(compact.parameterSpecs().containsKey("surface_scale"));
    }
    private static SyncClientScene.Factory realFactory(Model.Definition d,List<VdfInstance> instances){return spawn->{var e=new VdfInstance(d,spawn.origin(),spawn.direction(),spawn.parameters(),spawn.seed());instances.add(e);return new SyncClientScene.Playback(){
        public void tick(){e.tick(.05);}public void stop(){e.stop();}public boolean finished(){return e.isFinished();}public void visible(boolean v){e.setPresentationReady(v);}public void pause(boolean v){if(e.isPaused()!=v)e.setPaused(v);}public void updateParameters(Map<String,Double> p){e.updateParameters(p);}
    };};}
    @Test void realCoreEarlyAndLateClientsMatchAfterHistoricalChangesPauseAndResume()throws Exception{
        var d=definition();var server=new SyncServerState();var p=start();server.add(p);var instances=new ArrayList<VdfInstance>();var early=scene(realFactory(d,instances));early.receive(p);
        for(int tick=100;tick<=130;tick++)early.tick(tick);
        server.update(p.id(),130,Map.of("core_red",.9,"core_blue",.25));control(early,server,p.id());early.tick(130);
        for(int tick=131;tick<=150;tick++)early.tick(tick);server.pause(p.id(),150,true);control(early,server,p.id());early.tick(150);
        server.update(p.id(),170,Map.of("surface_scale",1.3));control(early,server,p.id());early.tick(180);
        var late=scene(realFactory(d,instances));late.receive(server.get(p.id()));for(int i=0;i<3;i++)late.tick(200);
        assertEquals(instances.get(0).core().exportCheckpointJson(),instances.get(1).core().exportCheckpointJson());assertTrue(instances.get(1).isPaused());
        server.pause(p.id(),210,false);control(early,server,p.id());control(late,server,p.id());for(int tick=210;tick<=230;tick++){early.tick(tick);late.tick(tick);}
        assertEquals(instances.get(0).core().exportCheckpointJson(),instances.get(1).core().exportCheckpointJson());assertEquals(3.5,instances.get(1).core().effectTimeSeconds(),1e-8);
        var changed=instances.get(1);for(int row=0;row<changed.current.count;row++)if("head".equals(changed.current.ids[row])){changed.sampleComponent(row,1);assertEquals(.9,changed.sample.colorR,1e-8);assertEquals(.25,changed.sample.colorB,1e-8);assertEquals(1.3,changed.sample.scaleX,1e-8);}
    }
    @Test void serverInspectionIdentifiesSeparateInstancesDimensionsAttachmentAndRemainingTime(){
        var server=new SyncServerState();var p=start();server.add(p);var info=server.info(p.id(),130);assertEquals(ORB,info.effect());assertEquals(DIM,info.dimension());assertEquals(30,info.ageTicks());assertEquals(270,info.remainingTicks());assertFalse(info.paused());server.pause(p.id(),130,true);assertTrue(server.info(p.id(),900).paused());assertEquals(270,server.info(p.id(),900).remainingTicks());server.stop(p.id());assertNull(server.info(p.id(),901));
    }
    @Test void completeSnapshotConvergesEvenIfIntermediatePauseAndResumeWereSkipped(){
        var server=new SyncServerState();var p=start();server.add(p);var created=new ArrayList<Fake>();var client=scene(s->{var f=new Fake();created.add(f);return f;});client.receive(p);client.tick(140);client.tick(180);server.pause(p.id(),120,true);server.pause(p.id(),200,false);control(client,server,p.id());client.tick(210);assertEquals(30,created.getLast().steps);assertTrue(created.getLast().visible);assertFalse(created.getLast().paused);assertTrue(created.getFirst().stopped);
    }
    @Test void pauseArrivingAfterPredictedExpiryCanRecoverButAuthoritativeStopWins(){
        var server=new SyncServerState();var p=start();server.add(p);var created=new ArrayList<Fake>();var client=scene(s->{var f=new Fake();created.add(f);return f;});client.receive(p);client.tick(110);client.tick(400);assertEquals(0,client.size());assertTrue(created.getFirst().stopped);
        server.pause(p.id(),390,true);control(client,server,p.id());for(int i=0;i<8;i++)client.tick(410);assertEquals(1,client.size());assertEquals(290,created.getLast().steps);assertTrue(created.getLast().paused&&created.getLast().visible);
        client.receive(new VfxPayloads.Stop(p.id(),DIM));control(client,server,p.id());client.receive(server.get(p.id()));client.tick(420);assertEquals(0,client.size());assertTrue(created.getLast().stopped);
    }
}
