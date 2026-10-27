# Attraction and repulsion authoring

Ordinary particle components can bend their trajectories using
`emission.particle_simulation.force_fields`. The force is simulated in Core;
billboards and their sampled trails use the existing vanilla render pipeline.
Each component owns its field list. A field does not affect another component,
Minecraft entities, or blocks. The Core fluid component solver does not consume
this list; adding it to a liquid asset does not enable liquid attraction.

## Try the examples

```text
/vdf play vdfrunrender:audit/trajectory_compare
/vdf play vdfrunrender:audit/trajectory_attract
/vdf play vdfrunrender:audit/trajectory_repel
/vdf play vdfrunrender:audit/attraction_launch
```

The comparison has a white unforced lane, a cyan attraction lane, and an orange
repulsion lane. Small colored dots mark the two field centers. All three streams
start with the same velocity. The comparison offsets the lanes vertically;
the repulsion field and its marker use `field_y - 4.6`.

The three `trajectory_*` assets expose the following numeric parameters:

| Parameter | Default | Range | Meaning |
|---|---:|---:|---|
| `field_x` | 0 | -8 to 8 | Field center X |
| `field_y` | 1.2 | -4 to 4 | Local center Y; the comparison asset offsets it by each lane's Y |
| `field_z` | 0 | -8 to 8 | Field center Z |
| `field_radius` | 3 | 0.1 to 8 | Radius of influence, in blocks |
| `field_strength` | 20 | 0 to 64 | Acceleration scale; zero disables the force |

These bounds belong to the example assets. The decoder allows radii from 0.001
to 4096 and strengths from 0 to 4096, with at most 32 fields per component.
Parameter values are clamped to their declared bounds.

If `radius` is omitted, the ordinary particle decoder and geometry-level
particle parser default to 8 blocks. The separate cloth/rod parsers currently
default to 64 blocks, including for the same field type. This is an unresolved
contract difference; specify `radius` explicitly when sharing field settings
between these paths. The examples above always declare it.

## Gather, charge, then launch

`audit/attraction_launch` combines the existing traits across structured phases:
1. **Inward gather:** A fixed 32-particle burst contracts toward the center under `ATTRACT`.
   Trails taper from bright leading heads to dissolving tails.
2. **Compression pulse:** During the final ~22% of `charge_seconds`, the central orb
   brightens and visibly compresses, expressing power accumulation.
3. **Directional launch & clean dissipation:** The launched head begins seamlessly from
   the compressed orb's exact position and matching scale along local +Z. A trailing wake
   ribbon follows behind the head without obscuring it, while the gather cohort and old
   trails expire cleanly.

The gather cloud and launched head are separate authored components coordinated by
an anchor transition (`charge_release`). They do not convert particle mass into a
simulated rigid body. The gather particles use Core attraction; the head travels along
its linear path oriented to the effect's initial playback direction.

| Parameter | Default | Range | Mutability | Meaning |
|---|---:|---:|---|---|
| `field_radius` | 4 | 0.1 to 8 | Runtime | Radius of influence for ATTRACT (blocks) |
| `field_strength` | 12 | 0 to 64 | Runtime | ATTRACT acceleration magnitude; zero disables attraction |
| `launch_distance` | 14 | 1 to 32 | Structural | Launch path distance along local +Z (blocks) |
| `launch_speed` | 28 | 1 to 64 | Structural | Flight speed; flight duration is `launch_distance / launch_speed` |
| `charge_seconds` | 1.05 | 0.6 to 2.5 | Structural | Duration of gather phase, compression timing, and orb lifetime |
| `core_radius` | 0.6 | 0.2 to 1.2 | Structural | Base radius shared by both the charging orb and launched head mesh |

Flight duration is `launch_distance / launch_speed`. The standard shot takes
0.5 seconds after charging; particles and their trails finish afterward.

```powershell
python tools/run-attraction-launch-probe.py
```

