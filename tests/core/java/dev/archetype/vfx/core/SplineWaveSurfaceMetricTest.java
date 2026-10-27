package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineWaveSurfaceMetricTest {
    private static SplineMeshTemplate template(int permutation, boolean capped) {
        int rings=65,sides=8,body=(rings-1)*sides*4;
        double[] frames=new double[rings*12],sections=new double[rings*sides*2];
        int[] nodes=new int[body+(capped?sides*8:0)];float[] uv=new float[nodes.length*2];
        for(int r=0;r<rings;r++){
            frames[r*12+(2+permutation)%3]=5*r/(rings-1.);
            for(int a=0;a<3;a++)frames[r*12+3+a*3+(a+permutation)%3]=1;
            for(int s=0;s<sides;s++){sections[(r*sides+s)*2]=.5*Math.cos(s*Math.PI*2/sides);sections[(r*sides+s)*2+1]=.5*Math.sin(s*Math.PI*2/sides);}
        }
        int v=0;
        for(int r=0;r<rings-1;r++)for(int s=0;s<sides;s++){
            int next=(s+1)%sides;int[] quad={r*sides+s,r*sides+next,(r+1)*sides+next,(r+1)*sides+s};
            for(int c=0;c<4;c++,v++){nodes[v]=quad[c];uv[v*2]=(float)(s+(c==1||c==2?1:0))/sides;uv[v*2+1]=(float)(r+(c<2?0:1))/(rings-1);}
        }
        if(capped)for(int end=0;end<2;end++)for(int s=0;s<sides;s++){
            int next=(s+1)%sides,r=end*(rings-1),a=end==0?next:s,b=end==0?s:next;
            for(int node:new int[]{rings*sides+end,r*sides+a,r*sides+b,r*sides+b}){nodes[v]=node;uv[v*2]=.37f;uv[v*2+1]=.63f;v++;}
        }
        return new SplineMeshTemplate(rings,sides,frames,sections,nodes,uv,null,true);
    }
    private static float[] mesh(SplineMeshTemplate t){
        double[] p=new double[t.nodeCount()*3],n=new double[p.length];float[] out=new float[t.vertexCount()*8];
        t.deformInto(.65,.65,0,p,n,out,null,new double[t.ringCount()]);return out;
    }
    @Test void waveMetricIsPositiveAxisInvariantAndDoesNotChangePositionsNormalsOrCaps(){
        float expected=0;
        for(int axis=0;axis<3;axis++){
            var t=template(axis,true);float[] out=mesh(t),saved=out.clone();var metric=new SplineWaveSurfaceMetric(t);metric.captureBase(out);
            assertFalse(metric.update(t,null,out,5,0,4,.7f,2,.3f,.1f));assertArrayEquals(saved,out);
            assertTrue(metric.update(t,null,out,5,.2f,4,.7f,2,.3f,.1f));
            int body=(t.ringCount()-1)*8*4;
            float end=out[(body-1)*8+7];assertTrue(end>1.05);
            if(axis==0)expected=end;else assertEquals(expected,end,2e-7);
            for(int v=0;v<t.vertexCount();v++)for(int k=0;k<8;k++)
                if(k!=7||v>=body)assertEquals(saved[v*8+k],out[v*8+k],0,"Only body texture V changes");
            assertTrue(metric.update(t,null,out,5,0,4,.7f,2,.3f,.1f));assertArrayEquals(saved,out);
        }
    }
    @Test void phaseChangesAreIndependentOfRemappedTextureAndInvalidInputsAreTransactional(){
        var t=template(0,false);float[] out=mesh(t),base=out.clone();var metric=new SplineWaveSurfaceMetric(t);metric.captureBase(out);
        metric.update(t,null,out,5,.2f,4,.7f,2,.3f,0);float[] first=out.clone();
        assertFalse(metric.update(t,null,out,5,.2f,4,.7f,2,.3f,0));assertArrayEquals(first,out);
        assertThrows(IllegalArgumentException.class,()->metric.update(t,null,out,5,.3f,4,0,2,0,0));assertArrayEquals(first,out);
        metric.update(t,null,out,5,.2f,4,1.7f,2,.3f,0);
        var independent=new SplineWaveSurfaceMetric(t);independent.captureBase(base);independent.update(t,null,base,5,.2f,4,1.7f,2,.3f,0);assertArrayEquals(base,out);
    }
    @Test void schemaRequiresIr38MetricRepeatAndBoundedTopology() throws Exception {
        String json=SplineSurfaceTextureTest.document("SURFACE_WAVE");var d=VdfLoader.load(json);
        assertEquals(38,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(d.geometries().get("g").spec(),VdfLoader.load(d.toVdfJson()).geometries().get("g").spec());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",37);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v38")));
        var root=JsonParser.parseString(json).getAsJsonObject();var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();g.remove("texture_repeat_length");
        assertThrows(CoreException.class,()->VdfLoader.load(root.toString()));
        g.addProperty("texture_repeat_length",.5);g.addProperty("section","STAR");g.addProperty("section_sides",32);g.addProperty("subdivisions",32);g.addProperty("capped",true);
        g.add("control_points",JsonParser.parseString("[[0,0,0],[0,0,1],[0,0,2],[0,0,3],[0,0,4],[0,0,5],[0,0,6],[0,0,7],[0,0,8]]"));
        assertTrue(assertThrows(CoreException.class,()->VdfLoader.load(root.toString())).getMessage().contains("budget"));
        g.addProperty("capped",false);assertDoesNotThrow(()->VdfLoader.load(root.toString()));
        g.addProperty("section","CIRCLE");g.addProperty("capped",true);
        g.add("section_morph",JsonParser.parseString("[{\"time\":0,\"section\":\"CIRCLE\"},{\"time\":1,\"section\":\"STAR\"}]"));
        assertTrue(assertThrows(CoreException.class,()->VdfLoader.load(root.toString())).getMessage().contains("budget"));
    }
    @Test void warmedMetricUpdatesAllocateZeroHeap(){
        var t=template(0,true);float[] out=mesh(t);var metric=new SplineWaveSurfaceMetric(t);metric.captureBase(out);
        for(int i=0;i<10000;i++)metric.update(t,null,out,5,.2f,4,.7f,2,i*.001f,.1f);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long id=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<1000;i++)metric.update(t,null,out,5,.2f,4,.7f,2,i*.001f,.1f);
        assertEquals(0,bean.getThreadAllocatedBytes(id)-start);
    }

    @Test void floatEndpointNormMatchesScaledHypotOracleAcrossWaveControls() {
        for (int axis=0;axis<3;axis++) for (boolean capped:new boolean[]{false,true}) {
            var t=template(axis,capped);float[] base=mesh(t);
            for(float frequency:new float[]{0,4,32}) for(float time:new float[]{-9,.3f,1234}) {
                float[] out=base.clone();var metric=new SplineWaveSurfaceMetric(t);metric.captureBase(out);
                float fade=capped?.1f:0;
                metric.update(t,null,out,5,.25f,frequency,.7f,-2,time,fade);
                float[] expected=hypotOracle(t,base,5,.25f,frequency,.7f,-2,time,fade);
                int sides=(t.nodeCount()-2)/t.ringCount();
                for(int ring=0;ring<t.ringCount()-1;ring++)for(int side=0;side<sides;side++)for(int corner=0;corner<4;corner++) {
                    int p=((ring*sides+side)*4+corner)*8+7;
                    float v=expected[ring+(corner<2?0:1)];
                    assertEquals(v,out[p],2*Math.ulp(v),"Unscaled norm matches robust hypot metric");
                }
            }
        }
    }

    // Independent displaced positions and the previous scaled-hypot distance kernel.
    private static float[] hypotOracle(SplineMeshTemplate t,float[] mesh,double length,
                                       float amplitude,float frequency,float phase,float speed,float time,float fade) {
        int rings=t.ringCount(),sides=(t.nodeCount()-2)/rings;
        float[] result=new float[rings];double[][] previous=new double[sides][3];double distance=0;
        for(int ring=0;ring<rings;ring++) {
            double interval=0;
            for(int side=0;side<sides;side++) {
                int v=ring==0?side*4:((ring-1)*sides+side)*4+3,p=v*8;
                float w=t.waveCoordinateAt(v,null),tau=(float)(2*Math.PI);
                float envelope=1;
                if(fade>0){float a=Math.clamp(w/fade,0,1),b=Math.clamp((1-w)/fade,0,1);envelope=a*a*(3-2*a)*b*b*(3-2*b);}
                float displacement=amplitude*(float)Math.sin(w*frequency*tau+mesh[p+6]*tau+time*speed+phase)*envelope;
                float nx=mesh[p+3],ny=mesh[p+4],nz=mesh[p+5];
                float norm=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
                if(norm>.0001f){nx/=norm;ny/=norm;nz/=norm;}else{nx=0;ny=1;nz=0;}
                float x=mesh[p]+nx*displacement,y=mesh[p+1]+ny*displacement,z=mesh[p+2]+nz*displacement;
                if(ring>0)interval+=Math.hypot(Math.hypot((double)x-previous[side][0],(double)y-previous[side][1]),(double)z-previous[side][2]);
                previous[side][0]=x;previous[side][1]=y;previous[side][2]=z;
            }
            distance+=interval/sides;result[ring]=(float)(distance/length);
        }
        return result;
    }

    @Test void finiteFloatDistanceExtremesAndInvalidPositionsStaySafe() {
        var t=template(0,false);int sides=(t.nodeCount()-2)/t.ringCount();
        for(float scale:new float[]{Float.MIN_VALUE,1e-30f,1,1e30f,Float.MAX_VALUE}) {
            float[] base=mesh(t);
            for(int v=0;v<t.vertexCount();v++)for(int k=0;k<3;k++)
                base[v*8+k]=((v/4)%2==0?scale:-scale);
            float[] out=base.clone();var metric=new SplineWaveSurfaceMetric(t);metric.captureBase(out);
            double length=Math.max(1e-30,4*(double)scale);
            metric.update(t,null,out,length,.2f,4,.7f,2,.3f,0);
            float[] expected=hypotOracle(t,base,length,.2f,4,.7f,2,.3f,0);
            for(int ring=0;ring<t.ringCount();ring++) {
                int v=ring==0?0:((ring-1)*sides)*4+3;
                assertTrue(Float.isFinite(out[v*8+7]));
                assertEquals(expected[ring],out[v*8+7],2*Math.ulp(expected[ring]));
            }
        }
        float[] bad=mesh(t);bad[0]=Float.NaN;float[] saved=bad.clone();
        var metric=new SplineWaveSurfaceMetric(t);metric.captureBase(bad);
        assertThrows(IllegalArgumentException.class,()->metric.update(t,null,bad,5,.2f,4,.7f,2,.3f,0));
        assertArrayEquals(saved,bad,"Invalid position must not publish partial UV");
    }
}
