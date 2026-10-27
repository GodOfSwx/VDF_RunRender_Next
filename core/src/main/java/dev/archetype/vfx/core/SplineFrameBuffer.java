package dev.archetype.vfx.core;

/** Caller-owned, stateless Catmull-Rom/RMF resampling of a fixed-topology spline. */
public final class SplineFrameBuffer {
    final double[] frames,longitudinalUv;
    private final double[] centers,tangents,right,up,seed;
    private final int rings;
    private final double[] parameters;
    private final double[] fixedControlPoints;
    private double sampledLength;
    public static void validateTangents(double[] points,int count,int subdivisions) {
        int rings=(count-1)*subdivisions+1;double epsilon=1./Math.max(64.,(rings-1)*4.);
        for(int ring=0;ring<rings;ring++) {
            double t=ring/(rings-1.),norm=0;
            for(int a=0;a<3;a++) {
                double d=SplineCurve.coordinate(points,count,Math.min(1,t+epsilon),a)-SplineCurve.coordinate(points,count,Math.max(0,t-epsilon),a);
                norm+=d*d;
            }
            VdfLoader.require(norm>1e-24 && Double.isFinite(norm),"CORE_SPLINE_MESH","control_points","Sampled spline tangent is degenerate");
        }
    }
    /** Root seed follows the numeric/default curve, then remains fixed across animated updates. */
    static SplineFrameBuffer forCurve(double[] points,int count,int subdivisions) {
        int rings=(count-1)*subdivisions+1;
        return forCurve(points,count,rings,null,false);
    }
    static SplineFrameBuffer forCurve(double[] points,int count,double[] parameters) {
        return forCurve(points,count,parameters.length,parameters,true);
    }
    private static SplineFrameBuffer forCurve(double[] points,int count,int rings,double[] parameters,boolean fixed) {
        double[] reference=new double[12];
        double epsilon=1./Math.max(64.,(rings-1)*4.);
        for(int a=0;a<3;a++)reference[9+a]=SplineCurve.coordinate(points,count,epsilon,a)-SplineCurve.coordinate(points,count,0,a);
        double length=Math.hypot(Math.hypot(reference[9],reference[10]),reference[11]);
        if(!(length>1e-12))throw new IllegalArgumentException("Degenerate spline root tangent");
        for(int a=0;a<3;a++)reference[9+a]/=length;
        int axis=Math.abs(reference[10])<.92?1:0;
        double dot=reference[9+axis],norm=0;
        for(int a=0;a<3;a++){reference[3+a]=(a==axis?1:0)-dot*reference[9+a];norm+=reference[3+a]*reference[3+a];}
        norm=Math.sqrt(norm);
        for(int a=0;a<3;a++)reference[3+a]/=norm;
        return new SplineFrameBuffer(rings,reference,parameters,fixed?java.util.Arrays.copyOf(points,count*3):null);
    }
    SplineFrameBuffer(int rings,double[] referenceFrames) {
        this(rings,referenceFrames,null);
    }
    SplineFrameBuffer(int rings,double[] referenceFrames,double[] parameters) {
        this(rings,referenceFrames,parameters,null);
    }
    SplineFrameBuffer(int rings,double[] referenceFrames,double[] parameters,double[] fixedControlPoints) {
        this.parameters=parameters==null?null:parameters.clone();
        this.fixedControlPoints=fixedControlPoints==null?null:fixedControlPoints.clone();
        this.rings=rings;frames=new double[rings*12];longitudinalUv=new double[rings];
        centers=new double[rings*3];tangents=new double[centers.length];right=new double[centers.length];up=new double[centers.length];
        seed=new double[6];System.arraycopy(referenceFrames,3,seed,0,3);System.arraycopy(referenceFrames,9,seed,3,3);
    }
    public void update(double[] points,int count) {
        SplineControlPoints.validate(points,0,count);
        // An adaptive plan is proved only for its numeric authored centerline.
        // Validate before touching scratch/output so a rejected update is transactional.
        if(fixedControlPoints!=null) {
            if(count*3!=fixedControlPoints.length)throw new IllegalArgumentException("Adaptive spline control point count changed");
            for(int i=0;i<fixedControlPoints.length;i++)if(points[i]!=fixedControlPoints[i])
                throw new IllegalArgumentException("Adaptive spline requires its original static control points");
        }
        if(parameters==null&&(rings-1)%(count-1)!=0)throw new IllegalArgumentException("Control point count changed topology");
        double epsilon=1./Math.max(64.,(rings-1)*4.);
        for(int ring=0;ring<rings;ring++) {
            int o=ring*3;double t=parameters==null?ring/(rings-1.):parameters[ring];
            for(int a=0;a<3;a++) {
                centers[o+a]=SplineCurve.coordinate(points,count,t,a);
                tangents[o+a]=SplineCurve.coordinate(points,count,Math.min(1,t+epsilon),a)-SplineCurve.coordinate(points,count,Math.max(0,t-epsilon),a);
            }
            double length=Math.hypot(Math.hypot(tangents[o],tangents[o+1]),tangents[o+2]);
            VdfLoader.require(length>1e-12 && Double.isFinite(length),"CORE_SPLINE_MESH","control_points","Sampled spline tangent is degenerate");
            for(int a=0;a<3;a++)tangents[o+a]/=length;
        }
        // Transport the authored root frame by the shortest rotation to the new tangent.
        // At an exact antipode, choose the authored right axis for the ambiguous half-turn.
        double ax=seed[4]*tangents[2]-seed[5]*tangents[1],ay=seed[5]*tangents[0]-seed[3]*tangents[2],az=seed[3]*tangents[1]-seed[4]*tangents[0];
        double sine=Math.hypot(Math.hypot(ax,ay),az),cosine=Math.clamp(seed[3]*tangents[0]+seed[4]*tangents[1]+seed[5]*tangents[2],-1,1);
        if(sine>1e-12) {
            ax/=sine;ay/=sine;az/=sine;double dot=ax*seed[0]+ay*seed[1]+az*seed[2];
            right[0]=seed[0]*cosine+(ay*seed[2]-az*seed[1])*sine+ax*dot*(1-cosine);
            right[1]=seed[1]*cosine+(az*seed[0]-ax*seed[2])*sine+ay*dot*(1-cosine);
            right[2]=seed[2]*cosine+(ax*seed[1]-ay*seed[0])*sine+az*dot*(1-cosine);
        } else System.arraycopy(seed,0,right,0,3);
        RotationMinimizingFrames.build(centers,tangents,right,up,rings,false);
        longitudinalUv[0]=0;
        for(int ring=0;ring<rings;ring++) {
            int o=ring*3,f=ring*12;
            System.arraycopy(centers,o,frames,f,3);System.arraycopy(right,o,frames,f+3,3);
            System.arraycopy(up,o,frames,f+6,3);System.arraycopy(tangents,o,frames,f+9,3);
            if(ring>0)longitudinalUv[ring]=longitudinalUv[ring-1]+Math.hypot(Math.hypot(centers[o]-centers[o-3],centers[o+1]-centers[o-2]),centers[o+2]-centers[o-1]);
        }
        double total=longitudinalUv[rings-1];
        VdfLoader.require(total>0&&Double.isFinite(total),"CORE_SPLINE_MESH","control_points","Spline must have positive finite length");
        sampledLength=total;
        for(int ring=1;ring<rings;ring++)longitudinalUv[ring]/=total;
    }
    public int ringCount(){return rings;}
    /** Shared frame construction for static adaptive meshes and their emitters. */
    public static SplineFrameBuffer forGeometry(Model.SplineMeshGeometry geometry) {
        double[] points=new double[geometry.controlPoints().size()*3];
        for(int i=0;i<geometry.controlPoints().size();i++) {
            var p=geometry.controlPoints().get(i);points[i*3]=p.x();points[i*3+1]=p.y();points[i*3+2]=p.z();
        }
        double[] plan=SplineSampling.parameters(geometry);
        var buffer=forCurve(points,geometry.controlPoints().size(),plan.length,plan,geometry.adaptiveSampling()!=null);
        buffer.update(points,geometry.controlPoints().size());return buffer;
    }
    public void copyFrameInto(int ring,double[] out,int offset) {
        if(ring<0||ring>=rings||offset<0||out.length-offset<12)throw new IllegalArgumentException("Invalid frame destination");
        System.arraycopy(frames,ring*12,out,offset,12);
    }
    /** Local-space sampled centerline length; call update before reading. */
    public double sampledLength(){return sampledLength;}
}
