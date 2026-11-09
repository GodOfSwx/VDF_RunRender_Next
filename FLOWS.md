# RunRender behavior flows

Source-grounded traces, initially inspected 2026-10-23; targeted refresh
2026-11-04 at HEAD `b01b60277d91250d5937aba1bf671274672be111` plus pre-existing
modified/untracked source. Select the relevant section through
[INDEX](docs/agent-memory/INDEX.md) and [REPO_MAP.md](REPO_MAP.md).
`[VERIFIED]` below means source-confirmed; it does not prove
correctness, suite status, or client behavior. [REPO_MAP.md](REPO_MAP.md) maps
changes to focused tests and probes.

Evidence/edge notation for this refresh: **D** = a direct call visible in a
method body; **E** = NeoForge event registration/subscriber; **C** = registered
callback/interface implementation; **R** = reflection. These are source traces,
not runtime tracing or an AST call graph. Stable flow IDs: RR-FLOW-LOAD (§1),
LOCAL (§2), TICK (§3), RENDER (§4), COMPUTE (§5), NETWORK (§6–7), UI (§8),
CHECKPOINT (§9), MESH (§10). Their snapshot/date/status are this paragraph's
metadata; status is **xác minh từ code** for the named refreshed gateways.
Recheck when the section's entry, state owner, validation or output contract changes.
Test links identify source assertions, not results. Older detailed numeric and
repair-history claims retained below require task-specific rechecking.

## 1. Resource input -> usable definition

Owner: [VdfDefinitionRegistry][registry]. Entry: client reload listener registration
in [VdfRunRenderClient][client], then `prepare` / `apply`.

1. Scan resource-manager `vdf` files ending in `.vdf.json`; derive each effect ID
   from namespace and path through Minecraft `FileToIdConverter("vdf", ".vdf.json")`.
   `FlightDocuments.EFFECT_FILES` is shared by registry listing/file-to-ID and
   public `FlightDocuments.effectFile` ID-to-file mapping. Template files still
   use `vfx_templates/<path>.json`. Read JSON, collecting per-resource I/O errors.
2. [FlightDocuments.resolve][flight] expands an optional `runrender` resource
   composition into Core Quick VDF. [VisualTemplates][templates] loads the shared
   visual, applies overrides/layers and rejects unknown fields, cycles and
   inheritance deeper than its configured limit (16 resources).
3. [VdfLoader.load][loader] enters [DefinitionLoader][definition-loader] and typed
   definition/parameter decoders, including [AirTunnelSpec][air-spec],
   [GroundCompressionSpec][ground-spec] and the fluid
   [FluidImpactSplashSpec][fluid-impact-splash-spec] setting.
   [AuthoringPipeline][authoring] lowers compact authoring before live playback.
   [JsonValidation][json] provides strict JSON
   primitives: at most 4,000,000 characters, nesting limit 64, finite numbers,
   duplicate-key and trailing-content rejection for this Core parsing path.
4. Require `Definition.id` to match the resource ID. Registry `validate` checks
   [live capabilities][caps] with [CoreCompiler.analyze][compiler] plus implemented
   runtime exceptions/restrictions. Live capabilities include `CLOTH` and `ROD`.
   Registry validation requires FULLBRIGHT materials and zero dissolve; dynamic
   meshes reject ALPHA blending and accept OPAQUE or ADDITIVE at that check.
   Core acceptance alone does not establish render-backend acceptance.
5. [TextureResources][textures] validates referenced PNGs and image dimensions;
   a flipbook atlas must provide at least 2 x 2 pixels per cell. Image results
   are cached during the reload.
6. Publish a copied immutable registry snapshot containing definitions, errors,
   textures and revision. `apply` retains previous valid definitions for IDs
   whose new version failed. It reconciles active instances against surviving IDs
   and logs load/error counts.

Current mesh-resource branch (**D**, inside registry prepare/apply): `prepare`
allocates a reload epoch, invalidates procedural cache revision, decodes and
preflights custom OBJ resources, then builds procedural METABALL/SDF meshes via
`buildProceduralMeshes` (async cache builders, joined before prepare returns).
`apply` creates a production bake callback, binds custom meshes, validates against
the candidate bindings and publishes under the reload-epoch guard. This mutates
registry snapshot/bindings and procedural-cache state, not an active Core graph.
`CustomMeshBaker` delegates to NeoForge OBJ loading/baking; the injected
`CustomMeshBakePath` is a **C** edge, not proof of a physical bake in JUnit.
Inspect [VdfDefinitionRegistry][registry] `prepare`, `apply`,
`applyCustomMeshSnapshot`, `buildProceduralMeshes`, plus
[CustomMeshResources](src/next/java/dev/vdfrunrender/runtime/CustomMeshResources.java),
[CustomMeshBaker](src/next/java/dev/vdfrunrender/runtime/CustomMeshBaker.java) and
[ProceduralMeshCache](src/next/java/dev/vdfrunrender/runtime/ProceduralMeshCache.java).
Source checks: `CustomMeshProductionFlowTest`, `ProceduralMeshIntegrationTest`,
`ProceduralMeshCacheTest`, `VdfResourceMappingTest` in `tests/next/java`.

