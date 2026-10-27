# RunRender Project DNA

Compact source-grounded context for another coding agent. Read this first, then
[REPO_MAP.md](REPO_MAP.md) to locate code and [FLOWS.md](FLOWS.md) for behavior.
Paths are relative to the project root. Source symbols are the durable references;
recheck them after edits. `[VERIFIED]` means confirmed in source/configuration,
not that a build, game client, or performance probe passed.

## 1. Project Identity

[VERIFIED] VDF RunRender Next: Java 21 Gradle multi-project with pure VFX Core
and Minecraft 1.21.1/NeoForge runtime. [settings.gradle](settings.gradle) defines
the modules; [VdfRunRenderMod][mod] defines mod ID `vdfrunrender`. This source
snapshot has no `.git`; revision/history are UNKNOWN.

## 2. Executive Reconstruction

VDF/Quick JSON -> typed immutable `Model.Definition` -> Core-owned phases,
particles, simulation and checkpoints -> runtime interpolation/geometry. The
source has a CLOTH/ROD path through `CoreMeshPlayback` and `MeshFrameBuffer`,
`VdfInstance` double buffers, and `DynamicMeshRenderer` in `BasicRenderBackend`.
Runtime supplies resources, Minecraft attachment/collision inputs and UI. Server
owns timelines/audience; clients replay seed/input history. Read [loader],
[instance], [engine], [mesh-playback], [manager], [server], [client-network] and
[backend]. Source paths and test classes alone do not certify runtime correctness.

## 3. What This Project Actually Is

[VERIFIED] Java library/CLI plus a NeoForge mod embedding Core classes, local
previews, synchronized VFX and optional simulation compute. Interfaces are Java
APIs/game commands. [cli], [api], [runtime-build].

## 4. What It Is Not

Avoid unsupported assumptions: every Core solver is runtime-renderable; server
simulates particles; GPU is mandatory; build success proves visuals. Live support
is [registry] + [caps], not old `core/targets/` files.

## 5. Product Purpose

[STRONGLY INFERRED] Author/replay structured VFX with reusable simulation and
interactive client preview. Evidence: [cli], [instance], [browser], [api].

## 6. Users & Actors

| Actor | Existing surface |
|---|---|
| Effect author / local player | `VdfEffectBrowserScreen`, local `VdfCommand`, JSON resources |
| Mod integrator | `VfxPlayback` and `ServerVfxPlayback` Java APIs |
| Server operator | `VfxServerCommand.register`: `vdfserver`, permission level 2 |
| Receiving client | `ClientVfxNetwork`, deterministic local reconstruction |
| Developer / QA | JUnit, Core CLI, real-client probes and Python launchers |

Sources: [browser], [server-command], [api], [client-network], [verification].

## 7. Core Capabilities

Source paths implement VDF loading/IR, authoring/parameters, phase/emission
lifecycle, particles/trails/fluid, spline/SDF/collision/cloth/rod/wake utilities,
dynamic topology and checkpoints. Live capabilities include `CLOTH` and `ROD`;
their mesh route is present in Core and Runtime source. `FluidImpactSplashSpec`,
`AirTunnelSpec`, `GroundCompressionSpec`, `FluidDroplet` and
`FluidSurfacePresentation` add Core/runtime fluid and presentation routes.
Integration depth varies: coupled, rift and fracture V2 APIs are not assumed to
be on the regular playback path. Static source presence does not establish
correctness; see [REPO_MAP.md](REPO_MAP.md) and [FLOWS.md](FLOWS.md).

## 8. Current Project State

The source contains the routes described below. Current runtime health,
performance and production readiness are UNKNOWN. Source inspection and the
presence of focused tests do not establish a passing suite or correct client
behavior; use the fresh checks in [REPO_MAP.md](REPO_MAP.md) for claims.

## 9. Feature Matrix

| Area | Source state | Verification surface |
|---|---|---|
| Core loading / simulation / replay | IMPLEMENTED | `core/src/test/java/`, Core boundary and coverage tasks |
| Core CLOTH/ROD playback -> Runtime mesh rendering | INTEGRATED in source; behavior unverified | `CoreMeshPlaybackTest`, `MeshFrameBufferTest`, `DynamicMeshIntegrationTest`; targeted client render evidence |
| Coupled / rift / fracture V2 APIs | CODE EXISTS; regular playback integration UNKNOWN; P7 governance (2026-10-24) classifies them as standalone public branches, deliberately kept, not production playback paths | V2-specific Core tests; verify a concrete runtime path before claiming integration; maintained route/decision matrix in [REPO_MAP.md](REPO_MAP.md) core/v2 section |
| Fluid impact splash / droplet / surface | INTEGRATED in source; visual behavior unverified | Core splash tests, Runtime droplet/surface tests, fluid client probe |
| Runtime resources / local playback / browser | INTEGRATED | runtime tests; world and panel probes |
| Server timeline / client replay | INTEGRATED | multiplayer tests and two-client probes |
| Vanilla geometry / textured render passes | INTEGRATED | render tests and selected visual probes |
| Optional OpenGL compute | INTEGRATED; hardware success UNKNOWN | compute tests and real context checks |

