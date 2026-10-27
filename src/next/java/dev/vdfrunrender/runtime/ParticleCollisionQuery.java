package dev.vdfrunrender.runtime;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;
/** Client-world contact facts. Core remains the owner of bounce/slide and particle lifecycle. */
@FunctionalInterface public interface ParticleCollisionQuery {
    record Hit(double fraction,Vec3 position,Vec3 normal,boolean isSurfacePoint){
        public Hit(double fraction,Vec3 position,Vec3 normal){this(fraction,position,normal,false);}
        public Hit {if(!Double.isFinite(fraction)||fraction<0||fraction>1||position==null||normal==null||!Double.isFinite(position.x+position.y+position.z+normal.x+normal.y+normal.z)||normal.lengthSqr()<1e-12)throw new IllegalArgumentException("Invalid particle contact");}
    }
    /** Reused result storage for callers that query many particles in one tick. */
    final class MutableHit {
        public double fraction, x, y, z, normalX, normalY, normalZ;
        public boolean surfacePoint;

        public void clear() { fraction=0; x=0; y=0; z=0; normalX=0; normalY=0; normalZ=0; surfacePoint=false; }
        public void set(double fraction,double x,double y,double z,double normalX,double normalY,double normalZ,boolean surfacePoint) {
            this.fraction=fraction; this.x=x; this.y=y; this.z=z;
            this.normalX=normalX; this.normalY=normalY; this.normalZ=normalZ;
            this.surfacePoint=surfacePoint;
        }
        public void set(Hit hit) {
            set(hit.fraction(),hit.position().x,hit.position().y,hit.position().z,
                    hit.normal().x,hit.normal().y,hit.normal().z,hit.isSurfacePoint());
        }
    }
    ParticleCollisionQuery NONE=(from,to,radius,owner)->null;
    Hit sweep(Vec3 from,Vec3 to,double radius,UUID owner);
    /** Legacy center sweep adapter with reusable output storage. */
    default boolean sweepInto(double fromX,double fromY,double fromZ,double toX,double toY,double toZ,
                              double radius,UUID owner,MutableHit out) {
        out.clear();
        Hit hit=sweep(new Vec3(fromX,fromY,fromZ),new Vec3(toX,toY,toZ),radius,owner);
        if(hit==null)return false;
        out.set(hit); return true;
    }
    /** Sphere-aware sweep. Implementations with world geometry should override to test expanded surfaces. */
    default boolean sweepSphereInto(double fromX,double fromY,double fromZ,double toX,double toY,double toZ,
                                    double radius,UUID owner,MutableHit out) {
        return sweepInto(fromX,fromY,fromZ,toX,toY,toZ,radius,owner,out);
    }
    default void begin(){}
}
