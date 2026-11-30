# 原生库启动阶段：Dynarmic / Windows x64

**后续阶段已推进：** 原版异步断网失败回调已执行，Windows ANGLE 已实际输出并保存原版 Gameloft 启动画面。最新结果见 [异步运行阶段](ASYNC_RUNTIME.md) 和 [async-startup.json](../research/native/async-startup.json)。下文保留上一阶段 `173210-251` 的结果与当时阻塞，不代表最新状态。

本阶段沿用已有工程，复用 unidbg 0.9.9 的 ELF32 ARM 加载、Bionic 与 JNI 基础设施，以 Dynarmic A32 在 Windows x64 上执行原库。没有重写 Glitch 或游戏逻辑，没有把反编译伪代码当作源码。宿主目前是 Java/JNA 加本机 Dynarmic、ANGLE DLL 的研究程序，**尚不是可发布、可游玩的独立 Windows 游戏**；运行不启动 Android 虚拟机。

## 已观察到的里程碑

- 原始提取库 SHA-256 固定为 `c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297`；未使用此前 Android 运行环境的二进制兼容补丁。
- ELF 段映射、依赖解析完成；独立核对全部 **49,964** 项重定位的 guest 内存结果：49,611 RELATIVE、327 JUMP_SLOT、16 GLOB_DAT、10 ABS32。
- **680** 个初始化入口真实返回：原游戏 674 个、Bionic libc 6 个；逐项比较返回 PC 与 Dynarmic 返回哨兵，并核对计划数量。
- `JNI_OnLoad`、SUtils、Device、Game 初始化及 GameRenderer 初始化、resize 已返回；已进入原版 `nativeRender()`，其内部首次调用 `appInit`。
- 当前没有确认原版游戏第一帧。测试三角形、成功绑定符号、返回 JNI_OnLoad 都不能替代该验收。

可重复生成的最新结果见 [native-startup.json](../research/native/native-startup.json)。该报告指出具体运行目录、首个失败、各阶段返回、原包散列、测试数量及 GL 调用次数。完整 trace 与寄存器/栈候选位于本地 `logs/native-host/`，不随公开源码候选导出。

最新完整运行目录为 `logs/native-host/20261130-212225-970/`。本次运行前全套自动化测试 **53 项通过**。原库 680 个 initializer、JNI_OnLoad、332 个导入绑定及 49,964 重定位仍通过。原版字节运行在 11 个帧之后因已知 renderer 字符串栈溢出中止；显式选择既有 `renderer-bounds` 派生 profile 后，原版 render 循环返回 **20 帧**，执行 **51 次 draw**、上传 **17 张纹理**，其中最后一帧纹理数据合计记录在图形诊断中，GLSL 编译和链接均有真实 ANGLE 结果。两次离线推送失败回调都在 owner thread 进入真实 ARM `nativeCallBack`。

已审阅 [第 20 帧截图](../logs/native-host/20261130-212225-970/game-frame-20.png)：这是 OBB 中的 Monster Life 原始启动/标题画面，不是自绘图案；因此“原生游戏帧已出现”验收通过。**主菜单尚未出现**。第 21 次 render 的后台加载线程首次请求 `android/os/Process->setThreadPriority(I)V` 时严格停止。此前原始 profile 的完整 trace 在 `logs/native-host/20261130-211949-613/`，捕获 Gameloft 开机 splash 后原库 `CGameConfig::CalculateDevicePower` 因宿主 ANGLE renderer 名称较长触发 `__stack_chk_fail → tgkill(SIGABRT)`。派生 profile 仅沿用已验证的 12 字节边界修复；原始 APK/OBB/SO 均保持不变。更完整统计由 `python tools/summarize_native_startup.py <run-dir>` 生成。

最终阻塞点是 `PushNotification/C2DMAndroidUtils->SetOfflineDeviceCredential()I`。补上原 Activity 的 `C2DMAndroidUtils.nativeInit()` 注册后，先前的空 JNI 类引用已消失，推送模块 nativeInit 也真实返回。上述方法原 Java 启动异步推送令牌任务；断网时包含错误码、`nativeCallBack(0,-1,Bundle)` 及退避重试。当前兼容层尚未实现该失败协议，因此明确抛出未实现错误。没有用裸 `0` 代替任务，也未发送远程令牌请求。证据指向推送服务注册，不能据此断言它就是游戏 DRM；保留原逻辑的下一步是实现真实离线任务失败与回调语义，而非伪造凭证或跳过检查。