Admission is capability-dependent: shipped [caps] includes `GPU_PARTICLE`,
CUSTOM_MESH, METABALL_MESH and SDF_MESH. Development
`-PdistortionPreview` / `-PvolumePreview` add launch capabilities through
`VdfDefinitionRegistry.launchCapabilities`; they do not change the manifest or
enable VOLUME_FIELD_V2. Pass them through either entry point —
`powershell.exe -File dev.ps1 run -Property distortionPreview=true` or
`.\gradlew.bat :runtime:runClient -PdistortionPreview=true`. Read `validateInternal`,
`VolumeSubsetPolicy` and the matching tests before claiming admission of a
particular definition.

Failure behavior: malformed/unsupported new resources get error entries; an
invalid replacement can retain its last valid definition and texture metadata.
A resource removed from the pack is different from an invalid replacement.
Missing bundled capabilities fail registry initialization. Template/texture errors
are resource errors, not a reason to silently expand supported features.

Important acceptance limits: FULLBRIGHT; zero dissolve; supported geometry and
particle combinations. General Material V4 remains disabled, with an explicitly
implemented `surface.flipbook` exception. See `validate`, not just JSON flags.

Changing this flow: inspect loaders, registry, composition, texture tests, shared
flight/template tests and capability tests. Do not run asset generators as a
read-only diagnostic; they write source resources.

### Core parameter and expression ownership

`DefinitionLoader` delegates to `VdfParameterBinding`; `VdfAuthoringPreparation`
lowers Quick/gameplay and paths, validates parameter defaults/ranges/mutability,
then resolves load-bound fields before typed decoding. `Definition.toVdfJson()`
retains authored-form VDF, with bound defaults reflected for load-bound variants;
`executableJson()` holds resolved execution input.
`CoreCompiler.toIrJson()` consumes the executable view. These views and effective
parameter defaults have different purposes and must not be substituted for one another.

`VdfParameterResolver` recognizes geometry programs by kind and immediate field
after lowering. It preserves runtime references throughout nested expressions
and spline control-point vectors. Scalar channels include sphere radius,
cube size, pyramid base/height, cone radius/height, billboard width/height,
annulus radii, arc/shell centerline radius/width, hull length/radial scale and
spline width/depth/twist/wave channels. Ring-shell height, particle-tier base size,
SDF primitive radii and topology/count fields remain load-bound numeric data.
The similarly named fields do not share a blanket runtime rule.

`VdfLoader.bind` merges a partial patch into the bound definition's defaults.
Only a changed load-bound dependency triggers recompilation; unchanged values
use the immutable value path. A live instance keeps runtime-only updates in its
active slots without replacing its Definition. Changing a parameter declared
`STRUCTURAL` on that instance rejects with `CORE_PARAMETER_REBUILD_REQUIRED`.
Field rebind and validation precede commit; variants use a per-definition LRU
bound of 64. Durable checkpoints require the matching authored definition identity
and restore active slot values separately from authored defaults.
Cube/pyramid dimensions validate [0.000001,100] at load and parameter update;
their temporal presentation checks retain the existing (0,100] interval.

`ScalarProgram.isBatchCompatible` and `ExpressionBatches` support 25 of 29
opcodes. SMOOTHSTEP, POW, MOD and PROCEDURAL intentionally use scalar fallback.
`ExpressionParityContractTest` checks the opcode matrix, lane boundaries, offsets,
tails, lazy branches and independent math expectations; `ParameterRebindContractTest`
checks program ownership, partial/no-op/invalid updates, cache eviction and replay.
Error ordering across multiple invalid lanes and rollback of partial batch output
are not guaranteed. This audit does not establish cross-platform determinism.

## 2. Local request -> live client instance

Owners: [VfxPlayback][api], [VdfRuntimeManager][manager], [VdfInstance][runtime-instance].

```text
Java request / browser selection
 -> resource lookup + parameter binding + runtime validation
 -> capacity checks + attachment/collision setup
 -> one VdfInstance wrapping one CoreEffectInstance
 -> manager-owned active list
```

