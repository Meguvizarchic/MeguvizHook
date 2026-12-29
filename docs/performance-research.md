# 性能研究与验证边界

MeguvizHook 使用所选框架执行 Hook。SDK 的优化目标是减少不必要的分发、参数处理和诊断传输开销，同时保留回调、异常、关闭和在途调用合同。现有证据不足以承诺相对原生框架接口的通用性能提升；具体结果取决于框架、Android Runtime、工作负载和接入方式。

## 1.2.0 本轮状态

Ref 桥已经接入 `BatchMemberResolver`：默认解析器和 `withHierarchy` 在一次 `installAll` 内复用 scope；
`isCurrent` 一次探测后使用现代入口。长期会话默认保留 CACHED；RAW_IF_AVAILABLE 是显式选择，
不创建 binding，也不缓存查询结果。自定义访问策略的筛选/导出合同保持不变。

| 范围 | 当前结果 | 说明 |
|---|---|---|
| Ref 桥主机合同 | 59 项 + 同编译品 Ref 1.0 兼容 3 项通过 | 原测试和现代模式分开记录 |
| Ref R8 修复 | 冷枚举统一为 Member[]；热成员表命中不增加复制 | 原压缩包在 ART 加载类即可复现 VerifyError；修复真实源码，未用全局禁用优化掩盖 |
| API33 ARM64 | Debug/R8 Release 的 method/field/constructor、Ref 默认批次、RAW/CACHED 与关闭通过 | Dex JNI + Ref + Hook fake；不是框架实际拦截 |
| 固定 Dex 桥 | 批结果复制后 Ref exact 绑定，来源保持 UNVERIFIED | 合成 queryAndBindBatch 是本轮新增便利入口，不增加唯一性/新鲜度保证 |
| 诊断编码会话 | BatchTraceTransport.newSession 显式复用缓冲 | 本轮新增，专项结果独立记录；旧 sender 默认行为保留 |

最终修复 Ref 下的小型同语义 ABBA 探针（JDK17、单线程、20 个 String 描述符）：

| 路径 | 旧桥 | 本轮桥 | 判读 |
|---|---|---|---|
| 默认批次解析 | 134.8 µs、339,240 B/批 | 75.2 µs、50,221 B/批 | 主要减少重复枚举与 scope 工作；不含框架安装 |
| 重复会话 | 29.1 µs、11,016 B/20 次 | 25.5 µs、11,016 B/20 次 | 默认缓存分配保持；时间只作本探针观察 |

这不是 JMH 或 ART 性能资格。早期把所有会话强制改 raw，重复热查询反而更慢且分配更多，
因此没有将它设为默认。已知 Member 的宿主可直接安装，不必为获得“联合能力”再次扫描和绑定。

本轮批帧会话另做了 JDK17 JMH：2 forks，2×300 ms 预热、3×300 ms 测量，并使用 gc profiler。
相同 128 条记录、线路字节和确认前缀下：

| writer 所有权 | 逐次 sender | 复用 Session | 分配（旧 → 新） |
|---|---|---|---|
| 独立数组 owned | 47.00 µs/批 | 36.96 µs/批 | 187,361 → 56,121 B/批 |
| 同步借用 sliced | 42.58 µs/批 | 34.56 µs/批 | 136,393 → 5,153 B/批 |

复用以每个显式 Session 保留少于 68 KiB 字节缓冲为代价；普通 writer 仍取得独立数组，
切片 writer 的借用期仍止于调用返回。运行较短，这些数值用于判断局部编码取舍，
不代表 ART/Binder 结果，也不说明 IPC 次数或线路流量进一步下降。

本轮新增入口的最终样例/压缩/设备结果应随其具体候选留证；旧消费者通过不自动覆盖新入口。
历史 JMH 数据如下，属于当时源码与负载，不能直接套到本轮新制品。

## 已实现的设计