## 执行

现有工作区已配置 JDK、Maven、Clang/LLD 20.1.8、unidbg 0.9.9，以及 SDK 中的 Windows x64 ANGLE DLL。新机器仍需准备这些依赖及使用者自己的匹配 APK/OBB，不能将当前目录中的原包或平台二进制直接公开打包。

`run-native-host.ps1` 在 Clang/LLD 缺失时调用 `tools/setup_native_compiler.py`，复用前阶段固定 SHA-256 的 LLVM 归档，只提取两个工具；平台 JAR 缺失时先由 Maven 解析固定依赖，再编译 fixture。现有工具/归档的版本与散列校验已执行；没有声称本轮验证过全新机器安装。JDK 入口仍为 `scripts/ghidra-setup.ps1`，ANGLE 仍使用已有本机 SDK DLL，独立可再分发安装器尚未完成。

```powershell
# 编译自写 ARM fixtures，构建宿主并执行自动化测试
.\scripts\run-native-host.ps1 -BuildOnly
# 分阶段执行原库；任何阶段错误都会非零退出
.\scripts\run-native-host.ps1 -Stage load
.\scripts\run-native-host.ps1 -Stage jni
.\scripts\run-native-host.ps1 -Stage game -TimeoutSeconds 90
# 独立验证实际 EGL/GLES 与 ARM 到 Windows 的图形桥接
.\scripts\test-graphics-host.ps1
# 使用上一步打印的运行目录生成证据摘要并复核原 APK/OBB
python tools/summarize_native_startup.py logs/native-host/<run-directory>
```

脚本使用隐藏的受控 Java 子进程，超时只终止本次启动的进程树。`process-result.json` 保留退出码、超时及 native fault 地址；正常异常另有 `summary.json`。退出码零本身不证明画面成功。成功完成原版 render 后会保存候选 PNG、像素散列及非单色检测，仍须审阅图像；`first_game_frame` 不自动因窗口或 draw 调用变成 true。

## 实现边界

| 模块 | 实现与证据 | 尚未证明的范围 |
| --- | --- | --- |
| ELF / 虚拟地址空间 | unidbg Linux loader + Dynarmic；多库构造顺序、BSS、导入函数指针、全部原库重定位核对 | 通用 ELF 的所有变体、完整内存权限执行隔离 |
| ABI | AAPCS32 整数寄存器与栈、64 位对齐、softfp float/double、指针拷贝；自写跨边界测试 | 所有 varargs / 结构体返回 / C++ 异常边界 |
| 标准库、内存、数学 | 执行 SDK19 ARM Bionic/libm，实际 malloc/calloc/realloc/free、字符串/内存、sin/sqrt/pow | 所有 API 的完整语义覆盖 |
| 文件 | 原 OBB 只读挂载，单独 writable game-data；真实读写/seek/errno/O_TRUNC | 原游戏存档兼容性和完整 Android 文件系统 |
| 线程 | 原 Bionic pthread，经协作调度器；真实 callback、mutex、join 与 TLS 寄存器 | 多核并行、竞争场景、信号、取消等完整 POSIX 行为 |
| JNI | 根据本地原 Java glue 核对签名与启动顺序；查询真实主机/图形信息 | 完整 Android Java 框架、授权/支付接口；未知请求直接失败 |
| 图形 | 真实 EGL pbuffer + Windows ANGLE D3D11；ARM GLES 服务桥接与像素读回测试 | 原游戏第一帧、交互窗口/输入/交换链、部分扩展及 client arrays |
| 音频 | 暂无完成证据 | Vox/音频设备输出、线程与时间同步 |

332 项导入的静态分类保留在 [兼容接口审计](NATIVE_ABI_COMPAT.md)。新宿主输出每次实际绑定的 provider/address/重定位类型，**绑定成功不等于 API 已实测完整支持**；GLES 的未完成入口虽然能解析，调用时仍明确报错。

