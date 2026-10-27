package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParticleEmitterSpaceTest {
    private static Model.Definition definition(String pathSpace, String simulationSpace, double rotation) {
        return VdfLoader.load("""
            {
              "vdf_version":1,"id":"emitter_space_regression",
              "paths":[{"id":"hold","kind":"LINEAR","space":"%s","start":[0,0,0],"end":[0,0,0]}],
              "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
              "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
              "components":[{"id":"emitter","role":"CORE","geometry":"g","material":"m","path":"hold",
                "rotation":[0,%s,0],"emission":{"burst_count":4,"rate_per_second":0,"element_lifetime_seconds":2,
                  "motion":{"spawn_shape":"BOX","dimensions":[2,0.6,0.2],"velocity":[0,0,-2],
                    "velocity_variation":[0,0,0],"acceleration":[0.4,-0.8,0],"drag":0,"seed":42},
                  "particle_simulation":{"capacity":4,"simulation_space":"%s"}},"drivers":[]}],
              "composition":{"initial_phase":"main","phases":[{"id":"main","components":["emitter"],
                "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}
            }
            """.formatted(pathSpace, rotation, simulationSpace));
    }

    private static CoreEffectInstance effect(Model.Definition definition, boolean turn) {
        CoreEffectInstance.BufferedSpaceResolver resolver = (space, point, ax, ay, az, time) -> {
            double x = point[0], y = point[1], z = point[2];
            if (turn && space != Model.Space.WORLD) {
                point[0] = ax + z; point[1] = ay + y; point[2] = az - x;
            } else {
                point[0] = ax + x; point[1] = ay + y; point[2] = az + z;
            }
        };
        return CoreEffectInstance.start(definition, new Model.Vec3(10,20,30), resolver);
    }

    @Test void localEmitterRotatesSpawnVelocityAndAccelerationInBothSimulationSpaces() {
        for (String simulation : new String[]{"WORLD", "LOCAL"}) {
            var definition = definition("LOCAL", simulation, 0);
            var straight = effect(definition, false); var turned = effect(definition, true);
            var a = straight.newParticleFrameBuffer(); var b = turned.newParticleFrameBuffer();
            for (double step : new double[]{0, 0.25}) {
                straight.advance(step); turned.advance(step);
                straight.snapshotParticlesInto(a); turned.snapshotParticlesInto(b);
                assertEquals(4, a.count); assertEquals(a.count, b.count);
                for (int i=0; i<a.count; i++) {
                    assertEquals(10 + a.z[i]-30, b.x[i], 1e-9, "spawn/drift must rotate with LOCAL emitter");
                    assertEquals(a.y[i], b.y[i], 1e-9);
                    assertEquals(30 - (a.x[i]-10), b.z[i], 1e-9);
                    assertEquals(a.velocityZ[i], b.velocityX[i], 1e-9);
                    assertEquals(a.velocityY[i], b.velocityY[i], 1e-9);
                    assertEquals(-a.velocityX[i], b.velocityZ[i], 1e-9);
                }
            }
        }
    }

    @Test void worldEmitterIgnoresLocalSpaceResolverRotation() {
        var definition = definition("WORLD", "WORLD", 0);
        var straight = effect(definition, false); var turned = effect(definition, true);
        straight.advance(0.25); turned.advance(0.25);
        var a=straight.newParticleFrameBuffer(); var b=turned.newParticleFrameBuffer();
        straight.snapshotParticlesInto(a); turned.snapshotParticlesInto(b);
        assertEquals(4, a.count); assertEquals(a.count, b.count);
        for(int i=0;i<a.count;i++) {
            assertEquals(a.x[i], b.x[i], 1e-9); assertEquals(a.z[i], b.z[i], 1e-9);
            assertEquals(a.velocityX[i], b.velocityX[i], 1e-9);
            assertEquals(a.velocityZ[i], b.velocityZ[i], 1e-9);
        }
    }

    @Test void emitterEulerRotationChangesLaunchDirection() {
        var instance=effect(definition("LOCAL", "WORLD", Math.PI / 2), false);
        var frame=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(frame);
        assertEquals(4, frame.count);
        for(int i=0;i<frame.count;i++) {
            assertEquals(-2,frame.velocityX[i],1e-9);
            assertEquals(0,frame.velocityZ[i],1e-9);
        }
    }
}
