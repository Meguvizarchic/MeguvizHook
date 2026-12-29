# 受控设备验证 cell

这是一组独立测试 APK，默认不会安装或启用。宿主仅包含受控目标；两个 libxposed 模块的静态
scope 都限定为 `io.github.jichuo1.meguviz.hook.devicehost`。每次只启用一个测试模块，并在管理器中
核实其作用范围；不要同时启用两个模块。运行需要能安装 APK 并配置模块的设备和对应框架。

- `device-test-host`：`ProbeTarget.add(2, 3)` 返回 5，`fail(1)` 抛出 `IllegalStateException`；两者都统计
  原方法次数，release 规则保留调用路径。
- `device-test-module-101`、`device-test-module-102`：检查序列相同，协议为 `probe_version` 3。先检查原始
  调用、安装、短路、单目标替换、新旧代关闭和恢复，再对下列形状各做一次安装、调用和关闭：单 after、
  before+after、around、提前结果加 after、after 接管原方法异常，最后确认原始调用已恢复。
- 历史日志仍按原协议核验：102 未写版本号的日志按版本 1，101 的版本 2 为替换序列，101 未写版本号的
  日志为旧版拒绝替换序列。这些日志都不包含上述回调形状，不能作为它们的设备证据。
- `tools/device-cell/verify_log.py`：检查指定 run ID、logcat 前缀 PID 和 JSON PID、完整顺序、
  每项实际值与回调计数；失败返回 1，未完成返回 2，完整通过才返回 0。它只校验日志协议，
  不验证日志来源真实性或框架代际。无关日志行中的非法 UTF-8 不影响读取，可辨识的测试标签行
  含非法字节则拒绝；保留原始日志和必要的独立框架证据。

模块在宿主的 `onPackageReady` 期间执行，使用宿主 loader 加载目标。每次进程启动仅执行一次，
以 `MeguvizHookCell` 输出 JSON 行：start 包含 UUID、PID、backend 和框架名称/版本，后续是逐项
check 与 end。失败会产生 fail；没有 start、任一 check 或 end 的完整证据不能记为通过。
`reported_api` 可能来自 API 库的默认常量，不能单独证明运行框架代际；101 backend 在 102 框架上
成功也不等于原生 101 框架覆盖。

## 远端模拟器

手动触发 `Verify` 时，`framework-cell` 任务在一次性的 API 34 x86_64 模拟器上运行同一组检查：

| 后端 | 框架 | 框架代际 |
| --- | --- | --- |
| `backend-libxposed-101` | Vector 2.1 | 原生 API 101 |
| `backend-libxposed-102` | Vector 2.2 | 原生 API 102 |

`tools/device-cell/run_emulator_cell.py` 下载固定版本的 Magisk 与 Vector，核对 SHA-256 后安装，再启动宿主一次并调用
`verify_log.py`。除日志协议外，它还要求框架版本与 API 代际相符，且生效的框架 dex 与官方发布包一致。
脚本会取得 root 并修改系统，因此只在 GitHub Actions 中、且目标是模拟器时才运行，不能用于手机或本地模拟器。
它是单次功能检查，不是性能数据，也不替代真机。

## 准备与取证

1. 构建三个 `deviceTest` APK（R8 压缩并使用本地 Android Debug 证书签名，仅用于设备测试）及
   release APK（未签名，用于静态审计）。记录每个 APK 的 SHA-256、
   签名身份、设备型号、Android 版本、框架名称和版本；安装前检查包名和设备序列号。
2. 经设备所有者授权后安装受控宿主及一个测试模块，在管理器仅启用该模块并限定受控宿主。
   不改变现有业务模块配置。每次运行启动一个新的宿主进程；切换代际前先记录并恢复测试模块配置。
3. 从启动前使用 `adb logcat -v threadtime` 采集 logcat 原文，保留时间范围，不清空共享日志。
   核验器要求 threadtime 前缀的进程 PID 与 JSON 内 PID 和命令指定 PID 全部一致；不接受 `brief`
   等其他格式。读取 start 行中的 UUID/PID，确认对应新启动的宿主进程，使用同一份原始日志核验，
   例如：

   ```text
   python tools/device-cell/verify_log.py captured.log --backend 102 --run-id <UUID> --pid <PID>
   ```

4. 保留原始日志、验证结果、APK 哈希、设备和管理器配置证据。缺失、截断、重复或顺序错误不能
   视为成功；不要把 SDK 返回的入口恢复报告单独当作物理卸载证据。`restored_call` 证明该测试调用
   恢复了原结果和原方法次数，不证明机器码或框架内部资源已经物理释放。

该 cell 不覆盖跨模块优先级、在途替换、完整类加载矩阵、所有设备／框架、性能 A/A 或发布资格。
设备运行结果必须与 JVM/stub、构建、R8/DEX 静态证据分别记录。
