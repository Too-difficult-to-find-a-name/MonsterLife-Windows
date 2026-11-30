[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$java=Join-Path $root 'runtime/toolchains/ghidra/jdk-25.0.5.1+2/bin'
$classpathPath=Join-Path $root 'build/native-host/classpath.txt'
if (-not(Test-Path -LiteralPath $classpathPath)) { throw 'Build native-host Maven dependencies first.' }
$classpath=(Get-Content -LiteralPath $classpathPath -Raw).Trim()
$classes=Join-Path $root 'build/graphics-host/classes'
$output=Join-Path $root 'build/graphics-host'
$angle=Join-Path $root 'runtime/android71/sdk/emulator/lib64/gles_angle'
New-Item -ItemType Directory -Force $classes | Out-Null
$sources=@('GraphicsHost.java','GuestGlesModule.java','GraphicsBridgeProbe.java') | ForEach-Object {Join-Path $root "native-host/src/main/java/monsterlife/$_"}
& (Join-Path $java 'javac.exe') -cp $classpath -d $classes $sources
if($LASTEXITCODE -ne 0){throw 'Graphics bridge compile failed'}
& (Join-Path $java 'java.exe') --enable-native-access=ALL-UNNAMED -cp "$classes;$classpath" monsterlife.GraphicsHost $angle $output
if($LASTEXITCODE -ne 0){throw 'Host EGL/GLES pixel test failed'}
& (Join-Path $java 'java.exe') --enable-native-access=ALL-UNNAMED -cp "$classes;$classpath" monsterlife.GraphicsBridgeProbe $angle $output
if($LASTEXITCODE -ne 0){throw 'ARM guest GLES bridge test failed'}
$report=[ordered]@{
    status='passed'
    host=(Get-Content -LiteralPath (Join-Path $output 'graphics-host.json') -Raw|ConvertFrom-Json)
    bridge=(Get-Content -LiteralPath (Join-Path $output 'graphics-bridge.json') -Raw|ConvertFrom-Json)
    dlls=@('libEGL.dll','libGLESv2.dll','d3dcompiler_47.dll')|ForEach-Object{
        $path=Join-Path $angle $_
        @{name=$_;sha256=(Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash.ToLowerInvariant();bytes=(Get-Item -LiteralPath $path).Length}
    }
    scope='Existing SDK Windows x64 ANGLE DLLs loaded directly; no Android VM. Authored fixtures only, original game first frame not demonstrated.'
}
$report|ConvertTo-Json -Depth 8|Set-Content -LiteralPath (Join-Path $root 'research/native/graphics-host.json') -Encoding utf8
Write-Output 'Real EGL/GLES host and ARM SVC bridge pixel tests passed; this is not an original game frame.'
