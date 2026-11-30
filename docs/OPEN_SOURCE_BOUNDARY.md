# 工具源码候选与公开边界

The public repository contains the source for the Windows host, author-created tooling, tests, documentation and selected test summaries. Game packages and private run evidence are kept in the development workspace.

## 导出规则

`tools/export_portlab_sources.py` 使用精确文件允许清单。它逐一列出本轮自写 portlab、Dynarmic 探针、Ghidra 脚本、ABI 审计、PowerShell 入口、测试及相关文档，**不递归复制项目、assets、original、runtime 或 research**。

原生启动阶段将自写 `native-host/` Java 宿主、合成 C fixtures、Maven 描述、构建/测试/汇总脚本及启动文档加入同一精确清单。仍不复制 Maven 缓存、平台 libc/libm、ANGLE/Dynarmic DLL、详细启动 trace 或 JSX/JADX/Ghidra 生成物。新候选使用 `--output build/native-host-open-source-candidate`，保留旧候选不覆盖。

七份实验报告只通过固定模式提取摘要。原五份允许通过/失败状态、用例数量、样本 SHA-256、ELF 类型、符号/重定位计数及启动里程碑布尔值；新增 `async-startup.json` 与 `android-offline-push.json` **只导出计数和布尔值**。不复制原始 JSON 的全部字段；函数体、失败信息中的汇编、IR、寄存器/内存快照、测试载荷、下载产物和工具输出都不进入摘要。完整符号/重定位清单也不随候选打包。

异步阶段的精确清单包含自写任务队列、Guest 回调和线程泵、通知状态、Bundle、音频适配、JNI 非虚调用及 Task 局部引用管理、信号测试、独立测试 fixture、Android 断网观察工具和相关文档。引用第三方包名的 JNI 扩展仍是本项目自写适配，未复制整个 unidbg 实现。参考观察工具依赖另行准备的本地 AVD 和私有运行组件；不会因为工具需要这些输入而导出磁盘副本或整个 runtime。

异步摘要排除 `run`、完整 failure、graphics/device 字符串、PCM、capture 路径/像素和人工 review-note；Android 摘要排除平台串号、网卡列表、日志目录、观察脚本输出与原始时间序列。仍保留各次实验回调/重试/错误分类计数及原文件是否未变的布尔验证。`compatibility_repair_window_bytes` 和 `original_library_profile` 明确区分未修改基线与有界兼容派生运行，二者矛盾会拒绝导出。

原始 APK/OBB、游戏 `.so`、反编译伪代码、从游戏提取的 ARM 指令、翻译后的 IR/ASM/对象/DLL，以及第三方依赖发行包均不在允许清单内。精确允许的自写 ARM `.S`/C fixture 和有界修复配方是本项目工具源码，不是从原游戏恢复的函数体；生成的游戏派生库仍禁止导出。自写脚本中引用函数名、样本摘要及上游下载位置，只是用于本地识别与重复实验；不随脚本提供原游戏内容。

导出器还检查允许路径的内容能按 UTF-8 读取、不含 NUL、不以常见二进制文件头开头，并拒绝符号链接/目录连接。它不能自动判断所有文本的版权或来源；人工审阅仍是发布前的必要步骤。

## 使用

在原项目根目录运行：

```powershell
python -B tools/export_portlab_sources.py --self-test
python -B tools/export_portlab_sources.py --check
python -B tools/export_portlab_sources.py
python -B tools/export_portlab_sources.py --verify-candidate build/portlab-open-source-candidate
```

默认输出到 `build/portlab-open-source-candidate/`。可以用 `--output` 指定项目 `build/` 下的另一个候选目录。若现有候选与本次内容完全一致，会验证并返回 unchanged；若已有内容不同，则拒绝覆盖，保留原文件并要求使用新的候选目录。工具不会递归删除已有目录。

候选生成自己的 README、严格 `.gitignore` 和逐文件 SHA-256 清单。候选中的说明明确：需要使用者自行提供匹配的原始包，依赖由固定版本安装脚本下载，实验通过不等于游戏移植完成。

## 已执行的边界测试

`--self-test` 在独立临时目录使用合成文本，无需游戏文件。实测通过：

- 在自写代码目录放入 `.dll`、`.ll`、`.apk`、未知 `.py`、`.asm`、未知 `.json` 共六份文件，全部不被收录。
- 在报告的 code、IR、instructions、memory 等字段放入合成标记，字段投影后未进入任何摘要。
- 向已导出的候选加入额外 DLL，清单验证拒绝。
- 把允许路径中的 `.py` 换成带 ELF 魔数的合成文件，源文件验证拒绝。
- 正常候选的文件集合、大小和 SHA-256 验证通过。
- 新异步/Android 摘要中注入私有路径、令牌、PCM、截图和 review-note，全部被丢弃；递归验证所有导出值均为计数/布尔。
- 把布尔字段替换为字符串、计数字段替换为 bool，模式校验拒绝。
- 在源文件变化后尝试重复导出到已有候选，明确拒绝且逐文件验证旧候选字节未变。

这些测试验证导出边界与完整性，不能证明所有文件自动具备可发布许可，也不能抵御有人同时恶意修改审计脚本和清单。

## 发布前仍需确定

Dependency versions and upstream notices are listed in [THIRD_PARTY.md](THIRD_PARTY.md). A binary release that bundles additional components requires its own review.

文档中有指向本地完整报告、私有详细产物或其他项目文档的链接；源码候选可能不含其目标。公开整理时应明确其本地生成方式或修正文档链接，不应为填补链接而把整个 research、build 或原始游戏包复制进仓库。