This is a source-state matrix, not a passing-test or production-readiness report.
Sources: [core-build], [runtime-build], [verification], [compute].

## 10. Technology Stack

| Technology | Pin and role | Source / implication |
|---|---|---|
| Java | 21, production and tests | both module builds; Core uses `-Xlint:all -Werror` |
| Gradle | wrapper 9.2.1 | [wrapper]; offline development requires cached dependencies |
| Minecraft / NeoForge | 1.21.1 / 21.1.244 | [properties]; adapter API compatibility matters |
| ModDev | 2.0.146 | [runtime-build]; configures development launches |
| Parchment | 1.21.1 / 2024.11.17 | [properties]; development mappings |
| Gson | 2.10.1 in Core | [core-build]; JSON loading, authoring and CLI output |
| JUnit / JaCoCo | JUnit BOM 5.10.3; JaCoCo 0.8.13 | module tests; Core coverage gate |
| Python | launcher/generator scripts | `tools/`; inspect the selected script's prerequisites |

Core project version is inherited as `0.5.0`; runtime build and mod metadata use
`0.1.0`. These identify different artifacts, not a demonstrated versioning bug.

## 11. Repository Anatomy

| Path | Role |
|---|---|
| `core/src/main/java/` | Pure Java library and CLI; canonical Core implementation |
| `runtime/src/main/java/` | Minecraft, client UI, rendering, networking and public adapter APIs |
| `core/src/test/`, `runtime/src/test/` | JUnit source and test resources |
| `runtime/src/probe/` | Real-client visual, lifecycle and multiplayer probes |
| `runtime/src/main/resources/` | Mod metadata, capabilities, VDF, templates, PNGs and translations |
| `core/examples/`, `core/targets/`, `test-fixtures/`, `examples/` | Example/compatibility input sets and resource-pack examples |
| `core/benchmarks/`, `tools/` | Comparison harnesses, asset generators and client launchers |
| `.agents/skills/`, `AGENTS.md` | Engineering workflows; load relevant skills on demand |
| `README.md`, `docs/guides/`, `docs/plans/`, `docs/plans/reference/` | Documentation entrypoint, authoring guides, active technical plans and reference baselines; reference location does not imply all acceptance criteria passed |
| `.run/`, `.vscode/`, `.idea/` | IDE launch/project settings, not application domains |
| `source-provenance.json` | Historical import/hash inventory; not current verification |
| `references/` | Empty at inspection; no implementation to reconstruct |
| `build/`, module `build/` / `bin/`, `.gradle/`, `.tmp/`, `.lwjgl/`, `logs/`, `run*` | Generated output, caches, native extraction and local game/probe state; exclude from initial context |

## 12. Architecture

```text
JSON / Quick authoring -> VdfLoader -> Model.Definition
                                      -> CoreEffectInstance -> PlaybackEngine
Minecraft input -> Runtime adapter ----^           |
                                                   v
                         reusable frame / particle / trail / mesh buffers
                                                   |
                     interpolation -> BasicRenderBackend -> vanilla render types

CoreMeshPlayback -> MeshFrameBuffer -> VdfInstance -> DynamicMeshRenderer

ServerVfxPlayback -> Start / Stop / Control -> ClientVfxNetwork -> local Core replay
Core ComputeRegistry -> registered adapter -> optional Gl43ComputeBackend / CPU
```

Authoritative state ownership remains in Core. Adapters must commit validated
compute results, rather than independently advancing a second particle system.
Sources: [instance], [engine], [compute-registry], [runtime-instance], [backend].

Core parameter ownership distinguishes compiled runtime slots from load-bound
numeric fields. Geometry program roots are selected by kind and immediate field,
including nested expressions and spline control vectors. A live runtime-only
update preserves Definition identity; only changed load-bound values recompile.
Unchanged load-bound keys accompanying runtime values must preserve authored JSON
identity so checkpoint replay remains valid. STRUCTURAL parameter changes still
require rebuilding an instance. See FLOWS.md for the loading/binding trace and
`ParameterRebindContractTest` for contracts. Expression batching supports 25/29
opcodes; SMOOTHSTEP, POW, MOD and PROCEDURAL intentionally fall back to scalar.

Untextured annulus/arc/shell presentation uses `BasicGeometryRenderer` and
`ParametricBasicMesh` to consume evaluated Core dimensions at submission time.
`BasicGeometryTopology` keeps budget counts equal to emitted topology; arc/shell
keep authored segment counts. `ParametricBasicMeshCache` belongs to each backend,
caps coefficient payload at 32 MiB/256 entries and uses analytic emission when
full. Resource revision, world reset and close release its payload. Source/test
coverage of this path does not certify visual output, UV support or frame timing.

