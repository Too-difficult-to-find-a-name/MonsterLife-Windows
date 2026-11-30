[CmdletBinding()]
param([int]$Cases = 128, [switch]$IncludeGhidra)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
$python = Join-Path $project 'runtime/portlab-venv/Scripts/python.exe'
$javaBin = Join-Path $project 'runtime/toolchains/ghidra/jdk-25.0.5.1+2/bin'
if (-not (Test-Path -LiteralPath $python)) { throw 'Run scripts/setup-portlab.ps1 -IncludeGhidra first' }
if (-not (Test-Path -LiteralPath (Join-Path $javaBin 'java.exe'))) { throw 'Run scripts/ghidra-setup.ps1 for the local JDK' }
Push-Location $project
try {
    & $python -B tools/portlab/setup.py --import-sample
    if ($LASTEXITCODE -ne 0) { throw 'Input verification failed' }
    & $python -B tools/audit_native_compat.py
    if ($LASTEXITCODE -ne 0) { throw 'Native audit failed' }
    & $python -B tests/verify_native_audit.py
    if ($LASTEXITCODE -ne 0) { throw 'Native audit verification failed' }
    & $python -B tests/test_portlab_guards.py
    if ($LASTEXITCODE -ne 0) { throw 'Harness negative tests failed' }
    & $python -B tools/portlab/run.py --count $Cases
    if ($LASTEXITCODE -ne 0) { throw 'Static recompilation differential baseline failed' }
    & $python -B tools/dynarmic_probe/run_probe.py --java-bin $javaBin
    if ($LASTEXITCODE -ne 0) { throw 'Dynamic recompilation differential failed' }
    if ($IncludeGhidra) { & "$PSScriptRoot/ghidra-analyze.ps1" }
    # Rescan original inputs after execution. The audit pins each package hash.
    & $python -B tools/audit_native_compat.py --output build/portlab-final-audit
    if ($LASTEXITCODE -ne 0) { throw 'Post-run source integrity failed' }
    Write-Output 'PortLab checks completed. This verifies functions and tooling, not a playable Windows port.'
} finally { Pop-Location }
