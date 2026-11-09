# VDF schema reference

The field tables here are transcribed from the decoders, not from memory. Every list names the
source it came from, so a reader can re-check it when the decoder changes. Where a table would be a
guess, it is absent on purpose.

Schema is **strict**: the decoders call `exact(...)` / `object(...)` with an explicit field list, and
an unknown field is a `CORE_UNKNOWN_FIELD` error, not a warning. That is why a stale field name
fails loudly instead of being ignored — and why this document is worth keeping accurate.

## Two document shapes

Not everything under `assets/vdfrunrender/vdf/` is a definition. Both shapes ship today:

| Shape | Distinguishing keys | Validated by |
|---|---|---|
| Definition | `paths`, `geometries`, `materials`, `components`, `composition` | `VdfLoader.load` |
| Template reference | `vdf_version`, `id`, `runrender` only | `VisualTemplates.reference`, then resolved against `assets/vdfrunrender/vfx_templates` before Core sees it |

A template reference is *not* loadable by `VdfLoader` — it has no `paths`, so it fails with
`CORE_TYPE at paths: Array required`. That message reads like a broken asset but means "this file is
a reference, not a definition". The shipped corpus currently holds 70 definitions and 13
references, both counted by `AllShippedAssetsDecodeTest`; re-run it rather than quoting these.

## Top level

Source: `VdfAuthoringPreparation.java:64`

```
vdf_version  id  paths  geometries  materials  components  composition  metadata
```

`vdf_version` must be `1` (`VdfAuthoringPreparation.java:85`, code `CORE_VERSION`). `id` is the
definition identity and is unique across the shipped corpus.

`metadata` is optional. Inside it, `presentation` accepts `DEFAULT` or `ENTITY_MANTLE`
(`VdfAuthoringPreparation.java:97`).

Parameters, when authored, live under the parameter key and each entry accepts
`default`, `min`, `max`, `mutability` (`VdfAuthoringPreparation.java:34` and `:71`).

## Component

Source: `VdfComponentDecoder.java:31`

```
id  role  geometry  material  path  activation_seconds  emission  drivers
repeat_along_path  parent  orientation  perspective_policy
fpp_cone_angle  fpp_cone_cosine  fpp_near_clip
offset  scale  rotation  presentation_role  inherit  offset_space
orientation_frame  aerodynamics
```

`id`, `geometry` and `material` are required. Observed on a real asset, `drivers` is expected even
when empty — omitting it yields `CORE_TYPE at drivers: Array required`.

## Emission

Source: `VdfComponentDecoder.java:32`

```
burst_count  rate_per_second  element_lifetime_seconds  motion  particle_simulation
```

### emission.motion

Source: `VdfComponentDecoder.java:34-35`. Accepted when `particle_simulation` is present — a
component with `particle_simulation` but no `motion` fails with
`CORE_PARTICLE_SIMULATION ... Particle simulation requires emission.motion`.

```
spawn_shape  dimensions  velocity  velocity_variation  acceleration  drag  seed
particle_type  radial_speed
initial_rotation_radians  initial_rotation_variation_radians
angular_velocity_radians_per_second  angular_velocity_variation_radians_per_second
spline  surface
```

`spawn_shape` accepts `POINT`, `SPHERE`, `BOX`, `RING`, `CYLINDER`, `CONE`, `DISC`, `SPLINE`,
`GEOMETRY_SURFACE`; default `POINT`.

## Composition

Source: `VdfCompositionDecoder.java` — `initial_phase`, `phases`, `transitions`.

There is **no** `composition.mode`. An asset written that way fails with
`CORE_UNKNOWN_FIELD at composition.mode`. The working shape is:

```json
"composition": {
  "initial_phase": "active",
  "phases": [{"id": "active", "components": ["a", "b"], "completion": {"kind": "ALL_COMPONENTS"}}],
  "transitions": []
}
```

`completion` accepts `kind` alone, or `kind` plus `component` when `kind == "COMPONENT"`
(`VdfCompositionDecoder.java:40`). A transition's `trigger` accepts `kind` alone, or `kind` plus
`seconds` for `TIME_REACHED`, or `kind` plus `signal` for `SIGNAL`
(`VdfCompositionDecoder.java:71`).

## Fluid is not a geometry

This is the trap that costs the most time, because the shape is plausible and the error message
points elsewhere.

A `GPU_PARTICLE` geometry carrying SPH fluid is **rejected at playback**:

> `CORE_VALIDATION ... GPU_PARTICLE SPH fluid is not supported in playback engine`
> — `CoreGpuParticlePlayback.java:106`

SPH fluid belongs on the component's particle simulation instead, and the component's geometry can
be any ordinary shape (a `BILLBOARD` will do):

```json
{"id": "fluid", "geometry": "g_particle",
 "emission": {
   "burst_count": 24, "rate_per_second": 0, "element_lifetime_seconds": 2.0,
   "motion": {"spawn_shape": "BOX", "dimensions": [0.5,0.05,0.5], ...},
   "particle_simulation": {
     "capacity": 32, "particle_lifetime_seconds": 2.0, "simulation_space": "WORLD",
     "fluid": {"smoothing_radius": 0.30, "particle_mass": 0.02, "rest_density": 2.0,
               "stiffness": 4.0, "viscosity": 0.05, "max_step_seconds": 0.005}}}}
```

Parsed at `VdfComponentDecoder.java:194` (`ps.has("fluid") ? SphFluidSpec.parse(...)`).

`SphFluidSpec` also accepts `surface_tension`, `iterations`, `coupling` and `surface`
(`SphFluidSpec.java:41,53`). See below for why `coupling` currently does nothing.

## Cloth and rod both require v2

`ClothGeometry` and `RodGeometry` reject `v2=false` (`Model.java` — guards added for cloth in the
same change that documents this; rod had it first). An asset without `"v2": true` fails at decode:

> `CORE_CLOTH at cloth.v2: CLOTH geometry requires v2=true`

The legacy `XpbdClothSolver` / `XpbdRodSolver` remain public standalone APIs with their own tests,
but they have **no playback route**. A declarative asset cannot reach them.

V2 rods additionally reject material torsion: `RodSpec` forbids
`twist_compliance`/`rest_twist`/`torque` from being nonzero, and `angular_inertia` must be `1`
(`RodSpec.java:49-53`). Torsion is only reachable through the legacy ribbon rod.

## Coupling is authored but not applied

`soft_body.coupling_group` and `fluid.coupling.group` both decode successfully, and both survive
into the specs. Nothing in `src/core/.../playback/` reads either one, so a definition that authors
a matching pair still simulates the two bodies independently. There is no diagnostic for this.

`FluidClothCouplingContractTest` pins the current behaviour so that wiring the coupler later is a
deliberate change with a red test to update, rather than a silent behaviour change.

## Verified against

- `VdfLoader.load` on all 83 shipped assets: 70 definitions + 13 template references, 0 failures
  (`AllShippedAssetsDecodeTest`).
- Missing translations: 0 (`LangResourceCompletenessTest`).

Any number in this document should be re-derived with the named test rather than quoted, because
the asset corpus changes.
