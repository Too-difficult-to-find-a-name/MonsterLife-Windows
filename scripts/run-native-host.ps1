[CmdletBinding()]
param([ValidateSet('load','jni','game')][string]$Stage='load',[int]$TimeoutSeconds=120,
      [ValidateRange(1,300)][int]$RunSeconds=30,[ValidateRange(1,100000)][int]$FrameLimit=1800,
      [ValidateSet('original','renderer-bounds')][string]$LibraryProfile='original',
      [ValidateRange(0,100)][int]$AutoTapCount=0,[ValidateRange(1,10000)][int]$AutoTapIntervalFrames=30,
      [ValidateRange(0,100000)][int]$AutoTapX=768,[ValidateRange(0,100000)][int]$AutoTapY=614,
      [string]$InputScript='',[switch]$BuildOnly,[switch]$Interactive,[switch]$IsolatedRun,[switch]$FreeSocialGoals,[switch]$LocalRanchFriend,[switch]$LocalShare,[switch]$WelcomeLetter)
$ErrorActionPreference='Stop'
$project=Split-Path $PSScriptRoot
if($Interactive -and $Stage -ne 'game'){throw '-Interactive requires -Stage game'}
if($Interactive -and $InputScript){throw 'Interactive mode accepts live mouse input; clear -InputScript'}
$mavenRoot=Join-Path $project 'runtime/toolchains/maven'
$archive=Join-Path $mavenRoot 'apache-maven-3.9.11-bin.zip'
$maven=Join-Path $mavenRoot 'apache-maven-3.9.11/bin/mvn.cmd'
if (-not (Test-Path -LiteralPath $maven)) {
    New-Item -ItemType Directory -Force -Path $mavenRoot | Out-Null
    $url='https://archive.apache.org/dist/maven/maven-3/3.9.11/binaries/apache-maven-3.9.11-bin.zip'
    if(-not(Test-Path -LiteralPath $archive)){Invoke-WebRequest $url -OutFile $archive}
    $expected=(Invoke-WebRequest ($url+'.sha512')).Content.Trim().Split(' ')[0]
    if((Get-FileHash -LiteralPath $archive -Algorithm SHA512).Hash.ToLowerInvariant() -ne $expected){throw 'Maven archive hash mismatch'}
    Expand-Archive -LiteralPath $archive -DestinationPath $mavenRoot
}
$jdk=Join-Path $project 'runtime/toolchains/ghidra/jdk-25.0.5.1+2'
if(-not(Test-Path -LiteralPath (Join-Path $jdk 'bin/java.exe'))){throw 'Run scripts/ghidra-setup.ps1 for the local JDK'}
$oldJava=$env:JAVA_HOME
$oldPath=$env:PATH
try {
    $env:JAVA_HOME=$jdk
    $env:PATH=(Join-Path $jdk 'bin')+';'+$oldPath
    $compilerRoot=Join-Path $project 'runtime/toolchains/clang+llvm-20.1.8-x86_64-pc-windows-msvc/bin'
    if(-not(Test-Path -LiteralPath (Join-Path $compilerRoot 'clang.exe')) -or -not(Test-Path -LiteralPath (Join-Path $compilerRoot 'ld.lld.exe'))){
        & python (Join-Path $project 'tools/setup_native_compiler.py')
        if($LASTEXITCODE -ne 0){throw 'Native fixture compiler setup failed'}
    }
    $platformJar=Join-Path $project 'runtime/toolchains/m2/com/github/zhkl0228/unidbg-android/0.9.9/unidbg-android-0.9.9.jar'
    if(-not(Test-Path -LiteralPath $platformJar)){
        & $maven "-Dmaven.repo.local=$project/runtime/toolchains/m2" -f "$project/native-host/pom.xml" -B -q dependency:resolve
        if($LASTEXITCODE -ne 0){throw 'Native host dependency bootstrap failed'}
    }
    & python (Join-Path $project 'tools/build_native_fixtures.py')
    if($LASTEXITCODE -ne 0){throw 'Native ABI fixtures failed to build'}
    & python (Join-Path $project 'tools/build_runtime_fixture.py')
    if($LASTEXITCODE -ne 0){throw 'Native runtime fixture failed to build'}
    & python (Join-Path $project 'tools/build_thread_fixture.py')
    if($LASTEXITCODE -ne 0){throw 'Guest thread fixture failed to build'}
    $outputDir=if($BuildOnly){Join-Path $project 'build/native-host'}else{
        Join-Path $project ('build/native-host-launch/'+[Guid]::NewGuid().ToString('N'))
    }
    New-Item -ItemType Directory -Force -Path $outputDir | Out-Null
    $buildLog=Join-Path $outputDir 'build.log'
    # Windows PowerShell 5.1 converts native stderr warnings to ErrorRecords.
    # Maven's process status determines build success.
    $savedPreference=$ErrorActionPreference
    try{
        $ErrorActionPreference='Continue'
    & $maven "-Dmonsterlife.buildDir=$outputDir" "-Dmaven.repo.local=$project/runtime/toolchains/m2" -f "$project/native-host/pom.xml" -B -q test dependency:build-classpath "-Dmdep.outputFile=$outputDir/classpath.txt" *> $buildLog
        $buildExit=$LASTEXITCODE
    }finally{$ErrorActionPreference=$savedPreference}
    if($buildExit -ne 0){Get-Content -LiteralPath $buildLog -Tail 35;throw "Native host build/tests failed: $buildLog"}
    if($BuildOnly){return}
    $classpath=(Join-Path $outputDir 'classes')+';'+(Get-Content -LiteralPath (Join-Path $outputDir 'classpath.txt') -Raw).Trim()
    $runDir=Join-Path $project ('logs/native-host/'+(Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
    New-Item -ItemType Directory -Force -Path $runDir | Out-Null
    if($Stage -eq 'game' -and !$IsolatedRun){
        # One-time recovery for sessions that used the old no-op rename adapter.
        $appData=Join-Path $project 'runtime/native-host/fs/data/data/com.gameloft.android.ANMP.GloftMKHM'
        $pending=Join-Path $appData '.legacy-rename-pending'
        if(Test-Path -LiteralPath $pending){
            $priorProcessId=[int](Get-Content -LiteralPath $pending -Raw)
            $prior=Get-Process -Id $priorProcessId -ErrorAction SilentlyContinue
            if($prior -and $prior.ProcessName -eq 'javaw'){throw 'Close the previous Monster Life window before loading its save.'}
            $primary=Join-Path $appData 'monsterkeeper.sav'
            $temporary=Join-Path $appData 'tempSaveFile.dat'
            if(!(Test-Path -LiteralPath $primary)){
                $candidate=Get-Item -LiteralPath $temporary -ErrorAction Stop
                if($candidate.Length -eq 0){throw 'Legacy autosave is empty. Recovery backup is under private-backup.'}
                $stageFile=Join-Path $appData ([IO.Path]::GetRandomFileName())
                try{
                    [IO.File]::Copy($temporary,$stageFile)
                    if((Get-FileHash -LiteralPath $temporary).Hash -ne (Get-FileHash -LiteralPath $stageFile).Hash){throw 'Autosave changed during recovery.'}
                    [IO.File]::Move($stageFile,$primary)
                }finally{if(Test-Path -LiteralPath $stageFile){Remove-Item -LiteralPath $stageFile}}
            }
            Remove-Item -LiteralPath $pending
        }
    }
    if(!$IsolatedRun){Set-Content -LiteralPath (Join-Path $project 'logs/native-host/latest-run.txt') -Value $runDir -Encoding utf8}
    $argsFile=Join-Path $runDir 'java.args'
    $frameBudget=if($Interactive){100000}else{$FrameLimit}
    $runMillis=if($Interactive){0}else{$RunSeconds*1000}
    $interactiveProperty=if($Interactive){'true'}else{'false'}
    $isolationProperty=if($IsolatedRun){'true'}else{'false'}
    $javaArgs=@('--enable-native-access=ALL-UNNAMED',"-Dmonsterlife.localRanchFriend=$($LocalRanchFriend.IsPresent.ToString().ToLowerInvariant())","-Dmonsterlife.welcomeLetter=$($WelcomeLetter.IsPresent.ToString().ToLowerInvariant())","-Dmonsterlife.localShare=$($LocalShare.IsPresent.ToString().ToLowerInvariant())","-Dmonsterlife.freeSocialGoals=$($FreeSocialGoals.IsPresent.ToString().ToLowerInvariant())","-Dmonsterlife.isolatedRun=$isolationProperty",'-Dorg.slf4j.simpleLogger.defaultLogLevel=warn',"-Dmonsterlife.libraryProfile=$LibraryProfile","-Dmonsterlife.interactive=$interactiveProperty","-Dmonsterlife.frameBudget=$frameBudget","-Dmonsterlife.runMillis=$runMillis","-Dmonsterlife.autoTapCount=$AutoTapCount","-Dmonsterlife.autoTapIntervalFrames=$AutoTapIntervalFrames","-Dmonsterlife.autoTapX=$AutoTapX","-Dmonsterlife.autoTapY=$AutoTapY","-Dmonsterlife.inputScript=$InputScript",'-cp',('"'+$classpath.Replace('\','/')+'"'),'monsterlife.NativeHost',('"'+$project.Replace('\','/')+'"'),$Stage,('"'+$runDir.Replace('\','/')+'"'))
    [IO.File]::WriteAllLines($argsFile,$javaArgs,(New-Object Text.UTF8Encoding($false)))
    $java=if($Interactive){Join-Path $jdk 'bin/javaw.exe'}else{Join-Path $jdk 'bin/java.exe'}
    $windowStyle=if($Interactive){'Normal'}else{'Hidden'}
    $process=Start-Process -FilePath $java -ArgumentList ('@"'+$argsFile+'"') -PassThru -WindowStyle $windowStyle -RedirectStandardOutput (Join-Path $runDir 'stdout.log') -RedirectStandardError (Join-Path $runDir 'stderr.log')
    # Cache the process handle while Java is alive so Windows PowerShell can read its exit code.
    $null=$process.Handle
    if($Interactive){Write-Output "Interactive game window started; runtime files: $runDir";$process.WaitForExit();$timedOut=$false}
    else{$timedOut=-not $process.WaitForExit($TimeoutSeconds*1000)}
    if($timedOut){
        $process.Kill()
        $process.WaitForExit()
    }
    $stderr=Get-Content -LiteralPath (Join-Path $runDir 'stderr.log') -Raw
    $faultAddresses=@([regex]::Matches([string]$stderr,'(?:vaddr|address)=(0x[0-9a-fA-F]+)') | ForEach-Object {$_.Groups[1].Value} | Sort-Object -Unique)
    [ordered]@{stage=$Stage;exit_code=$process.ExitCode;timed_out=$timedOut;native_fault_addresses=$faultAddresses;guest_summary_present=(Test-Path -LiteralPath (Join-Path $runDir 'summary.json'));scope='Process-level evidence; a zero exit alone is not a game-frame success'} | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $runDir 'process-result.json') -Encoding utf8
    Write-Output "Native host exit=$($process.ExitCode); logs=$runDir"
    Get-Content -LiteralPath (Join-Path $runDir 'stdout.log') -Tail 15
    Get-Content -LiteralPath (Join-Path $runDir 'stderr.log') -Tail 15
    if($timedOut){throw "Native host timeout; logs retained at $runDir"}
    if($null -eq $process.ExitCode){throw "Windows did not report an exit code. Session logs: $runDir"}
    if($process.ExitCode -ne 0){throw "Game exited with code $($process.ExitCode). Session logs: $runDir"}
} finally {$env:JAVA_HOME=$oldJava;$env:PATH=$oldPath}
