# 架构决策记录

本文记录 Kotomo 的核心架构决策（ADR）、选型依据、工程权衡以及触发重新评估的条件。

| 编号 | 决策主题 | 状态 |
|---|---|---|
| ADR-001 | 语言引擎选型：`librime`、Mozc 与 AOSP LatinIME 建议核心 | 已采纳 |
| ADR-002 | 通过会话与棱镜 API 调用 `librime`，不引入自定义插件模块 | 已采纳 |
| ADR-003 | 使用 Mozc 自有 Bazel 工作区构建独立的日文引擎动态库 | 已采纳 |
| ADR-004 | 每个引擎编译为独立共享库，且仅导出 JNI 入口符号 | 已采纳 |
| ADR-005 | 键盘主视图与候选栏采用自定义 Canvas View；面板与设置应用采用 Compose | 已采纳 |
| ADR-006 | 中文方案数据在构建期预编译；设备端重部署在独立 `:deploy` 进程运行 | 已采纳 |
| ADR-007 | 在严格离线输入契约下接受 ML Kit 合并引入的联网权限 | 已采纳 |
| ADR-008 | 混合输入协调层作为第四个动态库，经纯 C 函数表调用各语言引擎 | 已采纳 |
| ADR-009 | 引擎 ↔ 应用快照采用自研带版本号的紧凑二进制格式 | 已采纳 |
| ADR-010 | 混合模式直接运行于原生协调层；组合期间的空格与回车按模式独立配置 | 已采纳 |
| ADR-011 | 可选词库直接从上游开源发布源下载并在设备端流式转换 | 已采纳 |
| ADR-012 | 个人词库提供可选密码加密，同时保留运行时纯文本表供日常无感输入 | 已采纳 |
| ADR-013 | 混合模式已学习读法提供基于 Android Keystore 密钥的可选加密 | 已采纳 |
| ADR-014 | 手写输入采用 ML Kit 设备端数字笔迹识别 | 已采纳 |
| ADR-015 | 语音输入仅调用 Android 系统设备端 `SpeechRecognizer` | 已采纳 |
| ADR-016 | 中文模式采用 `librime` 邻键搜索而非触控坐标纠错 | 已采纳 |
| ADR-017 | 中文写作与日语词汇解释使用设备端 Gemini Nano Prompt API | 已采纳 |

## ADR-001 语言引擎选型

**决策。** 中文转换采用 `librime` 搭配 `luna_pinyin` 朙月拼音方案（`rime-luna-pinyin`，LGPL-3.0），并在构建期由 `tool/BuildRimeDict.java` 合入 `rime-ice`（`8105`、`base`、`ext`）中 `weight ≥ 100` 的高频现代词汇；日文转换采用 Mozc 搭配自研 C++ 转换器胶水层；英文纠错与联想采用 HeliBoard 维护的 AOSP LatinIME 原生建议核心，搭配 Leipzig/AOSP `en_US` 二进制词典；简繁及台湾、香港、日语新字体字形转换采用 OpenCC。

**原因。** 三个引擎均为各自语种成熟且久经检验的开源方案，均可稳定交叉编译至 Android NDK（[upstream.md](upstream.md)），使 Kotomo 能够将自研 C++ 工程精力集中在三语统一候选网格、跨语言词库与跨引擎校准整句解码器上。

中文方面，单用 `luna_pinyin` 的原词典会漏掉“大模型”“松弛感”等常用新词。对照时，用 `core/rime/stage-data.cmake` 在独立目录中准备相同方案，跳过合并现代词汇的步骤，直接运行 `kotomo_rime_prebuild`。两组使用全新的用户目录和相同的转换语料、拼写规则、表情索引及语言权重，同时比较原有词语的名次、新词覆盖率和误提情况。

**重新评估条件。** 转换语料库实测证明另一套开源方案或引擎具有显著优势，或某一上游项目停止维护。

## ADR-002 通过会话与棱镜 API 调用 librime

**决策。** `core/rime/` 直接通过 `rime_api.h`（`process_key`、`set_input`、候选迭代、`select_candidate`、`get_commit`）驱动 `librime`，并只读内存映射已部署方案的 `Prism` 双数组字典树（`rime_spellings.h`）切分前缀拼音音节，不注册自定义 `librime` 插件模块（`register_module`）。

**原因。** 主机实测单次前缀查询耗时仅约 `0.2 ms`，配合只读映射棱镜拼写表，混合协调层无需侵入修改 `librime` 内部源码即可与中文模式的模糊音、双拼与纠错规则保持百分百一致。

**重新评估条件。** 协调层需要读取 `librime` 内部词图（lattice）中超出 N-best 权重与来源类型之外的细粒度边信息，或真机单片段延迟超出预算。

