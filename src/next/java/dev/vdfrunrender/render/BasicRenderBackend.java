package dev.vdfrunrender.render;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.vdfrunrender.diagnostics.VfxProfiler;
import dev.vdfrunrender.diagnostics.VfxProfiler.Stage;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;
import java.util.*;
/** Basic colored geometry and CPU-reference particles; uploads stay on the render thread. */
public final class BasicRenderBackend implements RenderBackend {
    private final AirTunnelRenderer airTunnelRenderer=new AirTunnelRenderer();
    private final GroundCompressionRenderer groundCompressionRenderer=new GroundCompressionRenderer();
    private final VfxProfiler profiler;
    private final CountingVertexConsumer countedVertices=new CountingVertexConsumer();
    private boolean profiling;
    private final RenderQuality quality=new RenderQuality();
    private final VolumeRenderPipeline volumePipeline=new VolumeRenderPipeline();
    private long frameVolumeVertices;
    private final BasicGeometryRenderer basicGeometry=new BasicGeometryRenderer();
    private final GpuFrameTimer gpuTimer=new GpuFrameTimer();
    public RenderQuality quality(){return quality;}
    public GpuFrameTimer gpuTimer(){return gpuTimer;}
    /**
     * The initial native capacity of this backend's privately owned VFX buffer source, matching
     * vanilla {@code RenderType.SMALL_BUFFER_SIZE} and the existing fault-probe convention.
     */
    static final int OWNED_BUFFER_CAPACITY=786432;
    /**
     * This backend's privately owned VFX buffer source, created lazily on first request.
     *
     * <p>The backend owns it: {@link #resetWorld()} and {@link #close()} release it, and a later
     * {@link #ownedBuffers()} call after a world reset creates a NEW source. A terminal
     * {@link #close()} never resurrects it. Passing this handle into a {@code render} overload is
     * the only intended production use; the backend never substitutes it for a caller-supplied
     * source and never closes a caller-supplied source.
     */
    private VfxBufferSource ownedBuffers;
    /** Set by {@link #close()}; deliberately NOT cleared by {@link #resetWorld()}. */
    private boolean closed;
    /**
     * Buffer handed out after {@link #close()} so a trailing frame can still draw.
     *
     * <p>Minecraft fires {@code GameShuttingDownEvent} before the last {@code AFTER_LEVEL} stage, so a
     * render callback legitimately arrives once after terminal cleanup. Measured in a real client:
     * "VFX render failed / BasicRenderBackend has been closed" at 20:38:57.583, four milliseconds
     * before "Stopping!" at .587 - the backend was already closed and the frame still asked for its
     * buffers. Throwing there aborts that frame's VFX and logs an error for a shutdown that is
     * working as intended.
     */
    private VfxBufferSource closedBuffers;
    /**
     * Returns this backend's owned VFX buffer source, creating it lazily. The instance is stable
     * across frames until {@link #resetWorld()} or {@link #close()}; callers may pass it back into
     * any {@code render} overload. The backend retains ownership — callers must not close it.
     *
     * <p>After {@link #close()} this returns a small stand-in instead of throwing, because a trailing
     * render callback is normal during shutdown rather than a callers' bug. The stand-in is released
     * when this backend becomes unreachable; a closed backend is not reused for real work.
     */
    public VfxBufferSource ownedBuffers(){
        if(closed){
            if(closedBuffers==null)closedBuffers=new VfxBufferSource(OWNED_BUFFER_CAPACITY);
            return closedBuffers;
        }
        if(ownedBuffers==null)ownedBuffers=new VfxBufferSource(OWNED_BUFFER_CAPACITY);
        return ownedBuffers;
    }
    /** Releases the private owned source if present; never touches a caller-supplied source. */
    private void releaseOwnedBuffers(){
        var owned=ownedBuffers;
        ownedBuffers=null;
        if(owned!=null)owned.close();
        // The post-close stand-in (see ownedBuffers) is released on the next close() or with the
        // backend itself; close() is idempotent so a repeated call reaches this again.
        var spare=closedBuffers;
        closedBuffers=null;
        if(spare!=null)spare.close();
    }
    public void resetWorld(){try{quality.reset();volumePipeline.reset();gpuTimer.resetSession();fluidSurfaces.clear();basicGeometry.clear();splineRenderer.clear();distortionPipeline.clear();visibility.attachSplineRenderer(splineRenderer);visibility.attachDistortionBoundsProvider((b, wave, s, basis, e, row) -> distortionPipeline.boundsInto(b, wave, s, basis, e, row));}finally{releaseOwnedBuffers();}}
    public void close(){try{volumePipeline.close();gpuTimer.close();fluidSurfaces.clear();basicGeometry.clear();splineRenderer.clear();distortionPipeline.clear();quality.bindSplineCountProvider(null);quality.bindDistortionPipeline(null);quality.bindVolumeBatch(null);visibility.attachSplineRenderer(null);visibility.attachDistortionBoundsProvider(null);}finally{closed=true;releaseOwnedBuffers();}}
    public BasicRenderBackend(){this(new VfxProfiler(),null);}
    public BasicRenderBackend(VfxProfiler profiler){this(profiler,null);}
    /**
     * Optional observation seam: {@code cleanupObserver} is called AFTER each real cleanup action
     * of the fixed sequence completed. Production passes {@code null}, which costs no allocation
     * and changes nothing. A non-null observer is test-owned instrumentation used to inject a
     * fault at a real operation boundary; it never replaces a cleanup action.
     */
    BasicRenderBackend(VfxProfiler profiler,RenderCleanupRunner.Observer cleanupObserver){
        this.profiler=Objects.requireNonNull(profiler);
        this.cleanupObserver=cleanupObserver;
        visibility.attachSplineRenderer(splineRenderer);
        visibility.attachDistortionBoundsProvider((b, wave, s, basis, e, row) -> distortionPipeline.boundsInto(b, wave, s, basis, e, row));
        quality.bindSplineCountProvider(splineRenderer.countProvider());
        quality.bindDistortionPipeline((e, row) -> distortionPipeline.preparedSubmittedVertices(e, row));
        quality.bindVolumeBatch(volumePipeline);
    }
    private final RenderCleanupRunner.Observer cleanupObserver;
    /**
     * The fixed cleanup sequence, in its production order. Index order is the contract exercised
     * by the runner tests; do not reorder without updating them.
     */
    private final RenderCleanupRunner.Step cleanupStep=this::runCleanupStep;
    private void runCleanupStep(int index,long start,boolean renderFailed){
        switch(index){
            case 0->clearPassTypes();
            case 1->activeBuffers=null;
            case 2->frameVolumeVertices=Math.max(frameVolumeVertices,volumePipeline.lastIssuedVertices());
            case 3->gpuTimer.endFrame();
            case 4->profiler.finishFrame(countedVertices.vertices()+frameVolumeVertices,renderFailed);
            case 5->profiler.end(Stage.RENDER,start);
            case 6->countedVertices.release();
            case 7->visibility.release();
            case 8->quality.release();
            case 9->volumePipeline.finishFrame();
            case 10->profiling=false;
            default->throw new IllegalStateException("Unknown cleanup step "+index);
        }
    }
    public VfxProfiler profiler(){return profiler;}
    private final DistortionRenderPipeline distortionPipeline=new DistortionRenderPipeline();
    public DistortionRenderPipeline distortionPipeline(){return distortionPipeline;}
    private final RenderVisibility visibility=new RenderVisibility();
    public RenderVisibility visibility(){return visibility;}
    private final double[] matrix=new double[9],cameraBasis=new double[9];private final Vector3f axis=new Vector3f();
    private final Map<VdfInstance,EffectMaterials> materials=new WeakHashMap<>();
    private final Map<VdfInstance,FluidSurfaceSet> fluidSurfaces=new WeakHashMap<>();
    // Pass-dedup: fastutil open-addressed membership (O(1), no per-node/iterator allocation) plus
    // a reusable insertion-ordered list that is actually flushed. Both are cleared at the same
    // pass/frame lifecycle points as the previous LinkedHashSet.
    private final it.unimi.dsi.fastutil.objects.ObjectOpenHashSet<RenderType> passTypeSet=new it.unimi.dsi.fastutil.objects.ObjectOpenHashSet<>();
    private final ArrayList<RenderType> passTypes=new ArrayList<>();
    private RenderType lastType;
    private long resourceRevision=-1;
    private final Map<net.minecraft.resources.ResourceLocation,TextureResources.ImageInfo> textureInfo=new HashMap<>();
    private final FlameBillboard flames=new FlameBillboard();
    private final RibbonMesh ribbonMesh=new RibbonMesh();
    private final QuadricDomeRenderer domeRenderer=new QuadricDomeRenderer();
    private final DomeMeshCache standaloneDome=new DomeMeshCache(16,32);
    private final DomeMeshCache wakeDome=new DomeMeshCache(16,32);
    private final AerodynamicVfxRenderer aerodynamicRenderer=new AerodynamicVfxRenderer();
    private final DynamicMeshRenderer dynamicMeshRenderer=new DynamicMeshRenderer();
    private final SplineMeshRenderer splineRenderer=new SplineMeshRenderer();
    private final CustomMeshRenderer customMeshRenderer=new CustomMeshRenderer();
    private final ParticleFieldRenderer particleFieldRenderer=new ParticleFieldRenderer();
    private final ElectricArcFieldRenderer electricArcRenderer=new ElectricArcFieldRenderer();
    private final GpuParticleRenderer gpuParticleRenderer=new GpuParticleRenderer();
    private final ProceduralMeshRenderer proceduralMeshRenderer=new ProceduralMeshRenderer();
    /** G6-A: ComponentSampleView adapter cho submit (không copy mảng). */
    private static final class SampleView implements CustomMeshRenderer.ComponentSampleView, ProceduralMeshRenderer.ComponentSampleView {
        double x,y,z,sx,sy,sz;float r,g,b;double opacity;
        void set(dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample s){x=s.x;y=s.y;z=s.z;sx=s.scaleX;sy=s.scaleY;sz=s.scaleZ;r=(float)s.colorR;g=(float)s.colorG;b=(float)s.colorB;opacity=s.opacity;}
        @Override public double x(){return x;}@Override public double y(){return y;}@Override public double z(){return z;}
        @Override public double scaleX(){return sx;}@Override public double scaleY(){return sy;}@Override public double scaleZ(){return sz;}
        @Override public float colorR(){return r;}@Override public float colorG(){return g;}@Override public float colorB(){return b;}
        @Override public double opacity(){return opacity;}
    }
    private final SampleView sampleViewHolder=new SampleView();
    private SampleView sampleView(VdfInstance e,dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample s){sampleViewHolder.set(s);return sampleViewHolder;}
    private MultiBufferSource.BufferSource activeBuffers;
    private final MultiBufferSource meshBufferSource = type -> buffer(activeBuffers, type);
    private final double[] particlePosition=new double[3];
    private final double[] beamPosition=new double[3];
    private final FlipbookFrames.Frame flipbookFrame=new FlipbookFrames.Frame();
    private record MaterialDraw(RenderType type,RenderType surfaceType,boolean textured,FlipbookFrames atlas,int width,int height){}
    private record EffectMaterials(Map<String,MaterialDraw> draws,ParticleMaterialFrames particles){}
    private static final class FluidSurfaceSet {
        final String[] componentIds;
        final SphFluidSpec[] fluids;
        final FluidSurfaceSpec[] specs;
        final int[] capacities;
        final Blend[] blends;
        final FluidSurfacePresentation[] presentations;
        final int count;
        FluidSurfaceSet(VdfInstance effect){
            var components=effect.definition().components().values();
            int surfaceCount=0;
            for(var component:components){var simulation=component.emission().particleSimulation();
                if(simulation!=null&&simulation.fluid()!=null&&simulation.fluid().surface()!=null)surfaceCount++;}
            componentIds=new String[surfaceCount];fluids=new SphFluidSpec[surfaceCount];specs=new FluidSurfaceSpec[surfaceCount];
            capacities=new int[surfaceCount];blends=new Blend[surfaceCount];
            presentations=new FluidSurfacePresentation[surfaceCount];int index=0;
            for(var component:components){var simulation=component.emission().particleSimulation();
                if(simulation==null||simulation.fluid()==null||simulation.fluid().surface()==null)continue;
                componentIds[index]=component.id();fluids[index]=simulation.fluid();
                specs[index]=simulation.fluid().surface();capacities[index]=simulation.capacity();
                blends[index]=effect.definition().materials().get(component.material()).spec().blend();
                index++;}
            count=index;
        }
    }
    private EffectMaterials materials(VdfInstance effect) {
        return materials.computeIfAbsent(effect,e->{var result=new HashMap<String,MaterialDraw>();
            var surfaceMaterials=new HashSet<String>();
            var texturedSolids=new HashSet<String>();
            for(var component:e.definition().components().values()){
                var geometry=e.definition().geometries().get(component.geometry()).spec();
                if(geometry instanceof SphereGeometry||geometry instanceof CubeGeometry||geometry instanceof DirectionalHullGeometry||geometry instanceof ConeGeometry||geometry instanceof dev.archetype.vfx.core.Model.PyramidGeometry)surfaceMaterials.add(component.material());
                // Flat ANNULUS/ARC_BLADE/RING_SHELL read real image dimensions for planar UVs but keep NO_CULL draw.type(), never the sphere CULL surface type.
                if(geometry instanceof SphereGeometry||geometry instanceof CubeGeometry||geometry instanceof DirectionalHullGeometry||geometry instanceof ConeGeometry||geometry instanceof dev.archetype.vfx.core.Model.PyramidGeometry||geometry instanceof AnnulusGeometry||geometry instanceof ArcBladeGeometry||geometry instanceof RingShellGeometry||geometry instanceof SplineMeshGeometry)texturedSolids.add(component.material());
            }
            boolean energy=OrbEnergy.enabled(e.definition());
            for(var material:e.definition().materials().values()) {
                var texture=TextureResources.location(material.spec().texture());
                var surface=material.spec().surface();FlipbookFrames atlas=null;int width=1,height=1;
                if(texture!=null&&texturedSolids.contains(material.id())){var image=TextureResources.cachedInfo(textureInfo,net.minecraft.client.Minecraft.getInstance().getResourceManager(),texture);if(image.problem().isPresent())throw new IllegalStateException(image.problem().get());width=image.width();height=image.height();}
                if(surface!=null&&surface.flipbook()!=null){
                    var image=TextureResources.cachedInfo(textureInfo,net.minecraft.client.Minecraft.getInstance().getResourceManager(),texture);
                    if(image.problem().isPresent())throw new IllegalStateException(image.problem().get());
                    atlas=new FlipbookFrames(surface.flipbook(),image.width(),image.height());
                }
                result.put(material.id(),new MaterialDraw(PlaybackRenderTypes.material(material.spec().blend(),texture),surfaceMaterials.contains(material.id())?(energy&&texture==null?PlaybackRenderTypes.energyColor(material.spec().blend()):PlaybackRenderTypes.sphereMaterial(material.spec().blend(),texture)):null,texture!=null,atlas,width,height));
            }
            return new EffectMaterials(result,new ParticleMaterialFrames(e));
        });
    }
    /** Drops preserved pass state at the same lifecycle points as before; order list keeps capacity. */
    private void clearPassTypes(){passTypeSet.clear();passTypes.clear();lastType=null;}
    private VertexConsumer buffer(MultiBufferSource.BufferSource buffers,RenderType type) {
        if(lastType!=type){if(passTypeSet.add(type))passTypes.add(type);lastType=type;}var out=buffers.getBuffer(type);return profiling?countedVertices.bind(out):out;
    }
    /** G6-A vòng 3 (lỗi 1): cấu trúc nhánh chọn đường render của geometry —
     *  tách để oracle headless kiểm CUSTOM_MESH KHÔNG rơi Unsupported.
     *  BILLBOARD/dome/cloth/rod có đường riêng trước khi tới chọn mesh;
     *  hàm này mô tả đúng nhánh mesh-selection bên trong renderPrepared. */
    enum MeshPath { BASIC, PARAMETRIC, SPLINE, CUSTOM, PARTICLE_FIELD, ELECTRIC_ARC, PROCEDURAL }
    static MeshPath meshPathFor(Model.GeometrySpec geometry) {
        if (geometry instanceof SphereGeometry || geometry instanceof DirectionalHullGeometry
                || geometry instanceof CubeGeometry
                || geometry instanceof dev.archetype.vfx.core.Model.PyramidGeometry
                || geometry instanceof dev.archetype.vfx.core.Model.ConeGeometry) return MeshPath.BASIC;
        if (geometry instanceof AnnulusGeometry || geometry instanceof ArcBladeGeometry
                || geometry instanceof RingShellGeometry) return MeshPath.PARAMETRIC;
        if (geometry instanceof SplineMeshGeometry) return MeshPath.SPLINE;
        if (geometry instanceof CustomMeshGeometry) return MeshPath.CUSTOM;
        if (geometry instanceof dev.archetype.vfx.core.Model.ParticleFieldGeometry) return MeshPath.PARTICLE_FIELD;
        if (geometry instanceof dev.archetype.vfx.core.Model.ElectricArcFieldGeometry) return MeshPath.ELECTRIC_ARC;
        if (geometry instanceof dev.archetype.vfx.core.Model.MetaballMeshGeometry || geometry instanceof dev.archetype.vfx.core.Model.SdfMeshGeometry) return MeshPath.PROCEDURAL;
        throw new IllegalArgumentException("Unsupported basic geometry: " + geometry);
    }

