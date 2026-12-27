# 平台说明

Kotomo 支持运行 **Android 8.0 及以上（API 26–37）** 的手机、平板、折叠屏、ChromeOS 设备与模拟器（`arm64-v8a` 与 `x86_64`），并支持在 **Linux**、**macOS** 与 **Windows（配合 WSL2）** 开发主机上从源码构建与验证。本文概述各运行环境、Android 系统能力集成细节、构建主机工具链要求、自动化与真机测试覆盖范围以及当前已知限制。

## 支持的运行与构建环境

| 目标平台 / 环境 | 架构 | API / 系统版本 | 安装包与集成形态 |
|---|---|---|---|
| **Android 手机** | `arm64-v8a` | Android 8.0 – 17（API 26–37） | 签名分架构 `.apk`；自定义 Canvas 键盘、单手模式与悬浮键盘 |
| **Android 平板与折叠屏** | `arm64-v8a`、`x86_64` | Android 8.0 – 17（API 26–37） | 自适应左右分体拇指区、`WindowInfoTracker` 半折悬停折痕下置布局、双栏设置界面（`≥ 840dp`） |
| **Android 模拟器与 ChromeOS** | `x86_64`、`arm64-v8a` | Android 8.0 – 17（API 26–37） | 全部四个原生 JNI 动态库均按 16 KB 内存页（`0x4000` `PT_LOAD`）对齐 |
| **开发与构建主机** | `x86_64`、`arm64`（`aarch64`） | Linux、macOS、Windows + WSL2 | Gradle / AGP 应用构建、CMake/Ninja + Bazel 主机 C++ 构建、JVM 与原生转换语料评估 |

## Android 系统与设备形态集成

- **原生库符号隔离与 16 KB 内存页对齐**：`libkotomo_rime.so`、`libkotomo_mozc.so`、`libkotomo_english.so` 与 `libkotomo_core.so` 均启用默认隐藏可见性、链接器导出版本脚本（仅导出各自 JNI 入口函数）以及 `-Wl,-z,max-page-size=16384`，确保在启用 16 KB 内核页的 Android 15+ / 17 设备上直接加载。不压缩存储的二进制资源（`main_en_us.dict`、`cross.klx`、`jp_dict.kdic`、`collocations.kcol`）直接从 APK 文件偏移处只读内存映射，不在磁盘上额外解压复制。
- **切换显示器。** 焦点在显示器之间移动时，Android 可能在同一进程内销毁并重建输入法服务。所有服务实例共用一条引擎线程。服务销毁时丢弃自己的待处理请求和界面回调，原生引擎依次完成旧实例的清理和新实例的启动，主线程无需等待。
- **后台部署。** `RimeDeployService` 在独立的 `:deploy` 进程中编译变更的拼音设置和大型词库包，键盘可继续使用现有词表。编译期间重新绑定会复用正在运行的任务，确保只有一个工作线程操作暂存目录。
- **直接启动（开机首次解锁前）**：`KotomoService` 支持 Direct Boot。设备重启后尚未解锁凭据加密存储（`filesDir`）前，键盘在设备保护存储中使用临时默认配置运行内置中文（不读写学习数据）与英文布局，待用户解锁后无缝切换至个人设置、Mozc 数据、已学习读法与个人词库。
- **折叠屏、大屏与等高顶栏容器**：`Posture` 结合窗口尺寸与 Jetpack WindowManager 折痕姿态，在窄屏全宽布局、宽屏固定宽度左右分体布局（按人体工学在左右两侧同时保留中心边界键 `G`/`V`）以及横向折痕下方的悬停（Tabletop）布局间自动切换。顶栏容器 `barContainer` 在 `CandidateBar`、`QuickPasteStrip` 与 `InlineAutofill` 之间保持恒定 `52dp` 高度，全尺寸面板（`FormsPanel`、`CandidatesPanel`、`SegmentPanel`、`EmojiPanel`、`ClipboardPanel`）精确覆盖 `bar_height + keyboard.height`，打字与开合面板全程 `0px` 高度跳动。
- **剪贴板、自动填充、独立界面语言、手写笔与语音接口**：
  - **Android 10+ 剪贴板权限与 Android 13+ 自动清空**：仅当前默认输入法与焦点应用可监听 `ClipboardManager`；Kotomo 使用 Android Keystore `AES-256-GCM` 硬件密钥在本地维护加密历史（`KCLP` / `KCLI`），并严格遵循 `ClipDescription.EXTRA_IS_SENSITIVE`（兼容 Android 13 之前密码管理器的敏感标记）。
  - **Android 11+ 内联自动填充（API 30+）**：系统绘制的 `InlineContentView` 建议芯片悬浮于空闲工具栏之上，Kotomo 无法读取其文字内容；当按键预览、长按气泡或快捷粘贴条出现时自动隐藏顶层 `InlineContentView` 表面以防遮挡。
  - **Android 12+ 设备端语音识别（API 31+/33+）**：语音输入仅调用 `SpeechRecognizer.createOnDeviceSpeechRecognizer`（首次打开时按需申请 `RECORD_AUDIO`，并在 API 33+ 支持调用系统离线模型下载），绝不回退至联网流式识别服务。
  - **Android 13+ 应用内独立语言（API 33+）**：**设置 › 界面语言**直接委托给系统 `LocaleManager`（`res/xml/locales_config.xml`）。
  - **Android 14+ 手写笔输入框直写（API 34+）**：下载对应语种的 ML Kit 手写模型后，支持在任意普通输入框上方直接落笔手写（`StylusInk` / `StylusInkView`）。
  - **设备端 Gemini Nano（AICore）**：ML Kit GenAI 校对、改写与 Prompt API 词义解析要求前台 Activity 焦点（独立任务栈的 `AiActivity`）以及锁定 Bootloader 且支持 AICore 的硬件设备；不支持 AICore 的设备仍保留全部输入与离线词典能力。

