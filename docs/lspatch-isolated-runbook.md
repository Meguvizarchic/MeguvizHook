# LSPatch 隔离 API102 运行准备

本路线已在用户授权后执行一次：受控测试宿主与 API102 模块打包为单独 APK，在新建模拟器运行
LSPatch 集成的 Vector runtime；未操作手机、现有 AVD 或系统框架。结果见
`work/integration/round23_lspatch_emulator_cell.json`。以下步骤保留为运行方案与边界。
该结果即使成功，也只属于 LSPatch 集成模式的独立 cell，不代表系统注入、原生 API101 框架、真机、
性能或发布资格。

## 已核对的输入

- [LSPatch v1.2 官方 release](https://github.com/JingMatrix/LSPatch/releases/tag/v1.2) 的 CLI JAR：
  `d238fdc414d121b7fa454d8b4ccf420df3a8c97d563761861ff92bd9c5da2165`，与官方 release API digest 一致；
  工作区副本位于 `build/lspatch-v1.2-fe9f3b08f9c2419f8cf234a9a5251724/`。JAR 包含 x86_64 loader，
  官方源码的目标 API 为 102；内容和来源的只读审计见该目录的 `asset-audit.json`。这不证明 release
  与源码可复现、发行者独立签名或模拟器运行成功。
- 输入宿主与测试模块须重新对照对应当前制品审计核验哈希与签名；本次使用第二十二轮审计。
  工具可能跳过读取失败的模块，不能仅凭 patch 命令退出码判定模块已嵌入。

## 授权后执行的范围

1. 在工作区 `build/` 下新建唯一空目录作为输出，并另建专用临时目录；启动 Java 时显式将
   `java.io.tmpdir` 指向该临时目录。检查输入和输出均在预期路径，输出不存在；不得使用 `--force`。
   LSPatch 会递归删除它在专用临时目录内创建的临时文件，因此运行需先获得针对该删除的确认。
2. 以 integrated 模式嵌入唯一的 API102 测试模块，使用工具内建测试签名生成新 APK；不覆盖输入
   宿主、模块或已有输出。分别检查生成 APK 的签名、包名、x86_64 loader、内嵌模块与原始宿主字节
   的 SHA-256，并保存工具输出和输入/输出哈希。任一检查失败即停止。

   经授权、替换并核对以下占位路径后，CLI 的参数形状为：

   ```text
   java "-Djava.io.tmpdir=<PRIVATE_TMP>" -jar <PINNED_LSPATCH_JAR> \
     --output <NEW_EMPTY_OUTPUT_DIR> --embed <DEVICE_TEST_MODULE_102_APK> <DEVICE_TEST_HOST_APK>
   ```

   上游源码中 output 已存在时允许覆盖的路径会调用 delete；必须使用新目录且不传 `--force`。
   暂存目录的自动清理与输出覆盖是两种不同的删除行为，授权不包括覆盖已有输出。
3. 因内建签名可能与已有宿主不同，为避免替换或卸载已有应用，使用工作区新建的独立空模拟器和
   私有数据目录。确认进程、AVD、端口及 serial 后，所有设备命令显式指定该 serial；不使用
   `adb kill-server`，不操作手机或其他 AVD。
4. 安装前确认测试宿主包在该模拟器中不存在；再安装经过审计的新 APK、启动并保留 threadtime 原始
   日志、进程标识和安装后 APK 哈希。按 `tools/device-cell/verify_log.py` 校验完整 cell，缺失、失败
   或截断不得记为通过；框架名称/版本和实际加载方式必须另外记录。启动时 LSPatch loader 可能清理
   该新测试应用自己的 `cache/lspatch/` 子目录，并尝试删除或截断该应用的 `primary.prof`；这些模拟器
   内删除/改写也必须获得明确授权，不能仅凭工作区临时文件清理授权推断允许。
5. 结束后正常停止本次模拟器，保留私有数据和证据；不卸载、递归清理或删除已有工作区文件。

本次单独的集成模式 cell 已通过；系统注入、原生 API101 及真机 A/A 仍需独立验证。
