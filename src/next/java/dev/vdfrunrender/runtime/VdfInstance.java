package dev.vdfrunrender.runtime;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.wake.AerodynamicMailbox;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.QuadricProfileMath;
import dev.archetype.vfx.core.wake.ShockRegime;
import dev.archetype.vfx.core.wake.TrajectoryHistory;
import dev.vdfrunrender.render.AerodynamicVfxRenderer;
import dev.vdfrunrender.render.GeometryExtractor;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import java.util.*;
/** One owner, one Core simulation, reusable component/particle/trail frames. */
public final class VdfInstance {
    private final Definition definition; private final CoreEffectInstance core; public final EffectPose pose;
    private final Vec3 placementOrigin;private final float placementYaw;
    private final AttachmentMotion attachment;
    private final java.util.UUID collisionOwner;
    public final ParticleFeatures particleFeatures;
    public final WakeSequencePlayback wakePlayback;
    public final AirTunnelPlayback airTunnelPlayback;
    public final GroundCompressionPlayback groundCompressionPlayback;
    public final AerodynamicMailbox aerodynamicMailbox;
    public final TrajectoryHistory trajectoryHistory;
    public final GeometryExtractor.ExtractedGeometry aerodynamicGeometry;
    private final GeometryExtractor geometryExtractor;
    private final String boundAerodynamicComponentId;
    public final dev.archetype.vfx.core.wake.BoundComponentGeometry boundGeometry;
    public final dev.archetype.vfx.core.Model.AerodynamicsSpec resolvedAeroSpec;
    private final double fixedMach;
    final double[] aerodynamicBasisScratch = new double[9];
    public final double visualScaleRadius;
    public final double visualScaleLength;
    public final float visualRimBrightness;
    public final float visualEdgeSharpness;
    public final float visualDecayPower;
    public final int stylePresetOrdinal;
    public final RibbonTrails ribbons;
    public final BeamBinding beamBinding;
    public final PointBeam.Frame pointBeam;
    private final double[] attachmentPoint=new double[3];
    private final double[] wakeSample0=new double[3],wakeSample1=new double[3];
    private final CoreEffectInstance.FrameBuffer wakeScratch0,wakeScratch1,wakeScratchSub;
    private final double[] attachmentPoseScratch=new double[7];
    private final Quaterniond attachmentRotScratch=new Quaterniond();
    private final Vector3d attachmentVecScratch=new Vector3d();
    private final CoreFrameInterpolator.ComponentSample inflowAnchor=new CoreFrameInterpolator.ComponentSample();
    public CoreEffectInstance.FrameBuffer previous,current;
    public ParticleRenderBuffer previousParticles,currentParticles;
    public dev.archetype.vfx.core.MeshFrameBuffer previousMesh,currentMesh;
    public final CoreEffectInstance.ParticleTrailBuffer trails;
    public final CoreFrameInterpolator interpolator; public final CoreFrameInterpolator.ComponentSample sample=new CoreFrameInterpolator.ComponentSample();
    public final ParticleFrameIndex previousParticleIndex,currentParticleIndex;
    private final List<InterpolatedComponent> view=new ArrayList<>(),viewPool=new ArrayList<>();
    private final ParticleComputeLayout computeLayout;
    private final String fluidComponentId;
    private final SphFluidSpec fluidSpec;
    private final List<ParticleForceField> forceFields;
    private boolean presentationReady=true;
    public boolean isPresentationReady(){return presentationReady;}
    public void setPresentationReady(boolean value){presentationReady=value;if(particleFeatures!=null)particleFeatures.visible(value);}
    private boolean stopped,tailPaused; private float viewAlpha=-1; private long revision,viewRevision=-1;
    private long simulationTickCounter = 0L;
    private final long instanceSequence;
    public long instanceSequence(){return instanceSequence;}
    /** Globally unique per constructed instance (managers and public constructors
     *  share {@link #instanceSequence} ranges, so that counter cannot identify an
     *  owner). Allocated once here; render caches compare it by value and retain
     *  nothing else about the instance. */
    private static final java.util.concurrent.atomic.AtomicLong NEXT_RENDER_OWNER =
            new java.util.concurrent.atomic.AtomicLong(1L);
    private final long renderOwnerId;
    public long renderOwnerId(){return renderOwnerId;}
    /** G6-A (bản 5): CUSTOM_MESH payload pin theo (definition, geometryId)
     *  lúc tạo instance — instance KHÔNG đọc lại snapshot sau reload; map
     *  rỗng khi definition không có CUSTOM_MESH nào. Gán qua
     *  pinCustomMeshes(...) sau khi constructor chính chạy (field non-final
     *  nhưng chỉ ghi MỘT lần ngay sau tạo — quyền sở hữu theo instance). */
    private Map<String, dev.vdfrunrender.runtime.CustomMeshResources.CollectedMesh> pinnedCustomMeshes = java.util.Map.of();
    private void pinCustomMeshes(VdfDefinitionRegistry.Snapshot meshSnapshot){
        var pinned=new java.util.HashMap<String,CustomMeshResources.CollectedMesh>();
        for(var geometry:definition.geometries().values()){
            if(!(geometry.spec() instanceof CustomMeshGeometry))continue;
            var mesh=meshSnapshot.customMesh(net.minecraft.resources.ResourceLocation.parse(definition.id()),geometry.id());
            if(mesh==null)throw new IllegalStateException("CUSTOM_MESH resource has never baked successfully: "
                    +definition.id()+" → "+geometry.id());
            pinned.put(geometry.id(),mesh);
        }
        pinnedCustomMeshes=java.util.Collections.unmodifiableMap(pinned);
    }
    /** Truy cập chỉ-đọc payload đã pin của (geometryId) — null nếu không có. */
    public CustomMeshResources.CollectedMesh pinnedCustomMesh(String geometryId){
        return geometryId==null?null:pinnedCustomMeshes.get(geometryId);
    }
    private ProceduralMeshCache owningMeshCache;
    private Map<String, VdfDefinitionRegistry.ProceduralMeshBinding> pinnedProceduralMeshes = java.util.Map.of();
    private void pinProceduralMeshes(VdfDefinitionRegistry.Snapshot meshSnapshot, ProceduralMeshCache cache){
        if (cache == null || meshSnapshot == null) return;
        this.owningMeshCache = cache;
        var toPin = new java.util.LinkedHashMap<String, VdfDefinitionRegistry.ProceduralMeshBinding>();
        var uniqueKeys = new java.util.LinkedHashSet<ProceduralMeshCache.MeshCacheKey>();

        // Pass 1: Validate all procedural geometries before taking any pins
        for (var geomEntry : definition.geometries().entrySet()) {
            var geomSpec = geomEntry.getValue().spec();
            if (geomSpec instanceof MetaballMeshGeometry || geomSpec instanceof SdfMeshGeometry) {
                var binding = meshSnapshot.proceduralMesh(definition.id(), geomEntry.getKey());
                if (binding == null) {
                    throw new IllegalStateException("Procedural mesh resource has never built successfully: "
                            + definition.id() + " → " + geomEntry.getKey());
                }
                if (!binding.cacheKey().geometrySpec().equals(geomSpec)) {
                    throw new IllegalStateException("Procedural mesh geometry mismatch: "
                            + definition.id() + " → " + geomEntry.getKey()
                            + " (authored spec does not match bound cache spec)");
                }
                toPin.put(geomEntry.getKey(), binding);
                uniqueKeys.add(binding.cacheKey());
            }
        }

        // Pass 2: Pin only after all geometries are strictly validated; rollback on any failure
        var pinnedKeys = new java.util.ArrayList<ProceduralMeshCache.MeshCacheKey>();
        try {
            for (var key : uniqueKeys) {
                owningMeshCache.pin(key);
                pinnedKeys.add(key);
            }
            pinnedProceduralMeshes = java.util.Collections.unmodifiableMap(toPin);
        } catch (Throwable t) {
            for (var key : pinnedKeys) {
                try {
                    owningMeshCache.unpin(key);
                } catch (Throwable ignored) {}
            }
            throw t;
        }
    }
    public VdfDefinitionRegistry.ProceduralMeshBinding pinnedProceduralMesh(String geometryId){
        return geometryId == null ? null : pinnedProceduralMeshes.get(geometryId);
    }
    public VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed){
        this(template,position,direction,parameters,seed,null,dev.vdfrunrender.api.ParticleAttachmentMode.FOLLOW_TARGET);
    }
    public VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                       AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode){
        this(template,position,direction,parameters,seed,target,mode,null);
    }
    public VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                       AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam){
        this(template,position,direction,parameters,seed,target,mode,beam,null);
    }
    /** G6-A: pin CUSTOM_MESH payload từ snapshot hiện hành lúc tạo (bản 5 —
     *  ownership theo instance; definition không CUSTOM_MESH nào ⇒ map rỗng).
     *  Lượt phát definition có CUSTOM_MESH mà chưa từng bake hợp lệ bị chặn
     *  TẠI ĐÂY (điểm kiểm policy "chưa từng hợp lệ ⇒ từ chối"). */
    public VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                       AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam,
                       GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler,
                       VdfDefinitionRegistry.Snapshot meshSnapshot){
        this(template,position,direction,parameters,seed,target,mode,beam,groundSurfaceSampler,meshSnapshot,VdfDefinitionRegistry.INSTANCE.proceduralMeshCache(),0L);
    }
    public VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                       AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam,
                       GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler,
                       VdfDefinitionRegistry.Snapshot meshSnapshot,
                       long sequence){
        this(template,position,direction,parameters,seed,target,mode,beam,groundSurfaceSampler,meshSnapshot,VdfDefinitionRegistry.INSTANCE.proceduralMeshCache(),sequence);
    }
    public VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                       AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam,
                       GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler,
                       VdfDefinitionRegistry.Snapshot meshSnapshot,
                       ProceduralMeshCache meshCache){
        this(template,position,direction,parameters,seed,target,mode,beam,groundSurfaceSampler,meshSnapshot,meshCache,0L);
    }
    public VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                       AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam,
                       GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler,
                       VdfDefinitionRegistry.Snapshot meshSnapshot,
                       ProceduralMeshCache meshCache,long sequence){
        this(template,position,direction,parameters,seed,target,mode,beam,groundSurfaceSampler,sequence);
        try{
            pinCustomMeshes(meshSnapshot);
            pinProceduralMeshes(meshSnapshot,meshCache);
        }catch(Throwable t){
            stop();
            throw t;
        }
    }
    VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam,
                GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler){
        this(template,position,direction,parameters,seed,target,mode,beam,groundSurfaceSampler,0L);
    }
    VdfInstance(Definition template,Vec3 position,Vec3 direction,Map<String,Double> parameters,long seed,
                AttachmentTarget target,dev.vdfrunrender.api.ParticleAttachmentMode mode,BeamBinding beam,
                GroundCompressionPlayback.SurfaceSampler groundSurfaceSampler,long sequence){
        this.instanceSequence=sequence;
        this.renderOwnerId=NEXT_RENDER_OWNER.getAndIncrement();
        if(beam!=null&&(target!=null||!PointBeam.enabled(template)))throw new IllegalArgumentException("Independent endpoints require the point_beam profile and no whole-effect attachment");
        pinnedCustomMeshes=java.util.Map.of();
        beamBinding=beam;pointBeam=PointBeam.enabled(template)?new PointBeam.Frame():null;
        var bound=VdfLoader.bind(template,parameters==null?Map.of():parameters);
        definition=ArcProjectileFlight.enabled(bound)?ArcProjectileFlight.freeze(bound):bound;pose=new EffectPose(position,direction);
        placementOrigin=position;placementYaw=(float)Math.toDegrees(Math.atan2(-direction.x,direction.z));
        collisionOwner=target==null?null:target.collisionOwner();
        core=CoreEffectInstance.create(definition,new Model.Vec3(position.x,position.y,position.z),pose,parameters);
        core.setParticleRandomSeed(seed);previous=core.newFrameBuffer();current=core.newFrameBuffer();
        previousParticles=core.newParticleRenderBuffer();currentParticles=core.newParticleRenderBuffer();trails=core.newParticleTrailBuffer();
        // 1 MiB of direct memory for the pair (two 512 KiB buffers), so only allocate it when the
        // definition can actually publish a mesh. Every reader already null-checks both fields:
        // DynamicMeshRenderer (lines 61, 108, 156), RenderBounds (421, 426) and RenderQuality (300).
        if (core.hasMeshes()) {
            previousMesh=core.newMeshFrameBuffer();currentMesh=core.newMeshFrameBuffer();
        }
        interpolator=new CoreFrameInterpolator(Math.max(1,definition.components().size()));
        previousParticleIndex=new ParticleFrameIndex(previousParticles.age.length);currentParticleIndex=new ParticleFrameIndex(currentParticles.age.length);
        wakeScratch0=core.newFrameBuffer();wakeScratch1=core.newFrameBuffer();wakeScratchSub=core.newFrameBuffer();
        particleFeatures=ParticleFeatures.enabled(definition)?new ParticleFeatures(this):null;
        this.boundAerodynamicComponentId = dev.archetype.vfx.core.wake.LegacyAerodynamicsAdapter.resolveBoundComponentId(definition);
        this.resolvedAeroSpec = dev.archetype.vfx.core.wake.LegacyAerodynamicsAdapter.resolveAerodynamics(definition);
        Double machP = definition.defaultParameters().get("mach");
        this.fixedMach = machP != null ? machP.doubleValue() : -1.0;
        var preset = dev.archetype.vfx.core.wake.AerodynamicStylePreset.get(resolvedAeroSpec != null ? resolvedAeroSpec.preset() : "legacy_adaptive");
        this.stylePresetOrdinal = preset.ordinal();
        boolean airTunnel = preset == dev.archetype.vfx.core.wake.AerodynamicStylePreset.AIR_TUNNEL;
        if (airTunnel) {
            if (target != null || beam != null) {
                throw new IllegalArgumentException("Air tunnel presentation requires an unattached straight projectile");
            }
            AirTunnelPlayback.validate(definition);
        }
        if (resolvedAeroSpec != null && resolvedAeroSpec.explicit()) {
            this.visualScaleRadius = resolvedAeroSpec.hasScaleRadiusOverride() ? resolvedAeroSpec.scaleRadius()
                    : preset.scaleRadius();
            this.visualScaleLength = resolvedAeroSpec.hasScaleLengthOverride() ? resolvedAeroSpec.scaleLength()
                    : preset.scaleLength();
            this.visualRimBrightness = resolvedAeroSpec.hasRimBrightnessOverride() ? (float) resolvedAeroSpec.rimBrightness()
                    : preset.rimBrightness();
            this.visualEdgeSharpness = resolvedAeroSpec.hasEdgeSharpnessOverride() ? (float) resolvedAeroSpec.edgeSharpness()
                    : preset.edgeSharpness();
            this.visualDecayPower = preset.decayPower();
        } else {
            if (resolvedAeroSpec != null && resolvedAeroSpec.hasScaleRadiusOverride()) {
                this.visualScaleRadius = resolvedAeroSpec.scaleRadius();
            } else {
                this.visualScaleRadius = definition.defaultParameters().getOrDefault("wake_scale_radius", preset.scaleRadius());
            }

            if (resolvedAeroSpec != null && resolvedAeroSpec.hasScaleLengthOverride()) {
                this.visualScaleLength = resolvedAeroSpec.scaleLength();
            } else {
                this.visualScaleLength = definition.defaultParameters().getOrDefault("wake_scale_length", preset.scaleLength());
            }

            if (resolvedAeroSpec != null && resolvedAeroSpec.hasRimBrightnessOverride()) {
                this.visualRimBrightness = (float) resolvedAeroSpec.rimBrightness();
            } else if (definition.defaultParameters().containsKey("wake_rim_brightness")) {
                this.visualRimBrightness = (float) (double) definition.defaultParameters().get("wake_rim_brightness");
            } else {
                this.visualRimBrightness = preset.rimBrightness();
            }

            if (resolvedAeroSpec != null && resolvedAeroSpec.hasEdgeSharpnessOverride()) {
                this.visualEdgeSharpness = (float) resolvedAeroSpec.edgeSharpness();
            } else if (definition.defaultParameters().containsKey("wake_edge_sharpness")) {
                this.visualEdgeSharpness = (float) (double) definition.defaultParameters().get("wake_edge_sharpness");
            } else {
                this.visualEdgeSharpness = preset.edgeSharpness();
            }

            this.visualDecayPower = preset.decayPower();
        }
        boolean aeroOptIn = resolvedAeroSpec.enabled() && boundAerodynamicComponentId != null && !airTunnel;
        if (aeroOptIn || airTunnel) {
            aerodynamicGeometry = new GeometryExtractor.ExtractedGeometry();
            var extractor = new GeometryExtractor();
            extractor.extractFromDefinition(definition, boundAerodynamicComponentId, aerodynamicGeometry);
            geometryExtractor = aeroOptIn ? extractor : null;
            if (aeroOptIn) {
                boundGeometry = new dev.archetype.vfx.core.wake.BoundComponentGeometry();
                double blunt = (resolvedAeroSpec != null && resolvedAeroSpec.hasBluntnessOverride()) ? resolvedAeroSpec.bluntness() : aerodynamicGeometry.bluntness;
                double angle = (resolvedAeroSpec != null && resolvedAeroSpec.hasConeHalfAngleOverride()) ? Math.toRadians(resolvedAeroSpec.coneHalfAngleDeg()) : aerodynamicGeometry.coneHalfAngleRad;
                boundGeometry.setLocalGeometry(aerodynamicGeometry.baseRadius, blunt, angle);
                double teleportThreshold = definition.defaultParameters().getOrDefault("wake_teleport_threshold", 200.0);
                trajectoryHistory = new TrajectoryHistory(256, teleportThreshold);
                aerodynamicMailbox = new AerodynamicMailbox(32, 64);
            } else {
                boundGeometry = null;
                trajectoryHistory = null;
                aerodynamicMailbox = null;
            }
        } else {
            aerodynamicGeometry = null;
            geometryExtractor = null;
            boundGeometry = null;
            trajectoryHistory = null;
            aerodynamicMailbox = null;
        }
        double baseRb = aerodynamicGeometry != null ? aerodynamicGeometry.baseRadius : 0.1;
        double absDist = (resolvedAeroSpec != null && resolvedAeroSpec.explicit() && resolvedAeroSpec.hasPulseIntervalDistanceOverride())
                ? resolvedAeroSpec.pulseIntervalDistance() : 0.0;
        double bodyFactor = (resolvedAeroSpec != null && resolvedAeroSpec.explicit() && resolvedAeroSpec.hasPulseSpacingBodyFactorOverride())
                ? resolvedAeroSpec.pulseSpacingBodyFactor() : 0.0;
        String presetName = resolvedAeroSpec != null ? resolvedAeroSpec.preset() : "legacy_adaptive";
        double resolvedSpacing = (resolvedAeroSpec != null && resolvedAeroSpec.explicit())
                ? dev.archetype.vfx.core.wake.AerodynamicStylePreset.resolveSpacing(absDist, bodyFactor, baseRb, presetName)
                : definition.defaultParameters().getOrDefault("wake_spacing", definition.defaultParameters().getOrDefault("spacing", 1.0));
        double minRadiusFactor = (bodyFactor > 0.0 ? bodyFactor : preset.pulseSpacingBodyFactor()) * 2.0;

        wakePlayback = (!airTunnel && (WakeSequencePlayback.enabled(definition) || aeroOptIn)) ? new WakeSequencePlayback(
            resolvedSpacing,
            (int) Math.round(definition.defaultParameters().getOrDefault("wake_max_slots", 16.0)),
            definition.defaultParameters().getOrDefault("wake_max_lifetime", 0.5),
            (int) Math.round(definition.defaultParameters().getOrDefault("wake_max_spawns_per_tick", 8.0)),
            definition.defaultParameters().getOrDefault("wake_teleport_threshold", 10.0),
            minRadiusFactor,
            absDist
        ) : null;
        core.startInto(current);core.snapshotParticleRenderInto(currentParticles);core.snapshotParticleTrailsInto(trails);core.snapshotMeshInto(currentMesh);
        core.snapshotInto(previous);core.snapshotParticleRenderInto(previousParticles);if(previousMesh!=null&&currentMesh!=null)previousMesh.copyFrom(currentMesh);
        attachment=target==null?null:new AttachmentMotion(target,mode,position,currentParticles.age.length,pose.basis);
        ribbons=definition.components().values().stream().anyMatch(c->definition.geometries().get(c.geometry()).spec() instanceof RibbonGeometry)?new RibbonTrails(definition):null;
        AirTunnelSpec airTunnelSpec = (resolvedAeroSpec != null && resolvedAeroSpec.airTunnel() != null)
                ? resolvedAeroSpec.airTunnel()
                : AirTunnelSpec.DEFAULT;
        airTunnelPlayback = airTunnel ? new AirTunnelPlayback(definition, position, direction, baseRb, airTunnelSpec) : null;
        boolean groundActive = airTunnelPlayback != null
                && airTunnelSpec.ground().enabled()
                && airTunnelSpec.ground().opacityScale() > 0.0;
        groundCompressionPlayback = groundActive
                ? groundSurfaceSampler == null
                    ? new GroundCompressionPlayback(airTunnelPlayback, seed)
                    : new GroundCompressionPlayback(airTunnelPlayback, seed, groundSurfaceSampler)
                : null;
        List<ParticleForceField> fields = new ArrayList<>();
        // Compatibility diagnostics only. Ordinary particles keep their component's
        // Core analytic/RK4 integrator; these fields never drive a shared GPU batch.
        for (var comp : definition.components().values()) {
            if (comp.emission() != null && comp.emission().particleSimulation() != null) {
                fields.addAll(comp.emission().particleSimulation().forceFields());
            }
        }
        forceFields = List.copyOf(fields);
        computeLayout = new ParticleComputeLayout(Math.max(1, currentParticles.age.length));
        SphFluidSpec fluid = null;
        String fluidId = null;
        for (var comp : definition.components().values()) {
            if (comp.emission() != null && comp.emission().particleSimulation() != null && comp.emission().particleSimulation().fluid() != null) {
                fluid = comp.emission().particleSimulation().fluid();
                fluidId = comp.id();
                break;
            }
            var geom = definition.geometries().get(comp.geometry());
            if (geom != null && geom.spec() instanceof GpuParticleGeometry pg && pg.fluid() != null) {
                fluid = pg.fluid();
                fluidId = comp.id();
                break;
            }
        }
        fluidSpec = fluid;
        fluidComponentId = fluidId;
        prepare();for(int i=0;i<definition.components().size();i++)viewPool.add(new InterpolatedComponent());
        if(ribbons!=null)ribbons.advance(this,0);
    }
    public void tick(double dt){
        if(stopped)return;
        if(attachment!=null&&!attachment.isValid()){stop();return;}
        if(beamBinding!=null&&!beamBinding.beginTick(isPaused())){stop();return;}
        if(isPaused())return;
        if(attachment!=null&&!attachment.beginTick()){stop();return;}
        if(particleFeatures!=null)particleFeatures.childrenTick(dt);
        double tickStart=current.effectTime;
        var swap=previous;previous=current;current=swap;var particles=previousParticles;previousParticles=currentParticles;currentParticles=particles;var meshSwap=previousMesh;previousMesh=currentMesh;currentMesh=meshSwap;
        if(wakePlayback!=null)wakePlayback.beginTick(tickStart,dt);
        // Fluid is integrated by Core before birth/death/trail events, per component.
        // Ordinary particles intentionally retain Core analytic/RK4 ownership even
        // when a GPU backend is available: no blanket integration bypass or batch
        // that merges unrelated emitters' acceleration, drag, fields and lifetime.
        boolean projectileAdvanced=particleFeatures!=null&&particleFeatures.advanceProjectile(dt);
        if(!projectileAdvanced&&core.status()==EffectStatus.COMPLETED)core.advanceParticleSimulation(dt);
        else if(!projectileAdvanced&&core.status()==EffectStatus.RUNNING){
            double remaining=dt,elapsed=0;int boundaries=0;
            while(remaining>1e-12&&core.status()==EffectStatus.RUNNING){
                if(++boundaries>2048)throw new IllegalStateException("Too many projectile phase boundaries");
                double step=Math.min(remaining,core.secondsUntilNextBoundary());
                if(step<=1e-12){core.advance(0);if(core.status()!=EffectStatus.RUNNING)break;step=Math.min(remaining,core.secondsUntilNextBoundary());if(step<=1e-12)throw new IllegalStateException("Projectile clock cannot advance");}
                if(wakePlayback!=null)feedWakeStep(step,elapsed,dt);
                core.advance(step);elapsed+=step;remaining=Math.max(0,dt-elapsed);
            }
            if(core.status()==EffectStatus.COMPLETED&&remaining>0)core.advanceParticleSimulation(remaining);
        }
        core.snapshotInto(current);core.snapshotParticleRenderInto(currentParticles);core.snapshotParticleTrailsInto(trails);core.snapshotMeshInto(currentMesh);
        // G6-D (lỗi 2): capture NGAY trong tick — snapshot gắn với lịch tick,
        // không phụ thuộc số lần render/getter.
        captureGpuParticleRenderState();
        if(attachment!=null){previousParticleIndex.rebuildRenderFrame(previousParticles);attachment.capture(previousParticles,currentParticles,previousParticleIndex);}
        prepare();if(particleFeatures!=null)particleFeatures.step(previousParticles.effectTime,currentParticles.effectTime);if(ribbons!=null)ribbons.advance(this,dt);
        if(wakePlayback!=null){
            wakePlayback.endTick();
        }
        if (aerodynamicMailbox != null) {
            publishAerodynamicSnapshot(dt);
        }
    }
    public static double computeTransverseScale(double sx, double sy, double sz, double dx, double dy, double dz) {
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (lenSq < 1e-12) {
            dz = 1.0;
            dx = 0.0;
            dy = 0.0;
        } else {
            double invLen = 1.0 / Math.sqrt(lenSq);
            dx *= invLen;
            dy *= invLen;
            dz *= invLen;
        }
        double absX = Math.max(1e-4, Math.abs(sx));
        double absY = Math.max(1e-4, Math.abs(sy));
        double absZ = Math.max(1e-4, Math.abs(sz));
        double x2 = absX * absX;
        double y2 = absY * absY;
        double z2 = absZ * absZ;
        double perp4 = y2 * z2 * (dx * dx) + z2 * x2 * (dy * dy) + x2 * y2 * (dz * dz);
        return Math.pow(Math.max(1e-16, perp4), 0.25);
    }
    private void publishAerodynamicSnapshot(double dt) {
        if (aerodynamicMailbox == null) return;
        var writer = aerodynamicMailbox.getWriterBuffer();
        writer.simulationTick = ++simulationTickCounter;
        writer.simulationTime = current.effectTime;
        writer.dt = dt;
        boolean alive = isBoundComponentAlive(current) && (core.status() == EffectStatus.RUNNING);
        writer.projectileAlive = alive;
        writer.active = alive || (wakePlayback != null && wakePlayback.hasActiveTail());

        int boundRow = findBoundOrHeadRow(current);
        double sx = boundRow >= 0 && boundRow < current.count ? current.scaleX[boundRow] : 1.0;
        double sy = boundRow >= 0 && boundRow < current.count ? current.scaleY[boundRow] : 1.0;
        double sz = boundRow >= 0 && boundRow < current.count ? current.scaleZ[boundRow] : 1.0;

        if (boundRow >= 0 && boundRow < current.count && boundGeometry != null) {
            assembleBoundComponentBasis(current, boundRow, 1.0f, aerodynamicBasisScratch);
            boundGeometry.setScale(sx, sy, sz);
            boundGeometry.setOrientationBasis(aerodynamicBasisScratch);
        }

        // Movement & Speed & Mach
        double speed = trajectoryHistory != null && trajectoryHistory.getSampleCount() > 1 ? trajectoryHistory.getHeadSpeed() : 0.0;
        Double soundSpeedParam = definition.defaultParameters().get("sound_speed");
        double defaultSoundSpeed = soundSpeedParam != null ? soundSpeedParam.doubleValue() : 343.0;
        double soundSpeed = resolvedAeroSpec != null ? resolvedAeroSpec.soundSpeedOr(defaultSoundSpeed) : defaultSoundSpeed;
        double mach = fixedMach >= 0.0 ? fixedMach : (soundSpeed > 0 ? (speed / soundSpeed) : 0.0);
        writer.mach = mach;

        if (trajectoryHistory != null && trajectoryHistory.getSampleCount() > 0) {
            writer.shockApexX = trajectoryHistory.getHeadPosX();
            writer.shockApexY = trajectoryHistory.getHeadPosY();
            writer.shockApexZ = trajectoryHistory.getHeadPosZ();
            writer.shockDirX = trajectoryHistory.getHeadDirX();
            writer.shockDirY = trajectoryHistory.getHeadDirY();
            writer.shockDirZ = trajectoryHistory.getHeadDirZ();
        }

        double dx = writer.shockDirX;
        double dy = writer.shockDirY;
        double dz = writer.shockDirZ;
        if (dx * dx + dy * dy + dz * dz < 1e-12 && boundRow >= 0 && boundRow < current.count) {
            dx = current.forwardX[boundRow];
            dy = current.forwardY[boundRow];
            dz = current.forwardZ[boundRow];
        }

        if (boundGeometry != null) {
            writer.baseRadius = boundGeometry.computeEffectiveRadius(dx, dy, dz);
            writer.noseBluntness = boundGeometry.getNoseBluntness();
            writer.coneHalfAngleRad = boundGeometry.getConeHalfAngleRad();
        } else {
            double sPerp = computeTransverseScale(sx, sy, sz, dx, dy, dz);
            double localRb = aerodynamicGeometry != null ? aerodynamicGeometry.baseRadius : 0.1;
            writer.baseRadius = localRb * sPerp;
            writer.noseBluntness = aerodynamicGeometry != null ? aerodynamicGeometry.bluntness : 0.1;
            writer.coneHalfAngleRad = aerodynamicGeometry != null ? aerodynamicGeometry.coneHalfAngleRad : Math.toRadians(15.0);
        }

        if (mach <= 1.0 || !alive) {
            writer.regime = ShockRegime.SUBSONIC;
            writer.shockKappa = 0.0;
            writer.shockEccentricity = 0.0;
            writer.shockDetachmentDelta = 0.0;
            writer.shockWaveAngleBeta = 0.0;
        } else {
            // Strictly classify regime using Core's ShockRegime.classify contract (evaluated against bluntness, cone angle, AoA)
            writer.regime = ShockRegime.classify(mach, writer.noseBluntness, writer.coneHalfAngleRad, writer.angleOfAttackRad);
            if (writer.regime == ShockRegime.DETACHED_BOW) {
                // Detached Bow Shock: Quadric hyperboloid profile from QuadricProfileMath
                double rb = Math.max(1e-3, writer.baseRadius);
                double rn = writer.noseBluntness * rb;
                double thetaMax = ShockRegime.maxAttachedConeAngle(mach);
                double coneExcess = writer.coneHalfAngleRad > thetaMax ? Math.sin(writer.coneHalfAngleRad - thetaMax) : 0.0;
                double aoaEffect = Math.sin(Math.abs(writer.angleOfAttackRad));
                double deflectionExcess = Math.max(coneExcess, aoaEffect);
                // Regularization heuristic for detached bow: ensures effective nose radius is strictly positive,
                // finite and representative even when noseBluntness = 0 (e.g. sharp cone exceeding deflection limit or high AoA)
                double rnEff = Math.max(rn, Math.max(rb * deflectionExcess, 0.05 * rb));
                writer.shockKappa = QuadricProfileMath.billigCurvature(rnEff, mach);
                writer.shockEccentricity = QuadricProfileMath.hyperbolicEccentricity(mach);
                // Billig empirical standoff distance: Delta / Rn = 0.143 * exp(3.24 / M^2)
                writer.shockDetachmentDelta = 0.143 * rnEff * Math.exp(3.24 / Math.max(1.01, mach * mach));
                writer.shockWaveAngleBeta = Math.asin(1.0 / mach);
            } else {
                // Attached Conical Shock: Sharp apex (kappa = 0, delta = 0, eccentricity = 0)
                writer.shockDetachmentDelta = 0.0;
                writer.shockKappa = 0.0;
                writer.shockEccentricity = 0.0;
                double mu = Math.asin(1.0 / mach);
                // Conservative procedural VFX heuristic envelope (not Taylor-Maccoll ODE)
                writer.shockWaveAngleBeta = Math.max(mu, writer.coneHalfAngleRad * 1.2);
            }
        }

        // Sheath extraction: only when alive and supersonic
        if (trajectoryHistory != null && alive && mach > 1.0) {
            writer.captureSheath(trajectoryHistory, writer.baseRadius, writer.mach);
        } else {
            writer.targetSheathLength = 0.0;
            writer.sheathPolyline.clear();
        }

        // Capture pulses from wake coordinator
        if (wakePlayback != null && wakePlayback.coordinator() != null) {
            writer.capturePulses(wakePlayback.coordinator());
        }

        writer.visualScaleRadius = this.visualScaleRadius;
        writer.visualScaleLength = this.visualScaleLength;
        writer.visualRimBrightness = this.visualRimBrightness;
        writer.visualEdgeSharpness = this.visualEdgeSharpness;
        writer.visualDecayPower = this.visualDecayPower;
        writer.stylePresetOrdinal = this.stylePresetOrdinal;

        aerodynamicMailbox.publish();
    }
    private void feedWakeStep(double step,double elapsed,double dt){
        if(wakePlayback==null||step<=1e-12)return;
        double tStart=core.effectTimeSeconds();
        core.sampleCurrentPhaseInto(tStart,wakeScratch0);
        int headRow=findBoundOrHeadRow(wakeScratch0);
        if(headRow<0||wakeScratch0.states[headRow]!=ComponentStatus.ACTIVE||wakeScratch0.emitted[headRow]<=0)return;
        double prevX=wakeScratch0.x[headRow],prevY=wakeScratch0.y[headRow],prevZ=wakeScratch0.z[headRow];
        if(attachment!=null){transformAttachmentPoint(prevX,prevY,prevZ,elapsed/dt,wakeSample0);prevX=wakeSample0[0];prevY=wakeSample0[1];prevZ=wakeSample0[2];}
        core.sampleCurrentPhaseInto(tStart+step,wakeScratch1);
        int endRow=findBoundOrHeadRow(wakeScratch1);
        if(endRow<0)return;
        double endX=wakeScratch1.x[endRow],endY=wakeScratch1.y[endRow],endZ=wakeScratch1.z[endRow];
        if(attachment!=null){transformAttachmentPoint(endX,endY,endZ,(elapsed+step)/dt,wakeSample1);endX=wakeSample1[0];endY=wakeSample1[1];endZ=wakeSample1[2];}
        String headId=wakeScratch0.ids[headRow];
        var comp=definition.components().get(headId);
        var path=comp!=null&&comp.path()!=null?definition.paths().get(comp.path()):null;
        boolean curved=(path!=null&&!"LINEAR".equals(path.kind()))||attachment!=null;
        if (trajectoryHistory != null && trajectoryHistory.getSampleCount() > 0) {
            tStart = Math.max(tStart, trajectoryHistory.getHeadTime());
        }
        if(!curved){
            if (trajectoryHistory != null) {
                double segEnd = Math.max(tStart, tStart + step);
                trajectoryHistory.recordSegment(prevX, prevY, prevZ, endX, endY, endZ, tStart, segEnd);
            }
            if (aerodynamicMailbox != null) {
                double sx = endRow >= 0 && endRow < wakeScratch1.count ? wakeScratch1.scaleX[endRow] : 1.0;
                double sy = endRow >= 0 && endRow < wakeScratch1.count ? wakeScratch1.scaleY[endRow] : 1.0;
                double sz = endRow >= 0 && endRow < wakeScratch1.count ? wakeScratch1.scaleZ[endRow] : 1.0;
                double baseRadius;
                double noseBluntness;
                double coneHalfAngleRad;
                if (boundGeometry != null) {
                    assembleBoundComponentBasis(wakeScratch1, endRow, (float)((elapsed + step) / dt), aerodynamicBasisScratch);
                    boundGeometry.setScale(sx, sy, sz);
                    boundGeometry.setOrientationBasis(aerodynamicBasisScratch);
                    baseRadius = boundGeometry.computeEffectiveRadius(endX - prevX, endY - prevY, endZ - prevZ);
                    noseBluntness = boundGeometry.getNoseBluntness();
                    coneHalfAngleRad = boundGeometry.getConeHalfAngleRad();
                } else {
                    double sPerp = computeTransverseScale(sx, sy, sz, endX - prevX, endY - prevY, endZ - prevZ);
                    double localRb = aerodynamicGeometry != null ? aerodynamicGeometry.baseRadius : 0.1;
                    baseRadius = localRb * sPerp;
                    noseBluntness = aerodynamicGeometry != null ? aerodynamicGeometry.bluntness : 0.1;
                    coneHalfAngleRad = aerodynamicGeometry != null ? aerodynamicGeometry.coneHalfAngleRad : Math.toRadians(15.0);
                }
                Double soundSpeedParam = definition.defaultParameters().get("sound_speed");
                double defaultSoundSpeed = soundSpeedParam != null ? soundSpeedParam.doubleValue() : 343.0;
                double soundSpeed = resolvedAeroSpec != null ? resolvedAeroSpec.soundSpeedOr(defaultSoundSpeed) : defaultSoundSpeed;
                double angleOfAttackRad = 0.0;
                wakePlayback.addSegmentWithDynamics(prevX, prevY, prevZ, endX, endY, endZ, tStart, tStart + step,
                        baseRadius, soundSpeed, noseBluntness, coneHalfAngleRad, angleOfAttackRad);
            } else {
                wakePlayback.addSegment(prevX,prevY,prevZ,endX,endY,endZ,tStart,tStart+step);
            }
            return;
        }
        Double wakeSpacingParam = definition.defaultParameters().get("wake_spacing");
        Double spacingParam = wakeSpacingParam != null ? wakeSpacingParam : definition.defaultParameters().get("spacing");
        double spacing = spacingParam != null ? spacingParam.doubleValue() : 1.0;
        double chord=Math.hypot(Math.hypot(endX-prevX,endY-prevY),endZ-prevZ);
        int subSteps=WakeSequencePlayback.computeSubSteps(comp,path,step,spacing,chord,attachment!=null);double prevTime=tStart;
        for(int s=1;s<=subSteps;s++){
            double subFrac=s/(double)subSteps;double curTime=Math.max(prevTime, tStart+step*subFrac);
            double curX,curY,curZ;
            int fRow;
            CoreEffectInstance.FrameBuffer frame;
            if(s==subSteps){
                curX=endX;curY=endY;curZ=endZ;
                fRow=endRow;
                frame=wakeScratch1;
            } else{
                core.sampleCurrentPhaseInto(curTime,wakeScratchSub);
                int curRow=findBoundOrHeadRow(wakeScratchSub);
                if(curRow<0)break;
                curX=wakeScratchSub.x[curRow];curY=wakeScratchSub.y[curRow];curZ=wakeScratchSub.z[curRow];
                if(attachment!=null){transformAttachmentPoint(curX,curY,curZ,(elapsed+step*subFrac)/dt,wakeSample1);curX=wakeSample1[0];curY=wakeSample1[1];curZ=wakeSample1[2];}
                fRow=curRow;
                frame=wakeScratchSub;
            }
            if (trajectoryHistory != null) {
                trajectoryHistory.recordSegment(prevX, prevY, prevZ, curX, curY, curZ, prevTime, curTime);
            }
            if (aerodynamicMailbox != null) {
                double sx = fRow >= 0 && fRow < frame.count ? frame.scaleX[fRow] : 1.0;
                double sy = fRow >= 0 && fRow < frame.count ? frame.scaleY[fRow] : 1.0;
                double sz = fRow >= 0 && fRow < frame.count ? frame.scaleZ[fRow] : 1.0;
                double baseRadius;
                double noseBluntness;
                double coneHalfAngleRad;
                if (boundGeometry != null) {
                    assembleBoundComponentBasis(frame, fRow, (float)((elapsed + step * subFrac) / dt), aerodynamicBasisScratch);
                    boundGeometry.setScale(sx, sy, sz);
                    boundGeometry.setOrientationBasis(aerodynamicBasisScratch);
                    baseRadius = boundGeometry.computeEffectiveRadius(curX - prevX, curY - prevY, curZ - prevZ);
                    noseBluntness = boundGeometry.getNoseBluntness();
                    coneHalfAngleRad = boundGeometry.getConeHalfAngleRad();
                } else {
                    double sPerp = computeTransverseScale(sx, sy, sz, curX - prevX, curY - prevY, curZ - prevZ);
                    double localRb = aerodynamicGeometry != null ? aerodynamicGeometry.baseRadius : 0.1;
                    baseRadius = localRb * sPerp;
                    noseBluntness = aerodynamicGeometry != null ? aerodynamicGeometry.bluntness : 0.1;
                    coneHalfAngleRad = aerodynamicGeometry != null ? aerodynamicGeometry.coneHalfAngleRad : Math.toRadians(15.0);
                }
                Double soundSpeedParam = definition.defaultParameters().get("sound_speed");
                double defaultSoundSpeed = soundSpeedParam != null ? soundSpeedParam.doubleValue() : 343.0;
                double soundSpeed = resolvedAeroSpec != null ? resolvedAeroSpec.soundSpeedOr(defaultSoundSpeed) : defaultSoundSpeed;
                double angleOfAttackRad = 0.0;
                wakePlayback.addSegmentWithDynamics(prevX, prevY, prevZ, curX, curY, curZ, prevTime, curTime,
                        baseRadius, soundSpeed, noseBluntness, coneHalfAngleRad, angleOfAttackRad);
            } else {
                wakePlayback.addSegment(prevX,prevY,prevZ,curX,curY,curZ,prevTime,curTime);
            }
            prevX=curX;prevY=curY;prevZ=curZ;prevTime=curTime;
        }
    }
    private void transformAttachmentPoint(double x,double y,double z,double fraction,double[] out){
        attachment.particlePose(-1,fraction,attachmentPoseScratch);
        attachmentRotScratch.set(attachmentPoseScratch[3],attachmentPoseScratch[4],attachmentPoseScratch[5],attachmentPoseScratch[6]);
        attachmentVecScratch.set(x-placementOrigin.x,y-placementOrigin.y,z-placementOrigin.z);
        attachmentRotScratch.transform(attachmentVecScratch);
        out[0]=placementOrigin.x+attachmentPoseScratch[0]+attachmentVecScratch.x;
        out[1]=placementOrigin.y+attachmentPoseScratch[1]+attachmentVecScratch.y;
        out[2]=placementOrigin.z+attachmentPoseScratch[2]+attachmentVecScratch.z;
    }
    public String getAerodynamicBoundComponentId() {
        return boundAerodynamicComponentId;
    }
    public int findBoundOrHeadRow(CoreEffectInstance.FrameBuffer frame) {
        if (frame == null || frame.count <= 0) return -1;
        if (boundAerodynamicComponentId != null) {
            for (int i = 0; i < frame.count; i++) {
                if (boundAerodynamicComponentId.equals(frame.ids[i])) return i;
            }
            return -1;
        }
        return findHeadRow(frame);
    }
    public boolean isBoundComponentAlive(CoreEffectInstance.FrameBuffer frame) {
        if (frame == null || frame.count <= 0) return false;
        int row = findBoundOrHeadRow(frame);
        if (row < 0 || row >= frame.count) return false;
        return frame.states[row] == ComponentStatus.ACTIVE && frame.emitted[row] > 0;
    }
    public void assembleBoundComponentBasis(CoreEffectInstance.FrameBuffer frame, int row, float fraction, double[] out) {
        if (frame == null || row < 0 || row >= frame.count || out == null || out.length < 9) return;
        var comp = definition.components().get(frame.ids[row]);
        boolean local = comp != null && core.orientationSpace(comp) != dev.archetype.vfx.core.Model.Space.WORLD;
        TransformAssembler.assembleBasis(
                frame.rotationX[row], frame.rotationY[row], frame.rotationZ[row],
                frame.rightX[row], frame.rightY[row], frame.rightZ[row],
                frame.upX[row], frame.upY[row], frame.upZ[row],
                frame.forwardX[row], frame.forwardY[row], frame.forwardZ[row],
                pose.basis, local, out
        );
        transformAttachmentBasis(out, fraction);
    }
    public int findHeadRow(CoreEffectInstance.FrameBuffer frame){
        if(frame.count<=0)return -1;
        var phase=definition.phases().get(frame.phaseId);
        String targetId=phase!=null?phase.completionComponent():null;
        if(targetId!=null)for(int i=0;i<frame.count;i++)if(targetId.equals(frame.ids[i]))return i;
        for(int i=0;i<frame.count;i++)if("head".equals(frame.ids[i]))return i;
        for(int i=0;i<frame.count;i++){var comp=definition.components().get(frame.ids[i]);if(comp!=null&&"CORE".equals(comp.role()))return i;}
        return 0;
    }
    /** Compatibility scratch layout; playback does not dispatch ordinary particles. */
    public ParticleComputeLayout computeLayout() { return computeLayout; }
    /** First fluid component for diagnostics; each component owns a separate Core layout. */
    public FluidComputeLayout fluidLayout() { return fluidComponentId == null ? null : core.fluidComputeLayout(fluidComponentId); }
    public SphFluidSpec fluidSpec() { return fluidSpec; }
    /** Changes whenever the current presentation frame pair is rebuilt. */
    public long presentationRevision() { return revision; }
    public List<ParticleForceField> forceFields() { return forceFields; }
    void prepare(){interpolator.prepare(previous,current);previousParticleIndex.rebuildRenderFrame(previousParticles);currentParticleIndex.rebuildRenderFrame(currentParticles);revision++;}
    public Definition definition(){return core.definition();}
    /** Placement stays independent of the animated component and particle frames. */
    public Vec3 placementOrigin(){return placementOrigin;}
    public float placementYaw(){return placementYaw;}
    public boolean isAttached(){return attachment!=null;}
    AttachmentMotion attachment(){return attachment;}
    public java.util.UUID collisionOwner(){return collisionOwner;}
    public Vec3 placementPosition(float fraction){
        if(beamBinding!=null){beamBinding.prepare(renderFraction(fraction),isPaused());return new Vec3(beamBinding.sx,beamBinding.sy,beamBinding.sz);}
        if(attachment==null)return placementOrigin;
        float t=renderFraction(fraction);return attachment.position(t);
    }
    public void prepareRender(float fraction){
        viewRevision=-1;
        if(attachment!=null)attachment.prepareRender(renderFraction(fraction),isPaused());
        if(beamBinding!=null)beamBinding.prepare(renderFraction(fraction),isPaused());
        if(aerodynamicMailbox!=null)aerodynamicMailbox.poll();
    }
    public void transformAttachmentBasis(double[] basis,float fraction){if(attachment!=null)attachment.transformBasis(basis,componentAttachmentFraction(renderFraction(fraction)));}
    private float componentAttachmentFraction(float fraction){
        // An impact phase has no prior component pose to interpolate. Its world contact
        // uses the frozen hit frame even when older attached particles still interpolate.
        return attachment!=null&&attachment.isFrozen()&&previous.phaseVisit!=current.phaseVisit?1:fraction;
    }
    public Vec3 placementAxisPoint(int axis,double distance,float fraction){
        double[] basis=pose.basis.clone();transformAttachmentBasis(basis,fraction);
        return placementPosition(fraction).add(basis[axis*3]*distance,basis[axis*3+1]*distance,basis[axis*3+2]*distance);
    }
    /** Core frames remain in their original simulation frame; this adds the attachment exactly once. */
    public void sampleComponent(int row,float fraction){
        fraction=renderFraction(fraction);interpolator.sampleInto(row,fraction,sample);
        core.refinePresentationControls(previous,current,row,sample);core.refinePresentationPath(previous,current,row,fraction,sample);
        if(attachment!=null){attachmentPoint[0]=sample.x;attachmentPoint[1]=sample.y;attachmentPoint[2]=sample.z;attachment.transformPosition(attachmentPoint,componentAttachmentFraction(fraction),-1);sample.x=attachmentPoint[0];sample.y=attachmentPoint[1];sample.z=attachmentPoint[2];}
        if(beamBinding!=null&&PointBeam.isPort(sample.id)){
            if(!beamBinding.renderValid)sample.opacity=0;
            else if(PointBeam.SOURCE.equals(sample.id)){sample.x=beamBinding.sx;sample.y=beamBinding.sy;sample.z=beamBinding.sz;}
            else {sample.x=beamBinding.tx;sample.y=beamBinding.ty;sample.z=beamBinding.tz;}
        }
    }
    /** Shared position sampler for the renderer and regression tests; returns the previous identity row. */
    public int sampleParticlePosition(int row,float fraction,double[] out){
        fraction=renderFraction(fraction);var p=previousParticles;var c=currentParticles;
        int before=previousParticleIndex.find(c.componentIds[row],c.spawnIndices[row],c.phaseVisits[row]);
        double t=before<0?1:fraction;
        out[0]=before<0?c.x[row]:p.x[before]+(c.x[row]-p.x[before])*t;
        out[1]=before<0?c.y[row]:p.y[before]+(c.y[row]-p.y[before])*t;
        out[2]=before<0?c.z[row]:p.z[before]+(c.z[row]-p.z[before])*t;
        boolean inflow=OrbEnergy.inflow(definition,c.componentIds[row]);
        if(inflow)for(int anchor=0;anchor<current.count;anchor++)if("head".equals(current.ids[anchor])){
            interpolator.sampleInto(anchor,fraction,inflowAnchor);core.refinePresentationControls(previous,current,anchor,inflowAnchor);core.refinePresentationPath(previous,current,anchor,fraction,inflowAnchor);
            out[0]+=inflowAnchor.x-placementOrigin.x;out[1]+=inflowAnchor.y-placementOrigin.y;out[2]+=inflowAnchor.z-placementOrigin.z;break;
        }
        if(attachment!=null)attachment.transformPosition(out,fraction,inflow?-1:row);
        return before;
    }
    public CoreEffectInstance core(){return core;}
    public void restore(CoreEffectInstance.Checkpoint checkpoint) {
        core.restore(checkpoint);
        core.snapshotInto(current);
        core.snapshotParticleRenderInto(currentParticles);
        core.snapshotParticleTrailsInto(trails);
        core.snapshotMeshInto(currentMesh);
        if(previousMesh!=null&&currentMesh!=null)previousMesh.copyFrom(currentMesh);
        collapseInterpolation();
        revision++;
        // G6-D (lỗi 2): restore đồng bộ render snapshot GPU + origins về
        // mốc checkpoint — prev = curr = playback state tại mốc restore.
        syncGpuRenderStateFromPlayback();
    }
    private final Map<String, dev.archetype.vfx.core.playback.ParticleFieldBuffer> particleFieldBuffers = new HashMap<>();
    public dev.archetype.vfx.core.playback.ParticleFieldBuffer getOrCreateParticleFieldBuffer(String componentId, int numParticles) {
        var existing = particleFieldBuffers.get(componentId);
        if (existing != null) return existing;
        var created = new dev.archetype.vfx.core.playback.ParticleFieldBuffer(numParticles);
        particleFieldBuffers.put(componentId, created);
        return created;
    }
    private final Map<String, dev.archetype.vfx.core.playback.ElectricArcBuffer> electricArcBuffers = new HashMap<>();
    public dev.archetype.vfx.core.playback.ElectricArcBuffer getOrCreateElectricArcBuffer(String componentId) {
        var existing = electricArcBuffers.get(componentId);
        if (existing != null) return existing;
        var created = new dev.archetype.vfx.core.playback.ElectricArcBuffer();
        electricArcBuffers.put(componentId, created);
        return created;
    }
    // G6-D: render snapshot pools (prev/curr) + origins cho GPU_PARTICLE —
    // sao chép THEO TICK (không theo getter — review vòng 1 lỗi 2: cùng lịch
    // tick phải cho cùng snapshot bất kể số lần draw). Copy là cold-path
    // 1 lần/tick ngay sau khi engine bước xong.
    private dev.archetype.vfx.core.GpuParticleBuffer[] gpuPrevPools, gpuCurrPools;
    private double[] gpuPrevOriginX, gpuPrevOriginY, gpuPrevOriginZ;
    private double[] gpuCurrOriginX, gpuCurrOriginY, gpuCurrOriginZ;
    private boolean gpuRenderStateDirty;
    void captureGpuParticleRenderState() {
        var playback = core.gpuParticles();
        if (playback == null || playback.count == 0) { gpuRenderStateDirty = false; return; }
        int n = playback.count;
        if (gpuCurrPools == null || gpuCurrPools.length != n) {
            gpuPrevPools = new dev.archetype.vfx.core.GpuParticleBuffer[n];
            gpuCurrPools = new dev.archetype.vfx.core.GpuParticleBuffer[n];
            for (int i = 0; i < n; i++) {
                gpuPrevPools[i] = new dev.archetype.vfx.core.GpuParticleBuffer(playback.specs[i].capacity());
                gpuCurrPools[i] = new dev.archetype.vfx.core.GpuParticleBuffer(playback.specs[i].capacity());
            }
            gpuPrevOriginX = new double[n]; gpuPrevOriginY = new double[n]; gpuPrevOriginZ = new double[n];
            gpuCurrOriginX = new double[n]; gpuCurrOriginY = new double[n]; gpuCurrOriginZ = new double[n];
        }
        for (int i = 0; i < n; i++) {
            // Swap: curr cũ thành prev mới; copy pool engine vào curr mới.
            var tmp = gpuPrevPools[i];
            gpuPrevPools[i] = gpuCurrPools[i];
            gpuCurrPools[i] = tmp;
            gpuCurrPools[i].copyFrom(playback.pools[i]);
            gpuPrevOriginX[i] = gpuCurrOriginX[i]; gpuPrevOriginY[i] = gpuCurrOriginY[i]; gpuPrevOriginZ[i] = gpuCurrOriginZ[i];
            gpuCurrOriginX[i] = playback.originX[i]; gpuCurrOriginY[i] = playback.originY[i]; gpuCurrOriginZ[i] = playback.originZ[i];
        }
        gpuRenderStateDirty = false;
    }
    /** Restore/collapse đồng bộ CẢ HAI snapshot prev/curr + origins từ
     *  playback Core (review vòng 1 lỗi 2): sau restore, render state phải
     *  phản ánh mốc checkpoint chứ không giữ snapshot frame cũ. */
    private void syncGpuRenderStateFromPlayback() {
        var playback = core.gpuParticles();
        if (playback == null || playback.count == 0) { gpuRenderStateDirty = false; return; }
        int n = playback.count;
        if (gpuCurrPools == null || gpuCurrPools.length != n) {
            // Chưa từng capture (chưa tick) — capture lần đầu: prev = curr.
            captureGpuParticleRenderState();
            if (n > 0 && gpuPrevPools != null) {
                for (int i = 0; i < n; i++) {
                    gpuPrevPools[i].copyFrom(playback.pools[i]);
                    gpuPrevOriginX[i] = gpuCurrOriginX[i]; gpuPrevOriginY[i] = gpuCurrOriginY[i]; gpuPrevOriginZ[i] = gpuCurrOriginZ[i];
                }
            }
            return;
        }
        for (int i = 0; i < n; i++) {
            gpuPrevPools[i].copyFrom(playback.pools[i]);
            gpuCurrPools[i].copyFrom(playback.pools[i]);
            gpuPrevOriginX[i] = playback.originX[i]; gpuPrevOriginY[i] = playback.originY[i]; gpuPrevOriginZ[i] = playback.originZ[i];
            gpuCurrOriginX[i] = playback.originX[i]; gpuCurrOriginY[i] = playback.originY[i]; gpuCurrOriginZ[i] = playback.originZ[i];
        }
        gpuRenderStateDirty = false;
    }
    /** Đọc snapshot render — KHÔNG capture trong getter (lỗi 2): getter thuần
     *  đọc; capture chỉ chạy trong tick/restore/collapse. */
    public dev.archetype.vfx.core.GpuParticleBuffer gpuPrevPool(int i) { return gpuPrevPools != null && i < gpuPrevPools.length ? gpuPrevPools[i] : null; }
    public dev.archetype.vfx.core.GpuParticleBuffer gpuCurrPool(int i) { return gpuCurrPools != null && i < gpuCurrPools.length ? gpuCurrPools[i] : null; }
    public double gpuPrevOriginX(int i) { return gpuPrevOriginX != null && i < gpuPrevOriginX.length ? gpuPrevOriginX[i] : 0; }
    public double gpuPrevOriginY(int i) { return gpuPrevOriginY != null && i < gpuPrevOriginY.length ? gpuPrevOriginY[i] : 0; }
    public double gpuPrevOriginZ(int i) { return gpuPrevOriginZ != null && i < gpuPrevOriginZ.length ? gpuPrevOriginZ[i] : 0; }
    public double gpuCurrOriginX(int i) { return gpuCurrOriginX != null && i < gpuCurrOriginX.length ? gpuCurrOriginX[i] : 0; }
    public double gpuCurrOriginY(int i) { return gpuCurrOriginY != null && i < gpuCurrOriginY.length ? gpuCurrOriginY[i] : 0; }
    public double gpuCurrOriginZ(int i) { return gpuCurrOriginZ != null && i < gpuCurrOriginZ.length ? gpuCurrOriginZ[i] : 0; }
    private void captureIfDirty() { if (gpuRenderStateDirty) captureGpuParticleRenderState(); }
    void markGpuRenderStateDirty() { gpuRenderStateDirty = true; }
    public void collapseInterpolation(){core.snapshotInto(previous);core.snapshotParticleRenderInto(previousParticles);if(previousMesh!=null)core.snapshotMeshInto(previousMesh);if(currentMesh!=null&&previousMesh!=null)previousMesh.copyFrom(currentMesh);if(attachment!=null)attachment.collapse();if(ribbons!=null)ribbons.collapseInterpolation();if(beamBinding!=null)beamBinding.collapse();prepare();
        // G6-D (review vòng 2 việc 3): collapse đồng bộ GPU render snapshot —
        // prev = curr = playback hiện hành (loại trôi nội suy giữa 2 mốc).
        syncGpuRenderStateFromPlayback();}
    public void stop(){
        if(stopped)return;
        stopped=true;
        if(owningMeshCache!=null){
            var uniqueKeys=new java.util.HashSet<ProceduralMeshCache.MeshCacheKey>();
            for(var binding:pinnedProceduralMeshes.values()){
                if(uniqueKeys.add(binding.cacheKey())){
                    owningMeshCache.unpin(binding.cacheKey());
                }
            }
        }
        for (var buf : particleFieldBuffers.values()) buf.clear();
        particleFieldBuffers.clear();
        for (var buf : electricArcBuffers.values()) buf.clear();
        electricArcBuffers.clear();
        if(ribbons!=null)ribbons.clear();
        if(particleFeatures!=null)particleFeatures.stop();
        if(wakePlayback!=null)wakePlayback.clear();
        if(currentMesh!=null)currentMesh.clear();
        if(previousMesh!=null)previousMesh.clear();
        if(aerodynamicMailbox!=null){
            var writer=aerodynamicMailbox.getWriterBuffer();
            writer.projectileAlive=false;
            writer.active=false;
            writer.activePulseCount=0;
            writer.sheathPolyline.clear();
            aerodynamicMailbox.publish();
        }
    }
    public boolean isFinished(){return stopped||core.status()==EffectStatus.FAILED||core.status()==EffectStatus.CANCELLED||core.status()==EffectStatus.STOPPED||core.status()==EffectStatus.COMPLETED&&currentParticles.count==0&&trails.pointCount==0&&(currentMesh==null||currentMesh.isEmpty())&&(ribbons==null||!ribbons.hasTail())&&(particleFeatures==null||!particleFeatures.keepsAlive())&&(wakePlayback==null||!wakePlayback.keepsAlive())&&(airTunnelPlayback==null||!airTunnelPlayback.keepsAlive(current.effectTime))&&(groundCompressionPlayback==null||!groundCompressionPlayback.keepsAlive(current.effectTime))&&!hasLiveGpuParticles();}
    /** G6-D (lỗi 4): GPU tail — hạt GPU còn sống sau khi component kết thúc
     *  giữ effect active cho đến khi pool rỗng (Core sở hữu simulation). */
    public boolean hasLiveGpuParticles(){
        var playback=core.gpuParticles();
        if(playback==null)return false;
        for(int i=0;i<playback.count;i++)if(playback.pools[i].aliveCount>0)return true;
        return false;
    }
    public void updateParameters(Map<String,Double> parameters){
        collapseInterpolation();core.updateParameters(parameters);core.snapshotInto(current);core.snapshotParticleRenderInto(currentParticles);core.snapshotParticleTrailsInto(trails);core.snapshotMeshInto(currentMesh);if(previousMesh!=null&&currentMesh!=null)previousMesh.copyFrom(currentMesh);
        if(attachment!=null)attachment.capture(previousParticles,currentParticles,previousParticleIndex);
        collapseInterpolation();
    }
    public boolean isPaused(){return tailPaused||core.status()==EffectStatus.PAUSED;}
    public void setPaused(boolean value){
        // Core's graph is already completed while particles/ribbons may still be alive.
        if(core.status()==EffectStatus.COMPLETED)tailPaused=value;
        else {tailPaused=false;if(value)core.pauseInto(current);else core.resumeInto(current);}
        if(particleFeatures!=null)particleFeatures.pause(value);
        prepare();
    }
    public float renderFraction(float alpha){return isPaused()?1:Math.clamp(alpha,0,1);}
    public List<InterpolatedComponent> interpolatedComponents(float alpha){
        alpha=renderFraction(alpha);if(viewRevision==revision&&viewAlpha==alpha)return view;
        view.clear();for(int i=0;i<current.count;i++){
            if(current.states[i]!=ComponentStatus.ACTIVE||current.emitted[i]==0)continue;
            sampleComponent(i,alpha);
            var c=viewPool.get(view.size());c.copy(sample);view.add(c);
        }viewRevision=revision;viewAlpha=alpha;return view;
    }
    public static final class InterpolatedComponent {
        private String id;private ComponentStatus status;private double x,y,z,sx,sy,sz,opacity;
        void copy(CoreFrameInterpolator.ComponentSample s){id=s.id;status=s.status;x=s.x;y=s.y;z=s.z;sx=s.scaleX;sy=s.scaleY;sz=s.scaleZ;opacity=s.opacity;}
        public String id(){return id;}public ComponentStatus status(){return status;}public double opacity(){return opacity;}public double scaleX(){return sx;}public double scaleY(){return sy;}public double scaleZ(){return sz;}
        public Vec3 worldPosition(){return new Vec3(x,y,z);}
    }
}

