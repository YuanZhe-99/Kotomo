# 平台说明

| 平台 | 状态 |
|---|---|
| Android 手机（`arm64-v8a`） | 在 Galaxy Z Fold（Android 17，release 构建）上运行：S1 与 S2 在该机通过；可选设备端翻译（ML Kit）与写作助手（Gemini Nano：校对、重写）已在 Galaxy Z Fold8 上测试可用（2026-12-06）。P1 的设备检查清单尚未逐条记录；只能观察屏幕上显示的内容。 |
| Android 模拟器（`x86_64`） | 开发主机上的 Android 17（API 37.2）Google Play 镜像，16 KB 页：release APK 可安装，Kotomo 可选为键盘，日文模式经 Mozc 转换（2026-11-10）。只用于布局和逻辑；从不作为延迟、内存或设备端 AI 的证据。 |
| Android 平板和折叠屏 | P1 代码已就位（尚未在设备上运行）：窗口尺寸类别、居中的最大宽度、半折叠时按键位于铰链下方、竖向铰链两侧的分离两半与两个空格键（有单元测试）。2026-11-13 在模拟器上用 `wm size`/`wm density`（320 dpi 下 2560×1600 与 1600×2560，420 dpi 下 2208×1840）：字母键分成左右两半（g 与 v 两边都有，与设计一致），底行占满宽度；已查看截图，只有浅色。没有在平板、折叠屏或真实铰链上运行。 |
| 桌面主机（Linux、macOS） | 构建和测试各引擎与应用；开发主机是 x86_64 Linux（Debian 13）。从不作为产品目标平台。 |

## Q12 / 0.3.1 验证结果（2026-12-23）

在 `main` 分支针对 `v0.3.1`（`versionCode` 14；契约第 12 版新增协作式 `Core.cancel()`、`KotomoRimeApi` v3、
`KotomoMozcApi` v3、`KotomoEnglishApi` v3、`KOLX` v2、`KCOL` v1、`LearnedFormat` v2；`librime` `1.19.0`、
CC-CEDICT `2026-12-23T06:21:29Z`、JMdict `3.6.2+20261221203755`）完成 `Q12-U` 至 `Q12-F` 全量验证。主机：
Windows ARM64（OpenJDK 21.0.13.1、Android NDK 30.0.16248370、platform 37.2、Gradle 9.9.4、AGP 9.5.3、
Kotlin 2.5.0）与 WSL2 Debian 13 `aarch64`（`g++ 14.2`、`cmake`、`ninja`）。模拟器：`Pixel_9a_API_36`
（Android 16 / API 36，Google Play Store `arm64-v8a`，WHPX 原生 ARM64 加速，debug 插桩测试与 R8 release
冒烟测试）。

| 检查 | 结果 | 证据 |
|---|---|---|
| 文档镜像（`java tool/CheckDocs.java`） | PASS | `docs: ok` |
| 主机 `core/rime`、`core/english`、`core/mozc` | PASS | `core/rime` 2/2（`librime` 1.19.0 + `KotomoRimeApi` v3）、`core/english` 13/13（`KotomoEnglishApi` v3 含 `suggest`）、`core/mozc` 19/19（Mozc `24.11.oss`，预构建 Android 库未变且 SHA-256 校验通过） |
| 跨语言词库（`KOLX` v2，`CheckSamples`） | PASS | 覆盖率 40/40（100.0%），错误率 0/8（0.0%）；`cross.klx` v2 46,291,867 字节（较 v1 增 +4.36 MiB；16 字节条目，含纯 Mozc `base_cost`、7 类 `CrossPos`、常用度与派生分级及 `kCrossInSentence` 句内比例：拼音 16.2% / 英文 32.8%） |
| 主机 `core/mixed`（`ctest --test-dir build/host/mixed`） | PASS | 11/11 可执行文件，0 失败（0.62 s），覆盖 `T10-Q01`–`T10-Q08`、`T08-Q01`、`T15-Q01`（增量与全量逐字节一致、前缀提议跳过、Stage-1 `kRefine` 零提议复用与中途协作取消） |
| 实引擎 `T15-Q01` 主机基准（`kotomo_mixed_corpus . --bench-q12`） | PASS（仅主机） | 2000 条学习数据（`learn_batch_2000 = 1.09 ms`）、3 条 31–37 字母混合长句：Stage-0 每键 `n=101` p50 `13.90 ms` / p95 `28.74 ms` / max `62.74 ms`；退格 `n=18` p50 `0.16 ms` / p95 `0.38 ms` / max `0.41 ms`；Stage-1 `kRefine` `n=3` p50 `19.89 ms` / max `51.22 ms`；预取消 `kRefine` `0.001 ms`；`incremental_vs_fresh_parity = PASS`（仅主机，不代表真机延迟） |
| 转换语料（`bash tests/conversion/run.sh`） | PASS | `OK (10 tests)`，含实引擎 `SequenceReplayTest`（`T10-L02`、`T10-C01..C04`、`T10-Q07`、`T10-Q08`）。原基线 JVM：312/313（0 回退，`ALL` 首选 64.5%、前三 87.5%、MRR 0.7711，v0.3.0 为 0.7517；`mixed` 首选 56.6%、前三 82.8%、MRR 0.7119，v0.3.0 为 0.6787，翻转 0.0%）。原基线协调层：混合 138/138（0 回退，`mixed` 首选 58.4%、前三 92.0%、MRR 0.7410，翻转 0.0%）。`calibration.tsv`：32/50 → **50/50**（首选 95.2%、前三 100.0%、pool 100.0%、MRR 0.9683、翻转 0.0%、xnoise 0.0%）。冻结 `holdout.tsv`（`a8325068…`，仅汇总、从未调参）：35/50 → **44/50**（首选 58.1% → **86.0%**、前三 83.7% → **95.3%**、pool 83.7% → **97.7%**、Stage-0 命中 42/43、Stage-0→1 翻转 5.6% → **0.0%**、MRR 0.7054 → **0.9109**，`lattice_missing_edge=0`、`beam_pruned=1`、`finish_truncated=0`、`ranked_too_low=5`、`display_reranked=0`、`negative_too_high=0`） |
| Windows Gradle `check assembleDebug assembleRelease` | PASS | 18m46s（`KOTOMO_REQUIRE_RIME_PREBUILT=1`、`KOTOMO_REQUIRE_MOZC=1`、`KOTOMO_REQUIRE_LEXICON=1`）。JVM 单测：369 项（360 通过、0 失败、9 主机专用跳过，57 套件）。`lintDebug` 通过。Release APK 启用 R8；确认 `cross.klx`、`collocations.kcol` 与 `main_en_us.dict` 无压缩存储 |
| 模拟器 `MixedTypingTest`、`Q11RegressionTest`、`FieldTypingTest`、`LatencyTest` | PASS | `Pixel_9a_API_36`（Android 16 `arm64-v8a`，debug）：`MixedTypingTest` 38/38、`Q11RegressionTest` 9/9、`LatencyTest` 4/4（另 Q12-B 阶段 `FieldTypingTest` 41/41）。仅作模拟器观测的 `LatencyTest` 探针（不代表真机延迟）：冷启动 293 ms，PSS 262–286 MB（含同进程插桩），混合候选 `n=184` p50 63 / p95 127 / max 158 ms（引擎 p50 50 / p95 117 ms），中文候选 `n=174` p50 102 / p95 213 ms（引擎 p50 67 / p95 174 ms），日文候选 `n=132` p50 62 / p95 145 ms（引擎 p50 51 / p95 139 ms），英文候选 `n=96` p50 47 / p95 161 ms（引擎 p50 37 / p95 144 ms） |
| 模拟器 R8 release 冒烟测试 | PASS | `app-arm64-v8a-release-unsigned.apk`（在临时目录用 SDK debug 密钥签名）安装到 `Pixel_9a_API_36`：主入口正常启动，`KotomoService` 启用并绑定（`mInputShown=true`），logcat 中 0 条崩溃/JNI/R8 错误 |
| 可选本地量化重排小模型 ADR 评估（`PLAN.md` §9.12 第 6 项） | 暂缓（未触发） | 未触碰的冻结留出集经校准线性排序（`calibration.h`，44 字节）+ `KOLX` v2 + 原生 N-best 已达首选 86.0%、前三 95.3%、pool 97.7%、MRR 0.9109、Stage-0→1 翻转 0.0%；暂无需引入本地神经重排小模型，避免无明确收益的 APK 体积与推理耗时增量 |
| 真机项（p95 ≤ 50 ms、Stage-1 耗时、PSS、签名 R8、Gemini Nano、语音、手写笔、G0–G5） | NOT_RUN | 需真机验证；主机与模拟器数字从不代替真机延迟或内存结论 |

