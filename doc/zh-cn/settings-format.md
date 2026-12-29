# 设置与存储格式

用户在 Kotomo 设置应用中调整的首选项统一存放在应用凭据保护存储目录下的 Preferences DataStore 文件 `files/datastore/settings.preferences_pb` 中。键盘主题、Emoji 字体样式、键盘自动记忆、中英日三语生词及义项收藏、混合模式已学习读法则存放在下文定义的带版本号 JSON 文件或 Keystore 加密容器文件中。

## 读写机制

- **同进程共享存储**：`KotomoService` 与 `MainActivity` 运行在同一主进程内，共享单例 `SettingsStore`（`app/src/main/java/com/yuanzhe/kotomo/settings/SettingsStore.kt`）。
- **按键路径零 I/O 快照**：`SettingsStore.flow` 暴露 `StateFlow<Settings>`，启动瞬间提供默认值并在数毫秒内异步载入磁盘数据（`SettingsStore.loaded` 在首次磁盘读取完成前保持 `null`，避免启动默认值误触发 `librime` 部署）。`SettingsStore.current` 无阻塞、无磁盘 I/O 地返回最新不可变 `Settings` 快照，可直接供主线程与引擎线程读取。
- **增量原子写入**：`SettingsStore.set`（保序后台写入）与 `SettingsStore.update`（挂起直至落盘）仅改写值发生变化的键；若底层文件损坏则自动回退为空文件（即默认值）。
- **应用内独立界面语言**：**设置 › 界面语言**直接调用 Android 系统 `LocaleManager`（`res/xml/locales_config.xml`，Android 13+），不存入此文件，与系统设置中的应用语言保持双向同步。

## 版本号与前向兼容

| 键名 | 类型 | 含义 |
|---|---|---|
| `format_version` | `int` | 最后写入该文件的格式版本号（当前写入 `1`，遇到更高版本号绝不降级） |
| `updated_utc_ms` | `long` | 最后一次修改的 UTC 毫秒时间戳 |

- 文件不存在或缺少某个键时按编译期默认值读取；新版本写入的未知键原样保留，绝不删除；无法识别的枚举名或越界数值在内存中按默认值生效，但在用户主动修改该项设置前保留磁盘原值，确保降级运行不丢失新版配置。
- 枚举值统一存储为稳定的小写英文标识符（如 `balanced`、`separate`、`simplified`）。

## 配置键一览

