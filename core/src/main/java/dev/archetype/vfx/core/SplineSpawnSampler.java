package dev.archetype.vfx.core;

/** Per-emitter distance table over the same sampled local centerline used by SPLINE_MESH. */
public final class SplineSpawnSampler {
    private final int count,subdivisions,rings;
    private final double[] points,lastPoints,centers,distance;
    private final double[] sampleParameters;
    private final SplineFrameBuffer frames;
    private final Model.SplineMeshGeometry frameSeedGeometry;
    private Model.SplineMeshGeometry preparedGeometry;
    private double[] preparedParameters,preparedTime;
    private boolean prepared;
    private int sampleRing;
    private double sampleWeight;
    private final double[] surfaceSections,surfacePositions;
    private final int surfaceSides;
    private final double[] surfaceNormals,sectionNormals;
    private final float[] wavedPositions;
    private float amplitude,frequency,wavePhase,waveTime;
    private float cachedAmplitude=Float.NaN,cachedFrequency,cachedPhase,cachedTime;
    private double surfaceWidth=Double.NaN,surfaceDepth,surfaceTwist;
    private double width,depth,twist;
    private final SplineSectionMorphPlan morph;
    private final double[] morphScratch,morphFactors,areaCdf;
    private double morphProgress,cachedMorphProgress=Double.NaN;
    private boolean areaDirty=true;
    public SplineSpawnSampler(Model.SplineMeshGeometry geometry) {
        this(geometry,false);
    }
    public SplineSpawnSampler(Model.SplineMeshGeometry geometry,boolean framed) {
        this(geometry,framed,false);
    }
    public SplineSpawnSampler(Model.SplineMeshGeometry geometry,boolean framed,boolean surface) {
        this(geometry,framed,surface,false);
    }
    /** Evaluated adapters may animate a zero-authored wave through presentation drivers. */
    public SplineSpawnSampler(Model.SplineMeshGeometry geometry,boolean framed,boolean surface,boolean reserveWaveBuffers) {
        count=geometry.controlPoints().size();subdivisions=geometry.subdivisions();sampleParameters=SplineSampling.parameters(geometry);rings=sampleParameters.length;
        points=new double[count*3];lastPoints=new double[points.length];centers=new double[rings*3];distance=new double[rings];
        for(int i=0;i<count;i++){var p=geometry.controlPoints().get(i);points[i*3]=p.x();points[i*3+1]=p.y();points[i*3+2]=p.z();}
        frameSeedGeometry=geometry;
        frames=framed?(geometry.adaptiveSampling()==null?SplineFrameBuffer.forCurve(points,count,subdivisions):SplineFrameBuffer.forCurve(points,count,sampleParameters)):null;
        if(surface) {
            SplineMeshSection.validateSurfaceSource(geometry);
            if(!framed)throw new IllegalArgumentException("Surface sampling requires frames");
            morph=geometry.sectionMorph().isEmpty()?null:new SplineSectionMorphPlan(geometry);
            var section=morph==null?SplineMeshSection.points(geometry,geometry.section()):morph.initialPoints();surfaceSides=section.size();
            morphScratch=morph==null?null:new double[surfaceSides*2];
            morphFactors=morph==null?null:new double[rings*surfaceSides*2];
            areaCdf=new double[(rings-1)*surfaceSides*2];
            surfaceSections=new double[rings*surfaceSides*2];surfacePositions=new double[rings*surfaceSides*3];
            boolean wave=reserveWaveBuffers || geometry.waveAmplitude()!=0 || geometry.waveAmplitudeProgram()!=null;
            surfaceNormals=wave?new double[surfacePositions.length]:null;
            sectionNormals=wave?new double[surfaceSides*2]:null;
            wavedPositions=wave?new float[rings*(surfaceSides+1)*3]:null;
            if(wave)for(int side=0;side<surfaceSides;side++) {
                var normal=SplineMeshSection.normal(section,side);sectionNormals[side*2]=normal.x();sectionNormals[side*2+1]=normal.y();
            }
            for(int ring=0;ring<rings;ring++)for(int side=0;side<surfaceSides;side++) {
                double t=sampleParameters[ring],ripple=SplineMeshSection.ripple(geometry,side,surfaceSides,t);
                int q=(ring*surfaceSides+side)*2;
                surfaceSections[q]=section.get(side).x()*SplineMeshSection.profile(geometry.widthProfile(),t)*.5*ripple;
                surfaceSections[q+1]=section.get(side).y()*SplineMeshSection.profile(geometry.depthProfile(),t)*.5*ripple;
                if(morph!=null){morphFactors[q]=SplineMeshSection.profile(geometry.widthProfile(),t)*.5*ripple;morphFactors[q+1]=SplineMeshSection.profile(geometry.depthProfile(),t)*.5*ripple;}
            }
        } else {surfaceSides=0;surfaceSections=surfacePositions=surfaceNormals=sectionNormals=null;wavedPositions=null;morph=null;morphScratch=morphFactors=areaCdf=null;}
    }
    public boolean accepts(Model.SplineMeshGeometry geometry,boolean framed,boolean surface) {
        return accepts(geometry,framed) && (surfacePositions!=null)==surface && (!surface || frameSeedGeometry==geometry);
    }
    public boolean accepts(Model.SplineMeshGeometry geometry,boolean framed){
        return accepts(geometry) && (frames!=null)==framed
                && (!framed || frameSeedGeometry.controlPoints().equals(geometry.controlPoints()));
    }
    public boolean accepts(Model.SplineMeshGeometry geometry) {
        if(geometry==frameSeedGeometry)return true;
        return count==geometry.controlPoints().size() && subdivisions==geometry.subdivisions()
                && java.util.Objects.equals(frameSeedGeometry.adaptiveSampling(),geometry.adaptiveSampling())
                && (geometry.adaptiveSampling()==null || frameSeedGeometry.controlPoints().equals(geometry.controlPoints())
                && frameSeedGeometry.widthProfile().equals(geometry.widthProfile())
                && frameSeedGeometry.depthProfile().equals(geometry.depthProfile())
                && (geometry.adaptiveSampling().maxTwistStepDegrees()==0 || twistMagnitude(frameSeedGeometry)==twistMagnitude(geometry))
                && (geometry.adaptiveSampling().maxWaveStepDegrees()==0 || waveMagnitude(frameSeedGeometry)==waveMagnitude(geometry)));
    }
    private static double twistMagnitude(Model.SplineMeshGeometry g){return g.twistProgram()==null?Math.abs(g.twistDegrees()):720;}
    private static double waveMagnitude(Model.SplineMeshGeometry g){return g.waveAmplitude()==0 && g.waveAmplitudeProgram()==null?0:g.waveFrequencyProgram()==null?g.waveFrequency():32;}
    /** Samples already-evaluated Core presentation data, using the same surface/frame/wave kernels as prepare(). */
    public void prepareEvaluated(double[] controls,int controlCount,double width,double depth,double twist,double amplitude,
                                 double frequency,double phase,double seconds,double progress){
        if(surfacePositions==null||controlCount!=count||controls.length<controlCount*3
                ||!Double.isFinite(width)||width<=0||width>100||!Double.isFinite(depth)||depth<=0||depth>100
                ||!Double.isFinite(twist)||Math.abs(twist)>720||!Double.isFinite(amplitude)||amplitude<0||amplitude>.25
                ||!Double.isFinite(frequency)||frequency<0||frequency>32||!Double.isFinite(phase)||Math.abs(phase)>1e6
                ||!Double.isFinite(seconds)||!Float.isFinite((float)seconds)||!Double.isFinite(progress)||progress<0||progress>1
                ||wavedPositions==null&&amplitude!=0)throw new IllegalArgumentException("Invalid evaluated spline surface");
        SplineControlPoints.validate(controls,0,controlCount);
        float seeded=(float)((frameSeedGeometry.seed()&65535L)*(Math.PI*2/65536)+phase);
        if(!Float.isFinite(Math.abs((float)seconds*(float)frameSeedGeometry.waveSpeed())+Math.abs(seeded)+(float)((frequency+1)*Math.PI*2)))
            throw new IllegalArgumentException("Surface wave phase exceeds float representation");
        this.width=width;this.depth=depth;this.twist=twist;this.amplitude=(float)amplitude;this.frequency=(float)frequency;
        this.wavePhase=seeded;this.waveTime=(float)seconds;this.morphProgress=progress;
        System.arraycopy(controls,0,points,0,points.length);
        // Mixing the expression and evaluated APIs must not reuse an expression-input cache from a previous pose.
        preparedGeometry=null;
        updateCurve();prepareSurface();
    }
    public void prepare(Model.SplineMeshGeometry geometry,double[] parameters,double[] time,double[] stack) {
        prepare(geometry,parameters,time,stack,0);
    }
    public void prepare(Model.SplineMeshGeometry geometry,double[] parameters,double[] time,double[] stack,double progress) {
        if(!Double.isFinite(progress)||progress<0||progress>1)throw new IllegalArgumentException("Invalid morph progress");
        morphProgress=progress;
        if(!accepts(geometry))throw new IllegalArgumentException("Spline sampling topology changed");
        if(surfacePositions!=null) {
            if(frameSeedGeometry!=geometry)throw new IllegalArgumentException("Surface source geometry changed");
            width=geometry.widthProgram()==null?geometry.width():ExpressionEvaluator.evaluate(geometry.widthProgram(),parameters,time,stack);
            depth=geometry.depthProgram()==null?geometry.depth():ExpressionEvaluator.evaluate(geometry.depthProgram(),parameters,time,stack);
            twist=geometry.twistProgram()==null?geometry.twistDegrees():ExpressionEvaluator.evaluate(geometry.twistProgram(),parameters,time,stack);
            if(!Double.isFinite(width)||width<=0||width>100||!Double.isFinite(depth)||depth<=0||depth>100
                    ||!Double.isFinite(twist)||Math.abs(twist)>720)throw new IllegalArgumentException("Invalid surface dimensions/twist");
            if(wavedPositions!=null) {
                double a=geometry.waveAmplitudeProgram()==null?geometry.waveAmplitude():ExpressionEvaluator.evaluate(geometry.waveAmplitudeProgram(),parameters,time,stack);
                double f=geometry.waveFrequencyProgram()==null?geometry.waveFrequency():ExpressionEvaluator.evaluate(geometry.waveFrequencyProgram(),parameters,time,stack);
                double phase=geometry.wavePhaseProgram()==null?0:ExpressionEvaluator.evaluate(geometry.wavePhaseProgram(),parameters,time,stack);
                if(!Double.isFinite(a)||a<0||a>.25||!Double.isFinite(f)||f<0||f>32||!Double.isFinite(phase)||Math.abs(phase)>1e6
                        ||time==null||time.length<1||!Float.isFinite((float)time[0]))throw new IllegalArgumentException("Invalid surface wave controls");
                float clock=(float)time[0],seededPhase=(float)((geometry.seed()&65535L)*(Math.PI*2/65536)+phase);
                if(!Float.isFinite(Math.abs(clock*(float)geometry.waveSpeed())+Math.abs(seededPhase)+(float)((f+1)*Math.PI*2)))
                    throw new IllegalArgumentException("Surface wave phase exceeds float representation");
                amplitude=(float)a;frequency=(float)f;wavePhase=(float)((geometry.seed()&65535L)*(Math.PI*2/65536)+phase);waveTime=(float)time[0];
            }
        }
        // Immutable geometry identity plus copied mathematical inputs is sufficient
        // within one owner's sampler. Never key only on clocks/parameter versions:
        // restoring another instance can preserve those with different values.
        if(prepared && preparedGeometry==geometry && (!geometry.hasDynamicControlPoints()
                || java.util.Arrays.equals(parameters,preparedParameters) && java.util.Arrays.equals(time,preparedTime))) {
            if(surfacePositions!=null)prepareSurface();return;
        }
        if(geometry.hasDynamicControlPoints())SplineControlPoints.evaluate(geometry,parameters,time,stack,points,0);
        else for(int i=0;i<count;i++) {
            var p=geometry.controlPoints().get(i);points[i*3]=p.x();points[i*3+1]=p.y();points[i*3+2]=p.z();
        }
        SplineControlPoints.validate(points,0,count);
        // Compare actual coordinates rather than clock/version keys: checkpoint restoration
        // can reuse those keys with different parameter values from another instance.
        if(prepared && java.util.Arrays.equals(points,lastPoints)) {
            rememberInputs(geometry,parameters,time);
            if(surfacePositions!=null)prepareSurface();return;
        }
        updateCurve();rememberInputs(geometry,parameters,time);
        if(surfacePositions!=null)prepareSurface();
    }
    private void updateCurve(){
        if(prepared&&java.util.Arrays.equals(points,lastPoints))return;
        prepared=false;distance[0]=0;
        for(int ring=0;ring<rings;ring++) {
            int o=ring*3;double t=sampleParameters[ring];
            for(int a=0;a<3;a++)centers[o+a]=SplineCurve.coordinate(points,count,t,a);
            if(ring>0)distance[ring]=distance[ring-1]+Math.hypot(Math.hypot(centers[o]-centers[o-3],centers[o+1]-centers[o-2]),centers[o+2]-centers[o-1]);
        }
        if(!(distance[rings-1]>0) || !Double.isFinite(distance[rings-1]))throw new IllegalArgumentException("Invalid spline length");
        if(frames!=null)frames.update(points,count);
        System.arraycopy(points,0,lastPoints,0,points.length);prepared=true;
        if(surfacePositions!=null) {
            // A moved centerline changes every transported surface node even if dimensions are constant.
            surfaceWidth=Double.NaN;
        }
    }
    private void prepareSurface() {
        if(width==surfaceWidth && depth==surfaceDepth && twist==surfaceTwist && (morph==null || morphProgress==cachedMorphProgress)){prepareWave();return;}
        if(morph!=null){
            morph.sampleInto(morphProgress,morphScratch);
            for(int ring=0;ring<rings;ring++)for(int side=0;side<surfaceSides;side++){
                int q=(ring*surfaceSides+side)*2;
                surfaceSections[q]=morphScratch[side*2]*morphFactors[q];surfaceSections[q+1]=morphScratch[side*2+1]*morphFactors[q+1];
            }
        }
        for(int ring=0;ring<rings;ring++) {
            int f=ring*12;double angle=Math.toRadians(twist*sampleParameters[ring]),c=Math.cos(angle),s=Math.sin(angle);
            for(int side=0;side<surfaceSides;side++) {
                int node=ring*surfaceSides+side,q=node*2,p=node*3;
                double x=surfaceSections[q]*width,y=surfaceSections[q+1]*depth,rx=c*x-s*y,ry=s*x+c*y;
                for(int a=0;a<3;a++)surfacePositions[p+a]=frames.frames[f+a]+frames.frames[f+3+a]*rx+frames.frames[f+6+a]*ry;
            }
        }
        surfaceWidth=width;surfaceDepth=depth;surfaceTwist=twist;cachedMorphProgress=morphProgress;areaDirty=true;
        if(wavedPositions!=null){prepareNormals();cachedAmplitude=Float.NaN;prepareWave();}
    }
    private void prepareNormals() {
        var g=frameSeedGeometry;
        java.util.Arrays.fill(surfaceNormals,0);
        if(g.hasDynamicShape() || g.hasMetricTexture() || morph!=null) {
            for(int ring=0;ring<rings-1;ring++)for(int side=0;side<surfaceSides;side++) {
                int a=ring*surfaceSides+side,b=ring*surfaceSides+(side+1)%surfaceSides;
                SplineMeshTemplate.addQuad(a,b,b+surfaceSides,a+surfaceSides,surfacePositions,surfaceNormals);
            }
            for(int node=0;node<rings*surfaceSides;node++) {
                int p=node*3;double length=Math.hypot(Math.hypot(surfaceNormals[p],surfaceNormals[p+1]),surfaceNormals[p+2]);
                if(length>0 && Double.isFinite(length))for(int axis=0;axis<3;axis++)surfaceNormals[p+axis]/=length;
                else for(int axis=0;axis<3;axis++)surfaceNormals[p+axis]=frames.frames[(node/surfaceSides)*12+3+axis];
            }
        } else {
            // Static non-template renderer retains its analytic polygon normals.
            for(int ring=0;ring<rings;ring++) {
                int f=ring*12;double t=sampleParameters[ring],angle=Math.toRadians(twist*t),c=Math.cos(angle),s=Math.sin(angle);
                double ws=SplineMeshSection.profile(g.widthProfile(),t)*width*.5,ds=SplineMeshSection.profile(g.depthProfile(),t)*depth*.5;
                for(int side=0;side<surfaceSides;side++) {
                    double x=sectionNormals[side*2]/Math.max(ws,1e-6),y=sectionNormals[side*2+1]/Math.max(ds,1e-6),length=Math.hypot(x,y);
                    if(length<1e-8)length=1;x/=length;y/=length;
                    int p=(ring*surfaceSides+side)*3;
                    for(int axis=0;axis<3;axis++)surfaceNormals[p+axis]=(frames.frames[f+3+axis]*c+frames.frames[f+6+axis]*s)*x
                            +(frames.frames[f+6+axis]*c-frames.frames[f+3+axis]*s)*y;
                }
            }
        }
    }
    private void prepareWave() {
        if(wavedPositions==null || amplitude==cachedAmplitude && frequency==cachedFrequency && wavePhase==cachedPhase && waveTime==cachedTime)return;
        var g=frameSeedGeometry;float speed=(float)g.waveSpeed(),fade=g.capped()?.1f:0;
        // Share repeated body corners; preserve one extra U=1 node per ring for the UV seam.
        for(int ring=0;ring<rings;ring++)for(int side=0;side<=surfaceSides;side++) {
            int node=(ring*surfaceSides+side%surfaceSides)*3;
            float u=(float)(side/(double)surfaceSides),v=(float)(distance[ring]/distance[rings-1]);
            float d=SplineShaderWave.displacement(u,v,amplitude,frequency,wavePhase,speed,waveTime,fade);
            int out=(ring*(surfaceSides+1)+side)*3;
            SplineShaderWave.positionInto((float)surfacePositions[node],(float)surfacePositions[node+1],(float)surfacePositions[node+2],
                    (float)surfaceNormals[node],(float)surfaceNormals[node+1],(float)surfaceNormals[node+2],d,wavedPositions,out);
        }
        cachedAmplitude=amplitude;cachedFrequency=frequency;cachedPhase=wavePhase;cachedTime=waveTime;
        areaDirty=true;
    }
    private void rememberInputs(Model.SplineMeshGeometry geometry,double[] parameters,double[] time) {
        if(geometry.hasDynamicControlPoints()) {
            preparedParameters=copyInputs(parameters,preparedParameters);
            preparedTime=copyInputs(time,preparedTime);
        }
        preparedGeometry=geometry;
    }
    private static double[] copyInputs(double[] source,double[] destination) {
        if(source==null)return null;
        if(destination==null || destination.length!=source.length)destination=new double[source.length];
        System.arraycopy(source,0,destination,0,source.length);return destination;
    }
    /** Writes a point at normalized sampled arc distance, not uniform spline parameter t. */
    public void sampleInto(double fraction,double[] out) {
        if(!prepared || out==null || out.length<3 || !Double.isFinite(fraction) || fraction<0 || fraction>1)
            throw new IllegalArgumentException("Invalid spline distance sample");
        if(fraction==0 || fraction==1) {
            sampleRing=fraction==0?0:rings-2;sampleWeight=fraction==0?0:1;
            System.arraycopy(centers,fraction==0?0:(rings-1)*3,out,0,3);return;
        }
        double target=fraction*distance[rings-1];int lo=1,hi=rings-1;
        while(lo<hi){int mid=(lo+hi)>>>1;if(distance[mid]<target)lo=mid+1;else hi=mid;}
        double span=distance[lo]-distance[lo-1],u=span>0?(target-distance[lo-1])/span:0;
        int p=(lo-1)*3;
        sampleRing=lo-1;sampleWeight=u;
        for(int a=0;a<3;a++)out[a]=centers[p+a]+u*(centers[p+3+a]-centers[p+a]);
    }
    /** Position plus unit local tangent. Radius is an independent circular emission section. */
    public void sampleInto(Model.SplineSpawnSpec spec,double fraction,double angleUnit,double radiusUnit,double[] out) {
        sampleInto(spec,fraction,angleUnit,radiusUnit,0,out);
    }
    /** Adds the exact local angular derivative in columns 6..8 when rate is nonzero. */
    public void sampleInto(Model.SplineSpawnSpec spec,double fraction,double angleUnit,double radiusUnit,double radiansPerSecond,double[] out) {
        // Max authored combination: 64 spatial turns * 64 cycles/s + 64 orbit turns/s.
        // Metric winding also depends on current length/deformation rate; retain a
        // representability guard rather than treating its rate as normalized turns/s.
        double maxRate=spec.follow()!=null&&(spec.follow().hasMetricWinding()||spec.follow().hasDistanceFollow())?Double.MAX_VALUE/100:2*Math.PI*(64*64+64);
        if(out==null || out.length<(radiansPerSecond!=0?9:6) || !Double.isFinite(radiansPerSecond) || Math.abs(radiansPerSecond)>maxRate
                || !Double.isFinite(angleUnit) || angleUnit<0 || angleUnit>1
                || !Double.isFinite(radiusUnit) || radiusUnit<0 || radiusUnit>1)
            throw new IllegalArgumentException("Invalid spline section sample");
        sampleInto(fraction,out);
        out[3]=out[4]=out[5]=0;
        if(out.length>=9)out[6]=out[7]=out[8]=0;
        if(radiansPerSecond!=0 && spec.section()==Model.SplineSpawnSection.CENTERLINE)
            throw new IllegalArgumentException("Orbit requires a circular emission section");
        if(!spec.requiresFrame())return;
        if(frames==null)throw new IllegalStateException("Section sampling requires a framed sampler");
        int f=sampleRing*12;double u=sampleWeight;double[] values=frames.frames;
        double tx=values[f+9]+u*(values[f+21]-values[f+9]),ty=values[f+10]+u*(values[f+22]-values[f+10]),tz=values[f+11]+u*(values[f+23]-values[f+11]);
        double length=Math.hypot(Math.hypot(tx,ty),tz);
        // An exact tangent reversal has no unique interpolated direction; choose the nearer endpoint.
        if(length<1e-12){int o=f+(u<.5?0:12);tx=values[o+9];ty=values[o+10];tz=values[o+11];length=1;}
        tx/=length;ty/=length;tz/=length;
        out[3]=tx;out[4]=ty;out[5]=tz;
        if(spec.section()==Model.SplineSpawnSection.CENTERLINE)return;
        if(spec.section()==Model.SplineSpawnSection.MESH_SURFACE) {
            if(surfacePositions==null)throw new IllegalStateException("Surface sampler was not planned");
            sampleSurface(angleUnit,radiansPerSecond,out);return;
        }
        double rx=values[f+3]+u*(values[f+15]-values[f+3]),ry=values[f+4]+u*(values[f+16]-values[f+4]),rz=values[f+5]+u*(values[f+17]-values[f+5]);
        double dot=rx*tx+ry*ty+rz*tz;rx-=dot*tx;ry-=dot*ty;rz-=dot*tz;
        length=Math.hypot(Math.hypot(rx,ry),rz);
        if(length<1e-12) {
            // Choose an authored endpoint axis first, avoiding a new world-up seam at interpolation.
            int o=f+(u<.5?0:12);rx=values[o+3];ry=values[o+4];rz=values[o+5];
            dot=rx*tx+ry*ty+rz*tz;rx-=dot*tx;ry-=dot*ty;rz-=dot*tz;length=Math.hypot(Math.hypot(rx,ry),rz);
            if(length<1e-12)throw new IllegalArgumentException("Degenerate interpolated spline section frame");
        }
        rx/=length;ry/=length;rz/=length;
        double radius=spec.section()==Model.SplineSpawnSection.RING?spec.radius():
                Math.sqrt(spec.innerRadius()*spec.innerRadius()+radiusUnit*(spec.radius()*spec.radius()-spec.innerRadius()*spec.innerRadius()));
        radius*=spec.radiusScaleAt(fraction);
        double angle=2*Math.PI*angleUnit,x=radius*Math.cos(angle),y=radius*Math.sin(angle);
        out[0]+=rx*x+(ty*rz-tz*ry)*y;out[1]+=ry*x+(tz*rx-tx*rz)*y;out[2]+=rz*x+(tx*ry-ty*rx)*y;
        if(radiansPerSecond!=0) {
            out[6]=radiansPerSecond*(-rx*y+(ty*rz-tz*ry)*x);
            out[7]=radiansPerSecond*(-ry*y+(tz*rx-tx*rz)*x);
            out[8]=radiansPerSecond*(-rz*y+(tx*ry-ty*rx)*x);
        }
    }
    /** Barycentric interpolation of the rendered quad's 0-2 diagonal, never a bilinear patch. */
    private void sampleSurface(double angleUnit,double rate,double[] out) {
        double along=sampleWeight,around=(angleUnit==1?0:angleUnit)*surfaceSides;
        int side=(int)around,next=(side+1)%surfaceSides;double across=around-side;
        int a=(sampleRing*surfaceSides+side)*3,b=(sampleRing*surfaceSides+next)*3;
        int c=b+surfaceSides*3,d=a+surfaceSides*3;
        if(wavedPositions!=null) {
            int stride=(surfaceSides+1)*3,q=(sampleRing*(surfaceSides+1)+side)*3;
            for(int axis=0;axis<3;axis++) {
                if(across>=along) {
                    out[axis]=(1-across)*wavedPositions[q+axis]+(across-along)*wavedPositions[q+3+axis]+along*wavedPositions[q+stride+3+axis];
                    if(rate!=0)out[6+axis]=(wavedPositions[q+3+axis]-wavedPositions[q+axis])*surfaceSides*rate/(2*Math.PI);
                } else {
                    out[axis]=(1-along)*wavedPositions[q+axis]+across*wavedPositions[q+stride+3+axis]+(along-across)*wavedPositions[q+stride+axis];
                    if(rate!=0)out[6+axis]=(wavedPositions[q+stride+3+axis]-wavedPositions[q+stride+axis])*surfaceSides*rate/(2*Math.PI);
                }
            }
            return;
        }
        for(int axis=0;axis<3;axis++) {
            if(across>=along) {
                out[axis]=(1-across)*surfacePositions[a+axis]+(across-along)*surfacePositions[b+axis]+along*surfacePositions[c+axis];
                if(rate!=0)out[6+axis]=(surfacePositions[b+axis]-surfacePositions[a+axis])*surfaceSides*rate/(2*Math.PI);
            } else {
                out[axis]=(1-along)*surfacePositions[a+axis]+across*surfacePositions[c+axis]+(along-across)*surfacePositions[d+axis];
                if(rate!=0)out[6+axis]=(surfacePositions[c+axis]-surfacePositions[d+axis])*surfaceSides*rate/(2*Math.PI);
            }
        }
    }
    public double sampledLength(){if(!prepared)throw new IllegalStateException("Spline is not prepared");return distance[rings-1];}
    private double corner(int ring,int side,int axis) {
        return wavedPositions==null?(float)surfacePositions[(ring*surfaceSides+side%surfaceSides)*3+axis]
                :wavedPositions[(ring*(surfaceSides+1)+side)*3+axis];
    }
    private double triangleArea(int ring,int side,int triangle) {
        double ax=corner(ring,side,0),ay=corner(ring,side,1),az=corner(ring,side,2);
        int br=triangle==0?ring:ring+1,bs=side+1,cr=ring+1,cs=triangle==0?side+1:side;
        double ux=corner(br,bs,0)-ax,uy=corner(br,bs,1)-ay,uz=corner(br,bs,2)-az;
        double vx=corner(cr,cs,0)-ax,vy=corner(cr,cs,1)-ay,vz=corner(cr,cs,2)-az;
        return .5*Math.hypot(Math.hypot(uy*vz-uz*vy,uz*vx-ux*vz),ux*vy-uy*vx);
    }
    /** Actual local triangle area after float export and shader waves; caps excluded. */
    public double surfaceArea() {
        if(!prepared || areaCdf==null)throw new IllegalStateException("Prepared surface required");
        if(areaDirty) {
            double total=0;int i=0;
            for(int ring=0;ring<rings-1;ring++)for(int side=0;side<surfaceSides;side++)for(int t=0;t<2;t++){
                total+=triangleArea(ring,side,t);areaCdf[i++]=total;
            }
            if(!(total>0)||!Double.isFinite(total))throw new IllegalArgumentException("Degenerate surface area");
            areaDirty=false;
        }
        return areaCdf[areaCdf.length-1];
    }
    /** Birth-time area distribution. Returned coordinates remain material coordinates during follow. */
    public void sampleAreaInto(Model.SplineSpawnSpec spec,double triangleUnit,double baryUnit1,double baryUnit2,double[] out,double[] material) {
        if(spec.section()!=Model.SplineSpawnSection.MESH_SURFACE || !Double.isFinite(triangleUnit)||triangleUnit<0||triangleUnit>1
                || !Double.isFinite(baryUnit1)||baryUnit1<0||baryUnit1>1||!Double.isFinite(baryUnit2)||baryUnit2<0||baryUnit2>1||material.length<2)
            throw new IllegalArgumentException("Invalid surface area sample");
        double total=surfaceArea(),target=Math.min(triangleUnit*total,Math.nextDown(total));
        int lo=0,hi=areaCdf.length-1;
        while(lo<hi){int mid=(lo+hi)>>>1;if(areaCdf[mid]<=target)lo=mid+1;else hi=mid;}
        int quad=lo/2,ring=quad/surfaceSides,side=quad%surfaceSides;
        double root=Math.sqrt(baryUnit1),b=root*(1-baryUnit2),c=root*baryUnit2;
        double along=(lo&1)==0?c:b+c,across=(lo&1)==0?b+c:b;
        material[0]=(distance[ring]+along*(distance[ring+1]-distance[ring]))/distance[rings-1];
        material[1]=(side+across)/surfaceSides;
        sampleInto(spec,material[0],material[1],0,out);
    }
}