- 常量替换提供不创建调用帧的专用通道；关闭状态检查和在途调用计数仍然保留。单 before、单 after 和 around 路径按各自合同减少不必要的包装。
- `NO_ARGS` 不向后端请求参数数组；`READ_ARGS_VIEW` 借用调用期槽位稳定的只读视图，但底层框架仍可能复制参数。需要入口槽位快照或修改参数时，应选择相应形状。
- 多目标安装按已知位置关联计划与回执；跨目标安装不承诺原子性。可选的并行预解析在提交前重新核验身份，是否提升吞吐取决于解析器、线程和实际负载。
- 诊断支持显式批量、RAW 回退和可选压缩会话；所有传输均由调用方选择、配对并提供后台执行。压缩或批量可能增加小记录、低压缩率数据的成本。
- 可选 Ref 桥在安装期解析目标，并可显式复用与 loader、代码代次绑定的会话；它不参与普通 Hook 回调，不能因为缓存命中就推断全 DEX 覆盖。

## 第 3 轮优化（当前开发源码，尚未发布）

缩小每次调用创建的对象：提前结果与 `proceed` 结果共用一个字段，after 阶段的结果直接存入调用帧。公开 API 与回调合同
不变。以下为宿主 JDK 17 x86-64 上的 JMH，分配在关闭逃逸分析时测得，不是 ART、真实框架或设备证据。

| 形状 | 分配（旧 → 新） | 回调调用点多态时的时延（旧 → 新） |
|---|---|---|
| 单 before `NO_ARGS` | 64 → 56 B | 16.6 → 15.7 ns |
| 单 after | 96 → 72 B | 21.1 → 18.3 ns |
| before + after | 144 → 104 B | 26.2 → 23.6 ns |
| `AROUND` 一次 proceed | 88 → 80 B | 19.2 → 18.3 ns |

全部形状、噪声说明与限制见[热路径第 3 轮](research/hotpath-round-3.md)。

## 第 2 轮优化（已纳入 1.2.0）

同样分三条线并行，另加安装期批量。数字均为宿主 JDK 17 x86-64 上的 JMH，不是 ART、真实框架、Binder 或
设备证据。

| 方向 | 主要改动 | 宿主测量（旧 → 新） | 详细记录 |
|---|---|---|---|
| 安装期 | `installAll` 与可选 SPI `BatchMemberResolver`：同一次调用内按类复用加载结果与声明成员表，loader 或 epoch 变化即重开，不跨调用、不缓存未找到 | `java.lang.String` 上 20 个描述符 Hook：79.3 → 23.0 µs，321 → 75 KB；`java.util.Collections` 上 89.9 → 54.9 µs | 本节 |
| 每次调用的适配器 | 可选 flyweight 链传输（`spi.ChainAccessor`、`CoreChainBridge`）：101/102 不再每次分配 `Chain10xInvocation`，`READ_ARGS_VIEW` 不再分配视图 | 回调调用点多态时 before NO_ARGS 27.1 → 23.6 ns、88 → 64 B；`READ_ARGS_VIEW` 112 → 64 B；before + after 46.3 → 40.2 ns | [热路径第 2 轮](research/hotpath-round-2.md) |
| 多线程在途计数 | 观察到租约重叠后改用按线程填充的计数单元；无争用快路径仍是一次原子加 | 同一注册 8 线程：常量替换 565.5 → 27.2 ns，单 before 418.7 → 43.0 ns，AROUND 391.3 → 52.4 ns；单线程持平 | 同上 |
| 投递延迟 | 可选 `WaitExpiry.DEADLINE`：观察等待到期时安排一次普通评估 | 5/20/16 单条记录加信号：p50 22.7 → 20.1 ms，p99 25.2 → 20.5 ms | [传输第 2 轮](research/transport-round-2.md) |
| 诊断编码 | 非 ASCII 消息分块写入；可选 `SlicedRecordWriter` 免去最后一次复制；`TraceBatchDispatcher` 每次提交少两个对象 | unicode 记录 7816 → 6160 B；128 条批帧发送 187 → 136 KB；切片发送 CPU 时间 0.69–0.95× | 同上 |
| Ref 多线程调用 | MeguvizRef 的既有性能迭代（现纳入 1.2.0）：观察到竞争后分段准入，close 按字交接排空，jcstress 与变异检查覆盖 | 一个作用域 2/4/8 线程计划调用 106/228/725 → 19.1/19.4/28.9 ns；单线程与作用域开关不变 | MeguvizRef `docs/performance.md` |
| Ref 安装批量 | 同一作用域内复用最近成员表、精确描述符按发起加载器缓存类型 | 一个作用域 20 个精确描述符 23.8 → 16.7 µs | 同上 |

