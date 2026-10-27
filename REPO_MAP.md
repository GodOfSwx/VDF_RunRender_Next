# RunRender repository map

Documentation navigation: [README.md](README.md). Current debt work follows
[C0–C9](ARCHITECTURE_DEBT_CLOSURE_PLAN.md); authoring guides and earlier plans
are grouped under `docs/`. Source ownership below is unchanged by that layout.

Compact navigation inventory, inspected 2026-10-23. Start with [DNA.md](DNA.md).
Use [FLOWS.md](FLOWS.md) for behavior, [AERODYNAMICS.md](docs/guides/AERODYNAMICS.md) for aerodynamic simulation and ground reaction authoring, [FLUID_TRAITS.md](docs/guides/FLUID_TRAITS.md) for liquid trait authoring, and [FORCE_FIELDS.md](docs/guides/FORCE_FIELDS.md) for attraction/repulsion and trajectory controls. All paths are relative to this root.
This is a curated source map plus a complete production Java filename inventory,
not an AST-generated call graph or an Aider/GitNexus export.

## How to use with DeepSeek

1. Initial context: `DNA.md`; add this map if the task needs file discovery.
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

| Gateway | Symbol / ownership | Line hint |
|---|---|---:|
| [Model](core/src/main/java/dev/archetype/vfx/core/Model.java) | `Definition`, `Component`, `Phase`, `Snapshot`; neutral typed contracts | 11 |
| [VdfLoader](core/src/main/java/dev/archetype/vfx/core/VdfLoader.java) | `load`, `loadPermissive`, `bind`; public loading facade | 10 |
| [DefinitionLoader](core/src/main/java/dev/archetype/vfx/core/definition/DefinitionLoader.java) | Internal loading gateway; typed definition decoders | 10 |
| [AuthoringPipeline](core/src/main/java/dev/archetype/vfx/core/authoring/AuthoringPipeline.java) | Lower compact gameplay/Quick/control/path inputs | 10 |
| [JsonValidation](core/src/main/java/dev/archetype/vfx/core/validation/JsonValidation.java) | `parse`, `read`; strict JSON primitives and limits | 13 |
| [CoreCompiler](core/src/main/java/dev/archetype/vfx/core/CoreCompiler.java) | `loadCapabilities`, `analyze`, `toIrJson`; target/IR negotiation | 9 |
| [CoreEffectInstance](core/src/main/java/dev/archetype/vfx/core/CoreEffectInstance.java) | `advance`, `update`, `snapshotInto`, `checkpoint`, `restore`; stable facade | 8 |
| [PlaybackEngine](core/src/main/java/dev/archetype/vfx/core/playback/PlaybackEngine.java) | Authoritative playback coordinator and owned helper graph | 11 |
| [CorePhaseMachine](core/src/main/java/dev/archetype/vfx/core/playback/CorePhaseMachine.java) | Clock/phase/component boundaries, emission and particle scheduling | 12 |
| [CoreParticleMotion](core/src/main/java/dev/archetype/vfx/core/playback/CoreParticleMotion.java) | `integrateForceParticlesTo`; ordinary particle force integration | 11 |
| [CoreFluidSimulation](core/src/main/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java) | `advance`; fluid stepping per authored component | 12 |
| [CoreMeshPlayback](core/src/main/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java) | Core playback owner for authored CLOTH/ROD components; V2 facades -> mesh snapshots | 24 |
| [VolumeSupport](core/src/main/java/dev/archetype/vfx/core/VolumeSupport.java) / [VolumeDensity](core/src/main/java/dev/archetype/vfx/core/VolumeDensity.java) / [VolumeOptics](core/src/main/java/dev/archetype/vfx/core/VolumeOptics.java) | Platform-neutral volume support intersections, density sampling and optical integration | — |
| [MeshFrameBuffer](core/src/main/java/dev/archetype/vfx/core/MeshFrameBuffer.java) | Caller-owned dynamic mesh snapshot layout and capacity bounds | 9 |
| [CorePlaybackTimeline](core/src/main/java/dev/archetype/vfx/core/CorePlaybackTimeline.java) | `advance`, `seek`; bounded checkpoints and ordered input journal | 13 |
| [CoreFrameInterpolator](core/src/main/java/dev/archetype/vfx/core/CoreFrameInterpolator.java) | Reusable component presentation interpolation | 9 |
| [ComputeRegistry](core/src/main/java/dev/archetype/vfx/core/compute/ComputeRegistry.java) | `register`, `stepFluid`; staged commit, CPU default/recovery | 13 |
| [CpuFallbackComputeBackend](core/src/main/java/dev/archetype/vfx/core/compute/CpuFallbackComputeBackend.java) / [FluidParticleForceGatherPool](core/src/main/java/dev/archetype/vfx/core/compute/FluidParticleForceGatherPool.java) | Conservative WCSPH pass bounds; synchronous force gathering with scalar float order and staged results | 17 / 7 |
| [V2ClothInstance](core/src/main/java/dev/archetype/vfx/core/v2/V2ClothInstance.java) | V2 cloth facade called by `CoreMeshPlayback`; see the mesh snapshot/render bridge | 18 |
| [FluidImpactSplash](core/src/main/java/dev/archetype/vfx/core/playback/FluidImpactSplash.java) | Core deterministic fluid collision response helper | 6 |
| [AirTunnelSpec](core/src/main/java/dev/archetype/vfx/core/AirTunnelSpec.java) / [GroundCompressionSpec](core/src/main/java/dev/archetype/vfx/core/GroundCompressionSpec.java) | Typed Core settings consumed by Runtime playback/presentation adapters | 8 / 6 |
| [VdfRunRenderMod](runtime/src/main/java/dev/vdfrunrender/VdfRunRenderMod.java) | Common mod registration; payload bus listener | 6 |
| [VdfRunRenderClient](runtime/src/main/java/dev/vdfrunrender/client/VdfRunRenderClient.java) | Client setup, post-tick, AFTER_LEVEL render, GUI Post and cleanup | 13 |
| [VdfDefinitionRegistry](runtime/src/main/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) | `prepare`, `validate`, `apply`; resources, capability gate, last-valid retention | 10 |
| [VdfRuntimeManager](runtime/src/main/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java) | Local active ownership, capacities, play variants and external-clock exclusion | 9 |
| [VdfInstance](runtime/src/main/java/dev/vdfrunrender/runtime/VdfInstance.java) | `tick`, `prepareRender`, `isFinished`; Core bridge, buffers and tails | 18 |
| [BasicRenderBackend](runtime/src/main/java/dev/vdfrunrender/render/BasicRenderBackend.java) | `render`, `renderPrepared`; selection/interpolation/submission/flush | 15 |
| [VolumeRenderPipeline](runtime/src/main/java/dev/vdfrunrender/render/VolumeRenderPipeline.java) / [VolumeSliceInput](runtime/src/main/java/dev/vdfrunrender/render/VolumeSliceInput.java) / [VolumeSliceBatch](runtime/src/main/java/dev/vdfrunrender/render/VolumeSliceBatch.java) / [VolumeSlicePayload](runtime/src/main/java/dev/vdfrunrender/render/VolumeSlicePayload.java) / [VolumeSliceGlPass](runtime/src/main/java/dev/vdfrunrender/render/VolumeSliceGlPass.java) | Backend-owned volume bridge: scalar snapshots, bounded CPU preparation, vanilla position/color pass; gated by [VolumeSubsetPolicy](runtime/src/main/java/dev/vdfrunrender/render/VolumeSubsetPolicy.java), [RenderQuality](runtime/src/main/java/dev/vdfrunrender/render/RenderQuality.java), [RenderBounds](runtime/src/main/java/dev/vdfrunrender/render/RenderBounds.java), [VdfDefinitionRegistry](runtime/src/main/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) and shipped [capabilities.json](runtime/src/main/resources/assets/vdfrunrender/capabilities.json) | — |
| [DynamicMeshRenderer](runtime/src/main/java/dev/vdfrunrender/render/DynamicMeshRenderer.java) | Interpolates and submits cloth/rod mesh snapshots from `VdfInstance` | 23 |
| [FluidDroplet](runtime/src/main/java/dev/vdfrunrender/runtime/FluidDroplet.java) / [FluidSurfacePresentation](runtime/src/main/java/dev/vdfrunrender/render/FluidSurfacePresentation.java) | Sphere-fluid admission and surface presentation | 6 / 12 |
| [PlaybackRenderTypes](runtime/src/main/java/dev/vdfrunrender/render/PlaybackRenderTypes.java) | Vanilla visual shaders and draw-state construction | 11 |
| [Gl43ComputeBackend](runtime/src/main/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java) | GL simulation kernels, SSBO/barrier/state/cleanup and fallback | 28 |
| [VdfEffectBrowserScreen](runtime/src/main/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java) | Browser panels, interactive controls and GUI entry | 18 |
| [VdfPlaybackBrowserController](runtime/src/main/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java) | Search/preview/repeat/placement/trajectory controller | 7 |
| [VfxPlayback](runtime/src/main/java/dev/vdfrunrender/api/VfxPlayback.java) | Client owner-thread Java API | 5 |
| [ServerVfxPlayback](runtime/src/main/java/dev/vdfrunrender/api/ServerVfxPlayback.java) | `play`, `playMoving`, `playAttached`, controls; start at gameTime + 2 | 16 |
| [VfxPayloads](runtime/src/main/java/dev/vdfrunrender/network/VfxPayloads.java) | `Start`, `Stop`, `Control`; wire codecs and limits | 13 |
| [SyncServerState](runtime/src/main/java/dev/vdfrunrender/network/SyncServerState.java) | Dimension audience, timeline snapshots, expiry and deliveries | 8 |
| [SyncClientScene](runtime/src/main/java/dev/vdfrunrender/network/SyncClientScene.java) | Replay/catch-up, visibility gating, control validation and retirement | 8 |
| [ClientVfxNetwork](runtime/src/main/java/dev/vdfrunrender/client/ClientVfxNetwork.java) | Physical-client network adapter; external-clock instance factory | 12 |
| [VfxProfiler](runtime/src/main/java/dev/vdfrunrender/diagnostics/VfxProfiler.java) | CPU stage windows, populations/vertices/flush and compute counters | 6 |