    @Override public void render(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f view){
        render(effects,camera,partial,buffers,view,null,false,null,0);
    }
    @Override public void render(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f view,net.minecraft.client.renderer.culling.Frustum frustum){
        render(effects,camera,partial,buffers,view,frustum,true,null,0);
    }
    @Override public void render(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f view,net.minecraft.client.renderer.culling.Frustum frustum,Matrix4f projection,int height){
        render(effects,camera,partial,buffers,view,frustum,true,projection,height);
    }
    private void render(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f view,net.minecraft.client.renderer.culling.Frustum frustum,boolean select,Matrix4f projection,int height){
        // A trailing AFTER_LEVEL callback arrives after GameShuttingDownEvent has closed this backend.
        // Drawing into released GL objects would be worse than skipping the frame, so the last frame
        // of a session simply does not render VFX.
        if(closed)return;
        profiling=profiler.enabled();long start=profiler.start();boolean failed=true;frameVolumeVertices=0;
        Throwable inFlight=null;
        profiler.beginFrame(effects.size());if(profiling)countedVertices.reset();
        try{renderPrepared(effects,camera,partial,buffers,view,frustum,select,projection,height);failed=false;}
        catch(RuntimeException|Error failure){
            // Latch the in-flight render failure BEFORE the pass drain, so it is available to the
            // cleanup sequence even if the drain body itself throws.
            inFlight=failure;
            // A failed pass may already have queued COMPLETE geometry into the caller's vanilla
            // BufferSource. Flush only the types this pass touched, in order, so that geometry is
            // drawn where it belongs instead of leaking into the next frame as stale overdraw.
            // Prior stages already flushed and cannot be rolled back — this is NOT atomic rollback.
            for(int i=0,count=passTypes.size();i<count;i++){
                try{buffers.endBatch(passTypes.get(i));profiler.flush();}
                catch(RuntimeException|Error secondary){
                    // Never mask the original render failure; cleanup errors are attached and the
                    // remaining tracked types are still attempted.
                    if(secondary!=failure)failure.addSuppressed(secondary);
                }
            }
            // AFTER every tracked-type drain attempt, drop the remaining raw bytes ONLY when the
            // caller supplied OUR OWN VFX source. A borrowed/vanilla source is never cleared: its
            // owner decides what happens to its data.
            VfxBufferSource.discardAfterFailure(buffers,failure);
            throw failure;
        }
        finally{RenderCleanupRunner.run(cleanupStep,cleanupObserver,start,failed,inFlight);}
    }
    private void renderPrepared(List<VdfInstance> effects,Camera camera,float partial,MultiBufferSource.BufferSource buffers,Matrix4f view,net.minecraft.client.renderer.culling.Frustum frustum,boolean select,Matrix4f projection,int height){
        volumePipeline.beginFrame();
        this.activeBuffers=buffers;
        long prepareStart=profiler.start();
        if(profiling)for(int i=0,count=effects.size();i<count;i++){var e=effects.get(i);long points=e.trails.pointCount;if(e.ribbons!=null)for(var channel:e.ribbons.channels())points+=channel.storedPoints();profiler.population(e.currentParticles.count,points);}
        long revision=VdfDefinitionRegistry.INSTANCE.snapshot().revision();
        if(resourceRevision!=revision){materials.clear();fluidSurfaces.clear();basicGeometry.clear();splineRenderer.clear();textureInfo.clear();textureInfo.putAll(VdfDefinitionRegistry.INSTANCE.snapshot().textures());PlaybackRenderTypes.clearTextureCache();resourceRevision=revision;standaloneDome.reset();wakeDome.reset();}
        for(int i=0,count=effects.size();i<count;i++){var effect=effects.get(i);effect.prepareRender(partial);if(effect.pointBeam!=null)PointBeam.sample(effect,effect.renderFraction(partial),effect.pointBeam);}
        // G4: prepare spline and distortion rows ONCE per frame before visibility/quality/bounds
        // read the deformed state (design v3 prepare order).
        distortionPipeline.beginFrame();
        for(int ei=0,effectCount=effects.size();ei<effectCount;ei++){
            var effect=effects.get(ei);
            if(!effect.isPresentationReady())continue;
            float fraction=effect.renderFraction(partial);
            for(int row=0;row<effect.current.count;row++){
                var component=effect.definition().components().get(effect.current.ids[row]);
                var shape=effect.definition().geometries().get(component.geometry()).spec();
                if(shape instanceof SplineMeshGeometry){
                    effect.sampleComponent(row,fraction);
                    splineRenderer.prepare(effect,row,effect.sample);
                } else if(shape instanceof DistortionWaveGeometry){
                    if (projection != null) {
                        effect.sampleComponent(row,fraction);
                        int tier = quality.tier(effect);
                        distortionPipeline.prepare(effect,row,effect.sample,view,projection,camera.getPosition(),fraction,tier);
                    }
                }
            }
        }
        if(select)effects=visibility.select(effects,camera.getPosition(),partial,frustum);
        if(profiling){
            if(select){visibility.feedSelection(profiler);}
            else{int ready=0;for(var e:effects)if(e.isPresentationReady())ready++;profiler.selection(ready,0,0,0,effects.size()-ready);}
        }
        for(int i=0,count=effects.size();i<count;i++){var e=effects.get(i);if(e.isPresentationReady())materials(e);}
        var cameraPosition=camera.getPosition();
        var mainTarget=net.minecraft.client.Minecraft.getInstance().getMainRenderTarget();
        prepareVolumeRows(effects,partial,view,projection,cameraPosition.x,cameraPosition.y,cameraPosition.z,
                mainTarget==null?0:mainTarget.width,mainTarget==null?0:mainTarget.height);
        quality.prepare(effects,camera.getPosition(),partial,projection,height,gpuTimer.qualityScale());
        var rotation=camera.rotation();axis.set(1,0,0).rotate(rotation);cameraBasis[0]=axis.x;cameraBasis[1]=axis.y;cameraBasis[2]=axis.z;
        axis.set(0,1,0).rotate(rotation);cameraBasis[3]=axis.x;cameraBasis[4]=axis.y;cameraBasis[5]=axis.z;
        axis.set(0,0,1).rotate(rotation);cameraBasis[6]=axis.x;cameraBasis[7]=axis.y;cameraBasis[8]=axis.z;
        profiler.end(Stage.PREPARE,prepareStart);long submissionNanos=0,flushNanos=0;
        if(!effects.isEmpty()&&(quality.enabled()||profiling))gpuTimer.beginFrame();
        for(int stage=0;stage<3;stage++){long submitStart=profiler.start();clearPassTypes();int pass=stage==0?Blend.OPAQUE.ordinal():stage==1?Blend.ALPHA.ordinal():Blend.ADDITIVE.ordinal();for(int effect=0;effect<effects.size();effect++){
            var e=effects.get(effect);if(!e.isPresentationReady())continue;float fraction=e.renderFraction(partial);var d=e.definition();var cached=materials(e);var draws=cached.draws();
            for(int row=0;row<e.current.count;row++){
                var component=d.components().get(e.current.ids[row]);if(d.geometries().get(component.geometry()).spec() instanceof RibbonGeometry||d.geometries().get(component.geometry()).spec() instanceof GpuParticleGeometry||d.geometries().get(component.geometry()).spec() instanceof ClothGeometry||d.geometries().get(component.geometry()).spec() instanceof RodGeometry||d.geometries().get(component.geometry()).spec() instanceof DistortionWaveGeometry||d.geometries().get(component.geometry()).spec() instanceof VolumeFieldGeometry||component.emission().particleSimulation()!=null||e.current.states[row]!=ComponentStatus.ACTIVE||e.current.emitted[row]==0)continue;
                var material=d.materials().get(component.material());if(material.spec().blend().ordinal()!=pass)continue;
                if(!quality.component(e,row))continue;
                e.sampleComponent(row,fraction);
                var s=e.sample;if(s.opacity<=0||s.scaleX==0||s.scaleY==0||s.scaleZ==0)continue;
                var geometry=d.geometries().get(component.geometry()).spec();float[] mesh=null;double x=s.scaleX,y=s.scaleY,z=s.scaleZ;
                boolean parametric=geometry instanceof AnnulusGeometry||geometry instanceof ArcBladeGeometry||geometry instanceof RingShellGeometry;
                boolean spline=geometry instanceof SplineMeshGeometry;
                double drawX=s.x,drawY=s.y,drawZ=s.z;
                if(geometry instanceof BillboardGeometry){
                    mesh=BasicMeshes.BILLBOARD;x*=s.geomParam0;
                    if(e.pointBeam!=null&&!PointBeam.isPort(component.id())) {
                        var link=e.pointBeam;if(!link.visible)continue;
                        var eye=camera.getPosition();BeamBillboard.pointBasis(link,eye.x,eye.y,eye.z,matrix);
                        y=link.length;drawX=link.cx;drawY=link.cy;drawZ=link.cz;
                    }
                    else if(BeamBillboard.enabled(d)) {
                        // Beam height is its local +Z length; scale Z and Euler/path/placement orientation stay world-correct.
                        y=s.scaleZ*s.geomParam1;
                        TransformAssembler.into(s,e.pose.basis,e.core().orientationSpace(component)!=Space.WORLD,matrix);e.transformAttachmentBasis(matrix,fraction);
                        var eye=camera.getPosition();
                        beamPosition[0]=drawX;beamPosition[1]=drawY;beamPosition[2]=drawZ;
                        BeamBillboard.place(matrix,eye.x,eye.y,eye.z,y,beamPosition);
                        drawX=beamPosition[0];drawY=beamPosition[1];drawZ=beamPosition[2];
                        // The source pose is the START pivot, shared with the corresponding 3D hull.
                    } else if(component.orientation()!=OrientationMode.FIXED || s.rotationX!=0 || s.rotationY!=0) {
                        y*=s.geomParam1;
                        TransformAssembler.into(s,e.pose.basis,e.core().orientationSpace(component)!=Space.WORLD,matrix);
                        e.transformAttachmentBasis(matrix,fraction);
                    } else {y*=s.geomParam1;billboardBasis(cameraBasis,s.rotationZ,matrix);}
                }
                else {TransformAssembler.into(s,e.pose.basis,e.core().orientationSpace(component)!=Space.WORLD,matrix);e.transformAttachmentBasis(matrix,fraction);
                    // Vòng 4 (lỗi 3): mesh-selection đi qua meshPathFor() —
                    // CÙNG hàm production và oracle test dùng (helper này ĐƯỢC
                    // render gọi, không còn chuỗi instanceof tách rời).
                    switch(meshPathFor(geometry)){
                        case BASIC -> {
                            if(geometry instanceof SphereGeometry sphere){mesh=BasicMeshes.sphere(quality.facets(e,row,sphere.facets()));x*=s.geomParam0;y*=s.geomParam0;z*=s.geomParam0;}
                            else if(geometry instanceof DirectionalHullGeometry hull){mesh=BasicMeshes.directionalHull(hull,quality.facets(e,row,hull.facets()));x*=s.geomParam1;y*=s.geomParam1;z*=s.geomParam0;}
                            else if(geometry instanceof CubeGeometry){mesh=BasicMeshes.CUBE;x*=s.geomParam0;y*=s.geomParam0;z*=s.geomParam0;}
                            else if(geometry instanceof dev.archetype.vfx.core.Model.PyramidGeometry){mesh=BasicMeshes.pyramid();x*=s.geomParam0;y*=s.geomParam1;z*=s.geomParam0;}
                            else {var cone=(dev.archetype.vfx.core.Model.ConeGeometry)geometry;mesh=BasicMeshes.cone(quality.facets(e,row,cone.facets()));x*=s.geomParam0;y*=s.geomParam1;z*=s.geomParam0;}
                        }
                        case PARAMETRIC, SPLINE, CUSTOM, PARTICLE_FIELD, ELECTRIC_ARC, PROCEDURAL -> mesh=null;
                    }}
                boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;
                var draw=draws.get(component.material());boolean texturedCube=draw.textured()&&geometry instanceof CubeGeometry;
                boolean texturedHull=draw.textured()&&geometry instanceof DirectionalHullGeometry;
                boolean texturedCone=draw.textured()&&geometry instanceof ConeGeometry;
                boolean texturedPyramid=draw.textured()&&geometry instanceof dev.archetype.vfx.core.Model.PyramidGeometry;
                boolean texturedAnnulus=draw.textured()&&geometry instanceof AnnulusGeometry;
                boolean texturedArc=draw.textured()&&geometry instanceof ArcBladeGeometry;
                boolean texturedShell=draw.textured()&&geometry instanceof RingShellGeometry;
                var vertices=buffer(buffers,wire?PlaybackRenderTypes.WIRE:geometry instanceof SphereGeometry||texturedCube||texturedHull||texturedCone||texturedPyramid?draw.surfaceType():draw.type());
                long beforeVertices=profiling?countedVertices.vertices():0;
                int energyRole=OrbEnergy.enabled(d)?OrbEnergy.surface(component.id()):0;
                if(energyRole!=0&&geometry instanceof SphereGeometry sphere&&!wire){
                    double time=e.previous.effectTime+(e.current.effectTime-e.previous.effectTime)*fraction;
                    OrbEnergySurface.submit(vertices,TexturedSphereMesh.mesh(quality.facets(e,row,sphere.facets())),matrix,x,y,z,drawX,drawY,drawZ,(float)s.colorR,(float)s.colorG,(float)s.colorB,(float)s.opacity,camera.getPosition(),view,energyRole,time,draw.width(),draw.height());
                }
                else if(draw.textured()&&geometry instanceof SphereGeometry sphere&&!wire){
                    TexturedSphereMesh.submit(vertices,TexturedSphereMesh.mesh(quality.facets(e,row,sphere.facets())),matrix,x,y,z,drawX,drawY,drawZ,(float)s.colorR,(float)s.colorG,(float)s.colorB,(float)s.opacity,camera.getPosition(),view,draw.width(),draw.height());
                }
                else if(texturedCube){
                    TexturedCubeMesh.submit(vertices,s,matrix,camera.getPosition(),view,draw.width(),draw.height(),wire);
                }
                else if(texturedHull){
                    var hull=(DirectionalHullGeometry)geometry;
                    TexturedDirectionalHullMesh.submit(vertices,hull,quality.facets(e,row,hull.facets()),s,matrix,camera.getPosition(),view,draw.width(),draw.height(),wire);
                }
                else if(texturedCone){
                    var cone=(ConeGeometry)geometry;
                    TexturedConeMesh.submit(vertices,quality.facets(e,row,cone.facets()),s,matrix,camera.getPosition(),view,draw.width(),draw.height(),wire);
                }
                else if(texturedPyramid){
                    TexturedPyramidMesh.submit(vertices,s,matrix,camera.getPosition(),view,draw.width(),draw.height(),wire);
                }
                else if(texturedAnnulus){
                    // Flat two-sided annulus: NO_CULL material via draw.type(); wire keeps the color path.
                    basicGeometry.submitTextured(vertices,(AnnulusGeometry)geometry,quality.facets(e,row,32),s,matrix,
                            camera.getPosition(),view,draw.width(),draw.height(),wire);
                }
                else if(texturedArc){
                    // Authored 2D topology is fixed: detail 0, NO_CULL material for flat AND thick variants.
                    basicGeometry.submitTextured(vertices,(ArcBladeGeometry)geometry,0,s,matrix,
                            camera.getPosition(),view,draw.width(),draw.height(),wire);
                }
                else if(texturedShell){
                    // Fixed authored DOME/TORUS topology: detail 0, NO_CULL draw.type(), hollow center kept.
                    basicGeometry.submitTextured(vertices,(RingShellGeometry)geometry,0,s,matrix,
                            camera.getPosition(),view,draw.width(),draw.height(),wire);
                }
                else if(draw.textured()&&FlameBillboard.enabled(d)) {
                    double time=e.previous.effectTime+(e.current.effectTime-e.previous.effectTime)*fraction;
                    flames.submit(vertices,matrix,x,y,drawX,drawY,drawZ,(float)s.colorR,(float)s.colorG,(float)s.colorB,(float)s.opacity,camera.getPosition(),view,time,FlameBillboard.phase(component.id()),wire);
                }
                else if(ShockwaveDome.enabled(d)) {
                    var blend=d.materials().get(component.material()).spec().blend();
                    var domeType=wire?PlaybackRenderTypes.WIRE:blend==Blend.ADDITIVE?PlaybackRenderTypes.WAKE_DOME_ADDITIVE:PlaybackRenderTypes.WAKE_DOME_ALPHA;
                    var domeVertices=buffer(buffers,domeType);
                    double rc=d.defaultParameters().getOrDefault("rc",1.2);
                    double eps=d.defaultParameters().getOrDefault("epsilon",1.0);
                    double len=d.defaultParameters().getOrDefault("length",2.0);
                    double rimW=d.defaultParameters().getOrDefault("rim_width",0.4);
                    int authoredRings=(int)Math.round(d.defaultParameters().getOrDefault("rings",8.0));
                    int authoredSectors=(int)Math.round(d.defaultParameters().getOrDefault("sectors",16.0));
                    int sectors=quality.facets(e,row,authoredSectors);
                    int rings=Math.max(2,(int)Math.round(authoredRings*((double)sectors/authoredSectors)));
                    float bodyA=(float)(double)d.defaultParameters().getOrDefault("body_alpha",0.12);
                    float rimA=(float)(double)d.defaultParameters().getOrDefault("rim_alpha",0.95);
                    float cr=(float)s.colorR,cg=(float)s.colorG,cb=(float)s.colorB;
                    // P6: the standalone shockwave dome's 11-field mesh cache now
                    // lives in DomeMeshCache (shared with the wake dome below).
                    standaloneDome.generateIfChanged(rc,eps,len,rimW,rings,sectors,cr,cg,cb,bodyA,rimA);
                    domeRenderer.renderDome(domeVertices,standaloneDome.buffer(),drawX,drawY,drawZ,matrix[6],matrix[7],matrix[8],s.scaleX,s.scaleZ,camera.getPosition(),view,(float)s.opacity,wire);
                }
                else if(draw.textured()&&geometry instanceof SplineMeshGeometry&&!wire){
                    // Normalized PNG spline: same prepared renderer, actual image dimensions, NO_CULL material.
                    splineRenderer.submitTextured(vertices,e,row,s,matrix,camera.getPosition(),view,draw.width(),draw.height(),false);
                }
                else if(draw.textured()&&!wire){
                    // Preserve the existing non-sphere textured billboard fallback.
                    // Parametric color meshes below use the evaluated dimensions directly.
                    submitTexturedBillboard(vertices,matrix,x,y,drawX,drawY,drawZ,(float)s.colorR,(float)s.colorG,(float)s.colorB,(float)s.opacity,camera.getPosition(),view);
                }
                else if(geometry instanceof SplineMeshGeometry){
                    // G4: dispatch to the prepared spline render state (prepare
                    // already deformed this row before visibility/quality).
                    splineRenderer.submit(vertices,e,row,s,matrix,camera.getPosition(),view,wire);
                }
                else if(geometry instanceof CustomMeshGeometry){
                    // G6-A: pinned per-instance mesh (constructor pin — bản 5);
                    // submit theo đúng quy ước transform của backend.
                    var pinned=e.pinnedCustomMesh(component.geometry());
                    if(pinned!=null)customMeshRenderer.submit(vertices,pinned,sampleView(e,s),matrix,camera.getPosition(),view,wire);
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.MetaballMeshGeometry
                        || geometry instanceof dev.archetype.vfx.core.Model.SdfMeshGeometry){
                    var blend=d.materials().get(component.material()).spec().blend();
                    var meshType=wire?PlaybackRenderTypes.WIRE:(blend==Blend.ADDITIVE?PlaybackRenderTypes.WAKE_DOME_ADDITIVE:PlaybackRenderTypes.WAKE_DOME_ALPHA);
                    var meshVertices=buffer(buffers,meshType);
                    ProceduralMeshRenderer.sampleAndSubmit(proceduralMeshRenderer,meshVertices,e,row,sampleView(e,s),matrix,camera.getPosition(),view,quality,wire);
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.ParticleFieldGeometry field){
                    // G6-B (review vòng 1): đường production và regression dùng
                    // CHUNG sampleAndSubmit — test không tự viết lại chuỗi
                    // sampler/stride/submit để tự chứng minh reserved == submitted.
                    ParticleFieldRenderer.sampleAndSubmit(particleFieldRenderer, vertices, e, row, field,
                            s, matrix, cameraBasis, camera.getPosition(), view, quality, wire);
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.ElectricArcFieldGeometry arc){
                    ElectricArcFieldRenderer.sampleAndSubmit(electricArcRenderer,vertices,e,row,arc,s,
                            matrix,camera.getPosition(),view,quality,wire);
                }
                else if(parametric)basicGeometry.submit(vertices,geometry,quality.facets(e,row,32),s,matrix,camera.getPosition(),view,wire);
                else submitMesh(vertices,mesh,matrix,x,y,z,drawX,drawY,drawZ,(float)s.colorR,(float)s.colorG,(float)s.colorB,(float)s.opacity,camera.getPosition(),view,wire);
                if(profiling&&countedVertices.vertices()>beforeVertices)profiler.component();
            }
            if(e.ribbons!=null)for(var channel:e.ribbons.channels()){
                if(d.materials().get(channel.material).spec().blend().ordinal()!=pass)continue;
                if(!quality.ribbon(e,channel))continue;
                boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;var draw=draws.get(channel.material);var vertices=buffer(buffers,wire?PlaybackRenderTypes.WIRE:draw.type());
                long beforeVertices=profiling?countedVertices.vertices():0;
                ribbonMesh.submit(vertices,e.ribbons.frame(channel,e,fraction),quality.smooth(e,channel),camera.getPosition(),view,wire);
                if(profiling&&countedVertices.vertices()>beforeVertices)profiler.ribbon();
            }
            renderParticles(e,fraction,pass,camera.getPosition(),view,buffers,draws,cached.particles());
            renderGpuParticles(e,fraction,pass,camera.getPosition(),view,buffers,draws,cached);
            if(e.particleFeatures!=null)for(int row=0;row<e.trails.count;row++){
                var component=d.components().get(e.trails.componentIds[row]);if(d.materials().get(component.material()).spec().blend().ordinal()!=pass||!quality.particleTrail(e,row))continue;
                var frame=e.particleFeatures.trail(row,fraction);if(frame.count<2)continue;var tint=cached.particles().tint(component.id());
                for(int at=0;at<frame.count;at++){frame.r[at]*=tint[0];frame.g[at]*=tint[1];frame.b[at]*=tint[2];frame.a[at]*=tint[3];}
                boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;var draw=draws.get(component.material());var vertices=buffer(buffers,wire?PlaybackRenderTypes.WIRE:draw.type());long beforeVertices=profiling?countedVertices.vertices():0;
                ribbonMesh.submit(vertices,frame,false,camera.getPosition(),view,wire,draw.textured());if(profiling&&countedVertices.vertices()>beforeVertices)profiler.ribbon();
            }
            boolean meshWire=VdfMeshDebugOverlay.getGlobalMode()!=0;
            dynamicMeshRenderer.renderDynamicMeshes(e,partial,pass,camera.getPosition(),view,meshBufferSource,quality,meshWire);
            if(pass==Blend.ALPHA.ordinal()&&e.wakePlayback!=null&&e.aerodynamicMailbox==null&&e.wakePlayback.hasActiveTail()&&quality.wake(e)){
                double tRender=e.previous.effectTime+(e.current.effectTime-e.previous.effectTime)*fraction;
                e.wakePlayback.prepareSubtick(tRender);
                if(e.wakePlayback.getVisibleDomeCount()>0){
                    var eye=camera.getPosition();
                    var look=camera.getLookVector();
                    e.wakePlayback.sortBackToFront(eye.x,eye.y,eye.z,look.x(),look.y(),look.z());
                    boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;
                    var domeType=wire?PlaybackRenderTypes.WIRE:PlaybackRenderTypes.WAKE_DOME_ALPHA;
                    var domeVertices=buffer(buffers,domeType);
                    double rc=d.defaultParameters().getOrDefault("wake_rc",d.defaultParameters().getOrDefault("rc",1.2));
                    double eps=d.defaultParameters().getOrDefault("wake_epsilon",d.defaultParameters().getOrDefault("epsilon",1.0));
                    double len=d.defaultParameters().getOrDefault("wake_length",d.defaultParameters().getOrDefault("length",2.0));
                    double rimW=d.defaultParameters().getOrDefault("wake_rim_width",d.defaultParameters().getOrDefault("rim_width",0.4));
                    int authoredRings=(int)Math.round(d.defaultParameters().getOrDefault("wake_rings",d.defaultParameters().getOrDefault("rings",8.0)));
                    int authoredSectors=(int)Math.round(d.defaultParameters().getOrDefault("wake_sectors",d.defaultParameters().getOrDefault("sectors",16.0)));
                    int sectors=quality.wakeFacets(e,authoredSectors);
                    int rings=Math.max(2,(int)Math.round(authoredRings*((double)sectors/authoredSectors)));
                    float bodyA=(float)(double)d.defaultParameters().getOrDefault("wake_body_alpha",d.defaultParameters().getOrDefault("body_alpha",0.12));
                    float rimA=(float)(double)d.defaultParameters().getOrDefault("wake_rim_alpha",d.defaultParameters().getOrDefault("rim_alpha",0.95));
                    float cr=(float)(double)d.defaultParameters().getOrDefault("wake_color_r",1.0);
                    float cg=(float)(double)d.defaultParameters().getOrDefault("wake_color_g",1.0);
                    float cb=(float)(double)d.defaultParameters().getOrDefault("wake_color_b",1.0);
                    // P6: same DomeMeshCache helper as the standalone dome above.
                    wakeDome.generateIfChanged(rc,eps,len,rimW,rings,sectors,cr,cg,cb,bodyA,rimA);
                    double scaleRadius=d.defaultParameters().getOrDefault("wake_scale_radius",1.0);
                    double scaleLength=d.defaultParameters().getOrDefault("wake_scale_length",1.0);
                    float baseAlpha=(float)(double)d.defaultParameters().getOrDefault("wake_base_alpha",1.0);
                    long beforeVertices=profiling?countedVertices.vertices():0;
                    e.wakePlayback.render(domeVertices,domeRenderer,wakeDome.buffer(),eye,view,scaleRadius,scaleLength,baseAlpha,wire);
                    if(profiling&&countedVertices.vertices()>beforeVertices)profiler.component();
                }
            }
            if(pass==Blend.ALPHA.ordinal()&&e.airTunnelPlayback!=null){
                double time=e.previous.effectTime+(e.current.effectTime-e.previous.effectTime)*fraction;
                var out=buffer(buffers,PlaybackRenderTypes.WAKE_DOME_ALPHA);
                long beforeAir=profiling?countedVertices.vertices():0;
                if(quality.airTunnel(e))airTunnelRenderer.render(e.airTunnelPlayback,time,out,camera.getPosition(),view,true,true,28);
                if(e.groundCompressionPlayback!=null&&quality.groundCompression(e))
                    groundCompressionRenderer.render(e.groundCompressionPlayback,time,out,camera.getPosition(),view,1.0f,false);
                if(profiling&&countedVertices.vertices()>beforeAir)profiler.component();
            }
            if(pass==Blend.ALPHA.ordinal()&&e.airTunnelPlayback==null&&e.aerodynamicMailbox!=null&&quality.wake(e)){
                boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;
                var domeType=wire?PlaybackRenderTypes.WIRE:PlaybackRenderTypes.WAKE_DOME_ALPHA;
                var aeroVertices=buffer(buffers,domeType);
                long beforeAero=profiling?countedVertices.vertices():0;
                int headRow=e.findBoundOrHeadRow(e.current);
                double subtickX=Double.NaN,subtickY=Double.NaN,subtickZ=Double.NaN;
                if(headRow>=0&&e.isBoundComponentAlive(e.current)){
                    e.sampleComponent(headRow,fraction);
                    subtickX=e.sample.x;
                    subtickY=e.sample.y;
                    subtickZ=e.sample.z;
                }
                var look=camera.getLookVector();
                boolean allowShock=quality.aerodynamicShock(e);
                boolean allowSheath=quality.aerodynamicSheath(e);
                boolean allowPulses=quality.aerodynamicPulses(e);
                int shockSectors=quality.aerodynamicShockSectors(e,aerodynamicRenderer.getAttachedShockRenderer().getSectors());
                int shockRings=quality.aerodynamicShockRings(e,aerodynamicRenderer.getAttachedShockRenderer().getRings());
                int sheathFacets=quality.aerodynamicSheathFacets(e,aerodynamicRenderer.getSheathRenderer().getSectors());
                int pulseSectors=quality.aerodynamicPulseSectors(e,aerodynamicRenderer.getCrescentArcRenderer().getSectors());
                int pulseRings=quality.aerodynamicPulseRings(e,aerodynamicRenderer.getCrescentArcRenderer().getRings());
                aerodynamicRenderer.renderSnapshot(e.aerodynamicMailbox.getReaderBuffer(),aeroVertices,camera.getPosition(),look.x(),look.y(),look.z(),view,1.0f,wire,subtickX,subtickY,subtickZ,allowShock,allowSheath,allowPulses,shockSectors,shockRings,sheathFacets,pulseSectors,pulseRings);
                if(profiling&&countedVertices.vertices()>beforeAero)profiler.component();
            }
        }submissionNanos+=profiler.elapsed(submitStart);long flushStart=profiler.start();
        // Indexed flush: same order and same endBatch/profiler.flush calls, no iterator allocation.
        for(int i=0,count=passTypes.size();i<count;i++){buffers.endBatch(passTypes.get(i));profiler.flush();}
        // endBatch applies the RenderType's own state shards and its clearRenderState does not put the
        // depth enable back. Vanilla callers re-establish whatever they need before their next draw;
        // this backend owns the state for the whole pass, so it has to do the same here.
        //
        // Measured before this line existed: rrnext_opaque flushed with depth_test[<=] and
        // write_mask[writeColor=true, writeDepth=true], and GL_DEPTH_TEST came out of endBatch disabled.
        // The volume pass then captured an already-disabled state, faithfully restored it, and every
        // later draw in the frame ran with depth testing off. The volume probe reported this as a
        // leak in the volume path; the loss actually happened one flush earlier, in the opaque stage.
        RenderSystem.enableDepthTest();
        GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        RenderSystem.depthMask(true);
        GL11C.glDepthMask(true);
        flushNanos+=profiler.elapsed(flushStart);}
        profiler.record(Stage.SUBMIT,submissionNanos);profiler.record(Stage.FLUSH,flushNanos);
        clearPassTypes();
        if(quality.volumeBatchAdmitted()&&volumePipeline.preparedIssuedVertices()>0L){
            long volumeStart=profiler.start();
            try{
                var mc=net.minecraft.client.Minecraft.getInstance();
                volumePipeline.render(mc==null?null:mc.getMainRenderTarget(),true);
            }finally{
                frameVolumeVertices=volumePipeline.lastIssuedVertices();
                if(profiling&&frameVolumeVertices>0)for(int row=0;row<volumePipeline.visibleRowCount();row++)profiler.component();
                profiler.end(Stage.RENDER,volumeStart);
            }
        }
        if (distortionPipeline.totalFrameVertices() > 0) {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null && mc.getMainRenderTarget() != null) {
                long distStart = profiler.start();
                try {
                    distortionPipeline.renderPass(mc.getMainRenderTarget(), effects, quality);
                } finally {
                    profiler.end(Stage.RENDER, distStart);
                }
            }
        }
    }
    VolumeSlicePayload prepareVolumeRows(List<VdfInstance> visibleEffects,float fraction,Matrix4f view,Matrix4f projection,
            double cameraX,double cameraY,double cameraZ,int viewportWidth,int viewportHeight){
        return volumePipeline.prepare(visibleEffects,fraction,view,projection,cameraX,cameraY,cameraZ,viewportWidth,viewportHeight);
    }
    VolumeRenderPipeline volumePipelineForTest(){return volumePipeline;}
    private void renderParticles(VdfInstance e,float alpha,int pass,Vec3 camera,Matrix4f view,MultiBufferSource.BufferSource buffers,Map<String,MaterialDraw> draws,ParticleMaterialFrames materialFrames){
        materialFrames.sample(e,alpha,pass);
        var p=e.previousParticles;var c=e.currentParticles;double time=p.effectTime+(c.effectTime-p.effectTime)*alpha;
        for(int row=0;row<c.count;row++){
            if(time+1e-12<c.effectTime-c.age[row])continue;
            var component=e.definition().components().get(c.componentIds[row]);var mat=e.definition().materials().get(component.material());if(mat.spec().blend().ordinal()!=pass)continue;
            var simulation=component.emission().particleSimulation();
            if(simulation!=null&&simulation.fluid()!=null&&simulation.fluid().surface()!=null)continue;
            if(!quality.particle(e,row))continue;
            int before=e.sampleParticlePosition(row,alpha,particlePosition);
            double t=before<0?1:alpha;double x=particlePosition[0],y=particlePosition[1],z=particlePosition[2];
            double size=before<0?c.size[row]:p.size[before]+(c.size[row]-p.size[before])*t;var geometry=e.definition().geometries().get(component.geometry()).spec();var shape=geometry instanceof BillboardGeometry billboard?billboard:null;
            double width=shape!=null?shape.width():1.0,height=shape!=null?shape.height():1.0;
            float opacity=before<0?c.opacity[row]:(float)(p.opacity[before]+(c.opacity[row]-p.opacity[before])*t);
            double angle=before<0?c.rotationRadians[row]:p.rotationRadians[before]+(c.rotationRadians[row]-p.rotationRadians[before])*t;
            billboardBasis(cameraBasis,angle,matrix);
            float red=before<0?c.colorR[row]:(float)(p.colorR[before]+(c.colorR[row]-p.colorR[before])*t),green=before<0?c.colorG[row]:(float)(p.colorG[before]+(c.colorG[row]-p.colorG[before])*t),blue=before<0?c.colorB[row]:(float)(p.colorB[before]+(c.colorB[row]-p.colorB[before])*t),colorAlpha=before<0?c.colorA[row]:(float)(p.colorA[before]+(c.colorA[row]-p.colorA[before])*t);
            float[] tint=materialFrames.tint(component.id());red*=tint[0];green*=tint[1];blue*=tint[2];colorAlpha*=tint[3];
            var draw=draws.get(component.material());var vertices=buffer(buffers,draw.type());
            long beforeVertices=profiling?countedVertices.vertices():0;
            if(geometry instanceof SphereGeometry sphere){
                matrix[0]=matrix[4]=matrix[8]=1;matrix[1]=matrix[2]=matrix[3]=matrix[5]=matrix[6]=matrix[7]=0;
                double radius=size*sphere.radius();submitMesh(vertices,BasicMeshes.sphere(quality.particleFacets(e,sphere.facets())),matrix,radius,radius,radius,x,y,z,red,green,blue,opacity*colorAlpha,camera,view,false);
            }
            else if(draw.atlas()!=null) {
                double age=Math.max(0,c.age[row]+time-c.effectTime);
                FlipbookFrames.sample(draw.atlas().spec,simulation.flipbook(),age,component.emission().motion().seed(),e.core().particleRandomSeed(),c.spawnIndices[row],flipbookFrame);
                submitFlipbookBillboard(vertices,matrix,size*width,size*height,x,y,z,red,green,blue,opacity*colorAlpha,camera,view,draw.atlas(),flipbookFrame);
            }
            else if(draw.textured())submitTexturedBillboard(vertices,matrix,size*width,size*height,x,y,z,red,green,blue,opacity*colorAlpha,camera,view);
            else submitMesh(vertices,BasicMeshes.BILLBOARD,matrix,size*width,size*height,1,x,y,z,red,green,blue,opacity*colorAlpha,camera,view,false);
            if(profiling&&countedVertices.vertices()>beforeVertices)profiler.particle();
        }
        renderFluidSurfaces(e,alpha,pass,camera,view,buffers,materialFrames);
    }
    /** G6-D: render GPU_PARTICLE quads qua BRIDGE production dùng chung
     *  (GpuParticleRenderer.sampleAndSubmit) — backend và regression cùng
     *  đường: fraction nội suy thật, opacity vào tint alpha, spec cho LUT,
     *  quality predicate theo key GPU riêng (emitter*65536+idx). */
    private void renderGpuParticles(VdfInstance e,float alpha,int pass,Vec3 camera,Matrix4f view,
                                    MultiBufferSource.BufferSource buffers,Map<String,MaterialDraw> draws,EffectMaterials cached){
        var playback=e.core().gpuParticles();
        if(playback==null||playback.count==0)return;
        boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;
        float fraction=e.renderFraction(alpha);
        for(int i=0;i<playback.count;i++){
            var componentId=playback.componentIds[i];
            var component=e.definition().components().get(componentId);
            if(component==null)continue;
            var material=e.definition().materials().get(component.material());
            if(material.spec().blend().ordinal()!=pass)continue;
            var draw=draws.get(component.material());
            if(draw==null||!draw.textured())continue; // Subset 1 yêu cầu PNG texture
            var vertices=buffer(buffers,wire?PlaybackRenderTypes.WIRE:draw.type());
            long beforeVertices=profiling?countedVertices.vertices():0;
            GpuParticleRenderer.sampleAndSubmit(gpuParticleRenderer,vertices,e,i,fraction,camera,view,cameraBasis,quality,wire);
            if(profiling&&countedVertices.vertices()>beforeVertices)profiler.particle();
        }
    }
    private void renderFluidSurfaces(VdfInstance effect,float alpha,int pass,Vec3 camera,Matrix4f view,
                                    MultiBufferSource.BufferSource buffers,ParticleMaterialFrames materialFrames){
        FluidSurfaceSet surfaces=fluidSurfaces.get(effect);
        if(surfaces==null){
            if(!hasEligibleSurfaceParticles(effect,alpha,pass))return;
            surfaces=new FluidSurfaceSet(effect);
            if(surfaces.count==0)return;
            fluidSurfaces.put(effect,surfaces);
        }
        boolean wire=VdfMeshDebugOverlay.getGlobalMode()!=0;
        for(int index=0;index<surfaces.count;index++){
            String componentId=surfaces.componentIds[index];
            if(surfaces.blends[index].ordinal()!=pass||!quality.fluidSurface(effect,componentId))continue;
            var presentation=surfaces.presentations[index];
            if(presentation==null){
                if(!hasEligibleSurfaceParticles(effect,componentId,alpha))continue;
                presentation=new FluidSurfacePresentation(surfaces.capacities[index],surfaces.specs[index]);
                surfaces.presentations[index]=presentation;
            }
            presentation.prepare(effect,componentId,surfaces.fluids[index],alpha);
            var mesh=presentation.mesh();if(mesh.vertexCount==0||presentation.alpha()<=0)continue;
            float[] tint=materialFrames.tint(componentId);if(tint==null)continue;
            var output=buffer(buffers,wire?PlaybackRenderTypes.WIRE:PlaybackRenderTypes.fluidSurface(surfaces.blends[index]));
            long before=profiling?countedVertices.vertices():0;
            float r=presentation.red()*tint[0],g=presentation.green()*tint[1],b=presentation.blue()*tint[2];
            float a=presentation.alpha()*tint[3];
            float[] data=mesh.vertices;
            double ox=presentation.renderOriginX()-camera.x,oy=presentation.renderOriginY()-camera.y,oz=presentation.renderOriginZ()-camera.z;
            for(int at=0;at<mesh.vertexCount;at+=3){
                if(wire){
                    surfaceLine(output,data,at,at+1,ox,oy,oz,r,g,b,a,view);
                    surfaceLine(output,data,at+1,at+2,ox,oy,oz,r,g,b,a,view);
                    surfaceLine(output,data,at+2,at,ox,oy,oz,r,g,b,a,view);
                }else{
                    surfaceVertex(output,data,at,ox,oy,oz,r,g,b,a,view);
                    surfaceVertex(output,data,at+1,ox,oy,oz,r,g,b,a,view);
                    surfaceVertex(output,data,at+2,ox,oy,oz,r,g,b,a,view);
                }
            }
            if(profiling&&countedVertices.vertices()>before)profiler.component();
        }
    }
    private static boolean hasEligibleSurfaceParticles(VdfInstance effect,float fraction,int pass){
        var previous=effect.previousParticles;var current=effect.currentParticles;
        double time=previous.effectTime+(current.effectTime-previous.effectTime)*effect.renderFraction(fraction);
        for(int row=0;row<current.count;row++){
            var component=effect.definition().components().get(current.componentIds[row]);
            var simulation=component.emission().particleSimulation();
            if(simulation!=null&&simulation.fluid()!=null&&simulation.fluid().surface()!=null
                    &&effect.definition().materials().get(component.material()).spec().blend().ordinal()==pass
                    &&time+1e-12>=current.effectTime-current.age[row])return true;
        }
        return false;
    }
    private static boolean hasEligibleSurfaceParticles(VdfInstance effect,String componentId,float fraction){
        var previous=effect.previousParticles;var current=effect.currentParticles;
        double time=previous.effectTime+(current.effectTime-previous.effectTime)*effect.renderFraction(fraction);
        for(int row=0;row<current.count;row++)if(componentId.equals(current.componentIds[row])
                &&time+1e-12>=current.effectTime-current.age[row])return true;
        return false;
    }
    private static void surfaceLine(VertexConsumer out,float[] data,int from,int to,double ox,double oy,double oz,
                                    float r,float g,float b,float alpha,Matrix4f view){
        surfaceVertex(out,data,from,ox,oy,oz,r,g,b,alpha,view);surfaceVertex(out,data,to,ox,oy,oz,r,g,b,alpha,view);
    }
    private static void surfaceVertex(VertexConsumer out,float[] data,int vertex,double ox,double oy,double oz,
                                      float r,float g,float b,float alpha,Matrix4f view){
        int at=vertex*8;
        float nx=data[at+3],ny=data[at+4],nz=data[at+5];
        float shade=.62f+.38f*Math.max(0,nx*.32f+ny*.86f+nz*.39f);
        out.addVertex(view,(float)(ox+data[at]),(float)(oy+data[at+1]),(float)(oz+data[at+2]))
                .setColor(r*shade,g*shade,b*shade,Math.clamp(alpha,0,1));
    }
    /** Camera-facing sprites rotate around their own normal; Core/particle angles are radians. */
    static void billboardBasis(double[] camera,double angle,double[] out) {
        if(angle==0){System.arraycopy(camera,0,out,0,9);return;}
        double cosine=Math.cos(angle),sine=Math.sin(angle);
        for(int axis=0;axis<3;axis++) {
            double x=camera[axis],y=camera[axis+3];
            out[axis]=x*cosine+y*sine;out[axis+3]=y*cosine-x*sine;out[axis+6]=camera[axis+6];
        }
    }
    /** Full-image UVs: top-left is (0,0), independent of world/view transforms and tint. */
    static void submitTexturedBillboard(VertexConsumer vertices,double[] matrix,double width,double height,
                                       double x,double y,double z,float r,float g,float b,float alpha,Vec3 camera,Matrix4f view) {
        submitTexturedBillboard(vertices,matrix,width,height,x,y,z,r,g,b,alpha,camera,view,0,0,1,1);
    }
    /** Two ordinary textured quads cross-fade adjacent cells using Minecraft's existing pass. */
    static void submitFlipbookBillboard(VertexConsumer vertices,double[] matrix,double width,double height,
                                       double x,double y,double z,float r,float g,float b,float alpha,Vec3 camera,Matrix4f view,
                                       FlipbookFrames atlas,FlipbookFrames.Frame frame) {
        int a=frame.current,n=frame.next;float blend=frame.blend;
        submitTexturedBillboard(vertices,matrix,width,height,x,y,z,r,g,b,alpha*(1-blend),camera,view,atlas.u0(a),atlas.v0(a),atlas.u1(a),atlas.v1(a));
        if(blend>0&&a!=n)submitTexturedBillboard(vertices,matrix,width,height,x,y,z,r,g,b,alpha*blend,camera,view,atlas.u0(n),atlas.v0(n),atlas.u1(n),atlas.v1(n));
    }
    private static void submitTexturedBillboard(VertexConsumer vertices,double[] matrix,double width,double height,
                                       double x,double y,double z,float r,float g,float b,float alpha,Vec3 camera,Matrix4f view,
                                       float u0,float v0,float u1,float v1) {
        if(alpha<=0||width==0||height==0)return;
        for(int corner=0;corner<4;corner++) {
            float u=corner==1||corner==2?u1:u0,v=corner<2?v1:v0;
            vertex(vertices,BasicMeshes.BILLBOARD,corner*3,matrix,width,height,1,x,y,z,r,g,b,alpha,camera,view).setUv(u,v).setUv2(240,240);
        }
    }
    /** Core has already resolved material alpha and any opacity driver into sample.opacity. */
    static void submitGeometry(VertexConsumer vertices,float[] mesh,double[] m,double sx,double sy,double sz,
                               CoreFrameInterpolator.ComponentSample sample,Vec3 camera,Matrix4f view,boolean wire) {
        submitMesh(vertices,mesh,m,sx,sy,sz,sample.x,sample.y,sample.z,(float)sample.colorR,(float)sample.colorG,(float)sample.colorB,(float)sample.opacity,camera,view,wire);
    }
    private static void submitMesh(VertexConsumer vertices,float[] mesh,double[] m,double sx,double sy,double sz,
                                   double x,double y,double z,float r,float g,float b,float a,Vec3 camera,Matrix4f view,boolean wire) {
        if(a<=0)return;
        for(int quad=0;quad<mesh.length;quad+=12)for(int corner=0;corner<4;corner++){
            vertex(vertices,mesh,quad+corner*3,m,sx,sy,sz,x,y,z,r,g,b,a,camera,view);
            if(wire)vertex(vertices,mesh,quad+((corner+1)%4)*3,m,sx,sy,sz,x,y,z,r,g,b,a,camera,view);
        }
    }
    private static VertexConsumer vertex(VertexConsumer out,float[] mesh,int at,double[] m,double sx,double sy,double sz,double x,double y,double z,float r,float g,float b,float a,Vec3 camera,Matrix4f view){
        double px=mesh[at]*sx,py=mesh[at+1]*sy,pz=mesh[at+2]*sz;
        float vx=(float)((x-camera.x)+m[0]*px+m[3]*py+m[6]*pz),vy=(float)((y-camera.y)+m[1]*px+m[4]*py+m[7]*pz),vz=(float)((z-camera.z)+m[2]*px+m[5]*py+m[8]*pz);
        return out.addVertex(view,vx,vy,vz).setColor(r,g,b,Math.clamp(a,0,1));
    }
}
