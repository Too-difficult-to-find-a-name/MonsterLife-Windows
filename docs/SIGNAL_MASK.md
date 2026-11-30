# ARM 信号屏蔽与 Bionic setjmp

原游戏 PNG 初始化中的 Bionic `setjmp` 触发 legacy ARM syscall 126。兼容层现在保存实际 guest 线程信号屏蔽状态，没有用固定返回值跳过它。

`StrictSyscalls` 分别实现 syscall 126 的 4 字节旧接口和 syscall 175 的 8 字节 realtime 接口。rt 的 `sigsetsize` 必须为 8，否则返回 kernel `-EINVAL`。BLOCK/UNBLOCK 更新集合，SETMASK 替换对应宽度；legacy SETMASK 仅替换低 32 位并保留高位，rt SETMASK 替换完整 64 位。SIGKILL 和 SIGSTOP 始终不可屏蔽。`set=NULL` 查询不修改状态并忽略 how；初始 oldmask 必须写出零，而不是留下未初始化的 guest 字节。接口依据 [Linux man-pages](https://man7.org/linux/man-pages/man2/sigprocmask.2.html) 和 [Android/Linux 3.18 signal.c](https://android.googlesource.com/kernel/common/+/refs/tags/ASB-2018-01-05_3.18-n-release/kernel/signal.c) 核对。

主任务的 mask 存在 dispatcher 上，因每次 JNI 主入口会新建 MainTask，不能将其放在临时 MainTask 内。后台线程各有独立 mask，clone 时记录父状态，在线程第一次 trap 时应用继承值；不继承父 pending 集合。输入先读出，再写 oldmask，因此允许输入/输出别名。按 kernel 顺序先应用 set，再尝试写 oldset，故输出指针 EFAULT 不撤销已完成的 mask 修改。

指针范围验证包括 loader 的普通 MemoryMap 和其直接映射、未加入 MemoryMap 列表的主/线程 RW 栈区。实际 Bionic setjmp 使用栈参数的测试发现了后一个边界，现已修正；非法指针返回 `-EFAULT`，避免触发 Dynarmic native abort。

pending 集合不会因更新 mask 被清空。**这不是完整信号投递实现**：如果请求解除屏蔽的位已经 pending，当前执行会明确失败，保留原 mask/pending，而不会声称 handler 已运行。既有 sigaltstack 仍明确返回 ENOSYS；没有加入假信号 handler、伪造 PNG 返回值或替换原 longjmp。

## 实际验证

自写 `runtime.c` 增加 ARM syscall 和 Bionic 调用 fixture，`SignalMaskTest` 的 4 项测试在独立 Java 进程中通过：

- Legacy 查询将初始 oldmask 写为 0，且不覆盖相邻的高 4 字节；BLOCK/UNBLOCK/SETMASK、KILL/STOP 过滤和无效 how/指针 errno 正确。
- realtime 严格宽度、set/oldset 同地址、高信号位、bit31 无符号语义，以及 legacy 更新保留高位通过。
- 真实 ARM/Bionic `setjmp` 保存 SIGUSR1 mask，改为 SIGUSR2 后 `longjmp(env,37)` 实际返回 37 并恢复 SIGUSR1，最后恢复调用前 mask。
- 真实 Bionic pthread 创建/运行/退出/join：子线程观察到继承的 SIGUSR1，独立改为 SIGUSR2；主线程仍为 SIGUSR1，join 返回 0。

同一组测试还实际验证 oldset EFAULT 前 set 已生效、mask 修改不清 pending，以及解除屏蔽 pending 信号时严格拒绝且状态未被清除。最后一项故意产生的异常日志是成功的拒绝测试，不是游戏启动失败。

私有 trace 位于 `logs/signal-mask/{legacy,rt,setjmp,pthread}.jsonl`，脱敏摘要为 [signal-mask.json](../research/native/signal-mask.json)。pthread 退出过程中上游记录一次 munmap protection metadata mismatch 警告；线程、返回值、mask 与 join 断言均通过，但该警告不是已修复的完整内存保护证明。

实际游戏运行 `logs/native-host/20261130-183646-832` 在加入 syscall 126 后越过原阻塞点，父集成运行记录三次 render 返回及原 Gameloft 启动画面。信号模块的成功范围仍限于上述 mask/setjmp/线程实验；不由启动图推断所有信号、完整游戏或长期线程行为已兼容。
