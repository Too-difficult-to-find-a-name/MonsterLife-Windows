param(
    [string]$Library = (Join-Path $PSScriptRoot '..\original\agmod\analysis\libMonsterLife.installed-original.so'),
    [string]$ToolRoot = (Join-Path $PSScriptRoot '..\runtime\toolchains\ghidra'),
    [string]$OutputRoot = (Join-Path $PSScriptRoot '..\runtime\toolchains\ghidra\analysis')
)
$ErrorActionPreference = 'Stop'
$projectRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$Library = (Resolve-Path -LiteralPath $Library).Path
$ToolRoot = (Resolve-Path -LiteralPath $ToolRoot).Path
$OutputRoot = [IO.Path]::GetFullPath($OutputRoot)
$expectedHash = 'c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297'
if ((Get-FileHash -LiteralPath $Library -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expectedHash) {
    throw 'This experiment requires the retained original ARM library.'
}
# All generated program databases and recovered game text must remain private.
$privateRoot = [IO.Path]::GetFullPath((Join-Path $projectRoot 'runtime')) + [IO.Path]::DirectorySeparatorChar
if (-not $OutputRoot.StartsWith($privateRoot, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'OutputRoot must remain below the ignored project runtime directory.'
}
$ghidraRoot = Join-Path $ToolRoot 'ghidra_12.2_PUBLIC'
$jdkRoot = Join-Path $ToolRoot 'jdk-25.0.5.1+2'
$launcher = Join-Path $ghidraRoot 'support\analyzeHeadless.bat'
if (-not (Test-Path -LiteralPath $launcher) -or -not (Test-Path -LiteralPath (Join-Path $jdkRoot 'bin\java.exe'))) {
    throw 'Run scripts/ghidra-setup.ps1 first.'
}
$runRoot = Join-Path $OutputRoot (Get-Date -Format 'yyyyMMdd-HHmmss-fff')
New-Item -ItemType Directory -Force -Path $runRoot | Out-Null
$priorJava = $env:JAVA_HOME
$priorPath = $env:PATH
try {
    $env:JAVA_HOME = $jdkRoot
    $env:PATH = (Join-Path $jdkRoot 'bin') + ';' + $priorPath
    & $launcher $runRoot MonsterLifeProbe -import $Library -processor ARM:LE:32:v7 -noanalysis `
        -scriptPath (Join-Path $projectRoot 'tools\ghidra') `
        -postScript ExportSelectedFunctions.java (Join-Path $projectRoot 'tools\ghidra\selectors.txt') (Join-Path $runRoot 'selected') `
        -log (Join-Path $runRoot 'headless.log') -scriptlog (Join-Path $runRoot 'script.log')
    if ($LASTEXITCODE -ne 0) { throw "Ghidra exited $LASTEXITCODE" }
    $manifestPath = Join-Path $runRoot 'selected\manifest.json'
    if (-not (Test-Path -LiteralPath $manifestPath)) { throw 'No selected analysis manifest generated.' }
    $manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
    $failed = @($manifest.functions | Where-Object { -not $_.completed })
    if ($failed.Count) { throw "$($failed.Count) selected functions failed; inspect $manifestPath" }
    Write-Output "Selected analysis succeeded: $manifestPath"
} finally {
    $env:JAVA_HOME = $priorJava
    $env:PATH = $priorPath
    if ((Get-FileHash -LiteralPath $Library -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expectedHash) {
        throw 'Original library changed during analysis.'
    }
}
