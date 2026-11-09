# RunRender Project DNA

Source-grounded overview for broader project understanding. For a bounded task,
start at [INDEX](docs/agent-memory/INDEX.md), use [REPO_MAP.md](REPO_MAP.md) to
locate code and read the relevant section of [FLOWS.md](FLOWS.md).
Read this document when the task needs broader product or domain context.
Paths are relative to the project root. Source symbols are the durable references;
recheck them after edits. `[VERIFIED]` means confirmed in source/configuration,
not that a build, game client, or performance probe passed.

Targeted refresh: 2026-11-05 and 2026-11-06, HEAD
`b01b60277d91250d5937aba1bf671274672be111` on `main`, with pre-existing modified
and untracked source. This is a working-tree analysis, not a clean-commit
reconstruction. New-agent entry and evidence metadata:
[agent memory](docs/agent-memory/INDEX.md). These refreshes re-read the current C2
lifecycle/render-failure gateways and the probe infrastructure they use; older
detailed/historical assertions outside those gateways still require task-specific
checks and are marked as retained rather than re-verified.

## 1. Project Identity

[VERIFIED] VDF RunRender Next: Java 21 Gradle multi-project with pure VFX Core
and Minecraft 1.21.1/NeoForge runtime. [settings.gradle](settings.gradle) defines
the modules; [VdfRunRenderMod][mod] defines mod ID `vdfrunrender`. Git is available;
the inspected working tree includes changes beyond the HEAD named above.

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

The source contains the routes described below. Global runtime health,
performance and production readiness are UNKNOWN. Source inspection and the
presence of focused tests do not establish a passing suite or correct client
behavior; use the fresh checks in [REPO_MAP.md](REPO_MAP.md) for claims.

Two boundaries are now source-verified and each has a bounded real-client probe
route; those are scoped routes, not project-wide readiness, and their generated
receipts are not reproduced here. First, [backend] `BasicRenderBackend.render`
recovers queued geometry from a failed pass instead of leaking it into the next
frame, and — when the supplied source is a [owned-source] instance (the default
frontend passes the backend's private one, and a caller-provided instance also
qualifies) — also aborts that source's remaining raw bytes before rethrowing; the exact
catch/flush/suppression mechanics, their limits and what is not native-tested are
in section 30. Second, [registry] reload publication is
epoch-guarded with CUSTOM_MESH bakes run per batch, and the previous valid
definition-plus-binding pair is retained on failure (section 19).

Section 9 lists the source routes. Nothing here certifies a fresh gate.

## 9. Feature Matrix

| Area | Source state | Verification surface |
|---|---|---|
| Core loading / simulation / replay | IMPLEMENTED | `tests/core/java/`, Core boundary and coverage tasks |
| Core CLOTH/ROD playback -> Runtime mesh rendering | INTEGRATED in source; behavior unverified | `CoreMeshPlaybackTest`, `MeshFrameBufferTest`, `DynamicMeshIntegrationTest`; targeted client render evidence |
| Coupled / rift / fracture V2 APIs | CODE EXISTS; regular playback integration UNKNOWN; P7 governance (2026-10-24) classifies them as standalone public branches, deliberately kept, not production playback paths | V2-specific Core tests; verify a concrete runtime path before claiming integration; maintained route/decision matrix in [REPO_MAP.md](REPO_MAP.md) core/v2 section |
| Fluid impact splash / droplet / surface | INTEGRATED in source; visual behavior unverified | Core splash tests, Runtime droplet/surface tests, fluid client probe |
| Runtime resources / local playback / browser | INTEGRATED | runtime tests; world and panel probes |
| Server timeline / client replay | INTEGRATED | multiplayer tests and two-client probes |
| Vanilla geometry / textured render passes | INTEGRATED | render tests and selected visual probes |
| Render-failure cleanup (queued-geometry recovery) | IMPLEMENTED in [backend] with a private [owned-source] plus a guarded fixed [cleanup-runner] sequence. Four bounded native cases have passed: plain one-quad `getBuffer` #2, two-type secondary drain, injected late-cleanup identity, and injected incomplete-vertex interruption. The secondary, finally and incomplete-vertex cases were re-run and passed on the final owned-source classbytes; the incomplete-vertex case now recovers to the baseline image after the abort resets the supplied `VfxBufferSource` instance (an external test-owned one in that case). The plain one-quad case's native pass pre-dates the owned-source change. The incomplete-vertex case INITIALLY reproduced a recovery failure before that abort existed; the initial RED result is retained as the historical fact that motivated the fix | `BackendFaultReportTest` + `RenderCleanupRunnerTest` + `VfxBufferSourceTest` (contract shape, runner policy and native-memory abort; none executes a real GL frame) plus the bounded `backendFaultOnly` client probe; not a general GL-fault, driver-fault or rollback guarantee |
| CUSTOM_MESH reload / fault / recovery | IMPLEMENTED via [registry] atomic pair publication | `CustomReloadFixtureTest`, `CustomReloadEvidenceTest`, and the `TextureRenderProbe.customReloadOnly` client probe |
| Optional OpenGL compute | INTEGRATED; hardware success UNKNOWN | compute tests and real context checks |

This is a source-state matrix, not a passing-test or production-readiness report.
The probe-backed rows mean the mechanism is implemented and has a real-client
evidence route; they do not generalize to every geometry, blend or GPU.
Sources: [core-build], [runtime-build], [verification], [compute], [backend], [registry].

## 10. Technology Stack

| Technology | Pin and role | Source / implication |
|---|---|---|
| Java | 21, production and tests | all three module builds (`core`, `gameplay`, `runtime`) declare the toolchain; Core uses `-Xlint:all -Werror` |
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
| `src/core/java/` | Pure Java library and CLI; canonical Core implementation |
| `src/gameplay/java/` | Pure Java skill rules (cooldown, ordering, projectile flight, targets, damage math); no Minecraft or Core dependency |
| `src/next/java/` | Minecraft, client UI, rendering, networking, server-side gameplay adapters and public adapter APIs |
| `tests/core/`, `tests/gameplay/`, `tests/next/` | JUnit source and test resources |
| `tests/client/java/` | Real-client visual, lifecycle and multiplayer probes |
| `src/next/resources/` | Mod metadata, capabilities, VDF, templates, PNGs and translations |
| `tests/fixtures/core/examples/`, `core/targets/`, `tests/fixtures/`, `examples/` | Example/compatibility input sets and resource-pack examples |
| `benchmarks/core/`, `benchmarks/next/`, `tools/` | Comparison harnesses, asset generators and client launchers |
| `.agents/skills/`, `AGENTS.md` | Engineering workflows; load relevant skills on demand |
| `README.md`, `docs/guides/`, `docs/plans/`, `docs/plans/reference/` | Documentation entrypoint, authoring guides, active technical plans and reference baselines; reference location does not imply all acceptance criteria passed |
| `.run/`, `.vscode/`, `.idea/` | IDE launch/project settings, not application domains |
| `source-provenance.json` | Historical import/hash inventory; not current verification |
| `references/` | Empty at initial inspection; not reassessed in the targeted refresh |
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
| Server callbacks | `VfxServerEvents.tick/stopped/commands`; `VfxServerCommand.register`; `SkillCommand.register` |
| Integration API | `VfxPlayback`, `ServerVfxPlayback` |
| Gameplay prototype | `/vdfskill strike` -> `GameplaySessions` -> `GameplayEngine` -> `StrikeAdapter`; sweep key (default G, rebindable) -> `SweepPayloads` -> `SweepRuntime` -> `SweepEngine` -> `SweepAdapter` |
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
2026-10-23, two probe-confirmed bugs: stale body drift reported as 0.363 units across
the gap branch — that figure came from a probe receipt which is not preserved in the
maintained tree, so treat it as a historical reading rather than a reproducible number;
stale `phaseVisits` on self-loops). Authored `tear_strain` is a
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
(cbrt/exp/log/pow/asin/acos/atan2) and `Math` sin/cos. The only recorded
justification is the historical claim in
`DeterminismMathInventoryTest`'s class Javadoc: a 2026-10-23 ThreadMXBean
measurement on JDK 21.0.12, Windows amd64, reporting `StrictMath` sin/cos
allocating ~40–64 B/call and `Math` sin/cos intrinsic/zero-alloc. That is a dated,
environment-specific claim attached to the test comment, not a current
measurement of this working tree, and this refresh did not re-measure either
side. Treat both allocation statements as unverified until re-measured. Runtime
double-buffers those snapshots and sends geometry through
`DynamicMeshRenderer` in `BasicRenderBackend`. The renderer's per-slot
component caches are keyed by `VdfInstance.renderOwnerId()` — an `AtomicLong`
value allocated once per constructed instance and unique within the process —
together with component id, phase visit, pose revision, interpolation fraction,
camera and placement origin ([dynamic-mesh-renderer], [runtime-instance]). The
owner id is what separates two effects when every other key field agrees:
`MeshWirePhaseLifecycleTest` asserts that collision precondition (equal
component id, first-visit phase, pose revision, vertex/triangle counts and
origin) while requiring the published poses to differ, then submits A → B → A
through the production renderer and checks each pass against that instance's own
immutable mesh ([tear-wire-phase-test]). This establishes a source
integration path for cloth/rod; it does not establish that all V2 facilities
(including coupled, rift or
fracture systems) are integrated. Do not conflate `core.v2` with IR versions or
the `ClothSpec`/`RodSpec` `v2` fields. [REPO_MAP.md](REPO_MAP.md),
[FLOWS.md](FLOWS.md) section 10.

