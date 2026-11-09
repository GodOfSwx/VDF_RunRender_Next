# RunRender repository map

Documentation navigation: [README.md](README.md). Current debt work follows
[C0–C9](ARCHITECTURE_DEBT_CLOSURE_PLAN.md); authoring guides and earlier plans
are grouped under `docs/`. Source ownership below is unchanged by that layout.

Compact navigation inventory, initially inspected 2026-10-23; refreshes
2026-11-04 at HEAD `b01b60277d91250d5937aba1bf671274672be111` and 2026-11-09
(file inventory and module table only), both on `main` with pre-existing
dirty/untracked source. Start with [agent memory](docs/agent-memory/INDEX.md),
then select the task row here. [DNA.md](DNA.md) provides optional broader context.
Use [FLOWS.md](FLOWS.md) for behavior, [AERODYNAMICS.md](docs/guides/AERODYNAMICS.md) for aerodynamic simulation and ground reaction authoring, [FLUID_TRAITS.md](docs/guides/FLUID_TRAITS.md) for liquid trait authoring, [FORCE_FIELDS.md](docs/guides/FORCE_FIELDS.md) for attraction/repulsion and trajectory controls, and [VDF_SCHEMA.md](docs/guides/VDF_SCHEMA.md) for the valid fields of each decoder. All paths are relative to this root.
This is a curated source map plus a complete production Java filename inventory,
not an AST-generated call graph or an Aider/GitNexus export.

## How to use with DeepSeek

1. Read `AGENTS.md` and the task route in `docs/agent-memory/INDEX.md`, then
   select the relevant row here. Read `DNA.md` when broader context is needed.
2. Read only the relevant flow section, then fetch the owning source, callers and
   focused tests. Full method bodies belong in task context, not the initial map.
3. An agent with repo access can open the paths itself. In a chat without file
   access, supply the requested source; filenames alone do not reveal behavior.
4. Keep `AGENTS.md` as the authoritative engineering instructions. Refresh these
   maps after structural changes. Do not paste every installed skill into context.
5. Exclude `build/`, `bin/`, cache/log/native trees, local game data and old probe
   output unless the task specifically needs their evidence.

## Key ownership and symbol landmarks

Line numbers are discovery hints from this snapshot and may drift. Links point to
source files; named symbols remain the lookup key. These rows select gateways,
not every method or a complete public API listing.

### Current source roots and dependency direction — RR-MAP-BUILD

Status: **xác minh từ code/config**, rà lại 2026-11-09, snapshot as above. Recheck
on source-set, dependency, packaging or task changes. Evidence:
[settings.gradle](settings.gradle), [Core build](core/build.gradle),
[Gameplay build](gameplay/build.gradle), [Runtime build](runtime/build.gradle).

| Gradle project / root | Responsibility and dependency |
|---|---|
| `:core` / `src/core/java` | Platform-neutral definitions, math, playback and compute contracts; production Gson dependency; Java 21. `verifyCoreBoundary` inspects production references and runtime dependency contents. |
| `:gameplay` / `src/gameplay/java`, `tests/gameplay/java` | Pure Java 21 skill rules (cooldown, ordering, projectile flight, targets, damage math). No `:core`/`:runtime`/Minecraft dependency, enforced by `:gameplay:verifyGameplayBoundary` (part of `:gameplay:check`). |
| `:runtime` / `src/next/java`, `src/next/resources` | NeoForge/Minecraft adapters, client UI/rendering, server VFX scheduling and the server-side gameplay adapters under `dev/vdfrunrender/gameplay/runtime`. `compileOnly project(':core')` and `compileOnly project(':gameplay')`; non-transitive `coreBundle`/`gameplayBundle` -> one `unpackCore` `Sync` embeds both packages into main output/JAR. |
| `tests/core/java`, `tests/core/resources` | Core JUnit, fixture working directory `tests/fixtures/core`; test classpath also includes Core benchmark output. |
| `tests/gameplay/java` | Gameplay-rule JUnit with no Minecraft classpath. |
| `tests/next/java`, `tests/next/resources` | Runtime logic/GL tests with main runtime classpath and probe output. `compileTestJava` depends on `compileProbeJava`. |
| `tests/client/java`, `tests/client/resources` | Runtime `probe` source set; optional Gradle flags attach it to the development mod. Compiling it does not launch a client. |
| `benchmarks/core/java` / `benchmarks/next/java` and `benchmarks/next/resources` | Separate benchmark source sets/tasks; benchmark execution is explicit. |

Declared dependency graph only: resolved Gradle dependencies, JAR contents and
boundary task were not executed in this survey. See [verification map](docs/agent-memory/VERIFICATION_MAP.md).

