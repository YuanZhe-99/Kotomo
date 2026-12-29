# 第三方代码、数据与资源清单

Kotomo 采用 [GPL-3.0](../../LICENSE) 许可证发布。本清单列出构建期复用、随 APK 内置分发或由用户主动触发按需下载的全部第三方开源代码、词典数据集与字体资源，以及各自的许可证和合规义务。完整的许可证声明载于 [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)，并在应用内**设置 › 关于**（**开源许可证**、**数据来源**与**设计致谢**，由 `settings/About.kt` 实现）中同步展示。

## 内置与构建期组件清单

词库转换器使用 Apache Commons Compress `1.28.0` 和 Commons IO `2.22.0`（Apache-2.0）解压 bzip2，使用 zstd-jni `1.6.0-3`（BSD-2-Clause）和 Zstandard `1.6.0`（BSD-3-Clause）解压 Zstandard。APK 的 `assets/notices/` 目录随附许可证和版权声明。

| 组件 | 仓库与版本 | 在 Kotomo 中的用途 | 许可证 | 修改情况 | 合规义务 |
|---|---|---|---|---|---|
| `librime`（含内置 `darts-clone` 与 `utf8-cpp` 头文件） | `rime/librime` `1.19.0`（`49c36d6d`） | 中文转换引擎（`libkotomo_rime.so`） | BSD-3-Clause（`darts-clone` 为 BSD-2-Clause，`utf8-cpp` 为 BSL-1.0） | 子模块零修改；关闭插件与日志构建（`librime_compat.cc` 补齐一处 C++17 类外常量定义） | 保留版权与许可声明 |
| LevelDB | `google/leveldb` `1.23`（`99b3c03b`） | `librime` 用户词典存储 | BSD-3-Clause | 子模块零修改 | 保留版权与许可声明 |
| `marisa-trie` | `s-yata/marisa-trie` `v0.3.1`（`3e87d53b`） | `librime` 与 OpenCC 字典树存储 | BSD-2-Clause（双许可 BSD-2-Clause / LGPL-2.1+，按 BSD-2-Clause 使用） | 子模块零修改 | 保留版权与许可声明 |
| `yaml-cpp` | `jbeder/yaml-cpp` `0.9.0`（`56e3bb55`） | `librime` 方案配置解析 | MIT | 子模块零修改 | 保留版权与许可声明 |
| Boost（仅头文件） | `boost.org` `1.93.0` | 供 `librime` 编译使用的 C++ 头文件库 | BSL-1.0 | 原样解压于 `.deps/boost/` | 源码分发时附带 BSL-1.0 文本 |
| OpenCC（含 `rapidjson` 与 `darts-clone`） | `BYVoid/OpenCC` `ver.1.4.2`（`025f371d`） | 简繁互转、台湾/香港地区用词及日语新字体字形转换（`libkotomo_rime.so`、`KanjiScript.kt`、`Regional.kt`、`CrossLexicon.java`、`BuildCollocations.java`） | Apache-2.0（`rapidjson` 为 MIT） | 子模块零修改；构建期整理纯文本词典并生成 `t2s.json`、`TSCharactersExt.txt`、`t2twp.json`、`t2hkp.json` | 随附 Apache-2.0 许可证与 NOTICE，并注明配置文件转换 |
| `rime-luna-pinyin`、`rime-prelude`、`rime-essay`、`rime-stroke` | `rime/*`（`f37b542c`、`f8415578`、`231c194e`、`f82e1d85`） | 内置中文拼音方案、八股文语言模型（`collocations.kcol`）、默认配置与 `u` 前缀笔画反查表 | LGPL-3.0 | 子模块零修改；Kotomo 在外层叠加自定义补丁与隐私/九宫格派生方案 | 随附 LGPL-3.0 与 GPL-3.0 文本并提供对应源码 |
| `rime-ice`（`8105`、`base`、`ext`） | `iDvel/rime-ice` `2026.06.30`（`6810e891`） | 经 `tool/BuildRimeDict.java` 合入 `luna_pinyin.dict.yaml` 的现代常用中文词汇（`weight ≥ 100`） | GPL-3.0 | 经 OpenCC 繁转简、保留 1–16 字纯汉字词并对 `luna_pinyin` + `essay.txt` 去重 | 随附 GPL-3.0 文本、署名作者并提供源码 |
| 双拼键位布局（微软、搜狗、小鹤、自然码） | 对照 `rime/rime-double-pinyin` 与 `rime-ice`（`double_pinyin_sogou.schema.yaml`）核验 | 由 `ime/Fuzzy.kt` 生成 `chinese.double_pinyin` 拼写代数规则 | 公开双拼键位方案（参考方案为 LGPL-3.0 / GPL-3.0） | 在 `Fuzzy.kt` 中全新编写规则生成器，未复制任何上游文件 | 适用 Kotomo 自身的 GPL-3.0 许可证 |
| Mozc 及 `dictionary_oss`（`dictionary00–09.txt`、`id.def`、`README.txt`） | `google/mozc` `3.35.6354`（`0136c357`） | 日文转换引擎（`libkotomo_mozc.so`、`mozc.data`）、词性元数据，以及构建 `cross.klx`、`collocations.kcol`、`emoji.tsv` 的词源输入 | BSD-3-Clause；词典适用 NAIST IPAdic + ICOT `"NO WARRANTY"` 条款、公有领域冲绳词典及 Google 增补 | 子模块零修改；Kotomo 胶水层独立存放于 `core/mozc/` | 完整随附 Mozc LICENSE（含 NAIST 与 ICOT 免责声明） |
| `japanese-usage-dictionary`、Abseil、Protocol Buffers | 由 Mozc Bazel 工作区自动拉取（`2025-01-25`、`20260107.1`、`34.1`） | 编入 `libkotomo_mozc.so` 与 `mozc.data` | BSD-2-Clause；Apache-2.0；BSD-3-Clause | 未修改 | 保留版权声明与许可文本 |
| AOSP LatinIME 原生建议核心（经 HeliBoard） | `HeliBorg/HeliBoard` `v4.2`（`0c60dffb`），`app/src/main/jni/src` | 英文触控邻近纠错、补全与二元组联想（`libkotomo_english.so`） | Apache-2.0（AOSP 核心文件；HeliBoard 仓库整体 GPL-3.0） | 子模块零修改；配合 `core/english/` 自研 JNI 桥接编译 | 随附 Apache-2.0 许可文本并保留 AOSP 声明 |
| AOSP LatinIME `dicttool` | AOSP `platform/packages/inputmethods/LatinIME`（`127336e9`） | 构建期编译格式 202 `main_en_us.dict` 的主机工具（不随 APK 分发） | Apache-2.0 | 未修改的构建工具 | 对 APK 二进制分发无额外义务 |
| 英文词表（`main_en_US__experimental.combined`） | `Helium314/aosp-dictionaries`（`ff0cd52b`），源自 Leipzig Corpora Collection | 编译为 `main_en_us.dict` 的英文词频与二元组数据 | CC BY 4.0（Leipzig Corpora Collection） | 转换为 LatinIME 二进制格式 202 | 在数据来源页署名莱比锡大学语料库与 `aosp-dictionaries`，链接 CC BY 4.0 并注明格式转换 |
| Unihan 与 Unicode Emoji（`emoji-test.txt`） | Unicode `18.0.0` | `cross.klx` 汉字普通话读音与新旧字形映射；Emoji 目录顺序与肤色变体（`emoji.tsv`） | Unicode-3.0（Unicode License v3） | `emoji.tsv` 中省略纯色块 `Component` 分组 | 随附 Unicode 版权与许可声明 |
| CLDR 注解（`cldr-json`） | `unicode-org/cldr-json` `49.1.0`（`72ac8030`） | Emoji 名称和关键词（`en`、`zh`、`zh-Hant`、`ja`）及香港用词（`zh-Hant-HK`、`yue`） | Unicode-3.0 | 归一化检索键，提取有地区差异的短名称并排序生成 `regional-hk.txt` | 随附 Unicode 版权与许可声明 |
| CC-CEDICT | MDBG 导出版本 `2026-12-29T05:38:59Z` | 普通话拼音读音与汉英释义 | CC BY-SA 4.0（MDBG / Paul Andrew Denisowski） | 归一化编入 `cross.klx`、`emoji.tsv` 和 `study-zh-en.kdic` | 署名 MDBG/CEDICT 并链接 CC BY-SA 4.0 |
| JMdict（英文版，经 `jmdict-simplified`） | `scriptin/jmdict-simplified` `3.6.2+20261228215504`（JMdict `2026-12-28`） | `cross.klx` 英文 → 日语释义、常用度与外来语语源元数据 | CC BY-SA 4.0（EDRDG 许可） | 编译进 `cross.klx`（`KOLX` v2） | 在独立数据来源页为 EDRDG 署名、链接许可证与项目主页并随版本更新 |
| Google ML Kit（`genai-proofreading`、`genai-rewriting`、`genai-prompt`、`translate`、`digital-ink-recognition`） | Google Maven `1.0.0-beta1`（校对/改写）、`1.0.0`（Prompt）、`17.0.3`（翻译）、`19.0.0`（手写识别） | 可选前台 Gemini Nano 写作助手与日语词义解析、设备端离线翻译及手写识别 | ML Kit 服务条款（闭源 SDK） | 未修改的 Maven 依赖 | 在许可证页致谢，并在 `PRIVACY_POLICY.md` 中披露 ML Kit SDK 诊断数据收集说明 |
| AndroidX、Jetpack Compose、Material 3、Kotlin 标准库、`kotlinx.coroutines`、`okio` | Google Maven 与 Maven Central（`Compose BOM 2026.12.00`、`Activity Compose 1.13.1`、`DataStore 1.3.0`、`Kotlin 2.5.0`） | 设置应用、键盘 Compose 面板、配置持久化与内联自动填充样式 | Apache-2.0 | 未修改 | 随附 Apache-2.0 许可文本 |
| Material Icons（12 个 Outlined 矢量图标） | `google/material-design-icons` | 设置首页分类入口图标（`res/drawable/ic_page_*.xml`） | Apache-2.0 | 改由主题色令牌动态着色 | 随附 Apache-2.0 许可文本 |
| MyApps 文档校验规范（`CheckDocs`） | `YuanZhe-99/Kyokai`、`YuanZhe-99/MyApps-AI` | 由 `tool/CheckDocs.java` 全新实现的双语镜像与链接检查规则 | GPL-3.0 / AGPL-3.0（同作者项目） | 为 Kotomo 独立编写 | 适用 Kotomo 自身的 GPL-3.0 许可证 |

