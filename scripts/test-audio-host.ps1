[CmdletBinding()]
param()
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$java=Join-Path $root 'runtime/toolchains/ghidra/jdk-25.0.5.1+2/bin'
$classpath=(Get-Content -LiteralPath (Join-Path $root 'build/native-host/classpath.txt') -Raw).Trim()
$classes=Join-Path $root 'build/audio-host/classes'
New-Item -ItemType Directory -Force $classes | Out-Null
$sources=@('HostAudioTrack.java','HostAudioProbe.java') | ForEach-Object {Join-Path $root "native-host/src/main/java/monsterlife/$_"}
& (Join-Path $java 'javac.exe') -cp $classpath -d $classes $sources
if($LASTEXITCODE -ne 0){throw 'Audio host compile failed'}
& (Join-Path $java 'java.exe') --enable-native-access=ALL-UNNAMED -cp "$classes;$classpath" monsterlife.HostAudioProbe (Join-Path $root 'research/native/audio-host.json')
if($LASTEXITCODE -ne 0){throw 'Real audio device probe failed'}
