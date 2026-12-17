# 备份与同步

Kotomo 把用户的数据备份到用户选择的文件中，并可以按部分恢复（`PLAN.md` §11.6）。它遵循行为约定中关于版本化数据的规则：每个文件带格式版本、保留未知成员、使用 UTC 时间，恢复从不静默替换更新的数据。

## 备份包含什么

| 部分 | 备份中的文件 | 从哪里取出、经什么放回 |
|---|---|---|
| 设置 | `settings/settings.json`：设置文件的每个值及其类型 | `SettingsStore.exportRaw`、`importRaw`（替换整个文件；读取时检查每个已知键的范围） |
| 主题 | `themes/current.json`、`themes/library.json`、`themes/images/<名称>.png` | 主题文件、主题库以及它们使用的图片（`settings-format.md`） |
| 你的词库 | `dictionary/user.json`：按 `user.json` 的格式保存的列表（`dictionaries.md`） | `DictionaryStore.exportUser`、`restoreUser`：替换整个列表，每个词条按读取该文件时的规则检查；恢复前的列表成为上一个版本，因此“回滚”可以撤销。受密码保护的词库锁定时不包含；解锁时其词条进入备份，只有备份设了密码才加密 |
| 学到的读法 | `learned/learned.json`，混合模式学习数据的明文导出 | `MixedLearning.export`、`import`：合并，所以备份之后在本机学到的读法会保留 |
| 键盘记忆 | `memory/memory.json`：按 App 的模式与字形、Emoji 历史、单手宽度 | `MemoryFormat` |

剪贴板历史从不进入备份：它用从不离开设备的密钥加密，也是 Kotomo 保存的最敏感的数据（`PLAN.md` §14）。下载的词库与翻译模型也不在其中，它们可以重新下载。

## 文件

备份（`.kbak`）是一个 ZIP，包含 `manifest.json` 与各部分的文件。设了密码时，它用与受保护词库相同的容器封装（AES-256-GCM，PBKDF2-HMAC-SHA256 600,000 轮，ADR-012），头部把内容标为 `backup`；密码不保存，也无法找回。

| 清单成员 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本；本版本写 1，拒绝更新的版本 |
| `created_utc_ms` | int | 备份的时间，UTC 毫秒 |
| `app_version` | string | 制作它的 Kotomo 版本 |
| `modules` | object | 按部分（`settings`、`themes`、`dictionary`、`learned`、`memory`）：`updated_utc_ms`（该数据在设备上最后改变的时间）、`files`、`bytes` |

读取备份是信任边界：解包前后至多 64 MB、至多 2,000 个文件，条目名只能是 `<部分>/<名称>` 或 `<部分>/<文件夹>/<名称>` 且不含 `..`，每个部分放回时再由其所有者检查一次。

## 恢复

1. 用户选择文件；加密的文件会要求输入密码。
2. 预览显示它的制作时间与版本，以及每个部分的大小。在本机上比备份更晚改变的部分标为"本机数据更新"，默认不勾选，所以除非用户勾选，较新的数据不会被替换。
3. 应用所选部分前，`Backups.restore` 将当前数据以 AES-256-GCM 封装写入 `files/backup/before-restore.kbak`
   （Android Keystore 密钥 `kotomo_backup_undo`，魔数 `"KUND"`，容器版本 1，`T19-L04`）。若写入或加密撤销副本失败，
   恢复直接中止且不改动现有数据（`T19-L03`）。清除学习数据会同步从 `before-restore.kbak` 中擦除 `learned`
   模块（若无其它模块则删除该文件），同时保留其它可撤销模块与用户外部备份。
4. 恢复先关闭自动同步，这样在用户查看之前，恢复的数据不会被发送或替换。

**设置导入（`T19-S02`）。** `SettingsStore.importRaw` 在写入 DataStore **之前** 校验 `format_version`、
`values` 对象、每条记录的传输类型（含有限浮点数与全字符串 `string_set`）以及所有已知键的类型、枚举值域和
数值范围（`SettingsFormat.validateRawEntry`）。任意一条无效都会整份拒绝并保留原有设置（含隐私开关）。
含支持类型未知键的有效导出文件仍可正常往返。