This real-client probe captures the cloud, charge, launch, flight, and empty
terminal state. It verifies the same cloud contracts, the charge grows and undergoes
a compression pulse, the head appears seamlessly at the release boundary, travels forward,
records its own trailing wake points, and the gather particles expire cleanly. Output is under
`runtime/build/reports/attraction-launch-probe`.

## Reuse the trait

Declare the parameters at the root of your asset:

```json
"parameters": {
  "field_x": {"default": 0, "min": -8, "max": 8, "mutability": "RUNTIME"},
  "field_y": {"default": 1.2, "min": -4, "max": 4, "mutability": "RUNTIME"},
  "field_z": {"default": 0, "min": -8, "max": 8, "mutability": "RUNTIME"},
  "field_radius": {"default": 3, "min": 0.1, "max": 8, "mutability": "RUNTIME"},
  "field_strength": {"default": 20, "min": 0, "max": 64, "mutability": "RUNTIME"}
}
```

Add a field inside the component's existing `emission.particle_simulation`:

```json
"force_fields": [{
  "type": "ATTRACT",
  "position": [
    {"parameter": "field_x"},
    {"parameter": "field_y"},
    {"parameter": "field_z"}
  ],
  "radius": {"parameter": "field_radius"},
  "strength": {"parameter": "field_strength"}
}]
```

Change `type` to `REPEL` to push away from the center. Select the type in the
asset; it is not a numeric runtime parameter. Keep the marker path's coordinates
bound to the same center parameters if the effect has a visible center marker.

The center uses the particle simulation's coordinates. For `LOCAL` simulation,
it rotates and moves with the effect anchor. It is not automatically relative
to the emitter path: an emitter at Y = -4.6 needs a field at Y = -3.4 to reproduce
the example's 1.2-block vertical separation. `WORLD` fields use world coordinates.

Inside the radius, acceleration magnitude is
`strength * (1 - distance / radius)`, pointing toward the center for `ATTRACT`
and away for `REPEL`. At or beyond the radius it is zero. At the exact center,
the radial direction is undefined and the sampler contributes zero. This is a
bounded artistic force with linear falloff, rather than inverse-square gravity.
Existing velocity remains: particles can pass the center and keep flying.

## Supply parameters from Java

On the client thread, use the existing playback API:

```java
var handle = VfxPlayback.play(new EffectRequest(
    ResourceLocation.parse("vdfrunrender:audit/trajectory_attract"),
    origin, direction,
    Map.of("field_radius", 4.0, "field_strength", 12.0),
    499711L));

handle.updateParameters(Map.of("field_strength", 0.0));
```

The example uses `dev.vdfrunrender.api.VfxPlayback`, `EffectRequest`, Minecraft
`ResourceLocation` and `Vec3` values, and `java.util.Map`. An update preserves
playback time and the particle state already reached. Setting strength to zero
removes future acceleration from this field; it does not erase existing velocity
or straighten trail points already recorded. Partial updates retain other values.

These numeric field references are resolved when the definition is bound or
rebound. A runtime parameter update may reparse the authored definition; this is
an authoring/control operation, not an allocation-free per-frame animation path.
The effect browser's XYZ sliders place the whole effect; they do not edit these
five field parameters. `/vdf play` uses the asset defaults.

## Verification

Run the project gate, then the prepared real-client probe:

```powershell
powershell.exe -File dev.ps1 test
python tools/run-trajectory-bending-probe.py
```

The probe checks the unforced baseline, opposite bends, pause stability, natural
expiry, zero-strength trajectories, and a center moved below the flight line.
It writes captures and telemetry under
`runtime/build/reports/trajectory-bending-probe`. See
[AGENTS.md](../../AGENTS.md) and the
[quality skill](../../.agents/skills/runrender-quality/SKILL.md) for client prerequisites.

Simulation and binding are implemented in
[ForceFieldSampler](../../core/src/main/java/dev/archetype/vfx/core/ForceFieldSampler.java),
[CoreParticleMotion](../../core/src/main/java/dev/archetype/vfx/core/playback/CoreParticleMotion.java),
and [VdfComponentDecoder](../../core/src/main/java/dev/archetype/vfx/core/definition/VdfComponentDecoder.java).
