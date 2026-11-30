# Monster Life for Windows

Play Monster Life offline on Windows x64 using your own matching Android game files. This community preservation project runs the ARMv7 game logic through unidbg and Dynarmic, renders its graphics with ANGLE, and plays PCM audio through the Windows host.

## A note from the fans

We missed raising monsters on our little islands, so we made this free Windows player to help other fans return to theirs. This is a fan project we run for love of the game. Please respect the creators' work. Please don't sell copies of the game or use its files for unlawful purposes. If you hold rights to material published here and believe it infringes your rights, contact us through [GitHub Issues](https://github.com/Too-difficult-to-find-a-name/MonsterLife-Windows/issues). We'll review the report and take down infringing material. Enjoy your time back on the island!

我们一直记得在岛上养怪物的日子，做这个免费的 Windows 版，就是想让喜欢《Monster Life》的人还能回来玩。这是粉丝为爱发电的非盈利项目。请尊重原作者，请勿利用游戏文件牟利或用于违法用途。如有权利人认为本项目发布的内容侵权，请通过 [GitHub Issues](https://github.com/Too-difficult-to-find-a-name/MonsterLife-Windows/issues) 联系我们。我们会核实并下架侵权内容。欢迎回岛，希望大家玩得开心！

## What works

The desktop test build reaches the island, monster care, local saves and the original quest interface. The offline social mode has six named neighbors and thirty random keepers. Playtests visited all 36 ranches and found 21 monster species. The original game counted visits, likes, and care for a substituted water monster. Full campaign coverage and deployment on a clean Windows installation are still being tested.

Use the mouse to tap and drag, **Space** to shake, and **Esc** to go back. In Social, Fern has all seven monsters mentioned by name in the social quests. Choose **Visit Random**, then **Next** to visit additional keepers. Each keeper accepts one like. Wait until the matching quest is active if you want the vote to count.

## Download and play

[Download the Windows x64 player](https://github.com/Too-difficult-to-find-a-name/MonsterLife-Windows/releases/latest/download/MonsterLife-Windows-x64.exe) and double-click it. On first launch, select the folder containing your matching APK and OBB files. If the files are beside the EXE, it imports them automatically. The launcher fetches and verifies Java, the graphics runtime and its Java libraries once (about 445 MiB). Later starts work offline. Java, Maven, Python and the Android emulator do not need to be installed to play.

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
