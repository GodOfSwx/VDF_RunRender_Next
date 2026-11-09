# source-provenance.json — what it is, and what it is not

## What still works

`panelFiles` + `panelAmendments` are live. `RuntimeBridgeTest.panelSnapshotOnlyHasTheDeclaredMarkerCorrections`
recomputes the SHA-256 of each of the five panel files and fails on any mismatch. Those five hashes
currently match. If you edit `VdfEffectBrowserScreen.java`, `VdfPlaybackMarkerOverlay.java` or
`VdfPlaybackPanelLayout.java`, that test will fail: update the `sha256` **and** the `reason` in
`panelAmendments` together, because the reason is the record of why the file diverges from its
upstream source.

## What is dead

`coreFiles` holds 360 SHA-256 entries and **none of them can be verified against this repository**.
Measured 2026-11-10:

| Check | Result |
|---|---|
| Entries pointing at `src/main/*` | 186 — that directory does not exist here |
| Entries pointing at `src/test/*` | 158 — that directory does not exist here |
| Entries whose path exists at all | 1 (`build.gradle`) |
| Entries whose hash still matches | 0 of 360 |

The one path that does exist, `build.gradle`, has a recorded hash of
`98181412…7997b8c` while the file on disk is `e4d525a7…357cb8b`. So even that entry is a snapshot of
a different file with the same name.

`coreAmendments` has the same problem: all five of its paths are recorded under `src/main/java/...`
and `src/test/java/...`, and **none of those five paths exists here**. The files themselves do
exist, but two of them moved into the `playback` package and the rest changed root:

| Recorded path | Actual path here |
|---|---|
| `src/main/java/.../CoreEffectInstance.java` | `src/core/java/dev/archetype/vfx/core/CoreEffectInstance.java` |
| `src/main/java/.../CorePhaseMachine.java` | `src/core/java/dev/archetype/vfx/core/playback/CorePhaseMachine.java` |
| `src/main/java/.../CoreParticleLifecycle.java` | `src/core/java/dev/archetype/vfx/core/playback/CoreParticleLifecycle.java` |
| `src/test/java/.../ParticleSimulationTest.java` | `tests/core/java/dev/archetype/vfx/core/ParticleSimulationTest.java` |
| `src/test/java/.../CoreCollisionSamplingTest.java` | `tests/core/java/dev/archetype/vfx/core/CoreCollisionSamplingTest.java` |

No test compares their current hashes to the recorded ones, so the amendments are an unverified
claim about a past state rather than a check on the present one.

## What that means

`coreFiles` is a record of the **import** from `D:\VFX-Test\VFXRebuild\core` on 2026-10-14, using
that project's paths (`src/main/java/...`, `src/test/java/...`). This repository uses
`src/core/java/...` and `tests/core/java/...`, so the entries can never resolve here.

It is kept rather than deleted because it documents where the code came from and the `coreAmendments`
section references the same era. But it must not be read as a verification of the current tree: no
test recomputes those hashes, and none could. A reader who sees a wall of SHA-256 values may assume
the sources were checked — they were checked once, against a different project, on 2026-10-14.

If a real integrity check of the Core sources is wanted, it has to be generated from this repo's own
paths and enforced by a test, the way `panelFiles` is. Nothing like that exists today.
