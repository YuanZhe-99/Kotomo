# 上游契约与集成细节

本文汇总 Kotomo 所依赖的各上游引擎、Android 输入法平台接口、ML Kit SDK 及词表数据集的已核实行为契约与构建特性。每当 `build-lock.json` 或 `gradle/libs.versions.toml` 中的上游锁定版本推进时，均须重新复核对应条目。

## librime

| 上游行为与契约 | Kotomo 集成方案 |
|---|---|
| BSD-3-Clause C++17 引擎，依赖 Boost 头文件（`≥ 1.74`）、LevelDB、`marisa-trie`、OpenCC（`≥ 1.0.2`）与 `yaml-cpp`（`≥ 0.5`）。`librime` `1.19.0` 改用内置日志门面（未启用 `RIME_ENABLE_LOGGING` 时走 `no_logging.h`，未自动包含 `rime_api.h` 中的 `RIME_DLL` 宏），且 `dict_compiler.cc` 在 `-O0` Debug 构建下经 `std::min` ODR 引用了缺少类外定义的 `rime::Code::kIndexCodeMaxLength` | 在 `core/rime/CMakeLists.txt` 中基于子模块与 Boost `1.93.0` 头文件直接编译，彻底关闭日志（显式定义空宏 `RIME_DLL=`，由 `core/rime/jni/librime_compat.cc` 补齐 C++17 类外常量定义），产出 16 KB 页对齐且仅导出 JNI 符号的 `libkotomo_rime.so` |
| 嵌入式接口 `rime_api.h` 提供 `process_key`、`set_input`、`get_context`、`select_candidate`、候选遍历以及量化对数权重 `rime::Phrase::weight()` 与候选类型（`user_phrase`、`user_table`、`phrase`、`sentence`、`completion`） | 单语中文模式走会话按键流；混合协调层经 `KotomoRimeApi`（`v3`）以撇号连接音节查询（同时补充无撇号 `user_table` 查询与整句精确切分恢复），主机单次前缀耗时低于 1 ms |
| 已部署方案的棱镜文件（`build/<schema>.prism.bin`）是包含全部合法拼写的双数组字典树，支持不打开会话直接只读映射并调用 `Prism::CommonPrefixSearch` 与 `QuerySpelling`（区分普通、模糊、简拼、补全与纠错拼写） | `core/rime/jni/rime_spellings.h` 直接只读映射当前棱镜表，使混合模式无需维护独立音节表即可自动继承中文模式的模糊音、双拼与纠错规则 |
| `luna_pinyin` 在拼写代数中内置常见拼写笔误纠正（`hoa` → `hao`、`tain` → `tian`）；开启 `translator/enable_correction` 后在运行时执行 QWERTY 邻键搜索（最多返回 4 条纠错读法，按词频减去固定惩罚排序） | `chinese.key_correction`（预编译 `kotomo_fuzzy.yaml` 中默认开启）驱动中文模式邻键纠错，并由 `rime_bridge.cc` 将纠错候选稳定排列在同长度精确音节匹配之后 |
| `Projection::Apply` 按顺序将每条 `speller/algebra` 规则作用于前序派生拼写，导致共用字母的两条 `fuzz` 规则发生连带传递（同时开 `n/l` 与 `l/r` 时 `ri` 连带变成 `ni`）；且自动补丁机制会对所有被包含的 `.schema` 再次应用同名 `.custom` 补丁 | `Fuzzy.kt` 让每条 `fuzz` 规则先输出大写中间字母，最后由单条 `xlit` 统一转回小写，彻底阻断规则间连带；在模糊规则后重新追加简拼规则，并在派生的隐私方案中省略重复补丁声明 |
| 运行时无动态关闭用户词典学习的开关；仅 `translator/enable_user_dict: false` 可彻底阻止创建与读写用户词典，且部署器在解析 `__include` 前直接从原始文件读取 `schema/schema_id` | 敏感与无痕输入框切换至专用方案 `luna_pinyin_simp_private`（九宫格对应 `kotomo_t9_private`），并在方案文件头部按字面写出 `schema:` 块 |
| `RimeDeployWorkspace` 同步编译（主机全新部署 `5–15 s`、峰值内存约 `294 MB`）且期间拒绝会话，而直接打开预编译 `<shared>/build` 仅需约 `30 ms`；`stabledb` 纯文本词表若塞入 50 万行以上大词库会导致每次选方案卡顿 `20 s+` | 构建期通过 `scripts/prebuild-rime.sh` 将预编译共享数据打入 APK；设备端规则变更及大型 `rime-ice` 词包（`kotomo_packs_bin.table.bin`）均在独立 `:deploy` 进程（`RimeDeployService`）中后台编译并原子换入；`stage-data.cmake` 强制 `NEWLINE_STYLE LF` 保证跨平台逐字节一致 |

