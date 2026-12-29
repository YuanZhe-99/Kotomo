# 剪贴板

由于 Android 13 及以上系统最多在 60 分钟后自动清空系统剪贴板且仅保留单条当前内容，Kotomo 在设备本地维护了经硬件密钥加密的文本与图片剪贴板历史。代码位于 `app/src/main/java/com/yuanzhe/kotomo/ime/clipboard/`（`ClipboardHistory.kt`、`VerificationCodes.kt`、`ClipboardPanel.kt`、`QuickPaste.kt`）以及设置应用页 `settings/ClipboardPage.kt`。

## 记录规则

`KotomoService` 通过 `ClipboardManager.OnPrimaryClipChangedListener` 监听剪贴板变更（Android 10+ 仅允许当前默认输入法与焦点应用读取系统剪贴板），并结合 `ClipboardHistory.allowedIn(field, settings)` 决定是否记录或提供快捷粘贴。

| 场景 / 条件 | 持久化历史记录 | 快捷粘贴条 |
|---|---|---|
| 全局无痕模式或当前应用开启“在此应用不学习” | 不记录 | 不显示 |
| 密码框（`TYPE_*_VARIATION_*PASSWORD`）及带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 的输入框 | 不记录 | 不显示 |
| 当前焦点应用位于排除列表（`clipboard.excluded_apps`） | 不记录 | 不显示 |
| 携带 `ClipDescription.EXTRA_IS_SENSITIVE`（`android.content.extra.IS_SENSITIVE`）标记的敏感内容 | 绝不记录 | 绝不显示 |
| 关闭剪贴板历史开关（`clipboard.history = false`） | 不落盘记录 | 仅在内存中提供 |
| 关闭快捷粘贴开关（`clipboard.quick_paste = false`） | 正常记录 | 不显示 |
| 普通输入框、网址框与邮箱输入框 | 正常记录 | 正常显示 |

- **以当前附着的输入框为准**：Android 系统不会向输入法透露剪贴板内容来自哪个源应用，因此记录权限取决于键盘观测到该剪贴板内容时所附着的目标输入框（切换输入框焦点时也会重新核验）。同理，剪贴板面板中的**在此应用不记录**（`clipboard.excluded_apps`）排除的是正在输入的目标应用。
- **跨进程重启持久拒绝**：凡在禁止记录状态下（如敏感密码框、无痕模式、排除应用）首次观测到的剪贴板条目，只会在内存与 `files/clipboard/refused` 中记下其纯数字时间戳（绝不读取或保存正文），即便随后切换到普通输入框或键盘进程重启，同一时间戳的条目也绝不会被补录或弹出。关闭 `clipboard.history` 开关不会删除已有历史记录，已存条目会保留至自然过期或用户手动清理。
- **文本与图片大小边界**：
  - 文本条目仅读取首项纯文本，忽略空白文本及超过 20,000 个字符的超长文本。
  - 图片条目（`image/png`、`image/jpeg`、`image/webp`、`image/gif`）在允许记录时于 `Dispatchers.IO` 后台线程读取首项 `content://` URI：忽略超过 10 MB 的文件，任一边超过 4,096 像素的静态图片会等比缩放到 2,048 像素以内并转为 PNG 保存；忽略 `Intent` 及非图片 URI。
- **时间戳与去重**：统一使用系统剪贴板自带的 `ClipDescription.getTimestamp`（UTC 毫秒）。重复复制相同文本或相同 SHA-256 摘要的图片会将既有条目移至列表首位，并保留原有的固定（Pin）与快捷短语标记。

## 固定、快捷短语、过期清理与容量上限

- **固定条目与快捷短语**：永久保留，直到用户主动取消固定或删除。
- **保留天数与条数上限**：未固定条目在超过 `clipboard.retention_days`（默认 `7` 天，支持 `1`–`90` 天）后自动过期，总容量上限为 **200 条**（其中未固定图片最多 **30 张**），按最新优先保留。
- **主动磁盘清理**：过期检查在读取文件、每次写入、打开 `ClipboardPanel` 以及按最旧未固定条目到期时刻排定的进程内定时器触发时立即执行，当场从加密索引和 `images/` 目录中物理删除过期文本与无引用图片；当全部条目清空时，一并删除 `history.kcb` 与 `images/` 目录。
- **一键清空未固定项**：**设置 › 隐私**中的清空按钮调用 `ClipboardHistory.clearUnpinned()`，删除所有既未固定也不是快捷短语的条目及其加密图片文件。

