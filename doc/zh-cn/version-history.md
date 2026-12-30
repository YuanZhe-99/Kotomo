# 版本历史

## 0.4.6 (2026-12-30)

- **中文写作助手**为简繁体中文的六种操作分别提供示例，帮助设备端模型按要求调整文字。如果结果未通过检查，或改写时模型照抄了原文，Kotomo 会在本机换一种提示再试一次。你可以随时停止。详见[写作助手](ai.md)。
- **更详细**和**更简短**会检查字数是否按要求增减。展示建议前，Kotomo 还会核对换行，以及否定词、数字、时间和外文名称的相对顺序。如果改写未通过检查，原文会保留，你可以缩短选区再试。
- 将 librime 更新至 `1.19.1`，CC-CEDICT 更新至 `2026-12-30T03:34:35Z`。Android 端和主机构建都使用 librime 提供的词典索引常量。
- **已核对，未变化。** Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Boost `1.93.0`、Bazelisk `1.31.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`（Mozc 使用 `r29`）、SDK `37.2`（目标 `37`）、Build Tools `37.0.0`、CMake `4.4.5`、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit、Commons Compress `1.28.0`、Commons IO `2.22.0`、zstd-jni `1.6.0-3`、JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`、Unicode/Unihan/Emoji `18.0`、CLDR `49.1.0`、Kaikki `2026-10-30`、Rime 方案与数据、万象、雾凇 `2026.06.30`、白霜 `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、日本国土交通省铁路数据、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Kanjium、Tomoshi `2026-11-16`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 和 Leipzig/AOSP 英语词表。

## 0.4.5 (2026-12-30)

- **翻译**把两种语言放在同一行，点双向箭头即可交换方向。原文和译文可以分别滚动，宽屏上左右对照。预览后可复制或替换，替换后可以撤销。缺少模型时先显示来源和大致下载大小，由你决定是否下载。详见[离线翻译](ai.md)。
- **更多工具**按你的顺序排列快捷工具，把键盘布局和当前应用的设置分开。展开后，左侧工具和右侧设置可以同时使用。全局无痕开关留在工具区。
- **剪贴板**把底部空间留给卡片。点盾牌查看保留期限、排除当前应用或管理历史。暂停记录时，点提示即可查看原因。宽屏上会增加列数，大字号下会为文字留出更多空间。详见[用户指南](user-guide.md)。
- 旋转或展开时，三个面板会在同一允许使用的输入框中保留浏览状态。如果应用重新连接，Kotomo 会核对原文和选区，再恢复翻译。
- **已核对，未变化。** librime `1.19.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Boost `1.93.0`、Bazelisk `1.31.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`（Mozc 使用 `r29`）、SDK `37.2`（目标 `37`）、Build Tools `37.0.0`、CMake `4.4.5`、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit、Commons Compress `1.28.0`、Commons IO `2.22.0`、zstd-jni `1.6.0-3`、JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`、CC-CEDICT `2026-12-29T05:38:59Z`、Unicode/Unihan/Emoji `18.0`、CLDR `49.1.0`、Kaikki `2026-10-30`、Rime 方案与数据、万象、雾凇 `2026.06.30`、白霜 `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、日本国土交通省铁路数据、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Kanjium、Tomoshi `2026-11-16`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 和 Leipzig/AOSP 英语词表。

## 0.4.4 (2026-12-30)

- **旋转或切换内外屏后可以接着编辑**。输入框保持活动时，键盘会保留待选输入、已选词形和打开的面板。应用重新连接后，Kotomo 会核对输入框、原文与光标位置再恢复。
- **日语活用和句式**改为网格排列，宽屏下可并排查看读音、词义和用法。选好表达后先预览整句，再点「上屏」。候选栏出现「撤销」时，点一下即可回到刚才的编辑状态。
- **试用键盘 → 日语活用练习**带你从 `kite` 选到「来て」，再变成「来てください」。无需启用 Kotomo 即可查词、尝试不同说法和撤销操作，练习不会改变生词本。详见[用户指南](user-guide.md)。
- 修复日语查词时可能显示其他同音词释义的问题。叠加多层词典时，「来る」等词会按对应写法匹配释义。
- **已核对，未变化。** librime `1.19.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Boost `1.93.0`、Bazelisk `1.31.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`（Mozc 使用 `r29`）、SDK `37.2`（目标 `37`）、Build Tools `37.0.0`、CMake `4.4.5`、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit、Commons Compress `1.28.0`、Commons IO `2.22.0`、zstd-jni `1.6.0-3`、JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`、CC-CEDICT `2026-12-29T05:38:59Z`、Unicode/Unihan/Emoji `18.0`、CLDR `49.1.0`、Kaikki `2026-10-30`、Rime 方案与数据、万象、雾凇 `2026.06.30`、白霜 `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、日本国土交通省铁路数据、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Kanjium、Tomoshi `2026-11-16`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 和 Leipzig/AOSP 英语词表。