`RenderBounds` has conservative bounds for pyramid/cone and plane-aware
annulus/arc/shell from their evaluated dimensions, scales and attachment basis.
This enables the existing visibility/quality path without an unknown-bounds
fallback for those five shapes. Runtime capabilities include all five kinds;
annulus/arc/shell now accept XY/XZ/YZ at normal admission (`geometryPlane=true`).
`GeometryPlaneCapabilityTest` covers registry/manager/quality/submission with
ordered coordinate transforms and per-vertex bounds enclosure; explicit off-target
tests retain rejection of non-XY planes. Client visual acceptance remains separate.

## 13. Runtime Model

NeoForge [mod] registers payload handlers. [client] wires resources, keys,
post-tick, world render and GUI events; [server-events] drives server scenes and
cleanup. [cli] is standalone. Preserve world/unload and render-thread resource
lifetimes; exact traces are in [FLOWS.md](FLOWS.md).

## 14. Entry Points

| Surface | Entry |
|---|---|
| Mod registration | `VdfRunRenderMod` constructor -> `VfxNetwork.register` |
| Client callbacks | `VdfRunRenderClient`; `VdfCommand.register`; browser input |
| Server callbacks | `VfxServerEvents.tick/stopped/commands`; `VfxServerCommand.register` |
| Integration API | `VfxPlayback`, `ServerVfxPlayback` |
| Standalone authoring | `CoreCli.main`: `validate`, `migrate`, `compile`, `simulate` |
| Development / QA | Gradle tasks in module builds; `tools/run-*-probe.py`; probe subscribers |
| Asset preparation | `tools/generate-*.py` writes resources; inspect before invoking |

Sources: [mod], [client], [server-events], [server-command], [api], [cli], [verification].

## 15. Module / Domain Map

Core: definition/validation, authoring, expressions/math, playback, compute
contracts, wake and V2 physics/topology. `PlaybackEngine` owns
`CoreMeshPlayback`, which constructs the V2 cloth/rod facades for authored
`CLOTH`/`ROD` geometry and publishes mesh snapshots; mesh components only run
while the current composition phase actually contains them (phase-membership
gate in `updateActiveStates`, fixed 2026-10-23), and every new phase-visit
entry — whether through an inactive gap (on→off→on) or a self-loop
(on→on) — re-initializes the mesh body with the fresh visit state (fixed
2026-10-23, two probe-confirmed bugs: stale body drift 0.363 units across
the gap branch; stale `phaseVisits` on self-loops). Authored `tear_strain` is a
stretch ratio converted at that boundary; V2 solvers consume relative strain.
`DynamicXpbdCloth` separates structural (stretch) from quad-diagonal (shear)
edge constraints using the `HalfEdgeMesh.edgeIsShear` TOPOLOGY flag set by
`buildGrid` (a rest-length heuristic misclassified vertical edges on
rectangular grids; fixed 2026-10-23) — the flag persists through cloth
snapshots and checkpoint codec/restore; edges created by slicing/cutting/
tearing default to structural. Direct V2 steps fail fast
beyond 4096 substeps (`CORE_MESH_STEP`/`CORE_ROD_V2_STEP`). Checkpoints carry
an `executionRevision` identity (schema 10, `CORE_CHECKPOINT_REVISION` rejects
schema ≤9 with a restart diagnostic) so pre-repair-law state never continues
under the new law; network protocol is version "3". Deterministic
spawn/force math uses `StrictMath` for allocating transcendentals
(cbrt/exp/log/pow/asin/acos/atan2) and `Math` sin/cos (intrinsic, zero-alloc;
StrictMath sin/cos allocates on JDK 21 Windows — measured). Runtime
double-buffers those snapshots and sends geometry through
`DynamicMeshRenderer` in `BasicRenderBackend`. This establishes a source
integration path for cloth/rod; it does not establish that all V2 facilities
(including coupled, rift or
fracture systems) are integrated. Do not conflate `core.v2` with IR versions or
the `ClothSpec`/`RodSpec` `v2` fields. [REPO_MAP.md](REPO_MAP.md),
[FLOWS.md](FLOWS.md) section 10.

## 16. Dependency Graph

[VERIFIED] Runtime compiles against Core and embeds `dev/archetype/vfx/core/**`
using non-transitive `coreBundle` / `unpackCore`. Core declares Gson and forbids
platform/runtime dependencies. NeoForge supplies game integration; JUnit/JaCoCo
serve tests. Packaging changes need actual classpath/JAR checks. [core-build], [runtime-build].

## 17. Data Model

[Model][model] defines `Definition`, `Component`, `Phase`, `Transition`,
`Snapshot` and typed path/geometry/material/emission/parameter contracts,
including `AirTunnelSpec`, `GroundCompressionSpec` and
`FluidImpactSplashSpec`. Definition retains authored/executable JSON and copied
maps. [engine] owns live mutable state; frame/particle/trail/mesh buffers
transfer presentation, and playback checkpoints include `meshState` for cloth
and rod snapshots. `RodSpec.parse` uses explicit rod radius, otherwise the
provided soft-body thickness, otherwise `0.04`; `FluidDroplet` validates the
radius authored by sphere geometry rather than choosing one. [payloads] defines
wire DTOs/codecs.

