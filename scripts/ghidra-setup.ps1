param([string]$ToolRoot = (Join-Path $PSScriptRoot '..\runtime\toolchains\ghidra'))
$ErrorActionPreference = 'Stop'
$ToolRoot = [IO.Path]::GetFullPath($ToolRoot)
New-Item -ItemType Directory -Force -Path $ToolRoot | Out-Null
$packages = @(
    @{
        name='ghidra_12.2_PUBLIC_20261016.zip'
        url='https://github.com/NationalSecurityAgency/ghidra/releases/download/Ghidra_12.2_build/ghidra_12.2_PUBLIC_20261016.zip'
        sha256='2c2cd776db3c1f6a097ba418922378ac3649cadd5e844a6f5f088ae628a7be67'
        entry='ghidra_12.2_PUBLIC\support\analyzeHeadless.bat'
    },
    @{
        name='OpenJDK25U-jdk_x64_windows_hotspot_25.0.5.1_2.zip'
        url='https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_x64_windows_hotspot_25.0.5.1_2.zip'
        sha256='849d380ab0a64d9098e7d3a2de28beb73841c3b255c8284f019ccd8748c5eb5b'
        entry='jdk-25.0.5.1+2\bin\java.exe'
    }
)
foreach ($package in $packages) {
    $archive = Join-Path $ToolRoot $package.name
    if (-not (Test-Path -LiteralPath $archive)) {
        Invoke-WebRequest -Uri $package.url -OutFile $archive
    }
    $actual = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actual -ne $package.sha256) { throw "SHA-256 mismatch: $archive" }
    if (-not (Test-Path -LiteralPath (Join-Path $ToolRoot $package.entry))) {
        Expand-Archive -LiteralPath $archive -DestinationPath $ToolRoot
    }
    Write-Output "Verified $($package.name): $actual"
}
$packages | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $ToolRoot 'acquisition.json') -Encoding utf8
& (Join-Path $ToolRoot 'jdk-25.0.5.1+2\bin\java.exe') -version
if ($LASTEXITCODE -ne 0) { throw 'Java check failed' }
