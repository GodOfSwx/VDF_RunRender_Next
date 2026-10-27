package dev.vdfrunrender.runtime;

import net.minecraft.world.phys.Vec3;
import java.util.Objects;

/** Tick-owned endpoints with optional exact entity/model subtick poses. Never moves Core state. */
public final class BeamBinding {
    private final AttachmentTarget source,target;
    private Vec3 previousSource,currentSource,previousTarget,currentTarget;
    private boolean sourceSnapped,targetSnapped;
    public double sx,sy,sz,tx,ty,tz;
    public boolean renderValid;
    public BeamBinding(AttachmentTarget source,AttachmentTarget target) {
        this.source=Objects.requireNonNull(source);this.target=Objects.requireNonNull(target);
        currentSource=source.position();currentTarget=target.position();
        if(!finite(currentSource)||!finite(currentTarget))throw new IllegalArgumentException("Beam endpoints must be available and finite");
        previousSource=currentSource;previousTarget=currentTarget;prepare(1,true);
    }
    public Vec3 initialSource(){return currentSource;}
    public Vec3 initialDirection(){var delta=currentTarget.subtract(currentSource);return delta.lengthSqr()<1e-14?new Vec3(0,0,1):delta;}
    public boolean beginTick(boolean paused) {
        var a=source.position();var b=target.position();if(!finite(a)||!finite(b))return false;
        if(paused)return true;
        sourceSnapped=a.distanceToSqr(currentSource)>256;targetSnapped=b.distanceToSqr(currentTarget)>256;
        previousSource=sourceSnapped?a:currentSource;previousTarget=targetSnapped?b:currentTarget;
        currentSource=a;currentTarget=b;return true;
    }
    public void collapse(){previousSource=currentSource;previousTarget=currentTarget;sourceSnapped=targetSnapped=true;}
    public void prepare(float fraction,boolean paused) {
        double t=paused?1:Math.clamp(fraction,0,1);
        var a=!paused&&!sourceSnapped&&source.hasRenderPose()?source.position((float)t):null;
        var b=!paused&&!targetSnapped&&target.hasRenderPose()?target.position((float)t):null;
        if((!paused&&!sourceSnapped&&source.hasRenderPose()&&!finite(a))||(!paused&&!targetSnapped&&target.hasRenderPose()&&!finite(b))){renderValid=false;return;}
        sx=a==null?mix(previousSource.x,currentSource.x,t):a.x;sy=a==null?mix(previousSource.y,currentSource.y,t):a.y;sz=a==null?mix(previousSource.z,currentSource.z,t):a.z;
        tx=b==null?mix(previousTarget.x,currentTarget.x,t):b.x;ty=b==null?mix(previousTarget.y,currentTarget.y,t):b.y;tz=b==null?mix(previousTarget.z,currentTarget.z,t):b.z;
        renderValid=true;
    }
    private static double mix(double a,double b,double t){return a+(b-a)*t;}
    private static boolean finite(Vec3 p){return p!=null&&Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
}
