# 版本历史

## 未发布

- 上游（2026-12-23 核对）：将 `cc-cedict` 从 `2026-12-22T09:02:27Z`（`cf3e196d`）更新至 `2026-12-23T06:21:29Z`（`7ec98287`），因 MDBG 已替换当前导出文件（`cedict_1_0_ts_utf-8_mdbg.zip`），导致 `v0.3.1` CI 的 `data` 任务无法下载旧锁定文件（`java lexicon/CheckSamples.java` 40/40、误报 0/8；`cross.klx` 46,291,867 字节；`tests/conversion/run.sh` 0 回退）。核对后未变：`jmdict-simplified` `3.6.2+20261221203755` 及 `0.3.1` 中锁定的其余所有上游与工具链版本。

## 0.3.1（2026-12-23）

- 混合模式候选质量、三引擎原生分数透传与句内 N-best 召回（`Q12-B`、`KotomoRimeApi` v3、`KotomoEnglishApi` v3、`finish_chinese.cc`、`finish_japanese.cc`、`propose_english.cc`、`T10-Q02`、`T10-Q03`、`T08-Q01`）：
  - 升级 `KotomoRimeApi` 至第 3 版，将量化后的 `rime::Phrase::weight()` 与 `KotomoRimeSource` 来源枚举透传到 `FinishChinese`，补齐按键纠错抢占整句时的受约束精确拆分恢复，应用按音节累加的对数惊奇度代价（避免生僻词典同音词压过常用英文/日文词），并将混合句内拼音子段扩展为自适应 top-4 N-best 召回。
  - 在兼容既有 Android 预构建 `KotomoMozcApi` v3 的前提下，使句内英文词与无假名锁定片段以 `FIXED_VALUE` 进入同一次 Mozc `PinnedConvert`（跨边界保持完整左文脉）并生成多文节 N-best 组合候选。
  - 升级 `KotomoEnglishApi` 至第 3 版直接暴露无 JVM 的 LatinIME `Dictionary::getSuggestions`，在混合模式接入高置信拼写/邻键纠错与补全并馈送 `En→Ja` 外来语，同时遵循 `T08-P01` 原拼写首位保护。
- 跨语言词库质量分层（`Q12-C`、`KOLX` v2、`lexicon/CrossLexicon.java`、`core/mixed/cross_lexicon*`、`propose_cross.cc`、`T10-Q04`）：
  - 将 `cross.klx` 升至格式第 2 版（16 字节条目，46,291,867 字节 / 44.1 MiB，较 v1 增 +4.36 MiB），保留纯 Mozc `base_cost`、7 类 `CrossPos` 词性、4 级 JMdict 常用度与派生置信度及 `kCrossInSentence` 句内门禁（拼音 16.2% / 英文 32.8% 允许无分隔进入长句），严格拒绝 v1 与损坏文件并在 `ProposeCross` 改用代价差自适应剪枝。
- 状态化束搜索、正则化跨引擎校准与候选身份分离（`Q12-A`、`Q12-D`、`core/mixed/decode.*`、`core/mixed/calibration.h`、`core/mixed/coordinator.*`、`tests/conversion/fit_calibration.py`、`T10-Q01`、`T10-Q05`、`T10-Q06`）：
  - 新增五类失败机理归因（`ConvertTrace` / `DiagnoseFailure`）、50 行校准集（`calibration.tsv`）与物理隔离的 50 行冻结留出集（`holdout.tsv`，SHA-256 `a8325068…`，强制 `--summary-only`）。
  - 将 `Decode` 升级为状态化束搜索（显式分隔符降切换罚分、无分隔连续切换递增罚分、句内未分隔短小写英文压制、`CrossPos` 助词约束、高歧义位置自适应束宽至 32 及语言桶多样性）并加入长句 Stage-0 结构多样性路径（`SelectDiversePaths`：日文 3 条 + 中文 2 条），将冻结留出集 Stage-0→1 首选翻转率从 5.6% 降至 0.0%。
  - 新增 44 字节定点数 7 维线性校准表（`core/mixed/calibration.h`，仅在 `calibration.tsv` 上经 L2 正则坐标下降拟合，日文统一 `w_engine_ja = 1000`）、系统性未知假名回显压制（决定 19）与内部候选身份 / 展示层 `DisplayMerge` 分离（`OriginalLanguageFirst` 仅限纯原语言整句）。
- 句子级接续搭配、跨句个人片段召回与增量可中断细化（`Q12-E`、`Q12-F`、`core/mixed/coordinator.*`、`core/mixed/session.*`、`core/mixed/propose_*.cc`、`core/mixed/jni/core_jni.cc`、`Core.kt`、`MixedEngine.kt`、`MixedLearning.kt`、`Collocations.kt`、`KotomoService.kt`、`T10-Q07`、`T10-Q08`、`T15-Q01`）：
  - 将静态 `collocations.kcol`（CJK/JA）与 `EnglishBigram`（EN）扩展到多片段候选内部相邻边界（`pieces[k-1] → pieces[k]`，单候选封顶）与前文全句表面查表；新增 `ProposeLearnedFragments`、`MixedLearning` 跨语言子片段来源记录、整句优先且按覆盖长度归一限幅（−4500，守住 `T09-P01` 与块屏蔽）的片段个人提权，以及受 `mayPersonalize` 门控、零落盘的混合模式输入框内短期共现重排（`Collocations.rerankMixed`）。
  - 新增跨 `kKey`/`kBackspace`/`kRefine` 的会话级 `LatticeCache` 前缀复用（与全量 `kSet` 逐候选一致，Stage-1 `kRefine` 零提议复用 Stage-0 网格）与无锁原子协作式 `Core.cancel()` / `nativeCancel`，在新按键到达时中途取消在途 `kRefine` 且不破坏 Stage-0 状态。
  - 完成可选本地量化神经重排小模型评估（`PLAN.md` §9.12 第 6 项）并决定暂缓、不触发 ADR：44 字节线性校准表 + `KOLX` v2 + 原生 N-best 在未触碰的冻结留出集上已达首选 86.0%、前三 95.3%、pool 97.7%、MRR 0.9109、翻转 0.0%。
