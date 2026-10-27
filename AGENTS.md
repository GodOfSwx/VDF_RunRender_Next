# VDF RunRender Next — Team and Engineering Standards

RunRender uses Java 21 and Gradle, with a pure simulation module and a Minecraft 1.21.1 / NeoForge integration module. Read `gradle.properties` and the module build files for pinned dependency versions.

## Module boundaries

```text
src/core/java/              Math, solvers, deterministic lifecycle, reusable snapshots
src/next/java/              Minecraft adapters, rendering, UI, API and networking
src/next/resources/         Effect assets, textures and translations
tests/core/java/            Platform-independent JUnit 5 regression tests
tests/core/resources/       Core test resources and fixtures
tests/next/java/            Runtime unit tests (JVM/headless)
tests/next/resources/       Runtime test resources and scenes
tests/client/java/          Real client and multiplayer probe implementations
tests/fixtures/core/        Core simulation test fixtures and targets
benchmarks/core/            Core CPU and allocation benchmarks
benchmarks/next/            Runtime performance benchmarks
tools/                      Asset generators and real-client probe launchers
docs/                       Architecture, plans, and guides
```

- Core must not reference `net.minecraft`, `net.neoforged`, `net.minecraftforge`, `net.fabricmc`, `com.mojang`, `org.lwjgl`, `org.joml`, or runtime `dev.vdfrunrender` classes. `:core:verifyCoreBoundary` checks production source references and runtime dependency contents and is part of `:core:check`.
- Runtime consumes Core state, handles platform input/attachments/collision sampling, interpolates snapshots, and submits render geometry. Put reusable simulation math and state transitions in Core.
- Follow current lifecycle ownership: Core integrates fluid per component, while ordinary particles retain Core analytic/RK4 integration. Do not add a blanket GPU integration bypass in `VdfInstance.tick`.

## Roles and handoffs

### Lead coordinator

Read the existing implementation, clarify only consequential missing requirements, and plan substantial changes using the local `brainstorming` and `writing-plans` skills. Delegate bounded implementation work to the relevant specialist and hand the result to QA. Small, fully specified documentation or mechanical edits need only a short plan. Do not require unavailable skill packages or another user approval for work already authorized.

### Core engineer

Own `src/core/java/` and `tests/core/`: vector/quaternion/spline math; cloth, collision, rods, fluid and other solvers; particle lifecycle; reusable SOA/double-buffered data. New formulas and solvers require deterministic JUnit 5 coverage. Keep platform/native dependencies outside Core.

### Runtime and render integrator

Own `src/next/java/`, `src/next/resources/`, `tests/next/`, `BasicRenderBackend`, `PlaybackRenderTypes`, `CountingVertexConsumer`, texture/flipbook caches, interpolation, and authoring UI. Maintain the current `RenderLevelStageEvent.Stage.AFTER_LEVEL` and `RenderGuiEvent.Post` integration where applicable. Visual render passes use vanilla Minecraft shaders.

### Multiplayer and protocol specialist

Own `dev.vdfrunrender.network`, `dev.vdfrunrender.api`, and relevant `tools/` launchers. Preserve `VfxPayloads.Start/Stop/Control`, server scheduling (currently `level.getGameTime() + 2`), anchors, audience filtering, and client deterministic replay/late joins. The server does not simulate particles. Verify network/lifecycle changes with the relevant two-client probe.

### QA and performance auditor

Review the actual changed files and verification results. Check Core boundaries, steady-state allocation, render state/shader usage, controls/gizmos, deterministic replay, and measured performance when affected. Use `code-reviewer`, `runrender-quality`, and `verification-before-completion`; use profiling analysis when measurement data is relevant.

For feature/bugfix/refactor work: coordinator plans → specialist implements with meaningful regression coverage → QA reviews and verifies → specialist fixes any identified defects → coordinator reports actual evidence. Assign non-overlapping edit scopes when agents work concurrently.

## Engineering requirements

