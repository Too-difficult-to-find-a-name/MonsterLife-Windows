# Windows EGL / GLES2 宿主与 ARM 桥接

2026-11-30。复用项目已有 Android SDK 中的 **Windows x64 ANGLE DLL**，通过 JNA 在 Windows 进程内创建真实 EGL pbuffer 与 GLES2 上下文。没有启动 Android 模拟器，也没有复刻 Glitch。自写 fixture 与原游戏运行证据分别记录：最新原库运行已经显示原版 Gameloft 启动画面，但尚未验证可交互游戏场景。

## 原库首次画面审阅

只读复核 `logs/native-host/20261130-183646-832/` 的 trace、summary 和 `game-frame-2.png`：图片为 1024×768 蓝底白色 Gameloft 图标与文字，具有原纹理的光影细节，确实不是空白窗口、纯 clear 或自写三角形。原 APK 原生库的三次 `GameRenderer.nativeRender()` 均返回；trace 中 framebuffer 捕获随后发生，GL draw 来自原库调用地址。该阶段达到了“原库经 Windows EGL/GLES 适配渲染首个原版启动图”的证据标准，未证明已进入 Monster Life 主菜单或实际游玩。

| 实际运行项目 | 证据 |
| --- | --- |
| 后端 | `StrictDynarmicBackend32`，初始化及 JNI_OnLoad 已返回 |
| 原库 GLES 入口 | 55 种实际调用，详细次数保留在原 summary |
| 绘制 | `glDrawArrays` 1 次、`glDrawElements` 2 次，共 3 次 |
| 纹理 | `glTexImage2D` 1 次，提交 4,096,000 字节原纹理数据 |
| Shader | 28 次 compile 全部成功；18 次 link 全部成功 |
| 成功但有诊断的 link | program 11、15、24、26、28，`info_log_length=104`，均 `success=true` |
| 原图 RGBA SHA-256 | `47426633c1a95a403ce5fb3b53c671a4df81bdcdf449aab3ea43b99f42873acb` |
| PNG SHA-256 | `723345b3476ea4d43d1e913dd386eb8390ecf76a6b44d7bbeab699104ae9d57f`，frame 2/3 相同 |

五份非空 link log 属于成功链接的警告/诊断，不能把它们隐藏或误判为失败。原游戏也实际调用了 `glGetProgramInfoLog` 五次。当前 trace 只保存日志长度，没有保存文本，所以不能进一步断言具体警告内容或完全没有视觉影响。

该次运行最终仍为 **blocked**：三次 render 后，Vox `DoCallbackAT` 后台线程的 JNI array/local reference 出现 NullPointerException。原生库散列未变。原 summary 的 `first_game_frame=false` / 捕获 `game_frame=false` 是运行时保守标记；本次独立视觉审阅结果另存为 `research/native/original-graphics-first-frame-review.json`，不修改历史原始日志。该摘要仅含派生计数与散列；原 PNG、shader、纹理保持在 ignored 本地路径，不加入公开源码。

## 实际验证

`scripts/test-graphics-host.ps1` 编译并运行两个独立自动化测试：