- 文档更新：同步更新 [README.md](../../README.md)、[doc/zh-cn/README.md](README.md)、[doc/zh-cn/engine-contract.md](engine-contract.md)、[doc/zh-cn/lexicon-format.md](lexicon-format.md)、[doc/zh-cn/platform-notes.md](platform-notes.md)、[doc/zh-cn/upstream.md](upstream.md)、[doc/zh-cn/third-party.md](third-party.md)、[doc/zh-cn/development.md](development.md)、[doc/zh-cn/functions/INDEX.md](functions/INDEX.md) 与 [doc/zh-cn/version-history.md](version-history.md)，保持双语结构完全镜像。
- 上游（2026-12-22 核对并于 2026-12-23 复核）：升级 `librime` `1.18.0` → `1.19.0`（`49c36d6d`，通过 `core/rime/jni/librime_compat.cc` 补齐 `-O0` Android Debug 构建缺失的 `rime::Code::kIndexCodeMaxLength` C++17 类外定义）、`cc-cedict` `2026-12-17T05:49:14Z` → `2026-12-22T09:02:27Z`（`cf3e196d`）及 `jmdict-simplified` `3.6.2+20261215195728` → `3.6.2+20261221203755`（`7bfab59b`，JMdict `2026-12-21`）。核对后未变：Mozc `3.35.6354`、OpenCC `ver.1.4.2`、HeliBoard `v4.2`（`v4.3-beta2` 仍为测试版预发布）、LevelDB `1.23`、marisa-trie `v0.3.1`、yaml-cpp `0.9.0`、Boost `1.92.0`、`rime-luna-pinyin`/`rime-prelude`/`rime-essay`/`rime-stroke`、`rime-ice` `2026.06.30`、`rime-frost` `1.0.6`、`mozcdic-ut` `2026-12-16`、`zhwiki` `0.3.1`、SudachiDict `v20261015`、SCOWLv2 `rel-2026.02.25`、Unihan `18.0.0`、Unicode Emoji `18.0`、CLDR `49.0.0` 及 Android 工具链（Gradle `9.9.4`、AGP `9.5.3`、Kotlin `2.5.0`、Compose BOM `2026.12.00`、NDK `30.0.16248370`、API `37.2`）。
- 2026-12-23 标记发布（`versionCode` 14）。已在 Windows ARM64 + WSL2 Debian 13 `aarch64` 开发主机（JDK 21）验证：`java tool/CheckDocs.java`（`docs: ok`）、`ctest build/host/rime`（`2/2`）、`sh core/english/tests/run-host.sh`（`13/13`）、`//kotomo:kotomo_mozc_test`（`19/19`）、`java lexicon/CheckSamples.java`（`40/40`、误报 `0/8`）、`ctest build/host/mixed`（`11/11`）、`kotomo_mixed_corpus . --bench-q12`（2000 条学习 `1.09 ms`，31–37 字母 Stage-0 p50 `13.90 ms`/p95 `28.74 ms`，退格 p50 `0.16 ms`，取消 `kRefine` `0.001 ms`，`incremental_vs_fresh_parity = PASS`，仅主机）、全量转换语料（`tests/conversion/run.sh`：`OK (10 tests)`，原基线 JVM `312/313` ALL MRR `0.7711` / 混合 MRR `0.7119`，协调层 `138/138` 混合 MRR `0.7410`，`0` 回退；`calibration.tsv` `50/50` MRR `0.9683`；冻结 `holdout.tsv` `35/50` → `44/50`，首选 `58.1%` → `86.0%`、前三 `83.7%` → `95.3%`、pool `83.7%` → `97.7%`、翻转 `5.6%` → `0.0%`、MRR `0.7054` → `0.9109`）及 `./gradlew check assembleDebug assembleRelease`（JVM 单测 `360/369` 通过、`0` 失败、`9` 主机专用跳过；`lintDebug` `0` 错误；R8 release APK 及 `.dict`/`.klx`/`.kdic`/`.kcol` 无压缩存储校验通过）；并在 Android 16 `arm64-v8a` 模拟器（`Pixel_9a_API_36`，API 36）验证：`MixedTypingTest`（`38/38`）、`Q11RegressionTest`（`9/9`）、`LatencyTest`（`4/4`）、`FieldTypingTest`（Q12-B 阶段 `41/41`）及 R8 release APK 冒烟测试（`mInputShown=true`、`0` 崩溃/JNI/R8 错误）。物理真机验证（首批延迟 `p95 ≤ 50 ms`、Stage-1 耗时、PSS 内存、真机签名 R8、Gemini Nano 端侧推理、端侧语音识别、真实手写笔/外接键盘、真实 HTTPS WebDAV 及门禁 `G0–G5`）未在本次发布周期内运行。

## 0.3.0（2026-12-17）

- 上下文感知同音词区分、混合模式动态语言偏置与空闲下一词联想（`ContextTracker`、`Collocations`、`tool/BuildCollocations.java`、`core/mixed/collocations.h`、`core/mixed/coordinator.*`、`core/english/jni/english_api.*`、`KotomoService`、`T10-C01`–`T10-C04`、`T10-N01`）：
  - 新增按输入框隔离的内存 `ContextTracker`（最多 32 个 UTF-16 单元、代理对安全、仅在首帧从 `EditorInfoCompat.getInitialTextBeforeCursor` 初始化而按键路径零 `getTextBeforeCursor` IPC、部分提交前缀后立即刷新前文，并在光标跳转、切框或进入禁学状态时清空）以及输入框内临时相邻选词共现计数。
  - 新增只读静态搭配索引 `collocations.kcol`（`KCOL` v1，5.85 MB，115,403 个前缀 / 437,466 条搭配，由 `rime-essay` 经 OpenCC `TSCharacters.txt` 繁简对齐后的平滑 PMI 与 Mozc `dictionary00–09.txt` 复合词编译生成，在 APK 中不压缩映射），并将英文 C 函数表升至第 2 版（新增 `getWordAttributesInContext` `bigram` 查询），支持中文、日文与混合模式按前文区分同音词与复合词（如「读」+ `shu` →「书」首选、「种」+ `shu` →「树」首选、「新聞」+ `kisha` →「記者」首选）。
  - 将原固定 300 单位语言偏置升级为按非跨语言整句歧义度缩放的词元级衰减语言估计器 `AnalyzeContextBias`（保留尾随空格、句末标点重置、短大写缩写降权，严格遵循保守/平衡/积极三档智能程度与用户手动权重且不改写已保存滑块）。
  - 新增确认上屏后空组合状态下的高置信空闲下一词联想（`Collocations.suggestNextWords`，空格与回车永不自动接上预测词，继续打字、移动光标或进入禁学状态立即清除）。
- 个人习惯学习、阶段 0 常用词召回与批量 JNI 同步（`MixedLearning`、`LearnedFormat` v2、`Core.learnBatch`、`PersonalIndex`、`LearnedPage`、引擎契约第 12 版、`T10-L01`–`T10-L04`、`T09-L01`、`T09-L02`、`T15-L01`）：
  - 修复 30 天半衰期衰减的小数截断问题，区分主动选词强度（`active_strength`）与封顶默认上屏强度（`default_strength`），增加 `rawPattern` 分隔符隔离与 `kSharedZhJa` 单次计数，并实现 `CommitDelta` 增量撤销（恢复满额淘汰词条并保留提交后的手动改排/删除）。
  - 将引擎 ↔ 应用契约升至第 12 版（`kLearnBatch` 批量更新有序 `PersonalIndex`，空组合零引擎重算），并在 `Coordinator::Convert` 首批截断前按 `same_lang_best` 锚定召回最多 4 条已验证整词，使原排第 20–50 名的词（如 `yu` →「语」、`shi` →「逝」）跨时段主动选词三次并重启后进入首批前 3，同时严格遵守固定首选、屏蔽、语言开关与片段锁定。
  - 升级“设置 → 隐私 → 查看学到的内容”（`LearnedPage`），支持全量搜索、筛选胶囊（全部/已固定/已降权/不再提供）、200 条分页加载、四语界面资源及同 `(input, rawPattern)` 唯一固定首选。
