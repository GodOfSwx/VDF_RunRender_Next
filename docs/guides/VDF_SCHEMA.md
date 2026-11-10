# VDF schema reference

The field tables here are transcribed from the decoders, not from memory. Every list names the
source it came from, so a reader can re-check it when the decoder changes. Where a table would be a
guess, it is absent on purpose.

Schema is **strict**: the decoders call `exact(...)` / `object(...)` with an explicit field list, and
an unknown field is a `CORE_UNKNOWN_FIELD` error, not a warning. That is why a stale field name
fails loudly instead of being ignored — and why this document is worth keeping accurate.

## Three document shapes

Not everything under `assets/vdfrunrender/vdf/` is an extended definition. Three shapes ship today,
and all three appear inside that one directory tree:

| Shape | Distinguishing keys | Validated by |
|---|---|---|
| Extended definition | `paths`, `geometries`, `materials`, `components`, `composition` | `VdfLoader.load` |
| Quick definition | a `quick` object, no top-level `geometries` | `VdfLoader.load` (it expands `quick` itself) |
| Template reference | `vdf_version`, `id`, `runrender` only | `FlightDocuments.load`, which validates the patch fields and resolves `runrender.template` against `assets/vdfrunrender/vfx_templates` |

Measured per directory (recount with `AllShippedAssetsDecodeTest` rather than quoting):

| Directory | Files | Extended | Quick | References |
|---|---|---|---|---|
| `audit` | 56 | 36 | 7 | 13 |
| `gameplay` | 4 | 2 | 2 | 0 |
| `test` | 15 | 15 | 0 | 0 |
| `distortion_test` | 3 | 3 | 0 | 0 |
| `volume_test` | 5 | 5 | 0 | 0 |

So "the five directories are all extended definitions" is wrong twice over: `audit` and `gameplay`
each contain Quick documents, and `audit` is also the only directory with template references.

A template reference is *not* loadable by `VdfLoader` — it has no `paths`, so it fails with
`CORE_TYPE at paths: Array required`. That message reads like a broken asset but means "this file is
a reference, not a definition". Going through `FlightDocuments.load` is what a real load does: it
resolves the template first and then decodes the result.

## Quick VDF versus extended VDF

These are two different grammars and confusing them is the most common authoring error after the
fluid trap below.

**Extended VDF** is the fully expanded form and what the field tables in this document describe. A
document is extended when it carries `paths`, `geometries`, `materials`, `components` and
`composition` at the top level.

**Quick VDF** is the authoring shorthand. A document is Quick when it carries a `quick` object and
no top-level `geometries`. `VdfLoader` expands it before decoding
(`VdfAuthoringPreparation.java:65`), so a Quick document is loadable directly — unlike a template
reference, which needs resolution first. Three places care about the distinction:
about the distinction:

- `VisualTemplates` requires every resolved template target to be Quick:
  `if (!source.has("quick")) throw invalid("Visual template must be Core Quick VDF: " + id)`
  (`VisualTemplates.java:41`). A template that is extended **cannot** be used as a template target.
- A patch document carries `runrender` and is itself only a reference: it must name a `template`,
  and it may add `overrides` or `add_layers` (`VisualTemplates.java:14` declares those fields,
  `:57` is where they are applied).

`AllShippedAssetsDecodeTest` checks all three shapes by loading them the way the game does:
extended and Quick documents through `VdfLoader.load`, template references through
`FlightDocuments.load` (which validates the patch fields and resolves the target). It also walks
`vfx_templates/`, asserts each file is either a Quick document or a patch, asserts every template
named by a shipped asset exists, and asserts each asset's declared `id` matches its resource path —
the same rule `VdfDefinitionRegistry` enforces at load.

Two failures came from doing less than that, and both are now covered:

- Resolving the template but never decoding the patch left `runrender.motion.kind` unchecked.
  Setting it to an invalid token kept every asset test green while `FlightDocuments.load` rejected
  the file with "Unknown flight motion".
- Not checking the id against the path meant an asset could load in isolation and then be dropped by
  the registry with an error entry nobody sees.

What this document does **not** yet cover: the Quick VDF field tables themselves. They live in the
`QuickVdf*Authoring` classes under `src/core/.../authoring/` and are a separate schema from the one
below. Do not read the tables below as applying to a `quick` document.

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

## Coupling is parsed but rejected by playback

`soft_body.coupling_group` and `fluid.coupling.group` decode successfully and survive into the
specs, but no playback path applies them. Rather than simulate two "coupled" bodies independently
with no diagnostic, `CoreFluidSimulation` now refuses the document at construction:

```
CORE_VALIDATION at <fluid component id>: fluid.coupling.group is not applied by the playback
engine, and <solid component id> sets soft_body.coupling_group="<group>"; author no
fluid.coupling, or expect the fluid and the solid to be simulated independently
```

The message names the fluid component as its path, and quotes the solid component and the shared
group, so the pair is identifiable without opening the file. A document with **no** coupling plays
normally — rejecting everything would be worse than the silence this replaces.

The parser and `FluidSolidCoupler` are unchanged: they remain usable by standalone experiments that
call the coupler directly. Only the playback entry point refuses.

If coupling is wired into playback later, this guard has to be removed in the same change; the
regression tests in `FluidClothCouplingContractTest` will fail until it is, which is the point.
See [RR-RISK-COUPLING](../agent-memory/RISKS_AND_UNKNOWNS.md#rr-risk-coupling).

## SPLINE_MESH: four fields are rejected, not ignored

The Runtime admits SPLINE_MESH but refuses four features the renderer does not implement. Each
rejection names the offending field, so the error is actionable rather than a silent no-op
(`VdfDefinitionRegistry.java:179-191`):

| Rejected | Condition | Message |
|---|---|---|
| `wave_amplitude` | `> 0`, or a dynamic program is present | "not wired into this renderer yet; author wave_amplitude=0" |
| `section_morph` | non-empty | "requires a morph animation driver not yet ported; omit section_morph" |
| metric texture | `texture_repeat_length > 0` or `texture_scroll_speed != 0` | "metric texture … is not implemented by this renderer yet; author texture_repeat_length=0" |
| `adaptive_sampling` + dynamic control points | both present | "adaptive_sampling requires static control_points" |

A fifth limit is a budget rather than a feature: more than 65.536 colour vertices (caps included) is
refused, because that is the renderer's ceiling.

These are gaps in feature support, not bugs, and they fail loudly at load. An author who writes one
of those fields gets an error naming it; nothing is silently dropped. Treat the table as the current
contract — if a field appears here it cannot be used in a shipped asset until the renderer changes.

## Verified against

- Every shipped asset decodes through the route the game uses: 36+2+15+3+5 extended, 7+2 Quick via
  `VdfLoader.load`, and 13 template references via `FlightDocuments.load` — 83 files, 0 failures
  (`AllShippedAssetsDecodeTest.everyShippedAssetDecodes`). An earlier version of this line said
  `VdfLoader.load` covered all 83, which was false: references cannot be loaded without resolving
  their template first.
- Every template named by a shipped asset resolves to a file under `vfx_templates/`
  (`AllShippedAssetsDecodeTest.everyTemplateTargetResolves`); deleting one turns that test red and
  names the id.
- Every asset's declared `id` matches the resource path the registry looks it up by
  (`AllShippedAssetsDecodeTest.everyAssetIdMatchesItsResourcePath`).
- Missing translations: 0 (`LangResourceCompletenessTest`).

Any number in this document should be re-derived with the named test rather than quoted, because
the asset corpus changes.
