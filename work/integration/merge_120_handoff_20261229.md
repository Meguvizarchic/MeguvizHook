# 1.2.0 合入 main 工作区：进度交接（2026-12-29）

已提交到分支 `optimize/post-1.2.0` 并只推送到 GitHub；`main` 未改，未发版。release 工作区只读，未改动。当前候选包为 r4，真机最近一轮对应源码 `56811fa`，见下文“上线前终审与修复”。

## 已完成

- BIL 依赖对齐：见 `bil_dependency_alignment_20261229.json`。CI 的 JDK 27 已由 `Verify` run `52438744549`（`60d8114`）验证通过。
- B08：40 ms 测试时限在高负载下过短；只改两份 `B08RunnerTest`。同样负载下改前 3/3 失败，改后 3/3 通过。
- 1.2.0 合入：新增 38、自动合并 16、采用 release 8、`RefWaiterPolicyEvidenceTest` 采用 release 版并保留许可证头；共补 25 个许可证头。
- 合入前备份：`work/evidence/local/merge-120-20261229/main-before-merge.patch`（不含未跟踪文件）。
- 合入后通过：`test`、`legacyRefTest`、两个样例、`apiCheck`（含 `hook-dex-bridge`）、`lint`、`assembleRelease`。
- 根 `build.gradle.kts` 合入时保留 `0.1.0-SNAPSHOT`，本轮验证后默认版本改为 `1.2.3`（尚未发布）；`hook-ref-bridge/build.gradle.kts` 保留新写法。
- 两份 Ref 桥 `.pro` 规则内容不同（中断来源 / raw 与 isCurrent），都要保留。
- `tools/central` 支持第 8 个模块，并精确校验 Ref/Dex 依赖；15 项测试通过（跳过 1）。
- 文档与 Skill 已改为 8 模块口径，补齐 Dex 桥、接收端切片、批帧会话、`installAll(onReceipt)`；`docs/HANDOFF.md` 的发布状态已修正；`work/progress.json` 当时漏改，随 1.2.3 一并更新。
- `dexmeguviz-android` 移入版本目录；`verify.yml` 增加 `hook-dex-bridge` 单测与 release 构建；`dex-ref-hook-consumer` 的 AGP 对齐到 9.5.3。
- 8 模块本地候选包（演练版本 1.2.1，未签名、未上传）：120 个文件，`central-consumer` 的 `gradle` / `pom` 模式与 APK 检查通过。
- `dex-ref-hook-consumer`：以本地演练目录 `build/local-rehearsal-120-20261229`（版本号 1.2.0，仅本地，禁止上传）跑 `gradle` / `pom` 模式，debug、R8 release、lint 通过；core 与 Dex 桥 SHA-256 与本地产物一致。Ref、Dex、BOM 来自 Central。
- `tools/device-cell` 17 项、`tools/performance` 348 项通过。

## 已采用的优化：`InvocationFrame` 与 after 结果

- frame 64 → 56 字节；after 结果存入 frame，`ResultSlot`（32 字节）改为仅单 after 使用的 `ResultView`（16 字节）。
- JMH（宿主 JDK 17）：带 after 的形状更快，单 before 基本持平，6 轮复测未重现回退；数据见 `docs/research/hotpath-round-3.md`。ART 上只有部分形状得到结论，见 `docs/research/device-performance-plan.md`。
- `work/hook/api_dump_hook-core.txt` 已更新，仅包内可见的 `ResultSlot` 换成 `ResultView`。
- 新增测试 `earlyOutcomeSetByCastingInAnAfterCallbackDoesNotChangeTheResult`，改前基线同样通过。
- 单测通过：`hook-core`、`hook-testing`、`hook-dsl`、`hook-ref-bridge`、两代 backend。
- 新增回归测试 `earlyOutcomeSetWhileDownstreamRunsWinsOverTheDownstreamOutcome`：新实现与改前基线都通过，去掉覆盖保护的变体按预期失败。
- 基线类路径、变体与日志：`work/evidence/local/opt-20261229/`。
- 上述候选包与演练目录均不含此优化，已用新目录重新生成并验证：`build/central-candidate-opt-20261229`（1.2.1）、`build/local-rehearsal-opt-20261229`（1.2.0，仅本地，禁止上传），均未签名。
- 优化后通过：`test`、`legacyRefTest`、两个样例、`apiCheck`、`lint`、`assembleRelease`、`assembleDeviceTest`；`central-consumer` 与 `dex-ref-hook-consumer` 的 `gradle` / `pom` 模式。

