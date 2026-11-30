# Android 断网推送回调参考实验

本实验用于核实 Windows 兼容层遇到的 Java 推送接口语义；它没有更改推送方法返回值、生成成功令牌或修改授权判断，也不能把 Android 参考画面当作 Windows 原生渲染成功。

## 样本可信范围与隔离

参考对象是现存 **AGMOD 修改 APK**，其测试证书不能认证 Gameloft 官方身份。为让 Android 参考环境稳定运行，使用项目已有的 renderer 字符串边界与粒子缺失参数两处兼容修复库。该库 SHA-256 为 `d0f5d9f6ed969b1bf746328132b9c4d7cd1aedabce161296cdba27ba2b19ead2`；这些修复不是推送逻辑修改。实验结论只覆盖这份包及兼容库组合，不能冒称官方签名原版的所有行为。

实验开始时用户 AVD 已停止。工具将 `MonsterLife71Expanded.avd` 的 userdata、cache、config 复制到 `runtime/android-reference-20261130/avds/MonsterLifeOfflineReference.avd`，逐项比较源/副本 SHA-256，然后只更改副本配置。已有玩家磁盘从未用于本次启动；实验结束再检查原文件 hash。原 APK、OBB 保持不变。复制的设备状态包含既有预置进度，因此它不是全新玩家或全新凭证状态实验。

参考系统为 Google API 25 Android 7.1.1 ARMv7，classic/goldfish，独立控制台端口 5590、ADB server 5091。模拟器从启动时即设置 QEMU `-net none`，随后在 guest 上验证飞行模式、无默认路由、IPv4/IPv6 OUTPUT 首条拒绝全部非回环流量。实际测试 `1.1.1.1`、主机别名 `10.0.2.2`、`2606:4700:4700::1111` 均返回 `Network is unreachable`。本实验不允许原包中的推送标识通过网络发送。

## 观察方法

使用 [Frida 16.7.19 官方发布](https://github.com/frida/frida/releases/tag/16.7.19) 的 Windows Python binding 和 Android ARM server。Root server 仅在隔离副本的 loopback 监听，经独立 ADB 转发连接；没有在 APK 内嵌 gadget 或重新打包 APK。观察 wrapper 保留原方法的参数、返回值和业务分支。

`tools/android_push_observer.js` 包装指定 Java 方法，每次按原参数调用原方法一次并原样返回，记录请求编号、返回码、错误码和 Bundle 的 `jrtry`、`jbckff` 两个数值字段。其他 Bundle 字段只记录名称，不读取令牌、用户名、消息正文等值。Frida 插桩会影响时间与执行环境，因此不将毫秒耗时视为无插桩性能基准。[Frida Android 使用说明](https://frida.re/docs/android/)

原始 logcat 属于私有证据，不应公开；其中可能包含应用自行输出的第三方状态。公开收据只保留已筛选的回调状态、时间及文件 hash。整个观察期间不主动调用推送 API；只让原游戏自然启动及其原 AlarmManager 重试运行。

## 第一轮实际结果

私有证据目录：`runtime/android-reference-20261130/logs/push-20261130-180236/`。

1. `SetOfflineDeviceCredential()` 在启动时调用两次，分别同步返回 **0**。
2. 异步 credential worker 接收到 `{jrtry:-1, jbckff:20000}`。
3. `GetJanusToken` 返回空字符串；本次 `getErrorCode(0)` 为 **2020**。
4. 原 dispatcher 收到 request **0**、status **-1**。它处理 Bundle 后，原生 `nativeCallBack(0,-1,bundle)` 实际被调用并返回，回调时 `jbckff` 已为 **40000**，`jrtry` 仍为 **-1**。
5. 原重试广播到达，再次执行 worker、失败回调；`jbckff` 后续变为 **80000**、**160000**、**320000**。

因此，同步 0 表示异步工作提交，不表示凭证获取成功。实现兼容层时，若只返回 0 而不执行失败状态和原生回调，将缺少已实测的行为。

第一轮第二次初始回调位于相对时间 17,570 ms，首次 request 0 重试广播在 48,240 ms，二者相隔 **30,670 ms**；下一次同类广播在 88,371 ms，间隔 **40,131 ms**；第三次在 168,493 ms，间隔 **80,122 ms**。Bundle 的退避参数与真实广播触发时间必须分别记录，不能把 20 秒参数写成精确 20 秒定时保证。

参考游戏随后实际进入中文岛屿，已检查 `reference-frame.png`。这是基于修改包既有进度、在 Android 环境执行并截图的画面，不证明原 Windows host 的第一帧、完整游戏流程或所有网络接口均已兼容。

## 第二轮定时参数验证与收尾

第二轮私有目录为 `runtime/android-reference-20261130/logs/push-20261130-180630/`，持续 105 秒，额外观察原 `AlarmManager.set(int,long,PendingIntent)` 参数：

| 相对时间 ms | 请求类型 | 观察到的剩余延迟 ms |
|---:|---|---:|
| 14,301 | 0，RTC_WAKEUP | 19,987 |
| 15,608 | 0，RTC_WAKEUP | 19,993 |
| 35,897 | 0，RTC_WAKEUP | 39,991 |
| 75,997 | 0，RTC_WAKEUP | 79,995 |

请求时间戳在 observer 进入前已经计算，因此它比整数 20/40/80 秒短几毫秒。第一轮未添加此 hook，仅依据其 Bundle 和广播时序报告；第二轮直接验证原定时调用。第二轮 request 0 广播发生在 35,780 ms 和 75,917 ms，相隔 **40,137 ms**。4 次 request 0 原生失败回调均正常返回，与第一轮 5 次结果一致。

两轮结束前后均再次验证断网；实验游戏已停止，实验 AVD 已完全关闭，Frida ADB 转发已删除。原玩家 AVD 的 config/userdata/cache 与复制前 SHA-256 相同；源 APK 和两份 OBB 的 hash 也未变化。完整脱敏收据见 [android-offline-push.json](../research/native/android-offline-push.json)，包括 observer/trace hash、工具来源、平台/样本 hash、各次回调和重试时间。

## 重复实验入口

```powershell
python tools/android_reference.py prepare
python tools/android_reference.py start
python tools/android_reference.py setup-observer
python tools/observe_android_push.py --seconds 180
python tools/android_reference.py stop
python tools/android_reference.py verify-source
python tools/summarize_android_reference.py
```

`prepare` 拒绝覆盖已有副本，并拒绝在源 AVD 运行或存在 lock 时复制。Frida 本地工具和 server 需要先按本机私有 acquisition 记录准备；`setup-observer` 仅在隔离副本内核对/部署已存在的兼容库与 Frida server。上述入口不下载、重新打包或修改原 APK/OBB。工作脚本及不含原代码的记录可审查，运行镜像、APK/OBB、原/派生游戏库及原始日志不进入公开仓库。
