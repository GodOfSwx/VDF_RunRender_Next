package dev.vdfrunrender.runtime;
import dev.archetype.vfx.core.*;
import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.VdfRunRenderMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.*;
import net.minecraft.util.profiling.ProfilerFiller;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
public final class VdfDefinitionRegistry extends SimplePreparableReloadListener<VdfDefinitionRegistry.Snapshot> implements AutoCloseable {
    public static final VdfDefinitionRegistry INSTANCE=new VdfDefinitionRegistry();
    /** G6-A (bản 5): nguồn bake CUSTOM_MESH — production là ObjLoader thật
     *  (clear chủ động + loadModel + bake trong apply()); JUnit dùng fixture
     *  path để pin binding policy mà không cần client. */
    public interface CustomMeshBakePath {
        CustomMeshResources.CollectedMesh bake(ResourceLocation resource);
    }
    /** Binding mesh theo (definition, geometry) — các definition dùng chung
     *  OBJ trỏ CHUNG payload; payload sống nhờ binding trỏ tới (bản 5 A1). */
    public record ProceduralMeshBinding(ProceduralMeshCache.MeshCacheKey cacheKey, ProceduralMeshData payload) {}
    public record Snapshot(Map<ResourceLocation,Definition> definitions,Map<ResourceLocation,String> errors,long revision,Map<ResourceLocation,TextureResources.ImageInfo> textures,
                           Map<String,CustomMeshResources.CollectedMesh> customMeshes,Map<ResourceLocation,String> customMeshErrors,
                           Map<String,ProceduralMeshBinding> proceduralMeshes,Map<ResourceLocation,String> proceduralMeshErrors,
                           long requestEpoch){
        public Snapshot(Map<ResourceLocation,Definition> definitions,Map<ResourceLocation,String> errors,long revision){this(definitions,errors,revision,Map.of(),Map.of(),Map.of(),Map.of(),Map.of(),0L);}
        public Snapshot(Map<ResourceLocation,Definition> definitions,Map<ResourceLocation,String> errors,long revision,Map<ResourceLocation,TextureResources.ImageInfo> textures){this(definitions,errors,revision,textures,Map.of(),Map.of(),Map.of(),Map.of(),0L);}
        public Snapshot(Map<ResourceLocation,Definition> definitions,Map<ResourceLocation,String> errors,long revision,Map<ResourceLocation,TextureResources.ImageInfo> textures,
                        Map<String,CustomMeshResources.CollectedMesh> customMeshes,Map<ResourceLocation,String> customMeshErrors){
            this(definitions,errors,revision,textures,customMeshes,customMeshErrors,Map.of(),Map.of(),0L);
        }
        public Snapshot {definitions=Map.copyOf(definitions);errors=Map.copyOf(errors);textures=Map.copyOf(textures);customMeshes=Map.copyOf(customMeshes);customMeshErrors=Map.copyOf(customMeshErrors);proceduralMeshes=Map.copyOf(proceduralMeshes);proceduralMeshErrors=Map.copyOf(proceduralMeshErrors);}
        /** Mesh binding cho (definition, geometryId) — null khi không có binding hợp lệ. */
        public CustomMeshResources.CollectedMesh customMesh(ResourceLocation definition,String geometryId){
            return customMeshes.get(definition+"|"+geometryId);
        }
        public ProceduralMeshBinding proceduralMesh(ResourceLocation definition,String geometryId){
            return proceduralMeshes.get(definition+"|"+geometryId);
        }
        public ProceduralMeshBinding proceduralMesh(String definitionId,String geometryId){
            return proceduralMeshes.get(definitionId+"|"+geometryId);
        }
    }
    private final ProceduralMeshCache proceduralMeshCache=new ProceduralMeshCache(32L * 1024 * 1024, 64, 0L);
    public ProceduralMeshCache proceduralMeshCache(){return proceduralMeshCache;}
    /** Owner shutdown: releases the registry-owned procedural cache, its bounded workers/queue
     *  and retained payloads. Idempotent because the cache tracks its own closed state.
     *  Deliberately NOT called on world change — the registry and its cache survive worlds. */
    @Override public void close(){proceduralMeshCache.close();}
    private final Object reloadLock=new Object();
    private long currentReloadEpoch=0L;
    private volatile Snapshot state=new Snapshot(Map.of(),Map.of(),0);
    private static final CoreCompiler.Capabilities CAPS=loadCapabilities();
    private static final CoreCompiler.Capabilities LAUNCH_CAPS=launchCapabilities(CAPS,
            Boolean.getBoolean("vdfrunrender.distortionPreview"),Boolean.getBoolean("vdfrunrender.volumePreview"));
    /** Opt-in development browser preview; the shipped capability manifest remains unchanged. */
    static CoreCompiler.Capabilities previewCapabilities(CoreCompiler.Capabilities caps,boolean enabled){
        return enabled?caps.withGeometryKind("DISTORTION_WAVE").withDistortionVectorBuffer(true):caps;
    }
    /** Opt-in normal-client volume smoke test; this does not enable VOLUME_FIELD_V2. */
    static CoreCompiler.Capabilities launchCapabilities(CoreCompiler.Capabilities caps,
            boolean distortionPreviewEnabled,boolean volumePreviewEnabled){
        var preview=previewCapabilities(caps,distortionPreviewEnabled);
        return volumePreviewEnabled?preview.withGeometryKind("VOLUME_FIELD"):preview;
    }
    private static CoreCompiler.Capabilities loadCapabilities(){try(var in=VdfDefinitionRegistry.class.getResourceAsStream("/assets/vdfrunrender/capabilities.json")){if(in==null)throw new IllegalStateException("Runtime capabilities missing");return CoreCompiler.loadCapabilities(new String(in.readAllBytes(),StandardCharsets.UTF_8));}catch(Exception error){throw new ExceptionInInitializerError(error);}}
    public Definition get(ResourceLocation id){return id==null?null:state.definitions().get(id);}
    public String error(ResourceLocation id){return id==null?null:state.errors().get(id);}
    public Snapshot snapshot(){return state;}
    /** Regression-đường an toàn thay state (JUnit, cross-package) — KHÔNG dùng production. */
    public static void applyForTest(Snapshot next){INSTANCE.state=next;}
    public static CoreCompiler.Capabilities capabilities(){return LAUNCH_CAPS;}
    public static void validate(Definition d){
        // Review A3-1: guard CUSTOM_MESH đọc snapshot ỨNG VIÊN do caller
        // truyền qua bind-before-validate; đường công khai cũ (play/ad-hoc)
        // dùng state hiện hành.
        validate(d,INSTANCE.snapshot());
    }
    public static void validate(Definition d,Snapshot candidate){
        validateInternal(d,candidate,null);
    }
    public static void validate(Definition d,Snapshot candidate,CoreCompiler.Capabilities capsOverride){
        validateInternal(d,candidate,null,capsOverride);
    }
    private static void validateInternal(Definition d,Snapshot candidate){validateInternal(d,candidate,null,null);}
    /** Vòng 3: parseGuard=true khi chạy từ parseDocuments (prepare — mesh
     *  chưa bake): guard CUSTOM_MESH-mesh-availability bỏ qua (chỉ preflight
     *  đã chặn ở trên); mọi guard khác chạy ĐẦY ĐỦ như hành vi cũ. */
    private static void validateInternal(Definition d,Snapshot candidate,ResourceLocation parseGuard){validateInternal(d,candidate,parseGuard,null);}
    private static void validateInternal(Definition d,Snapshot candidate,ResourceLocation parseGuard,CoreCompiler.Capabilities capsOverride){
        // Material V4 is a coarse Core capability: allow only the explicitly implemented atlas subset.
        var atlasFeatures=new HashSet<String>();
        for(var m:d.materials().values())if(m.materialV4()) {
            var authored=com.google.gson.JsonParser.parseString(m.json()).getAsJsonObject().getAsJsonObject("surface");
            if(!authored.keySet().equals(Set.of("flipbook"))||m.spec().texture()==null)
                throw new IllegalArgumentException("Only surface.flipbook with a top-level PNG texture is supported; other Material V4 features remain unavailable: "+m.id());
            atlasFeatures.add("material:"+m.id()+":V4");
        }
        var targetCaps=capsOverride!=null?capsOverride:LAUNCH_CAPS;
        var unsupported=CoreCompiler.analyze(d,targetCaps).stream().filter(e->!"SUPPORTED".equals(e.status())&&!atlasFeatures.contains(e.feature())).toList();
        if(!unsupported.isEmpty())throw new IllegalArgumentException("Runtime chưa hỗ trợ: "+unsupported);
        dev.vdfrunrender.render.VolumeSubsetPolicy.validate(d);
        for(var m:d.materials().values()) {
            if(m.spec().lighting()!=Lighting.FULLBRIGHT||m.dissolve()!=0||m.dissolveProgram().hasTimeReference())throw new IllegalArgumentException("Basic backend requires FULLBRIGHT materials with zero dissolve: "+m.id());
            TextureResources.location(m.spec().texture());
        }
        OrbEnergy.validate(d);
        ShockwaveDome.validate(d);
        WakeSequencePlayback.validate(d);
        if(AirTunnelPlayback.enabled(d))AirTunnelPlayback.validate(d);
        if(ProjectileFlight.enabled(d))ProjectileFlight.validate(d);
        if(ArcProjectileFlight.enabled(d))ArcProjectileFlight.validate(d);
        boolean pointBeam=PointBeam.enabled(d);
        if(pointBeam){
            if(d.metadata().effectKind()!=EffectKind.BEAM||!d.components().containsKey(PointBeam.SOURCE)||!d.components().containsKey(PointBeam.TARGET))
                throw new IllegalArgumentException("Point beam requires effect_kind BEAM and components beam_source / beam_target");
        }
        boolean axial=dev.vdfrunrender.render.BeamBillboard.enabled(d);
        boolean flame=dev.vdfrunrender.render.FlameBillboard.enabled(d);
        if(axial&&d.metadata().effectKind()!=EffectKind.BEAM)
            throw new IllegalArgumentException("Axial beam preset requires metadata.effect_kind BEAM");
        for(var c:d.components().values()){
            var geometry=d.geometries().get(c.geometry()).spec();
            if(d.materials().get(c.material()).spec().texture()!=null&&!(geometry instanceof BillboardGeometry)&&!(geometry instanceof RibbonGeometry)&&!(geometry instanceof SphereGeometry)&&!(geometry instanceof CubeGeometry)&&!(geometry instanceof DirectionalHullGeometry)&&!(geometry instanceof ConeGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.PyramidGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.AnnulusGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.ArcBladeGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.RingShellGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.SplineMeshGeometry)&&!(geometry instanceof ClothGeometry)&&!(geometry instanceof RodGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.GpuParticleGeometry))
                throw new IllegalArgumentException("PNG textures currently require BILLBOARD, SPHERE, CUBE, CONE, PYRAMID, ANNULUS, ARC_BLADE, RING_SHELL, SPLINE_MESH, DIRECTIONAL_HULL, camera RIBBON, CLOTH, ROD or GPU_PARTICLE geometry: "+c.id());
            if(d.materials().get(c.material()).spec().texture()!=null&&d.materials().get(c.material()).spec().blend()==Blend.OPAQUE&&!(geometry instanceof SphereGeometry)&&!(geometry instanceof CubeGeometry)&&!(geometry instanceof DirectionalHullGeometry)&&!(geometry instanceof ConeGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.PyramidGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.AnnulusGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.ArcBladeGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.RingShellGeometry)&&!(geometry instanceof dev.archetype.vfx.core.Model.SplineMeshGeometry)&&!(geometry instanceof ClothGeometry)&&!(geometry instanceof RodGeometry))
                throw new IllegalArgumentException("PNG sprites require ALPHA or ADDITIVE blending; OPAQUE PNG requires a non-particle SPHERE, CUBE, CONE, PYRAMID, ANNULUS, ARC_BLADE, RING_SHELL, SPLINE_MESH, DIRECTIONAL_HULL or dynamic mesh: "+c.id());
            if((geometry instanceof ClothGeometry || geometry instanceof RodGeometry) && d.materials().get(c.material()).spec().blend() == Blend.ALPHA)
                throw new IllegalArgumentException("Dynamic mesh components do not support ALPHA blending: " + c.id());
            if(geometry instanceof dev.archetype.vfx.core.Model.ParticleFieldGeometry && d.materials().get(c.material()).spec().blend() == Blend.OPAQUE)
                throw new IllegalArgumentException("PARTICLE_FIELD requires ALPHA or ADDITIVE blending (OPAQUE is not supported): " + c.id());
            if(geometry instanceof dev.archetype.vfx.core.Model.ElectricArcFieldGeometry arc){
                // G6-C (bản 3 §5.1): tia sét dual-pass không thể OPAQUE; trần
                // ngân sách 65.536 đỉnh màu tại stride 1 (max LOD cost).
                if(d.materials().get(c.material()).spec().blend()==Blend.OPAQUE)
                    throw new IllegalArgumentException("ELECTRIC_ARC_FIELD requires ALPHA or ADDITIVE blending (OPAQUE is not supported): " + c.id());
                long maxCost=dev.vdfrunrender.render.ElectricArcFieldRenderer.vertexCost(arc.arcCount(),arc.segments(),1,false);
                if(maxCost>65_536)
                    throw new IllegalArgumentException("ELECTRIC_ARC_FIELD exceeds the renderer vertex budget: "
                            + maxCost + " color vertices (max 65536): " + c.id());
            }
            if(geometry instanceof dev.archetype.vfx.core.Model.GpuParticleGeometry gpu){
                // G6-D (bản 7 §6): admission Subset 1 — chỉ bảng dưới đây;
                // ngoài subset reject với diagnostic nêu field.
                var material=d.materials().get(c.material()).spec();
                if(gpu.curlStrength()!=0.0)
                    throw new IllegalArgumentException("GPU_PARTICLE curl_strength is not wired into this renderer yet; author curl_strength=0 (Subset 1): "+c.id());
                if(gpu.facing()!=dev.archetype.vfx.core.Model.ParticleFacing.CAMERA)
                    throw new IllegalArgumentException("GPU_PARTICLE facing must be CAMERA in Subset 1 (VELOCITY/WORLD_ALIGNED not supported): "+c.id());
                if(gpu.particleShape()!=dev.archetype.vfx.core.Model.ParticleSilhouette.TEXTURE)
                    throw new IllegalArgumentException("GPU_PARTICLE particle_shape must be TEXTURE in Subset 1 (SOFT/SMOKE/FLAME not supported): "+c.id());
                if(gpu.fluid()!=null||gpu.flowField()!=null||gpu.boids()!=null||gpu.toroidalVortex()!=null||gpu.surfaceFlow()!=null
                        ||!gpu.colliders().isEmpty()||!gpu.forceFields().isEmpty())
                    throw new IllegalArgumentException("GPU_PARTICLE Subset 1 does not support fluid/flow_field/boids/toroidal_vortex/surface_flow/colliders/force_fields: "+c.id());
                if(c.emission().particleSimulation()!=null)
                    throw new IllegalArgumentException("Component cannot combine GPU_PARTICLE geometry with emission.particle_simulation; choose exactly one particle authoring model: "+c.id());
                if(material.blend()==Blend.OPAQUE)
                    throw new IllegalArgumentException("GPU_PARTICLE requires ALPHA or ADDITIVE blending (OPAQUE is not supported): "+c.id());
                if(material.texture()==null)
                    throw new IllegalArgumentException("GPU_PARTICLE Subset 1 requires a PNG texture on the material: "+c.id());
                if(gpu.capacity()>dev.archetype.vfx.core.playback.CoreGpuParticlePlayback.MAX_AUTHORING_CAPACITY)
                    throw new IllegalArgumentException("GPU_PARTICLE capacity exceeds the authoring ceiling "
                            + dev.archetype.vfx.core.playback.CoreGpuParticlePlayback.MAX_AUTHORING_CAPACITY + ": "+c.id());
            }
            var s=c.emission().particleSimulation();
            if(pointBeam&&(!(geometry instanceof BillboardGeometry)||s!=null||d.materials().get(c.material()).spec().texture()==null))
                throw new IllegalArgumentException("Point beam components require PNG BILLBOARDs without particle simulation: "+c.id());
            var surface=d.materials().get(c.material()).spec().surface();
            var atlas=surface==null?null:surface.flipbook();
            if(atlas!=null&&(s==null||s.flipbook()==null||!(geometry instanceof BillboardGeometry)))
                throw new IllegalArgumentException("Flipbook requires a CPU particle BILLBOARD and particle_simulation.flipbook: "+c.id());
            if(geometry instanceof RibbonGeometry ribbon){
                if(ribbon.rod()!=null||ribbon.facing()!=RibbonFacing.CAMERA||ribbon.maxPoints()>RibbonTrails.MAX_POINTS_PER_COMPONENT||s!=null||d.materials().get(c.material()).spec().texture()==null)
                    throw new IllegalArgumentException("Ribbon requires a PNG, CAMERA facing, at most 1024 points, no rod or particle simulation: "+c.id());
            }
            // G4 (design v3 support matrix): the Runtime admission gates the
            // spline variants this renderer does not implement yet. Each
            // guard names the authored field so authors get an actionable error.
            if(geometry instanceof dev.archetype.vfx.core.Model.SplineMeshGeometry spline){
                if(spline.waveAmplitude()>0||spline.waveAmplitudeProgram()!=null)
                    throw new IllegalArgumentException("SPLINE_MESH wave_amplitude is not wired into this renderer yet; author wave_amplitude=0: "+c.id());
                if(!spline.sectionMorph().isEmpty())
                    throw new IllegalArgumentException("SPLINE_MESH section_morph requires a morph animation driver not yet ported; omit section_morph: "+c.id());
                if(spline.textureRepeatLength()>0||spline.textureScrollSpeed()!=0)
                    throw new IllegalArgumentException("SPLINE_MESH metric texture (texture_repeat_length/scroll) is not implemented by this renderer yet; author texture_repeat_length=0: "+c.id());
                if(spline.adaptiveSampling()!=null&&spline.hasDynamicControlPoints())
                    throw new IllegalArgumentException("SPLINE_MESH adaptive_sampling requires static control_points (dynamic control points with an adaptive plan are rejected): "+c.id());
                long colorVertices=dev.archetype.vfx.core.SplineMeshTemplateBuilder.vertexCount(spline);
                if(colorVertices>65_536)
                    throw new IllegalArgumentException("SPLINE_MESH exceeds the renderer vertex budget: "+colorVertices+" color vertices (max 65536, caps included): "+c.id());
            }
            // G6-A (bản 5): CUSTOM_MESH admission — mesh phải tồn tại trong
            // snapshot hiện hành (bake pass ít nhất 1 lần); trần per-mesh
            // 65.536 vertex màu (đúng policy spline). Lỗi mesh hiện trong
            // customMeshErrors.
            if(geometry instanceof CustomMeshGeometry custom){
                // Vòng 3: parseGuard != null ⇒ prepare-phase (mesh chưa
                // bake) — availability bỏ qua (preflight đã chặn resource
                // hỏng ở decode-step); apply chạy guard đầy đủ sau bake.
                if(parseGuard!=null)continue;
                var definitionId=net.minecraft.resources.ResourceLocation.parse(d.id());
                // Review A3-1: đọc từ SNAPSHOT ỨNG VIÊN (candidate) — lần
                // load đầu có binding trước khi validate; đường công khai
                // dùng state hiện hành.
                var mesh=candidate.customMesh(definitionId,c.geometry());
                if(mesh==null)
                    throw new IllegalArgumentException("CUSTOM_MESH resource is not available: "
                            + custom.resource() + " has never baked successfully: " + c.id());
                long colorVertices=(long)mesh.quadCount()*4;
                if(colorVertices>65_536)
                    throw new IllegalArgumentException("CUSTOM_MESH exceeds the renderer vertex budget: "
                            + colorVertices + " color vertices (max 65536): " + c.id());
            }
            if(geometry instanceof dev.archetype.vfx.core.Model.MetaballMeshGeometry metaball){
                if(d.materials().get(c.material()).spec().blend()==Blend.OPAQUE)
                    throw new IllegalArgumentException("METABALL_MESH requires ALPHA or ADDITIVE blending (OPAQUE is not supported): "+c.id());
                if(metaball.resolution()<8||metaball.resolution()>24)
                    throw new IllegalArgumentException("UNSUPPORTED_RESOLUTION: METABALL_MESH resolution must be within [8, 24]: "+metaball.resolution());
                var tree=dev.archetype.vfx.core.ConformingTetrahedronMesher.lowerMetaballToSdf(metaball.balls(),metaball.smoothness());
                long weight=dev.archetype.vfx.core.CoreCompiler.sdfEvaluationWeight(tree);
                long latticeWork=(long)metaball.resolution()*metaball.resolution()*metaball.resolution()*weight;
                if(latticeWork>200_000L)
                    throw new IllegalArgumentException("MESH_WORK_BUDGET_EXCEEDED: METABALL_MESH lattice work "+latticeWork+" exceeds static limit 200000: "+c.id());
                if(parseGuard!=null)continue;
                var definitionId=net.minecraft.resources.ResourceLocation.parse(d.id());
                var binding=candidate.proceduralMesh(definitionId,c.geometry());
                if(binding==null)
                    throw new IllegalArgumentException("METABALL_MESH resource is not available: "+c.geometry()+" has never built successfully: "+c.id());
                if(!binding.cacheKey().geometrySpec().equals(geometry))
                    throw new IllegalArgumentException("METABALL_MESH resource geometry mismatch: "+c.geometry()+" bound spec differs from authored definition: "+c.id());
                long colorVertices=(long)binding.payload().triangleCount()*3;
                if(colorVertices>65_536)
                    throw new IllegalArgumentException("METABALL_MESH exceeds the renderer vertex budget: "+colorVertices+" color vertices (max 65536): "+c.id());
            }
            if(geometry instanceof dev.archetype.vfx.core.Model.SdfMeshGeometry sdf){
                if(d.materials().get(c.material()).spec().blend()==Blend.OPAQUE)
                    throw new IllegalArgumentException("SDF_MESH requires ALPHA or ADDITIVE blending (OPAQUE is not supported): "+c.id());
                if(sdf.resolution()<8||sdf.resolution()>24)
                    throw new IllegalArgumentException("UNSUPPORTED_RESOLUTION: SDF_MESH resolution must be within [8, 24]: "+sdf.resolution());
                dev.archetype.vfx.core.StaticSdfMeshAdapter.validateStaticSubset(sdf.expressionTree());
                long weight=dev.archetype.vfx.core.CoreCompiler.sdfEvaluationWeight(sdf.expressionTree());
                long latticeWork=(long)sdf.resolution()*sdf.resolution()*sdf.resolution()*weight;
                if(latticeWork>200_000L)
                    throw new IllegalArgumentException("MESH_WORK_BUDGET_EXCEEDED: SDF_MESH lattice work "+latticeWork+" exceeds static limit 200000: "+c.id());
                if(parseGuard!=null)continue;
                var definitionId=net.minecraft.resources.ResourceLocation.parse(d.id());
                var binding=candidate.proceduralMesh(definitionId,c.geometry());
                if(binding==null)
                    throw new IllegalArgumentException("SDF_MESH resource is not available: "+c.geometry()+" has never built successfully: "+c.id());
                if(!binding.cacheKey().geometrySpec().equals(geometry))
                    throw new IllegalArgumentException("SDF_MESH resource geometry mismatch: "+c.geometry()+" bound spec differs from authored definition: "+c.id());
                long colorVertices=(long)binding.payload().triangleCount()*3;
                if(colorVertices>65_536)
                    throw new IllegalArgumentException("SDF_MESH exceeds the renderer vertex budget: "+colorVertices+" color vertices (max 65536): "+c.id());
            }
            if(flame&&s==null&&(!(geometry instanceof BillboardGeometry)||d.materials().get(c.material()).spec().texture()==null))
                throw new IllegalArgumentException("Flame flow sheets require textured BILLBOARD geometry: "+c.id());
            if(s==null)continue;
            if(axial)throw new IllegalArgumentException("Axial beam preset does not support particle emitters: "+c.id());
            var t=s.subEmitters();
            var shape=d.geometries().get(c.geometry()).spec();boolean inflow=OrbEnergy.inflow(d,c.id())&&shape instanceof SphereGeometry sphere&&sphere.facets()<=8&&s.capacity()<=64;
            boolean sphereFluid=FluidDroplet.isSphereFluid(d,c);
            if(sphereFluid){
                FluidDroplet.validate(d,c);
            }else if(!inflow&&(!(shape instanceof BillboardGeometry b)||b.widthProgram().hasTimeReference()||b.heightProgram().hasTimeReference()))throw new IllegalArgumentException("Particle renderer requires a static billboard, or a validated energy inflow sphere: "+c.id());
            if(inflow&&(s.collisionResponse().enabled()||s.trail()!=null||t.enabled()))throw new IllegalArgumentException("Energy inflow presentation cannot use world particle collision/trails/sub-emitters: "+c.id());
            if(s.trail()!=null&&(long)s.capacity()*s.trail().maxPoints()>VdfRuntimeManager.MAX_RIBBON_POINTS)throw new IllegalArgumentException("Particle trail point budget exceeded: "+c.id());
        }
    }
    public static Snapshot parse(Map<ResourceLocation,String> documents,long revision){return parseDocuments(documents,revision,FlightDocuments::bundled);}
    /**
     * Review vòng 3 (lỗi 3+4): PREPARE-PHASE — decode + preflight + thu
     * danh sách resource cần bake; KHÔNG loadModel/bake ở đây (bake chạy
     * một lần trong apply qua PRODUCTION_BAKE_PATH sau khi prepare trả về).
     * Bước validate chính thức cũng ở apply (sau bake) để guard đọc đúng
     * binding; snapshot ứng viên mang trạng thái đủ để apply tiếp.
     */
    private static Snapshot parseDocuments(Map<ResourceLocation,String> documents,long revision,FlightDocuments.Resources resources){
        var decoded=new LinkedHashMap<ResourceLocation,Definition>();
        var decodeErrors=new LinkedHashMap<ResourceLocation,String>();
        for(var entry:documents.entrySet())try{var d=VdfLoader.load(FlightDocuments.resolve(entry.getValue(),resources));if(!d.id().equals(entry.getKey().toString()))throw new IllegalArgumentException("VDF id must match resource path: "+entry.getKey());decoded.put(entry.getKey(),d);}catch(RuntimeException e){decodeErrors.put(entry.getKey(),e.getMessage());}
        // PREFLIGHT (lỗi 3): quét OBJ text thật trước loader — face-order
        // material, N-gon, no-face, trần vertex — mọi reject là admission,
        // không để loader xử lý âm thầm. Kết quả lưu theo resource để
        // apply dùng (bakeResource chỉ với resource preflight PASS).
        var preflight=new LinkedHashMap<net.minecraft.resources.ResourceLocation,String>();
        for(var entry:decoded.entrySet()){
            for(var geometry:entry.getValue().geometries().values()){
                if(!(geometry.spec() instanceof CustomMeshGeometry custom))continue;
                var resource=net.minecraft.resources.ResourceLocation.parse(custom.resource());
                if(preflight.containsKey(resource))continue;
                try{var text=resources.read(resource);
                    var result=CustomMeshResources.preflight(new java.io.ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
                    if(result.problem().isPresent())preflight.put(resource,"CUSTOM_MESH "+resource+": "+result.problem().get());
                    else if((long)result.faceCount()*4>65_536)preflight.put(resource,"CUSTOM_MESH exceeds the renderer vertex budget: "+((long)result.faceCount()*4)+" color vertices (max 65536): "+resource);
                }catch(RuntimeException error){preflight.put(resource,"CUSTOM_MESH "+resource+" cannot be read: "+error.getMessage());}
            }
        }
        // Candidate chưa bake — errors preflight áp như validate-error cho
        // TẤT CẢ definitions tham chiếu resource đó; binding giữ qua apply.
        var candidateErrors=new LinkedHashMap<ResourceLocation,String>(decodeErrors);
        for(var entry:decoded.entrySet()){
            for(var geometry:entry.getValue().geometries().values()){
                if(!(geometry.spec() instanceof CustomMeshGeometry custom))continue;
                var resource=net.minecraft.resources.ResourceLocation.parse(custom.resource());
                var problem=preflight.get(resource);
                if(problem!=null)candidateErrors.putIfAbsent(entry.getKey(),problem);
            }
        }
        // Review vòng 3 (sau khi 6 guard-test đỏ): parseDocuments GIỮ
        // validate như hành vi cũ cho MỌI guard NGOÀI CUSTOM_MESH-mesh-guard
        // (mesh chưa bake ở prepare — guard đó chạy ở apply sau bake).
        var definitions=new LinkedHashMap<ResourceLocation,Definition>();
        var errors=new LinkedHashMap<ResourceLocation,String>(candidateErrors);
        var decodedSnapshot=new Snapshot(definitions,errors,revision);
        for(var entry:decoded.entrySet()){
            if(candidateErrors.containsKey(entry.getKey()))continue;
            try{validateInternal(entry.getValue(),decodedSnapshot,entry.getKey());definitions.put(entry.getKey(),entry.getValue());}
            catch(RuntimeException e){errors.put(entry.getKey(),e.getMessage());}
        }
        return new Snapshot(definitions,errors,revision,Map.of(),Map.of(),preflightErrorsToResourceMap(preflight));
    }
    private static Map<ResourceLocation,String> preflightErrorsToResourceMap(Map<net.minecraft.resources.ResourceLocation,String> preflight){
        var out=new LinkedHashMap<ResourceLocation,String>();
        preflight.forEach((resource,message)->out.put(resource,message));
        return out;
    }
    /** Validate referenced images once per reload, before publishing definitions to the client. */
    public static Snapshot parse(Map<ResourceLocation,String> documents,long revision,ResourceManager resources) {
        var files=new HashMap<ResourceLocation,String>();
        documents.forEach((id,json)->files.put(FlightDocuments.effectFile(id),json));
        FlightDocuments.Resources source=file->files.computeIfAbsent(file,key->{
            try(var stream=resources.getResourceOrThrow(key).open()){return new String(stream.readAllBytes(),StandardCharsets.UTF_8);}
            catch(java.io.IOException error){throw new IllegalArgumentException("Cannot load flight resource: "+key,error);}
        });
        var parsed=parseDocuments(documents,revision,source);var valid=new LinkedHashMap<>(parsed.definitions());var errors=new LinkedHashMap<>(parsed.errors());
        var checked=new HashMap<ResourceLocation,TextureResources.ImageInfo>();
        for(var entry:parsed.definitions().entrySet())for(var material:entry.getValue().materials().values()) {
            var texture=TextureResources.location(material.spec().texture());if(texture==null)continue;
            var image=checked.computeIfAbsent(texture,id->TextureResources.inspect(resources,id));
            if(image.problem().isPresent()){valid.remove(entry.getKey());errors.put(entry.getKey(),image.problem().get());break;}
            var surface=material.spec().surface();var atlas=surface==null?null:surface.flipbook();
            if(atlas!=null&&(image.width()<atlas.columns()*2||image.height()<atlas.rows()*2)){
                valid.remove(entry.getKey());errors.put(entry.getKey(),"Atlas cells must contain at least 2 x 2 pixels: "+texture);break;
            }
        }
        // Lỗi 2 (review vòng 3): giữ binding qua mọi bước trung gian —
        // constructor này đã nhận binding + meshErrors của candidate.
        return new Snapshot(valid,errors,revision,checked,parsed.customMeshes(),parsed.customMeshErrors());
    }
    /** Decode một BakedQuad list → CollectedMesh (quad-major, positions
     *  float từ int-bits; format vanilla: 4 vtx × 8 ints). Public cho
     *  decode regression. */
    public static CustomMeshResources.CollectedMesh decode(java.util.List<net.minecraft.client.renderer.block.model.BakedQuad> quads){
        var positions=new float[quads.size()*4*3];
        var aabb=new double[]{Double.MAX_VALUE,Double.MAX_VALUE,Double.MAX_VALUE,-Double.MAX_VALUE,-Double.MAX_VALUE,-Double.MAX_VALUE};
        for(int q=0;q<quads.size();q++){
            var vertices=quads.get(q).getVertices();
            for(int c=0;c<4;c++){
                float x=Float.intBitsToFloat(vertices[c*8]),y=Float.intBitsToFloat(vertices[c*8+1]),z=Float.intBitsToFloat(vertices[c*8+2]);
                positions[(q*4+c)*3]=x;positions[(q*4+c)*3+1]=y;positions[(q*4+c)*3+2]=z;
                aabb[0]=Math.min(aabb[0],x);aabb[1]=Math.min(aabb[1],y);aabb[2]=Math.min(aabb[2],z);
                aabb[3]=Math.max(aabb[3],x);aabb[4]=Math.max(aabb[4],y);aabb[5]=Math.max(aabb[5],z);
            }
        }
        return new CustomMeshResources.CollectedMesh(positions,quads.size(),aabb);
    }

    /** Regression bridge: parseDocuments cho cross-test (cùng lõi, không
     *  thêm quyền) — JUnit chạy luồng decode+preflight THẬT với Resources giả. */
    static Snapshot parseDocumentsForTest(Map<ResourceLocation,String> documents,long revision,FlightDocuments.Resources resources){
        return parseDocuments(documents,revision,resources);
    }

    /** Production bake path — TẠO MỚI MỖI APPLY (review vòng 4 lỗi 1):
     *  batchCleared là state của batch hiện hành; path cũ dùng lại từ
     *  reload thứ 2 sẽ bỏ clear (mất tác dụng chủ động). apply() gọi
     *  newProductionBakePath() mỗi lần. */
    static CustomMeshBakePath newProductionBakePath(){
        return newProductionBakePath(CustomMeshBaker::clearLoaderCache, CustomMeshBaker::bake);
    }

    /** Factory nhận callback clear/bake có thể inject (review vòng 5):
     *  Production dùng CustomMeshBaker::clearLoaderCache và CustomMeshBaker::bake;
     *  Test dùng chính factory này với counting/mock callback để kiểm chứng
     *  hành vi batch-clear mà không tự cài đặt lại cờ batchCleared. */
    public static CustomMeshBakePath newProductionBakePath(Runnable clearCache, java.util.function.Function<ResourceLocation, CustomMeshResources.CollectedMesh> bakeAction){
        return new CustomMeshBakePath(){
            private boolean batchCleared;
            @Override public CustomMeshResources.CollectedMesh bake(net.minecraft.resources.ResourceLocation resource){
                if(!batchCleared){clearCache.run();batchCleared=true;}
                return bakeAction.apply(resource);
            }
        };
    }

    long allocateEpochAndInvalidateCache(){
        synchronized(reloadLock){
            long requestEpoch=++currentReloadEpoch;
            proceduralMeshCache.invalidateRevision(requestEpoch);
            return requestEpoch;
        }
    }

    @Override protected Snapshot prepare(ResourceManager resources,ProfilerFiller profiler){
        long requestEpoch=allocateEpochAndInvalidateCache();
        var docs=new LinkedHashMap<ResourceLocation,String>();var errors=new LinkedHashMap<ResourceLocation,String>();
        for(var entry:FlightDocuments.EFFECT_FILES.listMatchingResources(resources).entrySet()){
            var file=entry.getKey();var id=FlightDocuments.EFFECT_FILES.fileToId(file);
            try(var input=entry.getValue().open()){docs.put(id,new String(input.readAllBytes(),StandardCharsets.UTF_8));}catch(Exception e){errors.put(id,e.toString());}
        }
        var parsed=parse(docs,state.revision()+1,resources);errors.putAll(parsed.errors());
        // Lỗi 2 (review vòng 3): retainTextureInfo giữ binding — không còn
        // constructor 4-tham-số làm mất customMeshes ở bước nào.
        var retained=retainTextureInfo(parsed,state,resources);
        var procCandidate=buildProceduralMeshes(retained.definitions(),errors,retained.revision(),requestEpoch,proceduralMeshCache);
        return new Snapshot(procCandidate.definitions(),errors,retained.revision(),retained.textures(),
                retained.customMeshes(),retained.customMeshErrors(),
                procCandidate.proceduralMeshes(),procCandidate.proceduralMeshErrors(),requestEpoch);
    }    /** A malformed JSON keeps its last valid definition, including the dimensions needed by its atlas. */
    static Snapshot retainTextureInfo(Snapshot next,Snapshot previous,ResourceManager resources) {
        var textures=new HashMap<>(next.textures());
        for(var id:next.errors().keySet()) {
            var old=previous.definitions().get(id);if(old==null)continue;
            for(var material:old.materials().values()) {
                var texture=TextureResources.location(material.spec().texture());if(texture==null)continue;
                var image=textures.computeIfAbsent(texture,key->TextureResources.inspect(resources,key));
                var surface=material.spec().surface();var atlas=surface==null?null:surface.flipbook();
                if(image.problem().isPresent()||atlas!=null&&(image.width()<atlas.columns()*2||image.height()<atlas.rows()*2)) {
                    var before=previous.textures().get(texture);if(before!=null)textures.put(texture,before);
                }
            }
        }
        // Giữ nguyên binding + meshErrors (lỗi 2) — textureInfo chỉ là
        // thông tin đính kèm, không phá cặp definition-binding.
        return new Snapshot(next.definitions(),next.errors(),next.revision(),textures,next.customMeshes(),next.customMeshErrors(),next.proceduralMeshes(),next.proceduralMeshErrors(),next.requestEpoch());
    }

    // ===== G6-A CUSTOM_MESH binding per-definition (thiết kế bản 5) =====

    /**
     * Ráp binding mesh theo (definition, geometry) cho snapshot mới:
     * - Bake THEO RESOURCE (một OBJ dùng chung bake đúng 1 lần, các binding
     *   trỏ chung payload).
     * - Definition đang lỗi (errors) ⇒ GIỮ binding hợp lệ trước đó của
     *   definition đó (nếu có) — không ghép definition cũ với mesh mới.
     * - Resource bake fail ⇒ mọi definition reference resource đó giữ
     *   binding trước đó; lỗi ghi vào customMeshErrors cho author.
     * - Chưa từng hợp lệ ⇒ không binding (customMesh null ⇒ lượt phát bị
     *   chặn tại điểm kiểm).
     * Headless-testable: bakePath do caller cung cấp (JUnit dùng fixture;
     *   production dùng ObjLoader thật trong apply()).
     */
    static Snapshot bindCustomMeshes(Map<ResourceLocation,Definition> definitions,
                                     Map<ResourceLocation,String> errors,long revision,CustomMeshBakePath bakePath){
        return bindCustomMeshes(definitions,errors,revision,bakePath,INSTANCE.state);
    }
    /** Public bridge cho cross-package regression tests (render package) —
     *  cùng lõi binding, không thêm quyền gì. */
    public static Snapshot bindCustomMeshesForTest(Map<ResourceLocation,Definition> definitions,
                                                   Map<ResourceLocation,String> errors,long revision,CustomMeshBakePath bakePath,Snapshot previous){
        return bindCustomMeshes(definitions,errors,revision,bakePath,previous);
    }
    static Snapshot bindCustomMeshes(Map<ResourceLocation,Definition> definitions,
                                     Map<ResourceLocation,String> errors,long revision,CustomMeshBakePath bakePath,Snapshot previous){
        // Review A3-1: bake THEO RESOURCE (một OBJ dùng chung = 1 lần bake);
        // lỗi ghi theo resource để tái dùng giữa definitions.
        var payloads=new HashMap<net.minecraft.resources.ResourceLocation,CustomMeshResources.CollectedMesh>();
        var meshErrors=new HashMap<net.minecraft.resources.ResourceLocation,String>();
        for(var entry:definitions.entrySet()){
            var definition=entry.getValue();
            for(var geometry:definition.geometries().values()){
                if(!(geometry.spec() instanceof CustomMeshGeometry custom))continue;
                var resource=net.minecraft.resources.ResourceLocation.parse(custom.resource());
                if(payloads.containsKey(resource)||meshErrors.containsKey(resource))continue;
                try{payloads.put(resource,bakePath.bake(resource));}
                catch(RuntimeException error){meshErrors.put(resource,error.getMessage());}
            }
        }
        // Review A3-2: COMMIT TOÀN BỘ CẶP theo definition — definition chỉ
        // nhận (định nghĩa hiện tại + TOÀN BỘ binding mới) khi MỌI mesh
        // dependency của nó bake pass; một mesh fail ⇒ giữ NGUYÊN cặp
        // (definition cũ + binding cũ) từ previous — không trộn mesh mới
        // với mesh cũ, không ghép definition mới với binding cũ.
        var bindings=new HashMap<String,CustomMeshResources.CollectedMesh>();
        var mergedErrors=new LinkedHashMap<ResourceLocation,String>(errors);
        var committedDefinitions=new LinkedHashMap<ResourceLocation,Definition>(definitions);
        for(var entry:definitions.entrySet()){
            var definitionId=entry.getKey();var definition=entry.getValue();
            var candidate=new HashMap<String,CustomMeshResources.CollectedMesh>();
            var failedResource=(net.minecraft.resources.ResourceLocation)null;
            var failureMessage=(String)null;
            for(var geometry:definition.geometries().values()){
                if(!(geometry.spec() instanceof CustomMeshGeometry custom))continue;
                var resource=net.minecraft.resources.ResourceLocation.parse(custom.resource());
                var payload=payloads.get(resource);
                if(payload==null){
                    failedResource=resource;
                    failureMessage=meshErrors.getOrDefault(resource,"CUSTOM_MESH resource failed to bake: "+resource);
                    break;
                }
                candidate.put(definitionId+"|"+geometry.id(),payload);
            }
            if(failedResource==null){
                bindings.putAll(candidate); // commit cả cặp — mọi dependency pass
            }else{
                // Thất bại một dependency ⇒ giữ NGUYÊN cặp trước đó của
                // definition này: definition cũ + binding cũ (nếu có).
                mergedErrors.putIfAbsent(definitionId,failureMessage);
                var oldDefinition=previous.definitions().get(definitionId);
                if(oldDefinition!=null)committedDefinitions.put(definitionId,oldDefinition);
                var oldBindings=previous.customMeshes;
                for(var key:oldBindings.keySet()){
                    if(key.startsWith(definitionId+"|"))bindings.put(key,oldBindings.get(key));
                }
            }
        }
        // Definitions nằm trong errors truyền vào (JSON hỏng...) cũng giữ
        // nguyên cặp trước đó theo cùng quy tắc.
        for(var id:errors.keySet()){
            var oldBindings=previous.customMeshes;
            for(var key:oldBindings.keySet()){
                if(key.startsWith(id.toString()+"|"))bindings.putIfAbsent(key,oldBindings.get(key));
            }
        }
        return new Snapshot(committedDefinitions,mergedErrors,revision,Map.of(),bindings,mergedErrors);
    }

    @Override protected void apply(Snapshot next,ResourceManager resources,ProfilerFiller profiler){
        // Review vòng 3 (lỗi 4): BAKE MỘT LẦN CHO CẢ BATCH ở apply —
        // clear cache 1 lần rồi bake mọi resource preflight-PASS;
        // KHÔNG bake trong prepare; KHÔNG clear theo từng resource.
        // Vòng 4 (lỗi 1): newProductionBakePath() MỖI APPLY — batchCleared
        // là state của batch này, path dùng lại sẽ mất clear từ reload 2.
        // bindCustomMeshes bỏ qua resource nằm trong candidateErrors
        // (preflight fail) — không bake của nó.
        var candidate=bindCustomMeshes(next.definitions(),next.errors(),next.revision(),newProductionBakePath(),state);
        // Vòng 4 (lỗi 2): lõi bind→validate→atomic→publication là HÀM
        // CHUNG — production apply và regression test dùng CÙNG logic,
        // chỉ bake-path khác nhau (production: ObjLoader thật; test: fixture).
        Snapshot published;
        synchronized(reloadLock){
            if(next.requestEpoch()!=currentReloadEpoch){
                return;
            }
            published=applyCustomMeshSnapshot(next,candidate,state);
            state=published;
        }
        VdfRuntimeManager.INSTANCE.reconcile(state.definitions().keySet());
        VdfRunRenderMod.LOGGER.info("RunRender Next loaded {} effects, {} errors",published.definitions().size(),published.errors().size());published.errors().forEach((id,error)->VdfRunRenderMod.LOGGER.warn("VDF {}: {}",id,error));
    }

    /** Lõi bind→validate→atomic-fallback→publication CHUNG (vòng 4 lỗi 2):
     *  test gọi trực tiếp với candidate đã bind qua bake-path fixture —
     *  fallback hỏng thì test ĐỎ, không thể tự viết lại fallback để xanh.
     *  @param next snapshot từ prepare (definitions + errors + preflight)
     *  @param candidate kết quả bindCustomMeshes (binding đã bake)
     *  @param previous state hiện hành (nguồn binding cũ cho fallback) */
    static Snapshot applyCustomMeshSnapshot(Snapshot next,Snapshot candidate,Snapshot previous){
        var definitions=new LinkedHashMap<ResourceLocation,Definition>();
        var errors=new LinkedHashMap<ResourceLocation,String>();
        var procBindings=new LinkedHashMap<>(next.proceduralMeshes());
        procBindings.putAll(candidate.proceduralMeshes());
        var procErrors=new LinkedHashMap<>(next.proceduralMeshErrors());
        procErrors.putAll(candidate.proceduralMeshErrors());

        var candidateCombined=new Snapshot(candidate.definitions(),next.errors(),next.revision(),next.textures(),
                candidate.customMeshes(),candidate.customMeshErrors(),procBindings,procErrors,next.requestEpoch());

        for(var entry:candidateCombined.definitions().entrySet()){
            var id=entry.getKey();
            if(next.errors().containsKey(id)||candidate.customMeshErrors().containsKey(id)||procErrors.containsKey(id))continue;
            try{
                validateInternal(entry.getValue(),candidateCombined);
                definitions.put(id,entry.getValue());
            }catch(RuntimeException error){errors.put(id,error.getMessage());}
        }
        var bindings=new LinkedHashMap<>(candidate.customMeshes());
        var mergedErrors=new LinkedHashMap<ResourceLocation,String>(candidate.customMeshErrors());
        procErrors.forEach(mergedErrors::putIfAbsent);
        errors.forEach(mergedErrors::putIfAbsent);

        for(var id:mergedErrors.keySet()){
            var oldDefinition=previous.definitions().get(id);
            if(oldDefinition!=null)definitions.putIfAbsent(id,oldDefinition);
            bindings.keySet().removeIf(key->key.startsWith(id.toString()+"|"));
            procBindings.keySet().removeIf(key->key.startsWith(id.toString()+"|"));
            var oldBindings=previous.customMeshes();
            for(var key:oldBindings.keySet()){
                if(key.startsWith(id.toString()+"|"))bindings.put(key,oldBindings.get(key));
            }
            var oldProcBindings=previous.proceduralMeshes();
            for(var key:oldProcBindings.keySet()){
                if(key.startsWith(id.toString()+"|"))procBindings.put(key,oldProcBindings.get(key));
            }
        }
        return new Snapshot(definitions,mergedErrors,next.revision(),next.textures(),bindings,mergedErrors,procBindings,mergedErrors,next.requestEpoch());
    }

    static Snapshot buildProceduralMeshes(Map<ResourceLocation,Definition> definitions,
                                          Map<ResourceLocation,String> errors,
                                          long revision,
                                          long requestEpoch,
                                          ProceduralMeshCache cache){
        var futures=new LinkedHashMap<ProceduralMeshCache.MeshCacheKey,CompletableFuture<ProceduralMeshData>>();
        var specToKey=new LinkedHashMap<Model.GeometrySpec,ProceduralMeshCache.MeshCacheKey>();

        for(var entry:definitions.entrySet()){
            if(errors.containsKey(entry.getKey()))continue;
            var definition=entry.getValue();
            for(var geomEntry:definition.geometries().entrySet()){
                var spec=geomEntry.getValue().spec();
                if(spec instanceof Model.MetaballMeshGeometry metaball){
                    if(metaball.resolution()<8||metaball.resolution()>24)continue;
                    var key=specToKey.computeIfAbsent(spec,s->{
                        return new ProceduralMeshCache.MeshCacheKey(requestEpoch,(long)s.hashCode(),metaball.resolution(),Model.SdfNormalMode.SMOOTH,s);
                    });
                    futures.computeIfAbsent(key,k->{
                        return cache.getOrBuildAsync(k,()->{
                            var tree=dev.archetype.vfx.core.ConformingTetrahedronMesher.lowerMetaballToSdf(metaball.balls(),metaball.smoothness());
                            var prepared=dev.archetype.vfx.core.StaticSdfMeshAdapter.prepare(tree,metaball.resolution(),Model.SdfNormalMode.SMOOTH);
                            var result=prepared.buildMesh(new dev.archetype.vfx.core.ConformingTetrahedronMesher(),350_000L,2);
                            return ProceduralMeshData.fromMeshResult(result);
                        });
                    });
                }else if(spec instanceof Model.SdfMeshGeometry sdf){
                    if(sdf.resolution()<8||sdf.resolution()>24)continue;
                    var key=specToKey.computeIfAbsent(spec,s->{
                        return new ProceduralMeshCache.MeshCacheKey(requestEpoch,(long)s.hashCode(),sdf.resolution(),sdf.normalMode(),s);
                    });
                    futures.computeIfAbsent(key,k->{
                        return cache.getOrBuildAsync(k,()->{
                            var prepared=dev.archetype.vfx.core.StaticSdfMeshAdapter.prepare(sdf.expressionTree(),sdf.resolution(),sdf.normalMode());
                            var result=prepared.buildMesh(new dev.archetype.vfx.core.ConformingTetrahedronMesher(),350_000L,2);
                            return ProceduralMeshData.fromMeshResult(result);
                        });
                    });
                }
            }
        }

        var payloads=new LinkedHashMap<ProceduralMeshCache.MeshCacheKey,ProceduralMeshData>();
        var buildErrors=new LinkedHashMap<ProceduralMeshCache.MeshCacheKey,String>();

        for(var fEntry:futures.entrySet()){
            var key=fEntry.getKey();
            try{
                ProceduralMeshData data=fEntry.getValue().join();
                if(data==null){
                    buildErrors.put(key,"Procedural mesh build returned null");
                }else{
                    payloads.put(key,data);
                }
            }catch(Exception ex){
                Throwable cause=ex instanceof CompletionException?ex.getCause():ex;
                buildErrors.put(key,cause!=null?cause.getMessage():ex.getMessage());
            }
        }

        var bindings=new LinkedHashMap<String,ProceduralMeshBinding>();
        var proceduralErrors=new LinkedHashMap<ResourceLocation,String>();
        var validDefinitions=new LinkedHashMap<ResourceLocation,Definition>(definitions);

        for(var entry:definitions.entrySet()){
            var defId=entry.getKey();
            if(errors.containsKey(defId))continue;
            var definition=entry.getValue();
            var candidateBindings=new LinkedHashMap<String,ProceduralMeshBinding>();
            String failure=null;

            for(var geomEntry:definition.geometries().entrySet()){
                var spec=geomEntry.getValue().spec();
                if(spec instanceof Model.MetaballMeshGeometry||spec instanceof Model.SdfMeshGeometry){
                    var key=specToKey.get(spec);
                    if(key==null){
                        failure="Procedural mesh spec failed preflight: "+geomEntry.getKey();
                        break;
                    }
                    var payload=payloads.get(key);
                    if(payload==null){
                        failure=buildErrors.getOrDefault(key,"Procedural mesh failed to build: "+geomEntry.getKey());
                        break;
                    }
                    candidateBindings.put(defId.toString()+"|"+geomEntry.getKey(),new ProceduralMeshBinding(key,payload));
                }
            }

            if(failure==null){
                bindings.putAll(candidateBindings);
            }else{
                proceduralErrors.put(defId,failure);
                validDefinitions.remove(defId);
            }
        }

        return new Snapshot(validDefinitions,errors,revision,Map.of(),Map.of(),Map.of(),bindings,proceduralErrors,requestEpoch);
    }

    public static Snapshot bindProceduralMeshesForTest(Map<ResourceLocation,Definition> definitions,
                                                       Map<ResourceLocation,String> errors,
                                                       long revision,
                                                       long requestEpoch,
                                                       ProceduralMeshCache cache){
        return buildProceduralMeshes(definitions,errors,revision,requestEpoch,cache);
    }

    public static long prepareEpochForTest(){
        return INSTANCE.allocateEpochAndInvalidateCache();
    }

    public static void applyCandidateForTest(Snapshot candidate){
        INSTANCE.apply(candidate,null,null);
    }
}
