# 备份与同步

Kotomo 支持按模块选择性导出与恢复个人配置和学习数据，并支持通过本地共享目录或 HTTPS WebDAV 服务器进行多端同步。所有持久化数据格式均携带明确的 `format_version`，完整保留新版本写入的未知字段，统一采用 UTC 毫秒时间戳，并在恢复时保护本机较新的数据不被静默覆盖。

## 备份包含的内容

| 模块 | `.kbak` 归档内文件 | 导出与恢复路径 |
|---|---|---|
| 设置（`settings`） | `settings/settings.json`（Preferences DataStore 带类型的键值导出） | `SettingsStore.exportRaw` / `importRaw`：在修改 DataStore **之前**预先校验 `format_version`、`values` 结构、字段传输类型、枚举取值域及数值范围（`SettingsFormat.validateRawEntry`）；任一条目非法即整包拒绝，现有设置毫发无损 |
| 主题（`themes`） | `themes/current.json`、`themes/library.json`、`themes/images/<name>.png` | 单一主题、浅色和深色副本、自动切换开关、已保存的主题、分模式绑定关系及全部引用的 PNG 背景图（[settings-format.md](settings-format.md)） |
| 个人词库（`dictionary`） | `dictionary/user.json` | `DictionaryStore.exportUser` / `restoreUser`：逐条校验词条并将恢复前的词库轮转为 `user.prev.json` 以支持回滚。密码保护处于锁定状态时不导出；已解锁状态下正常写入（若备份包自身设置了密码则随整包加密） |
| 已学习读法（`learned`） | `learned/learned.json` | `MixedLearning.export` / `import`：严格校验容量与边界，并分别按使用时间（`used_utc_ms`）与手动排序时间（`rank_utc_ms`）独立合并，保留本机较新的学习记录并自动剥离外部未验证的召回来历标记 |
| 键盘记忆（`memory`） | `memory/memory.json` | `MemoryFormat`：按应用记忆的输入模式、简繁字形、按应用禁学/代码开关、Emoji 使用历史及按屏幕记忆的单手宽度 |

**永不纳入备份的数据**：剪贴板历史（由不可导出的 Android Keystore 硬件密钥加密，属于最敏感的瞬态数据）以及可按需重新下载的在线词库包与 ML Kit 语言模型。

## 备份文件格式

