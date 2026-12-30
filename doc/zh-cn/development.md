# 开发指南

Kotomo 支持在 **Linux**、**macOS** 与 **Windows（配合 WSL2）** 开发机上进行源码构建与完整测试验证，并产出 `arm64-v8a` 与 `x86_64` 分架构 Android 安装包。

## 环境要求

- **JDK 21 及以上**：供 `CheckDocs.java`、Java 词库与词典编译管线、Gradle 以及 Mozc 的 Bazel 构建使用。构建主机原生目标时请将 `JAVA_HOME` 指向包含 `include/` JNI 头文件的完整 JDK（Android Studio 内置的 JetBrains Runtime 不含 `include/`，原生构建时请指向标准 OpenJDK / Temurin）。
- **Android SDK 与 NDK**：按 `build-lock.json` 安装 Platform `37.2`、Build-Tools `37.0.0`、NDK `30.0.16248370` 与 CMake `4.4.5`，通过 `ANDROID_HOME` 环境变量（或被忽略的 `local.properties` 中的 `sdk.dir`）定位。Gradle Wrapper（`./gradlew` / `gradlew.bat`）会自动下载并校验 Gradle `9.9.4` 的 SHA-256 哈希。
- **主机 C++ 与数据构建工具**：CMake、Ninja、C++17/C++20 编译器（`gcc` 或 `clang`）、Python 3、`rsync`、`curl`、`tar` 与 `sha256sum`（在 Linux/macOS 上直接安装，Windows 上在 WSL2 Linux 中运行）。
  - **Mozc Android 交叉编译说明**：`scripts/build-mozc.sh` 会自动将锁定的 Bazelisk（`v1.31.0`）与 Android NDK r29 下载到 `build/mozc/` 工作目录，不会污染系统环境。由于上游 NDK r29 仅分发 `x86_64` Linux 与 macOS 的主机工具链，编译 Android 版 `libkotomo_mozc.so`（`--abi arm64-v8a --abi x86_64`）需在 `x86_64` Linux 或 macOS 上执行；`--abi host` 主机目标在 `aarch64` Linux（包括 Windows ARM64 WSL2）上也可原生构建。
- **Android 模拟器与真机**：使用 API 36/37 的 `arm64-v8a` 或 `x86_64`（16 KB 页大小）模拟器镜像验证界面布局与插桩逻辑测试；涉及输入延迟、内存占用与 AICore 硬件能力时必须在实体 Android 设备上实测。

## 常用命令

Gradle Wrapper 与版本目录分别指定 Gradle、插件和 Android 依赖版本。`build-lock.json` 记录配套 SDK、应用 NDK、CMake、Java、Bazelisk、原生源码与词库输入。Mozc 单独使用上游规定的 NDK。依赖维护命令需要 Python 3.11 或更高版本。`check` 只查找稳定版本，`verify --offline` 核对 Wrapper、版本目录、子模块和已校验缓存。`update` 先预览选定项目的变更，带 `--apply` 才写入。接受更新前应检查差异、许可和兼容性，并重跑完整语料。滚动下载地址返回的文件仍须符合已记录的摘要。

```bash
python3 scripts/deps.py check
python3 scripts/deps.py verify --offline
python3 scripts/deps.py update --source coreKtx
python3 scripts/deps.py update --source coreKtx --apply
```

`verify --offline --build-only` 核对构建生成器所用的输入。省略 `--build-only` 还会检查下载词库测试文件与参考词典提取数据。更新器可修改 Maven 版本别名、Gradle 发行包及摘要、应用 NDK、Build Tools 和 CMake 版本。引擎提交、数据归档、解压组件摘要及 Android API 级别需单独审查。校对和改写组件在发布兼容的共同稳定版前继续使用同一预览版。检查还会比较万象归档摘要和两份 Kaikki 提取文件的发布日期。

`scripts/fetch-mozc.sh` 优先验证本地的三个固定文件。无法在本机构建时，可从成功的主分支构建中取回输入一致且文件摘要相符的 Mozc 产物。取不到可信产物时须在支持的主机上重建。CI 对同一次运行产生的文件单独核验，与旧版本地预编译包的摘要分开处理。

### 从全新克隆完整构建

在仓库根目录按顺序执行以下命令，即可生成全部预编译原生库与未压缩二进制词库资源并打包 APK：