Prototype gameplay module (new, separate from the older Gameplay Engine): the
`:gameplay` project ([gameplay-build]) compiles `src/gameplay/java` and holds
pure Java 21 cooldown/ordering logic only —`GameplayEngine` (per-caster
committed-before-action cooldown), `StrikeSpec` (12 blocks, 6.0 damage, 40
ticks) and `StrikeOrdering` (blocker wins ties, no hit beyond the blocker) —
with no Core, Runtime, Minecraft, NeoForge or `dev.vdfrunrender` runtime
dependency; its JUnit tests live in `tests/gameplay/java`
([gameplay-engine-test], [strike-ordering-test]). Ownership of world query,
authority, damage, VFX and lifecycle belongs to the Runtime adapter under
`src/next/java/dev/vdfrunrender/gameplay/runtime`: `GameplaySessions` keys one
engine per server identity (`MinecraftServer` instance) with the overworld
`getGameTime()` as its clock and is released by the existing
`VfxServerEvents.stopped` `ServerStoppedEvent`; `SkillCommand` registers
`/vdfskill strike` from the existing `VfxServerEvents.commands`
`RegisterCommandsEvent`; and `StrikeAdapter` does the server-side
`ClipContext`/`ProjectileUtil` ray query, vanilla `playerAttack` `hurt`, and
`ServerVfxPlayback.play` of `vdfrunrender:audit/explosion_burst` at the
resolved collision point with caught and logged presentation failure. To keep
the current IntelliJ/probe launch path, the single `unpackCore` `Sync` task is
the sole producer of `runtime/build/generated/coreClasses`, cleanly staging
both `dev/archetype/vfx/core/**` and `dev/vdfrunrender/gameplay/**` into that
shared output; one producer means rerunning it never erases the other package
and a `Sync` removes classes deleted upstream, while the Core artifact stays
standalone. Extending this prototype means a second spec/ordering rule plus
adapter wiring, not a general skill framework.

Manual sweep skill (prototype, same module, not a generic schema): the
rebindable `key.vdfrunrender.sweep` mapping defaults to unused G and the
client-only `SweepClientInput` sends only START/RELEASE/CANCEL on the separate
optional `vdfrunrender:sweep_input` channel; no target, position, tick or
damage crosses the wire. `SweepEngine`/`SweepArc`/`SweepTargets` in `:gameplay`
own charging (minimum 4 ticks, hold capped at 20 but always waiting for
release), a single pending contact per player scheduled `release + 4` server
ticks, a 40-tick cooldown committed at a valid release, and the pure sector
test (4 blocks, 90-degree total horizontal arc around the release yaw, small
explicit vertical band via target center). A short tap cancels with no
cooldown. Contacts are removed when due, so a repeated input or tick cannot
resolve twice. `SweepAdapter` reads the live caster eye/center and live target
centers once at contact, takes wall line-of-sight from a server `ClipContext`,
orders targets by entity id, rechecks each target before applying vanilla
`hurt` (armor and i-frames untouched), and reports distinct eligible/damaged/
rejected counts. `SweepRuntime` is keyed per `MinecraftServer` in
`SweepSessions`, hooks the existing `ServerTickEvent.Post`, and drops transient
charge/contact state on logout, death, respawn, dimension change and server
stop without refunding the cooldown; the client cancels only a currently held
charge on screen, focus loss, world change or disconnect and latches until a
fresh physical press, so an already released contact still resolves. Presentation uses
`ServerVfxPlayback.play` of `vdfrunrender:gameplay/sweep_arc` (bundled
ARC_BLADE XZ asset, additive Fullbright geometry, ~0.35 s) through the existing
vanilla-shader basic geometry path; that bridge runs `level.getGameTime() + 2`,
so the visual swing is
scheduled two ticks after the contact and does not feed any gameplay decision.
Known limits: one horizontal sector and one state machine, no projectile, pull,
CC or effect-authoring schema; `SweepRuntime`/`SweepAdapter` are wired but this
refresh did not run a client to verify the visual timing in-world.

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

Two render/reload flows matter for failure work and are current source:

```text
render frame:
  VdfRunRenderClient.GameEvents.render (AFTER_LEVEL) -> RENDERER.render(..., RENDERER.ownedBuffers(), ...)
      -> renderPrepared(...) builds geometry into the supplied BufferSource
         (passTypes records each RenderType touched, in order, per blend stage)
      -> per-stage buffers.endBatch(type) + profiler.flush()
  on RuntimeException|Error:
      -> for each tracked passType: buffers.endBatch(type) + profiler.flush()
         (secondary failures attached as suppressed on the original)
      -> when the supplied source IS a VfxBufferSource instance (class check, not
         the backend's private field): discardPending() drops its remaining raw
         bytes (build()+close of the unpublished tail, then
         ByteBufferBuilder.discard()) and clears its builder references; any other
         BufferSource is not discarded or closed here, though the tracked-type
         drain above still ran on it
      -> rethrow original
  finally:
      -> fixed RenderCleanupRunner sequence (11 steps, guarded one by one):
         pass-state clear, activeBuffers=null, volume count, GPU timer end,
         profiler finish/end, counted/visibility/quality releases, volume finish,
         profiling=false
      -> every step attempted; the in-flight render Throwable stays primary and
         each later NON-primary failure is attached in encounter order (the same
         non-primary reference can appear twice; only self-suppression is skipped).
         With no render failure, the first cleanup failure becomes primary.
  caller catches RuntimeException, logs, and continues to the next frame

resource reload:
  prepare: allocate reload epoch, start procedural builds, parse/validate candidates
  apply:   BAKE FIRST — bindCustomMeshes(... newProductionBakePath()) bakes CUSTOM_MESH
           once per batch (and clears the ObjLoader cache) OUTSIDE the lock;
           only then take reloadLock and run the FINAL stale-epoch guard, which
           drops this candidate if next.requestEpoch() != currentReloadEpoch;
           if still current, publish definition + every binding atomically,
           else retain the last valid pair
```

