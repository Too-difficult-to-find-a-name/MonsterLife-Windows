# Windows 异步服务、Guest 回调与原版渲染推进

本阶段保留既有 Dynarmic、ELF Loader、49,964 项重定位、332 个导入绑定以及初始化验证。新增自写宿主服务模块，继续执行原 ARM 库；没有重写 Glitch，没有制作替代游戏画面。

## Android 断网对照

参考实验详见 [ANDROID_OFFLINE_REFERENCE.md](ANDROID_OFFLINE_REFERENCE.md)。实验使用停止状态的既有 Android 7.1.1 / ARM32 AVD 的独立副本：启动参数无网卡，IPv4/IPv6 均拒绝出站；原玩家磁盘和原 APK/OBB hash 未改变。参考 APK 是既有 AGMOD 包，参考原生库使用已记录的 renderer/particle 兼容派生版本，因此不能冒称已验证官方原版发行物的真实性。

两轮 180 秒 / 105 秒运行只观察原方法参数和返回，不改参数、结果或分支。实际观察到 9 次 request 0 原生回调均为 `status=-1`、error `2020`，且正常返回。原 AlarmManager 请求约 20、40、80 秒的退避，实际触发受系统调度影响。任务受理时返回 `0`，其含义是后台任务已提交，不是认证成功。原失败 Bundle 为 `jrtry=-1`，首次回调时 `jbckff=40000`（20 秒重试已排队，下一次退避已翻倍）。

Windows Guest 使用独立的 `GuestNetworkPolicy` / `OfflineNameResolver`：没有启用虚拟网络传输或名字解析服务，不访问宿主 DNS/HTTP。解析确实以 UnknownHostException 失败，再通过原错误分类进入 2020；不是伪造 token、凭证或成功响应。其他 I/O 故障仍区别为 9999，不能混称与参考 DNS 失败同一路径。

## 可复用的执行结构

- `GuestEventLoop`：真实单工作线程运行 host job；结果作为队列事件交付。它提供延迟事件、可取消 handle、超时、一次性完成和晚到结果抑制。Guest 代码只在创建该 loop 的 owner 线程执行。
- `GuestCallbacks`：通用 JNI 静态回调入口，检查无重入、记录进入/返回，并检查原 ARM 的返回哨兵及严格错误锁存。
- `GuestThreadPump`：在帧间服务真实 ARM 后台任务，保存/恢复主 CPU context、栈、TLS 和 FP 状态；实际音频写入完成后使用上游协作切换保留真实返回字节数。详见 [GUEST_THREADS.md](GUEST_THREADS.md)。
- `PushNotificationService`：在通用队列上实现已经观察到的离线失败流程、错误状态和退避。第二次请求替换同类 retry alarm，但不丢失首次已完成的失败回调。
- `GuestBundle`：跨队列传递具有确定类型、独立拷贝的数据，JNI getters 不返回伪造对象。
- `HostNotifications`：通知 alarm、launch intent 和已呈现通知是不同状态。原 `CancelAll` 取消指定 alarm 并清本地记录，不取消 credential retry，也不擅自清除已呈现通知。没有 remote ID 的新宿主无需发送删除请求；尚未实现的远程删除明确失败。

原 Java 的 nativeCallBack 来自 AsyncTask 后台线程。宿主目前把该回调序列化到 ARM owner 的帧间安全点，避免同时操作一个 Dynarmic CPU。这是明确的线程映射方式，不声称已经模拟完整 Android Looper/线程身份。若未来遇到必须在原 native 调用尚未返回时重入的协议，需要基于真实 Guest 线程上下文继续扩展，不能从 Windows worker 并发调用 emulator。

20 秒 retry 使用单调时钟的相对延迟，在下一个可用安全点执行，不承诺精确毫秒触发。5 秒任务 watchdog 是宿主资源限制；原 HTTP discovery 未设置该全局 deadline，原 HTTPS 阶段另有 connect timeout，不能混淆。GuestThreadPump 也是协作预算；不让出的 ARM 忙循环仍由外层独立进程 watchdog 限制。

