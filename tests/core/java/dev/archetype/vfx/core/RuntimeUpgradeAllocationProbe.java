package dev.archetype.vfx.core;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

/** Diagnostic only: no wall-time assertions and no claim about Minecraft FPS. */
public final class RuntimeUpgradeAllocationProbe {
    public static void main(String[] args) {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if(!bean.isThreadAllocatedMemorySupported()) throw new IllegalStateException("Thread allocation measurement unavailable");
        bean.setThreadAllocatedMemoryEnabled(true);
        var fluid=new SphFluidSpec(.45,.02,10000,4,.1,.005);
        var spec=new Model.GpuParticleGeometry(512,Model.ParticleSpawnShape.POINT,Model.ParticleFacing.CAMERA,
                100,100,Model.Vec3.ZERO,Model.Vec3.ZERO,Model.Vec3.ZERO,0,0,0,0,
                Model.ScalarCurve.constant(1),Model.ScalarCurve.constant(1),null,17,Model.ParticleSilhouette.SOFT,fluid);
        var pool=new GpuParticleBuffer(512);
        for(int i=0;i<512;i++) pool.spawn((i%8)*.15f,(i/8%8)*.15f,(i/64)*.15f,0,0,0,100,1,1,1,1,1,1,i);
        var simulator=new GpuParticleSimulator(spec);
        measure("512 SPH particles, dense neighborhood",bean,1000,()->simulator.step(pool,.001f,1));
        double[] out=new double[3];
        measure("Bounded analytic turbulence",bean,100000,()->DivergenceFreeTurbulence.sample(.3,.4,.5,1,.45,.8,17,4,out));
    }
    private static void measure(String label,com.sun.management.ThreadMXBean bean,int count,Runnable action) {
        for(int i=0;i<2000;i++) action.run();
        long thread=Thread.currentThread().threadId(); double[] bytes=new double[5],micros=new double[5];
        for(int trial=0;trial<5;trial++) {
            long before=bean.getThreadAllocatedBytes(thread),start=System.nanoTime();
            for(int i=0;i<count;i++) action.run();
            long elapsed=System.nanoTime()-start,after=bean.getThreadAllocatedBytes(thread);
            bytes[trial]=(after-before)/(double)count; micros[trial]=elapsed/(double)count/1000;
        }
        Arrays.sort(bytes);Arrays.sort(micros);
        System.out.printf("%s: median %.2f bytes/op, %.3f us/op (5 x %d operations)%n",label,bytes[2],micros[2],count);
    }
}