`VfxPlayback` checks client-thread ownership. The manager provides fixed, moving,
projectile, arc, attached and beam entry paths. These choose runtime placement /
motion helpers while simulation state stays in [CoreEffectInstance][instance].
Manager constants currently limit effects (64), configured particles (131,072)
and ribbon points (65,536); read its actual accounting before altering capacity.

The runtime instance owns previous/current frame and particle buffers, particle
indexes, Core interpolation helpers, attachment motion, ribbons, particle features
and wake-related presentation helpers. Instance construction/setup may allocate;
do not equate that with the steady-state allocation requirement.

Failure behavior: unavailable definitions, unsupported parameters or exhausted
budgets reject creation. Browser callers surface a controller error string.
Manager ticking catches per-effect runtime failures, stops/removes the failed
effect and logs it. Public Java APIs should retain their thread contract.

## 3. Client tick -> Core step -> new presentation buffers

Entry: `VdfRunRenderClient.GameEvents.tick(ClientTickEvent.Post)`.

1. On level identity change, stop active instances, replace the collision query,
   clear browser preview/repeat and marker state, reset network scene/profiler /
   renderer state and close existing compute resources.
2. When a level exists and the game is unpaused, tick network playback first,
   then local manager playback with `0.05` seconds, then browser repeats.
3. The manager skips externally clocked network instances. Their network adapter
   is responsible for stepping them; otherwise a synchronized effect would advance
   twice in one game tick.
4. `VdfInstance.tick` samples runtime attachment/world inputs, manages previous /
   current outputs and advances its Core owner. Runtime collision adapters supply
   platform input; they do not make Core depend on Minecraft.
5. `CoreEffectInstance.advance` delegates to [PlaybackEngine][engine]. Its
   [CorePhaseMachine][phase] coordinates clocks, component activation, emission,
   signals and transitions. Advancement is split at lifecycle boundaries and
   force-particle fixed-step boundaries.

   This is a **D** facade call followed by **C** calls through the
   `CorePhaseMachine.Runtime` implementation constructed by `PlaybackEngine`.
   The callbacks process particle events and coordinate motion, optional
   `CoreGpuParticlePlayback`, fluid and mesh boundaries. Authoritative mutation
   includes phase clocks/status/visits, particle pools/RNG, event queue and solver
   state. This is not a Minecraft event bus inside Core.
6. [CoreParticleMotion][particle-motion] handles ordinary force integration;
   [CoreFluidSimulation][fluid] advances fluid per authored component over live
   particle intervals. [CoreMeshPlayback][mesh-playback] steps authored cloth and
   rod components and writes their state into [MeshFrameBuffer][mesh-buffer].
   A mesh component only simulates while the current composition phase
   contains it (phase-membership gate in CoreMeshPlayback.updateActiveStates);
   authored `tear_strain` is a stretch ratio converted once at that boundary
   into the V2 solvers' relative-strain form. `DynamicXpbdCloth` splits
   structural edges (stretch compliance) from quad diagonals (shear
   compliance), and direct V2 steps fail fast beyond 4096 substeps.
   Core applies [FluidImpactSplash][fluid-impact-splash] from fluid collision
   events. Compute participation follows section 5 below.
7. Fill reusable component, particle, trail and mesh outputs; render interpolates
   them between ticks. Snapshot allocation APIs and caller-owned buffer APIs serve
   different use cases.

Important distinction: `CoreEffectInstance.update(dt)` advances and returns an
immutable snapshot; `advance(dt)` plus `snapshotInto` / particle/trail buffer
methods is the reusable-buffer route. [CoreEffectInstance][instance] documents
caller synchronization requirements; do not sample and mutate concurrently.

Completion: Core lifecycle completion does not necessarily mean a runtime effect
is visually empty. `VdfInstance.isFinished` accounts for lingering ribbons,
particles and wake/presentation tails. Stop/retention/culling changes must preserve
those tails. No blanket GPU switch may suppress ordinary Core integration.

## 4. Presentation buffers -> visible world / GUI output

Entry: [client] world rendering at `RenderLevelStageEvent.Stage.AFTER_LEVEL`.

```text
active VdfInstances + camera + partial tick + matrices/frustum
 -> BasicRenderBackend.render / renderPrepared
 -> visibility/quality selection + interpolated bounds and poses
 -> component / particle / ribbon / dynamic mesh / specialized wake and fluid geometry
 -> VertexConsumer + PlaybackRenderTypes
 -> batch flush
```

