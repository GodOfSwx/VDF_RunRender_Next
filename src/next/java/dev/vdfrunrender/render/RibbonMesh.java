package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.RibbonTrails.TrailFrame;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Shared vertices on a continuous camera-facing strip; no independent billboard segments. */
public final class RibbonMesh {
    private static final int STRIDE=11;
    private double[] points=new double[0];
    public void submit(VertexConsumer out,TrailFrame input,boolean smooth,Vec3 camera,Matrix4f view,boolean wire){
        submit(out,input,smooth,camera,view,wire,true);
    }
    public void submit(VertexConsumer out,TrailFrame input,boolean smooth,Vec3 camera,Matrix4f view,boolean wire,boolean textured){
        if(input.count<2)return;int divisions=smooth?4:1,capacity=((input.count-1)*divisions+1)*STRIDE;
        if(points.length<capacity)points=new double[capacity];int count=0;
        for(int segment=0;segment<input.count-1;segment++)for(int step=0;step<divisions;step++){
            double t=(double)step/divisions;int at=count++*STRIDE;
            int prev=Math.max(0,segment-1),next=Math.min(input.count-1,segment+2);double length=distance(input,segment,segment+1);
            double d0=distance(input,prev,segment+1),d1=distance(input,segment,next);
            double m0=d0>1e-12?Math.min(.5,length*.75/d0):0,m1=d1>1e-12?Math.min(.5,length*.75/d1):0;
            points[at]=center(input.x,segment,prev,next,t,m0,m1,smooth)-camera.x;
            points[at+1]=center(input.y,segment,prev,next,t,m0,m1,smooth)-camera.y;
            points[at+2]=center(input.z,segment,prev,next,t,m0,m1,smooth)-camera.z;
            attributes(input,segment,segment+1,t,at);
        }
        int last=input.count-1,at=count++*STRIDE;points[at]=input.x[last]-camera.x;points[at+1]=input.y[last]-camera.y;points[at+2]=input.z[last]-camera.z;attributes(input,last,last,0,at);
        for(int row=0;row<count;row++){
            int p=Math.max(0,row-1)*STRIDE,n=Math.min(count-1,row+1)*STRIDE,base=row*STRIDE;
            double tx=points[n]-points[p],ty=points[n+1]-points[p+1],tz=points[n+2]-points[p+2];double length=Math.sqrt(tx*tx+ty*ty+tz*tz);
            if(length<1e-10&&row+1<count){tx=points[n]-points[base];ty=points[n+1]-points[base+1];tz=points[n+2]-points[base+2];length=Math.sqrt(tx*tx+ty*ty+tz*tz);}
            if(length<1e-10){tx=0;ty=1;tz=0;length=1;}tx/=length;ty/=length;tz/=length;
            double sx=ty*-points[base+2]-tz*-points[base+1],sy=tz*-points[base]-tx*-points[base+2],sz=tx*-points[base+1]-ty*-points[base];length=Math.sqrt(sx*sx+sy*sy+sz*sz);
            if(length<1e-8){double ax=Math.abs(tx)<.8?1:0,ay=ax==0?1:0,dot=tx*ax+ty*ay;sx=ax-tx*dot;sy=ay-ty*dot;sz=-tz*dot;length=Math.sqrt(sx*sx+sy*sy+sz*sz);}
            sx/=length;sy/=length;sz/=length;
            if(row>0&&sx*points[base-STRIDE+8]+sy*points[base-STRIDE+9]+sz*points[base-STRIDE+10]<0){sx=-sx;sy=-sy;sz=-sz;}
            double half=points[base+3]*.5;points[base+8]=sx*half;points[base+9]=sy*half;points[base+10]=sz*half;
        }
        for(int row=0;row<count-1;row++)for(int corner=0;corner<4;corner++){
            int node=row+(corner>=2?1:0);double side=corner==1||corner==2?1:-1;emit(out,node,side,view,wire||!textured);
            if(wire){int next=(corner+1)%4;emit(out,row+(next>=2?1:0),next==1||next==2?1:-1,view,true);}
        }
    }
    private static double distance(TrailFrame f,int a,int b){double x=f.x[b]-f.x[a],y=f.y[b]-f.y[a],z=f.z[b]-f.z[a];return Math.sqrt(x*x+y*y+z*z);}
    private static double center(double[] values,int i,int prev,int next,double t,double m0,double m1,boolean smooth){
        if(!smooth)return values[i]+(values[i+1]-values[i])*t;
        // Work in segment-relative doubles to preserve small motion at large world coordinates.
        double d=values[i+1]-values[i],a=(values[i+1]-values[prev])*m0,b=(values[next]-values[i])*m1;
        return values[i]+(-2*t*t*t+3*t*t)*d+(t*t*t-2*t*t+t)*a+(t*t*t-t*t)*b;
    }
    private void attributes(TrailFrame f,int i,int j,double t,int at){points[at+3]=mix(f.width,i,j,t);points[at+4]=mix(f.r,i,j,t);points[at+5]=mix(f.g,i,j,t);points[at+6]=mix(f.b,i,j,t);points[at+7]=mix(f.a,i,j,t);}
    private static double mix(double[] a,int i,int j,double t){return a[i]+(a[j]-a[i])*t;}
    private void emit(VertexConsumer out,int node,double side,Matrix4f view,boolean wire){int at=node*STRIDE;
        var vertex=out.addVertex(view,(float)(points[at]+points[at+8]*side),(float)(points[at+1]+points[at+9]*side),(float)(points[at+2]+points[at+10]*side)).setColor((float)points[at+4],(float)points[at+5],(float)points[at+6],(float)points[at+7]);
        if(!wire)vertex.setUv(side<0?0:1,.5F).setUv2(240,240);
    }
}
