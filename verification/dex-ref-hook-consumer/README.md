# 独立 Dex / Ref / Hook 候选消费者

这是单独的 Gradle 构建，只从明确指定的 Maven 候选仓库消费三个项目，不使用 `project(...)`
或复合构建。显式使用 `meguviz-bom:1.2.0`，两个桥和测试工具均不写版本号；新 Android 包名为
`io.github.jichuo1.meguviz.hook.dexconsumer.candidate120`，不复用已有宿主/测试包。

同一个 `BridgeScenario` 在 Windows JVM 和 Android ART 上执行：

1. D8 从本目录自编 Java fixture 产生 DEX，静态候选与运行类使用同一源码。
2. 真实 Dex JNI 执行一个 string 规则和 16 项重复批次，关闭 native snapshot 后继续使用复制结果。
3. 新桥通过 Ref 精确绑定，并检查 1 次 Ref 定位、15 次描述符复用、0 个 Ref binding token。
4. 保留 `coverage=PARTIAL`、`decision=UNDETERMINED`、`origin=UNVERIFIED`，不假装唯一或同源证明。
5. 显式 known-Member 安装到 **FakeBackend**，检查替换、关闭后 original、目标初始化一次。
6. 显式选择 `hook-ref-bridge`，检查默认 `installAll` 两目标、RAW 八次查询的零 binding 保留、
   CACHED 八次查询的两个 binding/六次缓存命中及会话关闭；另查方法、字段和构造器结构入口。
7. 对同一组已经复制出的 16 个结果做很小的 binding-only 对照：四对预热后，12 对
   `AB,BA,BA,AB` 平衡顺序；A 逐条创建作用域，B 批量共享作用域。记录每次墙钟纳秒、
   中位数、总计与实际 Ref 调用计数，不在这段内执行 native 扫描或 Hook 安装。
8. 新 `queryAndBindBatch` 以真实 JNI 验证借用 raw/multi-source Snapshot、保留结果对象/顺序、
   indexed failure、partial/success 混合批次、绑定前预算与重复来源出现身份。
9. 对同一固定规则做逐条查询、原有手工 native batch、组合 helper 三路对照：两轮预热后，
   六轮覆盖三路的全部排列顺序。后两路复用同一现有 native 引擎，缓存/调用计数和结果一致；
   组合入口的价值是调用和所有权编排简化，不能把已有 batch 引擎重复记作新能力。
10. 可选 `BatchTraceTransport.Session` 发送两个普通 owned-array 帧与两个 sliced 借用帧，
    匹配 receiver 共解码六条记录并与 stateless sender 字节对照；这是同 VM 往返，不是 Binder。

这是实际 JNI/Ref/SDK 组合路径，fake 不实施 ART 方法拦截。即使 Android 运行通过，也不等于
LSPosed、API101/102 注入/替换或任何性能门槛。统计的缓存/调用计数不是耗时收益百分比。

先生成新的自编夹具目录（脚本不会删除或覆盖旧证据）：

```powershell
python prepare_fixture.py --jdk <JDK17目录> --d8 <AndroidSDK/build-tools/37.0.0/lib/d8.jar> --out <新输出目录>
```

使用 Hook 仓库已有 wrapper 执行独立构建；三个 repo 参数可以是本机 Maven 目录或 `file:` URI：

```powershell
../../gradlew.bat -p . -PhookRepo=<Hook候选仓库> -PrefRepo=<Ref候选仓库> -PdexRepo=<Dex候选仓库> -PbomRepo=<BOM候选仓库> -PfixtureDex=<新输出目录/dex/classes.dex> :app:assembleDebug :app:assembleRelease :app:lint
```

默认只从 `.module` 取元数据；另加 `-PmetadataMode=pom` 可独立检查 POM 消费路径。
Ref 的三个模块与同组 BOM 分开独占路由，候选缺失时不能从其他仓库静默补取。
release 使用 R8，并保留被静态扫描的自编 fixture 声明；没有禁用混淆来代替最终产物验证。
仅此隔离测试 APK 使用 debug 测试证书签名，便于安装 R8 制品；该证书不用于任何库发布。

`run_host.py` 接受 `--dex-aar`、`--bridge-aar`、`--ref-jar`、`--hook-api`、`--hook-core`、
`--hook-testing`、`--hook-ref-bridge`、`--native-library`、`--jdk`、`--d8`、`--out`，从真实 AAR 提取 classes.jar，
编译独立消费者，以 `-Xcheck:jni` 运行，并保存输入哈希、原始输出和范围说明。
`--bridge-classes` 仅供开发诊断，不能替代候选 AAR 字节验证。宿主 JNI DLL 的源码对应关系
必须另行证明，脚本不会由一次运行自动推断。

`-PexpectedRefSha256=<选定核心JAR的SHA256> :app:verifyCandidateRuntime` 从实际
`releaseRuntimeClasspath` 核验 Ref 字节，并输出所有解析制品的哈希。它可防止同 GAV 的本地
修复候选误消费旧字节；BOM 自身也应固定哈希和成员清单。
本轮另用 `-PexpectedHookCoreSha256`、`-PexpectedDexBridgeSha256` 强制匹配新候选的
core JAR 与组合桥 AAR，防止版本号相同却使用旧字节。

设备安装/启动由操作方明确执行；构建不会操作设备。每次资格采集应使用新进程，启动后的
`MeguvizBridge120` 日志包含 `MEGUVIZ_BRIDGE_OK` 或错误与堆栈；同进程重复触发不属于此单次探针。
Activity 显式创建一个调用方所有的后台线程执行探针，不在主线程运行同步查询。
分段时间和 binding-only 样本是当前进程的墙钟观察，保留 JIT、调度、温度与测量噪声；
它们不等于纯 CPU、逐次回调成本、分配结果、框架对照或全系统收益，不能据此冻结发布性能门。