## 真机功能 cell（API 102，2026-12-29）

- 设备：OPPO PMA110，Android 17（SDK 37），arm64-v8a，user 版；框架 LSPosed 2.2.2 (7954)，`lspctl status` 报告 API 102。
- APK 为含本轮优化的 `deviceTest` 构建，SHA-256：host `1df812d103fd1208cc31851623041e763ba26ec9ce705fe2ec8cc1d68b338f62`，module-102 `f1f8390d55977a7fefdbc9b7fc66052197d318bbb9bee2a29d573506e99c4c41`。
- 结果：run `f2ebdcd8-7809-4ff1-98e2-8effaa8565e1`，PID 26012，9 项 check 全部通过；`verify_log.py --backend 102` 退出码 0。
- 模块启用与作用域经用户同意用 `lspctl` 设置，仅限 `devicehost`；结束后已停用模块、清除作用域、卸载两个测试包，其他模块的启用状态前后一致。
- 证据：`work/evidence/local/device-20261229-PMA110-cell102/`（被 git 忽略，仅本地）；原始日志 `run-094003.log` 的 SHA-256 为 `d14dec8452bf461aef95f7d40a5e1f389e3a9b7b1165583095235876ec323b9d`。
- 范围：单设备、单次运行的功能检查，不是性能数据，也不覆盖原生 101 框架。
- 该次 cell 的回调只有 `before` + `setEarlyResult`，未执行 after、before+after、around；由下面的版本 3 补上。

### 协议版本 3 复测（同一设备，2026-12-29）

- 新增形状：单 after、before+after、around、提前结果加 after、after 接管原方法异常。
- API 102 后端：run `3d630d3c-59e5-4522-81b2-f0942ebce72d`，PID 22938，15 项 check 通过，核验器退出码 0。
- API 101 后端：run `205fdfaa-aa86-4139-89a5-942bc6102f77`，PID 24472，15 项 check 通过，核验器退出码 0。运行在 API 102 框架上，不等于原生 101 框架覆盖。
- APK SHA-256：host `5f4ec80cf2cae68c8a9b023382a55bd9fcef6dba4d44d06dd10f7acf6a0c057d`，101 `72181ce8004ea17bc1d05316216d2233499834c7d4586193d387aa69547999a2`，102 `7ca60c83c8e370a282d4703fcbf8dbd81eb2871f484dbe1837c9faa9fa4eaa2d`。构建早于其后对 `TraceBatchPoller` 与 `BinderTrace102` 的修改。
- 证据与脚本：`work/evidence/local/device-20261229-PMA110-cell-v3/`。结束后已清理，其他模块状态不变。

## 六部审查后的修改

六部报告已全部收到，无高危缺陷。以下各项已逐条对照源码复核。