```bash
git submodule update --init --recursive

# 1. Fetch Boost headers, precompile librime Chinese schemas, and build Mozc for Android
scripts/fetch-boost.sh
scripts/prebuild-rime.sh
scripts/build-mozc.sh --abi arm64-v8a --abi x86_64

# 2. Generate and compile the cross-language lexicon (cross.klx) and collocation index (collocations.kcol)
java -Xmx4g lexicon/CrossLexicon.java
java lexicon/CheckSamples.java
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol

# 3. Run unit tests, lint, and assemble debug + R8 release APKs (enforcing all prebuilt assets)
KOTOMO_REQUIRE_MOZC=1 KOTOMO_REQUIRE_RIME_PREBUILT=1 KOTOMO_REQUIRE_LEXICON=1 \
  ./gradlew check assembleDebug assembleRelease
```

`BuildEnglishDict.java`、`EmojiData.java`、`BuildJpDict.java` 和 `StudyData.java` 会在 `assembleDebug` 和 `assembleRelease` 期间作为 Gradle 任务自动执行，复用 `.deps/` 下经 SHA-256 校验的缓存下载包。学习索引使用 `lexicon/study.tsv`，并与 Emoji 生成任务共用固定版本的 CC-CEDICT。如需重新生成精选词表，请按 `build-lock.json` 备齐对应版本的本地数据，再按 `lexicon/StudyData.java` 中的说明提取。普通构建无需下载维基词典的完整数据。未设置 `KOTOMO_REQUIRE_*` 环境变量时，若缺少 `build/mozc-prebuilt`、`build/rime-prebuilt` 或 `build/lexicon/*.{klx,kcol}`，Gradle 仅输出警告并继续构建，便于快速调试界面代码。

### 验证门禁与主机测试命令

```bash
java tool/CheckDocs.java                                # verify doc/en-us and doc/zh-cn parity and links
./gradlew check                                         # run JVM unit tests and Android Lint
./gradlew connectedDebugAndroidTest                     # run instrumentation tests on an attached emulator/device

# Standalone Java asset & lexicon tools (--offline reuses verified .deps/ archives only)
java tool/BuildEnglishDict.java                         # build main_en_us.dict via AOSP dicttool
java lexicon/EmojiData.java                             # build trilingual emoji.tsv
java lexicon/BuildJpDict.java                           # build bundled Japanese dictionary jp_dict.kdic
java -Xmx4g lexicon/CrossLexicon.java                   # build pinyin-ja.tsv and en-ja.tsv
java lexicon/CheckSamples.java                          # verify positive and negative cross-language samples
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol

# Native host engine tests
cmake -S core/rime -B build/host/rime -G Ninja && cmake --build build/host/rime && ctest --test-dir build/host/rime -V
sh core/english/tests/run-host.sh
scripts/build-mozc.sh --abi host
cmake -S core/mixed -B build/host/mixed -G Ninja && cmake --build build/host/mixed && ctest --test-dir build/host/mixed

# Inspect one Mixed-mode sentence conversion with piece breakdown and calibrated costs
build/host/mixed/kotomo_mixed_corpus . --convert "chidai ni kai ni ikou"

# Run the full conversion corpus, sequence replay, and calibration/holdout checks
tests/conversion/run.sh                                 # compare against committed baselines (--update accepts new baselines)
KOTOMO_PACKS=1 tests/conversion/run.sh                  # also convert every downloadable dictionary pack from .deps/
```

如需运行可选词库测试，请按 `build-lock.json` 中的记录，将文件以路径末尾的文件名保存到 `.deps/<来源>/`，共用压缩包和查词数据放入 `.deps/catalog/`。`DictionaryPacksTest` 会核对 SHA-256 摘要、逐一转换输入词库并查询英语与日语索引。`JpRefDictTest` 覆盖 KANJIDIC2、Kanjium 和中文维基词典的两个日语分类。`StudyLexiconTest` 验证另外四份 Kaikki 下载数据以及内置词典的六个查词方向。测试使用本地缓存的公开数据，全程离线。

Tomoshi 需要 Android SQLite。在已安装调试版和插桩测试 APK 的测试设备上，用 `adb shell run-as com.yuanzhe.kotomo` 将校验过的 `tomoshi-dict-open.db.zst` 放入应用私有缓存目录，命名为 `catalog-test-tomoshi.db.zst`。运行 `com.yuanzhe.kotomo.dictionary.CatalogDeviceTest` 后删除该缓存文件。未放入文件时会跳过 Tomoshi 测试。调度测试会检查 Android 持久化任务并恢复先前配置。

### 转换语料库与冻结留出集架构

