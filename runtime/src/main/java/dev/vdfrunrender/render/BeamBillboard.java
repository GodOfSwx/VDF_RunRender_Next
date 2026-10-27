package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model.Definition;

/** Optional runtime presentation preset, expressed through Core's existing metadata contract. */
public final class BeamBillboard {
    public static final String PROFILE="runrender:axial_beam";
    private BeamBillboard(){}
    public static boolean enabled(Definition definition){return PROFILE.equals(definition.metadata().proceduralProfile());}

    /** Prepares the axial strip and its submission position from the authored START pivot. */
    static void place(double[] orientation,double cameraX,double cameraY,double cameraZ,double length,double[] position) {
        basis(orientation,cameraX-position[0],cameraY-position[1],cameraZ-position[2],orientation);
        position[0]+=orientation[3]*length*.5;
        position[1]+=orientation[4]*length*.5;
        position[2]+=orientation[5]*length*.5;
    }

    /** World endpoints determine the axis. Width alone faces the viewer; endpoints never rotate with camera. */
    static boolean pointBasis(dev.vdfrunrender.runtime.PointBeam.Frame frame,double cameraX,double cameraY,double cameraZ,double[] out){
        if(!frame.visible||frame.length<1e-7){java.util.Arrays.fill(out,0);return false;}
        double fx=(frame.tx-frame.sx)/frame.length,fy=(frame.ty-frame.sy)/frame.length,fz=(frame.tz-frame.sz)/frame.length;
        double rx=fz,ry=0,rz=-fx,length=Math.hypot(rx,rz);
        if(length<1e-12){rx=0;ry=-fz;rz=fy;length=Math.hypot(ry,rz);}
        out[0]=rx/length;out[1]=ry/length;out[2]=rz/length;
        out[3]=fy*out[2]-fz*out[1];out[4]=fz*out[0]-fx*out[2];out[5]=fx*out[1]-fy*out[0];
        out[6]=fx;out[7]=fy;out[8]=fz;
        basis(out,cameraX-frame.sx,cameraY-frame.sy,cameraZ-frame.sz,out);return true;
    }

    /** Local +Z stays the beam axis; output XY is the camera-facing strip (width, length). */
    static void basis(double[] orientation,double cameraX,double cameraY,double cameraZ,double[] out) {
        double ax=orientation[6],ay=orientation[7],az=orientation[8];
        double axisLength=Math.sqrt(ax*ax+ay*ay+az*az);ax/=axisLength;ay/=axisLength;az/=axisLength;
        double vx=ay*cameraZ-az*cameraY,vy=az*cameraX-ax*cameraZ,vz=ax*cameraY-ay*cameraX;
        double length=Math.sqrt(vx*vx+vy*vy+vz*vz);
        double viewLength=Math.sqrt(cameraX*cameraX+cameraY*cameraY+cameraZ*cameraZ);
        // End-on view has no unique plane. Keep a deterministic perpendicular, with no NaN/roll jitter.
        if(length<=1e-8*Math.max(1,viewLength)) {
            double dot=orientation[0]*ax+orientation[1]*ay+orientation[2]*az;
            vx=orientation[0]-dot*ax;vy=orientation[1]-dot*ay;vz=orientation[2]-dot*az;
            length=Math.sqrt(vx*vx+vy*vy+vz*vz);
        }
        vx/=length;vy/=length;vz/=length;
        out[0]=vx;out[1]=vy;out[2]=vz;out[3]=ax;out[4]=ay;out[5]=az;
        out[6]=vy*az-vz*ay;out[7]=vz*ax-vx*az;out[8]=vx*ay-vy*ax;
    }
}