## Mozc

| 上游行为与契约 | Kotomo 集成方案 |
|---|---|
| Google 代码采用 BSD-3-Clause；`dictionary_oss` 词典附带 NAIST IPAdic、ICOT `"NO WARRANTY"`、公有领域冲绳词典及 Google 增补声明；仅通过 Git 标签发布版本（`3.35.6354`），依赖由 Bazel 模块（`abseil-cpp`、`protobuf`）及 `update_deps.py`（NDK r29）拉取 | 作为零修改子模块 `third_party/mozc` 锁定；完整 Mozc、NAIST 与 ICOT 声明随附于 `THIRD_PARTY_NOTICES.md`、`third-party.md` 与应用内关于页 `About.kt` |
| 仅支持 Bazel 构建（`Bazelisk v1.31.0` → Bazel `9.0.2`）。`rules_android_ndk` 在每个 Bazel 服务端生命周期内仅求值一次 NDK 扩展，且 NDK r29 仅提供 `x86_64` Linux 与 macOS 主机工具链；内部目标 `//converter`、`//session:session_handler` 与 `//dictionary:dictionary_interface` 默认仅工作区内部可见 | `scripts/build-mozc.sh` 将 `core/mozc` 同步到 `build/mozc/mozc/src/kotomo` 工作副本，在首条 Bazel 命令前准备 NDK r29，以 `--nocheck_visibility` 编译，用 `llvm-readelf` 强制核验 16 KB `PT_LOAD` 对齐与纯 JNI 导出符号后写入 `build/mozc-prebuilt`（`--abi host` 在 `x86_64` 与 `aarch64` Linux 上均可原生运行） |
| 官方 `MozcJni` 硬编码注册在闭源客户端类名上，且仅暴露序列化 `commands::Command` 的 `evalCommand` 接口 | `core/mozc/` 自研轻量 C++ 客户端、JNI 桥接层与 `KotomoMozcApi`（`v3`）纯 C 函数表 |
| `Converter::ApplyConversion` 原生支持 `Segment::FIXED_VALUE`（固定词面、`lid` 与 `rid`，同时结合完整上下文对两侧 `FREE` 假名段做分词转换）与 `Segment::FIXED_BOUNDARY`；`StartPrediction` 在启用 `mixed_conversion` 与 `use_already_typing_corrected_key` 时支持假名前缀补全预测 | 支撑混合模式单次调用的 `PinnedConvert`（把跨语言汉字/片假名、句内英文词、助词 `wa→は`/`o→を`/`e→へ` 及锁定片段一并作为 `FIXED_VALUE` 送入并返回多段 N-best 候选），以及日文模式的文节伸缩与补全联想 |
| 自由转换段返回含连接代价的正代价（数千量级），`FIXED_VALUE` 段返回大负数哨兵值，词典未收录的未知假名则以代价 `0`（平假名）或 `1`（片假名）原样回显；`DictionaryInterface::LookupExact` 支持精确查读音及 `lid`/`rid` 词性 ID | 协调层对固定片段采用跨语言词库词代价加平均连接份额，用 `MozcEngine::WordCost` 校验日语模糊假名候选，对自由路径未知假名回显（`cost ≤ 1`）施加按拍惩罚，并共享 `FindStemToken` 后缀校验使复合活用谓语在 `PinnedConvert` 与 `FormsPanel` 中准确保留动词词性 |
| 仅在提交会话转换结果时才会写入学习记录；同时设置 `Config.incognito_mode` 与 `Request.is_incognito_mode` 可禁用一切可变状态 | 转换器胶水层在混合查询中从不提交学习，并在禁止个性化场景下同时置位两项无痕标志 |

## OpenCC

| 上游行为与契约 | Kotomo 集成方案 |
|---|---|
| Apache-2.0 简繁转换库，内置简繁互转、台湾正体（`s2twp`）、香港繁体（`s2hk`）与日语新字体（`t2jp` / `jp2t`）配置；`1.4.2` 的 `Config::NewFromFile` 可直接加载纯文本词典，但要求配置引用的 `TSCharactersExt`（`may_output_tofu`）文件必须存在 | `core/rime/stage-data.cmake` 在构建期直接整理纯文本词典、改写 `t2s.json`、生成 `TSCharactersExt.txt` 并配置 `t2twp.json` / `t2hkp.json`，无需在 Gradle CMake 构建期依赖 Python；`Regional.kt` 据此提权台港地区习惯词，`KanjiScript.kt` 实现 `中日` 同形汉字字形互转 |