## Task -> first source -> focused verification

Test links identify existing coverage to inspect, not a current pass result.
Static source and test names do not certify behavior; inspect each test body and
run fresh checks for the claim. For Java/runtime changes run the project gate
plus the real probes required by `AGENTS.md`; a focused unit test is not a
substitute for affected client behavior.

| Change | Read first | Existing focused tests |
|---|---|---|
| Schema/authoring/parameters | [VdfLoader](core/src/main/java/dev/archetype/vfx/core/VdfLoader.java), [Model](core/src/main/java/dev/archetype/vfx/core/Model.java), [AuthoringPipeline](core/src/main/java/dev/archetype/vfx/core/authoring/AuthoringPipeline.java), [CoreCompiler](core/src/main/java/dev/archetype/vfx/core/CoreCompiler.java) | [GameplayVdfAuthoringTest](core/src/test/java/dev/archetype/vfx/core/GameplayVdfAuthoringTest.java), [DynamicParameterTest](core/src/test/java/dev/archetype/vfx/core/DynamicParameterTest.java), [SdfOperatorCapabilityTest](core/src/test/java/dev/archetype/vfx/core/SdfOperatorCapabilityTest.java) |
| Phase/lifecycle/checkpoint/seek | [CoreEffectInstance](core/src/main/java/dev/archetype/vfx/core/CoreEffectInstance.java), [PlaybackEngine](core/src/main/java/dev/archetype/vfx/core/playback/PlaybackEngine.java), [CorePlaybackTimeline](core/src/main/java/dev/archetype/vfx/core/CorePlaybackTimeline.java) | [LifecycleAndContractTest](core/src/test/java/dev/archetype/vfx/core/LifecycleAndContractTest.java), [CorePlaybackTimelineTest](core/src/test/java/dev/archetype/vfx/core/CorePlaybackTimelineTest.java), [CheckpointDeltaTest](core/src/test/java/dev/archetype/vfx/core/CheckpointDeltaTest.java) |
| CLOTH/ROD Core playback, checkpoint and Runtime mesh bridge | [CoreMeshPlayback](core/src/main/java/dev/archetype/vfx/core/playback/CoreMeshPlayback.java), [MeshFrameBuffer](core/src/main/java/dev/archetype/vfx/core/MeshFrameBuffer.java), [VdfInstance](runtime/src/main/java/dev/vdfrunrender/runtime/VdfInstance.java), [DynamicMeshRenderer](runtime/src/main/java/dev/vdfrunrender/render/DynamicMeshRenderer.java), [BasicRenderBackend](runtime/src/main/java/dev/vdfrunrender/render/BasicRenderBackend.java) | [CoreMeshPlaybackTest](core/src/test/java/dev/archetype/vfx/core/playback/CoreMeshPlaybackTest.java), [MeshFrameBufferTest](core/src/test/java/dev/archetype/vfx/core/MeshFrameBufferTest.java), [DynamicMeshPresentationTest](core/src/test/java/dev/archetype/vfx/core/v2/DynamicMeshPresentationTest.java), [DynamicMeshIntegrationTest](runtime/src/test/java/dev/vdfrunrender/render/DynamicMeshIntegrationTest.java) |
| Particles/forces/trails | [CoreParticleMotion](core/src/main/java/dev/archetype/vfx/core/playback/CoreParticleMotion.java), [CoreParticleLifecycle](core/src/main/java/dev/archetype/vfx/core/playback/CoreParticleLifecycle.java), [CoreParticleTrails](core/src/main/java/dev/archetype/vfx/core/playback/CoreParticleTrails.java) | [ParticleSimulationTest](core/src/test/java/dev/archetype/vfx/core/ParticleSimulationTest.java), [ParticleDynamicsBackendTest](core/src/test/java/dev/archetype/vfx/core/ParticleDynamicsBackendTest.java), [ParticleTrailTest](core/src/test/java/dev/archetype/vfx/core/ParticleTrailTest.java) |
| Fluid/compute ownership | [CoreFluidSimulation](core/src/main/java/dev/archetype/vfx/core/playback/CoreFluidSimulation.java), [ComputeRegistry](core/src/main/java/dev/archetype/vfx/core/compute/ComputeRegistry.java), [Gl43ComputeBackend](runtime/src/main/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java) | [CoreFluidSimulationTest](core/src/test/java/dev/archetype/vfx/core/playback/CoreFluidSimulationTest.java), [FluidConsistencyRegressionTest](core/src/test/java/dev/archetype/vfx/core/playback/FluidConsistencyRegressionTest.java), [FluidLifecycleIntegrationTest](runtime/src/test/java/dev/vdfrunrender/render/compute/FluidLifecycleIntegrationTest.java) |
| Compute commit/fallback/barriers | [ComputeRegistry](core/src/main/java/dev/archetype/vfx/core/compute/ComputeRegistry.java), [ParticleComputeLayout](core/src/main/java/dev/archetype/vfx/core/compute/ParticleComputeLayout.java), [FluidComputeLayout](core/src/main/java/dev/archetype/vfx/core/compute/FluidComputeLayout.java), [Gl43ComputeBackend](runtime/src/main/java/dev/vdfrunrender/render/compute/Gl43ComputeBackend.java) | [ComputeRecoveryRegressionTest](core/src/test/java/dev/archetype/vfx/core/compute/ComputeRecoveryRegressionTest.java), [ComputeBoundaryAndBarrierTest](core/src/test/java/dev/archetype/vfx/core/compute/ComputeBoundaryAndBarrierTest.java), [ComputePlaybackWiringTest](runtime/src/test/java/dev/vdfrunrender/render/compute/ComputePlaybackWiringTest.java) |
| Spline/path/surface | [SplineSampling](core/src/main/java/dev/archetype/vfx/core/SplineSampling.java), [SplineGraphTopology](core/src/main/java/dev/archetype/vfx/core/SplineGraphTopology.java), [GeometrySurfaceSpawnSampler](core/src/main/java/dev/archetype/vfx/core/GeometrySurfaceSpawnSampler.java) | [SplineGraphParticleFlowTest](core/src/test/java/dev/archetype/vfx/core/SplineGraphParticleFlowTest.java), [SplineMeshSurfaceSpawnTest](core/src/test/java/dev/archetype/vfx/core/SplineMeshSurfaceSpawnTest.java), [AdaptiveSplineSamplingTest](core/src/test/java/dev/archetype/vfx/core/AdaptiveSplineSamplingTest.java) |
| Core V2 standalone cloth/rod/coupling/topology/collision | [V2ClothInstance](core/src/main/java/dev/archetype/vfx/core/v2/V2ClothInstance.java), [V2RodInstance](core/src/main/java/dev/archetype/vfx/core/v2/V2RodInstance.java), [V2CoupledClothRodInstance](core/src/main/java/dev/archetype/vfx/core/v2/V2CoupledClothRodInstance.java), [ContinuousCapsuleQuery](core/src/main/java/dev/archetype/vfx/core/v2/collision/ContinuousCapsuleQuery.java) | [V2ClothInstanceAndCouplerTest](core/src/test/java/dev/archetype/vfx/core/v2/V2ClothInstanceAndCouplerTest.java), [V2RodInstanceTest](core/src/test/java/dev/archetype/vfx/core/v2/V2RodInstanceTest.java), [ContinuousCollisionTest](core/src/test/java/dev/archetype/vfx/core/v2/ContinuousCollisionTest.java) |
| Fluid impact splash / sphere droplets / surface | [FluidImpactSplashSpec](core/src/main/java/dev/archetype/vfx/core/FluidImpactSplashSpec.java), [FluidImpactSplash](core/src/main/java/dev/archetype/vfx/core/playback/FluidImpactSplash.java), [FluidDroplet](runtime/src/main/java/dev/vdfrunrender/runtime/FluidDroplet.java), [FluidSurfacePresentation](runtime/src/main/java/dev/vdfrunrender/render/FluidSurfacePresentation.java) | [FluidImpactSplashTest](core/src/test/java/dev/archetype/vfx/core/playback/FluidImpactSplashTest.java), [FluidImpactSplashContractTest](core/src/test/java/dev/archetype/vfx/core/playback/FluidImpactSplashContractTest.java), [FluidDropletAssetsTest](runtime/src/test/java/dev/vdfrunrender/runtime/FluidDropletAssetsTest.java), [FluidSurfaceQualityTest](runtime/src/test/java/dev/vdfrunrender/render/FluidSurfaceQualityTest.java), [FluidSurfaceSplashTest](runtime/src/test/java/dev/vdfrunrender/runtime/FluidSurfaceSplashTest.java) |
| Resources/templates/textures | [VdfDefinitionRegistry](runtime/src/main/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java), [FlightDocuments](runtime/src/main/java/dev/vdfrunrender/runtime/FlightDocuments.java), [VisualTemplates](runtime/src/main/java/dev/vdfrunrender/runtime/VisualTemplates.java), [TextureResources](runtime/src/main/java/dev/vdfrunrender/runtime/TextureResources.java) | [SharedFlightTest](runtime/src/test/java/dev/vdfrunrender/runtime/SharedFlightTest.java), [VisualInheritanceTest](runtime/src/test/java/dev/vdfrunrender/runtime/VisualInheritanceTest.java), [TextureDefinitionTest](runtime/src/test/java/dev/vdfrunrender/runtime/TextureDefinitionTest.java) |
| VDF file-to-ID parity and reload retention | [FlightDocuments](runtime/src/main/java/dev/vdfrunrender/runtime/FlightDocuments.java), [VdfDefinitionRegistry](runtime/src/main/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) | [VdfResourceMappingTest](runtime/src/test/java/dev/vdfrunrender/runtime/VdfResourceMappingTest.java) |
| Render selection/geometry/materials | [BasicRenderBackend](runtime/src/main/java/dev/vdfrunrender/render/BasicRenderBackend.java), [RenderVisibility](runtime/src/main/java/dev/vdfrunrender/render/RenderVisibility.java), [PlaybackRenderTypes](runtime/src/main/java/dev/vdfrunrender/render/PlaybackRenderTypes.java), [FlipbookFrames](runtime/src/main/java/dev/vdfrunrender/render/FlipbookFrames.java) | [RenderVisibilityTest](runtime/src/test/java/dev/vdfrunrender/render/RenderVisibilityTest.java), [TexturedBillboardTest](runtime/src/test/java/dev/vdfrunrender/render/TexturedBillboardTest.java), [FlipbookPlaybackTest](runtime/src/test/java/dev/vdfrunrender/render/FlipbookPlaybackTest.java) |
| Volume Field S1 CPU/GL path and normal admission | [VolumeSupport](core/src/main/java/dev/archetype/vfx/core/VolumeSupport.java), [VolumeDensity](core/src/main/java/dev/archetype/vfx/core/VolumeDensity.java), [VolumeOptics](core/src/main/java/dev/archetype/vfx/core/VolumeOptics.java), [VolumeRenderPipeline](runtime/src/main/java/dev/vdfrunrender/render/VolumeRenderPipeline.java), [VolumeSubsetPolicy](runtime/src/main/java/dev/vdfrunrender/render/VolumeSubsetPolicy.java), [VolumeSliceBatch](runtime/src/main/java/dev/vdfrunrender/render/VolumeSliceBatch.java), [VolumeSlicePayload](runtime/src/main/java/dev/vdfrunrender/render/VolumeSlicePayload.java), [VolumeSliceGlPass](runtime/src/main/java/dev/vdfrunrender/render/VolumeSliceGlPass.java), [VdfDefinitionRegistry](runtime/src/main/java/dev/vdfrunrender/runtime/VdfDefinitionRegistry.java) | [VolumeSupportTest](core/src/test/java/dev/archetype/vfx/core/VolumeSupportTest.java), [VolumeDensityTest](core/src/test/java/dev/archetype/vfx/core/VolumeDensityTest.java), [VolumeOpticsTest](core/src/test/java/dev/archetype/vfx/core/VolumeOpticsTest.java), [VolumeIntegrationRegressionTest](runtime/src/test/java/dev/vdfrunrender/render/VolumeIntegrationRegressionTest.java), [VolumeSubsetPolicyTest](runtime/src/test/java/dev/vdfrunrender/render/VolumeSubsetPolicyTest.java), [VolumeSliceBatchTest](runtime/src/test/java/dev/vdfrunrender/render/VolumeSliceBatchTest.java), [VolumeSlicePayloadTest](runtime/src/test/java/dev/vdfrunrender/render/VolumeSlicePayloadTest.java), [VolumeSliceGlPassTest](runtime/src/test/java/dev/vdfrunrender/render/VolumeSliceGlPassTest.java), [RuntimeGeometrySupportTest](runtime/src/test/java/dev/vdfrunrender/runtime/RuntimeGeometrySupportTest.java) |
| Basic geometry dimensions/topology/cache | [BasicGeometryTopology](runtime/src/main/java/dev/vdfrunrender/render/BasicGeometryTopology.java), [BasicGeometryRenderer](runtime/src/main/java/dev/vdfrunrender/render/BasicGeometryRenderer.java), [ParametricBasicMesh](runtime/src/main/java/dev/vdfrunrender/render/ParametricBasicMesh.java), [ParametricBasicMeshCache](runtime/src/main/java/dev/vdfrunrender/render/ParametricBasicMeshCache.java) | [BasicGeometryContractTest](runtime/src/test/java/dev/vdfrunrender/render/BasicGeometryContractTest.java), [BasicGeometryIntegrationRegressionTest](runtime/src/test/java/dev/vdfrunrender/render/BasicGeometryIntegrationRegressionTest.java), [BasicMeshPortTest](runtime/src/test/java/dev/vdfrunrender/render/BasicMeshPortTest.java), [ParametricBasicMeshTest](runtime/src/test/java/dev/vdfrunrender/render/ParametricBasicMeshTest.java), [verifier tests](tools/tests/test_basic_geometry_probe.py) |
| Basic geometry bounds/culling and manager-to-emitter path | [RenderBounds](runtime/src/main/java/dev/vdfrunrender/render/RenderBounds.java), [RenderVisibility](runtime/src/main/java/dev/vdfrunrender/render/RenderVisibility.java), [RenderQuality](runtime/src/main/java/dev/vdfrunrender/render/RenderQuality.java), [VdfRuntimeManager](runtime/src/main/java/dev/vdfrunrender/runtime/VdfRuntimeManager.java) | [BasicGeometryBoundsTest](runtime/src/test/java/dev/vdfrunrender/render/BasicGeometryBoundsTest.java), [BasicGeometryPipelineTest](runtime/src/test/java/dev/vdfrunrender/render/BasicGeometryPipelineTest.java), [RuntimeGeometrySupportTest](runtime/src/test/java/dev/vdfrunrender/runtime/RuntimeGeometrySupportTest.java) |
| Attachments/collision/placement | [VdfInstance](runtime/src/main/java/dev/vdfrunrender/runtime/VdfInstance.java), [AttachmentMotion](runtime/src/main/java/dev/vdfrunrender/runtime/AttachmentMotion.java), [MinecraftParticleCollisions](runtime/src/main/java/dev/vdfrunrender/client/MinecraftParticleCollisions.java) | [AttachmentMotionTest](runtime/src/test/java/dev/vdfrunrender/runtime/AttachmentMotionTest.java), [CoreCollisionSamplingTest](core/src/test/java/dev/archetype/vfx/core/CoreCollisionSamplingTest.java), [RigidAttachmentTest](runtime/src/test/java/dev/vdfrunrender/runtime/RigidAttachmentTest.java) |
| Server/wire/replay/controls | [ServerVfxPlayback](runtime/src/main/java/dev/vdfrunrender/api/ServerVfxPlayback.java), [VfxPayloads](runtime/src/main/java/dev/vdfrunrender/network/VfxPayloads.java), [SyncServerState](runtime/src/main/java/dev/vdfrunrender/network/SyncServerState.java), [SyncClientScene](runtime/src/main/java/dev/vdfrunrender/network/SyncClientScene.java) | [MultiplayerTest](runtime/src/test/java/dev/vdfrunrender/network/MultiplayerTest.java), [MultiplayerControlTest](runtime/src/test/java/dev/vdfrunrender/network/MultiplayerControlTest.java), [WakeServerRetentionContractTest](runtime/src/test/java/dev/vdfrunrender/network/WakeServerRetentionContractTest.java) |
| Wake / air tunnel / ground compression | [AirTunnelSpec](core/src/main/java/dev/archetype/vfx/core/AirTunnelSpec.java), [GroundCompressionSpec](core/src/main/java/dev/archetype/vfx/core/GroundCompressionSpec.java), [WakeSpawnCoordinator](core/src/main/java/dev/archetype/vfx/core/wake/WakeSpawnCoordinator.java), [WakeSequencePlayback](runtime/src/main/java/dev/vdfrunrender/runtime/WakeSequencePlayback.java), [GroundCompressionPlayback](runtime/src/main/java/dev/vdfrunrender/runtime/GroundCompressionPlayback.java), [AerodynamicVfxRenderer](runtime/src/main/java/dev/vdfrunrender/render/AerodynamicVfxRenderer.java) | [AirTunnelSpecTest](core/src/test/java/dev/archetype/vfx/core/AirTunnelSpecTest.java), [GroundCompressionSpecTest](core/src/test/java/dev/archetype/vfx/core/GroundCompressionSpecTest.java), [WakeSpawnCoordinatorTest](core/src/test/java/dev/archetype/vfx/core/wake/WakeSpawnCoordinatorTest.java), [GroundCompressionPlaybackTest](runtime/src/test/java/dev/vdfrunrender/runtime/GroundCompressionPlaybackTest.java), [WakeLingeringLifecycleTest](runtime/src/test/java/dev/vdfrunrender/render/WakeLingeringLifecycleTest.java) |
| UI/controller/markers | [VdfEffectBrowserScreen](runtime/src/main/java/dev/vdfrunrender/client/VdfEffectBrowserScreen.java), [VdfPlaybackBrowserController](runtime/src/main/java/dev/vdfrunrender/client/VdfPlaybackBrowserController.java), [VdfPlaybackInteraction](runtime/src/main/java/dev/vdfrunrender/client/VdfPlaybackInteraction.java), [VdfPlaybackMarkerOverlay](runtime/src/main/java/dev/vdfrunrender/client/VdfPlaybackMarkerOverlay.java) | [RuntimeBridgeTest](runtime/src/test/java/dev/vdfrunrender/RuntimeBridgeTest.java) |

