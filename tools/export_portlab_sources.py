"""Export only explicitly listed, self-authored portlab tools and projected summaries.

This creates a review candidate, never a GitHub repository or an upload. Original
game code/resources, lifted code, binaries and dependency distributions are not
eligible. A fixed allowlist is deliberately used instead of recursive copying.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE_FILES = (
    'LICENSE', '.gitattributes', '.github/workflows/source-checks.yml', 'docs/THIRD_PARTY.md',
    'tools/windows-player/Player.cs', 'tools/windows-player/build.py', 'tools/windows-player/runtime-lock.json',
    'Start Monster Life Test.cmd',
    'tools/portlab/lift.py', 'tools/portlab/run.py', 'tools/portlab/setup.py',
    'tools/portlab/requirements.txt',
    'tools/dynarmic_probe/DynarmicProbe.java', 'tools/dynarmic_probe/run_probe.py',
    'tools/dynarmic_probe/setup.py',
    'tools/ghidra/ExportSelectedFunctions.java', 'tools/ghidra/selectors.txt',
    'tools/audit_native_compat.py', 'tools/export_portlab_sources.py',
    'scripts/ghidra-analyze.ps1', 'scripts/ghidra-setup.ps1',
    'scripts/setup-portlab.ps1', 'scripts/test-portlab.ps1',
    'tests/verify_native_audit.py', 'tests/test_portlab_guards.py',
    'docs/GHIDRA_BACKEND.md', 'docs/NATIVE_ABI_COMPAT.md', 'docs/TRANSLATOR_SURVEY.md',
    'docs/PORTLAB.md', 'docs/PORT_DECISION.md', 'docs/OPEN_SOURCE_BOUNDARY.md',
    'native-host/pom.xml',
    'native-host/fixtures/dep.c', 'native-host/fixtures/main.c', 'native-host/fixtures/runtime.c',
    'native-host/fixtures/thread-pump.S', 'native-host/fixtures/jni-nonvirtual.c',
    'native-host/src/main/java/com/github/unidbg/linux/android/dvm/NonvirtualIntExtension.java',
    'native-host/src/main/java/com/github/unidbg/linux/android/dvm/ThreadLocalReferenceStore.java',
    'native-host/src/main/java/monsterlife/ArmAbi.java',
    'native-host/src/main/java/monsterlife/GameFiles.java',
    'native-host/src/main/java/monsterlife/ReadOnlyArchive.java',
    'native-host/src/main/java/monsterlife/GameJni.java',
    'native-host/src/main/java/monsterlife/GameStartup.java',
    'native-host/src/main/java/monsterlife/LocalRanchFriend.java',
    'native-host/src/main/java/monsterlife/LocalRanchVisit.java',
    'native-host/src/main/java/monsterlife/LocalRanchGift.java',
    'native-host/src/main/java/monsterlife/LocalRanchLike.java',
    'native-host/src/main/java/monsterlife/LocalRanchRoster.java',
    'native-host/src/main/java/monsterlife/LocalRanchSpecies.java',
    'native-host/src/main/java/monsterlife/LocalShareAlbum.java',
    'native-host/src/main/java/monsterlife/LocalShareProgress.java',
    'native-host/src/main/java/monsterlife/LocalWelcomeClaim.java',
    'native-host/src/main/java/monsterlife/LocalWelcomeWallet.java',
    'native-host/src/main/java/monsterlife/WelcomeLetter.java',
    'native-host/src/main/java/monsterlife/LocalGameShare.java',
    'native-host/src/main/java/monsterlife/LocalRandomVisit.java',
    'native-host/src/main/java/monsterlife/LocalRanchSession.java',
    'native-host/src/main/java/monsterlife/SocialGoalPrices.java',
    'native-host/src/main/java/monsterlife/GraphicsBridgeProbe.java',
    'native-host/src/main/java/monsterlife/GraphicsHost.java',
    'native-host/src/main/java/monsterlife/GuestGlesModule.java',
    'native-host/src/main/java/monsterlife/GuestBundle.java',
    'native-host/src/main/java/monsterlife/GuestIntent.java',
    'native-host/src/main/java/monsterlife/GuestInputScript.java',
    'native-host/src/main/java/monsterlife/GameInput.java',
    'native-host/src/test/java/monsterlife/PerformanceSamplerTest.java',
    'native-host/src/test/java/monsterlife/StatFsTest.java',
    'native-host/src/test/java/monsterlife/DesktopFramebufferTest.java',
    'native-host/src/main/java/monsterlife/DesktopGameWindow.java',
    'native-host/src/main/java/monsterlife/GuestOfflineSockets.java',
    'native-host/src/main/java/monsterlife/PerformanceSampler.java',

    'native-host/src/main/java/monsterlife/OfflineInAppBilling.java',
    'native-host/src/main/java/monsterlife/GuestCallbacks.java',
    'native-host/src/main/java/monsterlife/GuestEventLoop.java',
    'native-host/src/main/java/monsterlife/GuestNetworkPolicy.java',
    'native-host/src/main/java/monsterlife/GuestThreadPump.java',
    'native-host/src/main/java/monsterlife/GuestThreadPriorities.java',
    'native-host/src/main/java/monsterlife/HostAudioProbe.java',
    'native-host/src/main/java/monsterlife/HostAudioTrack.java',
    'native-host/src/main/java/monsterlife/HostNotifications.java',
    'native-host/src/main/java/monsterlife/JniExtensions.java',
    'native-host/src/main/java/monsterlife/LibraryInputs.java',
    'native-host/src/main/java/monsterlife/OfflineNameResolver.java',
    'native-host/src/main/java/monsterlife/PushNotificationService.java',
    'native-host/src/main/java/monsterlife/NativeHost.java',
    'native-host/src/main/java/monsterlife/RelocationAudit.java',
    'native-host/src/main/java/monsterlife/StartupTrace.java',
    'native-host/src/main/java/monsterlife/StrictAndroidEmulator.java',
    'native-host/src/main/java/monsterlife/StrictDynarmicFactory.java',
    'native-host/src/main/java/monsterlife/StrictSyscalls.java',
    'native-host/src/test/java/monsterlife/CompatRuntimeTest.java',
    'native-host/src/test/java/monsterlife/ElfRuntimeTest.java',
    'native-host/src/test/java/monsterlife/GameJniTest.java',
    'native-host/src/test/java/monsterlife/GuestBundleTest.java',
    'native-host/src/test/java/monsterlife/GuestInputScriptTest.java',
    'native-host/src/test/java/monsterlife/GameInputTest.java',
    'native-host/src/test/java/monsterlife/LocalRandomVisitTest.java',
    'native-host/src/test/java/monsterlife/LocalRanchVisitTest.java',
    'native-host/src/test/java/monsterlife/LocalRanchGiftTest.java',
    'native-host/src/test/java/monsterlife/LocalRanchLikeTest.java',
    'native-host/src/test/java/monsterlife/LocalRanchRosterTest.java',
    'native-host/src/test/java/monsterlife/LocalRanchSpeciesTest.java',
    'native-host/src/test/java/monsterlife/LocalShareAlbumTest.java',
    'native-host/src/test/java/monsterlife/LocalShareProgressTest.java',
    'native-host/src/test/java/monsterlife/LocalWelcomeClaimTest.java',
    'native-host/src/test/java/monsterlife/ShareNoticeTest.java',
    'native-host/src/test/java/monsterlife/SocialGoalPricesTest.java',
    'native-host/src/test/java/monsterlife/GuestIntentTest.java',
    'native-host/src/test/java/monsterlife/OfflineInAppBillingTest.java',
    'native-host/src/test/java/monsterlife/GuestCallbacksTest.java',
    'native-host/src/test/java/monsterlife/GuestEventLoopTest.java',
    'native-host/src/test/java/monsterlife/GuestThreadPumpTest.java',
    'native-host/src/test/java/monsterlife/GuestThreadPrioritiesTest.java',
    'native-host/src/test/java/monsterlife/HostNotificationsTest.java',
    'native-host/src/test/java/monsterlife/JniExtensionsTest.java',
    'native-host/src/test/java/monsterlife/JniLocalReferencesTest.java',
    'native-host/src/test/java/monsterlife/LibraryInputsTest.java',
    'native-host/src/test/java/monsterlife/SignalMaskTest.java',
    'native-host/src/test/java/monsterlife/PushNotificationServiceTest.java',
    'native-host/src/test/java/monsterlife/MemoryFaultProbe.java',
    'native-host/src/test/java/monsterlife/StrictTraceTest.java',
    'tools/build_native_fixtures.py', 'tools/build_runtime_fixture.py', 'tools/inspect_jni_startup.py',
    'tools/summarize_native_startup.py',
    'tools/build_thread_fixture.py', 'tools/summarize_async_startup.py',
    'tools/android71.py', 'tools/android_reference.py', 'tools/android_push_observer.js',
    'tools/observe_android_push.py', 'tools/summarize_android_reference.py',
    'tools/setup_native_compiler.py',
    'scripts/run-native-host.ps1', 'scripts/test-graphics-host.ps1', 'scripts/test-audio-host.ps1',
    'docs/ELF_RUNTIME.md', 'docs/JNI_STARTUP.md', 'docs/GRAPHICS_HOST.md',
    'docs/COMPAT_RUNTIME.md', 'docs/NATIVE_STARTUP.md',
    'docs/ASYNC_RUNTIME.md', 'docs/PUSH_ASYNC_CONTRACT.md', 'docs/JNI_EXTENSIONS.md',
    'docs/GUEST_THREADS.md', 'docs/AUDIO_HOST.md', 'docs/ANDROID_OFFLINE_REFERENCE.md',
    'docs/SIGNAL_MASK.md', 'docs/PROJECT_STATUS.md', 'docs/COMPATIBILITY_MATRIX.md',
    'docs/KNOWN_ISSUES.md', 'docs/NEXT_ACTION.md',
)
SOURCE_DIRECTORIES = ('tools/portlab','tools/dynarmic_probe','tools/ghidra','native-host/src','native-host/fixtures')
SUMMARY_SOURCES = (
    'research/native/recompilation-differential.json',
    'research/native/dynarmic-probe.json',
    'research/native/native-abi.json',
    'research/native/native-audit-validation.json',
    'research/native/native-startup.json',
    'research/native/async-startup.json',
    'research/native/android-offline-push.json',
)
BINARY_MAGIC = (b'MZ',b'\x7fELF',b'PK\x03\x04',b'BC\xc0\xde',b'\xca\xfe\xba\xbe')
README = """# Monster Life for Windows