- 输入完整性、隐私隔离与版本化数据安全（`KotomoService`、`MixedEngine`、`Backups`、`BackupUndoSeal`、`Sync`、`SettingsStore`、`LearningData`、引擎契约第 11 版、`T12-C01`–`T12-C04`、`T09-P01`–`T09-P05`、`T08-P01`、`T09-C01`、`T19-L01`–`T19-L05`、`T19-S01`、`T19-S02`、`T18-C01`、`T22-C01`、`T23-C01`）：
  - 统一全局无痕、按 App 禁学、敏感/直接输入框与首次解锁前的 `mayPersonalize` 判定；原生会话在 `clear` 与进入无痕时清空前文与撤销记录；将 `mixedUndo`、`AiUndo`、手写/手写笔会话、语音回调及快捷输入条可见性/单调时间戳严格绑定到当前输入框序号与隐私守卫。
  - 升级带阶段标识的候选选择（契约第 11 版，失配拒绝时不清空组合），将学习/固定前缀钳制在整句候选之后并在标点上屏时保留未消费余串（`nihao，` → `你好，`），保留英文多词分步提交空格，拆分日文独立 Emoji 开关与片段面板直索引，支持中文九宫格切出保留输入与连续快速空格/回车排队，并保护邻键纠错原拼写首位与按原输入屏蔽。
  - 新增 `SettingsStore.importRaw` 写入前全量校验、`LearnedFormat` v2 迁移与 `rankUtcMs` 独立合并、`before-restore.kbak` 的 Keystore AES-256-GCM 封装（`KUND` v1）与清除学习数据同步擦除及精确恢复撤销（`restoreExact`），以及 `Sync.run` 采样时间戳记录与多模块单次合并恢复。
- 文档更新：同步更新 [README.md](../../README.md)、[PRIVACY_POLICY.md](../../PRIVACY_POLICY.md)、[THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)、[doc/zh-cn/README.md](README.md)、[doc/zh-cn/engine-contract.md](engine-contract.md)、[doc/zh-cn/lexicon-format.md](lexicon-format.md)、[doc/zh-cn/settings-format.md](settings-format.md)、[doc/zh-cn/backup.md](backup.md)、[doc/zh-cn/clipboard.md](clipboard.md)、[doc/zh-cn/ai.md](ai.md)、[doc/zh-cn/development.md](development.md)、[doc/zh-cn/platform-notes.md](platform-notes.md)、[doc/zh-cn/third-party.md](third-party.md)、[doc/zh-cn/upstream.md](upstream.md)、[doc/zh-cn/translation-guide.md](translation-guide.md) 及 [doc/zh-cn/functions/INDEX.md](functions/INDEX.md) 并保持双语结构完全镜像。
- 上游（2026-12-16 与 2026-12-17 核对）：升级 Gradle `9.9.1` → `9.9.4`、AGP `9.5.2` → `9.5.3`、Kotlin `2.4.21` → `2.5.0`、Compose BOM `2026.09.00` → `2026.12.00`、Lifecycle `2.11.0` → `2.11.1`、Core KTX `1.19.1` → `1.20.0`、ML Kit GenAI Prompt `1.0.0-beta5` → `1.0.0`、librime `1.17.0` → `1.18.0`（`1c0a468e`）、`rime-luna-pinyin`（`f37b542c`）、`rime-prelude`（`f8415578`）、`rime-essay`（`231c194e`）、`rime-stroke`（`f82e1d85`）、JMdict `3.6.2+20261215195728`、CC-CEDICT `2026-12-17T05:49:14Z`（`f820ae29`）、`rime-frost` `1.0.4` → `1.0.6` 与 `mozcdic-ut` `2026-12-16`。核对后未变：Mozc `3.35.6354`、OpenCC `ver.1.4.2`、HeliBoard `v4.2`、LevelDB `1.23`、marisa-trie `v0.3.1`、yaml-cpp `0.9.0`、Boost `1.92.0`、Unihan `18.0.0`、Unicode Emoji `18.0`、CLDR `49.0.0`、`rime-ice` `2026.06.30`、`zhwiki` `0.3.1`、SudachiDict `v20261015`、SCOWLv2 `rel-2026.02.25` 与英文词表 `ff0cd52b`。
- 2026-12-17 标记发布（`versionCode` 13）。已在 Windows ARM64 + WSL2 Debian 13 `aarch64` 开发主机（JDK 21）验证：`java tool/CheckDocs.java`（`docs: ok`）、`ctest build/host/rime`（`2/2`）、`sh core/english/tests/run-host.sh`（`13/13`）、`//kotomo:kotomo_mozc_test`（`19/19`）、`ctest build/host/mixed`（`11/11`，293 项检查）、`java lexicon/CheckSamples.java`（`40/40`、误报 `0/8`）、全量转换语料与真实引擎多步回放（`tests/conversion/run.sh`：`OK (10 tests)`，JVM `312/313` 与协调层混合 `138/138` 均 `0` 回退、`0` 名次退步）及 `./gradlew check assembleDebug assembleRelease`（JVM 单测 `356/365` 通过、`0` 失败、`9` 主机专用跳过；`lint` `0` 错误；`.dict`/`.klx`/`.kdic`/`.kcol` 无压缩存储校验通过）；并在 Android 16 `arm64-v8a` 模拟器（`Pixel_9a_API_36`，API 36）验证：`Q11RegressionTest`（`9/9`）、`MixedTypingTest`（`38/38`）、`FieldTypingTest`（`41/41`）、`ClipboardAppTest`（`5/5`）、`CandidateBarTest`（`4/4`）、`LayoutsTest`（`4/4`）、`InlineAutofillTest`（`4/4`）、`BackupRestoreTest`（`1/1`）、`SyncDeviceTest`（`1/1`）及手写/手写笔密码框守卫（`2/2`）共 `109/109` 通过，`LearnedPage` 深浅色/四语/`2.0x` 截图目视通过，以及 R8 混淆版 `0.3.0` release APK 冒烟验证（关于页 `0.3.0`、许可证页、混合整句转换上屏、logcat `0` 崩溃/R8 异常、`0` 敏感文本泄漏）。物理真机验证（首批延迟 `p95 ≤ 50 ms`、PSS 内存、真机签名 R8、Gemini Nano 端侧推理、端侧语音识别、真实手写笔/外接键盘、真实 HTTPS WebDAV 及门禁 `G0–G5`）未在本次发布周期内运行。

## 0.2.2（2026-12-06）

