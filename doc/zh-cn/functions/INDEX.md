# 函数索引

每个包或模块占一行，列出其核心职责以及阅读源码时应首先查看的入口类型与函数。所有核心声明均在源码注释中附有“函数解释层”（首句说明用途，非平凡声明依次列出 `Inputs:`、`Returns:`、`Side effects:` 与 `Notes:`）。

| 包 / 模块 | 职责 | 入口声明 |
|---|---|---|
| `app/src/main/java/com/yuanzhe/kotomo/ime` | 输入法服务与跨屏引擎交接、Canvas 键盘与候选栏、键盘布局、折叠屏姿态适配、输入框属性识别、多语言候选组装、前文与搭配、离线查词、生词本、日语语法、模糊音规则、手写、语音与实体键盘处理 | `KotomoService`, `EngineSession`, `KeyboardView`, `Layout`, `CandidateBar`, `Candidates`, `CandidatesPanel`, `ToolGrid`, `QuickPanel`, `MixedEngine`, `MixedLearning`, `ContextTracker`, `Collocations`, `StudyPanel`, `VocabStore`, `FormsPanel`, `Inflection`, `JapaneseDict`, `JapaneseResolver`, `Fields`, `Posture`, `RimeDeployService`, `Fuzzy`, `JapaneseFuzzyRule`, `PcInput`, `HandwritingPanel`, `StylusInk`, `Voice` |
| `app/src/main/java/com/yuanzhe/kotomo/ime/clipboard` | Keystore 加密文本与图片剪贴板历史（`KCLP` / `KCLI`）、片段分类、验证码提取、剪贴板面板与等高快捷粘贴条 | `ClipboardHistory`, `ClipFile`, `ClipKind`, `VerificationCodes.find`, `ClipboardPanel`, `QuickPaste`, `QuickPasteStrip` |
| `app/src/main/java/com/yuanzhe/kotomo/engine` | 引擎线程专用的混合输入协调层、`librime`、Mozc 与 LatinIME Kotlin JNI 外观类，传递已确认前文和语言分数，解码二进制快照并判定过期更新 | `Core.open`, `Core.Options`, `PrecedingText`, `Snapshot.decode`, `Snapshot.replaces`, `Rime`, `Mozc`, `English` |
| `app/src/main/java/com/yuanzhe/kotomo/dictionary` | 用户词库导入、导出与保护、系列下载、分支开关、经授权的 HTTPS 更新、外部排序、补充输入索引及分层多语参考词典 | `DictionaryStore`, `Entry`, `Readings`, `Formats`, `Protection`, `Sources`, `PackFamilies`, `DictionaryDownloads`, `Downloader`, `DictionaryUpdates`, `InputWords`, `SortedRuns`, `JapaneseSources`, `ReferenceSources`, `JpRefCompiler`, `JpRefStore`, `StudyLexicon` |
| `app/src/main/java/com/yuanzhe/kotomo/backup` | 带版本号的 `.kbak` 备份归档、Keystore 加密恢复前撤销快照（`KUND`）、定时文件夹自动备份与文件夹 / HTTPS WebDAV 同步 | `Backups.create`, `Backups.restore`, `Backups.undo`, `BackupFormat`, `BackupUndoSeal`, `AutoBackup`, `Sync.run`, `SyncFormat.decide` |
| `app/src/main/java/com/yuanzhe/kotomo/ai` | 可选 ML Kit GenAI 接入（Gemini Nano 校对、改写与日语词义解析）、前台 `AiActivity` 内存交接及设备端 ML Kit 离线翻译 | `GenAi`, `GenAiPrompt`, `AiActivity`, `AiExplainScreen`, `AiHandoff`, `Translations`, `TranslateLang.guess` |
| `app/src/main/java/com/yuanzhe/kotomo/settings` | Material 3 Expressive 设置导航、键盘和 Emoji 交互预览、词库目录、学习偏好、带版本号的 Preferences DataStore 存储、主题库与主题编辑器、诊断和致谢 | `SettingsApp`, `HomePage`, `KotomoTheme`, `KeyboardPreview`, `PreviewSession`, `Settings`, `SettingsFormat`, `SettingsStore`, `ThemeFormat`, `ThemeLibrary`, `ThemesPage`, `DictionariesPage`, `catalogFamilies`, `LearningPage`, `VocabularyPage`, `ClipboardPage`, `BackupPage`, `AboutPage` |
| `app/src/debug/java/com/yuanzhe/kotomo/fieldtest` | 仅供 Debug 插桩测试使用的目标输入框 Activity 与模拟内联自动填充服务 | `FieldTestActivity`, `FakeAutofillService` |
| `app/src/androidTest` | Android 模拟器与真机插桩测试套件，覆盖服务重建、连续转换、各输入模式、混合整句分段编辑、隐私隔离边界、键盘布局与预览、剪贴板、内联自动填充、词库更新与查词、离线翻译、手写、手写笔与备份同步 | `EngineSessionTest`, `NativeStressTest`, `FieldTypingTest`, `MixedTypingTest`, `Q11RegressionTest`, `ClipboardAppTest`, `CandidateBarTest`, `KeyArtTest`, `LayoutsTest`, `PreviewDeviceTest`, `InlineAutofillTest`, `DictionaryKeyboardTest`, `CatalogDeviceTest`, `DictionaryCatalogUiTest`, `StudyDeviceTest`, `BackupRestoreTest`, `SyncDeviceTest`, `LatencyTest` |
| `core/rime` | 原生 `librime` + OpenCC CMake 构建（`libkotomo_rime.so`）、会话与棱镜拼写表桥接、C 函数表（`KotomoRimeApi`）、方案数据整理脚本及 Linux 数据预编译工具 | `jni/rime_bridge.h`, `jni/rime_spellings.h`, `jni/kotomo_rime_api.h`, `stage-data.cmake`, `tools/prebuild.cc` |
| `core/mozc` | 原生 Mozc Bazel 胶水层（`libkotomo_mozc.so`）、会话转换与固定片段/固定边界转换、词典词性与动词词干查询、C 函数表（`KotomoMozcApi`）及主机行服务 | `kotomo_mozc.h`, `kotomo_mozc_api.h`, `kotomo_mozc_jni.cc`, `kotomo_mozc_service.cc` |
| `core/english` | 原生 AOSP LatinIME 建议引擎构建（`libkotomo_english.so`）、QWERTY 邻近坐标网格、精确查词/二元组/拼写建议 C 函数表（`KotomoEnglishApi`）及主机测试运行器 | `jni/english_engine.h`, `jni/english_api.h`, `jni/english_jni.cpp`, `tests/EnglishHostTest.java` |
| `core/mixed` | 原生混合输入协调层（`libkotomo_core.so`）提供二进制请求与快照编解码、增量 `LatticeCache`、多语言及个人候选生成、日语模糊假名、结合语言倾向的束搜索、前文同音词召回、校准评分和内存映射词库读取 | `session.h`, `request.h`, `snapshot.h`, `coordinator.h`, `lattice.h`, `propose.h`, `fuzzy_kana.h`, `decode.h`, `finish.h`, `calibration.h`, `cross_lexicon.h`, `collocations.h` |
| `core/mixed/device` | 设备端 `Engines` 适配器，通过 `librime`、Mozc 与英文引擎暴露的 C 函数表路由协调层查询 | `api_engines.h`, `api_engines.cc` |
| `core/mixed/jni` | `libkotomo_core.so` 的 JNI 入口，负责会话生命周期、单次跨界请求求值与无锁协作式 Stage-1 取消 | `core_jni.cc` |
| `core/mixed/host` | 主机独立引擎绑定与命令行运行器（`kotomo_mixed_corpus`），用于转换语料评估、留出集隔离校验与主机性能基准测试 | `host_engines.h`, `mozc_client.h`, `corpus_main.cc` |
| `core/mixed/tools` | 主机命令行二进制编译器（`kotomo_lexicon_compile`），将跨语言 TSV 词表编译为 `cross.klx`（`KOLX` v2） | `compile_lexicon.cc` |
| `core/mixed/tests` | 基于模拟引擎的主机 C++ 单元测试可执行程序集，验证编解码器、网格缓存、提议器、日语模糊假名、束搜索解码与协调层不变量 | `fake_engines.h`, `coordinator_test.cc`, `decode_test.cc`, `session_test.cc`, `cross_lexicon_test.cc` |
| `lexicon` | 离线 Java 生成与校验工具，生成跨语言 TSV 映射表、三语 `emoji.tsv` 和内置日语词典 `jp_dict.kdic`，根据 `study.tsv` 与 CC-CEDICT 编译六个方向的释义索引，并校验正反样本 | `CrossLexicon.main`, `CheckSamples.main`, `EmojiData.main`, `BuildJpDict.main`, `StudyData.main` |
| `tool` | 独立 Java 工具，负责双语文档镜像检查、LatinIME 英文词典构建、`rime-ice` 词表合并，以及结合词频和关联强度编译静态搭配索引 | `CheckDocs.main`, `BuildEnglishDict.main`, `BuildRimeDict.main`, `BuildCollocations.main` |
| `scripts` | 主机 Shell 脚本，负责获取哈希校验的 Boost 头文件、预编译 `librime` 方案数据以及构建或拉取 `libkotomo_mozc.so` 与 `mozc.data` | `fetch-boost.sh`, `prebuild-rime.sh`, `build-mozc.sh`, `fetch-mozc.sh` |
| `tests/conversion` | 主机转换语料、前文对照样例、校准集与冻结留出集、L2 正则化校准拟合器及真实引擎多步序列回放测试 | `run.sh`, `context.tsv`, `calibrate.sh`, `fit_calibration.py`, `ConversionCorpusTest`, `CorpusEvaluator`, `SequenceReplayTest` |
| `design` | 键盘、词库和设置交互原稿与原创图形，以及手机、折叠屏、平板和 PC 远控的布局规范 | `Kotomo-Settings.html`, `index.html`, `support.js`, `Keyboard.dc.html`, `canvas.json` |
