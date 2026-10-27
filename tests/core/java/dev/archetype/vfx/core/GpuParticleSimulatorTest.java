package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GpuParticleSimulatorTest {
    private static Model.GpuParticleGeometry spec() {
        return spec(64, Model.ParticleSpawnShape.SPHERE,
                Model.ScalarCurve.constant(1.0), 0.8, 1.2);
    }

    private static Model.GpuParticleGeometry spec(int capacity, Model.ParticleSpawnShape shape,
                                                   Model.ScalarCurve sizeCurve,
                                                   double lifetimeMin, double lifetimeMax) {
        return new Model.GpuParticleGeometry(capacity, shape,
                Model.ParticleFacing.VELOCITY, lifetimeMin, lifetimeMax,
                new Model.Vec3(0.5, 1.0, -0.25), new Model.Vec3(0.2, 0.1, 0.3),
                new Model.Vec3(0.1, -0.5, 0.0), 0.15,
                0.7, 0.25, 1.5,
                sizeCurve, Model.ScalarCurve.constant(1.0),
                Model.ColorGradient.constant(1.0, 0.8, 0.6, 1.0), 2468L);
    }

    private static int spawn(GpuParticleSimulator simulator, GpuParticleBuffer buffer) {
        return spawn(simulator, buffer, 12);
    }

    private static int spawn(GpuParticleSimulator simulator, GpuParticleBuffer buffer, int count) {
        return simulator.spawn(buffer, count, 99L, 17,
                1.0f, 2.0f, 3.0f,
                1.0f, 0.0f, 0.0f,
                0.0f, 1.0f, 0.0f,
                0.0f, 0.0f, 1.0f,
                1.0f);
    }

    @Test void evaluatesSizeCurveOnceAndKeepsParticlesWithinAuthoredCapacity() {
        var constantCurveSpec = spec(1, Model.ParticleSpawnShape.POINT,
                Model.ScalarCurve.constant(0.2), 1.0, 1.0);
        var smallBuffer = new GpuParticleBuffer(constantCurveSpec.capacity());
        var constantSimulator = new GpuParticleSimulator(constantCurveSpec);

        assertEquals(1, smallBuffer.capacity);
        assertEquals(1, spawn(constantSimulator, smallBuffer));
        assertEquals(1.0f, smallBuffer.baseSize[0]);
        assertEquals(0.2f, smallBuffer.size[0], 1.0e-6f);
        constantSimulator.step(smallBuffer, 0.05f, 0.05f);
        assertEquals(0.2f, smallBuffer.size[0], 1.0e-6f);

        var growingCurve = new Model.ScalarCurve(
                java.util.List.of(new Model.ScalarKey(0.0, 0.0), new Model.ScalarKey(1.0, 1.0)),
                Model.Interpolation.LINEAR, null);
        var growingSimulator = new GpuParticleSimulator(spec(1, Model.ParticleSpawnShape.POINT,
                growingCurve, 1.0, 1.0));
        var oversizedBuffer = new GpuParticleBuffer(64);
        assertEquals(1, spawn(growingSimulator, oversizedBuffer));
        assertEquals(0.0f, oversizedBuffer.size[0]);
        growingSimulator.step(oversizedBuffer, 0.5f, 0.5f);
        assertTrue(oversizedBuffer.size[0] > 0.45f,
                "A particle with a size curve starting at zero must grow during its lifetime");
        assertEquals(1.0f, oversizedBuffer.baseSize[0]);
        assertEquals(0, spawn(growingSimulator, oversizedBuffer, 1));
        assertThrows(IllegalArgumentException.class, () -> new GpuParticleBuffer(0));
    }

    @Test void fullBufferDoesNotConsumeDeterministicSpawnSequence() {
        var crowdedSimulator = new GpuParticleSimulator(spec());
        var oneSlotPool = new GpuParticleBuffer(1);
        assertEquals(1, spawn(crowdedSimulator, oneSlotPool, 4));
        assertEquals(1L, crowdedSimulator.spawnSequence());

        oneSlotPool.remove(0);
        assertEquals(1, spawn(crowdedSimulator, oneSlotPool, 1));
        assertEquals(2L, crowdedSimulator.spawnSequence());

        var referenceSimulator = new GpuParticleSimulator(spec());
        var referencePool = new GpuParticleBuffer(64);
        assertEquals(2, spawn(referenceSimulator, referencePool, 2));
        assertEquals(referencePool.seed[1], oneSlotPool.seed[0],
                "A rejected insertion must not alter the seed of the next successful particle");
    }

    @Test void legacyGpuParticlesHaveDeterministicCoreOwnedSpawnAndStepState() {
        var firstSimulator = new GpuParticleSimulator(spec());
        var replaySimulator = new GpuParticleSimulator(spec());
        var first = new GpuParticleBuffer(64);
        var replay = new GpuParticleBuffer(64);

        assertEquals(12, spawn(firstSimulator, first));
        assertEquals(12, spawn(replaySimulator, replay));
        assertEquals(first.aliveCount, replay.aliveCount);
        float initialX = first.posX[0];
        for (int i = 0; i < first.aliveCount; i++) {
            assertEquals(first.seed[i], replay.seed[i]);
            assertEquals(first.posX[i], replay.posX[i], 0.0f);
            assertEquals(first.posY[i], replay.posY[i], 0.0f);
            assertEquals(first.posZ[i], replay.posZ[i], 0.0f);
            assertEquals(first.velX[i], replay.velX[i], 0.0f);
            assertEquals(first.lifetime[i], replay.lifetime[i], 0.0f);
        }

        firstSimulator.step(first, 0.10f, 0.10f);
        replaySimulator.step(replay, 0.10f, 0.10f);
        assertNotEquals(initialX, first.posX[0]);
        assertEquals(first.aliveCount, replay.aliveCount);
        for (int i = 0; i < first.aliveCount; i++) {
            assertEquals(first.seed[i], replay.seed[i]);
            assertEquals(first.age[i], replay.age[i], 0.0f);
            assertEquals(first.posX[i], replay.posX[i], 0.0f);
            assertEquals(first.posY[i], replay.posY[i], 0.0f);
            assertEquals(first.posZ[i], replay.posZ[i], 0.0f);
            assertEquals(first.velX[i], replay.velX[i], 0.0f);
            assertEquals(first.velY[i], replay.velY[i], 0.0f);
            assertEquals(first.velZ[i], replay.velZ[i], 0.0f);
            assertEquals(first.colorA[i], replay.colorA[i], 0.0f);
        }
    }

    @Test
    void checkpointRestoreAndClear() {
        var simulator = new GpuParticleSimulator(spec());
        var buffer = new GpuParticleBuffer(16);
        spawn(simulator, buffer, 5);
        assertEquals(5L, simulator.spawnSequence());

        var cp = simulator.checkpoint();
        spawn(simulator, buffer, 3);
        assertEquals(8L, simulator.spawnSequence());

        simulator.restore(cp);
        assertEquals(5L, simulator.spawnSequence());

        simulator.clear();
        assertEquals(0L, simulator.spawnSequence());
        assertEquals(0L, simulator.surfaceProjectionFailures());
    }

    @Test
    void supportsDifferentSpawnShapes() {
        for (var shape : new Model.ParticleSpawnShape[]{
                Model.ParticleSpawnShape.BOX,
                Model.ParticleSpawnShape.RING,
                Model.ParticleSpawnShape.CYLINDER,
                Model.ParticleSpawnShape.CONE,
                Model.ParticleSpawnShape.DISC
        }) {
            var geom = spec(16, shape, Model.ScalarCurve.constant(1.0), 1.0, 1.0);
            var sim = new GpuParticleSimulator(geom);
            var buf = new GpuParticleBuffer(16);
            int count = spawn(sim, buf, 8);
            assertEquals(8, count);
            for (int i = 0; i < 8; i++) {
                assertTrue(Float.isFinite(buf.posX[i]));
                assertTrue(Float.isFinite(buf.posY[i]));
                assertTrue(Float.isFinite(buf.posZ[i]));
            }
        }
    }

    @Test
    void stepsWithForceFields() {
        var forces = java.util.List.of(
                new Model.ParticleForceField(Model.ParticleForceFieldType.ATTRACT, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 10.0, 5.0, 1.0, 0.0, 0),
                new Model.ParticleForceField(Model.ParticleForceFieldType.REPEL, new Model.Vec3(1, 0, 0), new Model.Vec3(0, 1, 0), 10.0, 5.0, 1.0, 0.0, 0),
                new Model.ParticleForceField(Model.ParticleForceFieldType.VORTEX, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 10.0, 5.0, 1.0, 0.0, 0),
                new Model.ParticleForceField(Model.ParticleForceFieldType.WIND, new Model.Vec3(0, 0, 0), new Model.Vec3(1, 0, 0), 10.0, 5.0, 1.0, 0.0, 0),
                new Model.ParticleForceField(Model.ParticleForceFieldType.TURBULENCE, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 10.0, 5.0, 1.0, 0.0, 123),
                new Model.ParticleForceField(Model.ParticleForceFieldType.RIFT_SUCTION, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 0, 1), 10.0, 5.0, 1.0, 0.0, 0),
                new Model.ParticleForceField(Model.ParticleForceFieldType.SUPERSONIC_WAKE, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 0, 1), 10.0, 5.0, 1.0, 0.0, 0)
        );
        var geom = new Model.GpuParticleGeometry(16, Model.ParticleSpawnShape.POINT,
                Model.ParticleFacing.VELOCITY, 1.0, 2.0,
                Model.Vec3.ZERO, Model.Vec3.ZERO, Model.Vec3.ZERO, 0.1,
                0.0, 0.0, 0.0,
                Model.ScalarCurve.constant(1.0), Model.ScalarCurve.constant(1.0),
                Model.ColorGradient.constant(1.0, 1.0, 1.0, 1.0), 999L,
                Model.ParticleSilhouette.TEXTURE, null, null, null, null, null, java.util.List.of(), forces);

        var sim = new GpuParticleSimulator(geom);
        var buf = new GpuParticleBuffer(16);
        spawn(sim, buf, 10);
        sim.step(buf, 0.05f, 0.05f);
        for (int i = 0; i < buf.aliveCount; i++) {
            assertTrue(Float.isFinite(buf.posX[i]));
            assertTrue(Float.isFinite(buf.velX[i]));
        }
    }

    @Test
    void rejectsInvalidSurfaceFlowGeometry() {
        var surfaceSpec = new SurfaceFlowSpec("mesh1", Model.Space.LOCAL, 10, 0.001, 0.5, 0.001, 0.0);
        var geom = new Model.GpuParticleGeometry(16, Model.ParticleSpawnShape.POINT,
                Model.ParticleFacing.VELOCITY, 1.0, 1.0,
                Model.Vec3.ZERO, Model.Vec3.ZERO, Model.Vec3.ZERO, 0.0,
                0.0, 0.0, 0.0,
                null, null, null, 1L,
                Model.ParticleSilhouette.TEXTURE, null, null, null, null, surfaceSpec, java.util.List.of(), java.util.List.of());

        var sim = new GpuParticleSimulator(geom);
        assertThrows(CoreException.class, () -> sim.configureSurfaces(java.util.Map.of()));
        sim.setSurfaceProgress(0.5);
    }

    @Test
    void toroidalVortexSimulatorParityAcrossNearAndFarEmitterTransforms() {
        var vortex = ToroidalVortexSpec.parse(com.google.gson.JsonParser.parseString(
                "{\"center\":[1,0,0],\"radius\":1,\"core_radius\":1,\"circulation\":3,\"response_time\":0.2,\"max_acceleration\":32,\"space\":\"LOCAL\"}"));
        var geom = new Model.GpuParticleGeometry(16, Model.ParticleSpawnShape.POINT,
                Model.ParticleFacing.CAMERA, 10.0, 10.0,
                new Model.Vec3(1.0, 0.0, 0.0), Model.Vec3.ZERO, Model.Vec3.ZERO, 0.0,
                0.0, 0.0, 0.0,
                null, null, null, 42L,
                Model.ParticleSilhouette.TEXTURE, null, null, null, vortex, null, java.util.List.of(), java.util.List.of());

        var simNear = new GpuParticleSimulator(geom);
        var simFar = new GpuParticleSimulator(geom);
        var bufNear = new GpuParticleBuffer(16);
        var bufFar = new GpuParticleBuffer(16);

        simNear.setEmitterTransform(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0);
        simFar.setEmitterTransform(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0);

        simNear.spawn(bufNear, 1, 0L, 1234, 0L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f);
        simFar.spawn(bufFar, 1, 0L, 1234, 0L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f);

        simNear.step(bufNear, 0.05f, 0.05f);
        simFar.step(bufFar, 0.05f, 0.05f);

        assertEquals(bufNear.velX[0], bufFar.velX[0], 0.0f);
        assertEquals(bufNear.posX[0], bufFar.posX[0], 0.0f);

        simNear.step(bufNear, 0.05f, 0.05f);
        simFar.step(bufFar, 0.05f, 0.05f);

        assertEquals(bufNear.velX[0], bufFar.velX[0], 0.0f);
        assertEquals(bufNear.posX[0], bufFar.posX[0], 0.0f);
    }
}
