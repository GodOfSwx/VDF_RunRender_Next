package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineWaveCoordinatesTest {
    @Test void capClassificationKeepsPlanarTextureAndLegacyCoordinateExport(){
        int sides=3,body=12;int[] nodes=new int[36];
        int[] base={0,1,4,3,1,2,5,4,2,0,3,5};System.arraycopy(base,0,nodes,0,12);
        int cursor=body;
        for(int end=0;end<2;end++)for(int side=0;side<sides;side++){
            int next=(side+1)%sides,a=end==0?next:side,b=end==0?side:next,ring=end*sides;
            nodes[cursor++]=6+end;nodes[cursor++]=ring+a;nodes[cursor++]=ring+b;nodes[cursor++]=ring+b;
        }
        float[] uv=new float[nodes.length*2];java.util.Arrays.fill(uv,.375f);
        double[] frames={0,0,0,1,0,0,0,1,0,0,0,1,0,0,2,1,0,0,0,1,0,0,0,1};
        var t=new SplineMeshTemplate(2,3,frames,new double[]{.5,0,-.25,.5,-.25,-.5,.5,0,-.25,.5,-.25,-.5},nodes,uv);
        float[] wave=new float[nodes.length];t.copyWaveCoordinatesInto(wave,null);
        for(int v=0;v<nodes.length;v++){
            assertEquals(v<body?-1:(v<body+12?0:1),t.capEndAt(v));
            assertEquals(.375f,wave[v],0,"Core coordinate export and planar cap texture semantics stay unchanged");
        }
        assertEquals(-1,template().capEndAt(11),"Open template has only body vertices");
        assertThrows(IndexOutOfBoundsException.class,()->t.capEndAt(-1));
        assertThrows(IndexOutOfBoundsException.class,()->t.capEndAt(t.vertexCount()));
    }
    @Test void surfaceWavesRoundTripAndRequireIr36() throws Exception {
        for(String amplitude:new String[]{"0.1","{\"mul\":[0.1,{\"abs\":{\"sin\":{\"time\":\"EFFECT_TIME\"}}}]}"}){
            var r=JsonParser.parseString(SplineSurfaceTextureTest.document("SURFACE")).getAsJsonObject();
            r.getAsJsonArray("geometries").get(0).getAsJsonObject().add("wave_amplitude",JsonParser.parseString(amplitude));
            var d=VdfLoader.load(r.toString());assertEquals(36,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
            assertEquals(d.geometries().get("g").spec(),VdfLoader.load(d.toVdfJson()).geometries().get("g").spec());
            var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",35);
            assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v36")));
        }
    }
    private static SplineMeshTemplate template(){
        int[] nodes={0,1,4,3,1,2,5,4,2,0,3,5};float[] uv=new float[24];
        for(int v=0;v<nodes.length;v++)uv[v*2+1]=nodes[v]/3;
        double[] f={0,0,0,1,0,0,0,1,0,0,0,1, 0,0,2,1,0,0,0,1,0,0,0,1};
        return new SplineMeshTemplate(2,3,f,new double[]{.5,0,-.25,.5,-.25,-.5, 1,0,-.5,1,-.5,-1},nodes,uv,null,true);
    }
    @Test void separateCoordinateSurvivesSurfaceStretchAndTwist(){
        var t=template();double[] p=new double[t.nodeCount()*3],n=new double[p.length],uv=new double[t.surfaceUvScratchSize()];float[] out=new float[t.vertexCount()*8],wave=new float[t.vertexCount()];
        t.deformInto(2,4,180,p,n,out,null,uv);t.copyWaveCoordinatesInto(wave,null);
        assertEquals(0,wave[0],0);assertEquals(1,wave[3],0);
        assertTrue(out[3*8+7]>wave[3],"Surface texture follows stretch; wave phase retains centerline V");
        float[] saved=wave.clone();t.deformInto(.1,.2,-720,p,n,out,null,uv);t.copyWaveCoordinatesInto(wave,null);assertArrayEquals(saved,wave,0);
        assertThrows(IllegalArgumentException.class,()->t.copyWaveCoordinatesInto(new float[1],null));
    }
    @Test void waveCoordinateExportAllocatesNoWarmedHeap(){
        var t=template();float[] out=new float[t.vertexCount()];
        for(int i=0;i<20000;i++)t.copyWaveCoordinatesInto(out,null);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);long id=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<1000;i++)t.copyWaveCoordinatesInto(out,null);
        assertEquals(0,bean.getThreadAllocatedBytes(id)-before);
    }
}