1. `GraphicsHost` 使用真实 shader 编译、program 链接、VBO、顶点属性和 draw call，随后 `glReadPixels`。检查三角形中心为橙红色、背景角点为蓝色，不能用空窗口或仅清屏通过。
2. `GraphicsBridgeProbe` 通过 Dynarmic ARM32 执行注册的 SVC thunk，再进入 `GuestGlesModule`，转调 Windows ANGLE。验证 shader 字符串的 guest 指针表、softfp 浮点参数、超过四参数时的 ARM 栈传参、guest VBO 数据拷贝、像素回写。最新测试实际覆盖 53 种入口：52 种已转发入口（包含合法的 GL 错误负例），另 1 种未实现 `glMapBufferOES` 必须记录明确失败。
3. 新增 2×2 RGBA texture 上传及单像素 `glTexSubImage2D`，32×32 color texture / depth renderbuffer FBO 完整性检查，实际 sampler shader 与 `glDrawElements`（guest ushort 索引复制），读取四象限精确 RGBA。子纹理替换后的四象限为红、绿、蓝、品红，不能仅清屏通过。
4. 故意无效 shader 的 compile status 为 false，真实编译日志非空；含未编译 shader 的 program link status 为 false。该 ANGLE 的失败链接日志可以为空，测试不捏造诊断。无效 `glEnable` 保留 `GL_INVALID_ENUM`，第一次 `glGetError` 返回错误，第二次清零。宿主捕获完成后 PACK_ALIGNMENT 仍为 guest 设置的 8。
5. 新增合法 client vertex arrays：12 字节交错 stride、`glDrawArrays(first=1)`、guest unsigned-byte 索引，以及有偏移的 unsigned-short EBO 索引三条路径均完成精确三角形像素断言。position 位于 guest client memory，归一化 byte color 位于真实 VBO，验证混合来源使用相同的索引基准，且 ARRAY_BUFFER/ELEMENT_ARRAY_BUFFER 绑定保持不变。另验证未初始化 EBO 字节、EBO 越界及 ARM 地址溢出在宿主 draw 前明确失败。

初次实测 renderer 为 `ANGLE (NVIDIA GeForce RTX 5090 Laptop GPU Direct3D11 vs_5_0 ps_5_0)`，新增测试这轮实际选中 `ANGLE (Intel(R) Graphics Direct3D11 vs_5_0 ps_5_0)`，均为 `OpenGL ES 2.0 (ANGLE 2.1.0.b33818b1fe03)`。纯宿主像素 SHA-256 仍为 `1419f5acfc6220ef492d277377d4347a6b5360ac217a04cbc13cc067711bb6bd`；纹理 FBO 为 `9e63344374faab2524b48e2a9d80d2272f02f9f88e8ef97b3591354902e1ebf0`。这些是本机样本，不作为跨驱动逐像素一致保证。

运行结果保存为 [汇总](../research/native/graphics-host.json)。自写测试图和详细结果位于 `build/graphics-host/`。

## 与原库接入

在 ELF 装载前执行：

```java
GraphicsHost host = new GraphicsHost(angleDirectory, 1024, 768);
GuestGlesModule bridge = new GuestGlesModule(emulator, host);
bridge.register(emulator.getMemory());
```

`libGLESv2.so` 的 98 个已审计导入均注册为显式服务入口。多数入口实现了真实 GLES2 转发；**注册不代表 98 个入口都已测试**。四种 OES 3D 纹理调用，以及 `glMapBufferOES` / `glUnmapBufferOES` 当前明确拒绝。不会用返回零掩盖这些功能缺口。

Guest 地址绝不能直接当成 x64 host 指针。桥接为参数数组、shader 字符串、纹理/缓冲区数据和查询输出进行拷贝，64 MiB 单次传输上限。`glVertexAttribPointer` 现在同时跟踪 client 指针与实际 VBO 偏移；查询参数的输出形状未知时仍拒绝。

client arrays 在 draw 时，根据启用属性的 size/type/stride 与实际顶点最小/最大索引复制所需 span。`DrawArrays` 的 first 和 `DrawElements` 的索引统一减去最小索引，混合 VBO 属性同步偏移，draw 后恢复 VBO 原始属性指针和绑定；使用真实 host client memory，不伪造游戏 VBO。保留每个 client 属性的 JNA Memory 引用直到后续替换，以免驱动保存的指针失效。纯 VBO draw 保留直接路径。

EBO shadow 记录 BufferData/SubData 实际初始化字节；null BufferData 仅分配，不能凭 Java 的零初始化假设索引为零。读取未初始化或越界范围明确停止。宿主 buffer 操作错误会被保存至桥的 GL error 队列，只在 guest `glGetError` 时返回；失败的 buffer 提交不更新 shadow。测试确认此前的真实 GL 错误跨 shadow 更新后仍可见且不重复。此机制没有宣称完整覆盖 GL 扩展、多个上下文或所有缓冲状态组合。