- 日语长按保留原型与 `Beta` 标识（`Inflection`、`GrammarPatterns`、`JapaneseResolver`、`KotomoService`、`FormsPanel`）：长按日语候选（包括 `紹介`、`勉強` 等サ变动词名词）时，顶栏、主卡片和默认 `Dict` 词典查询保持原始原型而不自动改写为 `〜する`，在 `DictionaryDetailView` 中增加原型/当前变形查询切换胶囊，将“活用”与“句式”标示为 `Beta` 并补充规则生成提示，修复活用变形与词干还原边界问题，并优化 `FormsPanel` 布局间距。
- 开源日语参考词典支持（`JapaneseDictStack`、`dictionary/JpRefDict.kt`、`DictionariesPage`、`FormsPanel`）：支持将本地只读 `.kdic` 参考词典与内置 `jp_dict.kdic` 分层联查并合并声调标注；在“设置 → 词典”下支持校验下载 `JMdict Common` 与 `JMdict Full`（`scriptin/jmdict-simplified`，流式 JSON 解析与落盘生成 `.kdic`），以及本地导入 Yomitan `.zip`、JMdict JSON 与 `.kdic` 文件。
- 可选端侧 Gemini Nano 释义（`com.google.mlkit:genai-prompt:1.0.0-beta5`、`AiHandoff`、`GenAiPrompt`、`AiExplainScreen`、ADR-017）：在 `DictionaryDetailView` 词头同行内嵌 `AI Explain` 胶囊以打开前台 `AiActivity` 解释界面；严格跟随原有总开关 `ai.enabled`（不设独立开关），在敏感、直接提交、锁屏与无痕输入场景自动隐藏，不存储也不记录任何日志。
- 文档更新：更新 [README.md](../../README.md)、[PRIVACY_POLICY.md](../../PRIVACY_POLICY.md)、[doc/zh-cn/decisions.md](decisions.md)（ADR-017）、[doc/zh-cn/ai.md](ai.md)、[doc/zh-cn/dictionaries.md](dictionaries.md)、[doc/zh-cn/third-party.md](third-party.md)、[doc/zh-cn/upstream.md](upstream.md) 及 [doc/zh-cn/functions/INDEX.md](functions/INDEX.md) 并保持双语结构一致。
- 上游（2026-12-06 核对）：新增 `com.google.mlkit:genai-prompt:1.0.0-beta5`（ADR-017），并接入 `scriptin/jmdict-simplified`（`3.6.2+20261109214828`）用于可选参考词典下载；librime `1.17.0`（上游已有 `1.18.0`，待 Linux 验证）、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2` 与 CC-CEDICT `2026-12-06T07:40:29Z` 与 `0.2.1` 相同（AGP `9.5.3`、Gradle `9.9.3` 与 Compose BOM `2026.11.01` 的 Dependabot 分支留待专门升级）。
- 2026-12-06 标记发布（`versionCode` 12）。已在 Windows 开发主机（JDK 21）验证：`java tool/CheckDocs.java`（`docs: ok`）、11 个 JVM 单元测试类（`AiHandoffTest` `4/4`、`DictionaryStoreTest` `12/12`、`JpRefDictTest` `3/3`、`FieldsTest` `10/10`、`GrammarPatternsTest` `3/3`、`InflectionTest` `13/13`、`JapaneseDictTest` `2/2`、`JapaneseResolverTest` `2/2`、`PitchAccentTest` `3/3`、`VocabStoreTest` `2/2`、`SettingsStoreTest` `18/18`，共 `72/72` 通过）、`lintDebug`，以及改版本号后的 `./gradlew assembleDebug assembleRelease`（含 R8 与 `lintVitalRelease`）；并在模拟器（`emulator-5554`、`Pixel_9a_API_36(AVD) - 16`、Android 16 API 36、`arm64-v8a`、debug）验证：`bf06758` 全量 `FieldTypingTest`（`41/41`）与 `MixedTypingTest`（`38/38`），界面微调 `b15c8b7` 后复测针对性 `FieldTypingTest` + `MixedTypingTest`（`11/11`，另含关闭 `ai.enabled` 复测 `FieldTypingTest#japaneseDictionaryMultiReadingPitchAndBookmark` `1/1`）及浅色/深色设置页（`Dictionaries`）与 `Forms`/`Dict`（`勉強`）截图。物理真机验证（AICore 硬件上的 Gemini Nano Prompt API 实测、真机 R8 安装、真机延迟与门禁 `G0–G5`）及 Linux 主机 C++ 转换语料（`tests/conversion/`）未在本次 Windows 发布周期内运行（校对、改写与 ML Kit 翻译此前已于 `61c0648` 在 Galaxy Z Fold8 真机通过验证）。

## 0.2.1（2026-12-06）

- 候选词点击震动反馈设置（`Settings.candidateHaptics`、`keys.candidate_haptics`，GitHub Issue #5）：在“设置 → 按键与手势”下新增独立开关（默认开启），在 `CandidateBar`、`CandidatesPanel`、`SegmentPanel`（词语与假名/原文胶囊）及 `FormsPanel` 中点选候选时触发短促的 `HapticFeedbackConstants.KEYBOARD_TAP` 震动；通过回车、空格或实体键提交，以及点击展开箭头均不重复震动。
- 输入中可自定义的短按与长按回车行为（`EnterLongPress`、`CompositionKeys.withEnter` / `resolveEnter`、`<mode>.enter_long_press`、`KeyboardView.canLongPressEnter`，GitHub Issue #6）：在“设置 → 混合 / 中文 / 日文模式”下新增按模式独立的长按回车选项（`shown`、`first`、`off`，混合模式默认 `shown`、中文与日文模式默认 `first`），切换短按回车行为时自动互换配对的长按动作（长按设为 `off` 时保持不变），并支持 TalkBack `ACTION_LONG_CLICK` 无障碍操作。
- 修复 CI `.deps/` 旧缓存未更新问题（`lexicon/EmojiData.java`、`lexicon/CrossLexicon.java`）：对齐 `BuildEnglishDict.java` 与 `BuildRimeDict.java` 的做法，在联网模式下当 `.deps/` 中命中已缓存文件但 SHA-256 与当前锁定不一致时自动重新下载并原子替换，解决 `v0.2.0` 运行 `47703871234` 与 `47703868820` 中 `data` 作业失败的问题。
- 文档更新：更新 [README.md](../../README.md)、[PRIVACY_POLICY.md](../../PRIVACY_POLICY.md)（补充 `files/keyboard/vocab.json`）、[doc/zh-cn/README.md](README.md)、[doc/zh-cn/development.md](development.md)、[doc/zh-cn/decisions.md](decisions.md)、[doc/zh-cn/settings-format.md](settings-format.md) 及 [doc/zh-cn/functions/INDEX.md](functions/INDEX.md) 并保持双语结构一致。
- 上游（2026-12-06 核对，与 `0.2.0` 相同）：librime `1.17.0`（上游已有 `1.18.0`，待 Linux 验证）、Mozc `3.35.6354`、OpenCC `1.4.2`、HeliBoard `4.2`（`v4.3-beta1`/`v4.3-beta2` 仍为测试版预发布）以及 CC-CEDICT `2026-12-06T07:40:29Z`。
- 2026-12-06 标记发布（`versionCode` 11）。已在 Windows 开发主机（JDK 21）验证：`java tool/CheckDocs.java`（`docs: ok`）、`.deps/` 过期缓存重下复现测试（`EmojiData.java`、`CrossLexicon.java` 与 `CheckSamples.java` `40/40` / `0/8`）、10 个 JVM 单元测试类（`SettingsStoreTest` `18/18`、`FieldsTest` `10/10`、`LayoutTest` `24/24`、`ShiftStateTest` `8/8`、`InflectionTest` `13/13`、`GrammarPatternsTest` `3/3`、`JapaneseDictTest` `2/2`、`JapaneseResolverTest` `2/2`、`PitchAccentTest` `3/3`、`VocabStoreTest` `2/2`，共 `85/85` 通过）、`lintDebug`，以及改版本号后的 `./gradlew assembleDebug assembleRelease`（含 R8 与 `lintVitalRelease`）；并在模拟器（`emulator-5554`、`sdk_gphone64_arm64`、Android API 36、`arm64-v8a`、debug）验证：`CandidateBarTest` `4/4`、`FieldTypingTest` `39/39`、`MixedTypingTest` `38/38`，及浅色/深色模式设置截图（“按键与手势”、“混合模式”）。物理真机验证（实机震动体感、TTS 实音播放、延迟、R8 包真机安装）、Linux 主机 C++ 转换语料（`tests/conversion/`）与未过滤全量主机单元测试未在本次 Windows 发布周期内运行。