UI behavior also requires panel/world interaction evidence; `RuntimeBridgeTest`
is only a starting contract check. GPU test names do not prove physical GL dispatch.
Network changes need the two-client probes; render changes need selected captures.
The fluid test links select existing cases; inspect their input combinations
before using them to support a solver/round-trip claim.

## Complete production Java filename inventory

Core: 222 Java files. Runtime: 98. Total: 320. Each block lists filenames directly inside its linked directory; append a name to that directory to resolve its path.
This is the complete inventory of Java files under the two production src/main/java trees, including package descriptors; generated build/bin copies are excluded.

### [core/src/main/java/dev/archetype/vfx/core/](core/src/main/java/dev/archetype/vfx/core/) — 116 files

Neutral model/math/solvers and compatibility gateways: expressions, curves/splines/SDF, particles, cloth/rod/fluid, collision, reusable frames, CLI and IR.

```text
AerodynamicShockwaveSolver.java  AffineFieldFrame.java  AirTunnelSpec.java  AnalyticalCollider.java
BatchExpressionEvaluator.java  BoidsSolver.java  BoidsSpec.java  Bounds3.java
BranchingSplineField.java  BufferCheckpoint.java  CheckpointArchive.java  ClothMeshBuffer.java
ClothSelfCollision.java  ClothSpec.java  ClothTopology.java  CompactWakeField.java
ContactGeometry.java  CoreCli.java  CoreCompiler.java  CoreEffectInstance.java  CoreException.java
CoreFrameInterpolator.java  CorePlaybackTimeline.java  CosseratRodSolver.java  CosseratSpec.java
DihedralConstraint.java  DistortionKinematics.java  DistortionSolverSpec.java
DivergenceFreeTurbulence.java  DynamicBoundsEvaluator.java  ExpressionCompiler.java
ExpressionEvaluator.java  FluidCouplingSpec.java  FluidCouplingSurface.java
FluidImpactSplashSpec.java  FluidSolidCoupler.java  FluidSurfaceMesh.java  FluidSurfaceSpec.java
ForceFieldSampler.java  GameplayFlowSpec.java  GameplayInputSpec.java  GeometryDeformationStack.java
GeometrySurfaceFrameSampler.java  GeometrySurfaceSpawnSampler.java  GpuParticleBuffer.java
GpuParticleSimulator.java  GroundCompressionSpec.java  MaxMinBudgetAllocator.java
MeshFrameBuffer.java  Model.java  OrientationMath.java  ParameterLayout.java
ParameterMutability.java  ParameterSlot.java  ParticleCurlNoise.java  ParticleDynamicsBackend.java
ParticleFrameData.java  ParticleFrameIndex.java  ParticleKinematicsBackend.java
ParticleMotionSampler.java  ParticleRenderBuffer.java  PositionBasedFluidSolver.java
PresentationChannels.java  PresentationValues.java  ProceduralDistortionMesh.java
ProceduralMath.java  QuaternionRodMath.java  QuickGameplayContract.java  RibbonPointBuffer.java
RodSpec.java  RotationMinimizingFrames.java  ScalarExpression.java  ScalarProgram.java
SdfSampler.java  SdfSurfaceFlow.java  SmokeMaterial.java  SoftBodySpec.java  SoftCollisionScene.java
SpatialHashGrid.java  SpatialRiftSolver.java  SphFluidSolver.java  SphFluidSpec.java
SplineBeamControls.java  SplineBranch.java  SplineControlPoints.java  SplineControlValues.java
SplineCurve.java  SplineFlowSpec.java  SplineFrameBuffer.java  SplineGraphOrbitFrames.java
SplineGraphParticleFlow.java  SplineGraphSpawnSampler.java  SplineGraphTopology.java
SplineMeshSection.java  SplineMeshTemplate.java  SplineRouteControls.java  SplineSampling.java
SplineSectionMorphPlan.java  SplineSectionSampling.java  SplineShaderWave.java
SplineSpawnSampler.java  SplineTubeField.java  SplineWaveSurfaceMetric.java  StiffnessTensor.java
SubEmitterParameters.java  SurfaceFlowSpec.java  ToroidalVortexField.java  ToroidalVortexSpec.java
TriangleBvh.java  TriangleSurfaceSampler.java  VdfCurveMigration.java  VdfLoader.java
VectorExpression.java  VectorProgram.java  XpbdClothSolver.java  XpbdRodSolver.java
```

