# Ghidra Headless 后端修复与实测

2026-11-30，Windows x64。现有项目及原始 APK/OBB 保持不变。

## 已确认的原故障

上次 REA `batch_decompile` 返回 `provider_unavailable`：没有配置 Ghidra/Java，且该版本 REA 的 Windows Ghidra 适配器明确只接受受限目标，不接受本作 ARM ELF。其余 Hopper、IDA、Kuna 也没有可用后端。这不等于官方 Ghidra 本身不支持 ARM ELF。

本次采用**独立官方 Ghidra Headless CLI**，没有修改 REA 注册、Codex 设置或系统级环境变量。CLI 已实际导入同一 ELF，并完成选定函数的反汇编和反编译。先前的“反编译后端不可用”已在这条 CLI 路线上解决；REA MCP 适配器本身未被修补。

## 固定工具链

工具保存在已忽略的 `runtime/toolchains/ghidra/`，使用官方发布页/API 给出的 SHA-256 核验 ZIP 后解压。

| 工具 | 版本 / SHA-256 |
| --- | --- |
| Ghidra | 12.2 PUBLIC，20261016；`2c2cd776db3c1f6a097ba418922378ac3649cadd5e844a6f5f088ae628a7be67` |
| Temurin JDK | 25.0.5.1+2 Windows x64；`849d380ab0a64d9098e7d3a2de28beb73841c3b255c8284f019ccd8748c5eb5b` |

Ghidra 12.2 的本地 `Ghidra/application.properties` 明确要求 Java 25。最初下载的 JDK 21 不能满足该版本，已补装上述 JDK 25。JDK 21 保留供其他实验使用，并非本脚本依赖。

来源：[Ghidra 12.2 官方发布](https://github.com/NationalSecurityAgency/ghidra/releases/tag/Ghidra_12.2_build)、[Ghidra 入门文档](https://github.com/NationalSecurityAgency/ghidra/blob/Ghidra_12.2_build/GhidraDocs/GettingStarted.md)、[Temurin JDK 25 官方发布](https://github.com/adoptium/temurin25-binaries/releases/tag/jdk-25.0.5.1%2B2)。

## 重复运行

在项目根目录的 PowerShell 中运行：

```powershell
.\scripts\ghidra-setup.ps1
.\scripts\ghidra-analyze.ps1
```

安装脚本固定下载版本及散列，已有 ZIP 会重新校验。分析脚本固定原始库散列，临时设置当前进程的 Java 路径并在结束后恢复。前后均核验原始库没有变化。每次生成独立的私有运行目录，避免覆盖之前的结果。

分析参数使用 `-processor ARM:LE:32:v7 -noanalysis`。ELF 导入器恢复符号后，自己编写的 Java 脚本按 `tools/ghidra/selectors.txt` 逐项定位、反汇编、修复函数体边界并调用官方反编译器。每函数反编译上限为 30 秒，不运行全库自动分析。

Ghidra 导入映像基址为 `0x10000`，因此报告地址较原 ELF 符号值增加 `0x10000`。例如整数 Clamp 的 ELF 地址为 `0x756d44`，该 Ghidra 工程地址为 `0x766d44`。脚本在 manifest 中保留 `image_base`，不能把二者混用。

## 运行结果

最终验证目录：`runtime/toolchains/ghidra/analysis/20261130-163345-881/selected/`。`manifest.json` 记录输入 SHA-256、ARMv7 语言、映像基址、函数地址、函数体范围、指令数及反编译状态。所有 8 项 `completed=true` 且没有反编译错误消息。

| 选定函数 | 指令数 | 实际观察与用途 |
| --- | ---: | --- |
| MonsterInstance::GetXp | 2 | 对象内存读取，可做最小基线 |
| MonsterInstance::IsInCombatCooldown | 6 | 浮点比较与对象内存读取，需测试 NaN、正负零等边界 |
| MonsterInstance::IsReadyToEnergize | 13 | 包含其他原函数调用，不是无依赖纯函数；暂不作为首个孤立转换用例 |
| MyMath::Clamp(int,int,int&) | 10 | 条件执行、整数比较、内存写入、布尔返回，适合差分实验 |
| MyMath::Clamp(float,float,float&) | 14 | 浮点比较与内存写入，适合浮点语义实验 |
| Curl_hash_str | 16 | 字节循环，末尾调用 `__aeabi_uidivmod`；应先补原函数依赖或换无依赖目标 |
| lh_strhash | 24 | 字节循环、条件、栈访问、乘法与旋转；适合不依赖系统 API 的循环实验 |
| adler32_combine | 41 | 算术与条件；还需检查实际调用目标才能纳入闭合执行集 |

首轮只修复反汇编未修复 ELF 导入器生成的单地址函数体，造成指令清单只含第一条指令，虽然反编译器仍沿控制流生成了伪代码。最终脚本使用 `CreateFunctionCmd.fixupFunctionBody` 修复了该问题，并重新运行；上表来自修复后的结果。第一轮默认选择 ARMv8 语言，最终重跑显式选择 ARMv7，与样本架构一致。

这里的成功是“分析后端完成这些函数的反编译”，不代表伪代码准确等于源码、可直接编译、已转换成 x64 或完整游戏可运行。原始 ELF 的外部库仍未加载；导入日志显示 327 个外部函数符号未解析。差分执行结果应另见移植实验报告。

## 公开与私有产物

可公开候选：`scripts/ghidra-setup.ps1`、`scripts/ghidra-analyze.ps1`、`tools/ghidra/ExportSelectedFunctions.java`、仅含符号选择器的文本及本文。它们是流程工具，不包含原游戏函数字节或恢复出的游戏实现。

不公开：原始程序/资源、Ghidra 工程数据库、`.pseudo.c`、`.asm.txt`、包含完整恢复内容的分析输出。所有这些生成物位于现有 `.gitignore` 覆盖的 `runtime/`。没有创建或发布 GitHub 仓库。