## ADR-003 Mozc 的独立 Bazel 构建

**决策。** Mozc 与 Kotomo 的 C++ 胶水层（`core/mozc/`）通过 `scripts/build-mozc.sh` 复制到独立工作目录中，使用 Mozc 原生 Bazel 构建系统（传入 `--nocheck_visibility`）编译为 16 KB 页对齐的 `libkotomo_mozc.so` 与 `mozc.data`，安装至 `build/mozc-prebuilt/` 并与 `build-lock.json` 中的 SHA-256 比对，`third_party/mozc` 子模块保持零修改。

**原因。** Mozc 仅支持 Bazel 构建，且混合整句固定片段转换所需的底层转换器接口（`Converter::ApplyConversion`、`DictionaryInterface::LookupExact`）属于工作区内部目标，无法从外部 CMake 工程直接链接。

**重新评估条件。** 上游 Mozc 官方支持嵌入式 CMake 构建目标，或 CI 中的 Bazel 构建开销成为发布瓶颈。

## ADR-004 单引擎单共享库与 JNI 符号隔离

**决策。** `libkotomo_rime.so`、`libkotomo_mozc.so` 与 `libkotomo_english.so` 编译为彼此独立的 16 KB 页对齐动态库，并通过链接器版本脚本严格限制**仅导出**各自的 `Java_com_yuanzhe_kotomo_engine_*` JNI 函数符号。

**原因。** `librime` 依赖 Boost、LevelDB、`marisa-trie`、`yaml-cpp` 与 OpenCC，而 Mozc 在 Bazel 中自带 Abseil 与 Protocol Buffers；隐藏全部非 JNI 内部符号可彻底杜绝 C++ 依赖库之间的 ODR 与 ABI 符号冲突。

**重新评估条件。** 除非未来所有引擎统一到同一套密封构建系统与同一套第三方 C++ 依赖版本之下。

## ADR-005 自定义 Canvas View 与 Jetpack Compose 分工

**决策。** 对延迟最敏感的键盘按键区（`KeyboardView`）与候选栏（`CandidateBar`）使用直接绘制在 `Canvas` 上的自定义 Android `View`；按需展开的面板（Emoji、剪贴板、全部候选、片段编辑、日语词典与活用变形、快捷设置、离线翻译、手写、语音）及设置应用全部使用 Jetpack Compose 与 Material 3（由 `KotomoService` 在输入法窗口树上挂载所需的 `LifecycleOwner` 与 `SavedStateRegistryOwner`）。

**原因。** 折叠屏真机实测表明，自定义 Canvas 按键绘制延迟为 `p95 19–21 ms`，而复杂 Compose 面板首帧组合耗时约 `73 ms`——后者非常适合二级功能面板，但不适合逐键高频重绘路径。

**重新评估条件。** 性能剖析显示任一界面超出其帧时间预算。

## ADR-006 构建期预编译中文数据与独立 `:deploy` 部署进程

**决策。** 发布包与 CI 在构建期于 Linux 主机上预先编译 `librime` 棱镜与词表二进制文件（`scripts/prebuild-rime.sh`），手机安装后解压即用，首次打字零编译等待。当设备端确需重编译方案（开关模糊音、切换双拼、开关中文按键纠错或启用大型编译词包）时，由 `RimeDeployService` 在独立的 `:deploy` 进程中编译至暂存目录，期间主键盘继续使用旧构建正常打字，完成后原子换入新构建。

**原因。** `librime` 全新同步部署耗时 `5–15 s`、峰值内存约 `294 MB`，且部署期间同一进程会拒绝打开会话；进程级隔离既保证了打字不中断，也保护了输入法常驻内存。

**重新评估条件。** 上游 `librime` 支持非阻塞增量内存棱镜热更新。

## ADR-007 接受 ML Kit 合并引入的联网权限

**决策。** Kotomo 声明 `ACCESS_NETWORK_STATE` 以按网络条件调度 Android 任务，并通过 `RECEIVE_BOOT_COMPLETED` 在重启后保留定期任务。`INTERNET` 和 AICore 服务绑定权限由 ML Kit 合并引入。Kotomo 通过 HTTPS 下载用户确认的词库与字体、按授权更新已安装的词库，并执行用户配置的 WebDAV 同步。

**原因。** 在标准安装包内完整提供离线翻译、手写笔迹识别与设备端 Gemini Nano 写作助手，同时严守 `PRIVACY_POLICY.md` 中的离线输入与零文本上传契约。

**重新评估条件。** 需要单独构建剔除闭源 ML Kit 依赖的纯开源发行变体（如面向 F-Droid 分发）时，拆分为独立构建变体。