## 18. Data Flow

[FLOWS.md](FLOWS.md) traces resource reload, simulation, interpolation/render,
compute commit/recovery, server start/late join/controls, browser previews and
checkpoint seek, including validation and failure behavior.

## 19. State Management

| Owner | State / lifetime |
|---|---|
| `VdfDefinitionRegistry` | Volatile immutable definition/error/texture snapshot per reload |
| `PlaybackEngine` | Authoritative per-effect clocks, parameters, particles and checkpoints |
| `VdfRuntimeManager` / `VdfInstance` | Client instance ownership, attachments and frame/particle/trail/mesh buffers |
| `ServerVfxPlayback` | Server scene/timeline/recipient state; no particle simulation |
| `ClientVfxNetwork` | Pending/running synchronized client scenes and replay |
| `ComputeRegistry` / GL adapter | Backend choice, staging and compute resources |

Sources: [registry], [engine], [manager], [runtime-instance], [server], [client-network], [compute-registry].

## 20. Authentication

N/A for application-owned login/token storage. Inspected interfaces use
Minecraft connection identity; game authentication is outside this reconstruction. [network].

## 21. Authorization

`vdfserver` requires permission level 2. Lifecycle payloads are server-to-client;
recipient filtering is server-owned. Java API callers run in-process; local UI
checks are not server authorization. [server-command], [network], [server].

## 22. API Surface

[CoreEffectInstance][instance] provides creation, advance/update, signals/parameters, snapshots and checkpoints.
[api] / [server]: typed game playback requests/handles. [payloads]: Start/Stop/Control.
Read actual overloads/codecs before changing consumers.

## 23. External Services

No model provider is part of inspected playback. Gradle repositories/wrapper
are external build dependencies. Asset prompt/provenance files in `tools/` are
preparation data, not an established online playback dependency. [core-build], [runtime-build], [wrapper].

## 24. Configuration & Environment

| Name / source | Purpose / missing behavior |
|---|---|
| `JAVA_HOME` | `dev.ps1` uses it or searches user Gradle JDKs; throws if no suitable candidate |
| `JAVA_TOOL_OPTIONS` | `dev.ps1` appends local temp properties; probe launchers set their own |
| `gradle.properties` | Minecraft/NeoForge/mapping pins and Gradle settings |
| `-PworldProbe`, `-PpanelProbe`, etc. | Optional Gradle flags include probe source and set launch properties |
| `vdfrunrender.*Probe`, `vdfrunrender.multiplayerRole` | JVM probe activation/role; inspect selected subscriber |
| [caps] | Runtime capability negotiation; missing bundled file fails registry initialization |
| Mod TOML / `pack.mcmeta` | Loader, mod and resource-pack metadata |

Sources: [dev], [runtime-build], [registry], [mod-toml], [verification]. Probe
scripts currently hardcode a JDK and temp path; they do not simply inherit `dev.ps1` discovery.

## 25. Database & Persistence

N/A for a database service. JSON/resources are durable inputs; [cli] writes IR,
migration and simulation JSON. Probes write reports/captures. [timeline]
checkpoints/journals are in memory unless explicitly exported; automatic
cross-server-restart playback restoration is not established.

## 26. File & Asset Handling

[registry] loads `vdf/**/*.vdf.json`, expands [flight-docs]/[templates], checks
ID/capability/PNG/atlas constraints and publishes snapshots. Invalid replacements
can retain last-valid definitions/textures; removed IDs are reconciled. Edit
source resources, not generated `build/` / `bin/` copies. [textures].

## 27. Background Jobs & Async Systems

Game callbacks drive simulation. [registry] uses resource prepare/apply and
volatile snapshot publication. Python probes launch real background clients;
no separate queue/worker service is established. [client], [server-events], [verification].

## 28. Events & Webhooks

NeoForge events wire game/network/UI lifecycle. Core signals, transitions and
particle queues are simulation inputs. HTTP webhooks: N/A for inspected paths.
[client], [server-events], [engine], [network].

## 29. UI / UX Architecture

[browser] delegates selection/placement/repeat to [browser-controller] and
uses layout/surface, interaction, gizmos, markers and GUI batching helpers.
Preserve controls/hit regions together; UI changes need interaction/panel evidence.

## 30. Error & Failure Model

[registry] records resource errors and can retain prior valid data.
[browser-controller] exposes preview errors. [cli] catches I/O/argument errors
and returns nonzero. Compute failure uses staged commit/CPU recovery rather
than publishing invalid state. [compute-registry], [compute].

## 31. Validation

