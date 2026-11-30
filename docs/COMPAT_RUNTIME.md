# ARM Bionic / Windows 宿主集成测试

2026-11-30。本组测试执行的是自写 ARM fixture 调用 SDK19 **真实 ARM Bionic/libm**，再经 StrictDynarmic 与严格 syscall 适配访问隔离的 Windows 宿主环境。没有重写原游戏函数，也没有把 libc/math 调用替换成预置答案。

## 构建与运行

先运行 `tools/build_native_fixtures.py`，再运行：

```powershell
python tools/build_runtime_fixture.py
```

后者从本地固定版本 `unidbg-android-0.9.9.jar` 提取 SDK19 `libc.so` 和 `libm.so`，仅写入 `build/native-host-fixtures/platform/`，用项目固定的 Clang/LLD 编译 `native-host/fixtures/runtime.c`。提取的上游平台库不能随工具源码发布；自写 fixture 源码可与测试一起审阅。构建散列保存在 `build/native-host-fixtures/runtime-manifest.json`。

`CompatRuntimeTest` 被 Maven 正常测试阶段自动发现。依赖 `StrictAndroidEmulator`、`StrictDynarmicFactory` 和 `AndroidResolver(19)`，每个测试使用独立 guest 文件系统与 startup trace。线程测试有 20 秒 JUnit 超时；单独运行调查时还使用了 40 秒 Surefire fork 超时，避免失败线程无限等待。

## 五类验收

| 测试 | 实际执行和断言 |
| --- | --- |
| 内存和标准库 | 真实 `malloc/memset/memcpy/memcmp/free`，五个长度从 1 到 16384 字节；原 ARM 算校验值与 Java 独立期望比较。另执行 `calloc` 零初始化和 `realloc` 扩容后的旧内容保留。一个 malloc 调用经导入函数指针，覆盖额外符号重定位。 |
| 文件与 errno | 先写入 257 字节旧宿主文件；guest `open(O_RDWR|O_CREAT|O_TRUNC)` 写 13 字节，`lseek` 后读回并比较。宿主文件必须精确变成 13 字节。另一条不存在路径应得到真实 `ENOENT=2`。原 APK/OBB 不参与写入。 |
| 数学 / softfp | ARM libm 的 `sin/sqrt/pow`，五组 volatile 输入；组合结果与 `StrictMath` 参考值比较，容差为相对 1e-12（最小绝对 1e-12）。同时验证 ARM softfp double 输入和 R0/R1 返回。 |
| 线程、回调、join、互斥 | guest `pthread_create` 创建实际调度任务，执行自写 callback；循环 64 次真实 mutex lock/unlock 并累加到 192，`pthread_join` 取得 callback 返回指针 `0x10203040`，再销毁 mutex。不能仅凭 pthread_create 返回零通过。当前用例不证明竞争条件或完整 POSIX 调度一致性。 |
| guest 工作目录 | ARM Bionic `chdir/getcwd` 进入实际映射目录，规范化 `inside/..`，随后用相对路径写入并读回 13 字节文件。核验 `getcwd` 小缓冲区的 `ERANGE=34`，不存在目录的 `ENOENT=2`，文件作目录的 `ENOTDIR=20`，以及失败后 cwd 保持不变。 |

2026-11-30 17:27（Australia/Sydney）定向运行结果：**CompatRuntimeTest 5/5 通过，ElfRuntimeTest 4/4 通过，均无错误或失败**。这轮测试包括真实线程 callback/join、旧文件实际截断和新加入的 cwd 用例。证据见 Maven `build/native-host/surefire-reports/TEST-monsterlife.CompatRuntimeTest.xml`、`TEST-monsterlife.ElfRuntimeTest.xml`，系统调用位于 `logs/compat-runtime/*.jsonl`，运行日志为 `logs/compat-runtime-cwd-tests.log`。摘要保存在 `research/native/compat-runtime-tests.json`。在完整流程中应同时检查测试退出码与严格追踪的持久失败状态。

## 本轮实际发现的问题

1. **合法的仅 PLT 重定位 ELF 暴露了上游解析缺口。** 最初 fixture 只有 `.rel.plt`，LLD 没有输出 `DT_RELENT`。unidbg 0.9.9 的 JELF `ElfDynamicStructure` 默认使用 12 字节，并将它用于 `DT_JMPREL`；此 ELF32 ARM REL 条目实际为 8 字节，结果错误解析符号并报 `newPosition > limit`。现有其他 fixture 有 `DT_RELENT=8` 所以未触发。当前 runtime fixture 通过一个真实 malloc 函数指针额外测试普通符号重定位，并由 LLD 生成显式 `DT_RELENT`；这**没有修复通用解析器缺口**。后续加载器需单独增加无 DT_RELENT 的 PLT-only 回归，不能用当前成功涵盖该格式。
2. **线程第一次运行停在 `__ARM_NR_set_tls=0xf0005`。** 真实 libc `__init_tls` 需要这个入口。上游 syscall 实现会设置 guest `C13_C0_3` TLS 寄存器；严格白名单现已允许该真实实现。最初严格拒绝后发生 20 秒 join 超时，失败证据留在调查日志中。随后发现 `sigaltstack=186` 上游仅返回零；严格层现在明确返回 **`-ENOSYS=-38`**，并记录 `sigaltstack_unavailable`。最新 thread trace 实际包含该事件，Bionic 接受不可用结果后完成了 callback、64 次互斥操作和 join，测试通过。没有宣称 guest signal/备用信号栈已实现。
3. **文件回写正确不代表 O_TRUNC 正确。** 初次对空文件测试通过；增强为旧文件 257 字节后，发现只覆盖前 13 字节、文件长度仍为 257。此问题来自 writable `GameFiles`/`SimpleFileIO` 路径未执行实际截断。现通过宿主 `FileChannel.truncate(0)` 执行真实截断，保留增强测试并已通过；没有预先删除文件绕过测试。
4. **原游戏启动实际请求 guest chdir。** `GameFiles` 现在维护独立 guest cwd（初值 `/`），只允许实际存在的挂载目录及它们的命名空间祖先；不会改变 Windows 进程工作目录。`StrictSyscalls.addIOResolver` 自动绑定这张挂载表，处理 ARM syscall 12/183。`getcwd` 内核返回值是包含 NUL 的字节数；空间不足、空指针、超长路径等返回相应负 errno。相对 open 使用同一 cwd。上述常规路径和 ERANGE/ENOENT/ENOTDIR 已实测，未逐项覆盖所有非法指针或 POSIX 路径边界。

内存和数学两类在首次完整运行已通过；线程和增强文件用例曾明确失败，修复后均已通过。以上历史失败保留在记录中。

## 证据边界

这五类测试使用自写函数与合成数据，证明具体 libc/内存/文件/数学/线程机制的集成程度。它们不是原游戏函数级实验的重复，也不能直接证明 Monster Life 主线程、后台下载线程、Vox 音频线程和原存档行为已正确。线程用例没有覆盖高竞争、多核并行、取消、所有 TLS key 或 POSIX signal。所有未知 syscall 仍应明确停止并追踪。
