package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.AerodynamicStylePreset;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Opt-in thin membranes and soft broken rims. Uses only vanilla POSITION_COLOR vertices. */
public final class FlowCutRenderer {
    public static final int PRESET_ORDINAL=AerodynamicStylePreset.FLOW_CUT.ordinal();
    private static final int MAX_SECTORS=32, MAX_RINGS=16, MAX_PULSES=64;
    private static final double[] RADIAL_U={0,.15,.50,.70,.80,.86,.91,.955,1};
    private static final double[] RADIAL_ALPHA={.008,.012,.018,.025,.045,.22,.80,1,0};
    private final double[] basis=new double[9];
    private final float[] ring0=new float[MAX_SECTORS*4],ring1=new float[MAX_SECTORS*4];
    private final double[] cos=new double[MAX_SECTORS],sin=new double[MAX_SECTORS];
    private final int[] sortedSlots=new int[MAX_PULSES];
    private final double[] sortedDepths=new double[MAX_PULSES];

    public void render(AerodynamicSnapshot s,VertexConsumer out,Vec3 camera,
                       double lookX,double lookY,double lookZ,Matrix4f view,float alpha,boolean wire,
                       double hx,double hy,double hz,boolean allowShock,boolean allowPulses,boolean mask,
                       int shockSectors,int shockRings,int pulseSectors,int pulseRings){
        float rim=brightness(s);
        if(rim==0||alpha<=0)return;
        if(allowShock&&hasHead(s)){
            normalizeBasis(s.shockDirX,s.shockDirY,s.shockDirZ,basis);
            double x=Double.isFinite(hx)?hx:s.shockApexX;
            double y=Double.isFinite(hy)?hy:s.shockApexY;
            double z=Double.isFinite(hz)?hz:s.shockApexZ;
            boolean bow=s.regime==ShockRegime.DETACHED_BOW;
            double offset=bow?physicalRadius(s.baseRadius):0;
            x-=basis[6]*offset;y-=basis[7]*offset;z-=basis[8]*offset;
            float transonic=(float)Math.clamp((s.mach-1)/.05,0,1);
            cap(out,camera,view,x,y,z,headRadius(s),headDepth(s),bow,
                    .70f*rim*alpha*transonic,0,false,wire,shockRings,shockSectors);
        }
        if(!allowPulses)return;
        int count=Math.min(MAX_PULSES,Math.min(s.activePulseCount,s.getMaxPulses()));
        sort(s,count,camera,lookX,lookY,lookZ);
        for(int rank=0;rank<count;rank++){
            int slot=sortedSlots[rank];
            double life=s.pulseMaxLifetime[slot],age=s.pulseAge[slot];
            if(life<=0||age<=0||age>=life)continue;
            double rel=age/life;
            double power=s.visualDecayPower>0?s.visualDecayPower:1;
            float strength=(float)(.86*rim*alpha*smoothstep(0,.022,age)*Math.pow(1-rel,power));
            if(strength<=1e-5f)continue;
            normalizeBasis(s.pulseDirX[slot],s.pulseDirY[slot],s.pulseDirZ[slot],basis);
            cap(out,camera,view,s.pulsePosX[slot],s.pulsePosY[slot],s.pulsePosZ[slot],
                    pulseRadius(s,slot),pulseDepth(s,slot),
                    s.pulseShockRegime[slot]==ShockRegime.DETACHED_BOW.ordinal(),strength,
                    s.pulseBirthSequenceId[slot]*1.6180339887,mask,wire,pulseRings,pulseSectors);
        }
    }

    private void sort(AerodynamicSnapshot s,int count,Vec3 camera,double fx,double fy,double fz){
        double norm=Math.hypot(Math.hypot(fx,fy),fz);
        if(!Double.isFinite(norm)||norm<1e-12){fx=0;fy=0;fz=1;}else{fx/=norm;fy/=norm;fz/=norm;}
        for(int i=0;i<count;i++){
            sortedSlots[i]=i;
            sortedDepths[i]=(s.pulsePosX[i]-camera.x)*fx+(s.pulsePosY[i]-camera.y)*fy+(s.pulsePosZ[i]-camera.z)*fz;
        }
        for(int i=1;i<count;i++){
            int slot=sortedSlots[i],j=i-1;double depth=sortedDepths[i];
            while(j>=0&&sortedDepths[j]<depth){sortedSlots[j+1]=sortedSlots[j];sortedDepths[j+1]=sortedDepths[j];j--;}
            sortedSlots[j+1]=slot;sortedDepths[j+1]=depth;
        }
    }