- 诊断：`TraceBatchPoller.scheduleDeadline` 补空值检查；`BinderTrace102` 写入失败后归还缓冲。尾随字节的帧在借用缓冲前就被拒绝，坏帧归还这一支没有被用例覆盖。
- 安装与关闭：Ref 批次打开失败、批次关闭失败漏报、致命关闭先移除已恢复注册；`TargetSpec.parameters` 拒绝 `null` 元素；两后端前置拒绝抽象方法与 `Constructor.newInstance`。
- 解析器返回 `null` 或含 `null` 成员时，`install` / `installAll` / `replace` 返回 `FAILED`，不再抛空指针，也不影响同批其他 Hook。行为变化：`FIRST` 策略下 `[成员, null]` 以前能装上，现在失败，与 `prepareConcurrently` 的 `INVALID_RESULT` 一致。还原检查后两个新用例均失败。
- 新增 API：`CallbackExceptionTracker.beforeArgs`、`beforeMutableArgs`、`afterArgs`。`hook-core` 基线只多这三行。
- 门禁：`apiCheck` 覆盖全部 8 个模块；新增 `tools/ci/test_repository_consistency.py`；`verify.yml` 增加缓存与三类检查，已在远端 run `52438744549` 全部通过。
- 构建清理：删去未用仓库与依赖，`jol-core` 移入版本目录。
- 文档：修正接入指南中写反的轮询间隔与最大等待；两个样例去掉多余的 `access(READ_ARGS)`。
- 本地验证：`test`、`legacyRefTest`、`apiCheck`、`lint`、`assembleRelease`、`assembleDeviceTest` 通过，测试报告共 1100 项，无失败、无跳过。
- 首次推送后的修复（`60d8114`）：`HookInstallException` 的回执字段改为 `transient`，反序列化后 `receipt()` 返回 `null`；`RefBridgeBatchProbe` 不再调用新版 JDK 中已过时的 `Thread.getId()`。JDK 25 上 CI 测试清单、`apiCheck`、`lint` 通过，共 1103 项测试，无失败、无跳过；JDK 17 上 `hook-core`、`hook-ref-bridge`、`legacyRefTest`、`apiCheck` 通过。
- 类型化回调修复（`11d6ac8`）：`TypedCallbacks` 只在失败时加载报错文案，`InvocationFrame` 两处空值检查同样处理，异常类型与文字不变。真机前台混跑中裸 SDK 写参数由 146.3 降到 48.2 ns，BIL 适配层默认 `before` 只读参数由 203.1 降到 76.4 ns，数据与限制见 `docs/research/hotpath-round-3.md` 第 5 节。JDK 25 上 CI 测试清单、`apiCheck`、`lint` 通过，共 1105 项测试，无失败、无跳过；JDK 17 上受影响模块与 `apiCheck` 通过；远端 `Verify` `52445967555`（JDK 27）全部步骤通过。

- `InvocationArguments.copyOf` 同样改为只在空参数时加载报错文案，异常类型与文字不变，新增 1 项测试；受影响模块共 771 项测试与 `apiCheck` 通过，远端 `Verify` `52451245866`（`d0f38e4`，JDK 27）全部步骤通过。BIL 没有使用该方法。Kotlin DSL 的 `argumentOrNull` 也会加载参数名，但那是编译器生成的空值检查，去掉须关闭整个模块的检查，因此不改。

- 契约样例：`:sample-java-contracts:run`、`:sample-kotlin-contracts:run` 通过；`tools/ci/test_runtime_dependencies.sh` 通过。
- Python 工具测试：`tools/ci` 6 项、`tools/central` 15 项（跳过 1）、`tools/device-cell` 20 项、`tools/performance` 348 项，均通过。
- 真机复测（含以上修改，PMA110，Android 17，LSPosed 2.2.2 / API 102）：两后端各 15 项 check 通过，核验退出码 0，测试包已卸载，其他模块状态不变。102 run `669ede86-d14c-417b-8eaf-9536ad2f9dbc`，101 run `d2c4a70c-ed73-4db0-8e77-1feebf2de34f`。101 后端运行在 API 102 框架上，不等于原生 101 框架覆盖。证据在 `work/evidence/local/device-20261229-PMA110-cell-v3/`，脚本为 `run_cell_wave3.ps1`。
- 1.2.3 真机复测（源码 `285d607`，含类型化回调修复，同一设备与框架）：两后端各 15 项 check 通过，核验退出码 0，测试包已卸载，其他模块状态不变。102 run `9b997478-4468-4cb7-8944-d132577b8604`，101 run `c8899fcb-bb32-42b3-906f-adfe55a02427`。同样不等于原生 101 框架覆盖。证据在 `work/evidence/local/device-20261229-PMA110-cell-1.2.3/`。

- 类型检查：新增 `PrimitiveTypeMatrixTest`，覆盖 8 种基本类型在常量替换、提前结果、参数写入、after 结果四条路径上的错配；三处检查各放宽一次，均有用例失败。
- 候选包（未签名、未上传）：`build/central-candidate-wave3-20261229`（1.2.1）与 `build/local-rehearsal-wave3-20261229`（1.2.0，仅本地，禁止上传）。`central-consumer` 与 `dex-ref-hook-consumer` 的 `gradle` / `pom` 模式均通过，APK 均为当次生成。日志在 `work/evidence/local/wave3-20261229/`。

