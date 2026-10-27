package dev.vdfrunrender.render;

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
    private Stats stats=new Stats(0,0,0,0,0,0);
    public record Stats(int total,int drawn,int distance,int frustum,int empty,int pending){}
    /** Review F6: the backend attaches its spline renderer so bounds read the
     *  SAME prepared state this backend deforms — never another backend's. */
    void attachSplineRenderer(SplineMeshRenderer renderer){bounds.attachSplineRenderer(renderer);}
    public void attachDistortionBoundsProvider(RenderBounds.DistortionBoundsProvider provider){bounds.attachDistortionBoundsProvider(provider);}
    public boolean enabled(){return enabled;}
    public void setEnabled(boolean value){enabled=value;}
    public double distance(){return distance;}
    public void setDistance(double blocks){if(!Double.isFinite(blocks)||blocks<16||blocks>4096)throw new IllegalArgumentException("Distance must be 16..4096 blocks");distance=blocks;}
    public Stats stats(){return stats;}
    public List<VdfInstance> select(List<VdfInstance> effects,Vec3 camera,float partial,Frustum frustum){
        selected.clear();int far=0,outside=0,empty=0,pending=0;
        for(var e:effects){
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
        stats=new Stats(effects.size(),selected.size(),far,outside,empty,pending);return selected;
    }
    void release(){selected.clear();}
    public String describe(){return "culling="+enabled+", range="+distance+", drawn="+stats.drawn()+"/"+stats.total()+", distance="+stats.distance()+", frustum="+stats.frustum()+", empty="+stats.empty()+", pending="+stats.pending();}
}