## 0.4.3 (2026-12-29)

- **写作助手**在配有兼容 Gemini Nano 模型的设备上支持简繁中文校对与改写。可手动修正语言、切换建议，复制或替换前能查看准确正文。英文和日文继续使用专用工具。可用性与语言质量因设备而异。
- **日语词汇解释**保留读音和原句。查看本句含义、用法、日文例句和译文后，可以回到原词条继续输入。两个 [AI 页面](ai.md)均在本机排版标题、加粗、列表、引用与代码。取消请求或回答不完整时不会替换原文。
- **拼音转日文**增加了用词不同的中日同义词，例如 `diannao` → `コンピューター`、`bingxiang` → `冷蔵庫`。日语汉字和片假名可分别开关，混合模式仍会提供原中文候选。
- 修复**试用键盘**和其他设置输入框重复避让软键盘的问题。短窗口内也能滚动到编辑框和对话框操作按钮，覆盖密码输入和自定义表情关键词等场景。
- CC-CEDICT 更新至 `2026-12-29T05:38:59Z`。[引擎契约](engine-contract.md)更新至第 `15` 版。[跨语言词库](lexicon-format.md)使用中文和日文维基词典中可双向印证的释义，并通过 CC-CEDICT 与 Mozc 核对读音和词形。
- **已核对，未变化。** librime `1.19.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Boost `1.93.0`、Bazelisk `1.31.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`（Mozc 使用 `r29`）、SDK `37.2`（目标 `37`）、Build Tools `37.0.0`、CMake `4.4.5`、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit、Commons Compress `1.28.0`、Commons IO `2.22.0`、zstd-jni `1.6.0-3`、JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`、Unicode/Unihan/Emoji `18.0`、CLDR `49.1.0`、Kaikki `2026-10-30`、Rime 方案与数据、万象、雾凇 `2026.06.30`、白霜 `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、日本国土交通省铁路数据、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Kanjium、Tomoshi `2026-11-16`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 和 Leipzig/AOSP 英语词表。

## 0.4.2 (2026-12-29)

- 混合模式下，提交前缀后可以继续输入剩余部分，查看片段备选后也能直接选回整句。同样的文字有不同上屏范围时，前缀旁会标出对应的原始字母。修复了修改片段或撤销上屏后再次选词不生效的问题。
- 改善展开列表中的拼音候选排序。香港繁体下，「的士」等本地用词更靠前。混合模式下，相邻字母打反、连续相同字母少打或多打一次时，键盘会保留原首选并提供纠错建议。
- 混合输入英文时，键盘会结合可用的按键落点和前一个词给出建议，保留 `API` 等大写缩写。日文模式输入 `shi` 或 `si` 时，「し」更靠前。继续输入或退格时，前面已确认且读音未变的文节会保留原来的写法。
- 浅色和深色键盘可分别选用主题，并随 Android 系统明暗自动切换。设置首页恢复使用 Kotomo 的原始应用图标。打开剪贴板历史时，键盘会补录断开连接期间漏掉且符合隐私规则的当前条目，重复打开不会产生重复记录。
- 开发方面，引擎契约升级至第 `14` 版，构建使用 CMake `4.4.5`。词库下载按统一的来源清单校验，发布签名复用主分支已通过检查的构建产物。详见[开发指南](development.md)。
- **已核对，未变化。** librime `1.19.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Boost `1.93.0`、Bazelisk `1.31.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`（Mozc 使用 `r29`）、SDK `37.2`（目标 `37`）、Build Tools `37.0.0`、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit、Commons Compress `1.28.0`、Commons IO `2.22.0`、zstd-jni `1.6.0-3`、JMdict/JMnedict/KANJIDIC2 `3.6.2+20261228215504`、CC-CEDICT `2026-12-28T09:15:13Z`、Unicode/Unihan/Emoji `18.0`、CLDR `49.1.0`、Kaikki `2026-10-30`、Rime 方案与数据、万象、雾凇 `2026.06.30`、白霜 `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、日本国土交通省铁路数据、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Kanjium、Tomoshi `2026-11-16`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 和 Leipzig/AOSP 英语词表。

## 0.4.1 (2026-12-28)

- 设置首页重新设计，点「试用键盘」即可在日间或夜间对话场景中试打。调整布局、手势、主题和表情时可即时预览，试打的文字不会写入输入历史。
- 万象等系列词库可一键全部下载，新增分支默认启用。可在详情页单独关闭不需要的分支，更新或开关整个系列都会保留选择。共用压缩包只下载一次，全程只显示一条进度和一个取消按钮。
- 长按中文、英文或日语候选词，可离线查看另外两种语言的释义，具体内容取决于词典收录情况。每种输入语言都能单独设置首选释义语言，中文释义支持简繁切换。可收藏整个词或单条释义，原有日语收藏会保留。
- 修复首次启动解包中文词库时可能发生的崩溃，以及从展开的候选列表长按查词时的崩溃。收藏某条释义后，其他释义仍会正常显示。
- JMdict、JMnedict 和 KANJIDIC2 更新至 `3.6.2+20261228215504`。新增由 Kaikki / Wiktextract 提取的 `2026-10-30` 版中日文维基词典数据。许可、版本和校验值见[第三方清单](third-party.md)与 `build-lock.json`。
- **已核对，未变化。** librime `1.19.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Boost `1.93.0`、Bazelisk `1.31.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`、SDK `37.2`（目标 `37`）、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit、Commons Compress `1.28.0`、Commons IO `2.22.0`、zstd-jni `1.6.0-3`、CC-CEDICT `2026-12-28T09:15:13Z`、Unicode/Unihan/Emoji `18.0`、CLDR `49.1.0`、Rime 方案与数据、万象、雾凇 `2026.06.30`、白霜 `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、日本国土交通省铁路数据、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Kanjium、Tomoshi `2026-11-16`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 和 Leipzig/AOSP 英语词表。

## 0.4.0 (2026-12-28)

- 在设置中调整布局、手势、主题和表情时可以直接试按键盘。Expressive 键帽、对齐的中文九键与日语假名键、上下排列的候选和读音都与实际键盘共用布局。可以按名称搜索设置页面，在生词本中查看收藏的日语词汇。
- 长按日语候选即可查读音和释义。动词的词典、活用与句式集中在同一行切换，优先显示当前读音专属的释义。复制敏感内容会关闭旧的快捷粘贴提示，检查语音模型前也能看到麦克风授权入口。
- 可按语言或名称查找已安装与可下载的词库。自动更新默认选中，确认联网说明后才会执行。切换 JMdict 版本会沿用原词典的优先级和启用状态，新索引可用后才替换旧版。
- 新增万象、白霜、雾凇生僻字、维基百科、维基词典、SCOWL、Sudachi、日本铁路站名、mozcdic-ut 与 JMnedict 跨语言专名等可下载词库。查词新增 KANJIDIC2、Kanjium、Kaikki 和 Tomoshi。英语和日语扩展词库与个人词条参与候选，大词库在磁盘上分批排序。
- CC-CEDICT 更新至 `2026-12-28T09:15:13Z`。新增 Apache Commons Compress `1.28.0`、Commons IO `2.22.0` 与 zstd-jni `1.6.0-3`。来源和校验值见[第三方清单](third-party.md)与 `build-lock.json`。
- **已核对，未变化。** librime `1.19.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Boost `1.93.0`、Bazelisk `1.31.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`、SDK `37.2`（目标 `37`）、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit、JMdict `3.6.2+20261221203755`、Unicode/Unihan/Emoji `18.0`、CLDR `49.1.0`、Rime 方案与数据、雾凇 `2026.06.30`、白霜 `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 和 Leipzig/AOSP 英语词表。

## 0.3.2 (2026-12-27)

- 修复手机与虚拟显示器切换时 Android 重建输入法引发的原生引擎崩溃。反复绑定服务时也会复用同一个后台词库部署任务。
- 混合模式结合近期选词的语言区分中日同形词。各语言滑块改用统一刻度，短缩写的影响较小，句末重置临时偏好。
- 较短的词替换较长的组合预览后，仍能保留有效前文。搭配明确时，较少用的同音词也能进入首批候选。当前输入框内已确认的词语搭配还可改善下一词联想。
- 词库裁剪时保留更多常用动宾搭配。日语格助词也能帮助键盘在同音的动词与名词之间作出选择。
- [引擎契约](engine-contract.md) 升至第 13 版。转换测试新增 116 组前文对照，覆盖首批和细化候选、句末重置与无痕输入。
- CC-CEDICT 升至 `2026-12-27T03:30:34Z`，CLDR 升至 `49.1.0`。再次核对上次发布后更新的 Boost `1.93.0`、Bazelisk `1.31.0` 和 Activity Compose `1.13.1`。
- **已核对，未变更。** `librime` `1.19.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、LevelDB `1.23`、marisa-trie `0.3.1`、yaml-cpp `0.9.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、NDK `30.0.16248370`、Android SDK `37.2`（目标 `37`）、Compose BOM `2026.12.00`、`gradle/libs.versions.toml` 中的 AndroidX 与 ML Kit 依赖、JMdict `3.6.2+20261221203755`、Unicode/Unihan/Emoji `18.0`、Rime 方案与数据、rime-ice `2026.06.30`、rime-frost `1.0.6`、zhwiki `0.3.1`、THUOCL、SudachiDict `20261015`、NEologd、mozcdic-ut `2026-12-16`、SCOWLv2 `2026.02.25`、Noto Emoji `2026-09-24`、Twemoji `17.0.3`、AOSP dicttool 与 Leipzig/AOSP 英文词表。具体修订见 `build-lock.json` 和[第三方来源](third-party.md)。

## 0.3.1 (2026-12-23)

- **三引擎原生分数透传与混合句内 N-best 召回**（[engine-contract.md](engine-contract.md)）：
  - 将 `KotomoRimeApi` 升级至第 3 版，把量化的 `rime::Phrase::weight()` 对数概率与候选来源类型传入混合模式中文收尾阶段，在 `librime` 邻键纠错覆盖多词整句时自动恢复精确切分，按音节对生僻同音拼词施加惊奇度惩罚，并将混合句内中文拼音子片段扩展为自适应前 4 名 N-best 召回。
  - 将句内英文单词与锁定的非假名片段统一作为 `FIXED_VALUE` 固定段送入单次 `MozcEngine::PinnedConvert` 调用（`KotomoMozcApi` 第 3 版），在跨语言边界两侧完整保留日文整句上下文并生成多段 N-best 组合。
  - 将 `KotomoEnglishApi` 升级至第 3 版，无需 JVM 即可基于内置 QWERTY 邻近网格直接调用 `Dictionary::getSuggestions`，在混合模式中支持英文拼写/邻键纠错及“英文纠错 → 日语外来语”联动，同时保护 0 号位原始拼写不被误占。
- **质量分层的跨语言词库（`KOLX` 第 2 版）**（[lexicon-format.md](lexicon-format.md)）：将 `cross.klx` 升级至格式第 2 版（每条记录 16 字节），新增纯 Mozc `base_cost`、7 类 `CrossPos` 词性、4 级 JMdict 常用度与派生置信度、无空格句内准入开关及按代价边际的自适应剪枝。
- **状态化束搜索解码、跨引擎校准排序与句内搭配加权**：
  - 将 `core/mixed/decode.cc` 升级为状态化束搜索（区分带分隔符切换与无空格连续语种切换惩罚、抑制无空格短小写英文误切、引入 `CrossPos` 助词接续约束及 Stage-0 长句多路径多样性保护）。
  - 新增 7 特征 L2 正则化跨引擎线性校准表（`core/mixed/calibration.h`）、未知假名回显抑制，以及内部候选身份与展示合并（`sharedZhJa`）分离机制。
  - 将静态搭配索引 `collocations.kcol` 与英文二元组扩展至句内相邻片段边界，新增跨句个人子片段召回（`ProposeLearnedFragments`）与按覆盖率归一化的片段个人提权，并加入受隐私门禁保护的同输入框混合模式共现重排（`Collocations.rerankMixed`）。
- **增量网格缓存与协作式 Stage-1 取消**：新增会话级 `LatticeCache` 前缀边复用（`key`、`backspace` 与 `refine` 与全新 `set` 逐位一致；Stage-1 `refine` 零提议调用直接复用 Stage 0 未锁定网格）及无锁原子 `Core.cancel()`，在新按键到达时立即协作式中止过期的 Stage-1 细化计算。
- **上游版本核对（2026-12-23）**：升级 `librime` `1.18.0` → `1.19.0`、`cc-cedict` → `2026-12-23T06:21:29Z`、`jmdict-simplified` → `3.6.2+20261221203755`。核对后未变：Mozc `3.35.6354`、OpenCC `ver.1.4.2`、HeliBoard `v4.2`、LevelDB `1.23`、`marisa-trie` `v0.3.1`、`yaml-cpp` `0.9.0`、Boost `1.92.0`、`rime-ice` `2026.06.30`、`rime-frost` `1.0.6`、`mozcdic-ut` `2026-12-16`、`zhwiki` `0.3.1`、SudachiDict `v20261015`、SCOWLv2 `rel-2026.02.25`、Unihan `18.0.0`、Unicode Emoji `18.0`、CLDR `49.0.0`、Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、Compose BOM `2026.12.00`、NDK `30.0.16248370` 与 Android API `37.2`。

## 0.3.0 (2026-12-17)

- **前文同音词消歧、动态语言偏置与空闲下一词联想**（[engine-contract.md](engine-contract.md)、[lexicon-format.md](lexicon-format.md)）：
  - 新增单输入框内存前文追踪器 `ContextTracker`（最多保留光标前 32 个 UTF-16 码元，进入输入框时由 `EditorInfoCompat.getInitialTextBeforeCursor` 一次性注入，打字全程零跨进程 IPC）与同框相邻上屏临时共现计数。
  - 新增编译型静态搭配索引 `collocations.kcol`（`KCOL` 第 1 版，提取自 `rime-essay` 平滑 PMI 与 Mozc 汉字复合词）及 `KotomoEnglishApi` 第 2 版 `bigram` 查询，在中文、日文与混合模式下自动完成同音词消歧（`读` + `shu` → `书`、`种` + `shu` → `树`；`新聞` + `kisha` → `記者`）。
  - 新增按整句歧义度自适应缩放的 `AnalyzeContextBias` 语言偏置模型及高置信度空闲下一词联想（`Collocations.suggestNextWords`）。
- **个人学习（`LearnedFormat` 第 2 版）与 Stage-0 常用词召回**（[settings-format.md](settings-format.md)）：跨重启保留 30 天半衰期浮点衰减精度，区分显式点选 `active_strength` 与封顶默认上屏 `default_strength`，隔离 `raw_pattern` 分词模式，支持 `CommitDelta` 退格撤销还原，将引擎契约升至第 12 版（基于 `PersonalIndex` 的批量 `learn batch` 与 Stage-0 个人整词召回），并为**设置 › 隐私 › 查看已学习内容**补齐全文搜索、状态筛选与分页浏览。
- **跨输入框隐私隔离与版本化数据安全**（[backup.md](backup.md)、[clipboard.md](clipboard.md)、[ai.md](ai.md)）：统一全局无痕、按应用禁学、敏感/直输框与直接启动下的 `mayPersonalize` 门禁；将 AI 替换、手写/手写笔会话、语音回调、上屏撤销及 `QuickPaste` 粘贴条严格绑定至当前输入框会话序号；新增设置原始导入修改前全量预校验、Keystore 加密恢复前撤销快照（`KUND` 第 1 版，清除学习时同步擦除）以及采样时间戳同步批处理。
- **上游版本核对（2026-12-17）**：升级 Gradle `9.9.1` → `9.9.4`、AGP `9.5.2` → `9.5.3`、Kotlin `2.4.21` → `2.5.0`、Compose BOM `2026.09.00` → `2026.12.00`、Lifecycle `2.11.0` → `2.11.1`、Core KTX `1.19.1` → `1.20.0`、ML Kit GenAI Prompt `1.0.0-beta5` → `1.0.0`、`librime` `1.17.0` → `1.18.0`、`rime-luna-pinyin`/`rime-prelude`/`rime-essay`/`rime-stroke`、JMdict `3.6.2+20261215195728`、CC-CEDICT `2026-12-17T05:49:14Z`、`rime-frost` `1.0.4` → `1.0.6` 与 `mozcdic-ut` `2026-12-16`。核对后未变：Mozc `3.35.6354`、OpenCC `ver.1.4.2`、HeliBoard `v4.2`、LevelDB `1.23`、`marisa-trie` `v0.3.1`、`yaml-cpp` `0.9.0`、Boost `1.92.0`、Unihan `18.0.0`、Unicode Emoji `18.0`、CLDR `49.0.0`、`rime-ice` `2026.06.30`、`zhwiki` `0.3.1`、SudachiDict `v20261015` 与 SCOWLv2 `rel-2026.02.25`。

## 0.2.2 (2026-12-06)

- **日语长按保留输入词原型与 `Beta` 标识**：长按日语候选（含 `紹介`、`勉強` 等サ变动名词）时在面板标题与默认词典页保留输入词原型而不再自动改写为 `〜する`，新增**原型 / 当前变形**查词切换胶囊，并为**活用变形**与**语法句型**标注 `Beta` 提示。
- **开源分层日语参考词典**（[dictionaries.md](dictionaries.md)）：支持多层只读 `.kdic`（`KJPD` v1）词典叠加查词与跨层音调声调核合并，新增经 SHA-256 校验的 **JMdict 常用词**与 **JMdict 完整版**设备端流式下载编译，并支持本地导入 **Yomitan** `.zip`、JMdict JSON 与 `.kdic` 文件。
- **可选 Gemini Nano 日语词义解析**（[ai.md](ai.md)、[decisions.md](decisions.md#adr-017-通过-gemini-nano-prompt-api-提供设备端日语词义解析)）：在日语词典详情页新增内联 `AI Explain` 胶囊，在 `ai.enabled` 总开关下启动前台 `AiActivity`（`com.google.mlkit:genai-prompt`）提供多语言词义讲解。
- **上游版本核对（2026-12-06）**：新增 `com.google.mlkit:genai-prompt:1.0.0-beta5`；`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2` 与 CC-CEDICT `2026-12-06T07:40:29Z` 核对后未变。

## 0.2.1 (2026-12-06)

- **点按候选词触觉反馈**（[settings-format.md](settings-format.md)）：在**设置 › 按键与手势**中新增独立的**点按候选词时震动**开关（`keys.candidate_haptics`，默认开启）。
- **组合期间按模式自定义短按与长按回车**（[decisions.md](decisions.md#adr-010-混合模式组合期间的空格与回车行为)）：为混合、中文与日文模式新增 `<mode>.enter_long_press`（`shown`、`first`、`off`），并在调整短按回车时自动联动互换配对项。
- **构建工具 `.deps/` 自动刷新**：更新 `EmojiData.java` 与 `CrossLexicon.java`，在上游锁定哈希更新时自动重新下载并原子替换本地旧缓存文件。
- **上游版本核对（2026-12-06）**：`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2` 与 CC-CEDICT `2026-12-06T07:40:29Z` 核对后未变。

## 0.2.0 (2026-12-06)

- **内置日语词典、音调高低、离线发音与语法句型**（[dictionaries.md](dictionaries.md)）：
  - 新增内置二进制日语词典 `jp_dict.kdic`（`KJPD` v1），支持无锁二分查词、中英双语释义、多读音胶囊切换、按拍对齐的 NHK 音调高低折线（`PitchAccentText`）、离线 `ja-JP` 语音朗读（`JapaneseSpeaker`）以及本地生词本收藏（`files/keyboard/vocab.json`）。
  - 将 `FormsPanel` 升级为恒定等高（`0px` 高度跳动）的三合一全尺寸面板（**词典**、13 × 4 **活用变形**矩阵与 55 条 JLPT N5–N1 **语法句型**），在日文与混合模式下长按日语候选词直达。
- **上游版本核对（2026-12-06）**：升级 CC-CEDICT → `2026-12-06T07:40:29Z`；`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2` 与 HeliBoard `4.2` 核对后未变。

## 0.1.8 (2026-11-23)

- **恒定高度顶栏与单行快捷粘贴条重设计**（[clipboard.md](clipboard.md)）：将实时分段收拢入 `SegmentPanel`，并将 `QuickPasteStrip` 重设计为共享 `barContainer` 的 `52dp` 单行粘贴条（左侧**更多**按钮、自适应主题色的验证码/文本/图片胶囊、右侧**关闭**按钮及同框打字自动静默），彻底消除输入过程中的键盘高度跳动。
- **上游版本核对（2026-11-23）**：`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2` 与 HeliBoard `4.2` 核对后未变。

## 0.1.7 (2026-11-22)

- **全模式符号页补齐与成对括号不跨半区**：全面梳理混合、中文、日文、英文与 PC 模式的两页符号键盘，无重复地直接覆盖全部 32 个可打印 ASCII 符号，并保证分体布局下所有成对括号与引号不被左右半区拆断。
- **上游版本核对（2026-11-22）**：`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2` 与 HeliBoard `4.2` 核对后未变。

## 0.1.6 (2026-11-22)

- **双击 Shift 大写锁定（Caps Lock）**：新增 Gboard 风格的 400 ms 双击 Shift 大写锁定状态机（`ShiftState`）、专属大写锁定图标与 TalkBack 无障碍播报，并在混合模式大写输入期间保留大写锁定键不被 `分词` 键覆盖。
- **上游版本核对（2026-11-22）**：`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2` 与 HeliBoard `4.2` 核对后未变。

## 0.1.5 (2026-11-21)

- **日语活用变形与四级敬语矩阵**：支持动词与形容词在**简体**、**礼貌体**、**尊敬语**与**谦让语**四级语体下的活用变形（含不规则敬语词汇替换、整句谓语局部替换以及 `core/mozc` 复合活用词干词性保持）。
- **上游版本核对（2026-11-21）**：`librime` `1.17.0`、Mozc `3.35.6354`（更新预编译 Android 胶水库）、OpenCC `1.4.2` 与 HeliBoard `4.2` 核对后未变。

## 0.1.4 (2026-11-20)

- **连续按键期间顶栏平滑刷新**：在新按键快照返回前保留上一帧片段芯片不闪烁隐藏，消除快速打字时的顶栏高度抖动。
- **上游版本核对（2026-11-20）**：`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2` 与 HeliBoard `4.2` 核对后未变。

## 0.1.3 (2026-11-20)

- **分组片段编辑与 `中日` 同形汉字字形切换**（[engine-contract.md](engine-contract.md)）：新增按语种与读音分组的片段候选卡片、中日同形字识别（`中日` 角标）以及候选详情栏一键 `→ 日` / `→ 中` OpenCC 字形转换（引擎契约第 10 版），并修复内联自动填充芯片对长按弹窗的遮挡。
- **上游版本核对（2026-11-20）**：升级 Android Gradle Plugin `9.5.1` → `9.5.2`，其余上游保持不变。

## 0.1.2 (2026-11-19)

- **输入框智能适配、现代中文词表与加密图片剪贴板**：仅在用户显式开启单应用**在此应用按代码输入**时启用代码直输模式，长按气泡改为精确锚定在所按按键正上方，构建期将 `rime-ice` `2026.06.30` 高频现代词表合入内置 `luna_pinyin`（并支持后台编译 `zh-ice-base` / `zh-ice-ext` 下载包），同时为剪贴板与快捷粘贴条新增 Keystore 加密的 `PNG`/`JPEG`/`WebP`/`GIF` 图片记录与粘贴支持。
- **上游版本核对（2026-11-19）**：新增 `rime-ice` `2026.06.30`；`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2` 与 HeliBoard `4.2` 核对后未变。

## 0.1.1 (2026-11-19)

- **英转日词库优化、中文前缀分段上屏与候选语言角标**：改进 `cross.klx` 中的 JMdict 外来语/名词权重与英文词形还原匹配，新增混合模式音节对齐的中文前缀候选与分段上屏（引擎契约第 9 版），支持展开面板长按查看候选详情，并新增混合候选 `中` / `EN` / `日` 语言角标（`mixed.language_tags`）。
- **上游版本核对（2026-11-19）**：`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、Gradle `9.9.1`、AGP `9.5.1`、Kotlin `2.4.21`、Compose BOM `2026.09.00`、ML Kit GenAI `1.0.0-beta1`、ML Kit Translate `17.0.3`、NDK `r30`、CC-CEDICT `2026-11-14T02:25:17Z`、JMdict `3.6.2+20261109214828`、Unicode `18.0` 与 CLDR `49.0.0` 核对后未变。