## 构建主机与原生工具链

- **Linux（`x86_64` 与 `aarch64`）及 macOS（`arm64` 与 `x86_64`）**：可直接运行 Gradle 检查、Java 词库与资源编译器、CMake/Ninja 主机构建（`core/rime`、`core/english`、`core/mixed`）、Mozc 主机构建与胶水测试（`scripts/build-mozc.sh --abi host`）以及完整转换语料套件（`tests/conversion/run.sh`）。
- **Android Mozc 交叉编译工具链限制**：上游 Android NDK r29（由 Mozc 的 Bazel `rules_android_ndk` 工作区调用）仅提供 `x86_64` Linux 与 macOS 的主机编译器二进制文件。因此 `scripts/build-mozc.sh --abi arm64-v8a --abi x86_64` 需在 `x86_64` Linux（含 GitHub Actions `ubuntu-latest`）或 macOS 主机上执行；其他架构主机可直接使用与 `build-lock.json` 哈希校验一致的 `build/mozc-prebuilt` 预编译产物（或在调试非日文模块时省略 `KOTOMO_REQUIRE_MOZC=1`）。
- **Windows（`x64` 与 `ARM64`）**：原生运行 `CheckDocs.java`、全部 Java 词库生成工具、Gradle 单元测试、Android Lint、CMake Android NDK 原生库编译（`libkotomo_rime.so`、`libkotomo_english.so`、`libkotomo_core.so`）、R8 混淆构建及 Android 模拟器（`WHPX`）插桩测试。配合 WSL2 Linux（`aarch64` 或 `x86_64`）时，`tests/conversion/run.sh` 会自动调用 `gradlew.bat` 导出单元测试运行类路径，并在 WSL 的 Linux JVM 中加载主机原生引擎运行完整转换语料。Windows JVM 单元测试中通过 `ReplacingFilePreferencesStorage` 兼容 DataStore 原子文件覆盖检查。

## 验证覆盖范围

