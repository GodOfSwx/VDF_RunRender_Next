package dev.archetype.vfx.core;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParticleDynamicsBackendTest {
    private static final Model.ParticleForceField WIND=new Model.ParticleForceField(Model.ParticleForceFieldType.WIND,Model.Vec3.ZERO,new Model.Vec3(1,0,0),10,2);
    private static Model.GpuParticleGeometry spec(List<Model.ParticleForceField> fields){
        return new Model.GpuParticleGeometry(4,Model.ParticleSpawnShape.POINT,Model.ParticleFacing.CAMERA,1,1,Model.Vec3.ZERO,Model.Vec3.ZERO,Model.Vec3.ZERO,0,0,0,0,Model.ScalarCurve.constant(1),Model.ScalarCurve.constant(1),Model.ColorGradient.constant(1,1,1,1),1,Model.ParticleSilhouette.SOFT,null,null,null,null,null,List.of(),fields);
    }
    private static GpuParticleBuffer pool(){var p=new GpuParticleBuffer(4);p.spawn(0,0,0,0,0,0,1,1,1,1,1,1,1);return p;}
    @Test void ownedForceBackendReceivesAffineInputsWithoutAllocatingCpuSpatialLayout()throws Exception{
        var s=new GpuParticleSimulator(spec(List.of(WIND)));var p=pool();s.setEmitterTransform(3,4,5,2,0,0,0,.5,0,0,0,1);
        int[] calls={0};ParticleDynamicsBackend backend=new ParticleDynamicsBackend(){
            public boolean step(GpuParticleBuffer b,float dt,float x,float y,float z,float damping){fail("Force fields must use the dynamics contract");return false;}
            public boolean stepWithForces(GpuParticleBuffer b,float dt,float time,float x,float y,float z,float damping,List<Model.ParticleForceField> f,double[] m,double[] inverse){
                assertSame(p,b);assertEquals(List.of(WIND),f);assertEquals(3,m[0]);assertEquals(.5,inverse[0]);assertEquals(2,inverse[4]);calls[0]++;b.posX[0]+=dt;return true;
            }
        };
        s.stepWithBackend(p,.02f,.02f,backend);assertEquals(2,calls[0]);assertEquals(.02,p.age[0],1e-8);assertEquals(.02,p.posX[0],1e-8);
        var field=GpuParticleSimulator.class.getDeclaredField("forceLayout");field.setAccessible(true);assertNull(field.get(s),"Owned GPU path must not allocate CPU transfer layouts");
    }
    @Test void unsupportedBackendMaterializesBeforeCpuForceFallback(){
        var s=new GpuParticleSimulator(spec(List.of(WIND)));var p=pool();boolean[] released={false};
        ParticleDynamicsBackend b=new ParticleDynamicsBackend(){
            public boolean step(GpuParticleBuffer p,float dt,float x,float y,float z,float damping){return false;}
            public boolean stepWithForces(GpuParticleBuffer p,float dt,float time,float x,float y,float z,float damping,List<Model.ParticleForceField> f,double[] m,double[] inverse){return false;}
            public void prepareCpuFallback(GpuParticleBuffer p){if(!released[0]){p.posX[0]=1;released[0]=true;}}
        };
        s.stepWithBackend(p,.01f,.01f,b);assertTrue(released[0]);assertEquals(.018,p.velX[0],1e-7);assertTrue(p.posX[0]>1);
    }
    @Test void forceFieldsCanBeAddedAndRemovedWithoutReplacingTheLivePool(){
        var s=new GpuParticleSimulator(spec(List.of()));var p=pool();s.step(p,.01f,.01f);assertEquals(0,p.velX[0],0);
        s.reconfigure(spec(List.of(WIND)));s.step(p,.01f,.02f);assertTrue(p.velX[0]>0);
        float v=p.velX[0];s.reconfigure(spec(List.of()));s.step(p,.01f,.03f);assertEquals(v,p.velX[0],0);assertEquals(1,p.aliveCount);
    }
}
