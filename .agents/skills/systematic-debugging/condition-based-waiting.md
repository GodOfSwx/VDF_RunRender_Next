# Condition-Based Waiting

For asynchronous work, wait for observable readiness or completion with a bounded deadline. For deterministic Core/timeline tests, advance simulation explicitly; wall-clock sleeps do not advance effect age reliably.

## Choose the condition

- Client startup: required world/player/registry readiness, while also detecting process exit or startup failure.
- LAN probe: matching checkpoint identity and simulation age, sufficient checkpoint count, completed report, and success fields.
- Render probe: the required scene/frame has rendered and the expected result is complete, not merely that a file exists.
- Resource lifecycle: the queued operation has completed on its owner thread; never block that thread waiting for itself.

Use an existing event/future when available. Poll only when needed, refreshing state on each iteration. Include a deadline, an appropriate interval, cancellation/exit detection, and a timeout message with the last observed state. Use monotonic elapsed time for durations.

## Windows example

This is an illustrative harness pattern; adapt paths, schema, and process handling to the actual probe. A producer should publish a complete result atomically when practical.

```powershell
$taskClock = [System.Diagnostics.Stopwatch]::StartNew()
$taskReady = $false
$taskLastState = 'No result yet'
while ($taskClock.Elapsed.TotalSeconds -lt 30) {
    if (Test-Path -LiteralPath $taskResultPath) {
        $taskResult = $null
        try {
            $taskResult = Get-Content -LiteralPath $taskResultPath -Raw -ErrorAction Stop |
                ConvertFrom-Json -ErrorAction Stop
        } catch {
            $taskLastState = $_.Exception.Message
        }
        if ($taskResult.success -eq $true) { $taskReady = $true; break }
        if ($taskResult.success -eq $false) { throw 'Probe reported failure.' }
    }
    Start-Sleep -Milliseconds 100
}
if (-not $taskReady) { throw "Timed out waiting for probe result: $taskLastState" }
```

Prefer the project's existing harness over copying this snippet. Match parse handling to the actual PowerShell version; propagate reported failures rather than swallowing them. A result from a previous run must not satisfy readiness for the current run: use run identity, fresh output ownership, or the harness's existing archival scheme.

When timing itself is under test, first establish the triggering condition, then measure the documented interval. Do not replace a specified timed assertion with unlimited polling or “fix” a deadlock by increasing the timeout.
