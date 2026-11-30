[CmdletBinding()]
param([switch]$IncludeGhidra)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
Push-Location $project
try {
    & python tools/portlab/setup.py
    if ($LASTEXITCODE -ne 0) { throw 'PortLab toolchain setup failed' }
    & python tools/dynarmic_probe/setup.py
    if ($LASTEXITCODE -ne 0) { throw 'Dynarmic dependencies failed' }
    if ($IncludeGhidra) { & "$PSScriptRoot/ghidra-setup.ps1" }
} finally { Pop-Location }