持续集成（`.github/workflows/build.yml` + `mozc.yml`）与本地验证门禁覆盖以下层级：
- **双语文档镜像校验（`tool/CheckDocs.java`）**：自动核查 `doc/en-us/` 与 `doc/zh-cn/` 的文件列表、各级标题顺序、表格行数、逐字节一致的代码块以及全仓相对链接有效性。
- **主机 C++ 引擎与跨语言词库测试**：`core/rime`（`ctest`）、`core/mozc`（`//kotomo:kotomo_mozc_test`）、`core/english`（`run-host.sh`）、`core/mixed`（11 个单元测试可执行程序，覆盖编解码、增量网格缓存、提议器、日语模糊假名、束搜索解码、校准打分与协作式 Stage-1 取消）以及 `lexicon/CheckSamples.java`（跨语言正反样本校验）。
- **转换语料库与冻结留出集评估（`tests/conversion/run.sh`）**：通过应用层完整 Kotlin 外观与候选组装路径（`ConversionCorpusTest`）和独立原生协调层路径（`kotomo_mixed_corpus`）双重评估 313 行基线语料（零回退门禁），同时执行多步学习衰减与前文回放（`SequenceReplayTest`）、模糊音部署（`FuzzyRimeTest`）、词库信任分层（`DictionaryRimeTest`、`DictionaryPacksTest`）、五分类机制性失败归因，以及物理隔离的校准集 `calibration.tsv` 与 SHA-256 冻结留出集 `holdout.tsv` 汇总评估。
- **JVM 单元测试、R8 发布包与模拟器插桩测试**：57 个 JVM 单元测试套件、Android Lint、开启 R8 压缩混淆的分架构 Release APK 校验（核验 `.dict`/`.klx`/`.kdic`/`.kcol` 未压缩对齐及 JNI/ML Kit 保留规则），以及 Android 插桩测试集（`FieldTypingTest`、`MixedTypingTest`、`Q11RegressionTest`、`ClipboardAppTest`、`CandidateBarTest`、`LayoutsTest`、`InlineAutofillTest`、`DictionaryKeyboardTest`、`BackupRestoreTest`、`SyncDeviceTest`、`TranslateTest`、`HandwritingTest`、`StylusTest`、`LatencyTest`）。
- **真机实测覆盖**：Canvas 键盘绘制、折叠屏外屏与展开态分体布局、`librime` 预编译启动、ML Kit 设备端离线翻译以及前台 Gemini Nano 校对与改写均已在 Samsung Galaxy Z Fold / Galaxy Z Fold8 实体设备上运行验证。

## 已知限制

- **依赖实体硬件与外部环境的测量项**：最新混合输入协调层在实体手机上的端到端候选上屏延迟（`p95`）与 PSS 内存占用、AICore 真机上的 Gemini Nano Prompt API 日语词义解析、真机麦克风设备端离线语音识别、实体 USB/蓝牙键盘与主动式手写笔硬件兼容性，以及与第三方真实 HTTPS WebDAV 服务器的端到端联调，均需在对应物理设备与服务器环境中实测，不能由模拟器或主机数据代替。
- **用户词库生效语种范围**：在**设置 › 词库**中手动添加或导入的自定义词条目前作用于中文模式（`librime`）及混合模式下的中文查词；自定义日文与英文词条已校验并保存在 `user.json` 中以保持向后兼容，尚未接入 Mozc 与 LatinIME 的运行时用户词表。
- **拼音转片假名跨语言开关**：跨语言词库目前已支持“中文拼音 → 日语汉字”、“英文 → 片假名外来语”与“英文 → 同义日语词”；`pinyin_to_katakana` 配置键已预留，暂未接入对应词表。
- **ML Kit 中日离线翻译中转机制**：ML Kit 在中文与日文之间互译时以英文作为桥接语种（`中 ↔ 英 ↔ 日`），且中文译文固定输出简体中文，不随键盘简繁设置改变。
- **开机首次解锁前的日文转换**：由于 `mozc.data` 与配置运行于解锁后的凭据保护存储中，设备重启后首次输入锁屏密码前暂不提供日文假名汉字转换。
- **Android 模拟器默认环境差异**：标准 Android 模拟器镜像通常默认声明连接了硬件键盘（导致系统隐藏屏幕软键盘，需执行 `adb shell settings put secure show_ime_with_hard_keyboard 1`），且 `-no-audio` 镜像未预装系统设备端语音识别模型。
