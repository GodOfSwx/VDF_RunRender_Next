package dev.archetype.vfx.core;

/** Weighted birth measure over visible tree edges; lifecycle and rendering remain caller-owned. */
public final class SplineGraphSpawnSampler {
    public enum Distribution { ROOT, LENGTH, SURFACE_AREA }
    private final double[] weights;
    private final double[] point=new double[9],material=new double[2];
    private final Model.SplineSpawnSpec surfaceSpec=new Model.SplineSpawnSpec("graph_surface",Model.SplineSpawnSampling.RANDOM,1,1,
            Model.SplineSpawnSection.MESH_SURFACE,0,0,0,null,java.util.List.of(),Model.SplineSurfaceDistribution.AREA);
    public SplineGraphSpawnSampler(double[] weights){
        if(weights.length<1||weights.length>31)throw new IllegalArgumentException("Birth measure requires 1..31 edges");
        this.weights=weights.clone();for(double w:weights)if(!Double.isFinite(w)||w<0||w>1e6)throw new IllegalArgumentException("Invalid birth weight");
    }
    private static long mix(long s){s=(s^(s>>>30))*0xBF58476D1CE4E5B9L;s=(s^(s>>>27))*0x94D049BB133111EBL;return s^(s>>>31);}
    private static double unit(long seed,long salt){return (mix(seed^salt)>>>11)*0x1.0p-53;}
    /** Measures are world lengths or uniformly-scaled side-mesh areas. Writes edge, material fraction, section angle. */
    public boolean sample(Distribution distribution,double[] measures,boolean[] enabled,SplineSpawnSampler[] surfaces,long seed,double[] out){
        if(distribution==null||distribution==Distribution.ROOT||measures.length!=weights.length||enabled.length!=weights.length||out.length<3
                ||distribution==Distribution.SURFACE_AREA&&(surfaces==null||surfaces.length!=weights.length))throw new IllegalArgumentException("Invalid birth tables");
        double sum=0;int last=-1;
        for(int e=0;e<weights.length;e++)if(enabled[e]){
            if(!Double.isFinite(measures[e])||measures[e]<0)throw new IllegalArgumentException("Finite nonnegative birth measure required");
            double m=weights[e]*measures[e];if(!Double.isFinite(m))throw new IllegalArgumentException("Birth measure overflow");
            sum+=m;if(m>0)last=e;
        }
        if(!Double.isFinite(sum))throw new IllegalArgumentException("Birth total overflow");
        if(sum==0){out[0]=-1;out[1]=out[2]=0;return false;}
        double pick=unit(seed,0xA24BAED4963EE407L)*sum;int edge=last;
        for(int e=0;e<weights.length;e++)if(enabled[e]&&weights[e]*measures[e]>0){pick-=weights[e]*measures[e];if(pick<0){edge=e;break;}}
        out[0]=edge;
        if(distribution==Distribution.LENGTH){out[1]=unit(seed,0x9FB21C651E98DF25L);out[2]=unit(seed,0xC13FA9A902A6328FL);}
        else{
            if(surfaces[edge]==null)throw new IllegalArgumentException("Selected surface table missing");
            surfaces[edge].sampleAreaInto(surfaceSpec,unit(seed,0x91E10DA5C79E7B1DL),unit(seed,0x9FB21C651E98DF25L),unit(seed,0xC13FA9A902A6328FL),point,material);
            out[1]=material[0];out[2]=material[1];
        }
        return true;
    }
}
