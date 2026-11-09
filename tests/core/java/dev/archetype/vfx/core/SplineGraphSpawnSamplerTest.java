package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.lang.management.ManagementFactory;
import static org.junit.jupiter.api.Assertions.*;

class SplineGraphSpawnSamplerTest {
    private static Model.SplineMeshGeometry geometry(double width,boolean waves){
        String json=SplineSpawnTest.json().replace("\"subdivisions\":8","\"subdivisions\":8,\"section\":\"CIRCLE\",\"section_sides\":8,\"width\":"+width+",\"depth\":"+width+(waves?",\"wave_amplitude\":0.1":""));
        json=json.replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"len\":{\"default\":10,\"min\":1,\"max\":20,\"mutability\":\"RUNTIME\"}},").replace("[0,0,10]","[0,0,{\"parameter\":\"len\"}]");
        return (Model.SplineMeshGeometry)VdfLoader.load(json).geometries().get("curve").spec();
    }
    private static double[] controls(Model.SplineMeshGeometry g){double[] p=new double[g.controlPoints().size()*3];for(int k=0;k<g.controlPoints().size();k++){var v=g.controlPoints().get(k);p[k*3]=v.x();p[k*3+1]=v.y();p[k*3+2]=v.z();}return p;}
    private static SplineSpawnSampler surface(Model.SplineMeshGeometry g){var s=new SplineSpawnSampler(g,true,true,true);s.prepareEvaluated(controls(g),g.controlPoints().size(),g.width(),g.depth(),0,g.waveAmplitude(),g.waveFrequency(),0,0,0);return s;}
    private static SplineGraphParticleFlow flow(){
        var topology=new SplineGraphTopology("root",List.of(new SplineGraphTopology.Edge("a","root","j"),new SplineGraphTopology.Edge("b","j","end")));
        var f=new SplineGraphParticleFlow(topology,Map.of("a",1.,"b",1.),2,24,1);
        for(int e=0;e<2;e++){double[] p={0,0,e,0,0,e+1./3,0,0,e+2./3,0,0,e+1};f.prepare(e,p,p,true);}return f;
    }
    @Test void worldLengthAndAuthorWeightBothControlBirthProbability(){
        var sampler=new SplineGraphSpawnSampler(new double[]{1,2,0});double[] out=new double[3],measure={1,3,100};boolean[] enabled={true,true,true};int[] counts=new int[3];double sum=0;
        for(int seed=0;seed<28000;seed++){assertTrue(sampler.sample(SplineGraphSpawnSampler.Distribution.LENGTH,measure,enabled,null,seed,out));counts[(int)out[0]]++;sum+=out[1];}
        assertEquals(4000,counts[0],200);assertEquals(24000,counts[1],200);assertEquals(0,counts[2]);assertEquals(.5,sum/28000,.01);
    }
    @Test void areaBirthsPreferWideSurfacesAndReturnValidMaterialCoordinates(){
        var small=surface(geometry(2,false));var large=surface(geometry(4,false));var sampler=new SplineGraphSpawnSampler(new double[]{1,1});
        double[] out=new double[3],measures={small.surfaceArea(),large.surfaceArea()};boolean[] enabled={true,true};int first=0;double sum=0;
        assertEquals(2,measures[1]/measures[0],2e-6);
        for(int seed=0;seed<18000;seed++){assertTrue(sampler.sample(SplineGraphSpawnSampler.Distribution.SURFACE_AREA,measures,enabled,new SplineSpawnSampler[]{small,large},seed,out));if(out[0]==0)first++;
            assertTrue(out[1]>=0&&out[1]<=1&&out[2]>=0&&out[2]<1);sum+=out[1];}
        assertEquals(6000,first,180);assertEquals(.5,sum/18000,.01);
    }
    @Test void hiddenZeroAndChangingMeasuresNeverLeakChoices(){
        var sampler=new SplineGraphSpawnSampler(new double[]{1,1});double[] out=new double[3],measure={Double.NaN,4};boolean[] enabled={false,true};
        for(int i=0;i<100;i++){sampler.sample(SplineGraphSpawnSampler.Distribution.LENGTH,measure,enabled,null,i,out);assertEquals(1,out[0]);}
        enabled[1]=false;assertFalse(sampler.sample(SplineGraphSpawnSampler.Distribution.LENGTH,measure,enabled,null,5,out));assertEquals(-1,out[0]);
        enabled[0]=true;measure[0]=2;measure[1]=0;for(int i=0;i<100;i++){sampler.sample(SplineGraphSpawnSampler.Distribution.LENGTH,measure,enabled,null,i,out);assertEquals(0,out[0]);}
    }
    @Test void distributedCursorStartsInsideBranchAndCheckpointRestoresItsPartialTrace(){
        var f=flow();f.begin(.1);f.recycle();int slot=f.advanceAt(4,0,19,.25,1,.4);assertEquals(1,f.edge(slot));assertEquals(.475,f.fraction(slot),1e-12);
        double[] out=new double[6],expected=new double[6];f.sample(slot,.25,out);assertEquals(1.4,out[2],1e-12);assertFalse(f.visible(slot,.2));f.sample(slot,.6,expected);var saved=f.checkpoint();
        f.begin(1);f.retain(4,0);f.recycle();f.advanceAt(4,0,19,0,-1,0);f.restore(saved);f.sample(slot,.6,out);assertArrayEquals(expected,out,0);
    }
    @Test void unavailableBirthWaitsWithoutTravelDebt(){
        var f=flow();f.begin(5);f.recycle();int slot=f.advanceAt(8,0,5,0,-1,0);assertTrue(f.needsBirth(8,0));assertFalse(f.visible(slot,1));
        f.begin(.1);f.retain(8,0);f.recycle();f.advanceAt(8,0,5,0,1,.2);assertFalse(f.needsBirth(8,0));assertEquals(.3,f.fraction(slot),1e-12);
        assertThrows(IllegalArgumentException.class,()->f.advanceAt(9,0,1,0,2,.5));
    }
    @Test void evaluatedSurfaceMatchesExpressionPreparationAndInvalidatesItsCache(){
        var g=geometry(2,true);var s=new SplineSpawnSampler(g,true,true);var reference=new SplineSpawnSampler(g,true,true);double[] point=controls(g),time={.7,0,0},a=new double[9],b=new double[9];
        var spec=new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.RANDOM,1,1,Model.SplineSpawnSection.MESH_SURFACE,0,0,0);
        reference.prepare(g,new double[]{10},time,new double[256]);s.prepareEvaluated(point,g.controlPoints().size(),2,2,0,.1,g.waveFrequency(),0,.7,0);
        for(double f:new double[]{0,.13,.5,.82,1}){reference.sampleInto(spec,f,.23,0,a);s.sampleInto(spec,f,.23,0,b);assertArrayEquals(a,b,0);}
        reference.prepare(g,new double[]{10},time,new double[256]);reference.sampleInto(spec,.5,.23,0,a);
        for(int i=0;i<point.length;i+=3)point[i]+=2;
        reference.prepareEvaluated(point,g.controlPoints().size(),2,2,0,.1,g.waveFrequency(),0,.7,0);reference.sampleInto(spec,.5,.23,0,b);assertTrue(Math.abs(a[0]-b[0])>1);
        reference.prepare(g,new double[]{10},time,new double[256]);reference.sampleInto(spec,.5,.23,0,b);assertArrayEquals(a,b,0);
    }
    @Test void invalidInputRejectedBeforeSelectionOrSurfaceMutation(){
        assertThrows(IllegalArgumentException.class,()->new SplineGraphSpawnSampler(new double[]{-1}));var sampler=new SplineGraphSpawnSampler(new double[]{1});
        assertThrows(IllegalArgumentException.class,()->sampler.sample(SplineGraphSpawnSampler.Distribution.LENGTH,new double[]{Double.NaN},new boolean[]{true},null,1,new double[3]));
        assertThrows(IllegalArgumentException.class,()->sampler.sample(SplineGraphSpawnSampler.Distribution.ROOT,new double[]{1},new boolean[]{true},null,1,new double[3]));
        var g=geometry(2,true);var s=surface(g);assertThrows(IllegalArgumentException.class,()->s.prepareEvaluated(controls(g),g.controlPoints().size(),2,2,0,.3,2,0,0,0));
    }
    @Test void warmedEvaluatedAreaAndBirthSelectionAllocateZeroBytes(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");bean.setThreadAllocatedMemoryEnabled(true);
        var g=geometry(2,true);var s=surface(g);var selector=new SplineGraphSpawnSampler(new double[]{1});double[] p=controls(g),measure=new double[1],out=new double[3];boolean[] enabled={true};var tables=new SplineSpawnSampler[]{s};
        for(int i=0;i<700;i++)exercise(i,g,s,selector,p,measure,enabled,tables,out);
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<100;i++)exercise(i,g,s,selector,p,measure,enabled,tables,out);
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-before,"Warmed evaluated surface + CDF + 128 area births, not adapter/checkpoints");
    }
    private static void exercise(int k,Model.SplineMeshGeometry g,SplineSpawnSampler s,SplineGraphSpawnSampler selector,double[] p,double[] measure,boolean[] enabled,SplineSpawnSampler[] tables,double[] out){
        s.prepareEvaluated(p,g.controlPoints().size(),2,2,0,.1,g.waveFrequency(),0,k*.01,0);measure[0]=s.surfaceArea();
        for(int i=0;i<128;i++)selector.sample(SplineGraphSpawnSampler.Distribution.SURFACE_AREA,measure,enabled,tables,k*128L+i,out);
    }
}
