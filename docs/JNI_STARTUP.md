# 原 Java/JNI 启动序列与严格适配

本轮从固定 APK 使用官方 JADX 1.5.7 解码 Java 层，另以 Ghidra Headless 检查 7 个 JNI 导出。所有恢复的 Java、汇编和伪代码留在被忽略的 `build/jni-jadx/` 和 `runtime/toolchains/ghidra/jni-selected/`，不属于公开源码。

另用自写只读 DEX 表解析器 `tools/inspect_jni_startup.py` 提取四个启动类的 247 个声明方法，其中 22 个是 native；签名、static 标志及 native 方法没有 DEX 函数体的检查通过。输出 [接口元数据](../research/native/jni-startup-methods.json) 不含任何原函数体。GameRenderer 的四个参数类型直接来自 DEX 原型表，未依赖 C 伪代码猜测。

## 已核实的入口

1. `Game` 类静态初始化加载 `MonsterLife`，触发 ELF 初始化及 `JNI_OnLoad`。
2. `JNI_OnLoad` 取得 JNI 1.4 环境并登记 JavaVM，调用 Vox、GameUtils、AndroidOS 和 InAppBilling 的 VM 设置函数。设置函数名称不等于执行付款或授权；宿主未实现任何授权绕过。
3. Activity 创建阶段调用 `GLUtils/SUtils.nativeInit()` 和 `GLUtils/Device.nativeInit()`；`onStart` / `onActivityResult` 在 Activity 设置后调用 `PushNotification/C2DMAndroidUtils.Init`，其中调用 `nativeInit()` 注册推送类及 Bundle 的 JNI 方法 ID。此前最小启动桥遗漏了这项，已补在 renderer 前。
4. renderer surface-created 路径先运行 Java `GetPhoneInfo()`，再调用 `Game.nativeInit()`，随后调用 `GameRenderer.nativeInit(int,int,int,String)`。
5. 最后一个字符串是 APK 的版本名 **1.1.5**，不是资源路径；三个整数是制造商代码、宽、高。原 Java 对非已知手机制造商使用代码 0。
6. surface resize 调用 `nativeResize(max(width,height),min(width,height))`，每帧调用 `nativeRender()`。

`GameStartup` 按上述原 native 调用顺序驱动。没有 EGL context 时不调用 renderer 初始化或声称渲染完成。`Game.nativeInit` 的 Ghidra 输出含坏指令警告，故本轮只用它辅助确定边界，不把伪代码作为准确原源码或游戏实现。

## 已实现的 Java glue 边界

`GameJni` 是自写宿主接口适配，未复制反编译游戏方法体。返回系统字符串时描述 Windows 宿主；时间使用 `System.currentTimeMillis()`；GPU 名称与压缩纹理格式来自当前真实 EGL context 的 GL 查询。制造商、语言与纹理格式的枚举映射依据 APK 已观察到的 Java 接口协议。

真实启动追踪随后触发 `GetPhoneCPUFreq()F`，现通过 Windows CIM `Win32_Processor.MaxClockSpeed` 的 MHz 值转换为原 Java `/sys/.../cpuinfo_max_freq` 使用的 kHz。本机实际查询及 guest 调用记录为 2700000 kHz。I/O 获取失败时才使用原 Java 字段保留 0 的信息不可用语义，并明确记录 unavailable；格式错误或异常数值仍失败关闭。

`getIdentifier()` 的原实现最终允许在电话标识、序列号、Android ID 均不可用时生成 UUID 并保存到数据目录 `.nomedia`。宿主实现这个已存在的 fallback，在 `runtime/native-host/fs/game-data/.nomedia` 创建独立的 32 位十六进制 UUID，后续稳定读取，不导入原包预置标识、玩家凭证或现有存档。它只是虚拟设备身份，不是安装授权、付款或登录成功结果；这些决策接口仍未实现且会明确失败。现存标识格式不符时拒绝覆盖。

后续真实启动请求 `GetPhoneMAC()`；原 Java 直接读取 WifiManager 的 Wi-Fi 接口地址，没有固定值 fallback。Windows 适配查询当前 active、physical、IEEE 802.11 网卡并规范化地址格式，本机已确认存在符合条件的接口。不使用随机/全零/占位 MAC；查询失败或没有这种网卡时明确停止。硬件地址不写入诊断日志或公开报告。

OBB 查询返回精确固定文件名和 guest 路径：

