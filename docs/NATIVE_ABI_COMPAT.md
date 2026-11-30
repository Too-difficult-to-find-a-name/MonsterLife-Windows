# 原生 ABI 与 Windows 兼容接口清单

2026-11-30 对当前固定哈希的 AGMOD 1.1.5 三个包执行了只读审计。结果是 **一个 ARMv7-A、32 位、小端、EABI5 的 ELF 动态库**。这里只报告静态事实和审计工具实测，不把接口分类当作兼容层已实现。

## 扫描覆盖与复验

`tools/audit_native_compat.py` 用 Python 标准库逐一读取 APK/OBB 中每个非目录成员的前四字节，不依赖 `.so` 后缀。三个 ZIP 共 4,727 条记录，其中 498 个目录、4,229 个文件；发现一个 ELF，位于 APK 的 `lib/armeabi-v7a/libMonsterLife.so`。主、补丁 OBB 的顶层成员均未检出 ELF。没有递归解码不透明资源容器，因此不作“任何嵌套数据都不含代码”的断言。

包在扫描前核对固定 SHA-256，扫描后再次计算并核对未变。成员库 SHA-256 为 `c7334f205a3bdf019e72e1e5877819c242cc979677af01bd359b8bc5544ee297`，与此前独立 ELF 检查一致。工具只输出元数据，不输出原版指令、反编译内容或资源字节。

```powershell
python -B tools/audit_native_compat.py
python -B tests/verify_native_audit.py
```

实测结果：13 项对账与非法输入拒绝检查通过；再次运行生成的五份审计产物逐字节相同。对账使用此前独立解析器的符号、依赖及重定位统计。此验证不执行原游戏，也不验证任何 Windows API 适配行为。[验证记录](../research/native/native-audit-validation.json)

## ABI 结果

| 项目 | 实际解析结果 |
| --- | --- |
| 文件 | 18,148,219 字节，ELFCLASS32，little-endian，ET_DYN，EM_ARM，OSABI 0 |
| ARM 标识 | `e_flags=0x05000002`，EABI5；`.ARM.attributes` 的 CPU name 为 `7-A`、CPU arch=10、profile=`A` |
| 指令/浮点声明 | ARM ISA、VFPv3；未出现 Thumb 属性，定义函数符号中置 Thumb 位的记录数为 0。这不是完整指令覆盖检查 |
| 浮点调用约定 | base AAPCS：浮点参数通过核心寄存器/栈约定传递。硬/软浮点 ABI 标志均为 0，按 AAELF32 意味 base；不表示没有硬件浮点指令 |
| 符号 | `.dynsym` 共 31,320 条，含空符号；27,823 条已定义 FUNC 记录；332 条有名未定义记录；30,985 条可导出记录。别名可共享地址，不能视作独立函数数量 |
| JNI | 56 个 `Java_` 导出，加 1 个 `JNI_OnLoad`；单独列为 Java→native 边界，不计入 332 个 import |
| 数据导入 | `_toupper_tab_`、`__sF`、`_ctype_`、`_tolower_tab_`、`__stack_chk_guard`；不能以同名宿主对象直接替换 |
| 重定位 | 49,964 条：R_ARM_RELATIVE 49,611；R_ARM_JUMP_SLOT 327；R_ARM_GLOB_DAT 16；R_ARM_ABS32 10 |
| 异常展开 | `.ARM.exidx` 有 32,747 个 8 字节记录；本轮未解码其异常语义 |
| 版本/调试 | 无 `.gnu.version*` 节；无 `.symtab`、DWARF 调试节 |
| 依赖 | `libstdc++.so`、`libGLESv2.so`、`liblog.so`、`libc.so`、`libm.so`、`libdl.so` |

ARM 架构属性描述构建需求；浮点调用约定和浮点指令集是不同维度。解释依据为 [Arm ELF ABI](https://github.com/ARM-software/abi-aa/blob/main/aaelf32/aaelf32.rst) 和 [Arm build attributes](https://github.com/ARM-software/abi-aa/blob/main/addenda32/addenda32.rst)。这两份规范支持格式解读，不能代替本游戏的执行测试。

输出同时保留 PT_LOAD 等程序头布局、全部动态符号名称/地址/大小/绑定、全部重定位位置/类型/符号关联。REL 类型的隐式 addend 未在此审计中从目标内存解码，不能直接将 CSV 当作可用加载器。

## 兼容接口分类

自动分类基于明确名称集合或前缀，并逐行记录依据；未知接口保留 unknown，不生成自动成功的空实现。**当前 389 行接口清单全部为 unimplemented**：332 行 native→host 导入和 57 行 Java→native 导出。

| native→host 类别 | 数量 | 适配时必须验证的行为 |
| --- | ---: | --- |
| 图形 | 98 | GLES2/扩展能力、状态机、访存、纹理/缓冲区对象 |
| 线程 | 30 | pthread 结构布局、TLS、同步、回调；包括 29 个 pthread 名称和 sched_yield |
| 文件系统/stdio | 39 | 路径、文件句柄、guest FILE/结构布局、errno |
| libc/Bionic | 90 | 32 位指针、字符分类数据对象、内存边界、ARM varargs |
| 数学 | 21 | softfp 调用约定与浮点边界行为 |
| 时间 | 14 | guest 时间结构、单调时钟与测试中的可控时钟 |
| 网络 | 20 | 断网表现、socket 结构和错误码；不模拟不存在的在线服务 |
| 进程/信号/环境 | 15 | guest 生命周期、信号与环境；不能盲目调用 host exit |
| C++/异常运行时 | 2 | ARM 异常展开和对象析构注册；不能直接换用 Windows C++ ABI |
| Android 日志 | 3 | 日志格式、ARM 可变参数封送 |

没有直接音频 ELF import **不代表没有音频依赖**。原始库有 `android/media/AudioTrack` 和 `getMinBufferSize` 字符串，以及 Vox Android 驱动符号；应继续分析通过 JNI 调用的播放、暂停、缓冲及回调接口。这些字符串只证明静态线索存在，不证明某个调用已在本次运行。

出站 JNIEnv 函数表调用、动态 JNI 注册以及 Java 侧行为尚未完整枚举。`DT_NEEDED` 只能给出依赖库集合，不能单凭本轮静态表断定每个 import 在 Android 上最终由哪一个库提供。兼容清单因此保留 actual_provider=unresolved。

## 产物与公开边界

- [ABI 总表](../research/native/native-abi.json)
- [全部动态符号 JSONL](../research/native/native-symbols.jsonl)
- [全部重定位 CSV](../research/native/native-relocations.csv)
- [兼容 API JSON](../research/native/compat-api.json) / [CSV](../research/native/compat-api.csv)
- [只读审计工具](../tools/audit_native_compat.py) / [集成复验脚本](../tests/verify_native_audit.py)

元数据清单不是游戏源码。发布时可以提供自写扫描器、接口分类规则和复验步骤；不要把 APK、OBB、ELF、原始内存、指令翻译产物或反编译内容加入公开仓库。该审计不会写入任何原始包，也不涉及 DRM、授权流程或规避措施。
