# 原生 ELF 加载、初始化与 ABI 运行证据

## 实现和边界

`native-host/` 使用固定版本 **unidbg 0.9.9** 的 ELF32 ARM loader、Android API 19 Bionic 运行库和 ARM 调用设施，将 ARMv7 游戏库交给 Windows x64 Dynarmic 后端执行。没有重新制作引擎，也没有逐函数翻写游戏逻辑。此处 Android API 19 指提供用户态依赖库的 resolver，不是启动 Android 虚拟机或 Android 19 系统。

`StrictDynarmicFactory` 使用 `DynarmicFactory(false)`，禁止后端初始化失败后退回 Unicorn。Unicorn JAR 仍在上游依赖树中提供 API 常量，这不代表执行退回该后端。运行结果必须记录实际 backend 类并检查包含 Dynarmic。

Maven 使用项目本地仓库，Java 源码目标 17，本机 JDK 为 25。固定依赖及实际下载 JAR 的 SHA-256 见 [运行时收据](../research/native/native-host-runtime.json)。Maven 包中的 Windows Dynarmic DLL SHA-256 为 `287b85a46596416be44fe749db00fe95a77aa5728099c8e416c0f21cf606c13a`，与此前使用的原生 DLL 一致。源码核查以 `runtime/toolchains/unidbg-0.9.9-sources/` 中相应版本的 source JAR 内容为准；临时 master checkout 版本不同，不能替代运行版本证据。

ELF 的 PT_LOAD 映射、BSS 清零、ARM REL 重定位、依赖解析和初始化调度复用上游 loader。项目新增独立重定位审计、严格宿主接口、返回地址验证和测试，而不是再次实现整个动态链接器。兼容层仍须逐项验证；上游库已经存在不等于其 Android 语义全部准确。当前 syscall allowlist 拒绝未审计或上游假成功路径。

## 可重复运行

在项目根目录执行：

```powershell
./scripts/run-native-host.ps1 -BuildOnly
./scripts/run-native-host.ps1 -Stage load
./scripts/run-native-host.ps1 -Stage jni
./scripts/run-native-host.ps1 -Stage game -TimeoutSeconds 120
```

脚本在本地生成自有 ARM fixtures、构建 Java 并运行自动化测试。游戏运行放在独立 Java 子进程，日志位于唯一的 `logs/native-host/<时间>/`。原始 APK、OBB、游戏 SO、恢复代码和运行日志留在私有忽略目录，公开代码不包含原游戏函数体。输入游戏 SO 在运行前后检查 SHA-256；文件系统将原 OBB 挂为只读，写入目录为 `runtime/native-host/fs/game-data/`。

当前原游戏输入为 `original/agmod/analysis/libMonsterLife.installed-original.so`，SHA-256 为 `c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297`。它的 ELF SONAME 是 **libAndroid.so**，因此日志中的同名模块是游戏库，不能误认为 Android 系统库。

## 已运行的加载结果

`logs/native-host/20261130-171540-723/summary.json` 记录了完整加载和初始化证据。该次后续游戏入口仍阻塞，下面只陈述已完成的阶段：

| 检查 | 实际结果 |
|---|---:|
| 原游戏初始化函数 | 674 / 674 返回 |
| libc 初始化函数 | 6 / 6 返回 |
| 其他依赖初始化函数 | 0 |
| 总初始化函数 | 680 / 680 返回 |
| 原游戏未解析导入 | 0 |
| JNI_OnLoad | 已返回 |
| 原游戏输入 hash | 前后相同 |

加载模块为游戏 `libAndroid.so`、`libc.so`、`libm.so`、`libdl.so`、`libstdc++.so`、`liblog.so`，以及转发至真实 Windows ANGLE 的虚拟 `libGLESv2.so`。虚拟模块的符号存在不代表每个接口都已实现：不支持的 GL 扩展会明确失败。详细图形边界见 [GRAPHICS_HOST.md](GRAPHICS_HOST.md)，实际 JNI 顺序和现有阻塞见 [JNI_STARTUP.md](JNI_STARTUP.md)。

`RelocationAudit` 独立解析原 ELF 的 PT_LOAD、动态符号和 REL 项，在 loader 完成映射之后、任何初始化函数之前，按 ARM ELF 公式计算期望值并逐项读取 guest 内存核对：

| ARM 类型 | 验证条目 |
|---|---:|
| R_ARM_ABS32 (2) | 10 |
| R_ARM_GLOB_DAT (21) | 16 |
| R_ARM_JUMP_SLOT (22) | 327 |
| R_ARM_RELATIVE (23) | 49,611 |
| 合计 | **49,964** |

审计只声称覆盖此 ELF 实际出现的上述重定位；它不是完整的通用或恶意 ELF 验证器，也没有验证未出现的 ARM 重定位种类。段权限检查证明 loader 记录了 RX/RW 映射，尚未证明 Dynarmic 对每种 guest 访问强制执行这些权限。