### [core/src/main/java/dev/archetype/vfx/core/authoring/](core/src/main/java/dev/archetype/vfx/core/authoring/) — 11 files

Pre-playback lowering of gameplay/Quick/recipe/pattern/control/random/waypoint input; no live simulation owner.

```text
AuthoringPipeline.java  GameplayFlowControls.java  GameplayVdfAuthoring.java  package-info.java
QuickVdfAuthoring.java  QuickVdfPatternAuthoring.java  QuickVdfQualityAuthoring.java
QuickVdfRecipeAuthoring.java  RandomPathAuthoring.java  SharedControlAuthoring.java
WaypointPathAuthoring.java
```

### [core/src/main/java/dev/archetype/vfx/core/compute/](core/src/main/java/dev/archetype/vfx/core/compute/) — 8 files

Platform-neutral backend contract, buffer layouts, CPU fallback and dispatch/commit registry.

```text
ClothComputeLayout.java  ComputeBackend.java  ComputeBufferLayout.java  ComputeRegistry.java
CpuFallbackComputeBackend.java  FluidComputeLayout.java  FluidParticleForceGatherPool.java
ParticleComputeLayout.java
```

### [core/src/main/java/dev/archetype/vfx/core/definition/](core/src/main/java/dev/archetype/vfx/core/definition/) — 17 files