安装期改动的依据：HotSpot 的 `getDeclaredMethods()` 每次返回全部 `Method` 的新副本
（[JDK 17 `Class.copyMethods`](https://github.com/openjdk/jdk17u/blob/master/src/java.base/share/classes/java/lang/Class.java)），
ART 每次按隐藏 API 规则过滤并分配新的镜像（[AOSP java_lang_Class.cc](https://android.googlesource.com/platform/art/+/refs/heads/main/runtime/native/java_lang_Class.cc)）。
模块启动时同一个类上的 N 个 Hook 因此复制 N 次成员表。批次只在一次 `installAll` 内、同一 loader 与 epoch
下复用正向结果，与 ADR-0001 §1 的缓存键要求一致；它依赖 epoch 单调不回到旧值。独立审查提出的问题
（合同文字、DSL 中带 owner 的 `hook` 会被静默丢弃、批次打开/关闭失败的处理、测试覆盖）已在提交前修正。

评估后未做：同目标多个注册的自动融合（早退、before 失败、形状、PROTECTIVE、跨模块优先级与生命周期都不等价，
设计说明见热路径第 2 轮 §4）；时间轮（每个 poller 最多一个到期评估，STPE 堆的代价可以忽略）；接收端切片写入；
该历史轮次尚未包含 Ref 桥安装批量；这一差额现已在 1.2.0 中完成，见本页开头。

下一轮候选：在真实 101/102 框架与设备上复测（B01–B08，尤其多个 Binder 线程命中同一 Hook）；
显式的同目标 Hook 组。frame 与单 after 结果槽的大小已在第 3 轮处理。Ref 现代访问与批次已完成，不再列为未来任务。

## 第 1 轮优化（当前开发源码）

本轮分三条线并行：分发热路径、诊断传输、MeguvizRef 与桥。所有数字来自宿主 JDK 17 x86-64 上的
JMH，只说明同一宿主上新旧实现的相对差异，不是 ART、真实框架、Binder 或设备证据。

| 方向 | 主要改动 | 宿主测量（旧 → 新） | 详细记录 |
|---|---|---|---|
| 后端参数 | 101/102 按 `getArg(i)` 逐槽填一个数组；`READ_ARGS_VIEW` 改为按下标读取的视图。Vector 的 `getArgs()` 每次复制列表 | 2 参数取值 16.7 → 3.3 ns，72 → 24 B | [热路径第 1 轮](research/hotpath-round-1.md) |
| 通用分发 | 通用计划通道走直接值传输，不再每次分配 `DispatchResult`；多回调 after 的调用与结果视图合并；`MUTABLE_ARGS`／`AROUND` 首次访问参数槽时才取参数；`BoundPlan` 绑定期预计算 | AROUND 76.8 → 28.7 ns；before + after（读参）70.2 → 53.7 ns，280 → 192 B | 同上 |
| 诊断编码 | JSONL 与批帧直接写入一个预估缓冲区；接收端单次读取、不克隆整帧；线格式逐字节不变 | JSONL 小记录 659 → 283 ns；128 条批帧编码 177 → 100 µs | [传输第 1 轮](research/transport-round-1.md) |
| 诊断队列 | tracker 一次加锁取快照，`drainTo` 移除确认前缀 | 128 条待发 `tryDeliverBatch` 4348 → 490 ns | 同上 |
| 投递延迟 | 可选 `TraceBatchPoller.requestPoll()` 与 `CaptureSignal` 唤醒；默认行为不变 | 捕获到确认 p50 1027 → 21 µs（轮询 2 ms、门槛 1）；失败路径每次约多 0.3 µs | 同上 |
| Ref 解析与调用 | 调用计划无锁准入；作用域内成员表缓存；描述符单次校验；缓存命中无锁 | 计划调用 38.7 → 16.7 ns（4 线程 995 → 229 ns）；同一作用域 8 个结构查询 53.2 → 10.9 µs | MeguvizRef `docs/performance.md`（历史开发迭代，现统一版本为 1.2.0） |
| Ref 桥 | 导出前按 JVM 描述符保守预筛；排序键只算一次 | 安装期，未单独测量 | [桥接说明](../hook-ref-bridge/README.md) |

易用性：`beforeArgs`、`beforeMutableArgs`、`afterArgs` 让回调直接拿到读写参数的调用类型，并自动选择
形状；接入步骤见[接入指南](integration-guide.md)。它们在构建 spec 时创建一个收窄类型的适配器，宿主测量
（回调调用点多态）中每次调用多约 2 ns（`READ_ARGS_VIEW` 33.2 → 35.0 ns，`MUTABLE_ARGS` 29.7 → 32.1 ns），
不增加分配；对延迟极敏感的目标仍可使用普通回调加显式 `access(...)`。

评估后未采用：只在写过参数时才把数组传给下游（违反 ADR-0001 §2 已冻结的槽位共享语义，且 Vector 上
`proceed()` 与 `proceed(args)` 成本相同）；`ENTRY_SNAPSHOT` 单数组；`READ_ARGS` 延迟取参（破坏 HotSpot 标量
替换且 ART 无收益）；改变 `inFlight` 计数语义（单线程 LongAdder 更慢）；把 Ref 计划切换到 MethodHandle
（异常、转换与调用者语义不同，Android 运行时不能依赖 LambdaMetafactory）。

下一轮候选：在真实 101/102 框架上用 B01–B06 复测；`inFlight` 多线程争用；`Chain10xInvocation` 每次调用的
24 B 适配器；等待到期的定时评估。以上是历史轮次的候选列表，Ref 现代访问不再是待实施项。

## 生命周期与通信约束

关闭请求、已认领工作退出、框架入口恢复和物理释放是不同状态。安装和替换期间的外部回调仍可能与调用方或框架形成等待环；非等待关闭请求只提供协调入口，不自动执行清理，也不证明所有锁环已消除。参见[显式请求关闭](close-request.md)与[热重载接入](hot-reload-102.md)。

批量传输只确认接收方约定的连续前缀，不等同持久化。发送异常可能发生在外部副作用之后；显式重试可能重复。同步 Binder 仍会阻塞调用线程，帧大小限制也不能保证共享事务缓冲一定有空间。参见[异常诊断与远程传输](remote-diagnostics-102.md)。

## 研究依据

- [AOSP ART 逃逸分析](https://android.googlesource.com/platform/art/+/1755ad0062e97d0e358c65600fd5e51b40b85d95/compiler/optimizing/escape.cc)说明对象能否消除依赖于运行时对逃逸和副作用的分析；源码层包装数量不能直接作为设备分配结果。
- [OpenJDK JMH 循环示例](https://github.com/openjdk/jmh/blob/master/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_11_Loops.java)和[死代码示例](https://github.com/openjdk/jmh/blob/master/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_08_DeadCode.java)说明预热、结果消费和循环优化可能影响测量。
- [AOSP Binder 线程模型](https://source.android.com/docs/core/architecture/ipc/binder-threading)说明跨进程同步调用和持锁调用的约束；[事务过大说明](https://developer.android.com/reference/android/os/TransactionTooLargeException)说明并发事务共享有限缓冲。
- [Java Deflater 合同](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/zip/Deflater.html)定义了可复用压缩状态的重置与释放；每帧仍需遵循配对格式、限制和校验合同。
- [WeakHashMap 合同](https://docs.oracle.com/javase/8/docs/api/java/util/WeakHashMap.html)不保证通过值间接持有的 key 可回收；反射对象和查询对象的 loader 生命周期必须显式管理。
- [Java FFM API](https://openjdk.org/jeps/454)的桌面 JDK 支持不等于 Android ART 提供相同接口；跨 JNI 的额外转换和调用成本需要独立评估。

## 验证边界

仓库提供 JVM 合同测试、后端接口替身测试、公开 API 检查、Android lint 和样例构建。它们覆盖对应测试路径，不自动证明真实框架的回调行为、Android 设备兼容、Binder 端到端可靠性、持久化或性能提升。性能配置及工作负载说明见[性能测量协议](../work/performance/workloads.md)。

正式比较应使用相同工作负载、语义、框架和设备条件，区分注册、回调、批量传输和持久化成本；异常、原方法调用次数与对象身份等合同必须一并检查。未验证的结果不应外推为全局性能结论。