The bake-before-guard order is deliberate: a candidate that loses the epoch race
has already paid its bake cost, and the guard is what prevents a stale candidate
from publishing. This is source-order `VERIFIED`. The stale-race path itself has
headless/source evidence only, not a native probe: the custom-reload probe
exercises a sequential valid -> failing -> recovered sequence, not two competing
reloads.

The second flow explains why an instance keeps rendering after a failed reload:
old instances pin their payloads at construction, while new instances read the
current snapshot.

## 19. State Management

| Owner | State / lifetime |
|---|---|
| `VdfDefinitionRegistry` | Volatile immutable definition/error/texture snapshot per reload; reload epoch allocated in `prepare`, stale candidates dropped in `apply` |
| `VdfDefinitionRegistry` reload bindings | `prepare` starts procedural builds for SDF/metaball specs; `apply` bakes CUSTOM_MESH resources once per batch and atomically publishes definition + every binding. When an eligible replacement fails validation or one of its mesh dependencies cannot be baked, the previous definition/binding pair is retained, so an old definition is never paired with new bindings |
| `ProceduralMeshCache` | Registry-owned bounded payload store plus two internal procedural-meshing workers; keyed by epoch/content/resolution/normal mode; LRU-evicts unpinned entries, rejects revision-stale writes; the registry's `close()` (called from client `GameShuttingDownEvent`, not on world change) closes it |
| `VdfInstance` pins | At construction, retains each CUSTOM_MESH payload by strong reference per geometry (no cache pin) and pins each unique procedural cache key once; `stop()` unpins the procedural keys once (idempotent, strict no-op on repeat) and clears component buffers. The instance never re-reads the snapshot after creation |
| `PlaybackEngine` | Authoritative per-effect clocks, parameters, particles and checkpoints |
| `VdfRuntimeManager` / `VdfInstance` | Client instance ownership, attachments and frame/particle/trail/mesh buffers |
| `BasicRenderBackend` render pass | Owns per-pass `passTypes` / `passTypeSet` / `lastType` tracking, `activeBuffers` (the supplied `BufferSource`), `materials`/`fluidSurfaces` weak maps, and the counted vertex consumer; `clearPassTypes()` starts every blend stage and runs in the shared `finally`, which also nulls `activeBuffers` |
| `VfxBufferSource` (owned source) | The backend's private, lazily created `BufferSource` over exactly one `ByteBufferBuilder`; construction performs no GL work. `BasicRenderBackend.resetWorld()` closes and detaches it so a later getter creates a NEW one, `close()` closes it terminally and the getter then refuses resurrection. `discardPending()` builds and closes the unpublished raw tail, discards published results and clears builder references; `close()` is idempotent. Backend lifetime close/reset only ever act on its private field: an externally supplied `VfxBufferSource` instance keeps its own lifetime, and a non-`VfxBufferSource` source is never closed by the backend |
| `DistortionRenderPipeline` | Owns its own lazily created, viewport-resized offscreen `snapshotTarget` and destroys it in `destroyBuffers()`; snapshot sampling is pipeline state, not the caller's |
| `ServerVfxPlayback` | Server scene/timeline/recipient state; no particle simulation |
| `ClientVfxNetwork` | Pending/running synchronized client scenes and replay |
| `ComputeRegistry` / GL adapter | Backend choice, staging and compute resources |

Ownership splits by path. The production frontend at `AFTER_LEVEL` passes the
backend's own private [owned-source]. The failure-path abort is a class check
(`instanceof VfxBufferSource`), not identity with that private field, so an
externally provided `VfxBufferSource` supplied by a caller is also reset on that
path — without the backend taking lifetime ownership of it. A caller that supplies
an ordinary `MultiBufferSource.BufferSource` is not globally discarded or closed,
but the tracked-`RenderType` drain still acts on whatever buffer was provided. The
backend does not own the caller's render target or
viewport/projection scope, and after a probe their restoration is a fixture
responsibility. It is not true of every backend path. [distortion] owns a lazily
created, viewport-resized `snapshotTarget` and destroys it in `destroyBuffers()`.
The volume path splits differently: [volume] hands work to [volume-slice], which
owns its VAO/VBO, saves and restores GL state and uniforms around its own draw,
and renders into the caller's `RenderTarget` — it owns its buffers and state
restoration but not the target. Do not generalise
"the backend owns no GL state"; scope any restoration claim to the pipeline.

Sources: [registry], [procedural-cache], [runtime-instance], [engine], [manager], [server], [client-network], [compute-registry].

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

Sources: [dev], [runtime-build], [registry], [mod-toml], [verification]. The inspected
multiplayer, multiplayer-wake and wake-render launchers call
`tools/launcher_common.py::find_java_21`: RUNRENDER_JAVA, JAVA_HOME, PATH, then
Gradle-managed JDK candidates, executing `-version` and accepting major 21.
They prepare their own launch/temp environment; this is separate from `dev.ps1`.
The PowerShell helper checks the JAVA_HOME executable or searches Gradle JDK
directory names; it does not itself validate the executable's reported major.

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

One example of a reload failing *after* admission is CUSTOM_MESH (`.obj` + `.mtl`):
the OBJ preflight in [registry] scans faces/materials without reading the MTL, so
an unparsable material library fails inside the real `ObjLoader` bake instead.
That is an illustration of the preflight-versus-bake gap, not a claim that other
bake or worker paths cannot fail. Recovery semantics: the previous
definition+binding pair is retained whole, and an instance created afterwards
still pins the retained payload. Probe fixtures may author such resources in a
private pack under the existing game directory; the pack is probe-owned and must
be restored/removed by the probe, not by production code.

The textured geometry path is a separate, bounded case. Only the fixed
cone/pyramid/spline assets are in the C4 asset-reload contract; the 12 GL cases
of `TexturedSolidGlTest` (ten methods, one parameterized over cone and pyramid)
separately assert UV oracles for the cone's former mantle seam, pyramid side
faces, body and caps, plus annulus/arc-blade/ring-shell coverage. The real client
reloads `vdfrunrender:textures/vfx/orb_surface.png` — the one PNG all three C4
fixtures sample — through a probe-owned pack across three phases: original,
magenta marker, restored original. It verifies the served bytes per phase plus
image parity and reserved-equals-submitted vertex counts for each fixture, and
the spline variant is edited only in memory (width/depth/twist) so it renders a
different image from the authored one ([texture-probe],
[textured-solid-gl-test]). Those checks cover the listed fixtures and the
recorded client environment; they are not a global visual, GPU-compatibility or
performance claim. [custom-reload-fixture-test], [custom-reload-evidence-test].

## 27. Background Jobs & Async Systems

Game callbacks drive simulation. [registry] uses resource prepare/apply and
volatile snapshot publication. One *scoped* worker pool exists for procedural
meshing: [procedural-cache] is owned by the registry, deduplicates in-flight mesh
builds per cache key, runs them on two daemon threads, and rejects work when its
bounded `ArrayBlockingQueue` (16) is full; publication is epoch-guarded and
completion callbacks run outside the publication lock. Client shutdown closes it
through the registry owner; world change does not. Core's fluid gather pool is a
separate bounded executor, not part of this cache. Python probes launch real
background clients. No standalone queue/worker service, scheduler or daemon
process is established. [client], [server-events], [verification].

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

