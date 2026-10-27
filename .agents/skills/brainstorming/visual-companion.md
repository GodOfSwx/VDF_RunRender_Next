# Visual Design Support on Windows

Use a visual when it resolves a RunRender UI, gizmo, geometry, or interaction decision more clearly than prose. Existing in-game screenshots and probes are the evidence for actual Minecraft behavior; an HTML mockup only demonstrates a proposed layout or interaction.

Prefer the available in-conversation visualization or browser tools. Keep generated sketches under the task's temporary output directory. Do not require a browser session, a local server, or a separate approval ceremony for every design task. Ask only when a required design choice is missing.

## Optional bundled browser companion

The helpers in [scripts/start-server.sh](scripts/start-server.sh), [scripts/stop-server.sh](scripts/stop-server.sh), and [scripts/server.cjs](scripts/server.cjs) can host throwaway mockups. They require Bash and Node.js; they are optional on this PowerShell workspace.

Before using them:

1. Inspect the scripts and confirm Bash/Node are available. Read their current arguments and the emitted session paths instead of assuming a fixed port or directory.
2. Bind locally, use a task-specific temporary directory, and keep existing sessions intact. Do not start an additional server if an existing preview is sufficient.
3. The launcher may keep the server in the foreground under Codex. Use a tool-managed process session and verify readiness before sharing a URL. When launching a Windows background helper with `Start-Process`, use `-WindowStyle Hidden` unless the user wants a visible window.
4. Use [scripts/frame-template.html](scripts/frame-template.html) and [scripts/helper.js](scripts/helper.js) only when their conventions help the mockup. Inspect how the helper records interactions before relying on those events.
5. Stop only the session created for this task when it is no longer useful. Do not leave mockups, transcripts, or status reports in project documentation by default.

Explain what the visual establishes and what still needs an actual client probe. In-game rendering correctness, shader-pack compatibility, and performance cannot be established by the companion.
