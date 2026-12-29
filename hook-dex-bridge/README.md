# Dex → Ref → Hook 可选固定结果桥

坐标：`io.github.jichuo1.meguviz.hook:hook-dex-bridge:1.2.0`，Android AAR、Java 17、minSdk 27。
依赖 `hook-core:1.2.0`、`meguviz-ref-core:1.2.0`、`dexmeguviz-android:1.2.0`，均为显式选择。
这个模块不会成为 `hook-core`、Ref 或 Direct 消费者的默认依赖。`1.2.0` 已发布到 Maven Central。

它把 Dex 固定快照的查询与 Ref 精确绑定组合成显式入口，再由调用方选择已绑定的 `Method`
创建普通 known-Member `HookSpec`。`bind/bindBatch` 继续接受已经复制出的真实
`NativeEngine.QueryResult`；新增 `queryAndBindBatch` 将现有 `MethodBatchQuery.execute` 和
同一批次的 Ref 绑定组合起来。选择、真实来源验收、代码代次检查和安装仍由调用方负责。

## 一站式批量定位

```java
try (NativeEngine.Snapshot snapshot = NativeEngine.openRawDex(dexBytes, "selected-input")) {
    DexRefHookBridge.QueryBatch located = DexRefHookBridge.queryAndBindBatch(
            snapshot, existingDexRules, hostLoader, 128);
    MethodBatchQuery.Result nativeResults = located.nativeResult();
    DexRefHookBridge.Batch bindings = located.bindings();
    // 原 nativeResults.get(i) 与 bindings.queries().get(i).query() 是同一个结果对象。
    // 检查原执行状态、覆盖和来源，并由调用方决定是否选择某一 CandidateBinding 安装。
}
```

完整可编译例子见 [`examples/BatchLocateExample.java`](examples/BatchLocateExample.java)。
`Snapshot` 和 `SourceSetSnapshot` 都有同样的四参数入口。末尾再传 `cacheBytes,maxCacheWork`
可显式调整原生事实缓存预算；四参数默认预算为 1 MiB、1,000,000 work units。
预算针对可选缓存，原生查询 JSON 自己的结果/工作量等限制继续生效，不代表整个流程的内存或时间上限。

快照由调用方借用，桥不关闭、不保留它；`rules` 数组和内部字节在同步返回前保持不变。
仅 SDK 原生查询阶段取得 Snapshot 的 monitor，Ref 类加载/绑定在该锁外执行。
返回的是复制后的 Java 结果与明确外逸的 Method，后续关闭 Snapshot 不使这些 DTO 悬空。
一次入口调用对应一次已有的 Dex batch-query JNI 入口和一个 Ref scope；与手工
`MethodBatchQuery.execute` 后接 `bindBatch` 使用相同引擎及语义。这里不是逐次 Hook 回调成本承诺。

原生整体 indexed `Failure` 原样抛出且不重试；单项 execution 非 `DMG_OK` 的条目保留原位置和
状态但不绑定，同批其他成功项可以绑定。`maxCandidates` 在原生结果返回后、Ref 绑定前检查，
不能限制原生查询此前已进行的分配。此入口不签发 expected-generation、唯一性或当前来源票据。

## 已有复制结果时绑定

```java
NativeEngine.QueryResult result;
try (NativeEngine.Snapshot snapshot = NativeEngine.openRawDex(dexBytes, "selected-input")) {
    result = snapshot.queryMethods(existingDexQueryJson);
}
DexRefHookBridge.QueryBindings bindings = DexRefHookBridge.bind(result, hostLoader, 128);
// 应先检查 result 的 executionStatus/coverage/decision/reason，以及业务所需的来源与代次。
// 不应把 candidateCount()==1 当成作用域完整或来源已认证。
DexRefHookBridge.CandidateBinding selected = bindings.candidates().get(selectedIndex);
if (selected.status() == DexRefHookBridge.Status.BOUND) {
    RegistrationReceipt receipt = environment.install(
            selected.hook("feature.id", "module.owner").replaceConstant("replacement").build());
    // 根据完整回执管理 registration，包括 partial 和重复安装状态。
}
```

示例片段需导入 SDK 对应类型；`selectedIndex` 表示调用方经过自己规则选择的位置，桥不会自动
挑第一个候选。没有成功的 native execution 时，`candidates()` 为空，原 `QueryResult` 仍可检查。

批量结果使用 `bindBatch(List<QueryResult>, loader, maxCandidates)`。一批拥有一个 Ref scope，
同一完整描述符只执行一次 Ref 定位；每个原 source occurrence 仍保留独立条目和 static/instance
校验。`refResolutions/reusedDescriptors` 仅统计本桥的 Ref 调用复用，不是原生扫描次数或实测耗时。
`refDiagnostics()` 为关闭自有 scope 前的诊断快照；使用 `resolveRaw` 不建立可累计的 Ref binding token。

- 最多 4096 个查询结果，`maxCandidates` 为 1–4096 个**输入候选行**的整批预算；预算在类加载之前校验。
  它不限制之前已经执行的原生查询、已分配的 SDK 结果或任意自定义 ClassLoader 的工作量。
- 只处理 ABI v1 的 `DMG_OK=0`，限额/超时/取消等 provisional 结果不自动绑定。
  原 coverage、decision、unknownRows、query/snapshot ID 不改写；partial 不提升成 complete。
- `BOUND` 只表示 Ref 在所选 loader 可见性下找到了相同声明和静态性。`origin()` 始终为 `UNVERIFIED`，
  不认证 DEX 字节与运行实现体的关系，不签发唯一性、Managed、freshness 或 first-call 票据。
- 目标只支持普通方法。构造器/`<clinit>` 明确拒绝；缺失 owner/name/prototype 的投影不做猜测。
  数组、完整返回类型、参数顺序和真实声明类均精确匹配。
- Ref 不主动请求目标类初始化，但自定义 ClassLoader 可以执行自己的代码。桥不承诺整个加载过程无副作用。
- 返回的 Method 明确外逸，关闭桥内部 Ref scope 不撤销 Method；调用方的注册/回调仍可能持有 loader。
  它不观察其他环境的 source/loader/code epoch，不能用于自动 FOLLOW_SCOPE 或动态失效。
- 没有后台线程、服务、Binder、自动重试、自动安装或新查询语言；安装与关闭沿用现有 Hook Direct 合同。

设计采用 Android 官方建议的[减少 JNI marshalling 和通信频率](https://developer.android.com/ndk/guides/jni-tips)，
将异步调度留给调用方的 Java 线程，并继续使用复制的 Java 结果。
对照测量需区分逐条查询、原有手工批量和该组合入口，保留
[预热、编译及温度带来的测量限制](https://developer.android.com/topic/performance/benchmarking/microbenchmark-overview)。

验证分层：模块的合成 copied-record JVM 单测检查上述控制与身份合同；
[`verification/dex-ref-hook-consumer`](../verification/dex-ref-hook-consumer) 使用自编 DEX 和真实 JNI
执行独立纵切。其 Hook backend 明确为 fake，Android 运行可以证明 JNI/ART/Ref/SDK 组合路径，
不能证明 LSPosed/libxposed 真实拦截、动态来源覆盖或设备性能收益。
