package dev.archetype.vfx.core;

/** Neutral aggregate snapshot bounds. O(components + particles + trail points), no temporary objects. */
public final class DynamicBoundsEvaluator {
    /** Adapter can contribute resource-derived mesh or live GPU/ribbon bounds. False means unresolved. */
    @FunctionalInterface
    public interface GeometryBoundsProvider {
        boolean include(Model.Component component,CoreEffectInstance.FrameBuffer frame,int row,Bounds3 out);
    }
    private DynamicBoundsEvaluator(){}
    public static void evaluateInto(Model.Definition definition,CoreEffectInstance.FrameBuffer frame,
                                    CoreEffectInstance.ParticleFrameBuffer particles,
                                    CoreEffectInstance.ParticleTrailBuffer trails,Bounds3 out) {
        evaluateInto(definition,frame,particles,trails,null,out);
    }
    public static void evaluateInto(Model.Definition definition,CoreEffectInstance.FrameBuffer frame,
                                    CoreEffectInstance.ParticleFrameBuffer particles,
                                    CoreEffectInstance.ParticleTrailBuffer trails,GeometryBoundsProvider provider,Bounds3 out) {
        evaluateParticleRenderInto(definition,frame,particles,trails,provider,out);
    }
    public static void evaluateParticleRenderInto(Model.Definition definition,CoreEffectInstance.FrameBuffer frame,
                                                  ParticleFrameData particles,CoreEffectInstance.ParticleTrailBuffer trails,
                                                  GeometryBoundsProvider provider,Bounds3 out) {
        out.clear();
        for(int i=0;i<frame.count;i++) {
            if(frame.states[i]!=Model.ComponentStatus.ACTIVE)continue;
            var component=definition.components().get(frame.ids[i]);
            if(component.emission().particleSimulation()!=null) {
                if(particles==null)out.markIncomplete();
                if(component.emission().particleSimulation().trail()!=null&&trails==null)out.markIncomplete();
                continue;
            }
            if(provider!=null&&provider.include(component,frame,i,out))continue;
            var spec=definition.geometries().get(frame.geometries[i]).spec();
            double a=frame.geomParam0[i],b=frame.geomParam1[i],radius;
            if(spec instanceof Model.BillboardGeometry)radius=Math.hypot(a,b)/2;
            else if(spec instanceof Model.SphereGeometry)radius=a;
            else if(spec instanceof Model.CubeGeometry)radius=Math.sqrt(3)*a/2;
            else if(spec instanceof Model.AnnulusGeometry)radius=b;
            else if(spec instanceof Model.ArcBladeGeometry abg)radius=Math.hypot(a+b/2.0,abg.thickness()/2.0);
            else if(spec instanceof Model.RingShellGeometry rsg) {
                double maxR = a + b / 2.0;
                double maxH = rsg.topology() == Model.RingShellTopology.DOME ? rsg.height() : rsg.height() / 2.0;
                radius = Math.hypot(maxR, maxH);
            }
            else if(spec instanceof Model.ConeGeometry)radius=Math.hypot(a,b);
            else if(spec instanceof Model.PyramidGeometry)radius=Math.hypot(a,b);
            else {out.markIncomplete();continue;}
            // Conservative across every Euler/plane/attachment orientation, including negative scale.
            radius*=Math.max(Math.abs(frame.scaleX[i]),Math.max(Math.abs(frame.scaleY[i]),Math.abs(frame.scaleZ[i])));
            out.includeSphere(frame.x[i],frame.y[i],frame.z[i],radius);
        }
        if(particles!=null)for(int i=0;i<particles.count;i++)
            out.includeSphere(particles.x[i],particles.y[i],particles.z[i],Math.abs(particles.size(i)));
        if(trails!=null)for(int i=0;i<trails.pointCount;i++)
            out.includeSphere(trails.x[i],trails.y[i],trails.z[i],Math.abs(trails.width[i]));
        if(trails!=null)for(int row=0;row<trails.count;row++) {
            int first=trails.firstPoint[row],count=trails.trailPointCounts[row];double gap=0,width=0;
            for(int i=first;i<first+count;i++) {
                width=Math.max(width,Math.abs(trails.width[i]));
                if(i>first)gap=Math.max(gap,Math.max(Math.abs(trails.x[i]-trails.x[i-1]),Math.max(Math.abs(trails.y[i]-trails.y[i-1]),Math.abs(trails.z[i]-trails.z[i-1]))));
            }
            for(int i=first;i<first+count;i++)out.includeSphere(trails.x[i],trails.y[i],trails.z[i],width+(count>=4?gap/3:0));
        }
    }
}