`0.3.1`（`versionCode` 14）构建的 APK 大小与 SHA-256（debug 与未签名 release；CI 在 `v*` 标签上签名发布 release APK；未签名 release APK 较 `v0.3.0` 增 +4.41 MiB，其中 `KOLX` v2 `cross.klx` 占 +4.36 MiB，校准表与代码增量低于 60 KB）：
- `app-arm64-v8a-debug.apk`（125,209,881 字节）：`4b9f1015deb706897c58b1fb00a552d69084155573c633b4fe8d3ccbe50e6faa`
- `app-x86_64-debug.apk`（126,420,097 字节）：`3cf0518935d3b8f87251648b9ffefcda5582738a54cce772684fb9a414bb5e8a`
- `app-arm64-v8a-release-unsigned.apk`（104,675,444 字节）：`7b565a6270a3c67aff35e1f98a1074efe27fb68e26d7eedeafff484fcdea08a5`
- `app-x86_64-release-unsigned.apk`（105,630,584 字节）：`335aab5be810b67d9336f0c6e5762dc3227a79c09683ad9c584d5d4da316d218`

## Q11 / 0.3.0 验证结果（2026-12-17）

在 `main` 分支针对 `v0.3.0`（`versionCode` 13；契约第 12 版、英文 API 第 2 版、`LearnedFormat` v2、`KCOL` v1）
完成验证。主机：Windows ARM64（OpenJDK 21.0.13.1、Android NDK 30.0.16248370、platform 37.2、Gradle 9.9.4、
AGP 9.5.3、Kotlin 2.5.0）与 WSL2 Debian 13 `aarch64`（`g++ 14.2`、`cmake`、`ninja`）。模拟器：
`Pixel_9a_API_36`（Android 16 / API 36，Google Play Store `arm64-v8a`，WHPX 原生 ARM64 加速，debug 插桩测试与
R8 release 冒烟测试，`hw.keyboard=no`，`-no-audio`）。

| 检查 | 结果 | 证据 |
|---|---|---|
| 文档镜像（`java tool/CheckDocs.java`） | PASS | `docs: ok` |
| 主机 `core/rime`（`ctest --test-dir build/host/rime`） | PASS | 2/2 可执行文件（`kotomo_rime_test`、`kotomo_utf_test`，18.76 s） |
| 主机 `core/english`（`sh core/english/tests/run-host.sh`） | PASS | 13/13 项检查（API v2 含 `bigram`；主机耗时打字 3.875 ms、预测 0.008 ms） |
| 主机 `core/mozc`（`//kotomo:kotomo_mozc_test`） | PASS | 19/19 项测试通过（`--nocache_test_results`，Mozc 数据版本 `24.11.oss`）；`build/mozc-prebuilt` Android 预编译库与 `build-lock.json` SHA-256 一致 |
| 跨语言词库（`java lexicon/CheckSamples.java`） | PASS | 基于 CC-CEDICT `2026-12-17T05:49:14Z` 覆盖率 40/40（100.0%），错误率 0/8（0.0%）；`cross.klx` 1,141,501 条 / 41,722,282 字节；`collocations.kcol` 115,403 前缀 / 437,466 条 / 5,850,362 字节 |
| 主机 `core/mixed`（`ctest --test-dir build/host/mixed`） | PASS | 11/11 可执行文件，293 项 `PASS`，0 失败（0.52 s）。`T15-L01` 主机基准：`n=0` 批量 1 µs / 单键 13 µs，`n=200` 批量 36 µs / 单键 11 µs，`n=2000` 批量 647 µs / 单键 21 µs（仅主机） |
| 转换语料（`bash tests/conversion/run.sh`） | PASS | `OK (10 tests)`。JVM 路径：312/313（0 跳过、0 回退、0 名次退步、1 已知失败 `T11-009`；`ALL` n=248 首选 62.5%、前三 85.9%、MRR 0.7517、Stage-0 命中 242/248、翻转 0）。协调层路径：混合 138/138、单语 74/89（86 行按原因跳过）、0 回退、0 名次退步、中位耗时 4.4 ms（仅主机）。实引擎 `T10-L02` 三次选词+重启召回：`yu→语` 缺席/18 → #1/#1，`shi→逝` 缺席/45 → #1/#1。实引擎 `T10-C01..C04` 与留出集：`plant+shu` 7→1（混合）与 3→1（中文）、`drink+shui` 2→1、`en+ai` 3→1、`ja+ai` 4→1、`read+shu` 1→1、`eat+fan` 1→1、`zh+ai` 1→1、`新聞+kisha` 1→1 |
| Windows Gradle `check assembleDebug assembleRelease assembleDebugAndroidTest` | PASS | 16m26s（`KOTOMO_REQUIRE_RIME_PREBUILT=1`、`KOTOMO_REQUIRE_MOZC=1`、`KOTOMO_REQUIRE_LEXICON=1`）。JVM 单测：365 项（356 通过、0 失败、9 主机专用跳过，57 套件）。`lintDebug` 通过。Release APK 启用 R8 与资源压缩（无 `key.properties` 故未签名）；确认 `collocations.kcol`、`cross.klx`、`main_en_us.dict` 无压缩存储 |
| 模拟器 `Q11RegressionTest`（新增永久套件） | PASS | 9/9（首次冷启动 8/9 + 预热后 `perAppNoLearningIgnoresPinAndRecordsNothing` 1/1，9.1 s），覆盖 `T12-C02..C04`、`T09-P01/P03/P05`、`T19-L03/L04/S02`、`T10-C01/N01` |
| 模拟器核心与相邻套件 | PASS | `MixedTypingTest` 38/38、`FieldTypingTest` 41/41（40/41 + 冷启动 `noLearningFieldStillConvertsPinyin` 1/1，6.8 s）、`ClipboardAppTest` 5/5、`CandidateBarTest` 4/4、`LayoutsTest` 4/4、`InlineAutofillTest` 4/4、`BackupRestoreTest` 1/1、`SyncDeviceTest` 1/1、`HandwritingTest#passwordFieldKeepsTheKeys` 1/1、`StylusTest#passwordFieldTakesNoWriting` 1/1 |
| 模拟器 `HardKeyboardTest` | FAIL（环境） | 5/7 通过；`pinyinFromPhysicalKeys` 与 `pinyinFromPhysicalKeysWithNineKeyChosen` 失败，因为 `Pixel_9a_API_36` 配置为 `hw.keyboard=no`（无论 `show_ime_with_hard_keyboard=0` 屏幕键盘始终显示） |
| 模拟器 `VoiceTest` | FAIL（环境） | 1/2 通过（`offInSensitiveFields` PASS）；`asksForTheMicrophoneThenListens` 打开了面板但未出现 `voice_allow`，因 `-no-audio` 镜像缺少端侧语音模型，`VoicePanel` 显示 `voice_unsupported` |
| 模拟器截图、R8 release 冒烟与 logcat | PASS | 已目视核对有数据的 `LearnedPage`（及 `Privacy`）在 `en-US` 深浅色、`zh-CN` 浅色、`zh-TW` 深色与 `ja-JP` 浅色 `2.0x` 字号下的截图（无截断重叠）。另将 R8 混淆版 `0.3.0` `arm64-v8a` release APK（在临时目录以 SDK debug 密钥签名）安装至 `Pixel_9a_API_36`：关于页显示 `Version 0.3.0`、开源许可证页显示 `librime · 1.18.0`、数据来源页显示 `CC-CEDICT · 2026-12-17`、隐私页正常打开，混合模式输入 `chidai ni kai ni ikou` 正常转换上屏 `池袋に買いに行こう`，logcat 中 0 条崩溃/JNI/R8 异常、0 条敏感文本泄漏 |
| 真机项（延迟 p95 ≤ 50 ms、PSS、签名 R8、Gemini Nano、语音、手写笔、WebDAV） | NOT_RUN | 需真机验证；模拟器仅覆盖行为与布局 |