| Gateway | Symbol / ownership | Line hint |
|---|---|---:|
| [Model](src/core/java/dev/archetype/vfx/core/Model.java) | `Definition`, `Component`, `Phase`, `Snapshot`; neutral typed contracts | 11 |
| [VdfLoader](src/core/java/dev/archetype/vfx/core/VdfLoader.java) | `load`, `loadPermissive`, `bind`; public loading facade | 10 |
| [DefinitionLoader](src/core/java/dev/archetype/vfx/core/definition/DefinitionLoader.java) | Internal loading gateway; typed definition decoders | 10 |
| [AuthoringPipeline](src/core/java/dev/archetype/vfx/core/authoring/AuthoringPipeline.java) | Lower compact gameplay/Quick/control/path inputs | 10 |
| [JsonValidation](src/core/java/dev/archetype/vfx/core/validation/JsonValidation.java) | `parse`, `read`; strict JSON primitives and limits | 13 |
| [CoreCompiler](src/core/java/dev/archetype/vfx/core/CoreCompiler.java) | `loadCapabilities`, `analyze`, `toIrJson`; target/IR negotiation | 9 |
| [CoreEffectInstance](src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java) | `advance`, `update`, `snapshotInto`, `checkpoint`, `restore`; stable facade | 8 |
| [PlaybackEngine](src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java) | Authoritative playback coordinator and owned helper graph | 11 |
| [CorePhaseMachine](src/core/java/dev/archetype/vfx/core/playback/CorePhaseMachine.java) | Clock/phase/component boundaries, emission and particle scheduling | 12 |
| [CoreParticleMotion](src/core/java/dev/archetype/vfx/core/playback/CoreParticleMotion.java) | `integrateForceParticlesTo`; ordinary particle force integration | 11 |
| [CoreFluidSimulation](src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java) | `advance`; fluid stepping per authored component | 12 |
| [CoreMeshPlayback](src/core/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java) | Core playback owner for authored CLOTH/ROD components; V2 facades -> mesh snapshots | 24 |
| [VolumeSupport](src/core/java/dev/archetype/vfx/core/VolumeSupport.java) / [VolumeDensity](src/core/java/dev/archetype/vfx/core/VolumeDensity.java) / [VolumeOptics](src/core/java/dev/archetype/vfx/core/VolumeOptics.java) | Platform-neutral volume support intersections, density sampling and optical integration | — |
| [MeshFrameBuffer](src/core/java/dev/archetype/vfx/core/MeshFrameBuffer.java) | Caller-owned dynamic mesh snapshot layout and capacity bounds | 9 |
| [CorePlaybackTimeline](src/core/java/dev/archetype/vfx/core/CorePlaybackTimeline.java) | `advance`, `seek`; bounded checkpoints and ordered input journal | 13 |
| [CoreFrameInterpolator](src/core/java/dev/archetype/vfx/core/CoreFrameInterpolator.java) | Reusable component presentation interpolation | 9 |
| [ComputeRegistry](src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java) | `register`, `stepFluid`; staged commit, CPU default/recovery | 13 |
| [CpuFallbackComputeBackend](src/core/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java) / [FluidParticleForceGatherPool](src/core/java/dev/archetype/vfx/core/compute/FluidParticleForceGatherPool.java) | Conservative WCSPH pass bounds; synchronous force gathering with scalar float order and staged results | 17 / 7 |
| [V2ClothInstance](src/core/java/dev/archetype/vfx/core/v2/V2ClothInstance.java) | V2 cloth facade called by `CoreMeshPlayback`; see the mesh snapshot/render bridge | 18 |
| [FluidImpactSplash](src/core/java/dev/archetype/vfx/core/playback/FluidImpactSplash.java) | Core deterministic fluid collision response helper | 6 |
| [AirTunnelSpec](src/core/java/dev/archetype/vfx/core/AirTunnelSpec.java) / [GroundCompressionSpec](src/core/java/dev/archetype/vfx/core/GroundCompressionSpec.java) | Typed Core settings consumed by Runtime playback/presentation adapters | 8 / 6 |
| [VdfRunRenderMod](src/next/java/dev/vdfrunrender/VdfRunRenderMod.java) | Common mod registration; payload bus listener | 6 |
| [VdfRunRenderClient](src/next/java/dev/vdfrunrender/client/VdfRunRenderClient.java) | Client setup, post-tick, AFTER_LEVEL render, GUI Post and cleanup | 13 |
| [VdfDefinitionRegistry](src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) | `prepare`, `validate`, `apply`; resources, capability gate, last-valid retention | 10 |
| [VdfRuntimeManager](src/next/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java) | Local active ownership, capacities, play variants and external-clock exclusion | 9 |
| [VdfInstance](src/next/java/dev/vdfrunrender/runtime/VdfInstance.java) | `tick`, `prepareRender`, `isFinished`; Core bridge, buffers and tails | 18 |
| [BasicRenderBackend](src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java) | `render`, `renderPrepared`; selection/interpolation/submission/flush | 15 |
| [VolumeRenderPipeline](src/next/java/dev/vdfrunrender/render/VolumeRenderPipeline.java) / [VolumeSliceInput](src/next/java/dev/vdfrunrender/render/VolumeSliceInput.java) / [VolumeSliceBatch](src/next/java/dev/vdfrunrender/render/VolumeSliceBatch.java) / [VolumeSlicePayload](src/next/java/dev/vdfrunrender/render/VolumeSlicePayload.java) / [VolumeSliceGlPass](src/next/java/dev/vdfrunrender/render/VolumeSliceGlPass.java) | Backend-owned volume bridge: scalar snapshots, bounded CPU preparation, vanilla position/color pass; gated by [VolumeSubsetPolicy](src/next/java/dev/vdfrunrender/render/VolumeSubsetPolicy.java), [RenderQuality](src/next/java/dev/vdfrunrender/render/RenderQuality.java), [RenderBounds](src/next/java/dev/vdfrunrender/render/RenderBounds.java), [VdfDefinitionRegistry](src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) and shipped [capabilities.json](src/next/resources/assets/vdfrunrender/capabilities.json) | — |
| [DynamicMeshRenderer](src/next/java/dev/vdfrunrender/render/DynamicMeshRenderer.java) | Interpolates and submits cloth/rod mesh snapshots from `VdfInstance` | 23 |
| [FluidDroplet](src/next/java/dev/vdfrunrender/runtime/FluidDroplet.java) / [FluidSurfacePresentation](src/next/java/dev/vdfrunrender/render/FluidSurfacePresentation.java) | Sphere-fluid admission and surface presentation | 6 / 12 |
| [PlaybackRenderTypes](src/next/java/dev/vdfrunrender/render/PlaybackRenderTypes.java) | Vanilla visual shaders and draw-state construction | 11 |
| [Gl43ComputeBackend](src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java) | GL simulation kernels, SSBO/barrier/state/cleanup and fallback | 28 |
| [VdfEffectBrowserScreen](src/next/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java) | Browser panels, interactive controls and GUI entry | 18 |
| [VdfPlaybackBrowserController](src/next/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java) | Search/preview/repeat/placement/trajectory controller | 7 |
| [VfxPlayback](src/next/java/dev/vdfrunrender/api/VfxPlayback.java) | Client owner-thread Java API | 5 |
| [ServerVfxPlayback](src/next/java/dev/vdfrunrender/api/ServerVfxPlayback.java) | `play`, `playMoving`, `playAttached`, controls; start at gameTime + 2 | 16 |
| [VfxPayloads](src/next/java/dev/vdfrunrender/network/VfxPayloads.java) | `Start`, `Stop`, `Control`; wire codecs and limits | 13 |
| [SyncServerState](src/next/java/dev/vdfrunrender/network/SyncServerState.java) | Dimension audience, timeline snapshots, expiry and deliveries | 8 |
| [SyncClientScene](src/next/java/dev/vdfrunrender/network/SyncClientScene.java) | Replay/catch-up, visibility gating, control validation and retirement | 8 |
| [ClientVfxNetwork](src/next/java/dev/vdfrunrender/client/ClientVfxNetwork.java) | Physical-client network adapter; external-clock instance factory | 12 |
| [VfxProfiler](src/next/java/dev/vdfrunrender/diagnostics/VfxProfiler.java) | CPU stage windows, populations/vertices/flush and compute counters | 6 |

## Task -> first source -> focused verification

### Added gateways — RR-MAP-DELTA

Status: **xác minh từ code**, snapshot/date as above; recheck on caller,
admission, resource-binding, capture or render-dispatch changes. The stable
contracts and unknowns live in [agent memory](docs/agent-memory/INDEX.md).

| Change / owner | First symbols and dependencies | Focused test source |
|---|---|---|
| Raw diagnostic / Core playback | [PlaybackCheckpoint.writeRawState](src/core/java/dev/archetype/vfx/core/playback/PlaybackCheckpoint.java) -> [RawStateWriter](src/core/java/dev/archetype/vfx/core/playback/RawStateWriter.java); [DeterminismBundleMain](tests/core/java/dev/archetype/vfx/core/DeterminismBundleMain.java), [bundle tool](tools/determinism_bundle.py). Distinct from durable checkpoint codec. | [RawStateWriterTest](tests/core/java/dev/archetype/vfx/core/playback/RawStateWriterTest.java), [DeterminismBundleTest](tests/core/java/dev/archetype/vfx/core/DeterminismBundleTest.java) |
| Authored GPU_PARTICLE / Core and Runtime | [CoreGpuParticlePlayback](src/core/java/dev/archetype/vfx/core/playback/CoreGpuParticlePlayback.java) -> [GpuParticleSimulator.stepParticle](src/core/java/dev/archetype/vfx/core/GpuParticleSimulator.java); [VdfInstance](src/next/java/dev/vdfrunrender/runtime/VdfInstance.java) buffers -> [GpuParticleRenderer](src/next/java/dev/vdfrunrender/render/GpuParticleRenderer.java). Do not infer GL force-backend use from naming. | [CoreGpuParticlePlaybackTest](tests/core/java/dev/archetype/vfx/core/playback/CoreGpuParticlePlaybackTest.java), [GpuParticleIntegrationRegressionTest](tests/next/java/dev/vdfrunrender/render/GpuParticleIntegrationRegressionTest.java) |
| Custom OBJ / resource and render | [VdfDefinitionRegistry](src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) prepare/preflight -> apply/[CustomMeshBaker](src/next/java/dev/vdfrunrender/runtime/CustomMeshBaker.java) -> candidate binding -> [CustomMeshRenderer](src/next/java/dev/vdfrunrender/render/CustomMeshRenderer.java). | [CustomMeshProductionFlowTest](tests/next/java/dev/vdfrunrender/runtime/CustomMeshProductionFlowTest.java), [CustomMeshBackendDispatchTest](tests/next/java/dev/vdfrunrender/render/CustomMeshBackendDispatchTest.java) |
| Procedural SDF/metaball / Core mesh and resource cache | [StaticSdfMeshAdapter](src/core/java/dev/archetype/vfx/core/StaticSdfMeshAdapter.java), [ConformingTetrahedronMesher](src/core/java/dev/archetype/vfx/core/ConformingTetrahedronMesher.java) -> registry `buildProceduralMeshes`/[ProceduralMeshCache](src/next/java/dev/vdfrunrender/runtime/ProceduralMeshCache.java) -> [ProceduralMeshRenderer](src/next/java/dev/vdfrunrender/render/ProceduralMeshRenderer.java). | [StaticSdfMeshAdapterTest](tests/core/java/dev/archetype/vfx/core/StaticSdfMeshAdapterTest.java), [ProceduralMeshIntegrationTest](tests/next/java/dev/vdfrunrender/runtime/ProceduralMeshIntegrationTest.java) |
| Distortion / opt-in render | registry `launchCapabilities` + [DistortionRenderPipeline](src/next/java/dev/vdfrunrender/render/DistortionRenderPipeline.java), [DistortionGlState](src/next/java/dev/vdfrunrender/render/DistortionGlState.java), bounds/quality/backend dispatch; `-PdistortionPreview` and `-PdistortionProbe` have different launch roles. | [DistortionPreviewTest](tests/next/java/dev/vdfrunrender/runtime/DistortionPreviewTest.java), [DistortionProductionPassTest](tests/next/java/dev/vdfrunrender/render/distortion/DistortionProductionPassTest.java) |
| Textured solids and spline / evaluated geometry to UV output | [BasicGeometryRenderer](src/next/java/dev/vdfrunrender/render/BasicGeometryRenderer.java), `Textured{Cube,Pyramid,Cone,DirectionalHull}Mesh`, [SplineMeshRenderer](src/next/java/dev/vdfrunrender/render/SplineMeshRenderer.java); preserve evaluated dimensions, plane, UVs, bounds and reservation together. | [TexturedSolidGlTest](tests/next/java/dev/vdfrunrender/render/TexturedSolidGlTest.java), [SplineTextureRendererTest](tests/next/java/dev/vdfrunrender/render/SplineTextureRendererTest.java), per-shape texture pipeline tests |

