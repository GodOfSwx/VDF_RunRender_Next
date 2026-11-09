package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.QuaternionRodMath;
import dev.archetype.vfx.core.StiffnessTensor;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RodMaterialFrameRegressionTest {
    private static final StiffnessTensor TENSOR=new StiffnessTensor(5000,500,200,6000,300,7000);
    private static void setup(BranchingCosseratRod r) {
        r.gravX=r.gravY=r.gravZ=0;r.damping=2;r.tearStrain=0;
        int a=r.addNode(-1,0,0,1,false),b=r.addNode(0,0,0,1,false),c=r.addNode(0,1,0,1,false);
        int s=r.addSegment(a,b,.02),t=r.addSegment(b,c,.02);
        r.addJunction(s,t,TENSOR);
    }
    private static BranchingCosseratRod rod() {
        var r=new BranchingCosseratRod(3,2);setup(r);return r;
    }
    @Test void initiallyRotatedRestShapeDoesNotGenerateVelocity() {
        var r=rod();
        for(int i=0;i<3;i++) { double y=r.posY[i],z=r.posZ[i];r.posY[i]=r.prevY[i]=-z;r.posZ[i]=r.prevZ[i]=y; }
        double[] x=r.posX.clone(),y=r.posY.clone(),z=r.posZ.clone();
        for(int tick=0;tick<60;tick++) r.step(.01);
        for(int i=0;i<3;i++) {
            assertEquals(x[i],r.posX[i],1e-9);assertEquals(y[i],r.posY[i],1e-9);assertEquals(z[i],r.posZ[i],1e-9);
            assertEquals(0,r.velX[i],1e-8);assertEquals(0,r.velY[i],1e-8);assertEquals(0,r.velZ[i],1e-8);
        }
    }
    @Test void rigidRotationAfterBootstrapPreservesRestState() {
        var r=rod();r.step(.01);r.rotateRigid(.5,-.7,.3);
        double[] x=r.posX.clone(),y=r.posY.clone(),z=r.posZ.clone();
        for(int tick=0;tick<60;tick++) r.step(.01);
        for(int i=0;i<3;i++) {
            assertEquals(x[i],r.posX[i],1e-8);assertEquals(y[i],r.posY[i],1e-8);assertEquals(z[i],r.posZ[i],1e-8);
        }
    }
    @Test void disconnectedComponentsHaveIndependentInitialMaterialPlacement() {
        for(boolean pinFirst : new boolean[]{false,true}) {
            var r=rod();
            int a=r.addNode(3,0,0,1,false),b=r.addNode(4,0,0,1,false),c=r.addNode(4,1,0,1,false);
            int s=r.addSegment(a,b,.02),t=r.addSegment(b,c,.02);
            r.addJunction(s,t,TENSOR);
            if(pinFirst) r.materialFrames.pin(0,true);
            // Rotate only the second disconnected component, about its middle node.
            for(int i=3;i<6;i++) { double y=r.posY[i],z=r.posZ[i];r.posY[i]=r.prevY[i]=-z;r.posZ[i]=r.prevZ[i]=y; }
            double[] x=r.posX.clone(),y=r.posY.clone(),z=r.posZ.clone();
            r.step(.01);
            for(int i=0;i<6;i++) {
                assertEquals(x[i],r.posX[i],1e-9);assertEquals(y[i],r.posY[i],1e-9);assertEquals(z[i],r.posZ[i],1e-9);
            }
        }
    }
    @Test void anisotropicDeformationResponseRotatesWithWholeBody() {
        var a=rod();var b=rod();a.step(.01);b.step(.01);
        a.posX[2]+=.2;a.posY[2]+=.3;a.posZ[2]+=.4;
        b.posX[2]+=.2;b.posY[2]+=.3;b.posZ[2]+=.4;
        b.rotateRigid(.5,-.7,.3);
        double[] q={0,0,0,1},matrix=new double[9];QuaternionRodMath.rotate(q,0,.5,-.7,.3);QuaternionRodMath.matrix(q,0,matrix);
        for(int tick=0;tick<30;tick++) { a.step(.01);b.step(.01); }
        for(int i=0;i<3;i++) {
            assertEquals(matrix[0]*a.posX[i]+matrix[1]*a.posY[i]+matrix[2]*a.posZ[i],b.posX[i],1e-8);
            assertEquals(matrix[3]*a.posX[i]+matrix[4]*a.posY[i]+matrix[5]*a.posZ[i],b.posY[i],1e-8);
            assertEquals(matrix[6]*a.posX[i]+matrix[7]*a.posY[i]+matrix[8]*a.posZ[i],b.posZ[i],1e-8);
        }
        // All masses are equal; internal constraints must not translate the center of mass.
        assertEquals(-.8,a.posX[0]+a.posX[1]+a.posX[2],1e-9);
        assertEquals(1.3,a.posY[0]+a.posY[1]+a.posY[2],1e-9);
        assertEquals(.4,a.posZ[0]+a.posZ[1]+a.posZ[2],1e-9);
    }
    private static BranchingCosseratRod twisted(double stiffness) {
        var r=new BranchingCosseratRod(3,2);r.gravY=0;r.damping=0;r.tearStrain=0;
        int a=r.addNode(0,0,0,1,true),b=r.addNode(0,0,1,1,true),c=r.addNode(0,0,2,1,false);
        int s=r.addSegment(a,b,.02),t=r.addSegment(b,c,.02);
        r.addJunction(s,t,new StiffnessTensor(1000,0,0,1000,0,stiffness));
        r.materialFrames.pin(s,true);r.step(.01);r.materialFrames.rotateLocal(t,0,0,.5);
        return r;
    }
    private static double twist(BranchingCosseratRod r) {
        double[] q=new double[8],log=new double[3];
        for(int s=0;s<2;s++) for(int k=0;k<4;k++) q[s*4+k]=r.materialFrames.quaternion(s,k);
        QuaternionRodMath.relativeLog(q,0,q,4,log);return Math.abs(log[2]);
    }
    @Test void torsionStiffnessActsOnDirectorsWithoutInventingCenterlineDeflection() {
        var stiff=twisted(10000);var soft=twisted(1);
        stiff.step(.01);soft.step(.01);
        assertTrue(twist(stiff)<twist(soft)*.25);
        assertEquals(0,stiff.posX[2],1e-12);assertEquals(0,stiff.posY[2],1e-12);
        assertEquals(2,stiff.posZ[2],1e-12);
    }
    @Test void antiparallelRestFramesDoNotJumpAcrossTheQuaternionLogBranch() {
        var r=new BranchingCosseratRod(3,2);r.gravY=0;r.damping=0;r.tearStrain=0;
        int a=r.addNode(0,0,0,1,true),b=r.addNode(0,0,1,1,true),c=r.addNode(0,0,0,1,false);
        int s=r.addSegment(a,b,.02),t=r.addSegment(b,c,.02);
        r.addJunction(s,t,TENSOR);r.materialFrames.pin(s,true);r.step(.01);
        r.materialFrames.rotateLocal(t,.001,0,0);r.step(.01);
        assertTrue(Math.abs(r.materialFrames.angularVelocity(t,0))<1,"A tiny rest-frame perturbation must not become a 2-pi correction");
        assertTrue(Math.abs(r.velX[c])+Math.abs(r.velY[c])+Math.abs(r.velZ[c])<1);
    }
    @Test void snapshotRestoresTensorDirectorsAndReplayIntoFreshInstance() {
        var original=new V2RodInstance(3,2,6);setup(original.rod);
        original.rod.materialFrames.pin(0,true);
        original.rod.posZ[2]=.3;
        for(int i=0;i<10;i++) original.rod.step(.01);
        var snapshot=original.saveSnapshot();
        var restored=new V2RodInstance(3,2,6);restored.rod.gravY=0;restored.rod.damping=2;restored.rod.tearStrain=0;
        restored.restoreSnapshot(snapshot);
        assertEquals(TENSOR,restored.rod.junctionStiffness[0]);
        for(int i=0;i<20;i++) { original.rod.step(.01);restored.rod.step(.01); }
        for(int i=0;i<3;i++) {
            assertEquals(original.rod.posX[i],restored.rod.posX[i],1e-12);
            assertEquals(original.rod.posY[i],restored.rod.posY[i],1e-12);
            assertEquals(original.rod.posZ[i],restored.rod.posZ[i],1e-12);
        }
        for(int s=0;s<2;s++) for(int k=0;k<4;k++) assertEquals(original.rod.materialFrames.quaternion(s,k),restored.rod.materialFrames.quaternion(s,k),1e-12);
    }
    @Test void severedTensorJunctionDoesNotKeepPullingDisconnectedNode() {
        var r=rod();r.step(.01);r.severSegment(1);
        r.posZ[2]=.4;r.prevZ[2]=.4;
        r.step(.01);
        assertEquals(.4,r.posZ[2],1e-12);
        assertEquals(0,r.velZ[2],1e-12);
    }
    @Test void tensorSolvingAllocatesNoHeapAfterWarmup() {
        var bean=java.lang.management.ManagementFactory.getThreadMXBean();
        // Report SKIPPED rather than returning silently: an early return inside a test that is
        // wired into the exact-zero gate would read as a pass with zero measured bytes.
        org.junit.jupiter.api.Assumptions.assumeTrue(
                bean instanceof com.sun.management.ThreadMXBean b && b.isThreadAllocatedMemorySupported(),
                "Thread allocation tracking is unavailable on this JVM");
        var b=(com.sun.management.ThreadMXBean)bean;
        b.setThreadAllocatedMemoryEnabled(true);
        var r=rod();r.posZ[2]=.3;
        for(int i=0;i<1000;i++) r.step(.01);
        long thread=Thread.currentThread().threadId(),before=b.getThreadAllocatedBytes(thread);
        for(int i=0;i<200;i++) r.step(.01);
        assertEquals(0,b.getThreadAllocatedBytes(thread)-before);
    }
}
