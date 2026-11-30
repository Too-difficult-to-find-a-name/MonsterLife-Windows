# ARMv7 → Windows x64 转换工具调查与实测

调查日期：2026-11-30。目标是本项目固定哈希的 ARMv7 / ELF32 Android 原生库。下表区分上游文档说明与本项目运行结果；未运行的工具不能据此认定能移植 Monster Life。

## 候选比较

| 工具 | 与目标的关系 | 本项目状态与主要缺口 | 上游来源/许可入口 |
| --- | --- | --- | --- |
| **Miasm + LLVM** | ARM/Thumb 指令提升到自己的 IR，再由 LLVM 生成为宿主机器码；既有 JIT，也有 IR 导出示例。适合可控函数范围的静态转换和差分实验。 | 本轮主实验采用此路线，结果由实验报告记录。需要保留 guest 寄存器、32 位地址和内存语义；直接生成 C 或 LLVM 文件不等于完成整库转换。 | [项目](https://github.com/cea-sec/miasm)、[LLVM 导出示例](https://github.com/cea-sec/miasm/blob/master/example/expression/export_llvm.py)、[GPLv2](https://github.com/cea-sec/miasm/blob/master/LICENSE) |
| **Dynarmic A32** | 专门的 ARM 动态重编译器，文档列出 ARMv7A guest、x86-64 host 和 Windows；提供自定义内存、SVC、异常等回调。 | **本机 Windows x64 已通过 36/36 次差分测试**，涵盖四个真实导出函数和一个自写 fixture，详见下文。有一例两端均与现代 zlib 参考值不同，保留为语义问题。尚无完整 ELF 加载、JNI 或图形兼容层。 | [本次所用 unidbg 维护分支](https://github.com/zhkl0228/yuzu-dynarmic)、[Dynarmic 许可原文](https://github.com/zhkl0228/yuzu-dynarmic/blob/master/LICENSE.txt) |
| **Unicorn 2** | 基于 QEMU 的 CPU 执行框架，ARM32 与 Windows 支持明确；可控寄存器、内存及执行边界。它自身也使用 JIT。 | 本项目用作独立差分参考端。与 Dynarmic 或 Miasm 比较能发现实现差异；两个引擎一致仍不等于 ARM 实机和整个游戏的所有行为已证实。 | [项目、架构与宿主说明](https://github.com/unicorn-engine/unicorn)、[GPLv2 及组件许可](https://github.com/unicorn-engine/unicorn/blob/master/COPYING) |
| **QEMU TCG** | 成熟的多架构动态转换实现；ARM guest 可以由 x86-64 执行。 | 上游用户态支持页面列 Linux/BSD，不是现成的 Windows Android `.so` 宿主。复用 TCG 仍需要加载器与 Android API 层。本轮没有单独构建 QEMU TCG；Unicorn 参考端不能算作全套 qemu-user 的测试。 | [用户态边界](https://www.qemu.org/docs/master/user/main.html)、[许可](https://www.qemu.org/docs/master/about/license.html) |
| **rev.ng** | 以 QEMU 提升指令、LLVM 进行分析，公开架构列表包含 ARM，适合作为整库提升/控制流恢复的候选。 | 未运行。官方安装页要求 Linux x86-64；Windows 可用 WSL 做**分析宿主**，并不表示产出的游戏需要 WSL，也不证明可直接生成 Windows 可玩程序。 | [设计](https://docs.rev.ng/what-is-revng/)、[架构模型](https://docs.rev.ng/references/model/)、[安装](https://docs.rev.ng/user-manual/initial-setup/)、[整体 GPLv2 / 单文件 MIT 说明](https://github.com/revng/revng#license) |
| **Remill** | 成熟的 LLVM 指令提升库，但其 README 仍将 AArch32 支持列为进行中；AArch64 支持不能代替 ARMv7 支持。 | 未运行。本目标不宜先假设 ARM32 全指令集、浮点或混合 ARM/Thumb 已覆盖。需要以固定版本的具体指令测试再评估。Windows 支持也标为实验性。 | [项目与支持状态、Apache-2.0](https://github.com/lifting-bits/remill) |
| **McSema** | 基于 Remill 的二进制提升工具。 | 未运行。仓库已归档，主线列举的 32 位架构不含 ARM32，且受支持的 CFG 前端依赖 IDA Pro。不能作为本目标现成、全开源、ARMv7 一键重编译方案。 | [归档状态、架构、前端与 AGPL-3.0](https://github.com/lifting-bits/mcsema) |
| **FEX / Box64 / Box86** | 主要解决 **x86/x64 guest → ARM 等 host**，方向与当前 ARM guest → Windows x64 host 相反。 | 未运行；根据其公开输入架构，不作为本轮转换后端。可参考其库调用桥接思想，但不应为本项目反向改造整套翻译器。 | [FEX](https://github.com/FEX-Emu/FEX)、[Box64](https://github.com/ptitSeb/box64)、[Box86](https://github.com/ptitSeb/box86) |

上游能力和许可证入口是文档事实；适配成本、候选优先级是项目工程判断。选定依赖发布前仍需按具体固定版本保留各自许可和依赖通知，不能把整个工具链统一标成宽松许可证。

## Miasm 版本与安装陷阱

主实验固定 Miasm 提交 `df358f7dabf63c4b8739c5d610579deb5f6c907a`。本地该提交的 `pyproject.toml` 才是依赖依据，LLVM extra 为 `llvmlite==0.50.0`；搜索缓存中的 `0.44.0` 已过时，不用于复现命令。

其已有 [`LLVMContext_IRCompilation` 和 `LLVMFunction_IRCompilation`](https://github.com/cea-sec/miasm/blob/master/example/expression/export_llvm.py) 可复用，不需要自己实现 ARM 指令语义。使用完整 Miasm jitter 时还有本地扩展编译要求：Windows 64 位路径要求能处理 128 位类型的 Clang；普通安装在原生扩展编译失败时可能继续完成，不能把 `pip` 返回成功当成 JIT 可用。需要原生 jitter 时应使用 `MIASM_REQUIRE_JIT=1` 并实际执行测试。[构建实现](https://github.com/cea-sec/miasm/blob/master/setup.py)

## Dynarmic 的实际 Windows 差分结果

本项目直接调用 unidbg 提供的 Dynarmic A32 JNI 后端，不启动 Android，也不调用完整 unidbg Android 模拟环境。上游 [`Dynarmic` API](https://github.com/zhkl0228/unidbg/blob/5d875ee0c6d4250664a2a01705cf94e76c4c3951/backend/dynarmic/src/main/java/com/github/unidbg/arm/backend/dynarmic/Dynarmic.java) 与 [Windows 构建说明](https://github.com/zhkl0228/unidbg/blob/5d875ee0c6d4250664a2a01705cf94e76c4c3951/backend/dynarmic/README.md)提供了入口。

固定输入与工具身份：

- unidbg 提交：`5d875ee0c6d4250664a2a01705cf94e76c4c3951`。
- `dynarmic.dll`：14,992,578 字节；SHA-256 `287b85a46596416be44fe749db00fe95a77aa5728099c8e416c0f21cf606c13a`。PE machine `0x8664`、optional header `0x20b`，为 x64 PE32+。下面的复现脚本会校验哈希。
- 原始 `libMonsterLife.so`：SHA-256 `c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297`。
- 原始函数字节从本机该库按 ELF 符号现场提取；没有把函数实现写进公开脚本。所有提取字节和 Java `.class` 写入 `build/dynarmic-probe/`。
- DLL 是从上游固定提交获取的发布文件，本轮没有本地重建该 DLL，不能宣称已验证源码到二进制的可重现构建。

| 函数/fixture | 用例 | 差分结果 |
| --- | --- | --- |
| 原始 `MonsterInstance::GetXp` | 字段为 0、42、`0xffffffff` 的合成对象 | 3/3 |
| 原始 `lh_strhash` | 空指针、空字符串、单字符、普通字符串、高位字节、128 字节循环输入 | 6/6 |
| 自写数组求和 ARM fixture | 空数组、单项、多项、32 位加法溢出；覆盖条件执行、回跳、内存读取 | 4/4 |
| 原始 `MonsterInstance::IsInCombatCooldown` | 正负零、正负一、正负最小非正规数、正负最大有限值、正负无穷、正负 quiet NaN / signaling NaN | 14/14 |
| 原始 `adler32_combine` | 4 组正常校验和拼接参数（包括空串）和 5 组整数寄存器边界 | 9/9；空串例存在另列的参考库语义差异 |

每例由 Unicorn 2.1.4 独立执行同一 ARM 字节，再由 Dynarmic 的 Windows x64 JIT 执行。比较 R0 和完整测试数据缓冲区，36 例全部一致。Java 回调只允许返回哨兵，任何解释器回退、意外异常或未映射访问都会失败；该测试未启用 Unicorn 作为 Dynarmic fallback。每个子进程有 20 秒外部超时。

Unicorn 端设置 CPACR 的 CP10/CP11 完全访问、`FPEXC=0x40000000`、`FPSCR=0`，以启用 VFP；没有修改原函数指令。冷却判断按原样从对象偏移 `0x180` 读取单精度数：正值（包括正非正规数和正无穷）返回 1，负值、正负零、上述 NaN 输入返回 0。该结果只覆盖默认浮点环境下的返回值，未核对 signaling NaN 对 FPSCR 异常状态的影响。

**保留的语义差异：** 用现代 Python zlib 计算空串校验和后，向原 `adler32_combine` 传入 `(R0,R1,R2)=(1,1,0)`，Unicorn 和 Dynarmic 都返回 `0xfff10001`，而现代 zlib 对拼接空串的参考结果为 `1`。另外三组正常拼接参考值一致。报告同时保存 `differential_passed` 与 `reference_matches`：前者 36/36，参考检查中 case 27 不一致。没有把参考期望值改成观测结果，也没有修改游戏逻辑。这可能涉及旧版本算法、特殊输入约定或尚未完整确认的函数调用合同；目前不能仅凭函数名断言现代 zlib 是本函数所有输入的规范，更不能把两引擎一致当成参考语义问题已解决。

没有比较所有通用/浮点寄存器、CPSR/FPSCR、异常状态，也没有验证其他舍入模式、多线程、独占访问、原游戏堆布局、完整 ELF 初始化、JNI、GLES 或音频。测试耗时包含 Java 启动，不作为运行性能基准。此结果证明该固定 Dynarmic DLL 能在本机执行所选 ARM32 函数，不能扩张为整个游戏已兼容。

复现：

```powershell
python tools/dynarmic_probe/setup.py
runtime/portlab-venv/Scripts/python.exe tools/dynarmic_probe/run_probe.py --java-bin './runtime\toolchains\ghidra\jdk-21.0.13.1+2\bin'
```

第一条下载/验证 6 个固定文件，不改变全局 Java 或系统环境。第二条需要安装了 Unicorn 的 Python 和 JDK，编译自写 Java harness，验证 DLL 的 x64 头，再运行差分测试。

[结构化运行结果](../research/native/dynarmic-probe.json) · [下载与哈希固定脚本](../tools/dynarmic_probe/setup.py) · [差分驱动](../tools/dynarmic_probe/run_probe.py) · [Java harness](../tools/dynarmic_probe/DynarmicProbe.java)

## 路线判断与下一道验收

**可据运行结果选择的近期路线是“复用现成指令转换器 + 自写、可测试的平台适配层”。** Dynarmic 已通过有限的 ARM32/Windows x64 差分，足以保留为动态转换后端；Miasm/LLVM 的静态实验承担可检查的中间表示和 x64 产物验证。两条路线应共享同一函数选择、输入布局和差分用例，后续再按支持覆盖、正确性与性能取舍。

本轮静态实验报告 Miasm 对 `adler32_combine` 的 UXTAH 指令、冷却函数的 VFP 指令存在解码障碍；上述 Dynarmic 实测能执行这两个原函数并与 Unicorn 对照一致。因此当前证据支持保留动态后端处理这类静态转换未覆盖的函数，而不是为它们手写替代游戏逻辑。跨后端调用、统一内存和状态迁移仍待单独验证，不能据此声称混合宿主已实现。

没有依据现在就宣称整库静态转换可行，也没有依据淘汰它。完整混合宿主需要真实的 ELF 加载/重定位、跨 ARM/host 回调、内存与线程模型，以及 Windows 图形/音频/JNI 适配。下一道有意义的门槛是跨函数调用和数据写入的游戏逻辑片段，而不是给每个导入函数返回零或生成空壳 EXE。

另记录一个尚未评估的整合项目：[Lunaria](https://github.com/yui0/lunaria) 及其 [2026.11.24 发布页](https://github.com/yui0/lunaria/releases/tag/2026.11.24)声称用 Dynarmic 执行 ARM32/AArch64 APK、解释 Java 并转接 GLES，提供 Windows 构建。本轮没有下载或执行它，没有核实其对 Monster Life 的覆盖、成熟度或发布依赖，不作为技术路线的成功证据。