For full change-impact/gate selection use
[VERIFICATION_MAP.md](docs/agent-memory/VERIFICATION_MAP.md), including the
map-to-source exercises. These links do not imply tests passed.

Test links identify existing coverage to inspect, not a current pass result.
Static source and test names do not certify behavior; inspect each test body and
run fresh checks for the claim. For Java/runtime changes run the project gate
plus the real probes required by `AGENTS.md`; a focused unit test is not a
substitute for affected client behavior.

| Change | Read first | Existing focused tests |
|---|---|---|
| Schema/authoring/parameters | [VdfLoader](src/core/java/dev/archetype/vfx/core/VdfLoader.java), [Model](src/core/java/dev/archetype/vfx/core/Model.java), [AuthoringPipeline](src/core/java/dev/archetype/vfx/core/authoring/AuthoringPipeline.java), [CoreCompiler](src/core/java/dev/archetype/vfx/core/CoreCompiler.java) | [GameplayVdfAuthoringTest](tests/core/java/dev/archetype/vfx/core/GameplayVdfAuthoringTest.java), [DynamicParameterTest](tests/core/java/dev/archetype/vfx/core/DynamicParameterTest.java), [SdfOperatorCapabilityTest](tests/core/java/dev/archetype/vfx/core/SdfOperatorCapabilityTest.java) |
| Phase/lifecycle/checkpoint/seek | [CoreEffectInstance](src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java), [PlaybackEngine](src/core/java/dev/archetype/vfx/core/playback/PlaybackEngine.java), [CorePlaybackTimeline](src/core/java/dev/archetype/vfx/core/CorePlaybackTimeline.java) | [LifecycleAndContractTest](tests/core/java/dev/archetype/vfx/core/LifecycleAndContractTest.java), [CorePlaybackTimelineTest](tests/core/java/dev/archetype/vfx/core/CorePlaybackTimelineTest.java), [CheckpointDeltaTest](tests/core/java/dev/archetype/vfx/core/CheckpointDeltaTest.java) |
| CLOTH/ROD Core playback, checkpoint and Runtime mesh bridge | [CoreMeshPlayback](src/core/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java), [MeshFrameBuffer](src/core/java/dev/archetype/vfx/core/MeshFrameBuffer.java), [VdfInstance](src/next/java/dev/vdfrunrender/runtime/VdfInstance.java), [DynamicMeshRenderer](src/next/java/dev/vdfrunrender/render/DynamicMeshRenderer.java), [BasicRenderBackend](src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java) | [CoreMeshPlaybackTest](tests/core/java/dev/archetype/vfx/core/playback/CoreMeshPlaybackTest.java), [MeshFrameBufferTest](tests/core/java/dev/archetype/vfx/core/MeshFrameBufferTest.java), [DynamicMeshPresentationTest](tests/core/java/dev/archetype/vfx/core/v2/DynamicMeshPresentationTest.java), [DynamicMeshIntegrationTest](tests/next/java/dev/vdfrunrender/render/DynamicMeshIntegrationTest.java) |
| Particles/forces/trails | [CoreParticleMotion](src/core/java/dev/archetype/vfx/core/playback/CoreParticleMotion.java), [CoreParticleLifecycle](src/core/java/dev/archetype/vfx/core/playback/CoreParticleLifecycle.java), [CoreParticleTrails](src/core/java/dev/archetype/vfx/core/playback/CoreParticleTrails.java) | [ParticleSimulationTest](tests/core/java/dev/archetype/vfx/core/ParticleSimulationTest.java), [ParticleDynamicsBackendTest](tests/core/java/dev/archetype/vfx/core/ParticleDynamicsBackendTest.java), [ParticleTrailTest](tests/core/java/dev/archetype/vfx/core/ParticleTrailTest.java) |
| Fluid/compute ownership | [CoreFluidSimulation](src/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java), [ComputeRegistry](src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java), [Gl43ComputeBackend](src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java) | [CoreFluidSimulationTest](tests/core/java/dev/archetype/vfx/core/playback/CoreFluidSimulationTest.java), [FluidConsistencyRegressionTest](tests/core/java/dev/archetype/vfx/core/playback/FluidConsistencyRegressionTest.java), [FluidLifecycleIntegrationTest](tests/next/java/dev/vdfrunrender/render/compute/FluidLifecycleIntegrationTest.java) |
| Compute commit/fallback/barriers | [ComputeRegistry](src/core/java/dev/archetype/vfx/core/compute/ComputeRegistry.java), [ParticleComputeLayout](src/core/java/dev/archetype/vfx/core/compute/ParticleComputeLayout.java), [FluidComputeLayout](src/core/java/dev/archetype/vfx/core/compute/FluidComputeLayout.java), [Gl43ComputeBackend](src/next/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java) | [ComputeRecoveryRegressionTest](tests/core/java/dev/archetype/vfx/core/compute/ComputeRecoveryRegressionTest.java), [ComputeBoundaryAndBarrierTest](tests/core/java/dev/archetype/vfx/core/compute/ComputeBoundaryAndBarrierTest.java), [ComputePlaybackWiringTest](tests/next/java/dev/vdfrunrender/render/compute/ComputePlaybackWiringTest.java) |
| Spline/path/surface | [SplineSampling](src/core/java/dev/archetype/vfx/core/SplineSampling.java), [SplineGraphTopology](src/core/java/dev/archetype/vfx/core/SplineGraphTopology.java), [GeometrySurfaceSpawnSampler](src/core/java/dev/archetype/vfx/core/GeometrySurfaceSpawnSampler.java) | [SplineGraphParticleFlowTest](tests/core/java/dev/archetype/vfx/core/SplineGraphParticleFlowTest.java), [SplineMeshSurfaceSpawnTest](tests/core/java/dev/archetype/vfx/core/SplineMeshSurfaceSpawnTest.java), [AdaptiveSplineSamplingTest](tests/core/java/dev/archetype/vfx/core/AdaptiveSplineSamplingTest.java) |
| Core V2 standalone cloth/rod/coupling/topology/collision | [V2ClothInstance](src/core/java/dev/archetype/vfx/core/v2/V2ClothInstance.java), [V2RodInstance](src/core/java/dev/archetype/vfx/core/v2/V2RodInstance.java), [V2CoupledClothRodInstance](src/core/java/dev/archetype/vfx/core/v2/V2CoupledClothRodInstance.java), [ContinuousCapsuleQuery](src/core/java/dev/archetype/vfx/core/v2/collision/ContinuousCapsuleQuery.java) | [V2ClothInstanceAndCouplerTest](tests/core/java/dev/archetype/vfx/core/v2/V2ClothInstanceAndCouplerTest.java), [V2RodInstanceTest](tests/core/java/dev/archetype/vfx/core/v2/V2RodInstanceTest.java), [ContinuousCollisionTest](tests/core/java/dev/archetype/vfx/core/v2/ContinuousCollisionTest.java) |
| Fluid impact splash / sphere droplets / surface | [FluidImpactSplashSpec](src/core/java/dev/archetype/vfx/core/FluidImpactSplashSpec.java), [FluidImpactSplash](src/core/java/dev/archetype/vfx/core/playback/FluidImpactSplash.java), [FluidDroplet](src/next/java/dev/vdfrunrender/runtime/FluidDroplet.java), [FluidSurfacePresentation](src/next/java/dev/vdfrunrender/render/FluidSurfacePresentation.java) | [FluidImpactSplashTest](tests/core/java/dev/archetype/vfx/core/playback/FluidImpactSplashTest.java), [FluidImpactSplashContractTest](tests/core/java/dev/archetype/vfx/core/playback/FluidImpactSplashContractTest.java), [FluidDropletAssetsTest](tests/next/java/dev/vdfrunrender/runtime/FluidDropletAssetsTest.java), [FluidSurfaceQualityTest](tests/next/java/dev/vdfrunrender/render/FluidSurfaceQualityTest.java), [FluidSurfaceSplashTest](tests/next/java/dev/vdfrunrender/runtime/FluidSurfaceSplashTest.java) |
| Resources/templates/textures | [VdfDefinitionRegistry](src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java), [FlightDocuments](src/next/java/dev/vdfrunrender/runtime/FlightDocuments.java), [VisualTemplates](src/next/java/dev/vdfrunrender/runtime/VisualTemplates.java), [TextureResources](src/next/java/dev/vdfrunrender/runtime/TextureResources.java) | [SharedFlightTest](tests/next/java/dev/vdfrunrender/runtime/SharedFlightTest.java), [VisualInheritanceTest](tests/next/java/dev/vdfrunrender/runtime/VisualInheritanceTest.java), [TextureDefinitionTest](tests/next/java/dev/vdfrunrender/runtime/TextureDefinitionTest.java) |
| VDF file-to-ID parity and reload retention | [FlightDocuments](src/next/java/dev/vdfrunrender/runtime/FlightDocuments.java), [VdfDefinitionRegistry](src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) | [VdfResourceMappingTest](tests/next/java/dev/vdfrunrender/runtime/VdfResourceMappingTest.java) |
| Render selection/geometry/materials | [BasicRenderBackend](src/next/java/dev/vdfrunrender/render/BasicRenderBackend.java), [RenderVisibility](src/next/java/dev/vdfrunrender/render/RenderVisibility.java), [PlaybackRenderTypes](src/next/java/dev/vdfrunrender/render/PlaybackRenderTypes.java), [FlipbookFrames](src/next/java/dev/vdfrunrender/render/FlipbookFrames.java) | [RenderVisibilityTest](tests/next/java/dev/vdfrunrender/render/RenderVisibilityTest.java), [TexturedBillboardTest](tests/next/java/dev/vdfrunrender/render/TexturedBillboardTest.java), [FlipbookPlaybackTest](tests/next/java/dev/vdfrunrender/render/FlipbookPlaybackTest.java) |
| Volume Field S1 CPU/GL path and normal admission | [VolumeSupport](src/core/java/dev/archetype/vfx/core/VolumeSupport.java), [VolumeDensity](src/core/java/dev/archetype/vfx/core/VolumeDensity.java), [VolumeOptics](src/core/java/dev/archetype/vfx/core/VolumeOptics.java), [VolumeRenderPipeline](src/next/java/dev/vdfrunrender/render/VolumeRenderPipeline.java), [VolumeSubsetPolicy](src/next/java/dev/vdfrunrender/render/VolumeSubsetPolicy.java), [VolumeSliceBatch](src/next/java/dev/vdfrunrender/render/VolumeSliceBatch.java), [VolumeSlicePayload](src/next/java/dev/vdfrunrender/render/VolumeSlicePayload.java), [VolumeSliceGlPass](src/next/java/dev/vdfrunrender/render/VolumeSliceGlPass.java), [VdfDefinitionRegistry](src/next/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) | [VolumeSupportTest](tests/core/java/dev/archetype/vfx/core/VolumeSupportTest.java), [VolumeDensityTest](tests/core/java/dev/archetype/vfx/core/VolumeDensityTest.java), [VolumeOpticsTest](tests/core/java/dev/archetype/vfx/core/VolumeOpticsTest.java), [VolumeIntegrationRegressionTest](tests/next/java/dev/vdfrunrender/render/VolumeIntegrationRegressionTest.java), [VolumeSubsetPolicyTest](tests/next/java/dev/vdfrunrender/render/VolumeSubsetPolicyTest.java), [VolumeSliceBatchTest](tests/next/java/dev/vdfrunrender/render/VolumeSliceBatchTest.java), [VolumeSlicePayloadTest](tests/next/java/dev/vdfrunrender/render/VolumeSlicePayloadTest.java), [VolumeSliceGlPassTest](tests/next/java/dev/vdfrunrender/render/VolumeSliceGlPassTest.java), [RuntimeGeometrySupportTest](tests/next/java/dev/vdfrunrender/runtime/RuntimeGeometrySupportTest.java) |
| Basic geometry dimensions/topology/cache | [BasicGeometryTopology](src/next/java/dev/vdfrunrender/render/BasicGeometryTopology.java), [BasicGeometryRenderer](src/next/java/dev/vdfrunrender/render/BasicGeometryRenderer.java), [ParametricBasicMesh](src/next/java/dev/vdfrunrender/render/ParametricBasicMesh.java), [ParametricBasicMeshCache](src/next/java/dev/vdfrunrender/render/ParametricBasicMeshCache.java) | [BasicGeometryContractTest](tests/next/java/dev/vdfrunrender/render/BasicGeometryContractTest.java), [BasicGeometryIntegrationRegressionTest](tests/next/java/dev/vdfrunrender/render/BasicGeometryIntegrationRegressionTest.java), [BasicMeshPortTest](tests/next/java/dev/vdfrunrender/render/BasicMeshPortTest.java), [ParametricBasicMeshTest](tests/next/java/dev/vdfrunrender/render/ParametricBasicMeshTest.java), [verifier tests](tools/tests/test_basic_geometry_probe.py) |
| Basic geometry bounds/culling and manager-to-emitter path | [RenderBounds](src/next/java/dev/vdfrunrender/render/RenderBounds.java), [RenderVisibility](src/next/java/dev/vdfrunrender/render/RenderVisibility.java), [RenderQuality](src/next/java/dev/vdfrunrender/render/RenderQuality.java), [VdfRuntimeManager](src/next/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java) | [BasicGeometryBoundsTest](tests/next/java/dev/vdfrunrender/render/BasicGeometryBoundsTest.java), [BasicGeometryPipelineTest](tests/next/java/dev/vdfrunrender/render/BasicGeometryPipelineTest.java), [RuntimeGeometrySupportTest](tests/next/java/dev/vdfrunrender/runtime/RuntimeGeometrySupportTest.java) |
| Attachments/collision/placement | [VdfInstance](src/next/java/dev/vdfrunrender/runtime/VdfInstance.java), [AttachmentMotion](src/next/java/dev/vdfrunrender/runtime/AttachmentMotion.java), [MinecraftParticleCollisions](src/next/java/dev/vdfrunrender/client/MinecraftParticleCollisions.java) | [AttachmentMotionTest](tests/next/java/dev/vdfrunrender/runtime/AttachmentMotionTest.java), [CoreCollisionSamplingTest](tests/core/java/dev/archetype/vfx/core/CoreCollisionSamplingTest.java), [RigidAttachmentTest](tests/next/java/dev/vdfrunrender/runtime/RigidAttachmentTest.java) |
| Server/wire/replay/controls | [ServerVfxPlayback](src/next/java/dev/vdfrunrender/api/ServerVfxPlayback.java), [VfxPayloads](src/next/java/dev/vdfrunrender/network/VfxPayloads.java), [SyncServerState](src/next/java/dev/vdfrunrender/network/SyncServerState.java), [SyncClientScene](src/next/java/dev/vdfrunrender/network/SyncClientScene.java) | [MultiplayerTest](tests/next/java/dev/vdfrunrender/network/MultiplayerTest.java), [MultiplayerControlTest](tests/next/java/dev/vdfrunrender/network/MultiplayerControlTest.java), [WakeServerRetentionContractTest](tests/next/java/dev/vdfrunrender/network/WakeServerRetentionContractTest.java) |
| Wake / air tunnel / ground compression | [AirTunnelSpec](src/core/java/dev/archetype/vfx/core/AirTunnelSpec.java), [GroundCompressionSpec](src/core/java/dev/archetype/vfx/core/GroundCompressionSpec.java), [WakeSpawnCoordinator](src/core/java/dev/archetype/vfx/core/wake/WakeSpawnCoordinator.java), [WakeSequencePlayback](src/next/java/dev/vdfrunrender/runtime/WakeSequencePlayback.java), [GroundCompressionPlayback](src/next/java/dev/vdfrunrender/runtime/GroundCompressionPlayback.java), [AerodynamicVfxRenderer](src/next/java/dev/vdfrunrender/render/AerodynamicVfxRenderer.java) | [AirTunnelSpecTest](tests/core/java/dev/archetype/vfx/core/AirTunnelSpecTest.java), [GroundCompressionSpecTest](tests/core/java/dev/archetype/vfx/core/GroundCompressionSpecTest.java), [WakeSpawnCoordinatorTest](tests/core/java/dev/archetype/vfx/core/wake/WakeSpawnCoordinatorTest.java), [GroundCompressionPlaybackTest](tests/next/java/dev/vdfrunrender/runtime/GroundCompressionPlaybackTest.java), [WakeLingeringLifecycleTest](tests/next/java/dev/vdfrunrender/render/WakeLingeringLifecycleTest.java) |
| UI/controller/markers | [VdfEffectBrowserScreen](src/next/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java), [VdfPlaybackBrowserController](src/next/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java), [VdfPlaybackInteraction](src/next/java/dev/vdfrunrender/client/VdfPlaybackInteraction.java), [VdfPlaybackMarkerOverlay](src/next/java/dev/vdfrunrender/client/VdfPlaybackMarkerOverlay.java) | [RuntimeBridgeTest](tests/next/java/dev/vdfrunrender/RuntimeBridgeTest.java) |

