package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.DihedralConstraint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.nio.ByteBuffer;
import static org.junit.jupiter.api.Assertions.*;

class ComputeRecoveryRegressionTest {
    @AfterEach void reset() { ComputeRegistry.resetToCpu(); }

    private static ClothComputeLayout cloth() {
        var c = new ClothComputeLayout(4, 1, 1);
        double[] x = {-1, 1, 0, 0}, y = {0, 0, 1, 0}, z = {0, 0, 0, 1};
        double[] velocity = new double[4], mass = {0, 0, 1, 1};
        c.packVertices(x,y,z,x,y,z,velocity,velocity,velocity,mass,4);
        c.packDistanceConstraints(new int[]{2},new int[]{3},new double[]{Math.sqrt(2)},.001,1);
        c.packBendingConstraints(new int[]{0},new int[]{1},new int[]{2},new int[]{3},new double[]{0},.001,1);
        return c;
    }

    private static FluidComputeLayout fluid(float[] x, float[] y, float[] vx) {
        var f = new FluidComputeLayout(x.length);
        float[] zero = new float[x.length];
        f.pack(x,y,zero,vx,zero,zero,x.length);
        return f;
    }
    private static FluidComputeLayout fluid() {
        return fluid(new float[]{-.025f,.025f},new float[]{1,1},new float[]{.2f,-.2f});
    }
    private static void equalBuffer(ByteBuffer expected, ByteBuffer actual, int bytes) {
        for (int i=0;i<bytes;i++) assertEquals(expected.get(i),actual.get(i),"byte " + i);
    }
    private static void equalCloth(ClothComputeLayout a, ClothComputeLayout b) {
        assertEquals(a.vertexCount,b.vertexCount);
        assertEquals(a.distanceConstraintCount,b.distanceConstraintCount);
        assertEquals(a.bendingConstraintCount,b.bendingConstraintCount);
        equalBuffer(a.positionBuffer,b.positionBuffer,a.vertexCount*16);
        equalBuffer(a.prevPositionBuffer,b.prevPositionBuffer,a.vertexCount*16);
        equalBuffer(a.kinematicsBuffer,b.kinematicsBuffer,a.vertexCount*16);
        equalBuffer(a.distanceConstraintsBuffer,b.distanceConstraintsBuffer,a.distanceConstraintCount*32);
        equalBuffer(a.bendingConstraintsBuffer,b.bendingConstraintsBuffer,a.bendingConstraintCount*32);
    }

    private static class FaultBackend implements ComputeBackend {
        // 0: false after writes, 1: exception after writes, 2: success, 3: topology mutation.
        final int mode;
        int calls;
        FaultBackend(int mode) { this.mode=mode; }
        public BackendType backendType() { return BackendType.GPU; }
        public String name() { return "FaultInjection"; }
        public boolean isAvailable() { return true; }
        private boolean result() {
            if (mode==1) throw new IllegalStateException("readback failed");
            return mode>=2;
        }
        public boolean stepCloth(ClothComputeLayout c,float dt,int steps,float gravity) {
            calls++;
            CpuFallbackComputeBackend.INSTANCE.stepCloth(c,dt,steps,gravity);
            if (mode!=2) {
                c.kinematicsFloatView.put(0,123); // InvMass must not leak into fallback.
                c.distanceConstraintsFloatView.put(4,987);
                c.bendingConstraintsFloatView.put(5,456);
                c.positionFloatView.limit(1);
            }
            if (mode==3) c.vertexCount=1;
            return result();
        }
        public boolean stepFluid(FluidComputeLayout f,float dt,int steps,float h,float rho,float mass,float viscosity) {
            calls++;
            CpuFallbackComputeBackend.INSTANCE.stepFluid(f,dt,steps,h,rho,mass,viscosity);
            if (mode!=2) { f.gridIntView.put(0,999); f.velocityFloatView.put(0,123); }
            if (mode==3) f.particleCount=1;
            return result();
        }
    }