Typed definition decoding, parameter resolution/rebinding, authoring preparation and layout contracts. `ForceFieldDecoder` is the single typed force-field parser with named PARTICLE/MESH policies (radius default, seed domain, axis alias).
`VdfParameterResolver` owns kind/field-specific runtime geometry expression roots;
`VdfParameterBinding` recompiles only changed load-bound dependencies. See
`ParameterRebindContractTest` for nested programs, raw-field guards, partial/no-op
updates, bounded variants and checkpoint continuation.

```text
DefinitionLoader.java  ForceFieldDecoder.java  InstanceLayoutContract.java  package-info.java  ParticleGeometryParser.java
VdfAuthoringPreparation.java  VdfComponentDecoder.java  VdfCompositionDecoder.java
VdfCurveDecoder.java  VdfDefinitionDecoder.java  VdfGeometryDecoder.java  VdfMaterialDecoder.java
VdfParameterBinding.java  VdfParameterResolver.java  VdfPathDecoder.java
VdfPresentationDecoder.java  VdfSdfDecoder.java
```

### [core/src/main/java/dev/archetype/vfx/core/expression/](core/src/main/java/dev/archetype/vfx/core/expression/) — 3 files

Compiled expression machine, compilation and batch evaluation.
`ExpressionParityContractTest` pins 25 batch-compatible opcodes and four deliberate
scalar fallbacks (SMOOTHSTEP/POW/MOD/PROCEDURAL), including offset/tail/branch behavior.

