param(
    [ValidateSet('run','test','testgl','build','core','alloc','benchmark')][string]$Action='run',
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
    [string[]]$props = @($Property | Where-Object { $_ -and $_.Trim() } | ForEach-Object { "-P$($_.Trim())" })
    & .\gradlew.bat @tasks @props --offline --no-daemon --console=plain --max-workers=1
    if ($LASTEXITCODE -ne 0) {throw "Gradle failed with exit code $LASTEXITCODE"}
} finally {Pop-Location}