| Boundary | Canonical gate |
|---|---|
| Authored VDF | `VdfLoader`, typed decoders and `JsonValidation` |
| Runtime feature support | `VdfDefinitionRegistry.validate`, `CoreCompiler.analyze`, live capabilities |
| Resource composition | `FlightDocuments.resolve`, `VisualTemplates` field/cycle/depth checks |
| Images | `TextureResources.location/inspect`; PNG dimensions and atlas checks |
| Wire data | `VfxPayloads` codecs and network parameter/timeline consumers |
| Checkpoint replay | Definition-bound restore validation in Core playback helpers |
| CLOTH/ROD render admission | `VdfDefinitionRegistry.validate`, `CoreMeshPlayback` blend/emission/capacity checks |

Sources: [loader], [validation], [registry], [flight-docs], [templates], [textures], [payloads], [engine].

## 32. Testing

JUnit 5 exists in both modules. Core check includes boundary, coverage report
and 80% line-coverage rules (project and selected classes); configured thresholds
are not measured coverage. Runtime JUnit and a separate real-probe source set
cover different evidence. Focused mesh, splash, droplet and surface routes are
listed in [REPO_MAP.md](REPO_MAP.md). Test presence and source inspection do not
prove current behavior; report only fresh command results for checks actually run.
[core-build], [runtime-build], [verification].

## 33. Build System

Gradle wrapper + two Java modules. [dev] `test` -> `:core:check :runtime:test
:runtime:jar`; `build` -> `:runtime:jar`; `run` -> `:runtime:runClient`. Invocation
is offline/no-daemon/one-worker. Runtime archives use reproducible ordering/timestamps.
[runtime-build], [wrapper].

## 34. Development Workflow

From root: `powershell.exe -File dev.ps1 test` (logic gate, excludes JUnit tag `gl`), `testgl` (adds hardware/GL gate), `build` or `run`.
[AGENTS.md](AGENTS.md) determines the affected checks. Commands are source-verified,
not executed here. Markdown-only work needs content/path validation, not Minecraft.

## 35. Deployment

[runtime-build] produces the `vdfrunrender-next` artifact; [mod-toml] pins game /
loader requirements and ModDev configures development launch. Production/staging
installation, release distribution and rollback: UNKNOWN.

## 36. Infrastructure

Game probes require JDK/cached Gradle, prepared launch artifacts, graphics
and a probe world. No cloud/container deployment definition was found in the
maintained-tree scan. Machine-specific launcher prerequisites: [quality].

## 37. Observability

[profiler] records bounded CPU windows (LOCAL_TICK, NETWORK_TICK, PREPARE,
SUBMIT, FLUSH, RENDER), frame and compute counters. Primitive latest-sample and
monotonic sequence getters support probes without allocating snapshots. Diagnostic snapshots allocate
on demand. [gpu-timer] is separate; do not invent profiler GPU sub-stages.
[registry] logs load errors; probes write separate evidence.

## 38. Performance

OBSERVED: reusable frame/particle/trail buffers, staged compute layouts and
bounded telemetry. UNKNOWN: current bytes/tick, FPS, physical GPU acceleration
and shader-pack compatibility. Require warmed-up comparable measurements rather
than conclusions from filenames/build success. [instance], [compute-registry], [profiler], [quality].

[cpu-fallback] can skip WCSPH density/viscosity passes only when conservative
float bounds prove floor density or an inactive viscosity limiter. For eligible
dense all-pairs WCSPH with zero surface tension, [fluid-gather] uses up to three
persistent workers plus the caller. Each particle preserves its scalar subtraction
then addition order; workers stage sums and the caller commits after a synchronous
barrier. The fixed sum arrays occupy 12,288 bytes; worker setup/native stacks are
separate. Small/oversized inputs and failed teams use scalar recovery. Client
shutdown closes the pool; it is reused across instances and world resets.
These implementation facts do not establish an FPS or 5 ms performance result.

## 39. Security

Observations: operator command permission gate; server-to-client codecs;
template field/cycle/depth checks. Review those boundaries when changed.
No penetration test or security certification is claimed. [server-command], [network], [templates].

## 40. Git / Historical Context

Local Git was initialized on `main` on 2026-10-27. Its initial baseline records
the current snapshot; it does not reconstruct changes made before Git existed.
Read the actual revision with `git rev-parse HEAD`; no remote is configured by
this setup. `source-provenance.json` remains a historical import/hash inventory,
not proof of present equality. Worktrees are optional when isolation is useful.

## 41. Legacy & Dead Code

`core/package.json` / `tsconfig.json`: SUSPECTED STALE (missing archive inputs).
Old `core/targets/` are compatibility inputs, not live [caps]. Deprecated global
compute-integration methods are compatibility no-ops, not a bypass. No source
is classified CONFIRMED UNUSED. [ts-package], [ts-config], [instance], [registry].

## 42. TODO / FIXME / HACK Inventory

No TODO/FIXME/HACK/XXX/WORKAROUND/NOT IMPLEMENTED word markers found in scanned
Java/Python trees. Deprecations exist on compute compatibility methods and a
legacy Model constructor (ACTIVE compatibility API). Absence of markers does
not imply completion. [instance], [engine], [model].