**撤销与同步不变量（`T19-L03`–`T19-L05`）。** `Backups.undo` 对已学习读法执行精确恢复
（`MixedLearning.restoreExact`），移除本轮刚导入的条目，同时保留恢复开始后的新提交或手动排序修改。
若任一模块撤销失败，仅将失败模块保留在 `before-restore.kbak` 以便重试并返回 `false`。同步上传记录 `collect`
时采样的时间戳（而非 `put` 之后），确保传输期间的修改下次仍会上传；同步下载将所有待接收模块合并为一次 `restore`，
一次撤销即可还原整批。

## 自动备份

设置 → 备份与同步 → 自动备份 每天或每周把所有可读部分的备份写入用户选择的文件夹（用户授权的文档树），并保留最新的 `kotomo-auto-*` 文件（默认五份），更早的被删除。自动备份不加密，因为无法为它保存密码；页面上写明了这一点。配置是 `files/backup/config.json`：

| 成员 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本；本版本写 1 |
| `folder` | string | 授权文件夹的 `content://` 地址 |
| `interval_days` | int：0、1、7 | 0 为关闭 |
| `keep` | int，1–30 | 保留的自动备份数 |
| `last_utc_ms` | int | 上一次的时间 |

JobScheduler 任务在电量不低时运行它。任务不跨重启保留（那需要 Kotomo 没有声明的开机权限）：键盘与设置应用启动时重新安排。页面列出文件夹中的备份，最新的在前，每个都可以恢复。

未做：增量备份（每次备份都是完整的；各部分都是小的 JSON 文件与图片）。

## 同步

同步（`PLAN.md` §11.7，`backup/Sync.kt`）在一个位置保存所选部分的副本，并带来其他设备在那里的改动。它沿用 MyApps-DATA 的不变量，用 Kotlin 重写。

| 规则 | 实现方式 |
|---|---|
| 默认关闭 | `kind` 为 `off`；在用户选择位置并点按“立即同步”或开启每日同步之前不连接任何地方 |
| 位置 | 用户选择的文件夹（可由其他应用同步的文档树），或已存在的 HTTPS WebDAV 文件夹；只使用 GET、PUT 与 DELETE |
| 只连接确认过的服务器 | 第一次连接 WebDAV 之前，说明写明主机；请求只发往该主机，不跟随重定向 |
| 同步什么 | 默认为设置、主题与词库；学到的读法与键盘记忆（历史数据）只在勾选时同步；剪贴板从不同步 |
| 每个部分一个文件 | `kotomo-sync-<部分>.kbak`，即不带密码的备份容器，只含该部分 |
| 冲突从不自动处理 | 每个部分的状态记录上次同步时本机数据的时间与副本的哈希。只有本机改了：发送；只有副本改了：接收（经由恢复，所以本页的撤销可以撤回）；两边都改了，或第一次同步时两边都有数据：冲突，列出“保留本机的”与“使用同步副本” |
| 锁与重试 | `kotomo-sync-lock.json` 写明设备与五分钟后的到期时间；设备遇到别的锁时等待 2、4、8 秒，然后报告忙；同步结束时删除锁。锁是尽力而为：文件夹与普通 WebDAV 都没有原子的创建操作 |
| 恢复暂停同步 | 恢复先关闭每日同步 |
| UTC 与未知成员 | 每个文件保存 UTC 毫秒，并保留更新版本写入的成员 |
| 密码 | 只保存在本机，用 Keystore 密钥以 AES-GCM 加密于 `files/sync/password.kenc`；从不同步或备份 |

`files/sync/config.json`：`format_version`（1）、`kind`（`off`、`folder`、`webdav`）、`folder`（`content://` 地址）、`url`（只接受 `https://`）、`user`、`confirmed_host`、`modules`（部分名称）、`auto`、`device`（用于锁的随机 id）。`files/sync/state.json`：`modules`（每个部分的 `local_utc_ms` 与 `remote_sha256`）、`conflicts`、`last_utc_ms`。每日同步是一个 JobScheduler 任务，WebDAV 时需要网络，冲突留给用户处理。