UI behavior also requires panel/world interaction evidence; `RuntimeBridgeTest`
is only a starting contract check. GPU test names do not prove physical GL dispatch.
Network changes need the two-client probes; render changes need selected captures.
The fluid test links select existing cases; inspect their input combinations
before using them to support a solver/round-trip claim.

## Complete production Java filename inventory

Inventory is refreshed from `rg --files src/core/java src/next/java src/gameplay/java -g '*.java'`
on 2026-11-09: **Core 236, Runtime 160, Gameplay 38, total 434 Java files**,
including untracked source and package descriptors. Counts below
are file discovery, not a claim that every file was read. Generated/cache/game
trees are outside these source roots.

### [src/core/java/dev/archetype/vfx/core/](src/core/java/dev/archetype/vfx/core/) — 125 files

Neutral model/math/solvers and compatibility gateways: expressions, curves/splines/SDF, particles, cloth/rod/fluid, collision, reusable frames, CLI and IR.

```text
AerodynamicShockwaveSolver.java  AffineFieldFrame.java  AirTunnelSpec.java  AnalyticalCollider.java
BatchExpressionEvaluator.java  BoidsSolver.java  BoidsSpec.java  Bounds3.java  BranchingSplineField.java
BufferCheckpoint.java  CheckpointArchive.java  ClothMeshBuffer.java  ClothSelfCollision.java  ClothSpec.java
ClothTopology.java  CompactWakeField.java  ConformingTetrahedronMesher.java  ContactGeometry.java
CoreCli.java  CoreCompiler.java  CoreEffectInstance.java  CoreException.java  CoreFrameInterpolator.java
CorePlaybackTimeline.java  CosseratRodSolver.java  CosseratSpec.java  DihedralConstraint.java
DistortionKinematics.java  DistortionRingProcedural.java  DistortionSolverSpec.java
DivergenceFreeTurbulence.java  DynamicBoundsEvaluator.java  ElectricArcGenerator.java  ExpressionCompiler.java
ExpressionEvaluator.java  FluidCouplingSpec.java  FluidCouplingSurface.java  FluidImpactSplashSpec.java
FluidSolidCoupler.java  FluidSurfaceMesh.java  FluidSurfaceSpec.java  ForceFieldSampler.java
GameplayFlowSpec.java  GameplayInputSpec.java  GeometryDeformationStack.java  GeometrySurfaceFrameSampler.java
GeometrySurfaceSpawnSampler.java  GpuParticleBuffer.java  GpuParticleSimulator.java
GroundCompressionSpec.java  MaxMinBudgetAllocator.java  MeshFrameBuffer.java  Model.java  OrientationMath.java
ParameterLayout.java  ParameterMutability.java  ParameterSlot.java  ParticleCurlNoise.java
ParticleDynamicsBackend.java  ParticleFieldSampler.java  ParticleFrameData.java  ParticleFrameIndex.java
ParticleKinematicsBackend.java  ParticleMotionSampler.java  ParticleRenderBuffer.java
PositionBasedFluidSolver.java  PresentationChannels.java  PresentationValues.java
ProceduralDistortionMesh.java  ProceduralMath.java  QuaternionRodMath.java  QuickGameplayContract.java
RibbonPointBuffer.java  RodSpec.java  RotationMinimizingFrames.java  ScalarExpression.java  ScalarProgram.java
SdfSampler.java  SdfSurfaceFlow.java  SmokeMaterial.java  SoftBodySpec.java  SoftCollisionScene.java
SpatialHashGrid.java  SpatialRiftSolver.java  SphFluidSolver.java  SphFluidSpec.java  SplineBeamControls.java
SplineBranch.java  SplineControlPoints.java  SplineControlValues.java  SplineCurve.java  SplineFlowSpec.java
SplineFrameBuffer.java  SplineGraphOrbitFrames.java  SplineGraphParticleFlow.java
SplineGraphSpawnSampler.java  SplineGraphTopology.java  SplineMeshSection.java  SplineMeshTemplate.java
SplineMeshTemplateBuilder.java  SplineRouteControls.java  SplineSampling.java  SplineSectionMorphPlan.java
SplineSectionSampling.java  SplineShaderWave.java  SplineSpawnSampler.java  SplineTubeField.java
SplineWaveSurfaceMetric.java  StaticSdfMeshAdapter.java  StiffnessTensor.java  SubEmitterParameters.java
SurfaceFlowSpec.java  ToroidalVortexField.java  ToroidalVortexSpec.java  TriangleBvh.java
TriangleSurfaceSampler.java  VdfCurveMigration.java  VdfLoader.java  VectorExpression.java  VectorProgram.java
VolumeDensity.java  VolumeOptics.java  VolumeSupport.java  XpbdClothSolver.java  XpbdRodSolver.java
```