- `/sdcard/Android/obb/com.gameloft.android.ANMP.GloftMKHM/`
- 数据目录 `/sdcard/gameloft/games/GloftMKHM`
- 内部存档目录 `/data/data/com.gameloft.android.ANMP.GloftMKHM/files`

宿主 IO resolver 必须将两份原 OBB 只读挂载，并把数据写入单独 runtime rootfs，不能指向已有玩家存档。接口取得 OBB 名称前检查本地 payload 文件存在，输入身份由外层固定散列校验负责。

`181513-869` 请求 `GLUtils/SUtils.getSaveFolder()`，原 Java 对应 Context.getFilesDir。新内部目录精确映射到 `runtime/native-host/fs/private-files`，与外部 `game-data` 分离；父虚拟目录支持 guest cwd，内部文件沿用实际读、写、截断和 errno 处理。它没有读取原 Android 私有目录或已有玩家存档。新增 ARM/Bionic 文件测试覆盖内部写读、相对路径和两个 mount 的同名文件隔离，执行结果见统一测试报告。

`GetExtraObbName()` 读取 `ExpansionPrefs/ExtraFile`；底层 `SUtils.getPreferenceString(key,prefs)` 的缺失默认值是空字符串。当前独立资源配置只有上述 main 和 patch 两包，没有配置额外包，因此按该真实缺失协议返回 `""`，不是 null，也不创建或声称存在第三份文件。该调用由 `180504-541` 的原 nativeRender 资源路径触发。

尚未实现的方法直接抛 `JNI_UNIMPLEMENTED`，安装授权、账户、付款及真实凭证获取仍未实现，不用返回 `true` 或成功码让流程继续。推送请求现仅实现实际排队及离线失败协议，见 [异步协议](PUSH_ASYNC_CONTRACT.md)。图形能力查询在没有真实 EGL 时也会失败。AudioTrack 的更多接口、Android Activity/UI、完整 preferences 和更多 JNI 对象仍需按实际调用证据实现。

后续 `180711-095` 在原 Vox `_InitAT` 请求 AudioTrack 输出采样率。对该函数的 Ghidra 分析及 ELF 相对字符串地址解析确认它缓存 `<init>(IIIIII)V`、`getMinBufferSize(III)I`、`getNativeOutputSampleRate(I)I`、`play/pause/stop/release()V`、`write([BII)I`、`getPlayState()I`。初始调用是音乐流 3、立体声配置 12、PCM16 编码 2。JNI 已按这些确证签名接入真实 `HostAudioTrack` 音频后端，未观察的其他重载继续拒绝；真实运行验证见后续统一宿主记录。原始分析输出仍保存在私有 `runtime/toolchains/ghidra/jni-audio-selected/`。

`181204-829` 已通过音频初始化并到达 `GLUtils/XPlayer.setGameLanguage(I)V`。原 Java 仅把整数语言枚举映射为内存字符串状态（包含原协议的 `br` 和 `jp`，越界默认 `en`），宿主已保存并追踪这一实际状态变更，不把方法替换为空操作，也不调用 XPlayer 的网络、付款或账户功能。

unidbg 目前负责 JNI 引用、字符串和方法 ID 等机制；方法 ID 可以先被缓存，缓存成功不等于该 Java 方法已经实现或执行。真实调用必须经过具体适配或报错。当前不是完整 Android Java runtime。

## 工具身份与复查

- JADX 官方 ZIP：`https://github.com/skylot/jadx/releases/download/v1.5.7/jadx-1.5.7.zip`
- SHA-256：`1755e4242ade71a077438723689f404079592ec7764a3a0572f98fef94ebcbf3`
- JADX 命令：`java -cp runtime/toolchains/jadx/1.5.7/lib/* jadx.cli.JadxCLI --no-res --show-bad-code -d build/jni-jadx original/agmod/payload/Monster_Life_v1.1.5-Mod.agmod.org.apk`
- Ghidra 私有清单：`runtime/toolchains/ghidra/jni-selected/manifest.json`，7 个选定导出成功返回分析输出；不表示 native 生命周期已全部执行。
- 自写边界测试：`native-host/src/test/java/monsterlife/GameJniTest.java`。实际 native 初始化/启动结果以宿主报告为准。

已实际执行的 Java 边界测试为 7/7 通过：未知授权/安装接口拒绝、无 EGL 的纹理格式查询拒绝、未知 SDK 字段拒绝、真实宿主时钟、无效渲染尺寸拒绝、独立 UUID 跨实例持久化、拒绝覆盖异常 UUID。证据为 `build/native-host/surefire-reports/monsterlife.GameJniTest.txt`。GameJni 的异常会锁存到 StartupTrace，每个 GameStartup native 调用后检查锁存错误和真正的 guest 返回 PC，避免上游吞异常造成虚假“returned”。

