package dev.vdfrunrender.network;

import net.minecraft.resources.ResourceLocation;
import java.util.*;
import java.util.function.BiConsumer;

/** Replays Core at authoritative simulation age, including historical runtime parameter changes. */
public final class SyncClientScene{
    public interface Playback{
        void tick();void stop();boolean finished();void visible(boolean value);
        default boolean retryWhenFinished(){return false;}
        default void pause(boolean value){}
        default void updateParameters(Map<String,Double> patch){}
    }
    @FunctionalInterface public interface Factory{Playback create(EffectSpawn spawn);}
    private static final class Entry{
        final VfxPayloads.Start start;VfxTimeline timeline;Playback playback;int steps,applied;boolean done;
        Entry(VfxPayloads.Start p){start=p;timeline=p.timeline();}
        int limit(){return (int)(start.endTick()-start.startTick());}
        void rewind(){if(playback!=null)playback.stop();playback=null;steps=applied=0;done=false;}
    }
    private final Map<UUID,Entry> entries=new LinkedHashMap<>(),retired=new LinkedHashMap<>();private final Map<UUID,Long> stopped=new LinkedHashMap<>();
    private final Factory factory;private final BiConsumer<UUID,RuntimeException> errors;
    private ResourceLocation dimension;private long clock;
    public SyncClientScene(Factory factory,BiConsumer<UUID,RuntimeException> errors){this.factory=factory;this.errors=errors;}
    public void reset(ResourceLocation dim){for(var e:entries.values())if(e.playback!=null)e.playback.stop();entries.clear();retired.clear();stopped.clear();dimension=dim;clock=0;}
    public void receive(VfxPayloads.Start p){
        if(!p.dimension().equals(dimension)||stopped.containsKey(p.id()))return;var old=entries.get(p.id());if(old==null)old=retired.get(p.id());
        if(old!=null){receive(new VfxPayloads.Control(p.id(),p.dimension(),p.timeline()));return;}
        if(entries.size()<VfxPayloads.MAX_ACTIVE)entries.put(p.id(),new Entry(p));
    }
    public void receive(VfxPayloads.Control p){
        if(!p.dimension().equals(dimension)||stopped.containsKey(p.id()))return;var e=entries.get(p.id());boolean recovering=e==null;if(recovering)e=retired.get(p.id());if(e==null||p.timeline().revision()<=e.timeline.revision())return;
        var next=p.timeline();var old=e.timeline;
        if(next.atTick()<e.start.startTick()||next.atTick()<old.atTick()||next.age()>e.limit()||next.age()<old.age()||next.changes().size()<old.changes().size()||!next.changes().subList(0,old.changes().size()).equals(old.changes())){errors.accept(p.id(),new IllegalArgumentException("Non-monotonic VFX control snapshot"));return;}
        boolean rewind=next.ageAt(clock,e.limit())<e.steps;
        for(int i=old.changes().size();i<next.changes().size();i++)if(next.changes().get(i).age()<e.steps)rewind=true;
        e.timeline=next;
        if(recovering){if(next.ageAt(clock,e.limit())<e.limit()&&entries.size()<VfxPayloads.MAX_ACTIVE){e.rewind();retired.remove(p.id());entries.put(p.id(),e);}}
        else if(rewind)e.rewind();
    }
    public void receive(VfxPayloads.Stop p){if(!p.dimension().equals(dimension))return;var e=entries.remove(p.id());retired.remove(p.id());if(e!=null&&e.playback!=null)e.playback.stop();stopped.put(p.id(),clock+VfxPayloads.MAX_LIFETIME_TICKS+40);while(stopped.size()>256)stopped.remove(stopped.keySet().iterator().next());}
    public int size(){return entries.size();}
    public void tick(long now){
        clock=now;stopped.values().removeIf(expiry->expiry<now);int budget=160;
        for(var iterator=entries.values().iterator();iterator.hasNext();){
            var e=iterator.next();var p=e.start;int target=e.timeline.ageAt(now,e.limit());
            if(target>=e.limit()){if(e.playback!=null)e.playback.stop();e.playback=null;e.done=true;iterator.remove();retired.put(p.id(),e);while(retired.size()>VfxPayloads.MAX_ACTIVE)retired.remove(retired.keySet().iterator().next());continue;}
            if(e.done||now<p.startTick())continue;
            try{
                if(e.playback==null){e.playback=factory.create(p.spawn());if(e.playback==null)continue;e.playback.visible(false);}
                int steps=Math.min(Math.min(Math.max(0,target-e.steps),40),budget);
                if(steps>0)e.playback.pause(false);
                applyChanges(e);
                while(steps-->0&&!e.playback.finished()){e.playback.tick();e.steps++;budget--;applyChanges(e);}
                if(e.playback.finished()&&e.playback.retryWhenFinished()){e.rewind();continue;}
                if(e.playback.finished())e.done=true;
                boolean ready=!e.done&&e.steps>=target;e.playback.pause(ready&&e.timeline.paused());e.playback.visible(ready);
            }catch(RuntimeException failure){if(e.playback!=null)e.playback.stop();e.done=true;errors.accept(p.id(),failure);}
        }
    }
    private static void applyChanges(Entry e){while(e.applied<e.timeline.changes().size()&&e.timeline.changes().get(e.applied).age()<=e.steps)e.playback.updateParameters(e.timeline.changes().get(e.applied++).parameters());}
}
