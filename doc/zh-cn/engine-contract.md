# 引擎 ↔ 应用契约

本文定义 Android 应用层与原生混合输入协调层（`core/mixed/`，当前为**契约第 12 版**：`core/mixed/snapshot.h` 中的 `kContractVersion` 与 `engine/Snapshot.kt` 中的 `Snapshot.VERSION`）之间的二进制通信协议。原生侧编译为 `libkotomo_core.so`（`core/mixed/session.h`、`jni/core_jni.cc`），Kotlin 侧为外观类 `engine/Core.kt` 与解码器 `engine/Snapshot.kt`。混合模式完全运行在该契约之上（日文模式也通过该契约获取跨语言与模糊假名候选），单语中文、日文与英文模式则同时调用各自的单引擎外观类（`engine/Rime.kt`、`Mozc.kt`、`English.kt`）。架构取舍依据见 [decisions.md](decisions.md#adr-008-混合输入协调层所在的动态库边界) 与 [ADR-009](decisions.md#adr-009-二进制快照协议格式)。

## 总体形态

- **每键单次 JNI 跨界**：单一 Kotlin 外观类封装 `libkotomo_core.so`，且仅在专用引擎线程调用。协调层通过纯 C 函数表在进程内直接访问 `librime`、Mozc 与英文建议核心，因此无论一次按键涉及几个引擎，均只发生一次 JNI 跨界。
- **紧凑二进制帧**：每次调用输入一条二进制请求（携带应用侧递增的 `generation` 代号以及按键或控制命令），输出一份自包含的二进制候选快照。按键路径上绝无 JSON 序列化，也绝无逐候选词的 JNI 往返。
- **有状态原生会话**：原生 `Session` 在多次请求之间维护当前组合状态——已输入的字母与分词边界符号、每键触控坐标、模式选项、前文上下文窗口、已锁定的片段、单步上屏撤销记录及增量缓存。
- **契约自身不产生持久化学习**：选词命令只告知应当上屏的文本，不在协调层内落盘学习；仅当目标输入框允许个性化时，应用层才记录确认上屏的结果并通过 `learn` / `learn batch` 下发代价调整。

## 输入：请求帧

所有整数均为小端序（little-endian）；字符串编码为 `u16` 字节长度后接原始 UTF-8 字节序列。

| 字段 | 类型 | 含义 |
|---|---|---|
| `magic` | 2 字节 | `"KR"` |
| `version` | `u16` | 契约版本号（`12`）；版本不匹配时直接拒绝 |
| `generation` | `u64` | 应用侧维护的单调递增请求代号，快照原样回传 |
| `command` | `u8` | 命令操作码（见下表 `0`–`15`） |
| `fields` | 可变长度 | 按下表固定顺序编码的命令参数 |

| 操作码 | 命令 | 参数字段 | 行为效果 |
|---|---|---|---|
| `0` | `set` | `string` 组合串 | 替换整个组合串（例如组合中途切换输入模式时交接字母），在 256 字节处截断；清空既有片段锁与撤销状态 |
| `1` | `key` | `u32` 码位；`i16` `x`、`i16` `y`（`1000 × 600` QWERTY 归一化坐标，无坐标时为 `−1`） | 追加 ASCII 字母或边界提示（`' '` 或 `'\''`）；不可组合字符或超过 256 字节的按键不改变会话 |
| `2` | `backspace` | — | 删除组合串末尾字符（若退格进入最后一个锁定片段，则仅解除该段锁定） |
| `3` | `clear` | — | 清空组合串、全部片段锁及原生撤销记录，不上屏任何文本 |
| `4` | `options` | `u8` 级别（`0` 保守、`1` 均衡、`2` 积极）；`u8` 开关位；`u8` 目标语言位；`i8 × 3` 语言权重（中、日、英 `−100..100`，每点折合 `40` 代价单位）；`u16` 日语模糊掩码 | 开关位：`0` 拼音 → 日语、`1` 英文 → 日语汉字、`2` 英文 → 片假名、`3` 长句内允许跨语言词、`4` 无痕/不留痕模式、`5` 拼音简拼声母。目标语言位：`0` 中文、`1` 日文、`2` 英文。日语模糊掩码 `0..11` 位：长音、促音 `っ`、拨音 `ん`、清浊音、半浊音、小假名 `ゃ/ゅ/ょ`、`じ/ぢ` 与 `ず/づ`、`ら` 代 `な/だ`、`ひ/し`、外来语变体、`l` 代 `r`、`cu` 代 `つ`（含未知位时拒绝） |
| `5` | `context` | `string` 光标前文 | 更新会话内存中的前文窗口，不影响既有片段锁与撤销记录；无痕位（bit `4`）开启时忽略并清空 |
| `6` | `select` | `u64` 快照代号；`u8` 阶段（`0` 或 `1`）；`u16` 候选下标 | 从该代号保留的 Stage-0 或 Stage-1 快照中提交指定候选：整串候选（`flags` bit `3` 为 1）提交后清空组合串；前缀候选（bit `3` 为 0）仅消耗前缀并重新转换剩余输入。代号或下标不匹配时不上屏 |
| `7` | `alternatives` | `u16` `begin`、`u16` `end` | 无副作用片段查询：仅返回覆盖字节区间 `[begin, end)` 的多语言候选，并填充快照的 `focus begin` / `focus end`（非法或切割锁定段的区间返回常规整串快照） |
| `8` | `lock` | `u64` 备选快照代号；`u16` 候选下标（`0xffff` 表示按原样字母锁定） | 将上一条 `alternatives` 快照对应的区间锁定为所选片段；其余未锁定部分围绕它转换，绝不改写已锁定片段 |
| `9` | `restore` | — | 解除所有片段锁定，按原始输入串重新整句转换 |
| `10` | `commit prefix` | `u64` 快照代号；`u8` 阶段（`0` 或 `1`）；`u16` 候选下标；`u16` `end` | 提交该候选中在片段边界 `end` 之前（含）结束的前半段；剩余输入继续组合，并将后续锁定偏移平移到新位置（保留英文多词之间的空格） |
| `11` | `undo` | — | 撤回紧邻上一次 `select` 或 `commit prefix` 的上屏结果，恢复组合串与片段锁定（仅支持单步；一旦发生新按键、`set`、`clear` 或进入无痕即失效） |
| `12` | `learn` | `string` 归一化输入串；`string` 上屏词面；`i16` 代价调整量 | 更新内存 `PersonalIndex` 中单条读法的代价偏移（负值提升排名、正值降低排名、`32767` 屏蔽不提供、`0` 移除条目；两个字符串均为空时清空全表）。无痕模式下忽略 |
| `13` | `refine` | —（`generation` 指向待细化的 Stage-0 快照） | 对标记了 `more = 1` 的快照执行无副作用的 Stage-1 完整候选扩展；直接复用 Stage 0 的未锁定前缀网格，最多返回 2,000 个候选 |
| `14` | `lock text` | `u16` `begin`、`u16` `end`；`string` 锁定词面；`string` 平假名读音；`u8` 目标语言（`0..2`） | 将完整字母边界区间 `[begin, end)` 直接锁定为指定文本、可选假名读音与目标语言（供日语活用变形与 `中日` 字形切换使用） |
| `15` | `learn batch` | `u8` `clear_first`（`0`/`1`）；`u16` `count`（`≤ 4096`）；随后 `count` 条 `(input, chosen, i16 adjust, u8 flags, i8 target, i8 typed, i8 origin, raw_pattern, reading)` | 单次 JNI 跨界批量更新有序 `PersonalIndex`（最多 4,096 条；`flags` bit `0` 可召回、bit `1` 置顶、bit `2` 启用 `raw_pattern`）。组合串为空时立即返回空快照，不触发任何底层引擎调用 |

无法合法解码的请求（魔数或版本号错误、未知命令或标志位、权重越界、缓冲区截断或存在多余尾部字节）不返回快照，也不修改任何状态。

### 前文上下文、个人召回、隐私隔离与两阶段可取消细化

- **前文上下文与搭配加权**：应用侧 `ContextTracker` 在内存中维护光标前最多 32 个 UTF-16 码元（进入输入框时由 `EditorInfoCompat.getInitialTextBeforeCursor` 一次性注入，在确认上屏或撤销时增量更新，在光标跳转、切换输入框或不允许个性化时立即清空——每键零 `getTextBeforeCursor` 跨进程 IPC）。协调层内 `AnalyzeContextBias` 计算带指数衰减的分词级语言偏置（在句末标点处重置，并在整句无歧义时自动衰减归零，确保明确输入保持原语言），同时结合 `collocations.kcol` 与英文 Bigram 对首段及句内相邻片段边界施加搭配提权。
- **Stage-0 个人常用词与片段召回**：在 Stage-0 候选截断之前，`Coordinator::Convert` 以 `O(log N + k)` 检索 `PersonalIndex`，召回最多 4 条满足目标语言、跨语言开关、`raw_pattern` 及锁定约束的整词学习记录（`recallable` 或 `pinned`）以及跨句个人子片段，并将整词代价锚定至同语言最佳整句，保证 Stage 0 与 Stage 1 排序一致。
- **严格隐私隔离**：应用侧统一计算 `mayPersonalize` 门禁（`!sensitive && !incognito && !direct && !locked`，涵盖按应用禁学开关）。一旦 `options` 启用无痕标志位（bit `4`），原生 `Session` 立即清空已存前文与撤销记录、丢弃后续 `context` 请求并跳过 `PersonalIndex`；退出无痕后绝不复用旧前文，且应用侧撤销记录严格绑定当前输入框会话序号。
- **两阶段返回、中文前缀候选与协作式取消**：
  - **16 字节及以上**的长组合串采用两阶段回答：按键或退格先返回高响应速度的 Stage-0 快照（保留各目标语言的多样化最优路径、不做触控邻近重查，并置 `more = 1`），随后引擎线程异步发起 `refine` 获取 Stage-1 完整列表。较短组合串立即返回最多 20 个混合候选及最多 6 个 `librime` 整串候选，若有更多单字/词组被截断则同样置 `more = 1`（`refine` 最多展开 1,500 个 `librime` 候选，总上限 2,000 个）。
  - 启用中文且无锁定、处于 16 字节以下常规路径时，前导完整非模糊拼音音节还会生成音节对齐的中文前缀候选（`flags` bit `3` 为 0），其代价始终钳制在最优整串候选加上 `chinese_prefix_margin` 之后，防止置顶前缀压过完整整句。
  - 同一组合串输入期间，`Session` 同时缓存单片段引擎查询（`CachedEngines`）与前缀不变网格边（`LatticeCache`）：追加按键仅提议触及新末尾的区间，退格直接截断前缀，Stage-1 `refine` 零提议调用直接复用 Stage 0 的未锁定网格。若 Stage-1 `refine` 执行途中用户按下了新键，应用侧调用线程安全无锁 `Core.cancel()`，`refine` 会在路径与引擎调用间隙协作式中止，绝不污染 Stage-0 状态。
- **触控邻近纠错、末尾未完音节与日语模糊假名**：
  - 触控坐标落在靠近相邻 QWERTY 键外侧四分之一区域（`≤ 50` 邻近单位）时，最多补充两条带模糊标记（`+2500` 起始惩罚）的邻键读法，同时确保既有首选不被挤占（原拼写无候选时在 0 号位保留原样字母）并按原拼写检查屏蔽列表。
  - 句末正在输入中的未完拼音音节（`zhongg`）或 1–3 个未构成完整假名的罗马字前缀（`ky`）可参与尾部组合，避免两键之间候选栏闪烁清空；开启简拼位（bit `5`）时句中支持声母简拼（`tq` → `天气`），但绝不拆散原本合法的完整全拼。
  - 开启的日语模糊规则会生成互不连带的罗马字改写（`cu` → `つ`、`la` → `ら`）及 2–6 假名区间改写（`ときょ` → `とうきょう`、`わだし` → `わたし`），事先经 `MozcEngine::WordCost` 核验词典存在性，丢弃模糊路径上的未知假名回显并对自由路径未知假名回显（`cost ≤ 1`）施加按拍惩罚。口语助词 `wa`（`は`）、`o`（`を`）、`e`（`へ`）始终内置支持；空格与撇号在所有语言中均作为固定分段边界（`ni kai` → `に` + `かい`）。

## 输出：候选快照

每份快照完整描述一次请求后的待上屏文本、当前组合串、光标偏移、可选的片段聚焦范围以及按最优优先排列的候选词及其组成片段：

| 字段 | 类型 | 含义 |
|---|---|---|
| `magic` | 2 字节 | `"KS"` |
| `version` | `u16` | 契约版本号（`12`） |
| `generation` | `u64` | 对应请求的代号 |
| `stage` | `u8` | `0` 表示首批候选，`1` 表示 `refine` 细化后的完整候选 |
| `more` | `u8` | `1` 表示后续可通过 `refine` 获取更多候选，否则为 `0` |
| `input` | `string` | 当前未上屏组合串 |
| `cursor` | `u16` | 光标在 `input` 中的字节偏移 |
| `focus begin`、`focus end` | `u16`、`u16` | `alternatives` 请求聚焦的字节区间（其余快照均为 `0, 0`） |
| `commit` | `string` | 本次命令确认上屏的文本（非提交类请求为空串） |
| `candidate count` | `u16` | 候选词数量 |
| `candidate.text` | `string` | 选中该候选后上屏的完整文本 |
| `candidate.target` | `u8` | 目标语言（`0` 中文、`1` 日文、`2` 英文） |
| `candidate.cost` | `i32` | 校准后的综合代价（越小越优；仅在同一快照内可比） |
| `candidate.flags` | `u8` | bit `0` 跨语言、`1` 模糊音或纠错、`2` Emoji、`3` 覆盖整个组合串、`4` 经个人学习提权、`5` 中日双语产出完全相同的整串字形（`sharedZhJa`） |
| `candidate.piece count` | `u16` | 按输入字节顺序排列的组成片段数量 |
| `piece.begin`、`piece.end` | `u16`、`u16` | 该片段对应的 `input` 字节区间 `[begin, end)` |
| `piece.text` | `string` | 该片段上屏的词面文本 |
| `piece.reading` | `string` | 日文片段为平假名读音，其余为原始输入字母 |
| `piece.typed` | `u8` | 该片段输入时所属的源语言（`0..2`） |
| `piece.origin` | `u8` | `0` `librime`、`1` Mozc、`2` 英文词典、`3` 拼音 → 日语词库、`4` 英文 → 日语词库、`5` 协调层规则（助词 `は/を/へ` 或句末未完罗马字） |
| `piece.marks` | `u8` | bit `0` 作为 `FIXED_VALUE` 送入 Mozc；bit `1` 由用户手动锁定 |

`Snapshot.decode` 逐项校验魔数、版本号、缓冲区长度、UTF-8 合法性、枚举值范围、片段区间边界、标志位掩码及零多余字节，任何一项校验失败即整包丢弃。

## 过期更新丢弃规则

界面记录当前屏幕上快照的 `(generation, stage)`。新到达的快照仅在 `new.generation > current.generation` 或（`new.generation == current.generation && new.stage > current.stage`）时才允许替换屏幕内容（C++ `Replaces` 与 Kotlin `Snapshot.replaces`），任何旧代号或同代号低阶段的慢速响应一律直接丢弃。

为防止用户点击 Stage-0 候选的瞬间恰好收到 Stage-1 更新导致错位，`select` 与 `commit prefix` 显式携带所点快照的 `(generation, stage, index)`，原生 `Session` 会同时保留当前最新代号的 Stage-0 与 Stage-1 两份候选列表。应用侧 `MixedEngine.commit` 先按对应阶段核对所点词面（若代号已推进则在相同输入串的新快照中安全重定位同词面候选），不匹配时保持原组合串不变并返回拒绝结果，绝不误删未上屏内容。

## 协调层背后的三引擎函数表

`libkotomo_core.so` 不链接任何语言引擎，也不跨库解析动态符号。`libkotomo_rime.so`、`libkotomo_mozc.so` 与 `libkotomo_english.so` 均仅导出 JNI 入口函数，各自通过 JNI 获取器（`Rime.api()`、`Mozc.api()`、`English.api()`）返回一张带版本号的静态纯 C 函数表地址，由 `Core.open` 传入 `core/mixed/device/api_engines.h`。若某可选引擎未打包（函数表为空），对应查询返回空结果，其余语言照常运行。

| 协调层提出的问题 | 回答方 | C 函数表接口 |
|---|---|---|
| 这段字母开头可以拼出哪些拼音音节 | `librime` 当前已部署方案的棱镜双数组字典树（`Prism::CommonPrefixSearch` + `QuerySpelling`），自动同步中文模式的模糊音、双拼与纠错规则 | `core/rime/jni/kotomo_rime_api.h`（`v3`）：`spellings` |
| 转换这串拼音音节 | `librime` 会话（以撇号连接音节，同时补充无撇号 `user_table` 用户词表查询与整句精确切分恢复），输出词面、量化对数权重 `weight_milli` 及来源类型 `KotomoRimeSource` | `kotomo_rime_api.h`（`v3`）：`convert` |
| 将前缀罗马字映射为平假名 | Mozc 组合器的罗马字映射表 | `core/mozc/kotomo_mozc_api.h`（`v3`）：`hiragana` |
| 在固定指定片段词面与分段边界的前提下整句转换假名 | `MozcEngine::PinnedConvert`——单次转换器调用即可将跨语言日语词、句内英文单词及锁定的非假名片段一并作为 `FIXED_VALUE` 送入 Mozc，完整保留左右句法上下文并返回各段 N-best 候选 | `kotomo_mozc_api.h`（`v3`）：`convert` |
| 该假名读音是否为词典词条及其词频代价 | `MozcEngine::WordCost`（`DictionaryInterface::LookupExact`），用于核验日语模糊假名规则候选 | `kotomo_mozc_api.h`（`v3`）：`known` |
| 该串是否为英文词典单词及其一元概率 | AOSP LatinIME 二进制词典结构策略精确查词（`getWordId`） | `core/english/jni/english_api.h`（`v3`）：`lookup` |
| 该英文词在前一英文词之后的二元条件概率 | LatinIME 二元组查询（`getWordAttributesInContext`） | `english_api.h`（`v3`）：`bigram` |
| 匹配该输入串的英文邻近纠错、补全与拆词建议 | LatinIME `Dictionary::getSuggestions`（内置 32 × 16 QWERTY `ProximityInfo` 网格，无需 JVM 介入） | `english_api.h`（`v3`）：`suggest` |

在开发主机上，`tests/conversion/run.sh` 将四个原生库加载进同一 JVM，完整穿过这套 JNI 与 C 函数表边界；独立原生评测程序 `kotomo_mixed_corpus` 则直接链接 `librime` 与英文核心，并通过本地行服务（`core/mozc/kotomo_mozc_service.cc`）访问由 Bazel 构建的 Mozc。

## 版本演进规则

凡修改请求操作码、字段宽度、标志位、来源枚举或字段语义，必须在同一提交中同步递增 `kContractVersion` 与 `Snapshot.VERSION` 并更新两侧编解码测试；任一侧读到不同版本号时直接丢弃缓冲区，绝不跨版本猜测。三张引擎 C 函数表同样各自携带独立版本号（`KOTOMO_RIME_API_VERSION`、`KOTOMO_MOZC_API_VERSION`、`KOTOMO_ENGLISH_API_VERSION`），在 `Core.open` 时严格校验。