```text
ExpressionBatches.java  ExpressionCompilation.java  ExpressionMachine.java
```

### [core/src/main/java/dev/archetype/vfx/core/geometry/](core/src/main/java/dev/archetype/vfx/core/geometry/) — 1 files

SDF typed-model support.

```text
SdfModelSupport.java
```

### [core/src/main/java/dev/archetype/vfx/core/math/](core/src/main/java/dev/archetype/vfx/core/math/) — 1 files

Curve sampling helpers.

```text
CurveSampling.java
```

### [core/src/main/java/dev/archetype/vfx/core/playback/](core/src/main/java/dev/archetype/vfx/core/playback/) — 25 files

Single authoritative playback graph: clocks, phases, parameters, emission, particle/fluid state, events, presentation and checkpoint restore/codec. `CoreMeshPlayback` gates mesh components on current-phase membership and converts authored tear ratios to the V2 relative-strain form exactly once at this boundary.

```text
CoreCheckpointCodec.java  CoreCheckpointRestore.java  CoreComponentTiming.java
CoreEmissionPlayback.java  CoreFluidSimulation.java  CoreMeshPlayback.java  CoreParameterState.java
CoreParameterUpdates.java  CoreParticleEvents.java  CoreParticleLifecycle.java
CoreParticleMotion.java  CoreParticlePlayback.java  CoreParticlePool.java
CoreParticleSlotIndex.java  CoreParticleStore.java  CoreParticleTrails.java  CorePhaseMachine.java
CorePlaybackContext.java  CorePlaybackMath.java  CorePresentationEvaluator.java
FluidImpactSplash.java  package-info.java  ParticleEventQueue.java  PlaybackCheckpoint.java
PlaybackEngine.java
```

