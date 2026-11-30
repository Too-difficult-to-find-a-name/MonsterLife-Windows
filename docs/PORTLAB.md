# 可重复的 ARM → Windows x64 实验流程

2026-11-30。本轮在现有项目上新增工具链和测试，没有替换 Android 可玩环境、资源查看器或原始 APK/OBB。

## 已运行的结果

| 阶段 | 实际结果 | 证据 |
| --- | --- | --- |
| Ghidra Headless | 官方 Ghidra 12.2 / JDK 25 成功导入 ARM ELF，选定 8 个函数反编译成功 | [后端记录](GHIDRA_BACKEND.md)，私有伪代码留在 runtime 下 |
| 包与 ABI 审计 | 3 包、4,727 个条目，全部 4,229 个文件检查 ELF 魔数，发现 1 个 ARMv7-A ELF32 | [ABI 清单](NATIVE_ABI_COMPAT.md) |
| 静态转换 | 4 个真实导出函数自动提升、生成 LLVM、生成 COFF 并链接成 Windows x64 DLL；651/651 差分通过 | [测试摘要](../research/native/recompilation-differential.json) |
| 动态转换 | Windows x64 Dynarmic A32 与 Unicorn 36/36 差分一致，禁止解释器 fallback | [动态测试](../research/native/dynarmic-probe.json) |
| 宿主 API 清单 | 全部 332 个外部导入分类，另列 JNI 边界，均标记尚未实现 | [接口清单](../research/native/compat-api.csv) |

这些结果证明限定函数可在 Windows x64 执行原有逻辑，**没有证明整个游戏已经可用**。反编译伪代码没有参与静态代码生成，也没有将原函数逐个手写成 C/C++。

## 一次运行

前提：Windows x64、Python 3.11+（引导脚本）、uv、Git、Windows 自带 tar、联网下载官方工具。实验环境固定 Python 3.12；依赖放在 runtime，生成代码放在 build。原始游戏文件需要由使用者在本地提供，本项目发布候选不附带它们。

在项目根目录执行：

```powershell
.\scripts\setup-portlab.ps1 -IncludeGhidra
.\scripts\test-portlab.ps1 -Cases 128 -IncludeGhidra
```

第二条命令依次核验 APK 中原生库、审计 ABI/API、核对审计一致性、执行工具边界负例、生成并测试 x64 DLL、运行 Dynarmic 差分、调用 Ghidra、再次核验原包。已知不支持的静态目标单列记录，四个已通过的静态基线必须全部通过；任一基线回归、worker 崩溃或超时都会让检查失败。

用户提供的文件放在 `original/agmod/payload/`，文件名与 SHA-256 见 `tools/audit_native_compat.py`。引导只从指定 APK 提取那个已核验的原生成员，绝不覆盖不匹配的现有库。APK 和 OBB 保持只读。若换版本，应先建立新身份和测试清单，不能删去散列校验后假定结果通用。

## 静态路径

`tools/portlab/lift.py` 使用固定提交的 Miasm ARM 解码与指令语义，再使用其 LLVM 导出器；本项目新增的是寄存器存储、受限 guest 地址空间、执行预算及函数调用外壳。LLVM AOT 生成 COFF，LLD 生成 PE32+ AMD64 DLL；执行时不需要 Android、ARM 执行器或 Python 解释函数指令。Python 负责装载 DLL 和测试驱动。

生成物包含恢复的原程序逻辑，全部位于忽略目录 `build/portlab/`，**不得发布**。工具强制拒绝向该目录或 runtime 之外写入生成代码。

| 函数 | 覆盖面 | 标准运行用例 |
| --- | --- | ---: |
| 整数 MyMath::Clamp | 有符号比较、条件执行、读写内存、布尔返回；包括反向上下界，直接对照原行为 | 253 |
| lh_strhash | 空指针/空串分支、循环、栈、字节读取、旋转、乘法；包含高位字节和 4096 字节长串 | 134 |
| MonsterInstance::IncreaseEvolutionLevelOnNextUpdate | 真实对象字段写入；对象其余字节随机化 | 132 |
| MonsterInstance::GetXp | 真实对象字段读取；含 32 位边界值 | 132 |

