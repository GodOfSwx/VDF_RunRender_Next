# VDF RunRender Next — Team and Engineering Standards

RunRender uses Java 21 and Gradle. `settings.gradle` includes three modules: `:core` (pure simulation), `:gameplay` (pure Java skill rules) and `:runtime` (Minecraft 1.21.1 / NeoForge integration). Read `gradle.properties` and the three module build files for pinned dependency versions.

## Module boundaries

```text
src/core/java/              Math, solvers, deterministic lifecycle, reusable snapshots
src/gameplay/java/          Pure Java skill rules: cooldown, ordering, projectile flight, damage math
src/next/java/              Minecraft adapters, rendering, UI, API and networking
src/next/resources/         Effect assets, textures and translations
tests/core/java/            Platform-independent JUnit 5 regression tests
tests/core/resources/       Core test resources and fixtures
tests/gameplay/java/        Gameplay rule JUnit tests (no Minecraft on the classpath)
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
- `:gameplay` must not reference `net.minecraft`, `net.neoforged`, `dev.vdfrunrender` runtime classes, `:core` or `:runtime`; its rules stay testable on a plain JVM. `:gameplay:verifyGameplayBoundary` checks production source references and runtime dependency contents, and is part of `:gameplay:check`. It allows this module's own `dev.vdfrunrender.gameplay` package and rejects every sibling `dev.vdfrunrender.*` package.
- Runtime consumes Core state, handles platform input/attachments/collision sampling, interpolates snapshots, and submits render geometry. Put reusable simulation math and state transitions in Core. Server-side gameplay simulation (positions, trajectories, collision, damage) lives in `src/next/java/dev/vdfrunrender/gameplay/runtime/`, which adapts `:gameplay` rules to Minecraft; the server still runs no VFX playback.
- Follow current lifecycle ownership: Core integrates fluid per component, while ordinary particles retain Core analytic/RK4 integration. Do not add a blanket GPU integration bypass in `VdfInstance.tick`.

## Roles and handoffs

The five roles below are an **organising model for how work should be split**, not an enforced mechanism. No skill, plugin, file lock, or worktree implements them. When a single agent works alone (the common case), ignore the role labels and follow the reporting and verification rules instead. When several agents work concurrently, the model is advisory: nothing prevents two agents editing the same file, so check the working tree before assuming an edit is yours alone.

### Lead coordinator

Read the existing implementation, clarify only consequential missing requirements, and plan substantial changes using the local `brainstorming` and `writing-plans` skills. Delegate bounded implementation work to the relevant specialist and hand the result to QA. Small, fully specified documentation or mechanical edits need only a short plan. Do not require unavailable skill packages or another user approval for work already authorized.

### Core engineer

Own `src/core/java/` and `tests/core/`: vector/quaternion/spline math; cloth, collision, rods, fluid and other solvers; particle lifecycle; reusable SOA/double-buffered data. New formulas and solvers require deterministic JUnit 5 coverage. Keep platform/native dependencies outside Core.

### Runtime and render integrator

Own `src/next/java/`, `src/next/resources/`, `tests/next/`, `BasicRenderBackend`, `PlaybackRenderTypes`, `CountingVertexConsumer`, texture/flipbook caches, interpolation, and authoring UI. Maintain the current `RenderLevelStageEvent.Stage.AFTER_LEVEL` and `RenderGuiEvent.Post` integration where applicable. Visual render passes use vanilla Minecraft shaders.

### Multiplayer and protocol specialist

Own `dev.vdfrunrender.network`, `dev.vdfrunrender.api`, and relevant `tools/` launchers. Preserve `VfxPayloads.Start/Stop/Control`, server scheduling (currently `level.getGameTime() + 2`), anchors, audience filtering, and client deterministic replay/late joins. The server does not simulate VFX particles or playback. That is not the same as "the server simulates nothing": server-side gameplay (positions, trajectories, collision, damage resolution) is a separate simulation whose state the network contract must carry. Do not let the particle wording be read as permission to keep gameplay logic on the client. Verify network/lifecycle changes with the relevant two-client probe.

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
| Gameplay rule tests | `.\gradlew.bat :gameplay:check --offline --no-daemon --console=plain --max-workers=1` | Exit 0; pure-JVM cooldown/ordering/targeting assertions, plus `verifyGameplayBoundary` |
| Core allocation gate | `.\gradlew.bat :core:allocationTest --offline --no-daemon --console=plain --max-workers=1` | Exit 0; five exact-zero heap assertions — particle, legacy cloth, batch expression, V2 cloth, V2 rod |
| Core benchmarks | `.\gradlew.bat :core:fluidDropBenchmark --offline --no-daemon --console=plain --max-workers=1` | Exit 0; independent JVM benchmark run |
| Java/runtime logic gate (no GL/timing) | `powershell.exe -File dev.ps1 test` | Core check, gameplay check, runtime logic tests (excludes tags "gl" and "benchmark") and runtime JAR succeed |
| GL correctness gate (target GPU) | `powershell.exe -File dev.ps1 testgl` | Core check, gameplay check, runtime logic, GL-tagged correctness tests (excludes "benchmark") and runtime JAR succeed |
| Runtime performance benchmark (explicit only) | `powershell.exe -File dev.ps1 benchmark` | Runs `:runtime:benchmark` from `benchmarks/next`; inspect backend/hardware, fallback and timing/allocation evidence separately |
| Runtime JAR | `powershell.exe -File dev.ps1 build` | Exit 0 and produced JAR |
| Launch development client | `powershell.exe -File dev.ps1 run` | Starts a client; launch alone is not a probe result |
| Try distortion or volume in the normal development client | `powershell.exe -File dev.ps1 run` | Default admission for DISTORTION_WAVE and VOLUME_FIELD S1; use the browser assets under `distortion_test/` and `volume_test/` |
| Both rendering probes | `powershell.exe -File dev.ps1 probe` | Builds the probe classes, then runs the distortion and volume probes; exits non-zero if either fails. Needs a GPU and the prepared probe world |
| Distortion rendering probe | `python tools/run-distortion-probe.py` | Fresh captures plus an independent PNG check. Interior foreground pixels must not move; the silhouette may shift up to 16 pixels, because distortion displaces the rendered image |
| Volume rendering probe | `python tools/run-volume-probe.py` | Fresh captures plus an independent PNG check. All three cases (`single`, `shapes`, `stack`) must emit a coloured field and leave GL state restored |
| World/panel/burst client probe | `.\gradlew.bat :runtime:runClient -PworldProbe --offline --no-daemon --console=plain --max-workers=1` | Inspect the selected probe output; substitute `-PpanelProbe` or `-PburstProbe` as needed |
| Multiplayer parity | `python tools/run-multiplayer-probe.py` | Fresh host/guest results; the script enforces its own threshold (currently 10 shared checkpoints) and fails below it — read the script rather than assuming the number |
| Multiplayer wake lifecycle | `python tools/run-multiplayer-wake-probe.py` | Fresh wake lifecycle/control/late-join results |
| Wake rendering | `python tools/run-wake-render-probe.py` | Fresh visual captures and telemetry |

For Java/runtime behavior changes run the project gate and the real probes required by the affected behavior. For Markdown/skill-only changes, check deleted paths, retained references, skill frontmatter, and actual content; do not add synthetic Java tests or launch clients for prose.

Probe launchers run real rendering clients in the background. They discover JDK 21 through `tools/launcher_common.py` (checked candidates: `RUNRENDER_JAVA`, `JAVA_HOME`, `PATH`, Gradle-managed JDKs — each executes `-version` and must report major 21). They still require prepared main/probe classes/resources/Core bundle, ModDev launch argument files, and an appropriate probe world/graphics environment. Read the selected script before running; see `.agents/skills/runrender-quality/SKILL.md` for prerequisites and report locations. Record failures, skipped/fallback paths and unavailable checks explicitly.

Do not claim a fixed suite duration without measuring it. This workspace has a `.git` directory; prefer fresh commands over snapshot assumptions. Keep temporary execution artifacts out of maintained documentation, and create no historical/status documents unless the user requests them.

### What CI covers, and what it cannot

`.github/workflows/build.yml` runs three jobs. `rules` runs `:core:check` and `:gameplay:check` — pure JVM work needing only Maven Central. `runtime` runs `:runtime:test`, the coverage floor and `:runtime:jar`, which need `net.neoforged.moddev` to download Minecraft and NeoForge on first run. `gl` runs `:runtime:testGl` on a runner labelled `[self-hosted, gpu]`, only on `main` or by manual dispatch.

That third job is the one that would have caught the arc-vertex bug, but it carries a caveat worth knowing: on a repository with no GPU runner, it stays **queued** rather than failing. A queued job is not a pass — check that it actually ran before citing it, or the coverage looks better than it is.

CI does **not** run the benchmarks or any client probe: those need a launcher, a prepared probe world and a frame buffer, and a green check from them would mean nothing. Rendering appearance, shader-pack compatibility and multiplayer parity still require the local commands in the table above. A green CI run is evidence about compilation, unit behaviour, boundary rules and packaging — not about what the player sees.

**`:runtime:testGl` is not part of `:runtime:check`.** The check task depends only on `test`, so the GL-tagged correctness tests run only when someone asks for them explicitly — via `dev.ps1 testgl` or `:runtime:testGl`. A real failure sat there undetected: `TexturedSolidGlTest` expected 976 vertices for an arc the renderer builds with 128. Green `:runtime:check` therefore says nothing about GL correctness. Run `:runtime:testGl` on the target GPU before claiming render behaviour is verified.

**No gate looks at pixels except the rendering probes.** `dev.ps1 probe` is the only command in this repository that renders a real client and compares screenshots. Both probes were failing until 2026-11-11 and nothing noticed: the distortion probe had been red on a wrong criterion, and no volume probe existed at all, so a depth-state leak in `BasicRenderBackend` went unseen while 3299 unit tests, the coverage floors and every CI job stayed green. Every render change should run `dev.ps1 probe`; a probe passing means pixels changed as expected, not that the effect looks right.

## Reporting

The one thing a report must not hide is what was not checked. There is no required format and no enforcement; a short note is enough.

- Say which claims were measured, which were inferred from source, and which were assumed. Only the first is a fact.
- When something was not verified, say so plainly rather than letting the reader assume coverage. "Tests pass" is a different statement from "tests pass, but I did not run the client."
- A red result is worth naming specifically: which test failed and on what assertion. A mutation that leaves the suite green because the fixture never reaches the branch did not prove anything.
- Do not present a stale run — an earlier suite result, an old artifact, a previous probe — as if it covers the current change.

This is about accuracy, not ceremony. One honest sentence beats four labelled lines.

## Skills

Skills are discovered by the harness at session start, not by this file. **The skill names mentioned here are illustrative, not an inventory** — the catalog changes between sessions, and a machine may carry skills this repository does not.

There are two sources, and the catalog merges them without distinction:

- **Repository skills** in `.agents/skills/` — committed with the code, present wherever the project is cloned. These carry project-specific rules and are part of the deliverable.
- **Machine skills** configured outside the repository — present only on that workstation, absent on a fresh clone or on another machine. They may appear in the same catalog, so a skill being listed does not mean a clone of this repository will have it.

Consequences worth knowing before relying on a skill:

- A skill's `name:` frontmatter may differ from its directory name (e.g. directory `java-unit-testing` declares `name: 131-java-testing-unit-testing`). Use the frontmatter name when invoking.
- A newly created skill may be queued for approval and absent from both directories while still listed in the catalog.
- If a skill referenced by a plan, handoff, or prior session is missing, say so and proceed without it rather than inventing equivalent behaviour.
- When a skill encodes rules this project depends on, keep it in the repository rather than on one machine.

## Before asserting a fact about this repository

1. **Negative claims need two searches.** "X does not exist" requires two different wordings, the scope searched (`src/`, `tests/`, both), and both patterns quoted. A single grep is never evidence of absence — concepts often hide behind different names.
2. **Numbers are recomputed in-session.** Never reuse a count from a document, a commit message, or a prior agent's summary. State the command that produced it.
3. **Documents are claims, not facts.** Verify against source before repeating. If a document self-disclaims ("metrics not reproducible", "unverified"), that disclaimer travels with any reused content.

## Asking versus proceeding

The dangerous request is not a vague one; it is a **specific-sounding one that leaves the product decision open**. "I want feature X" is not underspecified because it is short — it is underspecified when two designers could build two genuinely different things and both claim they followed it.

**The test before writing code:** can I imagine two designs that both satisfy the literal request but behave differently to the user? If yes, the request is not ready, and choosing between them is the user's call, not mine.

Questions worth asking are about behaviour, not implementation:

- **Boundary behaviour.** What happens when this fires twice in one tick, when the target is gone, when the player disconnects mid-effect? Edge cases are where the product decision usually lives.
- **Who decides.** Client-side prediction or server-authoritative? That changes what the user perceives, not only where code sits.
- **What may be sacrificed.** If it cannot be both fast and accurate, which wins? If it cannot be both cheap and detailed, which wins?
- **What is explicitly out of scope.** Naming the exclusion prevents silent expansion later.

Ask these in one message before the first edit, not one at a time across turns. Do not ask about anything discoverable from source in one or two commands — investigate first, then ask about intent.

Stop and ask when a wrong assumption would require editing more than three files, or would change a contract other components depend on. Proceed and record the assumption when the blast radius is local and reversible.

## Memory discipline

Project memory is not delivered to agents automatically; only `key` entries are injected. Therefore:

- Put only decisions that cannot be derived from source into `key` memory: user rulings, rejected approaches, scope boundaries. Cap it at 5–10 entries.
- Do not store work logs, test counts, or architecture summaries in memory. Source and current checks answer those, and stale numbers read as current facts.
- Any stored number must carry the date it was measured and the command used.

## Stale-content rules

- `CORE_AUDIT_SYNTHESIS.md`, `CORE_RUNTIME_REPAIR_IMPLEMENTATION_PLAN.md`, `DYNAMIC_MESH_VANILLA_IMPLEMENTATION_PLAN.md`, and `ARCHITECTURE_DEBT_CLOSURE_PLAN.md` contain figures their own text marks as not reproducible. Do not cite their numbers without recounting.
- `RAW_STATE_CAPTURE_IMPLEMENTATION_PLAN.md` and the other plans under `docs/plans/` are historical. A plan with open checkboxes may still be complete; verify against source, not checkboxes.
- When a document's claim and the source disagree, the source wins and the document should be corrected rather than silently trusted.
