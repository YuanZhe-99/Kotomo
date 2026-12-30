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
  - **键盘外观与尺寸变化**。Android 12 及以上允许输入法自行处理窗口尺寸、方向和深色模式变化。重排时重新测量当前面板，无需引擎重新转换。宿主更换输入连接后，只有输入框身份、选区和原位置的待选文字都能核对一致时才恢复。受限字段不参加这类恢复。宿主清空文字或切换输入框仍会结束组合输入。
  - **Android 13+ 应用内独立语言（API 33+）**：**设置 › 界面语言**直接委托给系统 `LocaleManager`（`res/xml/locales_config.xml`）。
  - **Android 14+ 手写笔输入框直写（API 34+）**：下载对应语种的 ML Kit 手写模型后，支持在任意普通输入框上方直接落笔手写（`StylusInk` / `StylusInkView`）。
  - **设备端 Gemini Nano（AICore）** 要求 `AiActivity` 位于前台，设备支持 AICore 且 Bootloader 已锁定。英文和日文写作使用专用接口，中文写作与日语词汇解释依赖 Prompt API。模型可用性和效果随设备与语言而异。打字和离线查词不依赖 AICore。

## 构建主机与原生工具链

- **Linux（`x86_64` 与 `aarch64`）及 macOS（`arm64` 与 `x86_64`）**：可直接运行 Gradle 检查、Java 词库与资源编译器、CMake/Ninja 主机构建（`core/rime`、`core/english`、`core/mixed`）、Mozc 主机构建与胶水测试（`scripts/build-mozc.sh --abi host`）以及完整转换语料套件（`tests/conversion/run.sh`）。
- **Android Mozc 交叉编译工具链限制**：上游 Android NDK r29（由 Mozc 的 Bazel `rules_android_ndk` 工作区调用）仅提供 `x86_64` Linux 与 macOS 的主机编译器二进制文件。因此 `scripts/build-mozc.sh --abi arm64-v8a --abi x86_64` 需在 `x86_64` Linux（含 GitHub Actions `ubuntu-latest`）或 macOS 主机上执行；其他架构主机可直接使用与 `build-lock.json` 哈希校验一致的 `build/mozc-prebuilt` 预编译产物（或在调试非日文模块时省略 `KOTOMO_REQUIRE_MOZC=1`）。
- **Windows（`x64` 与 `ARM64`）**：原生运行 `CheckDocs.java`、全部 Java 词库生成工具、Gradle 单元测试、Android Lint、CMake Android NDK 原生库编译（`libkotomo_rime.so`、`libkotomo_english.so`、`libkotomo_core.so`）、R8 混淆构建及 Android 模拟器（`WHPX`）插桩测试。配合 WSL2 Linux（`aarch64` 或 `x86_64`）时，`tests/conversion/run.sh` 会自动调用 `gradlew.bat` 导出单元测试运行类路径，并在 WSL 的 Linux JVM 中加载主机原生引擎运行完整转换语料。Windows JVM 单元测试中通过 `ReplacingFilePreferencesStorage` 兼容 DataStore 原子文件覆盖检查。

## 验证覆盖范围

构建和发布工作流及本地检查覆盖以下方面。
- **双语文档镜像校验（`tool/CheckDocs.java`）**：自动核查 `doc/en-us/` 与 `doc/zh-cn/` 的文件列表、各级标题顺序、表格行数、逐字节一致的代码块以及全仓相对链接有效性。
- **主机 C++ 引擎与跨语言词库测试**：`core/rime`（`ctest`）、`core/mozc`（`//kotomo:kotomo_mozc_test`）、`core/english`（`run-host.sh`）、`core/mixed`（11 个单元测试可执行程序，覆盖编解码、增量网格缓存、提议器、日语模糊假名、束搜索解码、校准打分与协作式 Stage-1 取消）以及 `lexicon/CheckSamples.java`（跨语言正反样本校验）。
- **转换语料与留出集评估。** `tests/conversion/run.sh` 通过 `ConversionCorpusTest` 检查全部应用语料，并通过 `kotomo_mixed_corpus` 独立核对混合语料。将单语样本送入协调层可提供额外诊断。原样输入、直接输入假名、笔画查字、单语纠错与预测补全还会经过各自的键盘路径。报告保留不支持的用例和跳过原因。测试还覆盖逐键回放、学习与前文（`SequenceReplayTest`）、模糊音部署（`FuzzyRimeTest`）、词库优先级（`DictionaryRimeTest`、`DictionaryPacksTest`）和由摘要锁定的独立评估集。
- **JVM 测试、R8 与 Android 插桩。** 覆盖 Android Lint、经 R8 压缩的分架构 APK、内存映射资源以及 JNI 和 ML Kit 保留规则。`EngineSessionTest` 检查有任务执行时销毁服务、延迟回调和原生引擎反复启动。`NativeStressTest` 使用临时数据目录回放合成的多语言输入。界面测试覆盖预览草稿、词库筛选、六个方向的离线查词及组合输入期间的长按操作。其他测试覆盖真实输入框上屏、隐私、布局、剪贴板、内联自动填充、备份、翻译、手写、手写笔与按键到绘制的延迟。
- **真机实测覆盖**包括 Samsung Galaxy Z Fold 系列的 Canvas 键盘绘制、折叠屏内外屏布局、`librime` 预编译启动及 ML Kit 离线翻译。在搭载 Android 17 的 Galaxy Z Fold8 上还验证了英文校对、日文改写、简繁中文改写，以及带例句和译文的日语词汇解释。合成样本可检验格式、字形和部分事实是否保留，无法代表所有语境的语言质量或其他设备上的可用性。

## 已知限制

- **依赖硬件与外部环境的测量项。** 按键到候选绘制的延迟与 PSS 内存占用需按设备档次分别测量。实体 USB 或蓝牙键盘、主动笔、离线语音和跨屏交接需要相应的设备或服务。隔离环境中的 HTTPS WebDAV 测试覆盖传输与同步协议，不同服务商的认证方式、配额和服务器策略可能不同。
- **用户词库**支持 `librime` 中文查词，以及英语、日语和混合模式的补充候选。英文拼写与日语读音由独立索引匹配。禁止个性化的输入框不会显示这些个人补充候选。
- **跨语言覆盖范围**取决于内置的[跨语言词库](lexicon-format.md)。用拼音查找不同写法的日语同义词，需要双向词典能相互印证且读音有据可查。部分人名、同音词和多义词可能没有对应候选。
- **ML Kit 中日离线翻译中转机制**：ML Kit 在中文与日文之间互译时以英文作为桥接语种（`中 ↔ 英 ↔ 日`），且中文译文固定输出简体中文，不随键盘简繁设置改变。
- **开机首次解锁前的日文转换**：由于 `mozc.data` 与配置运行于解锁后的凭据保护存储中，设备重启后首次输入锁屏密码前暂不提供日文假名汉字转换。
- **Android 模拟器输入设备。** 连接硬件键盘后，如要显示屏幕键盘，请执行 `adb shell settings put secure show_ime_with_hard_keyboard 1`。测试仅使用硬件键盘的布局前，请用 `adb shell am get-config` 确认结果中包含 `qwerty`。如果显示 `nokeys`，需要连接键盘或注册虚拟输入设备。输入框直写需要已注册的手写笔。离线语音输入依赖系统语音识别模型，部分模拟器镜像未预装该模型。