**必须检查失败状态。** 实测 unidbg 可能记录 host callback 异常后，向调用方返回 `-1`，而不把异常继续抛至 Java 驱动。因此 `bridge.state.lastFailure` 是持续保留的错误记录；每个游戏启动阶段返回后，主宿主必须检查它并将该阶段判失败。不得将返回控制权当成 GL 成功。服务返回的 `0` 仅用于 C `void` 调用的无意义返回寄存器，真实 GL 错误状态由 ANGLE 保留并通过 `glGetError` 返回。

## 追踪与捕获接口

- `bridge.state.setTraceSink(Consumer<Map<String,Object>>)` 提供 `gles_call`（入口、调用次数、guest LR）、`gles_shader_result`（真实 compile/link 状态及日志长度）及 `gles_bridge_failure`。测试日志位于 `build/graphics-host/gles-bridge-trace.jsonl`。默认不设置 sink；原游戏日志应写入本地 ignored logs。
- `bridge.state.diagnostics()` 返回调用次数、draw 数量、纹理提交次数/输入字节数、编译链接结果和持续错误。最新 fixture 为 5 次 draw、3 次 texture 提交、20 字节源数据；空指针分配纹理存储计一次提交但不计输入字节。计数表示已提交宿主调用，不能自行当作驱动成功或原帧证据。
- `host.capture(path,width,height)` 捕获**当前绑定 FBO**，调用方须传入实际尺寸，返回 FBO ID、viewport、像素 SHA-256 等，并恢复 PACK_ALIGNMENT。它不改变 framebuffer 绑定。捕获会调用 `glGetError` 检查 readback，故应在已完成 guest 阶段的检查点使用，不应插入任意 guest 调用之间。`game_frame=false` 必须保持至原画面独立核验。
- 自写 probe 的 GLES 返回值现在按 32 位 R0 读取。unidbg 的 `Number.longValue()` 可能包含未定义 R1 高半部，曾导致零 GL 错误被误报为 `0x100000000000`；修复测试驱动后真实 API 错误传播验证通过。

## 范围和剩余问题

- 采用真实 EGL pbuffer，不包含用户可操作的 Windows 窗口、交换链或 Android Surface 生命周期。
- 纹理压缩格式支持由实际 `glGetString(GL_EXTENSIONS)` 返回；不能为了选中 OBB 中某份资源而伪造 extension。
- GLES2 的部分常见标量、缓冲、shader、uniform、纹理调用已有参数桥接代码，但只有测试报告列出的调用得到执行覆盖；扩展函数、上下文切换、多个线程、映射缓冲区尚未完成。client array 已有上述三类 draw 测试；其他 type、稀疏索引/极端 stride 组合尚未逐项执行覆盖。
- 已审阅原游戏 render 产生的 Gameloft 启动画面；可交互游戏场景、后续资产、长期帧循环与完整视觉一致性尚未验证，不能将启动图扩大为完整移植成功。
- 复用的 DLL 已在本项目工具链内，记录 SHA-256；没有把它们或原游戏资源加入公开源码候选。独立干净 Windows 分发仍需固定可分发的 ANGLE 依赖来源和许可清单。

## 上游依据

ANGLE 官方说明 Windows 上的 EGL/GLES 与 D3D 后端及 renderer 选择方式：[ANGLE 开发说明](https://github.com/google/angle/blob/main/doc/DevSetup.md)。JNA 用于宿主函数调用：[Function API 实现](https://github.com/java-native-access/jna/blob/master/src/com/sun/jna/Function.java)。Guest 服务复用 unidbg 的 `VirtualModule` / `ArmSvc`，不自行实现 ARM 指令翻译。