加载器还在每次运行私有目录写入 `import-bindings.json`：列出全部 undefined 动态符号、已有 `compat-api.json` 中的模块分类、解析到的 provider 和地址、经过实际内存核对的重定位种类/条数。没有重定位证据的符号单独标记。**绑定完成不表示接口被调用，更不表示实现已经完全兼容**；调用覆盖率需要独立追踪。

## 必须防止的假成功

早期 `20261130-170917-950` 运行暴露上游在执行异常后仍调用初始化 post-listener 的行为：单凭回调数量会得到错误的“680 返回”。该次结果无效，不能用作成功证据。

现在 `StrictDynarmicBackend32` 会锁存首个错误；初始化、JNI 和游戏调用返回后先检查锁存错误，再检查 ARM PC 是否确实抵达本版本 Dynarmic 的返回 SVC 地址（`getReturnAddress()+4`）。只有通过这些门槛才登记 returned。完整初始化还逐模块比较事先记录的初始化数量与真实返回数量。未知接口不会通过返回 0 消除错误。

NR 220 `madvise(MADV_MERGEABLE)` 在本机没有 KSM 实现，返回真实 `-EINVAL` 并追踪；原分配器自行处理这个非必需提示。`PR_SET_VMA_ANON_NAME` 保存实际映射命名元数据并验证参数。两项均没有伪装成未知关键功能的成功结果。

## 自动化 ELF / ABI 测试

`ElfRuntimeTest` 使用 `native-host/fixtures/` 中自写 C 源码和项目本地 Clang/LLD 交叉编译出的两个 ARM 共享库；不使用原游戏函数的手工翻写替身。已通过：

- 多库 DT_NEEDED 解析、依赖初始化先于主库初始化，计算结果为 42。
- BSS 为零、数据指针重定位的读回结果为 7。
- 六个 32 位参数经 r0–r3 与 guest 栈进入 Host SVC，结果为 121。
- AAPCS 偶数寄存器槽对齐的 uint64 参数及 r0/r1 返回。
- softfp ABI 的 double 和 float 参数、double 返回，结果为 3.75。
- guest 栈 8 字节对齐，以及 ELF 段记录中存在可执行和可写区域。
- 原包只读挂载拒绝写入、路径穿越；不存在的文件返回 ENOENT。
- 非 ELF 输入被独立审计器拒绝。
- guest 未映射读取必须导致失败，不能成为成功返回。

本轮最终统一构建的 20 项 JUnit 测试通过（ELF/ABI 4、兼容运行库 5、JNI 8、严格 trace 3）；可核验摘要见 [elf-runtime-tests.json](../research/native/elf-runtime-tests.json) 与 [最新原生启动结果](../research/native/native-startup.json)。图形专项验证另见图形文档。测试收据记录的是该次实际报告，后续新增测试需要重新生成收据。

测试曾发现依赖 fixture 的常量初始化被编译器完全消除，因此原期望的两个 constructor 只执行一个；将自有 fixture 改成读取 volatile seed 后生成真实 DT_INIT_ARRAY，再验证两个初始化的执行顺序。这是修正测试输入，没有修改游戏库或降低断言。

## 内存故障与进程隔离限制

故障探针执行自写 ARM `LDR r0,[r0]; BX lr`，读取未映射地址 `0x40000000`。严格 backend 先记录 `guest_memory` 异常、PC/LR/SP 和寄存器，之后此版本上游 native wrapper 仍会在 `MemoryRead32` 中 abort，Windows 子进程退出码为 **3**。当前不能声称能在同一 JVM 内恢复该故障。

因此故障探针必须在独立子进程执行。父 JUnit 检查非零退出码、故障地址及写出的 callback trace；实际游戏也在独立 Java worker 运行。证据为 `logs/native-host-fixtures/memory-fault.jsonl`、`memory-fault-child.log`、`memory-fault-result.json`。这些记录用于确认错误可见和进程边界有效，不等同于 Windows 安全沙箱。后续需要修补原生 callback 的错误传播，才能获得可恢复的 guest fault。

## 尚未证明的部分

完整 ELF 初始化和 JNI_OnLoad 已有运行证据；仍不能由此推断游戏主循环、存档、音频、完整多线程、全部 JNI 或第一帧成功。宿主绘制测试图案也不算原游戏第一帧。当前运行结果保留 `first_game_frame=false`，后续应以原入口的 draw 调用和可核验画面为准。堆栈日志中的候选返回地址来自有界栈字扫描，不是完整 unwind 后的调用栈。

路线继续使用成熟 Dynarmic 用户态执行和真实 Windows 接口适配；静态重编译保留为辅助验证。上述加载、重定位与 ABI 实验证明这条路线已越过独立函数阶段，但并不把兼容层剩余工作隐藏为已完成。