### [src/core/java/dev/archetype/vfx/core/authoring/](src/core/java/dev/archetype/vfx/core/authoring/) — 11 files

Pre-playback lowering of gameplay/Quick/recipe/pattern/control/random/waypoint input; no live simulation owner.

```text
AuthoringPipeline.java  GameplayFlowControls.java  GameplayVdfAuthoring.java  QuickVdfAuthoring.java
QuickVdfPatternAuthoring.java  QuickVdfQualityAuthoring.java  QuickVdfRecipeAuthoring.java
RandomPathAuthoring.java  SharedControlAuthoring.java  WaypointPathAuthoring.java  package-info.java
```

### [src/core/java/dev/archetype/vfx/core/compute/](src/core/java/dev/archetype/vfx/core/compute/) — 8 files

Platform-neutral backend contract, buffer layouts, CPU fallback and dispatch/commit registry.

```text
ClothComputeLayout.java  ComputeBackend.java  ComputeBufferLayout.java  ComputeRegistry.java
CpuFallbackComputeBackend.java  FluidComputeLayout.java  FluidParticleForceGatherPool.java
ParticleComputeLayout.java
```

### [src/core/java/dev/archetype/vfx/core/definition/](src/core/java/dev/archetype/vfx/core/definition/) — 17 files

Typed definition decoding, parameter resolution/rebinding, authoring preparation and layout contracts. `ForceFieldDecoder` is the single typed force-field parser with named PARTICLE/MESH policies (radius default, seed domain, axis alias).
`VdfParameterResolver` owns kind/field-specific runtime geometry expression roots;
`VdfParameterBinding` recompiles only changed load-bound dependencies. See
`ParameterRebindContractTest` for nested programs, raw-field guards, partial/no-op
updates, bounded variants and checkpoint continuation.

