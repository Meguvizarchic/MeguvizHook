# ADR-0004：可选联合定位、共享静态工作与独立运行时所有权

状态：边界决策接受；高级协调能力仍为后续设计。日期：2026-11-10。生产制品统一版本：1.2.0。

本 ADR 约束 DexMeguviz、MeguvizRef 与 MeguvizHook 的协作方式，不新增强制家族核心、通用查询语言或第二个 Hook 执行器。
当前可用的接入步骤见[联合指南](../integration-guide.md)，已有回调与生命周期语义继续以 ADR-0001/0003 为准。

## 当前能力与后续范围

| 状态 | 范围 |
|---|---|
| 已有基础 | 直接 Member 安装、描述符安装、逐项回执、installAll、Ref 精确绑定与 scope、Dex 自有 snapshot/job/batch |
| 1.2.0 已接入 | Ref 桥批次 scope、一次探测的现代访问、默认 CACHED 与可选 RAW；固定结果 bindBatch；真实 Dex 查询后 Ref 绑定 |
| 本轮新增入口 | queryAndBindBatch 合成既有查询与绑定；BatchTraceTransport 可选编码会话；各自专项验证单列 |
| 后续设计 | Managed 决策票据、带 owner 的提交/激活协议、受控动态跟随、跨调用静态 job 合并与一致性域 |

“一个新方法可以调用”不表示后续所有保证同时成立。当前 Dex 桥的 `BOUND` 不是唯一性或来源许可，
`origin()` 保留 UNVERIFIED；Ref `isCurrent` 只是一个时点的检查。后续若增加受管模式，必须另行完成激活协议。

## 1. 数据面保持短，控制面管理生命周期

| 位置 | 负责什么 | 避免什么 |
|---|---|---|
| Hook 调用数据面 | 参数/结果、一次下游调用、准入与在途计数 | 在回调内扫描 DEX、阻塞 Binder、建立服务或执行异步解析 |
| Dex 静态数据面 | 内容、来源 occurrence、静态查询、原生 batch 与事实缓存 | 借扫描结果认证当前 JVM 定义或执行许可 |
| Ref 绑定 | 在当前 loader 下精确解析、访问策略、scope 与元数据复用 | 把便携描述符当成跨 loader 的对象身份 |
| 可选控制协调 | 输入快照、预算、等待者、选择、安装所有权与失效处理 | 复制三库现有执行引擎或建立强制全家族服务定位器 |

控制面调用 provider、backend、用户 verifier 或 IPC 前释放自己的短状态锁；返回后核对 reservation、代次和关闭状态，
再发布结果或清理晚到资源。这是后续生命周期重构需要满足的协议，不是当前 synchronized 安装入口已经全部实现的声明。
默认 Direct 装配保持独立；需要联合定位的消费者才选择桥。

## 2. 版本对齐与能力协商分别处理

