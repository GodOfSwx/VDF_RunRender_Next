package dev.vdfrunrender.network;

import net.minecraft.network.FriendlyByteBuf;
import java.util.*;

/** Authoritative simulation age and bounded parameter history; pause does not consume simulation TTL. */
public record VfxTimeline(long revision,long atTick,int age,boolean paused,List<Change> changes){
    public static final int MAX_CHANGES=32;
    public record Change(int age,Map<String,Double> parameters){
        public Change{if(age<0||age>VfxPayloads.MAX_LIFETIME_TICKS)throw new IllegalArgumentException("Invalid VFX change age");parameters=VfxTimeline.parameters(parameters);if(parameters.isEmpty())throw new IllegalArgumentException("Empty VFX parameter change");}
    }
    public VfxTimeline{
        changes=List.copyOf(changes);
        if(revision<0||atTick<0||age<0||age>VfxPayloads.MAX_LIFETIME_TICKS||changes.size()>MAX_CHANGES||revision<changes.size())throw new IllegalArgumentException("Invalid VFX timeline");
        int prior=0;var keys=new HashSet<String>();for(var change:changes){if(change.age()<prior||change.age()>age)throw new IllegalArgumentException("VFX changes must follow simulation age");prior=change.age();keys.addAll(change.parameters().keySet());}
        if(keys.size()>16)throw new IllegalArgumentException("At most 16 changed VFX parameters");
    }
    public static VfxTimeline initial(long tick){return new VfxTimeline(0,tick,0,false,List.of());}
    public int ageAt(long tick,int limit){return (int)Math.min(limit,age+(paused?0:Math.max(0,tick-atTick)));}
    public static Map<String,Double> parameters(Map<String,Double> values){
        var copy=Map.copyOf(values);if(copy.size()>16)throw new IllegalArgumentException("At most 16 network VFX parameters");
        for(var item:copy.entrySet())if(item.getKey().isBlank()||item.getKey().length()>64||!Double.isFinite(item.getValue()))throw new IllegalArgumentException("Invalid VFX parameter");return copy;
    }
    static VfxTimeline read(FriendlyByteBuf b){
        long revision=b.readLong(),at=b.readLong();int age=b.readVarInt();boolean paused=b.readBoolean();int count=b.readVarInt();if(count<0||count>MAX_CHANGES)throw new IllegalArgumentException("Too many VFX changes");
        var history=new ArrayList<Change>();for(int i=0;i<count;i++)history.add(new Change(b.readVarInt(),readParameters(b)));return new VfxTimeline(revision,at,age,paused,history);
    }
    static void write(FriendlyByteBuf b,VfxTimeline state){b.writeLong(state.revision());b.writeLong(state.atTick());b.writeVarInt(state.age());b.writeBoolean(state.paused());b.writeVarInt(state.changes().size());for(var change:state.changes()){b.writeVarInt(change.age());writeParameters(b,change.parameters());}}
    static Map<String,Double> readParameters(FriendlyByteBuf b){int count=b.readVarInt();if(count<0||count>16)throw new IllegalArgumentException("At most 16 network VFX parameters");var map=new LinkedHashMap<String,Double>();for(int i=0;i<count;i++)if(map.put(b.readUtf(64),b.readDouble())!=null)throw new IllegalArgumentException("Duplicate VFX parameter");return parameters(map);}
    static void writeParameters(FriendlyByteBuf b,Map<String,Double> values){b.writeVarInt(values.size());for(var item:values.entrySet()){b.writeUtf(item.getKey(),64);b.writeDouble(item.getValue());}}
}