## 防止假成功

实测上游执行器会吞掉部分 host callback 异常并返回 `-1`。当前实现持续锁存第一次失败，在每个构造函数、JNI 和游戏生命周期调用返回时检查失败记录与 PC。自写负例验证吞异常无法通过返回关卡。早期 `170917-950` 运行曾误计初始化成功，已列为无效证据，不能引用。

内存非法读取测试在隔离子进程中执行。当前 Dynarmic DLL 会先记录 guest memory callback，再 native abort（退出码 3）；父进程成功保留地址与 trace，但尚未实现故障后可靠恢复。栈信息仅是 PC/LR 符号化及有界栈字候选，不伪称完整 unwinding。

Windows 不支持的 Linux 内存合并建议明确返回 `EINVAL`；guest signal alternate stack 未实现，明确返回 `ENOSYS`。这些错误由真实 Bionic 处理，不返回无效果的成功。未知关键接口保持失败。

## 已知问题与下一步

本轮真实失败先后揭示 madvise、PR_SET_VMA 内存命名、CPU 频率、持久 UUID fallback、真实 Wi-Fi 地址、chdir 等宿主差异。完整细节与最新阻塞点以最新报告为准；不得绕过未实现接口来制造成功。

另一个自写 fixture 暴露 unidbg 的 PLT-only / 缺 DT_RELENT 的 ELF32 解析缺口，当前原库不受此变体影响，通用加载器仍须修复并单独回归。测试详情见 [ELF_RUNTIME](ELF_RUNTIME.md)、[COMPAT_RUNTIME](COMPAT_RUNTIME.md)、[JNI_STARTUP](JNI_STARTUP.md)、[GRAPHICS_HOST](GRAPHICS_HOST.md)。

本次实际推进目录 `logs/native-host/20261130-215033-621/`：`setThreadPriority` 按虚拟 Guest TID 记录 Android nice 值，并在协作调度 slice 将优先级带映射到 Windows owner worker，slice 后恢复宿主线程原优先级；有效范围外抛出与 Android 参数约束一致的异常。Android API level 25 依据现用 7.1.1 guest profile。offline 社交欢迎 popup 遵循 APK Java 路径：网络响应为空映射为字符串 `0` 后不创建 popup。此次 57 项自动化测试通过，随后 73 帧、1,501 次 draw、739 次 texture upload、约 51.3 MB 纹理数据及真实 PCM 音频写入均执行；没有观察到已到主菜单。Twitter JNI nativeInit 缺失导致 `twitterAndroidGLSocialLib_setApiKey` 收到 null class/method ID，loader 停止。APK Java 构造器会在 Activity 初始化阶段调用 Twitter 与 Facebook wrapper 的 nativeInit；下一步应补这些 JNI 注册，按原活动顺序调用，然后继续追踪 SNS 配置解析。注册 JNI ID 不等于开启社交登录或发送请求。

鼠标到触屏适配、进入地图、核心玩法、原存档读写及完整长期稳定性仍未完成。后台 worker 生命周期可推进至 73 帧，但需要继续核实 Facebook/Twitter 初始化后的线程退出、join、锁与释放行为。已加载 OBB、解包并有大量纹理和音频提交证据；模型/动画/主菜单呈现仍需逐项从后续日志确认。

renderer 修复的根因仍为 50 字符以上 ANGLE renderer 名称进入 40 字节栈缓冲区，原有小写循环无界复制后触发栈保护。派生 profile 只将 12 字节窗口改为 `strlcpy(cap=40)` 并重置循环下标，其余代码/栈保护保留；本次连续运行到 Twitter JNI 缺口，未重现该故障。原始 APK、OBB 与原始库未修改。

## 发布范围

`tools/export_portlab_sources.py` 只导出精确清单中的自写 Java/C/Python/PowerShell、构建描述和文档。APK/OBB、游戏库、JADX/Ghidra 输出、翻译后的原函数、runtime 平台库、DLL/JAR、详细内存与执行日志均排除。尚未创建或发布 GitHub 仓库。原包散列通过汇总器重复校验，原版虚拟机存档与运行环境继续保留。