`0.3.0`（`versionCode` 13）构建的 APK SHA-256（debug 与未签名 release；CI 在 `v*` 标签上签名发布 release APK）：
- `app-arm64-v8a-debug.apk`（120,467,727 字节）：`85b189ece4a79f24d176ab12a05498798c47f0b0245059eda61872b3828842c6`
- `app-x86_64-debug.apk`（121,675,355 字节）：`05b09331ce01a6f02bda31bf29fdc6a8f60603f1b29ec9e3fcce9379a5a4c586`
- `app-arm64-v8a-release-unsigned.apk`（100,046,590 字节）：`d23c2388d63d6858cdf70bb5201168797c650a1f65d0e02452b5c45d33ca95db`
- `app-x86_64-release-unsigned.apk`（101,002,190 字节）：`fae91be3e4b6d4bf9acd8f89a5b0db08364c5b537cd57b264cbf554c8218ec8f`

## Q11 基线排查（2026-12-12）

排查基于 `main` 的 `4ebc5c8` 和本地已有的 0.2.2 debug APK（`versionCode` 12，`arm64-v8a`，
SHA-256 `633932765945db2392af0fdb36fc9721a7adb91df54c16b3cd6179050e59f69c`）。在全新的 Android 16
模拟器（API 36）上通过 `adb shell am instrument` 和 `AndroidJUnitRunner` 验证该 APK。额外检查使用临时插桩和
合成数据。下表记录 0.2.2 的实际表现。拟议修复与回归用例见 [PLAN §9.11](../../PLAN.md#911-前文与个人选词)。

| 检查 | 结果 | 证据 |
|---|---|---|
| Windows，JDK 21，`gradlew.bat --offline :app:testDebugUnitTest` | FAIL | 333 项通过，8 项主机专用测试跳过，1 项失败。单跑 `SettingsRawTest` 也在恢复断言前的文件替换步骤失败（见[开发说明](development.md)）。 |
| Debian arm64，`g++ -std=c++20`，`core/mixed/tests` | PASS | 使用模拟引擎的 11 个测试程序共 257 项检查通过。另做的会话实验发现学习前缀、纠错、跨阶段选择、英文空格和撤销问题。 |
| 已有模拟器对照 | PASS | 4/4，覆盖 `BackupRestoreTest`、编辑器禁学标志与混合模式手动排序、保持面板打开选择前缀、打字时收起快捷粘贴。 |
| 新增模拟器对照 | PASS | 5 个不同场景。编辑器禁学标志阻止记录。全局无痕忽略固定词，学习记录未变。未固定时输入标点、两个 Emoji 开关都关闭时从日文面板选词、带未知键的设置导入导出均正常。 |
| 输入框隔离（T12-C02 至 C04） | FAIL | 4 个场景。按 App 禁学仍记录选词、使用已有固定词。开启退格恢复后，在尾文相同的新禁学框按退格会恢复上一框的组合。换到禁学框后已有的快捷粘贴条仍可见。 |
| 候选选择（T09-P01、P03、P05） | FAIL | 3 个场景。固定前缀后输入标点丢失余串。日文 Emoji 关、混合 Emoji 开时，点日文展开面板第 4 个词插入了 Emoji。九宫格组合切换到英文后输入消失。 |
| 恢复与清除（T19-L03、L04、S02） | FAIL | 3 个场景。撤销返回成功但保留了导入的读法。恢复加密学习数据并清除后，内部撤销 ZIP 里仍能读到测试记录。导入只有一条无效整数项的设置时报告成功，原无痕键消失。 |
| 完整转换语料、真机、延迟、内存、release 与 G0–G5 | NOT_RUN | 模拟器检查只覆盖行为。本次未判定发布或关卡。 |

## 仓库

2026-11-10 在开发主机 x86_64 Linux（Debian 13，JDK 21.0.13）上从全新克隆验证：

| 检查 | 结果 |
|---|---|
| 文档镜像与链接 | `java tool/CheckDocs.java` 通过 |
| 持续集成（GitHub Actions，`ubuntu-latest`） | 2026-11-14，在公开仓库上。推送触发的运行 43624781026（`4e60561`）与 43625197769（`4976fc5`）中，`docs`、`data`、`mozc`、`host` 与 `android` 都通过：整套语料 0 回退（Mixed 模式的条目经协调层 115 条全部通过）；两个 ABI 的签名 release APK 的证书 SHA-256 以 `1c8ca98a842d2d8a` 开头。不用缓存构建的 Mozc（运行 43616004099，约 22 分钟）与 `build-lock.json` 的哈希逐字节一致。手动运行 43631169675（`96d7f53`）的 `instrumented` 作业约 40 分钟（模拟器：Android 17，API 37.2 Google Play 镜像，x86_64，16 KB 页，SwiftShader 渲染，debug 构建）：107 项中 101 项通过，1 项跳过（没有设备上的语音识别），5 项失败。五项都在 `MixedTypingTest` 中，用的是长句 `chidai ni kai ni ikou`。`wholeSentenceAcrossLanguages` 上屏的是 `痴呆nいk爱nいi口`。`aLongSentenceGetsItsLaterStage`、`onePieceChangesAndTheRestStays`、`restoresTheInputAndCommitsUpToAPiece` 与 `theLastPieceReturnsToTheKeys` 在 3 秒内找不到整句或其中的片段。同一次运行的主机语料把 池袋に買いに行こう 排在第一（T07-001），这些测试此前在开发主机的模拟器上通过。原因没有确认：可能是后一阶段在较慢的运行机上来得晚，也可能根本没有来。这次运行之后 `instrumented` 作业已删除（用户 2026-11-14 的决定）：插桩测试只在开发主机的模拟器上运行。`v0.1.0` 标签触发的运行 43638671332（`ae169f7`）所有作业通过，`release` 作业把 `Kotomo-v0.1.0-arm64-v8a.apk` 与 `Kotomo-v0.1.0-x86_64.apk` 发布到 GitHub Release；下载回来的两个 APK 带同一张证书。它们没有在任何设备上安装过。CI 从不在真机上运行。 |
| 单元测试（布局与命中判定、延迟百分位、输入框、姿态、Emoji 索引；设置格式、主题文件与键盘记忆；清除学习数据；模糊音；词库；剪贴板：记录规则、加密文件、过期、被拒绝的剪贴、验证码、快捷输入；AI 交接） | 2026-11-11（Q3 合并后）运行 `./gradlew check`（debug）：157 个测试，0 个失败，4 个跳过（只在主机上运行：需要 `tests/conversion/run.sh` 构建的主机版引擎） |
| Lint | 2026-11-10 运行 `./gradlew check`：没有错误 |
| 转换语料（T01–T08） | 2026-11-11，Q3 合并后重新运行 `scripts/prebuild-rime.sh`（预编译数据必须跟随 `core/rime/data/`，否则 T08 全部失败）：97 行中 75 行通过，0 回退；当时 T08 模糊音 28/29（T08-N21 是 librime 连带应用共享 l 的两条规则）。2026-11-11（Q8 的 D 项）修正不连带并重跑 `scripts/prebuild-rime.sh` 后：100 行中 79 行通过，0 回退，T08 32/32（T08-N21、T08-N22 已修正）；`FuzzyRimeTest` 3/3。此前 2026-11-10 运行 `tests/conversion/run.sh`（x86_64 Linux，主机版引擎）：68 行中 47 行通过。T01 中文 19/19，T02 英文 10/10，T03 日文 14/15（T03-001 为私羽日本人，即助词は打成 wa）；T04–T07 混合 4/24，因为协调层完成之前混合模式等同中文模式。这次运行是 `tests/conversion/baseline.tsv` 中的基线。 |
| 插桩测试（T12、T13、PLAN §2.3、§8.6、§8.8、§8.10） | 2026-11-11 运行 `./gradlew connectedDebugAndroidTest`（模拟器，Android 17，x86_64，16 KB 页，debug）：`FieldTypingTest` 11/11；2026-11-11 Q3 合并后全部 15 项通过，其中 `FuzzySettingsTest` 2/2（打开 z/zh：规则文件在部署进程中部署，`zongguo` 得到中国；全部关闭：回到预编译数据，`zongguo` 不再得到中国；换入后的第一次输入仍可能落在旧的构建上，所以测试最多尝试三次）与 `DictionaryKeyboardTest` 2/2（添加的词能输入；关闭的词不再出现）。在 Kotomo 的键上输入 `nihao` 加空格，普通输入框与带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 的输入框都得到你好；密码框按原样收到 `nihao`；日文模式下（为该 App 固定）`nihon` 加空格得到日本，回车保留にほん；在中文中输入 `nihon` 后切换到日文，回车提交にほん；在日文中输入 `nihao` 后切换到中文，空格得到你好；Emoji 面板的搜索把 `cat` 输入它自己的查询词（输入框保持为空），回车发送第一个结果；键盘运行中清除学习数据后，`nihao` 仍得到你好；按为模拟器的屏幕与方向记住的宽度靠右单手时，q 键离左边超过屏幕的四分之一，恢复全宽后回到边缘。`japaneseSegmentPanelShortensLengthensAndCommits`（T03，同日单独运行）：`watashihanihonjin`，点展开箭头，缩短把私は分成私 + は，延长把它们合回，为私选择渡し后は与日本人不变，回车提交渡しは日本人 |
| 设置页截图（Q3，模拟器，2026-11-11） | 中文页的 11 个模糊音开关，亮色与暗色；词库页：导入一个 10 行的 TSV（预览"要添加 10 个词"、添加、列表）与"编辑词语"对话框，亮色与暗色；日文界面最大字号（2.0）与简体中文抽查。发现：界面重建时（切换暗色、旋转）导入预览与打开的对话框会丢失，需要重新选择文件（随 Q6 修正：2026-11-11 选取一个 2 行 TSV 后的预览"要添加 2 个词"在切换暗色、旋转到横屏再转回后仍在，下载说明在切换暗色后仍在）；英文界面下简体/繁体/台湾/香港的选项在单词中间断行（随 Q2 修正：四个选项时用较小的标签） |
| 词库下载（Q6，T17-download） | 2026-11-11，模拟器（Android 17，x86_64，debug），真实网络：`DictionaryDownloadTest` 2/2。`zh-thuocl-it` 从 `raw.githubusercontent.com` 下载、转换并安装用时 3.2 秒（11,565 词）；词库包中键盘之前打不出的长词（30 个抽样中的 4 个）安装后 4 个都能打出（在不学习的输入框中）。提供的最大词库包 `zh-thuocl-places`：43,340 词用时 4.2 秒，192 MB 的堆只用了 16 MB，安装后 2.2 秒键盘重新能打字。测量后不提供：rime-ice `base` 在堆的限制内 38–44 秒转换出 543,423 词（PSS 232 MB），但 librime 载入词表期间键盘 25 秒后才重新能打字。途中发现：测试时打出的词会被 librime 学习，之后可能排在词库包的词前面，所以测试在不学习的输入框中打字。主机（`KOTOMO_PACKS=1`，锁定的文件）：每个提供的来源都能转换，读回时 0 行被拒；THUOCL IT 抽样的长词中安装前不在首位的 24 个，安装后 22 个在首位 |
| 剪贴板（Q6，CLIP-19 至 CLIP-27） | 2026-11-13：模拟器（Android 17，x86_64，debug）`ClipboardAppTest` 2/2，含 CLIP-27（复制的短信文字里的验证码出现在快捷输入条上并可输入；标记为敏感的同一段文字什么都不提供）。2026-11-11：单元测试（重启后仍记得拒绝、被排除的应用、键盘不被使用时的过期、残留的临时文件、编辑、批量删除、快捷短语、历史页的搜索与分类）通过；模拟器（Android 17，x86_64，debug）`ClipboardAppTest` 1/1（在被排除的应用中打字时复制：不保留；移除后：保留）。截图：历史页（亮色）及其编辑对话框在切换到暗色后仍在；键盘的剪贴板面板（暗色）显示"此应用不保留"，点了之后显示"在这个应用中打字时不保留。"与"此应用保留" |
| 密码保护（Q6，T17-protect） | 2026-11-11：`ProtectionTest` 5/5（主机）；模拟器（Android 17，x86_64，debug）`DictionaryKeyboardTest` 3/3，含 `lockedWordsAreNotTypedUntilUnlocked`（受保护且已解锁：能打出；立即锁定：打不出；再次解锁：又能打出；模拟器上 600,000 轮 PBKDF2）。截图：带警告的保护对话框，切换到暗色后仍在 |
| 工具栏（Q8，PLAN §10.10，T14-toolbar） | 2026-11-11：`SettingsStoreTest` 的 T14-toolbar-1 与 -2（主机：顺序与隐藏的工具在重新打开后保留，不认识的名称保留，新工具按默认位置放置）；模拟器（Android 17，x86_64，debug）`FieldTypingTest.toolbarEditPanelSelectsCutsAndPastes` 1/1（隐藏的工具在“更多”里，工具栏上的不在；编辑面板用 Shift+方向键选择、剪切与粘贴）。按 App 的设置（T12-app、T13-app）：`MemoryFormatTest.appSettingsRoundTrip`（主机）；模拟器 `FieldTypingTest.codeInThisAppKeepsPunctuationPlain` 1/1（打开按代码输入：智能标点开着也输出直的 `("`；关闭：`(“”)`）。"在此 App 中不学习"复用无痕模式的路径，模拟器上没有单独的测试。内联自动填充（T14-autofill）：模拟器 `InlineAutofillTest` 2/2，使用 debug 构建中的假自动填充服务（工具栏上的胶囊点一下即填入；开关关闭时不请求）；2026-11-13（A5）：加上 `toolbarStaysReachable` 共 3/3（建议条的按钮显示工具栏，工具栏的钥匙键调回建议）；没有用真正的密码管理器试过。未在真机运行。`8554a32` 上的整套 `connectedDebugAndroidTest`：26/26 |
| 布局（Q8，PLAN §10.9，T14-flick、T14-float、T14-keys） | 2026-11-11：`LayoutTest`（数字行、功能键换边、空格宽度、自定义长按符号）、`FlickTest` 2/2、`SettingsStoreTest` T14-keys-3（主机）；模拟器（Android 17，x86_64，debug）`LayoutsTest` 3/3（Flick 经 Mozc 的组合打出 がち；悬浮键盘变窄并随拖动条上移，不悬浮时没有拖动条；数字行只在打开时出现）。悬浮键盘的触摸区域与其后面的 App 仍可操作没有测试覆盖。未在真机运行 |
| 中文九宫格与布局截图（Q8，PLAN §10.9，T14-nine） | 2026-11-13：主机 librime 上的语料 T01-030 至 T01-033 与 T01-N30（64426 → 你好 排第一，94664486 → 中国，96'744 → 我是，2345464 → 北京；字母键盘上数字不是拼音），0 回退；主机 `FlickTest.nineKeyTypesDigitsForLetters`；模拟器（Android 17，x86_64，debug）`LayoutsTest` 4/4，含 `nineKeyTypesPinyin`（MNO GHI GHI ABC MNO 加空格输入 你好；关闭后回到字母）。截图已目视核对：九宫格与 Flick 的亮、暗两种，两者在字号 2.0 下（按键文字现在给角标留出位置），以及中文页的九宫格开关在简体中文、繁体中文、日文下。未在真机上运行 |
| 撤销与重做（Q8，PLAN §10.8，T14-undo） | 2026-11-12：模拟器（Android 17，x86_64，debug）`FieldTypingTest.toolbarEditPanelSelectsCutsAndPastes` 1/1，含编辑面板中的撤销与重做（撤销收回一次粘贴，重做再放回）。它们使用输入框自己的历史；没有历史的输入框会忽略。未在真机上运行 |
| 成语补全（Q8，PLAN §10.8，T10-idioms） | 2026-11-12：`IdiomsTest`（主机：提交的两三个字是成语开头时按权重给出后面的字；不是任何成语开头的词、单个字与不是成语的词条不给出）。需要下载的成语词库；没有模拟器测试为此下载它，所以未在键盘上检查。未在真机上运行 |
| 快捷输入与笔画查字（Q8，PLAN §10.4、§10.8，T13-quick、T13-strokes） | 2026-11-12：`QuickInputTest`（主机：中文数字、金额大写、日期、时间、Unicode、算式、用户的替换，以及不应转换的输入）；模拟器（Android 17，x86_64，debug）`FieldTypingTest.quickInputTypesTheDate` 与 `strokeLookupTypesACharacter` 各 1/1（`vrq` 加空格输入今天的日期，关掉开关后不会；`uhs` 输入 十）。语料 T01-020、T01-N20。编译后的笔画数据现在随应用分发：x86_64 debug APK 增大约 9.4 MB，用户 2026-11-13 已接受。2026-11-14（反馈 C1）：真机上 `v` 加数字没有反应，因为字母布局上数字来自长按或符号页，而这两种方式都会结束查询；模拟器上 `FieldTypingTest.quickInputTakesDigitsFromTheSymbolPageAndLongPress` 1/1（两种方式打出的 `v1234` → 一千二百三十四，`v1+2*3` → 7）。未在真机上运行 |
| 双拼（Q8，PLAN §10.4，T08-double） | 2026-11-12：`FuzzyTest`（主机：单开一种方案也写出规则文件，模糊音规则在方案规则之前，只有微软与搜狗使用分号）与主机 librime 上的语料 T01-021 至 T01-024 与 T01-N21，每种方案一行。没有模拟器测试：这个开关像模糊音规则一样部署 librime 的构建（`FuzzySettingsTest` 覆盖这条路径）。未在真机上运行 |
| Emoji 面板的扩展（Q8，PLAN §10.6，T14-emoji-panel） | 2026-11-13：`EmojiExtrasTest` 4/4（主机：收藏的切换与 64 个上限、组合、映射的读写往返、映射的 Emoji 排在候选最前，以及反例）；模拟器（Android 17，x86_64，debug）`FieldTypingTest.emojiPanelFavoritesAndKaomoji` 1/1（设置中的收藏从“收藏”发送，长按卡片取消收藏，从“颜文字”发送一个颜文字）。候选栏中的映射与设置中的 Emoji 页未在模拟器上检查。未在真机上运行 |
| PC 布局截图与最大字号（Q8，PLAN §10.11，T20） | 2026-11-13，模拟器（Android 17，x86_64，1080×2400，debug）：应用语言为简体中文、繁体中文、日文时（按应用设置的语言）的 PC 字母页与 Fn 页，以及日文、字号 2.0 时的这两页，均已目视核对。在 2.0 下发现并修复：按键文字超出按键（Esc、Tab、Ctrl、Win、Alt），角标压到字母上，现在文字缩小到放得进按键、角标高度按按键高度封顶；“更多”面板的工具名称被截断，现在会缩小；设置首页的设置步骤把文字挤成一列，现在按钮换到文字下方。字号 1.0 下没有变化。键盘自己的文字跟随系统语言，本次为英文，所以只看到了设置与键名的翻译。未在真机上运行 |
| 日文变形与词性（Q8，PLAN §10.1、§10.2，T16） | 2026-11-21（第二阶段）：主机 `kotomo_mozc_test` 19/19（含 `DescribesConjugatedVerbs`、`DescribesNothingForPinyin` 与 `ConjugatedPinnedVerbPreservesGrammar`——多语素活用谓词在 `LookupPosIds` / `PinnedConvert` 下保留动词词性）；`InflectionTest` 10/10（五段各行、通用 `五段動詞` 行推导、Mozc 词典预变形 `未然ウ接続` 条目如 `行こう`/`飲もう`/`食べよう`/`来よう`/`しよう`、行く、問う、ラ行特殊、ある、一段、くれる、来る、する、サ変名词、形容词与形容动词、いい、四档礼貌体裁 `PLAIN`/`POLITE`/`HONORIFIC`/`HUMBLE`、换词敬语表、保留前文助词与成分的 `extractTarget` 整句谓词抽取、半角片假名、反例）；模拟器（`Medium_Phone_API_37.0`，Android 17，x86_64，debug）`FieldTypingTest` 33/33（含 `japaneseFormsReplaceTheComposition` 与 `japaneseFormsSwitchRegistersAndWholeSentence`）与 `MixedTypingTest` 35/35（含 `segmentStripAndGroupedPanelLockKatakana` 与 `mixedFormsWholeSentenceAndSegmentLock`，覆盖 `SegmentStrip` 右侧固定“变形”胶囊切换整句 `池袋に買いに参ります` 与 `SegmentPanel` “变形”按片段锁定 `行きます`）；深浅色、中简/中繁/英/日四语、`1.0x` 三列与 `1.5x` 两列字体缩放下的日文/混合、单词/整句截图已目视核对。未在真机上运行 |
| 地区用词参与排序（Q8，PLAN §10.3，T11） | 2026-11-13：主机 `RegionalTest` 3/3；主机 librime 上台湾、香港字形的语料 T11-001 至 T11-011 与 T11-N01：12 行中 11 行通过，按台湾用词自己的拼音输入时它排在最前（`huashu` 的 滑鼠 由第 6 位升到第 1，`zixun` 的 資訊 由第 2 位升到第 1），`nihao` 仍以 你好 为首，简体从不出现 軟體；缺口是香港字形下 `dishi` 的 的士（第 5 位），OpenCC 的 HKPhrases 没有收录它。未在模拟器或真机上核对 |
| 外接物理键盘（Q10，PLAN §12，T21） | 2026-11-13：`HardKeysTest` 6/6（主机：字母在中文、日文、混合模式中进入组合；数字键选候选；空格、回车、退格与 Esc 只作用于组合；Shift+空格切换模式；Ctrl/Alt/Meta 组合键、英文与 PC 模式、直接输入的输入框一律放行）；模拟器（Android 17，x86_64，debug）`HardKeyboardTest` 7/7：按键事件经输入系统注入，并关闭「连接实体键盘时显示屏幕键盘」：`nihao` + 空格 → 你好，此时只显示候选栏；`nihao` + 1 → 你好，Esc 丢弃 `shi`；`sakura` + 回车 → さくら；英文模式与密码框原样收到字母；Shift+空格换到下一个模式；选了中文九宫格时 `nihao` + 空格仍得到你好（屏幕键盘隐藏期间 librime 留在字母方案；修复前 `nihao` 原样输入）。没有在真机上用真实的蓝牙或 USB 键盘运行。 |
| 手写（Q10，PLAN §12，T22） | 2026-11-13：`InkLangTest` 2/2（主机：日文模式用日文模型，其他模式用用户字形对应的中文模型）；模拟器（Android 17，x86_64，debug，真实网络）`HandwritingTest` 2/2：面板停在说明处直到点按"下载"，ML Kit 下载中国大陆的中文模型，在书写区域划出的一笔（手指滑动，不是手写笔）被识别为「一」并提交；密码框不打开面板。ML Kit 在一个进程中的第一次调用会登记所有模型组，在模拟器上约 60 秒后说明才出现。手写笔在任意输入框书写：模拟器 `StylusTest` 2/2，打开系统的“在输入框中书写”设置，以模拟器的手写笔注入一笔（`input stylus swipe`）：在文本输入框上 Kotomo 接管书写会话，停笔后提交「一」；密码框什么也收不到。没有在真机上或用真实手写笔运行；单笔以外的识别质量没有评估。 |
| 语音输入（Q10，PLAN §12，T23） | 2026-11-13：`VoiceLangTest` 2/2（主机：按模式选语言、中文按用户字形、读取识别器的已安装/下载中/支持列表）；模拟器（Android 17，x86_64，debug，`-no-audio`）`VoiceTest`：密码框与带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 的输入框不打开面板（通过）；收听一项跳过：此镜像上 `isOnDeviceRecognitionAvailable` 为假（有 `com.google.android.as` 与 Google TTS 的识别服务，但没有默认的设备端识别器），面板显示语音输入不可用、Kotomo 从不把语音发送到在线服务（已查看浅色截图）。请求麦克风、下载模型与识别为 NOT_RUN：需要有设备端识别与麦克风的真机。 |
| Release 构建 | 2026-11-13，`b326752`，release APK arm64-v8a 73.7 MB，各部分（APK 内压缩后）：`cross.klx` 41.6 MB（跨语言词库，不压缩存放）、`mozc.data` 13.2 MB、librime 的编译数据 10.5 MB（其中笔画数据压缩后 4.1 MB，解压 9.6 MB）、英文词典 2.5 MB、dex 2.0 MB、`libkotomo_mozc.so` 1.2 MB、`libkotomo_rime.so` 1.1 MB、资源 0.8 MB，其余都不到 1 MB；与 2026-11-11 相比的增长主要来自 `cross.klx`。2026-11-11，`f5e532f`，`KOTOMO_REQUIRE_MOZC=1 KOTOMO_REQUIRE_RIME_PREBUILT=1 ./gradlew assembleRelease`：启用 R8，以 release 密钥签名（APK 签名方案 v2，一个签名者，`apksigner` 验证通过）；arm64-v8a 27.6 MB（SHA-256 `460dd93c01244a9be28cd02c2e760fa3898911880d9287128158ea1d5cce4d4c`），x86_64 27.7 MB（`df787261b8563b2ff8873cc2b459d0a143d215800be68fbdf054c2f3bfdf5e7e`）。在模拟器（Android 17）上冒烟测试 x86_64 APK：安装、选为键盘，混合模式下 `nihao` 加空格 → 你好，用语言选择切换到日文后 `nihon` 加空格 → 日本（R8 之后 librime 与 Mozc 经 JNI 正常）。G1 清单用 arm64 APK。此前（2026-11-10）：arm64-v8a 27.4 MB，x86_64 27.5 MB |
| 经协调层的混合模式（Q7） | 2026-11-11 在开发主机上：`libkotomo_core.so` 为 arm64-v8a 与 x86_64 构建成功（约 130 KB，按 16 KB 对齐，导出 4 个符号、全部是 JNI；其它三个库仍只导出 JNI）；`core/mixed` 单元测试 10 个可执行文件全部通过；转换语料走应用路线，混合模式的行在加载了四个主机库的 JVM 中经 `Core` 逐键输入：97 行中 94 行通过（此前 75 行），0 回退，当时混合 23/24（没有数据来源的 T04-002 已于 2026-11-11 由用户决定暂时删除）；JVM 单元测试 163 项、0 失败；`KOTOMO_REQUIRE_MOZC=1 KOTOMO_REQUIRE_RIME_PREBUILT=1 KOTOMO_REQUIRE_LEXICON=1 ./gradlew check assembleDebug assembleRelease assembleDebugAndroidTest` 通过，lint 0 错误；release 的 dex 中 R8 保留了 `Core`、`Rime`、`Mozc` 与 `EnglishJni` 及其 native 方法名。编译后的词库为 41.6 MB、不压缩存放，未签名的 release APK 因此从 27.6 MB 增至 69.3 MB（arm64-v8a）；用户已于 2026-11-11 追认。**模拟器（Android 17，x86_64，16 KB 页，debug，2026-11-11）**：`./gradlew connectedDebugAndroidTest` 31 项全部通过（下述修正之后的最近一次全量运行）。`MixedTypingTest` 10/10：协调层在随应用分发的各库的函数表之上打开，从 APK 中映射词库，T07-001（`chidai ni kai ni ikou` → 池袋に買いに行こう）需要 librime 的拼写表、词库、Mozc 的罗马字表与带固定片段的 Mozc 转换器，全部跨库调用（ADR-008 在模拟器上成立）；空格只分隔，`mixed.space` = `commit_first` 时提交，关闭拼音 → 日文的开关后不再得到该转换，无学习标记的输入框照常转换，密码框直接输入，连续两次提交保持顺序。`FieldTypingTest` 11/11，`DictionaryKeyboardTest` 2/2，`FuzzySettingsTest` 3/3。`allOffReturnsToThePrebuiltData` 曾在全新安装时失败（规则全部关闭后 `zongguo` 仍得到 中国）：一次部署结束时，键盘在引擎线程把新构建换入之前就拿文件与规则比较，于是把同样的规则又部署了一次，而第二份构建在开关关闭之后被换入。现在比较在换入之后进行，为当前规则之外的规则编译的暂存构建会被丢弃（`aBuildStagedForOtherRulesIsDiscarded`）；该测试从清空的应用数据起连续三次通过。R8 的 release 构建（仅为这次核对用 debug 密钥签名）经它的键输入同一句话得到同样的结果，不停顿地输入 `nihao` `,` `zailiucard` 回车时各次提交顺序正确。**B 项（2026-11-11，契约第 3 版）**：跨语言日文候选旁的读音，以及日文模式经协调层取得的跨语言候选；语料走应用路线 123 行中 121 行通过（经协调层的混合 41/42；`change` 的英文原词排在第 6，属代价校准的差距），0 回退；模拟器 `connectedDebugAndroidTest` 35/35，`MixedTypingTest` 12/12（日文模式：`dongjing` 提交 東京，关闭 `japanese.cross.pinyin_to_kanji` 后不再如此）。**局部修改（2026-11-12，契约第 4 版）**：在片段面板里更换单个片段、提交到某个片段为止、恢复输入串，整句提交后退格撤销；`core/mixed` 单元测试 10 个可执行文件全部通过（`T09-…`），语料不变（121/123，混合 41/42，0 回退），模拟器 `connectedDebugAndroidTest` 37/37，`MixedTypingTest` 14/14，`check` 与 `assembleRelease` 通过。**纠错与学习（2026-11-12，契约第 5 版）**：基于按下位置的按键纠错、光标前文字的语言偏置、已学习的读法及其设置页；语料走应用路线 137/139（新增 16 行：混合模式下的模糊音与罗马字等价写法；经协调层的混合 46/47），0 回退；模拟器 `connectedDebugAndroidTest` 38/38，`MixedTypingTest` 15/15，其中 `restoresTheInputAndCommitsUpToAPiece` 在测试改为等待面板重绘之前的三次整类运行中失败过一次（原因未确认）。**两阶段与校准（2026-11-12，契约第 6 版）**：十六个字母以上的组合先得到很快的第一阶段，再得到完整的后一阶段，输入从不等待后者；输入同一个组合期间记住各引擎的回答；在整份语料上扫描了一轮先验代价，常数保持不变；原语言优先现在对候选列表中的任何位置都成立；日文模式把协调层带助词的读法排在首位。语料走应用路线 139/139（经协调层的混合 47/47），0 回退，2 行修复（T04-020、T03-001）；模拟器 `connectedDebugAndroidTest` 39/39，`MixedTypingTest` 16/16。**空格与回车按模式设置（2026-11-12，ADR-010）**：中文、日文、混合模式各有自己的 `space` 与 `enter` 设置；日文模式的空格现在默认是转换并切换到下一个候选。模拟器 `FieldTypingTest` 15/15、`MixedTypingTest` 18/18：日文模式下空格显示未提交的 日本，再按一次显示另一个候选，退格回到假名，回车提交；`commit_first` 与回车 = `first` 立即提交；中文模式下回车提交字母，选择后提交首选候选，空格 = `next` 时 你好 保持未提交直到回车；混合模式的空格 = `next` 与回车 = `shown` 同理。**已学习读法：可选加密、导出与导入（2026-11-13，ADR-013）**：主机 `MixedLearningTest`（加密、再关闭、密钥打不开的文件、更新的容器版本、导出与导入）；模拟器 `learnedReadingsAreSealedWhileThePersonChoseSo`：开关开启时一次提交学到的读法用 Keystore 密钥写入 `learned.kenc`，`learned.json` 消失，关闭后明文文件恢复、读法仍在。导出与导入按钮的文件选择器没有在模拟器上操作。任何地方都没有量过延迟。真机上 NOT_RUN：延迟、内存，以及 arm64-v8a 上同样的交接。 |

## 技术验证

| 技术验证 | 状态 | 证据 |
|---|---|---|
| S1 IME 骨架 | 真机上 PASS（Galaxy Z Fold，SM-F971U1，Android 17，release 构建，2026-11-04） | 按下到按键绘制 p50 9–10 ms、p95 19–21 ms；按下到候选绘制 p50 15–48 ms、p95 120–130 ms（英文与中文引擎，不计首次调用）；键盘视图到首帧 11–14 ms；Compose Emoji 面板首帧 73 ms；进程内存 61–80 MB。展开屏上为分离布局，外屏为手机布局，按键位于系统栏之上。 |
| S2 librime | 真机（同一部手机）与主机上 PASS | 使用构建时编译的数据可以输入中文（首次启动解压约 120 ms）。发现并修复了两个只在真机上出现的问题：JNI 字符串转换丢掉了数据路径的最后一个字符；真机上部署时无法创建 build/。诊断页的自检会显示其状态。主机：35 项检查，包括预编译数据、按键路径与运行时词表，另有 9 项 UTF 转换检查（`ctest` 2/2，x86_64 Linux，2026-11-10）。 |
| S3 Mozc | 主机上 PASS；Android 构建 PASS；真机上 NOT_RUN | Mozc 3.35.6354 与 Kotomo 的胶水层；主机测试 11 项全部通过（x86_64 Linux，2026-11-10）：`わたしはにほんじん` → 私は日本人，固定池袋 + `にかいにいこう` → 池袋に買いに行こう，拼音不是 Mozc 的读音，固定边界让わたし保持一段，ありがと预测出ありがとう。`scripts/build-mozc.sh` 构建 arm64-v8a 与 x86_64 库（16 KB 对齐，导出 6 个符号，全部是 JNI）和数据集；第一次本地构建与已删除的 CI 运行的哈希逐字节一致，`build-lock.json` 现在记录的是带新胶水层的库。在模拟器上（Android 17，x86_64，debug），日文模式把 `watashiwanihonjin` 首选转为私羽日本人，即 T03-001 已知的助词差距，把 `watashihanihonjin` 转为私は日本人；在片段面板中，私は缩短为私 + は，把私改成渡し后，は与日本人保持不变。没有真机结果的记录。 |
| S4 英文引擎 | 主机上 PASS；真机上 NOT_RUN | `libkotomo_english.so` 可为 arm64-v8a 与 x86_64 构建（去符号后约 360 KB，16 KB 对齐）；2.5 MB 的词典可复现构建；在 x86_64 Linux 上运行 `core/english/tests/run-host.sh`（2026-11-10）：13 项全部通过（`helo` → hello、`teh` → the、邻键误触、补全、下一词预测、反例）。主机上每次调用 4.7 ms，不代表真机延迟。 |
| S5 跨语言词库 | 主机上 PASS | `java lexicon/CheckSamples.java`（2026-11-10，CC-CEDICT 2026-11-10，JMdict 2026-11-09）：34 条预期映射全部达到要求的名次（`chidai` 下的池袋、`dongjing` 下的東京、`coffee` 下的コーヒー……），8 条反例 0 条出错（`yunshu` 下没有芸術）。拼音 → 日文覆盖 Mozc 中 99.97% 的全汉字词条。 |
| S6 混合整句原型 | 主机 PASS；设备上没有任何结果（应用自 Q7 起使用协调层，尚未在设备上运行） | 2026-11-11 在 x86_64 Linux 上运行 `tests/conversion/run.sh`，librime 1.17.0、Mozc 3.35.6354、HeliBoard 4.2 的核心、2026-11-10 的词库：协调层（`core/mixed/`）接三个主机版引擎，24 行混合语料通过 23 行，`PLAN.md` §13.2 的每一行都达到规定名次（T05-001 面接 第 3，T05-002 池袋 第 3，T05-003 東京 第 2、在 东京 之后，T06-001 コンピューター 第 3，T06-002 コーヒー 第 2，T07-001 至 T07-003 池袋に買いに行こう 第 1，T07-004 在留カード 第 3，T07-005 チョコレートを買いに行こう 第 1）；T04-002（`diannao` → コンピューター）未通过，因为没有把中文词映射到同义日文词的数据。单语行在各自语言的候选中通过 54 行中的 43 行，T03-001（私は日本人）靠助词规则排在首位；11 处差距是原型留给各引擎自身模式的能力（简拼、英文纠错与补全、假名与输入串候选、日文预测）。应用自己的路线没有变化：97 行通过 75 行，无回退。假引擎上的单元测试：8 个可执行文件、98 项检查。主机上每行耗时中位数 4 ms、最大 15 ms，不说明设备上的任何情况。§13.2 中有四行恰好在名次上限，代价是暂定的常数。 |
| S7 Gemini Nano 与设备端翻译 | 真机上 PASS（Galaxy Z Fold8，2026-12-06） | 可选设备端翻译（键盘面板内的 ML Kit `translate` 17.0.3）与写作助手（前台 `AiActivity` 中的 Gemini Nano 校对与重写）已在 Galaxy Z Fold8 上测试可用（模拟器侧另有 `TranslateTest` 3/3 与 `AiHandoffTest`）。从 `InputMethodService` 直接调用 GenAI 未运行，因已决定维持前台 `AiActivity` 设计（反馈 B7）；不支持 Gemini Nano 的真机降级表现（`24.8`）尚未在硬件上核对。 |
| S8 许可证与数据源 | PASS（文档，2026-11-12） | 每个审查过的来源在 `third-party.md` 中都有结论；未核实的点也在那里点名（EDRDG 更新规则、Noto Emoji 的例外、OpenMoji、駅データ.jp、Wiktionary、Play Console 声明表单）。Android 15 对不受信任的通知监听者隐去验证码（`upstream.md`）。没有任何内容在真机上运行。 |

## 关卡

| 关卡 | 状态 |
|---|---|
| G0 可行性 | NOT_RUN |
| G1 基础输入 | NOT_RUN |
| G2 混合输入 | NOT_RUN |
| G3 完整输入体验 | NOT_RUN |
| G4 AI 与个性化 | NOT_RUN |
| G5 1.0 | NOT_RUN |

## 首批候选延迟（Q2，2026-11-11）

S1 的真机基线是按下 → 候选绘制 p95 120–130 ms（Galaxy Z Fold，release，2026-11-04），从手指按下开始计时。
Kotomo 在手指抬起时才输入按键，所以这个数字还包含手指在键上停留的时间，任何键盘代码都无法缩短它。从
2026-11-11 起诊断页从按键生效开始计时（"按键生效到候选绘制"，用新的名称保存，新旧样本不会混在一起），并显示
第三个序列"每键的引擎耗时"，即引擎线程的那一部分。一个中文按键依次经过：

| 步骤 | 位置 | 模拟器，debug，2026-11-11（只是构成，不是真机延迟） |
|---|---|---|
| 抬起 → `onKey` | 输入分发 | 3–9 ms |
| `onKey` 与 `refresh` | 主线程 | 1.5–4 ms |
| 交给引擎线程、librime、交回 | 引擎线程；librime 本身 p50 2 ms、p95 21 ms（n = 41） | 两个主线程步骤之间 10–40 ms |
| `applyChinese`（组合文字、候选列表、Emoji 查找） | 主线程 | 1–5 ms |
| 绘制候选栏的下一帧 | 渲染线程 | 40–100 ms；模拟器渲染很慢（那里按下 → 键绘制 p50 67 ms，Fold 上 9–10 ms） |

测量方法：用 `adb shell input tap` 输入 `nihao`，临时加入只记录时长（不含文字）的日志。外壳内已改进：每个字母
调用 librime 的 JNI 从 6 次减为 5 次（只有标点在按键之前读取组合，因为它要先提交首选）；每次刷新只读取一次窗口
尺寸；键盘的属性没有变化时不再重绘；中文路径不再把上一个键的候选当作"已绘制"。记为差距：每键一次 JNI、带版本
快照的设计属于 Q4 的引擎 ↔ 应用契约；真机上的帧等待与引擎耗时要等用户运行新的 APK（G1 清单）才有数字。

## 模拟器上的测量（Q10，2026-11-13）

这是模拟器，不代表真机延迟：`LatencyTest`（T15）在 emulator-5556（Android 17，x86_64，debug，在共用的主机上软件渲染）
上约每 150 毫秒点按一次 Kotomo 的按键，每种模式三个词各打四遍，输入框要求不学习，读取诊断页的探针（只有时间）。
`PLAN.md` §13.4 的首批候选目标（中端设备上 p95 ≤ 50 ms）只能在真机上判断，在那里仍为 NOT_RUN。

| 模式 | 按键 → 候选绘制（n，p50 / p95 / 最大，毫秒） | 每键引擎工作（p50 / p95 / 最大，毫秒） |
|---|---|---|
| 中文 | 176，68 / 114 / 255 | 17 / 79 / 165 |
| 日文 | 132，51 / 81 / 164 | 8 / 45 / 81 |
| 混合 | 184，56 / 96 / 156 | 17 / 54 / 139 |
| 英文 | 95，58 / 105 / 170 | 9 / 60 / 384 |

输入法冷启动到第一帧键盘：737 毫秒。打字时进程 PSS：155–214 MB（插桩在同一进程中运行）。发布版 APK（未签名，开启 R8）：
arm64-v8a 84.5 MB，x86_64 85.4 MB。每键的大部分时间是模拟器等待下一帧，与 Q2 相同；Q10 没有改动按键路径。离线：打开飞行模式时，`FieldTypingTest`、`MixedTypingTest` 与 `HardKeyboardTest` 47/47 通过（中文、英文、日文与混合输入）。

## 混合模式下的模糊音与等价罗马字拼法（真机反馈 A8，2026-11-13）

主机转换语料（`tests/conversion/run.sh`，应用自己的候选组装）；名次是期望文字在候选列表里的位置。不是真机证据。

| 规则 | 输入 | 期望 | 中文模式 | 混合模式 |
|---|---|---|---|---|
| z / zh | `zongguo` | 中国 | 1 (T08-001) | 1 (A8-001) |
| c / ch | `cifan` | 吃饭 | 1 (T08-002) | 1 (A8-002) |
| s / sh | `sijian` | 时间 | 1 (T08-003) | 1 (A8-003) |
| n / l | `lihao` | 你好 | 1 (T08-004) | 1 (A8-004) |
| f / h | `hangjian` | 房间 | 1 (T08-005) | 1 (A8-005) |
| l / r | `luguo` | 如果 | 1 (T08-006) | 1 (A8-006) |
| an / ang | `angquan` | 安全 | 1 (T08-007) | 1 (A8-007) |
| en / eng | `fengxi` | 分析 | 1 (T08-008) | 1 (A8-008) |
| in / ing | `yingwei` | 因为 | 1 (T08-009) | 1 (A8-009) |
| ian / iang | `xiangzai` | 现在 | 1 (T08-010) | 1 (A8-010) |
| uan / uang | `guangli` | 管理 | 1 (T08-011) | 1 (A8-011) |

规则全开时，精确输入在混合模式下仍排第一（`nihao`、`woxiangqubeijing`：A8-012、A8-013）；关闭的规则不生效，规则不连带（A8-N01、A8-N02）；句子里的模糊音节能转换（`woaizongguo` → 我爱中国，`lihaoshijie` → 你好世界：A8-030、A8-031）。混合模式下没有丢失或被压后的规则。

| 拼法 | 输入 | 期望 | 混合模式名次 |
|---|---|---|---|
| si = shi | `susi` | 寿司 | 2（A8-020） |
| tu = tsu | `tuki` | 月 | 1（A8-021） |
| ti = chi、tu = tsu | `tikatetu` | 地下鉄 | 1（A8-022） |
| zi = ji | `zikan` | 時間 | 1（A8-023） |
| hu = fu | `hune` | 船 | 3（A8-024） |
| fu | `fune` | 船 | 2（A8-025） |
| 促音（双写辅音） | `kitte` | 切って、切手 | 1（A8-026） |
| 拨音 nn | `konnichiha`、`konnitiha` | こんにちは | 1（A8-027、A8-028） |

查出并修复了一处丢失：`fune` 的 船 原来排第五，排在把英文词 `fun` 读成日文再加助词 へ 的候选（分へ）之后。两三个字母的英文键现在只有作为整个输入时才读成日文（A8-N03）。

## 日语模糊音逐条评估（反馈 B3、B4，2026-11-13）

十二条规则，每条一个开关（`japanese.fuzzy.<rule>`），默认全关；规则不连带，一条规则不会带出另一条（B4-N07）。规则得到的读音只有是 Mozc 词典里的键时才给出，所以不成词的读音不会多出候选（B4-N06）；候选按 Mozc 自己的代价加一个固定的模糊代价排序：按原样输入的词仍排第一（B4-N05、B4-N08、B4-N09、B4-N10）。仅主机结果，不是真机证据。

“变化的列表”指当天主机语料的 155 个输入里，强制只开这一条规则后前五个候选有变化的个数。它是在 Mozc 自己的键查询做好之前测的，用 Mozc 词典源文件里的键代替，之后没有用随包的查询重测；每条规则强制打开时没有语料行回退，混合模式行保持 80/80。主机每行耗时在 5.7 到 7.2 ms 之间（全关为 6.3 ms）。

| 规则 | 接受的写法 | 打的 | 想要的 | 语料行 | 变化的列表 |
|---|---|---|---|---|---|
| `long_vowel` | 长音省略或多打 | `koko`、`gakko`、`tokyo` | 高校、学校、東京 | B4-001、B4-002、B4-018 | 17 |
| `sokuon` | 促音（小っ）省略或多打 | `zashi` | 雑誌 | B4-003 | 16 |
| `moraic_n` | 拨音 ん 后接元音、や行、な行时只打一个 n | `konichiha`、`kinen` | こんにちは、禁煙 | B4-004、B4-005 | 3 |
| `voiced` | 清浊音 か/が、さ/ざ、た/だ、は/ば | `wadashi` | 私 | B4-006、B4-017 | 30 |
| `semi_voiced` | 半浊音 は/ぱ、ば/ぱ | `ibbai` | 一杯 | B4-007 | 5 |
| `yoon` | 拗音 小ゃ、ゅ、ょ 与大写混淆 | `kiyou` | 今日 | B4-008 | 1 |
| `yotsugana` | 四假名 じ/ぢ、ず/づ | `dikan` | 時間 | B4-020 | 1 |
| `ra_na_da` | ら行与な行、だ・で・ど | `kanada` | 体 | B4-009 | 14 |
| `hi_shi` | ひ/し | `shito` | 人 | B4-010 | 3 |
| `loanword` | 外来语写法（ヴァ/バ、ティ/チ、ファ/ハ） | `hairu` | ファイル | B4-011 | 3 |
| `l_as_r` | 用 l 代替 r | `sakula`、`lamen` | 桜、ラーメン | B4-012、B4-016 | 0 |
| `cu` | 用 cu 输入 つ（反馈 B3） | `cuki` | 月 | B4-013、B4-019 | 0 |

全部规则打开时，语料里有两个输入的首选发生变化：`arigato`（ありがとう，补上了长音），以及日文模式跨语言视图里的 `nihao`（ニーハオ）。按发音打的助词（`watashiwa`）不需要规则：两种模式本来就都能读。发现一处问题、保持原样未改：混合模式里，一个精确打出但 Mozc 没有对应词的假名串（`zagura`）会排在第一，开不开规则都一样。

## 已知限制

- 混合模式自 2026-11-11 起经混合输入协调层转换（仅在主机验证，见上表）：一个组合可以同时含有拼音、罗马字与英文；空格标出边界，回车或点选提交。选择或锁定单个片段、撤销、学习、按键与拼写纠错、上下文以及两阶段更新都还没有做（`PLAN.md` §9）。

- P1 的手势、输入框适配、台湾与香港输出、候选详情、Direct Boot 和 API 37 组合属性只经过单元测试或主机测试。真机检查清单（`tests/device/checklist.md`，G0–G5）按屏幕所见判定，目前尚未逐条记录，因此 G1 仍为 NOT_RUN。首次解锁之前，键盘只用默认设置和内置数据输入：中文不学习、英文可用、没有日文（Mozc 的数据在凭据保护存储中）、没有剪贴板、AI 和最近使用的 Emoji。
- 英文模式由 S4 引擎提供纠错、补全与下一词预测，并传入每个字母在键上的按下位置，所以靠近邻键的点按也会考虑那个键；输入的原词始终排在第一位，空格提交的就是它。中文模式在两个最佳中文候选之后提供原样的字母。中文模式用构建时编译好的
  数据经 librime（S2）转换拼音。日文模式经 Mozc（S3，库由 `scripts/build-mozc.sh`
  构建）转换罗马字：组合显示假名，第一个候选是整句，其后是由读音预测的至多三个补全、首文节的备选与假名；回车保留假名。展开箭头打开片段：
  选择某段的候选会固定它并重新转换其余部分，缩短与延长移动它的结尾，此后回车按所见提交转换。没有 Mozc 数据的构建会在候选栏中说明。
- 在真机上测量之前，不能对设备端延迟或内存作出结论（可选 ML Kit 翻译与 Gemini Nano 校对/重写已于 2026-12-06 在 Galaxy Z Fold8 上测试可用）。
