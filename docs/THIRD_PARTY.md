# Third-party components

The Java build resolves its pinned dependency versions through Maven. See [the Maven project](../native-host/pom.xml) for direct coordinates and run `mvn -f native-host/pom.xml dependency:tree` for transitive dependencies. This source distribution includes the project's host, adapters and authored test fixtures. Dependencies retain their own licenses.

| Component | Use | Upstream notices |
| --- | --- | --- |
| unidbg and its Dynarmic backend | ARM execution, ELF loader and Android support | [unidbg](https://github.com/zhkl0228/unidbg), [unidbg Dynarmic backend](https://github.com/zhkl0228/unidbg/tree/master/backend/dynarmic) |
| JNA | Java bindings for native calls | [JNA licensing](https://github.com/java-native-access/jna/blob/master/LICENSE) |
| ANGLE | EGL and OpenGL ES through Direct3D | [ANGLE license](https://chromium.googlesource.com/angle/angle/+/HEAD/LICENSE) |
| Gson, SLF4J and JUnit | JSON, logging and tests | [Gson](https://github.com/google/gson), [SLF4J](https://www.slf4j.org/license.html), [JUnit](https://github.com/junit-team/junit-framework) |
| OpenJDK, Maven and LLVM | Java runtime, build management and ARM fixture compilation | [Temurin](https://adoptium.net/), [Maven](https://maven.apache.org/), [LLVM license](https://llvm.org/LICENSE.txt) |
| Ghidra, Miasm, Capstone and Unicorn | Analysis and differential verification tools | [Ghidra](https://github.com/NationalSecurityAgency/ghidra), [Miasm](https://github.com/cea-sec/miasm), [Capstone](https://github.com/capstone-engine/capstone), [Unicorn](https://github.com/unicorn-engine/unicorn) |

The Android SDK package used for the tested ANGLE DLLs is installed separately under its own terms. Game packages, monster models, textures, sounds, user saves and derived game libraries stay on the player's machine. The project license covers original project contributions only.