### [core/src/main/java/dev/archetype/vfx/core/v2/](core/src/main/java/dev/archetype/vfx/core/v2/) — 4 files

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

### [core/src/main/java/dev/archetype/vfx/core/v2/collision/](core/src/main/java/dev/archetype/vfx/core/v2/collision/) — 10 files

V2 continuous capsule queries/workspaces, projected bounds and cutters.

```text
BallisticPunctureCutter.java  CandidateDirection.java  ContinuousCapsuleQuery.java
ContinuousCapsuleResult.java  ContinuousCapsuleWorkspace.java  ProjectedCapsuleBound.java
QueryStatus.java  SegmentTriangleDistance.java  SweptBladeCutter.java  V2ContinuousCollider.java
```

### [core/src/main/java/dev/archetype/vfx/core/v2/fracture/](core/src/main/java/dev/archetype/vfx/core/v2/fracture/) — 1 files

Voronoi fracture implementation.

```text
VoronoiFractureEngine.java
```

### [core/src/main/java/dev/archetype/vfx/core/v2/physics/](core/src/main/java/dev/archetype/vfx/core/v2/physics/) — 7 files

V2 dynamic XPBD cloth/self-collision, branching rods, collision workspace and fluid/soft-body coupling. `DynamicXpbdCloth` separates structural (stretch) from quad-diagonal (shear) edges using the HalfEdgeMesh.edgeIsShear topology flag (set by buildGrid; persisted through snapshots and checkpoints); both direct V2 step() entry points fail fast beyond 4096 substeps.

```text
BranchingCosseratRod.java  BranchingRodMaterialFrames.java  CoupledCollisionWorkspace.java
DynamicClothSelfCollision.java  DynamicXpbdCloth.java  HalfEdgeFluidSurface.java
V2SoftBodyCoupler.java
```

### [core/src/main/java/dev/archetype/vfx/core/v2/render/](core/src/main/java/dev/archetype/vfx/core/v2/render/) — 3 files

Core V2 direct mesh/tube output buffers. `MeshFrameBuffer` and Runtime `DynamicMeshRenderer` form a separate cloth/rod playback bridge; this does not connect every V2 output buffer.

```text
ContinuousTubeBuilder.java  DynamicMeshRenderBuffer.java  DynamicTubeRenderBuffer.java
```

### [core/src/main/java/dev/archetype/vfx/core/v2/topology/](core/src/main/java/dev/archetype/vfx/core/v2/topology/) — 1 files

Mutable half-edge mesh topology.

```text
HalfEdgeMesh.java
```

### [core/src/main/java/dev/archetype/vfx/core/validation/](core/src/main/java/dev/archetype/vfx/core/validation/) — 1 files

Strict JSON syntax/size/depth/finite-number checks and shared typed validation primitives.

```text
JsonValidation.java
```

### [core/src/main/java/dev/archetype/vfx/core/wake/](core/src/main/java/dev/archetype/vfx/core/wake/) — 13 files

Neutral trajectory history/polyline, aerodynamic snapshots/mailbox/style, wake spawning, quadric/air/ground math.

```text
AerodynamicMailbox.java  AerodynamicSnapshot.java  AerodynamicStylePreset.java
AirTunnelProfile.java  BoundComponentGeometry.java  GroundCompressionMath.java
LegacyAerodynamicsAdapter.java  QuadricDomeMeshBuffer.java  QuadricProfileMath.java
ShockRegime.java  TrajectoryHistory.java  TrajectoryPolyline.java  WakeSpawnCoordinator.java
```

### [runtime/src/main/java/dev/vdfrunrender/](runtime/src/main/java/dev/vdfrunrender/) — 1 files

Common mod entry; avoid physical-client class loading on the dedicated server.

```text
VdfRunRenderMod.java
```

### [runtime/src/main/java/dev/vdfrunrender/api/](runtime/src/main/java/dev/vdfrunrender/api/) — 12 files

Typed game-facing requests, attachment contracts and client/server playback APIs.

```text
ArcProjectileRequest.java  AttachmentOrientation.java  AttachmentPoint.java  BeamRequest.java
EffectHandle.java  EffectRequest.java  FlightMotion.java  MovingEffectRequest.java
ParticleAttachmentMode.java  ProjectileRequest.java  ServerVfxPlayback.java  VfxPlayback.java
```

### [runtime/src/main/java/dev/vdfrunrender/client/](runtime/src/main/java/dev/vdfrunrender/client/) — 15 files

Physical-client event wiring, browser, commands, pose/attachment/collision sampling, controls/gizmos/markers and GUI batching.

```text
ClientVfxNetwork.java  EntityAttachmentTarget.java  MinecraftParticleCollisions.java
PlayerHandPose.java  VdfCommand.java  VdfEffectBrowserScreen.java  VdfGuiSpriteBatch.java
VdfPanelSurface.java  VdfPlaybackBrowserController.java  VdfPlaybackGizmoProjection.java
VdfPlaybackInteraction.java  VdfPlaybackMarkerOverlay.java  VdfPlaybackPanelLayout.java
VdfPlaybackPlacement.java  VdfRunRenderClient.java
```