1. **Core purity:** no platform or runtime dependencies in Core.
2. **Render compatibility:** use vanilla Minecraft render shaders; no custom visual GLSL passes. The existing optional `Gl43ComputeBackend` uses simulation compute kernels. Preserve capability checks, CPU fallback, authoritative state commits, SSBO/barrier correctness, OpenGL state restoration, and render-thread cleanup. Test specific shader-pack compatibility claims in the target environment.
3. **Allocation:** no heap allocation in steady-state tick/render hot paths. Reuse arrays, buffers and scratch data; audit boxing, temporary vectors, captures, streams and growing collections. Measure allocation claims after warmup and distinguish setup/capacity growth or on-demand diagnostics from steady state.
4. **Evidence:** completion claims need fresh checks appropriate to the changed artifact. Do not infer visual, network, hardware, or performance success from compilation alone.
5. **Authoring tools:** preserve `VdfEffectBrowserScreen`, interactive panels/sliders, playback controls, gizmos, and marker overlays. Maintain GUI batching and existing interactions.

## Verification commands

Run from the project root. `dev.ps1` locates JDK 21, configures local temporary paths, and invokes Gradle offline. Direct wrapper commands require a suitable Java environment and cached dependencies.

| Area | Command | Evidence |
|---|---|---|
| Core suite/boundary/coverage | `.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1` | Exit 0; inspect test and coverage results |
| Core allocation gate | `.\gradlew.bat :core:allocationTest --offline --no-daemon --console=plain --max-workers=1` | Exit 0; exact-zero heap assertions |
| Core benchmarks | `.\gradlew.bat :core:fluidDropBenchmark --offline --no-daemon --console=plain --max-workers=1` | Exit 0; independent JVM benchmark run |
| Java/runtime logic gate (no GL/timing) | `powershell.exe -File dev.ps1 test` | Core check, runtime logic tests (excludes tags "gl" and "benchmark") and runtime JAR succeed |
| GL correctness gate (target GPU) | `powershell.exe -File dev.ps1 testgl` | Core check, runtime logic, GL-tagged correctness tests (excludes "benchmark") and runtime JAR succeed |
| Runtime performance benchmark (explicit only) | `powershell.exe -File dev.ps1 benchmark` | Runs `:runtime:benchmark` from `benchmarks/next`; inspect backend/hardware, fallback and timing/allocation evidence separately |
| Runtime JAR | `powershell.exe -File dev.ps1 build` | Exit 0 and produced JAR |
| Launch development client | `powershell.exe -File dev.ps1 run` | Starts a client; launch alone is not a probe result |
| World/panel/burst client probe | `.\gradlew.bat :runtime:runClient -PworldProbe --offline --no-daemon --console=plain --max-workers=1` | Inspect the selected probe output; substitute `-PpanelProbe` or `-PburstProbe` as needed |
| Multiplayer parity | `python tools/run-multiplayer-probe.py` | Fresh host/guest results, at least 10 shared ticks and 10 fluid checkpoints |
| Multiplayer wake lifecycle | `python tools/run-multiplayer-wake-probe.py` | Fresh wake lifecycle/control/late-join results |
| Wake rendering | `python tools/run-wake-render-probe.py` | Fresh visual captures and telemetry |

For Java/runtime behavior changes run the project gate and the real probes required by the affected behavior. For Markdown/skill-only changes, check deleted paths, retained references, skill frontmatter, and actual content; do not add synthetic Java tests or launch clients for prose.

Probe launchers run real rendering clients in the background. They discover JDK 21 through `tools/launcher_common.py` (checked candidates: `RUNRENDER_JAVA`, `JAVA_HOME`, `PATH`, Gradle-managed JDKs — each executes `-version` and must report major 21). They still require prepared main/probe classes/resources/Core bundle, ModDev launch argument files, and an appropriate probe world/graphics environment. Read the selected script before running; see `.agents/skills/runrender-quality/SKILL.md` for prerequisites and report locations. Record failures, skipped/fallback paths and unavailable checks explicitly.

Do not claim a fixed suite duration without measuring it. Do not require Git commands/worktrees when this workspace is a source snapshot without `.git`. Keep temporary execution artifacts out of maintained documentation, and create no historical/status documents unless the user requests them.