## ADR-008 混合输入协调层所在的动态库边界

**决策。** 混合输入协调层（`core/mixed/`）编译为第四个独立共享库 `libkotomo_core.so`，不直接链接任何语言引擎。初始化时，`Rime.api()`、`Mozc.api()` 与 `English.api()` 各自经 JNI 返回一张带版本号的静态纯 C 函数指针表地址，由 `Core.open` 交由 `libkotomo_core.so`（`core/mixed/device/api_engines.h`）直接跨库间接调用。

**原因。** 若将协调层写在 Kotlin 层，每次按键会产生多次 JNI 往返与托管堆对象分配；若将所有引擎静态合并进单个 `.so`，则会打破 ADR-003 与 ADR-004 的构建与符号隔离。传递带版本号的 C 函数表兼顾了符号隔离、每键单次 JNI 跨界、主机 JVM 语料测试零差异复用以及缺失单引擎时的平滑降级。

**重新评估条件。** 未来 Android 动态链接器或 CFI 策略对跨库函数指针调用施加额外限制。

## ADR-009 二进制快照协议格式

**决策。** 请求（`"KR"`）与候选快照（`"KS"`）采用手写且带全量边界校验的小端序紧凑二进制编码格式跨越 JNI（[engine-contract.md](engine-contract.md)），并携带单调递增的 `generation` 与 `stage`。

**原因。** 彻底消除逐键 JSON 解析开销，同时避免在 `libkotomo_mozc.so` 内部隐藏的 Protobuf 之外再重复引入第二份 `protobuf-lite` 运行时依赖，双端编解码器代码精简且易于穷举测试。

**重新评估条件。** 快照结构演进出大量嵌套可选字段导致手写编解码维护成本上升时，可在递增 `kContractVersion` 后平滑替换为零拷贝二进制协议。

## ADR-010 混合模式组合期间的空格与回车行为

**决策。** 混合模式直接基于原生 C++ 整句协调层构建，且混合、中文、日文三种模式在组合期间的**空格**、**短按回车**与**长按回车**行为均可按模式独立配置，默认配置如下：

| 输入模式 | 默认空格（`<mode>.space`） | 默认短按回车（`<mode>.enter`） | 默认长按回车（`<mode>.enter_long_press`） |
|---|---|---|---|
| 中文 | `commit_first`（可选 `next`） | `shown`（可选 `first`） | `first`（可选 `shown`、`off`） |
| 日文 | `next`（可选 `commit_first`） | `shown`（可选 `first`） | `first`（可选 `shown`、`off`） |
| 混合 | `separate`（可选 `commit_first`、`next`） | `first`（可选 `shown`） | `shown`（可选 `first`、`off`） |

**原因。** 混合整句输入（如 `chidai ni kai ni ikou`）需要空格作为句内分词提示而不提前打断整句；中文与日文模式则分别延续各自用户群最习惯的“空格上屏首选”与“空格选词转换”。短按与长按回车成对互补，使“转换首选”与“原样字母上屏”均能一键完成。

**重新评估条件。** 单语日文模式未来迁入协调层并支持句内空格分词边界时，可同步开放 `separate` 选项。

## ADR-011 词库直接取自上游发布源并在设备端转换

**决策。** Kotomo 直接通过 HTTPS 从发布方下载词库发行包和原始数据，按 GitHub 公布的摘要或预先固定的文件哈希校验，在设备上完成转换。大型中文词库由 `:deploy` 进程编译，英日词库使用独立的内存映射索引。用户确认包含自动更新的联网说明后，Android 持久化任务才会检查符合条件的已安装词库。

**原因。** 零后端运维与托管签名负担，词库内容紧跟上游更新，且手机端运行与主机测试完全一致的 Kotlin 校验转换代码。

**重新评估条件。** 上游仓库发布结构变更，或未来日文/英文运行时大词库需要移动端难以承担的重型预编译格式。

## ADR-012 个人词库的可选密码保护机制

**决策。** 提供默认关闭的个人词库密码保护开关，开启后以用户密码经 `PBKDF2-HMAC-SHA256`（600,000 次迭代 + 16 字节随机盐）派生密钥，用 `AES-256-GCM`（`KDIC` 容器 v1）加密存储 `user.kenc`、`user.prev.kenc` 及导出文件。输入法进程重启后，词库管理页默认锁定，但上次解锁写出的 `librime` 纯文本表（`custom_phrase.txt`、`kotomo_low.txt`）保留在私有目录以维持正常打字；用户点击**立即锁定**时当场清空运行时表，直至再次输入密码解锁。