Render failures form a separate, deliberately narrow path in [backend]. A
`RuntimeException|Error` from `renderPrepared` is not converted into a silent
no-op: the pass first flushes the `RenderType`s it already touched so queued
complete geometry is drawn in the frame that produced it, then — when the source
it was handed is a [owned-source] instance — aborts that source's remaining raw
bytes, then rethrows the original exception. The client render
callback, `VdfRunRenderClient.GameEvents.render`, catches `RuntimeException` only — it logs that
and continues to the next frame; an `Error` still propagates out of the callback,
so do not promise logging or recovery for every throwable. Consequences to keep
in mind when changing this code:

- It recovers queued geometry *for one pass*; it does not roll back blend stages
  that already flushed, and it is not a transactional frame abort.
- The typed abort is selected by class (`instanceof VfxBufferSource`), not by
  identity with the backend's private field. It therefore also resets an
  externally provided `VfxBufferSource` instance, while never taking lifetime
  ownership of it: backend close/reset act only on the private field. A
  non-`VfxBufferSource` source is not globally discarded or closed by this
  policy, but the tracked-`RenderType` drain still runs on whatever buffer was
  provided. Do not read the recovery result as a guarantee for arbitrary
  supplied sources.
- Cleanup-loop failures are attached with `addSuppressed` (guarded against
  self-suppression) and the loop *attempts* the remaining tracked types. Any of
  those attempts can itself fail; there is no guarantee that every type drains.
- Cleanup failures raised elsewhere in the `finally` now run through the fixed
  `RenderCleanupRunner` sequence, which guards each step: the in-flight render
  Throwable stays primary and every later NON-primary failure is attached
  as suppressed in encounter order — the same non-primary reference can be
  attached more than once; only self-suppression of the primary is skipped.
  With no render failure the FIRST cleanup failure becomes primary. All steps
  are still attempted, objects/types are never wrapped, and the profiler
  `failed` flag still reflects only the RENDER outcome; it cannot
  retroactively report a late cleanup failure.
- One bounded injected-cleanup case passed on a real client: the plain one-quad
  primary render fault plus two cleanup faults injected AFTER
  real cleanup actions completed (an early `RuntimeException` after the GPU-timer
  step, a late non-fatal `Error` after the quality release). The original render
  sentinel escaped as the SAME object, both exact injected objects were suppressed
  in that order, all eleven real steps were observed in order `[0..10]`, and the
  healthy recovery frame matched the baseline image byte-for-byte. This is
  INJECTED contract coverage: the throws occur at an observation boundary after a
  successful real action, so it is not a naturally reproduced driver/profiler
  failure, not proof of recovery from a physically failing cleanup operation, and
  not recovery from a fatal VM error. Source is [cleanup-runner] and [fault-probe],
  with contract tests in [cleanup-test] and [fault-test].
- One bounded secondary-cleanup case has been exercised on a real client and
  passed: two distinct ALPHA `RenderType`s were tracked, `getBuffer` #3 threw the
  primary, the first cleanup `endBatch` threw the injected secondary, and the
  remaining textured type still drained. The original exception escaped as the
  SAME object with exactly one SAME suppressed secondary, both attempts occurred
  in `getBuffer` order, and the healthy recovery frame matched the baseline image
  byte-for-byte. Source is [fault-probe] with contract tests in [fault-test].

  The exact shape matters when reading that result. The first cleanup throw landed
  on the plain-color type, which vanilla had ALREADY auto-flushed when the source
  switched to the PNG type; what the loop then still had to drain was the queued
  PNG builder. So this proves that a failing cleanup attempt does not prevent the
  remaining queued type from draining, and that the original identity survives
  with one suppressed secondary. It does NOT prove what happens when the failed
  plain-type cleanup had itself left pending geometry behind — that condition was
  never established for this case and remains untested — nor all-types-throw,
  shader or draw failures, or rollback of already-flushed stages. Re-run of this
  neighbor on the final owned-source classbytes reproduced the same facts.

