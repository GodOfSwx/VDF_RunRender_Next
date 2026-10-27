package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.SphFluidSpec;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whole-playback checkpoint coverage for the authored 512-particle fluid-drop workload. */
class FluidDropAssetReplayTest {
    private static final double TICK_SECONDS = 0.05;
    private static final String COMPONENT_ID = "fluid_emitter";
    private static final CoreEffectInstance.SpaceResolver IDENTITY_SPACE_RESOLVER = (space, point, anchor, time) -> point;

    @BeforeEach
    void useCpuBackend() {
        ComputeRegistry.resetToCpu();
    }

    @AfterEach
    void restoreCpuBackend() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    void authored512ParticleDropReplaysBitwiseAcrossScheduledCheckpointsAndInstances() throws Exception {
        Model.Definition definition = VdfLoader.load(Files.readString(assetPath()));
        assertEquals("vdfrunrender:audit/fluid_drop", definition.id());
        Model.Component emitter = definition.components().get(COMPONENT_ID);
        assertEquals(512, emitter.emission().burstCount());
        Model.ParticleSimulationSpec simulation = emitter.emission().particleSimulation();
        assertEquals(512, simulation.capacity());
        assertEquals(10.0, simulation.particleLifetimeSeconds());
        assertEquals(SphFluidSpec.Solver.WCSPH, simulation.fluid().solver());

        CoreEffectInstance straight = start(definition);
        CoreEffectInstance interleaved = start(definition);
        for (int tick = 0; tick < 10; tick++) {
            straight.advance(TICK_SECONDS);
            interleaved.advance(TICK_SECONDS);
        }
        String atHalfSecond = straight.exportCheckpointJson();
        assertEquals(atHalfSecond, interleaved.exportCheckpointJson(),
                "same-seed instances interleaved through the reusable CPU backend must remain identical");
        assertParticleFramesEqual(straight, interleaved);
        assertEquals(512, particleFrame(straight).count, "authored burst must create 512 live particles");

        straight.pause();
        String pausedCheckpoint = straight.exportCheckpointJson();
        double pausedTime = straight.effectTimeSeconds();
        straight.advance(0.5);
        assertEquals(pausedCheckpoint, straight.exportCheckpointJson(), "advance while paused must not change state");
        assertEquals(Double.doubleToRawLongBits(pausedTime), Double.doubleToRawLongBits(straight.effectTimeSeconds()));
        straight.resume();
        assertEquals(atHalfSecond, straight.exportCheckpointJson(), "pause/resume must preserve the checkpoint state");

        advanceTicks(straight, 30);
        String atTwoSeconds = straight.exportCheckpointJson();
        CoreEffectInstance.ParticleFrameBuffer frameAtTwoSeconds = particleFrame(straight);

        advanceTicks(straight, 80);
        String atSixSeconds = straight.exportCheckpointJson();
        CoreEffectInstance.ParticleFrameBuffer frameAtSixSeconds = particleFrame(straight);

        advanceTicks(straight, 10);
        String atSixAndHalfSeconds = straight.exportCheckpointJson();
        CoreEffectInstance.ParticleFrameBuffer frameAtSixAndHalfSeconds = particleFrame(straight);

        advanceTicks(straight, 60);
        String atNineAndHalfSeconds = straight.exportCheckpointJson();
        CoreEffectInstance.ParticleFrameBuffer frameAtNineAndHalfSeconds = particleFrame(straight);
        assertEquals(512, frameAtNineAndHalfSeconds.count, "all authored particles remain alive at 9.5 seconds");

        CoreEffectInstance replay = CoreEffectInstance.create(definition, Model.Vec3.ZERO, IDENTITY_SPACE_RESOLVER);
        replay.restoreCheckpointJson(atHalfSecond);
        advanceTicks(replay, 30);
        assertEquals(atTwoSeconds, replay.exportCheckpointJson(), "restore at 0.5s must continue to the exact 2s checkpoint");
        assertParticleFramesEqual(frameAtTwoSeconds, particleFrame(replay));

        replay.restoreCheckpointJson(atTwoSeconds);
        advanceTicks(replay, 80);
        assertEquals(atSixSeconds, replay.exportCheckpointJson(), "restore at 2s must continue to the exact 6s checkpoint");
        assertParticleFramesEqual(frameAtSixSeconds, particleFrame(replay));

        replay.restoreCheckpointJson(atSixSeconds);
        advanceTicks(replay, 10);
        assertEquals(atSixAndHalfSeconds, replay.exportCheckpointJson(), "restore at 6s must continue to 6.5s exactly");
        assertParticleFramesEqual(frameAtSixAndHalfSeconds, particleFrame(replay));

        replay.restoreCheckpointJson(atSixSeconds);
        advanceTicks(replay, 70);
        assertEquals(atNineAndHalfSeconds, replay.exportCheckpointJson(), "restore at 6s must continue to 9.5s exactly");
        assertParticleFramesEqual(frameAtNineAndHalfSeconds, particleFrame(replay));
    }

