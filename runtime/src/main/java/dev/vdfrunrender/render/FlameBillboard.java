package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model.Definition;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Bottom-anchored flame sheets with continuous CPU deformation; time is read from Core frames. */
public final class FlameBillboard {
    public static final String PROFILE="runrender:flame_flow";
    static final int COLUMNS=8,ROWS=12;
    private static final int STRIDE=5;
    private static final double[] COLUMN_ENVELOPE=new double[COLUMNS+1];
    static {for(int c=0;c<=COLUMNS;c++)COLUMN_ENVELOPE[c]=Math.sin(Math.PI*c/COLUMNS);}
    // Reused on the render thread, for every sheet. No simulation or frame allocation.
    private final float[] grid=new float[(COLUMNS+1)*(ROWS+1)*STRIDE];
    public static boolean enabled(Definition definition){return PROFILE.equals(definition.metadata().proceduralProfile());}
    static double phase(String component){return (component.hashCode()&65535)*(2*Math.PI/65536);}
    void submit(VertexConsumer vertices,double[] basis,double width,double height,double x,double y,double z,
                float red,float green,float blue,float alpha,Vec3 camera,Matrix4f view,double time,double phase,boolean wire) {
        if(alpha<=0||width==0||height==0)return;
        double originX=x-camera.x,originY=y-camera.y,originZ=z-camera.z;
        for(int row=0;row<=ROWS;row++) {
            double fy=(double)row/ROWS,envelope=row==0||row==ROWS?0:Math.sin(Math.PI*fy);
            double bend=width*.10*fy*fy*(Math.sin(time*3.1-5*fy+phase)+.35*Math.sin(time*4.7-9*fy+phase));
            double lift=height*fy*(1+.04*fy*Math.sin(time*4.1-3*fy+phase));
            double swell=1+.055*fy*Math.sin(time*3.6-5.5*fy+phase);
            double uvDrift=.032*envelope*Math.sin(time*4.3-7*fy+phase);
            float v=(float)(1-fy+.025*envelope*Math.sin(time*3.7-8*fy+phase));
            for(int col=0;col<=COLUMNS;col++) {
                double u=(double)col/COLUMNS,side=(u-.5)*width*swell+bend;
                int at=(row*(COLUMNS+1)+col)*STRIDE;
                grid[at]=(float)(originX+basis[0]*side+basis[3]*lift);
                grid[at+1]=(float)(originY+basis[1]*side+basis[4]*lift);
                grid[at+2]=(float)(originZ+basis[2]*side+basis[5]*lift);
                grid[at+3]=(float)(u+uvDrift*COLUMN_ENVELOPE[col]);grid[at+4]=v;
            }
        }
        for(int row=0;row<ROWS;row++)for(int col=0;col<COLUMNS;col++)for(int corner=0;corner<4;corner++) {
            int cx=col+(corner==1||corner==2?1:0),cy=row+(corner>=2?1:0);
            emit(vertices,(cy*(COLUMNS+1)+cx)*STRIDE,view,red,green,blue,alpha,wire);
            if(wire) {
                int next=(corner+1)%4,nx=col+(next==1||next==2?1:0),ny=row+(next>=2?1:0);
                emit(vertices,(ny*(COLUMNS+1)+nx)*STRIDE,view,red,green,blue,alpha,true);
            }
        }
    }
    private void emit(VertexConsumer out,int at,Matrix4f view,float r,float g,float b,float a,boolean wire) {
        var vertex=out.addVertex(view,grid[at],grid[at+1],grid[at+2]).setColor(r,g,b,a);
        if(!wire)vertex.setUv(grid[at+3],grid[at+4]).setUv2(240,240);
    }
}