- One bounded incomplete-vertex case now PASSES on a real client. It is enabled by
  the opt-in `incompleteVertexFault` option under the existing `backendFaultOnly`
  probe, which records its receipt as faultCase `incompleteVertexMissingColor`. One
  real ALPHA plain billboard went through a forwarding test consumer that let the
  real `BufferBuilder` accept the position and then threw a stable primary before
  Color reached the builder (one accepted position, one blocked Color). The same
  backend and the same source ran the baseline, fault and recovery frames with no
  fixture-side reset, drain or recreation, and the session supplied a test-owned
  external [owned-source] instance (not the backend's private field). Primary
  identity was preserved; the only suppressed failure
  was vanilla's `IllegalStateException: Missing elements in vertex: Color` raised
  by the real tracked-type drain, so that drain DID fail. After the drain attempts
  the backend aborted that source (one attempted, one completed abort), the
  recovery frame matched the baseline image and pixel count byte-for-byte, the
  pending-builder map and last-shared-type were empty, B/B2 stayed byte-identical,
  and FBO bindings and viewport were restored, GL reported no error, and closes completed cleanly. Thirteen
  backend-ownership lifecycle observations also passed (lazy stable getter,
  distinct per-backend sources, world reset closing and replacing the private
  source, terminal close refusing resurrection, an externally supplied source
  left open because the backend never owned its lifetime).

  A separate canary in the same run shows the abort is not a global clear: a
  real Minecraft-global `BufferSource` (not a `VfxBufferSource`) queued the same
  four-vertex control quad through the existing wrapper counter, was left
  byte-identical and still drawable after the VFX abort, and GL had no error.

  The INITIAL RED result is retained as history, not erased: before the owner
  abort existed, this same injected condition reproduced a recovery failure — the
  square visibly stretched into a triangle while primary identity, map/type
  bookkeeping and GL checks all passed. The byte mechanism was then SOURCE-INFERRED,
  not measured with pointer introspection: pinned vanilla
  `MultiBufferSource.BufferSource.endBatch` removes the map entry before
  `build()`, and the missing-element `build()` throws before any bytes are
  published, so the incomplete vertex's bytes remain in the shared native buffer
  and can be read by a later batch. Pending-map 0 / `lastSharedType` false and
  GL error 0 never proved native byte cleanliness, which is why the fix discards
  the raw tail rather than trusting them.

  Scope: this is controlled-injection coverage of one incomplete-vertex
  interruption against a supplied `VfxBufferSource` (a test-owned external
  instance), not an observed normal-valid-VDF bug, not a
  general builder/shader/draw matrix, not a physical driver failure or a fatal-VM
  guarantee, and not a claim that arbitrary shaders or all geometry recover.
  Source is [owned-source], [backend] and [fault-probe], with contract tests in
  [fault-test] and [buffer-test].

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

JUnit 5 exists in all three modules (`tests/core`, `tests/gameplay`, `tests/next`).
Core check includes boundary, coverage report
and 80% line-coverage rules (project and selected classes); configured thresholds
are not measured coverage. Runtime JUnit and a separate real-probe source set
cover different evidence. Focused mesh, splash, droplet and surface routes are
listed in [REPO_MAP.md](REPO_MAP.md). Test presence and source inspection do not
prove current behavior; report only fresh command results for checks actually run.
[core-build], [gameplay-build], [runtime-build], [verification].

Runtime coverage is report-only, so treat it as visibility rather than a gate:
JaCoCo is applied to the `runtime` project with `classDirectories` deliberately
narrowed to `sourceSets.main.output.classesDirs`, because bundled Core classes
arrive through `sourceSets.main.output.dirs` and would otherwise inflate Runtime
figures. The `benchmark` task sets `jacoco.enabled = false` on itself, because
instrumentation would change the timings that task exists to measure. The
logic/GL/benchmark test populations are separated by JUnit tags (`test` excludes
`gl` and `benchmark`; `testGl` includes `gl`, excludes `benchmark`; `benchmark`
is its own run). [runtime-build]

Bounded evidence: several areas have both a report-shape contract test and a
real-client probe mode. They are complementary and neither alone proves the
other. Relevant pairs are `BackendFaultReportTest` with the `backendFaultOnly`
probe, `BackendIsolationReportTest`/`IsolationFixturePreflightTest` with the
`backendIsolationOnly` probe, and `CustomReloadFixtureTest`/
`CustomReloadEvidenceTest` with the `customReloadOnly` probe. The validators
judge recorded report shape only; they cannot establish that a native frame,
flush or PNG actually occurred, nor do they execute the production render loop.

Bounded cloth-tear evidence follows the same split. `MeshTearRenderProbe` runs in
a real client against an existing world (offscreen captures; no manual UI or
gameplay input) and records one fixed authored fixture: a 9x9 pinned cloth with
authored `tear_strain` under the fixed force, `VdfInstance.restore` republishes
the saved checkpoint into both mesh buffers, a second instance restored from that
checkpoint is compared against the unrestored live instance at matched fixed
ticks, the restored frame renders through the renderer's pose-revision cache
invalidation, and the series is captured as PNGs. `DynamicMeshRenderer`
interpolates a mesh frame pair only when vertex count, topology revision and
`phaseVisit` all match; a phase re-entry can repeat counts and local topology
numbers, so visit identity is part of that compatibility contract and the phase
captures pin it offscreen. The fixture's TOP_EDGE pins are the authored grid row
0 identities, resolved on the activation mesh before any tick; the verifier
requires those original pinned coordinates to stay bit-fixed while the body
moves and tears, and does not claim identity for duplicate torn vertices. Wire
captures are vanilla DEBUG_LINES frames whose ordered submission is compared
against the published edge endpoints (6 line vertices per live triangle), and
the phase-before/transition captures require the transition fractions to render
one current visit while the primed old pose differs.
`tools/run-mesh-tear-probe.py --verify-only <dir>` re-verifies that recorded
report and decodes the PNGs: pre and post differ in decoded content, interp
equals post under the topology transition, and restored-pre equals pre. It also
checks submitted vertex counts against triangle counts for the pre/post filled
captures, wire captures and phase captures. Geometry
bounds are published as float32 values cast to JSON decimal text, so the verifier
compares recorded and bound at float32 precision — JSON boundary handling, not a
widened tolerance. A normal (non-`--verify-only`) launcher run prints and then
writes into a fresh unique report child directory per launch, because the client
helper unlinks `result.json` and the PNGs in the directory it is given; preserved
report directories are not reused. The checks cover this fixed fixture; they do
not establish general stable-topology interpolation, manual input, performance or
shader-pack behavior. Re-run the relevant checks after changes. [tear-probe],
[tear-verifier], [tear-test], [tear-checkpoint-test], [tear-wire-phase-test],
[dynamic-mesh-renderer], [verification], [quality].

## 33. Build System

Gradle wrapper + three Java modules (`core`, `gameplay`, `runtime`, per
[settings]). [dev] `test` -> `:core:check :gameplay:check :runtime:test
:runtime:jar`; `testgl` adds `:runtime:testGl`; `build` -> `:runtime:jar`;
`run` -> `:runtime:runClient`. Invocation
is offline/no-daemon/one-worker. Runtime archives use reproducible ordering/timestamps.
[runtime-build], [wrapper].

## 34. Development Workflow

From root: `powershell.exe -File dev.ps1 test` (logic gate, excludes JUnit tags `gl` and `benchmark`), `testgl` (adds GL correctness tests on the target GPU; timing benchmarks run separately), `build` or `run`.
[AGENTS.md](AGENTS.md) determines the affected checks. Commands are source-verified,
not executed here. Markdown-only work needs content/path validation, not Minecraft.

## 35. Deployment

[runtime-build] produces the `vdfrunrender-next` artifact; [mod-toml] pins game /
loader requirements and ModDev configures development launch. Production/staging
installation, release distribution and rollback: UNKNOWN.

## 36. Infrastructure

Game probes need JDK/cached Gradle, prepared launch artifacts and graphics.
Whether a *world* is required depends on the mode: world probes (the `-P*Probe`
paths that quick-play into `probe-world`) need a probe world, while the supported
title-screen modes do not — they need the launch overrides described below. No
cloud/container deployment definition was found in the maintained-tree scan.
Machine-specific launcher prerequisites: [quality].

Probe infrastructure notes that matter when reusing it. The probe source set
(`tests/client/java`) is only added to the mod when a `-P<name>Probe` Gradle
property is present (build.gradle `probeProps`), and that property also performs
launch configuration in `runtime/build.gradle` — it is not a passive switch:

- `-PdynamicMeshProbe` additionally adds
  `--quickPlaySingleplayer probe-world --width 640 --height 480`, i.e. it enters
  a world.
- `-PtextureProbe` selects its own game directory, `run-texture-probe`.

The title-screen modes used for bounded fault/isolation/custom-reload evidence
therefore rely on temporary launcher overrides (an init script that rewrites the
game directory to `run-world-probe` and strips the quick-play arguments), plus a
JVM property that turns the mode on. **A JVM mode flag alone does not override the
Gradle arguments or game directory**; without the launch override the client still
takes the property-driven world/quick-play path. Supported title modes include
`DynamicMeshRenderProbe`'s `backendAllocationOnly`, `backendIsolationOnly` and
`backendFaultOnly`, and `TextureRenderProbe`'s `customReloadOnly`. Reuse an
existing probe and game directory rather than adding a world or server; each mode
writes to its own report subdirectory and must not overwrite another's receipts.

Report directories under `build/reports/...` are generated output. A relative
output property set on the client command line resolves against the *client*
working directory (the game directory), not the repository root, so launchers
must pass an absolute path or resolve it on the consumer side. Probe launchers are
temporary development tooling; they are not part of the shipped mod.

## 37. Observability

[profiler] records bounded CPU windows (LOCAL_TICK, NETWORK_TICK, PREPARE,
SUBMIT, FLUSH, RENDER), frame and compute counters. Primitive latest-sample and
monotonic sequence getters support probes without allocating snapshots. Diagnostic snapshots allocate
on demand. [gpu-timer] is separate; do not invent profiler GPU sub-stages.
[registry] logs load errors; probes write separate evidence.

[visibility] keeps its last-selection counters as primitives and materialises the
immutable `Stats` snapshot lazily once per selection, so repeated hot-path reads
share one instance. `feedSelection(profiler)` is the non-allocating bridge used
by the profiling path. [backend] uses a fastutil `ObjectOpenHashSet` for O(1)
`RenderType` dedup plus an ordered `ArrayList` for the actual ordered flush,
replacing the previous `LinkedHashSet` whose per-node and iterator costs were the
concern — the `RenderType` references themselves are not boxed either way. These
are structural allocation-reduction changes visible in source; they are not a
measured zero-allocation guarantee.

The counting consumer measures a different thing from the frame image: it counts
vertices emitted by the *current* render attempt, and the profiler adds the
failed-frame flag alongside that count. It is not evidence of the actual draw
batch contents — historically a stale quad from a previous failure could still be
present in the image while the counter reported only the current frame's
vertices. Treat vertex counters and rendered pixels as independent witnesses.

## 38. Performance

OBSERVED: reusable frame/particle/trail buffers, staged compute layouts and
bounded telemetry. UNKNOWN: current bytes/tick, FPS, physical GPU acceleration
and shader-pack compatibility. Require warmed-up comparable measurements rather
than conclusions from filenames/build success. [instance], [compute-registry], [profiler], [quality].

Zero steady-state allocation is a requirement to measure, not a standing result.
The strict "exact zero whole-backend" gate (K4) remains OPEN on the CURRENT
renderer. One clean no-JFR re-measurement was run on the final owned-source
`AllocationSession` with the existing `backendAllocationOnly` mode over its frozen
workloads (empty control, textured-particles, cloth-and-rod,
aerodynamic-air-tunnel). Each of the three runs per scene opens its own session,
warms 10,000 unmeasured backend calls, then measures 1,000 calls of the real
`BasicRenderBackend.render` path inside the vanilla pipeline, with setup, tick,
clear, readback and reporting outside every measured window. Collection succeeded
with the allocation counter available and its diagnostic negative control positive
(263,168 bytes over 64 positive samples; excluded from K4), every non-empty scene
genuinely submitting vertices and producing captures (556 / 2,640 / 7,904
vertices), and every measured run non-zero at 1,664 / 1,664 / 1,600 bytes per
call — so K4 stays OPEN as NONZERO, verifiable from the retained raw sample
arrays, and no zero-allocation, FPS or improvement claim is made. The empty
control measured zero with zero vertices and zero pixels, which is a control
result, not a gate pass. This is a bounded frozen-workload backend-call window
only: it says nothing about tick/render totals, FPS, GPU throughput, shader packs
or other geometries, and the cleanup runner's own allocation test is not a K4
result.

That ThreadMXBean run was clean, without JFR. An older diagnostic JFR session
(pre-dating the owned-source change) on the then-current source sampled allocation
stacks that reach `BasicRenderBackend.render` through the measured render loop, and
those stacks ran through vanilla `ShaderInstance.setDefaultUniforms` sampler-name
construction and through `MultiBufferSource.BufferSource` batch objects
(`BufferBuilder`/`ByteBufferBuilder.Result`). It is retained only as
allocation-site diagnostic history: it is not a measurement of the current owner
or of all allocations, not exact byte attribution, and not proof of
exhaustiveness — sampled weights and TLAB refill sizes are not per-call byte
counts, and the measured loop shares one caller method with unmeasured warmup and
capture work, so only stacks whose caller line is the measured loop were counted.
Own-code sightings such as `RenderBounds` AABB construction and the
materials-cache factory lambda appeared in warmup stacks only and are not proven
steady-state culprits. Strict whole-backend K4 therefore stays OPEN and unmet; no
zero, performance, shader-pack or global claim follows. What the JFR located are
vanilla sites reached through the caller-supplied batch contract in [backend];
this paragraph records that boundary, not a selected fix. Sources: [fault-probe],
[scene-session].

[cpu-fallback] can skip WCSPH density/viscosity passes only when conservative
float bounds prove floor density or an inactive viscosity limiter. For eligible
dense all-pairs WCSPH with zero surface tension, [fluid-gather] uses up to three
persistent workers plus the caller. Inside each particle, the two loops process
partner indices two at a time: both independent partner computations finish before
any accumulator update, then their contributions are applied in ascending partner
order as in the scalar loop — lower indices subtract, upper indices add. Odd tails
keep the original single-partner computation, and each per-pair float expression
(including its `0.0f * r` terms, square root, division, `< h2 && > 1e-8f` cutoff
and signed zero behavior) is unchanged. Physics, timestep, counts, seed, viscosity,
lifetime, worker partitions and ownership are unchanged; workers still stage
sums and the caller commits after a synchronous barrier. The fixed sum arrays
occupy 12,288 bytes; worker setup/native stacks are separate. Small/oversized
inputs and failed teams use scalar recovery. Client shutdown closes the pool; it
is reused across instances and world resets. These implementation facts do not
establish an FPS, whole-lifecycle zero-allocation or 5 ms performance result.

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

The 2026-11-04 text search found an active explicit limitation in
`VdfDefinitionRegistry.validateInternal`: SPLINE_MESH metric texture repeat/scroll
is rejected with a "not implemented" diagnostic. Search patterns and scope are
recorded in [risks](docs/agent-memory/RISKS_AND_UNKNOWNS.md). Deprecations on
compute compatibility methods remain compatibility surfaces. This is not an
exhaustive defect inventory. [instance], [engine], [registry].

## 43. Technical Debt

Resource mapping now reuses Minecraft's `FileToIdConverter("vdf", ".vdf.json")`
through one converter in `FlightDocuments`, shared with registry scanning.
The public `effectFile` helper remains the entry for impact and network fallback
lookups. Reload error/last-valid/texture-retention ownership is unchanged;
`VdfResourceMappingTest` covers the mapping and public reload boundary.

The npm/TypeScript manifest warning is retained as an earlier finding, not a
fresh consumer/absence audit. Launcher JDK discovery has changed as described in
section 24; prepared classes, launch arguments, worlds and graphics remain
environment prerequisites. Historical rationale UNKNOWN. [ts-package], [ts-config], [verification].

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
- The intended behavior on a render-pass throw is to *attempt* draining the pass's
  tracked types in order, then — for any supplied source that is a `VfxBufferSource`
  instance — abort that source's remaining raw bytes, then to *attempt* every fixed
  cleanup step, rethrowing the original exception object with later non-primary
  failures suppressed. This is a narrow mechanism, not an unconditional guarantee:
  individual drains or cleanup actions can still fail, the per-pass drain still
  cannot promise that every tracked type drains, and a non-`VfxBufferSource`
  source is not globally discarded by this policy (its tracked-type drain still
  runs). See section 30. [backend], [owned-source], [cleanup-runner]
- Reload publication is atomic per definition: a definition is never paired with
  another reload's bindings, and a failed candidate keeps the last valid pair.
  [registry]
- The backend's private owned buffer source is created lazily, is stable until a
  world reset or terminal close, is closed exactly once by those owners, and is
  never resurrected after a terminal close. `resetWorld()` closes and detaches
  it so the next getter returns a new instance. Lifetime close/reset touch only
  that private field: an externally supplied `VfxBufferSource` instance is
  neither closed nor owned by the backend (the failure path may reset it by
  class), and a non-`VfxBufferSource` source is never closed by it.
  [backend], [owned-source], [buffer-test]
- The backend borrows the caller's render target and viewport/projection scope
  without owning them; restoring those after an exception is the caller's/fixture's
  job. Specialized pipelines
  ([distortion]'s snapshot target, volume path) do own their own offscreen/GL
  state and clean it up themselves — scope restoration claims to the path in
  question. [backend], [client], [distortion]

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
from source/evidence before changes. Recheck the historical TS warning and current
launcher prerequisites for related work. The render-failure guard and the bounded
cleanup-runner extraction described in sections 18/30 are implemented; broader
product work is not implied.

Known open work in the render-failure area, derived from the section 8/30
boundaries rather than a product plan:

1. The bounded secondary-cleanup, injected-cleanup and incomplete-vertex cases are
   native-proven on the final owned-source classbytes (section 30). The earlier
   incomplete-vertex RED result was fixed by aborting the supplied
   `VfxBufferSource`'s pending raw bytes after the tracked-type drain (selected by
   class, so an external instance also qualifies); the recovery policy for that
   condition is therefore no longer pending. That case does not prove recovery for
   a non-`VfxBufferSource` supplied source, whose tracked-type drain runs but whose
   bytes are never globally discarded by this policy, and the failing plain-type
   cleanup in the secondary case never had pending data. Still unproven: every
   tracked type throwing, shader/draw
   failures, a physically failing cleanup operation, and any rollback of
   already-flushed stages.
2. The fixed cleanup sequence is now guarded, so a cleanup throw no longer masks
   the original render identity in the covered path. What remains open is
   verification of those failures under real driver/resource faults rather than
   injected boundaries. This is a source-and-injected-evidence boundary, not a
   reproduced driver defect.
3. On 2026-11-06 (Asia/Bangkok) the user manually tested the listed non-fluid assets
   (`audit/texture_sparks`, `audit/texture_halo`, `test/mesh_cloth`,
   `test/mesh_whip`, `audit/aero_sphere`; namespace `vdfrunrender`) and accepted
   their current practical performance, asking that performance work on those
   groups stop for the present work; `audit/fluid_drop` was the only rejected
   group, so remaining performance effort goes there. This is a qualitative
   manual acceptance with no FPS numbers, not a benchmark: it does not make the
   formal K4 exact-zero gate pass, whose latest frozen-workload capture stays
   NONZERO, so K4 optimization is deprioritized rather than relabelled PASS. It
   also does not accept untested feature backlog/distortion/volume work or prove
   the original K1 stress budget, and changes no budget/protocol/physics/workload.
   That "remaining effort goes there" direction is superseded on 2026-11-07
   (Asia/Bangkok) by RR-USER-PERF-DEFER: the user temporarily defers ALL
   performance optimization, including fluid and the K1/K4 gates, and moves
   correctness/lifecycle work first. The current fluid candidate is preserved
   as-is (no revert) and no benchmark/JFR/CPU/GPU performance run is part of this
   scope. This is a deferral, not a waiver: K1 is not certified/NOT VERIFIED and
   K4 stays measured NONZERO/unmet (not an exact-zero PASS); existing evidence is
   retained and no performance claim is added. Feature backlog (OBJ UV/material,
   spline wave/morph, dynamic SDF, MaterialV4, distortion/volume) remains outside
   this scope.
4. K4's strict exact-zero whole-backend gate remains OPEN on the current source.
   The bounded no-JFR re-measurement on the final owned source (section 38)
   collected valid non-zero data on the existing frozen workloads, so the gate is
   unmet rather than unmeasured; no exact byte attribution or improvement claim
   follows, and the cleanup runner's own allocation test is not a K4 result. The
   older diagnostic JFR only located observed allocation sites (vanilla shader
   sampler uniforms and buffer batches) in the measured call path on the earlier
   source; it is historical diagnostic evidence, not a measurement of the current
   owner or of all allocations.

## 52. Known Bugs

The recorded render-failure finding is conditional and, on the current owned-source
classbytes, no longer reproduces as a failure. An opt-in `backendFaultOnly` probe
case injects an incomplete-vertex interruption (a real builder accepts a position,
then Color is blocked); before the owner abort existed, the recovery image came
out wrong even though primary identity, map/type bookkeeping and GL checks passed
(section 30). That initial RED result is retained as history. When the supplied
source is a `VfxBufferSource` instance — the default frontend passes the backend's
private one, and an externally provided instance also qualifies — the pass now
discards that source's leftover raw bytes after the tracked-type drain, and the
same injected case recovers to the baseline image byte-for-byte. A supplied source
that is not a `VfxBufferSource` is not globally discarded or closed by this policy,
though its tracked-type drain still runs. This remains injected coverage of one
interruption: it does not
establish a normal-valid-VDF trigger, does not cover a non-`VfxBufferSource`
supplied source, and is not a general builder, shader,
driver or fatal-VM guarantee.
The 2026-11-04 uncertainty ledger is
[RISKS_AND_UNKNOWNS.md](docs/agent-memory/RISKS_AND_UNKNOWNS.md);
[CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md) is the earlier Core audit and is
kept as a historical record of dated findings, not as the active ledger. This source
map does not turn static paths or test names into a confirmed defect or a fix claim;
reproduce and verify each item with the applicable fresh route.

## 53. Suspected Bugs

Use the current uncertainty register, [RISKS_AND_UNKNOWNS.md](docs/agent-memory/RISKS_AND_UNKNOWNS.md),
for open questions and their recheck triggers. The older
[CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md) records historical findings and
its own scope disclaimers. The contradictions below are source-level questions
requiring focused semantic tests or unit analysis; hardware/render/network outcomes
still require their own fresh evidence.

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
fresh tests and probes appropriate to the claim; the current uncertainty register
is [RISKS_AND_UNKNOWNS.md](docs/agent-memory/RISKS_AND_UNKNOWNS.md), and the older
[CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md) remains historical.

## 57. Reconstruction Confidence

Architecture/navigation is source-grounded for the inspected gateways and current
filename inventory; detailed behavior comes from targeted reads, not every line.
GLOBAL execution health, performance and deployment remain UNKNOWN; nothing here
certifies them across all behavior. Git is available, but historical
rationale was not reconstructed from commit messages. The current uncertainty
register is [RISKS_AND_UNKNOWNS.md](docs/agent-memory/RISKS_AND_UNKNOWNS.md);
older repair narratives above are retained historical claims, not rerun evidence.

The 2026-11-05 refresh re-read current source for: `BasicRenderBackend.render`
catch/cleanup and its `finally` order, the `VdfRunRenderClient.GameEvents.render` caller,
`VdfDefinitionRegistry` reload epoch/`apply`/atomic pair publication/`close`,
`VdfInstance` pin ownership, `RenderVisibility` counters and lazy stats, the
runtime JaCoCo scope and tag separation, and the probe modes in
`DynamicMeshRenderProbe` / `TextureRenderProbe` with their bounded contract tests.
Those claims are `VERIFIED` at source/config level, separate from execution
outcomes. The 2026-11-06 refresh records bounded real-client evidence in section 30
and bounded allocation measurements in section 38; both are scoped to their fixtures
and the tested renderer. Neither certifies global runtime health, other
GPU/shader-pack configurations or performance. Generated receipts
are tied to their launcher and source identity; further relevant edits require
fresh verification.

## 58. Final DNA Summary

Choose the owning module, relevant map/flow, then source/callers/tests. Keep
Core authoritative, runtime platform-specific and network replay coordinated.
Check actual capabilities and report evidence separately from unknowns.

## DNA Metadata

- Initial inspection: 2026-10-23; targeted refreshes: 2026-11-04, 2026-11-05 and 2026-11-06, Asia/Bangkok.
- Repository: HEAD `b01b60277d91250d5937aba1bf671274672be111`, branch `main`, dirty working tree including untracked code; commit alone does not reproduce this analysis.
- Files investigated / fully read: UNKNOWN; targeted reads plus full production-path inventory.
- Production Java inventory is recomputed in [REPO_MAP.md](REPO_MAP.md); counts are not inspection-depth claims.
- The 2026-11-05 pass covered the C2 lifecycle/render-failure/reload gateways, runtime test/coverage configuration and probe infrastructure; other sections retain their earlier claims.
- Targeted refresh covers build, loading, lifecycle/checkpoints, rendering/compute, network and UI gateways. See agent memory for scope and recheck triggers.
- Method: installed Project DNA skill; compact 58-section schema, source and configuration review.
- DNA records bounded real-client evidence in section 30 and bounded allocation
measurements in section 38 from the 2026-11-06 refresh; neither certifies global runtime
health or performance. The 2026-11-05 prose-only inspection ran no Gradle task, client
probe or benchmark. Consult fresh command output before making any pass claim, and
re-run the applicable gates after further relevant edits.

[mod]: src/next/java/dev/vdfrunrender/VdfRunRenderMod.java
[loader]: src/core/java/dev/archetype/vfx/core/VdfLoader.java
[validation]: src/core/java/dev/archetype/vfx/core/validation/JsonValidation.java
[instance]: src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java
[engine]: src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java
[mesh-playback]: src/core/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java
[mesh-buffer]: src/core/java/dev/archetype/vfx/core/MeshFrameBuffer.java
[dynamic-mesh-renderer]: src/next/java/dev/vdfrunrender/render/DynamicMeshRenderer.java
[soft-body]: src/core/java/dev/archetype/vfx/core/SoftBodySpec.java
[cloth-solver]: src/core/java/dev/archetype/vfx/core/XpbdClothSolver.java
[branching-rod]: src/core/java/dev/archetype/vfx/core/v2/physics/BranchingCosseratRod.java
[dynamic-cloth]: src/core/java/dev/archetype/vfx/core/v2/physics/DynamicXpbdCloth.java
[v2-rod]: src/core/java/dev/archetype/vfx/core/v2/V2RodInstance.java
[legacy-rod-solver]: src/core/java/dev/archetype/vfx/core/XpbdRodSolver.java
[component-decoder]: src/core/java/dev/archetype/vfx/core/definition/VdfComponentDecoder.java
[geometry-parser]: src/core/java/dev/archetype/vfx/core/definition/ParticleGeometryParser.java
[cloth-spec]: src/core/java/dev/archetype/vfx/core/ClothSpec.java
[rod-spec]: src/core/java/dev/archetype/vfx/core/RodSpec.java
[model]: src/core/java/dev/archetype/vfx/core/Model.java
[timeline]: src/core/java/dev/archetype/vfx/core/CorePlaybackTimeline.java
[cli]: src/core/java/dev/archetype/vfx/core/CoreCli.java
[manager]: src/next/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java
[runtime-instance]: src/next/java/dev/vdfrunrender/runtime/VdfInstance.java
[registry]: src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java
[procedural-cache]: src/next/java/dev/vdfrunrender/runtime/ProceduralMeshCache.java
[caps]: src/next/resources/assets/vdfrunrender/capabilities.json
[client]: src/next/java/dev/vdfrunrender/client/VdfRunRenderClient.java
[client-network]: src/next/java/dev/vdfrunrender/client/ClientVfxNetwork.java
[network]: src/next/java/dev/vdfrunrender/network/VfxNetwork.java
[payloads]: src/next/java/dev/vdfrunrender/network/VfxPayloads.java
[server]: src/next/java/dev/vdfrunrender/api/ServerVfxPlayback.java
[server-events]: src/next/java/dev/vdfrunrender/network/VfxServerEvents.java
[server-command]: src/next/java/dev/vdfrunrender/network/VfxServerCommand.java
[api]: src/next/java/dev/vdfrunrender/api/VfxPlayback.java
[backend]: src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java
[render-types]: src/next/java/dev/vdfrunrender/render/PlaybackRenderTypes.java
[compute]: src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java
[compute-registry]: src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java
[cpu-fallback]: src/core/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java
[fluid-gather]: src/core/java/dev/archetype/vfx/core/compute/FluidParticleForceGatherPool.java
[browser]: src/next/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java
[browser-controller]: src/next/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java
[flight-docs]: src/next/java/dev/vdfrunrender/runtime/FlightDocuments.java
[templates]: src/next/java/dev/vdfrunrender/runtime/VisualTemplates.java
[textures]: src/next/java/dev/vdfrunrender/runtime/TextureResources.java
[profiler]: src/next/java/dev/vdfrunrender/diagnostics/VfxProfiler.java
[gpu-timer]: src/next/java/dev/vdfrunrender/render/GpuFrameTimer.java
[properties]: gradle.properties
[settings]: settings.gradle
[core-build]: core/build.gradle
[runtime-build]: runtime/build.gradle
[gameplay-build]: gameplay/build.gradle
[gameplay-engine-test]: tests/gameplay/java/dev/vdfrunrender/gameplay/GameplayEngineTest.java
[strike-ordering-test]: tests/gameplay/java/dev/vdfrunrender/gameplay/StrikeOrderingTest.java
[gameplay-skill-command]: src/next/java/dev/vdfrunrender/gameplay/runtime/SkillCommand.java
[gameplay-strike-adapter]: src/next/java/dev/vdfrunrender/gameplay/runtime/StrikeAdapter.java
[sweep-engine]: src/gameplay/java/dev/vdfrunrender/gameplay/SweepEngine.java
[sweep-arc]: src/gameplay/java/dev/vdfrunrender/gameplay/SweepArc.java
[sweep-targets]: src/gameplay/java/dev/vdfrunrender/gameplay/SweepTargets.java
[sweep-runtime]: src/next/java/dev/vdfrunrender/gameplay/runtime/SweepRuntime.java
[sweep-adapter]: src/next/java/dev/vdfrunrender/gameplay/runtime/SweepAdapter.java
[sweep-payloads]: src/next/java/dev/vdfrunrender/network/SweepPayloads.java
[sweep-client-input]: src/next/java/dev/vdfrunrender/client/SweepClientInput.java
[sweep-asset]: src/next/resources/assets/vdfrunrender/vdf/gameplay/sweep_arc.vdf.json
[wrapper]: gradle/wrapper/gradle-wrapper.properties
[dev]: dev.ps1
[mod-toml]: src/next/resources/META-INF/neoforge.mods.toml
[ts-package]: core/package.json
[ts-config]: core/tsconfig.json
[quality]: .agents/skills/runrender-quality/SKILL.md
[verification]: .agents/skills/verification-before-completion/SKILL.md
[visibility]: src/next/java/dev/vdfrunrender/render/RenderVisibility.java
[quality-planning]: src/next/java/dev/vdfrunrender/render/RenderQuality.java
[fault-probe]: tests/client/java/dev/vdfrunrender/render/DynamicMeshRenderProbe.java
[scene-session]: tests/client/java/dev/vdfrunrender/render/SceneRenderProbe.java
[owned-source]: src/next/java/dev/vdfrunrender/render/VfxBufferSource.java
[buffer-test]: tests/next/java/dev/vdfrunrender/render/VfxBufferSourceTest.java
[cleanup-runner]: src/next/java/dev/vdfrunrender/render/RenderCleanupRunner.java
[cleanup-test]: tests/next/java/dev/vdfrunrender/render/RenderCleanupRunnerTest.java
[distortion]: src/next/java/dev/vdfrunrender/render/DistortionRenderPipeline.java
[volume]: src/next/java/dev/vdfrunrender/render/VolumeRenderPipeline.java
[volume-slice]: src/next/java/dev/vdfrunrender/render/VolumeSliceGlPass.java
[custom-reload-fixture-test]: tests/next/java/dev/vdfrunrender/render/CustomReloadFixtureTest.java
[custom-reload-evidence-test]: tests/next/java/dev/vdfrunrender/render/CustomReloadEvidenceTest.java
[texture-probe]: tests/client/java/dev/vdfrunrender/render/TextureRenderProbe.java
[textured-solid-gl-test]: tests/next/java/dev/vdfrunrender/render/TexturedSolidGlTest.java
[fault-test]: tests/next/java/dev/vdfrunrender/render/BackendFaultReportTest.java
[custom-mesh-renderer]: src/next/java/dev/vdfrunrender/render/CustomMeshRenderer.java
[custom-mesh-resources]: src/next/java/dev/vdfrunrender/runtime/CustomMeshResources.java
[tear-probe]: tests/client/java/dev/vdfrunrender/render/MeshTearRenderProbe.java
[tear-verifier]: tools/run-mesh-tear-probe.py
[tear-test]: tools/tests/test_mesh_tear_probe.py
[tear-wire-phase-test]: tests/next/java/dev/vdfrunrender/render/MeshWirePhaseLifecycleTest.java
[tear-checkpoint-test]: tests/next/java/dev/vdfrunrender/render/MeshTearRuntimeCheckpointTest.java
