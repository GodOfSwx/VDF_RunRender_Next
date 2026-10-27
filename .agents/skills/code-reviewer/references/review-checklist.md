# RunRender Review Checklist

Select the checks touched by the change; this is not a requirement to inspect every subsystem.

| Area | Review questions |
|---|---|
| Requirements | Does the observable behavior match the user's request, including error paths? Are status and verification claims current? |
| Core boundary | Are math/state transitions engine independent? Do sources or dependencies introduce Minecraft, loader, renderer, LWJGL, JOML, or runtime adapter types? |
| Simulation | Are units, phase boundaries, births/deaths, integration ownership, substeps, and deterministic seeds consistent? What happens at zero dt, empty state, capacity limits, pause, and completion? |
| Buffers | Who owns and mutates each frame? Are counts/indices valid after swaps, compaction, resizes, and seeks? Can a snapshot outlive its reusable storage? |
| Runtime | Are interpolation and camera transforms consistent? Do attachments and world collision sampling respect lifecycle and thread ownership? |
| Rendering | Are vanilla render shaders preserved? Are blend/depth/cull and buffer states restored on failure? For existing compute, inspect SSBO bindings/ranges, CPU fallback, readback, close, and render-thread affinity. |
| UI | Do browser selection, keyboard/mouse controls, sliders, pause/step/seek, gizmos, and markers still work in the affected path? |
| Networking | Is the server authoritative for timing/anchors without particle simulation? Are packet sizes/values bounded, seeds/timeline preserved, and late join/control/dimension cleanup correct? |
| Performance | Are active tick/render loops allocating, boxing, streaming, blocking on I/O, or doing work proportional to session length? Is any claimed improvement measured on comparable workloads? |
| Tests | Do tests assert behavior and deterministic invariants? Is isolation preserved when global registries/backend state change? Are real client/GPU claims backed by real probes? |

## Evidence and commands

Read task configuration before choosing commands. Common entry points are:

```powershell
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:test --tests 'fully.qualified.TestClass' --offline --no-daemon --console=plain --max-workers=1
powershell.exe -File dev.ps1 test
powershell.exe -File dev.ps1 build
```

`dev.ps1 run` launches a development client; it is not a self-validating probe. Multiplayer scripts use real clients and may need generated launch arguments and local JDK paths. Inspect prerequisites and honor static-only or no-client constraints. Record command, exit status, and relevant results; old logs are historical evidence.
