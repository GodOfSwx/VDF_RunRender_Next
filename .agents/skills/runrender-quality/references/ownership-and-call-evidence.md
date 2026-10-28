# Ownership and call evidence — RunRender examples

Reference examples for three rules in [../SKILL.md](../SKILL.md#simulation-and-platform-ownership). Read this when a claim about Core/Runtime ownership, call direction, or a lifecycle trigger needs a concrete precedent. These are verified facts about specific files, not general rules; re-check them against the current tree before citing them.

## Declaring module vs instance owner

The snapshot types live in Core and are independent of each other:

- `CoreEffectInstance.FrameBuffer` — nested class, `CoreEffectInstance.java:36`
- `MeshFrameBuffer` — its own file, `MeshFrameBuffer.java:16`
- `CoreFrameInterpolator` — its own file, `CoreFrameInterpolator.java:9`

`VdfInstance` (Runtime) allocates, swaps, and prepares the instances: `VdfInstance.java:204` creates the buffers, `:365` swaps `previous`/`current`, `:709` runs `interpolator.prepare(previous,current)`.

So "the snapshot buffers belong to Core" is wrong even though their types are Core-defined: the type is Core's, the lifecycle is Runtime's. Do not attribute all three types to one declaring class either — only `FrameBuffer` is nested in `CoreEffectInstance`.

## Call direction and callee

Core calls up into the compute registry; production call sites are specific, not a category:

- `CoreFluidSimulation.java:146` — inside `advance`, calls `ComputeRegistry.stepFluid(...)`
- `GpuParticleSimulator.java:518` — calls `ComputeRegistry.stepParticles(...)`
- `ComputeRegistry.stepCloth` is declared and tested but has **no production caller**; the API's existence does not create an edge

`ComputeRegistry` then selects the registered backend or the CPU fallback. Write the method that actually contains the call (`advance`), not the method the diagram would prefer.

## Lifecycle triggers

In `VdfRunRenderClient` the triggers are separate, and not every trigger in the design has a handler:

- world change (inside `ClientTickEvent.Post`, `VdfRunRenderClient.java:41`) closes `COMPUTE_BACKEND`
- `GameShuttingDownEvent` (`:54`) calls `ComputeRegistry.resetToCpu()` at `:57`
- there is **no** dedicated disconnect/logout handler in this class

Naming a "disconnect" path, or merging these three, invents behavior the source does not have.