    private void cap(VertexConsumer out,Vec3 camera,Matrix4f view,double x,double y,double z,
                     double radius,double depth,boolean bow,float strength,double phase,boolean mask,
                     boolean wire,int requestedRings,int requestedSectors){
        if(strength<=0||radius<=0||depth<=0)return;
        int rings=Math.clamp(requestedRings,2,MAX_RINGS),sectors=Math.clamp(requestedSectors,3,MAX_SECTORS);
        for(int j=0;j<sectors;j++){
            double theta=2*Math.PI*j/sectors;cos[j]=Math.cos(theta);sin[j]=Math.sin(theta);
        }
        double ox=x-camera.x,oy=y-camera.y,oz=z-camera.z;
        float[] previous=ring0,next=ring1;
        ring(1,rings,sectors,radius,depth,bow,strength,phase,mask,ox,oy,oz,previous);
        float apexAlpha=strength*(float)RADIAL_ALPHA[0];
        for(int j=0;j<sectors;j++){
            int a=j*4,b=((j+1)%sectors)*4;
            triangle(out,view,wire,(float)ox,(float)oy,(float)oz,apexAlpha,
                    previous[b],previous[b+1],previous[b+2],previous[b+3],
                    previous[a],previous[a+1],previous[a+2],previous[a+3]);
        }
        for(int r=1;r<rings;r++){
            ring(r+1,rings,sectors,radius,depth,bow,strength,phase,mask,ox,oy,oz,next);
            for(int j=0;j<sectors;j++){
                int a=j*4,b=((j+1)%sectors)*4;
                triangle(out,view,wire,previous[a],previous[a+1],previous[a+2],previous[a+3],
                        next[b],next[b+1],next[b+2],next[b+3],next[a],next[a+1],next[a+2],next[a+3]);
                triangle(out,view,wire,previous[a],previous[a+1],previous[a+2],previous[a+3],
                        previous[b],previous[b+1],previous[b+2],previous[b+3],next[b],next[b+1],next[b+2],next[b+3]);
            }
            float[] swap=previous;previous=next;next=swap;
        }
    }

    private void ring(int index,int rings,int sectors,double radius,double depth,boolean bow,float strength,
                      double phase,boolean mask,double ox,double oy,double oz,float[] out){
        // Keep both the bright inner rim and the transparent outer edge at every LOD.
        double t=index==rings?8:(double)index/(rings-1)*7;
        int segment=Math.min(7,(int)t);double f=t-segment;
        double u=RADIAL_U[segment]+f*(RADIAL_U[segment+1]-RADIAL_U[segment]);
        double weight=RADIAL_ALPHA[segment]+f*(RADIAL_ALPHA[segment+1]-RADIAL_ALPHA[segment]);
        double r=radius*u,z=depth*(bow?u*u:u);
        for(int j=0;j<sectors;j++){
            double lx=r*cos[j],ly=r*sin[j];int off=j*4;
            out[off]=(float)(ox+basis[0]*lx+basis[3]*ly+basis[6]*z);
            out[off+1]=(float)(oy+basis[1]*lx+basis[4]*ly+basis[7]*z);
            out[off+2]=(float)(oz+basis[2]*lx+basis[5]*ly+basis[8]*z);
            double angular=mask?smoothstep(-.25,.35,Math.cos(4*Math.PI*j/sectors+phase)):1;
            out[off+3]=(float)Math.clamp(strength*weight*angular,0,1);
        }
    }

