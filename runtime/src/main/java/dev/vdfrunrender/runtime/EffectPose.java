package dev.vdfrunrender.runtime;
import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.Model;
import net.minecraft.world.phys.Vec3;
/** Placement orientation with world-valued phase/parent anchors supplied by Core. */
public final class EffectPose implements CoreEffectInstance.BufferedSpaceResolver {
    public double x,y,z; public final double[] basis={1,0,0,0,1,0,0,0,1};
    public EffectPose(Vec3 position,Vec3 direction){set(position,direction);}
    public void set(Vec3 p,Vec3 f){
        if(p==null||f==null||!Double.isFinite(p.x+p.y+p.z+f.x+f.y+f.z)||f.lengthSqr()<1e-12)throw new IllegalArgumentException("Finite pose with nonzero direction required");
        x=p.x;y=p.y;z=p.z;double len=f.length();double fx=f.x/len,fy=f.y/len,fz=f.z/len;
        double rx=fz,ry=0,rz=-fx;len=Math.hypot(rx,rz);
        if(len<1e-12){rx=0;ry=-fz;rz=fy;len=Math.hypot(ry,rz);}
        rx/=len;ry/=len;rz/=len;
        basis[0]=rx;basis[1]=ry;basis[2]=rz;basis[3]=fy*rz-fz*ry;basis[4]=fz*rx-fx*rz;basis[5]=fx*ry-fy*rx;basis[6]=fx;basis[7]=fy;basis[8]=fz;
    }
    @Override public void toWorldInto(Model.Space space,double[] p,double ax,double ay,double az,double time){
        if(space==Model.Space.WORLD){p[0]+=ax;p[1]+=ay;p[2]+=az;return;}
        double px=p[0],py=p[1],pz=p[2];
        p[0]=ax+basis[0]*px+basis[3]*py+basis[6]*pz;p[1]=ay+basis[1]*px+basis[4]*py+basis[7]*pz;p[2]=az+basis[2]*px+basis[5]*py+basis[8]*pz;
    }
}