`tests/conversion/run.sh` 会构建主机原生动态库（`libkotomo_rime.so`、`libkotomo_english.so`、`libkotomo_core.so`），编译 `cross.klx` 与 `collocations.kcol`，并从两条互补路径执行回归评估：
1. **应用层 JVM 路径（`ConversionCorpusTest`）。** JVM 加载四个主机原生库，通过 `engine/Core.kt` 与 `ime/Candidates.kt` 逐键输入混合串，与 `tests/conversion/baseline.tsv` 逐行对比，涵盖模糊拼音、双拼、地区字形、九宫格及 Emoji 混排。`SequenceReplayTest` 检查学习、衰减和首批召回，并将 `tests/conversion/context.tsv` 中的每条输入与空前文、句末及无痕对照组分别在两个阶段比较。套件还运行 `FuzzyRimeTest`、`DictionaryRimeTest` 和 `DictionaryPacksTest`。
2. **独立原生协调层路径（`kotomo_mixed_corpus`）**：对 `corpus.tsv` 比较 `tests/conversion/baseline-mixed.tsv`，校验 `calibration.tsv` 与冻结留出集 `holdout.tsv` 之间的物理隔离及 SHA-256 锁定哈希（`holdout.sha256`），对 `calibration.tsv` 输出完整的五分类机制性失败归因（`lattice_missing_edge`、`beam_pruned`、`finish_truncated`、`ranked_too_low`、`display_reranked` 及 `negative_too_high`），并对 `holdout.tsv` 以 `--summary-only` 模式仅输出汇总指标，防止针对单条留出样本人工调参。

`replay.tsv` 收录公开的合成样本。主机逐键输入、删除和重打，并将每个前缀的首批候选及细化候选与新会话整串转换对照。`build/conversion/replay-metrics.tsv` 记录首次进入前三的按键数、此后跌出次数、首选变化次数，以及引擎和展示名次。`kotomo_mixed_corpus` 的 `--explain` 还显示原输入范围、来源及代价。主机名次只表示逻辑顺序，候选在屏幕上的可见性由设备测试验证。`unseen.tsv` 是用摘要冻结的独立评估集，与开发样本的输入、词干和句式隔离，只按模式汇总结果，不参与校准。

任何基线已通过（`PASS`）用例回退或新增语料行失败都会使 `run.sh` 非零退出。`tests/conversion/calibrate.sh --fit`（调用 `fit_calibration.py`）仅允许在 `calibration.tsv` 上拟合带 L2 正则化的 `CalibrationTable` 权重，直接拒绝传入 `holdout.tsv`。

`build/host/mixed/kotomo_mixed_corpus "$PWD" --bench-stages` 在 0 条和 2,000 条学习记录下回放合成输入和退格。按输入长度与阶段报告查询、解码、分语言收尾、排序和总耗时，数据只代表主机。`LatencyTest` 分开测量排队、完成和被取代的细化任务，以及实际候选绘制时间。`NativeStressTest` 要求测试输入法未被选中，可加 `-e longReplay true` 在不接触编辑器的情况下连续回放 30 分钟。

## 模拟器调试

```bash
emulator -avd <avd> -no-snapshot &
adb install -r app/build/outputs/apk/release/app-x86_64-release.apk
adb shell ime enable com.yuanzhe.kotomo/.ime.KotomoService
adb shell ime set com.yuanzhe.kotomo/.ime.KotomoService
adb shell settings put secure show_ime_with_hard_keyboard 1
```

许多模拟器配置默认开启虚拟硬件键盘，系统会因此隐藏所有屏幕软键盘，执行最后一条 `show_ime_with_hard_keyboard 1` 即可始终显示软键盘。模拟器仅用于验证界面布局、交互流程与功能逻辑，不能替代真机延迟、内存及设备端 AI 实测。

`FieldTypingTest#rotationPreservesJapaneseInspection` 打开日语候选面板，改变显示区域，核对组合区和已选表达，再验证只上屏一次。默认测试旋转。在专用模拟器上可传入 `-e resizeTo 2200x1850`，切到宽屏后再恢复原尺寸。在未覆盖设备状态的折叠屏上，先用 `adb shell cmd device_state print-states` 查找另一屏的状态编号，再传入 `-e foldState <id>`。退出测试时会重置模拟状态。铰链和外屏实际亮灭策略仍需手动开合设备验证。

`PanelDeviceTest` 接受相同的显示参数，核对切屏前后选择的翻译方向、当前应用设置页和剪贴板隐私弹层。移动选区后，旧翻译必须关闭。测试期间关闭测试配置中的剪贴板记录，不下载模型。另在临时测试环境中运行 `TranslateTest`，验证下载确认、替换和撤销。