每例将同一函数字节和合成输入交给 Unicorn，再执行已生成的 Windows DLL。对照固定的 R0–R12、SP、LR、NZCV、完整 64 KiB guest 内存和返回目标，不只核对 R0。固定随机种子为 20261130。地址越界、零执行预算、寄存器差异和内存差异均有负例检查。每个函数在独立子进程中运行，原 ARM 与静态代码都有执行预算；结果绑定输入函数和 DLL 散列，拒绝读取上轮遗留成功报告。

验证范围是当前 Windows 主机上的项目本地工具链；尚未在全新 Windows 安装上验证引导流程。测试过程中未启动 Android 来宾来执行这些函数。DLL 的 PE32+ AMD64 标识和空导入/延迟导入表另行核验。

## 明确保留的失败

- `adler32_combine`：Miasm 在 ELF `0xcc04f0` 的 UXTAH 指令处不能完整解码，拒绝继续生成。
- `IsInCombatCooldown`：Miasm 将相关 VFP 指令解为未支持的协处理器操作，提升失败。
- 浮点 `MyMath::Clamp`：协处理器寄存器语义不受当前路径支持，提升失败。
- `Curl_hash_str`：末尾调用外部除法辅助函数，本阶段有意拒绝跨函数/外部调用；条件 BL/SVC 同样拒绝。
- 最初 LLVM 使用 `jitdefault` 生成了 ELF 对象，LLD 拒绝链接。改为显式 AOT `codemodel='small'` 后得到 COFF，再通过 PE x64 运行验证。这是工具配置修复，不是修改游戏逻辑。

没有把不支持的指令改写成猜测结果。失败与成功保存在同一报告。

## 动态路径及交叉检查

`tools/dynarmic_probe/` 调用固定上游版本的 Dynarmic A32 Windows DLL，通过小型 Java JNI 测试壳驱动，未启动 Android。36 例覆盖四个真实函数以及一个自写数组循环 fixture。除 getter/字符串循环外，新增原游戏冷却判断的 14 个浮点边界和 Adler 合并的 9 例；静态路径当前未支持的 VFP、UXTAH 在此后端有执行证据。

动态测试比较 R0 与完整测试数据区；它没有覆盖静态测试的全部寄存器/堆栈比较范围，也未比较 FPSCR 异常标志及所有舍入模式。Unicorn 与另一个实现一致仍不能替代真实 ARM 设备上所有行为验证。

保留的语义疑点：原 `adler32_combine(1,1,0)` 在两执行器均为 `0xfff10001`，现代 Python zlib 参考值为 `1`。引擎差分一致与现代参考实现不一致分别记录；没有修改原函数或抹去这个失败。

## 可复查产物与限制

- `runtime/toolchains/portlab-toolchain.json`：Python、Miasm 提交、llvmlite、LLVM/LLD 下载身份。
- `build/portlab/<函数>/`：私有 LLVM IR、x64 汇编、COFF、DLL、构建与差分详情。使用 `/Brepro`，可比较重复构建的对象/DLL散列。
- `research/native/recompilation-differential.json`：不含原代码字节的摘要。
- `research/native/dynarmic-probe.json`：动态输入/输出和局限。
- `logs/portlab-pipeline.log`：本轮端到端流程日志。

未完成：完整 ELF 装载与初始化、全部重定位实际应用、跨函数调用、间接调用和异常、JNI 对象模型、线程/TLS、图形、声音、真实存档、跨 AOT/DBT 状态迁移、完整场景帧和性能。静态 DLL 使用全局 IRDst，仅按单线程串行测试，不承诺线程安全。当前合成 guest 内存不是完整进程地址空间。

[路线决定](PORT_DECISION.md) · [工具调研](TRANSLATOR_SURVEY.md) · [开源边界](OPEN_SOURCE_BOUNDARY.md)
