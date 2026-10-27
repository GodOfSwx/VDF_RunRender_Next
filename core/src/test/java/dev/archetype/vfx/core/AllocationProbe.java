package dev.archetype.vfx.core;

import com.google.gson.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.Arrays;
import java.util.function.Supplier;

/** Diagnostic microbenchmark, not a timing assertion or a Minecraft FPS guarantee. */
public final class AllocationProbe {
    static volatile Object sink;
    private static final double STEP_SECONDS = .001;
    private static final int LARGE_POOL = 4096;
    private static final int PARTICLE_TRIALS = 5;
    private static JsonObject PARTICLE_TEMPLATE;

    public static void main(String[] args) throws Exception {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!bean.isThreadAllocatedMemorySupported()) {
            System.out.println("Allocation measurement unavailable; reporting timings only");
        } else {
            bean.setThreadAllocatedMemoryEnabled(true);
        }

        var raw=JsonParser.parseString(Files.readString(Path.of("examples/golden_dome.vdf.json"))).getAsJsonObject();
        raw.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .addProperty("element_lifetime_seconds",10000);
        var definition=VdfLoader.load(raw.toString());
        var mutable=CoreEffectInstance.start(definition);var frame=mutable.newFrameBuffer();
        var immutable=CoreEffectInstance.start(definition);
        for(int i=0;i<200000;i++){mutable.advance(STEP_SECONDS);mutable.snapshotInto(frame);sink=immutable.update(STEP_SECONDS);}
        int count=100000;
        measure("Reusable WORLD steady tick",bean,count,()->{mutable.advance(STEP_SECONDS);mutable.snapshotInto(frame);});
        measure("Immutable snapshot tick",bean,count,()->sink=immutable.update(STEP_SECONDS));

