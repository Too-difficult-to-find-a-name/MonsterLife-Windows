# Monster Life for Windows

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
