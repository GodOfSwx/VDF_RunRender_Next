package dev.vdfrunrender.client;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import java.util.*;
/** New playback-only bridge for the unchanged sidebar. */
public final class VdfPlaybackBrowserController {
    public static final VdfPlaybackBrowserController INSTANCE=new VdfPlaybackBrowserController();
    public enum ContextMode { PLAYER_MODEL }
    public enum TrajectoryMode { FLYBY_CROSS, FORWARD }
    private String search="",error="";private ResourceLocation selected;private VdfAttachmentTransform offset=VdfAttachmentTransform.IDENTITY;private boolean marker=true;
    private boolean following;
    private TrajectoryMode trajectoryMode=TrajectoryMode.FLYBY_CROSS;
    private dev.vdfrunrender.api.AttachmentPoint attachmentPoint=dev.vdfrunrender.api.AttachmentPoint.BODY;
    private dev.vdfrunrender.api.AttachmentOrientation orientation=dev.vdfrunrender.api.AttachmentOrientation.KEEP_INITIAL;
    public TrajectoryMode trajectoryMode(){return trajectoryMode;}
    public void setTrajectoryMode(TrajectoryMode mode){this.trajectoryMode=mode!=null?mode:TrajectoryMode.FLYBY_CROSS;}
    public boolean toggleTrajectoryMode(){trajectoryMode=trajectoryMode==TrajectoryMode.FLYBY_CROSS?TrajectoryMode.FORWARD:TrajectoryMode.FLYBY_CROSS;return true;}
    public dev.vdfrunrender.api.AttachmentPoint attachmentPoint(){return attachmentPoint;}
    public dev.vdfrunrender.api.AttachmentOrientation orientation(){return orientation;}
    public boolean cycleAttachmentPoint(){var values=dev.vdfrunrender.api.AttachmentPoint.values();attachmentPoint=values[(attachmentPoint.ordinal()+1)%values.length];return applyPlacementToSelected();}
    public boolean toggleOrientation(){orientation=orientation==dev.vdfrunrender.api.AttachmentOrientation.KEEP_INITIAL?dev.vdfrunrender.api.AttachmentOrientation.FOLLOW_LOOK:dev.vdfrunrender.api.AttachmentOrientation.KEEP_INITIAL;return applyPlacementToSelected();}
    private dev.vdfrunrender.api.ParticleAttachmentMode particleMode=dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET;
    public boolean isFollowing(){return following;}
    public dev.vdfrunrender.api.ParticleAttachmentMode particleMode(){return particleMode;}
    public boolean toggleFollowing(){following=!following;return applyPlacementToSelected();}
    public boolean toggleParticleMode(){particleMode=particleMode==dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET?dev.vdfrunrender.api.ParticleAttachmentMode.STAY_IN_WORLD:dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET;return applyPlacementToSelected();}
    public net.minecraft.world.phys.Vec3 previewPoint(net.minecraft.world.entity.Entity player,float partial){
        float yaw=following&&selectedPreview()!=null?selectedPreview().placementYaw():player.getViewYRot(partial);
        return following?new EntityAttachmentTarget(player,offset,yaw,attachmentPoint,orientation).position(partial):VdfPlaybackPlacement.playerModelPoint(player.getEyePosition(partial),yaw,offset);
    }
    private long cachedRevision=-1;private String cachedSearch;private List<ResourceLocation> cached=List.of();
    private final Map<ResourceLocation,VdfInstance> previews=new LinkedHashMap<>();private final Set<ResourceLocation> repeats=new LinkedHashSet<>();
    private VdfPlaybackBrowserController(){VdfRuntimeManager.INSTANCE.addStopAllListener(()->{previews.clear();repeats.clear();});}
    public ContextMode getMode(){return ContextMode.PLAYER_MODEL;}public VdfAttachmentTransform getOffset(){return offset;}
    public void setPlayerModelOffset(double x,double y,double z){offset=VdfPlaybackPlacement.modelOffset(x,y,z);}
    public String getSearchText(){return search;}public void setSearchText(String value){search=value==null?"":value;}
    public ResourceLocation getLastSelectedEffect(){return selected;}public void setLastSelectedEffect(ResourceLocation id){selected=id;}
    public boolean isMarkerEnabled(){return marker;}public void setMarkerEnabled(boolean value){marker=value;}
    public String getPlaybackError(){return error;}
    public List<ResourceLocation> listAvailableEffects(){var state=VdfDefinitionRegistry.INSTANCE.snapshot();if(state.revision()==cachedRevision&&search.equals(cachedSearch))return cached;var keys=new TreeSet<ResourceLocation>();keys.addAll(state.definitions().keySet());keys.addAll(state.errors().keySet());String query=search.toLowerCase(Locale.ROOT);cached=keys.stream().filter(id->id.toString().toLowerCase(Locale.ROOT).contains(query)).toList();cachedSearch=search;cachedRevision=state.revision();return cached;}
    public boolean isRunning(ResourceLocation id){var instance=previews.get(id);return instance!=null&&!instance.isFinished();}
    public boolean isRepeat(ResourceLocation id){return repeats.contains(id);}
    public VdfInstance selectedPreview(){return previews.get(selected);}
    public boolean play(ResourceLocation id){return playAt(id,0);}
    /** Pure name-to-asset mapping for the aerodynamic demo presets; null means unknown name. */
    static ResourceLocation presetEffect(String presetName){
        if(presetName==null)return null;
        return switch(presetName.toLowerCase(Locale.ROOT)){
            case "sphere"->ResourceLocation.parse("vdfrunrender:audit/aero_sphere");
            case "meteor"->ResourceLocation.parse("vdfrunrender:audit/aero_sphere_meteor");
            case "subtle"->ResourceLocation.parse("vdfrunrender:test/aero_subtle_arrow");
            case "kinetic"->ResourceLocation.parse("vdfrunrender:test/aero_kinetic_railgun");
            case "anime"->ResourceLocation.parse("vdfrunrender:test/aero_anime_blade");
            default->null;
        };
    }
    public boolean playPreset(String presetName){
        if(presetName==null)return false;
        var id=presetEffect(presetName);
        if(id==null){error="Unknown preset: "+presetName;return false;}
        this.selected=id;
        return play(id);
    }
    private boolean playAt(ResourceLocation id,double replaySeconds){
        var mc=Minecraft.getInstance();if(id==null||mc.player==null){error="Chọn VFX trong một world";return false;}
        try{var old=previews.get(id);float yaw=replaySeconds>0&&following&&old!=null&&old.isAttached()?old.placementYaw():mc.player.getViewYRot(1);
            var direction=following&&orientation==dev.vdfrunrender.api.AttachmentOrientation.FOLLOW_LOOK?mc.player.getViewVector(1):VdfPlaybackPlacement.forward(yaw);
            var point=VdfPlaybackPlacement.playerModelPoint(mc.player.getEyePosition(1),yaw,offset);
            var def=VdfDefinitionRegistry.INSTANCE.get(id);
            boolean projectile=usesFlightProfile(def);
            VdfInstance fresh;
            if(projectile){
                double speed=def.parameterSpecs().containsKey("speed")?def.parameterSpecs().get("speed").defaultValue():24.0;
                net.minecraft.world.phys.Vec3 src,dst;
                if(trajectoryMode==TrajectoryMode.FLYBY_CROSS){
                    var eye=mc.player.getEyePosition(1);
                    var look=mc.player.getViewVector(1);
                    var forwardHoriz=new net.minecraft.world.phys.Vec3(look.x,0,look.z).normalize();
                    if(forwardHoriz.lengthSqr()<1e-6)forwardHoriz=new net.minecraft.world.phys.Vec3(0,0,1);
                    var rightHoriz=new net.minecraft.world.phys.Vec3(-forwardHoriz.z,0,forwardHoriz.x);
                    var center=eye.add(forwardHoriz.scale(7.0));
                    src=center.subtract(rightHoriz.scale(18.0));
                    dst=center.add(rightHoriz.scale(18.0));
                }else{
                    src=dev.vdfrunrender.api.VfxPlayback.pointOnEntity(mc.player,attachmentPoint,offset).position(1);
                    if(src==null)src=mc.player.getEyePosition(1);
                    dst=mc.player.pick(64,1,false).getLocation();
                }
                if(ArcProjectileFlight.enabled(def)){
                    double height=def.parameterSpecs().containsKey("height")?def.parameterSpecs().get("height").defaultValue():3.0;
                    fresh=VdfRuntimeManager.INSTANCE.playArcProjectile(new dev.vdfrunrender.api.ArcProjectileRequest(id,src,dst,speed,height));
                }else{
                    fresh=VdfRuntimeManager.INSTANCE.playProjectile(new dev.vdfrunrender.api.ProjectileRequest(id,src,dst,speed));
                }
            }else{
                fresh=following?VdfRuntimeManager.INSTANCE.playAttached(id,new EntityAttachmentTarget(mc.player,offset,yaw,attachmentPoint,orientation),direction,Map.of(),id.hashCode(),particleMode):VdfRuntimeManager.INSTANCE.play(id,point,direction,Map.of(),id.hashCode());
            }
            if(replaySeconds>0){fresh.tick(replaySeconds);fresh.collapseInterpolation();}if(old!=null)old.stop();previews.put(id,fresh);selected=id;error="";return true;
        }catch(RuntimeException failure){error=failure.getMessage();return false;}
    }
    static boolean usesFlightProfile(dev.archetype.vfx.core.Model.Definition definition){
        return definition!=null&&(ProjectileFlight.enabled(definition)||ArcProjectileFlight.enabled(definition));
    }
    public boolean applyPlacementToSelected(){var old=previews.get(selected);if(old==null)return true;if(old.isFinished()){previews.remove(selected);return true;}return playAt(selected,old.core().effectTimeSeconds());}
    public void toggleRepeat(ResourceLocation id){if(id==null)return;if(!repeats.remove(id)){repeats.add(id);if(!isRunning(id)&&!play(id))repeats.remove(id);}}
    public void stopAll(){VdfRuntimeManager.INSTANCE.stopAll();error="";}
    public void tick(){for(var id:repeats)if(!isRunning(id))play(id);}
    public void onWorldUnload(){previews.clear();repeats.clear();error="";}
}