        PARTICLE_TEMPLATE=JsonParser.parseString(Files.readString(Path.of("examples/golden_dome.vdf.json"))).getAsJsonObject();
        runParticleSnapshotProbes(bean);
    }

    private static void runParticleSnapshotProbes(com.sun.management.ThreadMXBean bean) {
        measureParticleScenario("Sparse particle advance + snapshot",bean,
                ()->particleEffect(LARGE_POOL,8,0,1000,"DROP_NEWEST",false,false),5000,128,false,false);
        measureParticleScenario("Sparse force-particle advance + snapshot",bean,
                ()->particleEffect(LARGE_POOL,8,0,1000,"DROP_NEWEST",false,true),5000,128,false,false);
        measureParticleScenario("Full-pool particle advance + snapshot",bean,
                ()->particleEffect(LARGE_POOL,LARGE_POOL,8192,1000,"DROP_NEWEST",false,false),1000,128,false,false);
        measureParticleScenario("Expiring-pool advance + snapshot + event drain",bean,
                ()->particleEffect(LARGE_POOL,LARGE_POOL,0,.2,"DROP_OLDEST",false,false),200,101,false,true);
        measureParticleScenario("Full-pool movement/flipbook/trail advance + snapshots",bean,
                ()->particleEffect(LARGE_POOL,LARGE_POOL,8192,1000,"DROP_OLDEST",true,false),1000,300,true,false);
        measureConcurrentParticleEffects(bean,4,1024,1000,300,true);
    }

    private static void measureParticleScenario(String label,com.sun.management.ThreadMXBean bean,
            Supplier<CoreEffectInstance> factory,int ticks,int warmup,boolean includeTrails,boolean drainEvents) {
        double[] micros=new double[PARTICLE_TRIALS],bytesPerOperation=new double[PARTICLE_TRIALS];
        long id=Thread.currentThread().threadId();
        for(int trial=0;trial<PARTICLE_TRIALS;trial++) {
            var effect=factory.get();
            var particles=effect.newParticleFrameBuffer();
            var trails=includeTrails?effect.newParticleTrailBuffer():null;
            var events=drainEvents?effect.newParticleEventBuffer():null;
            for(int i=0;i<warmup;i++) {
                effect.advance(STEP_SECONDS);effect.snapshotParticlesInto(particles);
                if(includeTrails)effect.snapshotParticleTrailsInto(trails);
                if(drainEvents)effect.drainParticleEventsInto(events);
            }
            long beforeBytes=allocatedBytes(bean,id),start=System.nanoTime();
            for(int i=0;i<ticks;i++) {
                effect.advance(STEP_SECONDS);effect.snapshotParticlesInto(particles);
                if(includeTrails)effect.snapshotParticleTrailsInto(trails);
                if(drainEvents)effect.drainParticleEventsInto(events);
            }
            micros[trial]=(System.nanoTime()-start)/(double)ticks/1000;
            long afterBytes=allocatedBytes(bean,id);
            bytesPerOperation[trial]=beforeBytes<0||afterBytes<0?-1:(afterBytes-beforeBytes)/(double)ticks;
        }
        Arrays.sort(micros);Arrays.sort(bytesPerOperation);
        double medianBytes=bytesPerOperation[PARTICLE_TRIALS/2];
        if(medianBytes<0)
            System.out.printf("%s: median %.3f us/op (%d trials x %d ticks)%n",label,
                    micros[PARTICLE_TRIALS/2],PARTICLE_TRIALS,ticks);
        else
            System.out.printf("%s: median %.2f bytes/op, %.3f us/op (%d trials x %d ticks)%n",label,
                    medianBytes,micros[PARTICLE_TRIALS/2],PARTICLE_TRIALS,ticks);
    }

    private static void measureConcurrentParticleEffects(com.sun.management.ThreadMXBean bean,
            int effectCount,int capacity,int ticks,int warmup,boolean includeTrails) {
        double[] micros=new double[PARTICLE_TRIALS],bytesPerOperation=new double[PARTICLE_TRIALS];
        long id=Thread.currentThread().threadId();
        for(int trial=0;trial<PARTICLE_TRIALS;trial++) {
            var effects=new CoreEffectInstance[effectCount];
            var particles=new CoreEffectInstance.ParticleFrameBuffer[effectCount];
            var trails=includeTrails?new CoreEffectInstance.ParticleTrailBuffer[effectCount]:null;
            for(int i=0;i<effectCount;i++) {
                effects[i]=particleEffect(capacity,capacity,capacity*2.0,1000,"DROP_OLDEST",includeTrails,false);
                particles[i]=effects[i].newParticleFrameBuffer();
                if(includeTrails)trails[i]=effects[i].newParticleTrailBuffer();
            }
            for(int tick=0;tick<warmup;tick++)
                advanceAndSnapshotEffects(effects,particles,trails,includeTrails);
            long beforeBytes=allocatedBytes(bean,id),start=System.nanoTime();
            for(int tick=0;tick<ticks;tick++)
                advanceAndSnapshotEffects(effects,particles,trails,includeTrails);
            micros[trial]=(System.nanoTime()-start)/(double)ticks/1000;
            long afterBytes=allocatedBytes(bean,id);
            bytesPerOperation[trial]=beforeBytes<0||afterBytes<0?-1:(afterBytes-beforeBytes)/(double)ticks;
        }
        Arrays.sort(micros);Arrays.sort(bytesPerOperation);
        double medianBytes=bytesPerOperation[PARTICLE_TRIALS/2];
        String label=effectCount+" simultaneous effects ("+(effectCount*capacity)+" configured particle slots)";
        if(medianBytes<0)
            System.out.printf("%s: median %.3f us/frame (%d trials x %d frames)%n",label,
                    micros[PARTICLE_TRIALS/2],PARTICLE_TRIALS,ticks);
        else
            System.out.printf("%s: median %.2f bytes/frame, %.3f us/frame (%d trials x %d frames)%n",label,
                    medianBytes,micros[PARTICLE_TRIALS/2],PARTICLE_TRIALS,ticks);
    }

    private static void advanceAndSnapshotEffects(CoreEffectInstance[] effects,
            CoreEffectInstance.ParticleFrameBuffer[] particles,
            CoreEffectInstance.ParticleTrailBuffer[] trails,boolean includeTrails) {
        for(int i=0;i<effects.length;i++) {
            effects[i].advance(STEP_SECONDS);
            effects[i].snapshotParticlesInto(particles[i]);
            if(includeTrails)effects[i].snapshotParticleTrailsInto(trails[i]);
        }
    }

    private static CoreEffectInstance particleEffect(int capacity,int burst,double rate,double lifetime,
            String overflow,boolean withTrail,boolean withForce) {
        var raw=PARTICLE_TEMPLATE.deepCopy();
        var emission=raw.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("burst_count",burst);emission.addProperty("rate_per_second",rate);
        emission.addProperty("element_lifetime_seconds",10000);
        emission.add("motion",JsonParser.parseString("""
                {"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0.3,1.1,-0.15],
                 "velocity_variation":[0.2,0.3,0.2],"acceleration":[0,-0.2,0],"drag":0.3,"seed":42}
                """));
        var material=raw.getAsJsonArray("materials").get(0).getAsJsonObject();
        material.add("surface",JsonParser.parseString("""
                {"flipbook":{"columns":4,"rows":2,"fps":12,"interpolate_frames":true}}
                """));
        var simulation=new JsonObject();simulation.addProperty("capacity",capacity);
        simulation.addProperty("overflow",overflow);simulation.addProperty("particle_lifetime_seconds",lifetime);
        simulation.add("flipbook",JsonParser.parseString("""
                {"mode":"LOOP","random_start":true}
                """));
        if(withTrail)simulation.add("trail",JsonParser.parseString("""
                {"lifetime_seconds":0.2,"sample_spacing_seconds":0.025,"max_points":9,
                 "width_over_life":[[0,0],[1,1]],
                 "color_over_life":[{"time":0,"color":[1,1,1,0]},{"time":1,"color":[1,1,1,1]}]}
                """));
        if(withForce)simulation.add("force_fields",JsonParser.parseString("""
                [{"type":"WIND","position":[0,0,0],"axis":[1,0.2,0],"radius":20,"strength":3}]
                """));
        emission.add("particle_simulation",simulation);
        return CoreEffectInstance.start(VdfLoader.load(raw.toString()));
    }

    private static void measure(String label,com.sun.management.ThreadMXBean bean,int count,Runnable operation) {
        long id=Thread.currentThread().threadId();long bytes=allocatedBytes(bean,id),start=System.nanoTime();
        for(int i=0;i<count;i++)operation.run();
        report(label,bean,id,bytes,System.nanoTime()-start,count);
    }

    private static long allocatedBytes(com.sun.management.ThreadMXBean bean,long threadId) {
        return bean.isThreadAllocatedMemorySupported()?bean.getThreadAllocatedBytes(threadId):-1;
    }

    private static void report(String label,com.sun.management.ThreadMXBean bean,long threadId,
            long beforeBytes,long elapsedNanos,int operations) {
        long afterBytes=allocatedBytes(bean,threadId);
        double micros=(double)elapsedNanos/operations/1000;
        if(beforeBytes<0||afterBytes<0)
            System.out.printf("%s: %.3f us/op (%d operations)%n",label,micros,operations);
        else
            System.out.printf("%s: %.2f bytes/op, %.3f us/op (%d operations)%n",
                    label,(double)(afterBytes-beforeBytes)/operations,micros,operations);
    }
}