## 43. Technical Debt

Resource mapping now reuses Minecraft's `FileToIdConverter("vdf", ".vdf.json")`
through one converter in `FlightDocuments`, shared with registry scanning.
The public `effectFile` helper remains the entry for impact and network fallback
lookups. Reload error/last-valid/texture-retention ownership is unchanged;
`VdfResourceMappingTest` covers the mapping and public reload boundary.

OBSERVED: npm/TypeScript manifests target absent inputs; probe launchers
hardcode machine paths. Those workflows cannot be assumed portable. Historical
rationale UNKNOWN; no refactor/upgrade performed. [ts-package], [ts-config], [verification].

## 44. Known Limitations

[registry] requires FULLBRIGHT materials and zero dissolve, and accepts only
implemented emitter/geometry combinations. For dynamic CLOTH/ROD meshes, the
registry and `CoreMeshPlayback` reject ALPHA blending; OPAQUE and ADDITIVE pass
that blend check. The source checks material stage and selected capacity /
emission constraints; this map does not assert a complete topology or V2-subset
guard. General Material V4 is disabled with only a supported
`surface.flipbook`/top-level PNG exception. Compute needs compatible GL and CPU
recovery. [registry], [mesh-playback], [caps], [compute].

## 45. Project Invariants

- Core stays free of Minecraft, loader, Mojang, LWJGL, JOML and runtime imports;
  `verifyCoreBoundary` checks sources and runtime dependency contents. [core-build]
- Core advances fluid per component and retains ordinary analytic/RK4 particle
  integration; no blanket GPU bypass in `VdfInstance.tick`. [engine], [quality]
- Visual passes use vanilla Minecraft shaders; existing compute kernels are
  simulation code. Preserve fallback, barriers, commit and cleanup. [render-types], [compute]
- Preserve `AFTER_LEVEL`, `RenderGuiEvent.Post`, panels/controls/gizmos and GUI batching. [client], [browser], [quality]
- Server timing/anchors/audience and client seed/timeline replay must remain coordinated. [server], [client-network]
- Zero steady-state allocation is a requirement to measure, not an automatic guarantee. [AGENTS.md](AGENTS.md)

## 46. Source-of-Truth Map

| Question | First source |
|---|---|
| Engineering rules / evidence | [AGENTS.md](AGENTS.md) |
| Build/runtime pins | [properties], [core-build], [runtime-build], [wrapper] |
| Data contracts | [model], [payloads] |
| Simulation ownership | [instance], [engine] |
| Accepted runtime VDF | [registry], [caps] |
| Public game integration | [api], [server] |
| Actual render state/shaders | [backend], [render-types] |
| Flow and file selection | [FLOWS.md](FLOWS.md), [REPO_MAP.md](REPO_MAP.md), then actual source |

## 47. Change Impact Map

Definition/parameters affect decoders, layout, playback, checkpoint identity and
runtime validation. Simulation affects replay/network parity. Wire/timeline edits
affect both scenes/late joins. Render edits affect selection, bounds, batches,
textures and UI. File/test selection: [REPO_MAP.md](REPO_MAP.md).

## 48. "If You Change This" Map

Capability flag -> implemented backend + validation. Compute packing ->
layout/kernel/barrier/commit coordination. Phase ownership -> deterministic replay /
checkpoint tests. Network timing -> two-client/paused late-join evidence.
Browser geometry -> matching hit regions/gizmos/markers. [quality], [verification].

## 49. Domain Glossary

VDF = authored JSON; Quick = lowered compact authoring; Definition = typed
immutable input; IR = capability-aware export; Instance = live simulation/adapter;
Frame = presentation transfer; Checkpoint = definition-bound restorable state;
Anchor = placement reference. Wake lingering state differs from ordinary particle
trails. [loader], [model], [instance], [server].

## 50. Current Work Completed

Connected source surfaces are summarized in section 9. This reconstruction
adds navigation, not release/milestone or execution certification.

## 51. Remaining Work

Product backlog UNKNOWN from inspected markers. Resolve task-specific gaps
from source/evidence before changes. Missing TS inputs and nonportable launcher
paths are recorded limitations; no application work was performed.

## 52. Known Bugs

Current investigation state is tracked in [CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md).
This source map does not turn static paths or test names into a confirmed defect
or a fix claim; reproduce and verify each item with the applicable fresh route.

## 53. Suspected Bugs

Use [CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md) for the active investigation
ledger. The contradictions below are source-level questions requiring focused
semantic tests or unit analysis; hardware/render/network outcomes still require
their own fresh evidence.

## 54. Unknowns Register

