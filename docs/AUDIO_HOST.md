# Windows PCM 音频宿主

2026-11-30。原库实际在 `vox::DriverAndroid::_InitAT` 请求 `AudioTrack.getNativeOutputSampleRate(3)` 后停止，见 `logs/native-host/20261130-180711-095/compat-trace.jsonl`。新的 `HostAudioTrack` 通过 JDK JavaSound `SourceDataLine` 打开 Windows 真实输出设备，承接 PCM 流；没有重写 Vox、没有空音频设备，也不会把丢弃 PCM 当作成功 write。

## 原入口与宿主契约

JNI 分析确认本轮 Vox 使用 `<init>(IIIIII)V`、`getNativeOutputSampleRate(I)I`、`getMinBufferSize(III)I`、`play/pause/stop/release()V`、`write([BII)I`、`getPlayState()I`。当前观测参数为 STREAM_MUSIC=3、stereo channel mask=12、PCM16=2。JNI 接线只开放已确认入口；宿主类其他方法不自动代表已观察到的游戏需求。

`nativeOutputSampleRate(3)` 尝试在默认输出设备实际打开 48 kHz、随后 44.1 kHz PCM 流，返回成功打开的流采样率。**JavaSound 不提供 WASAPI 硬件混音格式查询；该值是这套 Windows 兼容后端的实际流采样率，不声称是声卡硬件原生率。** `minBufferSize` 请求约 20 ms 的完整 PCM 帧缓冲，并返回设备实际接受的缓冲字节数；它是已验证可用的流缓冲配置，不是穷举得到的设备绝对最小延迟。

构造函数实际打开所需格式，无法打开时抛出错误。`write` 将 PCM 交给真实 `SourceDataLine.write`，返回实际接收字节数。队列满时会阻塞，不报告未经接收的字节。缓冲操作不持宿主对象 monitor，另一个宿主线程仍可 play/stop/release；但 guest 协作调度是否会被长 write 饿死仍需原游戏线程追踪验证。

`pause` 保留队列；`stop` 同步等待已提交 PCM 播放完成后停止，不偷偷 flush；明确 `flush` 或 `release` 才丢弃未播放队列。`getPlaybackHeadPosition` 来自真实设备 frame position，并在 stop/flush 后设相对基准。双声道音量在写入前分别缩放 PCM，不改原 guest 数组；该机制仅影响后续写入，尚不支持改变已排队音频的音量。当前只支持 STREAM_MUSIC、MODE_STREAM，以及单/双声道 PCM16/PCM8；其他模式明确拒绝。

## 实际测试

运行 `scripts/test-audio-host.ps1`。它独立 javac 编译并运行 `HostAudioProbe`，不会并发 Maven，也不使用原游戏声音。结果在 `research/native/audio-host.json`。

本机实测：

| 项目 | 结果 |
| --- | --- |
| 设备后端 | `com.sun.media.sound.DirectAudioDevice$DirectSDL` |
| 实际打开格式 | 48000 Hz、signed PCM16、stereo、little-endian |
| 实际缓冲 | 3840 bytes |
| 提交的合成数据 | 120 ms digital silence，共 23040 bytes，两次 write |
| 真实设备播放位置 | 5760 frames，匹配 23040 / 4 |
| stop 队列处理 | 最后 20 ms 在暂停状态入队，stop 确实排空后播放位置推进 960 frames |
| 其他检查 | gain 数值转换、pause/flush 状态和位置、release 后拒绝 write 均通过 |

该证据证明设备接收和播放计数推进，不以静音的听感证明音质。原 Vox 音频播放、与 ARM 线程调度的连续配合、设备热插拔、低延迟无卡顿尚未通过完整游戏验证。PCM8 和 mono 目前只有实现，未在这轮设备用例中执行。没有把这些范围描述为已完成。

## 上游依据

实现遵循 [JDK SourceDataLine 的真实缓冲及 write 行为](https://docs.oracle.com/en/java/javase/17/docs/api/java.desktop/javax/sound/sampled/SourceDataLine.html)，并以 [Android AudioTrack 的 stream、pause、stop 与 write 契约](https://developer.android.com/reference/android/media/AudioTrack) 为兼容目标；文中已明确当前宿主实现与完整 Android 行为的差距。