```text
DefinitionLoader.java  ForceFieldDecoder.java  InstanceLayoutContract.java  ParticleGeometryParser.java
VdfAuthoringPreparation.java  VdfComponentDecoder.java  VdfCompositionDecoder.java  VdfCurveDecoder.java
VdfDefinitionDecoder.java  VdfGeometryDecoder.java  VdfMaterialDecoder.java  VdfParameterBinding.java
VdfParameterResolver.java  VdfPathDecoder.java  VdfPresentationDecoder.java  VdfSdfDecoder.java
package-info.java
```

### [src/core/java/dev/archetype/vfx/core/expression/](src/core/java/dev/archetype/vfx/core/expression/) — 3 files

Compiled expression machine, compilation and batch evaluation.
`ExpressionParityContractTest` pins 25 batch-compatible opcodes and four deliberate
scalar fallbacks (SMOOTHSTEP/POW/MOD/PROCEDURAL), including offset/tail/branch behavior.

```text
ExpressionBatches.java  ExpressionCompilation.java  ExpressionMachine.java
```

### [src/core/java/dev/archetype/vfx/core/geometry/](src/core/java/dev/archetype/vfx/core/geometry/) — 2 files

SDF typed-model support.

```text
ResourceIdentifiers.java  SdfModelSupport.java
```

### [src/core/java/dev/archetype/vfx/core/math/](src/core/java/dev/archetype/vfx/core/math/) — 1 files

Curve sampling helpers.

```text
CurveSampling.java
```

### [src/core/java/dev/archetype/vfx/core/playback/](src/core/java/dev/archetype/vfx/core/playback/) — 29 files

Single authoritative playback graph: clocks, phases, parameters, emission, particle/fluid state, events, presentation and checkpoint restore/codec. `CoreMeshPlayback` gates mesh components on current-phase membership and converts authored tear ratios to the V2 relative-strain form exactly once at this boundary.

```text
CoreCheckpointCodec.java  CoreCheckpointRestore.java  CoreComponentTiming.java  CoreEmissionPlayback.java
CoreFluidSimulation.java  CoreGpuParticlePlayback.java  CoreMeshPlayback.java  CoreParameterState.java
CoreParameterUpdates.java  CoreParticleEvents.java  CoreParticleLifecycle.java  CoreParticleMotion.java
CoreParticlePlayback.java  CoreParticlePool.java  CoreParticleSlotIndex.java  CoreParticleStore.java
CoreParticleTrails.java  CorePhaseMachine.java  CorePlaybackContext.java  CorePlaybackMath.java
CorePresentationEvaluator.java  ElectricArcBuffer.java  FluidImpactSplash.java  ParticleEventQueue.java
ParticleFieldBuffer.java  PlaybackCheckpoint.java  PlaybackEngine.java  RawStateWriter.java  package-info.java
```

### [src/core/java/dev/archetype/vfx/core/v2/](src/core/java/dev/archetype/vfx/core/v2/) — 4 files

Core V2 cloth/rod/coupled/rift facades. Cloth and rod are called by `CoreMeshPlayback`; coupled/rift integration into the regular playback path is not established by this bridge.

**Solver-route governance (P7, ARCHITECTURE_DEBT_REPAIR_PLAN — this section is the maintained source of truth):**

| Route | Classification | Key evidence |
|---|---|---|
| `CoreMeshPlayback` → `V2ClothInstance`/`V2RodInstance` | Production playback | `PlaybackEngine.java:201`; colliders registered via `CoreMeshPlayback.java:161-174` (`V2ContinuousCollider` plane/sphere/capsule); durable checkpoint via `CoreCheckpointRestore` (schema 10) |
| `RibbonTrails` → `RelativeHistory` → `RibbonPointBuffer` | Production ribbon history | `RibbonTrails.java:88`; `VdfInstance.java:199` |
| `RibbonPointBuffer` → `XpbdRodSolver` | Public API branch; Runtime admission deliberately rejects ordinary ribbon-with-rod (`VdfDefinitionRegistry.java:69`); Core still decodes `RodSpec` | `RibbonPointBuffer.java:46` |
| `XpbdClothSolver` | Public standalone legacy API; zero main-source constructor callers (test-only instantiation); shear edges built per W×H grid (`XpbdClothSolver.java:152-173`, not the V2 `edgeIsShear` flag); in-memory `saveState`/`restoreState` (`XpbdClothSolver.java:679-720`); current source does not integrate legacy into the durable checkpoint codec | grep main: 0 callers |
| `XpbdRodSolver` | Public legacy rod API; has one main-source constructor caller — `RibbonPointBuffer.java:46` (rod mode when `RibbonGeometry.rod != null`, blocked for ordinary ribbons by Runtime admission); includes optional `CosseratRodSolver` when `RodSpec.cosserat != null` (`XpbdRodSolver.java:19`) | `RibbonPointBuffer.java:46` |
| `FluidSolidCoupler` | Public standalone fluid–solid coupling (BVH; cloth/rod ↔ `GpuParticleBuffer`/`SphFluidSpec`) | grep main: 0 callers |
| `V2CoupledClothRodInstance` + `V2SoftBodyCoupler` | Standalone cloth–rod coupling branch (constructor takes `DynamicXpbdCloth` + `BranchingCosseratRod`, `V2SoftBodyCoupler.java:37`); no production playback path; no pair snapshot API yet (a contract decision, not a missing test) | grep main: 0 callers |

`V2RodInstance.initFromSpec` rejects declarative `RodSpec` Cosserat/torque/rest-twist/twist tensors (`V2RodInstance.java:36-38`); programmatic tensor junctions use materialFrames. All routes are kept deliberately (no migration, no deletion, no forced shared interface). `ClothPinnedTearBoundaryTest` covers pinned/free duplicates, state copying and mass conservation at both free endpoints. `RuntimeGeometrySupportTest` isolates ribbon+rod rejection with otherwise-valid CAMERA/PNG ribbons and no-rod positive controls through registry and manager. Coupled-pair snapshot remains a separate design decision.

```text
V2ClothInstance.java  V2CoupledClothRodInstance.java  V2RodInstance.java  V2SpatialRiftInstance.java
```

### [src/core/java/dev/archetype/vfx/core/v2/collision/](src/core/java/dev/archetype/vfx/core/v2/collision/) — 10 files

V2 continuous capsule queries/workspaces, projected bounds and cutters.

```text
BallisticPunctureCutter.java  CandidateDirection.java  ContinuousCapsuleQuery.java
ContinuousCapsuleResult.java  ContinuousCapsuleWorkspace.java  ProjectedCapsuleBound.java  QueryStatus.java
SegmentTriangleDistance.java  SweptBladeCutter.java  V2ContinuousCollider.java
```

