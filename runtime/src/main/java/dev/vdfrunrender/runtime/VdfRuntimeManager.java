package dev.vdfrunrender.runtime;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.VdfRunRenderMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import java.util.*;
/** Index-based owner-thread scene; budget checks occur before allocating a Core pool. */
public final class VdfRuntimeManager {
    public static final VdfRuntimeManager INSTANCE=new VdfRuntimeManager();
    public static final int MAX_EFFECTS=64,MAX_CONFIGURED_PARTICLES=131072;
    private final Set<VdfInstance> externalClocks=Collections.newSetFromMap(new IdentityHashMap<>());
    public void useExternalClock(VdfInstance instance){if(!active.contains(instance))throw new IllegalArgumentException("Effect must belong to this manager");externalClocks.add(instance);}
    private final List<VdfInstance> active=new ArrayList<>();private final List<Runnable> stopListeners=new ArrayList<>();
    private final List<VdfInstance> readOnly=Collections.unmodifiableList(active);
    public static final int MAX_RIBBON_POINTS=65536;
    private final int maxEffects,particleBudget,ribbonBudget;
    private final GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler;
    private long ticks,failures;private String lastFailure="";
    private boolean ticking;private long subEmitterDrops;
    private long nextInstanceSequence=1L;
    private volatile dev.archetype.vfx.core.CoreCompiler.Capabilities capabilitiesOverrideForTest;
    public void setCapabilitiesOverrideForTest(dev.archetype.vfx.core.CoreCompiler.Capabilities override){this.capabilitiesOverrideForTest=override;}
    public dev.archetype.vfx.core.CoreCompiler.Capabilities capabilitiesOverrideForTest(){return capabilitiesOverrideForTest;}
    private ParticleCollisionQuery particleCollisionQuery=ParticleCollisionQuery.NONE;
    private java.util.function.Function<ResourceLocation,Model.Definition> subEmitterResolver=id->VdfDefinitionRegistry.INSTANCE.get(id);
    public void setParticleCollisionQuery(ParticleCollisionQuery query){particleCollisionQuery=Objects.requireNonNull(query);}
    public void setSubEmitterResolver(java.util.function.Function<ResourceLocation,Model.Definition> resolver){subEmitterResolver=Objects.requireNonNull(resolver);}
    public long subEmitterDrops(){return subEmitterDrops;}
    private final ParticleFeatures.Host particleHost=new ParticleFeatures.Host(){
        public ParticleCollisionQuery query(){return particleCollisionQuery;}
        public void dropped(){subEmitterDrops++;}
        public Model.Definition resolve(String route){var id=ResourceLocation.tryParse(route.indexOf(':')>=0?route:"vdfrunrender:"+route);return id==null?null:subEmitterResolver.apply(id);}
        public VdfInstance child(VdfInstance parent,Model.Definition definition,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed,ParticleFeatures.Family family,int depth){
            try{return createNode(definition,origin,direction,parameters,seed,null,dev.vdfrunrender.api.ParticleAttachmentMode.STAY_IN_WORLD,null,family,depth);}
            catch(RuntimeException rejected){subEmitterDrops++;lastFailure="Sub-emitter: "+rejected.getMessage();return null;}
        }
    };
    private VdfRuntimeManager(){this(MAX_EFFECTS,MAX_CONFIGURED_PARTICLES);}
    public VdfRuntimeManager(int maxEffects,int particleBudget){this(maxEffects,particleBudget,MAX_RIBBON_POINTS);}
    public VdfRuntimeManager(int maxEffects,int particleBudget,int ribbonBudget){this(maxEffects,particleBudget,ribbonBudget,null);}
    VdfRuntimeManager(int maxEffects,int particleBudget,int ribbonBudget,GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler){if(maxEffects<1||particleBudget<1||ribbonBudget<1)throw new IllegalArgumentException("Positive scene budgets required");this.maxEffects=maxEffects;this.particleBudget=particleBudget;this.ribbonBudget=ribbonBudget;this.groundSurfaceSampler=groundSurfaceSampler;}
    public VdfInstance play(ResourceLocation id,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed){
        var d=VdfDefinitionRegistry.INSTANCE.get(id);if(d==null)throw new IllegalArgumentException(Objects.requireNonNullElse(VdfDefinitionRegistry.INSTANCE.error(id),"Không tìm thấy VFX: "+id));
        return playDefinition(d,origin,direction,parameters,seed);
    }
    public VdfInstance playDefinition(Model.Definition d,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed){
        return playDefinition(d,origin,direction,parameters,seed,null,dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET);
    }
    public VdfInstance playAttached(ResourceLocation id,AttachmentTarget target,Vec3 direction,Map<String,Double> parameters,long seed,dev.vdfrunrender.api.ParticleAttachmentMode mode){
        var d=VdfDefinitionRegistry.INSTANCE.get(id);if(d==null)throw new IllegalArgumentException(Objects.requireNonNullElse(VdfDefinitionRegistry.INSTANCE.error(id),"Không tìm thấy VFX: "+id));
        var point=java.util.Objects.requireNonNull(target).position();if(point==null)throw new IllegalArgumentException("Attachment target is unavailable");
        return playDefinition(d,point,direction,parameters,seed,target,mode);
    }
    public VdfInstance playMoving(dev.vdfrunrender.api.MovingEffectRequest request){
        var style=VdfDefinitionRegistry.INSTANCE.get(request.effect());if(style==null)throw new IllegalArgumentException("Không tìm thấy mẫu VFX: "+request.effect());
        return playMovingDefinition(style,request);
    }
    public VdfInstance playMovingDefinition(Model.Definition style,dev.vdfrunrender.api.MovingEffectRequest request){
        return playDefinition(MovingEffects.prepare(style,request),request.source(),request.direction(),Map.of(),request.seed());
    }
    public VdfInstance playArcProjectile(dev.vdfrunrender.api.ArcProjectileRequest request){
        var d=VdfDefinitionRegistry.INSTANCE.get(request.effect());if(d==null)throw new IllegalArgumentException("Không tìm thấy VFX: "+request.effect());
        return playArcProjectileDefinition(d,request);
    }
    public VdfInstance playArcProjectileDefinition(Model.Definition d,dev.vdfrunrender.api.ArcProjectileRequest request){
        return playDefinition(d,request.source(),request.direction(),ArcProjectileFlight.parameters(d,request),request.seed());
    }
    public VdfInstance playProjectile(dev.vdfrunrender.api.ProjectileRequest request){
        var d=VdfDefinitionRegistry.INSTANCE.get(request.effect());if(d==null)throw new IllegalArgumentException("Không tìm thấy VFX: "+request.effect());
        return playProjectileDefinition(d,request);
    }
    public VdfInstance playProjectileDefinition(Model.Definition d,dev.vdfrunrender.api.ProjectileRequest request){
        return playDefinition(d,request.source(),request.direction(),ProjectileFlight.parameters(d,request),request.seed());
    }
    public VdfInstance playBetween(dev.vdfrunrender.api.BeamRequest request){
        var d=VdfDefinitionRegistry.INSTANCE.get(request.effect());if(d==null)throw new IllegalArgumentException("Không tìm thấy VFX: "+request.effect());
        return playBetweenDefinition(d,request.source(),request.target(),request.parameters(),request.seed());
    }
    public VdfInstance playBetweenDefinition(Model.Definition d,AttachmentTarget source,AttachmentTarget target,Map<String,Double> parameters,long seed){
        if(!PointBeam.enabled(d))throw new IllegalArgumentException("playBetween requires the point_beam profile");
        var beam=new BeamBinding(source,target);
        return create(d,beam.initialSource(),beam.initialDirection(),parameters,seed,null,dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET,beam);
    }
    public VdfInstance playDefinition(Model.Definition d,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed,AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode){
        return create(d,origin,direction,parameters,seed,target,mode,null);
    }
    private VdfInstance create(Model.Definition d,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed,AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam){
        return createNode(d,origin,direction,parameters,seed,target,mode,beam,new ParticleFeatures.Family(),0);
    }
    private VdfInstance createNode(Model.Definition d,Vec3 origin,Vec3 direction,Map<String,Double> parameters,long seed,AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam,ParticleFeatures.Family family,int depth){
        var bound=VdfLoader.bind(d,parameters==null?Map.of():parameters);
        if(capabilitiesOverrideForTest!=null){
            VdfDefinitionRegistry.validate(bound,VdfDefinitionRegistry.INSTANCE.snapshot(),capabilitiesOverrideForTest);
        }else{
            VdfDefinitionRegistry.validate(bound);
        }
        if(!ticking)for(int i=active.size()-1;i>=0;i--)if(active.get(i).isFinished()){active.get(i).stop();externalClocks.remove(active.get(i));active.remove(i);}
        long used=0,ribbonUsed=0;for(int i=0;i<active.size();i++){used+=capacity(active.get(i).definition());ribbonUsed+=ribbonCapacity(active.get(i).definition());}
        if(active.size()>=maxEffects||used+capacity(bound)>particleBudget||ribbonUsed+ribbonCapacity(bound)>ribbonBudget)throw new IllegalStateException("VFX budget reached");
        long sequence=nextInstanceSequence++;
        var instance=new VdfInstance(d,origin,direction,parameters,seed,target,mode,beam,groundSurfaceSampler,VdfDefinitionRegistry.INSTANCE.snapshot(),sequence);active.add(instance);if(depth>0)externalClocks.add(instance);
        try{if(instance.particleFeatures!=null)instance.particleFeatures.configure(particleHost,family,depth);return instance;}
        catch(RuntimeException invalid){instance.stop();active.remove(instance);externalClocks.remove(instance);throw invalid;}
    }
    private static long ribbonCapacity(Model.Definition d){long total=0;for(var c:d.components().values()){if(d.geometries().get(c.geometry()).spec() instanceof Model.RibbonGeometry r)total+=r.maxPoints();var s=c.emission().particleSimulation();if(s!=null&&s.trail()!=null)total+=(long)s.capacity()*s.trail().maxPoints();}return total;}
    private static long capacity(Model.Definition d){long total=0;for(var c:d.components().values())if(c.emission().particleSimulation()!=null)total+=c.emission().particleSimulation().capacity();return total;}
    public void tick(double delta){ticks++;ticking=true;try{for(int i=active.size()-1;i>=0;i--){var effect=active.get(i);try{if(!effect.isFinished()&&!externalClocks.contains(effect))effect.tick(delta);}catch(RuntimeException error){effect.stop();failures++;lastFailure=error.toString();VdfRunRenderMod.LOGGER.error("VFX simulation failed: {}",effect.definition().id(),error);}if(effect.isFinished()){effect.stop();externalClocks.remove(effect);active.remove(i);}}}finally{ticking=false;}}
    public List<VdfInstance> active(){return readOnly;}
    public int activeCount(){return active.size();}public long tickCount(){return ticks;}public long failureCount(){return failures;}public String lastFailure(){return lastFailure;}
    public void addStopAllListener(Runnable listener){stopListeners.add(listener);}
    public void stopAll(){for(int i=0;i<active.size();i++)active.get(i).stop();active.clear();externalClocks.clear();for(int i=0;i<stopListeners.size();i++)stopListeners.get(i).run();}
    public void reconcile(Set<ResourceLocation> ids){for(int i=active.size()-1;i>=0;i--)if(!ids.contains(ResourceLocation.parse(active.get(i).definition().id()))){active.get(i).stop();externalClocks.remove(active.get(i));active.remove(i);}}
}