Dynamic mesh presentation follows the source route
`CoreMeshPlayback -> MeshFrameBuffer -> VdfInstance -> DynamicMeshRenderer`.
`BasicRenderBackend` submits interpolated cloth/rod meshes alongside its other
geometry. `FluidDroplet` validates sphere-fluid presentation and
`FluidSurfacePresentation` prepares fluid surfaces. Their source presence does
not establish client-visible correctness; use the focused tests and fresh client
evidence listed in [REPO_MAP.md](REPO_MAP.md).

[BasicRenderBackend][backend] uses [RenderVisibility][visibility], [RenderQuality][quality]
and geometry/material helpers. [CoreFrameInterpolator][interpolator] and particle
indexes preserve identity between previous/current samples. A missing/new particle
must follow the defined interpolation policy, not arbitrary array-index pairing.

For untextured annulus, arc blade and ring shell, `BasicGeometryRenderer` evaluates
the current sample's two geometry dimensions against `ParametricBasicMesh`
coefficients before scale/basis/camera transforms. `BasicGeometryTopology` supplies
the reservation and emitted counts; arc/shell retain their authored two-dimensional
topology. The per-backend `ParametricBasicMeshCache` bounds coefficient payload to
32 MiB and metadata to 256 entries. A full cache uses analytic emission; resource
revision, world reset and backend close clear cached topology. This path does not
establish textured mesh/UV support or measured allocation/performance results.

`RenderBounds` also encloses pyramid, cone, annulus, arc blade and ring shell
using the displayed sample, geometry plane, component scales and attachment
basis. Visibility and quality can therefore use finite conservative bounds for
these shapes; arc/shell still keep authored topology. The normal Runtime target
now admits annulus/arc/shell in XY/XZ/YZ (`geometryPlane=true`).
`GeometryPlaneCapabilityTest` exercises normal registry/manager admission, quality
and recording submission for all nine combinations, with ordered plane transforms,
vertex enclosure and exact reservation counts. An explicit capability-off target
still rejects all six non-XY combinations. Real-client visual acceptance is separate.

[PlaybackRenderTypes][render-types] configures vanilla Minecraft visual shaders and
blend/depth/render types. Textures, flipbook frames and material-frame helpers feed
the chosen draw paths. Specialized renderers (aerodynamic shock, ground compression,
air tunnel, sheath, dome, flow cut, fluid surface) are presentation adapters; their
existence does not automatically integrate every V2 Core solver.

[CountingVertexConsumer][vertices] and [VfxProfiler][profiler] account for submitted
work. CPU stage timing is separate from [GpuFrameTimer][gpu-timer]. Diagnostic
snapshot allocation is on demand; a zero-allocation rendering claim still needs
measurement after warmup and capacity growth.

The client captures camera/projection state for marker overlays. The GUI overlay
runs at `RenderGuiEvent.Post`. The browser uses [VdfGuiSpriteBatch][gui-batch] and
normal GUI batching. Preserve panels, sliders, hit regions, gizmos and marker
coordinates together.

Failure/cleanup: the client render callback logs runtime render failures.
World reset releases relevant session state; shutdown closes renderer/compute
and resets `ComputeRegistry` to CPU. Inspect backend `try/finally` and state
restoration when changing render passes. Only actual target-client captures can
establish visual or shader-pack compatibility.

## 5. Optional compute -> authoritative commit or CPU recovery

Owners: Core [ComputeRegistry][compute-registry] and runtime
[Gl43ComputeBackend][compute].

1. Registry defaults to the CPU backend. Client setup registers the GL adapter;
   GL 4.3 capability check controls initialization.
2. Core exposes neutral compute layouts/contracts. A dispatch receives staged
   state, not permission to independently mutate unrelated live playback state.
3. Available backend work runs using the appropriate buffers/layouts. GL code
   owns SSBO resources, bindings, synchronization/barriers and restoration of
   touched GL state. Fluid ping-pong ownership must remain coherent.
4. Commit successful results through the authoritative Core bridge only after
   required validation. Unavailable/failed compute must take the existing CPU
   path; do not publish partially written/invalid state.
5. CPU WCSPH may prove density clamping and non-limiting viscosity weights
   before skipping their pair passes. The eligible zero-surface-tension force
   path uses [FluidParticleForceGatherPool][fluid-gather] for 256–1024 particles
   when workers are available. Each particle subtracts canonical `(i,p)` forces
   by ascending `i`, then adds `(p,j)` forces by ascending `j`, preserving scalar
   float order. Workers write only three bounded sum arrays; the caller drains
   the generation before copying results, integrating and committing. Failure
   disables the team until explicit cleanup and takes the scalar path without
   publishing partial sums.