Maven 1.2.0 是制品对齐，不替代 Provider SPI、证据格式、native ABI 或后端能力版本。
API 的调用方与实现方承担的兼容风险不同；已有接口新增抽象方法需要单独验证旧实现者。
这是 [OSGi 对消费者与提供者的区分](https://docs.osgi.org/whitepaper/semantic-versioning/030-background.html)
对本项目的直接启示，而不是引入 OSGi 运行时的理由。

优先采用小的可选能力接口或显式适配器。声明保留现有四态：
`SUPPORTED_IN_DECLARED_CELL`、`UNSUPPORTED`、`UNKNOWN`、`TEMPORARILY_UNAVAILABLE`；
未知与暂时不可用都不能默认接受。真实 Ref 1.0 兼容路径与 Ref 1.2 生产依赖分开验证。

[Java ServiceLoader](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/ServiceLoader.html)
解决发现与实例化，不代管关闭、资源预算或并发安全。本项目仍显式登记 provider 的关闭 owner、依赖和冲突裁决；
不因类路径中发现一个实现就自动启用 native、服务或后台任务。

## 3. 只共享能证明等价的静态工作

未来的共享 key 至少覆盖：输入内容与来源集合、查询语义版本、所需完整度、provider 能力/效果、输出形状和相容预算。
同一条规则不必等于同一项工作。不同 loader、runtime verifier、receiver 或可变状态的验收保持独立；
不能将共享的静态候选升级为共享的运行时票据。

[Go singleflight 文档](https://pkg.go.dev/golang.org/x/sync/singleflight)与
[官方实现](https://github.com/golang/sync/blob/master/singleflight/singleflight.go)说明了同键在途去重，
并未自动给出本项目所需的容量、native lease 或取消合同。因此后续协调层应分别维护：

- job owner：启动与完成共享工作，最终发布一次结果；
- waiter：等待或退出自己的请求，不默认取消其他等待者或 owner；
- lease：在 native 借用结果仍被使用时维持资源，直至明确释放或排空。

[CompletableFuture](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/CompletableFuture.html)
的取消状态本身不控制底层计算。调用者不再等待、操作已终态、底层已静止是三个事实；安装或投递可能已有副作用时不得自动重放。
线程池也要有队列与拒绝策略，而不是只限制线程数量；
[ThreadPoolExecutor](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/ThreadPoolExecutor.html)
的 CallerRuns 会把任务交给提交线程，不能静默用于 Hook/UI 入口。任务数、保留字节、事件数和 native 工作分别设预算。

先复用 Dex 事实缓存与 Ref 自有元数据缓存。只有真实重复负载证明收益后，再增加跨调用共享；
不另造长期 raw Member 缓存，不用一个 query digest 合并一切请求。

## 4. 先固定快照，再做可观察的动态跟随

当前一站式入口借用调用方的固定 Snapshot，native 查询完成后才进入 Ref 绑定，不持 snapshot monitor 执行自定义类加载。
关闭快照或 scope 不会撤销已经导出的成员，也不会卸载已安装 Hook。hash 能描述内容，不能证明 runtime origin。

未来跟随模式必须记录成员集合版本和可恢复 cursor。只观察正命中的文件不够：
新增 DEX 即使不改原文件，也可能打破 UNIQUE、ABSENT、NOT 或 top-N 的结论。
这相当于对集合与“不存在”的依赖；[Skyframe](https://bazel.build/reference/skyframe)
将目录列表作为独立输入的设计可作参照。
[Build Systems à la Carte 原论文](https://www.microsoft.com/en-us/research/wp-content/uploads/2018/03/build-systems-a-la-carte.pdf)
提供了按当前依赖重算结果判断正确性的思路，本文不移植其算法或性能数据。

cursor 发生缺口或失去一致性时，停止发放强保证，再重新取得快照。
[Kubernetes ListMeta](https://kubernetes.io/docs/reference/kubernetes-api/definitions/list-meta-v1-meta/)
的 opaque continue 与 resourceVersion 展示了这种合同的必要性；ART 并未因此自动提供等价事件源。
只有受控、明确声明的观察域才可参与强保证。观察到失效后，未来 Managed 协议要先阻止新入场，再慢速重查；
继续旧计划只能是显式陈旧策略。当前 Direct 固定快照路径不宣称具备这种自动撤销能力。

## 5. 少量明确操作与结构化失败

保留简短的 `forMember`、Ref resolver、`bindBatch` 和 `queryAndBindBatch`，让用户按已知信息选择入口。
合成入口委托原有阶段，不增加隐式重试或更强结果。默认输入明确，覆盖、来源、绑定状态和 Hook 回执分别可检查。

[Android Java/Kotlin 互操作指导](https://developer.android.com/kotlin/interop)
和 [Kotlin API 一致性指导](https://kotlinlang.org/docs/api-guidelines-consistency.html)
支持清晰命名、等价重载与 Java-friendly SAM。
[兼容性指导](https://kotlinlang.org/docs/api-guidelines-backward-compatibility.html)
也说明默认参数不自动保护已有二进制；本项目继续用 API 检查和已编译消费者确认，而不只比较源码能否重编。

失败使用稳定状态与上下文，避免调用方解析异常文案；`PARTIAL`、取消、陈旧、无匹配与绑定失败不合并成 null。
这与 [Google AIP-193](https://google.aip.dev/193)的机器可读失败信息方向相同，但无需引入其 RPC/schema 依赖。
每项批结果保留索引。没有采用 [AIP-233](https://google.aip.dev/233)对同步 BatchCreate 的原子性要求：
本项目的批查询、批绑定和跨目标 Hook 安装有不同副作用与现有合同，不能因名称有 Batch 就承诺跨目标事务。

[Kotlin Rich Errors 提案](https://github.com/Kotlin/KEEP/blob/main/proposals/KEEP-0462-rich-errors.md)
仍标为公开讨论；1.2.0 不依赖其语法、编译器插件或额外运行时。简洁 API 不应以降低 Java 可用性或隐去关键失败为代价。

## 6. 实施顺序与验收

先交付固定来源的独立消费者、Ref 批次、明确所有权与可选传输复用，再按实际瓶颈推进共享 job 和动态跟随。
已知 Member 的受管准备和同目标换代不应强依赖 Dex；动态来源也不是稳定同目标换代的前置。

源码、构建、压缩、真实 ART、真实框架拦截和性能是分别验证的问题。本轮 API33 ARM64 的独立消费者覆盖了
Dex JNI、Ref 三类结构成员、默认桥批次及 RAW/CACHED；其 Hook 后端仍为 fake，来源保持 UNVERIFIED。
主机探针只用于选择缓存策略，不能把论文、JMH 或单次设备耗时写成全系统收益。
