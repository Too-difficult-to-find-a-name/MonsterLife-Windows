# Guest 线程安全点与协作调度

## Android Process 线程优先级

`GuestThreadPriorities` 将 Android `Process.setThreadPriority(I)` 的 -20..19 nice 值关联到当前 guest Task TID（主任务用 emulator PID）。协作 pump 执行前取待运行 Guest task 的最高带优先级，将当前 Windows owner worker 暂时映射至 `Thread.MIN/NORM/MAX_PRIORITY` 区间；pump 结束的 `finally` 恢复 Windows 原优先级。这样适配单宿主线程顺序执行多个 Guest 的实际结构，避免把虚拟 TID 误交给 Windows `SetThreadPriority`。Android 数值与 Windows 档位并非一一等价，也不承诺抢占或实时公平。范围非法时拒绝并记录异常。当前自动化测试覆盖边界和映射表，游戏运行实际调用两次且线程推进到后续社交初始化。

## 0.9.9 实际行为

版本源码核查确认，`UniThreadDispatcher.runMainForResult` 一旦主任务返回非空结果就立即结束调度。短的 JNI/帧入口反复从主任务开始并返回，可能让已经登记的后台任务缺少执行机会。单纯启用 thread dispatcher 并不保证帧间服务 Vox 等后台工作。

`GuestThreadPump` 在完成一次 guest 调用后的安全点服务后台任务：

```java
GuestThreadPump pump = new GuestThreadPump(emulator);
// A completed guest call has passed NativeHost.ensureReturned and StartupTrace.check.
GuestThreadPump.Result result = pump.pump(2);
```

只能在创建该 pump 的同一 host 线程调用，并要求 emulator 未运行、dispatcher 没有当前任务、没有悬挂的主任务。它不能从 JNI/SVC 回调内部嵌套启动 guest。

运行前调用 backend `context_alloc/context_save`，保存整个该后端原生 CPU context，同时记录 Memory 的主栈分配位置。`finally` 中先恢复栈分配位置，再 `context_restore`，最后释放 context，确保后台线程的 TLS、SP、FP 状态不会成为下次主入口的初始状态。

固定 Dynarmic wrapper 的 A32 native context 包含 R0–R15、64 个 FP extension words、CPSR、FPSCR 和 CP15 URO (`c13,c0,3`)。Android Bionic 使用的 TLS 指针由此恢复。它不是整个进程内存快照：线程写入的共享内存应保留，guest 线程退出、等待状态等继续归 dispatcher 管理。这里不声称覆盖未纳入该上游 context 的其他协处理器状态或完整 CPU 特权上下文。

上游还有 pending-only 边界：新线程先放入内部 pending queue，`runThreads` 却在提升 pending queue 之前拒绝空 active task list。pump 在此情形加入一个立即结束、没有 guest 指令的 host 调度 bookkeeping 任务，让上游正常完成提升。它不伪造任何游戏接口返回值，也不读取上游私有队列。

## 真实 AudioTrack write 后让出执行

上游 `AbstractEmulator.emulate` 专门捕获 `ThreadContextSwitchException`，将其中的真实返回值同步到 R0，然后返回 `null`，让 dispatcher 保存并恢复该任务；这不同于普通执行错误。正确接法是：

```java
int accepted = actualAudioTrack.write(bytes, offset, count);
// Log the actual accepted byte count before yielding, if desired.
return GuestThreadPump.yieldAfterHostWrite(emulator, accepted);
```

执行中的 guest 任务会抛出 `new ThreadContextSwitchException().setReturnValue(accepted)`。以后恢复时从 SVC 后的正常指令继续，因此不会重复 host write。没有执行中的 guest 任务时 helper 直接返回真实 accepted 值。

必须先完成真实 write，不能在写入前让出，也不能用 requested bytes 冒充实际 accepted。不要把这类调度异常锁存为兼容层失败；当前 StrictDynarmicBackend 已显式放行该异常。该 helper 适用于这里的 32 位整数 JNI 返回值，不能直接当作双字返回、对象返回或任意 native ABI 的通用实现。

## 时间预算的实际限制

**`pump(ms)` 是协作预算，不是抢占式硬 deadline。** unidbg 只在执行完一轮任务后检查 `runThreads` 时钟，Dynarmic 入口不执行传入的 timeout/count 限制。一个不让出的 ARM 死循环或阻塞 host write 仍然能超出预算；外层独立 worker 的进程 timeout 仍是必要边界。禁止用异步 `emu_stop` 冒充任务正常返回来掩盖这个问题。

独立 fixture 实测中，请求 2 ms 的首轮实际约 **6.67 ms**，两个后台任务均执行并保存到可恢复状态；随后两者完成。这个差异直接证明不能把 `2` 描述成精确切片长度。公平性目前只对会让出的任务成立，不是操作系统级调度公平保证。

## 已执行的独立 ARM 测试

`native-host/fixtures/thread-pump.S` 完全自写，由 `tools/build_thread_fixture.py` 生成独立 `libthreadfixture.so`，没有游戏机器码。`GuestThreadPumpTest` 在单独 Java 子进程中已通过，之后纳入统一 Maven：

- 两个只在 pending queue 中的 ThreadTask 均获得执行机会。
- 每个 ARM 循环调用 host bridge，真实向 ByteArrayOutputStream 写一个字节，再以 accepted=1 让出；恢复后的 ARM 实际读回 1。
- 多次让出后共享计数前进，两个 ARM 任务最终分别返回 77。
- 每个线程通过 ARM MRC 读取到自己的 TLS 指针。
- 每次 pump 后主 R0–R12、SP、LR、PC、CPSR 及 Memory 栈位置与先前逐项一致。
- 后台任务改变 FP/TLS 状态后，主线程通过真实 ARM 指令读回的 TLS、FPSCR、D0、D15、D31 与前值一致。
- 没有后台任务时安全返回；不在 guest 调用中使用 yield helper 时保留整数返回值。

记录在 `logs/guest-thread-pump/result.json`、`trace.jsonl`，脱敏摘要为 [guest-thread-pump.json](../research/native/guest-thread-pump.json)。这些测试不等于已经验证游戏音频所有线程同步、互斥量、futex 或长期播放稳定性。

## 暴露但未修复的 loader 缺口

首版 fixture 只有 `.rel.plt`，缺少可选 DT_RELENT；上游 JELF 使用了不适用于本 ELF32 REL 的默认条目长度，实际首次 PLT 调用跳到未重定位的 `0x102b0`，native callback 记录后进程 abort。此处没有把这个失败改写成成功或宣称已修复通用 loader。

当前 fixture 增加了实际导出的 `pump_write_pointer` 数据指针，产生 `.rel.dyn` 和显式 DT_RELENT=8，测试另核对它确实指向注册的 host SVC。最终 fixture SHA-256 为 `c5aa9e6627bffc5e379a4d5f68f9a166b23688d45a9c7c9d6ed3fb543db9af41`。原游戏已有适用的重定位表；更一般 ELF 支持仍需独立修复并测试上游默认值。
