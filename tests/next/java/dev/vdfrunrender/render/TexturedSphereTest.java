package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TexturedSphereTest {
    private static final double[] BASIS={1,0,0,0,1,0,0,0,1};
    @Test void topologyHasOutwardWindingUnitRadiusAndValidUvsAcrossFacetLimits(){
        for(int facets:new int[]{3,15,32,40,64}){
            float[] mesh=TexturedSphereMesh.mesh(facets);assertSame(mesh,TexturedSphereMesh.mesh(facets));
            assertEquals(facets*Math.max(3,facets/2)*4*5,mesh.length);int triangles=0;
            for(int i=0;i<mesh.length;i+=5){double length=Math.sqrt(mesh[i]*mesh[i]+mesh[i+1]*mesh[i+1]+mesh[i+2]*mesh[i+2]);assertEquals(1,length,1e-6);assertTrue(mesh[i+3]>=0&&mesh[i+3]<=1);assertTrue(mesh[i+4]>=0&&mesh[i+4]<=1);}
            for(int q=0;q<mesh.length;q+=20)for(int[] tri:new int[][]{{0,1,2},{0,2,3}}){
                double[] a=xyz(mesh,q+tri[0]*5),b=xyz(mesh,q+tri[1]*5),c=xyz(mesh,q+tri[2]*5);double dot=outward(a,b,c);
                assertTrue(dot>=-1e-7);if(dot>1e-7)triangles++;
            }
            assertTrue(triangles>0);
        }
        assertThrows(IllegalArgumentException.class,()->TexturedSphereMesh.mesh(2));assertThrows(IllegalArgumentException.class,()->TexturedSphereMesh.mesh(65));
    }
    @Test void joiningMeridianAndPoleVerticesHaveIdenticalPositionsAndUvSamples(){
        int facets=40,rings=20;var m=TexturedSphereMesh.mesh(facets);
        for(int ring=0;ring<rings;ring++){
            int first=ring*facets*20,last=(ring*facets+facets-1)*20;
            for(int[] pair:new int[][]{{first,last+5},{first+15,last+10}})for(int k=0;k<5;k++)assertEquals(m[pair[0]+k],m[pair[1]+k],1e-7);
        }
        for(int i=0;i<m.length;i+=5)if(Math.abs(m[i+1])==1){assertEquals(0,m[i],0);assertEquals(0,m[i+2],0);assertEquals(.5,m[i+3],0);}
    }
    @Test void twoObserversSeeTheSameWorldSurfaceAndLargeCoordinatesDoNotLosePrecision(){
        var a=new Recorded();var b=new Recorded();var mesh=TexturedSphereMesh.mesh(16);
        Vec3 origin=new Vec3(1e9,80,-1e9),eyeA=origin.add(0,0,3),eyeB=origin.add(3,0,0);
        TexturedSphereMesh.submit(a,mesh,BASIS,.7,1.1,.9,origin.x,origin.y,origin.z,.2F,.6F,1,.4F,eyeA,new Matrix4f(),1024,512);
        TexturedSphereMesh.submit(b,mesh,BASIS,.7,1.1,.9,origin.x,origin.y,origin.z,.2F,.6F,1,.4F,eyeB,new Matrix4f(),1024,512);
        assertEquals(mesh.length/5,a.positions.size());assertEquals(a.positions.size(),b.positions.size());
        for(int i=0;i<a.positions.size();i++){
            var pa=a.positions.get(i);var pb=b.positions.get(i);
            assertEquals(pa[0]+eyeA.x-origin.x,pb[0]+eyeB.x-origin.x,3e-7);assertEquals(pa[1],pb[1],3e-7);assertEquals(pa[2]+eyeA.z-origin.z,pb[2]+eyeB.z-origin.z,3e-7);
            assertArrayEquals(a.uvs.get(i),b.uvs.get(i),0);assertArrayEquals(new float[]{.2F,.6F,1,.4F},a.colors.get(i),1e-6F);
            assertTrue(a.uvs.get(i)[0]>=.5F/1024&&a.uvs.get(i)[0]<=1-.5F/1024);
        }
    }
    @Test void reflectedScaleKeepsOutwardFrontFacesAndInvisibleSpheresSubmitNothing(){
        var reflected=new Recorded();TexturedSphereMesh.submit(reflected,TexturedSphereMesh.mesh(16),BASIS,-1,1,1,0,0,0,1,1,1,1,Vec3.ZERO,new Matrix4f(),512,512);
        for(int q=0;q<reflected.positions.size();q+=4){assertTrue(outward(toDouble(reflected.positions.get(q)),toDouble(reflected.positions.get(q+1)),toDouble(reflected.positions.get(q+2)))>=-1e-7);}
        var empty=new Recorded();TexturedSphereMesh.submit(empty,TexturedSphereMesh.mesh(16),BASIS,0,1,1,0,0,0,1,1,1,1,Vec3.ZERO,new Matrix4f(),512,512);assertTrue(empty.positions.isEmpty());
    }
    @Test void opaqueAndTranslucentStaticSphereTexturesValidateButParticleSpheresAndOtherMeshesStillFail(){
        String source="""
            {"vdf_version":1,"id":"test:sphere","quick":{"layers":[{"id":"head","shape":{"kind":"SPHERE","radius":0.5,"facets":24},"material":{"texture":"vdfrunrender:textures/vfx/orb_surface.png","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}}]}}
            """;
        VdfDefinitionRegistry.validate(VdfLoader.load(source));VdfDefinitionRegistry.validate(VdfLoader.load(source.replace("OPAQUE","ALPHA")));
        assertThrows(RuntimeException.class,()->VdfDefinitionRegistry.validate(VdfLoader.load(source.replace("\"radius\":0.5,\"facets\":24","\"size\":0.5").replace("SPHERE","CUBE"))));
        assertThrows(RuntimeException.class,()->VdfDefinitionRegistry.validate(VdfLoader.load(source.replace("\"id\":\"head\"","\"id\":\"head\",\"emit\":{\"particles\":{\"capacity\":8}}"))));
    }
    private static double[] xyz(float[] m,int i){return new double[]{m[i],m[i+1],m[i+2]};}
    private static double[] toDouble(float[] p){return new double[]{p[0],p[1],p[2]};}
    private static double outward(double[] a,double[] b,double[] c){double ux=b[0]-a[0],uy=b[1]-a[1],uz=b[2]-a[2],vx=c[0]-a[0],vy=c[1]-a[1],vz=c[2]-a[2];return (uy*vz-uz*vy)*a[0]+(uz*vx-ux*vz)*a[1]+(ux*vy-uy*vx)*a[2];}
    private static class Recorded implements VertexConsumer {
        final List<float[]> positions=new ArrayList<>(),uvs=new ArrayList<>(),colors=new ArrayList<>();
        public VertexConsumer addVertex(float x,float y,float z){positions.add(new float[]{x,y,z});return this;}
        public VertexConsumer setColor(float r,float g,float b,float a){colors.add(new float[]{r,g,b,a});return this;}
        public VertexConsumer setColor(int r,int g,int b,int a){return setColor(r/255F,g/255F,b/255F,a/255F);}
        public VertexConsumer setUv(float u,float v){uvs.add(new float[]{u,v});return this;}
        public VertexConsumer setUv1(int u,int v){return this;}
        public VertexConsumer setUv2(int u,int v){assertEquals(240,u);assertEquals(240,v);return this;}
        public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
