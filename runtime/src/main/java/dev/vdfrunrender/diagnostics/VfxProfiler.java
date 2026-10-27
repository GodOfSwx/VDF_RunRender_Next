package dev.vdfrunrender.diagnostics;

import java.util.*;

/** Client-thread CPU telemetry. No histories grow with session length; snapshots allocate on demand only. */
public final class VfxProfiler {
    public static final int WINDOW=240;
    public enum Stage { LOCAL_TICK, NETWORK_TICK, PREPARE, SUBMIT, FLUSH, RENDER }
    public record Timing(int samples,double averageMs,double p95Ms,double maxMs){}
    public record Frame(int active,int selected,int distanceCulled,int frustumCulled,int empty,int pending,
                        long liveParticles,long storedRibbonPoints,long submittedParticles,long submittedComponents,
                        long submittedRibbons,long vertices,long flushCalls,boolean failed){}
    public record Snapshot(boolean enabled,Map<Stage,Timing> timings,Frame frame){}
    private final long[][] history=new long[Stage.values().length][WINDOW];
    private final int[] next=new int[Stage.values().length],count=new int[Stage.values().length];
    private final long[] latestNanos=new long[Stage.values().length],sampleSequence=new long[Stage.values().length];
    private long frameSequence;
    private boolean enabled;
    private int active,selected,distance,frustum,empty,pending;
    private long liveParticles,storedPoints,particles,components,ribbons,vertices,flushCalls;
    private boolean failed;
    public boolean enabled(){return enabled;}
    public void setEnabled(boolean value){if(value&&!enabled)reset();enabled=value;}
    /** Clear data while preserving the user's measurement toggle. */
    public void reset(){Arrays.fill(next,0);Arrays.fill(count,0);Arrays.fill(latestNanos,0);clearFrame();}
    public long start(){return enabled?System.nanoTime():0;}
    public long elapsed(long start){return enabled?Math.max(0,System.nanoTime()-start):0;}
    public void end(Stage stage,long start){if(enabled)record(stage,elapsed(start));}
    public void record(Stage stage,long nanos){
        if(!enabled)return;if(nanos<0)throw new IllegalArgumentException("Negative CPU duration");int i=stage.ordinal();
        history[i][next[i]]=nanos;next[i]=(next[i]+1)%WINDOW;count[i]=Math.min(WINDOW,count[i]+1);
        latestNanos[i]=nanos;sampleSequence[i]++;
    }
    /** Latest stage duration, read without allocating a profiler snapshot. */
    public long latestNanos(Stage stage){return latestNanos[stage.ordinal()];}
    /** Monotonic number of recorded samples for a stage, retained across reset/toggle cycles. */
    public long sampleSequence(Stage stage){return sampleSequence[stage.ordinal()];}
    /** Monotonic number of completed renderer frames, retained across reset/toggle cycles. */
    public long frameSequence(){return frameSequence;}
    public long latestSubmittedParticles(){return particles;}
    public long latestLiveParticles(){return liveParticles;}
    public boolean latestFrameFailed(){return failed;}
    public void beginFrame(int active){if(enabled){clearFrame();this.active=active;}}
    private void clearFrame(){active=selected=distance=frustum=empty=pending=0;liveParticles=storedPoints=particles=components=ribbons=vertices=flushCalls=0;failed=false;}
    public void population(long particleCount,long ribbonPoints){if(enabled){liveParticles+=particleCount;storedPoints+=ribbonPoints;}}
    public void selection(int selected,int distance,int frustum,int empty,int pending){if(enabled){this.selected=selected;this.distance=distance;this.frustum=frustum;this.empty=empty;this.pending=pending;}}
    public void component(){if(enabled)components++;}
    public void particle(){if(enabled)particles++;}
    public void ribbon(){if(enabled)ribbons++;}
    public void flush(){if(enabled)flushCalls++;}
    public void finishFrame(long vertices,boolean failed){if(enabled){this.vertices=vertices;this.failed=failed;frameSequence++;}}
    public Snapshot snapshot(){
        var result=new EnumMap<Stage,Timing>(Stage.class);
        for(var stage:Stage.values()){
            int i=stage.ordinal(),n=count[i];if(n==0){result.put(stage,new Timing(0,0,0,0));continue;}
            long[] sorted=Arrays.copyOf(history[i],n);Arrays.sort(sorted);double sum=0;for(long value:sorted)sum+=value;
            result.put(stage,new Timing(n,sum/n/1e6,sorted[(int)Math.ceil(n*.95)-1]/1e6,sorted[n-1]/1e6));
        }
        return new Snapshot(enabled,Collections.unmodifiableMap(result),new Frame(active,selected,distance,frustum,empty,pending,liveParticles,storedPoints,particles,components,ribbons,vertices,flushCalls,failed));
    }
    private static String timing(Snapshot s,Stage stage){var t=s.timings().get(stage);return String.format(Locale.ROOT,"%s %.3f/%.3f/%.3f (n=%d)",stage.name().toLowerCase(Locale.ROOT),t.averageMs(),t.p95Ms(),t.maxMs(),t.samples());}
    public long computeDispatches(){return dev.archetype.vfx.core.compute.ComputeRegistry.gpuDispatches();}
    public long fluidInvocations(){return dev.archetype.vfx.core.compute.ComputeRegistry.fluidInvocations();}
    public long glDispatchCalls(){return dev.archetype.vfx.core.compute.ComputeRegistry.glDispatchCalls();}
    public long cpuFallbacks(){return dev.archetype.vfx.core.compute.ComputeRegistry.cpuFallbacks();}
    public String describe(){
        var s=snapshot();var f=s.frame();
        return "VFX profile "+(s.enabled()?"ON":"OFF")+", window <= "+WINDOW+" samples; CPU ms avg/p95/max\n"
            +timing(s,Stage.LOCAL_TICK)+" | "+timing(s,Stage.NETWORK_TICK)+"\n"
            +timing(s,Stage.RENDER)+" | "+timing(s,Stage.PREPARE)+"\n"
            +timing(s,Stage.SUBMIT)+" | "+timing(s,Stage.FLUSH)+"\n"
            +"Frame: selected="+f.selected()+"/"+f.active()+", culled(distance/frustum/empty/pending)="+f.distanceCulled()+"/"+f.frustumCulled()+"/"+f.empty()+"/"+f.pending()+"\n"
            +"Live particles="+f.liveParticles()+", stored ribbon points="+f.storedRibbonPoints()+"; submitted particles="+f.submittedParticles()+", components="+f.submittedComponents()+", ribbons="+f.submittedRibbons()+", vertices="+f.vertices()+", flush calls="+f.flushCalls()+(f.failed()?"; FAILED frame":"")
            +", compute dispatches="+computeDispatches()+", fluid invocations="+fluidInvocations()+", gl dispatches="+glDispatchCalls()+(cpuFallbacks()>0?", cpu fallbacks="+cpuFallbacks():"");
    }
}