## 0.2.0（2026-12-06）

- 内置日语词典、声调折线、发音朗读、二维活用变形与 JLPT 句式接续（`JapaneseDict`、`VocabStore`、`PitchAccent`、`JapaneseSpeaker`、`Inflection`、`GrammarPatterns`、`JapaneseResolver`、`FormsPanel`、`KotomoService`）：
  - 新增随包只读二进制日语词典（`jp_dict.kdic`，由 `lexicon/BuildJpDict.java` 从 `lexicon/jp-dict-seed.json` 编译生成，含 100 词条 / 25,019 字节，通过 `noCompress` 不压缩存储），支持按汉字词头、写法变体或假名读音进行无锁 `O(log N)` 二分查找、中英双语编号释义、联动释义/声调/发音的多读音胶囊切换（如 `いく` / `ゆく`）、懒加载 `ja-JP` `TextToSpeech` 朗读（`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`）、按拍切分的声调折线绘制（`⓪`、`①`、`②..n-1`、`n`）及版本化本地生词本持久化（`files/keyboard/vocab.json`，`VocabFormat` v1）。
  - 将 `FormsPanel` 升级为三视图融合 Compose 面板（`CONJUGATION` / `PATTERNS` / `DICTIONARY`，含共享顶部词条信息栏与右下角悬浮 `活用 | 句式` 胶囊）；在纯日语与混合模式下长按 A/B 类日语候选词时，直接以 `bar_height + keyboard.height` 等高覆盖弹出（`0px` 高度跳动，保留底部系统切换栏），C/D 类候选保留原有 `CandidateDetailsBar` 交互，混合模式下上屏变形或句式结果后继续保持 `Mode.MIXED`。
  - 扩展 `Inflection` 二维活用矩阵（13 种活用形 × 4 档敬语体裁，含不规则换词敬语、使役受身形、`たら` 形与汉字反解词干），并新增 `GrammarPatterns`（`app/src/main/assets/jp_grammar_patterns.json`，覆盖 7 种基础形态与 55 条 JLPT N5–N1 常用句式及语体变体拼接）。
- 上游（2026-12-06 核对）：CC-CEDICT 更新至 `2026-12-06T07:40:29Z`（`java lexicon/CheckSamples.java`：`40/40`、误报 `0/8`）；Mozc `3.35.6354`、OpenCC `1.4.2` 与 HeliBoard `4.2`（更新版本 `v4.3-beta1`/`v4.3-beta2` 仍为测试版预发布）未变；`librime` 保持锁定在 `1.17.0`（上游已有 `1.18.0`，待在 Linux 主机完成补丁与整套转换语料验证后再升级）。
- 2026-12-06 标记发布（`versionCode` 10）。已在 Windows 开发主机（JDK 21）验证：`java tool/CheckDocs.java`、`java lexicon/CheckSamples.java`（`40/40`、误报 `0/8`）、定点 JVM 单元测试（`GrammarPatternsTest`、`InflectionTest`、`JapaneseDictTest`、`JapaneseResolverTest`、`KanjiScriptTest`、`PitchAccentTest` 与 `VocabStoreTest` 共 `29/29` 通过）、`lintDebug`，以及改版本号后的 `./gradlew assembleDebug assembleRelease`（含 `:app:emojiData`、`:app:jpDict` 与 R8 混淆构建）；并在模拟器（`emulator-5554`、`sdk_gphone64_arm64`、Android API 36、`arm64-v8a`、debug）验证：`CandidateBarTest` `3/3`、`FieldTypingTest` `38/38`、`MixedTypingTest` `37/37`（连跑首个用例出现 1 次 IME 拉起瞬态失败后独立重跑全部通过）及英文浅色/深色主题截图（`0px` 高度变化）。本次 Windows 发布周期未在物理真机（TTS 实音播放、真机延迟、R8 包真机安装）、Linux 主机整套转换语料（`tests/conversion/`）及非英文/`2.0x` 字体缩放截图上验证。

## 0.1.8（2026-11-23）

- 消除输入与剪贴板推荐引起的键盘高度跳动并重构快捷输入条（`QuickPaste`、`QuickPasteStrip`、`KotomoService`、`CandidateBar`、`EmojiPanel`）：
  - 移除打字时自动弹出于候选栏上方的独立 `SegmentStrip`（删除 `SegmentStrip.kt`），将分句调词与变形入口统一整合进候选栏右侧箭头展开的 `SegmentPanel`，确保起打与上屏全程高度恒定；`CandidateBar` 在展开 `CandidatesPanel` 或 `SegmentPanel` 时将右侧箭头由向下（`v`）翻转为向上收起（`^`）。
  - 将原两行约 `110dp` 高的 `QuickPasteStrip` 重构为与候选栏、内联自动填充共占 `barContainer` 的等高单行（`bar_height` = `52dp`）输入条（高度变化为 `0`，显示时遮蔽顶层自动填充浮层）；左侧保留“更多”按钮（打开 `QuickPanel` 并在面板上方露出完整工具栏），中间为跟随主题 `kbColor(...)` 的 `40dp` 圆角胶囊（验证码/文本/图片缩略图），右侧保留关闭按钮。
  - 新增按输入框区分的智能打字静默（`QuickPaste.suppressIn` / `current(nowUtcMs, fieldKey)`）：在该输入框开始按键输入或经 Emoji/手写/语音插入文字后，当前剪贴会在该框静默，避免词间上屏反复弹出，同时非空输入框仍可接收新复制内容的推荐，未静默的其他输入框在 60 秒内仍可收到；联动 `settings.clipboard.quickPaste`，开关关闭时立即隐藏并撤回推荐。