选用其他键盘后，运行 `EngineSessionTest` 可验证服务实例之间的原生引擎关闭和重启。`NativeStressTest` 在独立的临时目录中回放合成的中、英、日输入，无需打开编辑器。插桩参数 `-e longReplay true` 将回放延长到 30 分钟，结果包含引擎耗时（微秒）和进程 PSS（KiB）。加上 `-e extendedEdits true`，还会在零条和 2,000 条学习记录下测量长拼音、退格、分段选择和撤销。`LatencyTest` 单独测量按键到绘制的耗时，`KeyboardPerformanceTest` 检查键盘连续显示和隐藏 100 次。环境要求和命令见[设备计时与跨屏交接](../../tests/device/performance.md)。

在独立的调试配置中，`AiDeviceTest` 用合成内容检查预览和正文传递。没有 Gemini Nano 的模拟器可加 `-e expectNoNano true`。在支持 AICore 且已解锁的真机上，加 `-e liveNano true` 才会执行前台推理测试。测试用简繁中文覆盖全部六种写作操作，检查原文片段、换行以及扩写和缩写后的长度。测试检查已安装的模型，不会主动下载，只报告状态，不输出提示词或回答。语言质量还需按[设备清单](../../tests/device/checklist.md)单独检查。

## 发布签名

当仓库根目录存在被 `.gitignore` 忽略的 `key.properties` 文件时，`assembleRelease` 会自动使用该正式密钥签名：

```properties
storeFile=/absolute/path/to/kotomo-release.p12
storePassword=…
keyAlias=…
keyPassword=…
```

`storeFile` 路径请使用正斜杠 `/`。若不存在 `key.properties`，Gradle 会保留未签名的 `app-<abi>-release-unsigned.apk` 而绝不回退使用 Debug 调试证书，从而确保正式发布包绝不会混入调试签名。切勿提交密钥库或 `key.properties`。

## 持续集成

`.github/workflows/build.yml` 检查 `main` 推送、拉取请求和手动运行。只有改动全部属于明确允许的 Markdown 文档时才跳过编译，重命名前后的路径都要检查。版本历史、未知路径、无法确定基点以及手动运行都要求完整构建。只有同一拉取请求的旧运行会被取消。

| 作业 | 执行内容 |
|---|---|
| `classify`、`docs` | 读取锁定清单与改动范围，检查文档镜像并测试工作流辅助程序。 |
| `mozc` | 按引擎源码、胶水层、编译器、工具链、补丁及 ABI 校验缓存。不匹配时隔离并重建，主机和 Android 作业只使用同一次运行的产物。 |
| `data` | 用已核验的输入生成中文、英文、Emoji、地区词及跨语言数据，接收方再次核对摘要。 |
| `native`、`host` | 独立启动 Rime 与英文测试。主机作业运行协调层测试，核对应用和原生两条路径的语料。 |
| `android` | 无发布凭据构建两种架构，记录实际执行的测试数、输入与输出摘要、版本、提交、运行编号及尝试次数。归档两份未签名的 R8 APK、映射文件及报告。 |
| `Result` | 拒绝缺少作业、意外跳过、已取消和未执行测试的运行。 |

`.github/workflows/release.yml` 接受位于主分支历史中的带注释版本标签。它检查双语发布说明、版本顺序，以及同一提交最新一次完整主分支推送运行的成功结果。标签提前到达时限时等待，产物过期时可重跑原构建。签名作业只接收已验证的未签名 APK，与仓库脚本隔离。上一版证书、ZIP 对齐、原生库、六份未压缩释义索引和许可文件均须符合要求。草稿仅在元数据和已有文件完全一致时允许续传。公开前复查远端标签，公开后重新下载核验。手动运行只生成双语预览，不签名或发布。`upstream.yml` 只读检查上游变化，设备测试留在本地。

本地运行 `python3 -m unittest discover -s .github/scripts` 和 `python3 .github/scripts/release.py preview`。若要预演真实的两个架构包，请设置 `ANDROID_HOME`，在无本地签名文件的环境执行 `assembleRelease`，然后运行 `python3 .github/scripts/release.py prepare`。当发布方替换 CC-CEDICT 等滚动归档时，请保留已通过核验的 `.deps/` 缓存。

## 测试原则

- 优先编写表驱动测试，保护产品行为契约、二进制编解码边界、隐私隔离规则与易错状态机转换。
- 每次修复缺陷均须补充回归测试，每次修复转换问题均须在转换语料库中补充正例与反例。
- 不编写绑定界面具体文案措辞或内部私有字段的脆弱测试。
- 延迟、内存与设备端 AI 结果必须来自真实硬件运行，并如实注明设备型号、Android 版本与构建类型（`debug` 或开启 R8 的 `release`）。
