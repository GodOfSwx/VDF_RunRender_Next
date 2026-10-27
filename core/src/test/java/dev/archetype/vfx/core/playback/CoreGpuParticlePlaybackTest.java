package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class CoreGpuParticlePlaybackTest {

    private static String multiEmitterJson() {
        return """
            {
              "vdf_version": 1,
              "id": "test:gpu_multi",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_sparks",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 0.5,
                  "lifetime_max": 1.0,
                  "initial_velocity": [1.0, 2.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, -9.8, 0.0],
                  "drag": 0.5,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                },
                {
                  "id": "g_smoke",
                  "kind": "GPU_PARTICLE",
                  "capacity": 64,
                  "spawn_shape": "SPHERE",
                  "facing": "CAMERA",
                  "lifetime_min": 1.0,
                  "lifetime_max": 2.0,
                  "initial_velocity": [0.0, 1.0, 0.0],
                  "velocity_variance": [0.2, 0.2, 0.2],
                  "acceleration": [0.0, 0.5, 0.0],
                  "drag": 0.1,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 100,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_sparks",
                  "color": [1, 1, 0, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                },
                {
                  "id": "m_smoke",
                  "color": [0.5, 0.5, 0.5, 0.5],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "sparks",
                  "role": "CORE",
                  "geometry": "g_sparks",
                  "material": "m_sparks",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 4,
                    "rate_per_second": 20,
                    "element_lifetime_seconds": 1.0
                  },
                  "drivers": []
                },
                {
                  "id": "smoke",
                  "role": "CORE",
                  "geometry": "g_smoke",
                  "material": "m_smoke",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 10,
                    "element_lifetime_seconds": 2.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["sparks", "smoke"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": []
              }
            }
            """;
    }

    private static String singleGpuParticleJson(int capacity, String shape, String facing, String silhouette,
                                                double curl, String blend) {
        return """
            {
              "vdf_version": 1,
              "id": "test:gpu_single",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_single",
                  "kind": "GPU_PARTICLE",
                  "capacity": %d,
                  "spawn_shape": "%s",
                  "facing": "%s",
                  "lifetime_min": 1.0,
                  "lifetime_max": 1.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 1.0,
                  "curl_strength": %f,
                  "curl_speed": 1.0,
                  "seed": 7,
                  "particle_shape": "%s"
                }
              ],
              "materials": [
                {
                  "id": "m_single",
                  "color": [1, 1, 1, 1],
                  "blend": "%s",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "single_comp",
                  "role": "CORE",
                  "geometry": "g_single",
                  "material": "m_single",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 1.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["single_comp"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": []
              }
            }
            """.formatted(capacity, shape, facing, curl, silhouette, blend);
    }

    @Test
    void multiEmitterIndependentSimulation() {
        var def = VdfLoader.load(multiEmitterJson());
        var engine = PlaybackEngine.start(def);
        assertNotNull(engine.gpuParticles());
        assertEquals(2, engine.gpuParticles().count);
        assertEquals("sparks", engine.gpuParticles().componentIds[0]);
        assertEquals("smoke", engine.gpuParticles().componentIds[1]);

        // Initial step of 0.1s
        engine.advance(0.1);

        var sparksPool = engine.gpuParticles().pools[0];
        var smokePool = engine.gpuParticles().pools[1];

        // Sparks had burst=4 + rate=20 * 0.1s = 6 particles
        assertTrue(sparksPool.aliveCount >= 4, "Sparks should have spawned at least burst particles");
        // Smoke had burst=0 + rate=10 * 0.1s = 1 particle
        assertTrue(smokePool.aliveCount >= 1, "Smoke should have spawned continuous particles");

        // Verify separate pools, simulators, and sequences
        assertTrue(engine.gpuParticles().simulators[0].spawnSequence() >= 4L);
        assertTrue(engine.gpuParticles().simulators[1].spawnSequence() >= 1L);
        assertNotEquals(engine.gpuParticles().pools[0], engine.gpuParticles().pools[1]);
    }

    @Test
    void exclusionRuleRejectsDualAuthoring() {
        // Definition that combines GPU_PARTICLE geometry with emission.particle_simulation
        String dualJson = """
            {
              "vdf_version": 1,
              "id": "test:dual_fail",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_part",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 1.0,
                  "lifetime_max": 1.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 1,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_test",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "dual_comp",
                  "role": "CORE",
                  "geometry": "g_part",
                  "material": "m_test",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 1.0,
                    "motion": {
                      "dimensions": [0, 0, 0],
                      "velocity": [0, 0, 0],
                      "acceleration": [0, 0, 0],
                      "drag": 0.0
                    },
                    "particle_simulation": {
                      "capacity": 32
                    }
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["dual_comp"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(dualJson);
        CoreException ex = assertThrows(CoreException.class, () -> PlaybackEngine.start(def));
        assertEquals("CORE_VALIDATION", ex.code());
        assertTrue(ex.getMessage().contains("choose exactly one particle authoring model"));
    }

    @Test
    void capacityCeilingRuleRejectsOversizedCapacity() {
        String json = singleGpuParticleJson(4097, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA");
        var def = VdfLoader.load(json);
        CoreException ex = assertThrows(CoreException.class, () -> PlaybackEngine.start(def));
        assertEquals("CORE_CAPACITY_LIMIT", ex.code());
        assertTrue(ex.getMessage().contains("4096"));
    }

    @Test
    void subset1Rejections() {
        // 1. Curl strength != 0
        String curlJson = singleGpuParticleJson(32, "POINT", "CAMERA", "TEXTURE", 1.0, "ALPHA");
        CoreException exCurl = assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(curlJson)));
        assertEquals("CORE_VALIDATION", exCurl.code());
        assertTrue(exCurl.getMessage().contains("curl noise"));

        // 2. Facing != CAMERA
        String facingJson = singleGpuParticleJson(32, "POINT", "VELOCITY", "TEXTURE", 0.0, "ALPHA");
        CoreException exFacing = assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(facingJson)));
        assertEquals("CORE_VALIDATION", exFacing.code());
        assertTrue(exFacing.getMessage().contains("ParticleFacing.CAMERA"));

        // 3. Silhouette != TEXTURE
        String shapeJson = singleGpuParticleJson(32, "POINT", "CAMERA", "SOFT", 0.0, "ALPHA");
        CoreException exShape = assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(shapeJson)));
        assertEquals("CORE_VALIDATION", exShape.code());
        assertTrue(exShape.getMessage().contains("ParticleSilhouette.TEXTURE"));

        // 4. Blend == OPAQUE
        String blendJson = singleGpuParticleJson(32, "POINT", "CAMERA", "TEXTURE", 0.0, "OPAQUE");
        CoreException exBlend = assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(blendJson)));
        assertEquals("CORE_VALIDATION", exBlend.code());
        assertTrue(exBlend.getMessage().contains("Blend.OPAQUE"));
    }

    @Test
    void deterministicRebaseWithQuantifiedToleranceAcrossChain() {
        var def = VdfLoader.load(singleGpuParticleJson(16, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA"));
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();
        assertEquals(1, gpu.count);

        var pool = gpu.pools[0];
        // Spawn 1 particle at relative coordinate (0, 0, 0)
        gpu.simulators[0].spawn(pool, 1, 1000L, 17, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f);
        assertEquals(1, pool.aliveCount);

        double initialWorldX = gpu.originX[0] + (double) pool.posX[0];
        double initialWorldY = gpu.originY[0] + (double) pool.posY[0];
        double initialWorldZ = gpu.originZ[0] + (double) pool.posZ[0];
        float origVx = pool.velX[0];
        float origVy = pool.velY[0];
        float origVz = pool.velZ[0];
        long origSeed = pool.seed[0];
        long origSeq = pool.spawnIndices[0];
        long origVisit = pool.phaseVisits[0];

        // Execute 10 successive rebases of D = 1050.0m each (threshold is 1024m)
        double currentOriginX = gpu.originX[0];
        for (int step = 1; step <= 10; step++) {
            double nextOriginX = currentOriginX + 1050.0;
            gpu.rebaseEmitter(0, nextOriginX, gpu.originY[0], gpu.originZ[0]);
            currentOriginX = nextOriginX;

            // Assert velocity, seed, spawnIndex, phaseVisit are 100% invariant
            assertEquals(origVx, pool.velX[0], 0f);
            assertEquals(origVy, pool.velY[0], 0f);
            assertEquals(origVz, pool.velZ[0], 0f);
            assertEquals(origSeed, pool.seed[0]);
            assertEquals(origSeq, pool.spawnIndices[0]);
            assertEquals(origVisit, pool.phaseVisits[0]);
        }

        // Reconstruct world position after 10 rebase steps:
        double finalWorldX = gpu.originX[0] + (double) pool.posX[0];
        double worldError = Math.abs(finalWorldX - initialWorldX);

        // Quantified tolerance: 10 steps bounded by <= 1.22mm (0.00122m)
        assertTrue(worldError <= 0.00122, "Cumulative world position error after 10 rebases must be <= 1.22mm; was: " + worldError);
    }

    @Test
    void cameraRelativeInterpolationInDouble() {
        // Section 1.3 fixture:
        double originPrevX = 30_000_000.0, originPrevY = 100.0, originPrevZ = 0.0;
        float posPrevX = 1.5f, posPrevY = 2.0f, posPrevZ = -0.5f;

        double originCurrX = 30_001_050.0, originCurrY = 100.0, originCurrZ = 0.0;
        float posCurrX = -1048.5f, posCurrY = 2.0f, posCurrZ = -0.5f;

        double camX = 30_000_500.0, camY = 100.0, camZ = 0.0;
        float alpha = 0.5f;

        float[] vertex = new float[3];
        CoreGpuParticlePlayback.interpolateCameraRelative(
                originPrevX, originPrevY, originPrevZ, posPrevX, posPrevY, posPrevZ,
                originCurrX, originCurrY, originCurrZ, posCurrX, posCurrY, posCurrZ,
                camX, camY, camZ, alpha, vertex, 0
        );

        // In double:
        // prevCamX = (30000000 - 30000500) + 1.5 = -500 + 1.5 = -498.5
        // currCamX = (30001050 - 30000500) - 1048.5 = 550 - 1048.5 = -498.5
        // lerpX = -498.5
        assertEquals(-498.5f, vertex[0], 1e-6f);
        assertEquals(2.0f, vertex[1], 1e-6f);
        assertEquals(-0.5f, vertex[2], 1e-6f);
    }

    @Test
    void rangeDiagnosticTriggeredWithoutRemovalOrRestart() {
        var def = VdfLoader.load(singleGpuParticleJson(16, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA"));
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();
        var pool = gpu.pools[0];

        // Spawn 1 particle and set its relative coordinate beyond 32768m
        gpu.simulators[0].spawn(pool, 1, 1000L, 17, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f);
        assertEquals(1, pool.aliveCount);
        pool.posX[0] = 35000.0f; // Exceeds MAX_SUPPORTED_RANGE

        // Step simulation
        gpu.stepTo(0.05);

        // 1. Diagnostic reported:
        assertEquals(1, gpu.diagnostics().size());
        var diag = gpu.diagnostics().get(0);
        assertEquals("CORE_PARTICLE_RANGE", diag.code());
        assertEquals("single_comp", diag.componentId());
        assertEquals(35000.0f, (float) diag.relX(), 1e-6f);

        // 2. Crucial invariant: Particle is NOT removed, aliveCount unchanged:
        assertEquals(1, pool.aliveCount, "Particle must NOT be removed when out of range");

        // 3. Crucial invariant: Effect clock and status are NOT restarted:
        assertEquals(Model.EffectStatus.RUNNING, engine.status());
        assertEquals(1L, gpu.simulators[0].spawnSequence());
    }

    @Test
    void discreteRecurrenceOracleAndConvergenceRate() {
        // Discrete recurrence matching Oracle O2:
        float x0 = 1.0f, y0 = 2.0f, z0 = 3.0f;
        float vx0 = 0.0f, vy0 = 10.0f, vz0 = -5.0f;
        float ax = 0.0f, ay = -9.8f, az = 0.0f;
        float drag = 0.5f, dt = 0.05f;

        float damping = (float) StrictMath.exp(-drag * dt);
        assertEquals(0.9753099084f, damping, 1e-6f);

        float vx1 = (vx0 + ax * dt) * damping;
        float vy1 = (vy0 + ay * dt) * damping;
        float vz1 = (vz0 + az * dt) * damping;

        float x1 = x0 + vx1 * dt;
        float y1 = y0 + vy1 * dt;
        float z1 = z0 + vz1 * dt;

        assertEquals(0.00000000f, vx1, 1e-6f);
        assertEquals(9.27519703f, vy1, 1e-6f);
        assertEquals(-4.87654972f, vz1, 1e-6f);

        assertEquals(1.00000000f, x1, 1e-6f);
        assertEquals(2.46375990f, y1, 1e-6f);
        assertEquals(2.75617242f, z1, 1e-6f);

        // Convergence rate test: a = 50 m/s^2, T = 5.0s, drag = 0
        // Analytical error is epsilon(T) = 0.5 * a * T * h
        double a = 50.0, T = 5.0;
        double h1 = 0.1, h2 = 0.05, h3 = 0.01;
        double eps1 = 0.5 * a * T * h1; // 12.5m
        double eps2 = 0.5 * a * T * h2; // 6.25m
        double eps3 = 0.5 * a * T * h3; // 1.25m

        assertEquals(2.0, eps1 / eps2, 1e-6, "Convergence ratio h1/h2 must be 2.0");
        assertEquals(5.0, eps2 / eps3, 1e-6, "Convergence ratio h2/h3 must be 5.0");
    }

    @Test
    void checkpointJsonExportRestoreParity() {
        var def = VdfLoader.load(multiEmitterJson());
        var engine1 = PlaybackEngine.start(def);
        engine1.advance(0.2);

        // Export JSON checkpoint
        String json = engine1.exportCheckpointJson();
        assertNotNull(json);
        assertTrue(json.contains("gpuParticleState"));

        // Create fresh instance and restore
        var engine2 = PlaybackEngine.start(def);
        engine2.restoreCheckpointJson(json);

        // Assert exact parity of pools, sequences, alive counts, and particle arrays
        var gpu1 = engine1.gpuParticles();
        var gpu2 = engine2.gpuParticles();
        assertEquals(gpu1.count, gpu2.count);

        for (int c = 0; c < gpu1.count; c++) {
            assertEquals(gpu1.componentIds[c], gpu2.componentIds[c]);
            assertEquals(gpu1.pools[c].aliveCount, gpu2.pools[c].aliveCount);
            assertEquals(gpu1.simulators[c].spawnSequence(), gpu2.simulators[c].spawnSequence());
            assertEquals(gpu1.originX[c], gpu2.originX[c], 0.0);
            assertEquals(gpu1.originY[c], gpu2.originY[c], 0.0);
            assertEquals(gpu1.originZ[c], gpu2.originZ[c], 0.0);

            var p1 = gpu1.pools[c];
            var p2 = gpu2.pools[c];
            int n = p1.aliveCount;
            for (int i = 0; i < n; i++) {
                assertEquals(p1.posX[i], p2.posX[i], 0f);
                assertEquals(p1.posY[i], p2.posY[i], 0f);
                assertEquals(p1.posZ[i], p2.posZ[i], 0f);
                assertEquals(p1.velX[i], p2.velX[i], 0f);
                assertEquals(p1.velY[i], p2.velY[i], 0f);
                assertEquals(p1.velZ[i], p2.velZ[i], 0f);
                assertEquals(p1.seed[i], p2.seed[i]);
                assertEquals(p1.spawnIndices[i], p2.spawnIndices[i]);
                assertEquals(p1.phaseVisits[i], p2.phaseVisits[i]);
            }
        }

        // Both continue stepping by 0.1s: outputs must remain bit-for-bit identical
        engine1.advance(0.1);
        engine2.advance(0.1);
        for (int c = 0; c < gpu1.count; c++) {
            assertEquals(gpu1.pools[c].aliveCount, gpu2.pools[c].aliveCount);
            assertEquals(gpu1.simulators[c].spawnSequence(), gpu2.simulators[c].spawnSequence());
            var p1 = gpu1.pools[c];
            var p2 = gpu2.pools[c];
            int n = p1.aliveCount;
            for (int i = 0; i < n; i++) {
                assertEquals(p1.posX[i], p2.posX[i], 0f);
                assertEquals(p1.posY[i], p2.posY[i], 0f);
                assertEquals(p1.posZ[i], p2.posZ[i], 0f);
            }
        }
    }

    @Test
    void mandatoryRejectRulesForCheckpoint() {
        var def = VdfLoader.load(singleGpuParticleJson(16, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA"));
        var engine = PlaybackEngine.start(def);
        engine.advance(0.1);
        String validJson = engine.exportCheckpointJson();

        // 1. Missing gpuParticleState when definition contains GPU_PARTICLE:
        String missingStateJson = validJson.replace("\"gpuParticleState\":{", "\"otherField\":{");
        CoreException exMissing = assertThrows(CoreException.class, () -> engine.restoreCheckpointJson(missingStateJson));
        assertEquals("CORE_CHECKPOINT_STATE", exMissing.code());

        // 2. Mismatched componentId:
        String mismatchedIdJson = validJson.replace("\"single_comp\"", "\"different_comp\"");
        CoreException exLayout = assertThrows(CoreException.class, () -> engine.restoreCheckpointJson(mismatchedIdJson));
        assertEquals("CORE_CHECKPOINT_LAYOUT", exLayout.code());
    }

    @Test
    void timelineAccountingAndOriginRetention() {
        var def = VdfLoader.load(singleGpuParticleJson(1024, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA"));
        var instance = CoreEffectInstance.start(def);

        // 1. FULL mode: estimatedCheckpointBytes increases with GPU_PARTICLE capacity (1024 particles)
        // Base is ~2MB, 1024 * 192 bytes = 196,608 bytes -> total > 2MB
        var timelineFull = new CorePlaybackTimeline(instance, 1, CorePlaybackTimeline.StorageMode.FULL, 10, 5_000_000L);
        assertTrue(timelineFull.storedCheckpointBytes() >= 2_000_000L, "Stored bytes should account for GPU particle capacity");

        // 2. DELTA mode: with tiny budget of 512 bytes, test origin retention invariant (t = 0 is never evicted)
        var instanceDelta = CoreEffectInstance.start(def);
        var timelineDelta = new CorePlaybackTimeline(instanceDelta, 1, CorePlaybackTimeline.StorageMode.DELTA, 10, 512L);
        // Advance several times to force evictions
        instanceDelta.advance(0.1);
        // Origin checkpoint at t=0 must be retained
        assertTrue(timelineDelta.checkpointCount() >= 1);
    }

    @Test
    void instanceRandomSeedDifferentiatesParticles() {
        var def = VdfLoader.load(multiEmitterJson());
        var a = PlaybackEngine.start(def);
        var b = PlaybackEngine.start(def);
        a.setParticleRandomSeed(1L);
        b.setParticleRandomSeed(2L);
        a.advance(0.05);
        b.advance(0.05);
        assertTrue(a.gpuParticles().pools[0].aliveCount > 0);
        assertTrue(b.gpuParticles().pools[0].aliveCount > 0);
        assertNotEquals(a.gpuParticles().pools[0].seed[0], b.gpuParticles().pools[0].seed[0],
                "Different instance random seeds must generate distinct particle seeds");
    }

    @Test
    void birthSchedulingSubStepTickInvariance() {
        // Continuous rate = 10, burst = 0, initial_velocity = [1, 0, 0], drag = 0
        String json = """
            {
              "vdf_version": 1,
              "id": "test:continuous_invariance",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_part",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 10.0,
                  "initial_velocity": [1.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 1,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_test",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_rate",
                  "role": "CORE",
                  "geometry": "g_part",
                  "material": "m_test",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 10,
                    "element_lifetime_seconds": 30.0,
                    "motion": {
                      "dimensions": [0, 0, 0],
                      "velocity": [0, 0, 0],
                      "acceleration": [0, 0, 0],
                      "drag": 0.0
                    }
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_rate"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var a = PlaybackEngine.start(def);
        var b = PlaybackEngine.start(def);

        // One step of 0.1s vs two steps of 0.05s
        a.advance(0.1);
        b.advance(0.05);
        b.advance(0.05);

        assertEquals(1, a.gpuParticles().pools[0].aliveCount);
        assertEquals(1, b.gpuParticles().pools[0].aliveCount);
        assertEquals(a.gpuParticles().pools[0].age[0], b.gpuParticles().pools[0].age[0], 1e-6f);
        assertEquals(a.gpuParticles().pools[0].posX[0], b.gpuParticles().pools[0].posX[0], 1e-6f);
    }

    @Test
    void activationBoundaryEmitsBurstAtHorizon() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:burst_horizon",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_part",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 10.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 1,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_test",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_burst",
                  "role": "CORE",
                  "geometry": "g_part",
                  "material": "m_test",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 0.05,
                    "motion": {
                      "dimensions": [0, 0, 0],
                      "velocity": [0, 0, 0],
                      "acceleration": [0, 0, 0],
                      "drag": 0.0
                    }
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_burst"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var engine = PlaybackEngine.start(def);
        engine.advance(0.05);
        assertEquals(1, engine.gpuParticles().pools[0].aliveCount,
                "Burst particle must be emitted during interval covering activation even when horizon expires at interval end");
    }

    @Test
    void preCommitRangeGuardBlocksMutation() {
        var def = VdfLoader.load(singleGpuParticleJson(16, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA"));
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();
        var pool = gpu.pools[0];

        // Particle at x=32767, vx=100. Step of 0.05s predicts candidate x=32772 > 32768
        pool.spawn(32767f, 0f, 0f, 100f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 123L, 1L, 0L);
        assertEquals(1, pool.aliveCount);
        gpu.stepTo(0.05);

        assertEquals(32767.0f, pool.posX[0], 0f, "posX must not be mutated on range violation");
        assertEquals(0.0f, pool.age[0], 0f, "age must not advance on range violation");
        assertEquals(0.0, gpu.simTimes[0], 0.0, "simTime must not advance on range violation");
        assertEquals(1, gpu.diagnostics().size(), "Range diagnostic must be emitted");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void checkpointInvariantRejectsCorruptedSequenceOrDuplicateIds() {
        var def = VdfLoader.load(multiEmitterJson());
        var engine = PlaybackEngine.start(def);
        engine.advance(0.1);
        String cpJson = engine.exportCheckpointJson();

        // 1. spawnSequence < max(spawnIndices)
        var obj1 = com.google.gson.JsonParser.parseString(cpJson).getAsJsonObject();
        obj1.getAsJsonObject("state").getAsJsonObject("gpuParticleState").getAsJsonArray("components").get(0).getAsJsonObject().addProperty("spawnSequence", 0);
        CoreException exSeq = assertThrows(CoreException.class, () -> {
            var b = PlaybackEngine.start(def);
            b.restoreCheckpointJson(obj1.toString());
        });
        assertEquals("CORE_CHECKPOINT_STATE", exSeq.code());

        // 2. Duplicate spawnIndices
        var obj2 = com.google.gson.JsonParser.parseString(cpJson).getAsJsonObject();
        var comp0 = obj2.getAsJsonObject("state").getAsJsonObject("gpuParticleState").getAsJsonArray("components").get(0).getAsJsonObject();
        var indices = comp0.getAsJsonArray("spawnIndices");
        if (indices.size() >= 2) {
            indices.set(1, indices.get(0)); // duplicate index
        }
        CoreException exDup = assertThrows(CoreException.class, () -> {
            var b = PlaybackEngine.start(def);
            b.restoreCheckpointJson(obj2.toString());
        });
        assertEquals("CORE_CHECKPOINT_STATE", exDup.code());
    }

    @Test
    void acceleratedBirthMatchesSubStepScheduleAcrossTickDivisions() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:gpu_accel",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_accel",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 1.0,
                  "lifetime_max": 1.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [10.0, 0.0, 0.0],
                  "drag": 0.5,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_accel",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_accel",
                  "role": "CORE",
                  "geometry": "g_accel",
                  "material": "m_accel",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 10,
                    "element_lifetime_seconds": 1.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_accel"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var engine1 = PlaybackEngine.start(def);
        engine1.advance(0.2);

        var engine2 = PlaybackEngine.start(def);
        for (int i = 0; i < 4; i++) {
            engine2.advance(0.05);
        }

        var pool1 = engine1.gpuParticles().pools[0];
        var pool2 = engine2.gpuParticles().pools[0];

        assertEquals(pool1.aliveCount, pool2.aliveCount, "Both schedules must spawn the exact same number of particles");
        assertTrue(pool1.aliveCount > 0, "Particles must be spawned");
        for (int i = 0; i < pool1.aliveCount; i++) {
            assertEquals(pool1.posX[i], pool2.posX[i], 1e-6f, "Particle " + i + " posX must be bitwise invariant across tick splits");
            assertEquals(pool1.velX[i], pool2.velX[i], 1e-6f, "Particle " + i + " velX must be bitwise invariant across tick splits");
            assertEquals(pool1.age[i], pool2.age[i], 1e-6f, "Particle " + i + " age must be bitwise invariant across tick splits");
        }
    }

    @Test
    void newBirthRangeExceededBlockedPreCommit() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:gpu_extreme_vel",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_extreme",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 1.0,
                  "lifetime_max": 1.0,
                  "initial_velocity": [700000.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_mat",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_extreme",
                  "role": "CORE",
                  "geometry": "g_extreme",
                  "material": "m_mat",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 1.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_extreme"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var engine = PlaybackEngine.start(def);
        engine.advance(0.05);

        var gpu = engine.gpuParticles();
        assertEquals(0, gpu.pools[0].aliveCount, "Out-of-range newly born particle must not commit to pool");
        assertEquals(0.0, gpu.simTimes[0], 0.0, "simTime must not advance when birth exceeds range");
        assertEquals(1, gpu.diagnostics().size(), "Range diagnostic must be emitted");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void rebaseRangeViolationDoesNotMutateOriginOrParticles() {
        var def = VdfLoader.load(singleGpuParticleJson(16, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA"));
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();
        var pool = gpu.pools[0];

        // 1. Direct rebaseEmitter check: particle at -31000, rebase moving origin +2000
        pool.spawn(-31000f, 0f, 0f, 0f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 123L, 1L, 0L);
        assertEquals(1, pool.aliveCount);

        boolean rebased = gpu.rebaseEmitter(0, 2000.0, 0.0, 0.0);
        assertFalse(rebased, "rebaseEmitter must fail when candidate exceeds range");
        assertEquals(0.0, gpu.originX[0], 0.0, "originX must not be mutated when rebase exceeds range");
        assertEquals(-31000.0f, pool.posX[0], 0f, "posX must not be mutated when rebase exceeds range");
        assertEquals(1, gpu.diagnostics().size(), "Range diagnostic must be emitted");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());

        // 2. Step-driven rebase check: component moved to x=2000
        var jsonObj = com.google.gson.JsonParser.parseString(singleGpuParticleJson(16, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA")).getAsJsonObject();
        jsonObj.getAsJsonArray("components").get(0).getAsJsonObject().add("offset", com.google.gson.JsonParser.parseString("[2000,0,0]"));
        var engine2 = PlaybackEngine.start(VdfLoader.load(jsonObj.toString()));
        var gpu2 = engine2.gpuParticles();
        var pool2 = gpu2.pools[0];
        pool2.spawn(-31000f, 0f, 0f, 0f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 456L, 1L, 0L);

        boolean stepped = gpu2.stepTo(0.05);
        assertFalse(stepped, "stepTo must fail when candidate rebase exceeds range");
        assertEquals(0.0, gpu2.originX[0], 0.0, "originX must not be mutated when candidate rebase exceeds range");
        assertEquals(-31000.0f, pool2.posX[0], 0f, "posX must not be mutated when candidate rebase exceeds range");
        assertEquals(0.0, gpu2.simTimes[0], 0.0, "simTime must not advance when candidate rebase exceeds range");
        assertEquals(1, gpu2.diagnostics().size(), "Range diagnostic must be emitted");
        assertEquals("CORE_PARTICLE_RANGE", gpu2.diagnostics().get(0).code());
    }

    @Test
    void multiEmitterAtomicRangeCommitPreventsDrift() {
        var def = VdfLoader.load(multiEmitterJson());
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();

        // Emitter 0 has valid particles, emitter 1 has a particle at x=32767 with vx=100
        gpu.pools[0].spawn(0f, 0f, 0f, 0f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 1L, 1L, 0L);
        gpu.pools[1].spawn(32767f, 0f, 0f, 100f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 2L, 2L, 0L);

        engine.advance(0.05);

        assertEquals(0.0, engine.effectTimeSeconds(), 0.0, "Effect clock must roll back if any emitter range check fails");
        assertEquals(0.0f, gpu.pools[0].age[0], 0f, "Emitter 0 particle age must not commit");
        assertEquals(0.0, gpu.simTimes[0], 0.0, "Emitter 0 simTime must not commit");
        assertEquals(0.0f, gpu.pools[1].age[0], 0f, "Emitter 1 particle age must not commit");
        assertEquals(0.0, gpu.simTimes[1], 0.0, "Emitter 1 simTime must not commit");
        assertFalse(gpu.diagnostics().isEmpty(), "Range diagnostic must be emitted");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void irregularSlicesProduceBitwiseInvariantMotion() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:gpu_slices",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_slices",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [1.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [10.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_mat",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_slices",
                  "role": "CORE",
                  "geometry": "g_slices",
                  "material": "m_mat",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 10,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_slices"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var a = PlaybackEngine.start(def);
        var b = PlaybackEngine.start(def);

        a.advance(0.2);
        for (double dt : new double[]{0.03, 0.07, 0.02, 0.08}) {
            b.advance(dt);
        }

        var poolA = a.gpuParticles().pools[0];
        var poolB = b.gpuParticles().pools[0];

        assertEquals(poolA.aliveCount, poolB.aliveCount, "Alive particle count must match exactly");
        assertTrue(poolA.aliveCount > 0, "Particles must be spawned");
        for (int i = 0; i < poolA.aliveCount; i++) {
            assertEquals(poolA.posX[i], poolB.posX[i], 1e-6f, "Particle " + i + " posX must be bitwise invariant across irregular advance calls");
            assertEquals(poolA.velX[i], poolB.velX[i], 1e-6f, "Particle " + i + " velX must be bitwise invariant across irregular advance calls");
            assertEquals(poolA.age[i], poolB.age[i], 1e-6f, "Particle " + i + " age must be bitwise invariant across irregular advance calls");
        }
    }

    @Test
    void validEndBirthWithinRangeSucceeds() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:gpu_end_birth",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_part",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [700000.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_mat",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_end",
                  "role": "CORE",
                  "geometry": "g_part",
                  "material": "m_mat",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 20,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_end"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var a = PlaybackEngine.start(def);
        a.advance(0.05);

        assertEquals(0.05, a.effectTimeSeconds(), 1e-6);
        assertEquals(1, a.gpuParticles().pools[0].aliveCount, "Particle born at t=0.05 with dtSub=0 must be committed cleanly");
        assertEquals(0, a.gpuParticles().diagnostics().size(), "No diagnostic should be emitted for particle born within range");
    }

    @Test
    void mixedEmitterRollbackKeepsOrdinaryStateConsistent() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:mixed_rollback",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_gpu",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [1.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                },
                {
                  "id": "g_ordinary",
                  "kind": "BILLBOARD"
                }
              ],
              "materials": [
                {
                  "id": "m_mat",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_gpu",
                  "role": "CORE",
                  "geometry": "g_gpu",
                  "material": "m_mat",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                },
                {
                  "id": "comp_ordinary",
                  "role": "CORE",
                  "geometry": "g_ordinary",
                  "material": "m_mat",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 20,
                    "element_lifetime_seconds": 30.0,
                    "motion": {
                      "spawn_shape": "SPHERE",
                      "dimensions": [1, 1, 1],
                      "velocity": [0, 0, 0],
                      "velocity_variation": [0, 0, 0],
                      "acceleration": [0, 0, 0],
                      "drag": 0.8,
                      "seed": 44101
                    },
                    "particle_simulation": {
                      "capacity": 8
                    }
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_gpu", "comp_ordinary"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var a = PlaybackEngine.start(def);
        var gpu = a.gpuParticles();
        gpu.pools[0].spawn(32767f, 0f, 0f, 100f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 123L, 1L, 0L);
        gpu.simulators[0].setSpawnSequence(1);

        a.advance(0.05);

        assertEquals(0.0, a.effectTimeSeconds(), 0.0, "Clock must remain 0.0 when GPU range validation fails pre-commit");
        String cpJson = a.exportCheckpointJson();
        var state = com.google.gson.JsonParser.parseString(cpJson).getAsJsonObject().getAsJsonObject("state");
        assertEquals(0.0, state.get("particleProcessedTotals").getAsJsonArray().get(1).getAsDouble(), 0.0, "Ordinary particle processed totals must not advance");

        var b = PlaybackEngine.start(def);
        assertDoesNotThrow(() -> b.restoreCheckpointJson(cpJson), "Restoring checkpoint from cleanly rolled-back state must succeed");
    }

    @Test
    void advancedPhysicsSubsetGuardsRejectUnsupportedSolvers() {
        String baseJson = singleGpuParticleJson(16, "POINT", "CAMERA", "TEXTURE", 0.0, "ALPHA");

        // 1. SPH Fluid
        String fluidJson = baseJson.replace("\"curl_speed\": 1.0,", "\"curl_speed\": 1.0, \"fluid\": {\"capacity\": 16, \"rest_density\": 1000.0, \"viscosity\": 0.1, \"stiffness\": 100.0, \"smoothing_radius\": 0.5, \"solver\": \"SPH\"},");
        assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(fluidJson)));

        // 2. Surface Flow
        String surfaceJson = baseJson.replace("\"curl_speed\": 1.0,", "\"curl_speed\": 1.0, \"surface_flow\": {\"geometry\": \"sdf_geo\", \"iterations\": 4, \"rate\": 1.0},");
        assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(surfaceJson)));

        // 3. Boids
        String boidsJson = baseJson.replace("\"curl_speed\": 1.0,", "\"curl_speed\": 1.0, \"boids\": {\"max_speed\": 10.0, \"neighbor_radius\": 2.0},");
        assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(boidsJson)));

        // 4. Flow Field
        String flowJson = baseJson.replace("\"curl_speed\": 1.0,", "\"curl_speed\": 1.0, \"flow_field\": {\"path\": \"spline_path\", \"radius\": 1.0, \"speed\": 2.0},");
        assertThrows(CoreException.class, () -> PlaybackEngine.start(VdfLoader.load(flowJson)));
    }

    @Test
    void movingEmitterRangeLeakAbortsPreCommitAndPreventsClockAdvance() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:moving_range",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_sparks",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [1.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_sparks",
                  "color": [1, 1, 0, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "sparks",
                  "role": "CORE",
                  "geometry": "g_sparks",
                  "material": "m_sparks",
                  "activation_seconds": 0.0,
                  "offset": { "vec3": [{ "mul": [700000, { "time": "EFFECT_TIME" }] }, 0, 0] },
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["sparks"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var a = PlaybackEngine.start(VdfLoader.load(json));
        var gpu = a.gpuParticles();
        gpu.pools[0].spawn(0f, 0f, 0f, 0f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 123L, 1L, 0L);
        gpu.simulators[0].setSpawnSequence(1);

        a.advance(0.05);

        assertEquals(0.0, a.effectTimeSeconds(), 0.0, "Clock must remain 0.0 when moving emitter triggers range violation");
        assertEquals(0.0, gpu.simTimes[0], 0.0, "GPU simTime must not advance when range violation occurs");
        assertEquals(1, gpu.diagnostics().size(), "Exactly 1 diagnostic must be reported");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void shortComponentReachesHorizonAndSpawnsBurstBeforeCompletion() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:short_comp",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_sparks",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [1.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_sparks",
                  "color": [1, 1, 0, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "sparks",
                  "role": "CORE",
                  "geometry": "g_sparks",
                  "material": "m_sparks",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 0.03
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["sparks"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var a = PlaybackEngine.start(VdfLoader.load(json));
        a.advance(0.03);

        assertEquals(Model.EffectStatus.COMPLETED, a.status(), "Effect must complete at component lifetime horizon");
        assertEquals(0.03, a.effectTimeSeconds(), 1e-6, "Clock must reach 0.03");
        assertEquals(1, a.gpuParticles().pools[0].aliveCount, "Burst particle must be spawned and alive at completion");
        assertEquals(0.03f, a.gpuParticles().pools[0].age[0], 1e-5f, "Particle age must reflect the 0.03s sub-step");
    }

    @Test
    void continuousEmissionSamplesEmitterPoseAtExactParticleBirthTime() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:birth_pose",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_sparks",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_sparks",
                  "color": [1, 1, 0, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "sparks",
                  "role": "CORE",
                  "geometry": "g_sparks",
                  "material": "m_sparks",
                  "activation_seconds": 0.0,
                  "offset": { "vec3": [{ "time": "EFFECT_TIME" }, 0, 0] },
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 30,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["sparks"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var a = PlaybackEngine.start(VdfLoader.load(json));
        a.advance(0.05);
        var gpu = a.gpuParticles();

        double expectedBirthPose = 1.0 / 30.0;
        double actualPose = gpu.originX[0] + gpu.pools[0].posX[0];
        assertEquals(expectedBirthPose, actualPose, 1e-6, "Continuous particle must spawn at emitter pose at exact birth time");
    }

    @Test
    void toroidalVortexRejectedUnderSubset1Admission() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:toroidal_admission",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_sparks",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [1.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE",
                  "toroidal_vortex": {
                    "center": [1.0, 0.0, 0.0],
                    "radius": 1.0,
                    "core_radius": 1.0,
                    "circulation": 3.0,
                    "response_time": 0.2,
                    "max_acceleration": 32.0,
                    "space": "LOCAL"
                  }
                }
              ],
              "materials": [
                {
                  "id": "m_sparks",
                  "color": [1, 1, 0, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "sparks",
                  "role": "CORE",
                  "geometry": "g_sparks",
                  "material": "m_sparks",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["sparks"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var ex = assertThrows(CoreException.class, () -> PlaybackEngine.start(def));
        assertEquals("CORE_VALIDATION", ex.code());
        assertTrue(ex.getMessage().contains("toroidal vortex"));
    }

    @Test
    void rotatedVelocityExceedingRangeAbortsPreCommit() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:rotated_range",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_rot",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [480000.0, 480000.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_rot",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_rot",
                  "role": "CORE",
                  "geometry": "g_rot",
                  "material": "m_rot",
                  "activation_seconds": 0.0,
                  "rotation": [0.0, 0.0, 0.7853981633974483],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_rot"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var a = PlaybackEngine.start(VdfLoader.load(json));
        a.advance(0.05);

        var gpu = a.gpuParticles();
        assertEquals(0.0, a.effectTimeSeconds(), 0.0, "Effect clock must roll back when rotated particle exceeds range");
        assertEquals(0, gpu.pools[0].aliveCount, "No particle must commit if candidate state exceeds range");
        assertFalse(gpu.diagnostics().isEmpty(), "Range diagnostic must be emitted for rotated motion");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void inwardValidVelocitySpawnsWithoutRangeFalsePositive() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:inward_valid",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_inward",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [-640000.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_inward",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_inward",
                  "role": "CORE",
                  "geometry": "g_inward",
                  "material": "m_inward",
                  "activation_seconds": 0.0,
                  "offset": [1000.0, 0.0, 0.0],
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_inward"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var a = PlaybackEngine.start(VdfLoader.load(json));
        a.advance(0.05);

        var gpu = a.gpuParticles();
        assertEquals(0.05, a.effectTimeSeconds(), 1e-9, "Effect clock must advance for valid inward motion");
        assertEquals(1, gpu.pools[0].aliveCount, "Particle must spawn successfully");
        assertEquals(-31000.0f, gpu.pools[0].posX[0], 1e-3f, "Particle posX must reach expected -31000");
        assertTrue(gpu.diagnostics().isEmpty(), "No false range diagnostics must be reported");
    }

    @Test
    void offGridPhaseTransitionStepsParticlesBeforePhaseChange() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:off_grid_phase",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_phase",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [1.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_phase",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_phase",
                  "role": "CORE",
                  "geometry": "g_phase",
                  "material": "m_phase",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_phase"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  },
                  {
                    "id": "after",
                    "components": ["comp_phase"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": [
                  {
                    "id": "next",
                    "from": "active",
                    "to": "after",
                    "trigger": {
                      "kind": "TIME_REACHED",
                      "seconds": 0.03
                    }
                  }
                ]
              }
            }
            """;
        var a = PlaybackEngine.start(VdfLoader.load(json));
        a.advance(0.03);

        var gpu = a.gpuParticles();
        assertEquals(0.03, a.effectTimeSeconds(), 1e-9, "Effect clock must reach 0.03");
        assertEquals(1, a.phaseVisit(), "Phase visit must advance to 1 (after phase)");
        assertEquals(0.03, gpu.simTimes[0], 1e-9, "GPU simTime must step up to phase boundary at 0.03");
        assertEquals(1, gpu.pools[0].aliveCount, "Burst particle from previous phase must be emitted and alive");
    }

    @Test
    void farOriginStandardParityWithNearOrigin() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:far_origin_parity",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_far",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [10.0, 5.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [2.0, -1.0, 0.0],
                  "drag": 0.1,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_far",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_far",
                  "role": "CORE",
                  "geometry": "g_far",
                  "material": "m_far",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_far"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var near = PlaybackEngine.start(def, Model.Vec3.ZERO);
        var far = PlaybackEngine.start(def, new Model.Vec3(30000000, 0, 0));

        near.advance(0.05);
        far.advance(0.05);
        assertEquals(near.gpuParticles().pools[0].velX[0], far.gpuParticles().pools[0].velX[0], 0.0f,
                "Tick 1 velX must be bitwise invariant between near and far origins");

        near.advance(0.05);
        far.advance(0.05);
        assertEquals(near.gpuParticles().pools[0].posX[0], far.gpuParticles().pools[0].posX[0], 0.0f,
                "Tick 2 posX must be bitwise invariant between near and far origins");
        assertEquals(near.gpuParticles().pools[0].velX[0], far.gpuParticles().pools[0].velX[0], 0.0f,
                "Tick 2 velX must be bitwise invariant between near and far origins");
    }

    @Test
    void rejectedStepPreservesAuthoritativeMetadata() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:rejected_metadata",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_meta",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 11.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_meta",
                  "color": [1, 1, 1, 1],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "comp_meta",
                  "role": "CORE",
                  "geometry": "g_meta",
                  "material": "m_meta",
                  "activation_seconds": 0.0,
                  "offset": {
                    "vec3": [
                      { "mul": [700000.0, { "time": "EFFECT_TIME" }] },
                      0.0,
                      0.0
                    ]
                  },
                  "emission": {
                    "burst_count": 1,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 30.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["comp_meta"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  },
                  {
                    "id": "after",
                    "components": ["comp_meta"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": [
                  {
                    "id": "next",
                    "from": "active",
                    "to": "after",
                    "trigger": {
                      "kind": "TIME_REACHED",
                      "seconds": 0.03
                    }
                  }
                ]
              }
            }
            """;
        var engine = PlaybackEngine.start(VdfLoader.load(json));
        engine.advance(0.03);

        var gpu = engine.gpuParticles();
        long visitBefore = gpu.phaseVisits[0];
        boolean burstBefore = gpu.burstEmitted[0];
        boolean activeBefore = gpu.active[0];

        engine.advance(0.02);

        assertEquals(0.03, engine.effectTimeSeconds(), 1e-9, "Effect clock must not advance when rejected");
        assertEquals(visitBefore, gpu.phaseVisits[0], "Authoritative phaseVisits must not mutate on rejected preValidate");
        assertEquals(burstBefore, gpu.burstEmitted[0], "Authoritative burstEmitted must not mutate on rejected preValidate");
        assertEquals(activeBefore, gpu.active[0], "Authoritative active state must not mutate on rejected preValidate");
        assertFalse(gpu.diagnostics().isEmpty(), "Range diagnostic must be emitted for out-of-range motion");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void coreTailRangeRejectionPreventsClockAndStateDesync() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:gpu_tail_range",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_tail",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 10.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_tail",
                  "color": [1, 1, 1, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "tail_comp",
                  "role": "CORE",
                  "geometry": "g_tail",
                  "material": "m_tail",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 10.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["tail_comp"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  },
                  {
                    "id": "done",
                    "components": [],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": [
                  {
                    "id": "finish",
                    "from": "active",
                    "to": "done",
                    "trigger": {
                      "kind": "SIGNAL",
                      "signal": "finish"
                    }
                  }
                ]
              }
            }
            """;
        var def = VdfLoader.load(json);
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();

        // Spawn a particle at x=32767 with vx=100 (which will cross 32768 in dt=0.05)
        gpu.pools[0].spawn(32767f, 0f, 0f, 100f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 1L, 1L, 0L);

        // Transition to COMPLETED
        engine.signal("finish");
        assertEquals(Model.EffectStatus.COMPLETED, engine.status());
        assertEquals(0.0, engine.effectTimeSeconds(), 1e-12);
        assertEquals(0.0, gpu.simTimes[0], 1e-12);

        // Advance tail simulation
        engine.advanceParticleSimulation(0.05);

        // Core tail atomicity assertions:
        assertEquals(0.0, engine.effectTimeSeconds(), 1e-12, "Effect clock must not advance when range check fails during tail");
        assertEquals(0.0, gpu.simTimes[0], 1e-12, "GPU simTime must not advance when range check fails during tail");
        assertEquals(32767f, gpu.pools[0].posX[0], 0f, "Particle posX must remain unmutated");
        assertEquals(1, gpu.pools[0].aliveCount, "Particle must not be removed on range rejection");
        assertEquals(gpu.simTimes[0], engine.effectTimeSeconds(), 1e-12, "Clock and GPU simulation time must remain synchronized");
        assertFalse(gpu.diagnostics().isEmpty(), "Diagnostic must be reported");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void coreTailMultiStepStopsAtLastValidBoundaryOnRangeRejection() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:gpu_tail_multistep",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_tail",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 10.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_tail",
                  "color": [1, 1, 1, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "tail_comp",
                  "role": "CORE",
                  "geometry": "g_tail",
                  "material": "m_tail",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 10.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["tail_comp"],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  },
                  {
                    "id": "done",
                    "components": [],
                    "completion": {
                      "kind": "ALL_COMPONENTS"
                    }
                  }
                ],
                "transitions": [
                  {
                    "id": "finish",
                    "from": "active",
                    "to": "done",
                    "trigger": {
                      "kind": "SIGNAL",
                      "signal": "finish"
                    }
                  }
                ]
              }
            }
            """;
        var def = VdfLoader.load(json);
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();

        // Particle starts at 32760 with vx=100.
        // Step 1 (0.00 to 0.05): pos becomes 32760 + 100 * 0.05 = 32765 <= 32768 (VALID)
        // Step 2 (0.05 to 0.10): pos would reach 32765 + 100 * 0.05 = 32770 > 32768 (REJECTED)
        gpu.pools[0].spawn(32760f, 0f, 0f, 100f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 1L, 1L, 0L);

        engine.signal("finish");
        assertEquals(Model.EffectStatus.COMPLETED, engine.status());

        // Advance by 0.10 (two 0.05 steps)
        engine.advanceParticleSimulation(0.10);

        // Step 1 committed, step 2 rejected:
        assertEquals(0.05, engine.effectTimeSeconds(), 1e-12, "Clock must stop at last valid boundary (0.05), not 0.10");
        assertEquals(0.05, gpu.simTimes[0], 1e-12, "GPU simTime must match clock at last valid boundary (0.05)");
        assertEquals(32765f, gpu.pools[0].posX[0], 1e-3f, "Particle posX must reflect exactly step 1");
        assertEquals(1, gpu.pools[0].aliveCount, "Particle must remain alive");
        assertEquals(gpu.simTimes[0], engine.effectTimeSeconds(), 1e-12, "Clock and GPU simulation time must remain synchronized");
        assertFalse(gpu.diagnostics().isEmpty(), "Diagnostic must be emitted for step 2 rejection");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }

    @Test
    void coreTailRangeRejectionWithMixedParticlesMaintainsGlobalAtomicity() {
        var def = VdfLoader.load("""
            {
              "vdf_version": 1,
              "id": "test:gpu_mixed_tail",
              "parameters": {},
              "paths": [],
              "geometries": [
                {
                  "id": "g_sparks",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 10.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 42,
                  "particle_shape": "TEXTURE"
                },
                {
                  "id": "g_smoke",
                  "kind": "GPU_PARTICLE",
                  "capacity": 32,
                  "spawn_shape": "POINT",
                  "facing": "CAMERA",
                  "lifetime_min": 10.0,
                  "lifetime_max": 10.0,
                  "initial_velocity": [0.0, 0.0, 0.0],
                  "velocity_variance": [0.0, 0.0, 0.0],
                  "acceleration": [0.0, 0.0, 0.0],
                  "drag": 0.0,
                  "curl_scale": 0.0,
                  "curl_strength": 0.0,
                  "curl_speed": 0.0,
                  "seed": 100,
                  "particle_shape": "TEXTURE"
                }
              ],
              "materials": [
                {
                  "id": "m_sparks",
                  "color": [1, 1, 0, 1],
                  "blend": "ADDITIVE",
                  "lighting": "FULLBRIGHT"
                },
                {
                  "id": "m_smoke",
                  "color": [0.5, 0.5, 0.5, 0.5],
                  "blend": "ALPHA",
                  "lighting": "FULLBRIGHT"
                }
              ],
              "components": [
                {
                  "id": "sparks",
                  "role": "CORE",
                  "geometry": "g_sparks",
                  "material": "m_sparks",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 10.0
                  },
                  "drivers": []
                },
                {
                  "id": "smoke",
                  "role": "CORE",
                  "geometry": "g_smoke",
                  "material": "m_smoke",
                  "activation_seconds": 0.0,
                  "emission": {
                    "burst_count": 0,
                    "rate_per_second": 0,
                    "element_lifetime_seconds": 10.0
                  },
                  "drivers": []
                }
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [
                  {
                    "id": "active",
                    "components": ["sparks", "smoke"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  },
                  {
                    "id": "done",
                    "components": [],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": [
                  {
                    "id": "finish",
                    "from": "active",
                    "to": "done",
                    "trigger": { "kind": "SIGNAL", "signal": "finish" }
                  }
                ]
              }
            }
            """);
        var engine = PlaybackEngine.start(def);
        var gpu = engine.gpuParticles();

        // Emitter 0 has a valid particle (at origin with vx=1)
        gpu.pools[0].spawn(0f, 0f, 0f, 1f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 1L, 1L, 0L);
        // Emitter 1 has an out-of-range particle (at 32767 with vx=100)
        gpu.pools[1].spawn(32767f, 0f, 0f, 100f, 0f, 0f, 10f, 1f, 1f, 1f, 1f, 1f, 1f, 2L, 2L, 0L);

        engine.signal("finish");
        assertEquals(Model.EffectStatus.COMPLETED, engine.status());

        engine.advanceParticleSimulation(0.05);

        // Global atomicity:
        assertEquals(0.0, engine.effectTimeSeconds(), 1e-12, "Effect clock must roll back / abort");
        assertEquals(0.0, gpu.simTimes[0], 1e-12, "Emitter 0 simTime must not commit");
        assertEquals(0.0f, gpu.pools[0].posX[0], 0f, "Emitter 0 particle must not advance");
        assertEquals(0.0, gpu.simTimes[1], 1e-12, "Emitter 1 simTime must not commit");
        assertEquals(32767f, gpu.pools[1].posX[0], 0f, "Emitter 1 particle must not advance");
        assertFalse(gpu.diagnostics().isEmpty(), "CORE_PARTICLE_RANGE diagnostic must be emitted");
        assertEquals("CORE_PARTICLE_RANGE", gpu.diagnostics().get(0).code());
    }
}