    @Test
    void authored512ParticleDropMatchesCpuWhenAvailableGpuRejectsFluidSpec() throws Exception {
        Model.Definition definition = VdfLoader.load(Files.readString(assetPath()));
        assertEquals("vdfrunrender:audit/fluid_drop", definition.id());
        Model.Component emitter = definition.components().get(COMPONENT_ID);
        assertEquals(512, emitter.emission().burstCount());
        assertEquals(512, emitter.emission().particleSimulation().capacity());
        assertEquals(SphFluidSpec.Solver.WCSPH, emitter.emission().particleSimulation().fluid().solver());

        CoreEffectInstance explicitCpu = start(definition);
        CoreEffectInstance rejectedGpuFallback = start(definition);
        RejectingGpuBackend rejectingGpu = new RejectingGpuBackend();
        ComputeRegistry.resetMetrics();
        try {
            for (int tick = 1; tick <= 190; tick++) {
                ComputeRegistry.resetToCpu();
                explicitCpu.advance(TICK_SECONDS);

                ComputeRegistry.register(rejectingGpu);
                rejectedGpuFallback.advance(TICK_SECONDS);

                if (tick == 10 || tick == 40 || tick == 120 || tick == 190) {
                    assertEquals(explicitCpu.exportCheckpointJson(), rejectedGpuFallback.exportCheckpointJson(),
                            "CPU and rejected-GPU fallback checkpoints must match at tick " + tick);
                    CoreEffectInstance.ParticleFrameBuffer expected = particleFrame(explicitCpu);
                    CoreEffectInstance.ParticleFrameBuffer actual = particleFrame(rejectedGpuFallback);
                    assertParticleFramesEqual(expected, actual);
                    assertEquals(512, actual.count, "all authored particles remain alive at tick " + tick);
                }
            }

            assertTrue(rejectingGpu.fluidAttempts > 0,
                    "an available GPU backend must receive the full authored fluid specification");
            assertTrue(ComputeRegistry.cpuFallbacks() > 0,
                    "a rejected GPU fluid step must be counted and executed through the CPU backend");
            assertEquals(0L, ComputeRegistry.gpuDispatches(),
                    "a GPU backend that returned false must not count as a successful dispatch");
            assertEquals(0L, ComputeRegistry.fluidInvocations(),
                    "a GPU-rejected fluid step must not count as a GPU fluid invocation");
        } finally {
            ComputeRegistry.resetToCpu();
        }
    }

    private static Path assetPath() {
        Path directory = Path.of(".").toAbsolutePath().normalize();
        while (directory != null) {
            Path candidate = directory.resolve(
                    "src/next/resources/assets/vdfrunrender/vdf/audit/fluid_drop.vdf.json");
            if (Files.isRegularFile(candidate)) return candidate;
            candidate = directory.resolve(
                    "runtime/src/main/resources/assets/vdfrunrender/vdf/audit/fluid_drop.vdf.json");
            if (Files.isRegularFile(candidate)) return candidate;
            directory = directory.getParent();
        }
        throw new IllegalStateException("Could not find authored fluid_drop asset walking upward from "
                + Path.of(".").toAbsolutePath().normalize());
    }