    @Test void failedClothDispatchDoesNotLeakAnyState() {
        for(int mode=0;mode<=1;mode++) {
            var expected=cloth(); var actual=cloth();
            CpuFallbackComputeBackend.INSTANCE.stepCloth(expected,.01f,2,-9.81f);
            ComputeRegistry.register(new FaultBackend(mode));
            assertTrue(ComputeRegistry.stepCloth(actual,.01f,2,-9.81f));
            equalCloth(expected,actual);
        }
    }
    @Test void failedFluidDispatchDoesNotLeakAnyState() {
        for(int mode=0;mode<=1;mode++) {
            var expected=fluid(); var actual=fluid();
            CpuFallbackComputeBackend.INSTANCE.stepFluid(expected,.01f,2,.2f,1000,10,.1f);
            ComputeRegistry.register(new FaultBackend(mode));
            assertTrue(ComputeRegistry.stepFluid(actual,.01f,2,.2f,1000,10,.1f));
            equalBuffer(expected.positionBuffer,actual.positionBuffer,32);
            equalBuffer(expected.velocityBuffer,actual.velocityBuffer,32);
            equalBuffer(expected.gridBuffer,actual.gridBuffer,16);
        }
    }
    @Test void successCommitsExactlyOneStepIncludingConstraintMultipliers() {
        var expected=cloth(); var actual=cloth(); var gpu=new FaultBackend(2);
        CpuFallbackComputeBackend.INSTANCE.stepCloth(expected,.01f,2,-9.81f);
        long before=ComputeRegistry.gpuDispatches();
        ComputeRegistry.register(gpu);
        assertTrue(ComputeRegistry.stepCloth(actual,.01f,2,-9.81f));
        equalCloth(expected,actual);
        assertEquals(1,gpu.calls);
        assertEquals(before+1,ComputeRegistry.gpuDispatches());
    }
    @Test void topologyChangeIsRejectedWithoutPartialCommit() {
        var expected=cloth(); var actual=cloth();
        CpuFallbackComputeBackend.INSTANCE.stepCloth(expected,.01f,1,-1);
        ComputeRegistry.register(new FaultBackend(3));
        assertTrue(ComputeRegistry.stepCloth(actual,.01f,1,-1));
        equalCloth(expected,actual);
    }
    @Test void bothCapabilityChecksRecoverForBothSimulations() {
        for (boolean typeFailure : new boolean[]{false,true}) {
            ComputeRegistry.register(new FaultBackend(2) {
                public BackendType backendType() {
                    if(typeFailure) throw new IllegalStateException("capability failed");
                    return BackendType.GPU;
                }
                public boolean isAvailable() { throw new IllegalStateException("context lost"); }
            });
            var expected=cloth(); var actual=cloth();
            CpuFallbackComputeBackend.INSTANCE.stepCloth(expected,.01f,1,-1);
            assertTrue(ComputeRegistry.stepCloth(actual,.01f,1,-1));
            equalCloth(expected,actual);
            var fe=fluid(); var fa=fluid();
            CpuFallbackComputeBackend.INSTANCE.stepFluid(fe,.01f,1,.2f,1000,10,0);
            assertTrue(ComputeRegistry.stepFluid(fa,.01f,1,.2f,1000,10,0));
            equalBuffer(fe.positionBuffer,fa.positionBuffer,32);
        }
    }