- 1.2.3 候选包（未签名、未上传）：`build/central-candidate-1.2.3-20261229`，版本来自新的默认值。`central-consumer` 的 `gradle` / `pom` 模式通过。`dex-ref-hook-consumer` 固定使用 `meguviz-bom:1.2.0`，因此用同一源码的本地演练包 `build/local-rehearsal-1.2.3src-20261229`（版本号 1.2.0，禁止上传）验证，两种模式通过；两份包 8 个模块的 class 逐个一致。上面的 wave3 候选包早于后续修复，不再使用。日志在 `work/evidence/local/release-1.2.3-20261229/`。
- `copyOf` 改动（`80a9f75`）之后重新生成的候选包为 `build/central-candidate-1.2.3-r2-20261229`，取代上一条中的候选包；演练包为 `build/local-rehearsal-1.2.3src-r2-20261229`（版本号 1.2.0，禁止上传）。两套消费者的 `gradle` / `pom` 模式均通过，两份包 8 个模块的 class 逐个一致。日志在 `work/evidence/local/release-1.2.3-r2-20261229/`。
- 只有 before 且未写参数的注册改走 `proceed()`，避开 LSPosed 2.2.2 在 `proceed(args)` 中的多余开销；真机 B02 每次调用 1316.5 → 1187.3 ns，B01、B04 无可分辨变化。BIL 生产中的普通回调走直接引擎，不经过 SDK，因此目前不受益；切到 SDK 引擎后，单 `before` 只读不写时才会受益。r2 候选包不含此改动，由下面的 r3 取代。数据见 `docs/research/device-performance-plan.md`，原始记录在 `work/evidence/local/loop-aa-1.2.3-20261229/compare-last-reader-*`。
- 候选 r3（未签名、未上传，已由 r4 取代）：`build/central-candidate-1.2.3-r3-20261229`，源码与 `2101b0b` 一致；演练包为 `build/local-rehearsal-1.2.3src-r3-20261229`（版本号 1.2.0，禁止上传）。两套消费者的 `gradle` / `pom` 模式均通过；与 r2 相比只有 `hook-core` 的 6 个 class 变化。日志在 `work/evidence/local/release-1.2.3-r3-20261229/`。
- 同一源码的检查：JDK 25 上 CI 测试清单、`apiCheck`、`lint` 通过，共 1062 项测试，无失败；远端 `Verify` `52456930425`（`b81bcca`，JDK 27）全部步骤通过。
- 同一源码的真机功能 cell（PMA110，LSPosed 2.2.2 / API 102）：两后端核验退出码 0，102 run `ceb47356-4efe-4e1d-9b22-d04fc9d6326d`，101 run `773494b2-2619-4cb3-a7fb-c1312ecaca80`，证据在 `work/evidence/local/device-20261229-PMA110-cell-1.2.3-r3/`。cell 不读写参数，因此另用 101 后端跑 B01、B02、B04 各 20 组，校验和全部正确；102 后端由新旧对比批次覆盖。101 后端运行在 API 102 框架上，不等于原生 101 框架覆盖。测试包已卸载，其他模块状态不变。
- 发布 1.2.3 前须处理 BOM：已发布的 `meguviz-bom:1.2.0` 仍管理 1.2.0，候选包中没有 BOM。

- 接入文档补充：常量与替换结果按 `==` 比较；`FakeBackend` 只走 `dispatch()`，未设 `onTarget` 时原方法返回 `null`；构造器改用 `constructorReceiver()`。
- 真机性能方案与 A 层结果：`docs/research/device-performance-plan.md`。`release`、前台 `mixed` 与前台 `debug` 均已完成。测试应用改为前台显示：无界面进程会被系统冻结，此前 `debug` 停住即因此，不是 SDK 死锁。debug 包中 BIL 适配层比 DIRECT 多约 0.85～1.47 µs，release 混跑约 0.05～0.08 µs；BIL 注释里 DIRECT 的 956 ns 没有重现。长轮次后段变慢已查明是 CPU 降频（3648 → 2438 MHz），不经过 SDK 的 DIRECT 同样变慢，不是 SDK 退化。

复核后不改：