| 键名 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `default_mode` | string | `mixed` | 初始输入模式（`mixed`、`chinese`、`japanese`、`english`；若该模式被隐藏则回退至首个可见模式） |
| `modes.url_english` | boolean | `false` | 网址输入框（`TYPE_TEXT_VARIATION_URI`）强制英文直输（默认 `false` 保持常规转换，方便浏览器地址栏直接输入中/日文搜索词） |
| `modes.order` | string | `mixed,chinese,japanese,english,pc` | 语言切换顺序（逗号分隔；缺失模式自动补在末尾，未知新版模式保留在后） |
| `modes.hidden` | string | `""` | 在切换列表中隐藏的模式（若全部被列入隐藏，则全部恢复可见） |
| `mixed.level` | string | `balanced` | 混合模式跨语言积极度：`conservative`（跨语言代价翻倍）、`balanced`（原语言优先）、`aggressive`（跨语言代价减半） |
| `mixed.weight_chinese`, `mixed.weight_english`, `mixed.weight_japanese`, `mixed.weight_emoji` | int `0..100` | `70`, `60`, `60`, `30` | 三种语言的相同数值给予相同的手动偏好。取 `d = 滑块值 − 60`，将 `d × (30 + abs(d)) / 80` 向零取整后交给引擎，每点折合 `40` 代价单位。临时语言倾向不会改写设置。Emoji 的位置单独控制。 |
| `mixed.space` | string | `separate` | 混合模式组合期间空格行为：`separate`（标记分词边界）、`commit_first`（上屏首选）或 `next`（原地循环预览候选） |
| `mixed.enter` | string | `first` | 混合模式组合期间短按回车行为：`first`（上屏首选）或 `shown`（上屏原始字母） |
| `mixed.enter_long_press` | string | `shown` | 混合模式组合期间长按回车行为：`shown`、`first` 或 `off`（同短按） |
| `mixed.emoji_eager` | boolean | `true` | 输入完整匹配 Emoji 关键词时（如 `cat`、`pingguo`），将该词最佳 Emoji 提前至第 4 顺位以内，不受低 Emoji 权重影响 |
| `mixed.language_tags` | boolean | `true` | 在混合模式候选词旁显示 `中` / `EN` / `日` / `中日` 语言角标 |
| `mixed.abbreviation` | boolean | `true` | 允许在混合模式组合串中使用拼音首字母简拼（`tq` → `天气`） |
| `mixed.cross.*`, `japanese.cross.*` | boolean | `true` | 混合模式与日文模式各自保存独立的跨语言开关，包括 `pinyin_to_kanji`（含同义日语汉字词）、`pinyin_to_katakana`（词典收录的同义片假名词）、`english_to_kanji`、`english_to_katakana`、`whole_sentence`、`readings` 与 `emoji` |
| `chinese.space`, `chinese.enter`, `chinese.enter_long_press` | string | `commit_first`, `shown`, `first` | 中文模式组合期间的空格（`commit_first` / `next`）、回车（`shown` / `first`）与长按回车（`first` / `shown` / `off`） |
| `chinese.script` | string | `simplified` | 中文输出字形：`simplified`、`traditional`（OpenCC 标准）、`taiwan` 或 `hong_kong`（含地区习惯词提权） |
| `chinese.double_pinyin` | string | `none` | 双拼方案：`none`（全拼）、`microsoft`、`sogou`、`xiaohe` 或 `ziranma` |
| `chinese.nine_key` | boolean | `false` | 中文模式启用九宫格（T9）拼音布局 |
| `chinese.key_correction` | boolean | `true` | 全拼中文模式启用 `librime` QWERTY 邻近按键纠错（[ADR-016](decisions.md#adr-016-中文模式采用-librime-邻键搜索而非触控坐标纠错)），混合模式允许一次编辑的拼音纠错。模糊音与简拼仍独立控制。 |
| `chinese.fuzzy.<rule>` | boolean | `false` | 11 项互不连带的模糊音独立开关：`z_zh`、`c_ch`、`s_sh`、`n_l`、`f_h`、`l_r`、`an_ang`、`en_eng`、`in_ing`、`ian_iang`、`uan_uang` |
| `chinese.quick_input`, `chinese.quick_custom` | boolean, string | `true`, `""` | 启用中文 `v` 前缀快捷输入（日期、大小写数字、金额、Unicode、算术）及自定义 `缩写=文本` 替换表 |
| `chinese.stroke_lookup` | boolean | `true` | 启用中文 `u` 前缀 `h/s/p/n/z` 笔画反查 |
| `chinese.idioms` | boolean | `true` | 安装 `zh-thuocl-idioms` 成语词包后，上屏成语前半段时自动提示补全后半段 |
| `japanese.space`, `japanese.enter`, `japanese.enter_long_press` | string | `next`, `shown`, `first` | 日文模式组合期间的空格（`next` / `commit_first`）、回车（`shown` / `first`）与长按回车（`first` / `shown` / `off`） |
| `japanese.flick` | boolean | `false` | 日文模式启用十二键滑行（Flick）假名布局 |
| `japanese.fuzzy.<rule>` | boolean | `false` | 日文与混合模式共用的 12 项日语模糊开关：`long_vowel`、`sokuon`、`moraic_n`、`voiced`、`semi_voiced`、`yoon`、`yotsugana`、`ra_na_da`、`hi_shi`、`loanword`、`l_as_r`、`cu` |
| `english.suggestions`, `english.auto_capitalize` | boolean | `true`, `true` | 英文候选栏纠错/联想建议开关及句首自动大写 |
| `layout.split`, `layout.thumb_zone_dp` | string, int `200..340` | `auto`, `268` | 分体键盘策略（`auto`、`always`、`never`）及单侧分体半区宽度（`dp`） |
| `layout.tabletop_lower_half` | boolean | `true` | 折叠屏半折悬停姿态下将键盘整体移至横向折痕下方 |
| `layout.one_handed` | string | `off` | 旧版全局单手回退值（`off`、`left`、`right`），仅在 `memory.json` 无当前屏幕记录时读取 |
| `layout.height_percent`, `layout.space_percent` | int `80..120`, `60..140` | `100`, `100` | 键盘整体高度比例与空格键宽度比例 |
| `layout.number_row`, `layout.mirrored`, `layout.floating` | boolean | `false`, `false`, `false` | 顶部独立数字行、功能键左右镜像、可自由拖动的悬浮键盘 |
| `keys.gap_dp`, `keys.text_percent` | int `2..12`, `80..140` | `6`, `100` | 按键间距（`dp`）与按键字符字号比例 |
| `theme.expressive`, `keys.preview` | boolean, boolean | `true`, `true` | Expressive 设置与键帽样式，以及按下按键时的字符气泡。外观预览复用实际键位布局，配色相互独立。 |
| `theme.appearance` | int `0..2` | `0` | 设置和写作助手的明暗模式。`0` 跟随系统，`1` 为浅色，`2` 为深色。键盘主题保留独立配色。 |
| `study.native` | string | `system` | 首选释义语言。默认跟随设备语言，与应用界面语言无关。也可指定为 `zh`、`en` 或 `ja`。 |
| `study.zh`、`study.en`、`study.ja` | string | 未设置 | 按显示顺序记录另外一种或两种语言，以逗号分隔。空字符串表示关闭该输入语言的释义，移除该项可恢复自动排序。 |
| `study.readings`、`study.examples`、`study.traditional` | boolean | `true`、`true`、`false` | 显示读音、显示例句，以及用繁体字显示中文释义。 |
| `keys.long_press_symbols`, `keys.corner_hints`, `keys.long_press_custom` | boolean, boolean, string | `true`, `true`, `""` | 长按输入次级符号、按键角标提示及自定义 `字母=符号串` 映射 |
| `keys.shift_separator` | boolean | `true` | 小写拼音组合期间将 Shift 键临时切换为音节分隔符 `'`（`分词`） |
| `keys.backspace_restores_commit` | boolean | `false` | 混合模式整句上屏后紧接着按退格键可撤回上屏并恢复带分段锁定的组合串 |
| `keys.haptics`, `keys.candidate_haptics`, `keys.sound` | boolean | `true`, `true`, `false` | 按键震动、点按候选词震动与系统按键音效 |
| `gestures.space_cursor`, `gestures.delete_swipe`, `gestures.double_space_period`, `gestures.space_language`, `gestures.smart_space` | boolean | `true` | 各项手势独立开关：空格滑动移光标、退格左滑删整词、双击空格输句号、长按空格切语言、英文标点智能空格 |
| `punctuation.smart_quotes`, `punctuation.auto_pair` | boolean | `false` | 非代码/网址/邮箱框下的智能弯引号与括号/引号成对补全 |
| `toolbar.order`, `toolbar.hidden` | string | 全部 14 项工具；默认隐藏 10 项 | **更多**按钮之后的工具栏顺序及收纳进**更多**网格的工具列表（`clipboard`、`ai`、`translate`、`settings`、`edit`、`emoji`、`language`、`dictionaries`、`themes`、`floating`、`undo`、`redo`、`handwriting`、`voice`） |
| `toolbar.inline_autofill` | boolean | `true` | 在空闲工具栏位置展示 Android 11+ 系统自动填充建议芯片 |
| `emoji.favorites`, `emoji.combos`, `emoji.mappings` | string | `""` | 按行存储的收藏 Emoji（最多 64 个）、自定义 Emoji 组合串与 `单词=Emoji` 映射 |
| `emoji.large` | boolean | `false` | 同时放大键盘表情面板与设置预览中的表情，并增加间距。 |
| `theme.choice`, `theme.key_radius_dp` | string, int `0..24` | `system`, `12` | 初始主题基色（`system`、`light`、`dark`、`dynamic`）与按键圆角半径，仅在 `files/themes/current.json` 尚未创建前读取 |
| `privacy.incognito`, `privacy.learned_encrypted` | boolean | `false`, `false` | 全局无痕模式开关与混合模式学习记录 Keystore 加密开关 |
| `clipboard.history`, `clipboard.quick_paste`, `clipboard.retention_days`, `clipboard.excluded_apps` | bool, bool, int `1..90`, string | `true`, `true`, `7`, `""` | 剪贴板历史开关、60 秒快捷粘贴条开关、未固定条目保留天数及排除应用包名列表 |
| `ai.enabled` | boolean | `false` | 设备端 Gemini Nano 写作助手、日语词义解析与 ML Kit 离线翻译总开关（[ai.md](ai.md)） |
| `pc.enabled`, `pc.host`, `pc.wide` | bool, string, string | `false`, `windows`, `full` | 是否在模式切换中显示 PC 布局、目标主机快捷键风格（`windows`、`macos`、`linux`）及宽屏布局样式（`full` 全键盘或 `split` 分体） |

## 主题文件（`current.json`）

当前生效的键盘外观保存在 `files/themes/current.json`（`settings/Themes.kt`），每次更改通过临时文件加原子重命名落盘：

| 字段 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本（当前写入 `2`；兼容读取 `1` 且绝不降级更高版本） |
| `updated_utc_ms` | long | UTC 毫秒写入时间戳 |
| `base` | string | 基础色板：`system`、`light`、`dark` 或 `dynamic`（Android 12+ Material You） |
| `key_radius_dp` | int（`0..24`） | 按键圆角半径（`dp`） |
| `name` | string（`≤ 40` 字符） | 内置或保存主题的名称（未命名时省略） |
| `colors` | object | 覆盖在 `base` 之上的自定义 `#RRGGBB` / `#AARRGGBB` 颜色：`background`、`key`、`key_function`、`key_pressed`、`text`、`text_secondary`、`accent`、`on_accent`、`candidate`、`candidate_text` |
| `background_image` | string | `files/themes/images/` 下的纯 `.png` 文件名（拒绝一切路径分隔符） |
| `background_opacity` | int（`0..100`） | 背景图片不透明度百分比（默认 `60`） |
| `press_highlight` | boolean | 按下按键时是否高亮变色（默认 `true`） |

### 主题库文件（`library.json`）

`files/themes/library.json` 保存主题、各模式的专属配置和自动切换选项。有效的模式专属主题优先。其余模式开启自动切换后，按 Android 当前明暗使用对应的主题副本。未设置对应主题或关闭自动切换时使用 `current.json`。编辑副本不会改动另一套配置、原主题或已保存的主题。即使关闭自动切换，主题库也会保留这些主题引用的图片。

| 字段 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本为 `2`。版本 `1` 默认使用单一主题，重写时保留更高版本号和未知字段。 |
| `updated_utc_ms` | long | UTC 毫秒写入时间戳 |
| `themes` | array | 最多 100 个已保存主题对象，每项携带 `"id": "saved.<uuid>"` |
| `modes` | object | 各模式（`mixed`、`chinese`、`japanese`、`english`）绑定的 `saved.<uuid>` 或 `builtin.<name>` |
| `automatic` | boolean | 随 Android 系统明暗自动切换，默认为 `false`。 |
| `light_theme`、`dark_theme` | object | 两套独立的可选主题副本，格式与 `current.json` 相同。应用已保存的主题时一并复制其图片文件名。 |

导出的分享主题文件将背景图内联为 Base64 字段 `background_image_png`；导入时限制文件体积不超过 12 MB，逐项校验颜色与数值，将背景图片重编码为长边不超过 `2048 px` 的 PNG，并在预览确认后才启用。

## Emoji 字体样式文件（`style.json`）

`files/emoji/style.json`（`ime/EmojiStyles.kt`）记录 Emoji 面板使用的字体方案，同目录下存放按需下载并经 SHA-256 校验的 `noto-color-emoji.ttf` 或用户导入的 `custom.ttf`（上限 `40 MB` 的合法 TrueType / OpenType 字体）：

| 字段 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本（`1`） |
| `updated_utc_ms` | long | UTC 毫秒写入时间戳 |
| `style` | string | `system`、`noto` 或 `custom`（字体文件缺失时自动回退至系统默认字体） |
| `custom_name` | string（`≤ 60` 字符） | 导入字体的展示名称 |

## 键盘自动记忆文件（`memory.json`）

键盘在运行中自动记住的非显式偏好存放在 `files/keyboard/memory.json`（`ime/KeyboardMemory.kt`）：

| 字段 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本（`1`） |
| `updated_utc_ms` | long | UTC 毫秒写入时间戳 |
| `last_mode` | string | 全局最后选中的模式（`mixed`、`chinese`、`japanese`、`english`） |
| `apps` | object | 按宿主应用包名记录：`mode`、`pinned_mode`、`script`、`incognito`（`true` 表示“在此应用不学习”）与 `code`（`true` 表示“在此应用按代码输入”） |
| `emoji.recent`, `emoji.uses` | array, object | 最近发送的 Emoji（最多 32 个）与使用频次表（最多 200 项，发送达 2 次及以上进入**常用**栏） |
| `one_handed` | object | 按 `sw<最小宽度dp>-portrait` / `-landscape` 记录的单手位置 `side`（`off`、`left`、`right`）与宽度比例 `width_percent`（`66..92`，默认 `82`） |

该文件仅记录宿主包名与枚举状态，绝不保存任何输入文字；在敏感输入框、直输框与无痕模式下停止写入按应用记录与 Emoji 历史。

## 生词本文件（`vocab.json`）

收藏保存在 `files/keyboard/vocab.json`（`ime/VocabStore.kt`），由独立后台线程原子写入。没有 `language` 字段的词条按日语处理。编辑时保留未知字段，除整个词条外还可单独收藏某个义项。

| 键名 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本（`1`） |
| `updated_utc_ms` | long | UTC 毫秒写入时间戳 |
| `items` | list | 按收藏时间倒序排列，包含 `lemma`、`reading`、`pos`、`language`、`saved_utc_ms` 和 `zh_summary`、`en_summary` 或 `ja_summary` 中的释义摘要。单独收藏的义项可另含 `sense_target`、`sense_gloss`、`source`、`example` 和 `translation`。 |

## 混合模式已学习读法文件（`learned.json` / `learned.kenc`）

混合模式根据用户确认上屏的候选所积累的个人读法记录在 `files/keyboard/learned.json`（`ime/MixedLearning.kt`，容量上限 2,000 条，支持从版本 `1` 无缝升级至版本 `2`）：

| 键名 | 类型 | 含义 |
|---|---|---|
| `format_version` | int | 格式版本（当前写入 `2`） |
| `updated_utc_ms` | long | UTC 毫秒写入时间戳 |
| `readings` | list | 已学习读法数组（每个字符串限制在 `1..256` UTF-16 码元以内，单文件上限 4 MB） |
| `reading.input`, `reading.text` | string | 去除分隔符的小写 ASCII 输入串与确认上屏的词面 |
| `reading.count`, `reading.strength` | int, double | 取整计数（`≤ 1000`）与带 30 天半衰期的浮点衰减强度 |
| `reading.active_strength`, `reading.default_strength` | double | 显式点选候选（主动选词）与默认空格/回车上屏各自独立的衰减强度 |
| `reading.used_utc_ms` | long | 最后一次确认上屏的 UTC 毫秒时间戳 |
| `reading.rank`, `reading.rank_utc_ms` | string, long | 用户手动指定的排序覆盖（`pinned`、`demoted`、`blocked`；同一 `(input, raw_pattern)` 最多允许一条 `pinned`）及其独立修改时间 |
| `reading.raw_pattern`, `reading.reading` | string | 可选的显式分词模式（如 `xi'an`，防止污染无分隔符 `xian`）及经核实的平假名读音 |
| `reading.target`, `reading.typed`, `reading.origin`, `reading.whole_word` | int / bool | 供 Stage-0 整词与跨句片段召回使用的已核验来源元数据（外部 JSON 导入时自动剥离以防伪造） |

- **时间衰减与主被动打分**：每次上屏时按距离 `used_utc_ms` 的经过时间以 30 天为半衰期对浮点强度做指数衰减（取 `max(0, now - used_utc_ms)` 防止系统时钟回拨放大历史权重）。主动选词每次 `+1.0`（单次微调 `−1200`，持续选词平滑放大至最高 `−9500`）；默认直接上屏每次仅 `+0.25` 且封顶 `0.75`（最多 `−450`，绝不触发 Stage-0 召回或跨语言反超）。手动排序分别施加 `−20000`（置顶优先）、`+3000`（降低排序）或 `32767`（不再提供）；开启 `keys.backspace_restores_commit` 退格撤回上屏时会应用 `CommitDelta` 精确还原被容量淘汰的旧条目。
- **可选 Keystore 加密封装（`privacy.learned_encrypted`）**：开启后（[ADR-013](decisions.md#adr-013-已学习读法采用-android-keystore-可选加密)），明文 `learned.json` 会原子替换为由 Android Keystore `AES-256-GCM` 密钥 `kotomo_learned` 封装的 `files/keyboard/learned.kenc`：

```text
offset  size  content
0       4     magic "KLRN"
4       1     container version (1)
5       12    AES-GCM IV, fresh for every write
17      n     AES-256-GCM ciphertext of the JSON payload + 128-bit tag (AAD = bytes 0..4)
```

## 直接启动（Direct Boot）

开机后首次输入锁屏密码解锁前，凭据保护存储目录 `filesDir` 不可访问；键盘在设备保护存储的一次性临时目录中仅凭编译期默认配置运行，不读写任何个人历史文件，待设备解锁后自动切换至用户配置文件。

## 隐私保障

设置与主题文件仅保存开关选项与应用级布局偏好，绝不包含用户输入的文本、候选词或剪贴板内容，且应用清单全局设置 `allowBackup="false"` 禁止系统云备份提取。