- 上游：与 0.1.7 相同（2026-11-23 核对 librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2，未变；HeliBoard 更新标签仍为测试版预发布）。
- 2026-11-23 标记发布（`versionCode` 9）。在开发主机上验证：`java tool/CheckDocs.java`、`./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`（`QuickPasteTest` `8/8`，单元测试 `312/320` 通过、8 项主机跳过）、改版本号后的 `./gradlew assembleDebug assembleRelease`，以及模拟器（`Medium_Phone_API_37.0`、Android 17、x86_64、debug）：`MixedTypingTest` `35/35`、`FieldTypingTest` `35/35`、`ClipboardAppTest` `5/5`（含 `quickPasteKeepsConstantHeightMoreButtonAndSuppressesOnTyping`）、`CandidateBarTest` `3/3` 与 `InlineAutofillTest` `4/4`，并核对浅色、深色（`zh-CN`）及 `1.5x` 字体缩放截图（全程 `0px` 跳动）。本次发布周期未在物理真机上运行验证。

## 0.1.7（2026-11-22）

- 全面核查并修复混合、中文、日文、英文与 PC 模式的符号页（`Layout.symbols`、`Layout.symbolMore`）：在混合、中文与日文模式的符号第 1 页补齐 `/`、`*` 与 `_`（此前混合与中文完全缺少 `/` 与 `*`，日文仅藏在 `・` 的长按里）；移除符号第 2 页上与首行重复的 `^`、`=`、`\`，并在第 2 页补上直接可点的 `[`、`]`、`` ` ``、`%` 及日文 `"`、`'`，使所有模式两页合集零重复覆盖全部 32 个可打印 ASCII 符号；确保分离布局下全部成对括号与引号（`（）`、`「」`、`『』`、`【】`、`《》`、`〈〉`、`“”`、`‘’`、`[]`、`{}`、`<>`）不被拆分到左右两半；修复 `Mode.PC` 符号第 2 页首行与 `Mode.ENGLISH` 一致；补齐对称的 `symbolMore` 长按变体（`\` → `/`、`*` → `×`、`|` → `｜`、`:`、`;`、`[`、`]`、`~`、`` ` ``、`°`，并在 `-` 中加入日语长音符号 `ー`）。
- 上游：与 0.1.6 相同（2026-11-22 核对 librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2，未变）。
- 2026-11-22 标记发布（`versionCode` 8）。在开发主机上验证：`java tool/CheckDocs.java`、`./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`（`LayoutTest` `24/24`、`PcTest` `11/11`，单元测试 `310/318` 通过、8 项主机跳过）、改版本号后的 `./gradlew assembleDebug assembleRelease`，以及模拟器（`Medium_Phone_API_37.0`、Android 17、x86_64、debug）：`FieldTypingTest` `35/35`（含 `symbolPagesTypeSlashAsteriskAndBracketsAcrossModes`），并核对浅色/深色混合模式、`1.5x` 字体缩放混合模式及浅色日文模式两页符号截图。本次发布周期未在物理真机上运行验证。

## 0.1.6（2026-11-22）

- Gboard 式双击 Shift 大写锁定：在 `KeyboardView.kt` 中抽离 `ShiftState`（`DOUBLE_TAP_MS = 400L`）并接入 `KotomoService.kt`，单按在 `Shift.OFF` ↔ `Shift.ONCE` 间切换，400 ms 内连续按两次 Shift 且中间无其他按键时进入 `Shift.LOCKED`（包括从英文自动大写 `Shift.ONCE` 起手时首击先关闭大写、快速再击进入锁定），在 `Shift.LOCKED` 状态下点击即解锁且不会立刻重新触发锁定；新增大写锁定图标 `ic_key_caps_lock.xml`（带下划线的实心箭头），在 `shift` 变化时刷新 `KeyboardView` 无障碍树以在 `Shift` 与 `Caps lock` 描述间即时切换，并在混合模式大写锁定期间保持大写锁定键可见而不被 `分词`（`separatorOnShift`）替换。
- 上游：与 0.1.5 相同（2026-11-22 核对 librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2，未变）。
- 2026-11-22 标记发布（`versionCode` 7）。在开发主机上验证：`java tool/CheckDocs.java`、`./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`（`ShiftStateTest` `8/8`，单元测试 `306/314` 通过、8 项主机跳过）、改版本号后的 `./gradlew assembleDebug assembleRelease`，以及模拟器（`Medium_Phone_API_37.0`、Android 17、x86_64、debug）：`FieldTypingTest` `34/34`（含 `shiftDoubleTapEntersCapsLock`、B1 与 A10），并核对浅色与深色模式下的大写锁定截图。本次发布周期未在物理真机上运行验证。

## 0.1.5（2026-11-21）

- 日文与混合模式活用变形、敬语体裁与整句变形（第二阶段）：`core/mozc` 由 `LookupPosIds` 与 `Describe` 共用 `FindStemToken`，使多语素活用谓词（如 `行きます`）在 `PinnedConvert` 时保留动词词性；`Inflection` 支持四档礼貌体裁（普通/礼貌/尊敬/谦让）、通用 `五段動詞` 词尾推行、Mozc 词典 `未然ウ接続` 预变形条目（`行こう`、`飲もう`、`食べよう`、`来よう`、`しよう`）归一化、形容动词与换词敬语、保留前文与助词的整句谓词抽取（`extractTarget`），以及平假名/片假名/半角片假名写法变体。
- 变形面板与三个入口：`FormsPanel` 提供四档体裁分段标签与左右滑动切换、实时整句高亮预览，以及适应字体缩放的三列/两列（`fontScale >= 1.4f`）卡片网格（覆盖英/简/繁/日四语）；`SegmentStrip` 在保持 `scrollX = 0` 的同时于右侧固定“变形”胶囊，`SegmentPanel` 新增“变形”按钮以按片段锁定（`lockText` / `Candidates.pick`）并继续转换其余未锁定片段，`CandidateDetailsBar` 在日文与混合模式下均支持打开“变形”（含混合模式下 `>= 16` 字母输入的二阶段 `mixed.refine()` 收敛）。
- 上游：与 0.1.4 相同（2026-11-21 核对，未变）；因 `LookupPosIds` / `Describe` 词干查词改动重新构建 Android Mozc 库（`arm64-v8a`、`x86_64`）并更新 `build-lock.json`。
- 2026-11-21 标记发布（`versionCode` 6）。在开发主机上验证：`java tool/CheckDocs.java`、`//kotomo:kotomo_mozc_test`（`19/19`）、`ctest build/host/mixed`（`11/11`）、`ctest build/host/rime`（`2/2`）、整套转换语料（`312/313`，0 回退，Mixed 模式条目经协调层 `138/138`）、`./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`（`InflectionTest` `10/10`，单元测试 `298/306` 通过、8 项主机跳过）、改版本号后的 `./gradlew assembleDebug assembleRelease`，以及模拟器（`Medium_Phone_API_37.0`、Android 17、x86_64、debug）：`FieldTypingTest` `33/33`、`MixedTypingTest` `35/35`，并核对深浅色、四语界面及 `1.0x`/`1.5x` 字体缩放截图。本次发布周期未在物理真机上运行验证。

