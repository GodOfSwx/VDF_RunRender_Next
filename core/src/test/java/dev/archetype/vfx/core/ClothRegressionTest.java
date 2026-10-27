package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ClothRegressionTest {
    private static ClothSpec spec(double bend,double drag,double lift) {
        return new ClothSpec(3,3,2,2,1,24,0,0,bend,0,drag,lift,
                ClothSpec.PinningMode.NONE,new Model.Vec3(0,0,1),Model.Vec3.ZERO,List.of(),List.of());
    }

    @Test void parallelForwardAndUpKeepGridDimensions() {
        for(var f:List.of(new Model.Vec3(1,0,0),new Model.Vec3(0,1,0),new Model.Vec3(0,0,1),new Model.Vec3(1,2,3))) {
            var s=new XpbdClothSolver(spec(.01,0,0));
            s.setBasis(f.x(),f.y(),f.z(),f.x(),f.y(),f.z()); s.setAnchor(0,0,0);
            assertEquals(1,distance(s.positions,0,1),1e-12);
            assertEquals(1,distance(s.positions,0,3),1e-12);
            assertEquals(Math.sqrt(2),distance(s.positions,1,3),1e-12);
        }
    }

    @Test void hingeGradientMatchesFiniteDifferencesOnFoldedTriangles() {
        double[] p={.2,.3,1, -.1,-.4,-1.2, -.7,.1,0, 1.1,.2,.15};
        double[] g=new double[12],scratch=new double[12];
        DihedralConstraint.angleAndGradient(p,0,1,2,3,g);
        for(int i=0;i<12;i++) {
            double original=p[i],eps=1e-6;
            p[i]=original+eps; double hi=DihedralConstraint.angleAndGradient(p,0,1,2,3,scratch);
            p[i]=original-eps; double lo=DihedralConstraint.angleAndGradient(p,0,1,2,3,scratch);
            p[i]=original; assertEquals((hi-lo)/(2*eps),g[i],1e-8,"gradient "+i);
        }
    }

    @Test void dihedralBendingFlattensFoldWithoutMovingCenterOfMass() {
        var s=new XpbdClothSolver(spec(0,0,0)); s.setAnchor(0,0,0);
        assertEquals(8,s.hingeCount());
        for(int n=6;n<9;n++)s.positions[n*3+2]=.6;
        var soft=new XpbdClothSolver(spec(1000,0,0));soft.setAnchor(0,0,0);
        System.arraycopy(s.positions,0,soft.positions,0,s.positions.length);
        double before=fold(s.positions),cx=mean(s.positions,0),cy=mean(s.positions,1),cz=mean(s.positions,2);
        s.step(1.0/60);
        soft.step(1.0/60);
        assertTrue(fold(s.positions)<before*.1,"stiff dihedral should flatten the fold: "+before+" -> "+fold(s.positions));
        assertTrue(fold(soft.positions)>before*.5,"stretch/shear alone must allow a fold along the shared row");
        assertEquals(cx,mean(s.positions,0),1e-10); assertEquals(cy,mean(s.positions,1),1e-10); assertEquals(cz,mean(s.positions,2),1e-10);
    }

    @Test void liftIsPerpendicularToAirflowAndDragOpposesIt() {
        var lift=new XpbdClothSolver(spec(1000,0,1)); lift.setAnchor(0,0,0);
        var drag=new XpbdClothSolver(spec(1000,1,0)); drag.setAnchor(0,0,0);
        for(int n=0;n<9;n++) { lift.velocities[n*3]=drag.velocities[n*3]=1; lift.velocities[n*3+2]=drag.velocities[n*3+2]=1; }
        double dt=1e-5; lift.step(dt);drag.step(dt);
        double lx=(mean(lift.velocities,0)-1)/dt,lz=(mean(lift.velocities,2)-1)/dt;
        assertTrue(Math.abs(lx)>.1); assertEquals(0,lx+lz,1e-4,"lift must not act as drag");
        assertTrue(mean(drag.velocities,2)<1);
    }

    @Test void scaledAttachmentRestLengthsSurviveCheckpointRestore() {
        var s=new XpbdClothSolver(spec(.01,0,0));
        s.setTransformBasis(2,0,0,0,3,0,0,0,1); s.setAnchor(0,0,0);
        var saved=s.saveState(); s.setTransformBasis(1,0,0,0,1,0,0,0,1); s.restoreState(saved);s.step(1.0/60);
        assertEquals(2,distance(s.positions,0,1),1e-12); assertEquals(3,distance(s.positions,0,3),1e-12);
        assertThrows(IllegalArgumentException.class,()->s.step(Double.NaN));
        assertThrows(IllegalArgumentException.class,()->s.setBasis(Double.NaN,0,1,0,1,0));
    }

    @Test void capsuleCenterlineIsProjectedOutsideForEveryAxisAndBothSolvers() {
        for(var axis:List.of(new Model.Vec3(0,1,0),new Model.Vec3(1,0,0),new Model.Vec3(0,0,1),new Model.Vec3(1,2,3))) {
            var c=AnalyticalCollider.capsule(Model.Vec3.ZERO,axis,.5,0,0);
            double[] p={axis.x()*.5,axis.y()*.5,axis.z()*.5},prev=p.clone();
            c.resolveXpbd(p,prev,0); assertEquals(.5,segmentDistance(p,axis),1e-12);
            var pool=new GpuParticleBuffer(1);
            pool.spawn((float)prev[0],(float)prev[1],(float)prev[2],0,0,0,1,1,1,1,1,1,1,0);
            c.resolveParticle(pool,0,1f/60); p=new double[]{pool.posX[0],pool.posY[0],pool.posZ[0]};
            assertEquals(.5,segmentDistance(p,axis),1e-7);
        }
        assertThrows(CoreException.class,()->AnalyticalCollider.capsule(Model.Vec3.ZERO,new Model.Vec3(0,1,0),-1,0,0));
    }

    private static double segmentDistance(double[] p,Model.Vec3 e) {
        double t=Math.max(0,Math.min(1,(p[0]*e.x()+p[1]*e.y()+p[2]*e.z())/(e.x()*e.x()+e.y()*e.y()+e.z()*e.z())));
        return Math.sqrt(Math.pow(p[0]-t*e.x(),2)+Math.pow(p[1]-t*e.y(),2)+Math.pow(p[2]-t*e.z(),2));
    }
    private static double mean(double[] p,int axis) { double sum=0;for(int i=axis;i<p.length;i+=3)sum+=p[i];return sum/(p.length/3); }
    private static double distance(double[] p,int a,int b) {return Math.sqrt(Math.pow(p[a*3]-p[b*3],2)+Math.pow(p[a*3+1]-p[b*3+1],2)+Math.pow(p[a*3+2]-p[b*3+2],2));}
    private static double fold(double[] p) {return Math.abs(DihedralConstraint.angleAndGradient(p,1,6,3,4,new double[12]));}
}