- `MatchPolicy.ALL` 不去重：`PreparedInstallContractTest.allRetainsDuplicates` 固定了保留重复目标及顺序。
- 异常的 `getMessage()` 抛错：安装路径已有专门处理，替换路径在读取消息前已完成清理。
- 调用帧构造失败直接向外抛：`Dispatcher.dispatchValue` 的注释已写明，两条分发路径一致。
- 不加 `replaceDefault()`：BIL 的 `intercept()` 确实按返回类型取默认值，但由其门面自行算出后走 `replaceConstant`，已能满足；SDK 再加一个入口只省去这段换算。（此前写的“都由调用方给出值”不准确。）

## 上线前终审与修复（2026-12-29）

六部与门下省复核没有发现阻断 Hook 发版的问题；BOM 在独立仓库，须另行处理。

- 构建（`1bb81c4`）：8 个模块统一为 Java 17 字节码，`hook-dsl` 恢复 Kotlin 2.3 可读，新增 Android API 27 兼容检查，制品补齐第二份许可证文本，`Verify` 增加仅手动触发的未签名发布检查。
- 代码（`058971f`）：释放单独关闭且入口已恢复的注册；不写参数类型时排除合成构造器；热重载会话关闭后未尝试过的令牌返回 `FAILED`；`TraceBatchPoller.resume()` 如实返回调度结果并恢复中断标志。
- 测试（`c0e60df`、`56811fa`）：补分发路径、语义比较、`around` 互斥、跨线程写参数与 `proceed()`、批量安装加锁、卸载时重入关闭、提前异常遇 after 失败；共 24 处源码变异全部被抓到。
- 文档（`17adee8`、`31a7ba8`、`56811fa`）：接入指南新增“从 `1.2.0` 升级”，补 BOM 发布步骤，更正合同与状态说明。
- 工具（`b570ed8`）：新增冻结后 A0/A2 对照的执行程序，8 项模拟设备测试通过，6 处变异全部被抓到；尚未在真机上运行。
- 当前候选 r4（未签名、未上传）：`build/central-candidate-1.2.3-r4-20261229`，源码 `56811fa`；预览 ZIP 的 SHA-256 为 `5626b84c891abb3c676e9f15b6201956671c01f7e96c0f73b67ad7cfed79c9fe`。演练包为 `build/local-rehearsal-1.2.3src-r4-20261229`（版本号 1.2.0，禁止上传）。两份包 8 个模块、274 个 class 逐个一致；两套消费者的 `gradle` / `pom` 模式与 Kotlin 2.3.21 消费检查通过。日志在 `work/evidence/local/release-1.2.3-r4-20261229/`。
- 本地检查：JDK 25 上共 1132 项测试，无失败、无跳过；`apiCheck`、`animalsnifferMain`、`lint` 通过；`tools/device-cell` 20 项、`tools/ci` 6 项、`tools/central` 15 项（跳过 1）、`tools/performance` 348 项通过。
- 远端 `Verify`（JDK 27）：`52483848360`（`058971f`）与 `52485937519`（`56811fa`）两个任务均通过。
- 真机（PMA110，LSPosed 2.2.2 / API 102，源码 `56811fa`）：与 r3 的模块交替对比没有变慢，数据见 `docs/research/device-performance-plan.md`；101 后端 B01、B02、B04 各 20 组校验和正确；两后端功能 cell 各 15 项通过，102 run `f578d5bd-9b92-411e-a159-d18e4d1c704e`，101 run `bf6e487a-5b9d-4127-9e3e-5e97c38ed5be`。101 后端运行在 API 102 框架上，不等于原生 101 框架覆盖。测试包已卸载，其他模块状态不变。证据在 `work/evidence/local/compare-java17-r4-20261229/` 与 `work/evidence/local/device-20261229-PMA110-cell-1.2.3-r4/`。

### 远端模拟器（2026-12-29）

以下均在远端 `Verify` run `52498227477`（`d9db92c`，JDK 27）中完成，6 个任务全部通过。该次验证时，r4 之后发布模块的源码尚未变化。后续联合优化已经修改生产源码，r4 仅保留为历史候选。