## 0.1.4（2026-11-20）

- 修复输入时键盘上下跳动：`updateSegmentStrip` 在等待引擎线程处理新按键期间保留上一快照的片段条显示（与候选栏一致），不再在按下按键时将 `SegmentStrip` 清空隐藏为 `GONE`、待快照返回又恢复为 `VISIBLE`，同时 `SegmentStrip.show` 在片段项未变时跳过冗余布局刷新。
- 上游：与 0.1.3 相同（2026-11-20 核对，未变）。
- 2026-11-20 标记发布（`versionCode` 5）。在开发主机上验证：`java tool/CheckDocs.java` 与 `./gradlew assembleDebug assembleRelease`。

## 0.1.3（2026-11-20）

- 实时片段条与分组片段面板：混合与日文输入时在候选栏上方显示实时片段条（`SegmentStrip`）；点击片段可打开带来源标识切片的片段面板、两列语言/读音分组候选卡片与三列“假名与原文”行（片段条与面板按钮在 1.5 倍字体缩放下完整容纳）。
- 中日共用汉字简繁/日文新字体切换（混合引擎契约第 10 版，命令 `14` 锁定文本、候选标志位 `5` `sharedZhJa`）：中日共用汉字显示 `中日` 标识；两行 `CandidateDetailsBar` 借助内置 OpenCC 转换表在中文与日文汉字形式间切换，并与“忘记”“变形”并排显示而不遮挡。
- 符号页标点与内联自动填充浮窗修复：混合、中文与日文母页保持全角逗号与句号，两页符号页底行直接输入半角 `,` 与 `.`（长按默认选中全角在前）；顶行长按弹窗与按键预览不再被系统置顶内联自动填充条遮挡，`KeyboardView` 触控追踪改为按 `pointerId` 跟踪。
- 上游：Android Gradle Plugin 从 9.5.1 升至 9.5.2（PR #1）；其余上游与 0.1.2 基线（2026-11-19 对 0.1.1 的核对）相同。
- 2026-11-20 标记发布（`versionCode` 4）。在 `1a22596`（合并 PR #1 之前）于开发主机验证：`ctest core/mixed`（11/11）、整套转换语料（`312/313`，0 回退，Mixed 模式条目经协调层 `138/138` 全部通过）、`./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`，以及模拟器（Android 17、API 37、debug）：`InlineAutofillTest`、`FieldTypingTest`、`MixedTypingTest` 与 `CandidateBarTest`（73/73）。合并 PR #1（AGP 9.5.2）后按用户指示未重跑测试；本次发布周期未在物理真机上运行验证。

## 0.1.2（2026-11-19）

- 普通输入栏不再切到代码模式：多行、无建议与带代码提示的输入栏保持当前输入模式与全角符号；只有在为该应用打开代码模式时才使用英文与半角符号，`modes.url_english` 关闭时网址输入栏跟随当前模式。
- 长按：弹窗锚定在所按的键上方，即使是边缘键也无需滑动即选中角标（`o` → `9`、`i` → `8`）；字母页底行和两页符号页上长按全角符号默认选中对应的半角符号。
- 现代中文词汇：构建时把 rime-ice 2026.06.30（`8105`、`base`、`ext`）并入内置拼音词库；用户词典与词库包在混合模式下同样生效；可下载的 `zh-ice-base` 与 `zh-ice-ext` 词库包在后台编译。
- 剪贴板图片：复制的 PNG、JPEG、WebP 与 GIF 图片按与文字相同的规则记录（敏感输入栏、无痕模式与排除的应用中从不记录），加密保存在设备上，在剪贴板面板、剪贴板设置页与快捷粘贴条中显示缩略图，并可粘贴到接受图片的输入栏。
- 混合模式整句改写不再从 librime 读取前缀候选，过期的改写会被取消（主机上 `zhongguo` 2,475 ms → 65 ms）；快捷粘贴条收起时键盘保持贴底。
- 上游：与 0.1.1 在 2026-11-19 的核对相同，未变；新内置 rime-ice 2026.06.30。
- 2026-11-19 发布（`versionCode` 3）。在开发主机上验证：`java tool/CheckDocs.java`、`java lexicon/CheckSamples.java`（40/40）、主机引擎测试（英文、rime `2/2`、混合 `11/11`）、整套转换语料（`312/313`，0 回退，Mixed 模式条目经协调层 `138/138` 全部通过）、`./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest`，以及模拟器（Android 17、x86_64、debug）：`FieldTypingTest` 31/31、`MixedTypingTest` 31/31、`ClipboardAppTest` 4/4、`DictionaryKeyboardTest` 3/3、`FuzzySettingsTest` 4/4，并核对浅色/深色主题、四种界面语言与字体缩放 1.5 截图。本次发布周期未在物理真机上运行验证。

## 0.1.1（2026-11-19）

- 混合模式与英文 → 日语匹配优化：带括号限定语的 JMdict 英文释义在剥离括号后若为单词词元则索引进 `cross.klx`（`power` → `パワー`），附属词性义项（`suf`、`pref`、`ctr`、`aux*`、`prt`、`conj`、`int`）排在独立名词与外来语之后（`system` → `システム`），英文常见屈折词尾（`-s`、`-es`、`-ed`、`-ing`）支持词干回退查词，未登录假名回显与残留拉丁字母计入罚分以避免压过外来语，且混合模式下的英文候选保留输入的大写形式（S5 样本 40/40，反例 0/8）。
- 混合模式拼音前缀匹配与分段上屏（引擎契约第 9 版）：多音节拼音输入在整句候选之后提供严格按音节边界对齐的 2–3 音节词组前缀与首音节单字候选（绝不在音节内部截断）；点选前缀候选仅提交该前缀并保留剩余拼音继续组词（在展开面板中点选时保持面板打开并刷新剩余拼音的候选）。
- 展开候选面板长按详情：在 `CandidatesPanel` 与 `SegmentPanel` 中长按候选词可在面板上方的候选栏显示读音、词典来源以及 Mozc 词性、原形与活用详情。
- 混合模式候选语言标识：候选栏、`CandidatesPanel` 与 `SegmentPanel` 中的混合模式候选词旁显示与设置页一致的微型 `中` / `EN` / `日` 标识，由 `mixed.language_tags` 设置项控制（默认开启 `true`，可在“设置 → 混合模式”中开关）。
- 2026-11-19 核对上游，未变：librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2、Gradle 9.9.1、Android Gradle Plugin 9.5.1、Kotlin 2.4.21、Compose BOM 2026.09.00、ML Kit GenAI 1.0.0-beta1、ML Kit translate 17.0.3、NDK r30、平台 37.2、构建工具 37.0.0、CC-CEDICT 2026-11-14T02:25:17Z、jmdict-simplified 3.6.2+20261109214828、Unicode 18.0 与 cldr-json 49.0.0。
- 2026-11-19 发布（`versionCode` 2）。在开发主机上验证：`java tool/CheckDocs.java`、`java lexicon/CheckSamples.java`（40/40）、主机 C++ 混合引擎测试（`11/11`）、整套转换语料（`301/302`，0 回退，Mixed 模式条目经协调层 `133/133` 全部通过）、`./gradlew check assembleDebug assembleRelease`，以及模拟器（Android 17、x86_64、16 KB 页、debug）：`CandidateBarTest` 3/3、`MixedTypingTest` 31/31、`FieldTypingTest` 29/29，并核对浅色/深色主题、四种界面语言与最大字体缩放（2.0）截图。本次发布周期未在物理真机上运行验证。