    private static void triangle(VertexConsumer out,Matrix4f view,boolean wire,
                                 float ax,float ay,float az,float aa,float bx,float by,float bz,float ba,
                                 float cx,float cy,float cz,float ca){
        vertex(out,view,ax,ay,az,aa);vertex(out,view,bx,by,bz,ba);
        if(wire){vertex(out,view,bx,by,bz,ba);vertex(out,view,cx,cy,cz,ca);vertex(out,view,cx,cy,cz,ca);vertex(out,view,ax,ay,az,aa);}
        else vertex(out,view,cx,cy,cz,ca);
    }
    private static void vertex(VertexConsumer out,Matrix4f view,float x,float y,float z,float a){
        out.addVertex(view,x,y,z).setColor(1f,.92f,.5f,Math.clamp(a,0,1));
    }
    private static void normalizeBasis(double dx,double dy,double dz,double[] out){
        double len=Math.hypot(Math.hypot(dx,dy),dz);
        if(!Double.isFinite(len)||len<1e-12){dx=0;dy=0;dz=1;len=1;}
        double zx=-dx/len,zy=-dy/len,zz=-dz/len;
        double xx,xy,xz;
        if(Math.abs(zy)>.999){xx=0;xy=-zz;xz=zy;}else{xx=zz;xy=0;xz=-zx;}
        double inv=1/Math.hypot(Math.hypot(xx,xy),xz);xx*=inv;xy*=inv;xz*=inv;
        out[0]=xx;out[1]=xy;out[2]=xz;
        out[3]=zy*xz-zz*xy;out[4]=zz*xx-zx*xz;out[5]=zx*xy-zy*xx;
        out[6]=zx;out[7]=zy;out[8]=zz;
    }
    private static double smoothstep(double lo,double hi,double x){double t=Math.clamp((x-lo)/(hi-lo),0,1);return t*t*(3-2*t);}
    private static double physicalRadius(double rb){return Double.isFinite(rb)&&rb>0?Math.max(.05,rb):.05;}
    private static double radialScale(AerodynamicSnapshot s){return s.visualScaleRadius>0?s.visualScaleRadius:1;}
    private static double axialScale(AerodynamicSnapshot s){return s.visualScaleLength>0?s.visualScaleLength:1;}
    private static float brightness(AerodynamicSnapshot s){return Float.isFinite(s.visualRimBrightness)&&s.visualRimBrightness>=0?s.visualRimBrightness:1;}
    private static boolean hasHead(AerodynamicSnapshot s){return s.projectileAlive&&s.mach>1&&s.regime!=ShockRegime.SUBSONIC;}
    static double headRadius(AerodynamicSnapshot s){return 1.45*physicalRadius(s.baseRadius)*radialScale(s);}
    static double headDepth(AerodynamicSnapshot s){
        double rb=physicalRadius(s.baseRadius);
        return (s.regime==ShockRegime.DETACHED_BOW?.90*rb:1.45*rb/Math.tan(Math.asin(1/Math.max(1.00001,s.mach))))*axialScale(s);
    }
    static double pulseRadius(AerodynamicSnapshot s,int slot){
        double rel=Math.clamp(s.pulseAge[slot]/s.pulseMaxLifetime[slot],0,1);
        return physicalRadius(s.pulseBaseRadius[slot])*radialScale(s)*(1.20+.85*(1-Math.exp(-5*rel)));
    }
    static double pulseDepth(AerodynamicSnapshot s,int slot){
        double rel=Math.clamp(s.pulseAge[slot]/s.pulseMaxLifetime[slot],0,1);
        return .55*physicalRadius(s.pulseBaseRadius[slot])*axialScale(s)*(1+.15*rel);
    }
    /** Same cap envelopes used by vertex submission; never includes an invisible sheath. */
    static void accumulateBounds(RenderBounds bounds,AerodynamicSnapshot s,double hx,double hy,double hz){
        if(brightness(s)==0)return;
        if(hasHead(s))includeCap(bounds,hx,hy,hz,s.shockDirX,s.shockDirY,s.shockDirZ,
                headRadius(s),headDepth(s),s.regime==ShockRegime.DETACHED_BOW?physicalRadius(s.baseRadius):0);
        for(int i=0;i<Math.min(MAX_PULSES,Math.min(s.activePulseCount,s.getMaxPulses()));i++){
            if(s.pulseMaxLifetime[i]<=0||s.pulseAge[i]<=0||s.pulseAge[i]>=s.pulseMaxLifetime[i])continue;
            includeCap(bounds,s.pulsePosX[i],s.pulsePosY[i],s.pulsePosZ[i],s.pulseDirX[i],s.pulseDirY[i],s.pulseDirZ[i],pulseRadius(s,i),pulseDepth(s,i),0);
        }
    }
    private static void includeCap(RenderBounds bounds,double x,double y,double z,double dx,double dy,double dz,double r,double depth,double offset){
        double len=Math.hypot(Math.hypot(dx,dy),dz);
        if(!Double.isFinite(len)||len<1e-12){dx=0;dy=0;dz=1;len=1;}
        dx/=len;dy/=len;dz/=len;x+=dx*offset;y+=dy*offset;z+=dz*offset;
        bounds.includeSphere(x,y,z,r);bounds.includeSphere(x-dx*depth,y-dy*depth,z-dz*depth,r);
    }
}
