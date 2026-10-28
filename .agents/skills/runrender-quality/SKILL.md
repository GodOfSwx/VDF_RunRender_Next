---
name: runrender-quality
description: Apply RunRender module boundaries, vanilla rendering, optional compute safeguards, UI preservation, allocation standards, and real verification when developing, reviewing, or testing the project.
---

# RunRender Quality and Verification

Use `AGENTS.md` for team responsibilities and the current architecture. The project uses Java 21, Gradle, Minecraft 1.21.1, and NeoForge; read `gradle.properties` and module build files for pinned versions.

## Simulation and platform ownership

- `core/` owns math, solvers, deterministic timelines, particle lifecycle, checkpoints, and reusable snapshots. It must not reference Minecraft, NeoForge/Forge/Fabric, Mojang, LWJGL, JOML, or `dev.vdfrunrender` runtime classes. `:core:verifyCoreBoundary` checks production sources and runtime dependencies.
- `runtime/` adapts Minecraft state, attachments, collision sampling, network, audio, UI, interpolation, and vertex submission. Keep platform-independent math/state transitions in Core.
- Follow current lifecycle ownership: Core integrates fluid per component; ordinary particles retain Core analytic/RK4 behavior. Do not introduce a blanket GPU integration bypass in `VdfInstance.tick`.
- Distinguish a type's declaring module from the owner of its instances. A Core-defined buffer type can still be allocated, swapped, and prepared by Runtime; name both roles when a claim spans them.
- Read call direction and the exact callee from real call sites, not from package layering or an API that merely exists. Confirm the production caller before asserting an edge.
- Distinguish lifecycle triggers from each other and check which handler actually exists; do not merge world change, disconnect, and shutdown into one story.
- Concrete project examples for these three rules: [ownership-and-call-evidence](references/ownership-and-call-evidence.md).
- Preserve server timing/anchor authority in `ServerVfxPlayback`, `VfxPayloads.Start/Stop/Control`, and client seed/timeline replay. The server does not simulate particles.

## Rendering and existing compute backend

All visual render passes use vanilla Minecraft shaders, including position/color, textured variants, and beacon beam. Do not introduce custom visual GLSL passes or replace the shader-pack-compatible render pipeline.

The existing `render/compute/Gl43ComputeBackend` is an optional simulation backend, with custom compute kernels. Preserve capability checks, CPU fallback, authoritative state commits, correct SSBO barriers/ping-pong buffers, restoration of touched OpenGL state, and render-thread resource cleanup. Its presence does not prove compatibility with a shader pack; verify a concrete compatibility claim in the target client environment.

Keep render shaders and compute kernels distinct when reviewing requirements. Do not remove existing compute support merely to satisfy an ambiguous shader rule.

## Allocation and authoring UI

Steady-state tick/render hot paths must reuse buffers and avoid heap allocation. Review temporary vectors, boxing, captures, streams, collection growth, and defensive copies. Capacity growth/setup and on-demand diagnostic snapshots are separate measurement phases, not evidence of zero steady-state allocation. Measure claims with warmed-up allocation probes or JFR.

Preserve `VdfEffectBrowserScreen`, panel layouts/surfaces, parameter sliders, pause/resume/step/scrub, gizmos, and marker overlays. Use `VdfGuiSpriteBatch` or normal GUI batching and preserve controls while changing renderer internals.

## Commands from the project root

```powershell
# Logic gate: dev.ps1 locates JDK 21, sets local temp paths, runs offline.
# Logic gate excludes JUnit tags "gl" and "benchmark"; testgl runs GL correctness tests, while timing benchmarks run separately.
powershell.exe -File dev.ps1 test

# Hardware/GL gate (target GPU): logic gate plus the GL-tagged tests.
powershell.exe -File dev.ps1 testgl

powershell.exe -File dev.ps1 build

# Launch a development client; inspect it, do not treat launch as a passing probe.
powershell.exe -File dev.ps1 run

# Individual client probe modes (JDK 21 and cached Gradle dependencies required).
.\gradlew.bat :runtime:runClient -PworldProbe --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PpanelProbe --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:runClient -PburstProbe --offline --no-daemon --console=plain --max-workers=1
```

`run-world-probe`, `run-panel-probe`, and `run-burst-probe` are game directories selected by Gradle properties. Read the matching implementation under `tests/client/java/` and inspect its current output/termination conditions before claiming success.

## Two-client and wake probes

```powershell
python tools/run-multiplayer-probe.py
python tools/run-multiplayer-wake-probe.py
python tools/run-wake-render-probe.py
```

These scripts launch real rendering clients in the background; they are not graphics-free headless simulations. Before running, read the selected script and confirm:

- A checked JDK 21 is discoverable. The launchers share `tools/launcher_common.py` (`find_java_21()`), which checks candidates in order — `RUNRENDER_JAVA`, `JAVA_HOME`, `PATH`, Gradle-managed JDKs under `~/.gradle/jdks` — and executes `java -version` on each candidate, accepting only major version 21 and returning an absolute path. A `JavaNotFound` error lists every candidate tried.
- Compiled main/probe classes, resources, and embedded Core classes exist, along with `runtime/build/moddev/clientRunClasspath.txt`, `clientRunVmArgs.txt`, and `clientRunProgramArgs.txt`.
- The required singleplayer probe world and native graphics/session environment are available. Generate launch artifacts using the configured Gradle tasks; inspect `:runtime:tasks --all` for current preparation tasks instead of guessing names.

Check fresh outputs under `runtime/build/reports/multiplayer-probe`, `multiplayer-wake-probe`, or `wake-render-probe`. The ordinary multiplayer probe requires at least 10 shared simulation ticks and 10 fluid checkpoints. Check controls, paused late joins, and wake lifetime where relevant. A build or unit suite cannot substitute for a required real probe.

## Performance claims

Use comparable scenes, seeds, populations, hardware, backend, warmup, and sample windows. `VfxProfiler` currently records CPU stages `LOCAL_TICK`, `NETWORK_TICK`, `PREPARE`, `SUBMIT`, `FLUSH`, and `RENDER`, plus compute dispatch/fallback counters. GPU timer queries in tests are separate evidence; do not report nonexistent profiler GPU timing stages. Inspect fallback paths before claiming physical GPU measurements.

For a Markdown/skill-only change, validate the documents, references, and skill frontmatter. Run Java/project gates and real probes for changes to their corresponding behavior, following [verification-before-completion](../verification-before-completion/SKILL.md).
