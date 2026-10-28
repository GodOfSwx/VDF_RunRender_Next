package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import java.util.*;

/** Shader-free adaptation of the old runtime's screen LOD, protected near detail and work budgets.
 * Plans reserve primary shapes before decorative particles, without reordering actual blend draws.
 * All decisions are presentation-only; Core and trail histories are never changed. */
public final class RenderQuality {
    public static final long DEFAULT_VERTICES=1_500_000,DEFAULT_TRANSPARENT=450_000;
    private static final double[] THRESHOLDS={180,90,42},DENSITY={1,.75,.5,.25};
    private boolean enabled=true;
    private long maxVertices=DEFAULT_VERTICES,maxTransparent=DEFAULT_TRANSPARENT,used,transparent;
    private int lodScenes,reducedMeshes,reducedParticles,droppedCommands,droppedParticles;
    private float gpuScale=1;
    /** Review v5-1: the spline count provider OWNED by this quality's backend
     *  (assigned via bindSplineCountProvider); vertices() consults it — no
     *  static slot, no "last renderer wins". */
    private SplineTopologyCountCache.Provider splineCountProvider;
    void bindSplineCountProvider(SplineTopologyCountCache.Provider provider){ this.splineCountProvider=provider; }
    public interface VolumeBatchProvider {
        boolean preparedValid();
        long preparedIssuedVertices();
    }
    private VolumeBatchProvider volumeBatchProvider;
    private boolean volumeBatchAdmitted;
    private long volumeBatchReservedVertices;
    public void bindVolumeBatch(VolumeBatchProvider provider){this.volumeBatchProvider=provider;}
    public boolean volumeBatchAdmitted(){return volumeBatchAdmitted;}
    public long volumeBatchReservedVertices(){return volumeBatchReservedVertices;}
    public interface DistortionPipelineProvider {
        int preparedSubmittedVertices(VdfInstance effect, int row);
    }
    private DistortionPipelineProvider distortionProvider;
    public void bindDistortionPipeline(DistortionPipelineProvider provider){ this.distortionProvider=provider; }
    private final RenderBounds bounds=new RenderBounds();
    private final AirTunnelRenderer airTunnelRenderer=new AirTunnelRenderer();
    private final GroundCompressionRenderer groundCompressionRenderer=new GroundCompressionRenderer();
    private final Map<VdfInstance,Plan> plans=new WeakHashMap<>();
    private final ArrayList<VdfInstance> order=new ArrayList<>();
    private final Comparator<VdfInstance> planOrder=(a,b)->{
        int priority=Integer.compare(b.definition().metadata().priority(),a.definition().metadata().priority());
        return priority!=0?priority:Double.compare(plans.get(a).distance,plans.get(b).distance);
    };
    private static final class Plan {
        final Component[] componentDefinitions;
        int tier=-1;double distance;
        int[] facets=new int[0];boolean[] components=new boolean[0];
        final BitSet particles=new BitSet();long[] particleOrder=new long[0];
        final BitSet particleTrails=new BitSet();
        // G6-D (lỗi 1): mask riêng cho GPU particle — key = emitterIndex*65536+particleIndex;
        // không trộn với ordinary particle rows (currentParticles.count=0 khi chỉ có GPU).
        // Review vòng 2 (việc 4): KHÔNG giữ field effect — strong ref chặn
        // WeakHashMap cleanup; effect truyền qua clear() mỗi lần.
        final BitSet gpuParticles=new BitSet();
        boolean[] gpuAdmitted=new boolean[0];
        int gpuEmitterCount;
        final Map<RibbonTrails.Channel,Boolean> ribbons=new IdentityHashMap<>();
        final ArrayList<String> fluidSurfaces=new ArrayList<>();
        final ArrayList<String> dynamicMeshes=new ArrayList<>();
        boolean wakeAdmitted;int wakeSectors,wakeAdmittedDomes;
        boolean shockAdmitted,sheathAdmitted,pulsesAdmitted;
        boolean airTunnelAdmitted,groundCompressionAdmitted;
        int shockFacets,shockRings,sheathFacets=0,pulseSectors,pulseRings;
        Plan(VdfInstance effect){
            var source=effect.definition().components().values();componentDefinitions=new Component[source.size()];
            int index=0;for(var component:source)componentDefinitions[index++]=component;
        }
        void clear(VdfInstance effect,int rows,int particles,int componentCount){
            if(facets.length<rows){facets=new int[rows];components=new boolean[rows];}
            Arrays.fill(components,false);this.particles.clear();particleTrails.clear();ribbons.clear();fluidSurfaces.clear();
            fluidSurfaces.ensureCapacity(componentCount);
            dynamicMeshes.clear();
            dynamicMeshes.ensureCapacity(componentCount);
            wakeAdmitted=false;wakeSectors=0;wakeAdmittedDomes=0;
            shockAdmitted=false;sheathAdmitted=false;pulsesAdmitted=false;
            airTunnelAdmitted=false;groundCompressionAdmitted=false;
            shockFacets=0;shockRings=0;sheathFacets=0;pulseSectors=0;pulseRings=0;
            gpuParticles.clear();
            var gpuPlayback=effect.core().gpuParticles();
            gpuEmitterCount=gpuPlayback!=null?gpuPlayback.count:0;
            if(gpuAdmitted.length<gpuEmitterCount)gpuAdmitted=new boolean[Math.max(1,gpuEmitterCount)];
            Arrays.fill(gpuAdmitted,false);
            if(particleOrder.length<particles)particleOrder=new long[Math.max(particles,particleOrder.length*2)];
        }
    }
    public record Stats(boolean enabled,int lodScenes,int reducedMeshes,int reducedParticles,int droppedCommands,
                        int droppedParticles,long reservedVertices,long reservedTransparent,long maxVertices,long maxTransparent,float gpuScale){}
    public boolean enabled(){return enabled;}
    public void setEnabled(boolean value){enabled=value;}
    public void budgets(long vertices,long alpha){if(vertices<4096||vertices>8_000_000||alpha<4096||alpha>vertices)throw new IllegalArgumentException("Budgets require 4096 <= transparent <= vertices <= 8000000");maxVertices=vertices;maxTransparent=alpha;}
    public void reset(){plans.clear();order.clear();volumeBatchAdmitted=false;volumeBatchReservedVertices=0;}
    public Stats stats(){return new Stats(enabled,lodScenes,reducedMeshes,reducedParticles,droppedCommands,droppedParticles,used,transparent,maxVertices,maxTransparent,gpuScale);}
    public String describe(){return "VFX quality "+(enabled?"AUTO":"FULL")+": "+stats();}
    public void prepare(List<VdfInstance> effects,Vec3 camera,float fraction,Matrix4f projection,int height,float gpu){
        used=transparent=0;lodScenes=reducedMeshes=reducedParticles=droppedCommands=droppedParticles=0;order.clear();gpuScale=Float.isFinite(gpu)?Math.clamp(gpu,.5F,1):1;
        volumeBatchAdmitted=false;volumeBatchReservedVertices=0;
        try{
        if(!enabled){reserveVolumeBatch(true);return;}
        for(int effectIndex=0;effectIndex<effects.size();effectIndex++){
            var e=effects.get(effectIndex);if(!e.isPresentationReady())continue;
            var plan=plans.get(e);if(plan==null){plan=new Plan(e);plans.put(e,plan);}
            plan.clear(e,e.current.count,e.currentParticles.count,e.definition().components().size());
            bounds.sample(e,e.renderFraction(fraction));plan.distance=bounds.unknown||bounds.empty?0:bounds.distanceSquared(camera.x,camera.y,camera.z);
            double distance=Math.sqrt(plan.distance),pixels;
            if(projection!=null&&height>0&&!bounds.unknown&&!bounds.empty){
                double diameter=Math.max(bounds.maxX-bounds.minX,Math.max(bounds.maxY-bounds.minY,bounds.maxZ-bounds.minZ));
                pixels=diameter*Math.abs(projection.m11())*height/(2*Math.max(.05,distance));
            }else pixels=distance<=16?360:distance<=32?120:distance<=64?60:20;
            pixels*=gpuScale*(effects.size()<=16?1:effects.size()<=32?.86:.68);
            plan.tier=tier(plan.tier,pixels,plan.distance);if(plan.tier>0)lodScenes++;order.add(e);
        }
        // Reuse the comparator; capturing it anew creates garbage even for a single effect.
        order.sort(planOrder);
        boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;
        long primaryDemand=0,primaryAlphaDemand=0;int primaryCount=0,primaryAlphaCount=0;
        for(int effectIndex=0;effectIndex<order.size();effectIndex++)for(int row=0;row<order.get(effectIndex).current.count;row++){
            var e=order.get(effectIndex);
            var d=e.definition();var component=d.components().get(e.current.ids[row]);var shape=d.geometries().get(component.geometry()).spec();
            if((!"CORE".equals(component.role())&&d.metadata().effectKind()!=EffectKind.BEAM)||component.emission().particleSimulation()!=null||shape instanceof RibbonGeometry||shape instanceof dev.archetype.vfx.core.Model.VolumeFieldGeometry||e.current.states[row]!=ComponentStatus.ACTIVE||e.current.emitted[row]==0)continue;
            int authored;
            long cost;
            if(ShockwaveDome.enabled(d)){
                int authoredRings=(int)Math.round(d.defaultParameters().getOrDefault("rings",8.0));
                int authoredSectors=(int)Math.round(d.defaultParameters().getOrDefault("sectors",16.0));
                authored=authoredSectors;
                int sectors=facets(authoredSectors,plans.get(e).tier);
                int rings=Math.max(2,(int)Math.round(authoredRings*((double)sectors/authoredSectors)));
                cost=ShockwaveDome.domeVertices(rings,sectors,wire);
            }else{
                // Ported basic geometries carry their own authored detail; static
                // meshes report 0 and keep a constant cost (L1 fix: cone/annulus/
                // arc/shell previously fell through to authored=0 → facets=0).
                if(shape instanceof dev.archetype.vfx.core.Model.CustomMeshGeometry){
                    // G6-A: count đọc payload PIN theo instance (đúng quy ước
                    // ownership bản 5); wire ×2 (cạnh thật).
                    var pinned=e.pinnedCustomMesh(component.geometry());
                    if(pinned==null)continue; // chưa từng hợp lệ — không vào valid definitions
                    cost=(long)pinned.quadCount()*4*(wire?2:1);
                    primaryDemand+=cost;primaryCount++;if(d.materials().get(component.material()).spec().blend()!=Blend.OPAQUE){primaryAlphaDemand+=cost;primaryAlphaCount++;}
                    continue;
                }
                if(shape instanceof dev.archetype.vfx.core.Model.MetaballMeshGeometry || shape instanceof dev.archetype.vfx.core.Model.SdfMeshGeometry){
                    // G6-E/F: count đọc payload PIN theo instance; FILL: 3N, WIRE: 6N (3 cạnh thực).
                    var pinned=e.pinnedProceduralMesh(component.geometry());
                    if(pinned==null)continue;
                    cost=(long)pinned.payload().triangleCount()*(wire?6L:3L);
                    primaryDemand+=cost;primaryCount++;if(d.materials().get(component.material()).spec().blend()!=Blend.OPAQUE){primaryAlphaDemand+=cost;primaryAlphaCount++;}
                    continue;
                }
                if(shape instanceof dev.archetype.vfx.core.Model.ParticleFieldGeometry field){
                    int stride=ParticleFieldRenderer.strideForTier(plans.get(e).tier);
                    cost=ParticleFieldRenderer.vertexCost(field.numParticles(),stride,wire);
                    primaryDemand+=cost;primaryCount++;if(d.materials().get(component.material()).spec().blend()!=Blend.OPAQUE){primaryAlphaDemand+=cost;primaryAlphaCount++;}
                    continue;
                }
                if(shape instanceof dev.archetype.vfx.core.Model.GpuParticleGeometry){
                    // G6-D (lỗi 1): KHÔNG tính ở component pass — GPU particle
                    // có pass reservation riêng theo aliveCount (per-particle),
                    // không phải fixed quad theo geometry shape.
                    continue;
                }
                if(shape instanceof dev.archetype.vfx.core.Model.ElectricArcFieldGeometry arc){
                    // G6-C: dual-pass Core+Glow ⇒ 8 đỉnh/quad-slot (16 wire);
                    // stride LOD theo tier như ParticleField (Junction Pinning).
                    int stride=ParticleFieldRenderer.strideForTier(plans.get(e).tier);
                    cost=ElectricArcFieldRenderer.vertexCost(arc.arcCount(),arc.segments(),stride,wire);
                    primaryDemand+=cost;primaryCount++;if(d.materials().get(component.material()).spec().blend()!=Blend.OPAQUE){primaryAlphaDemand+=cost;primaryAlphaCount++;}
                    continue;
                }
                if(shape instanceof dev.archetype.vfx.core.Model.DistortionWaveGeometry){
                    // G6-G Phase 2: Exact reservation based on prepared clipped vertices
                    cost = distortionProvider != null ? distortionProvider.preparedSubmittedVertices(e, row) : 0L;
                    primaryDemand += cost; primaryCount++; primaryAlphaDemand += cost; primaryAlphaCount++;
                    continue;
                }
                authored = BasicGeometryTopology.authoredDetail(shape);
                cost = vertices(splineCountProvider, shape, facets(authored, plans.get(e).tier), FlameBillboard.enabled(d)&&d.materials().get(component.material()).spec().texture()!=null, wire);
            }
            primaryDemand+=cost;primaryCount++;if(d.materials().get(component.material()).spec().blend()!=Blend.OPAQUE){primaryAlphaDemand+=cost;primaryAlphaCount++;}
        }
        long primaryShare=primaryDemand>maxVertices?maxVertices/Math.max(1,primaryCount):Long.MAX_VALUE;
        long alphaShare=primaryAlphaDemand>maxTransparent?maxTransparent/Math.max(1,primaryAlphaCount):Long.MAX_VALUE;
        // Protect every effect's authored primary shape before any decorative particles consume room.
        for(int priority=0;priority<2;priority++)for(int effectIndex=0;effectIndex<order.size();effectIndex++){
            var e=order.get(effectIndex);
            var plan=plans.get(e);var d=e.definition();float alpha=e.renderFraction(fraction);
            for(int row=0;row<e.current.count;row++){
                var component=d.components().get(e.current.ids[row]);boolean primary="CORE".equals(component.role())||d.metadata().effectKind()==EffectKind.BEAM;
                if((primary?0:1)!=priority||component.emission().particleSimulation()!=null||e.current.states[row]!=ComponentStatus.ACTIVE||e.current.emitted[row]==0)continue;
                var shape=d.geometries().get(component.geometry()).spec();if(shape instanceof RibbonGeometry||shape instanceof dev.archetype.vfx.core.Model.VolumeFieldGeometry)continue;
                e.sampleComponent(row,alpha);var s=e.sample;if(s.opacity<=0||s.scaleX==0||s.scaleY==0||s.scaleZ==0)continue;
                int authored;int facets;long cost;boolean translucent=d.materials().get(component.material()).spec().blend()!=Blend.OPAQUE;
                boolean isDome=ShockwaveDome.enabled(d);int authoredRings=isDome?(int)Math.round(d.defaultParameters().getOrDefault("rings",8.0)):0;
                if(isDome){
                    authored=(int)Math.round(d.defaultParameters().getOrDefault("sectors",16.0));
                    facets=facets(authored,plan.tier);
                    int rings=Math.max(2,(int)Math.round(authoredRings*((double)facets/authored)));
                    cost=ShockwaveDome.domeVertices(rings,facets,wire);
                    while((!fits(cost,translucent)||priority==0&&(cost>primaryShare||translucent&&cost>alphaShare))&&facets>6){
                        facets=Math.max(6,facets-2);
                        rings=Math.max(2,(int)Math.round(authoredRings*((double)facets/authored)));
                        cost=ShockwaveDome.domeVertices(rings,facets,wire);
                    }
                    // The backend renders the dome from the detail reported back by facets(...)
                    // (BasicRenderBackend line 274), so the reserved sector count must be stored.
                    plan.facets[row]=facets;
                }else{
                    if(shape instanceof dev.archetype.vfx.core.Model.CustomMeshGeometry){
                        // G6-A: count cố định theo payload pin (không LOD-reduce);
                        // wire ×2. Không đổi facets (plan.facets[row] giữ authored).
                        var pinned=e.pinnedCustomMesh(component.geometry());
                        cost=pinned==null?0:(long)pinned.quadCount()*4*(wire?2:1);
                        plan.facets[row]=BasicGeometryTopology.authoredDetail(shape);
                        if(cost>0&&reserve(cost,translucent))plan.components[row]=true;else droppedCommands++;
                        continue;
                    }
                    if(shape instanceof dev.archetype.vfx.core.Model.MetaballMeshGeometry || shape instanceof dev.archetype.vfx.core.Model.SdfMeshGeometry){
                        // G6-E/F: count cố định theo payload pin (không đổi resolution theo LOD);
                        // wire ×2 (6N vs 3N); all-or-nothing rejection khi thiếu ngân sách.
                        var pinned=e.pinnedProceduralMesh(component.geometry());
                        cost=pinned==null?0:(long)pinned.payload().triangleCount()*(wire?6L:3L);
                        plan.facets[row]=0;
                        if(cost>0&&reserve(cost,translucent))plan.components[row]=true;else droppedCommands++;
                        continue;
                    }
                    if(shape instanceof dev.archetype.vfx.core.Model.ParticleFieldGeometry field){
                        // G6-B: stride LOD thống nhất — plan.facets[row] lưu stride (1, 2, 4)
                        int stride=ParticleFieldRenderer.strideForTier(plan.tier);
                        cost=ParticleFieldRenderer.vertexCost(field.numParticles(),stride,wire);
                        while((!fits(cost,translucent)||priority==0&&(cost>primaryShare||translucent&&cost>alphaShare))&&stride<4){
                            stride=stride==1?2:4;
                            cost=ParticleFieldRenderer.vertexCost(field.numParticles(),stride,wire);
                        }
                        plan.facets[row]=stride;
                        if(reserve(cost,translucent)){plan.components[row]=true;if(stride>1)reducedMeshes++;}else droppedCommands++;
                        continue;
                    }
                    if(shape instanceof dev.archetype.vfx.core.Model.ElectricArcFieldGeometry arc){
                        // G6-C: stride LOD (Junction Pinning); plan.facets[row]
                        // lưu stride; cost dual-pass 8/16 đỉnh mỗi quad-slot.
                        int stride=ParticleFieldRenderer.strideForTier(plan.tier);
                        cost=ElectricArcFieldRenderer.vertexCost(arc.arcCount(),arc.segments(),stride,wire);
                        while((!fits(cost,translucent)||priority==0&&(cost>primaryShare||translucent&&cost>alphaShare))&&stride<4){
                            stride=stride==1?2:4;
                            cost=ElectricArcFieldRenderer.vertexCost(arc.arcCount(),arc.segments(),stride,wire);
                        }
                        plan.facets[row]=stride;
                        if(reserve(cost,translucent)){plan.components[row]=true;if(stride>1)reducedMeshes++;}else droppedCommands++;
                        continue;
                    }
                    if(shape instanceof dev.archetype.vfx.core.Model.DistortionWaveGeometry){
                        // G6-G Phase 2: Exact reservation based on prepared clipped vertices
                        cost = distortionProvider != null ? distortionProvider.preparedSubmittedVertices(e, row) : 0L;
                        plan.facets[row] = 0;
                        if(cost > 0 && reserve(cost, true)){
                            plan.components[row] = true;
                        } else {
                            plan.components[row] = false;
                            droppedCommands++;
                        }
                        continue;
                    }
                    if(shape instanceof dev.archetype.vfx.core.Model.GpuParticleGeometry){
                        // G6-D (lỗi 1): GPU particle có pass riêng theo aliveCount
                        // — KHÔNG reserve tại đây (tránh rác 4 đỉnh/quad).
                        continue;
                    }
                    authored = BasicGeometryTopology.authoredDetail(shape);
                    facets=facets(authored,plan.tier);
                    cost=vertices(splineCountProvider,shape,facets,FlameBillboard.enabled(d)&&d.materials().get(component.material()).spec().texture()!=null,wire);
                    int minDetail=BasicGeometryTopology.minDetail(shape);
                    while((!fits(cost,translucent)||priority==0&&(cost>primaryShare||translucent&&cost>alphaShare))&&facets>minDetail){
                        facets=Math.max(minDetail,facets-2);cost=vertices(splineCountProvider,shape,facets,false,wire);
                    }
                    plan.facets[row]=facets;
                }
                if(reserve(cost,translucent)){plan.components[row]=true;if(facets<authored)reducedMeshes++;}else droppedCommands++;
            }
        }
        for(int effectIndex=0;effectIndex<order.size();effectIndex++){
            var e=order.get(effectIndex);var plan=plans.get(e);var particles=e.currentParticles;
            double time=e.previousParticles.effectTime+(particles.effectTime-e.previousParticles.effectTime)*e.renderFraction(fraction);
            for(int componentIndex=0;componentIndex<plan.componentDefinitions.length;componentIndex++){
                var component=plan.componentDefinitions[componentIndex];
                var simulation=component.emission().particleSimulation();
                if(simulation==null||simulation.fluid()==null||simulation.fluid().surface()==null)continue;
                boolean alive=false;
                for(int row=0;row<particles.count;row++)if(component.id().equals(particles.componentIds[row])
                        &&time+1e-12>=particles.effectTime-particles.age[row]){alive=true;break;}
                if(!alive)continue;
                long triangles=simulation.fluid().surface().maxTriangles();
                long cost=triangles*(wire?6:3);
                boolean alphaPass=e.definition().materials().get(component.material()).spec().blend()!=Blend.OPAQUE;
                if(reserve(cost,alphaPass))plan.fluidSurfaces.add(component.id());else droppedCommands++;
            }
            if(e.currentMesh!=null&&e.currentMesh.count()>0){
                for(int m=0;m<e.currentMesh.count();m++){
                    var entry=e.currentMesh.entry(m);if(entry.activeTriangleCount()==0)continue;
                    var component=e.definition().components().get(entry.componentId());if(component==null)continue;
                    var material=e.definition().materials().get(component.material());if(material==null)continue;
                    boolean alphaPass=material.spec().blend()!=Blend.OPAQUE;
                    long cost=(long)entry.activeTriangleCount()*(wire?6L:3L);
                    if(reserve(cost,alphaPass))plan.dynamicMeshes.add(entry.componentId());else droppedCommands++;
                }
            }
        }
        for(int effectIndex=0;effectIndex<order.size();effectIndex++){var e=order.get(effectIndex);var plan=plans.get(e);if(e.ribbons!=null)for(var channel:e.ribbons.channels()){
            var frame=e.ribbons.frame(channel,e,e.renderFraction(fraction));if(frame.count<2)continue;
            boolean smooth=channel.spec.smooth()&&plan.tier<2;long cost=(long)(frame.count-1)*(smooth?4:1)*4*(wire?2:1);
            if(!fits(cost,true)&&smooth){smooth=false;cost=(long)(frame.count-1)*4*(wire?2:1);}
            if(reserve(cost,true))plan.ribbons.put(channel,smooth);else droppedCommands++;
        }}
        for(int effectIndex=0;effectIndex<order.size();effectIndex++){
            var e=order.get(effectIndex);
            var plan=plans.get(e);var f=e.trails;
            if(e.particleFeatures!=null)for(int row=0;row<f.count;row++){
                int hash=identityHash(f.componentIds[row],f.spawnIndices[row],f.phaseVisits[row],e.core().particleRandomSeed());if(hash/(double)Integer.MAX_VALUE>=DENSITY[plan.tier])continue;
                var frame=e.particleFeatures.trail(row,e.renderFraction(fraction));if(frame.count<2)continue;
                var component=e.definition().components().get(f.componentIds[row]);boolean alpha=e.definition().materials().get(component.material()).spec().blend()!=Blend.OPAQUE;
                if(reserve((long)(frame.count-1)*4*(wire?2:1),alpha))plan.particleTrails.set(row);else droppedCommands++;
            }
            var c=e.currentParticles;float alpha=e.renderFraction(fraction);double time=e.previousParticles.effectTime+(c.effectTime-e.previousParticles.effectTime)*alpha;int eligible=0;long demand=0,alphaDemand=0;
            for(int row=0;row<c.count;row++){
                if(time+1e-12<c.effectTime-c.age[row])continue;
                if(isFluidSurfaceParticle(e,c.componentIds[row]))continue;
                int hash=identityHash(c.componentIds[row],c.spawnIndices[row],c.phaseVisits[row],e.core().particleRandomSeed());
                if(hash/(double)Integer.MAX_VALUE>=DENSITY[plan.tier]){reducedParticles++;continue;}
                plan.particleOrder[eligible++]=((long)hash<<32)|(row&0xffffffffL);
                long cost=particleCost(e,row,plan.tier);demand+=cost;var component=e.definition().components().get(c.componentIds[row]);if(e.definition().materials().get(component.material()).spec().blend()!=Blend.OPAQUE)alphaDemand+=cost;
            }
            if(demand<=maxVertices-used&&alphaDemand<=maxTransparent-transparent){
                used+=demand;transparent+=alphaDemand;for(int i=0;i<eligible;i++)plan.particles.set((int)plan.particleOrder[i]);
            }else{
                // Rank by identity only under actual budget pressure; ordinary frames remain linear.
                Arrays.sort(plan.particleOrder,0,eligible);
                for(int i=0;i<eligible;i++){
                    int row=(int)plan.particleOrder[i];var component=e.definition().components().get(c.componentIds[row]);var material=e.definition().materials().get(component.material()).spec();var shape=e.definition().geometries().get(component.geometry()).spec();
                    long cost=particleCost(e,row,plan.tier);
                    if(reserve(cost,material.blend()!=Blend.OPAQUE))plan.particles.set(row);else droppedParticles++;
                }
            }
        }
        // G6-D (lỗi 1): GPU particle reservation — VÒNG RIÊNG (bypass continue
        // của ordinary pass) — mask/key theo emitterIndex*65536+particleIndex;
        // count = aliveCount của pool render snapshot (KHÔNG dùng
        // currentParticles). Budget thiếu ⇒ per-particle cull theo DENSITY.
        for(int effectIndex=0;effectIndex<order.size();effectIndex++){
            var e=order.get(effectIndex);
            var plan=plans.get(e);
            var playback=e.core().gpuParticles();
            if(playback==null||playback.count==0)continue;
            for(int emitter=0;emitter<playback.count;emitter++){
                var component=e.definition().components().get(playback.componentIds[emitter]);
                boolean alphaBlend=component==null||e.definition().materials().get(component.material()).spec().blend()!=Blend.OPAQUE;
                var pool=e.gpuCurrPool(emitter);
                int alive=pool!=null?pool.aliveCount:0;
                if(alive<=0)continue;
                long gpuDemand=0;
                for(int i=0;i<alive;i++){
                    int hash=identityHash(playback.componentIds[emitter],pool.spawnIndices[i],pool.phaseVisits[i],e.core().particleRandomSeed());
                    if(hash/(double)Integer.MAX_VALUE<DENSITY[plan.tier]){plan.gpuParticles.set(emitter*65536+i);gpuDemand+=wire?8L:4L;}
                    else reducedParticles++;
                }
                if(gpuDemand<=maxVertices-used&&(!alphaBlend||gpuDemand<=maxTransparent-transparent)){
                    used+=gpuDemand;if(alphaBlend)transparent+=gpuDemand;
                    if(plan.gpuAdmitted.length>emitter)plan.gpuAdmitted[emitter]=true;
                }else{
                    // Áp lực ngân sách: từng hạt theo thứ tự đến khi hết chỗ.
                    for(int i=plan.gpuParticles.nextSetBit(emitter*65536);i>=0&&i<(emitter+1)*65536;i=plan.gpuParticles.nextSetBit(i+1)){
                        long cost=wire?8L:4L;
                        if(reserve(cost,alphaBlend)){/* giữ mask */}else{plan.gpuParticles.clear(i);droppedParticles++;}
                    }
                    if(plan.gpuAdmitted.length>emitter)plan.gpuAdmitted[emitter]=true;
                }
            }
        }
        for(int effectIndex=0;effectIndex<order.size();effectIndex++){
            var e=order.get(effectIndex);
            var plan=plans.get(e);
            if(e.airTunnelPlayback!=null){
                double time=e.previous.effectTime+(e.current.effectTime-e.previous.effectTime)*e.renderFraction(fraction);
                long airCost=airTunnelRenderer.vertexCost(e.airTunnelPlayback,time,true,true,28);
                if(reserve(airCost,true))plan.airTunnelAdmitted=true;else droppedCommands++;
                if(e.groundCompressionPlayback!=null){
                    long groundCost=groundCompressionRenderer.vertexCost(e.groundCompressionPlayback, time);
                    if(reserve(groundCost,true))plan.groundCompressionAdmitted=true;else droppedCommands++;
                }
            }else if(e.aerodynamicMailbox!=null){
                var snapshot=e.aerodynamicMailbox.getReaderBuffer();
                if(snapshot!=null&&snapshot.active){
                    boolean flowCut=snapshot.stylePresetOrdinal==dev.archetype.vfx.core.wake.AerodynamicStylePreset.FLOW_CUT.ordinal();
                    boolean hasShock=snapshot.projectileAlive&&snapshot.mach>1.0;
                    if(hasShock){
                        int authoredSectors=16;
                        int currentTier=plan.tier;
                        int sectors=facets(authoredSectors,currentTier);
                        int rings=Math.max(2,(int)Math.round(8.0*((double)sectors/authoredSectors)));
                        // Flow cut shades both head shapes as multi-ring caps, including a cone.
                        boolean isCone=!flowCut&&snapshot.regime==dev.archetype.vfx.core.wake.ShockRegime.ATTACHED_CONICAL;
                        long cost=isCone?(long)sectors*(wire?6L:3L):ShockwaveDome.domeVertices(rings,sectors,wire);
                        while(!fits(cost,true)&&currentTier<3){
                            currentTier++;
                            sectors=facets(authoredSectors,currentTier);
                            rings=Math.max(2,(int)Math.round(8.0*((double)sectors/authoredSectors)));
                            cost=isCone?(long)sectors*(wire?6L:3L):ShockwaveDome.domeVertices(rings,sectors,wire);
                        }
                        if(reserve(cost,true)){
                            plan.shockAdmitted=true;
                            plan.shockFacets=sectors;
                            plan.shockRings=rings;
                            if(sectors<authoredSectors)reducedMeshes++;
                        }else{
                            plan.shockAdmitted=false;
                            plan.shockFacets=0;
                            plan.shockRings=0;
                            droppedCommands++;
                        }
                    }else{
                        plan.shockAdmitted=true;
                    }

                    int sheathPoints=snapshot.sheathPolyline!=null?snapshot.sheathPolyline.getPointCount():0;
                    boolean hasSheath=!flowCut&&sheathPoints>=2;
                    if(hasSheath){
                        int authoredFacets=12;
                        int currentTier=plan.tier;
                        int facets=facets(authoredFacets,currentTier);
                        long cost=(long)(sheathPoints-1)*facets*(wire?12:6);
                        while(!fits(cost,true)&&currentTier<3){
                            currentTier++;
                            facets=facets(authoredFacets,currentTier);
                            cost=(long)(sheathPoints-1)*facets*(wire?12:6);
                        }
                        if(reserve(cost,true)){
                            plan.sheathAdmitted=true;
                            plan.sheathFacets=facets;
                            if(facets<authoredFacets)reducedMeshes++;
                        }else{
                            plan.sheathAdmitted=false;
                            plan.sheathFacets=0;
                            droppedCommands++;
                        }
                    }else{
                        plan.sheathAdmitted=!flowCut;
                    }

                    int pulseCount=snapshot.activePulseCount;
                    if(pulseCount>0){
                        int authoredSectors=16;
                        int currentTier=plan.tier;
                        int sectors=facets(authoredSectors,currentTier);
                        int rings=Math.max(2,(int)Math.round(8.0*((double)sectors/authoredSectors)));
                        long cost=ShockwaveDome.domeVertices(rings,sectors,wire)*(long)pulseCount;
                        while(!fits(cost,true)&&currentTier<3){
                            currentTier++;
                            sectors=facets(authoredSectors,currentTier);
                            rings=Math.max(2,(int)Math.round(8.0*((double)sectors/authoredSectors)));
                            cost=ShockwaveDome.domeVertices(rings,sectors,wire)*(long)pulseCount;
                        }
                        if(reserve(cost,true)){
                            plan.pulsesAdmitted=true;
                            plan.pulseSectors=sectors;
                            plan.pulseRings=rings;
                            if(sectors<authoredSectors)reducedMeshes++;
                        }else{
                            plan.pulsesAdmitted=false;
                            plan.pulseSectors=0;
                            plan.pulseRings=0;
                            droppedCommands++;
                        }
                    }else{
                        plan.pulsesAdmitted=true;
                    }

                    boolean anyActive=hasShock||hasSheath||pulseCount>0;
                    plan.wakeAdmitted=!anyActive||plan.shockAdmitted||plan.sheathAdmitted||plan.pulsesAdmitted;
                }else{
                    plan.shockAdmitted=true;
                    plan.sheathAdmitted=true;
                    plan.pulsesAdmitted=true;
                    plan.wakeAdmitted=true;
                }
            }else if(e.wakePlayback!=null&&e.wakePlayback.hasActiveTail()){
                var d=e.definition();
                int authoredRings=(int)Math.round(d.defaultParameters().getOrDefault("wake_rings",d.defaultParameters().getOrDefault("rings",8.0)));
                int authoredSectors=(int)Math.round(d.defaultParameters().getOrDefault("wake_sectors",d.defaultParameters().getOrDefault("sectors",16.0)));
                int currentTier=plan.tier;
                int sectors=facets(authoredSectors,currentTier);
                int rings=Math.max(2,(int)Math.round(authoredRings*((double)sectors/authoredSectors)));
                int domeCount=e.wakePlayback.getVisibleDomeCount();
                if(domeCount>0){
                    long cost=ShockwaveDome.domeVertices(rings,sectors,wire)*(long)domeCount;
                    while(!fits(cost,true)&&currentTier<3){
                        currentTier++;
                        sectors=facets(authoredSectors,currentTier);
                        rings=Math.max(2,(int)Math.round(authoredRings*((double)sectors/authoredSectors)));
                        cost=ShockwaveDome.domeVertices(rings,sectors,wire)*(long)domeCount;
                    }
                    if(reserve(cost,true)){
                        plan.wakeAdmitted=true;
                        plan.wakeSectors=sectors;
                        plan.wakeAdmittedDomes=domeCount;
                        if(sectors<authoredSectors)reducedMeshes++;
                    }else{
                        plan.wakeAdmitted=false;
                        plan.wakeSectors=0;
                        plan.wakeAdmittedDomes=0;
                        droppedCommands++;
                    }
                }
            }
        }
        reserveVolumeBatch(false);
        }finally{
            // Review v6: no ThreadLocal at all — the provider traveled as a
            // parameter through the planning pass; nothing to restore.
        }
    }
    private void reserveVolumeBatch(boolean bypassSoftBudget){
        if(volumeBatchProvider==null||!volumeBatchProvider.preparedValid())return;
        long cost=volumeBatchProvider.preparedIssuedVertices();
        if(cost<=0||cost>dev.vdfrunrender.render.VolumeSliceBatch.MAX_ISSUED_VERTICES)return;
        boolean reserved;
        if(bypassSoftBudget){
            used+=cost;
            transparent+=cost;
            reserved=true;
        }else reserved=reserve(cost,true);
        if(reserved){volumeBatchAdmitted=true;volumeBatchReservedVertices=cost;}
        else droppedCommands++;
    }
    public boolean aerodynamicShock(VdfInstance e){var p=plans.get(e);return !enabled||p==null||p.shockAdmitted;}
    public boolean airTunnel(VdfInstance e){var p=plans.get(e);return !enabled||p==null||p.airTunnelAdmitted;}
    public boolean groundCompression(VdfInstance e){var p=plans.get(e);return !enabled||p==null||p.groundCompressionAdmitted;}
    public boolean aerodynamicSheath(VdfInstance e){var p=plans.get(e);return !enabled||p==null||p.sheathAdmitted;}
    public boolean aerodynamicPulses(VdfInstance e){var p=plans.get(e);return !enabled||p==null||p.pulsesAdmitted;}
    public int aerodynamicShockSectors(VdfInstance e,int authored){var p=plans.get(e);return enabled&&p!=null&&p.shockFacets>0?p.shockFacets:authored;}
    public int aerodynamicShockRings(VdfInstance e,int authored){var p=plans.get(e);return enabled&&p!=null&&p.shockRings>0?p.shockRings:authored;}
    public int aerodynamicSheathFacets(VdfInstance e,int authored){var p=plans.get(e);return enabled&&p!=null&&p.sheathFacets>0?p.sheathFacets:authored;}
    public int aerodynamicPulseSectors(VdfInstance e,int authored){var p=plans.get(e);return enabled&&p!=null&&p.pulseSectors>0?p.pulseSectors:authored;}
    public int aerodynamicPulseRings(VdfInstance e,int authored){var p=plans.get(e);return enabled&&p!=null&&p.pulseRings>0?p.pulseRings:authored;}
    private static long particleCost(VdfInstance e,int row,int tier){var component=e.definition().components().get(e.currentParticles.componentIds[row]);var material=e.definition().materials().get(component.material()).spec();var shape=e.definition().geometries().get(component.geometry()).spec();return shape instanceof SphereGeometry sphere?vertices(shape,facets(sphere.facets(),tier),false,false):material.surface()!=null&&material.surface().flipbook()!=null?8:4;}
    /** G6-D (lỗi 1): predicate GPU particle theo key riêng emitter*65536+idx —
     *  KHÔNG dùng ordinary rows. */
    boolean gpuParticle(VdfInstance e,int emitter,int idx){var p=plans.get(e);return !enabled||p==null||p.gpuParticles.get(emitter*65536+idx);}
    boolean gpuEmitterAdmitted(VdfInstance e,int emitter){var p=plans.get(e);return !enabled||p==null||(emitter<p.gpuAdmitted.length&&p.gpuAdmitted[emitter]);}
    void release(){order.clear();volumeBatchAdmitted=false;volumeBatchReservedVertices=0;}
    public boolean component(VdfInstance e,int row){var p=plans.get(e);return !enabled||p==null||p.components[row];}
    public int tier(VdfInstance e){var p=plans.get(e);return enabled&&p!=null?Math.max(0,p.tier):0;}
    int facets(VdfInstance e,int row,int authored){var p=plans.get(e);return enabled&&p!=null?p.facets[row]:authored;}
    boolean wake(VdfInstance e){var p=plans.get(e);return !enabled||p==null||p.wakeAdmitted;}
    int wakeFacets(VdfInstance e,int authored){var p=plans.get(e);return enabled&&p!=null?(p.wakeSectors>0?p.wakeSectors:facets(authored,p.tier)):authored;}
    int particleFacets(VdfInstance e,int authored){var p=plans.get(e);return enabled&&p!=null?facets(authored,p.tier):authored;}
    boolean particle(VdfInstance e,int row){var p=plans.get(e);return !enabled||p==null||p.particles.get(row);}
    boolean fluidSurface(VdfInstance e,String componentId){var p=plans.get(e);return !enabled||p==null||p.fluidSurfaces.contains(componentId);}
    public boolean dynamicMesh(VdfInstance e,String componentId){var p=plans.get(e);return !enabled||p==null||p.dynamicMeshes.contains(componentId);}
    private static boolean isFluidSurfaceParticle(VdfInstance effect,String componentId){
        var component=effect.definition().components().get(componentId);var simulation=component.emission().particleSimulation();
        return simulation!=null&&simulation.fluid()!=null&&simulation.fluid().surface()!=null;
    }
    boolean particleTrail(VdfInstance e,int row){var p=plans.get(e);return !enabled||p==null||p.particleTrails.get(row);}
    boolean ribbon(VdfInstance e,RibbonTrails.Channel channel){var p=plans.get(e);return !enabled||p==null||p.ribbons.containsKey(channel);}
    boolean smooth(VdfInstance e,RibbonTrails.Channel channel){var p=plans.get(e);return enabled&&p!=null?Boolean.TRUE.equals(p.ribbons.get(channel)):channel.spec.smooth();}
    boolean fits(long cost,boolean alpha){return cost>=0&&cost<=maxVertices-used&&(!alpha||cost<=maxTransparent-transparent);}
    boolean reserve(long cost,boolean alpha){if(!fits(cost,alpha))return false;used+=cost;if(alpha)transparent+=cost;return true;}
    static int tier(int current,double pixels,double distanceSquared){
        if(!Double.isFinite(pixels)||distanceSquared<=16*16)return 0;
        int target=pixels>=180?0:pixels>=90?1:pixels>=42?2:3;if(current<0)return target;
        int level=current;while(level<target&&pixels<THRESHOLDS[level]*.85)level++;while(level>target&&pixels>THRESHOLDS[level-1]*1.15)level--;return level;
    }
    static int facets(int authored,int tier){if(authored==0||tier==0)return authored;double scale=tier==1?.75:tier==2?.5:.33;return Math.min(authored,Math.max(6,((int)(authored*scale)/2)*2));}
    static long vertices(GeometrySpec shape,int facets,boolean flame,boolean wire){
        // Review v6: standalone overload — no provider, one-shot spline count.
        return vertices(null,shape,facets,flame,wire);
    }
    /** Quality planning path: the provider travels as a PARAMETER (review v6)
     *  from this quality's bound provider — no ThreadLocal, zero allocation. */
    static long vertices(SplineTopologyCountCache.Provider provider,GeometrySpec shape,int facets,boolean flame,boolean wire){
        if(shape instanceof dev.archetype.vfx.core.Model.PyramidGeometry
                || shape instanceof dev.archetype.vfx.core.Model.ConeGeometry
                || shape instanceof dev.archetype.vfx.core.Model.AnnulusGeometry
                || shape instanceof dev.archetype.vfx.core.Model.ArcBladeGeometry
                || shape instanceof dev.archetype.vfx.core.Model.RingShellGeometry
                || shape instanceof dev.archetype.vfx.core.Model.SplineMeshGeometry) {
            // Ported basic geometries share the planning/emission topology contract
            // (L1/L7 fix): detail and counts come from BasicGeometryTopology.
            return BasicGeometryTopology.vertexCount(provider, shape, facets, wire);
        }
        long vertices;
        if(shape instanceof SphereGeometry)vertices=(long)facets*Math.max(3,facets/2)*4;
        else if(shape instanceof DirectionalHullGeometry hull)vertices=(long)(hull.profile().size()+1)*facets*4;
        else if(shape instanceof CubeGeometry)vertices=24;
        else if(flame)vertices=FlameBillboard.COLUMNS*FlameBillboard.ROWS*4;
        else vertices=4;
        return vertices*(wire?2:1);
    }
    static int identityHash(String component,long spawn,long phase,long seed){long x=seed^spawn*0x9e3779b97f4a7c15L^phase*0xc2b2ae3d27d4eb4fL^component.hashCode();x=(x^(x>>>30))*0xbf58476d1ce4e5b9L;x=(x^(x>>>27))*0x94d049bb133111ebL;return (int)((x^(x>>>31))&0x7ffffffe);}
}
