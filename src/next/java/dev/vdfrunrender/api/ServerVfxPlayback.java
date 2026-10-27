package dev.vdfrunrender.api;

import dev.vdfrunrender.network.*;
import dev.vdfrunrender.runtime.VdfAttachmentTransform;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

/** Server-owner-thread API. Clients need the same VDF/PNG resources; server never loads visual assets. */
public final class ServerVfxPlayback{
    private static final class Session{final SyncServerState state=new SyncServerState();final NetworkParameters parameters=new NetworkParameters();}
    private static final Map<MinecraftServer,Session> SCENES=new WeakHashMap<>();
    private ServerVfxPlayback(){}
    private static Session session(MinecraftServer server){if(!server.isSameThread())throw new IllegalStateException("Submit synced VFX on the server thread");return SCENES.computeIfAbsent(server,s->new Session());}
    private static SyncServerState scene(MinecraftServer server){return session(server).state;}
    private static long clock(MinecraftServer server,VfxPayloads.Start p){var level=server.getLevel(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,p.dimension()));if(level==null)throw new IllegalStateException("VFX dimension is unavailable");return level.getGameTime();}
    public static boolean pause(MinecraftServer server,UUID id){return paused(server,id,true);}
    public static boolean resume(MinecraftServer server,UUID id){return paused(server,id,false);}
    private static boolean paused(MinecraftServer server,UUID id,boolean value){var state=scene(server);var p=state.get(id);if(p==null)return false;long now=clock(server,p);if(p.timeline().ageAt(now,(int)(p.endTick()-p.startTick()))>=p.endTick()-p.startTick())return false;deliver(server,state.pause(id,now,value));return true;}
    public static boolean updateParameters(MinecraftServer server,UUID id,Map<String,Double> patch){
        var context=session(server);var p=context.state.get(id);if(p==null)return false;long now=clock(server,p);if(p.timeline().ageAt(now,(int)(p.endTick()-p.startTick()))>=p.endTick()-p.startTick())return false;
        var checked=context.parameters.validate(p.spawn(),patch);var info=context.state.info(id,now);var defaults=context.parameters.definition(p.spawn()).defaultParameters();var changed=new LinkedHashMap<String,Double>();
        for(var item:checked.entrySet())if(Double.compare(item.getValue(),info.parameters().getOrDefault(item.getKey(),defaults.get(item.getKey())))!=0)changed.put(item.getKey(),item.getValue());
        deliver(server,context.state.update(id,now,changed));return true;
    }
    /** Supplies declarations for custom client resources. Register before starting that resource's effects. */
    public static void registerDefinition(MinecraftServer server,String json){var context=session(server);var d=dev.vdfrunrender.runtime.FlightDocuments.load(json);if(context.state.active().stream().anyMatch(p->p.spawn().effect().toString().equals(d.id())))throw new IllegalStateException("Stop active effects before replacing their declarations");context.parameters.register(d);}
    public static SyncServerState.Info inspect(MinecraftServer server,UUID id){var context=session(server);var p=context.state.get(id);if(p==null)return null;var info=context.state.info(id,clock(server,p));var values=new LinkedHashMap<String,Double>();try{values.putAll(context.parameters.definition(p.spawn()).defaultParameters());}catch(RuntimeException missing){}values.putAll(info.parameters());return new SyncServerState.Info(info.id(),info.effect(),info.dimension(),info.kind(),info.entity(),info.ageTicks(),info.remainingTicks(),info.paused(),info.scheduled(),info.revision(),Map.copyOf(values));}
    public static List<SyncServerState.Info> list(MinecraftServer server){var state=scene(server);return state.active().stream().map(p->inspect(server,p.id())).toList();}
    public static Map<String,dev.archetype.vfx.core.Model.ParameterSpec> parameterSpecs(MinecraftServer server,UUID id){var context=session(server);var p=context.state.get(id);return p==null?Map.of():context.parameters.definition(p.spawn()).parameterSpecs();}

    public static int computeMovingLifetimeTicks(dev.archetype.vfx.core.Model.Definition definition,MovingEffectRequest request,int requestedLifetimeTicks){
        if(requestedLifetimeTicks<1||requestedLifetimeTicks>VfxPayloads.MAX_LIFETIME_TICKS)
            throw new IllegalArgumentException("Server VFX lifetime must be 1..1200 ticks (60 seconds)");
        if(!dev.vdfrunrender.runtime.WakeSequencePlayback.enabled(definition))return requestedLifetimeTicks;
        var plan=dev.vdfrunrender.runtime.MotionPaths.between(request.distance(),request.motion());
        double flightDuration=request.speed()>0?plan.length()/request.speed():0;
        var p=definition.defaultParameters();
        double wakeLifetime=p.getOrDefault("wake_max_lifetime",p.getOrDefault("max_lifetime",0.5));
        int minLifetime=(int)Math.ceil((flightDuration+wakeLifetime+0.1)/0.05);
        if(minLifetime>VfxPayloads.MAX_LIFETIME_TICKS)
            throw new IllegalArgumentException("Required wake lifetime ("+minLifetime+" ticks) exceeds maximum server VFX lifetime ("+VfxPayloads.MAX_LIFETIME_TICKS+" ticks)");
        return Math.max(requestedLifetimeTicks,minLifetime);
    }
    public static UUID play(ServerLevel level,EffectRequest request,int lifetimeTicks){return add(level,EffectSpawn.fixed(request),lifetimeTicks);}
    public static UUID playMoving(ServerLevel level,MovingEffectRequest request,int lifetimeTicks){
        var spawn=EffectSpawn.moving(request);var context=session(level.getServer());
        var d=context.parameters.definition(spawn);lifetimeTicks=computeMovingLifetimeTicks(d,request,lifetimeTicks);
        return add(level,spawn,lifetimeTicks);
    }
    public static UUID playAttached(ServerLevel level,Entity target,EffectRequest request,AttachmentPoint point,AttachmentOrientation orientation,ParticleAttachmentMode particles,VdfAttachmentTransform offset,int lifetimeTicks){
        scene(level.getServer());
        if(target.level()!=level||target.isRemoved()||!target.isAlive())throw new IllegalArgumentException("VFX attachment target must be alive in this level");
        if(point!=AttachmentPoint.BODY&&!(target instanceof Player))throw new IllegalArgumentException("VFX hand attachment requires a player");
        var anchor=new EffectSpawn.Anchor(target.getId(),target.getUUID(),point,orientation,particles,offset,target.getViewYRot(1));
        return add(level,EffectSpawn.attached(request,anchor),lifetimeTicks);
    }
    private static UUID add(ServerLevel level,EffectSpawn spawn,int lifetime){
        var state=scene(level.getServer());if(lifetime<1||lifetime>VfxPayloads.MAX_LIFETIME_TICKS)throw new IllegalArgumentException("Server VFX lifetime must be 1..1200 ticks (60 seconds)");
        UUID id=UUID.randomUUID();long start=level.getGameTime()+2;state.add(new VfxPayloads.Start(id,level.dimension().location(),start,start+lifetime,spawn));return id;
    }
    public static boolean stop(MinecraftServer server,UUID id){var state=scene(server);boolean exists=state.active().stream().anyMatch(p->p.id().equals(id));deliver(server,state.stop(id));return exists;}
    public static void stopAll(MinecraftServer server){deliver(server,scene(server).stopAll());}
    public static int activeCount(MinecraftServer server){return scene(server).size();}
    public static void tick(MinecraftServer server){
        var state=scene(server);
        for(var p:state.active())if(p.spawn().anchor()!=null){
            var level=server.getLevel(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,p.dimension()));
            var entity=level==null?null:level.getEntity(p.spawn().anchor().entityUuid());
            if(entity==null||entity.isRemoved()||!entity.isAlive()||entity.getId()!=p.spawn().anchor().entityId())deliver(server,state.stop(p.id()));
        }
        var clocks=new HashMap<net.minecraft.resources.ResourceLocation,Long>();for(var level:server.getAllLevels())clocks.put(level.dimension().location(),level.getGameTime());
        var viewers=new ArrayList<SyncServerState.Viewer>();for(var player:server.getPlayerList().getPlayers())if(player.connection.hasChannel(VfxPayloads.Start.TYPE)&&player.connection.hasChannel(VfxPayloads.Stop.TYPE)&&player.connection.hasChannel(VfxPayloads.Control.TYPE))viewers.add(new SyncServerState.Viewer(player.getUUID(),player.level().dimension().location()));
        deliver(server,state.tick(clocks,viewers));
    }
    private static void deliver(MinecraftServer server,List<SyncServerState.Delivery> messages){for(var message:messages){var player=server.getPlayerList().getPlayer(message.player());if(player!=null&&player.connection.hasChannel(message.payload()))PacketDistributor.sendToPlayer(player,message.payload());}}
    public static void serverStopped(MinecraftServer server){SCENES.remove(server);}
}