## 英文引擎

| 上游行为与契约 | Kotomo 集成方案 |
|---|---|
| HeliBoard `v4.2` 维护了 AOSP LatinIME 的 Apache-2.0 原生 C++ 建议核心（`app/src/main/jni/src`）；二进制格式 `202` 只读词典可由 AOSP `dicttool`（`makedict -2`）从 `.combined` 词表逐字节可复现地编译生成 | `core/english/` 将未修改的子模块核心与自研 JNI 桥接及 `KotomoEnglishApi`（`v3`）编译为 16 KB 页对齐的 `libkotomo_english.so`；`tool/BuildEnglishDict.java` 从 Leipzig/AOSP `en_US` 词表构建不压缩映射的 `main_en_us.dict` |
| `Dictionary::getSuggestions` 需要 32 × 16 QWERTY `ProximityInfo` 邻近网格，返回结果按低分在前排列且可能含重复词；`getWordId` 与 `getWordAttributesInContext` 可脱离 JVM 直接查精确一元词频与二元组；上游词表中部分词仅收录大写形式、将 `"AI"` 标为潜在敏感词，并包含大量 2–3 字母缩写（`Le`、`Rd`、`Chi`） | `english_engine.h` 在 C++ 内直接构造 `1000 × 600` 归一化 QWERTY 邻近网格、按高分在前去重排序；`propose_english.cc` 同时检索三种大小写形态，将短缩写词与受标记词限制为仅整串匹配（通过带注释的小型白名单允许 `"AI"` 进入长句），不使用未开源的滑动输入桩代码 |

## Android 输入法平台

| 平台契约与行为 | Kotomo 集成方案 |
|---|---|
| 面向 Android 17（API 37）构建并在 API 35+ 设备上运行要求所有原生动态库满足 16 KB ELF `PT_LOAD` 段对齐 | `compileSdk` `37.2`、`targetSdk` `37`、`minSdk` `26`；CMake 与 `build-mozc.sh` 全量强制校验 16 KB 对齐 |
| `IME_FLAG_NO_PERSONALIZED_LEARNING` 在系统文档中仅为建议性标志，密码框则分散在多种 `TYPE_TEXT_VARIATION_*PASSWORD` 与 `TYPE_NUMBER_VARIATION_PASSWORD` 类型中 | `Fields.sensitive` 将全部密码变体与 `IME_FLAG_NO_PERSONALIZED_LEARNING` 统一作为硬性隐私红线，彻底关闭学习、前文追踪、剪贴板记录与设备端 AI |
| Android 10+ 仅允许默认输入法在后台读取剪贴板；Android 13+ 最多 60 分钟自动清空系统剪贴板并标准化 `ClipDescription.EXTRA_IS_SENSITIVE`；Android 15+ 对非受信任 `NotificationListenerService` 自动脱敏通知中的一次性验证码 | Kotomo 在本地维护 Keystore 硬件密钥加密的剪贴板历史（`clipboard.md`），严格跳过 `EXTRA_IS_SENSITIVE`，且仅从用户主动复制的文本中提取验证码，绝不申请通知监听权限 |
| 在 `InputMethodService` 窗口中挂载 `ComposeView` 必须自行提供 `LifecycleOwner` 与 `SavedStateRegistryOwner`；Android 11+ `InlineContentView` 表面默认置于顶层，易遮挡普通弹出层 | `KotomoService` 在输入根视图挂载生命周期与状态注册表宿主，并在按键预览、长按弹窗、详情栏或快捷粘贴条显示时自动隐藏 `InlineContentView` |
| `InputConnection.sendKeyEvent` 向焦点视图派发携带修饰键状态的 `KeyEvent`（无法注入底层硬件扫描码或跨应用指针事件；未被宿主消费的 `KEYCODE_ESCAPE` 可能触发返回） | `PcInput` 完整合成带单击锁定/双击常锁/按住状态的 `KeyEvent` 序列，供远程桌面与终端应用消费 |
| Android 12+ `SpeechRecognizer.createOnDeviceSpeechRecognizer`（API 31）及离线模型下载 `triggerModelDownload`（API 33）必须在主线程携带 `RECORD_AUDIO` 调用；Android 14+（API 34）新增手写笔输入框直写会话 | `Voice.kt` 严格绑定系统设备端识别器（绝不回退至云端流式识别器）；`StylusInk.kt` 在本地已下载 ML Kit 手写模型时接管 API 34+ 手写笔直写 |

## ML Kit

