package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.ForceFieldSampler;
import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ParticleForceRegressionTest {
    @AfterEach void reset() { ComputeRegistry.resetToCpu(); }

    static Model.ParticleForceField field(Model.ParticleForceFieldType type, int seed) {
        return new Model.ParticleForceField(type, new Model.Vec3(0.25,-0.5,0.75),
                new Model.Vec3(1,2,-3),10,50,1,1,seed);
    }
    static ParticleComputeLayout layout(List<Model.ParticleForceField> fields, float x, float y, float z) {
        var l=new ParticleComputeLayout(1);
        l.particleCount=1;
        l.positionFloatView.put(0,x).put(1,y).put(2,z).put(3,0);
        l.velocityFloatView.put(0,0).put(1,0).put(2,0).put(3,100);
        l.packForceFields(fields,.5f,.016f,1);
        return l;
    }
    static void equalState(ParticleComputeLayout a, ParticleComputeLayout b) {
        for(int i=0;i<4;i++) {
            assertEquals(a.positionFloatView.get(i),b.positionFloatView.get(i),0);
            assertEquals(a.velocityFloatView.get(i),b.velocityFloatView.get(i),0);
        }
    }
    static class Backend implements ComputeBackend {
        int mode, calls;
        Backend(int mode) { this.mode=mode; }
        public BackendType backendType(){return BackendType.CPU;}
        public String name(){return "CPU review test double";}
        public boolean isAvailable(){return true;}
        public boolean stepCloth(ClothComputeLayout l,float dt,int s,float g){return false;}
        public boolean stepFluid(FluidComputeLayout l,float dt,int s,float h,float r,float m,float v){return false;}
        public boolean stepParticles(ParticleComputeLayout l,float dt) {
            calls++;
            assertEquals(1,l.forceFieldIntView.get(0));
            assertEquals(.5f,l.forceFieldFloatView.get(1),0);
            assertEquals(dt,l.forceFieldFloatView.get(2),0);
            assertEquals(1,l.forceFieldFloatView.get(3),0);
            CpuFallbackComputeBackend.INSTANCE.stepParticles(l,dt);
            l.forceFieldIntView.put(0,0); // Backend writes must never change authoritative config.
            if(mode==1) {l.positionFloatView.put(0,999);return false;}
            if(mode==2) {l.positionFloatView.put(0,999);throw new IllegalStateException("failed readback");}
            return true;
        }
    }
    @Test void stagedHeaderFieldsAndRecoveryMatchDirectCpuAcrossReuse() {
        for(int mode=0;mode<3;mode++) {
            var f=List.of(field(Model.ParticleForceFieldType.RIFT_SUCTION,42));
            var expected=layout(f,2,.25f,-.75f);
            var actual=layout(f,2,.25f,-.75f);
            var backend=new Backend(mode);
            ComputeRegistry.register(backend);
            for(int step=0;step<3;step++) {
                CpuFallbackComputeBackend.INSTANCE.stepParticles(expected,.016f);
                assertTrue(ComputeRegistry.stepParticles(actual,.016f));
                equalState(expected,actual);
                assertEquals(1,actual.forceFieldIntView.get(0));
            }
            assertEquals(3,backend.calls);
        }
    }
    @Test void everyForceMatchesCoreAtCenterOffAxisBoundaryAndLargeSeeds() {
        double[] out=new double[3],noise=new double[3];
        for(var type:Model.ParticleForceFieldType.values()) {
            for(int seed:new int[]{0,42,Integer.MIN_VALUE,Integer.MAX_VALUE}) {
                var field=field(type,seed);
                for(float[] p:new float[][]{{.25f,-.5f,.75f},{2,.25f,-.75f},{10.25f,-.5f,.75f},{40,20,-30}}) {
                    var fields=List.of(field);
                    var l=layout(fields,p[0],p[1],p[2]);
                    assertEquals(seed,l.forceFieldIntView.get(15));
                    ForceFieldSampler.accelerationInto(fields,p[0],p[1],p[2],.5,out,noise);
                    CpuFallbackComputeBackend.INSTANCE.stepParticles(l,.016f);
                    for(int axis=0;axis<3;axis++) {
                        assertEquals((float)out[axis]*.016f,l.velocityFloatView.get(axis),1e-6,
                                type+" seed="+seed+" axis="+axis);
                    }
                }
            }
        }
    }
    @Test void forcePackingDoesNotSilentlyDropFields() {
        var l=new ParticleComputeLayout(1);
        var f=field(Model.ParticleForceFieldType.WIND,0);
        assertThrows(IllegalArgumentException.class,()->l.packForceFields(java.util.Collections.nCopies(33,f),0,.016f,1));
    }
}