## 0.1.0（2026-11-14）

- 仓库脚手架：工作规范（`AGENTS.md`）、计划（`PLAN.md`，来自用户的草案 2.0）、镜像文档和文档检查（`tool/CheckDocs.java`）。
- 2026-11-04 阅读的上游版本，尚未构建：librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2；Android API 37、Android Gradle
  Plugin 9.5.0、Kotlin 2.4.21、NDK r30。
- Emoji 数据（P1），2026-11-04 核对：Unicode Emoji 18.0 与 CLDR 49.0.0 注释，均为最新版本；拼音与假名读音沿用上面的
  Unihan、CC-CEDICT 与 Mozc 锁定版本。
- 2026-11-10 在 x86_64 Linux 主机上恢复开发时核对上游：Gradle 9.8.2 → 9.9.1，Android Gradle Plugin 9.5.0 → 9.5.1；
  CC-CEDICT 移到 2026-11-10T08:36:22Z 的文件，jmdict-simplified 移到 3.6.2+20261109214828（JMdict 2026-11-09）。核对后未变：
  librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2、Kotlin 2.4.21、Compose BOM 2026.09.00、各 AndroidX 库、
  ML Kit GenAI 1.0.0-beta1、NDK r30、Unicode 18.0、CLDR 49.0.0、各 rime 数据仓库与 Bazelisk 1.30.0。
- 词库包的数据源于 2026-11-11 锁定在最新版本（`build-lock.json`；尚未生成、尚未分发）：rime-ice 2026.06.30、rime-frost 1.0.4、
  fcitx5-pinyin-zhwiki 0.3.1（20261018 的转储）、THUOCL `a30ce79d`、SudachiDict 20261015、mecab-ipadic-neologd 种子 20200910、
  mozcdic-ut 2026-11-03、SCOWLv2 rel-2026.02.25。
- 2026-11-11 核对上游：CC-CEDICT 移到 2026-11-11T02:50:39Z 的文件（S5 样本 34/34，反例 0/8）。核对后未变：librime 1.17.0、
  Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2、Gradle 9.9.1、Android Gradle Plugin 9.5.1、Kotlin 2.4.21、Compose BOM
  2026.09.00、各 AndroidX 库、ML Kit GenAI 1.0.0-beta1、NDK r30、平台 37.2、构建工具 37.0.0、jmdict-simplified
  3.6.2+20261109214828、Unicode 18.0、CLDR 49.0.0、各 rime 数据仓库与 Bazelisk 1.30.0。
- 2026-11-11 为 Q6 再次核对词库数据源，未变：rime-ice 2026.06.30、rime-frost 1.0.4、fcitx5-pinyin-zhwiki 0.3.1、
  THUOCL `a30ce79d`、SudachiDict 20261015、mozcdic-ut 2026-11-03、SCOWLv2 rel-2026.02.25。此后应用直接从来源下载提供的
  词库（THUOCL、rime-ice 的 `en_dicts.zip` 与 `8105`、zhwiki 的网络用语），取来源当前的版本；锁定只固定主机测试转换的文件。
- 2026-11-11 为协调层的设备接入（Q7）再次核对上游，未变：librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2 与 HeliBoard 4.2
  （按各自的标签；HeliBoard 唯一更新的标签是预发布的 4.3-beta1）；工具链与数据源同上一条。Kotomo 的 Mozc 胶水层
  加入了给协调层的函数表，因此重新构建了两个 Android 库，并把它们的哈希记入 `build-lock.json`；`mozc.data` 未变。
- 2026-11-12 的来源审查（S8，`third-party.md`）：从发布源读到的最新版本：SudachiDict v20261015、Noto Emoji v2026-09-24-unicode18_0、Twemoji v17.0.3、OpenMoji 17.0.0、jmdict-simplified 3.6.2+20261109214828、cldr-json 49.0.0（均未变或为新记录）；THUOCL 未变。
- 2026-11-13 为翻译（Q9）核对上游：新加入 ML Kit `translate` 17.0.3（最新版本）；ML Kit GenAI 校对与改写 1.0.0-beta1、librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2（更新的只有 4.3-beta1）、AGP 9.5.1 与 Kotlin 2.4.21（2.5.0 是候选版本）未变。
- 2026-11-14 核对上游：CC-CEDICT 移到 2026-11-14T02:25:17Z 的文件，因为 MDBG 替换了当前文件，之前锁定的文件已无法下载（S5 样本 34/34，反例 0/8；拼音 → 日文表有三行变化，`emoji.tsv` 未变；转换语料无回退）。核对后未变：librime 1.17.0、Mozc 3.35.6354、OpenCC 1.4.2、HeliBoard 4.2（更新的只有 4.3-beta1）、Gradle 9.9.1、Android Gradle Plugin 9.5.1、Kotlin 2.4.21（2.5.0 是候选版本）、Compose BOM 2026.09.00、jmdict-simplified 3.6.2+20261109214828 与 cldr-json 49.0.0。
- 2026-11-14 发布（`versionCode` 1），第一个版本。上游即上面 2026-11-14 那次检查的版本。在开发主机上验证过：文档检查、Gradle
  检查、主机引擎测试、整套转换语料无回退（Mixed 模式的条目经协调层 115 条全部通过），以及模拟器上的插桩测试（Android 17、
  x86_64、16 KB 页；`e3871fe` 上 107 项：105 项通过、1 项跳过，1 项失败过一次、单独运行三次都通过，原因没有确认）；已签名的 `arm64-v8a` release 构建（开启
  R8）在用户的手机上按 `tests/device/checklist.md` 安装使用了四轮，最后一轮是 `4e60561` 的构建；发布的版本与该构建相比只改了文档和
  CI 工作流。没有验证的：清单中有 115 行没有记录，其中包括最后一轮的待复测行；关卡 G0–G5 没有判定；从未在真机上测量延迟和内存；
  设备端 AI（Gemini Nano）从未运行；CI 模拟器那次运行中 `MixedTypingTest` 的五项失败（`platform-notes.md`）没有得到解释。