| ID | Question / inspected evidence | Current understanding / confidence | Resolution |
|---|---|---|---|
| U1 | Current suite, coverage, mesh behavior and runtime health; build/test routes and focused source/tests | UNKNOWN until fresh results are inspected | Run `:core:check` / `dev.ps1 test`; for mesh visuals also use the matching client probe |
| U2 | Real rendering / shader packs / compute hardware; backend and probe sources | Paths exist; success UNKNOWN | Selected client probes on target hardware, inspect fallback |
| U3 | Multiplayer parity / late joins; server/client source and launchers | Connected in source; current success UNKNOWN | Fresh two-client and wake probes |
| U4 | Release deployment / rollback; build and mod metadata | Artifact intent known; deployment UNKNOWN | Release/environment evidence from owner |
| U5 | Historical rationale / npm workflow; provenance and TS manifests | Archive inputs absent; history UNKNOWN; P8 inventory (2026-10-24): no in-repo npm/node/tsc consumer, decision KEEP manifests as compatibility surface for possible out-of-repo consumers, with explicit do-not-use warnings | Original archive/history or a future explicit retirement decision |

## 55. Contradictions Register

**C1 — TypeScript workflow vs supplied tree (KEEP decision, 2026-10-24).**
[ts-package] offers build/test commands and [ts-config] includes
`archive/typescript/src/**/*.ts` and tests; `core/archive/` is absent. The
wired runtime uses the Gradle Java Core. P8 inventory found no in-repo
consumer of the npm workflow (docs only warn against `npm run verify`).
Decision: keep the manifests as a compatibility surface — out-of-repo
consumers are unverified; do not delete compatibility surfaces to tidy the
tree. Do not advertise npm verification until the archive is restored or a
retirement decision lands.

**C2 — RESOLVED (2026-10-23 repair, G3a).** The authored `tear_strain` is now
canonically a stretch ratio (disabled at 0 or 1.01..100) at the JSON boundary.
`CoreMeshPlayback` (cloth) and `V2RodInstance.initFromSpec` (rod) convert
`ratio - 1` to relative strain exactly once at that boundary; the V2 solvers
(`DynamicXpbdCloth`, `BranchingCosseratRod`) keep their low-level relative-strain
semantics, and the legacy `XpbdClothSolver` path is unchanged. Regression:
`TearContractRegressionTest` (tier-1 direct relative boundary 1.49/1.50/1.51,
tier-2 authored 1.5 tears at 1.51x rest). See [soft-body], [cloth-solver],
[dynamic-cloth], [branching-rod], [v2-rod], [mesh-playback].

**C3 — RESOLVED (2026-10-23 repair, G3b).** `XpbdRodSolver.distanceConstraint`
now uses the `inverseMass(node)` accessor (nodal mass = total/nodes, pinned
endpoint w=0) like the rest of the solver and `FluidSolidCoupler`; the previous
`1 / spec.mass()` per-endpoint weighting was a bug caught by an independent
XPBD oracle (`RodMassConstraintRegressionTest`). See [legacy-rod-solver],
[branching-rod].

Different artifact versions and target capability sets are not automatically
contradictions.

**C4 — RESOLVED as named policy (2026-10-23 repair, G5).** The four decoding
paths now share one typed decoder, `definition/ForceFieldDecoder`, whose
`Policy.PARTICLE` (radius default 8, seed 0..2^31-1) and `Policy.MESH`
(radius default 64, seed 0..2^32-1, keeps the cloth `direction` axis alias)
name the previously scattered constants. Behavior of existing assets is
unchanged (parity tests in `ForceFieldPolicyRegressionTest`). See
[component-decoder], [geometry-parser], [cloth-spec], [rod-spec], [model].

## 56. Agent Safety Boundaries

[AGENTS.md](AGENTS.md) remains instructions; these maps describe source.
Read actual source/callers/tests before editing. Preserve Core/platform, render /
compute and UI ownership. Exclude generated/game data unless evidence needs it.
Do not label CPU recovery GPU success or launch clients for prose checks.
Static source presence and focused test names do not certify correctness. Use
fresh tests and probes appropriate to the claim; the current investigation
ledger is [CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md).

## 57. Reconstruction Confidence

Architecture/navigation HIGH for inspected gateways/inventory; detailed
behavior MEDIUM from targeted reads, not every line. Execution/performance /
deployment UNKNOWN; historical rationale LOW without Git. Five registered
unknowns and four contradictions (one manifest/tree mismatch, one radius-default
mismatch and two solver contract questions).

## 58. Final DNA Summary

Choose the owning module, relevant map/flow, then source/callers/tests. Keep
Core authoritative, runtime platform-specific and network replay coordinated.
Check actual capabilities and report evidence separately from unknowns.

## DNA Metadata

- Inspected date: 2026-10-23, Asia/Bangkok.
- Repository revision / branch: UNKNOWN; `.git` absent.
- Files investigated / fully read: UNKNOWN; targeted reads plus full production-path inventory.
- Production Java inventory: Core 220; Runtime 94. Counts are not inspection-depth claims.
- Major unknowns: 5. Major contradictions: 4. DNA revision: 1.1.
- Method: installed Project DNA skill; compact 58-section schema, source and configuration review.
- No build/test/client outcome is recorded by these documents; consult fresh command output before making a pass claim.

