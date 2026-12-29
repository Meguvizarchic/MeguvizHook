# 隔离模拟器 API102 框架验证准备

本流程已获授权并执行一次，系统注入 API102 cell 通过，见 `work/integration/round24_vector_system_injection_cell.json`。
目标仅为本仓库 `build/isolated-emulator-657e32752d034bdbbc60fb45a5465dc4/`
中的新建 AVD `meguvizhook-isolated-34`；现有手机与其他 AVD 不属于操作范围。当前实例已正常停止，
userdata 保留。重新启动后必须重新核对 AVD 名称、QEMU 进程、端口、序列号、API34/x86_64 与 root，
不能只凭此前的 `emulator-5574` 字符串识别设备。

## 已准备的制品

| 制品 | 来源 | SHA-256 |
|---|---|---|
| Magisk v31.1 APK | [官方 release](https://github.com/topjohnwu/Magisk/releases/tag/v31.1) | `89cefac0a318afa39fb3880c45c87b036c05bc1ebf02a7a715b7f8d7c26ac6e7` |
| Vector v2.2 release ZIP | [官方 release](https://github.com/JingMatrix/Vector/releases/tag/v2.2) | `9ee8323575d615f7b3f1076ff60b2a63a49390ef11881b52632311a37f6f79cc` |

哈希与 GitHub 官方 release API 的 digest 一致；Magisk APK 签名完整性已验证，但未取得独立官方
证书指纹。资产清单及检查记录在 `build/official-emulator-assets-ed95cb58e25d4a21b64ad481b8945969/`。
该证据不证明这些制品在模拟器上可用，也不构成 SDK 生产依赖。

## 待确认的操作与停止条件

1. 重新启动前核对私有 AVD 路径仍在上述工作区目录内；启动后确认 serial 对应新进程，所有 adb
   设备操作显式指定该 serial。不得运行 `adb kill-server`，不得对手机或其他 AVD 执行命令。
2. 再次检查 `/dev/tmp`、`/data/adb/modules_update/zygisk_vector`、
   `/data/adb/modules/zygisk_vector`、`/data/adb/modules/zygisk_lsposed`、`/data/adb/lspd` 和
   `/proc/mounts`。出现预期外数据或挂载时停止，不覆盖或删除。
3. 只有得到针对该隔离模拟器的明确授权后，才考虑安装 Magisk/Vector 并启用 Zygisk。官方安装器会
   创建和递归清理模拟器内 `/dev/tmp` 与本次模块临时目录，写入 `/data/adb`，可能调整挂载及 SELinux，
   并重启该模拟器的 Android 进程。不得直接运行会无选择清空 `/data/local/tmp/*`、且未指定设备的
   上游 `build.py`；需另行审查限定 serial 与路径的执行方式。
4. Vector 的卸载脚本会递归删除 `/data/adb/lspd`，本流程不运行该卸载脚本；遇到意外停止并保留现场。
   结束后只正常停止本次模拟器并保留其私有数据、原始日志和 APK 哈希，不删除工作区文件。
5. 确认框架实际启用及版本后，才运行 `docs/device-cell.md` 的受控 cell。Vector 2.2 上的 101 backend
   即使成功也仅是“101 backend on API102”，不能记为原生 101 框架覆盖。模拟器数据不替代真机 A/A。

单次 Vector 系统注入 API102 Hook cell 已通过；本流程不涉及原生 101、真机及性能；远端自动化流程见 `docs/device-cell.md`。Magisk 是 live tmpfs
安装，冷启动后框架状态须重新检查和安全恢复，不能直接假定可用。