    private static CoreEffectInstance start(Model.Definition definition) {
        return CoreEffectInstance.start(definition, Model.Vec3.ZERO, IDENTITY_SPACE_RESOLVER);
    }

    private static void advanceTicks(CoreEffectInstance instance, int ticks) {
        for (int tick = 0; tick < ticks; tick++) instance.advance(TICK_SECONDS);
    }

    private static CoreEffectInstance.ParticleFrameBuffer particleFrame(CoreEffectInstance instance) {
        CoreEffectInstance.ParticleFrameBuffer frame = instance.newParticleFrameBuffer();
        instance.snapshotParticlesInto(frame);
        return frame;
    }

    private static void assertParticleFramesEqual(CoreEffectInstance first, CoreEffectInstance second) {
        assertParticleFramesEqual(particleFrame(first), particleFrame(second));
    }

    private static void assertParticleFramesEqual(CoreEffectInstance.ParticleFrameBuffer expected,
                                                  CoreEffectInstance.ParticleFrameBuffer actual) {
        assertEquals(expected.count, actual.count);
        assertEquals(expected.droppedCount, actual.droppedCount);
        assertEquals(Double.doubleToRawLongBits(expected.effectTime), Double.doubleToRawLongBits(actual.effectTime));
        for (int i = 0; i < expected.count; i++) {
            assertEquals(expected.componentIds[i], actual.componentIds[i]);
            assertEquals(expected.particleTypes[i], actual.particleTypes[i]);
            assertEquals(expected.spawnIndices[i], actual.spawnIndices[i]);
            assertEquals(expected.phaseVisits[i], actual.phaseVisits[i]);
            assertEquals(expected.flipbookFrame[i], actual.flipbookFrame[i]);
            assertEquals(expected.flipbookNextFrame[i], actual.flipbookNextFrame[i]);
            assertDoubleBits(expected.age[i], actual.age[i]);
            assertDoubleBits(expected.lifetime[i], actual.lifetime[i]);
            assertDoubleBits(expected.x[i], actual.x[i]);
            assertDoubleBits(expected.y[i], actual.y[i]);
            assertDoubleBits(expected.z[i], actual.z[i]);
            assertDoubleBits(expected.velocityX[i], actual.velocityX[i]);
            assertDoubleBits(expected.velocityY[i], actual.velocityY[i]);
            assertDoubleBits(expected.velocityZ[i], actual.velocityZ[i]);
            assertDoubleBits(expected.normalizedAge[i], actual.normalizedAge[i]);
            assertDoubleBits(expected.size[i], actual.size[i]);
            assertDoubleBits(expected.opacity[i], actual.opacity[i]);
            assertDoubleBits(expected.rotationRadians[i], actual.rotationRadians[i]);
            assertDoubleBits(expected.colorR[i], actual.colorR[i]);
            assertDoubleBits(expected.colorG[i], actual.colorG[i]);
            assertDoubleBits(expected.colorB[i], actual.colorB[i]);
            assertDoubleBits(expected.colorA[i], actual.colorA[i]);
            assertDoubleBits(expected.flipbookBlend[i], actual.flipbookBlend[i]);
        }
        assertTrue(expected.count > 0, "the authored fluid instance should have active particles at the tested marks");
    }

    private static void assertDoubleBits(double expected, double actual) {
        assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual));
    }

    private static final class RejectingGpuBackend implements ComputeBackend {
        private int fluidAttempts;

        @Override
        public BackendType backendType() {
            return BackendType.GPU;
        }

        @Override
        public String name() {
            return "available GPU that rejects fluid";
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
            return false;
        }

        @Override
        public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                                 float smoothingRadius, float restDensity, float particleMass, float viscosity) {
            return false;
        }

        @Override
        public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, SphFluidSpec spec) {
            fluidAttempts++;
            return false;
        }
    }
}