## 0.1.0 (2026-11-14)

- **首个公开发布版本**：支持中文（`librime` `1.17.0` + OpenCC `1.4.2`）、日文（Mozc `3.35.6354`）、英文（HeliBoard `4.2` AOSP LatinIME 核心）及三语连续整句**混合模式**（`libkotomo_core.so` + `cross.klx`）的 Android 本地优先输入法，包含手机/平板/折叠屏/单手/悬浮/PC 远控布局、模糊音与双拼、十二键日语滑行与模糊假名、`v` 快捷输入与 `u` 笔画查字、自定义主题与 Noto Color Emoji 下载、带可选密码保护的个人与在线词库、Keystore 加密剪贴板与验证码提取、可选 Gemini Nano 写作助手与 ML Kit 离线翻译/手写、Android 12+ 设备端语音输入、外接实体键盘支持，以及 `.kbak` 备份恢复与 WebDAV 同步。
- **初始锁定上游版本（2026-11-14）**：`librime` `1.17.0`、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`、Gradle `9.9.1`、AGP `9.5.1`、Kotlin `2.4.21`、Compose BOM `2026.09.00`、NDK `30.0.16248370`、API `37.2`、ML Kit GenAI `1.0.0-beta1`、ML Kit Translate `17.0.3`、ML Kit Digital Ink `19.0.0`、CC-CEDICT `2026-11-14T02:25:17Z`、`jmdict-simplified` `3.6.2+20261109214828`、Unicode `18.0.0` 与 CLDR `49.0.0`。
