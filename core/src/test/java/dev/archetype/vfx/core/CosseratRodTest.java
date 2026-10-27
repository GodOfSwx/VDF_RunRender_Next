package dev.archetype.vfx.core;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CosseratRodTest {
    private static RodSpec spec(double bendY) {return new RodSpec(12,2,1,24,0,.001,.001,0,.2,0,2,new Model.Vec3(0,0,1),new Model.Vec3(4,0,0),List.of(),List.of(),SoftBodySpec.DEFAULT,
            new CosseratSpec(new StiffnessTensor(1e5,0,0,1e5,0,1e6),new StiffnessTensor(100,0,0,bendY,0,100)));}
    @Test void materialAnisotropyChangesDeflectionAndCheckpointIncludesQuaternions() {
        var soft=new XpbdRodSolver(spec(.1));var stiff=new XpbdRodSolver(spec(1000));soft.setAnchor(0,0,0);stiff.setAnchor(0,0,0);
        for(int i=0;i<90;i++){soft.step(1.0/120);stiff.step(1.0/120);}
        assertTrue(Math.abs(soft.positions[33])>Math.abs(stiff.positions[33])+.01,"anisotropic bend tensor must affect tip deflection: "+soft.positions[33]+" / "+stiff.positions[33]);
        double[] q=soft.orientationQuaternions();for(int o=0;o<q.length;o+=4){double norm=0;for(int j=0;j<4;j++)norm+=q[o+j]*q[o+j];assertEquals(1,norm,1e-12);}
        double[] state=new double[soft.stateSize()];soft.saveState(state);soft.step(.05);double[] expected=soft.positions.clone();soft.restoreState(state);soft.step(.05);assertArrayEquals(expected,soft.positions,1e-10);
    }
    @Test void so3LogJacobiansMatchPerturbedQuaternions() {
        double[] q={0,0,0,1},r={0,0,0,1},v=new double[3],jac=new double[9],sample=new double[3];
        QuaternionRodMath.rotate(r,0,.3,-.4,.2);QuaternionRodMath.relativeLog(q,0,r,0,v);
        for(boolean right:new boolean[]{false,true}) {
            QuaternionRodMath.logJacobian(v[0],v[1],v[2],right,jac);
            for(int axis=0;axis<3;axis++) {
                double eps=1e-7;double[] changed=r.clone();
                if(right)QuaternionRodMath.rotate(changed,0,axis==0?eps:0,axis==1?eps:0,axis==2?eps:0);
                else {double[] inv={-r[0],-r[1],-r[2],r[3]};QuaternionRodMath.rotate(inv,0,axis==0?-eps:0,axis==1?-eps:0,axis==2?-eps:0);changed=new double[]{-inv[0],-inv[1],-inv[2],inv[3]};}
                QuaternionRodMath.relativeLog(q,0,changed,0,sample);
                for(int row=0;row<3;row++)assertEquals((sample[row]-v[row])/eps,jac[row*3+axis],2e-7);
            }
        }
    }
    @Test void coupledTensorRejectsNonPositiveMaterials() {
        assertThrows(CoreException.class,()->new StiffnessTensor(1,2,0,1,0,1));
        var tensor=new StiffnessTensor(4,1,.2,3,.3,2);double[] inverse=new double[9];tensor.inverseInto(inverse);
        assertEquals(1,4*inverse[0]+inverse[3]+.2*inverse[6],1e-12);
        assertTrue(Math.abs(inverse[1])>.01,"cross-axis compliance must be retained");
    }
    @Test void uninitializedCosseratCheckpointCanStartNormally(){
        var a=new XpbdRodSolver(spec(5));var b=new XpbdRodSolver(spec(5));var checkpoint=a.saveState();a.restoreState(checkpoint);a.setAnchor(0,0,0);b.setAnchor(0,0,0);a.step(.05);b.step(.05);assertArrayEquals(b.positions,a.positions,1e-12);assertArrayEquals(b.orientationQuaternions(),a.orientationQuaternions(),1e-12);
    }
    @Test void offDiagonalShearStiffnessProducesCrossAxisDisplacement(){
        var spec=new RodSpec(2,1,1,1,0,0,0,0,1,0,1,new Model.Vec3(0,0,1),Model.Vec3.ZERO,List.of(),List.of(),SoftBodySpec.DEFAULT,new CosseratSpec(new StiffnessTensor(4,1,0,3,0,20),new StiffnessTensor(1,0,0,1,0,1)));
        var rod=new CosseratRodSolver(spec);rod.reset(0,0,1,1,0,0);double[] p={0,0,0,.2,0,1};rod.solve(p,.1);
        // Root orientation is fixed: a single stretch/shear block has an analytic 2x2 solution.
        double ax=2+300.0/11,ay=2+400.0/11,cross=-100.0/11;
        assertEquals(2*cross*.2/(ax*ay-cross*cross),p[4],1e-12);assertTrue(p[4]<0);assertEquals(1,p[5],1e-12);
    }
}
