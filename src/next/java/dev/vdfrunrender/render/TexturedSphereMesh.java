package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import java.util.HashMap;
import java.util.Map;

/** Object-space XYZ/UV sphere, shared topology; camera affects only the view transform. */
public final class TexturedSphereMesh {
    static final int STRIDE=5;
    private static final Map<Integer,float[]> MESHES=new HashMap<>();
    private TexturedSphereMesh(){}
    static float[] mesh(int facets){
        if(facets<3||facets>64)throw new IllegalArgumentException("Sphere facets must be 3..64");
        return MESHES.computeIfAbsent(facets,TexturedSphereMesh::build);
    }
    private static float[] build(int facets){
        int rings=Math.max(3,facets/2);float[] result=new float[facets*rings*4*STRIDE];int at=0;
        for(int ring=0;ring<rings;ring++)for(int slice=0;slice<facets;slice++)for(int corner=0;corner<4;corner++){
            int row=ring+(corner>=2?1:0),column=slice+(corner==1||corner==2?1:0);
            double v=(double)row/rings,longitude=2*Math.PI*column/facets;
            double radial=row==0||row==rings?0:Math.sin(Math.PI*v);
            result[at++]=(float)(radial*(column==facets?1:Math.cos(longitude)));
            result[at++]=(float)Math.cos(Math.PI*v);
            result[at++]=(float)(radial*(column==facets?0:Math.sin(longitude)));
            // Mirror one complete map onto each hemisphere: both joining meridians sample
            // the exact same edge, even when an artist texture is not pixel-periodic.
            double u=column<=facets*.5?2.0*column/facets:2-2.0*column/facets;
            // Converge all UVs at each pole rather than assigning conflicting pole colors.
            double cap=Math.min(1,Math.min(v,1-v)*8);cap=cap*cap*(3-2*cap);
            result[at++]=(float)(.5+(u-.5)*cap);result[at++]=(float)v;
        }
        return result;
    }
    static void submit(VertexConsumer vertices,float[] mesh,double[] m,double sx,double sy,double sz,
                       double x,double y,double z,float red,float green,float blue,float alpha,
                       Vec3 camera,Matrix4f view,int textureWidth,int textureHeight){
        if(alpha<=0||sx==0||sy==0||sz==0)return;
        double determinant=m[0]*(m[4]*m[8]-m[7]*m[5])-m[3]*(m[1]*m[8]-m[7]*m[2])+m[6]*(m[1]*m[5]-m[4]*m[2]);
        boolean reverse=determinant*sx*sy*sz<0;
        double ox=x-camera.x,oy=y-camera.y,oz=z-camera.z;
        float u0=.5F/Math.max(1,textureWidth),v0=.5F/Math.max(1,textureHeight),uSpan=1-2*u0,vSpan=1-2*v0;
        for(int quad=0;quad<mesh.length;quad+=4*STRIDE)for(int corner=0;corner<4;corner++){
            int at=quad+(reverse?3-corner:corner)*STRIDE;
            double px=mesh[at]*sx,py=mesh[at+1]*sy,pz=mesh[at+2]*sz;
            float vx=(float)(ox+m[0]*px+m[3]*py+m[6]*pz),vy=(float)(oy+m[1]*px+m[4]*py+m[7]*pz),vz=(float)(oz+m[2]*px+m[5]*py+m[8]*pz);
            vertices.addVertex(view,vx,vy,vz).setColor(red,green,blue,Math.clamp(alpha,0,1))
                    .setUv(u0+mesh[at+3]*uSpan,v0+mesh[at+4]*vSpan).setUv2(240,240);
        }
    }
}