[mod]: runtime/src/main/java/dev/vdfrunrender/VdfRunRenderMod.java
[loader]: core/src/main/java/dev/archetype/vfx/core/VdfLoader.java
[validation]: core/src/main/java/dev/archetype/vfx/core/validation/JsonValidation.java
[instance]: core/src/main/java/dev/archetype/vfx/core/CoreEffectInstance.java
[engine]: core/src/main/java/dev/archetype/vfx/core/playback/PlaybackEngine.java
[mesh-playback]: core/src/main/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java
[mesh-buffer]: core/src/main/java/dev/archetype/vfx/core/MeshFrameBuffer.java
[dynamic-mesh-renderer]: runtime/src/main/java/dev/vdfrunrender/render/DynamicMeshRenderer.java
[soft-body]: core/src/main/java/dev/archetype/vfx/core/SoftBodySpec.java
[cloth-solver]: core/src/main/java/dev/archetype/vfx/core/XpbdClothSolver.java
[branching-rod]: core/src/main/java/dev/archetype/vfx/core/v2/physics/BranchingCosseratRod.java
[dynamic-cloth]: core/src/main/java/dev/archetype/vfx/core/v2/physics/DynamicXpbdCloth.java
[v2-rod]: core/src/main/java/dev/archetype/vfx/core/v2/V2RodInstance.java
[legacy-rod-solver]: core/src/main/java/dev/archetype/vfx/core/XpbdRodSolver.java
[component-decoder]: core/src/main/java/dev/archetype/vfx/core/definition/VdfComponentDecoder.java
[geometry-parser]: core/src/main/java/dev/archetype/vfx/core/definition/ParticleGeometryParser.java
[cloth-spec]: core/src/main/java/dev/archetype/vfx/core/ClothSpec.java
[rod-spec]: core/src/main/java/dev/archetype/vfx/core/RodSpec.java
[model]: core/src/main/java/dev/archetype/vfx/core/Model.java
[timeline]: core/src/main/java/dev/archetype/vfx/core/CorePlaybackTimeline.java
[cli]: core/src/main/java/dev/archetype/vfx/core/CoreCli.java
[manager]: runtime/src/main/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java
[runtime-instance]: runtime/src/main/java/dev/vdfrunrender/runtime/VdfInstance.java
[registry]: runtime/src/main/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java
[caps]: runtime/src/main/resources/assets/vdfrunrender/capabilities.json
[client]: runtime/src/main/java/dev/vdfrunrender/client/VdfRunRenderClient.java
[client-network]: runtime/src/main/java/dev/vdfrunrender/client/ClientVfxNetwork.java
[network]: runtime/src/main/java/dev/vdfrunrender/network/VfxNetwork.java
[payloads]: runtime/src/main/java/dev/vdfrunrender/network/VfxPayloads.java
[server]: runtime/src/main/java/dev/vdfrunrender/api/ServerVfxPlayback.java
[server-events]: runtime/src/main/java/dev/vdfrunrender/network/VfxServerEvents.java
[server-command]: runtime/src/main/java/dev/vdfrunrender/network/VfxServerCommand.java
[api]: runtime/src/main/java/dev/vdfrunrender/api/VfxPlayback.java
[backend]: runtime/src/main/java/dev/vdfrunrender/render/BasicRenderBackend.java
[render-types]: runtime/src/main/java/dev/vdfrunrender/render/PlaybackRenderTypes.java
[compute]: runtime/src/main/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java
[compute-registry]: core/src/main/java/dev/archetype/vfx/core/compute/ComputeRegistry.java
[cpu-fallback]: core/src/main/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java
[fluid-gather]: core/src/main/java/dev/archetype/vfx/core/compute/FluidParticleForceGatherPool.java
[browser]: runtime/src/main/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java
[browser-controller]: runtime/src/main/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java
[flight-docs]: runtime/src/main/java/dev/vdfrunrender/runtime/FlightDocuments.java
[templates]: runtime/src/main/java/dev/vdfrunrender/runtime/VisualTemplates.java
[textures]: runtime/src/main/java/dev/vdfrunrender/runtime/TextureResources.java
[profiler]: runtime/src/main/java/dev/vdfrunrender/diagnostics/VfxProfiler.java
[gpu-timer]: runtime/src/main/java/dev/vdfrunrender/render/GpuFrameTimer.java
[properties]: gradle.properties
[core-build]: core/build.gradle
[runtime-build]: runtime/build.gradle
[wrapper]: gradle/wrapper/gradle-wrapper.properties
[dev]: dev.ps1
[mod-toml]: runtime/src/main/resources/META-INF/neoforge.mods.toml
[ts-package]: core/package.json
[ts-config]: core/tsconfig.json
[quality]: .agents/skills/runrender-quality/SKILL.md
[verification]: .agents/skills/verification-before-completion/SKILL.md