6. Close native resources on the owning render-thread lifecycle paths. CPU
   workers persist through world resets and are joined at game shutdown.

The registry dispatch contract and runtime adapter's APIs must be traced together
when changing a kernel. Ordinary particles retain Core analytic/RK4 integration;
fluid is scheduled per component. Deprecated
`setComputeForceIntegrationActive` / `isComputeForceIntegrationActive` compatibility
methods do not activate a global integration override.

Do not merge the authored `GPU_PARTICLE` route with all compute APIs:
`CoreGpuParticlePlayback` calls `GpuParticleSimulator.stepParticle` for its
regular playback route. `GpuParticleSimulator.stepWithBackend` exposes another
route to `ComputeRegistry.stepParticles`; production playback use of that
overload was not established in this survey. Fluid's verified production path
is `CoreFluidSimulation.advance` -> `ComputeRegistry.stepFluid` -> staged result
validation/commit. See [RR-RISK-COMPUTE](docs/agent-memory/RISKS_AND_UNKNOWNS.md#rr-risk-compute).

Read shader source, pack/commit code, barrier calls, fallback return values and
tests as one change scope. CPU fallback is valid recovery but not evidence of a
successful physical GPU dispatch. Registration is not evidence of acceleration.

## 6. Server request -> scheduled payload -> client reconstruction

Owners: [ServerVfxPlayback][server], [SyncServerState][server-state],
[VfxPayloads][payloads], [ClientVfxNetwork][client-network], [SyncClientScene][client-state].

1. Caller enters `ServerVfxPlayback` on the server thread. Validate lifetime,
   request, parameter declarations and attachment target as applicable. Default
   lifetime contract is bounded by `VfxPayloads.MAX_LIFETIME_TICKS` (currently
   1,200 ticks); moving wakes can require a longer minimum to retain their tail
   and are rejected if that exceeds the maximum.
2. Create ID and `EffectSpawn`. Schedule start at **`level.getGameTime() + 2`**,
   with an end tick and initial timeline. The server stores control/timing state;
   it does not integrate visual particles or load PNGs.
3. [VfxServerEvents][server-events] calls server playback each post-tick. Check
   anchor identity/liveness. Build dimension clocks and viewers whose connections
   support all required channels.
4. `SyncServerState.tick` filters recipients by effect dimension. A newly entering
   recipient gets a current `Start` snapshot; existing audience members do not
   get a repeated Start every tick. Expiry or invalidated anchors produce Stop.
5. [VfxNetwork][network] registers protocol **3** play-to-client `Start`, `Stop`,
   `Control` codecs/handlers using NeoForge's optional registrar. Registration
   itself is unconditional; the viewer check requires all three channels.
   Common registration avoids resolving physical-client classes on dedicated servers.
6. `ClientVfxNetwork` routes payloads to its `SyncClientScene`, resetting on world
   changes. Other-dimension starts and already-stopped IDs are ignored.
7. The client factory requires initialized registry resources, obtains the same
   effect and seed, resolves attachments and creates a normal Core-backed runtime
   instance. It marks that instance **externally clocked**.
8. The scene computes authoritative age from timeline and world time, replays
   parameter history at the correct simulation ages and catches up in 0.05-second
   steps. Current caps are **40 steps/effect and 160 total steps/client tick**.
   Presentation remains hidden until the instance reaches target age.

Waiting vs failure: registry revision zero or an unresolved matching attachment
can return no playback yet and retry later. A missing effect after registry
initialization throws/logs a playback error. Finished/invalid playback and expiry
follow explicit retirement/stop paths. Stop tombstones prevent late starts from
resurrecting recently stopped IDs; do not remove that ordering protection casually.

Late join does not transfer the server's particle state: it transfers enough
spawn/timeline input for local reconstruction. Equal seed, resources, historical
parameters, placement inputs and simulation age are part of parity; network
arrival time alone must not become simulation time.

Edges: common mod registration -> payload-registration event is **E/C**;
`VfxNetwork.register` -> codec/handler registration and server API -> scene state
are **D**; installed consumer handlers -> `ClientVfxNetwork` are **C**.
The server's VFX timeline ownership says nothing about where gameplay collision,
trajectory or damage should be simulated. A gameplay field needs its own
server-authoritative contract; the current server-side gameplay simulation lives
in `src/next/java/dev/vdfrunrender/gameplay/runtime/` and is ticked from the same
`VfxServerEvents` hook, but its payload contract is not designed yet. The active
registrar uses protocol `"3"` and the `VfxPayloads` JavaDoc now says `Protocol 3`
too — the earlier "Version 2" comment drift was fixed 2026-11-05.

## 7. Pause / resume / parameter changes / stop

Server: API calls or operator `vdfserver` commands enter [server]. Command access
requires level 2 in [server-command]. `pause`, `resume` and `updateParameters`
modify [server-state] at authoritative age and deliver a new Control timeline.
[NetworkParameters][network-parameters] validates declared runtime-editable values.
Current parameter history is bounded (`VfxTimeline.MAX_CHANGES`, 32 updates).

Client: [client-state] accepts only newer compatible revisions in the same
dimension. It validates age/order/history-prefix consistency before accepting
Control. A timeline requiring reconstruction can rewind/recreate playback;
historical patches are reapplied at the proper steps. A caught-up paused effect
stays visible without advancing its simulation age.

[ClientVfxNetwork][client-network] does not apply a new parameter patch to an
already COMPLETED Core graph; existing particle tails keep prior values. Stop
removes active/retired scene entries and stops live playback. Server stop and
expiry deliver Stop to the audience; world changes reset local tracking.

Changing controls requires paused late-join and recovery tests, not only a
single forward-running happy path. Keep `Start/Stop/Control`, timeline revisions,
parameter declaration validation and stop ordering consistent at both ends.

## 8. Browser preview / placement / authoring controls

F8 is registered by [client] and opens [VdfEffectBrowserScreen][browser] when
the current screen/world conditions permit. Commands are another local entry.
The screen delegates lookup/search, preview tracking, repeat, placement and
trajectory mode to [VdfPlaybackBrowserController][browser-controller].

The controller selects fixed/attached/projectile/arc playback through the manager.
For placement changes it can create a fresh instance, replay elapsed effect time
and collapse interpolation, then stop the prior preview. Exceptions become a
displayable error. Repeats restart completed previews; world unload clears preview
and repeat records.

Keep [VdfPlaybackInteraction][interaction], placement, layout/surface, gizmo
projection, marker overlay and sprite batch behavior aligned. Local preview is
not automatically a server-authoritative effect. A source-correct UI layout still
needs real panel interaction evidence after behavior changes.

## 9. Core checkpoint / seek / offline CLI

Owner: [CorePlaybackTimeline][timeline] and [CoreEffectInstance][instance]. This is
the Core checkpoint/journal facility; distinguish it from network `VfxTimeline`.

`CorePlaybackTimeline` records ordered input events and periodic checkpoints,
saving an initial state. Defaults are a 32-journal-entry interval, a maximum of 64
checkpoints and a configured 64 MiB budget. Default FULL mode derives its count
limit from estimated checkpoint size; DELTA mode also checks packed payload bytes.
This is not a measured heap cap. Seek restores the nearest earlier checkpoint
and replays journal inputs; editing after a seek can branch the journal.

`checkpoint` / `restore` delegate to [CoreCheckpointRestore][restore] and the
opaque playback checkpoint. The checkpoint carries `meshState`, including cloth
and rod snapshots managed by [CoreMeshPlayback][mesh-playback]. Restore checks
definition identity, authored source and compatible capacities/layout before
applying state. Portable JSON export uses
[CoreCheckpointCodec][checkpoint-codec], currently schema 10 with an executionRevision of the physics law (schema <=9 checkpoints are rejected with CORE_CHECKPOINT_REVISION)
fingerprint; it refuses export for external surface-provider geometry. Do not
assume serialization covers arbitrary native/platform resources.

Separate diagnostic output (**D**): `CoreEffectInstance.Checkpoint.writeRawState`
-> `PlaybackCheckpoint.writeRawState` ->
[RawStateWriter](src/core/java/dev/archetype/vfx/core/playback/RawStateWriter.java).
The `determinism-stream schema=3 capture=raw-typed` stream records immutable
checkpoint state with raw typed bits; it is not durable checkpoint schema 10 and
is not the hot-path frame output. `DeterminismBundleMain` and
`tools/determinism_bundle.py` use this diagnostic surface; inspect
`RawStateWriterTest` and `DeterminismBundleTest` before extending state families.
`BufferCheckpoint.capture/restoreInto` uses **R** over public supported-buffer
fields at checkpoint boundaries; do not mistake text references for direct
field-by-field calls or assume newly added fields need no checkpoint review.

[CoreCli][cli] supports validate/migrate/compile/simulate. Compile can analyze a
target capability file and emit versioned IR; it is not a guarantee that Runtime
renders the authored feature. Simulate runs Core and writes snapshot/particle /
trail JSON as appropriate. Argument/I/O errors caught by `run` are printed with
nonzero exit. Prefer reusable Core APIs for hot paths rather than the CLI's
allocating JSON diagnostics.

## 10. Core V2 source integration boundary

The regular playback source path handles authored `CLOTH` and `ROD` geometry:
`PlaybackEngine` owns [CoreMeshPlayback][mesh-playback], which constructs
[V2ClothInstance][v2-cloth] / `V2RodInstance` and publishes mesh snapshots;
`VdfInstance` double-buffers them and `BasicRenderBackend` calls
`DynamicMeshRenderer`. This is an established source bridge for cloth/rod, with
focused tests listed in [REPO_MAP.md](REPO_MAP.md); runtime correctness still
needs fresh suite and client evidence.

Coupled cloth/rod, spatial rift, fracture, and other V2 APIs have Core sources
and tests, but their regular playback/renderer integration is not established by
this route. Do not infer that all V2 topology, solver features or configurations
are admitted from the cloth/rod bridge. The inspected guards establish the
explicit material, blend, emission and buffer-capacity checks only; inspect the
actual implementation before making a narrower subset claim. See
[REPO_MAP.md](REPO_MAP.md) for source and test gateways.

P7 solver-route governance (2026-10-24) keeps this boundary explicit:
production playback registers colliders through `CoreMeshPlayback`
(`initFromSpec` paths); `V2CoupledClothRodInstance` / `V2SoftBodyCoupler`
is a standalone cloth–rod branch; legacy `XpbdClothSolver` / `XpbdRodSolver`
(including its optional `CosseratRodSolver`) and `FluidSolidCoupler` are
public standalone APIs with in-memory state snapshots but no durable
checkpoint codec integration in the current source. `V2RodInstance.initFromSpec`
rejects declarative `RodSpec` Cosserat/torque/rest-twist tensors; programmatic
tensor junctions use materialFrames. The maintained route/decision matrix
lives in [REPO_MAP.md](REPO_MAP.md) (core/v2 section).

## 11. Verification routing

Read [AGENTS.md](AGENTS.md) and the matching implementation before executing:

| Affected behavior | Required evidence route |
|---|---|
| Java/runtime change | `powershell.exe -File dev.ps1 test` (logic gate: `:core:check`, `:gameplay:check`, `:runtime:test`, `:runtime:jar`; tag `gl` excluded); inspect test/report/JAR outcomes |
| Gameplay rule change | `:gameplay:check` inside the same gate, plus the affected `tests/gameplay` case; no automatic boundary task guards this module |
| Core boundary | `:core:verifyCoreBoundary` / `:core:check` through wrapper |
| World/panel/burst behavior | corresponding `:runtime:runClient -P...Probe`, real observations |
| Multiplayer replay | `python tools/run-multiplayer-probe.py`; inspect `validate_checkpoints` for common-tick and each required seed-group threshold, plus client-success validation |
| Wake controls / late joins | `python tools/run-multiplayer-wake-probe.py`, fresh lifecycle evidence |
| Wake rendering | `python tools/run-wake-render-probe.py`, fresh captures and telemetry |
| CLOTH/ROD source bridge | Core mesh playback/frame tests plus Runtime `DynamicMeshIntegrationTest`; selected real-client render probe for visual claims |
| Fluid splash / droplet / surface | Core splash tests plus Runtime droplet/surface tests; fresh fluid render probe for visual claims |
| Allocation/performance | warmed-up comparable workload, hardware/backend/fallback recorded |
| These Markdown files | source/path/symbol/inventory checks; no game launch needed |

The inspected multiplayer, multiplayer-wake and wake-render launchers discover
and validate JDK 21 through `tools/launcher_common.py::find_java_21`; they still
need prepared classes/resources/Core bundle, ModDev argument files, writable
temporary/report paths and a usable probe world/graphics environment.
Read the selected script and [runrender-quality][engineering-quality] before running.
Reports are under `runtime/build/reports/{multiplayer-probe,multiplayer-wake-probe,wake-render-probe}`.
Old reports, compilation and CPU fallback cannot establish a fresh visual,
network or physical-GPU success claim.

Static source links and test names are navigation evidence only. They do not
establish that a behavior is correct or that a current check passed. See
[CORE_AUDIT_SYNTHESIS.md](CORE_AUDIT_SYNTHESIS.md) for the investigation ledger;
confirm any behavior claim against its source and fresh applicable checks.

[registry]: src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java
[client]: src/next/java/dev/vdfrunrender/client/VdfRunRenderClient.java
[flight]: src/next/java/dev/vdfrunrender/runtime/FlightDocuments.java
[templates]: src/next/java/dev/vdfrunrender/runtime/VisualTemplates.java
[loader]: src/core/java/dev/archetype/vfx/core/VdfLoader.java
[definition-loader]: src/core/java/dev/archetype/vfx/core/definition/DefinitionLoader.java
[authoring]: src/core/java/dev/archetype/vfx/core/authoring/AuthoringPipeline.java
[json]: src/core/java/dev/archetype/vfx/core/validation/JsonValidation.java
[caps]: src/next/resources/assets/vdfrunrender/capabilities.json
[compiler]: src/core/java/dev/archetype/vfx/core/CoreCompiler.java
[textures]: src/next/java/dev/vdfrunrender/runtime/TextureResources.java
[api]: src/next/java/dev/vdfrunrender/api/VfxPlayback.java
[manager]: src/next/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java
[runtime-instance]: src/next/java/dev/vdfrunrender/runtime/VdfInstance.java
[instance]: src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java
[engine]: src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java
[mesh-playback]: src/core/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java
[mesh-buffer]: src/core/java/dev/archetype/vfx/core/MeshFrameBuffer.java
[air-spec]: src/core/java/dev/archetype/vfx/core/AirTunnelSpec.java
[ground-spec]: src/core/java/dev/archetype/vfx/core/GroundCompressionSpec.java
[fluid-impact-splash-spec]: src/core/java/dev/archetype/vfx/core/FluidImpactSplashSpec.java
[fluid-impact-splash]: src/core/java/dev/archetype/vfx/core/playback/FluidImpactSplash.java
[phase]: src/core/java/dev/archetype/vfx/core/playback/CorePhaseMachine.java
[particle-motion]: src/core/java/dev/archetype/vfx/core/playback/CoreParticleMotion.java
[fluid]: src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java
[backend]: src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java
[dynamic-mesh-renderer]: src/next/java/dev/vdfrunrender/render/DynamicMeshRenderer.java
[fluid-droplet]: src/next/java/dev/vdfrunrender/runtime/FluidDroplet.java
[fluid-surface]: src/next/java/dev/vdfrunrender/render/FluidSurfacePresentation.java
[visibility]: src/next/java/dev/vdfrunrender/render/RenderVisibility.java
[quality]: src/next/java/dev/vdfrunrender/render/RenderQuality.java
[interpolator]: src/core/java/dev/archetype/vfx/core/CoreFrameInterpolator.java
[render-types]: src/next/java/dev/vdfrunrender/render/PlaybackRenderTypes.java
[vertices]: src/next/java/dev/vdfrunrender/render/CountingVertexConsumer.java
[profiler]: src/next/java/dev/vdfrunrender/diagnostics/VfxProfiler.java
[gpu-timer]: src/next/java/dev/vdfrunrender/render/GpuFrameTimer.java
[gui-batch]: src/next/java/dev/vdfrunrender/client/VdfGuiSpriteBatch.java
[compute-registry]: src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java
[fluid-gather]: src/core/java/dev/archetype/vfx/core/compute/FluidParticleForceGatherPool.java
[compute]: src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java
[server]: src/next/java/dev/vdfrunrender/api/ServerVfxPlayback.java
[server-state]: src/next/java/dev/vdfrunrender/network/SyncServerState.java
[payloads]: src/next/java/dev/vdfrunrender/network/VfxPayloads.java
[client-network]: src/next/java/dev/vdfrunrender/client/ClientVfxNetwork.java
[client-state]: src/next/java/dev/vdfrunrender/network/SyncClientScene.java
[server-events]: src/next/java/dev/vdfrunrender/network/VfxServerEvents.java
[network]: src/next/java/dev/vdfrunrender/network/VfxNetwork.java
[server-command]: src/next/java/dev/vdfrunrender/network/VfxServerCommand.java
[network-parameters]: src/next/java/dev/vdfrunrender/network/NetworkParameters.java
[browser]: src/next/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java
[browser-controller]: src/next/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java
[interaction]: src/next/java/dev/vdfrunrender/client/VdfPlaybackInteraction.java
[timeline]: src/core/java/dev/archetype/vfx/core/CorePlaybackTimeline.java
[restore]: src/core/java/dev/archetype/vfx/core/playback/CoreCheckpointRestore.java
[checkpoint-codec]: src/core/java/dev/archetype/vfx/core/playback/CoreCheckpointCodec.java
[cli]: src/core/java/dev/archetype/vfx/core/CoreCli.java
[v2-cloth]: src/core/java/dev/archetype/vfx/core/v2/V2ClothInstance.java
[engineering-quality]: .agents/skills/runrender-quality/SKILL.md