## 剪贴板历史管理页

打开设置首页的**剪贴板**，或从**隐私**进入剪贴板历史，最新记录会排在前面。选中 Kotomo 并开启历史记录后，打开或返回历史页、打开键盘剪贴板面板时，输入法会按相同的隐私规则核对系统当前条目。这样可以补上输入法重新连接时漏掉的变化通知，重复打开也不会产生重复记录。系统已清除或已被下一次复制替换的内容无法补回。键盘剪贴板的标签页和选中标记沿用当前键盘主题。

- **搜索与分类筛选**：支持忽略大小写搜索文本，并按**全部**、**已固定**、**快捷短语**、**验证码**、**链接**、**电话号码**、**地址**、**图片**与**纯文本**（`ClipFilter`）筛选。
- **单条编辑与图片预览**：点击文本条目可修改正文（自动重新识别类型；若改写后与已有条目文本相同则自动合并并保留任一方的固定/短语标记）、切换**固定**或设为**快捷短语**；点击图片条目可查看大图预览、固定或删除。
- **批量删除与应用排除管理**：支持多选或**全选当前列表**后一键删除，支持直接新建长期保留的快捷短语，以及查看和移除 `clipboard.excluded_apps` 中的排除应用。

## 内容自动分类

图片条目直接归为 `ClipKind.IMAGE`；文本条目由 `ClipKind.of` 在本地按以下优先级判定：
1. **纯验证码**：4–8 位数字、空格或连字符分隔的等长 3/4 位数字组（`123-456`），或含至少两位数字的 4–8 位大写字母数字串。
2. **链接**：仅包含单个 URL 且无其他文字。
3. **电话号码**：带前导 `+`、常见分隔符或 9 位以上数字的 7–15 位号码。
4. **验证码短信/通知**：不超过 160 字且最高分候选验证码达到 `70` 分及以上的短消息。
5. **地址**：匹配日本都道府县/市区/`丁目`/`番地`、中文省市区路号或英文门牌街道格式且不含句末标点的文本。
6. **纯文本**：其余普通文本（标记为快捷短语的条目始终优先展示短语标签）。

## 验证码本地提取

`VerificationCodes.find` 仅从用户复制的文本中提取一次性验证码（Kotomo 绝不申请通知读取权限），按可能性降序返回各候选码及左右约 12 字的上下文摘要：

- **关键词门禁**：除非整段复制内容本身就是纯验证码，否则正文必须包含验证码关键词（`code`、`verification`、`OTP`、`passcode`、`PIN`、`one-time`、`2FA`；`验证码`、`驗證碼`、`校验码`、`动态码`、`动态密码`、`确认码`、`安全码`、`认证码`、`口令`；`認証コード`、`確認コード`、`認証番号`、`暗証番号`、`ワンタイム`、`パスコード`）。英文关键词在非字母边界匹配，可正确识别 `您的OTP为…`。
- **候选形态与排除项**：匹配 4–8 位数字、空格或连字符连接的等长 3/4 位双组数字（粘贴时自动合并）或含至少两位数字的 4–8 位大写字母数字串（全角字母数字自动折算为 ASCII）。严格排除由 `.`、`,`、`:`、`/` 连接的金额/时间/日期、9 位以上长数字、前导 `+`、前接货币符号或后接量词单位（`年`、`月`、`日`、`分`、`元`、`円`、`%`、`yen`、`dollars` 等）的数字。
- **打分规则**：6 位数字基础 50 分、4 位 40 分、5/7/8 位 35 分、字母数字混合 30 分；12 字内出现关键词 `+40` 分（40 字内 `+20` 分）；账号尾号（`尾号`、`ending in`）`−30` 分、订单号（`订单`、`order`、`#`）`−50` 分、电话字样后 `−40` 分、`1900`–`2099` 年份段 `−15` 分。低于 30 分的候选直接丢弃；纯验证码记 100 分。

