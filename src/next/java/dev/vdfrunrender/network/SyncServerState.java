package dev.vdfrunrender.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

/** Server catalogue and timeline authority. No particle simulation or rendering on the server. */
public final class SyncServerState{
    public record Viewer(UUID player,ResourceLocation dimension){}
    public record Delivery(UUID player,CustomPacketPayload payload){}
    public record Info(UUID id,ResourceLocation effect,ResourceLocation dimension,EffectSpawn.Kind kind,UUID entity,
                       int ageTicks,int remainingTicks,boolean paused,boolean scheduled,long revision,Map<String,Double> parameters){}
    private static final class Entry{
        final VfxPayloads.Start base;VfxTimeline timeline;Set<UUID> audience=Set.of();
        Entry(VfxPayloads.Start p){base=p;timeline=p.timeline();}
        VfxPayloads.Start snapshot(){return new VfxPayloads.Start(base.id(),base.dimension(),base.startTick(),base.endTick(),base.spawn(),timeline);}
        int limit(){return (int)(base.endTick()-base.startTick());}
        Map<String,Double> parameters(){var values=new LinkedHashMap<>(base.spawn().parameters());for(var change:timeline.changes())values.putAll(change.parameters());return Map.copyOf(values);}
    }
    private final Map<UUID,Entry> entries=new LinkedHashMap<>();
    public void add(VfxPayloads.Start start){if(entries.containsKey(start.id()))throw new IllegalArgumentException("Duplicate server VFX id");if(entries.size()>=VfxPayloads.MAX_ACTIVE)throw new IllegalStateException("Server VFX budget reached (64)");entries.put(start.id(),new Entry(start));}
    public List<VfxPayloads.Start> active(){return entries.values().stream().map(Entry::snapshot).toList();}
    public VfxPayloads.Start get(UUID id){var e=entries.get(id);return e==null?null:e.snapshot();}
    public int size(){return entries.size();}
    public Info info(UUID id,long now){var e=entries.get(id);if(e==null)return null;int age=e.timeline.ageAt(now,e.limit());var a=e.base.spawn().anchor();return new Info(id,e.base.spawn().effect(),e.base.dimension(),e.base.spawn().kind(),a==null?null:a.entityUuid(),age,e.limit()-age,e.timeline.paused(),now<e.base.startTick(),e.timeline.revision(),e.parameters());}
    public List<Delivery> pause(UUID id,long now,boolean paused){
        var e=entries.get(id);if(e==null||e.timeline.paused()==paused)return List.of();int age=e.timeline.ageAt(now,e.limit());if(age>=e.limit())return stop(id);
        e.timeline=new VfxTimeline(e.timeline.revision()+1,Math.max(now,e.base.startTick()),age,paused,e.timeline.changes());return changed(e);
    }
    public List<Delivery> update(UUID id,long now,Map<String,Double> patch){
        patch=VfxTimeline.parameters(patch);var e=entries.get(id);if(e==null||patch.isEmpty())return List.of();int age=e.timeline.ageAt(now,e.limit());if(age>=e.limit())return stop(id);
        if(e.timeline.changes().size()>=VfxTimeline.MAX_CHANGES)throw new IllegalStateException("VFX parameter history reached 32 updates; start a new effect");
        var merged=new LinkedHashMap<>(e.parameters());merged.putAll(patch);VfxTimeline.parameters(merged);
        var history=new ArrayList<>(e.timeline.changes());history.add(new VfxTimeline.Change(age,patch));
        e.timeline=new VfxTimeline(e.timeline.revision()+1,Math.max(now,e.base.startTick()),age,e.timeline.paused(),history);return changed(e);
    }
    private List<Delivery> changed(Entry e){var payload=new VfxPayloads.Control(e.base.id(),e.base.dimension(),e.timeline);return e.audience.stream().map(p->new Delivery(p,payload)).toList();}
    public List<Delivery> stop(UUID id){var e=entries.remove(id);if(e==null)return List.of();return e.audience.stream().map(p->new Delivery(p,new VfxPayloads.Stop(id,e.base.dimension()))).toList();}
    public List<Delivery> stopAll(){var result=new ArrayList<Delivery>();for(var id:List.copyOf(entries.keySet()))result.addAll(stop(id));return result;}
    public List<Delivery> tick(Map<ResourceLocation,Long> clocks,Collection<Viewer> viewers){
        var result=new ArrayList<Delivery>();
        for(var e:List.copyOf(entries.values())){
            var p=e.base;var now=clocks.get(p.dimension());if(now==null||e.timeline.ageAt(now,e.limit())>=e.limit()){result.addAll(stop(p.id()));continue;}
            var audience=new HashSet<UUID>();for(var viewer:viewers)if(p.dimension().equals(viewer.dimension())){audience.add(viewer.player());if(!e.audience.contains(viewer.player()))result.add(new Delivery(viewer.player(),e.snapshot()));}e.audience=audience;
        }return result;
    }
}