统一真实启动记录 `logs/native-host/20261130-172404-232/` 已执行完成 680 个初始化函数、`JNI_OnLoad`、两个辅助类的 nativeInit、`Game.nativeInit`、`GameRenderer.nativeInit` 和 `nativeResize`。随后 `nativeRender` 进入原生 `appInit`，在尚未适配的 ARM syscall 12（`chdir`）停止；记录中的 PC 位于 libc chdir，LR 为原库 appInit+0x54。MAC 查询也已真实成功，但地址没有写入日志。这证明 JNI 启动桥已推进到游戏应用初始化，不表示已出现第一帧：本次 `first_game_frame=false`。

当前在 JNI 层不处理 DRM、授权校验或受保护资源解密。

真实 nativeRender 后续查询 `getIsRestoredFromKilledApp()I`。原 Java 仅在有恢复用的 Activity Bundle/WasKilled Intent 且存在延迟奖励记录时把该状态置真。当前独立 CLI 宿主是新的冷启动，没有恢复这些 Activity 状态，因此返回并追踪 cold launch 的 0；没有导入旧存档或伪造奖励。相邻 `isGlLiveOpen()`、`isNeedGcOnFrame()` 在原 Java 中均为固定 false，已按精确接口语义适配；另一项有状态的 `isGlLiveActive()` 不由此类推。

## 推送初始化的后续定位

真实追踪 `logs/native-host/20261130-172909-879/` 已通过 `chdir`，随后在 `PlatformWrapper::appInit` 调用 JNI 时出现空 class/method ID。栈上的 `APushNotification::mSetOfflineDeviceCredential` 指向缺失的推送 nativeInit 注册。对三个相关 native 函数的补充 Headless 结果保存在私有 `runtime/toolchains/ghidra/jni-push-selected/`。20 字节 JNI 导出的汇编先调用 `APushNotification_Init`，再尾调用 `ABundle_Init`；前者保存全局 class 引用与静态方法 ID，后者缓存 Bundle 类型及方法 ID。此注册不等于实现或批准其后续操作。

原 Java 的 `PushNotification/C2DMAndroidUtils->SetOfflineDeviceCredential()I` 并非纯本地 setter。它启动后台任务，取得推送服务的远程令牌，然后关联设备。名称中的 offline 指设备/匿名身份类别，不能据此认为没有网络。现有证据定位的是推送服务注册，未证明它属于游戏安装授权或 DRM。`173210-251` 阶段宿主明确拒绝了该尚未实现的方法；后续实现的是 [真实异步离线失败协议](PUSH_ASYNC_CONTRACT.md)，没有发送网络注册请求、跳过调用或制造成功。

原 Java 确实存在断网失败语义：取得令牌时 UnknownHostException 设置错误 2020，IOException 设置 3001，并返回空 token（更早的服务发现还有通用异常 9999 分支）。后台任务随后走失败通知，调用 `nativeCallBack(0,-1,Bundle)`，并使用 AlarmManager 从 20 秒开始指数退避重试。接口直接返回的 0 表示后台任务已启动，不代表拿到 token；裸返回 0 或直接返回 -1 都不能完整替代这个异步协议。后续通用事件循环和推送服务已真实实现工作线程、离线失败、owner 线程回调及重试调度；没有把所有 credential 名称笼统当作 DRM。

新增边界测试拒绝该推送调用，统一测试已验证 JNI 测试 8/8 通过（上文 7/7 为增加前的结果）。真实运行 `logs/native-host/20261130-173210-251/` 确认推送 `nativeInit` 已返回，原先空 class/method ID 消失；随后原 nativeRender 到达明确的 `PushNotification/C2DMAndroidUtils->SetOfflineDeviceCredential()I`，由严格 JNI 适配拒绝并锁存错误。运行没有第一帧，也没有发送注册请求或返回伪造的排队/认证成功值。

后续实际运行 `182419-980` 已有首个 nativeRender 真正返回，并将两次真实异步失败交给原版 `nativeCallBack` 执行返回。Vox 工作线程随后暴露了上游缺失的非虚 Int JNI 入口，扩展与正负测试详见 [JNI 扩展记录](JNI_EXTENSIONS.md)。这些里程碑不将首次 nativeRender 返回、空画面或音频设备打开混同于游戏完整渲染/游玩成功。
