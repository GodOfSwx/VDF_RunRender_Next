package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class AerodynamicMotionFeedSyncTest {

    private static final String JSON_AERO_ANISOTROPIC = """
        {
          "vdf_version": 1,
          "id": "test:aero_anisotropic_feed",
          "default_parameters": {
            "sound_speed": 343.0,
            "wake_spacing": 1.0,
            "wake_teleport_threshold": 500.0
          },
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "geometries": [
            { "id": "sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8 }
          ],
          "paths": [
            {
              "id": "linear_z",
              "kind": "LINEAR",
              "start": [0, 0, 0],
              "end": [0, 0, 100]
            }
          ],
          "components": [
            {
              "id": "warhead",
              "role": "CORE",
              "geometry": "sphere",
              "material": "m",
              "path": "linear_z",
              "scale": [2.0, 3.0, 1.0],
              "drivers": [],
              "emission": {},
              "aerodynamics": {
                "enabled": true,
                "preset": "subtle_realistic"
              }
            }
          ],
          "composition": {
            "initial_phase": "p",
            "phases": [
              {
                "id": "p",
                "components": ["warhead"],
                "completion": { "kind": "ALL_COMPONENTS" }
              }
            ],
            "transitions": []
          }
        }
        """;

    @Test
    void testStraightTrajectorySynchronizesTransformAtSegment() {
        var def = VdfLoader.load(JSON_AERO_ANISOTROPIC);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);

        // Set anisotropic scale on warhead: sx=2.0, sy=3.0, sz=1.0
        // When flying along Z (0, 0, 1), Rb should be Rlocal * sqrt(2 * 3) = 1.0 * sqrt(6) = 2.4494897
        int boundRow = instance.findBoundOrHeadRow(instance.current);
        assertTrue(boundRow >= 0);
        instance.current.scaleX[boundRow] = 2.0;
        instance.current.scaleY[boundRow] = 3.0;
        instance.current.scaleZ[boundRow] = 1.0;

        instance.tick(0.05);

        assertNotNull(instance.boundGeometry);
        assertEquals(2.0, instance.boundGeometry.getScaleX(), 1e-6);
        assertEquals(3.0, instance.boundGeometry.getScaleY(), 1e-6);
        assertEquals(1.0, instance.boundGeometry.getScaleZ(), 1e-6);

        // Effective radius computed for Z motion must match sqrt(6)
        double rb = instance.boundGeometry.computeEffectiveRadius(0, 0, 1);
        assertEquals(Math.sqrt(6.0), rb, 1e-6, "Straight feed must synchronize anisotropic scale onto boundGeometry");
    }

    @Test
    void testAssembleBoundComponentBasisAppliesPlacementRoot() {
        var def = VdfLoader.load(JSON_AERO_ANISOTROPIC);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 102L);

        // Set 90 degree yaw in instance.pose.basis:
        // Right=[0, 0, -1], Up=[0, 1, 0], Forward=[1, 0, 0]
        instance.pose.basis[0] = 0.0; instance.pose.basis[1] = 0.0; instance.pose.basis[2] = -1.0;
        instance.pose.basis[3] = 0.0; instance.pose.basis[4] = 1.0; instance.pose.basis[5] = 0.0;
        instance.pose.basis[6] = 1.0; instance.pose.basis[7] = 0.0; instance.pose.basis[8] = 0.0;

        int boundRow = instance.findBoundOrHeadRow(instance.current);
        assertTrue(boundRow >= 0);

        double[] assembled = new double[9];
        instance.assembleBoundComponentBasis(instance.current, boundRow, 1.0f, assembled);

        // Forward vector in assembled basis should reflect the root pose rotation:
        assertEquals(1.0, assembled[6], 1e-6, "Forward X must be 1.0 after 90 degree root yaw");
        assertEquals(0.0, assembled[7], 1e-6, "Forward Y must be 0.0");
        assertEquals(0.0, assembled[8], 1e-6, "Forward Z must be 0.0");
    }

    @Test
    void testNoDoubleScaleInvariant() {
        var def = VdfLoader.load(JSON_AERO_ANISOTROPIC);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 103L);

        // Extracted local base radius must be 1.0 (unscaled sphere radius), NOT multiplied by scale
        assertEquals(1.0, instance.aerodynamicGeometry.baseRadius, 1e-6);
        assertEquals(1.0, instance.boundGeometry.getLocalBaseRadius(), 1e-6);

        // Tick once
        instance.tick(0.05);

        // LocalBaseRadius must remain unscaled 1.0
        assertEquals(1.0, instance.boundGeometry.getLocalBaseRadius(), 1e-6,
                "Local base radius must remain unscaled to prevent double-scaling");
    }

    @Test
    void testCurvedTrajectoryUpdatesTransformPerSubStep() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:curved_sync",
              "default_parameters": {
                "sound_speed": 343.0,
                "wake_spacing": 1.0,
                "wake_teleport_threshold": 500.0
              },
              "materials": [
                { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
              ],
              "geometries": [
                { "id": "sphere", "kind": "SPHERE", "radius": 0.5, "facets": 8 }
              ],
              "paths": [
                {
                  "id": "curve",
                  "kind": "CUBIC_BEZIER",
                  "segments": [
                    {
                      "p0": [0, 0, 0],
                      "p1": [0, 20, 10],
                      "p2": [20, 20, 20],
                      "p3": [20, 0, 30]
                    }
                  ]
                }
              ],
              "components": [
                {
                  "id": "missile",
                  "role": "CORE",
                  "geometry": "sphere",
                  "material": "m",
                  "path": "curve",
                  "drivers": [
                    {
                      "property": "transform.scale",
                      "clock": "PHASE_TIME",
                      "vec3_keys": [
                        { "time": 0.0, "value": [1.0, 1.0, 1.0] },
                        { "time": 1.0, "value": [3.0, 5.0, 1.0] }
                      ]
                    },
                    {
                      "property": "transform.rotation",
                      "clock": "PHASE_TIME",
                      "vec3_keys": [
                        { "time": 0.0, "value": [0.0, 0.0, 0.0] },
                        { "time": 1.0, "value": [0.0, 90.0, 0.0] }
                      ]
                    }
                  ],
                  "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
                  "aerodynamics": {
                    "enabled": true,
                    "preset": "heavy_kinetic"
                  }
                }
              ],
              "composition": {
                "initial_phase": "p",
                "phases": [
                  {
                    "id": "p",
                    "components": ["missile"],
                    "completion": { "kind": "ALL_COMPONENTS" }
                  }
                ],
                "transitions": []
              }
            }
            """;
        var def = VdfLoader.load(json);
        var instance = new VdfInstance(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 104L);

        // Advance simulation along the curve by 0.05s
        instance.tick(0.05);

        assertNotNull(instance.boundGeometry);
        // At t = 0.05s:
        // Scale X: 1.0 + 2.0 * 0.05 = 1.10
        // Scale Y: 1.0 + 4.0 * 0.05 = 1.20
        // Scale Z: 1.0
        assertEquals(1.10, instance.boundGeometry.getScaleX(), 1e-3, "Endpoint scaleX must strictly match t=0.05");
        assertEquals(1.20, instance.boundGeometry.getScaleY(), 1e-3, "Endpoint scaleY must strictly match t=0.05");
        assertEquals(1.0, instance.boundGeometry.getScaleZ(), 1e-3, "Endpoint scaleZ must strictly match t=0.05");

        // Verify assembled basis is an orthonormal 3D basis:
        double[] basis = new double[9];
        instance.boundGeometry.copyOrientationBasisInto(basis);
        double rightLen = Math.sqrt(basis[0]*basis[0] + basis[1]*basis[1] + basis[2]*basis[2]);
        double upLen = Math.sqrt(basis[3]*basis[3] + basis[4]*basis[4] + basis[5]*basis[5]);
        double fwdLen = Math.sqrt(basis[6]*basis[6] + basis[7]*basis[7] + basis[8]*basis[8]);
        assertEquals(1.0, rightLen, 1e-4, "Assembled basis right vector must be unit length");
        assertEquals(1.0, upLen, 1e-4, "Assembled basis up vector must be unit length");
        assertEquals(1.0, fwdLen, 1e-4, "Assembled basis forward vector must be unit length");
        assertEquals(0.0, basis[0]*basis[3] + basis[1]*basis[4] + basis[2]*basis[5], 1e-4, "Right . Up = 0");
        assertEquals(0.0, basis[0]*basis[6] + basis[1]*basis[7] + basis[2]*basis[8], 1e-4, "Right . Forward = 0");
        assertEquals(0.0, basis[3]*basis[6] + basis[4]*basis[7] + basis[5]*basis[8], 1e-4, "Up . Forward = 0");

        // Verify wake playback and coordinator received the motion segments
        assertNotNull(instance.wakePlayback);
        assertTrue(instance.wakePlayback.coordinator().getTimelineTime() > 0.0);
    }

    @Test
    void testLinearCollisionSamplesHitTransformAtHitDelta() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:linear_collision_hit_time",
              "parameters": {
                "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
                "sound_speed": {"default": 100.0, "min": 1.0, "max": 1000.0, "mutability": "RUNTIME"},
                "wake_spacing": {"default": 1.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
                "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"}
              },
              "paths": [
                { "id": "p_warhead", "kind": "LINEAR", "space": "LOCAL", "start": [0, 0, 0], "end": [0, 0, 100] }
              ],
              "geometries": [{"id": "g_sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "warhead",
                  "role": "CORE",
                  "geometry": "g_sphere",
                  "material": "m",
                  "path": "p_warhead",
                  "drivers": [
                    {
                      "property": "transform.scale",
                      "clock": "PHASE_TIME",
                      "vec3_keys": [
                        { "time": 0.0, "value": [1.0, 1.0, 1.0] },
                        { "time": 0.1, "value": [5.0, 5.0, 5.0] }
                      ]
                    }
                  ],
                  "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
                  "aerodynamics": { "enabled": true, "preset": "subtle_realistic" }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [
                  {"id": "flight", "components": ["warhead"], "completion": { "kind": "ALL_COMPONENTS" }},
                  {"id": "impact", "components": [], "completion": { "kind": "ALL_COMPONENTS" }}
                ],
                "transitions": [
                  { "id": "on_impact", "from": "flight", "to": "impact", "trigger": { "kind": "SIGNAL", "signal": "impact" }, "anchor": { "component": "warhead", "pose": "CURRENT" } }
                ]
              }
            }
            """;
        var def = VdfLoader.load(json);
        var manager = new VdfRuntimeManager(16, 4096);
        // Collision occurs once at fraction = 0.5 of a 0.05s tick -> hitDelta = 0.025s
        boolean[] hitOnce = new boolean[1];
        manager.setParticleCollisionQuery((from, to, radius, owner) -> {
            if (!hitOnce[0]) {
                hitOnce[0] = true;
                return new ParticleCollisionQuery.Hit(0.5, from.lerp(to, 0.5), new Vec3(0, 0, -1));
            }
            return null;
        });

        var instance = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.5), 301L);
        manager.tick(0.05);

        assertEquals(1, instance.particleFeatures.collisions());

        // At hitDelta = 0.025s (halfway through [0.0, 0.1]):
        // scale = 1.0 + (5.0 - 1.0) * (0.025 / 0.1) = 1.0 + 4.0 * 0.25 = 2.0
        assertNotNull(instance.boundGeometry);
        assertEquals(2.0, instance.boundGeometry.getScaleX(), 1e-3, "Scale at collision hit time (t=0.025) must be 2.0");
        assertEquals(2.0, instance.boundGeometry.getScaleY(), 1e-3);
        assertEquals(2.0, instance.boundGeometry.getScaleZ(), 1e-3);
    }

    @Test
    void testCurvedCollisionSamplesHitTransformAtHitDelta() {
        String json = """
            {
              "vdf_version": 1,
              "id": "test:curved_collision_hit_time",
              "parameters": {
                "mach": {"default": 2.5, "min": 0.0, "max": 20.0, "mutability": "RUNTIME"},
                "sound_speed": {"default": 100.0, "min": 1.0, "max": 1000.0, "mutability": "RUNTIME"},
                "wake_spacing": {"default": 1.0, "min": 0.1, "max": 64.0, "mutability": "RUNTIME"},
                "wake_teleport_threshold": {"default": 200.0, "min": 1.0, "max": 1000.0, "mutability": "STRUCTURAL"}
              },
              "paths": [
                {
                  "id": "p_curve",
                  "kind": "CUBIC_BEZIER",
                  "segments": [
                    {
                      "p0": [0, 0, 0],
                      "p1": [0, 10, 10],
                      "p2": [10, 10, 20],
                      "p3": [10, 0, 30]
                    }
                  ]
                }
              ],
              "geometries": [{"id": "g_sphere", "kind": "SPHERE", "radius": 1.0, "facets": 8}],
              "materials": [{"id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT"}],
              "components": [
                {
                  "id": "warhead",
                  "role": "CORE",
                  "geometry": "g_sphere",
                  "material": "m",
                  "path": "p_curve",
                  "drivers": [
                    {
                      "property": "transform.scale",
                      "clock": "PHASE_TIME",
                      "vec3_keys": [
                        { "time": 0.0, "value": [1.0, 1.0, 1.0] },
                        { "time": 0.1, "value": [5.0, 5.0, 5.0] }
                      ]
                    }
                  ],
                  "emission": { "burst_count": 1, "element_lifetime_seconds": 1.0 },
                  "aerodynamics": { "enabled": true, "preset": "subtle_realistic" }
                }
              ],
              "composition": {
                "initial_phase": "flight",
                "phases": [
                  {"id": "flight", "components": ["warhead"], "completion": { "kind": "ALL_COMPONENTS" }},
                  {"id": "impact", "components": [], "completion": { "kind": "ALL_COMPONENTS" }}
                ],
                "transitions": [
                  { "id": "on_impact", "from": "flight", "to": "impact", "trigger": { "kind": "SIGNAL", "signal": "impact" }, "anchor": { "component": "warhead", "pose": "CURRENT" } }
                ]
              }
            }
            """;
        var def = VdfLoader.load(json);
        var manager = new VdfRuntimeManager(16, 4096);
        // Collision occurs once at fraction = 0.6 of a 0.05s tick -> hitDelta = 0.030s
        boolean[] hitOnce = new boolean[1];
        manager.setParticleCollisionQuery((from, to, radius, owner) -> {
            if (!hitOnce[0]) {
                hitOnce[0] = true;
                return new ParticleCollisionQuery.Hit(0.6, from.lerp(to, 0.6), new Vec3(0, 0, -1));
            }
            return null;
        });

        var instance = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of("mach", 2.5), 302L);
        manager.tick(0.05);

        assertEquals(1, instance.particleFeatures.collisions());

        // At hitDelta = 0.030s:
        // scale = 1.0 + (5.0 - 1.0) * (0.030 / 0.1) = 1.0 + 4.0 * 0.3 = 2.20
        assertNotNull(instance.boundGeometry);
        assertEquals(2.20, instance.boundGeometry.getScaleX(), 1e-3, "Curved hit scale must reflect hit time t=0.030");
        assertEquals(2.20, instance.boundGeometry.getScaleY(), 1e-3);
        assertEquals(2.20, instance.boundGeometry.getScaleZ(), 1e-3);
    }
}
