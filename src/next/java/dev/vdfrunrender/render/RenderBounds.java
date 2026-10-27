package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Conservative world bounds at the displayed sub-tick. Sampling never advances Core or histories. */
public final class RenderBounds implements WakeSequencePlayback.BoundsConsumer {
    /**
     * Review F6: the backend OWNS the spline render state that bounds need, so
     * it passes its renderer here explicitly instead of a global hook (which
     * could read another backend's state). Standalone constructions (tests,
     * probes without a backend) leave this null and spline rows degrade to
     * unknown bounds — never to a wrong box.
     */
    private SplineMeshRenderer splineRenderer;
    public void attachSplineRenderer(SplineMeshRenderer renderer){ this.splineRenderer=renderer; }
    public interface DistortionBoundsProvider {
        void boundsInto(RenderBounds bounds, dev.archetype.vfx.core.Model.DistortionWaveGeometry wave,
                        dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample s, double[] basis,
                        VdfInstance effect, int row);
    }
    private DistortionBoundsProvider distortionBoundsProvider;
    public void attachDistortionBoundsProvider(DistortionBoundsProvider provider){ this.distortionBoundsProvider = provider; }
    private final AirTunnelRenderer airTunnelRenderer=new AirTunnelRenderer();
    private final GroundCompressionRenderer groundCompressionRenderer=new GroundCompressionRenderer();
    // G6-D (review vòng 3): identity index dùng chung cho bounds GPU — thay
    // quét O(N²) bằng rebuild + find O(1) trung bình (như renderer).
    private final GpuParticleRenderer.ParticleIdentityIndex gpuIdentityIndex=new GpuParticleRenderer.ParticleIdentityIndex(4096);
    double minX,minY,minZ,maxX,maxY,maxZ;
    boolean empty,unknown;
    private final double[] basis=new double[9],particle=new double[3];
    private String[] surfaceComponents=new String[0];
    private double[] surfaceMinX=new double[0],surfaceMinY=new double[0],surfaceMinZ=new double[0];
    private double[] surfaceMaxX=new double[0],surfaceMaxY=new double[0],surfaceMaxZ=new double[0],surfaceRadius=new double[0];
    private int[] surfaceResolution=new int[0];
    private int surfaceCount;
    public RenderBounds(){clear();}
    void clear(){minX=minY=minZ=Double.POSITIVE_INFINITY;maxX=maxY=maxZ=Double.NEGATIVE_INFINITY;empty=true;unknown=false;}
    public void reset(){clear();}
    public double minX() { return minX; }
    public double maxX() { return maxX; }
    public double minY() { return minY; }
    public double maxY() { return maxY; }
    public double minZ() { return minZ; }
    public double maxZ() { return maxZ; }
    public boolean isEmpty() { return empty; }
    public boolean isUnknown() { return unknown; }
    void include(double x,double y,double z,double rx,double ry,double rz){
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!Double.isFinite(rx)||!Double.isFinite(ry)||!Double.isFinite(rz)){unknown=true;return;}
        rx=Math.abs(rx);ry=Math.abs(ry);rz=Math.abs(rz);empty=false;
        minX=Math.min(minX,x-rx);minY=Math.min(minY,y-ry);minZ=Math.min(minZ,z-rz);
        maxX=Math.max(maxX,x+rx);maxY=Math.max(maxY,y+ry);maxZ=Math.max(maxZ,z+rz);
    }
    private void sphere(double x,double y,double z,double radius){include(x,y,z,radius,radius,radius);}
    @Override public void includeSphere(double x,double y,double z,double radius){sphere(x,y,z,radius);}
    /** G6-A: 8-corner AABB local transform — zero-alloc (scalar loop),
     *  đúng column-major quy ước backend (basis[0/3/6] cho X). */
    private static void customMeshBounds(RenderBounds bounds, dev.vdfrunrender.runtime.CustomMeshResources.CollectedMesh mesh,
                                         dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample s,double[] basis){
        double sx=s.scaleX,sy=s.scaleY,sz=s.scaleZ;
        for(int i=0;i<8;i++){
            double px=((i&1)==0?mesh.minX():mesh.maxX())*sx;
            double py=((i&2)==0?mesh.minY():mesh.maxY())*sy;
            double pz=((i&4)==0?mesh.minZ():mesh.maxZ())*sz;
            bounds.include(s.x+basis[0]*px+basis[3]*py+basis[6]*pz,
                s.y+basis[1]*px+basis[4]*py+basis[7]*pz,
                s.z+basis[2]*px+basis[5]*py+basis[8]*pz,0,0,0);
        }
    }
    /** G6-B: bounds PARTICLE_FIELD theo thiết kế bản 5.1 §4 */
    private static void particleFieldBounds(RenderBounds bounds, dev.archetype.vfx.core.Model.ParticleFieldGeometry field,
                                            dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample s, double[] basis) {
        double rField = Math.max(Math.abs(field.minRadius()), Math.abs(field.maxRadius()));
        double ad = (field.trajectory() == dev.archetype.vfx.core.Model.ParticleTrajectory.MEANDER)
                ? 0.25 * (field.maxRadius() - field.minRadius()) : 0.0;
        double adY = (field.trajectory() == dev.archetype.vfx.core.Model.ParticleTrajectory.MEANDER)
                ? 0.25 * (field.maxHeight() - field.minHeight()) : 0.0;
        double hx = rField + field.wobbleAmplitude() + ad;
        double hz = rField + field.wobbleAmplitude() + ad;
        double hy = (field.maxHeight() - field.minHeight()) * 0.5 + field.wobbleAmplitude() + adY;

        double Hx = hx * Math.abs(s.scaleX);
        double Hy = hy * Math.abs(s.scaleY);
        double Hz = hz * Math.abs(s.scaleZ);

        double clocY = ((field.minHeight() + field.maxHeight()) * 0.5) * s.scaleY;
        double cworldX = s.x + basis[3] * clocY;
        double cworldY = s.y + basis[4] * clocY;
        double cworldZ = s.z + basis[5] * clocY;

        double rboxX = Math.abs(basis[0]) * Hx + Math.abs(basis[3]) * Hy + Math.abs(basis[6]) * Hz;
        double rboxY = Math.abs(basis[1]) * Hx + Math.abs(basis[4]) * Hy + Math.abs(basis[7]) * Hz;
        double rboxZ = Math.abs(basis[2]) * Hx + Math.abs(basis[5]) * Hy + Math.abs(basis[8]) * Hz;

        double sMax = 0.05;
        if (!field.tiers().isEmpty()) {
            sMax = 0.0;
            for (var t : field.tiers()) {
                sMax = Math.max(sMax, t.baseSize() + t.sizeVariance());
            }
        }
        double rCorner = sMax * 0.7071067811865475;
        double rPad = rCorner * Math.max(Math.abs(s.scaleX), Math.max(Math.abs(s.scaleY), Math.abs(s.scaleZ)));

        bounds.include(cworldX, cworldY, cworldZ, rboxX + rPad, rboxY + rPad, rboxZ + rPad);
    }

    /** G6-C: bounds ELECTRIC_ARC_FIELD theo thiết kế bản 3 §4.3 — hộp bao
     *  khép kín: R_local = 2√2·maxRadius + (3√2/2)·jitter + (width·glowWidth)/2,
     *  scale qua max(|sx|,|sy|,|sz|), tâm tại vị trí component. */
    private static void electricArcBounds(RenderBounds bounds, dev.archetype.vfx.core.Model.ElectricArcFieldGeometry arc,
                                          dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample s) {
        double rLocal = 2.0 * Math.sqrt(2.0) * Math.abs(arc.maxRadius())
                + 1.5 * Math.sqrt(2.0) * arc.jitter()
                + (arc.width() * arc.glowWidth()) * 0.5;
        double h = rLocal * Math.max(Math.abs(s.scaleX), Math.max(Math.abs(s.scaleY), Math.abs(s.scaleZ)));
        bounds.include(s.x, s.y, s.z, h, h, h);
    }
    private void box(double x,double y,double z,double rx,double ry,double rz){
        rx=Math.abs(rx);ry=Math.abs(ry);rz=Math.abs(rz);
        include(x,y,z,Math.abs(basis[0])*rx+Math.abs(basis[3])*ry+Math.abs(basis[6])*rz,
            Math.abs(basis[1])*rx+Math.abs(basis[4])*ry+Math.abs(basis[7])*rz,
            Math.abs(basis[2])*rx+Math.abs(basis[5])*ry+Math.abs(basis[8])*rz);
    }
    public void sample(VdfInstance e,float fraction){
        clear();var d=e.definition();
        for(int row=0;row<e.current.count;row++){
            var component=d.components().get(e.current.ids[row]);var geometry=d.geometries().get(component.geometry()).spec();
            if (geometry instanceof RibbonGeometry
                    || geometry instanceof ClothGeometry
                    || geometry instanceof RodGeometry
                    || component.emission().particleSimulation() != null
                    || e.current.states[row] != ComponentStatus.ACTIVE
                    || e.current.emitted[row] == 0) continue;
            e.sampleComponent(row,fraction);var s=e.sample;
            if(s.opacity<=0||s.scaleX==0||s.scaleY==0||s.scaleZ==0)continue;
            double x=s.scaleX,y=s.scaleY,z=s.scaleZ;
            if(geometry instanceof BillboardGeometry){
                x*=s.geomParam0;y*=s.geomParam1;
                if(e.pointBeam!=null&&!PointBeam.isPort(component.id())){
                    var link=e.pointBeam;if(link.visible){sphere(link.sx,link.sy,link.sz,Math.abs(x)*.5);sphere(link.tx,link.ty,link.tz,Math.abs(x)*.5);}
                }else if(BeamBillboard.enabled(d)){
                    TransformAssembler.into(s,e.pose.basis,e.core().orientationSpace(component)!=Space.WORLD,basis);e.transformAttachmentBasis(basis,fraction);
                    double length=Math.hypot(Math.hypot(basis[6],basis[7]),basis[8]),end=s.scaleZ*s.geomParam1/length;
                    sphere(s.x,s.y,s.z,Math.abs(x)*.5);sphere(s.x+basis[6]*end,s.y+basis[7]*end,s.z+basis[8]*end,Math.abs(x)*.5);
                }else{
                    // All camera rolls fit this sphere. Flame sheets start at the bottom and bend/lift on CPU.
                    double radius=FlameBillboard.enabled(d)?Math.hypot(.663*x,1.04*y):Math.hypot(x,y)*.5;
                    sphere(s.x,s.y,s.z,radius);
                }
            }else{
                TransformAssembler.into(s,e.pose.basis,e.core().orientationSpace(component)!=Space.WORLD,basis);e.transformAttachmentBasis(basis,fraction);
                if(ShockwaveDome.enabled(d)){
                    Double rcVal = d.defaultParameters().get("rc");
                    double rc = rcVal != null ? rcVal.doubleValue() : 1.2;
                    Double epsVal = d.defaultParameters().get("epsilon");
                    double eps = epsVal != null ? epsVal.doubleValue() : 1.0;
                    Double lenVal = d.defaultParameters().get("length");
                    double len = lenVal != null ? lenVal.doubleValue() : 2.0;
                    double maxR=dev.archetype.vfx.core.wake.QuadricProfileMath.radiusAt(len,rc,eps)*Math.max(Math.abs(s.scaleX),Math.abs(s.scaleY));
                    double length=len*Math.abs(s.scaleZ);
                    double dirLen=Math.hypot(Math.hypot(basis[6],basis[7]),basis[8]);
                    double invDirLen=dirLen>1e-12?1.0/dirLen:1.0;
                    double zx=basis[6]*invDirLen,zy=basis[7]*invDirLen,zz=basis[8]*invDirLen;
                    double bx=s.x-zx*length,by=s.y-zy*length,bz=s.z-zz*length;
                    sphere(s.x,s.y,s.z,maxR);
                    sphere(bx,by,bz,maxR);
                }
                else if(geometry instanceof SphereGeometry){box(s.x,s.y,s.z,x*s.geomParam0,y*s.geomParam0,z*s.geomParam0);}
                else if(geometry instanceof CubeGeometry){box(s.x,s.y,s.z,x*s.geomParam0*.5,y*s.geomParam0*.5,z*s.geomParam0*.5);}
                else if(geometry instanceof PyramidGeometry){
                    box(s.x,s.y,s.z,x*s.geomParam0*.5,y*s.geomParam1*.5,z*s.geomParam0*.5);
                }
                else if(geometry instanceof ConeGeometry){
                    box(s.x,s.y,s.z,x*s.geomParam0,y*s.geomParam1*.5,z*s.geomParam0);
                }
                else if(geometry instanceof AnnulusGeometry annulus){
                    double radial=Math.max(Math.abs(s.geomParam0),Math.abs(s.geomParam1));
                    planarBox(s,annulus.plane(),radial,0);
                }
                else if(geometry instanceof ArcBladeGeometry arc){
                    double radial=Math.abs(s.geomParam0)+Math.abs(s.geomParam1)*.5;
                    planarBox(s,arc.plane(),radial,Math.abs(arc.thickness())*.5);
                }
                else if(geometry instanceof RingShellGeometry shell){
                    double radial=Math.abs(s.geomParam0)+Math.abs(s.geomParam1)*.5;
                    double axial=shell.topology()==RingShellTopology.TORUS
                            ?Math.abs(shell.height())*.5:Math.abs(shell.height());
                    planarBox(s,shell.plane(),radial,axial);
                }
                else if(geometry instanceof DirectionalHullGeometry hull){
                    double radial=0,axial=0,pivot=hull.pivot()==GeometryPivot.CENTER?.5:0;
                    for(var key:hull.profile()){radial=Math.max(radial,Math.abs(key.value()));axial=Math.max(axial,Math.abs(key.time()-pivot));}
                    box(s.x,s.y,s.z,x*s.geomParam1*radial,y*s.geomParam1*radial,z*s.geomParam0*axial);
                    // Textured hulls currently use the backend's flat XY fallback.
                    if(d.materials().get(component.material()).spec().texture()!=null)box(s.x,s.y,s.z,x*s.geomParam1*.5,y*s.geomParam1*.5,0);
                }
                else if(geometry instanceof SplineMeshGeometry spline){
                    // G4 design v3: world bounds use the SAME transform as
                    // submission — worldVertex = position + basis×(signedScale×local)
                    // — read from the prepared render state owned by the
                    // ATTACHED backend renderer (review F6: no global hook).
                    // Review v4: ALWAYS re-prepare before enclosing — a row's
                    // state may exist for this geometry with STALE dynamic
                    // control points (standalone RenderBounds path skips the
                    // backend's per-frame prepare loop). Re-preparing deforms
                    // once per select() call, which is the same cost class as
                    // the backend's own prepare.
                    if(splineRenderer!=null){
                        e.sampleComponent(row,fraction);
                        splineRenderer.prepare(e,row,e.sample);
                        splineRenderer.boundsInto(this,e,row,s,basis);
                    }else unknown=true;
                }
                else if(geometry instanceof CustomMeshGeometry){
                    // G6-A: bounds đọc payload PIN theo instance (không cần
                    // renderer hook — không prepared state); transform 8 corner
                    // đúng column-major quy ước backend.
                    var pinned=e.pinnedCustomMesh(component.geometry());
                    if(pinned!=null)customMeshBounds(this,pinned,s,basis);
                    else unknown=true;
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.MetaballMeshGeometry
                        || geometry instanceof dev.archetype.vfx.core.Model.SdfMeshGeometry){
                    // G6-E/F: bounds đọc payload PIN theo instance; dùng tọa độ scalar đã sample
                    // s.x, s.y, s.z và signed scale — không cấp phát Vec3 trong render loop.
                    var pinned=e.pinnedProceduralMesh(component.geometry());
                    if(pinned!=null)ProceduralMeshRenderer.boundsInto(this,pinned.payload(),s.x,s.y,s.z,basis,s.scaleX,s.scaleY,s.scaleZ);
                    else unknown=true;
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.ParticleFieldGeometry field){
                    // G6-B: bounds PARTICLE_FIELD theo thiết kế bản 5.1 §4
                    particleFieldBounds(this, field, s, basis);
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.ElectricArcFieldGeometry arc){
                    // G6-C: bounds ELECTRIC_ARC_FIELD theo thiết kế bản 3 §4.3
                    electricArcBounds(this, arc, s);
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.VolumeFieldGeometry volume){
                    // Volume support is enclosed by its local outer AABB, transformed with the same
                    // basis and signed sample scale used by VolumeSliceInput/VolumeSliceBatch.
                    box(s.x,s.y,s.z,x*volume.radius(),y*volume.height()*.5,z*volume.radius());
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.DistortionWaveGeometry wave){
                    // G6-G Phase 2: bounds DISTORTION_WAVE (P' world vertices for solvers, R_bound for ring)
                    if(distortionBoundsProvider != null){
                        distortionBoundsProvider.boundsInto(this, wave, s, basis, e, row);
                    } else {
                        double maxScale = Math.max(Math.abs(s.scaleX), Math.max(Math.abs(s.scaleY), Math.abs(s.scaleZ)));
                        double rBound = wave.maxRadius() * maxScale;
                        include(s.x, s.y, s.z, rBound, rBound, rBound);
                    }
                }
                else if(geometry instanceof dev.archetype.vfx.core.Model.GpuParticleGeometry){
                    // G6-D (lỗi 1): bounds GPU particle tính ở block riêng sau
                    // loop (theo render snapshot pools) — không đánh unknown.
                }else unknown=true;
            }
        }
        // G6-D (review vòng 3 việc 1): bounds GPU particle — bao ĐÚNG hình
        // thực tế: (a) sample scale riêng TỪNG EMITTER (không dùng e.sample
        // cuối vòng lặp); (b) size LUT lấy MAX trên dải tuổi nội suy
        // [prevAge..currAge] (LUT có thể phình giữa — max là chặn trên an
        // toàn); (c) identity index O(1) thay O(N²); (d) hạt newborn dùng
        // previousPos CÙNG curr-origin (renderer cũng vậy) + prev endpoint
        // fallback khi prev pool rỗng; (e) vị trí tại fraction nội suy
        // [0..1] bao hai endpoint (lerp lồi).
        {
            var playback=e.core().gpuParticles();
            if(playback!=null&&playback.count>0){
                for(int i=0;i<playback.count;i++){
                    var pool=e.gpuCurrPool(i);var prev=e.gpuPrevPool(i);
                    if(pool==null||pool.aliveCount<=0)continue;
                    var spec=playback.specs[i];
                    // Sample transform THEO EMITTER: tìm row component tương ứng.
                    var componentId=playback.componentIds[i];
                    double sx=1,sy=1,sz=1;
                    for(int r=0;r<e.current.count;r++){
                        if(e.current.ids[r]!=null&&componentId.equals(e.definition().components().get(e.current.ids[r]).id())){
                            e.sampleComponent(r,fraction);
                            sx=e.sample.scaleX;sy=e.sample.scaleY;sz=e.sample.scaleZ;
                            break;
                        }
                    }
                    double scaleMax=Math.max(Math.abs(sx),Math.max(Math.abs(sy),Math.abs(sz)));
                    if(scaleMax<=0)continue;
                    var lut=spec.sizeOverLife();
                    // Rebuild identity index 1 lần cho prev pool (O(N)).
                    boolean prevAvailable=prev!=null&&prev!=pool&&prev.aliveCount>0;
                    if(prevAvailable)gpuIdentityIndex.rebuild(prev);
                    for(int j=0;j<pool.aliveCount;j++){
                        float currAge=pool.age[j];
                        float lifetime=pool.lifetime[j];
                        // prevAge: khớp identity qua index; newborn fallback currPool.previousAge.
                        float prevAge;
                        int match=-1;
                        if(prevAvailable){
                            match=gpuIdentityIndex.find(pool.spawnIndices[j],pool.phaseVisits[j]);
                            prevAge=match>=0?prev.age[match]:(pool.previousAge!=null?pool.previousAge[j]:currAge);
                        }else{
                            prevAge=pool.previousAge!=null?pool.previousAge[j]:currAge;
                        }
                        // Size = MAX curve trên dải normalized-age nội suy
                        // [a0..a1] — CurveSampling.sampleScalar ưu tiên
                        // AUTHORED KEYFRAMES (đỉnh hẹp giữa các ô LUT được
                        // giữ). Mọi Interpolation hiện có đơn điệu trên [0,1]
                        // ⇒ max trên [a0,a1] nằm tại: hai đầu dải + mọi KEY
                        // trong dải (không cần quét thêm mốc nội suy).
                        float sizeMax=pool.size[j];
                        if(lut!=null&&lifetime>0){
                            float a0=Math.clamp(Math.min(prevAge,currAge)/lifetime,0,1);
                            float a1=Math.clamp(Math.max(prevAge,currAge)/lifetime,0,1);
                            float maxS=Math.max(lut.sample(a0),lut.sample(a1));
                            // Fix chính thức: authored keys trong dải — chặn trên
                            // chính xác (mọi Interpolation đơn điệu trên từng đoạn);
                            // đỉnh hẹp giữa các texel LUT được bao.
                            for(var key:lut.keyframes()){
                                float kt=(float)key.time();
                                if(kt>=a0&&kt<=a1)maxS=Math.max(maxS,(float)key.value());
                            }
                            // Keyframe rỗng ⇒ curve thuần LUT: bao theo đoạn
                            // LUT tương ứng dải (interpolation giữa texel
                            // đơn điệu ⇒ max tại texel đầu/cuối của từng đoạn).
                            if(lut.keyframes().isEmpty()){
                                float[] samples=lut.lut();
                                int t0=(int)Math.floor(a0*(samples.length-1));
                                int t1=(int)Math.ceil(a1*(samples.length-1));
                                for(int li=Math.max(0,t0);li<=Math.min(samples.length-1,t1);li++)maxS=Math.max(maxS,samples[li]);
                            }
                            sizeMax=pool.baseSize[j]*maxS;
                        }
                        double r=sizeMax*scaleMax*0.7071067811865476;
                        // Endpoint curr (fraction=1) — prev-origin CỦA NEWBORN
                        // phải là curr-origin (previousPos thuộc curr space).
                        double wx=e.gpuCurrOriginX(i)+pool.posX[j];
                        double wy=e.gpuCurrOriginY(i)+pool.posY[j];
                        double wz=e.gpuCurrOriginZ(i)+pool.posZ[j];
                        include(wx,wy,wz,r,r,r);
                        // Endpoint prev (fraction=0).
                        if(match>=0){
                            double px=e.gpuPrevOriginX(i)+prev.posX[match];
                            double py=e.gpuPrevOriginY(i)+prev.posY[match];
                            double pz=e.gpuPrevOriginZ(i)+prev.posZ[match];
                            include(px,py,pz,r,r,r);
                        }else{
                            // Newborn (không có trong prev): previousPos thuộc
                            // CURR space (Core đã rebase cùng origin) — dùng
                            // curr-origin, KHÔNG phải prev-origin.
                            double px=e.gpuCurrOriginX(i)+pool.previousPosX[j];
                            double py=e.gpuCurrOriginY(i)+pool.previousPosY[j];
                            double pz=e.gpuCurrOriginZ(i)+pool.previousPosZ[j];
                            include(px,py,pz,r,r,r);
                        }
                    }
                }
            }
        }
        var p=e.previousParticles;var c=e.currentParticles;double time=p.effectTime+(c.effectTime-p.effectTime)*fraction;
        accumulateFluidSurfaceBounds(e,d,time,fraction);
        for(int row=0;row<c.count;row++){
            if(time+1e-12<c.effectTime-c.age[row])continue;
            int before=e.sampleParticlePosition(row,fraction,particle);
            double size=before<0?c.size[row]:p.size[before]+(c.size[row]-p.size[before])*fraction;
            var component=d.components().get(c.componentIds[row]);var geometry=d.geometries().get(component.geometry()).spec();
            double radius;
            if(geometry instanceof SphereGeometry shape)radius=Math.abs(size*shape.radius());
            else if(geometry instanceof BillboardGeometry shape)radius=Math.abs(size)*Math.hypot(shape.width(),shape.height())*.5;
            else{unknown=true;continue;}
            if(FluidDroplet.isSphereFluid(d,component)){
                var fluid=component.emission().particleSimulation().fluid();
                if(fluid.surface()!=null)continue;
            }
            sphere(particle[0],particle[1],particle[2],radius);
        }
        if(e.ribbons!=null)for(var channel:e.ribbons.channels())ribbon(e.ribbons.frame(channel,e,fraction),channel.spec.smooth());
        if(e.particleFeatures!=null)for(int row=0;row<e.trails.count;row++)ribbon(e.particleFeatures.trail(row,fraction),false);
        if(e.airTunnelPlayback!=null){
            double airTime=e.previous.effectTime+(e.current.effectTime-e.previous.effectTime)*fraction;
            airTunnelRenderer.accumulateBounds(this,e.airTunnelPlayback,airTime,true,true);
            if(e.groundCompressionPlayback!=null)groundCompressionRenderer.accumulateBounds(e.groundCompressionPlayback,airTime,this);
        }
        if(e.airTunnelPlayback==null&&e.aerodynamicMailbox!=null){
            var snapshot=e.aerodynamicMailbox.getReaderBuffer();
            if(snapshot!=null&&snapshot.active){
                double hx=snapshot.shockApexX,hy=snapshot.shockApexY,hz=snapshot.shockApexZ;
                int headRow=e.findBoundOrHeadRow(e.current);
                if(headRow>=0&&e.isBoundComponentAlive(e.current)){
                    e.sampleComponent(headRow,fraction);
                    hx=e.sample.x;hy=e.sample.y;hz=e.sample.z;
                }
                accumulateAerodynamicSnapshot(snapshot,hx,hy,hz);
            }
        }
        if(e.airTunnelPlayback==null&&e.wakePlayback!=null&&e.wakePlayback.hasActiveTail()){
            double tRender=e.previous.effectTime+(e.current.effectTime-e.previous.effectTime)*fraction;
            e.wakePlayback.prepareSubtick(tRender);
            if(e.wakePlayback.getVisibleDomeCount()>0){
                Double rcVal = d.defaultParameters().get("wake_rc");
                if (rcVal == null) rcVal = d.defaultParameters().get("rc");
                double rc = rcVal != null ? rcVal.doubleValue() : 1.2;

                Double epsVal = d.defaultParameters().get("wake_epsilon");
                if (epsVal == null) epsVal = d.defaultParameters().get("epsilon");
                double eps = epsVal != null ? epsVal.doubleValue() : 1.0;

                Double lenVal = d.defaultParameters().get("wake_length");
                if (lenVal == null) lenVal = d.defaultParameters().get("length");
                double len = lenVal != null ? lenVal.doubleValue() : 2.0;

                double maxMeshR=dev.archetype.vfx.core.wake.QuadricProfileMath.radiusAt(len,rc,eps);

                Double scaleRVal = d.defaultParameters().get("wake_scale_radius");
                double scaleR = scaleRVal != null ? scaleRVal.doubleValue() : 1.0;

                Double scaleLVal = d.defaultParameters().get("wake_scale_length");
                double scaleL = scaleLVal != null ? scaleLVal.doubleValue() : 1.0;

                e.wakePlayback.accumulateBounds(this,scaleR,scaleL,maxMeshR,len);
            }
        }
        if (e.currentMesh != null && e.currentMesh.count() > 0) {
            Vec3 origin = e.placementPosition(fraction);
            for (int m = 0; m < e.currentMesh.count(); m++) {
                var curr = e.currentMesh.entry(m);
                if (curr.activeVertexCount() == 0) continue;
                var prev = (e.previousMesh != null) ? e.previousMesh.find(curr.componentId()) : null;
                double lMinX = curr.minX(), lMinY = curr.minY(), lMinZ = curr.minZ();
                double lMaxX = curr.maxX(), lMaxY = curr.maxY(), lMaxZ = curr.maxZ();
                if (prev != null && prev.activeVertexCount() > 0) {
                    lMinX = Math.min(lMinX, prev.minX());
                    lMinY = Math.min(lMinY, prev.minY());
                    lMinZ = Math.min(lMinZ, prev.minZ());
                    lMaxX = Math.max(lMaxX, prev.maxX());
                    lMaxY = Math.max(lMaxY, prev.maxY());
                    lMaxZ = Math.max(lMaxZ, prev.maxZ());
                }
                double centerX = origin.x + (lMinX + lMaxX) * 0.5;
                double centerY = origin.y + (lMinY + lMaxY) * 0.5;
                double centerZ = origin.z + (lMinZ + lMaxZ) * 0.5;
                double halfX = (lMaxX - lMinX) * 0.5;
                double halfY = (lMaxY - lMinY) * 0.5;
                double halfZ = (lMaxZ - lMinZ) * 0.5;
                include(centerX, centerY, centerZ, halfX, halfY, halfZ);
            }
        }
    }
    private void planarBox(dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample sample,
                           GeometryPlane plane,double radial,double axial){
        double x=sample.scaleX,y=sample.scaleY,z=sample.scaleZ;
        switch(plane){
            case XY -> box(sample.x,sample.y,sample.z,x*radial,y*radial,z*axial);
            case XZ -> box(sample.x,sample.y,sample.z,x*radial,y*axial,z*radial);
            case YZ -> box(sample.x,sample.y,sample.z,x*axial,y*radial,z*radial);
        }
    }
    private void accumulateFluidSurfaceBounds(VdfInstance effect,Definition definition,double renderTime,float fraction){
        surfaceCount=0;var particles=effect.currentParticles;
        for(int row=0;row<particles.count;row++){
            if(renderTime+1e-12<particles.effectTime-particles.age[row])continue;
            String componentId=particles.componentIds[row];var component=definition.components().get(componentId);
            var simulation=component.emission().particleSimulation();
            if(simulation==null||simulation.fluid()==null||simulation.fluid().surface()==null)continue;
            int group=0;while(group<surfaceCount&&!surfaceComponents[group].equals(componentId))group++;
            if(group==surfaceCount){ensureSurfaceCapacity(surfaceCount+1);surfaceComponents[group]=componentId;
                surfaceRadius[group]=simulation.fluid().smoothingRadius();surfaceResolution[group]=simulation.fluid().surface().resolution();
                surfaceMinX[group]=surfaceMinY[group]=surfaceMinZ[group]=Double.POSITIVE_INFINITY;
                surfaceMaxX[group]=surfaceMaxY[group]=surfaceMaxZ[group]=Double.NEGATIVE_INFINITY;surfaceCount++;}
            effect.sampleParticlePosition(row,fraction,particle);
            surfaceMinX[group]=Math.min(surfaceMinX[group],particle[0]);surfaceMinY[group]=Math.min(surfaceMinY[group],particle[1]);surfaceMinZ[group]=Math.min(surfaceMinZ[group],particle[2]);
            surfaceMaxX[group]=Math.max(surfaceMaxX[group],particle[0]);surfaceMaxY[group]=Math.max(surfaceMaxY[group],particle[1]);surfaceMaxZ[group]=Math.max(surfaceMaxZ[group],particle[2]);
        }
        for(int group=0;group<surfaceCount;group++){
            double h=surfaceRadius[group];double span=Math.max(surfaceMaxX[group]-surfaceMinX[group],
                    Math.max(surfaceMaxY[group]-surfaceMinY[group],surfaceMaxZ[group]-surfaceMinZ[group]));
            double cell=(span+2*h)/(surfaceResolution[group]-1.0);double halo=h+Math.sqrt(3)*cell;
            double cx=(surfaceMinX[group]+surfaceMaxX[group])*.5,cy=(surfaceMinY[group]+surfaceMaxY[group])*.5,cz=(surfaceMinZ[group]+surfaceMaxZ[group])*.5;
            include(cx,cy,cz,(surfaceMaxX[group]-surfaceMinX[group])*.5+halo,
                    (surfaceMaxY[group]-surfaceMinY[group])*.5+halo,(surfaceMaxZ[group]-surfaceMinZ[group])*.5+halo);
        }
    }
    private void ensureSurfaceCapacity(int needed){
        if(surfaceComponents.length>=needed)return;int capacity=Math.max(needed,Math.max(4,surfaceComponents.length*2));
        surfaceComponents=java.util.Arrays.copyOf(surfaceComponents,capacity);
        surfaceMinX=java.util.Arrays.copyOf(surfaceMinX,capacity);surfaceMinY=java.util.Arrays.copyOf(surfaceMinY,capacity);surfaceMinZ=java.util.Arrays.copyOf(surfaceMinZ,capacity);
        surfaceMaxX=java.util.Arrays.copyOf(surfaceMaxX,capacity);surfaceMaxY=java.util.Arrays.copyOf(surfaceMaxY,capacity);surfaceMaxZ=java.util.Arrays.copyOf(surfaceMaxZ,capacity);
        surfaceRadius=java.util.Arrays.copyOf(surfaceRadius,capacity);surfaceResolution=java.util.Arrays.copyOf(surfaceResolution,capacity);
    }
    void ribbon(RibbonTrails.TrailFrame f,boolean smooth){
        if(f.count<2)return;
        for(int i=0;i<f.count;i++)sphere(f.x[i],f.y[i],f.z[i],Math.abs(f.width[i])*.5);
        if(!smooth)return;
        // The Hermite curve lies inside its equivalent Bezier control hull; include those controls
        // plus the largest endpoint width. This covers overshoot between the stored trail points.
        for(int i=0;i<f.count-1;i++){
            int prev=Math.max(0,i-1),next=Math.min(f.count-1,i+2);
            double length=distance(f,i,i+1),d0=distance(f,prev,i+1),d1=distance(f,i,next);
            double m0=d0>1e-12?Math.min(.5,length*.75/d0)/3:0,m1=d1>1e-12?Math.min(.5,length*.75/d1)/3:0;
            double width=Math.max(Math.abs(f.width[i]),Math.abs(f.width[i+1]))*.5;
            sphere(f.x[i]+(f.x[i+1]-f.x[prev])*m0,f.y[i]+(f.y[i+1]-f.y[prev])*m0,f.z[i]+(f.z[i+1]-f.z[prev])*m0,width);
            sphere(f.x[i+1]-(f.x[next]-f.x[i])*m1,f.y[i+1]-(f.y[next]-f.y[i])*m1,f.z[i+1]-(f.z[next]-f.z[i])*m1,width);
        }
    }
    private static double distance(RibbonTrails.TrailFrame f,int a,int b){return Math.hypot(Math.hypot(f.x[a]-f.x[b],f.y[a]-f.y[b]),f.z[a]-f.z[b]);}
    double distanceSquared(double x,double y,double z){
        double dx=Math.max(Math.max(minX-x,0),x-maxX),dy=Math.max(Math.max(minY-y,0),y-maxY),dz=Math.max(Math.max(minZ-z,0),z-maxZ);
        return dx*dx+dy*dy+dz*dz;
    }
    public void accumulateAerodynamicSnapshot(dev.archetype.vfx.core.wake.AerodynamicSnapshot snapshot, float fraction) {
        if (snapshot == null || !snapshot.active) return;
        accumulateAerodynamicSnapshot(snapshot, snapshot.shockApexX, snapshot.shockApexY, snapshot.shockApexZ);
    }

    public void accumulateAerodynamicSnapshot(dev.archetype.vfx.core.wake.AerodynamicSnapshot snapshot, double hx, double hy, double hz) {
        if (snapshot == null || !snapshot.active) return;
        if(snapshot.stylePresetOrdinal==FlowCutRenderer.PRESET_ORDINAL){
            FlowCutRenderer.accumulateBounds(this,snapshot,hx,hy,hz);
            return;
        }
        double sRadius = snapshot.visualScaleRadius > 0.0 ? snapshot.visualScaleRadius : 1.0;
        double sLength = snapshot.visualScaleLength > 0.0 ? snapshot.visualScaleLength : 1.0;

        if (snapshot.projectileAlive && snapshot.mach > 1.0) {
            double dirX = snapshot.shockDirX, dirY = snapshot.shockDirY, dirZ = snapshot.shockDirZ;
            double dirLen = Math.hypot(Math.hypot(dirX, dirY), dirZ);
            if (dirLen > 1e-12) {
                dirX /= dirLen; dirY /= dirLen; dirZ /= dirLen;
            } else {
                dirX = 0; dirY = 0; dirZ = 1;
            }

            if (snapshot.regime == dev.archetype.vfx.core.wake.ShockRegime.DETACHED_BOW) {
                double delta = Math.clamp(snapshot.shockDetachmentDelta, 0.0, 100.0);
                double bowApexX = hx + dirX * delta;
                double bowApexY = hy + dirY * delta;
                double bowApexZ = hz + dirZ * delta;

                double kappa = snapshot.shockKappa;
                double eps = snapshot.shockEccentricity;
                double rc = kappa > 1e-6 ? (1.0 / kappa) : 1.2;
                rc = Math.clamp(rc, 0.05, 100.0);
                if (!Double.isFinite(eps) || eps < 0.0) eps = 1.1;
                eps = Math.clamp(eps, 0.0, 10.0);

                double rawRb = Math.clamp(snapshot.baseRadius, 0.05, 100.0);
                double physLen = AttachedShockRenderer.computeDetachedBowPhysicalLength(snapshot);
                double visLen = AttachedShockRenderer.computeDetachedBowLength(snapshot);
                double physBaseR = dev.archetype.vfx.core.wake.QuadricProfileMath.radiusAt(physLen, rc, eps);
                double maxR = Math.max(rawRb, physBaseR) * sRadius;

                // Enclose bow apex forward and bow base rearward (-dir)
                sphere(bowApexX, bowApexY, bowApexZ, maxR);
                sphere(bowApexX - dirX * visLen, bowApexY - dirY * visLen, bowApexZ - dirZ * visLen, maxR);
            } else if (snapshot.regime == dev.archetype.vfx.core.wake.ShockRegime.ATTACHED_CONICAL) {
                double machAngle = Math.asin(1.0 / Math.max(1.0, snapshot.mach));
                double betaMax = Math.toRadians(89.0);
                if (machAngle <= betaMax) {
                    double shockLen = AttachedShockRenderer.computeConicalShockLength(snapshot);
                    double baseRadius = AttachedShockRenderer.computeConicalShockBaseRadius(snapshot);
                    double maxR = Math.max(snapshot.baseRadius * sRadius, baseRadius);

                    // Enclose apex and rearward base (-dir)
                    sphere(hx, hy, hz, maxR);
                    sphere(hx - dirX * shockLen, hy - dirY * shockLen, hz - dirZ * shockLen, maxR);
                }
            }
        }
        if (snapshot.sheathPolyline != null && snapshot.sheathPolyline.getPointCount() >= 2) {
            int count = snapshot.sheathPolyline.getPointCount();
            double sheathR = 1.35 * Math.max(0.05, snapshot.baseRadius * sRadius);
            if (Double.isFinite(hx) && Double.isFinite(hy) && Double.isFinite(hz)) {
                sphere(hx, hy, hz, sheathR);
            }
            for (int i = 0; i < count; i++) {
                sphere(snapshot.sheathPolyline.getPosX(i),
                        snapshot.sheathPolyline.getPosY(i),
                        snapshot.sheathPolyline.getPosZ(i),
                        sheathR);
            }
        }
        if (snapshot.activePulseCount > 0) {
            for (int i = 0; i < snapshot.activePulseCount; i++) {
                float maxLife = snapshot.pulseMaxLifetime[i];
                float age = snapshot.pulseAge[i];
                if (age < maxLife) {
                    float relAge = Math.clamp(age / maxLife, 0.0f, 1.0f);
                    double rawBirthRb = Math.max(0.05, (double) snapshot.pulseBaseRadius[i]);
                    double currentRadius = rawBirthRb * sRadius * (1.0 + 1.5 * relAge);
                    double currentLength = Math.max(0.4, rawBirthRb * 2.5) * (1.0 + 0.5 * relAge) * sLength;

                    double px = snapshot.pulsePosX[i];
                    double py = snapshot.pulsePosY[i];
                    double pz = snapshot.pulsePosZ[i];

                    float pDirX = snapshot.pulseDirX[i];
                    float pDirY = snapshot.pulseDirY[i];
                    float pDirZ = snapshot.pulseDirZ[i];
                    double pDirLen = Math.hypot(Math.hypot(pDirX, pDirY), pDirZ);
                    if (pDirLen > 1e-12) {
                        pDirX = (float) (pDirX / pDirLen);
                        pDirY = (float) (pDirY / pDirLen);
                        pDirZ = (float) (pDirZ / pDirLen);
                    } else {
                        pDirX = 0; pDirY = 0; pDirZ = 1;
                    }

                    // Enclose entire pulse capsule along axis with currentRadius
                    sphere(px, py, pz, currentRadius);
                    sphere(px - pDirX * currentLength, py - pDirY * currentLength, pz - pDirZ * currentLength, currentRadius);
                }
            }
        }
    }
    AABB aabb(){return new AABB(minX-.02,minY-.02,minZ-.02,maxX+.02,maxY+.02,maxZ+.02);}
}
