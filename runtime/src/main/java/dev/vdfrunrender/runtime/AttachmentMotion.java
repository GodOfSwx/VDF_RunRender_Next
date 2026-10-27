package dev.vdfrunrender.runtime;
import dev.archetype.vfx.core.ParticleRenderBuffer;
import dev.archetype.vfx.core.ParticleFrameIndex;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Matrix3d;
import org.joml.Vector3d;
/** Rigid placement around unchanged Core frames. Detached particles retain their birth transform. */
final class AttachmentMotion {
    static final double TELEPORT_DISTANCE=16;
    private static final int STRIDE=7;
    private final AttachmentTarget target;private final Vec3 origin;
    private final Quaterniond initialInverse;
    private Vec3 previous=Vec3.ZERO,current=Vec3.ZERO;
    private final Quaterniond previousRotation=new Quaterniond(),currentRotation=new Quaterniond(),renderRotation=new Quaterniond(),scratchRotation=new Quaterniond();
    private final Vector3d vector=new Vector3d();
    private Vec3 renderOffset=Vec3.ZERO;private double renderFraction=-1;private boolean prepared,teleport;
    private double[] previousBirth,currentBirth;
    private boolean frozen;private double freezeFraction=1;
    private Vec3 frozenOffset=Vec3.ZERO;private final Quaterniond frozenRotation=new Quaterniond();
    AttachmentMotion(AttachmentTarget target,ParticleAttachmentMode mode,Vec3 origin,int capacity){this(target,mode,origin,capacity,new double[]{1,0,0,0,1,0,0,0,1});}
    AttachmentMotion(AttachmentTarget target,ParticleAttachmentMode mode,Vec3 origin,int capacity,double[] initialBasis) {
        this.target=java.util.Objects.requireNonNull(target);java.util.Objects.requireNonNull(mode);this.origin=origin;
        initialInverse=new Quaterniond().setFromNormalized(new Matrix3d().set(initialBasis)).conjugate();
        var point=target.position();if(finite(point))previous=current=point.subtract(origin);
        rotation(target.direction(),currentRotation);previousRotation.set(currentRotation);
        if(mode==ParticleAttachmentMode.STAY_IN_WORLD){
            previousBirth=new double[capacity*STRIDE];currentBirth=new double[capacity*STRIDE];
            initializeBirth(previousBirth);initializeBirth(currentBirth);
        }
    }
    private void initializeBirth(double[] frame){
        for(int at=0;at<frame.length;at+=STRIDE){frame[at]=current.x;frame[at+1]=current.y;frame[at+2]=current.z;frame[at+3]=currentRotation.x;frame[at+4]=currentRotation.y;frame[at+5]=currentRotation.z;frame[at+6]=currentRotation.w;}
    }
    boolean isValid(){return frozen||finite(target.position());}
    boolean isFrozen(){return frozen;}
    /** Freeze the launch frame at a factual world impact without altering detached birth frames. */
    void freezeAt(double fraction){freezeFraction=Math.clamp(fraction,0,1);frozenOffset=new Vec3(offset(0,freezeFraction),offset(1,freezeFraction),offset(2,freezeFraction));previousRotation.slerp(currentRotation,freezeFraction,frozenRotation);frozen=true;prepared=false;}
    private double poseFraction(double fraction){return frozen?Math.min(fraction,freezeFraction):fraction;}
    private static boolean finite(Vec3 p){return p!=null&&Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
    static Quaterniond directionRotation(Vec3 direction,Quaterniond out){
        if(!finite(direction)||direction.lengthSqr()<1e-12)throw new IllegalArgumentException("Finite nonzero attachment direction required");
        double yaw=Math.atan2(-direction.x,direction.z),pitch=Math.atan2(-direction.y,Math.hypot(direction.x,direction.z));
        return out.rotationYXZ(-yaw,pitch,0);
    }
    private void rotation(Vec3 direction,Quaterniond out){if(direction==null)out.identity();else directionRotation(direction,out).mul(initialInverse).normalize();}
    boolean beginTick() {
        if(frozen){previous=current=frozenOffset;previousRotation.set(frozenRotation);currentRotation.set(frozenRotation);freezeFraction=1;prepared=false;return true;}
        var point=target.position();if(!finite(point))return false;
        previous=current;current=point.subtract(origin);previousRotation.set(currentRotation);rotation(target.direction(),currentRotation);
        teleport=current.distanceToSqr(previous)>TELEPORT_DISTANCE*TELEPORT_DISTANCE;
        if(teleport){previous=current;previousRotation.set(currentRotation);}
        prepared=false;return true;
    }
    void prepareRender(float fraction,boolean paused){
        interpolate(fraction);
        if(!frozen&&!paused&&target.hasRenderPose()&&!teleport){
            var p=target.position(fraction);if(finite(p)){renderOffset=p.subtract(origin);rotation(target.direction(fraction),renderRotation);}
        }
        renderFraction=fraction;prepared=true;
    }
    private void interpolate(double t){
        t=poseFraction(t);
        renderOffset=previous.lerp(current,t);previousRotation.slerp(currentRotation,t,renderRotation);
    }
    private void ensure(double t){if(!prepared||renderFraction!=t){interpolate(t);renderFraction=t;prepared=true;}}
    void capture(ParticleRenderBuffer before,ParticleRenderBuffer after,ParticleFrameIndex index) {
        if(currentBirth==null)return;
        var swap=previousBirth;previousBirth=currentBirth;currentBirth=swap;
        double span=after.effectTime-before.effectTime;
        for(int row=0;row<after.count;row++) {
            int prior=index.find(after.componentIds[row],after.spawnIndices[row],after.phaseVisits[row]);int at=row*STRIDE;
            if(prior>=0){System.arraycopy(previousBirth,prior*STRIDE,currentBirth,at,STRIDE);continue;}
            double birth=after.effectTime-after.age[row],t=span>0?Math.clamp((birth-before.effectTime)/span,0,1):1;
            currentBirth[at]=offset(0,t);currentBirth[at+1]=offset(1,t);currentBirth[at+2]=offset(2,t);
            previousRotation.slerp(currentRotation,poseFraction(t),scratchRotation);
            currentBirth[at+3]=scratchRotation.x;currentBirth[at+4]=scratchRotation.y;currentBirth[at+5]=scratchRotation.z;currentBirth[at+6]=scratchRotation.w;
        }
    }
    void collapse(){if(frozen){current=frozenOffset;currentRotation.set(frozenRotation);freezeFraction=1;}previous=current;previousRotation.set(currentRotation);prepared=false;if(currentBirth!=null)System.arraycopy(currentBirth,0,previousBirth,0,currentBirth.length);}
    double offset(int axis,double fraction){fraction=poseFraction(fraction);return switch(axis){case 0->previous.x+(current.x-previous.x)*fraction;case 1->previous.y+(current.y-previous.y)*fraction;default->previous.z+(current.z-previous.z)*fraction;};}
    double particleOffset(int row,int axis,double fraction){return currentBirth==null?offset(axis,fraction):currentBirth[row*STRIDE+axis];}
    Vec3 position(float fraction){ensure(fraction);return origin.add(renderOffset);}
    void transformPosition(double[] point,float fraction,int particle){
        ensure(fraction);Quaterniond q=renderRotation;double dx=renderOffset.x,dy=renderOffset.y,dz=renderOffset.z;
        if(particle>=0&&currentBirth!=null){int at=particle*STRIDE;dx=currentBirth[at];dy=currentBirth[at+1];dz=currentBirth[at+2];q=scratchRotation.set(currentBirth[at+3],currentBirth[at+4],currentBirth[at+5],currentBirth[at+6]);}
        q.transform(vector.set(point[0]-origin.x,point[1]-origin.y,point[2]-origin.z));
        point[0]=origin.x+dx+vector.x;point[1]=origin.y+dy+vector.y;point[2]=origin.z+dz+vector.z;
    }
    void transformBasis(double[] basis,float fraction){ensure(fraction);for(int col=0;col<9;col+=3){renderRotation.transform(vector.set(basis[col],basis[col+1],basis[col+2]));basis[col]=vector.x;basis[col+1]=vector.y;basis[col+2]=vector.z;}}
    boolean detachedParticles(){return currentBirth!=null;}
    /** Tick poses only: render/model sampling must never affect collision facts. */
    void particlePose(int row,double fraction,double[] out){
        if(row>=0&&currentBirth!=null){System.arraycopy(currentBirth,row*STRIDE,out,0,STRIDE);return;}
        out[0]=offset(0,fraction);out[1]=offset(1,fraction);out[2]=offset(2,fraction);previousRotation.slerp(currentRotation,poseFraction(fraction),scratchRotation);
        out[3]=scratchRotation.x;out[4]=scratchRotation.y;out[5]=scratchRotation.z;out[6]=scratchRotation.w;
    }
    void renderPose(float fraction,double[] out){ensure(fraction);out[0]=renderOffset.x;out[1]=renderOffset.y;out[2]=renderOffset.z;out[3]=renderRotation.x;out[4]=renderRotation.y;out[5]=renderRotation.z;out[6]=renderRotation.w;}
}