**原因。** 在保护静态词库全量元数据、历史回滚副本及外部导出备份文件的同时，避免因 Android 频繁回收后台输入法进程而迫使用户反复输入主密码才能打字。

**重新评估条件。** 用户需要增加“每次进程重启同步清空运行时打字词表”的高安全选项。

## ADR-013 已学习读法采用 Android Keystore 可选加密

**决策。** 提供可选开关 `privacy.learned_encrypted`，开启后使用不可导出的 Android Keystore `AES-256-GCM` 硬件密钥 `kotomo_learned` 将混合模式学习记录加密保存为 `files/keyboard/learned.kenc`（`KLRN` 容器 v1），同时仍允许用户在**设置 › 隐私 › 查看已学习内容**中手动导出和合并导入明文带版本 JSON。

**原因。** 已学习读法在每次打字选词时都需自动读写，采用 Keystore 硬件密钥无需用户输入密码即可在进程重启后透明解密，兼顾静态落盘保护与无感输入体验。

**重新评估条件。** 用户希望在单独导出学习记录 JSON 时也支持独立密码封装（完整 `.kbak` 备份已支持密码加密）。

## ADR-014 采用 ML Kit 数字笔迹识别实现手写输入

**决策。** 中文（`zh-Hani-CN`、`zh-Hani-TW`、`zh-Hani-HK`）与日文（`ja`）手写输入——涵盖键盘手写板及 Android 14+ 输入框手写笔直写——采用 ML Kit 设备端 `digital-ink-recognition`，各语种约 20 MB 的识别模型仅在用户确认提示并点击**下载**后按需获取。

**原因。** 支持整行多字连续手写并利用光标前文上下文（`RecognitionContext`）提升准确率，无需在基础 APK 中捆绑数十 MB 模型，也不引入许可证存疑的第三方笔迹模型。

**重新评估条件。** 出现许可证清晰且支持高精度多字连写的纯开源中日手写识别引擎（或构建无 ML Kit 变体时）。

## ADR-015 语音输入仅调用系统设备端语音识别服务

**决策。** 语音输入仅调用 Android 12+ 的 `SpeechRecognizer.createOnDeviceSpeechRecognizer`，仅在用户打开语音面板时按需请求 `RECORD_AUDIO` 麦克风权限，并在缺失离线语言包时经用户确认后触发系统离线模型下载（Android 13+ `triggerModelDownload`），绝不调用可能将音频流式上传云端的默认识别器。

**原因。** 不向 APK 增加上百 MB 的离线声学模型体积，且确保语音音频全程留在操作系统本地识别服务内部。

**重新评估条件。** 为不支持系统设备端语音识别的机型选定模型许可证完全合规的开源离线语音引擎（如 `sherpa-onnx` 或 `whisper.cpp`）。

## ADR-016 中文模式采用 librime 邻键搜索而非触控坐标纠错

**决策。** 全拼中文模式使用 `librime` 内置的 QWERTY 邻键拼写搜索（`translator/enable_correction`，对应开关 `chinese.key_correction`，默认开启并写入预编译共享数据 `core/rime/data/kotomo_fuzzy.yaml`），将修正后的候选排在同长度精确音节匹配之后；混合模式则由协调层按触控二维落点坐标做边缘邻键纠错。

**原因。** 中文模式将按键直接交给 `librime` 会话处理，借助内置邻键搜索无需额外引擎调用即可纠正正中误触相邻键的情况（如 `nohao` → `你好`），且全量转换语料零回退。

**重新评估条件。** 单语中文模式未来统一迁入混合协调层或引入按键盘实际几何坐标加权的邻键模型。

## ADR-017 通过 Gemini Nano Prompt API 提供设备端日语词义解析

**决策。** 当 `ai.enabled` 总开关开启且处于非敏感、非直输、非锁屏及非无痕输入框时，日语词典详情面板（`FormsPanel` → `Dict`）提供内联 `AI Explain` 按钮，点击后跳转至前台 `AiActivity`（`AiExplainScreen`），通过 `com.google.mlkit:genai-prompt` 调用设备端 Gemini Nano 生成简体中文、繁体中文、英文或日文的词义、语感辨析与例句。

**中文写作。** 用户选择操作后，简体和繁体中文写作复用同一前台客户端。英文和日文仍使用专用校对和改写接口。只有用户确认后，键盘才会收到所选建议的正文。

**原因。** 专用接口未列出中文，也无法针对原句解释词义。前台提示可以指定字形和风格，无需网络服务，也不占用打字路径。设备的能力检查无法判断语言质量，因此必须保留预览和撤销。

**重新评估条件。** 获得许可证完全合规的高质量开源中日双语详尽词典数据源，或 AICore 变更前台运行与配额限制。