### [runtime/src/main/java/dev/vdfrunrender/diagnostics/](runtime/src/main/java/dev/vdfrunrender/diagnostics/) — 1 files

Bounded CPU/frame/compute telemetry; diagnostic snapshots allocate on demand.

```text
VfxProfiler.java
```

### [runtime/src/main/java/dev/vdfrunrender/network/](runtime/src/main/java/dev/vdfrunrender/network/) — 9 files

Payload codecs, neutral scene/timeline bookkeeping, parameter catalogue, command/event server adapters.

```text
EffectSpawn.java  NetworkParameters.java  SyncClientScene.java  SyncServerState.java
VfxNetwork.java  VfxPayloads.java  VfxServerCommand.java  VfxServerEvents.java  VfxTimeline.java
```

### [runtime/src/main/java/dev/vdfrunrender/render/](runtime/src/main/java/dev/vdfrunrender/render/) — 31 files

Vanilla render types, backend, culling/budgets, textures/flipbooks, geometry submission and specialized presentation renderers.

```text
AerodynamicVfxRenderer.java  AirTunnelRenderer.java  AttachedShockRenderer.java  BasicMeshes.java
BasicGeometryRenderer.java  BasicGeometryTopology.java
BasicRenderBackend.java  BeamBillboard.java  ContinuousSheathRenderer.java
CountingVertexConsumer.java  CrescentArcRenderer.java  DynamicMeshRenderer.java  FlameBillboard.java
FlipbookFrames.java  FlowCutRenderer.java  FluidSurfacePresentation.java  GeometryExtractor.java
GpuFrameTimer.java  GroundCompressionRenderer.java  OrbEnergySurface.java
ParametricBasicMesh.java  ParametricBasicMeshCache.java  ParticleMaterialFrames.java
PlaybackRenderTypes.java  QuadricDomeRenderer.java  RenderBackend.java
RenderBounds.java  RenderQuality.java  RenderVisibility.java  RibbonMesh.java
TexturedSphereMesh.java
```

### [runtime/src/main/java/dev/vdfrunrender/render/compute/](runtime/src/main/java/dev/vdfrunrender/render/compute/) — 1 files

Optional GL 4.3 simulation compute; capability/fallback/staged commits/barriers/state restoration/cleanup.

```text
Gl43ComputeBackend.java
```

### [runtime/src/main/java/dev/vdfrunrender/runtime/](runtime/src/main/java/dev/vdfrunrender/runtime/) — 28 files

Definition/resource composition, instance/manager bridge, world attachments, particle features and specialized effect presentations.

```text
AirTunnelPlayback.java  ArcProjectileFlight.java  AttachmentMotion.java  AttachmentTarget.java
BeamBinding.java  EffectPose.java  FlightDocuments.java  FluidDroplet.java
GroundCompressionPlayback.java  MotionPaths.java  MovingEffects.java  OrbEnergy.java
ParticleCollisionQuery.java  ParticleCollisionQueryCache.java  ParticleFeatures.java  PointBeam.java
ProjectileFlight.java  RibbonTrails.java  ShockwaveDome.java  TextureResources.java
TransformAssembler.java  VdfAttachmentTransform.java  VdfDefinitionRegistry.java  VdfInstance.java
VdfMeshDebugOverlay.java  VdfRuntimeManager.java  VisualTemplates.java  WakeSequencePlayback.java
```

## Resources, examples and tooling

| Path | Use / caution |
|---|---|
| [runtime capabilities](runtime/src/main/resources/assets/vdfrunrender/capabilities.json) | Live runtime target; pair flags with `VdfDefinitionRegistry.validate` |
| [VDF assets](runtime/src/main/resources/assets/vdfrunrender/vdf/) | Authored effect resources, including audit scenes |
| [Shared visuals](runtime/src/main/resources/assets/vdfrunrender/vfx_templates/) | Resource composition inputs; changing shared visuals affects referencing effects |
| [Textures](runtime/src/main/resources/assets/vdfrunrender/textures/) | PNG/flipbook assets; avoid binary-to-text context dumps |
| [Translations](runtime/src/main/resources/assets/vdfrunrender/lang/) | English/Vietnamese UI text |
| [Core examples](core/examples/), [targets](core/targets/) | Standalone examples and older target capability inputs; not automatically live runtime capabilities |
| [Root fixtures](test-fixtures/), [Core test resources](core/src/test/resources/), [Runtime test resources](runtime/src/test/resources/) | Regression/compatibility data; root Gradle sets Core test working directory to `test-fixtures/core` |
| [Example resource pack](examples/particle-features/resourcepack/) | Source example resource-pack inputs |
| [Core benchmarks](core/benchmarks/) | Comparison harnesses; inspect how selected build task invokes them |
| [Tools](tools/) | `generate-*.py` writes resources; asset prompt JSON/text is preparation data |
| [Probes](runtime/src/probe/) | Real-client subscribers plus some UI comparison helpers; not ordinary library source |

## Commands and evidence

Run from project root. These commands were checked against definitions, not executed
as passing application checks in this documentation task.

```powershell
powershell.exe -File dev.ps1 test    # logic gate (excludes JUnit tag "gl")
powershell.exe -File dev.ps1 testgl  # logic + hardware/GL gate (target GPU)
powershell.exe -File dev.ps1 build
powershell.exe -File dev.ps1 run
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PworldProbe --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PpanelProbe --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PburstProbe --offline --no-daemon --console=plain --max-workers=1
python tools/run-multiplayer-probe.py
python tools/run-multiplayer-wake-probe.py
python tools/run-wake-render-probe.py
```

`test` = Core check (tests/boundary/coverage), runtime tests and runtime JAR.
`build` = runtime JAR. `run` launches a client; launch alone is not a probe pass.
Core coverage configuration is an 80% line threshold, not measured coverage here.
Read [runrender-quality](.agents/skills/runrender-quality/SKILL.md) for hardcoded
JDK/temp paths and required prepared classes/ModDev launch arguments/probe world.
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
