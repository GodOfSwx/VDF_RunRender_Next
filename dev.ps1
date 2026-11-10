param(
    [ValidateSet('run','test','testgl','probe','build','core','alloc','benchmark')][string]$Action='run',
    # Gradle property overrides, e.g. -Property distortionPreview=true,volumePreview=true.
    # The build reads these to enable the opt-in preview capability (runtime/build.gradle);
    # without this passthrough the only route was calling gradlew directly.
    [string[]]$Property=@()
)
$ErrorActionPreference='Stop'
$javaPath=$env:JAVA_HOME
if (-not $javaPath -or -not (Test-Path -LiteralPath "$javaPath\bin\java.exe")) {
    $javaInstall=Get-ChildItem -LiteralPath "$env:USERPROFILE\.gradle\jdks" -Directory -ErrorAction SilentlyContinue | Where-Object {$_.Name -match '21' -and (Test-Path -LiteralPath "$($_.FullName)\bin\java.exe")} | Select-Object -First 1
    if (-not $javaInstall) {throw 'Install JDK 21 or set JAVA_HOME to JDK 21.'}
    $javaPath=$javaInstall.FullName
}
$env:JAVA_HOME=$javaPath
$taskTemp=Join-Path $PSScriptRoot '.tmp'
New-Item -ItemType Directory -Path $taskTemp -Force | Out-Null
$taskTemp=$taskTemp.Replace('\','/')
$taskTempOptions="-Djdk.net.unixdomain.tmpdir=$taskTemp -Djava.io.tmpdir=$taskTemp"
if ($env:JAVA_TOOL_OPTIONS) {
    $env:JAVA_TOOL_OPTIONS="$env:JAVA_TOOL_OPTIONS $taskTempOptions".Trim()
} else {
    $env:JAVA_TOOL_OPTIONS=$taskTempOptions
}
# P3 gate split: 'test' is the portable logic gate (excludes tag "gl"); 'testgl'
# adds GL correctness on the target machine; timing requires explicit 'benchmark'.
[string[]]$tasks=switch($Action){
    'run'    {@(':runtime:runClient')}
    'test'   {@(':core:check',':gameplay:check',':runtime:test',':runtime:jacocoTestCoverageVerification',':runtime:jar')}
    'testgl' {@(':core:check',':gameplay:check',':runtime:test',':runtime:jacocoTestCoverageVerification',':runtime:testGl',':runtime:jar')}
    'core'   {@(':core:check')}
    'alloc'  {@(':core:allocationTest')}
    'benchmark' {@(':runtime:benchmark')}
    'build'  {@(':runtime:jar')}}
Push-Location -LiteralPath $PSScriptRoot
try {
    if ($Action -eq 'probe') {
        # Real-client rendering probes. These need a GPU and a prepared probe world, so they are not
        # part of 'test' or 'testgl' and CI cannot run them: a green mark from a runner with no frame
        # buffer would say nothing about what reaches the screen.
        #
        # Both were red until 2026-11-11 - distortion failed its pixel oracle on 2 silhouette pixels,
        # and the volume probe did not exist, which is why the depth-state leak it found went
        # unnoticed. Running them is the only check in this repo that looks at pixels.
        & .\gradlew.bat :runtime:classes :runtime:compileProbeJava --offline --no-daemon --console=plain --max-workers=1
        if ($LASTEXITCODE -ne 0) {throw "Gradle failed with exit code $LASTEXITCODE"}
        $python = Get-Command python -ErrorAction SilentlyContinue
        if (-not $python) {throw 'The rendering probes are Python launchers; install Python 3 on PATH.'}
        $env:RUNRENDER_JAVA = Join-Path $env:JAVA_HOME 'bin\java.exe'
        $failed = @()
        foreach ($script in @('tools\run-distortion-probe.py', 'tools\run-volume-probe.py')) {
            Write-Host "=== $script"
            & $python.Source $script
            if ($LASTEXITCODE -ne 0) { $failed += $script }
        }
        if ($failed.Count -gt 0) {throw "Probe failed: $($failed -join ', ')"}
        Write-Host 'Both rendering probes accepted. Visual acceptance still needs a human: a probe proves pixels changed, not that the effect looks right.'
        return
    }
    [string[]]$props = @($Property | Where-Object { $_ -and $_.Trim() } | ForEach-Object { "-P$($_.Trim())" })
    & .\gradlew.bat @tasks @props --offline --no-daemon --console=plain --max-workers=1
    if ($LASTEXITCODE -ne 0) {throw "Gradle failed with exit code $LASTEXITCODE"}
} finally {Pop-Location}