构建生成的 APK 二进制资源各自继承其源数据的开源许可证：
- **`cross.klx`**（`KOLX` v2）使用 CC BY-SA 4.0 数据，包括 JMdict / EDRDG、CC-CEDICT，以及 `lexicon/study.tsv` 中经 Kaikki / Wiktextract 提取、双向核对的中日文维基词典词条。其他来源包括 Unihan（Unicode-3.0）、OpenCC 日语新字体表（Apache-2.0）及 Mozc `dictionary_oss`（BSD-3-Clause / NAIST IPAdic / ICOT 声明）。
- **`collocations.kcol`**（`KCOL` v1）：LGPL-3.0（`rime-essay`）、Apache-2.0（OpenCC `TSCharacters.txt`）及 Mozc `dictionary_oss` 声明。
- **`emoji.tsv`**：Unicode-3.0（Unicode Emoji、CLDR、Unihan）、CC BY-SA 4.0（CC-CEDICT）及 Mozc `dictionary_oss` 声明。基础 Emoji 直接由系统字体渲染，不随包分发第三方位图贴图。
- **离线释义**使用[中文维基词典](https://zh.wiktionary.org/)与[日文维基词典](https://ja.wiktionary.org/)贡献者编写的文本（经 [Kaikki / Wiktextract](https://kaikki.org/dictionary/rawdata.html) 提取）、MDBG 的 CC-CEDICT 和 EDRDG 的 JMdict。Kotomo 筛选词条，规范化写法与读音，并按语言建立释义索引。改编后的词典数据沿用 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) 许可，不包含外部媒体文件。
- **`jp_dict.kdic`**（`KJPD` v1）：GPL-3.0（Kotomo 自编双语种子词库 `lexicon/jp-dict-seed.json`）。

## 按需下载资源

用户确认应用内联网说明后，可以通过 HTTPS 直接从发布方下载以下可选词库与字体。经用户同意，已安装的在线词库可以[自动更新](dictionaries.md)。

| 组件 | 上游来源 | 用途 | 许可证 | 设备端处理方式 | 合规义务 |
|---|---|---|---|---|---|
| `rime-ice`（`base`、`ext`、`en_ext`、`8105`） | `iDvel/rime-ice` 最新发行版（主机测试锁定 `2026.06.30`） | 编译型中文大词包 `zh-ice-base` 与 `zh-ice-ext`、英文词包 `en-ice-tech` 及 THUOCL 拼音推导字表 | GPL-3.0 | 归一化读音、对数缩放权重，并在 `:deploy` 中编译为 `kotomo_packs_bin.table.bin` | 在 `pack.json` 与数据来源页保留 GPL-3.0 署名 |
| `THUOCL`（11 个专业领域词表） | `thunlp/THUOCL`（`a30ce79d`） | 11 个专业中文词包 `zh-thuocl-*`（IT、成语、医学、法律、财经、地名等） | MIT（附学术引用要求） | 结合 `rime-ice` `8105` 单一优势读音补齐拼音（派生词包适用 GPL-3.0） | 保留 MIT 声明并引用 *THUOCL: Tsinghua Open Chinese Lexicon* (2016) |
| `fcitx5-pinyin-zhwiki` | `felixonmars/fcitx5-pinyin-zhwiki` `0.3.1` | 中文维基百科、维基词典与网络用语 | CC BY-SA 4.0 | 筛选标题并建立索引 | 署名维基媒体贡献者与 Felix Yan |
| 万象 | `amzxyz/RIME-LMDG` 词库发布包 | 七个中文领域和英语 | CC BY 4.0 | 归一化读音与词频 | 署名作者并说明修改。数据许可不涵盖该项目的工具代码。 |
| 白霜与雾凇 | `gaboolic/rime-frost` 和 `iDvel/rime-ice` | 基础、扩展与生僻字 | GPL-3.0 | 编译中文读音 | 链接源码并保留署名 |
| JMnedict、KANJIDIC2 | EDRDG 经 `scriptin/jmdict-simplified` 发布 | 跨语言专名与汉字 | CC BY-SA 4.0 | 提取假名、英语拼写、汉字释义，并用雾凇补充无歧义拼音 | 署名 EDRDG 并链接许可证，拼音合并数据适用 GPL-3.0 |
| Kanjium、Kaikki 与 Tomoshi | `mifunetoshiro/kanjium`、经 Wiktextract 提取的中文与日文维基词典和 `tomoshi-app/tomoshi-dict-data` | 日语声调与多语释义 | CC BY-SA 4.0 | 提取声调和释义，Tomoshi 的 JMdict 衍生数据包含机器翻译 | 署名各来源、EDRDG 和维基词典贡献者，保留相同方式共享条款 |
| SudachiDict、日本国土交通省及 mozcdic-ut | Works Applications、日本国土交通省 N02-25 与 utuhiro78 | 日语词汇、铁路车站、人名、地名和维基百科标题 | 按来源分别适用 Apache-2.0、BSD-3-Clause、CC BY 4.0、公有领域和 CC BY-SA 4.0 | 筛选假名与词面，按站名匹配 Sudachi 读音 | 随附 UniDic 的 `LEGAL`，署名国土交通省、日本邮政、作者与维基百科贡献者 |
| ESDB / SCOWL | `en-wl/wordlist` 美式英语 Hunspell 发布包 | 英语词头 | SCOWL 60 级条款 | 移除词缀标志 | 随附上游版权与授权声明 |
| JMdict（`jmdict-eng-common`、`jmdict-eng`） | `scriptin/jmdict-simplified` 最新发行版（主机测试锁定 `3.6.2+20261228215504`） | 分层日语参考词典 `jp-ref-jmdict-common` 与 `jp-ref-jmdict-full` | CC BY-SA 4.0（EDRDG 许可） | 在手机端流式编译为 `"KJPD"` `.kdic` 二进制索引 | 在数据来源页为 EDRDG 署名并链接许可证 |
| Noto Color Emoji（`NotoColorEmoji.ttf`） | `googlefonts/noto-emoji` `v2026-09-24-unicode18_0`（在 `EmojiStyles.kt` 中校验 SHA-256） | 可选下载的 Emoji 面板彩色字体包 | SIL OFL-1.1（旗帜资源来自公有领域 `region-flags`） | 原样作为字体文件加载 | 随附或链接 SIL OFL-1.1，绝不单独售卖字体 |

## 来源合规审查

针对已采用及候选第三方数据源的许可证兼容性审查结论：

| 数据源 | 许可证 | 审查结论 | 合规要点 |
|---|---|---|---|
| JMdict（英文版，EDRDG） | CC BY-SA 4.0 + EDRDG 许可 | **可用**（已内置并支持下载） | 可单向兼容合入 GPL-3.0；在关于 › 数据来源独立页署名，并随每次 Kotomo 发布更新版本 |
| Unicode Unihan、Emoji 与 CLDR | Unicode-3.0 | **可用**（已内置） | 在 `THIRD_PARTY_NOTICES.md` 中完整随附 Unicode 版权与许可声明 |
| `THUOCL`、`rime-ice`、`fcitx5-pinyin-zhwiki` | MIT、GPL-3.0、CC BY-SA 4.0 | **可用**（已提供按需下载） | 许可证、作者署名与 THUOCL 文献引用均写入 `About.kt` 与 `pack.json` |
| Noto Color Emoji 字体 | SIL OFL-1.1 | **可用**（已提供按需下载） | 字体目录 `2D/fonts/` 明确适用 SIL OFL-1.1，地区旗帜属于公有领域 |
| SudachiDict（`small_lex`、`core_lex`） | Apache-2.0 + UniDic BSD-3-Clause（`LEGAL`） | **可用** | APK 随附 `LEGAL` 与 UniDic 声明，两份原始词表内容互补。 |
| Twemoji（`jdecked/twemoji` `v17.0.3`） | 图形 CC BY 4.0，代码 MIT | **有条件可用** | 上游仅发布 SVG/PNG 图形而无 Android 彩色字体文件，若引入第三方字体打包需另行审计 |
| 日本国土数值信息铁路数据 `N02-25` | CC BY 4.0 | **可用** | 站名配合 Sudachi 读音，注明国土交通省出处与加工说明。 |
| Apple Emoji 贴图；来源不明的第三方贴图；未标明版本号的 Tanos `"CC BY"` JLPT 词表；仅限 GPL-2.0 的词典（如 `alt-cannadic`） | 专有闭源 / 版本不明 / 仅 GPL-2.0 | **不可用** | 永久排除，绝不收录 |

## 预留评估组件

已在 `build-lock.json` 中记录版本以备复现或后续扩展，但当前应用**未内置也未提供下载**的数据源：

| 组件 | 许可证 | 当前未提供下载的原因 |
|---|---|---|
| `mecab-ipadic-neologd`（`20200910`） | Apache-2.0 | 种子数据需要 XZ 解码器和额外的来源声明。 |
| `rime-ice` 的 `tencent.dict.yaml` | 待核实 | 原始词向量表的再分发条款尚待澄清。 |

## 严禁收录的内容

- Apple Emoji 图像资源（受 Apple 软件许可协议与 App Review 指南 5.2.5 明确禁止）。
- 任何来源或许可证未经核实的第三方 Emoji 贴图（含第三方即时通讯客户端内置贴图）。
- 仅采用 GPL-2.0、CC BY-SA 3.0 或未写明具体版本号的 Creative Commons 数据集。
- 任何商业或其他输入法产品的代码、词库、图标、音效或主题皮肤。

## 交互设计致谢

Kotomo 的交互体验汲取了以下输入法产品的设计启发。Kotomo 是完全独立的开源项目，与下列产品及其开发者不存在任何从属、合作、背书或授权关系，且未使用它们的任何代码、词库或视觉资源：

| 参考产品 | 设计启发点 |
|---|---|
| [玛嗒玛嗒 (Madamada)](https://madamada.catchingnow.com/) 及其开发者（*特别致谢*） | 面向中文母语者的日语输入体验：用中文拼音打日语汉字、用英文打片假名、拼音/英文/罗马字连续混输整句转换、候选读音标注、动词活用变形与敬语切换、分类日语词典、生词本与城市主题配色 |
| [Gboard](https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin) | 现代 Android 键盘布局、触控交互细节、候选栏体验、多语言切换、Emoji 检索与输入框类型适配 |
| [微软拼音 (Microsoft Pinyin)](https://support.microsoft.com/windows/microsoft-simplified-chinese-ime-9b962a3b-2fa4-4f37-811c-b1886320dd72) | 模糊音体系、长句转换、词频学习、双拼方案、`u`/`v` 辅助输入模式与拼音纠错 |
| [搜狗输入法 (Sogou Pinyin)](https://shurufa.sogou.com/) | 上下文智能联想、按键纠错、词库管理、候选词长按操作与个性化主题 |
| [Microsoft SwiftKey](https://www.microsoft.com/swiftkey) | 多语言混合预测、英文拼写纠错、智能空格、剪贴板管理与滑动手势 |
| [Google 日语输入法 (Google 日本語入力)](https://www.google.co.jp/ime/) 与 [Mozc](https://github.com/google/mozc) | 罗马字与假名汉字整句转换、文节边界伸缩、日语词典体系与前缀补全预测 |

## 商标声明

本文中提及的所有产品与公司名称均为其各自所有者的商标。Android 是 Google LLC 的商标。
