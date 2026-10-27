package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** CPU vertex colors and core UV flow; all draws still use Minecraft's existing shaders. */
final class OrbEnergySurface {
    private OrbEnergySurface(){}
    static double smooth(double a,double b,double value){double t=Math.clamp((value-a)/(b-a),0,1);return t*t*(3-2*t);}
    static double alpha(int role,double facing,double x,double y,double z,double time){
        if(role==1)return 1;
        double edge=smooth(0,.14,facing);
        if(role==2)return edge*Math.pow(1-Math.clamp(facing,0,1),2.6)*(.85+.15*Math.sin(4*x+3*y+2*z-time*1.8));
        return edge*(.48+.20*Math.sin(3*x+4*y-2*z+time*.8))*(.6+.4*Math.clamp(facing,0,1));
    }
    static double reflect(double value){double t=value-2*Math.floor(value/2);return t<=1?t:2-t;}
    static double coreU(double u,double x,double y,double z,double time){return reflect(u+time*.13+.09*Math.sin(4*y+3*z-time*1.5));}
    static double coreV(double v,double x,double time){return Math.clamp(v+.045*Math.sin(4*x-time*1.2)*Math.sin(Math.PI*v),0,1);}
    static void submit(VertexConsumer out,float[] mesh,double[] m,double sx,double sy,double sz,
                       double x,double y,double z,float r,float g,float b,float opacity,Vec3 camera,Matrix4f view,
                       int role,double time,int width,int height){
        if(opacity<=0||sx==0||sy==0||sz==0)return;
        double det=m[0]*(m[4]*m[8]-m[7]*m[5])-m[3]*(m[1]*m[8]-m[7]*m[2])+m[6]*(m[1]*m[5]-m[4]*m[2]);
        boolean reverse=det*sx*sy*sz<0;double ox=x-camera.x,oy=y-camera.y,oz=z-camera.z;
        double u0=.5/Math.max(1,width),v0=.5/Math.max(1,height);
        for(int quad=0;quad<mesh.length;quad+=20)for(int corner=0;corner<4;corner++){
            int at=quad+(reverse?3-corner:corner)*5;double lx=mesh[at],ly=mesh[at+1],lz=mesh[at+2];
            double px=lx*sx,py=ly*sy,pz=lz*sz;
            double wx=ox+m[0]*px+m[3]*py+m[6]*pz,wy=oy+m[1]*px+m[4]*py+m[7]*pz,wz=oz+m[2]*px+m[5]*py+m[8]*pz;
            double nx=m[0]*lx/sx+m[3]*ly/sy+m[6]*lz/sz,ny=m[1]*lx/sx+m[4]*ly/sy+m[7]*lz/sz,nz=m[2]*lx/sx+m[5]*ly/sy+m[8]*lz/sz;
            double length=Math.sqrt((nx*nx+ny*ny+nz*nz)*(wx*wx+wy*wy+wz*wz));
            double facing=length>1e-12?-(nx*wx+ny*wy+nz*wz)/length:0;
            float a=(float)Math.clamp(opacity*alpha(role,facing,lx,ly,lz,time),0,1);
            var vertex=out.addVertex(view,(float)wx,(float)wy,(float)wz).setColor(r,g,b,a);
            if(role==1)vertex.setUv((float)(u0+coreU(mesh[at+3],lx,ly,lz,time)*(1-2*u0)),(float)(v0+coreV(mesh[at+4],lx,time)*(1-2*v0))).setUv2(240,240);
        }
    }
}