| SDK 契约与限制 | Kotomo 集成方案 |
|---|---|
| ML Kit GenAI（`genai-proofreading` 与 `genai-rewriting` `1.0.0-beta1`、`genai-prompt` `1.0.0`）经系统 AICore 运行，强制要求调用方处于前台顶层 Activity（从 `InputMethodService` 直接调用会触发 `BACKGROUND_USE_BLOCKED`）且设备未解锁 Bootloader；校对与改写限 256 token 以内（支持英、日，不支持中文），Prompt API 限 4,000 token 以内 | 写作助手与日语词典 `AI Explain` 均在内存中交接至独立任务栈的前台 `AiActivity`（`taskAffinity=""`），超长文本按句号与换行分段（每段 `≤ 400` 字符），中文文本不进入校对与改写 |
| ML Kit `translate`（`17.0.3`，每语种约 30 MB）与 `digital-ink-recognition`（`19.0.0`，每语种约 20 MB：`zh-Hani-CN`、`zh-Hani-TW`、`zh-Hani-HK`、`ja`）可在输入法进程内直接通过 `RemoteModelManager` 管理模型；非英语语种对经英文中转（`中 ↔ 英 ↔ 日`）且中文固定输出简体 | 翻译面板与手写面板均在下载前明确告知模型来自 Google 及体积大小，仅在用户点击**下载**后获取，支持在设置中随时删除，且手写识别仅在允许个性化时传入光标前最多 20 字作为 `RecognitionContext` |
| ML Kit 官方数据披露页面载明 SDK 会收集自身运行诊断信息（应用包名与版本、配置语种、安装标识符、耗时与输入输出字节长度、错误码，其中 Translate 还会使用 Firebase Remote Config 与 Installations） | 在 `PRIVACY_POLICY.md` 与 `third-party.md` 中完整如实披露；`ai.enabled` 关闭期间（及用户未下载手写模型前）绝不创建对应 ML Kit 客户端 |

## 数据集特性

| 数据集契约与特性 | Kotomo 集成方案 |
|---|---|
| **JMdict**（`CC BY-SA 4.0`，EDRDG 许可；可单向兼容合入 `GPL-3.0`）要求在菜单可达的独立页面中为 EDRDG 署名、链接许可证并定期更新数据；`jmdict-simplified` 将常用度标签折叠为 `common` 并在 `languageSource` 中标明外来语语源 | 在 `build-lock.json` 中按发布包 SHA-256 锁定供 `CrossLexicon.java` 构建使用，并在手机端流式编译 `JMdict 常用词` / `JMdict 完整版` `.kdic` 参考词典包；在**设置 › 关于 › 数据来源**独立页面完整致谢并随每次版本发布同步更新 |
| **Unihan 18.0** 与 **OpenCC 日语新字体表**（`Unicode-3.0`、`Apache-2.0`）：日语新字体简化字可能与无关现代简体字碰撞（如日语 `芸` 对应繁体 `藝` 而非中文 `芸`），`kJapaneseOldVariant` 中有 62 项指向经 NFC 折回的 CJK 兼容表意文字，且历史词组写法（`世論` → `輿論`）与现代逐字读音不同 | `CrossLexicon.java` 预先过滤兼容区汉字，先匹配 OpenCC 词组表再取单字异体并集（同时保留历史读音 `yulun` 与字面读音 `shilun`），并对和制汉字（`込`、`峠`、`畑`、`辻`）采信 Unihan `kMandarin` 读音 |
| **CC-CEDICT**（`CC BY-SA 4.0`，MDBG）将 `ü` 记作 `u:`、专有名词拼音首字母大写、含 `xx5` 占位读音，且仅在固定网址滚动覆盖发布最新单文件 | 在 `build-lock.json` 中同时锁定文件头时间戳与 SHA-256（CI 缓存 `.deps/`，推进锁定时由构建工具自动原子重下并校验） |
| **Unicode Emoji 18.0 与 CLDR 49**（`Unicode-3.0`）：`cldr-json` 的键省略 `U+FE0F` 变体选择符，将单 Emoji（`annotations`）与肤色/ZWJ 组合序列（`annotationsDerived`）分拆存放，且日文关键词不带假名读音；`emoji-test.txt` 将多肤色序列紧跟在无肤色基字之后 | `EmojiData.java` 合并两份 CLDR 注解并在查不到时去掉 `U+FE0F` 重试，剔除纯色块 `Component` 组，结合 CC-CEDICT/Unihan 补齐中文拼音，结合 Mozc `dictionary_oss`（128.9 万词条，跨语言词库跳过纯假名词面碰撞）补齐日文假名与平文式罗马字索引 |