### [src/core/java/dev/archetype/vfx/core/v2/fracture/](src/core/java/dev/archetype/vfx/core/v2/fracture/) — 1 files

Voronoi fracture implementation.

```text
VoronoiFractureEngine.java
```

### [src/core/java/dev/archetype/vfx/core/v2/physics/](src/core/java/dev/archetype/vfx/core/v2/physics/) — 7 files

V2 dynamic XPBD cloth/self-collision, branching rods, collision workspace and fluid/soft-body coupling. `DynamicXpbdCloth` separates structural (stretch) from quad-diagonal (shear) edges using the HalfEdgeMesh.edgeIsShear topology flag (set by buildGrid; persisted through snapshots and checkpoints); both direct V2 step() entry points fail fast beyond 4096 substeps.

```text
BranchingCosseratRod.java  BranchingRodMaterialFrames.java  CoupledCollisionWorkspace.java
DynamicClothSelfCollision.java  DynamicXpbdCloth.java  HalfEdgeFluidSurface.java  V2SoftBodyCoupler.java
```

### [src/core/java/dev/archetype/vfx/core/v2/render/](src/core/java/dev/archetype/vfx/core/v2/render/) — 3 files

Core V2 direct mesh/tube output buffers. `MeshFrameBuffer` and Runtime `DynamicMeshRenderer` form a separate cloth/rod playback bridge; this does not connect every V2 output buffer.

```text
ContinuousTubeBuilder.java  DynamicMeshRenderBuffer.java  DynamicTubeRenderBuffer.java
```

### [src/core/java/dev/archetype/vfx/core/v2/topology/](src/core/java/dev/archetype/vfx/core/v2/topology/) — 1 files

Mutable half-edge mesh topology.

```text
HalfEdgeMesh.java
```

### [src/core/java/dev/archetype/vfx/core/validation/](src/core/java/dev/archetype/vfx/core/validation/) — 1 files

Strict JSON syntax/size/depth/finite-number checks and shared typed validation primitives.

```text
JsonValidation.java
```

### [src/core/java/dev/archetype/vfx/core/wake/](src/core/java/dev/archetype/vfx/core/wake/) — 13 files

Neutral trajectory history/polyline, aerodynamic snapshots/mailbox/style, wake spawning, quadric/air/ground math.

```text
AerodynamicMailbox.java  AerodynamicSnapshot.java  AerodynamicStylePreset.java  AirTunnelProfile.java
BoundComponentGeometry.java  GroundCompressionMath.java  LegacyAerodynamicsAdapter.java
QuadricDomeMeshBuffer.java  QuadricProfileMath.java  ShockRegime.java  TrajectoryHistory.java
TrajectoryPolyline.java  WakeSpawnCoordinator.java
```

### [src/next/java/dev/vdfrunrender/](src/next/java/dev/vdfrunrender/) — 1 files

Common mod entry; avoid physical-client class loading on the dedicated server.

```text
VdfRunRenderMod.java
```

### [src/next/java/dev/vdfrunrender/api/](src/next/java/dev/vdfrunrender/api/) — 12 files

Typed game-facing requests, attachment contracts and client/server playback APIs.

```text
ArcProjectileRequest.java  AttachmentOrientation.java  AttachmentPoint.java  BeamRequest.java
EffectHandle.java  EffectRequest.java  FlightMotion.java  MovingEffectRequest.java
ParticleAttachmentMode.java  ProjectileRequest.java  ServerVfxPlayback.java  VfxPlayback.java
```

### [src/next/java/dev/vdfrunrender/client/](src/next/java/dev/vdfrunrender/client/) — 28 files

Physical-client event wiring, browser, commands, pose/attachment/collision sampling, controls/gizmos/markers, the five-slot skill hub with its radial selector, per-skill charge HUDs and GUI batching.

```text
ChargedOrbClientInput.java  ChargedOrbHudOverlay.java  ChargedOrbHudState.java  ClientVfxNetwork.java
EntityAttachmentTarget.java  GravityOrbClientInput.java  GravityOrbHudOverlay.java  LaserClientInput.java
MinecraftParticleCollisions.java  PlayerHandPose.java  ProjectileClientInput.java  SkillActivationInput.java
SkillHubHud.java  SkillRadialInput.java  SkillRadialMenu.java  SkillSlotState.java  SweepClientInput.java
VdfCommand.java  VdfEffectBrowserScreen.java  VdfGuiSpriteBatch.java  VdfPanelSurface.java
VdfPlaybackBrowserController.java  VdfPlaybackGizmoProjection.java  VdfPlaybackInteraction.java
VdfPlaybackMarkerOverlay.java  VdfPlaybackPanelLayout.java  VdfPlaybackPlacement.java  VdfRunRenderClient.java
```

### [src/next/java/dev/vdfrunrender/diagnostics/](src/next/java/dev/vdfrunrender/diagnostics/) — 1 files

Bounded CPU/frame/compute telemetry; diagnostic snapshots allocate on demand.

```text
VfxProfiler.java
```

### [src/next/java/dev/vdfrunrender/network/](src/next/java/dev/vdfrunrender/network/) — 14 files

Payload codecs for VFX and for the four skill input channels, neutral scene/timeline bookkeeping, parameter catalogue, command/event server adapters.

```text
ChargedOrbPayloads.java  EffectSpawn.java  GravityOrbPayloads.java  LaserPayloads.java
NetworkParameters.java  ProjectilePayloads.java  SweepPayloads.java  SyncClientScene.java
SyncServerState.java  VfxNetwork.java  VfxPayloads.java  VfxServerCommand.java
VfxServerEvents.java  VfxTimeline.java
```

### [src/next/java/dev/vdfrunrender/render/](src/next/java/dev/vdfrunrender/render/) — 53 files

Vanilla render types, backend, culling/budgets, textures/flipbooks, geometry submission, cleanup recovery and specialized presentation renderers.

```text
AerodynamicVfxRenderer.java  AirTunnelRenderer.java  AttachedShockRenderer.java  BasicGeometryRenderer.java
BasicGeometryTopology.java  BasicMeshes.java  BasicRenderBackend.java  BeamBillboard.java
ContinuousSheathRenderer.java  CountingVertexConsumer.java  CrescentArcRenderer.java  CustomMeshRenderer.java
DistortionGlState.java  DistortionRenderPipeline.java  DomeMeshCache.java  DynamicMeshRenderer.java
ElectricArcFieldRenderer.java  FlameBillboard.java  FlipbookFrames.java  FlowCutRenderer.java
FluidSurfacePresentation.java  GeometryExtractor.java  GpuFrameTimer.java  GpuParticleRenderer.java
GroundCompressionRenderer.java  OrbEnergySurface.java  ParametricBasicMesh.java  ParametricBasicMeshCache.java
ParticleFieldRenderer.java  ParticleMaterialFrames.java  PlaybackRenderTypes.java  ProceduralMeshRenderer.java
QuadricDomeRenderer.java  RenderBackend.java  RenderBounds.java  RenderCleanupRunner.java  RenderQuality.java
RenderVisibility.java  RibbonMesh.java  SplineMeshRenderer.java  SplineTopologyCountCache.java
TexturedConeMesh.java  TexturedCubeMesh.java  TexturedDirectionalHullMesh.java  TexturedPyramidMesh.java
TexturedSphereMesh.java  VfxBufferSource.java  VolumeRenderPipeline.java  VolumeSliceBatch.java
VolumeSliceGlPass.java  VolumeSliceInput.java  VolumeSlicePayload.java  VolumeSubsetPolicy.java
```

### [src/next/java/dev/vdfrunrender/render/compute/](src/next/java/dev/vdfrunrender/render/compute/) — 1 files

Optional GL 4.3 simulation compute; capability/fallback/staged commits/barriers/state restoration/cleanup.

```text
Gl43ComputeBackend.java
```

