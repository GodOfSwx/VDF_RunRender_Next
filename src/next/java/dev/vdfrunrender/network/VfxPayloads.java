package dev.vdfrunrender.network;

import dev.vdfrunrender.api.*;
import dev.vdfrunrender.runtime.VdfAttachmentTransform;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Protocol 3, server-to-client only (registered by {@code VfxNetwork.register}). No JSON,
 *  PNGs or per-particle state crosses the wire. */
public final class VfxPayloads{
    public static final int MAX_LIFETIME_TICKS=1200,MAX_ACTIVE=64;
    private VfxPayloads(){}
    public record Start(UUID id,ResourceLocation dimension,long startTick,long endTick,EffectSpawn spawn,VfxTimeline timeline) implements CustomPacketPayload{
        public static final Type<Start> TYPE=new Type<>(ResourceLocation.parse("vdfrunrender:effect_start"));
        public static final StreamCodec<FriendlyByteBuf,Start> CODEC=new StreamCodec<>(){
            public Start decode(FriendlyByteBuf b){return new Start(b.readUUID(),location(b),b.readLong(),b.readLong(),readSpawn(b),VfxTimeline.read(b));}
            public void encode(FriendlyByteBuf b,Start p){b.writeUUID(p.id());location(b,p.dimension());b.writeLong(p.startTick());b.writeLong(p.endTick());writeSpawn(b,p.spawn());VfxTimeline.write(b,p.timeline());}
        };
        public Start(UUID id,ResourceLocation dimension,long startTick,long endTick,EffectSpawn spawn){this(id,dimension,startTick,endTick,spawn,VfxTimeline.initial(startTick));}
        public Start{Objects.requireNonNull(timeline);if(timeline.atTick()<startTick||timeline.age()>endTick-startTick)throw new IllegalArgumentException("Timeline does not fit VFX lifetime");Objects.requireNonNull(id);Objects.requireNonNull(dimension);Objects.requireNonNull(spawn);if(startTick<0||endTick<=startTick||endTick-startTick>MAX_LIFETIME_TICKS)throw new IllegalArgumentException("Network VFX lifetime must be 1..1200 ticks");}
        @Override public Type<Start> type(){return TYPE;}
    }
    public record Control(UUID id,ResourceLocation dimension,VfxTimeline timeline) implements CustomPacketPayload{
        public static final Type<Control> TYPE=new Type<>(ResourceLocation.parse("vdfrunrender:effect_control"));
        public static final StreamCodec<FriendlyByteBuf,Control> CODEC=new StreamCodec<>(){
            public Control decode(FriendlyByteBuf b){return new Control(b.readUUID(),location(b),VfxTimeline.read(b));}
            public void encode(FriendlyByteBuf b,Control p){b.writeUUID(p.id());location(b,p.dimension());VfxTimeline.write(b,p.timeline());}
        };
        public Control{Objects.requireNonNull(id);Objects.requireNonNull(dimension);Objects.requireNonNull(timeline);}
        @Override public Type<Control> type(){return TYPE;}
    }
    public record Stop(UUID id,ResourceLocation dimension) implements CustomPacketPayload{
        public static final Type<Stop> TYPE=new Type<>(ResourceLocation.parse("vdfrunrender:effect_stop"));
        public static final StreamCodec<FriendlyByteBuf,Stop> CODEC=new StreamCodec<>(){
            public Stop decode(FriendlyByteBuf b){return new Stop(b.readUUID(),location(b));}
            public void encode(FriendlyByteBuf b,Stop p){b.writeUUID(p.id());location(b,p.dimension());}
        };
        public Stop{Objects.requireNonNull(id);Objects.requireNonNull(dimension);}
        @Override public Type<Stop> type(){return TYPE;}
    }
    private static ResourceLocation location(FriendlyByteBuf b){return ResourceLocation.parse(b.readUtf(256));}
    private static void location(FriendlyByteBuf b,ResourceLocation id){b.writeUtf(id.toString(),256);}
    private static Vec3 vector(FriendlyByteBuf b){return new Vec3(b.readDouble(),b.readDouble(),b.readDouble());}
    private static void vector(FriendlyByteBuf b,Vec3 p){b.writeDouble(p.x);b.writeDouble(p.y);b.writeDouble(p.z);}
    private static EffectSpawn readSpawn(FriendlyByteBuf b){
        var kind=b.readEnum(EffectSpawn.Kind.class);var effect=location(b);var origin=vector(b);var direction=vector(b);long seed=b.readLong();
        int count=b.readVarInt();if(count<0||count>16)throw new IllegalArgumentException("At most 16 network VFX parameters");
        var params=new LinkedHashMap<String,Double>();for(int i=0;i<count;i++){String key=b.readUtf(64);if(params.put(key,b.readDouble())!=null)throw new IllegalArgumentException("Duplicate VFX parameter");}
        Vec3 target=null;double speed=0;FlightMotion motion=null;EffectSpawn.Anchor anchor=null;
        if(kind==EffectSpawn.Kind.MOVING){target=vector(b);speed=b.readDouble();motion=switch(b.readUnsignedByte()){
            case 0->FlightMotion.straight();case 1->FlightMotion.arc(b.readDouble());case 2->FlightMotion.helix(b.readDouble(),b.readVarInt());case 3->FlightMotion.spiral(b.readDouble(),b.readVarInt());case 4->new FlightMotion.Zigzag(b.readDouble(),b.readVarInt(),b.readBoolean());default->throw new IllegalArgumentException("Unknown VFX motion");};}
        if(kind==EffectSpawn.Kind.ATTACHED)anchor=new EffectSpawn.Anchor(b.readVarInt(),b.readUUID(),b.readEnum(AttachmentPoint.class),b.readEnum(AttachmentOrientation.class),b.readEnum(ParticleAttachmentMode.class),new VdfAttachmentTransform(b.readDouble(),b.readDouble(),b.readDouble()),b.readFloat());
        return new EffectSpawn(kind,effect,origin,direction,params,seed,target,speed,motion,anchor);
    }
    private static void writeSpawn(FriendlyByteBuf b,EffectSpawn p){
        b.writeEnum(p.kind());location(b,p.effect());vector(b,p.origin());vector(b,p.direction());b.writeLong(p.seed());b.writeVarInt(p.parameters().size());
        for(var item:p.parameters().entrySet()){b.writeUtf(item.getKey(),64);b.writeDouble(item.getValue());}
        if(p.kind()==EffectSpawn.Kind.MOVING){
            vector(b,p.target());b.writeDouble(p.speed());
            if(p.motion() instanceof FlightMotion.Straight)b.writeByte(0);
            else if(p.motion() instanceof FlightMotion.Arc a){b.writeByte(1);b.writeDouble(a.height());}
            else if(p.motion() instanceof FlightMotion.Helix h){b.writeByte(2);b.writeDouble(h.radius());b.writeVarInt(h.turns());}
            else if(p.motion() instanceof FlightMotion.Spiral s){b.writeByte(3);b.writeDouble(s.radius());b.writeVarInt(s.turns());}
            else if(p.motion() instanceof FlightMotion.Zigzag z){b.writeByte(4);b.writeDouble(z.amplitude());b.writeVarInt(z.bends());b.writeBoolean(z.smooth());}
        }
        if(p.anchor()!=null){var a=p.anchor();b.writeVarInt(a.entityId());b.writeUUID(a.entityUuid());b.writeEnum(a.point());b.writeEnum(a.orientation());b.writeEnum(a.particles());b.writeDouble(a.offset().right());b.writeDouble(a.offset().up());b.writeDouble(a.offset().forward());b.writeFloat(a.yaw());}
    }
}