## 已经实际运行

`logs/native-host/20261130-183646-832/` 首次得到已目视确认的原版 Windows framebuffer：蓝底 Gameloft 启动画面。第 2、3 次 `nativeRender()` 正常返回后保存 PNG；真实执行 3 次 draw、上传 4,096,000 字节纹理，28 次 shader 编译和 18 次链接均成功。它是原 ARM 游戏代码通过 ANGLE 绘制的启动图，不是主菜单或玩法验收。独立 `frame-review.json` 记录图像散列和目视结论；不改写运行时保守的 `first_game_frame=false` 字段，汇总报告单独采用经核验的审阅结论。

该次接下来的阻塞在 Vox 后台线程 `GetPrimitiveArrayCritical`：上游 VM 把所有线程的 local refs 放在同一个表，主线程 native 调用返回时清理了后台线程仍在使用的数组。正在按真实 Guest Task 隔离引用生命周期，不能靠永久提升为 global refs 掩盖问题。后续结果以最新汇总为准。

`logs/native-host/20261130-182419-980/` 首次记录了完整的原版 `nativeRender()` 返回，并紧接着执行两次原库 `nativeCallBack(IILandroid/os/Bundle;)V`，均以失败状态正常返回；没有认证或设备凭据被创建。随后继续运行原 Vox 后台线程，创建了真实 Windows 音频输出；该次下一阻塞为上游 JNI 未实现的 CallNonvirtualIntMethodV。后续运行以最新汇总报告为准，不能把这一历史阻塞当作最终状态。

原库已经按原路径读取两份 OBB、完成 InitGlitch、获取独立存档路径。内部 Context.filesDir 映射到 `runtime/native-host/fs/private-files`，与外部 `game-data` 和旧 Android 存档分开。所有资源输入保持原 hash。

图形专项测试通过真实纹理/子纹理上传、shader 编译和链接成功/失败、FBO、索引绘制、client arrays 与 VBO 混合、像素读回以及边界拒绝；这些自写测试图均标记为非游戏帧。详见 [GRAPHICS_HOST.md](GRAPHICS_HOST.md)。音频专项测试实际写入 Windows DirectAudioDevice 并验证设备播放位置推进，详见 [AUDIO_HOST.md](AUDIO_HOST.md)。

## 自动化验证

```powershell
.\scripts\run-native-host.ps1 -BuildOnly
.\scripts\run-native-host.ps1 -Stage game -RunSeconds 30 -FrameLimit 1800 -TimeoutSeconds 90
.\scripts\test-graphics-host.ps1
.\scripts\test-audio-host.ps1
```

新增测试覆盖 worker/owner 分离、禁止 JNI 内联回调、事件排序、取消、timeout、晚到结果、20/40 秒重试、通知状态生命周期、离线网络一致性和 Bundle 拷贝。自写 ARM JNI fixture 验证真实回调把 request/status/64 位 backoff 写入 Guest 内存。另有两个实际 ARM 后台任务验证多轮调度后主寄存器、TLS、FPSCR、D0/D15/D31 和栈均恢复。

既有函数差分工具和全部已有测试继续保留。本轮没有用重复独立游戏函数实验代替完整库启动。

## 证据和边界

每次运行包含 `compat-trace.jsonl`、`summary.json`、`process-result.json`、导入绑定列表；图形统计记录实际纹理传输、shader/link 结果、draw calls。若渲染后失败，会尽力保存标注为 partial 的 framebuffer，不将它当成完整主菜单。图像、详细 trace、ARM 派生二进制、运行镜像和原始资源全部留在私有目录。

原版游戏画面必须来自原入口的实际 draw、原资源和 framebuffer 读回；独立三角形、空白 pbuffer 或仅有 clear 不能通过这一验收。主菜单还需要检查画面及交互状态，不能仅由渲染循环次数推断。