`.kbak` 备份包是一个包含 `manifest.json` 与所选模块文件的 ZIP 归档。当用户为备份设置密码时，整个 ZIP 会被封装进与受保护词库一致的认证加密容器中（`PBKDF2-HMAC-SHA256` 600,000 次迭代派生密钥 + `AES-256-GCM`，内容类型标记为 `"backup"`，详见 [dictionaries.md](dictionaries.md#密码保护)）。密码绝不落盘保存，遗忘后无法找回。

| 清单字段 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 容器清单格式版本（当前为 `1`；遇到更高版本时安全拒绝） |
| `created_utc_ms` | long | 备份创建时间的 UTC 毫秒时间戳 |
| `app_version` | string | 生成该备份包的 Kotomo 版本号 |
| `modules` | object | 各模块（`settings`、`themes`、`dictionary`、`learned`、`memory`）的元数据：`updated_utc_ms`、`files` 与 `bytes` |

读取 `.kbak` 属于严格的信任边界：压缩前与解压后总大小均限制在 64 MB 以内、文件总数不超过 2,000 个，ZIP 条目路径仅允许 `<module>/<name>` 或 `<module>/<folder>/<name>` 且严禁包含 `..`，写入前再由各模块存储层二次校验内容合法性。

## 恢复与撤销流程

1. **选择文件并解密**：用户挑选 `.kbak` 文件；若已加密则输入备份密码。
2. **预览与较新数据保护**：恢复预览界面展示备份创建时间、应用版本及各模块体积。凡本机数据 `updated_utc_ms` 晚于备份包的模块均会标注**“本机有更新的数据”**并默认取消勾选，除非用户主动勾选，否则绝不覆盖本机新数据。
3. **Keystore 加密的恢复前撤销快照**：在改动任何模块之前，`Backups.restore` 会先将当前本机数据写入 `files/backup/before-restore.kbak`，并使用 Android Keystore 密钥 `kotomo_backup_undo` 进行 `AES-256-GCM` 封装（魔数 `"KUND"`，容器版本 `1`）。若创建或加密撤销快照失败，恢复流程会立即中止，确保现有数据零改动。
4. **自动暂停后台同步**：执行恢复前会自动关闭定时同步开关，防止刚恢复的数据在用户核对前被远端覆盖或立即上传。
5. **一键撤销与清除学习联动**：点击**撤销恢复**（`Backups.undo`）可还原快照模块——其中已学习读法采用精确替换（`MixedLearning.restoreExact`），在干净移除外部导入词条的同时保留恢复之后新产生的选词或手动调序；若个别模块撤销失败，仅失败模块会留在 `before-restore.kbak` 中供重试。执行**清除学习数据**时也会同步擦除 `before-restore.kbak` 中的 `learned` 模块（若无其他模块则直接删除该文件）。

## 自动备份

**设置 › 备份与同步 › 自动备份**支持按天或按周将所有未锁定模块的完整快照自动写入用户授权的 SAF 文件夹（`content://`），并仅保留最新的若干份 `kotomo-auto-*` 文件（默认保留 5 份，超出部分自动清理）。由于无人值守任务无法保存或弹窗询问用户密码，自动备份文件不加密，界面在开启前会明确告知。配置保存在 `files/backup/config.json`：

| 字段 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本（`1`） |
| `folder` | string | 已授权 SAF 目录树的 `content://` 地址 |
| `interval_days` | int（`0`、`1`、`7`） | 自动备份周期天数（`0` 表示关闭） |
| `keep` | int（`1`–`30`） | 保留的最近自动备份份数 |
| `last_utc_ms` | long | 上一次完成自动备份的 UTC 毫秒时间戳 |

自动备份通过 `JobScheduler` 在电量非低时运行。由于 Kotomo 不申请开机自启广播权限，键盘服务与设置应用会在每次启动时重新注册该调度任务。

## 多端同步

同步模块（`backup/Sync.kt`）支持通过本地同步目录或用户自有的 HTTPS WebDAV 目录在多台设备间同步选定模块：

| 规则 | 实现机制 |
|---|---|
| 默认关闭 | `kind` 初始为 `off`；在用户选定同步位置并点击**立即同步**或开启每日自动同步前不发起任何读写连接 |
| 支持的同步位置 | 用户授权的 SAF 目录（`folder`，可由第三方网盘客户端同步）或已存在的 **HTTPS WebDAV** 目录（`webdav`，仅使用 `GET`、`PUT` 与 `DELETE`） |
| 服务器域名显式确认 | 首次连接 WebDAV 前弹窗写明目标主机域名；请求仅发往经确认的 `confirmed_host`（强制 `https://`），且绝不跟随重定向 |
| 可选同步范围 | 默认勾选**设置**、**主题**与**个人词库**；**已学习读法**与**键盘记忆**需用户手动勾选；**剪贴板**永不同步 |
| 分模块容器与原子批处理 | 每个模块在远端独立存为 `kotomo-sync-<module>.kbak`。上传时间戳在采集本地数据（`collect`）那一刻采样，确保传输期间产生的新修改留待下次同步；多模块下载合并为单次 `Backups.restore` 调用，一次撤销即可覆盖整批变更 |
| 冲突显式裁决 | `files/sync/state.json` 记录各模块的 `local_utc_ms` 与 `remote_sha256`。单侧变更自动上传或下载；若双侧均发生变化（或首次同步时两侧均有数据），则登记为冲突并列出**保留本机数据**与**使用同步副本**供用户决定 |
| 尽力而为的租约锁 | 同步开始时写入带随机设备 ID 与 5 分钟过期时间的 `kotomo-sync-lock.json`；遇到他机锁定时按 2 s、4 s、8 s 退避重试后提示繁忙，同步结束时删除锁文件 |
| 凭据硬件加密存储 | WebDAV 密码经 Android Keystore `AES-256-GCM` 密钥加密保存在本机 `files/sync/password.kenc` 中，绝不随备份或同步文件外传 |
