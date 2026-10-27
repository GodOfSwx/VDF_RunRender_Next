package dev.archetype.vfx.core;

import java.util.ArrayList;
import java.util.List;
import static dev.archetype.vfx.core.Model.*;

/** Shared authored polygon and ring-local silhouette. Allocation occurs only during topology planning. */
public final class SplineMeshSection {
    private SplineMeshSection() {}
    public static List<Vec2> points(SplineMeshGeometry g, SplineSection shape) {
        if(shape==SplineSection.CUSTOM)return g.sectionPoints();
        if(shape==SplineSection.RIBBON)return List.of(new Vec2(-1,-.12),new Vec2(1,-.12),new Vec2(1,.12),new Vec2(-1,.12));
        if(shape==SplineSection.DIAMOND)return List.of(new Vec2(0,-1),new Vec2(1,0),new Vec2(0,1),new Vec2(-1,0));
        int count=SplineSectionSampling.vertexCount(g,shape);
        var points=new ArrayList<Vec2>(count);
        for(int i=0;i<count;i++) {
            double angle=i/(double)count*Math.PI*2-Math.PI*.5;
            double radius=shape==SplineSection.STAR&&(i&1)!=0?.42:1;
            points.add(new Vec2(Math.cos(angle)*radius,Math.sin(angle)*radius));
        }
        return List.copyOf(points);
    }
    public static double ripple(SplineMeshGeometry g, int side, int sides, double t) {
        double phase=(g.seed()&0xffffL)*(Math.PI*2/65536.),around=side/(double)sides;
        double wave=Math.sin((around*g.rippleWaves()+t*.43)*Math.PI*2+phase)*.65
                +Math.sin((around*(g.rippleWaves()+2)-t*.71)*Math.PI*2+phase*1.73)*.35;
        return 1+g.rippleStrength()*wave;
    }
    public static double profile(List<ScalarKey> keys,double t) {
        for(int i=1;i<keys.size();i++) {
            var right=keys.get(i);
            if(t<=right.time()) {
                var left=keys.get(i-1);
                return left.value()+(right.value()-left.value())*((t-left.time())/(right.time()-left.time()));
            }
        }
        return keys.getLast().value();
    }
    /** Legacy static mesh normal, shared with the renderer; called only while planning topology. */
    public static Vec2 normal(List<Vec2> points,int index) {
        Vec2 previous=points.get((index+points.size()-1)%points.size()),current=points.get(index),next=points.get((index+1)%points.size());
        double ax=current.x()-previous.x(),ay=current.y()-previous.y(),bx=next.x()-current.x(),by=next.y()-current.y();
        double al=Math.hypot(ax,ay),bl=Math.hypot(bx,by);
        double nx=(al>1e-9?ay/al:0)+(bl>1e-9?by/bl:0),ny=(al>1e-9?-ax/al:0)+(bl>1e-9?-bx/bl:0);
        double length=Math.hypot(nx,ny);return length>1e-9?new Vec2(nx/length,ny/length):new Vec2(1,0);
    }
    /** Fixed topology: static adaptive curves or animated uniform curves, including shader waves. */
    public static void validateSurfaceSource(SplineMeshGeometry g) {
        if(g.adaptiveSampling()==null && !g.hasDynamicControlPoints())
            throw new CoreException("CORE_SPLINE_SURFACE","emission.motion.spline.geometry",
                    "MESH_SURFACE requires a static adaptive or animated uniform centerline");
        long expanded=(long)(SplineSampling.parameters(g).length-1)*SplineSectionSampling.maximumVertexCount(g.section(),g.sectionSides(),g.sectionPoints(),g.sectionMorph(),g.adaptiveSampling())*4;
        if(expanded>65_536)throw new CoreException("CORE_SPLINE_SURFACE","emission.motion.spline.geometry",
                "MESH_SURFACE exceeds the 65,536 body-vertex budget");
    }
}
