package dev.vdfrunrender.render;

import dev.vdfrunrender.diagnostics.VfxProfiler;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Per-view render selection only. Network readiness, simulation and lifetime remain tick-owned. */
public final class RenderVisibility {
    public static final double DEFAULT_DISTANCE=128;
    private boolean enabled=true;
    private double distance=DEFAULT_DISTANCE;
    private final RenderBounds bounds=new RenderBounds();
    private final ArrayList<VdfInstance> selected=new ArrayList<>();
    /** Primitive counters of the LAST selection; {@link #stats()} wraps them lazily on demand. */
    private int lastTotal,lastDrawn,lastDistance,lastFrustum,lastEmpty,lastPending;
    /** Lazily built immutable snapshot, invalidated when a new selection starts. */
    private Stats cachedStats=new Stats(0,0,0,0,0,0);
    private boolean statsValid=true;
    public record Stats(int total,int drawn,int distance,int frustum,int empty,int pending){}
    /** Review F6: the backend attaches its spline renderer so bounds read the
     *  SAME prepared state this backend deforms — never another backend's. */
    void attachSplineRenderer(SplineMeshRenderer renderer){bounds.attachSplineRenderer(renderer);}
    public void attachDistortionBoundsProvider(RenderBounds.DistortionBoundsProvider provider){bounds.attachDistortionBoundsProvider(provider);}
    public boolean enabled(){return enabled;}
    public void setEnabled(boolean value){enabled=value;}
    public double distance(){return distance;}
    public void setDistance(double blocks){if(!Double.isFinite(blocks)||blocks<16||blocks>4096)throw new IllegalArgumentException("Distance must be 16..4096 blocks");distance=blocks;}
    /** Immutable snapshot of the last selection; same instance until the next selection begins. */
    public Stats stats(){
        if(!statsValid){cachedStats=new Stats(lastTotal,lastDrawn,lastDistance,lastFrustum,lastEmpty,lastPending);statsValid=true;}
        return cachedStats;
    }
    /**
     * Non-allocating telemetry bridge for the render hot path: forwards the last selection's
     * primitive counters instead of materialising {@link Stats} every frame.
     */
    void feedSelection(VfxProfiler profiler){
        profiler.selection(lastDrawn,lastDistance,lastFrustum,lastEmpty,lastPending);
    }
    public List<VdfInstance> select(List<VdfInstance> effects,Vec3 camera,float partial,Frustum frustum){
        selected.clear();statsValid=false;int far=0,outside=0,empty=0,pending=0;
        // Indexed access: avoids a per-call iterator while keeping the same caller-facing List API.
        for(int i=0,count=effects.size();i<count;i++){
            var e=effects.get(i);
            if(!e.isPresentationReady()){pending++;continue;}
            if(enabled){
                bounds.sample(e,e.renderFraction(partial));
                if(!bounds.unknown){
                    if(bounds.empty){empty++;continue;}
                    if(bounds.distanceSquared(camera.x,camera.y,camera.z)>(distance+.02)*(distance+.02)){far++;continue;}
                    if(frustum!=null&&!frustum.isVisible(bounds.aabb())){outside++;continue;}
                }
            }
            selected.add(e);
        }
        lastTotal=effects.size();lastDrawn=selected.size();lastDistance=far;lastFrustum=outside;lastEmpty=empty;lastPending=pending;
        return selected;
    }
    void release(){selected.clear();}
    public String describe(){
        var s=stats();
        return "culling="+enabled+", range="+distance+", drawn="+s.drawn()+"/"+s.total()+", distance="+s.distance()+", frustum="+s.frustum()+", empty="+s.empty()+", pending="+s.pending();
    }
}