## 快捷粘贴条

`QuickPaste` 在新复制内容后的 **60 秒**内（每条内容仅提示一次），于 `barContainer` 内以与候选栏完全相同的 `bar_height`（`52dp`）单行展示，确保键盘高度零跳动：

- **单行布局**：左侧保留**更多**按钮（确保所有工具栏入口一键可达），中间为横向滚动的圆角胶囊芯片（提取出的验证码高亮排在最前，其后为原文本摘要；数字输入框中仅显示验证码），右侧为**关闭**按钮。
- **图片缩略图胶囊**：仅当目标输入框通过 `EditorInfoCompat.getContentMimeTypes` 声明支持对应图片 MIME 类型且非数字框时展示；点击后通过临时 `FileProvider` URI（`${applicationId}.clipboard.fileprovider`）经 `InputConnectionCompat.commitContent` 安全送入输入框。
- **打字自动静默与换框隐私复核**：一旦用户在当前输入框开始按键或上屏文字（`suppressIn`），该条粘贴提示即在当前输入框内静默收起，后续上屏不会反复弹出；60 秒有效期内切换到其他允许的输入框仍可使用。每次切换输入框及点击粘贴时均会重新核验 `allowedIn` 与当前输入框会话序号（切入密码框、`IME_FLAG_NO_PERSONALIZED_LEARNING`、无痕模式或排除应用时立即隐藏），并自动丢弃时间戳较旧的乱序异步结果。

## 存储格式

持久化历史存放在应用凭据保护存储目录 `files/clipboard/history.kcb` 中，并在清单与 `data_extraction_rules.xml` 中彻底排除出 Android 系统云备份与换机传输（`allowBackup="false"`）：

```
offset  size  content
0       4     magic "KCLP"
4       1     container version (1)
5       12    AES-GCM IV, fresh for every write
17      n     AES-256-GCM ciphertext of the record list, 128-bit tag; AAD = bytes 0..4

record list (big-endian, java.io.DataOutputStream):
int     record count (header first, then one record per item)
per record:
  int   field count
  per field: writeUTF(key), int length, UTF-8 bytes of the value
```

- **硬件级密钥封装**：使用不可导出的 Android Keystore `AES-256-GCM` 密钥 `kotomo_clipboard` 加密。图片原始字节单独加密存放在 `files/clipboard/images/<sha256>.kci` 中，采用相同封装结构（魔数 `"KCLI"`，容器版本 `1`）。
- **版本演进与损坏自愈**：头部记录 `format_version`（当前写入 `2`）与 `updated_utc_ms`；条目记录 `id`、`text`、`time_utc_ms`、`pinned`、`phrase` 及可选图片元数据（`image`、`mime`、`width`、`height`）。未知字段在重写时原样保留；遇到更高容器版本时保持原文件不动并退回纯内存运行；无法解密或损坏的文件移至 `history.kcb.unreadable`（最多保留一个过期周期），同时自动清理无引用的孤立 `.kci` / `.tmp` 文件及 `cacheDir/clipboard_share/` 下的临时分享副本（最多保留最新 3 个，5 分钟过期）。
- **后台单线程原子写入**：所有修改在单一后台写入线程按提交顺序先写 `history.kcb.tmp` 再原子替换；主线程界面仅读取无锁内存快照 `ClipboardHistory.items`。

## 隐私保障

- 复制的文本与图片绝不写入日志、绝不联网发送、绝不进入 `.kbak` 备份或 WebDAV 同步，也绝不用于语言模型学习。
- 密码框等敏感输入框、带 `EXTRA_IS_SENSITIVE` 标记的敏感剪贴内容、用户排除的应用以及无痕模式下，既不落盘也不弹出快捷粘贴条。清空剪贴板或复制敏感内容时会收起旧提示，仍在处理的旧图片也不会让提示重新出现。