- 合同测试：新增不发布的 `android-runtime-tests` 模块，直接引用现有测试源码，在 Android 8.1（API 27）与 Android 16（API 36）上各通过 656 项。`tools/ci/check_android_runtime_tests.py` 逐项核对应跑的用例都已执行；排除的用例与原因列在该模块的 `build.gradle.kts`。这部分没有 Xposed 框架，不代表真实拦截。
- 首轮有两个用例失败，原因都在测试：等待回收的循环把被检查的引用留在自己的栈帧里；Android 8.1 的 `System.gc()` 只在刚执行过终结时才回收。改用 `Runtime.getRuntime().gc()` 后通过，库代码未改。去掉库中的释放调用后，释放用例仍会失败。
- 真实拦截：`tools/device-cell/run_emulator_cell.py` 在 API 34 模拟器上安装固定版本的框架，两后端各 15 项检查通过。101 后端运行在 Vector 2.1（原生 API 101），run `aee42100-8056-48b7-893a-d06a0b045769`；102 后端运行在 Vector 2.2（原生 API 102），run `e2771598-9ee0-4a36-a9b9-8121bcfb97d1`。下载日志后在本地重新核验，结果一致，证据在 `work/evidence/local/ci-52498227477/`（仅本地）。
- 11 月 1 日也在 Vector 2.1 上通过过一次，但那是旧协议的 7 项检查，期望替换被拒绝，不能代表现在的后端；此前“原生 101 从未验证”的说法不准确。
- 工具测试：`tools/device-cell` 增至 27 项，`tools/ci` 增至 10 项，均通过。

## 联合优化进度（2026-12-31）

- Hook 优化分支已推进至 `f3fc989`。远端 [Verify #52903544349](https://github.com/Meguvizarchic/MeguvizHook/actions/runs/52903544349) 七项任务全部通过，覆盖 API 27 并发合同修复、API 36 合同、原生 API 101/102 模拟器框架、构建与 ABI、未签名预演和 JVM 三版本对照。
- [JVM 批量成员解析三版本对照](../../docs/research/member-lookup-abc.md) 已核验 180 个结果格、540 次计时迭代。五项预设判据满足四项，全部未命中项未满足。部分长批次可观察到约 1.9–2.4 倍的解析倍率，同时增加索引分配。不能折算为应用端到端提升。
- r4 之后已有三个发布模块源码文件变化。历史 r4 的签名状态、制品摘要与测量仅描述当时的构建；正式候选需要重新生成和核验。
- `GATE-002` 已冻结。首次正式对照因服务重启中断，第二次因电脑非正常重启中断，两批均未采用；第三次执行前暂停。详见[真机性能测量方案](../../docs/research/device-performance-plan.md)。
- 独立联合消费者增加了可选严格模式，用于核对七项运行时制品的坐标、文件名及摘要。真实候选的双元数据模式、配置缓存复用、BOM 元数据及 JNI 来源尚待验证。

## 未验证

- `dex-ref-hook-consumer/run_host.py`（真实 JNI 宿主运行）未跑：需要来源明确的宿主 JNI DLL。
- CI JDK 27：12-25 两次 `Verify` 失败是因为 `api.adoptium.net` 临时下线，JDK 未装上，测试未运行；12-29 查询该接口已恢复。分支 `optimize/post-1.2.0` 首次 `Verify`（`52436997965`）因 JDK 27 的 `[serial]` 警告失败，`60d8114` 修复后 `52438744549` 全部步骤通过，合规检查 `52438748539` 也通过。
- 真实框架下的 A0/A2 正式对照。
- 原生 API 101 框架只在模拟器上验证过，没有真机；Android 8.1 只跑过不含框架的合同测试。

## 待办

1. 后续提交推送到 `optimize/post-1.2.0` 后，重新手动触发 `Verify`。
2. 已用 r4 的安装包重测 A/A（16 对最大差异 2.93%）并采集安装耗时（墙钟中位数 2.09 ms），数据见 `docs/research/device-performance-plan.md`，证据在 `work/evidence/local/loop-aa-1.2.3-r4-20261229/`，冻结用摘要为 `work/integration/loop_aa_r4_20261229.json`（均仅本地）。资源占用（B10）、内存与 APK 体积已于 12-30 采集，数据在同一文档；冷启动、分位数与纯回调 CPU 没有采集工具。正式对照须与 A/A 在同一次开机内完成，手机重启过就要重测 A/A。`GATE-002` 已于 12-30 由所有者同意并冻结。
3. 当前优化分支的 GitHub 推送与手动验证已获授权。正式发版、签名、上传、打标签和 BOM 发布仍须另行决定。