### [src/next/java/dev/vdfrunrender/runtime/](src/next/java/dev/vdfrunrender/runtime/) — 32 files

Definition/resource composition, instance/manager bridge, world attachments, particle features and specialized effect presentations.

```text
AirTunnelPlayback.java  ArcProjectileFlight.java  AttachmentMotion.java  AttachmentTarget.java
BeamBinding.java  CustomMeshBaker.java  CustomMeshResources.java  EffectPose.java  FlightDocuments.java
FluidDroplet.java  GroundCompressionPlayback.java  MotionPaths.java  MovingEffects.java  OrbEnergy.java
ParticleCollisionQuery.java  ParticleCollisionQueryCache.java  ParticleFeatures.java  PointBeam.java
ProceduralMeshCache.java  ProceduralMeshData.java  ProjectileFlight.java  RibbonTrails.java
ShockwaveDome.java  TextureResources.java  TransformAssembler.java  VdfAttachmentTransform.java
VdfDefinitionRegistry.java  VdfInstance.java  VdfMeshDebugOverlay.java  VdfRuntimeManager.java
VisualTemplates.java  WakeSequencePlayback.java
```

### [src/next/java/dev/vdfrunrender/gameplay/runtime/](src/next/java/dev/vdfrunrender/gameplay/runtime/) — 18 files

Server-side Minecraft adapters for the `:gameplay` rules: one `*Runtime` per skill holding the engine and ticking it, a `*Sessions` map keyed by `MinecraftServer`, an `*Adapter` that reads entities and applies vanilla damage, plus `SkillCommand`, `GameplaySessions` and payload-facing client inputs of the same families. The server runs these every tick from `VfxServerEvents`; it does not run VFX playback. Not covered by an automated boundary task.

```text
ChargedOrbRuntime.java  ChargedOrbSessions.java  GameplaySessions.java  GravityOrbAdapter.java
GravityOrbPullTicker.java  GravityOrbRuntime.java  GravityOrbSessions.java  LaserAdapter.java
LaserRuntime.java  LaserSessions.java  ProjectileAdapter.java  ProjectileRuntime.java
ProjectileSessions.java  SkillCommand.java  StrikeAdapter.java  SweepAdapter.java
SweepRuntime.java  SweepSessions.java
```

### [src/gameplay/java/dev/vdfrunrender/gameplay/](src/gameplay/java/dev/vdfrunrender/gameplay/) — 38 files

Pure Java skill rules; no Minecraft, no Core, no runtime dependency, so the whole module runs on a plain JVM in `tests/gameplay/java`. Each skill family is self-contained rather than sharing one interface: `Projectile*` (flight, blast, volley, launch gate, retirement, candidates, world query), `Laser*` (beam, cast, pulse, targets, damage), `Sweep*` (arc, cast, engine, targets), `ChargedOrb*`, `GravityOrb*`, `Area*`, plus the shared `GameplayEngine`/`StrikeSpec`/`StrikeOrdering` prototype, `PulseGate`, `SegmentBoxContact` and `LoadedBoundary`.

```text
AreaCandidate.java  AreaEligibility.java  AreaTargets.java  ChargedOrbCharge.java  ChargedOrbEngine.java
ChargedOrbSpec.java  GameplayEngine.java  GravityOrbEngine.java  GravityOrbPull.java  GravityOrbSpec.java
LaserBeam.java  LaserCandidate.java  LaserCast.java  LaserDamage.java  LaserEngine.java  LaserPulse.java
LaserSpec.java  LaserTargets.java  LoadedBoundary.java  ProjectileBlast.java  ProjectileCandidates.java
ProjectileFlight.java  ProjectileLaunchGate.java  ProjectileRetirement.java  ProjectileSpec.java
ProjectileTuning.java  ProjectileVolley.java  ProjectileWorldQuery.java  PulseGate.java
SegmentBoxContact.java  StrikeOrdering.java  StrikeSpec.java  SweepArc.java  SweepCandidate.java
SweepCast.java  SweepEngine.java  SweepSpec.java  SweepTargets.java
```

## Resources, examples and tooling

| Path | Use / caution |
|---|---|
| [runtime capabilities](src/next/resources/assets/vdfrunrender/capabilities.json) | Live runtime target; pair flags with `VdfDefinitionRegistry.validate` |
| [VDF assets](src/next/resources/assets/vdfrunrender/vdf/) | Authored effect resources, including audit scenes |
| [Shared visuals](src/next/resources/assets/vdfrunrender/vfx_templates/) | Resource composition inputs; changing shared visuals affects referencing effects |
| [Textures](src/next/resources/assets/vdfrunrender/textures/) | PNG/flipbook assets; avoid binary-to-text context dumps |
| [Translations](src/next/resources/assets/vdfrunrender/lang/) | English/Vietnamese UI text |
| [Core examples](tests/fixtures/core/examples/), [targets](core/targets/) | Standalone examples and older target capability inputs; not automatically live runtime capabilities |
| [Root fixtures](tests/fixtures/), [Core test resources](tests/core/resources/), [Runtime test resources](tests/next/resources/) | Regression/compatibility data; root Gradle sets Core test working directory to `tests/fixtures/core` |
| [Example resource pack](examples/particle-features/resourcepack/) | Source example resource-pack inputs |
| [Core benchmarks](benchmarks/core/) | Comparison harnesses; inspect how selected build task invokes them |
| [Tools](tools/) | `generate-*.py` writes resources; asset prompt JSON/text is preparation data |
| [Probes](tests/client/) | Real-client subscribers plus some UI comparison helpers; not ordinary library source |

## Commands and evidence

Run from project root. These commands were checked against definitions, not executed
as passing application checks in this documentation task.

```powershell
powershell.exe -File dev.ps1 test    # logic gate (excludes JUnit tags "gl" and "benchmark")
powershell.exe -File dev.ps1 testgl  # logic + GL correctness gate (target GPU; benchmarks separate)
powershell.exe -File dev.ps1 build
powershell.exe -File dev.ps1 run
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :gameplay:check --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PworldProbe --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PpanelProbe --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PburstProbe --offline --no-daemon --console=plain --max-workers=1
python tools/run-multiplayer-probe.py
python tools/run-multiplayer-wake-probe.py
python tools/run-wake-render-probe.py
```

`test` = Core check (tests/boundary/coverage), gameplay rule tests, runtime tests
and runtime JAR. `testgl` adds `:runtime:testGl`. `build` = runtime JAR. `run`
launches a client; launch alone is not a probe pass.
Core coverage configuration is an 80% line threshold, not measured coverage here.
Read [runrender-quality](.agents/skills/runrender-quality/SKILL.md) and the selected
launcher for checked JDK 21 discovery and required prepared classes, temporary
paths, ModDev launch arguments and probe world.
Reports go under `runtime/build/reports/`; inspect fresh host/guest/capture data.

For the authored 512-particle CPU workload, use
[`run-fluid-drop-cpu-benchmark.py`](tools/run-fluid-drop-cpu-benchmark.py), backed
by `:core:fluidDropBenchmark`. The separate
[`run-fluid-drop-performance-probe.py`](tools/run-fluid-drop-performance-probe.py)
measures one real-world instance and stopped control, with an immutable camera
reference and three sessions. Both require comparable original/candidate code;
see [the fluid repair plan](docs/plans/FLUID_DROP_PERFORMANCE_REPAIR_PLAN.md) for inputs and
acceptance budgets. Their existence is not a performance pass.

Do not use `npm run verify` as a substitute: `core/package.json` / `tsconfig.json`
point at an absent `core/archive/typescript` input tree in this snapshot. P8
inventory (2026-10-24): no in-repo consumer; decision KEEP the manifests as a
compatibility surface for possible out-of-repo consumers, with this warning
as the operative guidance.

## Maintenance

Update links, package inventory and symbol line hints after source moves/renames.
Refresh flows after ownership, codec, lifecycle or render-path changes. Mark
unverified behavior as unknown. Keep this map scoped to navigation rather than
adding full source or historical probe output. The actual code remains the
behavioral source of truth.
