package dev.archetype.vfx.core;

import java.util.Arrays;
import java.util.List;

/** Shared centerline/profile/twist/wave plan. Allocated at initialization, never per render sample. */
public final class SplineSampling {
    private SplineSampling() {}
    public static double[] parameters(Model.SplineMeshGeometry geometry) {
        if(geometry.adaptiveSampling()!=null)return parameters(geometry.controlPoints(),geometry.adaptiveSampling(),geometry.widthProfile(),geometry.depthProfile(),
                geometry.twistProgram()==null?Math.abs(geometry.twistDegrees()):720,
                geometry.waveAmplitude()==0 && geometry.waveAmplitudeProgram()==null?0:geometry.waveFrequencyProgram()==null?geometry.waveFrequency():32);
        int rings=(geometry.controlPoints().size()-1)*geometry.subdivisions()+1;
        double[] t=new double[rings];for(int i=0;i<rings;i++)t[i]=i/(rings-1.);return t;
    }
    static double[] parameters(List<Model.Vec3> points,Model.AdaptiveSplineSampling spec) {
        return parameters(points,spec,List.of(),List.of());
    }
    static double[] parameters(List<Model.Vec3> points,Model.AdaptiveSplineSampling spec,List<Model.ScalarKey> width,List<Model.ScalarKey> depth) {
        return parameters(points,spec,width,depth,0);
    }
    static double[] parameters(List<Model.Vec3> points,Model.AdaptiveSplineSampling spec,List<Model.ScalarKey> width,List<Model.ScalarKey> depth,double twist) {
        return parameters(points,spec,width,depth,twist,0);
    }
    static double[] parameters(List<Model.Vec3> points,Model.AdaptiveSplineSampling spec,List<Model.ScalarKey> width,List<Model.ScalarKey> depth,double twist,double frequency) {
        double[] coordinates=new double[points.size()*3];
        for(int i=0;i<points.size();i++){var p=points.get(i);coordinates[i*3]=p.x();coordinates[i*3+1]=p.y();coordinates[i*3+2]=p.z();}
        double[] base=build(points,spec,width,depth,twist,coordinates,Double.POSITIVE_INFINITY);
        if(spec.maxWaveStepDegrees()==0 || frequency==0)return base;
        double length=distances(coordinates,base)[base.length-1];
        if(!(length>0) || !Double.isFinite(length))throw Builder.budgetFailure();
        // Refinement retains every baseline knot, so triangle inequality gives
        // L_refined >= L_base. Bounding each chord by L_base * phase fraction
        // therefore bounds phase in sampled arc distance, even on uneven spans.
        // Reserve float-coordinate rounding; validate the actual exported floats below.
        double fraction=spec.maxWaveStepDegrees()/(360*frequency)-4*Math.ulp(1f);
        double[] refined=build(points,spec,width,depth,twist,coordinates,length*fraction);
        double[] cumulative=distances(coordinates,refined);double total=cumulative[cumulative.length-1];float previous=0;
        for(int i=1;i<cumulative.length;i++) {
            float v=(float)(cumulative[i]/total);
            if(!Float.isFinite(v) || 360*frequency*(v-previous)>spec.maxWaveStepDegrees())throw Builder.budgetFailure();
            previous=v;
        }
        return refined;
    }
    private static double[] distances(double[] points,double[] knots) {
        double[] cumulative=new double[knots.length];
        for(int i=1;i<knots.length;i++)cumulative[i]=cumulative[i-1]+chord(points,knots[i-1],knots[i]);
        return cumulative;
    }
    private static double chord(double[] points,double start,double end) {
        int count=points.length/3;
        return Math.hypot(Math.hypot(SplineCurve.coordinate(points,count,end,0)-SplineCurve.coordinate(points,count,start,0),
                SplineCurve.coordinate(points,count,end,1)-SplineCurve.coordinate(points,count,start,1)),
                SplineCurve.coordinate(points,count,end,2)-SplineCurve.coordinate(points,count,start,2));
    }
    private static double[] build(List<Model.Vec3> points,Model.AdaptiveSplineSampling spec,List<Model.ScalarKey> width,List<Model.ScalarKey> depth,double twist,double[] coordinates,double maxChordLength) {
        Builder b=new Builder((points.size()-1)*spec.maxSubdivisions()+1,spec,twist,coordinates,maxChordLength);
        for(int span=0;span<points.size()-1;span++) {
            var p0=points.get(Math.max(0,span-1));var p1=points.get(span);var p2=points.get(span+1);var p3=points.get(Math.min(points.size()-1,span+2));
            double[] bezier={p1.x(),p1.y(),p1.z(),p1.x()+(p2.x()-p0.x())/6,p1.y()+(p2.y()-p0.y())/6,p1.z()+(p2.z()-p0.z())/6,
                    p2.x()-(p3.x()-p1.x())/6,p2.y()-(p3.y()-p1.y())/6,p2.z()-(p3.z()-p1.z())/6,p2.x(),p2.y(),p2.z()};
            double start=span/(points.size()-1.),end=(span+1)/(points.size()-1.);
            b.spanStart=b.size;
            boolean profileKey=false;
            for(var key:width)if(key.time()>start&&key.time()<end){profileKey=true;break;}
            if(!profileKey)for(var key:depth)if(key.time()>start&&key.time()<end){profileKey=true;break;}
            if(profileKey || spec.maxTwistStepDegrees()>0 && twist>0)b.visitProfiles(bezier,start,end,span,points.size()-1,width,depth);
            else b.visit(bezier,start,end,0);
        }
        return Arrays.copyOf(b.knots,b.size);
    }
    private static final class Builder {
        final double[] knots,coordinates;final Model.AdaptiveSplineSampling spec;final int minDepth,maxDepth;final double twist,maxChordLength;int size=1,spanStart;
        Builder(int capacity,Model.AdaptiveSplineSampling spec,double twist,double[] coordinates,double maxChordLength) {
            knots=new double[capacity];this.spec=spec;this.twist=twist;this.coordinates=coordinates;this.maxChordLength=maxChordLength;
            minDepth=Integer.numberOfTrailingZeros(spec.minSubdivisions());maxDepth=Integer.numberOfTrailingZeros(spec.maxSubdivisions());
        }
        void visitProfiles(double[] p,double start,double end,int span,int spans,List<Model.ScalarKey> width,List<Model.ScalarKey> depth){
            int twistSegments=spec.maxTwistStepDegrees()>0?(int)Math.ceil(twist/spans/spec.maxTwistStepDegrees()):0;
            if(twistSegments>spec.maxSubdivisions())throw budgetFailure();
            double[] cuts=new double[spec.minSubdivisions()+1+twistSegments+1+width.size()+depth.size()];int count=0;
            for(int i=0;i<=spec.minSubdivisions();i++)cuts[count++]=(span+i/(double)spec.minSubdivisions())/spans;
            for(int i=1;i<twistSegments;i++)cuts[count++]=(span+i/(double)twistSegments)/spans;
            for(var key:width)if(key.time()>start&&key.time()<end)cuts[count++]=key.time();
            for(var key:depth)if(key.time()>start&&key.time()<end)cuts[count++]=key.time();
            Arrays.sort(cuts,0,count);int unique=0;
            for(int i=0;i<count;i++)if(unique==0||cuts[i]!=cuts[unique-1])cuts[unique++]=cuts[i];
            if(unique-1>spec.maxSubdivisions())throw budgetFailure();
            double previousLocal=0;double[] remaining=p;
            for(int i=1;i<unique;i++){
                if(i==unique-1){visit(remaining,cuts[i-1],end,minDepth);break;}
                double local=Math.clamp(cuts[i]*spans-span,previousLocal,1);
                double fraction=previousLocal==1?1:(local-previousLocal)/(1-previousLocal);
                double[] left=new double[12],right=new double[12];split(remaining,fraction,left,right);
                // Re-prove the bound on each seeded Bezier piece; inserting a knot
                // after acceptance alone does not preserve the original chord bound.
                visit(left,cuts[i-1],cuts[i],minDepth);remaining=right;previousLocal=local;
            }
        }
        void visit(double[] p,double start,double end,int depth) {
            // A cubic stays inside its Bezier control hull. Distance to the closed
            // chord is convex, so the two inner control distances bound the curve.
            double error=Math.max(distance(p,3),distance(p,6));
            double magnitude=1;for(double value:p)magnitude=Math.max(magnitude,Math.abs(value));
            double roundedBound=error+64*Math.ulp(magnitude);
            double angularStep=twist*(end-start);
            // Rounding allowance only covers double endpoint/angle arithmetic.
            boolean twistFits=spec.maxTwistStepDegrees()==0 || angularStep<=spec.maxTwistStepDegrees()+16*Math.ulp(Math.max(1,twist));
            boolean waveFits=maxChordLength==Double.POSITIVE_INFINITY || chord(coordinates,start,end)<=maxChordLength;
            if(depth>=minDepth&&roundedBound<=spec.maxChordError()&&twistFits&&waveFits){
                if(size-spanStart>=spec.maxSubdivisions())throw budgetFailure();
                knots[size++]=end;return;
            }
            if(depth>=maxDepth)throw budgetFailure();
            double[] left=new double[12],right=new double[12];
            split(p,.5,left,right);
            double middle=(start+end)*.5;visit(left,start,middle,depth+1);visit(right,middle,end,depth+1);
        }
        static CoreException budgetFailure(){return new CoreException("CORE_SPLINE_SAMPLING","adaptive_sampling","Subdivision budget cannot preserve profile keys and satisfy centerline/twist/wave limits");}
        static void split(double[] p,double t,double[] left,double[] right){
            for(int a=0;a<3;a++) {
                double q0=lerp(p[a],p[3+a],t),q1=lerp(p[3+a],p[6+a],t),q2=lerp(p[6+a],p[9+a],t);
                double r0=lerp(q0,q1,t),r1=lerp(q1,q2,t),mid=lerp(r0,r1,t);
                left[a]=p[a];left[3+a]=q0;left[6+a]=r0;left[9+a]=mid;
                right[a]=mid;right[3+a]=r1;right[6+a]=q2;right[9+a]=p[9+a];
            }
        }
        static double lerp(double a,double b,double t){return t==.5?(a+b)*.5:a+(b-a)*t;}
        double distance(double[] p,int o) {
            double x=p[9]-p[0],y=p[10]-p[1],z=p[11]-p[2],length=x*x+y*y+z*z;
            double u=length==0?0:Math.clamp(((p[o]-p[0])*x+(p[o+1]-p[1])*y+(p[o+2]-p[2])*z)/length,0,1);
            return Math.hypot(Math.hypot(p[o]-p[0]-u*x,p[o+1]-p[1]-u*y),p[o+2]-p[2]-u*z);
        }
    }
}
