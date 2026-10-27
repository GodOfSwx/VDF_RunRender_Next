package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineSurfaceTextureTest {
    static String document(String mode){
        var root=JsonParser.parseString(SplineTextureTest.json("\"texture_repeat_length\":0.5,")).getAsJsonObject();
        var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.addProperty("wave_amplitude",0);g.addProperty("texture_distance",mode);return root.toString();
    }
    @Test void surfaceSelectionRoundTripsAndNegotiatesIr34() throws Exception {
        for(String mode:new String[]{"SURFACE","CENTERLINE"}){
            var d=VdfLoader.load(document(mode));var g=(Model.SplineMeshGeometry)d.geometries().get("g").spec();
            assertEquals(Model.SplineTextureDistance.valueOf(mode),g.textureDistance());
            assertEquals(g,VdfLoader.load(d.toVdfJson()).geometries().get("g").spec());
            assertEquals(34,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
            var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",33);
            assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v34")));
        }
        var old=VdfLoader.load(PresentationAnimationTest.JSON);
        assertEquals(Model.SplineTextureDistance.CENTERLINE,((Model.SplineMeshGeometry)old.geometries().get("g").spec()).textureDistance());
        assertEquals(21,JsonParser.parseString(CoreCompiler.toIrJson(old)).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void surfaceRejectsMissingMetricAndInvalidMode(){
        String json=document("SURFACE");
        var root=JsonParser.parseString(json).getAsJsonObject();var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.remove("texture_repeat_length");assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
        assertThrows(CoreException.class,()->VdfLoader.load(document("UNKNOWN")));
    }
    private static SplineMeshTemplate template(int permutation,double translation){
        double[] f=new double[24];double[][] basis={{0,0,0},{1,0,0},{0,1,0},{0,0,1}};
        for(int ring=0;ring<2;ring++)for(int row=0;row<4;row++)for(int axis=0;axis<3;axis++)
            f[ring*12+row*3+axis]=basis[row][(axis+permutation)%3]+(row==0?translation+(((axis+permutation)%3)==2?ring*2:0):0);
        double[] section={.5,0,-.25,.5,-.25,-.5, 1,0,-.5,1,-.5,-1};
        return new SplineMeshTemplate(2,3,f,section,new int[]{0,1,4,3,1,2,5,4,2,0,3,5},new float[24],null,true);
    }
    @Test void surfaceMeridianDistancesRespectTwistAxesAndTranslation(){
        for(double twist:new double[]{0,180,360,-720})for(int axes=0;axes<3;axes++){
            var t=template(axes,1e6);double[] p=new double[t.nodeCount()*3],n=new double[p.length],v=new double[t.surfaceUvScratchSize()];float[] out=new float[t.vertexCount()*8];
            t.deformInto(2,4,twist,p,n,out,null,v);
            double angle=Math.toRadians(twist),c=Math.cos(angle),s=Math.sin(angle);
            // Three material meridians: (1,0), (-.5,2), (-.5,-2), doubled at the end.
            double expected=0;
            for(double[] side:new double[][]{{1,0},{-.5,2},{-.5,-2}}){
                double dx=2*(c*side[0]-s*side[1])-side[0],dy=2*(s*side[0]+c*side[1])-side[1];
                expected+=Math.sqrt(dx*dx+dy*dy+4)/3;
            }
            assertEquals(expected,out[3*8+7]*2,1e-6);
            assertEquals(out[3*8+7],out[10*8+7],0,"Both seam copies share the same material meridian");
            for(int vertex:new int[]{2,3,6,7,10,11})assertEquals(out[3*8+7],out[vertex*8+7],0,"Every side of a ring retains a common phase");
            assertThrows(IllegalArgumentException.class,()->t.deformInto(2,4,twist,p,n,out));
            assertThrows(IllegalArgumentException.class,()->t.deformInto(2,4,twist,p,n,out,null,p));
            assertThrows(IllegalArgumentException.class,()->t.deformInto(2,4,twist,p,n,out,null,new double[1]));
        }
    }
    @Test void surfaceDeformationUsesOnlyCallerOwnedWarmedScratch(){
        var t=template(0,0);double[] p=new double[t.nodeCount()*3],n=new double[p.length],v=new double[t.surfaceUvScratchSize()];float[] out=new float[t.vertexCount()*8];
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);long id=Thread.currentThread().threadId();
        for(int i=0;i<20000;i++)t.deformInto(2,4,i%720,p,n,out,null,v);
        long before=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<1000;i++)t.deformInto(2,4,i%720,p,n,out,null,v);
        assertEquals(0,bean.getThreadAllocatedBytes(id)-before);
        double[] saved=v.clone(),p2=new double[p.length],n2=new double[p.length],v2=new double[v.length];float[] out2=new float[out.length];
        t.deformInto(1,1,0,p2,n2,out2,null,v2);assertArrayEquals(saved,v,0,"Second owner cannot overwrite first UV scratch");
    }
}
