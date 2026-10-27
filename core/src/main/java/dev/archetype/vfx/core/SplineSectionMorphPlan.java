package dev.archetype.vfx.core;

import java.util.ArrayList;
import java.util.List;

/** Immutable perimeter correspondence; fixed topology at keys as well as between keys. */
public final class SplineSectionMorphPlan {
    private final int sides;
    private final double[] times, points;
    public SplineSectionMorphPlan(Model.SplineMeshGeometry g) {
        if(g.sectionMorph().isEmpty())throw new IllegalArgumentException("Morph keys required");
        sides=SplineSectionSampling.maximumVertexCount(g.section(),g.sectionSides(),g.sectionPoints(),g.sectionMorph(),g.adaptiveSampling());
        times=new double[g.sectionMorph().size()];points=new double[times.length*sides*2];
        for(int key=0;key<times.length;key++) {
            times[key]=g.sectionMorph().get(key).time();
            var polygon=SplineMeshSection.points(g,g.sectionMorph().get(key).section());
            double[] cumulative=new double[polygon.size()+1];
            for(int i=0;i<polygon.size();i++) {
                var a=polygon.get(i);var b=polygon.get((i+1)%polygon.size());
                cumulative[i+1]=cumulative[i]+Math.hypot(b.x()-a.x(),b.y()-a.y());
            }
            double length=cumulative[polygon.size()];
            if(!(length>0)||!Double.isFinite(length))throw new IllegalArgumentException("Degenerate section perimeter");
            int edge=0;
            for(int side=0;side<sides;side++) {
                double target=side*length/sides;
                while(edge<polygon.size()-1 && cumulative[edge+1]<=target)edge++;
                var a=polygon.get(edge);var b=polygon.get((edge+1)%polygon.size());
                double span=cumulative[edge+1]-cumulative[edge],u=span==0?0:(target-cumulative[edge])/span;
                int p=(key*sides+side)*2;
                points[p]=a.x()+u*(b.x()-a.x());points[p+1]=a.y()+u*(b.y()-a.y());
            }
        }
    }
    public int sides(){return sides;}
    public long retainedBytes(){return (long)(times.length+points.length)*Double.BYTES;}
    public void sampleInto(double progress,double[] out) {
        if(!Double.isFinite(progress)||progress<0||progress>1||out.length<sides*2)throw new IllegalArgumentException("Invalid morph sample");
        int right=1;while(right<times.length-1 && progress>times[right])right++;
        double u=Math.clamp((progress-times[right-1])/(times[right]-times[right-1]),0,1);u=u*u*(3-2*u);
        int a=(right-1)*sides*2,b=right*sides*2;
        for(int i=0;i<sides*2;i++)out[i]=points[a+i]+u*(points[b+i]-points[a+i]);
    }
    /** Planning-only allocation for adapter source vertices. */
    public List<Model.Vec2> initialPoints() {
        var out=new ArrayList<Model.Vec2>(sides);
        for(int i=0;i<sides;i++)out.add(new Model.Vec2(points[i*2],points[i*2+1]));
        return List.copyOf(out);
    }
}
