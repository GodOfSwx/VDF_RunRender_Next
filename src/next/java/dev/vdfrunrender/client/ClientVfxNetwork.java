package dev.vdfrunrender.client;

import dev.vdfrunrender.VdfRunRenderMod;
import dev.vdfrunrender.api.MovingEffectRequest;
import dev.vdfrunrender.network.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import java.util.Map;

/** Physical-client adapter; common payload registration is free of client class references. */
public final class ClientVfxNetwork{
    private static ClientLevel world;private static long starts,stops,controls;
    private static final SyncClientScene SCENE=new SyncClientScene(ClientVfxNetwork::create,(id,error)->VdfRunRenderMod.LOGGER.warn("Cannot play synced VFX {}: {}",id,error.toString()));
    @FunctionalInterface public interface PacketFilter { boolean test(VfxPayloads.Start start); }
    private static PacketFilter startFilter;
    public static void setStartFilter(PacketFilter filter) { startFilter = filter; }
    public static void injectStart(VfxPayloads.Start start) { starts++; worldChanged(Minecraft.getInstance().level); SCENE.receive(start); }
    private ClientVfxNetwork(){}
    public static void initialize(){VfxNetwork.clientHandlers(p->{if(startFilter==null||startFilter.test(p)){starts++;worldChanged(Minecraft.getInstance().level);SCENE.receive(p);}},p->{stops++;worldChanged(Minecraft.getInstance().level);SCENE.receive(p);},p->{controls++;worldChanged(Minecraft.getInstance().level);SCENE.receive(p);});VfxNetwork.chargedOrbStatusHandler(ChargedOrbClientInput::receiveStatus);}
    public static void worldChanged(ClientLevel level){if(world!=level){SCENE.reset(level==null?null:level.dimension().location());world=level;}}
    public static void tick(){worldChanged(Minecraft.getInstance().level);if(world!=null)SCENE.tick(world.getGameTime());}
    public static int trackedCount(){return SCENE.size();}
    public static long receivedStarts(){return starts;}public static long receivedStops(){return stops;}public static long receivedControls(){return controls;}
    private static SyncClientScene.Playback create(EffectSpawn p){
        var registry=VdfDefinitionRegistry.INSTANCE;if(registry.snapshot().revision()==0)return null;
        if(registry.get(p.effect())==null)throw new IllegalArgumentException("Missing client VFX resource: "+p.effect());
        var manager=VdfRuntimeManager.INSTANCE;VdfInstance instance;
        var anchoredEntity=p.anchor()==null?null:world.getEntity(p.anchor().entityId());
        if(p.kind()==EffectSpawn.Kind.MOVING)instance=manager.playMoving(new MovingEffectRequest(p.effect(),p.origin(),p.target(),p.speed(),p.motion(),p.seed()));
        else if(p.kind()==EffectSpawn.Kind.ATTACHED){
            var a=p.anchor();var entity=anchoredEntity;if(entity==null||!a.entityUuid().equals(entity.getUUID()))return null;
            var target=new EntityAttachmentTarget(entity,a.offset(),a.yaw(),a.point(),a.orientation());
            if(target.position()==null)return null;
            instance=manager.playDefinition(registry.get(p.effect()),p.origin(),p.direction(),p.parameters(),p.seed(),target,a.particles());
        }else instance=manager.play(p.effect(),p.origin(),p.direction(),p.parameters(),p.seed());
        manager.useExternalClock(instance);
        return new SyncClientScene.Playback(){
            public void tick(){instance.tick(.05);}public void stop(){instance.stop();}public boolean finished(){return instance.isFinished();}public void visible(boolean ready){instance.setPresentationReady(ready);}
            public void pause(boolean paused){if(instance.isPaused()!=paused)instance.setPaused(paused);}
            public void updateParameters(Map<String,Double> patch){
                NetworkParameters.validate(instance.definition(),patch);
                // Core refuses updates on a terminal graph; existing particle tails keep their prior values.
                if(instance.core().status()==dev.archetype.vfx.core.Model.EffectStatus.COMPLETED)return;
                instance.updateParameters(patch);
            }
            public boolean retryWhenFinished(){if(p.anchor()==null)return false;var entity=world==null?null:world.getEntity(p.anchor().entityId());return entity!=anchoredEntity||entity==null||!entity.isAlive()||!p.anchor().entityUuid().equals(entity.getUUID());}
        };
    }
}