    private static double angle(ClothComputeLayout c) {
        double[] positions=new double[12];
        for(int i=0;i<4;i++) for(int k=0;k<3;k++) positions[i*3+k]=c.positionFloatView.get(i*4+k);
        return DihedralConstraint.angleAndGradient(positions,2,3,0,1,new double[12]);
    }
    @Test void rigidBendingRestoresHingeWithoutMovingPinnedEdge() {
        var c=cloth(); c.distanceConstraintCount=0;
        c.bendingConstraintsFloatView.put(5,0);
        double before=Math.abs(angle(c));
        assertTrue(CpuFallbackComputeBackend.INSTANCE.stepCloth(c,.01f,1,0));
        assertTrue(Math.abs(angle(c))<before*.01,"Bending must restore the rest dihedral");
        assertEquals(-1,c.positionFloatView.get(0));
        assertEquals(1,c.positionFloatView.get(4));
        for(int i=0;i<2;i++) { assertEquals(0,c.positionFloatView.get(i*4+1)); assertEquals(0,c.positionFloatView.get(i*4+2)); }
    }
    @Test void compliantBendingRetainsMoreDeflectionThanRigidBending() {
        var rigid=cloth(); var soft=cloth();
        rigid.distanceConstraintCount=soft.distanceConstraintCount=0;
        rigid.bendingConstraintsFloatView.put(5,0);
        soft.bendingConstraintsFloatView.put(5,.1f);
        CpuFallbackComputeBackend.INSTANCE.stepCloth(rigid,.01f,1,0);
        CpuFallbackComputeBackend.INSTANCE.stepCloth(soft,.01f,1,0);
        assertTrue(Math.abs(angle(soft))>Math.abs(angle(rigid))+.5);
    }
    @Test void symmetricFluidDoesNotAcquireHorizontalMomentum() {
        var f=fluid(new float[]{-.025f,.025f},new float[]{1,1},new float[]{0,0});
        CpuFallbackComputeBackend.INSTANCE.stepFluid(f,.05f,1,.2f,1000,10,0);
        assertEquals(0,f.positionFloatView.get(0)+f.positionFloatView.get(4),1e-7);
        assertEquals(0,f.velocityFloatView.get(0)+f.velocityFloatView.get(4),1e-7);
    }
    @Test void fluidPermutationPreservesPositionsAndVelocitiesWithViscosity() {
        float[] x={-.03f,.01f,.05f},y={1,1.02f,1.01f},vx={.2f,-.1f,.3f};
        var forward=fluid(x,y,vx);
        var reverse=fluid(new float[]{x[2],x[1],x[0]},new float[]{y[2],y[1],y[0]},new float[]{vx[2],vx[1],vx[0]});
        CpuFallbackComputeBackend.INSTANCE.stepFluid(forward,.01f,3,.2f,1000,10,.2f);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(reverse,.01f,3,.2f,1000,10,.2f);
        for(int i=0;i<3;i++) for(int k=0;k<4;k++) {
            assertEquals(forward.positionFloatView.get(i*4+k),reverse.positionFloatView.get((2-i)*4+k),2e-5);
            assertEquals(forward.velocityFloatView.get(i*4+k),reverse.velocityFloatView.get((2-i)*4+k),2e-5);
        }
    }
    @Test void stagedDispatchAllocatesNoHeapAfterWarmup() {
        var bean=java.lang.management.ManagementFactory.getThreadMXBean();
        // SKIPPED, not passed, when the JVM cannot report per-thread allocation. An instanceof
        // pattern binding cannot be used here: assumeTrue does not narrow the variable's scope for
        // the compiler, so the cast is explicit.
        org.junit.jupiter.api.Assumptions.assumeTrue(
                bean instanceof com.sun.management.ThreadMXBean,
                "Thread allocation counters are unavailable on this JVM");
        var b = (com.sun.management.ThreadMXBean) bean;
        org.junit.jupiter.api.Assumptions.assumeTrue(b.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        b.setThreadAllocatedMemoryEnabled(true);
        var c=cloth(); ComputeRegistry.register(new FaultBackend(2));
        for(int i=0;i<500;i++) ComputeRegistry.stepCloth(c,.001f,1,0);
        long thread=Thread.currentThread().threadId(),before=b.getThreadAllocatedBytes(thread);
        for(int i=0;i<100;i++) ComputeRegistry.stepCloth(c,.001f,1,0);
        assertEquals(0,b.getThreadAllocatedBytes(thread)-before);
    }
}