Play Monster Life offline on Windows x64 using your own matching Android game files. This community preservation project runs the ARMv7 game logic through unidbg and Dynarmic, renders its graphics with ANGLE, and plays PCM audio through the Windows host.

## A note from the fans

We missed raising monsters on our little islands, so we made this free Windows player to help other fans return to theirs. This is a fan project we run for love of the game. Please respect the creators' work. Please don't sell copies of the game or use its files for unlawful purposes. If you hold rights to material published here and believe it infringes your rights, contact us through [GitHub Issues](https://github.com/Too-difficult-to-find-a-name/MonsterLife-Windows/issues). We'll review the report and take down infringing material. Enjoy your time back on the island!

我们一直记得在岛上养怪物的日子，做这个免费的 Windows 版，就是想让喜欢《Monster Life》的人还能回来玩。这是粉丝为爱发电的非盈利项目。请尊重原作者，请勿利用游戏文件牟利或用于违法用途。如有权利人认为本项目发布的内容侵权，请通过 [GitHub Issues](https://github.com/Too-difficult-to-find-a-name/MonsterLife-Windows/issues) 联系我们。我们会核实并下架侵权内容。欢迎回岛，希望大家玩得开心！

## What works

The desktop test build reaches the island, monster care, local saves and the original quest interface. The offline social mode has six named neighbors and thirty random keepers. Playtests visited all 36 ranches and found 21 monster species. The original game counted visits, likes, and care for a substituted water monster. Full campaign coverage and deployment on a clean Windows installation are still being tested.

Use the mouse to tap and drag, **Space** to shake, and **Esc** to go back. In Social, Fern has all seven monsters mentioned by name in the social quests. Choose **Visit Random**, then **Next** to visit additional keepers. Each keeper accepts one like. Wait until the matching quest is active if you want the vote to count.

## Download and play

[Windows x64 player / 启动器（EXE）](https://github.com/Too-difficult-to-find-a-name/MonsterLife-Windows/releases/latest/download/MonsterLife-Windows-x64.exe) · [AGMOD third-party game files / 第三方修改版资源包（APK + 2 OBB，7z，147 MB）](https://agmod.org/APK/Monster_Life_v1.1.5-Mod%20APK%20OBB%20.7z)

Double-click the EXE to start. On first launch, select the folder containing your matching APK and OBB files. If the files are beside the EXE, it imports them automatically. The launcher fetches and verifies Java, the graphics runtime and its Java libraries once (about 445 MiB). Later starts work offline. Java, Maven, Python and the Android emulator do not need to be installed to play.

### Put these four files in one folder / 把这四个文件放在同一层

1. Download **MonsterLife-Windows-x64.exe** from the Release assets. / 在本页或 Release 页的 Assets 中下载 EXE。
2. If your game backup is a ZIP or 7z archive, extract the outer archive. Copy the APK and both OBB files beside the EXE as shown below. Keep the APK and OBB files intact. / 如果备份是 ZIP 或 7z，解压外层压缩包，把里面的一个 APK 和两个 OBB 放到 EXE 旁边。APK 和 OBB 保持原样。
3. Double-click the EXE. It imports matching files automatically. If the three files are together elsewhere, select their folder when prompted. / 双击 EXE 即可自动导入。如果三个游戏文件已经在另一个文件夹里，也可以按提示选择那个文件夹。

~~~text
Monster Life/
├── MonsterLife-Windows-x64.exe
├── Monster_Life_v1.1.5-Mod.agmod.org.apk
├── main.111.com.gameloft.android.ANMP.GloftMKHM.obb
└── patch.1159.com.gameloft.android.ANMP.GloftMKHM.obb
~~~

**Game file sources / 游戏文件来源**
The tested files come from the third-party AGMOD Android 1.1.5 package. AGMOD describes that package in its [release announcement](https://t.me/andoridgames66/6243). We have not verified a Gameloft-authorized download for this exact set. If you already have it, use your own backup. If the game data is still on your old Android phone, open its Files app and browse to **Internal storage → Android → obb → com.gameloft.android.ANMP.GloftMKHM**. This is a folder on the phone. Copy the two `.obb` files from there to the Windows folder shown above. The player checks the contents of all three files by SHA-256.

实测文件来自 AGMOD 的 Android 1.1.5 修改版，来源见上方第三方发布说明。目前尚未核实到 Gameloft 授权提供这套文件的下载地址。如果旧安卓手机还保留着游戏数据，打开手机的「文件管理」，依次点 **内部存储 → Android → obb → com.gameloft.android.ANMP.GloftMKHM**。这是手机里的文件夹。把里面的两个 `.obb` 文件复制到电脑上，与 EXE 和 APK 放在一起即可。如果导入失败，请核对文件内容，同样标有 1.1.5 的其他 APK 也可能与此版本不同。

Game data and logs live under `%LOCALAPPDATA%/MonsterLife-Windows`. Back up `runtime/native-host/fs` inside that directory with the game closed. For a portable installation, create an empty `PortableData` folder beside the EXE **before** first launch. After setup, you can move the EXE and that folder together. If the source build already has a save, copy its entire `runtime/native-host/fs` into the new profile with both games closed and the destination still empty.

## Build from source on Windows x64

Use Python 3.11 or later, PowerShell and a working Direct3D graphics driver. Run the commands below from the repository root. The desktop host uses the Windows x64 ANGLE libraries from the Android SDK emulator package. The tested package revision was 28.0.25. Copy its `lib64/gles_angle` directory, including its DLL dependencies, to `runtime/android71/sdk/emulator/lib64/gles_angle`.

1. Put your own matching files in `original/agmod/payload/` using the following names. The file hashes accepted by this compatibility profile are in [the package inventory script](tools/audit_native_compat.py).

   ~~~text
   Monster_Life_v1.1.5-Mod.agmod.org.apk
   main.111.com.gameloft.android.ANMP.GloftMKHM.obb
   patch.1159.com.gameloft.android.ANMP.GloftMKHM.obb
   ~~~

2. Prepare the local library, generate the import inventory, install the pinned JDK and build the host.

   ~~~powershell
   python tools/portlab/setup.py --import-sample
   python tools/audit_native_compat.py
   powershell -ExecutionPolicy Bypass -File scripts/ghidra-setup.ps1
   powershell -ExecutionPolicy Bypass -File scripts/run-native-host.ps1 -BuildOnly
   ~~~

3. Double-click **Start Monster Life Test.cmd**. The first build downloads the toolchain and Maven dependencies. The interactive launcher builds from source. Back up the whole `runtime/native-host/fs/` directory with the game closed to preserve your progress and local social data. Session diagnostics are under `logs/native-host/`.

The installation above targets one tested package set. The APK and OBBs are supplied separately by the player. Original online services and purchases are unavailable. The desktop build uses the renderer-bounds compatibility profile and generates its working library locally.

## Development

The Java host, adapters and tests live in [native-host](native-host). The full local suite passed 105 tests with the Windows runtime and private inputs. GitHub CI checks the source manifest and runs a selection of game-independent Java tests. For source verification on a fresh extracted GitHub source archive, run `python tools/export_portlab_sources.py --verify-candidate .`.

- [Project status and reproducible gameplay checks](docs/PROJECT_STATUS.md)
- [Compatibility matrix](docs/COMPATIBILITY_MATRIX.md) and [known issues](docs/KNOWN_ISSUES.md)
- [Native loading and rendering](docs/NATIVE_STARTUP.md)
- [Dependencies and upstream notices](docs/THIRD_PARTY.md)

## License

The original Windows host, adapters and tools are available under the [MIT License](LICENSE). Dependencies keep their upstream licenses. Monster Life and its game assets belong to their respective owners. This is an independent fan project.
"""
GITIGNORE = """/original/
/runtime/
/build/
/logs/
/saves/
/private-backup/
/research/
**/__pycache__/
*.apk
*.obb
*.ipa
*.so
*.dll
*.exe
*.obj
*.o
*.bc
*.ll
*.asm
*.pyc
*.pyd
*.class
*.jar
"""


def sha(data):
    return hashlib.sha256(data).hexdigest()


def integer(value):
    if type(value) is not int or not 0 <= value <= 2**63-1:
        raise ValueError('Summary field must be a bounded non-negative integer')
    return value


def boolean(value):
    if type(value) is not bool:
        raise ValueError('Summary field must be a boolean')
    return value


def small_signed(value):
    if type(value) is not int or not -2**31 <= value <= 2**31-1:
        raise ValueError('Observed result code must be a bounded integer')
    return value


def boolean_map_counts(values):
    if not isinstance(values,dict):
        raise ValueError('Expected a verification map')
    flags=[boolean(value) for value in values.values()]
    return dict(checked=len(flags),passed=sum(flags),all_unchanged=bool(flags) and all(flags))


def label(value):
    if not isinstance(value,str) or not re.fullmatch(r'[A-Za-z0-9_. -]{1,96}',value):
        raise ValueError('Summary label is outside the narrow metadata grammar')
    return value


def safe_hash(value):
    if not isinstance(value,str) or not re.fullmatch(r'[0-9a-f]{64}',value):
        raise ValueError('Summary SHA-256 is invalid')
    return value


def within(root, relative):
    path = root / relative
    path.resolve().relative_to(root.resolve())
    cursor = path
    while cursor != root:
        if cursor.is_symlink() or (hasattr(cursor,'is_junction') and cursor.is_junction()):
            raise ValueError('Symlink/junction is not eligible: '+relative)
        cursor = cursor.parent
    return path


def source_bytes(path):
    data = path.read_bytes()
    if len(data)>1024*1024 or b'\0' in data or data.startswith(BINARY_MAGIC):
        raise ValueError('Binary/non-source content at allowed source path: '+str(path))
    data.decode('utf-8-sig')
    return data


def project_summary(name, data):
    """Never pass through unknown keys, free-form reasons, code or memory fields."""
    if name=='recompilation-differential.json':
        rows=[]
        for function in data['functions']:
            status=function['status']
            if status not in ('passed','failed','unsupported','error'):
                raise ValueError('Unknown function result status')
            row=dict(name=label(function['name']),status=status)
            for key in ('passed','total'):
                if key in function:
                    row[key]=integer(function[key])
            rows.append(row)
        return dict(kind='static_differential_summary',sample_sha256=safe_hash(data['sample_sha256']),
                    seed=integer(data['seed']),total_passed_cases=integer(data['total_passed_cases']),
                    passed_functions=integer(data['passed_functions']),functions=rows)
    if name=='dynarmic-probe.json':
        result=dict(kind='dynamic_differential_summary',sample_sha256=safe_hash(data['library_sha256']))
        for key in ('total','passed','differential_passed'):
            result[key]=integer(data[key])
        mismatches=data['reference_mismatches']
        result['reference_mismatch_count']=len(mismatches) if isinstance(mismatches,list) else integer(mismatches)
        return result
    if name=='native-abi.json':
        scan=data['scan']
        libs=[]
        for library in data['libraries']:
            libs.append(dict(sha256=safe_hash(library['sha256']),elf_class=integer(library['elf_class']),
                             machine=label(library['machine']),eabi_version=integer(library['eabi_version']),
                             dynamic_symbol_records=integer(library['dynamic_symbol_records']),
                             named_import_records=integer(library['named_import_records']),
                             relocation_count=integer(library['relocation_count'])))
        return dict(kind='native_abi_summary',scan={key:integer(scan[key]) for key in
                    ('packages','entries','files_magic_scanned','elf_count')},libraries=libs)
    if name=='native-audit-validation.json':
        checks=list(data['checks'].values())
        comparisons=list(data['byte_identical_rerun'].values())
        if not all(type(v) is bool for v in checks+comparisons):
            raise ValueError('Audit validation entries must be booleans')
        return dict(kind='native_audit_validation_summary',checks=len(checks),passed=sum(checks),
                    repeated_outputs=len(comparisons),byte_identical_outputs=sum(comparisons))
    if name=='native-startup.json':
        result=dict(kind='native_startup_summary')
        for key in ('original_packages_unchanged','library_unchanged','initialization_returned',
                    'jni_onload_returned','game_startup_returned','first_game_frame'):
            if type(data[key]) is not bool:raise ValueError('Startup result must be boolean')
            result[key]=data[key]
        for key in ('initializers_returned','tests_passed','gles_draw_calls'):
            result[key]=integer(data[key])
        result['verified_relocations']=integer(data['relocation_audit']['verified'])
        result['bound_imports']=integer(data['import_bindings']['relocated_symbol_count'])
        return result
    if name=='async-startup.json':
        # New-stage public evidence intentionally contains no string values,
        # hashes, private source paths, renderer strings, or opaque diagnostics.
        result={key:boolean(data[key]) for key in
                ('worker_summary_present','original_packages_unchanged','first_game_frame')}
        for key in ('native_render_returns','original_guest_callbacks_returned','original_draw_calls','tests','test_failures'):
            result[key]=integer(data[key])
        result['compatibility_repair_window_bytes']=integer(data['compatibility_repair_window_bytes'])
        profile=data['library_profile']
        if profile not in ('original','renderer-bounds'):raise ValueError('Unknown library compatibility profile')
        result['original_library_profile']=profile=='original'
        if (profile=='original') != (result['compatibility_repair_window_bytes']==0):
            raise ValueError('Library profile and declared repair window disagree')
        unchanged=data.get('library_unchanged')
        if unchanged is not None:boolean(unchanged)
        result['library_unchanged_result_available']=unchanged is not None
        result['library_unchanged_confirmed']=unchanged is True
        pushes=data['push_failures']
        if not isinstance(pushes,list):raise ValueError('Expected observed push failures')
        statuses=[small_signed(row['status']) for row in pushes]
        errors=[integer(row['error']) for row in pushes]
        credentials=[boolean(row['credential_created']) for row in pushes]
        result.update(push_failure_count=len(pushes),retryable_push_failure_count=statuses.count(-1),
                      dns_failure_count=errors.count(2020),generic_io_failure_count=errors.count(9999),
                      credentials_created_count=sum(credentials))
        tracks=data.get('audio',[])
        if not isinstance(tracks,list):raise ValueError('Expected audio track diagnostics')
        result.update(audio_track_count=len(tracks),
                      audio_accepted_bytes=sum(integer(row['accepted_bytes']) for row in tracks),
                      audio_write_calls=sum(integer(row['write_calls']) for row in tracks))
        runtime=data.get('async_runtime',{})
        result['async_counts']={key:integer(runtime[key]) for key in
            ('submitted','completed','cancelled','timeouts','callbacks_delivered','pending_jobs','pending_events') if key in runtime}
        return result
    if name=='android-offline-push.json':
        runs=[]
        for row in data['runs']:
            returns=[small_signed(value) for value in row['synchronous_returns']]
            callbacks=row['credential_callbacks']
            statuses=[small_signed(value['status']) for value in callbacks]
            errors=[integer(value['error0']) for value in callbacks]
            retry_limits=[small_signed(value['jrtry']) for value in callbacks]
            backoffs=[integer(value['jbckff']) for value in callbacks]
            runs.append(dict(offline_before_after_verified=boolean(row['offline_before_after_verified']),
                synchronous_return_count=len(returns),queued_acknowledgement_count=returns.count(0),
                callback_count=len(callbacks),retryable_failure_count=statuses.count(-1),dns_failure_count=errors.count(2020),
                native_callback_return_count=integer(row['native_callback_return_count']),
                other_request_callback_count=integer(row['other_request_callback_count']),
                retry_broadcast_count=len(row['credential_retry_times_ms']),alarm_request_count=len(row['credential_alarm_requests']),
                unlimited_retries_observed=bool(retry_limits) and all(value==-1 for value in retry_limits),
                initial_next_backoff_is_40000=bool(backoffs) and backoffs[0]==40000))
        return dict(reference_run_count=len(runs),runs=runs,
            source_avd=boolean_map_counts(data['source_avd_files_unchanged']),
            original_payload=boolean_map_counts(data['original_payload_files_unchanged']),
            reference_library_matches_original=safe_hash(data['reference_library_sha256'])==safe_hash(data['original_library_sha256']))
    raise ValueError('Summary schema not allowed: '+name)


def json_bytes(value):
    return (json.dumps(value,ensure_ascii=False,indent=2,sort_keys=True)+'\n').encode('utf-8')


def make_plan(root):
    root=root.resolve()
    content={}
    for relative in SOURCE_FILES:
        path=within(root,relative)
        if not path.is_file():
            raise ValueError('Required allowlisted source missing: '+relative)
        content[relative]=source_bytes(path).replace(b'\r\n', b'\n')
    for relative in SUMMARY_SOURCES:
        path=within(root,relative)
        if not path.is_file():
            raise ValueError('Required summary input missing: '+relative)
        data=json.loads(path.read_text(encoding='utf-8'))
        name=Path(relative).name
        content['reports/'+name]=json_bytes(project_summary(name,data))
    content['README.md']=README.encode('utf-8')
    content['.gitignore']=GITIGNORE.encode('utf-8')
    excluded=[]
    for directory in SOURCE_DIRECTORIES:
        for path in (root/directory).rglob('*'):
            if path.is_file() and path.relative_to(root).as_posix() not in SOURCE_FILES:
                excluded.append(path.relative_to(root).as_posix())
    manifest=dict(schema_version=1,purpose='Windows compatibility host, tools and test summaries',
                  license_status='MIT for original project contributions; third-party rights remain with their respective holders',
                  files=[dict(path=name,bytes=len(data),sha256=sha(data)) for name,data in sorted(content.items())],
                  summary_policy='Only explicitly projected count/status/hash fields; no opaque data copied',
                  excluded_from_allowlisted_directories_count=len(excluded))
    content['EXPORT-MANIFEST.json']=json_bytes(manifest)
    return content


def verify_candidate(path):
    path=path.resolve()
    manifest=json.loads(within(path,'EXPORT-MANIFEST.json').read_text(encoding='utf-8'))
    allowed=set(SOURCE_FILES)|{'README.md','.gitignore'}|{'reports/'+Path(p).name for p in SUMMARY_SOURCES}
    records=manifest['files']
    names=[r['path'] for r in records]
    if len(names)!=len(set(names)) or set(names)!=allowed:
        raise ValueError('Candidate manifest differs from exact export allowlist')
    actual={p.relative_to(path).as_posix() for p in path.rglob('*') if p.is_file()}
    if actual!=allowed|{'EXPORT-MANIFEST.json'}:
        raise ValueError('Candidate contains missing or additional files')
    for record in records:
        data=within(path,record['path']).read_bytes()
        if len(data)!=record['bytes'] or sha(data)!=record['sha256']:
            raise ValueError('Candidate hash mismatch: '+record['path'])
        source_bytes(path/record['path'])
    return dict(status='passed',files=len(records),scope='Exact allowlist and local manifest integrity; manual content/license review still required')


def export(root,output):
    root=root.resolve()
    output=output.resolve()
    within(root,'build')
    output.relative_to((root/'build').resolve())
    if output==(root/'build').resolve():
        raise ValueError('Output must be a child candidate directory, not build itself')
    content=make_plan(root)
    if output.exists():
        verify_candidate(output)
        if any((output/name).read_bytes()!=data for name,data in content.items()):
            raise ValueError('Existing candidate differs; choose a new build/ candidate directory. No files overwritten.')
        return dict(status='unchanged',output=str(output),files=len(content))
    output.mkdir(parents=True)
    for name,data in content.items():
        destination=output/name
        destination.parent.mkdir(parents=True,exist_ok=True)
        destination.write_bytes(data)
    result=verify_candidate(output)
    result['output']=str(output)
    return result


def self_test():
    # Synthetic fixtures only: no original game data is used by this export test.
    with tempfile.TemporaryDirectory(prefix='portlab-export-check-') as tmp:
        root=Path(tmp).resolve()
        for name in SOURCE_FILES:
            p=root/name
            p.parent.mkdir(parents=True,exist_ok=True)
            p.write_text('Synthetic self-authored source fixture\n',encoding='utf-8')
        sample='0'*64
        fixtures={
            'recompilation-differential.json':dict(sample_sha256=sample,seed=1,total_passed_cases=1,passed_functions=1,
                functions=[dict(name='test',status='passed',passed=1,total=1,code='SECRET_CODE',metadata={'ir':'SECRET_IR'})]),
            'dynarmic-probe.json':dict(library_sha256=sample,total=1,passed=1,differential_passed=1,reference_mismatches=0,cases=[{'memory':'SECRET_MEMORY'}]),
            'native-abi.json':dict(scan=dict(packages=3,entries=1,files_magic_scanned=1,elf_count=1),libraries=[dict(sha256=sample,elf_class=32,machine='EM_ARM',eabi_version=5,dynamic_symbol_records=1,named_import_records=0,relocation_count=0,instructions='SECRET_ASM')]),
            'native-audit-validation.json':dict(checks={'test':True},byte_identical_rerun={'report':True}),
            'native-startup.json':dict(original_packages_unchanged=True,library_unchanged=True,
                initialization_returned=True,jni_onload_returned=True,game_startup_returned=False,
                first_game_frame=False,initializers_returned=1,tests_passed=1,gles_draw_calls=0,
                relocation_audit={'verified':1},import_bindings={'relocated_symbol_count':1},
                stack=['SECRET_MEMORY'],failure='SECRET_ASM'),
            'async-startup.json':dict(worker_summary_present=True,original_packages_unchanged=True,
                library_profile='renderer-bounds',compatibility_repair_window_bytes=12,
                first_game_frame=True,library_unchanged=True,native_render_returns=3,
                original_guest_callbacks_returned=2,original_draw_calls=3,tests=1,test_failures=0,
                push_failures=[dict(status=-1,error=2020,credential_created=False,token='SECRET_TOKEN')],
                audio=[dict(accepted_bytes=3840,write_calls=1,pcm='SECRET_PCM',format='SECRET_DEVICE')],
                async_runtime={'submitted':2,'completed':2,'private_state':'SECRET_STATE'},
                run='C:/SECRET_PRIVATE_PATH',captures=[dict(file='SECRET_FRAME.png',pixels='SECRET_PIXELS')],
                frame_review={'review_note':'SECRET_REVIEW_NOTE'},first_failure={'stack':'SECRET_MEMORY'}),
            'android-offline-push.json':dict(original_library_sha256=sample,reference_library_sha256='1'*64,
                source_avd_files_unchanged={'C:/SECRET_DISK_PATH':True},original_payload_files_unchanged={'SECRET_APK':True},
                runs=[dict(offline_before_after_verified=True,synchronous_returns=[0,0],
                    credential_callbacks=[dict(status=-1,error0=2020,jrtry=-1,jbckff=40000,token='SECRET_TOKEN')],
                    native_callback_return_count=1,other_request_callback_count=0,
                    credential_retry_times_ms=[20000],credential_alarm_requests=[{'private':'SECRET_TIME'}],
                    private_directory='C:/SECRET_PRIVATE_PATH',observation={'payload':'SECRET_OBSERVATION'})],
                platform={'serial':'SECRET_DEVICE'},network={'interfaces':'SECRET_NETWORK'},screenshot='SECRET_FRAME.png')}
        for relative in SUMMARY_SOURCES:
            p=root/relative
            p.parent.mkdir(parents=True,exist_ok=True)
            p.write_bytes(json_bytes(fixtures[p.name]))
        injected=['tools/portlab/accidental.dll','tools/portlab/accidental.ll','tools/portlab/accidental.apk',
                  'tools/portlab/unknown.py','tools/ghidra/generated.asm','tools/dynarmic_probe/unknown.json']
        for name in injected:
            (root/name).write_text('SECRET_INJECTED',encoding='utf-8')
        plan=make_plan(root)
        assert all(name not in plan for name in injected)
        summaries=b''.join(value for name,value in plan.items() if name.startswith('reports/'))
        assert b'SECRET_' not in summaries
        def only_counts_flags(value):
            if isinstance(value,dict):return all(only_counts_flags(item) for item in value.values())
            if isinstance(value,list):return all(only_counts_flags(item) for item in value)
            return type(value) in (int,bool)
        for name in ('async-startup.json','android-offline-push.json'):
            assert only_counts_flags(json.loads(plan['reports/'+name]))
        for name,key,value in [('async-startup.json','first_game_frame','SECRET_BOOLEAN'),
                              ('async-startup.json','tests',True)]:
            bad=dict(fixtures[name]);bad[key]=value
            try:project_summary(name,bad)
            except ValueError:pass
            else:raise AssertionError('Malformed projected count/boolean accepted')
        candidate=root/'build/candidate'
        export(root,candidate)
        assert verify_candidate(candidate)['status']=='passed'
        previous={p.relative_to(candidate).as_posix():p.read_bytes() for p in candidate.rglob('*') if p.is_file()}
        changed=root/SOURCE_FILES[0];changed.write_text('Changed authored source\n',encoding='utf-8')
        try:export(root,candidate)
        except ValueError:pass
        else:raise AssertionError('Existing candidate overwritten')
        assert previous=={p.relative_to(candidate).as_posix():p.read_bytes() for p in candidate.rglob('*') if p.is_file()}
        (candidate/'accidental.dll').write_bytes(b'MZ synthetic forbidden content')
        try:
            verify_candidate(candidate)
        except ValueError:
            rejected_extra=True
        else:
            rejected_extra=False
        assert rejected_extra
        (root/'tools/portlab/lift.py').write_bytes(b'\x7fELF synthetic binary in allowed path')
        try:
            make_plan(root)
        except ValueError:
            rejected_disguised=True
        else:
            rejected_disguised=False
        assert rejected_disguised
        return dict(status='passed',injected_files_excluded=len(injected),opaque_summary_fields_dropped=True,
                    additional_candidate_binary_rejected=True,binary_at_allowed_source_path_rejected=True,
                    candidate_manifest_verified=True,existing_candidate_preserved=True,
                    async_reference_counts_booleans_only=True,malformed_summary_types_rejected=True)


if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-root',type=Path,default=ROOT)
    parser.add_argument('--output',type=Path)
    parser.add_argument('--check',action='store_true',help='Validate source plan without exporting')
    parser.add_argument('--self-test',action='store_true',help='Run synthetic exclusion/integrity tests')
    parser.add_argument('--verify-candidate',type=Path)
    args=parser.parse_args()
    if args.self_test:
        result=self_test()
    elif args.verify_candidate:
        result=verify_candidate(args.verify_candidate)
    elif args.check:
        plan=make_plan(args.source_root)
        result=dict(status='passed',planned_files=len(plan),paths=sorted(plan))
    else:
        result=export(args.source_root,args.output or args.source_root/'build/portlab-open-source-candidate')
    print(json.dumps(result,ensure_ascii=False,indent=2))
