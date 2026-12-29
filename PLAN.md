# PLAN：Kotomo — Android 中英日三语言智能输入法

> 交付对象：负责实施的 Coding Agent。
>
> 目标：一款本地优先的 Android 输入法。中文拼音、英文和日语罗马字在同一个键盘中输入；混合模式下不必切换语言、不必加分隔，就能连续输入整句，得到正确的中文、英文或日文句子。
>
> 路线：中文复用 librime，日文复用 Mozc，英文复用 AOSP LatinIME 的原生建议引擎，简繁转换复用 OpenCC；自研的是整句混合协调层（候选网格、跨语言片段、整句解码、统一候选）和跨语言词库。AI 只处理用户主动交给它的文本，不进入按键路径。

- 本版写于 2026-11-09，重写了 2026-11-04 的计划：需求与设计决定全部保留（来源是用户的草案 Draft 2.0，对应关系见附录 A），章节编号 §1–§18 不变（源码注释与文档按编号引用它们）；改动的是现状、顺序和结构。
- 怎么读：**§0 是现状与唯一的工作队列**，接手时只需要先读它；§1–§5 是约束与设计；§6–§12 是按阶段排列的需求，每节带"现状"；§13–§18 是验收、隐私、许可证、风险与交付规则。
- 与 `doc/` 的分工：已经实现的东西以 `doc/en-us/` 为准（`AGENTS.md` 的阅读顺序）；本文只管还没做完的部分，并在每次暂停或完成一个队列项时更新 §0。
- 现状的依据：2026-11-09 对 `main`（`5381ef6`）逐项读代码的核对，加上 `platform-notes.md` 里记录的运行结果。**核对时没有构建或运行任何东西**。2026-11-10 在新的 x86_64 Linux 开发机上恢复开发并完成了 Q0：从全新克隆构建出带日文的 APK，三个引擎的主机测试、单元测试、lint 与 S5 样本检查都重新运行过（`platform-notes.md`）。凡写"读代码判断"的，都还需要一次真实的运行来确认。

## 0. 现状与工作队列

**本轮发布版本为 `v0.4.1`（`versionCode` 17）。** 本轮按 `design/Kotomo-Settings.html` 核对原生设置与键盘预览，验收同系列词库的批量下载和分支偏好，以及中英日六向离线查词与收藏。具体行为见 `doc/zh-cn/user-guide.md` 和 `doc/zh-cn/dictionaries.md`。跨屏重建与混合输入的验收范围见 §0.3 的 Q13。已实现的引擎交接、隐私和排序规则见 `doc/zh-cn/platform-notes.md` 和 `doc/zh-cn/engine-contract.md`。

Q11 的前文、学习和隐私验收见 [§9.11](#911-前文与个人选词)，Q12 的候选质量与整句排序验收见 [§9.12](#912-候选质量与混合整句排序升级)。

**接手从这里开始：**

1. 读 `AGENTS.md`，再读本节（§0）和 §2.5 的待定事项。本文有一千多行，其余章节在做到对应的队列项时再读，不必一次读完。
2. Q0–Q10 的历史进度见 §0.3。当前版本与关卡状态见 §0.1，G1 真机回报用 `tests/device/checklist.md`。最终完成清单（§18）以模拟器验证为准（用户 2026-11-11 决定），真机指标仍须实测。从全新克隆构建的步骤在 `development.md`。
3. 范围（用户 2026-11-11）：按 §0.3 的顺序做完整个队列（Q2–Q10），直到 §18 的最终完成清单全部勾选。只有用户能做的（真机上的延迟与 Gemini Nano、G1 清单的逐条回报、§2.5 的待定事项、发布与版本号）记下来交给用户，不阻塞不依赖它们的项。每个队列项的"完成判据"或对应章节的验收就是该项的停止条件。做完后更新 §0.1 与该章节的"现状"，按 `AGENTS.md` 的模板报告。
4. 要实现 §14"敏感能力"表中的任何一项之前，先读那张表：能力和它的约束在同一个提交里完成。

### 0.1 一页现状

`v0.3.2` 采用契约第 13 版、英文 API 第 3 版、`LearnedFormat` v2、`KCOL` v1。下表为 `v0.1.0` 发布前的分层基线，之后三轮真机反馈记在 `tests/device/feedback-2026-11-13.zh-cn.md`。后续工作按 §0.3 查阅。

| 层 | 状态 | 一句话 |
| --- | --- | --- |
| 三个引擎的桥接（librime、Mozc、英文） | 主机 PASS；真机只有 librime PASS | 主机测试 35 + 11 + 13 项通过（2026-11-10）；Mozc 的 Android 库在本机重新构建，模拟器上日文能转换；Mozc 与英文引擎没有真机记录（§7） |
| 输入法外壳（键盘、候选栏、布局、输入框适配、设置应用） | 代码完成（P1 中不依赖协调层的缺口已全部补上，2026-11-11）；模拟器插桩 15/15；真机清单 0 行已记录 | 唯一留下的 P1 缺口是 §8.3 基础混合（决定 5）；`tests/device/checklist.md`（取代 p1-checklist，覆盖 G0–G5）等用户逐条回报 |
| 三种单语模式 | 能转换，模式切换已补齐 | 日文的预测与片段编辑、英文按键纠错、中文原样字母已做（2026-11-10）；模式的顺序、隐藏、按 App 固定与切换时保留组合已做（2026-11-11，§8.2）；单语语料 T01 19/19、T02 10/10、T03 14/15 |
| 混合模式 | 经 `libkotomo_core` 运行（Q7 的 A 项，2026-11-11）；模拟器 PASS，真机 NOT_RUN | 模拟器 `MixedTypingTest` 12/12；每键一次 JNI、契约第 4 版；候选栏显示跨语言日文候选的读音，日文模式经协调层取跨语言候选（B 项）；片段面板里可改单个片段、提交到某个片段为止、恢复输入，整句提交后退格撤销（C 项，2026-11-12）；按键纠错、前文语言与读法学习已做（D 项，2026-11-12，契约第 5 版；英文与罗马字的拼写纠错、自动造词未做）；两阶段回答、引擎问答缓存与一轮代价校准已做（E 项，2026-11-12，契约第 6 版）；`pinyin_to_katakana` 没有读取方（无数据） |
| 协调层与整句转换（产品的核心，§5） | 已接入设备（第四个库 `libkotomo_core.so`，经三张函数表调用各引擎，2026-11-11） | 混合语料 26/26（T04-002 暂删），§13.2 全部达到名次（四行恰在上限，代价未校准）；只有阶段 0，按键坐标已传入未使用；ADR-008 至 ADR-010 已由用户追认（2026-11-11） |
| 跨语言词库 | 生成器与运行时格式完成（`cross.klx`，从 APK 中映射，Q7） | 样本 34/34（§5.9）；41.6 MB 不压缩存放，体积已由用户追认（2026-11-11）；格式见 `lexicon-format.md` |
| 模糊音 | 代码完成；主机 PASS，模拟器 PASS | 11 条规则各一个开关；主机 `FuzzyRimeTest` 3/3，语料 T08 32/32（决定 16 的不连带已修正，Q8 的 D 项，2026-11-11）；模拟器 `FuzzySettingsTest` 3/3（2026-11-11；部署完成后的交接曾会把已关闭规则的构建换回，已修正）；真机 NOT_RUN（§9.6） |
| 词库系统 | 引擎侧完成；应用侧代码完成，主机 PASS，模拟器 PASS | 单元测试、`DictionaryRimeTest`、`DictionaryPacksTest`；模拟器 `DictionaryKeyboardTest` 2/2 与截图（2026-11-11）；可下载的词库直接取自数据源、在设备上转换（13 个，Q6，ADR-011），模拟器上真实下载并打出（§10.5） |
| 剪贴板与验证码 | 完成（Q6，2026-11-11；Q8，2026-11-13） | 按 App 控制、历史页的搜索、分类、编辑、批量删除与快捷短语已做；复制的验证码在快捷输入条上提供（CLIP-27），模拟器 `ClipboardAppTest` 2/2；从通知读取验证码按用户 2026-11-13 的决定不做（§2.5 决定 14） |
| 写作助手（AI） | 真机已测试可用（Galaxy Z Fold8，2026-12-06） | 校对与重写（Gemini Nano）在前台 `AiActivity` 页面运行、翻译在键盘面板中经 ML Kit 设备端运行，两者均已在 Galaxy Z Fold8 上测试可用；模拟器上另有真实下载与翻译测试（`TranslateTest` 3/3，2026-11-13）；不支持 Gemini Nano 的真机降级表现尚未在硬件上核对；在线 AI v0.1.0 不做（用户决定 2026-11-13）（§11.3） |
| PC / 远控布局 | 代码完成；主机 PASS，模拟器 PASS（2026-11-11） | 远程桌面、终端类 App 里经 `sendKeyEvent` 发 PC 键与组合键（§10.11） |
| 主题编辑器、Emoji 样式包、备份、同步 | 代码完成，模拟器 PASS（Q9，2026-11-13） | §11.4–§11.7 的"现状"；在线主题、Twemoji、增量备份未做，同步没有在真实 WebDAV 服务器上验证 |
| P5 | 外接键盘、手写（含手写笔）、语音（只用设备端识别器）完成；模拟器 PASS，语音识别与真机 NOT_RUN（Q10，2026-11-13） | 滑动输入、更多方案与语言、厂商兼容、在线社区未做，原因与选项在 §12 现状 |

| 关卡 / 验证项 | 状态 |
| --- | --- |
| S1、S2 | PASS（真机：Galaxy Z Fold，Android 17，release） |
| S3、S4、S5 | 主机 PASS；S3、S4 真机 NOT_RUN |
| S6 | 主机 PASS（2026-11-11） |
| S7 | PASS（真机：Galaxy Z Fold8，2026-12-06；前台界面方案，见 §7） |
| S8 | PASS（2026-11-12；有未核实项，见 `third-party.md`） |
| G0–G5 | NOT_RUN |

### 0.2 仓库、分支与环境

- 远端：私有 Gitea（`origin`）与公开 GitHub 仓库（`github`）。项目于 2026-11-04 停止并归档时，原公开仓库连同 CI 运行记录、产物（含预编译的 Mozc 库）、仓库机密与 Releases 一起删除；2026-11-10 恢复开发（§2.5 决定 1）。2026-11-14 用户决定重建公开仓库与 CI（决定 2）：`main` 同时推到两个远端，CI 在 `github` 上运行完整构建（`development.md`）。
- 分支：`main`。新的工作从 `main` 开分支，通过验证后合回。
- 开发机自 2026-11-10 起是一台 x86_64 Linux（Debian 13），带 JDK 21、Android SDK、NDK、Android 模拟器（Android 17，x86_64，16 KB 页）与 KVM；Gradle、librime 与 Mozc 的主机和 Android 构建都在这台机器上运行（`development.md`）。
- 不在仓库中的东西：

| 内容 | 状态 | 怎么办 |
| --- | --- | --- |
| 签名密钥 | 维护者把一份放在开发机上被忽略的位置（位置不写进仓库）；CI 的签名机密 2026-11-14 在新仓库重新设置 | 由它生成被忽略的 `key.properties`，本地 release 构建签名；Agent 不读取、不输出密码 |
| SDK 路径 | 环境变量 `ANDROID_HOME` | 不写 `local.properties` |
| 上游下载 | `.deps/`，按 `build-lock.json` 的哈希锁定 | 各脚本缺失时自动下载并校验 |
| Mozc 的 Android 库与数据 | `scripts/build-mozc.sh` 在本机构建；第一次构建与已删除的 CI 运行逐字节一致，胶水层加入预测与固定边界后 `build-lock.json` 记录的是新哈希，`fetch-mozc.sh` 对不上 | 已解决；改动 `core/mozc/` 后重新构建并更新哈希 |
| P1 真机检查结果 | 没有记录 | Q2 交付新的 APK 与清单 |
| 设计稿 | 已固化到 `design/`（入口 `design/index.html`） | 以仓库中的文件为准 |

**已删除的分支（2026-11-09，用户决定）。** 归档时留下的两个未合并分支 `p2/fuzzy-app-side`（模糊音）与 `wip/paused-2026-11-04`（模糊音、词库系统应用侧、S6 的接口草稿）已从远端删除，不再是任何工作的来源。它们由能力很弱的本地模型写成，从未构建：词库应用侧约 2700 行无法编译，仅靠阅读就找出 7 处编译错误和 5 处行为错误，连它的 31 个测试都没有运行过；要信任这些代码就得逐行重审，不比按设计重写省事。三项能力都从 `main` 按本计划的设计重写（§9.6、§10.5、§7 的 S6），设计与读那些代码时发现的陷阱都已记在对应章节，没有需要从分支找回的东西。

### 0.3 工作队列

唯一的执行顺序。前一项没有完成或没有被明确搁置之前，不开始依赖它的后一项；彼此不依赖的项可以由不同的 Agent 在各自的 worktree 中并行（Q3 的词库、Q5 的 S8、Q6 与主线互不依赖）。每完成一项，更新 §0.1 与对应章节的"现状"，并把长期有效的内容移入 `doc/`。

**Q0 恢复环境与构建途径。** **已完成（2026-11-10）**，证据在 `platform-notes.md`：

- 在 x86_64 Linux 开发机上从全新克隆：子模块、`fetch-boost.sh`、`prebuild-rime.sh`、`build-mozc.sh --abi host --abi arm64-v8a --abi x86_64`，再用 `KOTOMO_REQUIRE_MOZC=1 KOTOMO_REQUIRE_RIME_PREBUILT=1 ./gradlew check assembleDebug assembleRelease`。
- 主机测试：rime 35 + UTF 9 项、Mozc 7 项、英文 13 项全部通过；`CheckSamples` 34/34、反例 0/8；单元测试 87/87；lint 无错误；`CheckDocs` 通过。
- Mozc 的 Android 库与数据在本机构建，SHA-256 与 `build-lock.json` 中已删除的 CI 运行逐字节一致；`build-mozc.sh` 现在先取 NDK 再运行 Bazel（同一服务进程里后取的 NDK 不会被注册），并把产物放进 `build/mozc-prebuilt/`、与锁定的哈希比较。`fetch-mozc.sh` 保留，CI 重建后再用。
- 上游：Gradle 9.9.1、AGP 9.5.1；CC-CEDICT 与 JMdict 的锁定移到最新；其余已是最新（`version-history.md`）。
- release APK 用维护者的密钥签名；模拟器（Android 17，x86_64，16 KB 页）上安装、选为键盘，日文模式能转换（`watashiwanihonjin` 首选「私羽日本人」，即 §13.2 已知的助词差距）。
- CI：2026-11-14 在公开仓库上重建（决定 2），推送触发的 `Build` 作业全部通过（主机测试、整套语料 0 回退、签名的 release APK）；手动触发的模拟器插桩测试 107 项中 5 项失败，都是 Mixed 模式的整句（`platform-notes.md`）。

**Q1 文档与实现对齐。** **已完成（2026-11-10）。**

- `platform-notes.md` 与 `development.md` 已随 Q0 按 2026-11-10 的运行改写（rime 主机检查 35 项、单元测试 87 项、本机构建 Mozc、模拟器）。
- 决定 10 按默认（接受现状）记为 ADR-007；用户要求不含 ML Kit 的构建时再拆变体。
- `doc/en-us/decisions.md` 已建（2026-11-10）：ADR-001 至 ADR-007 记录引擎组合、librime 的调用深度、Mozc 的构建方式、每引擎一个库、View 与 Compose、预编译数据与部署进程、联网权限。存储方式待决定 7，协调层的位置与快照格式随 Q4。

**Q2 补齐 P1，取得 G1。** 依赖 Q0。**2026-11-11：P1 中不依赖协调层的项全部完成，G1 待用户真机回报（NOT_RUN）。**

- ~~转换语料与运行器（§13.3、§17）~~ **已完成（2026-11-10）**：`tests/conversion/corpus.tsv` 58 行（T01–T07，§13.2 全部用例与 §2.3 的示例，每项能力都有反例），`run.sh` 在主机 JVM 里经应用自己的引擎外观与候选组装（`Candidates.kt`）运行，与 `baseline.tsv` 逐行比较、回退即失败。首次运行 37/58：T01 13/13、T02 10/10、T03 10/11（T03-001 的助词差距），混合 4/24（混合模式等同中文）。
- §8 各节的缺口：~~英文按下坐标传给引擎；日文的文节调整、预测、候选读音与"日文不可用"的提示；`TextAttribute` 用到日文并标出选中片段；中文里英文原样作为候选与拼写纠错；无学习标记的输入框能输入中文和日文而不学习，并补上 T12 测试~~（2026-11-10 完成，提交 `4d5d04f`、`cc667e0`、`b4f8172`、`c67ebf7`）。**剩下，按此顺序：** ~~模式的顺序、隐藏、按 App 固定与切换时保留组合（§8.2、§2.3）~~（2026-11-11 完成）；~~Emoji 面板的搜索与常用~~（2026-11-11 完成）；~~清除学习数据（§8.8）~~（2026-11-11 完成）；~~单手模式宽度可调并按设备与方向记忆（§8.10）~~（2026-11-11 完成）。
- ~~已知的测试缺口：日文片段面板（选段、缩短、延长、回车提交）只有模拟器截图核对，没有插桩测试。~~ 2026-11-11 补上插桩测试（`japaneseSegmentPanelShortensLengthensAndCommits`）。
- ~~§0.5 的偏差中归入本项的部分：按 App 记忆与 Emoji 最近使用改为带版本的格式（适合与模式的按 App 固定一起做）。~~ 2026-11-11 完成（`files/keyboard/memory.json`）。
- §8.3 基础混合模式按决定 5 处理。
- 2026-11-11 逐节核对 §8.1–§8.10：除 §8.3（决定 5）与 §8.9 的 CI（决定 2）外没有剩下的缺口；§8.10 的折叠屏内外屏与真机延迟只能由 G1 清单回报。
- ~~首批候选延迟：解释 120–130 ms 的构成（中文每键 5 次 JNI 是已知的一项），能在外壳内改进的先改进，剩下的记录为差距。~~ 2026-11-11：S1 的数字从手指按下计时，含手指在键上停留的时间（按键在抬起时才生效）；诊断页改为从按键生效计时，并新增"每键的引擎耗时"。模拟器上的构成（只作分析）：输入分发 3–9 ms、主线程 2–9 ms、引擎往返 10–40 ms（librime 本身 p50 2 ms）、等待下一帧 40–100 ms（模拟器渲染慢）。外壳内已改：每字母 JNI 6 → 5 次、每次刷新少读一次窗口尺寸、属性未变不重绘。差距：每键一次 JNI 属于 Q4 的契约；真机数字待用户用新 APK 回报（`platform-notes.md`）。
- ~~更新 `tests/device/checklist.md`，交付一个 release APK~~ 2026-11-11：清单按新功能更新（46 行），release APK 由 `f5e532f` 构建并签名，模拟器冒烟通过（`platform-notes.md` 记有 SHA-256）。**待用户**：在真机上逐条回报清单后判定 G1，通过后版本升到 0.1.1（发布由用户决定）。

**Q3 模糊音与词库系统应用侧。** **代码完成（2026-11-11，`ebac180`、`737273e`），主机与模拟器验证通过**；真机待 G1/G2 的清单。语料整体 75/97（2026-11-11 重跑，0 回退）。剩下的只有在线部分（决定 2、9、10）与 §0.5 记下的偏差。

- 中文模糊音（§9.6 的设计与实现时注意的事项）。
- 词库系统应用侧（§10.5 的设计与实现时注意的事项）。

**Q4 S6：协调层的主机原型、契约与 ADR。** **已完成（2026-11-11，末端 `ac6abd8`）**：混合语料 23/24，§13.2 全部达到名次；契约第 1 版（`engine-contract.md`）与 ADR-008 至 ADR-010 待用户追认。差距：T04-002 没有数据来源、代价未校准、设备侧在 Q7。依赖 Q2 的语料；设备侧的方案依赖决定 4。

- 在 `core/mixed/` 实现 §5.2–§5.4 的最小协调层与主机测试（§7 的 S6 设计要点）；主机上调用 Mozc 需要一个小的行服务，并让 `scripts/build-mozc.sh` 构建它。
- 在主机上运行 §13.2 的用例与单语基线，输出前 k 名与差距报告。
- 把引擎 ↔ 应用契约（§4.4）写入 `doc/en-us/`，在 `AGENTS.md` 的"Where to read what"加一行；ADR 记录协调层的位置与快照格式。

**Q5 G0 的其余部分。** S3、S4 的真机结果随 Q2 的 APK 用诊断页自检取得；S7 需要一台支持 Gemini Nano 的真机，Agent 拿不到：功能做完后交给用户测试（2026-11-10）；S8 已完成（2026-11-12，`third-party.md` 的"来源审查"）。全部完成后判定 G0，通过后才开始 Q7 的整句实现。

**Q6 词库数据与剪贴板余项。** **2026-11-11：A（词库直接取自数据源，`95f5b1d`）、B（剪贴板余项，`1c5b0f6`）、C（词库页界面重建，`6eda596`）、E（密码保护）完成；D（模糊音决定 16）在 Q6 受阻，已于 Q8 修正（2026-11-11）；从通知读取验证码按用户 2026-11-13 的决定不做（§2.5 决定 14）。** 词库数据（§10.5）：用户 2026-11-11 决定不自建托管，改为从数据源直接下载、在设备上转换（ADR-011），见 §10.5 词库数据的"现状"；之后依次为剪贴板余项、C（词库页界面重建）、D（模糊音决定 16）、E（用户词库的可选加密）。

**Q7 P2 核心混合输入（§9）→ G2。** 依赖 G0 与 G1。顺序：协调层接入设备（契约的两侧）→ §9.1–§9.4 → §9.5 → §9.7–§9.10 与日语的等价写法。**2026-11-11：A 项（协调层接入设备）完成**：`libkotomo_core.so`、契约第 2 版（`engine-contract.md`）、`Core.kt` / `Snapshot.kt`、`ime/MixedEngine.kt` 与输入法服务的混合路径；主机与模拟器（Android 17，x86_64，16 KB 页，debug）全量验证通过，数字在 `platform-notes.md`；真机全部 NOT_RUN。**B 项完成（2026-11-11）**：歧义语料、候选栏的日文读音、日文模式经协调层（契约第 3 版）。**C 项完成（2026-11-12）**：§9.5 局部修改与撤销（契约第 4 版），主机与模拟器验证通过，真机 NOT_RUN。**D 项完成（2026-11-12）**：§9.7–§9.10（契约第 5 版；各节的"现状"列出没有做的部分），主机与模拟器验证通过，真机 NOT_RUN。**E 项完成（2026-11-12）**：§5.5、§5.3（契约第 6 版；现状写在两节里），主机与模拟器验证通过，真机 NOT_RUN。

**Q8 P3 的其余部分（§10）→ G3**，含用户 2026-11-11 加入的 PC / 远控布局（§10.11）。**2026-11-11 进行中**：D（模糊音不连带，`7aefc78`）、§10.8 的智能引号与成对括号（`89ab0c9`）、§10.11 PC / 远控布局（`68556de`）已完成并在模拟器验证；其余各节逐项核对的结果在 §10 各节"现状"。**2026-11-13**：§10.10、§10.9（除九宫格）、§10.8、§10.4、§10.6、§10.11 的截图与字号、§10.1/§10.2（日文模式）、§10.3 完成并推送，模拟器全量插桩 63/63、语料 158/159 0 回退；中文九宫格与布局截图（§10.9）同日完成；G3 自检表在"G3 验收"一节：真机条目 NOT_RUN，G3 未判定。Q9 P4 的其余部分（§11）→ G4；其中 AI 部分只依赖 G1 与 S7，可以提前。**Q9 2026-11-13 代码完成（模拟器）**：翻译（§11.1）、主题编辑器（§11.4）、Emoji 样式包（§11.5）、备份（§11.6）、同步（§11.7）各一个提交，各节"现状"写明未做的部分；在线 AI（§11.3）v0.1.0 不做（用户决定 2026-11-13）；G4 的自检见 §11 末尾，真机项 NOT_RUN。Q10 P5（§12）→ G5 = 1.0。** **Q10 2026-11-13 代码完成（模拟器）**：外接物理键盘、手写面板、手写笔书写、语音输入、模拟器上的性能测量与平板截图各一个提交（另有九宫格与物理键盘的修正）；未做的与需要用户决定的写在 §12 现状；§18 的自检见该节末尾，G5 未判定。

**Q11 前文与个人选词（P2 / G2，兼顾 P1 / G1 单语输入）。** **2026-12-17：A1–E 全部实施并在主机、JVM 与 Android 16 模拟器验证通过；真机延迟/内存/R8/Gemini Nano/语音/手写笔仍为 `NOT_RUN`。** 依托 Q7 已有的协调层、两阶段快照和学习文件。补充排查发现学习加分能把前缀推到整句之前，因此先处理输入丢失和跨框问题，再修复计数。备份与同步按 P4 / G4 验收，手写与语音按 P5 / G5 验收。下表是执行顺序，编号对应 §9.11 的复现和验收用例。每个修复独立提交，上游升级单独验证（`35a80b5`）。

| 步骤 | 要交付的变化 | 完成判据（§9.11） |
| --- | --- | --- |
| A1 复现与隔离 | **已完成（`45ffdc1`、`3759e90`、`88220dc`）**。两条语料路径均传前文、记录 Stage 0/1 与指标、启用五项严格失败检查；已修复 Windows `SettingsRawTest` 替换存储、跨框撤销/陈旧回调、按 App 禁学与无痕前文隔离、快捷粘贴禁学核对与时间戳单调性 | T10-G01、T19-S01、T12-C01 主机 PASS；T12-C02/C03/C04 模拟器 `Q11RegressionTest` PASS |
| A2 保住全部输入 | **已完成（`c70caf3` 契约 v11、`aa56386`、`4fbdad1`、`8de1064`、`1a436a1`、`9dfcec0`）**。已实现阶段感知选择与拒绝错配不清空、前缀钳制在整句之后与标点余串保留、英文部分提交空格保留、日文 Emoji 独立开关与面板直索引、九宫格切出保留输入与多次空格/回车排队、近键纠错原拼写首选保护与原输入查表 | T09-P01/P03/P05 主机与模拟器 PASS；T09-P02、T08-P01、T09-P04 主机/JVM/模拟器 `MixedTypingTest` PASS |
| B1 让重复选择累积 | **已完成（`25c9b45`、`22a7c39`）**。保留小数 `strength` 与时钟回拨保护；新增 `CommitDelta` 增量撤销（恢复满额淘汰条目、保留后续手动改排/删除）并按 `epoch` 与输入框序号绑定；统一 `commitMixed` 与 `commitMixedPrefix` 的 `recordMixedCommit` 并在 `commitText` 成功时才记录 | T10-L01、T09-L01、T09-L02 JVM/主机与模拟器 PASS |
| B2 保护学习数据 | **已完成（`4e7d137`、`f18ba5e`、`21ae453`）**。`importRaw` 在写 DataStore 前整份校验版本/类型/范围/枚举；`LearnedFormat` 升至 v2（含 `strength`/`active_strength`/`default_strength`/`rank_utc_ms`/召回来源元数据、v1 迁移、拒绝 `{}` 与超 4 MB、256 读写同界、手动排序超 2000 整份拒绝、`rankUtcMs` 独立合并、单输入单固定）；`Backups` 撤销副本改用 Keystore AES-256-GCM（`KUND` v1）封装、写失败中止、`restoreExact` 精确撤销并保留失败模块；`LearningData.clearChecked` 同步清盘并擦除撤销副本中的 `learned`；`Sync.run` 上传记采样时间戳、下载合并单次 `restore` | T19-S02、T19-L03/L04 模拟器与 JVM PASS；T19-L01/L02/L05 JVM & `SyncDeviceTest` PASS |
| C 让常用词进入首批 | **已完成（`3e568be` 契约 v12、`27652a4`）**。`kLearnBatch` 与有序 `PersonalIndex`（空组合 0 引擎调用，主机 2000 条 647 µs / 单键 21 µs）；区分主动/默认强度（单次 −1200、重复平滑占比×`ln(1+a)` 上限 −9500、默认上限 −450）、`rawPattern` 隔离、`kSharedZhJa` 单次计数；`Coordinator::Convert` 首批截断前按 `same_lang_best` 锚定召回最多 4 条已验证整词（含固定首选第 1、受开关/屏蔽/锁定约束）；`LearnedPage` 支持全量搜索、筛选胶囊、200 条分页及四语资源 | T15-L01（主机 PASS，真机 p95 NOT_RUN）、T10-L02 至 L04 主机/实引擎重放/JVM PASS；`LearnedPage` 5 张截图目视通过（深浅色/四语/2.0x） |
| D 使用已经输入的内容 | **已完成（`60f1662`、`34468a2`）**。`ContextTracker`（32 UTF-16 内存窗口、首帧 `EditorInfoCompat` 初始化、按键路径零 `getTextBeforeCursor`、提交/撤销回滚、光标跳转清空、输入框内短期共现计数）；`tool/BuildCollocations.java` 编译 `collocations.kcol`（`KCOL` v1，5.85 MB，115,403 前缀 / 437,466 条目，源自 `rime-essay`、OpenCC 与 Mozc 词典，无硬编码词条）；英文 C API 升至 v2（`bigram`）；`AnalyzeContextBias` 词元衰减语言偏置（尾随空格保留、句末重置、短缩写降权、按非跨语言歧义度缩放、不改写手动权重）；混合与单语模式接入静态搭配与输入框内共现重排；部分提交后余串立即刷新前文 | T10-C01 至 C04、T09-C01 主机与实引擎重放 PASS；`collocations.kcol` APK 无压缩映射模拟器 PASS |
| E 联想与验收 | **主机/模拟器已完成（`fb3b4ee`、`df24c39`、`Q11RegressionTest` 与本提交；真机项目 `NOT_RUN`）**。新增高置信空闲下一词建议（`Collocations.suggestNextWords` + `KotomoService.showNextWords`，空格/回车永不自动提交，移动光标/新按键/禁学立即清除）；补齐 `replaceAi`/`undoAi`（`T18-C01`）、手写/手写笔（`T22-C01`）与语音（`T23-C01`）跨框/权限/隐私复核；新增永久 `Q11RegressionTest`（9/9 PASS）；全量主机、Gradle `check`（356/365 PASS，9 主机跳过，0 失败）、lint、debug/release（R8）构建与 Android 16 模拟器（109/109 项通过，另 `HardKeyboardTest` 5/7 因 AVD `hw.keyboard=no`、`VoiceTest` 1/2 因镜像无语音模型）完成 | T10-N01、T19-S01 主机/JVM/模拟器 PASS；T18-C01/T22-C01/T23-C01 代码与受限框/权限守卫通过，真机 Gemini Nano/手写笔/语音识别 `NOT_RUN`；全量语料 JVM 312/313、协调层 138/138，0 回退、0 名次退步 |

**Q12 候选质量与混合整句排序升级（P2 / G2，兼顾单语候选质量；`v0.3.1` / `versionCode` 14）。** **2026-12-23：`Q12-U` 至 `Q12-F` 全部实施并在主机、全量语料、Gradle/R8 与 Android 16 模拟器验证通过；真机延迟/内存/签名 R8 与 G0–G5 仍为 `NOT_RUN`。** 在 `v0.3.0`（Q11 已完成输入完整性、隐私隔离、学习衰减修复、首批个人整词召回与首片段搭配）基础上，从“规则常数 + 单候选拼接”升级为“高召回三引擎 N-best 适配 → 跨语言词库分层 → 状态化束搜索 → 可解释跨引擎校准排序与句内接续模型 → 展示策略分离 → 增量网格与可中断细化”。每一步独立提交并通过整套语料对照，严禁针对单条用例硬编码（§13.3、§18）。完整设计见 [§9.12](#912-候选质量与混合整句排序升级)。

| 步骤 | 要交付的变化 | 完成判据（§9.12） |
| --- | --- | --- |
| U 上游同步基线 | **已完成（2026-12-22）**。独立提交升级 `librime` `1.18.0` → `1.19.0`（`49c36d6d`，补齐 `core/rime/jni/librime_compat.cc`）、CC-CEDICT `2026-12-22T09:02:27Z` 与 JMdict `3.6.2+20261221203755`，重建预编译数据、词库与 `build-lock.json`，未混入排序改动 | 主机全量测试（rime 2/2、english 13/13、mozc 19/19、mixed 11/11、`CheckSamples` 40/40 / 0/8）、`tests/conversion/run.sh`（JVM 312/313、协调层 138/138，0 回退 / 0 名次退步）及 `./gradlew check assembleDebug` 全量 PASS |
| A 评测归因与分层留出语料 | **已完成（2026-12-23）**。为 `Coordinator::Convert` / `Session::Handle` 增加零按键路径开销的可选 `ConvertTrace` 与 `DiagnoseFailure` 五类机理归因（`lattice_missing_edge`、`beam_pruned`、`finish_truncated`、`ranked_too_low`、`display_reranked`，另含 `negative_too_high`）；扩展 `CorpusEvaluator`、`ConversionCorpusTest`、`kotomo_mixed_corpus` 与 `tests/conversion/run.sh` 输出候选池召回率、Top-1/3/5、MRR、Stage-0 命中/翻转率与跨语言噪声率；新增物理隔离的 `calibration.tsv`（50 行）与冻结留出集 `holdout.tsv`（50 行，`holdout.sha256` = `a8325068…`，`--summary-only` 仅汇总）。冻结基线：校准集 32/50（Top-1 64.3%、Top-3 81.0%、pool 83.3%、MRR 0.7202、flip 5.4%），留出集 35/50（Top-1 58.1%、Top-3 83.7%、pool 83.7%、MRR 0.7054、flip 5.6%） | `T10-Q01` 主机 C++（`coordinator_test` 含六类归因、`core/mixed` 11/11）、JVM（`CorpusRunnerTest` + `ConversionCorpusTest`）与 `tests/conversion/run.sh` 全量 PASS；313 行原基线零回退 |
| B 三引擎原生分数透传与句内 N-best 召回 | **已完成（2026-12-23）**。升级 `KotomoRimeApi` 至 v3 透传量化 `rime::Phrase::weight()` 与 `KotomoRimeSource` 来源枚举，在 `kotomo_rime_api.cc` 补齐中文按键纠错抢占整句时的受约束精确拆分恢复（要求含真实词典词半段与自然每音节对数概率），并在 `FinishChinese` 接入按音节长度累加的对数惊奇度代价与混合句内拼音子段自适应 top-4 召回；在兼容既有 `KotomoMozcApi` v3（不破坏预构建 Android `libkotomo_mozc.so`）的前提下消除 `FinishJapanese` 的英文/非假名锁定 `Outside` 切段，使其作为 `FIXED_VALUE` 进入同一次 `PinnedConvert` 并为非模糊无硬边界多文节句生成 N-best 组合；升级 `KotomoEnglishApi` 至 v3 通过轻量无 JVM 缓冲桥接直接暴露 LatinIME `Dictionary::getSuggestions`，在 `ProposeEnglish` 接入高置信纠错/补全并向 `ProposeCross` 馈送 `En→Ja`（遵循 `T08-P01` 原文首位保护）。指标跃升：校准集 32/50 → **44/50**（Top-1 78.6%、Top-3 100.0%、pool 100.0%、MRR 0.8770、flip 2.8%），冻结留出集（仅汇总）35/50 → **40/50**（Top-1 58.1% → **72.1%**、Top-3 83.7% → **95.3%**、pool 83.7% → **97.7%**、MRR 0.7054 → **0.8405**，`lattice_missing_edge` 6 → 0）；313 行基线零回退（JVM ALL MRR 0.7517 → 0.7633、mixed MRR 0.6787 → 0.6986） | `T10-Q02`、`T10-Q03`、`T08-Q01` 主机 C++（rime 2/2、english 13/13、mixed 11/11）、`tests/conversion/run.sh`（JVM 312/313、协调层 138/138，0 回退）、Gradle `check assembleDebug` 与 Android 16 模拟器（`FieldTypingTest` 41/41、`MixedTypingTest` 38/38、`Q11RegressionTest` 9/9）全部 PASS；真机 NOT_RUN |
| C 跨语言词库分层元数据（`KOLX` v2） | **已完成（2026-12-23）**。升级 `CrossLexicon.java`、`cross_lexicon*` 与 `cross.klx` 至格式 v2（16 字节条目，总大小 44.1 MiB / 46,291,867 字节，较 v1 增加 4.35 MiB），保留纯 Mozc `base_cost`、7 类 `CrossPos` 词性（普通/サ变/地名/人名/其他专名/自立词/附属）、4 级常用度、4 级派生置信度与 `kCrossInSentence` 句内标志（拼音表 16.2%、英文表 32.8% 允许无分隔进入长句）；`ProposeCross` 改为基于置信度门禁与代价差（margin）的自适应剪枝并在 `Edge` 保留 `CrossPos` 供状态化解码复用 | `T10-Q04`（含 v1 拒绝、损坏字节拒绝、人名/附属词句内门禁与自适应剪枝）、`CheckSamples`（40/40、0/8）、`core/mixed` 11/11、`tests/conversion/run.sh`（JVM 312/313、MRR 0.7639；协调层 138/138、flip 0.0%；校准集 44/50、留出集 40/50 零回退）、Gradle `check assembleDebug` 与 Android 16 模拟器（`MixedTypingTest` 38/38、`Q11RegressionTest` 9/9）全部 PASS；真机 NOT_RUN |
| D 状态化解码、跨引擎分数校准与身份分离 | **已完成（2026-12-23）**。扩展 `Decode` 为状态化束搜索（显式分隔符降切分罚分、无分隔连续来回切换递增罚分、句内未分隔短小写英文压制、`KOLX` v2 词性约束助词、高歧义位置自适应束宽并保留语言桶多样性），并在 `>= 16` 字母 Stage 0 为日文保留 3 条 / 中文保留 2 条结构多样性路径（`SelectDiversePaths`）；新增只读定点数校准表 `core/mixed/calibration.h`（7 维可解释特征 `--explain`，日文纯假名与跨语言统一 `w_engine_ja = 1000`），由 `tests/conversion/calibrate.sh --fit`（`fit_calibration.py`）仅在 `calibration.tsv` 上经 L2 正则拟合；系统性压制 Mozc `cost <= 1` 未知假名回显（决定 19）；在 `Coordinator::Convert` 分离内部身份与展示层表面合并，在完整池上执行仅限纯原语言句（含代价差上限）的 `OriginalLanguageFirst`。冻结留出集（仅汇总）由 40/50 跃升至 **44/50**（Top-1 72.1% → **86.0%**、Top-3 **95.3%**、pool **97.7%**、Stage-0 命中 42/43、**flip 8.6% → 0.0%**、MRR 0.8405 → **0.9109**、`display_reranked` 3 → 0）；校准集 **50/50**（Top-1 95.2%、Top-3 100.0%、MRR **0.9683**、flip 0.0%、xnoise 0.0%）；313 行基线零回退（JVM ALL MRR **0.7711**、mixed MRR **0.7119**、协调层 mixed MRR **0.7410**） | `T10-Q05`、`T10-Q06` 主机 C++（`core/mixed` 11/11）、`tests/conversion/run.sh`（JVM 312/313、协调层 138/138，单语 T01–T03 零回退）、Gradle `check assembleDebug` 与 Android 16 模拟器（`MixedTypingTest` + `Q11RegressionTest` 9/9）全部 PASS；真机 NOT_RUN |
| E 句子级接续搭配与上下文感知学习 | **已完成（2026-12-23）**。在 `Coordinator::Convert` 将静态 `collocations.kcol`（CJK/JA）与 LatinIME `EnglishBigram`（EN）扩展到多片段候选内部相邻边界 `pieces[k-1] → pieces[k]`（设上限防碎片刷分）与前文全句表面匹配；新增 `ProposeLearnedFragments`（受 `has_recallable()`、`!incognito` 与方向开关约束）及 `MixedLearning` 跨语言子片段来源记录，允许 3 次主动选中的已验证跨语言片段在新长句中跨句复用，并将多片段个人调整改为整句优先 + 按覆盖长度归一并限幅（`-4500`，保持 `T09-P01` 与块屏蔽优先）；在 `Collocations.rerankMixed` 与 `KotomoService.showMixed` 接入严格受 `mayPersonalize` 门控、零落盘的混合模式输入框内短期共现重排 | `T10-Q07`、`T10-Q08` 与 `T12-C01..C04` 主机 C++（`core/mixed` 11/11）、实引擎重放 `SequenceReplayTest`、JVM `ContextTrackerTest`、`tests/conversion/run.sh`（JVM 312/313、协调层 138/138、校准集 50/50、留出集 44/50 MRR 0.9109，零回退）、Gradle `check assembleDebug` 与 Android 16 模拟器（`MixedTypingTest` 38/38、`Q11RegressionTest` 9/9）全部 PASS；真机 NOT_RUN |
| F 增量网格、可中断细化、真机门禁与可选轻量重排评估 | **主机/模拟器已完成（2026-12-23；真机项 `NOT_RUN`）**。在 `Session`/`Coordinator` 新增跨 `kKey`/`kBackspace`/`kRefine` 的增量前缀 `LatticeCache`（追加按键仅提议触及新尾部的跨度、退格直接截断、Stage-1 `kRefine` 零提议复用 Stage-0 网格，与全量 `kSet` 逐候选一致）；新增无锁原子 `CancelToken` 与跨线程 `Core.cancel()` / `MixedEngine.cancelRefine()`，新按键到达时中途协作取消在途 `kRefine` 且不破坏 Stage-0 状态；完成 `T15-Q01` 实引擎主机基准（2000 学习条 `1.09 ms`，31–37 字母 Stage-0 p50 `13.90 ms`/p95 `28.74 ms`，退格 p50 `0.16 ms`，取消 `0.001 ms`）、R8 release 构建（`arm64-v8a` 未签名 `104,675,444` 字节，较 `v0.3.0` 增 +4.41 MiB，其中 `KOLX` v2 占 +4.36 MiB）与模拟器冒烟/基准测量并记入 `platform-notes.md`。可选本地神经重排小模型经评估**暂不触发 ADR**（冻结留出集已达首选 86.0%、前三 95.3%、pool 97.7%、MRR 0.9109、翻转 0.0%） | `T15-Q01` 主机 C++（`core/mixed` 11/11 + `--bench-q12` 增量一致 PASS）、`tests/conversion/run.sh`（零回退）、Gradle `check assembleDebug assembleRelease`（360/369 JVM 单测通过，0 失败，R8 开启）与 Android 16 模拟器（`MixedTypingTest` 38/38、`Q11RegressionTest` 9/9、`LatencyTest` 4/4、R8 release 冒烟）全部 PASS；真机 p95/PSS/签名 R8 与 G0–G5 `NOT_RUN` |

**Q13 跨屏稳定性与混合输入（P1 / G1、P2 / G2，兼顾 P5 外接键盘）。** 复现依据为 Android 17 上 AndroFuse 虚拟屏与主屏之间两次切换时，输入法在同进程重建后于 `Rime.initialize` 内崩溃。引擎串行交接与部署互斥、组合替换后前文保持、三语权重和同形词判断、强搭配召回及临时联想按独立测试验收。

- `EngineSessionTest` 在 SM-F971U1 Android 17 和 Android 16 ARM64 模拟器独立 debug 包验证 100 次原生会话交接。模拟器另以受信任虚拟屏和主屏交替聚焦 100 次，每步核对输入法显示器和 PID。真机锁屏下 `NativeStressTest` 合成回放 1,818 秒，50 轮 1,650 键，首批引擎调用 p95 195 ms，进程 PSS 首末采样 185,144 / 208,470 KiB。该回放在追加动宾与日语意向形样例前运行。真机 AndroFuse 交互、持续前台输入、按键到绘制 p95 及内存趋势仍需验证。
- `tests/conversion/context.tsv` 的 116 组上下文在同一批源数据下由 109/116 提升至 116/116，正例首选由 101/112 提升至 109/112。`SequenceReplayTest` 复核首批、细化、无前文、句末与无痕对照。冻结留出集仍独立评估。原有单语已知失败 `T11-009` 单列，未放宽基线。
- 完整转换语料应用路径 312/313、原生混合 138/138、校准集 50/50、冻结留出集 44/50。应用 313 行和原生可执行 227 行均与本轮改动前的名次相同。`check assembleDebug assembleRelease` 与双语文档检查通过。Android 16 ARM64 模拟器的独立包名 R8 副本使用临时测试签名，验证了实际编辑框上屏与主屏和虚拟屏之间 100 次输入法切换。正式签名与发布由标签工作流执行。真机 AndroFuse 端到端验证待完成。

### 0.4 工作规则

用户的工作约定（2026-11-04，适用于所有 Agent）：

- 普通提交在验证后直接推送到所有已配置的远端，不必先问；版本号、`vX.Y.Z` 标签与发布先向用户报告，确认后再推送。这一条优先于 `AGENTS.md` 的"推送前询问"。
- 不要每改一处就请用户在真机上测试：先把计划的功能做完，主机测试、模拟器与诊断页的自检承担验证，到里程碑时一次交付一个 APK 和一份检查清单（`tests/device/`）。用户的测试机是 Galaxy Z Fold（Android 17），通过侧载安装 APK，没有 adb；怀疑只在真机出现的问题时，把自检输出加到诊断页，而不是反复要截图。
- 能在本机验证的全部在本机验证（用户 2026-11-10）：主机测试、Gradle、模拟器上的布局与逻辑都由 Agent 运行，不必再问。只有本机做不到的（真机延迟与内存、Gemini Nano）在功能完成后交给用户测试。
- 词库主要来自已核查许可证的开源词库，Agent 只做框架和极小的原创样例；不创建发布、不上传。
- 开发机（2026-11-10 起）是 x86_64 Linux（Debian 13），带 JDK 21、Python 3、Android SDK、模拟器与 KVM；完整编译、Mozc 的 Android 构建与预编译都在本机进行（用户 2026-11-10 取消了"本机只做轻量测试"的约定）。环境的安装记录在维护者主目录的文档中，不在仓库里。

来自实施的教训：

- 报告与对话里不整段贴出数据文件、词表、提示词文本或大段已有的源码，只给行数、哈希、计数和测试结果；数据用脚本处理。这本来就是处理大文件的正常做法。此前有会话在整段输出词库提示词、长词表、剪贴板与验证码的源码之后被平台的自动审查中止，原因没有查明；可能的原因与对策见 §14 的"敏感能力"。2026-11-09 用 Opus 子代理做过五项对照，全部正常完成、没有一项被中止：读并总结剪贴板与验证码的源码、读并总结输入法服务与写作助手、读并总结词库提示词、整段输出 `VerificationCodes.kt` 与 `ClipboardHistory.kt`（共 672 行）、整段输出词库提示词。所以这些内容本身在说明了来龙去脉的任务里并不触发。没有测到的：长词表（克隆里没有，子模块未初始化、词库未生成）、Opus 以外的模型、不带背景说明的任务、以及新写"从通知读取验证码"的代码。
- 自动审查拦下的如果是某项功能本身，而不只是输出的方式：停下这一项，把被拦的任务和当时在做的事如实报告给用户，继续做队列里与它无关的项。不换一种说法重试，也不把任务拆散了绕过去——是否继续、怎样继续由用户决定。
- 参考原子写入与版本化文件的写法时看 `settings/Themes.kt`。
- 每个 Agent 使用自己的 git worktree；共用工作目录会互相破坏构建。同一工作目录里也不同时运行两个 Gradle 构建：2026-11-10 两次并行的构建都因 `app/build` 被另一个改写而失败。
- Gradle 若报告 SDK 中"没有包"或许可证缺失，多半是复用了另一个受沙箱限制的守护进程：使用 `./gradlew --no-daemon`。
- 模拟器报告自己带硬件键盘，Android 因此隐藏一切屏幕键盘：先 `adb shell settings put secure show_ime_with_hard_keyboard 1`（`development.md`）。
- SDK 路径用环境变量 `ANDROID_HOME` 给出，不写 `local.properties`（2026-11-09 手写的路径曾让 lint 的 `PropertyEscape` 失败）。
- 不读取、不输出签名密码与 `key.properties` 的内容；不把私有远端的地址写进任何文件或对话。
- 主机测试通过不等于设备可用（S2 的两个缺陷只在真机出现）；状态只按有记录的运行来写，"代码完成"不写成"完成"。
- 模拟器上手动核对（2026-11-10）：`uiautomator dump` 看不到输入法窗口，按键坐标从截图读；`adb shell input text` 不经过 Kotomo 的键，要逐键 `input tap`；`am force-stop` Kotomo 后系统会换回别的键盘，要再 `ime set`；`FieldTestActivity` 不导出，只能由插桩测试启动；截图每次用新文件名，同名覆盖后读到的可能是旧图。模拟器上的操作一次只做一组，并行会让截图与安装互相错位。
- `scripts/build-mozc.sh` 的 Bazel 构建需要带 `include/jni.h` 的 JDK：用系统 JDK 21，不要把 `JAVA_HOME` 指向 Android Studio 的 JBR（2026-11-11，`development.md`）。
- 改了 `core/mozc/` 后运行 `scripts/build-mozc.sh --abi host --abi arm64-v8a --abi x86_64`，把脚本打印的新哈希写进 `build-lock.json`；改了引擎、词库或排序后跑 `tests/conversion/run.sh`，没有回退再 `--update`。

### 0.5 计划与实现的偏差

实现中已经与计划不一致、需要改实现或由用户追认的地方。各项的归属写在括号里。

| 偏差 | 计划 | 实现 | 处理 |
| --- | --- | --- | --- |
| 基础混合模式 | §8.3 在 P1 交付 | 2026-11-11 随 Q7 的 A 项交付（经协调层）；部分跨语言开关仍无读取方 | 其余开关随 Q7 的 B、D |
| 引擎 ↔ 应用契约 | §4.4：一个外观类、每键一次 JNI、带版本的快照，并写入文档 | 混合模式经 `Core` 每键一次 JNI、带版本的快照（第 2 版，2026-11-11）；三种单语模式仍用各自的外观类 | 日文模式随 Q7 的 B 接入；中文、英文模式是否迁移待定 |
| 存储 | Room | 没有 Room，全部是 DataStore 与带版本的文件 | §2.5 决定 7 |
| 数据格式带版本 | 行为契约：所有持久化格式带版本 | ~~按 App 记忆（模式、字形）与 Emoji 最近使用存在不带版本的 SharedPreferences 中~~ 2026-11-11 改为带版本的 `files/keyboard/memory.json`；诊断页的测量摘要（`Probe`，只有计时与内存）仍在 SharedPreferences | 已解决 |
| 无学习标记的输入框 | 不学习，但可以正常输入 | ~~与密码框一样只能直接输入 ASCII~~ 2026-11-10 已改：能转换中文与日文，什么都不学（T12，插桩测试） | 已解决 |
| 敏感输入框的判定 | 一处定义（§14） | ~~输入路径与剪贴板各有一套判定~~ 2026-11-10 合并为 `Fields.sensitive`，直接输入另由 `Fields.direct` 判定 | 已解决 |
| 候选更新的次序 | 过期的更新永不覆盖新的 | 2026-11-11（Q7）各模式统一按代号与阶段丢弃过期更新（`takes`） | 已解决 |
| 上游补丁 | `patches/<upstream>/` 下的编号补丁 | 没有补丁，调整都在自己的构建文件里 | 追认现状（§17） |
| S2 的方案比较 | 按语料表现在候选方案与词库中选择 | 直接用了 luna_pinyin，没有比较 | 有语料之后补做，或由用户追认（Q5） |
| 真机验证 | 插桩测试与 Macrobenchmark | 2026-11-10 起有 `androidTest`（模拟器上运行）；Macrobenchmark 与真机延迟仍靠诊断页与清单 | §2.5 决定 8 |
| P0 → P1 的顺序 | P1 在 S1–S4 与 S8 通过后开始 | P1 已在 S3、S4 真机与 S8 之前完成 | 已成事实；G1 之前补齐（Q5） |
| 语料的模式列（Q3） | §13.3：每行一个模式 | 模式列可带 `+fuzzy:<规则>` 后缀，该行在按这些规则部署的 librime 上运行 | 已追认（2026-11-11），§13.3 已写入 |
| 内置词库的开关（Q3） | §10.5：每个来源可单独开关 | 内置词库没有开关（键盘离不开它们），只有"你的词库"与"下载的词库"有开关 | 已追认（2026-11-11） |
| 词库文件加密（Q3） | §14：个人数据加密保存 | `dictionaries/user.json` 未加密（librime 读取的三份词表本来就是明文） | 已追认默认不加密（2026-11-11）；默认关闭的密码保护开关已加（Q6 的 E 项，ADR-012）；进程重启后键盘是否仍能打出用户词等待用户确认 |
| 在线词库（Q3） | §10.5：目录、下载、签名与哈希校验 | 2026-11-11 改为从数据源直接下载、在设备上转换，不自建目录（ADR-011）；来源公布校验值的核对，没有的只靠 HTTPS，界面写明 | 已按用户决定实现（Q6） |

## 1. 执行要求

1. **核心输入系统优先。** 三语言候选生成、连续输入串的语言边界识别、整句混合转换、拼音与英文转日语、分段与局部修改、候选排序、模糊音和纠错，优先于 AI、主题、词库市场和其他扩展。
2. 复用成熟引擎，不重写拼音切分与造句、罗马字组合、假名汉字转换、英文词典与纠错。自研的是协调层（§5），不是把三个引擎的候选拼在一起。
3. 协调层和转换语料必须能在桌面主机上构建和运行，不依赖 Android 设备；真机用于延迟、内存、生命周期和 AI。
4. 按键路径（触摸 → 引擎 → 候选绘制）永不等待 I/O、网络、AI、数据库或后台任务持有的锁；首批候选和后续候选分开交付（§5.5）。
5. 用固定的转换语料证明转换质量（§13）；"试了几个词看起来对"不是验收。每个转换错误的修复都在语料中留下一行。
6. 不以"能出候选""界面出现"代替功能完成。延迟、内存、APK 体积、词库部署时间与正确率都要有实测数字和设备信息。
7. 隐私是架构约束：默认不联网、不上传输入、敏感输入框不学习（§14）。
8. 任何第三方代码、词库数据、Emoji 素材和字体，先完成许可证核查再引入（§15）。
9. 按 §0.3 的队列顺序推进，以小范围提交交付；每一步都能说明修改位置、行为变化和验证证据。普通实现与修复不需要反复确认；确实受设备、依赖、许可证或架构选择阻塞时，记录证据、先完成不受影响的工作，再提出具体问题（§2.5 的待定事项按"默认"推进）。
10. 计划中的设计决定只由用户更改。实现与计划不一致时，要么改实现，要么把偏差写成问题或 ADR 交用户追认（§0.5），不悄悄以实现为准。

## 2. 目标、范围和交付层级

### 2.1 成功定义

| 交付层级 | 可观察结果 | 不代表什么 |
| --- | --- | --- |
| A：基础输入（G1） | 中文、英文、日文三种模式均可离线日常输入；候选栏、长按符号、简繁切换、基础 Emoji 与主题可用；密码框不学习 | 不代表混合整句可用 |
| B：混合输入（G2） | 混合模式在同一输入串中识别三种语言；§13.2 的用例达到规定名次；拼音和英文转日语、局部修改、模糊音、纠错与学习可用；延迟预算达标 | 不代表任意句子都能一次转换正确 |
| C：完整输入体验（G3） | 日语变形与敬语、候选注音、地区用词、双拼、词库管理与导入、Emoji 联想、剪贴板、九宫格/Flick/单手/分离布局 | 不代表 AI 可用 |
| D：AI 与个性化（G4） | 支持的设备上可用校对、翻译、重写；主题编辑器、Emoji 样式包、备份与可选同步 | 不代表所有设备都有 Gemini Nano |
| E：1.0（G5） | §18 的最终完成清单全部满足，多台真机长时间稳定 | — |

不把 A 标注为 B 已完成。每次报告按层级分别列出 `PASS / FAIL / BLOCKED / NOT_RUN`。

### 2.2 形态与平台

- 一个 APK：输入法服务（`InputMethodService`）、键盘与候选栏、各类面板、设置应用，以及引擎本地库。应用 ID `com.yuanzhe.kotomo`，产品名 **Kotomo**。
- ABI：`arm64-v8a`（真机）和 `x86_64`（模拟器与开发验证）。`armeabi-v7a` 后置，测出体积与构建成本后由用户决定。所有本地库按 16 KB 页对齐构建。
- `minSdk` 26（ML Kit GenAI 的最低要求，与 MyApps 系列相同）；`compileSdk` 与 `targetSdk` 跟随最新稳定平台，目前为 API 37。
- 界面语言：English、简体中文、繁體中文、日本語。
- 键盘用自定义 View 绘制；设置应用与键盘内的面板用 Jetpack Compose（Material 3），呈现方式参考 MyApps-UI 的设置组件。
- 不写死屏幕尺寸：布局按窗口尺寸类别与可用宽度计算（§8.10）；横屏分离与悬浮键盘在 P3。

### 2.3 输入模式（草案 §2）

| 模式 | 功能 |
| --- | --- |
| 中文 | 中文拼音优先，兼容英文 |
| 英文 | 英文输入、预测和纠错 |
| 日文 | 日语罗马字优先，兼容中文拼音、英文转日语 |
| 混合 | 中文拼音、英文、日语罗马字同时识别；是独立的输入方案，不是自动切换语言 |

- 通过语言键切换；长按语言键选择模式；自定义切换顺序；隐藏不需要的模式；按 App 记忆模式；为特定 App 固定模式；切换模式时尽量保留未提交的文字。
- 混合模式的默认排序原则：**原语言优先，日语跨语言候选其次，再按词频、常见程度和上下文动态调整。** 示例（实际顺序由上下文和设置决定）：

| 输入 | 候选示例 |
| --- | --- |
| `diannao` | 电脑、電腦、计算机、コンピューター、💻 |
| `coffee` | coffee、Coffee、コーヒー、☕ |
| `sakura` | 桜、さくら、サクラ、Sakura、🌸 |
| `nihon` | 日本、にほん、ニホン |
| `apple` | apple、Apple、アップル、🍎 |
| `neko` | 猫、ねこ、ネコ、🐱 |

- 智能语言识别：中文拼音优先返回中文，明确的英文单词优先返回英文，明确的日语罗马字优先返回日语；特征不明显时保留多语言候选。最近使用的语言可以影响排序，但不能覆盖原语言优先，也不能强行决定唯一候选（`ai` → 爱、AI、愛、あい）。
- 智能程度三级：保守（原语言严格优先，其他语言靠后）、平衡（原语言优先，结合上下文调整，**默认**）、积极（强化跨语言候选和上下文预测）。中文、英文、日语和 Emoji 的候选权重可分别设置。

### 2.4 明确后置

- 语音输入、手写输入、外接物理键盘、更多语言与输入方案（P5）。
- 英文滑动输入（P5）：目前没有可用的开源手势解码器（§3.1）。
- 在线词库社区与主题市场（P5）；WebDAV 和用户文件夹以外的同步后端。
- 在线 AI：只在 P4 之后、用户显式开启时提供（§11.3）；v0.1.0 不做（用户决定 2026-11-13）。
- `armeabi-v7a`、iOS 与桌面版本。
- 不做：本地 AI 模型、中文的校对与重写、Prompt API 与自定义 AI 提示词（用户 2026-11-04 决定）。

### 2.5 已确定与待用户决定的事项

**已确定**（改动需要用户决定）：

- 草案确定：Kotlin/C++；键盘自定义 View；设置界面 Compose；本地优先；AI 可选且不进入按键路径；草案 §17 的性能与隐私原则；§21 的致谢要求。
- 许可证 GPL-3.0（`LICENSE`、`AGENTS.md`），可复用 GPL/LGPL 的键盘与词库代码（§15.1）。
- 用户 2026-11-04 的决定：
  - AI：英文和日文用校对与重写的专用 API；中文不提供；不用 Prompt API 和本地模型；翻译只用 ML Kit 设备端翻译（§11.1）。
  - 刚复制内容时显示快捷输入条（§10.7）。原定的"从通知读取验证码"，用户 2026-11-13 决定不做（决定 14）。
  - 平板、折叠屏与单手模式的基础适配在 P1 交付（§8.10）。
  - 跨语言词库：Unihan 的每个 `kMandarin` 读音都算数；历史写法与字面读音同时保留（§5.9）。
  - 词库系统应用侧的设计（§10.5）与批准的词库来源清单（§10.5）；在线词库托管在 GitHub。
  - ~~Mozc 的 Android 库由 Linux 上的 CI 构建~~：2026-11-10 起改为在 x86_64 Linux 开发机上用 `scripts/build-mozc.sh` 构建（决定 3）。
  - 工作约定：推送、真机测试的节奏（§0.4）。
- 用户 2026-11-10 的决定：
  - 正式恢复开发（决定 1）；公开仓库与 CI 2026-11-14 重建（决定 2）；Mozc 在本机构建（决定 3）；有模拟器能验证的用模拟器（决定 8）。
  - 开发机换成 x86_64 Linux，完整构建在本机进行；本机能测试的全部由 Agent 测试，Gemini Nano 等本机做不到的由用户在功能完成后测试。
  - 本地 release 用维护者提供的密钥签名。
- 用户 2026-11-11 的决定：§18 的最终完成清单以模拟器验证为准（不再要求真机）；G0–G5 各自的验收条件不变。
- 用户 2026-11-13 的决定：§11.3 在线 AI 在 v0.1.0 不做。
- 用户 2026-11-11 的决定：增加 PC / 远控布局，参考用户提供的远控键盘设计稿，在需要的 App 中传递 PC 的按键（§10.11，归入 Q8）；稿中的触摸板与按扫描码发送不做（输入法做不到，见该节）。

**待用户决定**（决定之前按"默认"推进，不对外发布；标"阻塞"的没有可用的默认做法）：

| # | 事项 | 默认 | 说明 |
| --- | --- | --- | --- |
| 1 | 是否正式恢复开发 | **已决定（2026-11-10）：恢复** | `AGENTS.md` 的归档说明已改写 |
| 2 | 公开仓库与 CI 是否重建 | **已决定：2026-11-10 暂不重建；2026-11-14 用户决定重建**：公开仓库 `github`，CI 在其上运行完整构建、主机测试与整套语料，本机仍可完整构建；在线词库不托管，直接从数据源下载（2026-11-11，ADR-011） | 原 GitHub 仓库、CI、产物与机密在归档时删除，2026-11-14 重建（机密重新设置，旧的运行与产物不可恢复）。它同时决定：Mozc 的 Android 库从哪里来（决定 3）、完整构建在哪里跑（原约定是 CI）、在线词库托管地址、分发渠道（原默认 GitHub Releases；Google Play 有输入法与数据披露要求；F-Droid 不接受 ML Kit，需要不含 ML Kit 的构建变体） |
| 3 | Mozc 的 Android 库的构建途径 | **已决定（2026-11-10）：本机构建**，已在 Q0 完成 | 只能在 x86_64 Linux 或 macOS 上构建（NDK 没有 aarch64 Linux 的主机工具）；新的开发机就是 x86_64 Linux |
| 4 | 协调层在设备上怎样调用三个引擎（ADR） | **已决定（2026-11-11）：方案 (b)**，协调层是第四个库、每键跨一次 JNI（ADR-008）；快照格式同日追认（ADR-009）。实现时各引擎库不导出符号，而是经 JNI 交出一张 C 函数表；设备上能否跨库调用待模拟器验证，不行则按 ADR-008 的重开条件报告 | 三个引擎现在是只导出 JNI 的独立共享库，C++ 协调层无法在进程内直接调用。(a) Kotlin 协调层：每键多次跨 JNI，偏离 §4.4；(b) 各引擎库额外导出窄的 C 接口，协调层是第四个库，仍然每键只跨一次 JNI；(c) 合并成一个库：与 §4.2 的符号隔离冲突，且 Mozc 由 Bazel 单独构建 |
| 5 | §8.3 基础混合模式放在哪里 | **已决定（2026-11-11）：并入协调层的第一步**，G1 只判定三种单语模式（ADR-010）；已随 Q7 实现（§8.3） | 原计划在 P1 用词级合并实现，实际没有做（混合模式现在等同中文模式）。现在补一个 Kotlin 词级合并，协调层完成后即被替换 |
| 6 | 组合中的空格键与回车 | **已决定（2026-11-12，取代 2026-11-11 的固定规则）**：按模式分别设置（ADR-010）。空格：中文默认提交首选，日文默认"转换／下一候选"（与日文输入法一致），混合默认只插入分隔；回车：中文、日文默认提交输入框显示的内容（字母、假名），混合默认提交首选。已实现（`<mode>.space`、`<mode>.enter`，设置页中文、日文、混合各一组） | 草案的整句示例在组合中含空格（`chidai ni kai ni ikou`），所以混合模式默认仍是分隔 |
| 7 | 存储方式（ADR） | 追认现状：DataStore 存设置，带版本的文件存主题、剪贴板、词库；学习记录需要查询时再引入 Room | 原计划写 Room；实现中没有 Room |
| 8 | 真机验证的方式 | **已决定（2026-11-10）**：能用模拟器的用模拟器（布局、逻辑、插桩测试）；延迟、内存与 AI 仍靠诊断页自检 + `tests/device/` 的清单，由用户回报 | 测试机没有 adb，开发机没有模拟器，§13.5 的插桩测试与 Macrobenchmark 目前无法运行；延迟数字来自诊断页的探针 |
| 9 | 在线词库包的签名 | **已决定（2026-11-11）**：不自建目录与签名；数据源提供校验值（GitHub 发布附件的 SHA-256 摘要）就下载并核对，没有就只依靠 HTTPS，界面与文档如实写明（ADR-011） | §10.5 原要求"签名与哈希校验" |
| 10 | 应用已带有联网权限：是否接受 | **已决定**：接受现状（ADR-007）；第一个由 Kotomo 发起的联网功能（词库下载）用户已于 2026-11-11 同意，第一次下载前显示一次写明主机的说明，接受后才联网（ADR-011，`PRIVACY_POLICY.md`） | 应用自己的清单不声明任何权限，但 ML Kit（写作助手）在合并清单时带入了 `INTERNET`、`ACCESS_NETWORK_STATE` 与绑定 AICore 的权限（2026-11-09 在 debug 构建的合并清单中核实，`PRIVACY_POLICY.md` 与 `ai.md` 已写明）。原计划要求 P1–P2 不声明 `INTERNET`，这一条已不成立。可选：把写作助手放进单独的构建变体，使默认的 APK 不带联网权限 |
| 11 | `armeabi-v7a` | 不构建 | 测出体积与构建成本后决定 |
| 12 | 草案提到的主题截图与 Madamada 交互截图 | 放在本地 `.dev/reference/`，不提交 | 第三方产品的界面截图不进入仓库 |
| 13 | 原创"Apple 风格"Emoji 主题的美术来源 | 暂不制作，先用许可明确的素材 | 需要原创美术或明确授权（§11.5） |
| 14 | 是否保留"从通知读取验证码" | 不做（用户 2026-11-13）：改为复制了验证码时识别并在快捷输入条提供（已实现，CLIP-27）；不加 `NotificationListenerService` 与通知使用权 | 它需要通知使用权这一高敏感权限，商店政策尚未核实（S8），也是最容易让 Agent 的会话被自动审查中止的一项（§14）。复制文本中的验证码识别已经实现，不受影响；放弃这一项只少掉"不必先复制"这一步 |
| 15 | 剪贴板历史默认开启还是关闭 | 维持现状（默认开启） | 系统不对默认输入法显示剪贴板访问提示（§10.7），默认开启时用户可能不知道在记录；可选改为默认关闭，或保持开启并在首次记录时提示一次 |
| 16 | 同时打开 n/l 与 l/r 时 librime 连带生效（`rihao` → 你好，T08-N21） | **已决定（2026-11-11）**：每条规则各自成对生效（l 可匹配 n 或 r，n 匹配 l，r 匹配 l），不允许经过 l 的连带（n 不匹配 r，r 不匹配 n）；其它共享字母的规则对按同一原则 | **已修正（2026-11-11，Q8 的 D 项）**：连带有两个来源，都在部署阶段：一是 `Projection::Apply` 让派生的拼写带着源拼写已代表的全部音节，后面的规则再作用于它；二是不学习的方案把 Kotomo 的补丁应用了两次（librime 的自动补丁已经经由包含给了它一次），两个方案又共用一个棱镜、后部署者覆盖。现在每条规则把派生结果写成大写、最后一条 `xlit` 改回小写，不学习的方案不再重复补丁；没有改 librime。语料 T08-N21、T08-N22 转为 PASS，T08 32/32，整份语料 0 回退 |
| 17 | 精确匹配是否必须严格排在模糊匹配之前 | **已决定（2026-11-11）：追认现状**——不要求严格先于，按常用程度排序；保留 librime 对模糊拼写的减半惩罚（`zi` → 之 可以先于 子） | 不改代码；§9.6 的"精确匹配优先于模糊匹配"按此理解 |
| 18 | 中文按键纠错（`chinese.key_correction`，ADR-016）与混合模式简拼（`mixed.abbreviation`）默认开还是关 | 维持现状（都默认开） | 两者都会多出候选（反馈 B2、B6）；用户复测通过后没有就默认值表态 |
| 19 | 混合模式里不成词的假名排在第一（`zagura` 一类） | 维持现状 | 反馈中提出、没有决定；改排序要跑整套语料 |
| 20 | CC-CEDICT 的固定方式 | 维持现状（锁定 MDBG 当前文件的哈希，CI 缓存下载） | MDBG 一替换文件，旧哈希就下载不到，`data` 作业失败（2026-11-14 发生过一次）；可选：把锁定的文件作为公开仓库的预发布附件托管，或换成带版本号的镜像 |
| 21 | 公开仓库 `main` 的分支保护与必需检查 | 不设 | 现在 Agent 直接推送 `main`；设了之后要改成经拉取请求合入 |
| 22 | CI 上的插桩测试 | **已决定（2026-11-14）：CI 不运行**，`instrumented` 作业已删除 | 唯一一次运行里 `MixedTypingTest` 的五项长句测试失败，原因没有确认（`platform-notes.md`）；插桩测试只在开发主机的模拟器上运行 |

## 3. 外部事实与不应继承的假设

已经用到的上游契约（librime、Mozc、OpenCC、英文引擎、Android 输入法平台、ML Kit、数据集）及其核实程度记录在 `doc/en-us/upstream.md`，已引入组件的许可证与义务在 `doc/en-us/third-party.md`，锁定的版本与哈希在 `build-lock.json`——三者以文档为准，本节不再重复。本节只保留**尚未动工的工作还要用到、文档里没有**的事实，均为 2026-11-04 的阅读结果，用到时复核。

### 3.1 引擎与上游

| 上游 | 核实所得 | 对后续工作的影响 |
| --- | --- | --- |
| 各上游的发布方式 | librime：GitHub 发行版（1.17.0，2026-06-06）；Mozc：只有标签，没有 GitHub Releases（3.35.6354，2026-10-16）；OpenCC：GitHub 发行版（ver.1.4.2，2026-08-22）；HeliBoard：GitHub 发行版（v4.2，2026-10-12）；AOSP LatinIME main 最近一次提交在 2025-02-26 | `AGENTS.md` 的上游版本规则按这些方式检查最新版 |
| Trime（Rime 的 Android 前端） | GPL-3.0-or-later；v3.3.13（2026-11-01）；librime 是子模块，由 Gradle 的 CMake 集成构建，并带 lua、octagram、predict 插件 | librime 插件（如 octagram 语言模型）的构建参考；GPL 代码可在许可证范围内复用 |
| fcitx5-android | LGPL-2.1-or-later；0.1.3（2026-07-26）；插件中**没有 Mozc**（PR #667 未合并） | 没有可直接复用的 Android 版 Mozc 前端 |
| Mozc 的片段类型 | 建议和预测请求只接受单个 `FREE` 片段；`FIXED_VALUE` 只用于转换请求 | 预测候选中的跨语言片段需要另行处理（§5.4 只覆盖转换） |
| 手势输入 | LatinIME 的手势解码为空实现；HeliBoard 只能用 Google 的闭源库；开源替代（NLnet 资助项目）尚未发布 | 英文滑动输入后置到 P5 |
| FlorisBoard | Apache-2.0；Kotlin + Compose，仍为 beta；没有词语建议和拼写检查 | 只作为 Compose 键盘的架构参考 |

依据：[librime](https://github.com/rime/librime/releases)、[`rime_api.h`](https://github.com/rime/librime/blob/master/src/rime_api.h)、[Trime](https://github.com/osfans/trime)、[fcitx5-android](https://github.com/fcitx5-android/fcitx5-android)、[Mozc Android 构建文档](https://github.com/google/mozc/blob/master/docs/build_mozc_for_android.md)、[`segments.h`](https://github.com/google/mozc/blob/master/src/converter/segments.h)、[`dictionary_oss/README.txt`](https://github.com/google/mozc/blob/master/src/data/dictionary_oss/README.txt)、[OpenCC](https://github.com/BYVoid/OpenCC/releases)、[AOSP LatinIME](https://android.googlesource.com/platform/packages/inputmethods/LatinIME/)、[HeliBoard](https://github.com/HeliBorg/HeliBoard)、[aosp-dictionaries](https://codeberg.org/Helium314/aosp-dictionaries)、[NLnet 手势输入项目](https://nlnet.nl/project/GestureTyping/)、[FlorisBoard](https://github.com/florisboard/florisboard)。

### 3.2 Android 平台与设备端 AI

| 项目 | 核实所得 | 对后续工作的影响 |
| --- | --- | --- |
| 分发要求 | Google Play 自 2026-08-31 起要求以 API 36 为目标；面向 API 35 及以上必须支持 16 KB 页，2027-02-01 起 Play 拒绝不支持的更新 | `targetSdk` 37、所有本地库 16 KB 对齐（已做到） |
| 尚未使用的输入法接口 | 内联自动填充建议（API 30：`supportsInlineSuggestions`、`onCreateInlineSuggestionsRequest`，输入法看不到建议内容）；手写笔回调自 API 33 起，Android 14 起"在任意输入框书写"需要输入法实现；Android 16 新增 `onCustomImeSwitcherButtonRequestedVisible` 与 `onShouldVerifyKeyEvent`；面向 API 34 及以上不能覆盖 `onCreateInputMethodSessionInterface` | 内联建议在 P3（§10.10），手写笔在 P5 |
| Android 17 | 未处理的旋转后不再恢复键盘可见性；按设备内存设定应用的内存上限；面向 API 37 禁止修改 `static final` 字段（经 JNI 修改会崩溃），`System.load()` 加载的本地库必须只读 | 内存基线在 Android 17 设备上测量；JNI 层不碰 `static final` |
| ML Kit GenAI | 提供 Prompt、Proofreading、Rewriting、Summarization、Image Description、Speech Recognition，以及 2026-10-26 新增的 Text-to-Speech、Speech Translation、Agent、Embeddings（alpha）。`genai-proofreading` 与 `genai-rewriting` 为 1.0.0-beta1，`genai-prompt` 为 1.0.0-beta5，无 SLA。校对与重写支持英、日、法、德、意、西、韩（**不含中文**），输入少于 256 token，解锁 bootloader 的设备不可用；重写风格有 ELABORATE、EMOJIFY、SHORTEN、FRIENDLY、PROFESSIONAL、REPHRASE。Prompt API 输入少于 4,000 token、输出最多 4,096 token。支持的设备包括 Pixel 9/10/11、Galaxy S25/S26/Z Fold7/Flip8/Fold8 等 | §11.1 的语言与接口决定 |
| 前台限制 | 官方文档："GenAI API inference is permitted only when the app is the top foreground application"；前台服务中调用返回 `BACKGROUND_USE_BLOCKED`（30）；每应用配额（`BUSY` 9、`PER_APP_BATTERY_USE_QUOTA_EXCEEDED` 27）数值未公开；没有针对输入法的官方豁免。开发者报告（非官方）：Galaxy S25 Ultra（Android 16）上从 `InputMethodService` 调用被拒绝，同一调用在应用自己的 Activity 中成功；另有报告 `checkStatus()` 显示可用，生成时才被拒绝 | AI 推理在用户打开的 Kotomo 前台界面中进行（§11.1）；S7 在真机复核 |
| ML Kit 翻译与语言识别 | `translate` 17.0.3，59 种语言，每种模型约 30 MB，按需下载；属于普通语言 API，文档没有前台限制；不含英语的语言对经英语中转（中日互译即如此）。语言识别内置版 17.0.6（约 900 KB），含罗马化的中文与日文 | 翻译直接在键盘中运行（S7 确认）；中日互译的质量在 P4 评估 |

依据：[Android 17](https://android-developers.googleblog.com/2026/06/Android-17.html)、[Play 目标 API 要求](https://developer.android.com/google/play/requirements/target-sdk)、[16 KB 页大小](https://developer.android.com/guide/practices/page-sizes)、[`EditorInfo`](https://developer.android.com/reference/android/view/inputmethod/EditorInfo)、[输入法与自动填充](https://developer.android.com/guide/topics/text/ime-autofill)、[`InputMethodService`](https://developer.android.com/reference/android/inputmethodservice/InputMethodService)、[Android 17 行为变更](https://developer.android.com/about/versions/17/behavior-changes-17)、[复制与粘贴](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste)、[ML Kit GenAI](https://developers.google.com/ml-kit/genai)、[校对 API](https://developers.google.com/ml-kit/genai/proofreading/android)、[重写 API](https://developers.google.com/ml-kit/genai/rewriting/android)、[Prompt API](https://developers.google.com/ml-kit/genai/prompt/android/get-started)、[ML Kit 翻译](https://developers.google.com/ml-kit/language/translation/android)；开发者报告 [wmkeyboard #804](https://github.com/wasi-master/wmkeyboard/issues/804)、[googlesamples/mlkit #1013](https://github.com/googlesamples/mlkit/issues/1013)。

### 3.3 数据与素材（S8 与词库数据的候选）

| 数据 | 核实所得 | 对后续工作的影响 |
| --- | --- | --- |
| 中文方案与词库 | rime-ice：GPL-3.0 only（来源含 Unihan、rime-essay-simp、THUOCL 等；其 `tencent.dict.yaml` 的来源采用前先核实）；rime-frost：GPL-3.0；rime_wanxiang：CC BY 4.0；双拼方案 rime-double-pinyin：GPL-3.0；libime 数据：LGPL-2.1-or-later；mozillazg/pinyin-data：MIT；fcitx5-pinyin-zhwiki：CC BY-SA；THUOCL：允许商用，要求引用 | 内置方案现为 rime-luna-pinyin（LGPL-3.0）；扩展词库按 §10.5 的批准清单 |
| 日文词典 | SudachiDict：Apache-2.0（含 UniDic 与部分 NEologd），v20261015；NEologd：Apache-2.0，已停更；merge-ut-dictionaries 的产物按来源混合，其中 alt-cannadic 只允许 GPL-2.0、jawiki 为未注明版本的 CC BY-SA、SKK 的 edict 为 CC BY-SA 3.0 | 人名、地名、车站名、外来语的扩充优先取 SudachiDict；merge-ut 只取许可证合格的来源 |
| JMdict 与 KANJIDIC2 | EDRDG 许可（CC BY-SA 4.0）只覆盖日文与英文部分，其他语言的释义另有版权；优先级标记 news1/2、ichi1/2、spec1/2、gai1/2、nfxx | 日文词条的中文释义不能取自 JMdict 的其他语言部分 |
| Emoji 图像 | Noto Emoji：字体 OFL-1.1，图像 Apache-2.0，旗帜公有领域，支持 Unicode 18.0；Twemoji（jdecked）：图形 CC BY 4.0，最新 17.0.3 只覆盖 Emoji 17.0；OpenMoji：CC BY-SA 4.0；Apple：禁止再分发，App Store 审核指南 5.2.5 明确第三方键盘不得包含；Telegram 安卓版自带的图像没有授权说明 | §11.5 的样式包；缺字时回退系统字体；绝不打包 Apple 或来源不明的图像 |

数据缺口（S8 继续寻找许可明确的来源，找不到就延后相应功能）：日文词条的常见中文释义、JLPT 词汇分级、日本车站名称全集、专业领域词库。

依据：[rime-ice](https://github.com/iDvel/rime-ice)、[CC-CEDICT](https://www.mdbg.net/chinese/dictionary?page=cc-cedict)、[SudachiDict](https://github.com/WorksApplications/SudachiDict)、[merge-ut-dictionaries](https://github.com/utuhiro78/merge-ut-dictionaries)、[EDRDG 许可](https://www.edrdg.org/edrdg/licence.html)、[JMdict DTD](https://www.edrdg.org/jmdict/jmdict_dtd_h.html)、[jmdict-simplified](https://github.com/scriptin/jmdict-simplified)、[CC 兼容许可](https://creativecommons.org/share-your-work/licensing-considerations/compatible-licenses/)、[UAX #38](https://www.unicode.org/reports/tr38/)、[CLDR](https://cldr.unicode.org/)、[Noto Emoji](https://github.com/googlefonts/noto-emoji)、[Twemoji](https://github.com/jdecked/twemoji)、[App Review Guidelines](https://developer.apple.com/app-store/review/guidelines/)。

### 3.4 不应继承为结论的假设

- "librime 和 Mozc 各自能用，拼起来就能混合整句"：两者都是会话式引擎，各自切分输入，不接受外部候选网格；跨语言整句需要协调层（§5）。
- "Mozc 的固定片段能直接用于所有候选"：只有转换请求支持，建议和预测不支持。
- "Gemini Nano 可以直接在输入法里调用"：ML Kit GenAI 只允许位于最前台的应用推理（§3.2）；默认在 Kotomo 的前台界面中推理，S7 复核。这一限制只针对 GenAI，设备端翻译不受它约束。
- "ML Kit 的校对与重写支持中文"：不支持；Kotomo 因此不为中文提供校对与重写（§11.1）。
- "英文转日文就是音译"：以词典映射为主，音译只作最后的候选。
- "简繁转换只需逐字转换"：需要词组级转换和地区用词，并让地区词库参与候选生成。
- "日文汉字词可以直接得到汉语拼音"：需要字形归一（新字体 → 旧字体 → 简体）和多音字处理；新字体可能与无关的汉字同形（§5.9）。
- "键盘里显示的 Emoji 样式就是对方 App 显示的样式"：不是；提交的是 Unicode，显示由目标 App 决定。
- "Telegram 使用 Apple 风格 Emoji，所以素材可以用"：不能据此推定任何授权。
- "LLM 生成的词库可以直接用"：不可以，必须校验且默认低优先级。
- "首批候选 50 ms 在所有设备上都能达到"：S1 在旗舰折叠屏上测得 p95 为 120–130 ms，目标尚未达到（§16）。
- "主机测试通过等于设备可用"：S2 在真机上才暴露两个缺陷（JNI 字符串末字符丢失、设备上无法创建 build 目录）；S3、S4 的真机结果仍是空白。
- 草案 §3.4 与 §19.1 的 `chida nikainiikou` 是 `chidai nikainiikou` 的笔误（用户 2026-11-04 确认）：`chidai` 是「池袋」的汉语拼音，这些用例验证的都是"拼音 → 日文"加罗马字的整句转换（§13.2）。
- 草案用例 `chocolateokainiikou` 中的 `o` 对应助词「を」（标准罗马字写作 `wo`）：需要一条带代价、只在名词之后生效的"助词 o → を"容错规则（§5.4），不能把它当成普通的「お」。

## 4. 架构

### 4.1 技术选择

| 项目 | 方案 | 现状 |
| --- | --- | --- |
| 应用语言 | Kotlin（最新稳定版），协程与 `Flow`；工具用 Java 单文件程序（`java tool/…`、`java lexicon/…`） | 已采用 |
| 构建 | Gradle Kotlin DSL + 版本目录；本地代码用 CMake（`externalNativeBuild`）；Mozc 用其自身的 Bazel 构建，由脚本产出预构建库供 Gradle 打包 | 已采用；Mozc 的 Android 库由 `scripts/build-mozc.sh` 在开发机上构建（2026-11-10） |
| 键盘与候选栏 | 自定义 View + Canvas；面板可以用 Compose | 已采用；S1 实测 Compose 的 Emoji 面板首帧 73 ms，面板用 Compose |
| 设置应用 | Jetpack Compose，Material 3；呈现参考 MyApps-UI，品牌色与图标由设计稿给出 | 已采用 |
| 中文引擎 | librime（方案 rime-luna-pinyin，LGPL-3.0） | `libkotomo_rime.so`，从源码构建，不带插件与日志；中文数据在构建时预编译 |
| 日文引擎 | Mozc；客户端与 C++ 胶水层自写 | `libkotomo_mozc.so`：会话转换与转换器层的固定片段转换都已实现并在主机通过；应用只用到会话转换 |
| 英文引擎 | AOSP LatinIME 的原生建议代码与二进制词典（取自 HeliBoard v4.2 的维护版本） | `libkotomo_english.so`；词表为 aosp-dictionaries 的 en_US（CC BY 4.0）；手势解码为空 |
| 混合协调层 | 自研 C++：候选网格、解码、跨语言词库运行时、统一候选与 JNI | `libkotomo_core.so`（`core/mixed/`）：会话、请求与快照（契约第 2 版）、经函数表调用三个引擎；混合模式经它运行（Q7，2026-11-11：主机 PASS，设备 NOT_RUN） |
| 简繁与地区用词 | OpenCC（与 librime 同一份库与数据） | 已采用（大陆、繁体、台湾、香港） |
| 跨语言词库 | 自建流水线（`lexicon/`），从 JMdict、Unihan、CC-CEDICT、OpenCC 与 Mozc 词典生成，结果连同来源与哈希可复现（§5.9） | 生成器与样本检查已有；编译成只读的运行时文件 `cross.klx`（`doc/en-us/lexicon-format.md`，2026-11-11），协调层映射它、按键二分查找，随 APK 不压缩打包（APK 因此增加 41.6 MB；用户 2026-11-11 追认，不必过分在意体积） |
| Emoji 关键词 | Unicode CLDR 注释（英、简中、繁中、日），中文关键词另生成拼音键，日文关键词另生成罗马字键 | 已采用（`lexicon/EmojiData.java` → `emoji.tsv`） |
| Emoji 图像 | 默认系统 Emoji 字体；Noto Emoji、Twemoji 作为可选样式包；样式只影响键盘内显示，提交的始终是 Unicode | 系统字体已采用；样式包未做 |
| 存储 | 格式带版本，保留未知字段，使用 UTC 时间；迁移与升级可以回滚 | 设置在 Preferences DataStore，主题是 JSON 文件，剪贴板是加密文件，均带版本；**没有 Room**（§2.5 决定 7）。按 App 记忆与 Emoji 最近使用存在不带版本的 SharedPreferences 中（§0.5） |
| 后台任务 | WorkManager（词库更新、自动备份） | 未引入；librime 的部署在独立进程的服务中进行 |
| 设备端 AI | ML Kit GenAI（经 AICore 调用 Gemini Nano），推理在用户打开的 Kotomo 前台界面中进行 | 已实现（校对与五种重写），未在真机验证（S7） |
| 翻译 | ML Kit 设备端翻译，模型由用户点击下载 | 未做（界面上是占位） |
| 测试 | 主机端 C++ 测试、JUnit（Kotlin 逻辑）、真机验证、延迟测量 | JUnit 87 个（2026-11-09 运行：86 通过、1 个因缺少生成的资源而跳过）；rime 主机检查 35 项、Mozc 7 项、英文 13 项；没有插桩测试（§2.5 决定 8） |

### 4.2 运行结构

目标结构：

```text
触摸 ─→ KeyboardView（主线程）─→ 按键事件 ─→ 引擎线程（唯一）─→ core（C++）
                                              │  组合更新 → 网格增量更新 → 快速解码
                                              ├→ 快照 v1（首批候选）─→ 主线程 ─→ 候选栏绘制
                                              └→ 后续阶段（可被新按键取消）：
                                                 k-best 整句、Mozc/librime 收尾、Emoji、联想
                                                 ─→ 快照 v2 …（代号递增，旧快照丢弃）
提交 ─→ InputConnection.commitText（主线程）─→ 学习更新（引擎线程，延后执行；敏感输入框不执行）
```

- 输入法与设置应用在同一进程；设置的修改经 DataStore 通知引擎线程重新加载。
- librime 部署（编译方案）与词库加载在后台进行，完成前键盘继续使用上一份已部署的数据。
- AI、翻译、备份、同步与下载都不在引擎线程上运行。
- 用户数据（用户词库、学习记录、剪贴板、设置）与系统词库（随应用或下载得到的只读数据）分开存储；替换或回滚系统词库不触及用户数据。
- Mozc 胶水层（含 protobuf、abseil）与 librime（含 Boost）分属不同的共享库，隐藏内部符号，避免同名符号冲突。

现状：唯一的引擎线程（`kotomo-engine`）已有；按键后先画一份临时候选，引擎结果作为第二次更新到达；英文与日文按代号丢弃过期结果，中文按顺序应用、不丢弃。librime 的部署在独立进程（`:deploy`）中进行，键盘保持上一份数据，已做到。三个引擎是三个互不相识的共享库，各有一个 Kotlin 外观类；2026-11-11（Q7）起"core（C++）"是第四个库 `libkotomo_core.so`，混合模式的每次按键经 `engine/Core.kt` 跨一次 JNI，协调层再经三个引擎库交出的函数表调用它们（ADR-008）；候选的过期规则各模式统一为"屏幕上的代号与阶段"（`KotomoService.takes`），中文的提交与组合仍按顺序应用、只有被更新的按键取代的候选不再绘制。设备上 NOT_RUN。中文、日文、英文模式仍各自调用自己的外观类；首批与后续候选的两阶段（§5.5）未做。

### 4.3 模块与目录

目录随第一份真实内容出现，不预建空目录。

```text
app/                Android 应用：输入法服务、键盘与布局、候选栏、面板、设置、存储、剪贴板、AI
core/rime/          librime 的桥接、数据暂存与预编译工具、主机测试
core/mozc/          Mozc 的胶水层（Bazel 包）与主机测试
core/english/       LatinIME 建议核心的桥接与主机测试
lexicon/            词库构建流水线：跨语言词库、Emoji 数据、样本检查
tests/lexicon/      跨语言词库的样本清单
tests/device/       真机检查清单
third_party/        librime、Mozc、OpenCC、HeliBoard（LatinIME 原生代码）等子模块（固定提交）
scripts/            取得与构建上游的脚本
design/             设计稿（HTML）与设计令牌
build-lock.json     工具链、上游提交、数据源版本与哈希
```

`core/mixed/`（协调层，含设备侧的 `device/` 与 `jni/`、主机侧的 `host/`、`tools/` 与 `tests/`）已于 2026-11-11 建立。计划中、尚不存在的目录：`patches/`（对上游的补丁，§17）。`tests/conversion/` 已于 2026-11-10 建立。

草案 §16.2 的模块（Input Coordinator、Language Engines、Dictionary Manager 等）是职责划分：它们落在上表的目录中，不是逐个建类的清单。

### 4.4 引擎 ↔ 应用契约

目标：

- 应用侧一个 Kotlin 外观类，对应少量 JNI 入口，只在引擎线程上调用。
- 输入：按键事件（字符与按下坐标，用于按键纠错）、命令（选择候选、选择片段、锁定片段、部分提交、撤销转换、恢复原始输入、清空、切换模式与选项）、上下文（光标前的文本；敏感输入框不传）。
- 输出：快照，包括组合文本及其片段划分与光标、候选页及每个候选的元数据、快照代号。每次按键只跨一次 JNI；快照用紧凑的二进制格式或 protobuf-lite 序列化，不用逐键 JSON。
- 统一候选字段（草案 §6.1）：候选文字、原始输入范围、来源语言、目标语言、读音、词频、匹配置信度、分段信息、词库来源、是否模糊匹配、是否跨语言转换、是否 Emoji。
- 契约带版本号，写入 `doc/en-us/`；此后一侧改动契约，两侧及其测试在同一变更中更新。

现状（2026-11-12，Q7）：契约第 6 版（E 项加入细化请求与"还有后续"标志；B 项加入目标语言，C 项加入片段读法、锁定、恢复输入、部分提交、撤销，D 项加入学习命令）（`doc/en-us/engine-contract.md`），两侧都已实现并测试：引擎一侧是 `libkotomo_core.so` 的会话（`core/mixed/session.h`），应用一侧是 `engine/Core.kt` 与解码器 `engine/Snapshot.kt`。请求有十四种（第十三种是学习：应用把用户历史给某个读法的代价调整告诉引擎；第十四种是细化：取同一代号的后一阶段）：设置组合、按键（带按下坐标）、退格、清空、选项（智能程度、跨语言开关、各语言权重、无痕）、上下文、选择候选、片段读法、锁定、恢复输入、部分提交、撤销；快照有"提交"与焦点字段，片段带锁定标记。混合模式经它运行，主机上的转换语料在 JVM 中跨同一条边界。**还没有的**：组合内移动光标、多于一级的撤销；上下文命令与按下坐标从 D 项起有读取方（§9.7）；中文、日文、英文模式不经过契约。设备上 NOT_RUN。

## 5. 整句混合输入引擎（核心设计）

本节是草案 §3 的实现方案。**现状（2026-11-11）：§5.1–§5.4 的最小实现已完成（`core/mixed/`，S6 主机 PASS，见 §7），并已作为 `libkotomo_core.so` 接入应用的混合模式（Q7，主机 PASS，设备 NOT_RUN）；§5.5–§5.8 未实现。** 它是默认设计：S6 的结果可以改变实现手段，但不能降低 §13.2 的验收要求。原型与本节设计的出入：(1) 中文与日文不是逐词成边，而是"音节边 / 假名边"成串后交给 librime 与 Mozc 整段转换，词频与语法由引擎承担；(2) 拼音音节取自 librime 已部署方案的拼写表（prism），协调层不带音节表；(3) 各语言的代价是一组暂定常数（`core/mixed/options.h`），不是按语料拟合的校准，§13.2 有四行恰在名次上限；(4) "原语言优先"是协调层的一条排序规则，而不只是代价的结果；(5) 助词规则允许出现在任何日文片段之后（不限名词），由 Mozc 的代价取舍；(6) Emoji 与符号的提议者、语言模型状态、用户历史、增量解码与第二阶段都没有做；(7) 没有"中文词 → 同义日文词"的数据（§5.9 只有按读音与英文释义两条路），语料 T04-002（`diannao` → コンピューター）因此无法通过，需用户决定是否加这类数据或改写该行。2026-11-11（Q7）按用户的要求试了"中文词 → 英文释义 → 日文词"的桥（CC-CEDICT 与 JMdict 共有的释义），只做测量、**没有合入**：宽松规则 45,382 词，随机 24 个约 5 个错；互为首义、日文常用、词性一致且 Mozc 有词条时 10,281 词 / 11,839 条，随机 40 个约 9–11 个错或可疑；再限定中文常用（rime essay 词频 ≥ 2000）1,571 词 / 1,865 条，随机 40 个约 6–8 个错；再要求多条释义中至少两条一致 1,356 条，抽 58 条约 6 条明显错（约 10 %，多为相关但不同义）。`diannao` 桥到的是 コンピュータ（无长音写法，Mozc 代价更低），按"代价明显高于原语言与按读音的候选"估计排在第 6 名左右，T04-002（前 5）多半仍不通过。**用户 2026-11-11 决定暂时删除 T04-002**（`tests/conversion/corpus.tsv` 的表头留有说明，编号不复用），有了可靠的数据来源后恢复；`diannao` 的其它行（T04-001）与各项能力的正反例不受影响。

### 5.1 输入模型

- 输入串是用户按下的拉丁字母和少量分隔符（`'` 与组合中的空格）；每个字符保留按下坐标，供按键纠错使用。
- 分隔符只是边界提示：`chidai ni kai ni ikou` 与 `chidainikainiikou` 都要能转换；分隔符处的切分代价更低，但不是强制边界。
- 组合内可以移动光标、在中间插入或删除；未受影响的前缀结果复用。

### 5.2 候选网格

网格的节点是输入串中的位置，边是"输入串的一段 → 一种解释"。每类解释由一个提议者产生：

| 提议者 | 输入 → 解释 | 数据 |
| --- | --- | --- |
| 中文拼音 | 拼音音节（全拼、简拼、模糊音）→ 中文词 | librime 的拼音切分与词典 |
| 日语罗马字 | 罗马字 → 假名（含 `si`/`shi` 等写法变体）→ 日文词 | Mozc 的组合表与词典 |
| 拼音 → 日文 | 拼音 → 日文汉字词（附日文读音） | 跨语言词库 |
| 英文 | 英文词（含拼写与按键纠错） | 英文词典 |
| 英文 → 日文 | 英文词 → 片假名外来语或语义对应的汉字词 | 跨语言词库 |
| Emoji | 三种语言的关键词 → Emoji | CLDR 派生词库 |
| 符号与数字 | 数字、标点、日期、金额等转换 | 内置规则 |

每条边记录输入范围、解释文字、读音、来源语言、目标语言、各项代价、词库来源、是否模糊、是否跨语言。同一段输入可以同时有多种解释（`sakura` → さくら/桜、Sakura、其他词库的匹配）。

除了引擎自带的词典，所有词库（内置、专业、在线、自定义、学习、跨语言、Emoji）都编译成同一种只读的运行时格式，以同样的方式查询并进入网格（草案 §16.3 的"词库具有统一接口"）；词库来源与优先级是边上的属性，不是不同的代码路径。

### 5.3 解码与评分

- 在网格上做 k-best 束搜索（Viterbi 的 k-best 扩展），状态为（位置、当前目标语言、语言模型状态）；不做从左到右的贪心匹配。
- 路径代价等于各边代价加转移代价，综合草案 §3.3 的各项：原语言匹配、词汇频率、输入路径准确度（拼写、模糊和纠错惩罚）、句子上下文、语言切换代价、语法合理程度、用户历史、自定义词库优先级、模糊音惩罚。
- 各词库的频率先校准到可比较的尺度（每种语言用对数概率并分段线性校准），否则词条多的语言会系统性占优。校准参数由转换语料拟合，写入词库元数据。
- 语言切换有代价：允许跨语言（`zailiucard` → 在留カード），但无意义的频繁切换不能获得更高分数。
- 整句候选有一个目标语言（中文、日文或英文）。跨语言边（拼音 → 日文、英文 → 日文）只出现在目标为日文的路径中；英文词可以原样出现在中文或日文句子中（今天的meeting）。Emoji 不进入整句，只作为独立候选。
- 智能程度三级与各语言权重（§2.3）改变的是先验代价，不改变解码算法。
- 用户历史用带衰减和最少证据阈值的平滑计数，避免少量偶然输入改变长期习惯（草案 §6.4）。

现状（2026-11-12，Q7 的 E 项）：**校准做了一轮，结论是常数不动；规则改了一处。** `tests/conversion/calibrate.sh` 把 `core/mixed/options.h` 里的 13 个先验代价逐个取默认值的 0.5、0.75、1.25、1.5、2 倍，每个取值都跑整份语料（协调层路线：混合 47 行、单语 69 行）并与基线逐行比较。65 个取值里没有一个能在不回退任何一行的前提下多通过一行：多通过一行的取值（`pinyin_syllable` ≥ 1250、`japanese_word` ≤ 1125、`english_to_japanese` ≤ 375，各修复 1 行）同时都使另一行回退。所以现有常数在这份语料上已是局部最优，保持不变。T04-020 改由规则修复：原语言优先从"只看首位"推广为"跨语言候选不得排在它所源自语言的全部候选之前"（`change` 的英文原词不再排在 変える 之后），整份语料 0 回退、1 行修复。**没有做的**：按语言的分段线性校准与写入词库元数据的校准参数（现在仍是全局常数）；语言模型状态；最少证据阈值（学习从第一次选择起生效，靠上限与衰减约束，§9.9）。

### 5.4 按目标语言收尾

- **日文**：解码结果是"读音串 + 已固定的片段"，例如 [池袋/いけぶくろ（固定）] + [に] + [かいにいこう]。交给 Mozc 转换时，固定片段作为 `FIXED_VALUE` 片段传入（带读音和合法的 lid/rid，取自 Mozc 词典中的同一词条），其余部分由 Mozc 的词典、连接代价和活用规则转换，得到「池袋|に|買いに|行こう」及每个文节的候选。**S3 已在主机上证明这条路可行**（转换器层的 `ApplyConversion`，固定 池袋 + `にかいにいこう` → 池袋に買いに行こう），原定的两条退路（临时用户词条；协调层内自建日文网格）目前不需要，只在设备上行不通时再启用并写 ADR。
- 助词：Mozc 的会话转换把罗马字 `wa` 当作「わ」，`watashiwanihonjin` 得到「私羽日本人」（S3 实测）。协调层需要带代价的助词规则：`wa` → は、`o` → を、`e` → へ，只在名词之后生效；`chocolateokainiikou` 中的 `o` 即属此类（§3.4）。
- **中文**：拼音片段交给 librime，得到整句与词候选；英文片段原样保留。S2 的结论：按片段使用会话接口（`set_input` + 候选迭代）在主机上约 0.2 ms 一个前缀，足够；不需要 `register_module` 插件。
- **英文**：英文词序列，带大小写、拼写纠错与短语补全。
- 收尾结果保留片段结构，供 §5.6 的局部修改使用。

### 5.5 增量解析与两阶段候选

- 每次追加按键只新增以新位置结尾的边（词典按前缀索引查找），前向分数只重算受影响的后缀；删除时截断；在组合内移动光标时只重建受影响的区间。
- 第一阶段（目标：真机 p95 ≤ 50 ms）：最佳路径加各语言的首个词候选，立即显示。
- 第二阶段（异步，可被下一次按键取消）：k-best 整句、Mozc/librime 收尾、Emoji、联想，按代号递增更新候选栏；过期结果丢弃。

现状（2026-11-12，Q7 的 E 项，契约第 6 版）：**代码完成，主机与模拟器验证；真机 NOT_RUN（§13.4 的延迟没有量过）。** 两阶段：十六个字母以上的组合，按键的回答只含每种目标语言最好的一句（阶段 0，带"还有后续"标志）；应用随后在引擎线程上另排一项工作请求细化，得到同一代号的阶段 1（完整的 k-best 与按键纠错）；这项工作排在已在等待的按键之后，发现有更新的按键就跳过，所以输入不等待第二阶段。较短的组合一次给全。增量：会话在输入同一个组合期间记住各引擎的回答（`cached_engines.h`），多按一个键只询问以新字母结尾的片段，退格不询问，组合清空时丢弃（`session_test` 的 Q7E-incremental-* 用计数的引擎验证）；网格与前向分数仍然每键重建（内存中的计算，不调用引擎）。**没有做的**：前向分数只重算受影响的后缀；组合内移动光标；第二阶段在进行中被打断（现在是开始前检查，一旦开始就做完）；Emoji 与联想仍由应用在两阶段之外加入。

### 5.6 整句候选与局部修改（草案 §3.4）

- 候选栏显示完整的句子候选，可展开整句预览，可查看分段候选。
- 点击某个片段，列出覆盖这段输入的所有解释（三种语言与引擎候选）；选中后该片段被锁定，其余部分在此约束下重新解码。已确认的片段不被重写：修改「池袋」时，「に買いに行こう」不变。
- 支持撤销上一次转换、恢复原始输入、保留英文原文、部分提交后继续输入后续内容。
- 片段边界可以调整（文节伸缩），调整后同样只重算受影响的部分。

### 5.7 语法要求（草案 §3.5）

- 日文：助词搭配、动词与形容词活用、常用表达、词语连接、敬语与普通形、片假名外来语、专有名词与地名、用户的文体偏好。主要由 Mozc 的转换器承担；协调层负责跨语言片段与 Mozc 的衔接。
- 中文：拼音切分歧义、同音词、常用搭配、上下文语义、简繁地区用词。主要由 librime 及其语言模型承担。
- 英文：单词边界、拼写纠错、自动大小写、下一词预测、常见短语补全。

### 5.8 规则引擎与 AI 的分工（草案 §3.6）

正常打字只用规则、词典、语言模型和候选搜索。Gemini Nano 只用于用户主动触发的复杂文本处理。可选的本地轻量重排序模型只有在满足延迟预算时才启用，并始终保留传统算法路径；未经 ADR 不引入。

### 5.9 跨语言词库

生成器（`lexicon/CrossLexicon.java`）与样本检查（`lexicon/CheckSamples.java`，34/34，反例 0/8）已在 S5 完成；运行时查询与进入网格已完成（`core/mixed/cross_lexicon.h`）：两张表由主机工具 `kotomo_lexicon_compile` 编译成只读文件 `cross.klx`（格式第 1 版，`doc/en-us/lexicon-format.md`；1,137,501 条、41.6 MB），协调层就地映射、按键二分查找、每个偏移都检查；固定词的词性 ID 由 Mozc 胶水层按读音与表层形式自己查出，文件里不存。规则：

- **拼音 → 日文汉字词**（草案 §5.2）：取 Mozc 词典中全由汉字构成的词条（普通名词、专有名词、地名、车站名、人名、专业术语等），逐字求汉语读音：先把新字体映射到旧字体（Unihan 18.0 的 `kJapaneseOldVariant`，辅以 OpenCC 的日文新字体表），再转为简体，然后取拼音——优先用中文词典（CC-CEDICT）中同形词的词级读音，否则用 Unihan 的 `kMandarin`；多音字展开并加代价。必须先映射旧字体：「芸」直接取读音是 yún，而作为「藝」的新字体应读 yì。例：池袋 → `chidai`；東京 → `dongjing`；面接 → `mianjie`；在留 → `zailiu`。用户 2026-11-04 的两项决定：Unihan 给出的每个 `kMandarin` 读音都算数（含日本国字，如 込、峠），只有完全没有读音的字才跳过其所在的词；OpenCC 词组表带来历史写法时，词条同时保留历史读音与按字面的读音（世論：`yulun` 与 `shilun`）。候选同时显示日文读音（池袋 / いけぶくろ）。用户可以自定义映射。
- **英文 → 日文**（草案 §5.3）：从 JMdict 的英文释义反查，分三类：(1) 常见外来语（片假名词，以 `languageSource` 判定）；(2) 语义对应的汉字词（`school` → 学校）；(3) 没有现成词条时的音译候选——排在最后、可单独关闭，不当作常用词。不以逐字母替换作为英文转日文。
- 日文词条以 Mozc 词典的条目为准（读音、表层形式、词性 ID），使固定片段能带合法的 lid/rid 进入转换（§5.4）；不在 Mozc 词典中的词（用户自定义、纯假名映射）使用通用名词的词性。
- 校验：每类映射都有人工复核的样本清单和不应出现的反例（`tests/lexicon/samples.tsv`）；覆盖率与错误率写入词库元数据。
- 许可：JMdict 与 CC-CEDICT 的派生数据遵循 CC BY-SA 4.0，按 EDRDG 的要求署名（§15.1）。

## 6. 阶段依赖和验收关卡

```text
P0 技术验证与工具链（G0）
 ├─ S1 IME 骨架与延迟基线 ───────────────────────────┐
 ├─ S2 librime ──────┐                              │
 ├─ S3 Mozc ─────────┤                              │
 ├─ S4 英文引擎 ──────┼─→ S6 混合整句原型（主机）──────┤
 ├─ S5 跨语言词库 ────┘                              │
 ├─ S7 输入法中的 Gemini Nano（独立）                 │
 └─ S8 许可证与数据源审查                             │
                                                    ↓
 P1 基础可用版本（G1）→ P2 核心混合输入（G2）→ P3 高级输入体验（G3）→ P5 扩展与优化（G5 = 1.0）
              └──────→ P4 AI 与个性化（G4；AI 部分只依赖 P1 与 S7，可与 P2、P3 并行）
```

阶段（P）是需求的归属，关卡（G）是验收，§0.3 的队列是实际的执行顺序。依赖图不要求多个 Agent；单个 Agent 也按这个顺序推进。S7 失败只影响 P4 的 AI 部分。P1 不必等 S6；P2 的整句实现必须等 G0。P3、P4 中已经提前做了的部分（剪贴板、写作助手、librime 运行时词表）不改变关卡的顺序：它们在各自的关卡验收。

| 关卡 | 必须证明 | 未通过的处理 | 现状（§0.1） |
| --- | --- | --- | --- |
| G0：可行性 | librime、Mozc 与英文引擎在 `arm64-v8a` 真机上经 JNI 运行；S6 原型在主机上对 §13.2 的用例给出结果与差距分析；延迟、内存与体积基线已测；许可证清单完成 | 不开始 P2 的整句实现；改选引擎或调用深度，并写 ADR | NOT_RUN |
| G1：基础输入 | 三种单语模式在真机上可日常使用；敏感输入框不学习；致谢、许可证与隐私页面就位 | 修复后再发布第一个版本 | NOT_RUN |
| G2：混合输入 | §13.2 的用例达到规定名次；单语语料没有回退；延迟预算达标 | 继续 P2，不用扩展功能掩盖 | NOT_RUN |
| G3：完整输入体验 | §10 各项在真机上通过；词库导入的校验与回滚可用 | 未完成项明确列出 | NOT_RUN（真机）；主机与模拟器自检见"G3 验收"（2026-11-13） |
| G4：AI 与个性化 | 支持的设备上 AI 可用且符合 §14；不支持的设备体验无损；备份恢复往返正确 | AI 不可用时如实标注，不用在线 AI 代替 | NOT_RUN |
| G5：1.0 | §18 的完成清单全部满足 | 只完成一部分时按层级交付 | NOT_RUN（真机）；主机与模拟器自检见 §18 末尾（2026-11-13） |

每通过一个关卡，补丁版本号加 0.0.1（`AGENTS.md`）。当前发布基线见 §0.1。

## 7. P0 — 技术验证与工具链

工具链、Gradle 工程、`build-lock.json` 与子模块已就位；各项的证据在 `doc/en-us/platform-notes.md`，上游结论在 `upstream.md`。下表是每个验证项相对其原始要求的结果与余项；余项完成后才能判定 G0。

| 验证项 | 结果 | 已有的证据 | 余项 |
| --- | --- | --- | --- |
| S1 IME 骨架与延迟基线 | PASS（真机） | Galaxy Z Fold（SM-F971U1，Android 17，release）：按键 → 键绘制 p95 19–21 ms；按键 → 候选绘制 p95 120–130 ms；首帧 11–14 ms；内存 61–80 MB | 候选延迟未达 §13.4 的 50 ms 目标，差距要有解释或改进（Q2） |
| S2 librime | PASS（真机与主机） | 构建时预编译数据；主机检查 35 项；敏感输入框用不建用户词典的方案 | 原要求中的"比较候选方案与词库在中文语料上的表现"没有做（只用了 luna_pinyin，也没有语料）；设备上的部署时间、内存与体积没有系统记录 |
| S3 Mozc | 主机 PASS；真机 NOT_RUN | 主机 7/7：`わたしはにほんじん` → 私は日本人；固定 池袋 + `にかいにいこう` → 池袋に買いに行こう | 真机上的这两个转换；体积、内存、延迟（Android 库已在本机复现，模拟器上日文能转换，2026-11-10） |
| S4 英文引擎 | 主机 PASS；真机 NOT_RUN | 主机 13/13（纠错、邻键、补全、下一词、反例）；库约 360 KB | 真机结果与延迟；应用还没有把按下坐标传给引擎（§8.2） |
| S5 跨语言词库 | 主机 PASS | 样本 34/34 达到名次，反例 0/8；拼音 → 日文覆盖 Mozc 全汉字词条的 99.97 % | 产物还没有被任何引擎使用（S6） |
| S6 混合整句原型（主机） | 主机 PASS（2026-11-11） | `tests/conversion/run.sh`：协调层接三个主机版引擎，混合语料 23/24，§13.2 的每一行都达到名次（T05-001 第 3、T05-002 第 3、T05-003 第 2、T06-001 第 3、T06-002 第 2、T07-001 至 003 第 1、T07-004 第 3、T07-005 第 1）；单语行在本语言候选中 43/54，T03-001 靠助词规则首选「私は日本人」；应用路线 75/97 无回退；单元测试 98 项（`platform-notes.md`） | 差距：T04-002 没有数据来源；四行恰在名次上限，代价未校准（§5 的现状）；设备侧全部未做（Q7） |
| S7 输入法中的 Gemini Nano | PASS（真机：Galaxy Z Fold8，2026-12-06） | 写作助手已按“前台界面推理”设计实现；Galaxy Z Fold8（2026-12-06）实测确认前台 `AiActivity` 的 Gemini Nano 校对/重写与键盘面板内的 ML Kit 设备端翻译均可正常使用（模拟器侧另有 `TranslateTest` 3/3 与 `AiHandoffTest`） | 从 `InputMethodService` 直接调用 GenAI 未运行，因用户已决定维持前台 `AiActivity` 设计（反馈 B7）；不支持 Gemini Nano 的真机降级检查（清单 `24.8`）仍待核对 |
| S8 许可证与数据源审查 | PASS（2026-11-12，文档；未核实项与待用户决定项见 `third-party.md`） | 来源审查表给出每个来源的版本、许可证、结论；ML Kit 的数据收集已读并写入隐私政策；Android 15 起未受信任的通知监听者读不到验证码（§10.7 的功能可能只在 Android 14 及更早可用）；Play 的用户数据政策没有专门针对通知读取的条文；数据缺口：日中释义、JLPT 分级等待，车站名可取 MLIT N02 加读音，日文领域词库等待 | 仍未核实：EDRDG 更新规则是否被满足、Noto Emoji 例外、OpenMoji、駅データ.jp、Wiktionary 条款；Play Console 的权限声明表单 |
| 契约与 ADR | 部分 | `decisions.md` 的 ADR-001 至 ADR-010；契约第 1 版在 `engine-contract.md`；ADR-008（协调层的位置，方案 (b)）、ADR-009（快照格式）、ADR-010（决定 5、6）按默认推进、待用户追认（2026-11-11） | 用户追认 ADR-008 至 ADR-010；存储方式的 ADR（决定 7） |

S6 的设计要点（已按此实现，2026-11-11；主机上 librime 与 LatinIME 核心直接链接，Mozc 经 `kotomo_mozc_service`）：`core/mixed/` 中与引擎无关的 C++ 协调层，网格边包括拼音片段、英文词、假名片段、按读音命中的日文词、拼音 → 日文与英文 → 日文的跨语言词（S5 的词表，按键排序）；每种目标语言做 k-best；收尾通过回调交给 librime（主机上直接链接）和 Mozc（主机上经一个读写标准输入输出的行服务，调用胶水层已有的会话转换与固定片段转换）。原型可以先不做 Emoji 与符号的提议者、语言模型状态、频率校准、用户历史和增量解码，但收尾的回调从一开始就要返回片段结构而不是字符串，否则 §5.6 的局部修改接不上。

## 8. P1 — 基础可用版本（草案 Phase 1）

P1 的代码在 `21cd65c` 提交，`./gradlew check` 当时通过（79 个单元测试）。2026-11-09 逐项核对代码的结论是：大部分已实现，但**不是全部**；每节的"缺口"是 G1 之前要补的（Q2），除非注明归入后面的阶段。

### 8.1 输入法框架与键盘

- 输入法服务；设置应用首页引导启用和切换到 Kotomo。
- Gboard 风格的布局：中文拼音 26 键、英文 QWERTY、日语罗马字布局、数字键盘、符号键盘。
- 长按按键选择符号、按键弹出预览、按键震动与音效、空格键左右滑动移动光标、长按空格切换语言、删除键滑动批量删除、长按删除连续删除、双击空格输入句号、快速插入 Emoji、自动大小写、智能空格；每个手势单独开关。
- 横屏与竖屏都可用（横屏分离布局在 P3）。
- （本计划补充）Direct Boot：设备首次解锁前，键盘只使用设备保护存储中的只读内置数据，不读写任何个人数据（锁屏密码输入）。
- （本计划补充）无障碍：自定义 View 键盘提供无障碍节点，TalkBack 可以逐键朗读。

现状：已实现（三种字母模式共用一套 QWERTY，只有标点不同；首次解锁前没有日文）。缺口：无。

### 8.2 三种单语模式

- 中文：librime 的全拼、整句输入、长句预测、自动造词、词频学习、拼写纠错；中英混输的基本形态（英文原样作为候选）。
- 英文：词典预测、按键与拼写纠错、自动大小写、下一词预测基础版。
- 日文：Mozc 的罗马字 → 平假名、片假名、汉字，整句转换、文节调整、预测。
- （本计划补充）面向 API 37 时，用 `TextAttribute.Builder.setTextSuggestionSelected()` 标记组合中当前选中的转换片段。
- 模式切换：语言键、长按选择、顺序与隐藏、按 App 记忆与固定、保留未提交文字（§2.3）。

现状：三种模式都能转换（日文的 Mozc 库在本机构建，2026-11-10 在模拟器上确认）。缺口：

- ~~中文：没有"英文原样作为候选"；方案中没有启用拼写纠错。~~ 2026-11-10：原样的字母排在两个最佳候选之后（T01-013、T01-014）；拼写纠错其实一直由 luna_pinyin 的 `spelling_correction`/`key_correction` 规则提供（T01-012、T01-015），librime 的 `enable_correction` 在 1.17 中不可用（`upstream.md`）。
- ~~英文：按下坐标没有传给引擎~~ 2026-11-10：每个字母的按下位置按键内比例映射到引擎的布局并传入（`English.touchPoint`，单元测试）；真机上的效果待 G1 清单。
- ~~日文：没有文节调整、预测与"日文不可用"的提示~~ 2026-11-10：读音的补全预测（至多三个排在整句之后）；展开箭头打开片段面板，逐段选择、缩短、延长，已选片段不被改写（§5.6）；每个候选显示自己的读音；没有 Mozc 数据时候选栏说明。主机 Mozc 测试 11/11，语料 T03 14/15，模拟器插桩 5/5 与截图核对。
- ~~`TextAttribute` 只用在中文路径~~ 2026-11-10：日文也带转换候选，选过片段后标为已选中。
- ~~模式切换：没有自定义顺序、隐藏与按 App 固定；切换时直接提交组合，而不是保留。~~ 2026-11-11：设置的"输入模式"页调整语言选择的顺序、隐藏模式（至少留一个）并列出固定了模式的 App；快捷面板的"在此固定这个模式"为当前 App 固定模式（固定优先于按 App 记住的模式与代码输入框的英文）；切换模式时组合中的字母不提交，交给新模式的引擎（中文 ↔ 日文、英文；混合与中文共用 librime，不动）。按 App 记忆与 Emoji 最近使用改存带版本的 `files/keyboard/memory.json`（`settings-format.md`），旧的 SharedPreferences 只读不删。单元测试与插桩测试（切换保留字母、固定模式）。

### 8.3 基础混合模式

- 三个引擎并行产出词级候选，按 §2.3 的原则合并排序（不含跨语言整句）。`diannao`、`coffee`、`sakura`、`nihon`、`apple`、`neko`、`ai` 的候选包含 §2.3 示例所列的语言。

现状（2026-11-11，Q7）：**按决定 5 并入协调层，代码完成；主机 PASS，设备 NOT_RUN。** 混合模式的组合保存在键盘（字母、空格与撇号），每次按键经 `engine/Core.kt` 交给协调层，候选取自快照，Emoji 按 `mixed.weight_emoji` 放置，原样的字母排在最后。`mixed.level`、`mixed.weight_*`、`mixed.space` 与 `mixed.cross.` 的 `pinyin_to_kanji`、`english_to_kanji`、`english_to_katakana`、`whole_sentence`、`emoji` 都有了读取方；`pinyin_to_katakana`（没有数据来源）、`readings` 与全部 `japanese.cross.*`（日文模式尚未经协调层）仍没有。组合中空格只标出边界（决定 6），回车或点选提交，标点先提交首选；提交的内容在引擎线程上按按键顺序决定。§2.3 的示例与 §13.2 的用例在应用路线的语料中全部通过（T04-002 已由用户暂时删除，见 §13.2）。

### 8.4 简繁转换

- 大陆简体、台湾繁体、香港繁体；手动切换、候选栏快速切换、按 App 记忆；OpenCC 的词组级转换与地区用词（例：网络/網路、软件/軟體、鼠标/滑鼠、视频/影片、信息/資訊）。地区词库参与候选生成在 P3。

现状：已实现（另有不带地区用词的"繁体"），主机测试 T11。缺口：无。

### 8.5 候选栏

- 横向滑动、展开全部候选、长按候选查看读音与来源、删除学习记录（降权与屏蔽在 P2）。

现状：已实现。2026-11-10 起日文候选的"读音"是该候选自己的读音。缺口：无。

### 8.6 Emoji 与主题（基础）

- Emoji 面板：分类浏览、常用与最近使用、搜索（CLDR 关键词）、肤色选择；提交 Unicode。
- 主题：浅色、深色、Material You 动态配色，以及高度、圆角等少量参数；主题以 JSON 存储。

现状：分类、最近使用、肤色与主题已实现；候选栏里已有按英文、拼音、罗马字联想的 Emoji。~~缺口：面板里没有搜索框；只有"最近使用"，没有"常用"。~~ 2026-11-11：面板底栏的搜索标签让字母键输入查询词（显示在候选栏，不进入输入框），按 CLDR 关键词的英文、拼音与罗马字查找，回车或点选发送；"常用"列出发送两次及以上的 Emoji（按次数），在"最近使用"之前；次数存于键盘记忆（`emoji.uses`），敏感输入框与无痕模式下不记录。中文汉字关键词要等搜索能输入汉字（混合模式之后）才可用。缺口：无。

### 8.7 输入框适配（草案 §10）

利用 `InputMethodService`、`EditorInfo` 等接口识别输入框类型，自动调整布局、模式和候选策略：

| 输入框 | 行为 |
| --- | --- |
| 邮箱 | 优先提供 @、. |
| URL | 优先提供 /、.、.com |
| 搜索 | 显示搜索按钮 |
| 聊天 | 显示发送或换行按钮 |
| 电话 | 电话数字布局 |
| 数字 | 数字键盘 |
| 密码 | 关闭学习、AI 和历史记录 |
| 代码 | 英文优先、符号优化（完整代码模式在 P3） |

按输入类型调整标点、空格、大小写、回车键、候选生成、自动纠错与布局。无法提供标准编辑能力的输入框使用兼容模式，保证基本字符输入正常。

现状：已实现，单元测试 T13。2026-11-10：带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 的输入框能转换中文与日文而不学习；"敏感"只有 `Fields.sensitive` 一处定义，直接输入由 `Fields.direct` 判定；单元测试与模拟器上的插桩测试（T12）覆盖。缺口：无。

### 8.8 设置应用、关于与隐私

- 设置：模式、键盘、候选、隐私（清除学习数据、无痕模式）、关于。
- "关于与致谢"页面、开源许可证页面、第三方组件与数据来源（§15）。
- `PRIVACY_POLICY.md` 与应用内的隐私说明。

现状：各页面、无痕模式、致谢、许可证与数据来源页都在。~~缺口：没有"清除学习数据"（隐私页只能清除剪贴板）~~ 2026-11-11：隐私页的"清除学习数据"确认后删除 librime 学到的词与词频、Mozc 的历史、Emoji 历史与按 App 记住的模式和字形（保留设置、为 App 固定的模式、词库与剪贴板）；键盘在运行时在引擎线程上关闭并重开引擎（单元测试、插桩测试）。~~其余缺口：词库页是占位说明（§10.5）~~（Q3 已做词库页）；设置里有一批没有读取方的开关，属于 §8.3，按决定 5 并入 Q4/Q7。2026-11-11：英文界面下四个选项的分段按钮（简体/繁体/台湾/香港）在单词中间断行，已改为较小的标签。

### 8.9 发布管线

- 版本号、签名（密钥只存在于 CI 机密与维护者的离线副本中）、release 构建（R8）、Actions 发布产物、`version-history.md`。

现状：版本 0.1.0（`versionCode` 1）、签名配置、R8 与按 ABI 拆分都在；CI 2026-11-14 在公开仓库上重建，推送触发的作业通过（§2.5 决定 2）；发布作业只在 `v*` 标签上运行，还没有运行过。

### 8.10 平板、折叠屏与单手模式（用户 2026-11-04 要求）

- 布局按窗口尺寸类别（紧凑、中等、展开）与实际可用宽度计算：键宽、键高、间距与候选栏密度都由令牌和可用尺寸推导，不写死手机尺寸；分屏、多窗口与自由窗口下按实际窗口布局。
- 平板：大屏上限制键盘的最大宽度（居中或靠边），横屏时键高随屏幕高度缩放；候选栏一次显示更多候选，整句候选可以展开得更宽。
- 折叠屏：折叠与展开、外屏与内屏切换、半折叠（桌面姿态，用 Jetpack WindowManager 的折叠特征识别铰链位置）时立即重新布局，组合内容与候选不丢失；按键不落在铰链区域。
- 单手模式：左手、右手切换，宽度可调；空出的一侧提供切换方向与恢复全宽的按钮；按设备与方向分别记住设置。
- 设计稿（`design/`）给出紧凑、中等、展开三种宽度与单手模式下的键盘和候选栏。

现状：尺寸类别、最大宽度、铰链分离与桌面姿态已实现，单元测试 T14。~~缺口：单手模式的宽度是固定值，不可调；设置是一个全局值，没有按设备与方向分别记住。~~ 2026-11-11：拖动按键内侧的竖条调整宽度（66–92 %），设置的"布局与尺寸"页也有宽度滑块；方向与宽度按屏幕（最小宽度 dp）与方向分别存于键盘记忆的 `one_handed`，旧的全局 `layout.one_handed` 只作为没有记录的屏幕的初值（单元测试、插桩测试、模拟器截图）。真机的折叠屏内外屏切换待 G1 清单。缺口：无。

### G1 验收

- 三种单语模式在真机上达到单语语料（T01–T03）规定的名次。语料与运行器还不存在（Q2）。
- 密码类输入、`IME_FLAG_NO_PERSONALIZED_LEARNING` 与无痕模式下不学习、不记录（T12）。
- 首批候选延迟、输入法冷启动和内存达到 §13.4 的目标，或记录差距与原因。
- §8.10 在一台平板、一台折叠屏（含折叠与展开切换、半折叠）和手机的单手模式下通过（T14）。
- release 构建在真机上可用；致谢、许可证与隐私页面完整。

真机部分按 `tests/device/checklist.md` 判定。清单是针对 `21cd65c` 写的，用户 2026-11-04 回复只能看到界面、无法逐项验证，至今没有任何一行被记录；补完缺口后清单随新的 APK 更新，再交给用户。

## 9. P2 — 核心混合输入（草案 Phase 2，最主要的开发阶段）

2026-11-11（Q7）：协调层已接入应用的混合模式（§8.3 的现状）。B 项完成：§9.1 的歧义语料（T04-020 至 T04-033，16 行中 15 行通过；`change` 的英文原词排在第 6，属代价校准，留给 E）、候选栏的日文读音、日文模式经协调层取跨语言候选（T03-020 至 T03-023）；模拟器 `MixedTypingTest` 12/12，真机 NOT_RUN。§9.5、§9.7–§9.9、两阶段与增量解码、代价校准尚未开始。§9.6 的中文模糊音已在 Q3 完成。

### 9.1 三语言同时识别

- 按 §5.2–§5.3 实现完整的候选网格与解码；智能语言识别体现为评分（拼音音节合法性、罗马字合法性、词典命中、频率、用户历史），不另设独立的分类器。
- 语料中加入大量歧义输入：英文与拼音同形（`change`、`hang`、`long`、`men`、`fan`）、罗马字与拼音同形（`kai`、`ni`、`ai`）。

### 9.2 整句连续混合输入（草案 §3.1–§3.3）

- 无空格、无语言标记的连续输入：`chidai ni kai ni ikou` → 池袋に買いに行こう，`zailiucard` → 在留カード，`chocolateokainiikou` → チョコレートを買いに行こう（预期分段 chocolate | o | kai | ni | ikou）。
- 多路径解析：Trie/FST 词典索引、输入规则转导、多路径分词、候选网格、束搜索、N-gram 语言模型、用户词频与上下文重排序。
- 增量解析与两阶段候选（§5.5）。
- 2026-11-13（真机反馈 A7）：还没打完的最后一个音节也参与转换——中文按 librime 的补全（`shur` → 输入），日文把这几个字母原样留在句子之后；此前未完成的输入没有候选，或只剩毫不相干的跨语言词（`shur` → スモールヒル都市再生機構）。规则在 `engine-contract.md`。
- 2026-11-13（真机反馈 A3）：整句在真机构建上是第一候选，问题出在打到一半时——`chidai ni kai` 的日文读法把 に 和 かい 并成了 二階，看不到 `kai` 自己的日文读法。输入的空格现在也是日文转换的边界（Mozc 函数表第 2 版，片段两端固定）。

### 9.3 中文拼音 → 日文（草案 §5.2）

- 常见日语汉字词、汉字姓名、日本地名、车站名称、专业术语、用户自定义映射；候选显示日文读音；简体、繁体、新字体的字形归一（§5.9）。

### 9.4 英文 → 日文（草案 §5.3）

- 区分常见外来语、语义对应的汉字词与音译候选；优先采用经过校验的映射（§5.9）。

### 9.5 局部修改与撤销（草案 §3.4）

- 按 §5.6 实现：片段选择、锁定、重算、撤销、恢复原始输入、保留英文原文、部分提交。

现状（2026-11-12，Q7 的 C 项，契约第 4 版）：**代码完成，主机与模拟器验证通过；真机 NOT_RUN。** 引擎：锁定的片段是网格里的固定边，其它提议不得与它重叠，各目标语言的每个候选都原样带着它；继续输入保留锁定，退格删进最后一个锁定只去掉它；部分提交后剩余部分带着锁定继续组合；撤销一级，提交后的任何按键使它失效（`session_test` 的 T09-*，含切开锁定的范围、过期的回答、片段内部的边界三类反例）。应用：混合模式候选栏的展开箭头打开片段面板，点片段列出它在各语言的读法，输入的字母排在第二位（保留英文原文）；"提交到这里"与"恢复输入"；整句提交后紧接着的退格撤销（提交后带了标点时不提供）。模拟器 `MixedTypingTest` 的两项 T09。已知差距：日文句子里不进入 Mozc 的片段（英文词，或锁定为输入字母的片段）把句子分成各自转换的两段，后一段没有前文（`chidai` 保留字母后，其余读成 二階に行こう）；部分提交后的剩余部分同样如此。光标不能在组合内移动。

### 9.6 模糊音（草案 §4.2、§5.5）

- 中文声母 z/zh、c/ch、s/sh、n/l、f/h、l/r；韵母 an/ang、en/eng、in/ing、ian/iang、uan/uang；每条规则独立开关。拼音缺字、多字纠错，邻近按键误触纠错，音节边界纠错，用户自定义模糊音。精确匹配优先于模糊匹配。
- 日语罗马字的等价写法（不加惩罚）：

| 输入 | 结果 |
| --- | --- |
| si / shi | し |
| ti / chi | ち |
| tu / tsu | つ |
| hu / fu | ふ |
| zi / ji | じ |
| sya / sha | しゃ |
| tya / cha | ちゃ |

- 另外支持 n/nn 等鼻音规则、长音输入变体、促音（重复辅音）和小假名。容错（加惩罚）：片假名长音容错、常见拼写错误、邻近按键误触。等价写法与真正的错误容忍分开处理，防止过度模糊匹配。

2026-11-11 用户决定（§2.5 决定 16、17）：共享字母的规则不得连带；精确匹配不要求严格先于模糊匹配。决定 16 已于 2026-11-11 修正（Q8 的 D 项，见 `upstream.md`）：每条规则把派生结果写成大写、最后改回小写，不学习的方案不再重复应用补丁；T08-N21、T08-N22 PASS，T08 32/32。现状（2026-11-11，Q3，已合入 `main`）：**中文 11 条规则代码完成，主机与模拟器验证通过；真机 NOT_RUN。** `ime/Fuzzy.kt` 生成规则文件，`KotomoService.syncRimeBuild` 在设置读出后写出它并在部署进程中部署、全部关闭时回到预编译数据；中文页每条规则一个开关（四种语言）。主机：`FuzzyTest` 与设置往返测试通过，`FuzzyRimeTest` 3/3（2026-11-11 加上两个方案都不连带）（把应用生成的文件原样喂给 librime：z/zh、不学习的方案、暂存后换入、全部关闭），语料 T08 28/29，原有 68 行无回退。发现：共享字母的规则会连带（同时开 n/l 与 l/r 时 `rihao` → 你好，T08-N21），已于 2026-11-11 修正（见上）；`fuzz` 只把模糊拼写的权重减半，单字时频率高得多的模糊匹配仍可能排在精确匹配之前（`zi` → 之 先于 子）。模拟器（2026-11-11，Android 17，x86_64，debug）：`FuzzySettingsTest` 2/2——打开 z/zh 后部署并换入，`zongguo` 得到中国；全部关闭后回到预编译数据。注意：预编译数据必须在改动 `core/rime/data/` 后用 `scripts/prebuild-rime.sh` 重建，否则 T08 全部失败、键盘上的模糊音也不生效；换入后的第一次输入仍可能落在旧构建上（换入期间输入的字母直接上屏），测试因此最多尝试三次。n/l 与 l/r 的连带、精确匹配是否严格优先的决定见 §2.5 第 16、17 项。下面是实现所依据的设计：

- 设置：每条规则一个键 `chinese.fuzzy.<规则>`，中文页每条规则一个开关，默认全部关闭。
- 引擎侧：模糊音是 librime 方案里 `speller/algebra` 的规则（`upstream.md`）。方案补丁 `luna_pinyin_simp.custom.yaml` 可选地引入用户目录下的 `kotomo_fuzzy.yaml`（文件不存在时方案不变）；应用按开启的规则生成这个文件，每条规则双向。
- 部署：规则变化后在后台部署进程中重新部署，键盘在完成前继续用上一份数据；部署标记要包含规则文件的哈希，部署期间规则又变了就再部署一次；全部关闭时删除规则文件并回到随应用预编译的数据，不在设备上编译。
- 测试：主机 T08——开启 z/zh 后 `zongguo` → 中国，关闭时不出现，`zhongguo` 与 `nihao` 不受影响；设置的往返测试；语料加正例与反例。

实现时注意：

- 主机测试要把应用生成的规则文件原样喂给 librime，而不只是手写一份等价的规则；生成与消费两端各测各的会漏掉格式问题（如引号的写法）。
- librime 的派生规则是链式应用的：同时开启 n/l 与 l/r 时要确认不会连带产生 n↔r（2026-11-11 已修正：派生结果先写成大写；包含别的方案的方案不要再写明同一个 `.custom` 补丁）。
- 不学习的方案（`luna_pinyin_simp_private`）也必须带上模糊音，并有测试。
- 方案文件一变，随应用预编译的中文数据要重新生成。
- 文档：`settings-format.md` 的 `chinese.fuzzy.*` 与 INDEX 的行（两种语言）。

日语的等价写法、拼音缺字与多字纠错、用户自定义模糊音在 Q7。

### 9.7 四层纠错（草案 §6.3）

1. 按键纠错：基于键盘几何与按下坐标识别相邻键误触。
2. 拼写纠错：常见英文、中文拼音和日语罗马字错误。
3. 模糊音纠错：使用用户启用的中日模糊音规则。
4. 上下文纠错：根据句子内容调整候选。

纠错以提供候选为主；自动替换可以关闭，替换后立即按退格即可撤销。英文引擎对乱码输入会给出多词拆分，自动替换之前需要 Kotomo 自己的置信阈值（`upstream.md`）。

现状（2026-11-12，Q7 的 D 项，混合模式）：**部分完成；主机与模拟器验证，真机 NOT_RUN。** 第 1 层：按键带按下坐标，落在键边缘附近时，组合按相邻键再读一次（最多两种读法），各取最好的候选，标为模糊、加代价、永不排第一；没有坐标的输入完全按原样转换（`session_test` 的 T08-key-correction 及两个反例）。2026-11-13（真机反馈 A4）：坐标是按键内的比例，与屏幕宽度、折叠屏展开无关，判定本身无误；但触发带只有键最外侧的六分之一（手机上约 1 mm），放宽为四分之一。第 3 层：协调层用的是 librime 已部署方案的拼写表，中文模糊音规则在混合模式下同样生效（语料 T08-030 与反例 T08-N30）；日语罗马字的等价写法由 Mozc 的罗马字表承担（语料 T08-J01 至 T08-J14）。第 4 层：光标前文字所用的语言给同语言的候选一个小的偏置（300 个代价单位），只影响接近的候选，原语言优先不变；敏感输入框不发送前文（T10-context 及反例）。**没有做的**：第 2 层里英文与日语罗马字的拼写纠错（协调层向英文引擎只做精确查词，没有纠错的接口；中文只有 librime 方案自带的纠错）；自动替换（混合模式只提供候选，不替换）；按句子内容（而不只是语言）调整候选。

### 9.8 排序与用户控制（草案 §6.2）

- 排序综合：精确匹配、源语言识别、常用词频、整句上下文、语法合理程度、用户个人词频、当前 App 的使用习惯、自定义词库权重、模糊音惩罚、跨语言转换优先级。
- 用户可以：固定首选候选、提高或降低词语优先级、删除错误的学习记录、屏蔽不需要的候选、查看候选的读音与来源。

现状（2026-11-12，Q7 的 D 项）：混合模式的排序在引擎代价之上加入用户个人词频（§9.9）与前文语言；设置 → 隐私 → 已学习的读法里可以对每条读法固定首选、降低排序、不再提供、恢复默认、删除。没有做的：按 App 的使用习惯、在候选栏上直接操作（长按候选）、在候选上显示来源（读音已在 B 项显示）。

### 9.9 用户学习（草案 §6.4）

- 个人词频、短语学习、自动造词、下一词预测、按 App 分语言学习、候选降权、自定义词优先、清除学习记录、无痕模式。平滑与衰减见 §5.3。
- 列出已学习内容的界面在这里交付；P1 清单中"没有学到任何东西"的那一半到这时才能在屏幕上判定。

现状（`v0.2.2`，2026-12-12 核对）。混合模式记录整个输入或选中前缀及片段的读法，支持查看、降权、屏蔽、固定、删除、清空、可选加密与导入导出（ADR-013）。文件、衰减和撤销条件见 [settings-format.md](doc/zh-cn/settings-format.md)，引擎怎样使用它见 [engine-contract.md](doc/zh-cn/engine-contract.md)。中文模式由 librime 学习。日文模式没有向 Mozc 提交学习，英文模式有上一词预测但没有个人词频。原有测试没有覆盖不同时间的重复选择、首批缺词或按 App 禁学的完整路径，见 §9.11。

### 9.10 跨语言转换开关（草案 §5.4）

以下默认值适用于日文模式；混合模式单独配置：

| 功能 | 默认 |
| --- | --- |
| 罗马字 → 平假名 | 开启 |
| 罗马字 → 汉字 | 开启 |
| 罗马字 → 片假名 | 开启 |
| 中文拼音 → 日语汉字 | 开启 |
| 中文拼音 → 日语片假名 | 开启 |
| 英文 → 日语汉字 | 开启 |
| 英文 → 日语片假名 | 开启 |
| 跨语言整句混合识别 | 开启 |
| 候选词注音 | 开启 |
| 智能整句翻译 | 关闭 |

现状（2026-11-11，Q7 的 B 项）：混合模式与日文模式的开关都有读取方（拼音 → 日语汉字、英文 → 日语汉字、英文 → 日语片假名、跨语言整句混合识别、候选词注音、Emoji；主机测试含开关的反例，模拟器上日文模式的正反例各一）。日文模式仍由 Mozc 转换罗马字，另向协调层只要日文候选（契约第 3 版的目标语言），跨语言候选排在 Mozc 首选之后；读音不是罗马字时（`dongjing`）排在最前。仍没有读取方：拼音 → 日语片假名（没有数据来源）；罗马字的三个开关与智能整句翻译在设置里没有对应的键。2026-11-12（D 项）核对：设置里存在的跨语言开关除 `pinyin_to_katakana` 外都有读取方，各有主机或模拟器上的反例。2026-11-12 用户决定：空格与回车按模式设置（决定 6、ADR-010）。日文模式空格默认"转换／下一候选"，回车提交当前显示；中文与混合的默认值不变；三种模式各有 `space`、`enter` 两个设置项。主机 `SettingsStoreTest` 含默认值与不提供的取值的反例；模拟器上各选项的正反例见 `platform-notes.md`。

### 9.11 前文与个人选词

用户应该能看到三个变化。没有个人记录时，先打「读」再打 `shu` 偏向「书」，先打「种」则偏向「树」。同样的 `ai` 在「我很」与 `We use ` 后顺序不同，仍能选到爱、AI、愛、あい。一个每次都得展开才能找到的词，主动选过几次后，下次应在首批前三个里。下面的名次是验收目标，参数是待用语料校准的初值。

#### 现有行为与复现依据

2026-12-12 在 `4ebc5c8` 上检查，使用项目测试词和合成时间。下列主机实验没有使用用户输入或设备历史。

| 位置 | 发现 | 对设计的影响 |
| --- | --- | --- |
| `MixedLearning.kt` 的 `Learned.committed` | Windows、JDK 21 上用 `Learned()` 连续提交同一 `shu` → 書 5 次。沿用 `MixedLearningTest.usesAddUpToACapAndFade` 的同一时间戳，计数为 1、2、3、4、5。改成相隔 1 毫秒、1 秒、1 分钟或 1 天，每组都是 1、1、1、1、1。每次用 `LearnedFormat` 写出再读回也一样 | `(kept + 1).toInt()` 把略小于 2 的结果截回 1。普通读法最后只减 3000，达不到预期的 9000 上限。现有 `MixedLearningTest` 9/9 通过仍会漏掉此问题 |
| `finish_chinese.cc`、`coordinator.cc` | 整段拼音首批每条路径最多取 6 个，每落后一名加 2500，之后才应用个人调整。Debian arm64 主机用 `Session` 和 `FakeEngines` 输入 `yu`，第 7 个「语」在调整 0、−3000、−9000、−20000 时首批均缺席，细化后分别第 7、6、4、1 | 调高加分仍解决不了首批缺词。独立看仓库已有的 `baseline.tsv`，A9-001「语」和 A9-003「逝」在应用完整列表排第 21、47，原断言只要求能找到。这是历史基线 |
| `KotomoService.suggestMixed`、`Session::Biased` | 输入串长度为 1 时取光标前最多 32 个 UTF-16 单元。模拟引擎中空前文时「书／树」代价 1000／3500，「读」和「种」后都是 700／3200。「これは」能给日文减 300，尾随空格就失效 | 现有偏置只能移动一种语言的整组候选。要区分同音词还需要搭配。`session_test` 87/87 通过，未覆盖这组对照 |
| `KotomoService`、`session.cc` | 协调层的 `mixedOptions`、`japaneseOptions` 漏了按 App 禁学。在 `Session` 先设日文前文，再 `kClear`、开启无痕、`kSet("shu")`，「書」仍比没有前文时便宜 300（5700 对 6000）。此实验未发空前文。另查到候选栏选前缀与面板的 `commitMixedPrefix` 没有走同一条学习路径 | Android 16 模拟器上，混合模式开启按 App 禁学仍会记录 `nihao` 的选择，也仍使用 `ai → 愛` 的固定首选。编辑器禁学标志阻止了记录，全局无痕下既不使用该固定词也不写入。先修复隔离，再扩大学习范围 |
| `tests/conversion/` | 313 行里只有英文 T02-007 的 `context` 非空。175 行混合用例的前文全空。`ConversionCorpusTest` 的混合分支不传前文且只评完整列表，`corpus_main.cc` 跳过前文列直接调用 `Coordinator` | 增加同输入、不同前文的成对用例，同时测到达首批、最终显示和实际提交的名次 |

#### 补充排查与修复顺序

下表列出同一基线上的额外检查。**主机复现**使用 Kotlin 实现或 C++ `Session` 与 `FakeEngines`。**模拟器复现**在独立的 Android 16（API 36，`arm64-v8a`）模拟器上，用本地已有的 `0.2.2` debug APK 和临时插桩，用例只使用合成数据。15 个不同场景中 5 个对照通过、10 个场景失败，详见[平台记录](doc/zh-cn/platform-notes.md)。**代码核对**列出需要补测的具体路径。每行右侧是修复后应满足的条件，尚未作为常设测试加入仓库。修复转换错误时同步增加有正反例的语料行。

| 验收编号 | 触发条件和现有行为 | 修复后要验证什么 |
| --- | --- | --- |
| T10-G01 | 核对 `ConversionCorpusTest.report` 与 `corpus_main.cc`。两端都只把旧 PASS 变成 FAIL 判作回退。新增行首次失败、删掉旧行或基线缺失可能仍返回成功。现有 175 条混合行中，独立协调层基线覆盖 138 条，另 37 条涉及模糊拼音或 Emoji | 新增必过行首次失败也要报错。缺基线、意外少行或零执行要失败，确实不适用的行按路线列出 ID 和原因。用临时合成语料验证以上分支，保留已知失败与名次退步各自的报告 |
| T09-P01 | 主机复现。`ni → 你` 调整为 −9000 或固定的 −20000 后，`nihao` 的首选从「你好」变成前缀「你」。模拟器输入 `nihao，`，未固定时得到「你好，」，固定后只得到「你，」，丢了 `hao`。`commitMixed` 只在 `then` 为空时保留余串 | 固定只在对应输入范围内生效。回车、空格上屏和标点优先取覆盖全部输入的合法候选。只有前缀时保留未消费部分或按原文完整提交。手动点前缀仍只消耗前缀。对照无历史、强学习、固定、无整句和长串细化 |
| T09-P02 | 主机复现。`the book note` 整句带空格，`kCommitPrefix` 提交前两段得到 `thebook`。`FinishEnglish` 在整句中插入空格，前缀提交却只拼片段文字 | 按输出边界保留分隔符，分步提交后与一次提交相同。覆盖连打、显式空格、英文与中日文相邻、锁定和撤销，前文也只更新一次 |
| T09-P03 | 模拟器复现。日文 Emoji 关、混合 Emoji 开，输入 `neko`，点日文整句面板第 4 个词，实际插入猫的 Emoji。再关混合 Emoji 后上屏正确。`pickSegment` 和 `showSegmentDetails` 用面板序号查插入过 Emoji 的候选栏。`emojiFor` 只读 `mixed.cross.emoji` | 日文与混合开关四种组合分别验证。点击、长按第 4 项及其后各项都作用于面板显示的词，读音和详细操作一致。关闭日文 Emoji 时仍须保留混合模式的独立选择 |
| T09-P04 | JVM 对照。`Regional.promote` 让引擎第 2 项显示在首位，近似情况还包括 `Candidates.drawable` 移除第 1 项。中文空格把按键交给 librime，混合回车默认取原生第 0 项，分段也默认读第 0 项。`MixedEngine.commit` 序号与文字失配时会清空组合，旧前缀可能失去余串 | 在当前输入代号内保留候选身份，覆盖地区提升、过滤、细化插队和空格预选。选词、分段、默认上屏与学习记录一致。过期选择无法安全重定位时保留组合。快速回车仍以最新输入为准 |
| T09-P05 | 模拟器复现。中文九宫格按 `WXYZ`、`MNO`，确认组合非空，按左下 `ABC` 切英文后输入消失。`switchMode` 从中文转出只取 ASCII 字母。另查到 `spacePending` 只有一个布尔值，慢响应前的多次空格可能合并，紧接着的回车还能取消等待 | 九宫格或其它不可直接移交的组合要保留可恢复的输入，不能清空。引擎延迟时连续两次空格再回车应与慢速操作相同。覆盖触屏、硬件按键、切换模式与取消组合 |
| T08-P01 | 主机复现。按 `session_test` 的边缘触点输入 `bool`，`book` 是唯一候选且排第一。按原拼写屏蔽 `bool → book` 后仍排第一。`AddKeyCorrections` 用替换后的拼写查表，原列表空时没有首选保护 | 纠错以原输入核对屏蔽和学习。无其它结果时保留原文首选，用户仍可主动选择未屏蔽的纠错。按键中心和无坐标输入不触发邻键 |
| T09-L02 | JVM 复现。2000 条时学一条再撤销只剩 1999 条。对刚选的词屏蔽或删除后再 `uncommitted`，会恢复原排序或复活旧词 | 撤销只回滚该次提交产生的增量，连同它淘汰的记录一起处理。保留随后对相同或其它读法的操作。删除、清空、恢复以及离开输入框后旧撤销失效 |
| T10-L04 | 代码核对 `LearnedPage` 只列最近 200 条，较早的屏蔽或固定仍生效。JVM 复现同一输入可同时有两个固定首选 | 可搜索全部有效读法并筛选手动项。第 201、2000 条都可查看、解除屏蔽或删除。同一输入和适用范围内固定新首选会解除旧固定，解除后保留真实学习强度 |
| T19-L02 | JVM 复现。`LearnedFormat.read` 接受 `{}` 和 `readings` 类型错误的对象。合并两份各 1300 条的屏蔽记录后，内存有 2600 条，保存重读剩 2000 条。输出长 257 个 UTF-16 单元的合成记录在重读时消失 | 写入和读取共用边界检查。先去重再核容量，手动项超限须给出冲突或拒绝导入，原数据可用。报告实际新增、忽略、冲突数。验证恰好达到与超过长度、条数、文件大小上限及未知字段往返 |
| T19-L03 | JVM 复现。`Learned.merged` 只比较上次使用时间，导入较晚使用过的普通记录可以冲掉本机之后手动设的屏蔽。模拟器从空学习表恢复 1 条，再调用 `Backups.undo`，返回成功但仍有 1 条，原因是撤销也走合并 | 个人使用和手动决定分别记录修改时间。导入不能静默取消固定或屏蔽。撤销能删除本轮新增，恢复本轮改动，保留恢复后新选词。写撤销副本失败先中止，部分失败保留可重试副本并如实报告 |
| T19-L04 | 模拟器复现。开启加密并确认 `learned.kenc` 已写入，恢复学习数据后再清除，等写入结束，当前记录为空，仍可从应用私有的 `before-restore.kbak` 无密码读出测试词。代码核对还发现异步保存失败时磁盘旧数据仍在 | 保护内部撤销副本，清除学习时同步清掉副本中的学习数据，保留其它可撤销部分。覆盖加密开启、写入失败、进程重启和后续撤销，不得假报清除成功。用户主动保存的外部备份保持独立 |
| T19-L05 | 代码与 `SyncFormat.decide` 对照。`Sync.run` 上传时采集版本 1，上传中本地变为版本 2，若完成后记入版本 2，下次判断是 `NONE` 而非 `UPLOAD`。逐模块下载还会反复覆盖同一撤销副本 | 同步状态记录实际发送快照的版本，发送期间新增的学习下次仍待同步。接收多个部分后一次撤销能还原整批。用临时目录和模拟远端覆盖并发写、失败与冲突，无需真实账户 |
| T15-L01 | `flow.collect` 在读法变化时计算整表调整，`tellLearned` 对每条差异单发 `learn`。主机在组合中分别发送 200、2000 次，返回 200、2000 份候选快照。若一直没有写入，原生表的衰减值也不会随时间刷新 | 分别用空表、200 和 2000 条测启动、连续选前缀、批量删除和重开。变化成批送达，过期数据随时钟衰减，单键不扫描整表。报告 JNI 次数、余串重算次数及真机 p95 |
| T12-C03 | 模拟器复现。打开“退格恢复组合”，在 A 输入 `nihao` 上屏「你好」，关闭 A，在同 App 新开的禁学框 B 预填「你好」，按退格竟恢复 A 的 `nihao`。`mixedUndo` 未绑定输入框，原生 `kClear` 也未清除撤销。代码核对还发现 `rimeKey`、`applyChinese` 及切换模式的回调缺少输入框校验 | 换框后只能在 B 正常删除，不能恢复 A 的输入或撤回 A 的学习。中文引擎返回前换框或切模式，不得把旧字或标点写入新框。保留同一框正常撤销和按键顺序 |
| T12-C04 | 模拟器复现。普通框有快捷粘贴条时转入带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 的新框，旧条目仍可见。`onClip` 检查能否接收新剪贴，显示和点按旧推荐时未再次核对。JVM 模拟时间先送 2000 再送 1500，旧回调能覆盖较新的推荐 | 从普通框带着有效推荐进入密码、禁学、无痕或排除 App，条目不可见也不可插入。切换时重新核对文字与图片回调的目标和时间，只允许最新、未关闭且适用于该框的条目 |
| T19-S01 | Windows、JDK 21、debug JVM 全量 342 项中 333 通过、8 跳过、1 失败。`SettingsRawTest.rawExportRestoresEveryValue` 单跑也在第 2 次 DataStore 写入时失败，尚未进入恢复断言。单测兼容路径的 `File.renameTo` 在 Windows 覆盖已有文件失败。Android 16 模拟器上的 `BackupRestoreTest` 和带未知键的设置往返对照通过 | 在 Windows 上改用能替换文件的测试存储，保留真实导入导出断言。Android 侧保留未知字段及损坏数据对照，区分主机文件替换失败与应用恢复错误 |
| T19-S02 | 模拟器复现。先开启全局无痕，再给 `SettingsStore.importRaw` 一份 `values` 内只有一条声明为整数、值却是非数字字符串的设置。方法返回成功，原无痕键消失。缺少 `values` 的空对象则被拒绝 | 在替换设置前完成结构、类型、版本和范围检查。已知类型的无效数据拒绝整份设置并保留原值。未知键按兼容约定往返。覆盖恢复和同步入口，失败后隐私设置保持不变 |
| T18-C01 | 代码核对。写作和翻译启动时检查输入框，`replaceAi` 与 `undoAi` 未复核全部限制，也未检查 `setSelection` 和 `commitText` 的结果 | 预览期间改选区、切到受限输入框或关闭 AI 后不得向错误位置写入。拒绝选择时不提交，提交失败不显示成功或生成撤销。普通字段中保留现有原文检查及用户确认的替换规则 |
| T22-C01 | 代码核对。手写面板与手写笔只按直接输入判断能否打开，读取前文前未检查禁学和无痕。`recognizeStylus` 等识别完成后取当时的连接写入 | 普通字段正常识别。禁学或无痕时不提供前文。识别中离开、切框或开始另一笔后，旧结果不得落入新框或结束新会话 |
| T23-C01 | 代码核对。`showVoice` 检查当前框，`commitVoice` 在回调中直接使用当前连接 | 语音识别中换框、关闭面板、撤销权限或开启无痕时丢弃旧结果。空结果不触发写入。同一会话保留英文单词间的空格 |

#### 哪些内容可以参与排序

1. **先判定能否使用。** `KotomoService` 统一计算当前输入框能否读取前文、使用个人记录和学习。密码、`IME_FLAG_NO_PERSONALIZED_LEARNING`、直接输入、全局或按 App 无痕、首次解锁前都关闭这三项。无学习标记的普通输入框仍可离线转换。切换时先让旧请求失效，清掉应用和原生会话内的前文、上一词、临时统计和待撤销事件。引擎无痕时也独立忽略前文和个人表。写入、回调和显示时复核输入框与权限状态。
2. **只取组合左侧已确认的内容。** 每个输入框在内存里保留一个短窗口，初值沿用 32 个 UTF-16 单元，截断避开半个代理对。优先用编辑器初始文本和本次成功上屏的增量，按组合范围排除正在打的字母、假名和预览。外部编辑、选区或光标跳转、重启输入时丢弃旧窗口，在按键路径外重新取得可信前文。无权限、超时、范围不明或文字不可用时用空前文。禁止每键同步查询 `InputConnection`。
3. **区分已上屏和正在组句。** 两种前缀提交都只把实际消耗的部分接入前文，余串按新前文转换，原有锁定片段保留。未上屏的左侧片段只在各条解码路径内部作为条件，不能把上次刷新的首选当成事实。撤销成功时一起还原窗口、语言状态和本次学习增量。切换模式保留组合时重新对齐范围。
4. **控制记忆范围。** 读取的前文、连续输入轨迹和按 App 的用词都不落盘。个人搭配首版只记当前输入框内相邻的已确认选词，离开即清空。跨会话只积累允许学习的读法和用户明确设置的排序。粘贴、敏感剪贴、自动填充、AI 替换和程序插入不产生学习事件，敏感内容切断前文。排序全程离线，日志只含长度和耗时。

#### 让常用词能积累，也能被找到

- **何时记一次。** 引擎返回选择后，以同一输入框的 `commitText` 成功为条件，按提交事件去重。点选、展开后选词、数字选词或用户改选后确认是强证据。直接接受默认首选是弱证据，单靠它不能解锁跨语言优先。预览、仅锁定、取消、失败和过期提交不计。整句和消耗的片段各记一次，同一读法去重。实际触发恢复组合才撤回该事件，保留之后的手动排序，尊重 `keys.backspace_restores_commit` 的普通删除语义。
- **怎样记。** 以规范化输入、消耗范围对应的拼写边界、输出文字和目标语言区分读法，保留来源和有效转换方向。全拼、简拼、纠错和手动分隔先分开，避免把 `xi'an` 的偏好套给所有 `xian`。中日同形只计一次，无法判别的语言给弱证据。多片段候选优先采用整句证据，缺失时退到按覆盖长度归一的片段证据，避免分得越碎得分越高。
- **衰减保留小数。** `新强度 = 旧强度 × 2^(−max(0, 间隔天数) / 30) + 本次权重`。用 UTC 毫秒算小数天，保存小数强度，直到输出代价才取整。按当前时间惰性衰减，长期开着键盘也生效。B 先让每次选择权重为 1 做对照。C 分开累计主动选择和默认接受，限制默认接受的总贡献。第一次主动选择仅给小幅或本输入框内的短期提升，重复主动选择后才参与长期提权。对同一输入用平滑后的选择占比乘 `log1p(强度)`，限制最大收益，让持续选择能拉开差距，反复改选其他词能反转顺序。
- **候选召回先于重排序。** 维护按输入查找的只读内存索引。常用或固定的精确读法在首批截断前补入少量候选，复用之前验证过的读音、来源、分段和消耗范围。先检查字形、词库版本、语言开关、屏蔽和锁定条件。过期项等引擎重新验证，导入文件不能自证来源。首版先支持可验证的整词，禁止把任意历史文字直接拼成整句。个人候选与引擎同项合并一次，保留选择所需索引和片段，不重复扣分。以同输入同语言的最佳合法路径为参照，单独校准个人候选的代价，避免第几十名的线性名次罚分吞掉全部收益。
- **数据升级。** 规划 `LearnedFormat` v2，原子迁移时将 v1 的 `count` 和 `used_utc_ms` 作为已有证据，不猜测已丢失的次数。旧记录缺方向和分段时先只匹配引擎给出的候选，再由真实选词补齐。保留手动排序、未知字段、容量限制、可选加密与导入合并规则。迁移失败可回退，回退副本遵守相同加密和清除规则。删除、屏蔽或清空同步使索引和相关临时搭配失效，防止旧异步结果恢复记录。更新双语格式、备份文档、隐私政策和四语界面说明后再交付。

#### 前文怎样改变语言和选词

1. **混合模式先估计语言倾向。** 每个已确认词给中、日、英各一份证据。明确选中的目标语言和假名是强信号，完整英文单词与连续英文提高英文倾向，纯汉字兼顾中文和日文，孤立缩写、数字、Emoji 和中日同形词降低置信度。使用 `本词证据 + 衰减系数 × 上一词累计证据` 更新三项，空格保留，逗号减弱，句末标点或换行重置。加相同先验后归一化，偏置取 `强度上限 × (该语言占比 − 1/3) × 当前输入的歧义度`。无证据时为零，当前拼音、英文或罗马字越明确，歧义度越低。上限与衰减系数用中英日切换样例校准。用户设置的语言权重始终是基准，不回写滑块。
2. **在同种语言里区分词。** 对前文末尾和候选开头能组成的词查静态搭配。中文先用已锁定的 `rime-essay` 词频在构建时生成短前缀索引，核对过其中有「讀書」「種樹」。用 OpenCC 对齐字形，按搭配相对单词本身的频率提升排序，稀疏数据平滑后再用，避免单凭高频后缀获益。日文先用 Mozc 现有读音、文节和词典复合词，英文复用 LatinIME 的上一词与二元词频。再用当前输入框已确认的搭配补充。证据不足时依次退回个人单词、原引擎顺序。派生索引随来源锁定版本、校验和许可证，新数据源按 S8 审查。
3. **合并分数。** 混合模式用 `总代价 = 原路径代价 − 40 × 手动权重差 − 语言偏置 − 搭配收益 − 个人收益`，越低越靠前。原路径保留切换、模糊、纠错、来源和智能程度的代价，替换原来固定的 300 和重复的历史加分。每种证据只算一次，分项及合计都限幅，零证据时复用原顺序。对路径首个可变片段应用前文，整句内部由各自引擎处理。单语只在本模式的合法候选内调整，中文沿用 librime 的个人词频，避免同一次选择被两套计数放大。日文和英文先用本输入框选择，跨会话扩展前单独核对 §14 的披露与清除范围。
4. **先执行用户决定。** 语言开关、锁定、输入覆盖范围和屏蔽约束优先。合法的固定整词保证首选，手动降权不能被自动学习抵消。前缀不抢完整输入的首选，近键纠错不抢首选。保守级保护原语言，平衡级仅允许明确个人偏好按 §2.3 改变跨语言优先级，积极级放宽竞争。前文不能设置 `kLearned` 或删除其他语言。地区用词、字形过滤、Emoji 插入后仍保持固定词及选中项，用最终展示的候选身份处理点按、空格和回车，英文保留原样输入首位。
5. **下一词单独处理。** 组合为空、刚成功上屏且有高置信搭配时，复用英文预测、中文成语补全，并从静态搭配或本输入框内重复确认的相邻词中给出少量续词。只提交点选的后半部分。缺少证据、移动光标或新按键到来就撤下，遵守已有建议开关、工具栏、快捷粘贴和自动填充的展示规则。空格或回车不会自动接上预测词。

**实现边界。** `KotomoService` 管输入框和上屏确认，`MixedLearning` 管版本化数据。单语在各自引擎返回后、`Candidates` 组装前保留原索引重排。混合由 `MixedEngine` 经 `Core` 传增量，`Session` 绑定前文与代号，`Coordinator` 在截断前合并召回和排序。扩展第 10 版的 `context`、`learn` 或选择身份时，两端同步升版，先写契约和兼容性测试。混合模式当前的 `Engines::English` 只查单词。接入上一词时须同步更新英文函数表版本、主机和设备适配及测试，避免直接在键盘上另发逐词 JNI 调用。

**按键路径。** 只读内存索引，后台准备的学习变更在引擎线程按批次生效，不逐条 JNI 重算当前组合。受前文影响的缓存须包含前文代号，隐私状态变化时丢弃。首批与细化共用同一份前文和学习状态，旧输入框、旧代号或旧阶段的结果直接丢弃。细化期间点选以显示时的文字、消耗范围和片段为准，不能用变化后的同一序号代替。

#### 怎样证明有改善

以下 13 组目标与补充排查中的 21 组共用 §0.3 的队列。当前版本（2026-12-17，`plan/context-ranking-and-learning`）已完成全部 34 组代码修复，并在主机（WSL2 Debian 13 aarch64 + Windows ARM64 JDK 21）与 Android 16 模拟器（`Pixel_9a_API_36`）完成验证（见 `platform-notes.md` 与下表；真机延迟/内存/R8/Gemini Nano/语音/手写笔硬件项为 `NOT_RUN`）。每个正例都配无前文、换前文或不应学习的对照。测试词来自公开词库和合成样例。

| ID | 操作 | 应看到的结果 |
| --- | --- | --- |
| T10-L01 | 从空记录开始，同一候选每隔 1 秒选一次，共 5 次。另测相隔 1 毫秒、1 天、时钟回拨、每次保存重开 | 第 2 至 5 次有效强度持续增长，跨日仍有积累。停用 30 天后强度约减半，回拨不放大旧证据 |
| T10-L02 | 对 A9-001 `yu` → 语、A9-003 `shi` → 逝分别从空历史开始，在不同时间展开并主动选 3 次，重启再输入原拼写 | 第 4 次在应用首批和完整列表都进前 3。固定后均为首选，解除固定恢复自动排序，屏蔽后两批均消失。相近拼写与关闭的转换方向不能借此召回 |
| T10-L03 | 比较误选一次、连续默认提交、主动改选和长期改用另一同音词。另测 `xi'an` 与 `xian`、同形中日词、地区排序 | 单次误选和重复默认提交不能挤走明确偏好。相同条件下持续改选能反转顺序。手动降权保持有效，删除或清空后回到相应无历史对照 |
| T10-C01 | 空历史下中文、混合分别测「读」「种」后输入 `shu`，对照空前文和「种。」 | 前者「书」首选，后者「树」首选。空前文与句末后的顺序一致。只提交当前候选，不重复插入前文 |
| T10-C02 | 混合 `ai` 分别接在「我很」、`We use `、「これは」后，再测尾随空格、纯汉字和中文里插入一个英文缩写 | 中文「爱」保持首选，英文 AI、日文「愛」或「あい」在对应前文后相对空前文提前。四种合法候选均可选，空格保留英文倾向，缩写不锁定语言 |
| T10-C03 | 在其他语言前文后输入 `nihao`、`coffee`、`watashiwanihonjin` 和 T07 整句，另测三级、手动权重、方向开关 | 默认设置下明确输入仍按原语言和 §13.2 要求转换。自定义设置下遵守对应的优先级，关闭方向不出对应转换，偏置不改设置。无前文无历史时 T04-010 至 012、T05-003 至 004 保持基线 |
| T10-C04 | 同一输入框内，在两个不同前词后分别反复选同一拼写的两个不同词，再换输入框。日文测复合词「新聞」后 `kisha`，英文测已输入单词后再打下一词 | 只在对应前词后优先推荐搭配，换框后不带入上一框的搭配。日文「記者」进前 3，英文保留原样拼写和大小写，组合内锁定文节不变 |
| T09-L01 | 候选栏和片段面板分别提交同一前缀，覆盖恢复开关、快速回车和拒绝提交 | 只学成功上屏的范围一次，恢复时撤回该次学习，普通删除遵循开关，失败提交不影响下一次 |
| T09-C01 | 部分上屏后继续输入，覆盖点选与细化交错、切换模式、移动光标和外部替换。主机复现 `yu → 语` 固定后细化改变第 0 项，用首批代号和序号直接调用 `kSelect` 会提交后一批的第 0 项 | 余串使用新前文。原生选择校验阶段或稳定身份，应用拒绝错配时不丢余串。点选项和上屏项一致，旧前文和旧快照不影响下一次 |
| T12-C01 | 原生会话分别设置日文或空前文，再清空、开启无痕并整串设置 `shu`，不额外发空前文 | 两组候选内容、顺序和代价相同，退出无痕后不复用之前的前文 |
| T12-C02 | Android 预置强偏好，依次进入 §14 各类禁学输入框、按 App 禁学、首次解锁前，在输入中开关无痕，再回普通框 | 禁学时不为排序读取前文、不使用或修改个人学习数据、不提供个性化联想。可转换的框与空历史对照一致，普通框没有残留前文。检查文件、日志和异步回调 |
| T19-L01 | 用 v1 明文和密文升级，导入旧副本，测试损坏、未知字段、删除、清空、备份恢复及撤销 | 新记录不会被旧数据覆盖，手动决定保留。清除后没有旧索引或副本复活记录。导出和备份均无前文或临时搭配 |
| T10-N01 | 英文复用 T02-007，中文、日文和混合用已确认的相邻词重复输入后留空组合，再测试禁学、无匹配和继续打字 | 有把握时下一词进前 3，点击只插入续词。无匹配时原工具可用，新组合和禁学场景没有残留联想 |

**评测办法。** 先按 §13.3 固定空历史基线，再用同一批输入依次打开计数修复、个人召回、语言偏置和搭配。按模式、原名次（前 3、第 4–6、第 7 名以后）及有无前文分别报告首批命中率、首选率、前三率、平均倒数排名（未出现记 0）、从首次选中到进入前三所需的主动选择次数和首选在细化时改变的比例。候选缺失和已找到但排序靠后分别计数。按输入串分开调参与留出用例，在看留出结果前冻结权重。成对用例须同时通过，留出集常用词首批前三率和前文首选率均须提升，原有语料零新增失败，逐行报告退步。`T11-009` 是现有应用基线的已知失败。

**交付与回退。** 每次改动排序前后在 Linux 跑 `tests/conversion/run.sh`，同时跑 `session_test`、`MixedLearningTest` 和应用逻辑检查。模拟器用 `MixedTypingTest`、`FieldTypingTest` 验证实际提交，涉及界面时检查四语、明暗和最大字号。真机离线用 T15 对照首批 p95（中端参考设备 ≤ 50 ms）、细化耗时、冷启动和 PSS，注明设备、系统和构建类型。索引缺失或无效时退回基础引擎，仍执行禁学、屏蔽与锁定。某一项引入回退就单独撤回或重校该项，不用改基线掩盖。

### 9.12 候选质量与混合整句排序升级

Q11 解决了前文同音词首片段搭配、个人学习衰减截断、Stage-0 常用整词召回与跨框隐私隔离，但在日常连续混输与多语歧义输入下，混合模式的候选准确度、自然度与第一屏稳定性仍明显落后于成熟闭源输入法。对 `v0.3.0`（`7a206b5`）全量源码与 `tests/conversion/baseline*.tsv` 的逐模块复核表明，瓶颈已不再是几个 `Costs` 先验常数（Q7 的 65 组单参数扫描已证明当前常数在旧结构下处于局部最优），而是**候选召回截断、引擎原生概率丢失、跨引擎尺度不可比、日文整句前文断裂与无状态解码**叠加造成的结构性上限。

#### v0.3.0 根因复核（基于 `7a206b5` 代码与基线语料）

| 模块与位置 | 核实到的现有行为 | 对应的基线症状与质量上限 |
| --- | --- | --- |
| `core/rime/jni/kotomo_rime_api.h`、`kotomo_rime_api.cc`、`finish_chinese.cc` | `rime_bridge.cc` 已拿到内部 `rime::Candidate` / `rime::Phrase`（含对数权重 `weight()` 与翻译类型），但 `KotomoRimeWordSink` 仅向协调层传递 `(text, size, composed)`。`ProposePinyin` 对每个音节统一记固定 `1000`（`pinyin_syllable`），`FinishChinese` 仅对 `composed` 加 `4000`、按名次线性加 `2500 × rank` | 任何被内置词表收录的生僻双字词与极高频词拥有完全相同的基础路径代价（`2000`）。实测基线：`T04-020` 输入 `change` 首选/次选为「刬革 / 嫦娥」，英文 `change` 排第 3；`T04-009` `neko` 首选「讷口」；`T05-001` `mianjie` 首选「米按揭」；`T05-002` `chidai` 前两名为「痴呆 / 赤带」 |
| `core/mixed/finish_chinese.cc`、`finish_japanese.cc` | `FinishChinese` 仅在单段拼音覆盖全输入（`whole_run`）时请求 `options.alternatives`（首批 6），混合句内的拼音子段硬编码 `limit = 1`；`FinishJapanese` 仅在整句为单一自由假名文节（`one_free_run && segments->size() == 1`）时展开备选，多文节句与含跨语言固定片段的句子每条解码路径只产出一个表面结果 | `T07-004` `zailiucard` 前两名为「在刘card / 在刘Card」，「在留カード」排第 3、「在留card」排第 5；混合句内部的同音词与文节备选在引擎收尾阶段即被丢弃，后续重排无法恢复 |
| `core/mixed/finish_japanese.cc`（`Outside` 与 `ConvertStretch`） | 英文词（`EdgeKind::kEnglish`）与无假名读音的锁定片段被判为 `Outside`，将日文路径切成多段独立的 `engines.Japanese` 调用，后半段失去左文脉 | §9.5 已知缺口：把 `chidai` 锁定为原文或句中插入英文词后，后续 `nikainiikou` 在零前文下被 Mozc 转成「二階に行こう」而非「に買いに行こう」 |
| `core/english/jni/english_api.h`、`english_api.cc`、`propose_english.cc` | `libkotomo_english.so` 已链接 LatinIME 完整原生建议核心（含 `ProximityInfo` 与 `getSuggestions`），但 `KotomoEnglishApi` v2 仅暴露精确匹配 `lookup` 与 `bigram` | 混合模式下英文轻微拼写错误、邻键误触或漏空格连打（如 `helo`、`meting`）得不到任何英文边或 `En→Ja` 边，全部退化为生硬拼音/假名切分（§9.7 第 2 层缺口） |
| `lexicon/CrossLexicon.java`、`core/mixed/cross_lexicon.h`、`propose_cross.cc` | `cross.klx`（`KOLX` v1，12 字节条目）把启发式罚分折算进单一 `u16 cost`，丢弃了 Mozc 词性类别、JMdict 常用等级与多音字/异体字派生置信度；`ProposeCross` 对每个跨度固定取 `cross_words = 3`、`cross_loanwords = 2`，并用 `<= 3` 字母 / 单音节硬规则一刀切 | 句内偶发同音专名或生僻词与高频普通名词同台竞争，而同一跨度下排第 4 的正确语义词或外来语在进网格前即被硬上限截断 |
| `core/mixed/decode.cc`、`session.cc` | `Decode` 状态仅有 `(position, target)`，无前一片段来源语言/词类状态；16 字母以上长句在 Stage 0 强制 `quick.paths = 1`，而此时自由假名边仍用粗略常数 `kana = 2200` 估计、跨语言边用真实 Mozc 词代价，直到 `FinishJapanese` 才替换成 Mozc 转换代价 | 长句 Stage 0 在调用 Mozc 之前就只留 1 条路径，极易在混合长句（如 `chidai ni kai ni ikou`）上选错切分并在 Stage 1 发生首选跳变；纯假名无词回显（`zagura` → `ざぐら`，§2.5 决定 19）在混合模式下仍可能占首位 |
| `core/mixed/coordinator.cc` | `collocations.kcol` 与 `EnglishBigram` 只对首个未锁定片段 `pieces[0]` 计算前文提权；候选内部相邻片段（`pieces[k-1] → pieces[k]`）无搭配与词性接续评分；按 `candidate.text` 去重发生在 `OriginalLanguageFirst` 与截断之前 | 混合句内部边界（如「今天的meeting」「在留カード」「池袋に」）缺少跨片段连贯度约束；同字面不同语言/分段的候选过早合并丢失分段身份 |

#### 分层架构与核心设计

1. **三引擎 C 函数表升级与原生概率透传（保持 ADR-008 单次 JNI 与符号隔离）。**
   - **中文（`KotomoRimeApi` v3）**：在 `KotomoRimeWordSink` 中增加 librime 真实候选对数权重（取自 `genuine` / `rime::Phrase::weight()`，量化为 `int32_t`）、词条来源枚举（用户学习词 `user_phrase`、用户/词库包表 `user_table`、内置主词典 `phrase`、自动组句 `sentence`、未完成补全 `completion`）与音节精确匹配度。混合句内的拼音子段按跨度长度与竞争歧义度自适应取 `top-k`（例如 2–4 个高分候选，当次优与最优权重差超过阈值时提前截断），并用 librime 权重替代 `1000 × 音节数` 的平坦估计，从根源上拉开「你好/东京/在留」与「刬革/讷口/米按揭/在刘」的代价差距。
   - **日文（`KotomoMozcApi` v4）**：消除 `FinishJapanese` 的 `Outside` 切段。句中保留的英文词、数字与用户锁定的无假名原文，统一作为 `FIXED_VALUE` 片段（选取 Mozc `id.def` 中专有名词/普通名词的连接 `lid/rid`，保持 `value` 为原文）与自由假名片段、跨语言固定日文词一起送入**同一次** `MozcEngine::PinnedConvert`，让 Mozc 的连接矩阵完整评估整句文脉。同时支持基于每文节候选列表（含 `cost`、`lid`、`rid`）生成整句 top-`k` 组合候选，而非只在单文节纯假名时展开。
   - **英文（`KotomoEnglishApi` v3）**：在保留无锁精确 `lookup` 与 `bigram` 的基础上，新增面向协调层的批量建议查询（复用已构建的 `ProximityInfo` 与 `Dictionary::getSuggestions`，传入当前跨度的字母与归一化触点坐标），返回精确词、拼写纠错、邻键纠错、前缀补全及高置信双词切分（附带 LatinIME 分数与纠错类别标志）。句内子跨度仅准入高置信词以防网格爆炸，整词跨度开放完整纠错建议，并允许高置信英文纠错词继续触发 `En→Ja` 外来语映射。

2. **跨语言词库质量分层（`cross.klx` / `KOLX` v2）。**
   - 升级 `lexicon/CrossLexicon.java` 与 `core/mixed/cross_lexicon*`（格式版本升至 `2`，读写边界校验同步升级）：将编译期硬编码合并的单一 `cost` 拆分为**基础 Mozc 词代价 + 结构化质量属性**（词性类别：自立普通名词/サ变动词名词/地名与车站/人名/专名/附属词；常用度等级：JMdict 常用标记与词频分桶；读音来源等级：CC-CEDICT 同形词级读音 / OpenCC 新旧字形短语 / Unihan 首读音 / 多音字次读音；跨语言类别：外来语 / 同义汉字词 / 词干回退 / 音译）。
   - `ProposeCross` 改用**基于置信度与代价差（margin）的自适应剪枝**：常见外来语与词级高置信汉字词可自然进入长句；低置信语义映射、人名/罕见地名、多音字派生项及纯音译提高句内准入门槛（或限制在整词/显式分隔边界下提供），避免固定 `3+2` 截断漏掉常见词或放进生僻词。既有想法中准确率不足（约 10% 明显错误）的“中文词 → 英文释义 → 同义日文词”桥接继续不纳入主排序路径，待独立数据源通过 S8 与人工样本精度门槛后再议。

3. **状态化解码与长句 Stage-0 保底。**
   - 将 `Decode` 的束搜索状态扩展为 `(position, target, prev_source_lang, prev_pos_class, boundary_state)`：连续同源拼音或同源假名优先合并为整段交由原生引擎评估；无显式空格的频繁跨语言来回切换施加递增切换罚分，而用户显式输入的空格或撇号降低切分罚分并保留硬边界提示；助词边（`wa/o/e` → `は/を/へ`）限制在可接助词的名词/代词/固定词类之后占优。
   - **长句 Stage-0 修正**：用轻量前缀词频改进自由假名边在解码期的代价预估，并在 `>= 16` 字母的 Stage 0 中为日文保留 `2–3` 条结构不同（如纯假名 vs 含跨语言词）的最优候选路径进入 `FinishJapanese`，在严守首批延迟预算的同时消除 Stage-0 因 `paths = 1` 选错分支导致的闪跳与长句失配。

4. **可解释跨引擎统一校准排序器与展示策略解耦。**
   - 将候选生成/评分与最终展示策略拆成清晰的两层：
     - **第一层：内部候选池与校准线性评分器**。为每个候选汇总可解释特征向量：`f_match`（精确/简拼/未完成/模糊音/邻键或拼写纠错）、`f_engine`（经分段线性函数校准到同一对数似然尺度的 librime 权重、Mozc 整句代价、LatinIME 概率与 `KOLX` v2 代价，消除词表规模差异带来的语言系统性偏置）、`f_length`（按输入字节覆盖做长度归一，防止碎片段路径占优）、`f_context`（光标前文语言倾向 + 句首与句内相邻片段搭配）、`f_switch`（语言切换与跨语言置信度）、`f_echo`（未知假名回显与残留字母压制：当输入存在高置信中文或英文词条时，自动将 Mozc `cost <= 1` 的无词假名回显压到实词之后，系统性解决决定 19 的 `zagura` 类问题）以及 `f_personal`（个人学习调整）。校准系数由主机校准工具在冻结的校准集上拟合，编译为带版本号的只读表并支持一键导出每个候选的分项得分用于诊断与回归分析。
     - **第二层：候选身份保留与用户策略层**。内部候选以 `(surface, target, piece_ranges_and_origins, reading)` 作为唯一身份，保留在完整候选池中完成个人固定/屏蔽、`mixed.level`（保守/平衡/积极）、各语言手动权重偏移以及“原语言优先”策略后，最后在展示层合并同字面项（保留 `kSharedZhJa` 与最优分段元数据供点选、局部修改和学习精确回溯）。

5. **句子级接续模型与个人学习的片段泛化（严守 §14 隐私契约）。**
   - 升级静态搭配与接续评分：不仅评估 `前文末尾 → pieces[0]`，同时用 `collocations.kcol`、英文 `bigram` 及日文固定片段与后续文节的 Mozc 连接代价评估候选内部 `pieces[k-1] → pieces[k]` 的跨片段合理度（提升如 `今天的 + meeting`、`在留 + カード` 等自然混输搭配，压制随机拼凑词）。
   - 个人学习泛化：保持 `LearnedFormat` v2 的本地存储与 30 天半衰期不变，允许经过多次主动选择验证（`kLearnRecallable`）的多音节/跨语言词片段在更长混合句的对应跨度上参与网格/候选池提权（按覆盖长度归一并设上限，防止已学短词吞噬整句，继续满足 `T09-P01`）；在同一输入框内将 `ContextTracker` 的短期相邻选词共现用于混合句消歧，切框、无痕、按 App 禁学、密码与禁学标志框及首次解锁前全部清零且零落盘。

6. **增量网格、可中断细化与可选本地重排模型的准入红线。**
   - **增量计算**：在 `Session` 中按输入位置缓存 `Lattice` 边与前向束状态；末尾追加按键只提议跨越或终止于新字母的边并增量更新后缀节点，退格直接截断至目标长度，配合现有 `CachedEngines` 进一步压低每键 CPU 与引擎调用次数；`kRefine` 在循环收尾期间轮询引擎线程的新按键代号原子标志，一旦有新按键到达立即安全中止并丢弃半成品，保证快速连打时零排队拖尾。
   - **可选本地重排序小模型（仅作远期备选，受 ADR 门禁约束）**：严格遵守 §5.8——只有当上述阶段 B–E 的校准线性排序器 + 紧凑 n-gram 全部落地后，若在冻结留出集上与目标仍有明确差距，才单独立项 ADR 评估纯本地量化重排小模型（仅对已生成的 Top-N 候选重排、不生成候选、体积 ≤ 数 MB、参考真机单次推理 ≤ 3–5 ms、零网络、绝不调用 Gemini Nano，缺失或关闭时无损退回校准线性排序器）。

#### 验收编号、量化评测与回退准则

| 验收编号 | 验证场景与正反例对照 | 通过判据 |
| --- | --- | --- |
| T10-Q01 | 在主机 JVM 与 C++ 协调层双路径运行现有 `corpus.tsv` 及新增分层语料（校准集与冻结留出集物理隔离，覆盖词级歧义、无空格跨语言整句、中英/日英夹杂、同输入异前文成对用例、未完成输入与反例） | 运行器准确输出五类失败归因（网格缺边/束剪枝/收尾截断/排序靠后/展示重排）、候选池召回率、Top-1/3/5、MRR、Stage-0 命中率与 Stage-0→1 翻转率；任一基线必过行失败或留出集泄漏即报错 |
| T10-Q02 | 对照高频词与词表内生僻同音词：`change`、`neko`、`mianjie`、`chidai`、`zailiucard`、`nihao`、`dongjing`，以及多段混合句内的中文同音子段 | librime 对数权重接入后，生僻词（如「刬革」「讷口」「米按揭」「在刘」）不再因平坦音节代价占据混合模式首位；`change`（英文）、`猫/ねこ`、`东京/東京`、`在留カード` 名次提升或保持前 3，中文单语 T01 零回退 |
| T10-Q03 | 日文混合整句含英文词、数字或锁定原文（如锁定 `chidai` 为原文后续打 `nikainiikou`、`zailiu` + `card`、多文节混合句展开候选面板） | 整句经同一次 Mozc `PinnedConvert` 转换，后续文节保持完整左文脉（「に買いに行こう」不退化为「二階に行こう」）；多文节混合句在候选面板与片段面板中可展开合理的整句与文节备选 |
| T08-Q01 | 混合模式下输入英文常见邻键误触、漏字/换位拼写错误与前缀（如 `helo`、`teh`、`meting`），对照精确拼音/罗马字词（`nihao`、`sakura`）与屏蔽记录 | 英文纠错与补全候选在混合模式可达且带 `kFuzzy` 标志；原拼写无精确词时遵循 `T08-P01` 首位保护与按原输入屏蔽；精确中日词不被英文纠错噪声挤占首位 |
| T10-Q04 | `KOLX` v2 升级前后的 `CheckSamples`（正例与反例）、句内短键偶发匹配反例（如 `fune`、普通拼音长句中夹杂单/双音节同音日本姓氏或地名）、损坏/版本不匹配的 `cross.klx` | 常见外来语与高频汉字词在整句中正常召回，生僻人名/地名/低置信派生读音不在普通中文或英文长句中喧宾夺主；关闭任一 `mixed.cross.*` / `japanese.cross.*` 开关后对应候选彻底消失；损坏文件安全返回空结果 |
| T10-Q05 | 16–40 字母连续无空格与带空格混合长句（`chidainikainiikou`、`chocolateokainiikou`、中英日三语长句）逐键输入，记录每键 Stage-0 与 Stage-1 首选 | Stage-0 首批即命中正确语言与主干切分，Stage-0 → Stage-1 首选无故翻转率较 `v0.3.0` 显著下降；带空格与不带空格均满足 §13.2 名次要求 |
| T10-Q06 | 跨引擎尺度校准与回显压制：测试 `zagura` 等 Mozc 无词假名回显、中英日同形歧义词（`ai`、`kai`、`hang`、`long`、`men`、`fan`）在保守/平衡/积极三档与自定义语言权重下的排序 | 无词假名回显在有合法他语候选时不再凭 `0` 代价排第一（正面解决决定 19），纯日文无他语候选时仍可作为假名保底上屏；平衡档严格守住原语言优先，三档与权重滑块单调生效 |
| T10-Q07 | 同输入异前文成对用例（「我很」/ `We use ` /「これは」+ `ai`；「读」/「种」+ `shu`；「今天的」+ `meeting`；句号重置与中文内嵌英文大写缩写反例） | 留出集有前文首选率与句内跨片段搭配首选率显著提升；句末标点后回到无前文基线，句内短大写缩写（`API`）不错误锁定整句为英文 |
| T10-Q08 | 跨句片段学习与隐私边界：主动选过 3 次的跨语言词片段在新混合句中复用；紧接测试 `T09-P01`（前缀不抢整句）、`T12-C01..C04`（无痕/禁学/切框隔离）与撤销回滚 | 已学高置信片段在新句中将该解释推入前 3 且不吞掉未消费余串；撤销精确回滚；敏感框、禁学框与无痕模式完全不受历史与前文影响 |
| T15-Q01 | 增量网格与可中断 `kRefine` 基准测试：主机与模拟器连续快速输入 30+ 字母长句、退格修改与 2000 条个人记录加载；参考真机离线实测首批候选 `p95`、Stage-1 耗时、冷启动、PSS 内存与 APK 体积增量 | 快速连打时过期 `kRefine` 被及时取消、不阻塞新按键；参考真机首批候选达标 `p95 ≤ 50 ms`（未达标项如实记录构成与硬件信息）；编译后静态词库与校准表总增量受控并记录在 `platform-notes.md` |

**评测与防过拟合纪律。** 在开始阶段 B 前先冻结阶段 A 的留出集，校准脚本（扩展 `tests/conversion/calibrate.sh` 为正则化线性拟合工具）只允许读取校准集，严禁查看留出集逐行结果手调魔法常数。每完成 Q12 的一个子步骤，必须同时运行主机 C++ 单元测试、全量转换语料（JVM 应用路线与协调层路线）、`SequenceReplayTest`、Gradle `check` 及模拟器 `MixedTypingTest` / `FieldTypingTest` / `Q11RegressionTest`；任一子步骤若造成单语基线回退或留出集整体 MRR / Top-1 退步，单独回退或重校该子步骤，绝不用 `--update` 改写基线掩盖回退。

### G2 验收

- §13.2 的用例全部达到规定名次；T05–T10 通过；单语语料（T01–T03）没有回退。
- 首批候选在参考设备上满足 §13.4；长句（30 个字母以上）的第二阶段不阻塞输入。
- 局部修改不改写已确认的片段；所有跨语言开关生效。

自检（2026-11-12，Q7 结束时；主机与模拟器 Android 17 x86_64 debug，没有真机）：

| 条目 | 结果 | 证据 |
| --- | --- | --- |
| §13.2 的用例全部达到规定名次 | PASS（主机） | 语料走应用路线 139/139，含 §13.2 的 13 行；T07-001 另在模拟器上 PASS |
| T05–T10 通过 | PASS（主机与模拟器），范围见右 | T05–T08 是语料行；T09 是 `session_test` 的 T09-* 与模拟器两项；T10 是 `session_test` 的 T10-*、`MixedLearningTest` 与模拟器一项。T08 里英文与罗马字的拼写纠错、T10 里词库优先级与 Emoji 没有单独的测试 |
| 单语语料（T01–T03）没有回退 | PASS（主机） | 与基线逐行比较 0 回退 |
| 首批候选在参考设备上满足 §13.4 | NOT_RUN | 没有真机；模拟器不作延迟结论 |
| 长句（30 个字母以上）的第二阶段不阻塞输入 | 行为 PASS（主机与模拟器），延迟 NOT_RUN | 第二阶段是排在等待中的按键之后的单独工作，过期即跳过（`session_test` Q7E-stage-*，模拟器 `aLongSentenceGetsItsLaterStage`）；一旦开始不能中途打断，真机上的耗时没有量过 |
| 局部修改不改写已确认的片段 | PASS（主机与模拟器） | `session_test` T09-confirmed-piece-not-rewritten 等；模拟器 `onePieceChangesAndTheRestStays` |
| 所有跨语言开关生效 | PASS，一项除外 | 每个有数据的开关都有主机或模拟器上的正反例；`pinyin_to_katakana` 没有数据来源，没有读取方 |

2026-11-13 补充（用户对待定事项的决定，不改变上表的判定）：空格与回车按模式设置（ADR-010；主机 `SettingsStoreTest`，模拟器 `FieldTypingTest`、`MixedTypingTest` 的正反例）；学习文件可选加密与导入导出（ADR-013；主机 `MixedLearningTest`，模拟器 `learnedReadingsAreSealedWhileThePersonChoseSo`）；B 是单个提交，用户接受。

G2 因此还不能判定通过：两项真机条目 NOT_RUN。

## 10. P3 — 高级输入体验（草案 Phase 3）

已提前做的：§10.7 的大部分、§10.5、§10.6 的联想、§8.4 之上的地区输出。2026-11-11（Q8）：§10.8 的智能引号与成对括号、§10.11 的 PC / 远控布局已做；其余各节的核对结果写在各节的"现状"里；依赖 Mozc 胶水层或协调层（Q7）的 §10.1、§10.2、§10.3 等 q7 合入后再做。

### 10.1 日语变形与敬语（草案 §5.6）

- 长按日文候选显示变形面板：原形、ます形、て形、た形、ない形、可能形、被动形、使役形、意向形、命令形、尊敬语、谦让语、礼貌程度调整（例：行く → 行きます、行って、行った、行かない、行ける、参ります）。
- 交互参考 Madamada 的上下、左右滑动，按 Android 的触控习惯重新设计（设计稿）。
- 变形由 Mozc 词典的词性信息加活用规则表生成；规则表对每个活用型都有测试（T16）。

现状（2026-11-11，Q8 核对）：未开始。需要 Mozc 词典的词性与活用型信息经胶水层（`core/mozc/`）导出，Q7 正在改这一层，按管理者要求不动它；等 q7 合入后再做（变形面板的设计稿已有，`design/PhoneJapanese.dc.html`）。

2026-11-13（Q8）：**已做（日文模式）**。胶水层新增 `Describe`（`core/mozc/`）：按候选的表面与读音在 Mozc 词典里查词条，表面与读音共有的结尾假名逐个去掉直到查到（行きます → 行き），返回 id.def 的词性、活用型与活用形（id.def 的词性名称在构建时编入 `libkotomo_mozc.so`，无新数据来源）。`ime/Inflection.kt` 按活用型的规则表给出原形与 ます、ません、ました、て、た、ない、ば、可能、被动、使役、意志、命令形，尊敬语与谦让语来自少数换词动词的短表（行く → いらっしゃいます、参ります），其余为 お…になります、お…します。长按日文候选，详情里出现原形与词性和"变形"按钮，面板（`ime/FormsPanel.kt`）里选一种形式就替换当前组合提交。测试：主机 `kotomo_mozc_test` 17/17、`InflectionTest` 6/6（T16）；模拟器 `FieldTypingTest.japaneseFormsReplaceTheComposition` 1/1。偏差：交互用面板代替设计稿的上下左右滑动；只在日文模式、只对单个片段（混合模式与多片段未做）；礼貌程度只有普通形、ます形与敬语三档。真机 NOT_RUN。

2026-11-21（第二阶段，`v0.1.5`）：**已做（日文与混合模式，单字与整句）**。`core/mozc/kotomo_mozc.cc` 由 `LookupPosIds` 与 `Describe` 共用 `FindStemToken` 与形态打分，多语素活用谓词（如 `行きます`）在 `PinnedConvert` 时保留动词词性；`Inflection.kt` 新增四档礼貌体裁（普通/礼貌/尊敬/谦让）、通用 `五段動詞` 词尾推行、Mozc 词典 `未然ウ接続` 预变形（如 `行こう`、`飲もう`、`食べよう`、`来よう`、`しよう`）归一化、形容动词与换词敬语、整句 `extractTarget` 保留前文与助词抽取，以及平假名/片假名/半角片假名写法变体。`FormsPanel.kt` 支持四档分段标签、左右滑动切换体裁、整句高亮预览，以及按字体缩放响应的三列/两列卡片网格（`fontScale >= 1.4f` 时切换两列）；打通 `SegmentStrip` 右侧固定“变形”胶囊、`SegmentPanel` “变形”按钮（按片段 `lockText`/`Candidates.pick` 锁定并继续其余未锁定片段转换）及候选详情全部三个入口（含混合模式下 `>= 16` 字母输入的二阶段 `mixed.refine()` 收敛）。验证：主机 `kotomo_mozc_test` 19/19、`build/host/mixed` 11/11、`build/host/rime` 2/2、语料 `./tests/conversion/run.sh` 312/313（混合 138/138，0 回退）、`InflectionTest` 10/10（全部单元测试 298/306 通过，8 项需宿主原生环境而跳过）；模拟器 `FieldTypingTest` 33/33、`MixedTypingTest` 35/35，并目视核对深浅色、四语（英/简/繁/日）及 `1.0x`/`1.5x` 字体缩放截图 10 张；Release（R8）构建通过；真机 NOT_RUN。

### 10.2 候选注音与日语辅助学习（草案 §5.7）

- 汉字假名注音、候选读音预览、动词词典形、词性、常见中文释义、自动生词本、词汇收藏、JLPT 词汇分类。
- 可选功能，不影响普通输入速度。中文释义与 JLPT 分类目前没有许可明确的数据（§3.3）；找不到时延后。

现状（2026-11-11，Q8 核对）：只有候选详情（长按候选）里的读音与来源；汉字假名注音、词典形与词性同样依赖 Mozc 胶水层导出的信息（等 q7 合入）；中文释义与 JLPT 分类仍没有许可明确的数据，按本节延后；生词本与收藏未做。

2026-11-13（Q8）：日文模式下长按候选，详情显示读音、来源、词典形与词性（经胶水层的 `Describe`，见 §10.1）。仍未做：候选栏上的汉字假名注音、自动生词本与词汇收藏；中文释义与 JLPT 分类仍没有许可明确的数据，按本节延后。

### 10.3 地区用词（草案 §4.3）

- 台湾、香港的地区词库参与候选生成，而不只是在输出后替换。

现状（2026-11-11，Q8 核对）：台湾、香港的地区用词目前只在输出时由 OpenCC 的 `t2twp`、`t2hkp` 短语表替换（§8.4）；让地区词库参与候选生成需要在 librime 的方案中加入地区词表或在协调层的候选组装中处理，后者属于 Q7 的协调层，等 q7 合入后再定做法。

2026-11-13（Q8）：**已做**（`ime/Regional.kt`）。先量了现状：台湾字形下按台湾用词自己的拼音输入，luna_pinyin 的繁体词典本来就能给出 軟體、網路、印表機、計程車、捷運、電郵，缺的是排序（`huashu` 的 滑鼠 在第 6 位，`zixun` 的 資訊 在第 2 位）。做法：台湾、香港字形下，OpenCC 的 `TWPhrases.txt`、`HKPhrases.txt`（输出转换本来就用的两份表，无新数据来源）写出的地区词，只要在前八个候选之中就移到最前，中文模式与混合模式都在应用的候选组装处生效。偏差：没有改协调层（`core/mixed/`），混合模式在快照之后重排，同一条规则；香港用词表只有 88 行，`dishi` 的 的士 仍在第 5 位（已知缺口）。语料新增 `chinese+script:` 选项与 T11-001 至 T11-011、T11-N01（12 行中 11 行通过，0 回退）；`RegionalTest` 3/3。真机 NOT_RUN。

### 10.4 拼音扩展与特殊输入（草案 §4.1、§4.4）

- 简拼、超简拼；双拼：微软、搜狗、小鹤、自然码与自定义方案；生僻字输入。
- 参考微软拼音的 U/V 模式，为 Android 设计快捷输入：拆字与笔画、数字转中文、金额大写、日期与时间格式、Unicode 字符、数学表达式、常用特殊字符、自定义文本替换规则。

现状（2026-11-11，Q8 核对）：简拼与按声母的超简拼已有（luna_pinyin 的 abbrev 规则，语料 T01-005、T08-023）；双拼、生僻字（拆字、笔画，`stroke` 方案已随数据部署但没有入口）、U 模式式的快捷输入（数字转中文、金额大写、日期时间、Unicode、数学表达式、自定义替换）都未做。

2026-11-12（Q8）：**U/V 模式式的快捷输入与笔画查字已做**。快捷输入（`ime/QuickInput.kt`，`chinese.quick_input` 默认开）：中文组合以 `v` 开头时，数字给出中文数字、金额大写、逐位读法与千分位，`u` 加十六进制给出 Unicode 字符，算式给出结果与等式，日期时间见 §10.8，还有用户自己的替换（`chinese.quick_custom`，每行 `缩写=文字`）；空格输入第一个候选，回车输入原文，不经过 librime、不学习。笔画查字（`chinese.stroke_lookup` 默认开）：组合为空时的 `u` 换成 librime 的反引号笔画反查（h 一、s 丨、p 丿、n 丶、z 乙），为此编译后的笔画数据随应用分发，APK 增大约 9.4 MB（偏差，用户 2026-11-13 已追认）。测试：主机 `QuickInputTest`，语料 T01-020、T01-N20；模拟器 `FieldTypingTest.quickInputTypesTheDate`、`strokeLookupTypesACharacter` 各 1/1。仍未做：拆字、常用特殊字符表。

2026-11-12（Q8）：**双拼已做**（`ime/Fuzzy.kt` 的 `DoublePinyin`，`chinese.double_pinyin`，默认 `none` 即全拼）：微软、搜狗、小鹤、自然码四种，作为 librime 拼写规则写在模糊音规则文件之后，与模糊音一起部署，凡是输入拼音的地方（含混合模式）都生效；微软与搜狗的 ing 用 `;`（b 的长按）。键位与 rime-double-pinyin、rime-ice 的方案核对，未复制文件（`doc/en-us/third-party.md`）。测试：主机 `FuzzyTest` T08-double，语料 T01-021 至 T01-024、T01-N21。仍未做：自定义方案；预编辑显示按键原样而不是还原的全拼。

### 10.5 词库系统（草案 §7）

- 类型：

| 类型 | 内容 |
| --- | --- |
| 内置词库 | 中英日基础词汇 |
| 专业词库 | 科学、工程、医学、计算机等 |
| 在线词库 | 可下载的分类词库 |
| 自定义词库 | 用户手动创建和导入 |
| 学习词库 | 根据输入习惯自动生成 |
| 跨语言词库 | 中文、英文到日语的映射 |
| Emoji 词库 | 词汇与 Emoji 的对应关系 |

- 管理：启用与禁用、下载、安装与卸载、版本管理、自动与手动更新、词频调整、词条编辑、导入导出、去重与冲突检测、按语言、地区和领域分类、版本回滚。
- 推荐分类：中文（常用词、网络用语、科研与工程、计算机、数学物理、专有名词）；日语（常用日语、汉字读音、人名、日本车站、地名、外来语、JLPT、留学生活、动词及形容词变形、敬语）；英语（常用词、学术英语、技术术语、常用缩写、编程词汇）。
- 编辑器与导入：JSON、CSV、TSV、Rime 兼容词表、自定义词库包。导入时执行数据结构校验、重复词条检测、读音检测、编码检查、权重归一化、冲突处理、预览与确认（T17）。LLM 生成的词库默认低优先级；应用内提供附录 B 的提示词。
- 在线词库：下载前说明来源；来源提供校验值就核对，没有就只靠 HTTPS 并写明（用户 2026-11-11 决定，取代签名）；可回滚。

**应用侧的设计（用户已确定）：**

- 包 `com.yuanzhe.kotomo.dictionary`，少量内聚的文件：模型、读音、格式与校验（纯 Kotlin，JVM 测试）；存储；在线客户端；`settings/` 中的词库页。
- 条目：语言（zh/ja/en）、词、读音（无调拼音 / 平假名 / 无）、权重 0–100、来源（手动、导入、生成、下载），保留未知字段。
- 读音：拼音小写，ü/u: → v，去掉声调数字和调号，允许空格与隔音符，必须能切分成合法音节；日文只收假名（片假名转平假名，保留长音符）；英文无读音。
- 导入：TSV、CSV（RFC 4180，可有表头）、JSON（附录 B 的字段，`word` 也视为 `text`，拒绝更新的 `format_version`）、Rime `*.dict.yaml`（`...` 之后的行）。严格 UTF-8 解码，去 BOM，拒绝 U+FFFD 与控制字符。文件内重复与已有条目冲突都计数并预览（默认保留已有）。权重缺省 50；最大值超过 100 时按对数缩放到 0–100；LLM 生成的条目封顶 20。预览显示数量和带行号的前几条错误。导出支持同样的格式。
- 存储：`user.json` 带版本（`format_version`、`updated_utc_ms`，保留未知键），上一版保存为 `user.prev.json` 以便回滚，不覆盖更新版本的文件；词库包放在 `packs/<id>/`，回滚用 `<id>.prev`；`state.json` 保存启用状态；所有 I/O 在 Dispatchers.IO 上并由 Mutex 保护；每次变化后原子写出三份 Rime 表并发出 `changes`，键盘收到后重新选择方案以重新加载。
- Rime 表：`custom_phrase.txt`（手动，质量 1）、`kotomo_packs.txt`（下载，质量 0）、`kotomo_low.txt`（导入与 LLM，质量 −1），行格式 `词<TAB>无调拼音（无空格）<TAB>权重`，位于 librime 的用户目录。
- 在线（2026-11-11 用户改为"直接从数据源下载、在设备上转换"，ADR-011，取代下面这套自建目录的设计；现状见"词库数据"）：~~目录 JSON（`format_version`，packs 含 id、各语言标题、语言、分类、许可证、来源署名、版本、大小、url、sha256、格式），保留未知字段，拒绝未知版本；词库包是 gzip 压缩的规范化 TSV，安装时再次校验，丢弃坏行并计数。目录地址是一个常量；Agent 不创建发布、不上传。只有在用户打开"获取词库"并接受写明来源的说明后才联网，接受状态记为 `dictionaries.online_accepted`。传输层是 `(url) -> InputStream`（测试用假实现）。下载有进度，校验大小与 sha256，支持安装、卸载、更新、回滚。签名见 §2.5 决定 9；托管地址见决定 2。~~
- 日文与英文条目先存储并标注"尚未使用"，直到接入 Mozc 用户词典和英文引擎。
- 设置页：内置、自定义、下载词库的来源与开关；条目编辑（增、改、删、搜索）；带预览与确认的导入；导出；回滚；带说明的"获取词库"；附录 B 提示词与复制按钮，并说明 LLM 条目排序靠后。四种界面语言。
- 文档：新增 `doc/en-us/dictionaries.md` 及中文镜像；INDEX、settings-format、`PRIVACY_POLICY.md`、`AGENTS.md` 的"Where to read what"一行。
- 一个小型原创样例包：每种语言十来个手写的常用词，按在线格式打包，只用于测试。

**现状。** 引擎侧在 `main` 上已完成：三份 librime 运行时词表，主机测试 T17-rime。应用侧（2026-11-11，Q3，已合入 `main`）：**代码完成，主机与模拟器验证通过；真机 NOT_RUN**，长期有效的内容在 `doc/en-us/dictionaries.md`。`dictionary/` 下 `Entries.kt`（模型、读音、权重）、`Formats.kt`（导入、预览、导出）、`DictionaryStore.kt`（带版本的文件、回滚、三份词表）、`Online.kt`（目录、校验下载、词库包读取），设置页 `settings/DictionariesPage.kt`（四种语言），提示词由 Gradle 任务 `llmPrompt` 打包。单元测试 `FormatsTest`、`DictionaryStoreTest`、`OnlineTest`（含原创样例包），主机 `DictionaryRimeTest`（存储写出的词表喂给 librime）。词库包格式定为带表头 `language text reading weight` 的 gzip TSV（含 `language` 列），Q6 的生成器照此写出。与设计的出入：内置词库没有开关（键盘离不开它们）；`user.json` 未加密（§14 要求加密，librime 读取的词表本来就是明文）；在线部分只有框架——目录地址为 null、没有真实的传输层、`dictionaries.online_accepted` 未加（没有联网就没有读取方），等用户决定托管地址与首次联网的披露（决定 2、10）。模拟器（2026-11-11）：`DictionaryKeyboardTest` 2/2；词库页截图核对（导入 10 行 TSV 的预览与添加、编辑对话框，亮/暗，日文最大字号与简体中文抽查）。发现的差距：界面重建时（切换暗色、旋转）导入预览与打开的对话框会丢失，要重新选择文件——2026-11-11（Q6 的 C 项）已修正并在模拟器上核对。偏差记在 §0.5。

实现时注意（上一次尝试在这些地方出过错）：

- 权重：先按文件内的最大值做对数缩放，再截到 0–100；顺序反了缩放就不会发生。要有一条从文件导入、最大值超过 100 的测试，而不只是直接测缩放函数。
- 三份 Rime 表为空时写出空文件，不是一个换行；测试对文件内容做精确比较。
- 在线包的大小与 sha256 在目录中是必填项，缺失即拒绝，不是"给了才校验"；下载要有进度。
- 测试用的假传输层按完整地址应答，目录与词库包的地址不能靠后缀猜。
- 词库包的 TSV 列要与下面"词库数据"的生成器一致（含不含 `language` 列，两边一起定）。
- 日文与英文条目的"尚未使用"逐条标注；内置、自定义、下载三类来源各有开关。
- 提示词：正文在 `lexicon/llm-dictionary-prompt.txt`（附录 B）；构建时把它打包进应用（像 `emoji.tsv` 那样由 Gradle 任务处理），不在 `res/` 下另存一份手工副本。
- 词库页按功能拆成几个小的组合函数，状态集中管理；界面字符串四种语言齐全。
- 样例包按在线格式打包，每种语言十来条。

**词库数据（词库包与目录）。** 生成器与词库包；需要改变包或目录格式时，同时更新应用侧的代码、文档与测试。用户批准的来源：

| 来源 | 数据许可证 | 用途 |
| --- | --- | --- |
| iDvel/rime-ice | GPL-3.0 | 中文常用与扩展；其英文词表作为技术与编程英文 |
| gaboolic/rime-frost | GPL-3.0 | 中文基础词库的替代或补充 |
| felixonmars/fcitx5-pinyin-zhwiki | Wikimedia（CC BY-SA） | 中文专有名词 |
| thunlp/THUOCL | 允许商用，要求引用 | 中文领域词库（IT、医学、法律、财经、成语、地名） |
| WorksApplications/SudachiDict | Apache-2.0 | 日文大词库 |
| neologd/mecab-ipadic-neologd | Apache-2.0 | 日文新词（已停更） |
| utuhiro78/merge-ut-dictionaries | 各来源不同（jawiki 为 CC BY-SA） | 日文地名、人名 |
| en-wl/wordlist（SCOWL） | 类 MIT | 英文词表 |
| outloudvi/mw2fcitx（萌娘百科） | 数据许可证未核实 | 不采用 |

交付：`lexicon/` 下的 Java 生成器（拉取锁定版本并校验哈希，转换为 gzip TSV，丢弃校验失败的行并计数，写出 `catalog.json`）；按分类的词库包；每个包的校验报告；构建与托管方式取决于 §2.5 决定 2（Agent 不发布、不上传）；双语文档与 `version-history.md` 一行。rime-ice 的 `tencent.dict.yaml` 在采用前先核实来源。CC BY-SA 的包保持 CC BY-SA；THUOCL 附引用说明；`third-party.md` 两种语言各加一行。

2026-11-11 早些时候的状态：数据源已锁定。 各来源的最新版本、提交与 SHA-256 写在 `build-lock.json` 的 `dataSources`（rime-ice、rime-frost、zhwiki、thuocl、sudachidict、neologd、mozcdic-ut、scowl），许可证写在 `third-party.md` 的"计划中的组件"，文件格式写在 `upstream.md` 的"数据集"。核实结果：

- `tencent.dict.yaml` 暂不采用：词条来自腾讯 AI Lab 词向量的词表，腾讯自己的页面读不出许可条款，European Language Grid 的目录标为 CC BY 3.0；是否采用待用户决定。
- SCOWL 只用 60 号及以下（80 号以上要附 UKACD 条款），并去掉 `vulgar-1/2`、`offensive-1/2` 的词：60 号、A/B/Z/C 拼写、变体级别 1 时为 113,077 词。SCOWLv2 只发布源文件，要先 `make`（Python 3、SQLite，约 1 分钟）生成 `scowl.db`，再 `./scowl word-list 60 A,B,Z,C 1 --wo-usage-notes vulgar-1,vulgar-2,offensive-1,offensive-2`；生成器调用它或改用 Java 直接读 `scowl.db` 二选一。
- THUOCL 没有拼音，只有"词<TAB>文档频率"（带填充空格）；读音要从 rime-ice 的单字表（`8105`，带权重）推出，多音字按权重取，推不出的行丢弃并计数。
- zhwiki 的拉丁字母写成大写音节（`B zhan`），按 §10.5 的读音规则这些行不能切分成合法音节，应丢弃并计数。
- SudachiDict 的 `core_lex` 有 864,397 行（地名 56 万、人名 20 万）；id 为 `-1` 的行不参与分析，仍可作为词条。neologd 种子 322 万行，几乎全是专有名词，另有颜文字（`記号`）要过滤。
- 下载的文件在 `.deps/<source>/`（不提交）；生成器应像 `CrossLexicon.java` 一样按 `build-lock.json` 的哈希校验，缺失时下载。

**现状（2026-11-11，Q6）：代码完成；主机 PASS、模拟器 PASS（真实网络下载），真机 NOT_RUN。** 用户当天决定不自建托管与目录，改为"直接从数据源下载、在设备上转换"（ADR-011），长期有效的内容（提供的来源、每个批准来源的评估、校验与说明）在 `doc/en-us/dictionaries.md`。

- 实现：`dictionary/Sources.kt`（来源清单与转换器：Rime 词表、THUOCL 配合 rime-ice 单字读音，没有主导读音的多音字丢弃为"有歧义"），`Downloads.kt`（只用 HTTPS 的传输层、GitHub 发布附件按公布的 SHA-256 核对、普通文件只靠 HTTPS、大小上限、可取消、失败时保留已安装版本；后台任务在设置页之外运行）；词库页列出来源、许可证、主机与"此来源不提供校验"；第一次下载前的说明（`state.json` 的 `online_accepted`）。主机的转换与测试用同一份 Kotlin 代码；先写的 Java 生成器（`lexicon/DictionaryPacks.java`，按托管设计）未提交，其测得的计数只用于评估。
- 提供 13 个：`zh-web-slang`、11 个 `zh-thuocl-*`、`en-ice-tech`（英文尚未使用）。不提供并写明原因：rime-ice base/ext（能在手机上转换，但 librime 每次选择方案都把下载的词库包作为文本词表载入，模拟器上 54 万行使键盘 25 秒无法打字——等预编译的包词表）、rime-frost、zhwiki 全量、SudachiDict、neologd、mozcdic-ut、SCOWL。
- 测试：`SourcesTest`、`DownloadsTest`（本地 HTTPS 服务器）、`DictionaryStoreTest`、`DictionaryPacksTest`（主机 librime 排序；`KOTOMO_PACKS=1` 时转换锁定的真实文件）；模拟器 `DictionaryDownloadTest`（真实下载 THUOCL 并在键盘上打出）。
- 未做：日文与英文来源的使用（Mozc 用户词典、英文引擎）；大词库需要预编译的词表；真机上的时间与内存。
- 用户词库的可选密码保护（2026-11-11，Q6 的 E 项，ADR-012）：默认关闭；`user.kenc`、`user.prev.kenc` 与导出文件用密码派生的密钥加密；进程启动后锁定但保留上次解锁时的 librime 词表，"立即锁定"清空它们。主机 `ProtectionTest` 5/5，模拟器 `DictionaryKeyboardTest` 3/3。待用户确认：重启后键盘是否仍应打出用户词。


### 10.6 Emoji（草案 §8.1、§8.2）

- 语义联想：中文、英文、日语以及拼音、罗马字都能触发 Emoji 候选（apple/pingguo → 🍎，neko/mao/cat → 🐱，sakura/yinghua → 🌸，birthday/shengri → 🎂，coffee/kafei → ☕，computer/diannao → 💻）；与文字候选共享候选系统，使用独立权重，默认排在文字候选之后。
- 面板：收藏、Emoji 组合、颜文字、自定义快捷输入、词语与 Emoji 的自定义映射。

现状：联想已实现（英文、拼音、罗马字键，固定插在第二位，取三个）；独立权重的设置没有读取方；面板的收藏、组合、颜文字与自定义映射未做。

2026-11-11（Q8 核对）：同上，没有新的进展；独立权重属于协调层的排序（Q7），面板的收藏、组合、颜文字与自定义映射未做。

2026-11-13（Q8）：**面板的收藏、组合、颜文字与自定义映射已做**（`ime/EmojiExtras.kt`、`settings/EmojiPage.kt`）：长按任一 Emoji 打开的卡片里有肤色与收藏开关，收藏（`emoji.favorites`，至多 64 个）排在最近使用之后；“组合”是 Kotomo 自带的 10 个加上用户自己的（`emoji.combos`）；“颜文字”是为 Kotomo 编写的 36 个；用户为词语指定的 Emoji（`emoji.mappings`，`词=Emoji`）在输入正好这些字母时排在 Emoji 候选最前；设置首页新增 Emoji 页。自定义快捷输入见 §10.4 的 `chinese.quick_custom`。测试：主机 `EmojiExtrasTest` 4/4；模拟器 `FieldTypingTest.emojiPanelFavoritesAndKaomoji` 1/1。独立权重仍属协调层排序（Q7 之后再做）。

2026-11-13（Q8）：**独立权重已做**：`mixed.weight_emoji`（默认 30）不再只用于混合模式，中文、日文、英文模式的 Emoji 也按它放置（`Candidates.emojiPosition`：100 时紧跟最好的两个候选，每低 20 点后移一位，默认在第五个候选之后），所以默认排在文字候选之后；中文模式的原样字母仍紧跟最好的两个。语料与之一致（`ConversionCorpusTest` 用同一默认值）。测试 `CandidatesTest.everyModePlacesEmojiByTheirWeight`。设置仍在混合模式页上（偏差：其他模式的用户要到那里调）。

### 10.7 持久化剪贴板（草案 §12）

- 文本历史、搜索、固定、收藏、分类、编辑、批量删除、自动过期、最大记录数、本地加密、备份与恢复、快捷短语；按 App 控制是否记录；密码与敏感内容默认不保存。
- 不依赖系统剪贴板永久保存历史；处理应用未运行、剪贴板被系统清除和切换输入法等情况。平台事实：系统允许默认输入法读取剪贴板，并且不对它显示访问提示，所以不能指望系统替 Kotomo 告知用户——记录什么、保存多久，由 Kotomo 自己的设置开关、面板和隐私政策讲清楚（`clipboard.md`）；Android 13 起系统最迟 60 分钟后清除剪贴板；标记为敏感（`EXTRA_IS_SENSITIVE`）的内容不记录、不预览。
- 快捷输入条（用户 2026-11-04 要求）：刚复制内容时，键盘上方显示可一键输入的卡片；在验证码类输入框中优先显示。复制的文本中若含验证码，单独列出。
- 从通知读取验证码：用户 2026-11-13 决定不做（§2.5 决定 14）。S8 查明 Android 15 起系统对不受信任的通知监听服务隐去通知中的验证码；改为用户复制了验证码时识别，见上一条。

现状（细节在 `doc/en-us/clipboard.md`）：加密历史、去重、固定、过期与上限、敏感内容不记录、复制文本中的验证码识别、面板（全部、固定、验证码）与快捷输入条已实现。2026-11-11（Q6）补上：按 App 控制（`clipboard.excluded_apps`，面板上"此应用不保留"，按正在打字的应用判断——Android 不告诉输入法复制来源）；设置中的历史页（搜索、分类、编辑、批量删除、添加快捷短语、被排除的应用）；下面三项限制也已处理。单元测试 CLIP-19 至 CLIP-26，模拟器 `ClipboardAppTest` 1/1 与亮/暗截图。2026-11-13（Q8）：从通知读取验证码按用户决定不做；复制验证码时的识别与快捷输入条有了模拟器证据：`ClipboardAppTest.aCopiedCodeIsOfferedAndTyped`（CLIP-27：复制的短信文字里的验证码出现在快捷输入条上，点了就输入；标记为敏感的同一段文字什么都不提供）。仍未做：备份（§11.6）。每条规则都要有正例和反例测试（CLIP-xx），并更新 `clipboard.md`、`PRIVACY_POLICY.md` 与 INDEX。

2026-11-09 从安全审查的角度读了这部分代码：没有联网、日志、短信或通知读取，只取系统剪贴板的第一条纯文本，加密做法正确，行为与 `clipboard.md` 一致。读出的缺陷当天已修复并各有回归测试（CLIP-13 至 CLIP-18，单元测试与 lint 通过）：过期条目在读取时即从加密文件中清除，一条不剩时删除文件；读不了而改名为 `.unreadable` 的文件超过保留期后删除；历史关闭期间过期照常进行，开关的说明写明已保存的内容会保留到过期或删除；在敏感输入框或无痕模式下被拒绝的剪贴，之后在普通输入框里也不再记录、不再提供；`VerificationCodes.kt` 的注释不再提"接收的文字"。仍然存在、已写进 `clipboard.md` 与隐私政策的限制：是否记录取决于键盘看到剪贴时所在的输入框，而不是复制的来源，所以从没有标记敏感的应用里复制的密码仍会被记录（平台限制）；"被拒绝"只记在内存里，键盘进程重启后会忘记；没有定时任务，键盘一直不显示时过期条目要等到下一次使用才清除；崩溃留下的 `history.kcb.tmp` 只会被下一次写入覆盖，不会被删除。后三项已于 2026-11-11（Q6）处理：拒绝的剪贴只把时间戳写入 `files/clipboard/refused`，重启后仍有效；键盘进程存活期间在最旧条目到期时安排一次过期检查；读取时删除残留的 `history.kcb.tmp`。

### 10.8 智能标点、联想与输入辅助（草案 §14.1–§14.3）

- 标点：中文、英文、日语标点，全角与半角，成对括号，智能引号，常用数学符号，科研特殊符号，日期与时间快捷输入。
- 联想：下一词预测、常用短语补全、中文成语、英文固定搭配、日语助词与常用表达、专业术语、个性化预测。
- 辅助：常用短语快捷输入、文本替换、自定义快捷码、拼写建议、光标控制、文本选择辅助、撤销和重做。

现状（2026-11-11，Q8 核对）：已有的是按模式的标点（中文、日文全角，英文 ASCII）、长按的全角/半角与数学、科研符号变体、智能空格与双空格句号、英文下一词预测、拼音与罗马字的整句（librime、Mozc 自带的联想）、用户快捷短语（剪贴板的快捷短语与"你的词库"）、光标移动（空格键滑动）与按词删除。2026-11-11 补上：**智能引号与成对括号**（`ime/Punctuation.kt`，`punctuation.smart_quotes`、`punctuation.auto_pair` 各一个开关，默认关闭，代码、网址、邮箱与直接输入的输入框中不生效；输入闭合符号时跳过、紧接着退格删除空括号）。仍未做：日期与时间快捷输入（与 §10.4 的 U 模式一起做）、中文成语与英文固定搭配的专门联想（目前只靠引擎自带的词频）、个性化预测（§9.9，Q7）、文本选择辅助、撤销和重做（需要工具栏，§10.10）。

2026-11-12（Q8）：**撤销与重做已做**：工具栏新增撤销、重做两个工具（默认在"更多"里），编辑面板也有这两个键；先结束组合，再让输入框执行它自己的撤销与重做（`android.R.id.undo`、`redo`），没有历史的输入框会忽略。模拟器 `FieldTypingTest.toolbarEditPanelSelectsCutsAndPastes` 1/1。

2026-11-12（Q8）：**中文成语补全已做**（`ime/Idioms.kt`，`chinese.idioms` 默认开）：中文提交的两三个字是某个成语的开头时，候选栏接着给出成语的后半部分（按词库权重）；成语来自可下载的成语词库（`zh-thuocl-idioms`），没下载就什么都不给。主机 `IdiomsTest`；没有模拟器测试（需要下载词库）。英文固定搭配仍只靠英文引擎的下一词预测。

2026-11-12（Q8）：**日期与时间快捷输入已做**，属于 §10.4 的快捷输入：中文模式 `v` 开头，`vrq` 日期、`vsj` 时间、`vxq` 星期，各有几种格式。文本选择辅助仍未做（编辑面板的选择开关之外）。

### 10.9 布局（草案 §9.1、§9.2）

- 中文九宫格、日语 12 键 Flick 输入、横屏分离式键盘、悬浮键盘；在 §8.10 的基础上，为平板与折叠屏展开状态提供分离布局等大屏优化。
- 自定义：键盘高度、按键宽度与间距、圆角、字体大小、数字行、工具栏、空格键大小、功能键位置、长按符号映射。

现状：展开状态的分离布局已有；可调的只有高度与圆角。

2026-11-11（Q8 核对）补充：九宫格、Flick、悬浮键盘、按键宽度与间距、字体大小、数字行、空格键大小、功能键位置与长按符号映射仍未做；PC / 远控布局见 §10.11（已做，含宽屏的完整与分体）。

2026-11-11（Q8）：**日语 12 键 Flick、悬浮键盘与各项尺寸自定义已做**（说明页 `design/layouts.md`）。Flick（`japanese.flick`）：点按あ段、左上右下为い至お段，゛゜小循环清浊与小写（`ime/Kana.kt`），平假名直接进 Mozc 的组合。悬浮（`layout.floating`，工具"悬浮键盘"）：输入窗口取整个高度、背景透明，按键最多 380 dp 宽，拖动上方横条移动，`onComputeInsets` 只让键盘本身接收触摸、App 不被顶起；悬浮时不分离，PC 布局不悬浮；位置只在进程内记忆。自定义：按键间距、文字大小、空格宽度、数字行、功能键换边（底行与 ⇧…⌫ 一行翻转）、自定义长按符号（`keys.*`、`layout.*`）。"按键宽度"由间距决定，没有单独的设置。测试：`LayoutTest` T14-keys-1、-2，`FlickTest` 2 项，`SettingsStoreTest` T14-keys-3；模拟器 `LayoutsTest` 3/3（Flick 打出「がち」、悬浮键盘变窄并随横条移动、数字行只在打开时出现）。仍未做：中文九宫格。

2026-11-13（Q8）：**中文九宫格已做**（`chinese.nine_key`，默认关）：librime 新增方案 `kotomo_t9` 与不学习的 `kotomo_t9_private`（`core/rime/data/`），在 luna_pinyin_simp 的拼写代数之后把字母换成键盘数字，有自己的拼写表；九宫格出现时键盘选它，离开时换回（`Rime.setNineKey`）。布局（`Layout.nineKey`）：2–9 键标 ABC…WXYZ，"分词"输入 ' 分隔音节，两侧与 Flick 相同，底行是中文标点（滑动出更多）。测试：语料 T01-030 至 T01-033、T01-N30（0 回退），`FlickTest`，模拟器 `LayoutsTest.nineKeyTypesPinyin`。**布局截图已做**：九宫格与 Flick 的亮/暗、字号 2.0，设置页在简中、繁中、日文下（键盘自身的文字只在英文系统下看过）；字号 2.0 下按键文字现在给角标留位置。偏差：用户词库与下载的词库（字母编码）在九宫格下查不到；预编辑显示数字，没有拼音选择栏。真机 NOT_RUN。

### 10.10 工具栏、代码模式与按 App 设置（草案 §9.4、§10）

- 工具栏可放：语言切换、剪贴板、Emoji、翻译、AI、光标移动、文本编辑、设置、词库、主题；可调整顺序、可隐藏。
- 代码输入模式：不自动替换引号、不强制添加空格、默认保留英文原文、优先显示编程符号、快捷括号与运算符。
- 按 App 的个性化设置。
- （本计划补充）Android 11 起的内联自动填充建议（密码管理器等）显示在候选栏中。

现状：工具栏是五个固定的工具；代码输入框只是切到英文与 ASCII 符号；按 App 只记忆模式与字形。

2026-11-11（Q8 核对）补充：代码输入框里智能引号与成对括号不生效（§10.8）；PC 布局可经"为此 App 固定模式"固定到需要它的 App（§10.11）。工具栏的排序与隐藏、光标与文本编辑工具、撤销重做、按 App 的其他个性化设置与内联自动填充仍未做。

2026-11-11（Q8）：**工具栏的排序、隐藏与更多工具已做**（`ime/Tools.kt`，`toolbar.order`、`toolbar.hidden`）："更多"总在最前，其后是用户的工具，放不下的与关掉的都在"更多"面板顶部的网格里；新增编辑文本（方向键、行首行尾、选择开关、全选、剪切、复制、粘贴、删除）、Emoji、下一种语言、词库、主题（后两者打开设置应用的对应页）；设置在"布局与尺寸 → 工具栏"。说明页 `design/toolbar.md`。测试：`SettingsStoreTest` T14-toolbar-1、-2；模拟器 `FieldTypingTest.toolbarEditPanelSelectsCutsAndPastes` 1/1。**按 App 的其他设置已做**："更多"面板里的"在此 App 中不学习"（同无痕模式：不学习、不记录剪贴板与 Emoji、不提供写作助手）与"在此 App 中按代码输入"（普通文本框按代码输入框处理），存在 `memory.json` 的 `apps` 中；输入模式页的"有单独设置的 App"列出并可重置。测试 `MemoryFormatTest.appSettingsRoundTrip`、模拟器 `FieldTypingTest.codeInThisAppKeepsPunctuationPlain` 1/1。**内联自动填充已做**（`ime/InlineAutofill.kt`，`toolbar.inline_autofill` 默认开）：自动填充服务的建议由系统绘制在空闲工具栏的位置，Kotomo 看不到内容；需要在 `method.xml` 声明 `supportsInlineSuggestions`，请求要在第一次建输入视图之前就能给出，系统给的胶囊尺寸要保留。模拟器 `InlineAutofillTest` 2/2（debug 构建里的假自动填充服务）；没有用真正的密码管理器试过。§10.10 的三项已全部代码完成；真机 NOT_RUN。

### 10.11 PC / 远控布局（用户 2026-11-11 加入）

用户原话："参考一下〔设计稿〕中的键盘设计，增加一个PC/远控模式，在某些app能够传递pc的按钮。"参考：用户提供的远控键盘设计稿（2026-11-11，不进入仓库；`design/` 里只有据此写的说明页）。

- 目的：在远程桌面、VNC、SSH/终端这类 App 里，把 PC 键盘的键发给应用。它是一个模式"PC"，不做转换、不学习、不出候选、不记录剪贴板：每个键经 `InputConnection.sendKeyEvent` 发出带 `KeyEvent` 键码与 meta 状态的按下/抬起；字母、数字与符号也按键码发（不用 `commitText`），Ctrl+C、Alt+Tab 这类组合才成立。
- 平台边界（写进 `doc/`）：系统输入法只能发 Android `KeyEvent`，不能发扫描码或 X11 keysym，也不能指定目标协议；目标 App 是否把这些键转给远端由它决定。设计稿分体布局中间的触摸板**不做**：输入法不能向别的应用注入指针事件。
- 手机布局（三页）：顶部一条窄键带 Esc、Tab、三个修饰键、← ↑ ↓ →、Fn。字母页：qwerty 三行 + ⇧/⌫，底行 `?123`、`,`、收起键盘、空格、`.`、回车。符号页：数字行、`@#$_&-+()/`、第三行（更多符号页切换与 `*"':;!?`）、底行 `ABC`。Fn 页：F1–F6 + Ins/Home/PgUp，F7–F12 + Del/End/PgDn，一行常用组合键（Ctrl+C、Ctrl+V、Ctrl+Z、Alt+Tab、Win+D 等，随主机系统），底行 `ABC`、PrtSc、安全组合键（Ctrl+Alt+Del；macOS 为 ⌥⌘Esc）、Menu、回车。
- 宽屏（平板、折叠屏展开）："完整"＝一条 Esc、F1–F12、PrtSc、Ins、Del、Home、End、PgUp、PgDn 的键带，加标准五行 PC 键盘（数字行、Tab 行、Caps 行、两个 Shift 与 ↑、底行修饰键 + 空格 + 右侧修饰键与 ← ↓ →）；"分体"＝左右两半各保持手机键尺寸、贴两侧供双拇指输入，中间留空。完整/分体切换沿用 §8.10 的宽屏判断与按设备、方向记忆。
- 修饰键（Ctrl、Alt、Win/Super/Cmd、Shift）：点一下锁住下一键（latch，高亮），连点两下锁定（lock，高亮加下划线），按住时只在按住期间有效；发出下一个非修饰键后 latch 自动释放。实现为一个小状态机，有正反例单元测试。
- 主机系统设置（Windows / macOS / Linux）：决定修饰键的名称与顺序（Ctrl·Win·Alt / ⌃Ctrl·⌥Opt·⌘Cmd / Ctrl·Super·Alt）、Fn 页的组合键与安全组合键；发出的键码不变（Win、Cmd、Super 都是 META）。
- 进入方式：出现在模式切换里，默认隐藏，在"模式的顺序与隐藏"中开启；用"为此 App 固定模式"固定到需要它的 App。不按包名内置任何第三方应用清单。敏感输入框里照常可用（本来就不学习、不记录）。
- 设置：主机系统、宽屏布局（完整/分体）各一项，四种界面语言，`settings-format.md`。行为契约全部适用：不学习、不记录、不联网，按键路径无 I/O。
- 测试（T20）：修饰键状态机；各页键到 KeyEvent（键码 + meta）的映射表，含组合键展开成的按下/抬起序列；插桩测试在测试输入框里核对收到的 KeyEvent 序列（latch Ctrl 后按 c：CTRL_LEFT 按下、C 按下与抬起带 `META_CTRL_ON`、CTRL_LEFT 抬起）；亮/暗截图，手机与宽屏（宽屏用模拟器改分辨率，做不到时记为未验证）。

现状（2026-11-11）：**代码完成，主机与模拟器验证通过；真机 NOT_RUN。** `ime/Pc.kt`（修饰键状态机、美式 PC 键盘键码、各主机系统的快捷键、手机/完整/分体布局、`PcInput`）；`Mode.PC` 只在 `pc.enabled` 打开后出现在语言选择中（输入模式页上 PC 一行的开关），不能作为启动模式；`pc.host`、`pc.wide` 在输入模式页；`KeyboardView` 画出修饰键状态并在另一指按下时把仍按着的修饰键变为"按住"。美式键盘上没有的字符（如 €）以文字提交。说明页 `design/pc-layout.md`。测试：`PcTest` 10 项（状态机、键码与 meta、主机系统、各布局的每个字符键都有键码、默认隐藏）；模拟器 `PcKeysTest` 2/2（锁住 Ctrl 后按 c 收到 CTRL_LEFT 按下、C 按下/抬起带 `META_CTRL_ON`、CTRL_LEFT 抬起，随后的 q 不带修饰；方向键与 Fn 页的 F5）；截图：手机字母页（亮）、Fn 页（暗）、macOS 的 Fn 页、宽屏（2560×1600，320 dpi）完整与分体，均已目视核对。未做：在真正的远程桌面或终端应用里试用（模拟器上没有装这类应用）；四种界面语言与最大字号的截图只抽查了英文。

2026-11-13（Q8）：**四种界面语言与最大字号的截图已做**：简体中文、繁体中文、日文（按应用语言）的 PC 字母页与 Fn 页，日文字号 2.0 下的同两页，均目视核对；2.0 下发现的按键文字溢出、角标重叠、"更多"工具名截断、设置首页步骤文字被挤成一列已修复（`doc/en-us/platform-notes.md`）。键盘自身的界面文字跟随系统语言，本次只在英文系统下看过。默认值（记录，不改行为）：`pc.enabled` 关（PC 默认隐藏、不能作启动模式）、`pc.host` Windows、`pc.wide` 完整；PC 模式显示常规工具栏。

### G3 验收

- §10 各项在真机上通过（T11、T14、T16、T17）；词库导入能校验、能回滚；剪贴板遵守 §14。
- PC / 远控布局（§10.11，T20）：修饰键状态机与键码映射的单元测试通过；测试输入框收到的 KeyEvent 序列（键码与 meta）正确；手机与宽屏布局截图核对；不学习、不记录。

自检（2026-11-13，Q8 结束时；主机与模拟器 Android 17 x86_64 debug，没有真机）：

| 条目 | 结果 | 证据 |
| --- | --- | --- |
| §10 各项在真机上通过（T11、T14、T16、T17） | NOT_RUN（真机）；主机与模拟器上 PASS，范围见右 | T11：语料 T11-001 至 T11-011、T11-N01 12 行中 11 行（香港 的士 为已知缺口），`RegionalTest`；T14：模拟器 `FieldTypingTest`（工具栏、编辑面板、撤销重做、快捷输入、笔画、Emoji 面板）、`LayoutsTest`（Flick、悬浮、数字行）、`InlineAutofillTest`、`PcKeysTest`，全量插桩 63/63（2026-11-13）；T16：`InflectionTest` 6/6、`kotomo_mozc_test` 17/17、模拟器 `japaneseFormsReplaceTheComposition`；T17：`DictionaryDownloadTest`、`DictionaryKeyboardTest`、`ProtectionTest`（Q6） |
| 词库导入能校验、能回滚 | PASS（主机与模拟器，Q6） | 导入预览与校验、`user.prev.json` 的上一个版本与回滚，见 `doc/en-us/dictionaries.md` 与 platform-notes 的词库各行 |
| 剪贴板遵守 §14 | PASS（主机与模拟器） | CLIP-01 至 CLIP-27；模拟器 `ClipboardAppTest` 2/2（排除的 App 不记录；复制的验证码在快捷输入条上提供，标记为敏感的不提供）；不读取通知（用户 2026-11-13 决定） |
| PC：修饰键状态机与键码映射的单元测试 | PASS（主机） | `PcTest` 10 项 |
| PC：测试输入框收到的 KeyEvent 序列正确 | PASS（模拟器） | `PcKeysTest` 2/2 |
| PC：手机与宽屏布局截图核对 | PASS（模拟器） | 2026-11-11 手机亮/暗、宽屏完整与分体；2026-11-13 简中、繁中、日文与日文字号 2.0（字号 2.0 下发现的溢出已修复） |
| PC：不学习、不记录 | PASS（按构造，没有专门的测试） | PC 模式的每个键经 `PcInput` 直接以 `sendKeyEvent` 发出，不经过任何引擎、不出候选，所以没有可学的东西；剪贴板照常按 §14 的规则（模式不影响） |

§10 中仍未做的（各节"现状"已写）：九宫格的拼音选择栏与词库查询（§10.9）；变形面板只在日文模式、单个片段（§10.1）；候选栏注音、生词本与收藏，中文释义与 JLPT（无许可明确的数据，§10.2）；拆字、常用特殊字符表、自定义双拼方案（§10.4）；英文固定搭配的专门联想、文本选择辅助（§10.8）；香港 的士（§10.3）。

G3 因此还不能判定通过：真机条目 NOT_RUN（用户 2026-11-13：等基本能做完的做完再测）。2026-11-13 补充：中文九宫格与 §10.9 的布局截图已做（见 §10.9 现状），主机与模拟器上 PASS。

## 11. P4 — AI 与个性化（草案 Phase 4）

已提前做的：§11.1–§11.2 的校对与重写。Q9（2026-11-13 起）逐节做其余部分，结果写在各节"现状"。

### 11.1 Gemini Nano（草案 §13.1、§13.3）

- 通过官方支持的 ML Kit GenAI（经 AICore）：校对、拼写修正、语法修正、翻译、文本重写、润色、扩写、缩写、日语敬语转换、语气调整。AI 功能独立于核心输入引擎。
- 语言与接口（用户 2026-11-04 决定；2026-12-06 针对词典词义解释修订为 ADR-017）：英文和日文写作助手直接使用校对与重写的专用 API（输入须少于 256 token，超出时分段处理）；**中文不提供校对与重写**，选中中文文本时不显示这些按钮；写作助手仍不使用自定义提示词。日语词典中的「AI 解释」通过 `genai-prompt`（`1.0.0-beta5`）在 `AiActivity` 中调用 Gemini Nano Prompt API，并严格受 `ai.enabled` 总开关控制。翻译只用 ML Kit 设备端翻译（中日互译经英语中转，质量在 P4 评估）。草案功能与重写风格的对应：润色 → REPHRASE 或 PROFESSIONAL，扩写 → ELABORATE，缩写 → SHORTEN，语气调整 → FRIENDLY 或 PROFESSIONAL，日语敬语转换 → PROFESSIONAL。
- 运行位置：GenAI 只允许位于最前台的应用推理（§3.2），所以用户在键盘上点 AI 后，打开 Kotomo 的前台界面完成推理；回到原输入框后，只有原文与选区都没有变化时才替换，否则把结果复制到剪贴板并说明原因。ML Kit 设备端翻译直接在键盘中运行。S7 的结果可以改变这一设计。
- 沿用 MyApps-AI 的规则（由其 `GenAiChannel.kt` 移植）：模型变体探测、错误映射、R8 保留规则；默认关闭；开关就是闸门（关闭时不调用任何 AI 接口，连状态也不查）；每次请求前重新检查状态；不代替用户下载模型；结果标注生成位置。
- 兼容：设备支持、Android 版本、AICore 状态、模型下载状态、语言限制、输入长度限制、模型版本差异。不支持的设备上隐藏 AI 入口或说明原因，所有输入功能照常可用。

现状（细节在 `doc/en-us/ai.md`）：校对与五种重写风格已实现，默认关闭，在前台的 `AiActivity` 中推理，原文未变才替换、否则复制，可撤销；中文被拒绝。**真机验证（Galaxy Z Fold8，2026-12-06）**：ML Kit 设备端翻译与 Gemini Nano 写作助手（校对、重写）均已测试可用（S7）；不支持 Gemini Nano 的真机降级表现（清单 24.8）尚未在硬件上核对。翻译（Q9，2026-11-13）：工具栏"翻译"在键盘的位置打开面板，ML Kit `translate` 17.0.3 在键盘进程中运行（不在引擎线程），中英日任意方向，先猜语言；缺少的模型只在点按"下载"后从 Google 下载（面板写明来源与大小），原文与译文对照预览，"替换"前核对原文、可撤销；与写作助手共用 `ai.enabled` 闸门与敏感输入框的拒绝；AI 页列出已下载模型可删除。模拟器 `TranslateTest` 3/3（含真实下载与替换、撤销），单元测试 `TranslationTest` 3/3；中日互译十句评估七句可用（`upstream.md`）；中文输出固定为简体。2026-11-09 从安全审查的角度读了这部分代码：没有日志，只有在设置里开启、点了工具栏按钮、又在可见的界面里点了具体操作之后才运行，替换要用户点"替换"且原文未变，并可撤销。读出的一个缺陷当天已修复（AI-01、AI-02）：界面未经"替换"就关闭时，选中的文字从内存中清除，旋转等配置变化不受影响。两点已写进 `ai.md`，不算缺陷：原输入框已变时结果被复制到系统剪贴板，这是一条普通的剪贴，按通常的规则进入剪贴板历史；启动时读取选区，或在没有选区时读取至多 2000 个字符的输入框内容。

### 11.2 AI 操作界面（草案 §13.2）

- 选中文本后可以点击：校对 / 翻译 / 重写 / 润色。
- 结果预览、原文对比、一键替换、复制、撤销、多候选选择、自定义风格；不经确认绝不替换文本。

现状（Q9，2026-11-13）：预览、原文与结果对照（写作助手页与翻译面板都把原文放在结果上方）、替换、复制、撤销、多候选选择（重写给出的多个建议可选）已实现；没有逐字的差异标注。自定义风格不提供：它需要 Prompt API，用户 2026-11-04 决定不用（§11.1）。

### 11.3 在线 AI（可选）

- 默认关闭；只有用户主动开启、并接受写明服务提供方的说明后才使用；从不作为设备端 AI 的后备。密钥只存于本机（Android Keystore 加密），不进入备份与同步。

现状：**v0.1.0 不做（用户决定 2026-11-13）**。没有任何代码、设置键或界面；以后要做时再由用户选定提供方、接口与联网用途。

### 11.4 主题编辑器（草案 §11）

- 内置主题、自定义主题、在线主题、导入导出；浅色与深色、Material You 动态配色、背景图片与透明度、按键颜色、功能键颜色、字体颜色、候选栏颜色、按键按下动画；内置主题可以按城市、地区等命名分类；不同语言可以使用不同主题。
- 可视化编辑与实时预览：普通键盘、中文候选、日语候选、英文键盘、Emoji 面板、横屏布局。主题以 JSON 存储，便于导入和分享。

现状（Q9，2026-11-13）：主题文件第 2 版（名称、十种颜色、背景图片与不透明度、按下高亮）、主题库 `library.json`（保存的主题、每种模式的主题）、内置主题（浅色、深色、Material You，及按城市分组的原创配色：东京之夜、京都、上海、台北、札幌之雪）、主题页的编辑器（实时预览五个标签、取色、背景图片、圆角、按下高亮、保存、导入导出 JSON 含图片且导入先预览）、键盘按模式换主题并显示背景图片。单元测试 `ThemeLibraryTest` 7/7、`ThemeFileTest` 3/3；模拟器 `ThemeKeyboardTest` 3/3（按截图像素核对按键颜色、模式主题、背景图片）与编辑器截图。未做：在线主题（需要托管，§2.5 决定 2，不自建）；预览是示意图，不是真实键盘视图。

### 11.5 Emoji 样式包（草案 §8.3、§8.4）

- 系统 Emoji、Noto Emoji、Twemoji、用户自定义素材包（导入时提示用户须遵守素材授权）；原创"Apple 风格"主题视美术来源而定（§2.5 决定 13），绝不打包未经授权的 Apple Emoji 图像。
- 界面明确区分"键盘中的显示样式"与"目标 App 的最终显示"；Emoji 素材包与键盘配色主题相互独立。

现状（Q9，2026-11-13）：系统、Noto Color Emoji（用户点按下载，下载前说明写明 raw.githubusercontent.com，按锁定的大小与 SHA-256 核对；S8 的条件已读：字体 OFL-1.1、旗帜公有领域）、用户导入的字体（导入前提示须有使用权，校验文件头并能被 Android 加载，至多 40 MB）；Emoji 面板用所选样式绘制，主题页的独立一节写明只改变键盘中的显示、目标 App 用自己的字体。单元测试 `EmojiStyleTest` 3/3，模拟器 `EmojiStyleDeviceTest` 2/2（真实下载、核对、加载；非字体文件被拒），主题页样例截图核对。未做：Twemoji（jdecked 只发布图像，没有字体；键盘按字体绘制，第三方字体需另行审查）；候选栏里的 Emoji 仍用系统字体；原创"Apple 风格"主题（决定 13，无美术来源）。

### 11.6 备份（草案 §15.2）

- 手动备份、定时自动备份、自定义备份文件夹、压缩备份包、增量备份、加密备份、备份版本管理、恢复预览、分模块恢复。

现状（Q9，2026-11-13，`doc/en-us/backup.md`）：手动备份（勾选模块：设置、主题、你的词库、学到的读法、键盘记忆；剪贴板从不包含）、压缩（ZIP）、可选密码加密（与 ADR-012 同一容器）、恢复预览（制作时间与版本、各模块大小、本机数据更新的模块标出且默认不勾选）、分模块恢复、恢复前保存当前数据并可撤销、定时自动备份到用户选择的文件夹（每天或每周，JobScheduler，保留最新 N 份＝版本管理，自动备份不加密并写明）。单元测试 `BackupFormatTest` 4/4、`SettingsRawTest` 1/1；模拟器 `BackupRestoreTest` 1/1（加密备份 → 修改 → 预览标出更新 → 恢复 → 撤销）与页面截图。未做：增量备份（各部分都是小文件，每次完整备份）；文件选择器与文件夹授权没有在模拟器上手动操作。

### 11.7 同步（草案 §15.3）

- WebDAV、用户指定的文件夹；默认关闭；可以只同步词库、主题或设置，剪贴板和历史数据默认不同步。
- 沿用 MyApps-DATA 的不变量，用 Kotlin 重写：UTC 时间戳、保留未知字段、冲突绝不静默自动解决、恢复前先关闭自动同步、锁与重试的语义、只连接用户确认过的服务器。

现状（Q9，2026-11-13，`doc/en-us/backup.md`）：默认关闭；位置为用户选择的文件夹或 HTTPS WebDAV 文件夹（只用 GET/PUT/DELETE，首次连接前确认主机，只连该主机、不跟随重定向，密码以 Keystore 加密只存本机）；默认同步设置、主题、词库，学到的读法与键盘记忆需勾选，剪贴板从不同步；每部分一个文件，按上次同步的本机时间与副本哈希判断发送／接收／冲突，冲突列出两种处理由用户选择；锁五分钟到期，2/4/8 秒重试；恢复前关闭自动同步；每日自动同步（JobScheduler）。单元测试 `SyncFormatTest` 4/4；模拟器 `SyncDeviceTest` 1/1（内存中的位置：发送、接收、冲突不动、选择后发送）。NOT_RUN：真实 WebDAV 服务器与真实同步文件夹（本机没有 WebDAV 服务器，也没有自行搭建）；锁在文件夹与普通 WebDAV 上不是原子的（已写明）。

### G4 验收

- 支持的设备上 AI 功能可用，满足 §14 与 T18；不支持的设备上体验无损。
- 主题编辑与 Emoji 样式包可用；备份、恢复与同步的往返正确（T19）。

G4 自检（Q9，2026-11-13；模拟器 emulator-5556：Android 17，x86_64，16 KB 页，debug；真机全部 NOT_RUN）：

| 条目 | 结果 | 证据 |
| --- | --- | --- |
| 支持的设备上校对与重写（Gemini Nano） | PASS（真机：Galaxy Z Fold8，2026-12-06） | Galaxy Z Fold8 上前台 `AiActivity` 校对与重写均测试可用（S7） |
| 翻译（ML Kit 设备端） | PASS（真机：Galaxy Z Fold8，2026-12-06；模拟器） | Galaxy Z Fold8 实测可用；模拟器 `TranslateTest` 3/3：AI 关闭与无学习输入框拒绝、真实下载模型、预览、替换、撤销；中日互译 10 句 7 句可用 |
| 不支持的设备上体验无损 | PASS（模拟器） | 模拟器没有 Gemini Nano，全套插桩通过；AI 关闭时不创建 ML Kit 客户端 |
| §14 / T18：敏感输入框禁用、先预览后确认、不在按键路径 | PASS（模拟器） | `TranslateTest` 的拒绝用例与"只在替换后改动"；`AiHandoffTest` |
| 在线 AI（§11.3） | 不适用 | v0.1.0 不做（用户决定 2026-11-13） |
| 主题编辑可用 | PASS（模拟器） | `ThemeKeyboardTest` 3/3（截图像素核对颜色、按模式主题、背景图片）、`ThemeLibraryTest` 7/7、编辑器截图 |
| Emoji 样式包可用 | PASS（模拟器） | `EmojiStyleDeviceTest` 2/2（真实下载、哈希、加载；非字体被拒）、`EmojiStyleTest` 3/3、样例截图 |
| 备份与恢复往返（T19） | PASS（模拟器） | `BackupRestoreTest` 1/1（加密备份、预览标出本机更新、恢复、撤销）、`BackupFormatTest` 4/4、`SettingsRawTest` 1/1 |
| 同步往返与冲突（T19） | PASS（模拟器，内存中的位置） | `SyncDeviceTest` 1/1、`SyncFormatTest` 4/4；真实 WebDAV 服务器与同步文件夹 NOT_RUN |
| 恢复前关闭自动同步 | PASS（代码与说明） | `BackupPage` 恢复前调用 `Sync.pauseAuto`；没有单独的插桩用例 |
| 真机延迟、内存、release 构建在真机上 | NOT_RUN | 无真机 |

G4 未判定：其余真机项（延迟、内存、不支持 Gemini Nano 设备的降级表现、真实 WebDAV 服务器与同步）仍为 NOT_RUN（在线 AI 不在 v0.1.0 范围内）。

## 12. P5 — 扩展与优化（草案 Phase 5）→ 1.0

- 中英日语音输入、中文与日语手写（含 Android 14 起由输入法实现的手写笔"在任意输入框书写"，§3.2）、外接物理键盘、更多输入方案与语言、英文滑动输入（开源手势解码器可用之后）。语音输入若使用 ML Kit 的设备端语音识别，很可能同样受前台限制（推断），需先验证。
- 性能优化、主流厂商系统上的兼容性测试、平板与折叠屏的进一步优化、在线词库社区与主题扩展。

现状（Q10，2026-11-13；模拟器 emulator-5556：Android 17，x86_64，16 KB 页，debug；真机全部 NOT_RUN）：

| 项 | 结果 | 证据与说明 |
| --- | --- | --- |
| 外接物理键盘 | 完成，模拟器 PASS | `HardKeys.kt`：字母进入组合、数字键选候选、Esc 丢弃、Shift+空格换模式，组合键、英文/PC 模式与直接输入框放行；只显示候选栏；选九宫格时屏幕键盘隐藏期间用字母方案。`HardKeysTest` 6 项、`HardKeyboardTest` 7/7（T21）。真实蓝牙/USB 键盘 NOT_RUN |
| 中文与日语手写 | 完成，模拟器 PASS | ML Kit 数字墨水识别 19.0.0（ADR-014），模型约 20 MB/语言，只在点按"下载"后下载、可删除；直接输入框不打开。`InkLangTest` 2 项、`HandwritingTest` 2/2（T22）。单笔以外的识别质量未评估 |
| 手写笔"在任意输入框书写" | 完成，模拟器 PASS | Android 14 起 `supportsStylusHandwriting`，复用同一模型，停笔 700 ms 提交；直接输入框拒绝；没有模型时只提示去"手写"工具下载。`StylusTest` 2/2（`input stylus swipe`）。真实手写笔 NOT_RUN |
| 中英日语音输入 | 代码完成；模拟器上识别 NOT_RUN | 只用系统的设备端识别器（`createOnDeviceSpeechRecognizer`，ADR-015），打开时才请求麦克风，模型由系统在点按"下载"后下载；敏感、直接输入框与无痕模式不打开。`VoiceLangTest` 2 项；`VoiceTest` 反例通过，收听一项跳过：此模拟器镜像没有设备端识别器（面板显示不可用）。ML Kit 没有语音识别 API，§12 原文的前台限制推断不适用。需要用户决定：是否允许把可能联网的识别器或开源模型（Vosk、whisper.cpp、sherpa-onnx，50–500 MB）作为选项 |
| 更多输入方案与语言 | 未做，需要用户决定 | 候选：注音、仓颉、五笔（librime 方案，各自的码表许可证要逐一核实）、韩文（需要新引擎或方案）。Q8 同时在改 `core/rime/` 与布局（九宫格），本轮不并行改动；每一项都要用户先选方案与数据来源 |
| 英文滑动输入 | 未做，需要用户决定 | FUTO Swipe 的权重用自定义的 FUTO Model Weights License 1.0（要求标注"powered by FUTO Swipe"、商标限制、提出专利主张即终止、不可再许可，与 GPL-3.0 的兼容性不明，只有英文 QWERTY）；HeliBoard 的 NLnet 手势库尚未发布。没有许可明确可用的开源解码器，按 §12 原文"开源手势解码器可用之后"保留 |
| 性能优化 | 模拟器测量完成；真机 NOT_RUN | `LatencyTest` 4/4（T15）：按键 → 候选 p95 中文 114、日文 81、混合 96、英文 105 ms，冷启动 737 ms，PSS 155–214 MB，release APK arm64 84.5 MB / x86_64 85.4 MB（模拟器，不代表真机延迟；`platform-notes.md`）。§13.4 的 50 ms 目标只能在真机判定；Q10 没有改按键路径 |
| 平板与折叠屏的进一步优化 | 模拟器截图核对 | `wm size`/`wm density` 下 2560×1600、1600×2560、2208×1840：字母键分成两半，底行占满宽度（g、v 两边都有，与设计一致）；没有发现需要改的问题。真实铰链、内外屏切换 NOT_RUN |
| 主流厂商系统上的兼容性测试 | 未做（BLOCKED） | 没有厂商设备（三星 One UI 之外也没有小米、华为、OPPO 等），只能由用户或测试设备提供 |
| 在线词库社区与主题扩展 | 未做（BLOCKED） | 需要托管服务、账号与审核规则（公开仓库与 CI 已于 2026-11-14 重建，托管服务、账号与审核规则仍未决定）；词库已能直接从数据源下载（ADR-011），主题能导入导出文件 |

### G5 验收

- §18 的最终完成清单全部满足。

## 13. 测试资产与结果矩阵（草案 §19）

### 13.1 测试编号

| ID | 测试 | 验证重点 | 阶段 | 已有的测试 |
| --- | --- | --- | --- | --- |
| T01 | 中文单语语料 | 全拼、整句、同音词、简拼 | P1 | `tests/conversion/` 13 行；rime 主机检查（T01-S2） |
| T02 | 英文单语语料 | 预测、纠错、大小写 | P1 | `tests/conversion/` 10 行；英文主机测试 13 项（S4） |
| T03 | 日文单语语料 | 罗马字、整句、文节 | P1 | `tests/conversion/` 11 行；Mozc 主机测试 7 项 |
| T04 | 混合词级语料 | §2.3 的示例、原语言优先、`ai` | P1 | `tests/conversion/` 15 行（应用路线全部通过，2026-11-11；T04-002 已由用户暂时删除，见 §13.2）；模拟器 `MixedTypingTest` NOT_RUN |
| T05 | 拼音 → 日文 | §5.9 的样本与反例 | P2 | 词库层面：`tests/lexicon/samples.tsv`（S5） |
| T06 | 英文 → 日文 | 外来语、语义词、音译的排序 | P2 | 同上 |
| T07 | 整句混合 | §13.2 | P2 | `tests/conversion/` 5 行：应用路线 5/5（经 `Core`，2026-11-11），协调层路线 5/5（`baseline-mixed.tsv`）；模拟器 `MixedTypingTest` 10/10 |
| T08 | 模糊音与纠错 | 声母、韵母、罗马字变体、长音与促音、误触、连续输入中的拼写错误 | P2 | 中文模糊音：`tests/conversion/` 32 行（含 `+fuzzy:` 的行）、`FuzzyTest`、`FuzzyRimeTest` 3 项、模拟器 `FuzzySettingsTest` 2 项；罗马字变体与纠错无；2026-11-12：混合模式下的模糊音 2 行、日语等价写法 14 行，按键纠错在 `session_test`（T08-key-correction） |
| T09 | 局部修改 | 锁定、重算、撤销、恢复原始输入 | P2 | `session_test` 的 T09-*（锁定、围绕锁定重算、保留字母、恢复输入、部分提交、撤销及反例）；模拟器 `MixedTypingTest` 两项（2026-11-12） |
| T10 | 排序与学习 | 原语言优先、词频、词库优先级、Emoji、歧义、语言偏好、衰减、跨引擎校准与句内接续 | P2 | `session_test` 的 T10-*、`MixedLearningTest`、`SequenceReplayTest`、模拟器 `MixedTypingTest` 与 `Q11RegressionTest`（Q11 已完成，见 §9.11）；Q12 的三引擎分数透传、跨语言分层、校准排序与留出集评测见 §9.12（`T10-Q01` 至 `T10-Q08`，`NOT_RUN`） |
| T11 | 简繁与地区用词 | 网络/網路、软件/軟體 等 | P1、P3 | rime 主机检查 |
| T12 | 隐私 | 敏感输入框、无学习标记、无痕模式、日志不含输入内容、敏感剪贴 | P1 | rime 主机检查（T12-S2）、剪贴板单元测试；应用侧的敏感输入框判定没有测试 |
| T13 | 输入框适配 | §8.7 的各类输入框；智能标点（T13-punct，§10.8） | P1、P3 | `FieldsTest`；`PunctuationTest` 5 项，模拟器 `FieldTypingTest.smartPunctuationPairsAndUnpairs` |
| T14 | 交互与适配 | 竖屏、横屏、分离式、单手、平板、折叠与展开切换、半折叠、分屏、输入框切换、长按、剪贴板、主题、Emoji 包、备份与恢复 | P1–P4 | `PostureTest`、`LayoutTest`；rime 主机检查中的候选详情；模拟器 `wm size` 平板与展开折叠屏截图（Q10，2026-11-13） |
| T15 | 性能 | 快速连续打字、长句、多词库、低端设备内存、冷启动、候选刷新、频繁切换 App、后台恢复、长时间稳定 | P0–P5 | 诊断页的延迟探针（S1 的数字）；模拟器 `LatencyTest` 4/4（Q10，2026-11-13，模拟器，不代表真机延迟；数字见 platform-notes） |
| T16 | 日语变形与敬语 | 每个活用型 | P3 | 无 |
| T17 | 词库导入 | 校验、冲突、回滚、LLM 词库低优先级 | P3 | rime 主机检查（T17-rime）；应用侧无 |
| T18 | AI | 前台限制、不支持的设备、预览与确认、敏感输入框禁用 | P4 | `GenAiTest`（2 项） |
| T19 | 备份与同步 | 往返、冲突、恢复前关闭自动同步 | P4 | 无 |
| T20 | PC / 远控布局 | 修饰键 latch/lock/按住、各页键到 KeyEvent（键码 + meta）、组合键的按下/抬起序列、主机系统的名称与组合键、宽屏完整/分体 | P3 | `PcTest` 10 项；模拟器 `PcKeysTest` 2 项 |
| T21 | 外接物理键盘 | 字母进入组合、数字键选候选、组合中的空格/回车/退格/Esc、Shift+空格换模式、组合键与英文/PC 模式/直接输入框放行、只显示候选栏、选九宫格时仍用字母方案 | P5 | `HardKeysTest` 6 项；模拟器 `HardKeyboardTest` 7/7（Q10，2026-11-13） |
| T22 | 手写 | 按模式与字形选模型、模型只在点按"下载"后下载、识别并提交、直接输入的输入框不打开；手写笔在任意输入框书写 | P5 | `InkLangTest` 2 项；模拟器 `HandwritingTest` 2/2、`StylusTest` 2/2（Q10，2026-11-13） |
| T23 | 语音输入 | 只用设备端识别器、按模式与字形选语言、打开时才请求麦克风、模型只在点按"下载"后由系统下载、敏感/直接输入框与无痕模式不打开 | P5 | `VoiceLangTest` 2 项；模拟器 `VoiceTest` 1 通过、1 跳过（无设备端识别；识别 NOT_RUN，Q10，2026-11-13） |

### 13.2 整句与跨语言验收用例（草案 §19.1）

转换允许合法的备选候选，不要求每个场景只有唯一输出；名次要求如下：

| 用例 | 模式 | 输入 | 期望 | 名次 |
| --- | --- | --- | --- | --- |
| T01-001 | 中文 | `nihao` | 你好 | 首选 |
| T01-002 | 中文 | `jin tian tian qi hen hao` | 今天天气很好 | 首选 |
| T03-001 | 日文 | `watashiwanihonjin` | 私は日本人 | 首选 |
| T05-001 | 混合 | `mianjie` | 面接 | 前 3 |
| T05-002 | 混合 | `chidai` | 池袋（读音いけぶくろ） | 前 3 |
| T05-003 | 混合 | `dongjing` | 東京（在中文"东京"之后） | 前 3 |
| T06-001 | 混合 | `computer` | コンピューター | 前 3 |
| T06-002 | 混合 | `coffee` | コーヒー | 前 3 |
| T07-001 | 混合 | `chidai ni kai ni ikou` | 池袋に買いに行こう | 首个整句候选 |
| T07-002 | 混合 | `chidai nikainiikou` | 池袋に買いに行こう | 前 3（草案写作 `chida`，为笔误） |
| T07-003 | 混合 | `chidainikainiikou` | 池袋に買いに行こう | 前 3 |
| T07-004 | 混合 | `zailiucard` | 在留カード | 前 3 |
| T07-005 | 混合 | `chocolateokainiikou` | チョコレートを買いに行こう | 前 3 |

§2.3 示例中的 `diannao` → コンピューター（语料 T04-002）已于 2026-11-11 由用户决定暂时删除：没有"中文词 → 同义日文词"的可靠数据来源（§5 的现状记有释义桥的测量），有数据来源后恢复。每个用例都配有反例，例如 `nihao` 在混合模式中不以日文结果为首选，`coffee` 不以拼音拆分为首选。T03-001 已于 2026-11-12 修复（Q7 的 E 项）：日文模式把协调层带助词规则的最佳罗马字整句排在首位（`Candidates.japaneseCross`），因为 Mozc 的普通会话把 `wa` 读成 わ；`japanese.cross.*` 三个转换开关全部关闭时日文模式不询问协调层，这条规则也就不生效。

### 13.3 语料格式

- 位置 `tests/conversion/`（2026-11-10 建立；运行方法见 `development.md`）。一个用例一行（TSV）：`id`、`mode`（可带 `+fuzzy:<规则,…>` 或 `+fuzzy:all` 后缀：该行在按这些模糊音规则部署的 librime 上运行；用户 2026-11-11 追认）、`context`（光标前文本，可为空）、`input`、`expected`（多个可接受结果用 `|` 分隔）、`rank`（`1`、`3`、`5`）、`notes`；以 `!` 开头的期望表示"不得出现在前 N 名"。
- 主机端与真机端使用同一份语料；运行器输出每一行的名次，并与上一次运行比较，按行报告回退。
- 每个修复的转换错误加一行；每项能力都有正例和反例；不为单条用例调引擎，改动前后都跑整份语料。
- Q11 规划（§9.11）。保留现有 TSV，`context` 原样保留尾部空格。混合行在 JVM 走 `Core.context`，C++ 路径改走 `Session`，每行显式设置或清空前文与个人历史。在旁边增加以用例 ID 关联的事件序列，记录合成时间差、模式、输入、选择、提交成败、撤销、换框和重启。每组从独立状态开始，按候选身份重放，分别断言首批、细化后和应用组装后的名次，原基线继续独立比较。真机使用同一套合成用例，禁止采集真实输入。

### 13.4 性能目标与测量（草案 §17.1）

| 指标 | 目标 | 测量 |
| --- | --- | --- |
| 按键响应 | 没有可感知的延迟：按键预览在下一帧绘制 | 真机帧时间与 trace |
| 首批候选 | 中端参考设备上 p95 ≤ 50 ms | 自定义 trace 区段（按键 → 候选绘制） |
| 混合候选 | 异步并行生成，不阻塞首批候选 | 同上 |
| 整句转换 | 增量解析，避免重复计算 | 长句用例的第二阶段耗时 |
| Emoji 联想 | 本地索引与缓存 | 首批候选耗时中的占比 |
| 词库更新 | 后台执行 | 更新期间的按键延迟 |
| AI 推理 | 不阻塞键盘 | 推理期间的按键延迟 |
| 离线输入 | 完整可用 | 飞行模式下运行全部单语与混合语料 |

此外持续记录：输入法冷启动到首帧、空闲与打字时的内存（PSS，至少在一台 Android 17 设备上测量）、每个 ABI 的 APK 体积、librime 部署时间、Mozc 数据加载时间。除首批候选外的数值目标在基线之后以 ADR 设定，不预先编造。

已有的基线只有 S1（§7）：首批候选 p95 120–130 ms，高于目标。含 Mozc 的体积与内存、部署时间都还没有数字。

参考设备：一台中端设备、一台低端设备（≤ 4 GB 内存）、一台支持 Gemini Nano 的设备、一台折叠屏、一台平板。目前唯一的测试机是用户的 Galaxy Z Fold（Android 17），它是旗舰，不能代表中端与低端；其他设备的来源未定。模拟器只用于功能验证，而开发机上没有模拟器。

### 13.5 验证方法

- 主机端：各引擎桥接的主机测试与全部转换语料，在每次改动 `core/`、`lexicon/`、`third_party/` 或 `patches/` 时运行（有 CI 时在 CI 上）。
- 应用逻辑：JVM 单元测试（`./gradlew check`）。
- 真机端（目标）：插桩测试向测试 App 输入；Macrobenchmark 测延迟；30 分钟连续输入脚本、100 次键盘显示与隐藏、频繁切换 App 检查稳定性与内存增长。
- 真机端（现在可行的，§2.5 决定 8）：诊断页的自检与延迟探针，加上 `tests/device/` 的检查清单，由用户按屏幕所见逐条回报；需要计时或日志的结论另记，绝不代填。
- 截图用于界面验证，不能代替行为断言；模拟器结果不作为延迟、内存与 AI 的证据。

### 13.6 每次验收报告模板

```text
Build / commit:
Upstreams (librime / Mozc / OpenCC / LatinIME commits), lexicon versions:
Device / Android version / RAM / build type:
Test ID / corpus revision:
Command:
Expected result:
Actual result:
Status: PASS | FAIL | BLOCKED | NOT_RUN
Evidence:
Known limitations:
Next blocking issue:
```

## 14. 隐私与安全（草案 §17.2）

- 默认不上传输入内容，不上传用户词库；没有分析与广告 SDK；崩溃信息中不含输入内容。
- 敏感输入：密码类输入（`TYPE_TEXT_VARIATION_PASSWORD`、`TYPE_TEXT_VARIATION_VISIBLE_PASSWORD`、`TYPE_TEXT_VARIATION_WEB_PASSWORD`、`TYPE_NUMBER_VARIATION_PASSWORD`）、带 `IME_FLAG_NO_PERSONALIZED_LEARNING` 的输入框（平台只把它当作请求，Kotomo 当作硬约束）、标记为敏感的剪贴内容与无痕模式下，不学习、不记录历史、不记录剪贴板、不调用 AI、不显示个性化预测；librime 与 Mozc 自身的学习同样关闭（做法见 `doc/en-us/upstream.md`）。
- 本地数据（用户词库、学习记录、剪贴板）加密存储，密钥在 Android Keystore 中；用户可以清除全部学习数据。
  现状（2026-11-13）：混合模式的学习文件按用户决定做成可选加密（默认关闭，`privacy.learned_encrypted`，Keystore 密钥，ADR-013），并可导出为明文 JSON、从导出文件导入（合并，不替换更新的学习）；用户词库是默认关闭的密码保护（ADR-012）；剪贴板历史始终加密。
- 日志不记录输入内容、候选、剪贴板与提示词，只记录长度与耗时；release 构建去掉调试日志。
- 网络：Kotomo 自己的代码在 P1–P2 不联网（本计划补充）；应用清单里的联网权限来自 ML Kit（§2.5 决定 10）。第一个由 Kotomo 发起联网的功能（在线词库或模型下载）加入时由用户确认，并写入隐私政策。在线 AI 与同步必须显式开启；在线词库验证完整性与来源。
- 除 ML Kit 外不引入会联网或收集数据的 SDK；ML Kit 的数据处理条款在 S8 核实并写入隐私政策。
- 备份可加密；同步默认不包含剪贴板与历史数据。现状（2026-11-13）：备份从不包含剪贴板；设了密码时加密，自动备份不加密（页面写明）。
- 不读取通知：从通知读取验证码按用户 2026-11-13 的决定不做（§2.5 决定 14），不申请通知使用权。

**敏感能力（给实现者，也给审查者）。** Kotomo 是用户自己安装、在系统设置里启用并选中的键盘；启用任何第三方输入法时，系统都会先警告它能看到输入的全部内容。下面这些能力在技术上与恶意软件做的事重合（看到键入的文字、保存剪贴板、读取通知里的验证码），区别只在于：用户知情并能关掉、数据不离开设备、界面上看得见。这些区别是需求本身，不是措辞。实现其中任何一项时，能力与它的约束在同一个提交里完成，并带上约束的反例测试；没有约束的能力不写，也不为了"先跑通"而暂时去掉约束。任何一项都不得增加隐藏自身、规避系统提示或权限、或把数据发往设备之外的做法。

| 能力 | 为什么需要 | 用户怎样同意与看到 | 数据去向 | 约束 | 现状 |
| --- | --- | --- | --- | --- | --- |
| 接收按键与组合中的文字 | 输入法的本职 | 用户在系统设置中启用并选择 Kotomo | 只交给本机的引擎；日志只记长度与耗时 | 密码类输入框不经过任何引擎 | 已实现 |
| 学习词频与造词 | 个性化候选 | 无痕模式；可逐条忘记；清除全部学习数据；混合模式学到的读法在设置里逐条列出，可降权、屏蔽、删除（2026-11-12，§9.9） | 本机的用户词典；混合模式的 `files/keyboard/learned.json` | 敏感输入框、无学习标记、无痕模式与首次解锁前不学习，也不使用已学到的内容 | 已实现（"清除全部"见 §8.8；混合模式的读法学习见 §9.9；自动造词未做） |
| 剪贴板历史 | 重复粘贴 | 设置开关（现为默认开启）、保留天数、按 App 关闭；面板与设置中的历史页列出每一条，可搜索、编辑、删除、批量删除、清空 | 本机的加密文件，密钥在 Android Keystore；7 天过期，至多 200 条 | 标记为敏感的剪贴、敏感输入框、无痕模式、被排除的应用与首次解锁前不记录；同步默认不包含它 | 已实现 |
| 识别已复制文本中的验证码，显示快捷输入条 | 一键填入刚复制的验证码 | 设置开关；卡片显示在键盘上方，点了才输入 | 随剪贴板历史的规则；卡片 60 秒后消失 | 同上 | 已实现 |
| 内联自动填充建议（§10.10） | 在候选栏显示密码管理器等的建议 | 系统的自动填充服务由用户选择；设置开关（默认开） | 建议的内容由系统在 Kotomo 的窗口里绘制，Kotomo 读不到；点击直接由系统填入 | 首次解锁前不请求；Kotomo 不记录、不学习这些建议 | 已实现（2026-11-11），模拟器验证 |
| 首次解锁前可用（Direct Boot） | 锁屏与紧急输入需要键盘 | 系统行为 | 不读写任何个人数据，只用只读的内置数据 | 这一状态下没有学习、剪贴板、AI | 已实现 |
| 写作助手（AI） | 校对与重写用户选中的文字 | 默认关闭；用户点了才运行；结果先预览，确认才替换，可撤销 | 设备端的 Gemini Nano | 敏感输入框中禁用；不代替用户下载模型 | 已实现，未在真机验证 |
| 联网（词库与模型下载、同步、在线 AI） | 用户要的下载与同步 | 每一项单独开启，首次使用前写明对方是谁 | 只连接用户确认过的地址；键入的内容不随下载或同步离开设备，剪贴板与历史数据默认不同步，在线 AI 只发送用户选中并提交的那段文字 | 应用自己的清单不声明权限，合并清单里有 ML Kit 带入的联网权限（§2.5 决定 10）；加入第一项前由用户确认（§2.5 决定 10） | 词库下载已实现（2026-11-11，用户已同意；第一次下载前的说明写明主机；只用 HTTPS；不上传任何内容；ADR-011）；翻译模型下载已实现（2026-11-13：ML Kit 从 Google 下载，每次下载前面板写明来源与大小，点按"下载"才开始）；Emoji 样式包下载已实现（2026-11-13，说明写明 raw.githubusercontent.com，锁定 SHA-256）；同步已实现（2026-11-13，默认关闭，WebDAV 首次连接前确认主机、只用 HTTPS，未在真实服务器上验证）；在线 AI v0.1.0 不做（用户决定 2026-11-13，§11.3） |

把其中一项单独交给 Agent 时，任务说明里带上这张表里对应的那一行。只写"记录剪贴板"而不写同意方式与数据去向，读起来就是恶意软件的需求，被拦下是合理的。

## 15. 许可证、致谢与第三方清单（草案 §21、§8.4）

### 15.1 许可证策略

- Kotomo 为 GPL-3.0。与之兼容、可以组合的上游许可证包括：BSD-3-Clause（librime、Mozc）、Apache-2.0（OpenCC、AOSP LatinIME）、LGPL-2.1-or-later（fcitx5-android）、LGPL-3.0（rime-luna-pinyin 等）、GPL-3.0（Trime、HeliBoard、rime-ice）、Unicode License v3（Unihan、CLDR）、CC BY 4.0，以及单向兼容 GPLv3 的 CC BY-SA 4.0（JMdict、CC-CEDICT 等）。打包 GPL-3.0-only 的数据（如 rime-ice）会使整个发行版实际上只能以 GPL-3.0 发布。
- 不采用：许可证不明或不允许再分发的代码与数据（包括无许可声明的抓取词库）、仅限 GPL-2.0 或 CC BY-SA 3.0 的数据、未经授权的 Apple Emoji 图像、商业输入法的词库与素材。用户可以导入自己提供的词库文件，但应用不分发来源不明的词库。
- 每个随应用分发的组件都在 `doc/en-us/third-party.md`（版本、来源、许可证、修改、义务）、`THIRD_PARTY_NOTICES.md` 和应用内的许可证页面中各有一条；生成的词库保留其来源数据的许可证与署名。
- JMdict 等 EDRDG 数据：在"关于与致谢"中、从菜单进入的独立来源页上署名，并链接其许可与文档（只在启动页提及不够）；随 Kotomo 每次发版更新到最新版本（用户 2026-11-13 决定，满足 EDRDG 的更新规则）。

### 15.2 设计参考与致谢（草案 §21.1–§21.3）

- **特别致谢：玛嗒玛嗒输入法（Madamada）及其开发者。** 它为中文用户学习和输入日语所做的设计，是 Kotomo 日语输入部分的重要参考，特别包括：中文拼音直接输入日语汉字、英文直接输入日语片假名、中文拼音、英文与日语罗马字混合连打、整句连续输入与转换、候选词读音标注、日语动词变形、敬语切换、分类日语词库、自动生词本、城市主题与个性化键盘。Kotomo 明确说明这些功能设计受 Madamada 启发；借鉴交互理念不代表可以使用其代码、词库、图像和其他受保护的资源。官方名称：玛嗒玛嗒（繁体 瑪嗒瑪嗒，日文 マダマダ，英文 Madamada），官网 <https://madamada.catchingnow.com/>；目前是 iOS/iPadOS 应用（也兼容 Mac 与 visionOS），没有 Android 版本，也没有开源（2026-11-04 核实）。
- 其他参考输入法：[Gboard](https://play.google.com/store/apps/details?id=com.google.android.inputmethod.latin)（键盘布局、触控操作、候选栏、多语言、Emoji、滑动输入、输入框适配）；[微软拼音](https://support.microsoft.com/windows/microsoft-simplified-chinese-ime-9b962a3b-2fa4-4f37-811c-b1886320dd72)（模糊音、长句转换、词频学习、双拼、U/V 模式、拼音纠错）；[搜狗输入法](https://shurufa.sogou.com/)（智能联想、长句输入、按键纠错、词库管理、用户造词、候选操作、键盘皮肤）；[Microsoft SwiftKey](https://www.microsoft.com/swiftkey)（个性化预测、英文纠错、多语言预测、智能空格、剪贴板、输入手势）；[Google 日本語入力](https://www.google.co.jp/ime/) / [Mozc](https://github.com/google/mozc)（罗马字转换、假名汉字转换、日语长句输入、文节转换、日语词典与预测）。
- 开源项目：实际使用时按许可证致谢并保留版权声明，重点为 Rime/librime、Mozc、Fcitx5 for Android、OpenCC、HeliBoard / AOSP LatinIME、Noto Emoji、Twemoji，以及实际使用的其他词库与工具。Telegram 只作为 Emoji 独立渲染架构的参考，不据此推定 Apple Emoji 素材可以使用。
- 措辞：不得暗示参考项目或其开发者对 Kotomo 进行了官方认可、合作或授权。只参考交互设计的项目使用设计致谢；实际使用的代码与素材另行提供许可证与版权声明。

### 15.3 致谢的落地（草案 §21.4）

1. README 中的 Acknowledgements 章节。
2. 应用设置中的"关于与致谢"页面。
3. 开源许可证页面。
4. 第三方依赖及其版权信息。
5. 第三方词库的来源说明。
6. Emoji 素材的来源与授权说明。
7. 参考输入法的官方网站或项目链接。

## 16. 风险、决策与停止条件

| 风险 | 优先级 | 现状与缩小风险的行动 | 触发后的处理 |
| --- | --- | --- | --- |
| 跨语言整句与 Mozc、librime 的衔接 | 最高 | 固定片段转换已在主机上证明可行（S3）；剩下的是协调层在设备上如何调用三个引擎（§2.5 决定 1）与助词处理（§5.4） | 按 §5.4 的退路实现并写 ADR；不降低 §13.2 的要求，只调整手段 |
| 混合模式的语言歧义（`change`、`hang`、`kai` 等） | 最高 | 语料中大量歧义用例；频率校准；切换代价 | 收紧"积极"档；默认档更保守 |
| 首批候选达不到 50 ms | 高 | S1 实测：按键 → 候选绘制 p95 为 120–130 ms（Galaxy Z Fold，release），**尚未达标**；该数字从按下计时、含手指停留时间，2026-11-11 起改为从按键生效计时，真机新数字待测；两阶段候选与增量解析还没有实现 | 缩小第一阶段的内容，绝不阻塞主线程；差距与原因写入 platform-notes |
| APK 体积与内存（librime + Mozc + LatinIME + 词库；Android 17 按设备内存限制应用内存） | 高 | 进程内存 61–80 MB（S1，不含 Mozc）；含 Mozc 的体积与内存未测 | 拆分可下载的数据包；ADR |
| Mozc 的 Android 库只能在 x86_64 Linux 或 macOS 上构建，原 CI 与产物已删除 | 已解决 | 2026-11-10 起在 x86_64 Linux 开发机上构建，产物与原 CI 逐字节一致 | — |
| ML Kit GenAI 在输入法中被前台限制拒绝（已有开发者报告） | 高 | 默认在 Kotomo 的前台界面中推理（已实现，未在真机验证）；S7 复核 | 前台界面也不可行时，AI 只在设置应用中提供；不以在线 AI 代替 |
| 词库与数据的许可证不清 | 高 | S8 | 不采用；寻找替代或自建 |
| 测试机没有 adb（CI 2026-11-14 已重建） | 中 | 主机测试、模拟器与诊断页自检承担验证；真机结论只来自用户按清单回报 | 无法取得证据的关卡保持 NOT_RUN，不代填 |
| 日中释义、JLPT 分类、车站名等数据缺口 | 中 | S8 列出缺口 | 功能延后或由用户导入 |
| 跨语言词库的错误映射（同形异义、日本国字） | 中 | 样本复核与反例（S5：34/34，反例 0/8） | 降权或移除；用户可以屏蔽 |
| 厂商系统上的输入法兼容问题 | 中 | P5 兼容性测试 | 兼容模式 |
| Android 剪贴板的限制与自动清除 | 中 | 已用自有加密历史 | 在界面中说明 |
| 没有成熟的开源滑动输入解码器 | 低 | 关注 §3.1 的开源项目 | 后置到 P5 |

### 必须停止该依赖链的情形

- 为让语料通过而对单条用例硬编码，或以其他用例的回退为代价。
- 首批候选需要在主线程上做阻塞工作才能达标。
- 某功能需要在敏感输入框中学习、记录或调用 AI 才能实现。
- 需要引入许可证不明的代码或数据才能继续。
- 缺少真机证据却准备宣布关卡通过。

停止的是受影响的依赖链，不是整个项目。继续可以独立完成的工作，并写出最小的阻塞报告。

## 17. 构建与命令

现有命令以 `doc/en-us/development.md` 为准（文档检查、Gradle、词库与 Emoji 生成器、各引擎的主机测试、上游脚本）。下面只列**计划要求、但还不存在或已经失效**的接口；名称可以按仓库风格调整，文档、脚本与 CI 必须一致。

| 接口 | 现状 | 归属 |
| --- | --- | --- |
| 转换语料运行器（主机）：读 `tests/conversion/`，输出每行的名次，并与上一次运行比较 | 已有（2026-11-10）：`tests/conversion/run.sh`（`development.md`） | — |
| 一条命令跑完全部主机测试 | 不存在：`core/CMakeLists.txt` 只含 rime 与 english，只有 rime 注册了 ctest；Mozc 走 Bazel，英文走 `run-host.sh` | Q2 |
| 取得 Mozc 的 Android 库 | 已解决（2026-11-10）：`scripts/build-mozc.sh --abi arm64-v8a --abi x86_64` 在 x86_64 Linux 上构建并放进 `build/mozc-prebuilt/`；CI 上由 `build.yml` 调用的 `mozc.yml` 在同一次运行里构建（按 Mozc 提交与胶水层文件的哈希缓存，2026-11-14），不再依赖 `fetch-mozc.sh`；`fetch-mozc.sh` 只在 `build-lock.json` 记下新 CI 的一次运行后才能用 | — |
| `./gradlew connectedCheck`（插桩测试）与 Macrobenchmark | 没有 `androidTest`；测试机没有 adb | 待定（§2.5 决定 8） |
| CI 中运行主机测试 | 工作流已补上（2026-11-14，`development.md`）：`build.yml` 的 `host` 作业运行 rime ctest、英文主机测试与整套转换语料（含协调层 ctest，对照两份基线，0 回退才通过），`data` 作业运行 `CheckSamples`，插桩测试是只在手动触发时运行的 `instrumented` 作业；2026-11-14 在公开仓库上第一次运行，这些作业全部通过（`platform-notes.md`） | — |
| 上游补丁目录 `patches/<upstream>/` | 不存在，目前也不需要：对上游的调整全部在 Kotomo 自己的构建文件里（自写的 CMake 目标清单、`stage-data.cmake`、`*.custom.yaml`、Bazel 的 `--nocheck_visibility`）。第一份真正的补丁出现时再建目录 | — |

脚本要求：

- 显式检查每个外部程序的返回码，失败时以非零状态退出；路径以参数传递，不拼接不受控的 shell 字符串。
- 清理只针对已确认的构建目录，绝不用宽泛的通配符递归删除仓库或用户数据。
- 下载固定版本并校验哈希；依赖已经就绪时支持离线构建；不在系统范围安装任何东西。

## 18. 提交粒度与最终交付清单

- 一个提交一项能力，附上对应的测试结果；允许为修复和实验拆成更小的提交。不在同一个提交中混入上游移动、整体重构与新行为。
- 新的工作在从 `main` 开的分支上进行，每个提交都通过验证后才合回；不把无法编译或没有运行过的状态留在远端的分支上当作"进度"。
- 文档（`doc/` 两种语言、`functions/INDEX.md`、需要时的 `PRIVACY_POLICY.md`）与代码在同一个提交中更新；本计划的 §0 在每次暂停或完成一个队列项时更新。

### 最终完成清单（草案 §22）

每一项在模拟器上按 §13 验证之后即可勾选（用户 2026-11-11 决定，原要求是真机）；延迟、内存与设备端 AI 仍不能由模拟器证明，涉及它们的项注明"真机待测"。目前没有任何一项达到这一标准（§0.1）。

- [ ] 中文、英文、日语均可正常离线输入。
- [ ] 提供中文、英文、日文、混合四种输入模式。
- [ ] 混合模式可自动识别三语言输入。
- [ ] 能够识别连续输入串中的不同语言片段。
- [ ] 能够进行完整的整句混合转换。
- [ ] 支持中文拼音直接输入日语汉字。
- [ ] 支持英文直接输入日语片假名及常见汉字词。
- [ ] 支持跨语言转换独立开关。
- [ ] 支持中日模糊音。
- [ ] 支持智能纠错和候选词频学习。
- [ ] 支持局部修改和重新转换。
- [ ] 支持日语动词变形和敬语转换。
- [ ] 支持简繁及地区词汇转换。
- [ ] 支持多种词库来源及自定义词库。
- [ ] 支持 Emoji 语义联想。
- [ ] 支持 Emoji 显示主题。
- [ ] 支持 Gboard 风格键盘交互。
- [ ] 支持竖屏、横屏及分离式布局。
- [ ] 支持平板、折叠屏与单手模式（用户 2026-11-04 加入）。
- [ ] 支持 PC / 远控布局：在远程桌面、终端类 App 中发送 PC 键与组合键（用户 2026-11-11 加入）。
- [ ] 支持高度自定义的键盘主题。
- [ ] 支持持久化剪贴板。
- [ ] 支持智能输入框适配。
- [ ] 支持 Gemini Nano AI 增强。
- [ ] 支持本地备份、恢复及可选同步。
- [ ] 不支持 AI 的设备仍可完整使用核心输入功能。
- [ ] 所有实际使用的第三方代码和素材均完成许可证检查。
- [ ] 项目 README 和 App 中包含完整的参考项目致谢。

只完成部分关卡时，按层级交付可用成果和阻塞报告，不勾选整项。

自检（Q10，2026-11-13；模拟器 emulator-5556：Android 17，x86_64，16 KB 页，debug；主机测试；没有真机）。只把 PASS 的项视为可勾选；勾选与 G5 的判定由用户决定，这里不勾选：

| 条目 | 结果 | 证据 |
| --- | --- | --- |
| 中文、英文、日语均可正常离线输入 | PASS（模拟器） | 飞行模式下 `FieldTypingTest`、`MixedTypingTest`、`HardKeyboardTest` 共 47/47（中文、英文、日文、混合）；语料在主机上运行，不联网；延迟真机待测 |
| 四种输入模式 | PASS（模拟器） | `FieldTypingTest`、`MixedTypingTest`；模式的顺序、隐藏与按 App 固定（§8.2） |
| 混合模式自动识别三语言 | PASS（主机与模拟器） | 语料走应用路线 139/139（G2 自检）；`MixedTypingTest` 12/12 |
| 识别连续输入串中的不同语言片段 | PASS（主机与模拟器） | 同上；片段面板（§9.5） |
| 完整的整句混合转换 | PASS（主机与模拟器）；延迟真机待测 | §13.2 用例全部达到名次（G2 自检）；第二阶段不阻塞输入 |
| 中文拼音直接输入日语汉字 | PASS（主机） | §13.2 的拼音转日语用例（G2 自检） |
| 英文直接输入日语片假名及常见汉字词 | PASS（主机） | §13.2 的英文转日语用例（G2 自检） |
| 跨语言转换独立开关 | 部分 | 每个有数据的开关都有正反例；`pinyin_to_katakana` 没有数据来源（G2 自检） |
| 中日模糊音 | PASS（主机与模拟器） | 中文 11 条规则：语料 T08 32/32、`FuzzySettingsTest` 3/3；日语罗马字变体见 §13.1 的 T08 |
| 智能纠错和候选词频学习 | 部分 | 按键纠错、前文语言与读法学习 PASS（Q7 的 D 项）；英文与罗马字的拼写纠错、自动造词未做（§9.7–§9.9 现状） |
| 局部修改和重新转换 | PASS（主机与模拟器） | `session_test` T09-*；`onePieceChangesAndTheRestStays`（G2 自检） |
| 日语动词变形和敬语转换 | PASS（主机与模拟器），范围有限 | T16：`InflectionTest` 6/6、`japaneseFormsReplaceTheComposition`；只在日文模式、单个片段（§10.1） |
| 简繁及地区词汇转换 | 部分 | T11 12 行中 11 行，香港 的士 是已知缺口（G3 自检） |
| 多种词库来源及自定义词库 | PASS（主机与模拟器） | 13 个可下载词库在设备上转换（Q6，ADR-011）；导入校验与回滚（G3 自检） |
| Emoji 语义联想 | PASS（模拟器），范围有限 | 英文、拼音、罗马字键的联想（§10.6 现状）；独立权重、收藏、组合与颜文字未做 |
| Emoji 显示主题 | PASS（模拟器） | `EmojiStyleDeviceTest` 2/2（G4 自检） |
| Gboard 风格键盘交互 | 部分 | 布局、手势、候选栏、工具栏、单手与悬浮 PASS（T14，G3 自检）；滑动输入未做（§12） |
| 竖屏、横屏及分离式布局 | PASS（模拟器） | `PostureTest`、`LayoutTest`；宽屏分体截图（§12 现状） |
| 平板、折叠屏与单手模式 | PASS（模拟器）；真机待测 | `wm size` 三种尺寸截图（§12 现状）、`PostureTest`；真实铰链 NOT_RUN |
| PC / 远控布局 | PASS（主机与模拟器） | `PcTest` 10 项、`PcKeysTest` 2/2（G3 自检） |
| 高度自定义的键盘主题 | PASS（模拟器） | `ThemeKeyboardTest` 3/3、`ThemeLibraryTest` 7/7（G4 自检） |
| 持久化剪贴板 | PASS（主机与模拟器） | CLIP-01 至 CLIP-27、`ClipboardAppTest` 2/2（G3 自检） |
| 智能输入框适配 | PASS（主机与模拟器） | `FieldsTest`、`FieldTypingTest`、`InlineAutofillTest` |
| Gemini Nano AI 增强 | PASS（真机：Galaxy Z Fold8，2026-12-06） | Galaxy Z Fold8 上写作助手（Gemini Nano 校对与重写）与翻译（ML Kit 设备端）均已测试可用（S7）；模拟器另有 `TranslateTest` 3/3（G4 自检） |
| 本地备份、恢复及可选同步 | PASS（模拟器） | `BackupRestoreTest`、`SyncDeviceTest`（G4 自检）；真实 WebDAV 服务器 NOT_RUN |
| 不支持 AI 的设备仍可完整使用核心输入功能 | PASS（模拟器） | 模拟器没有 Gemini Nano，全量插桩通过（Q10 最后一次 81 项，0 失败） |
| 第三方代码和素材的许可证检查 | 部分 | `third-party.md` 的来源审查（S8）有"未读"项；Q10 新增的 ML Kit 数字墨水在其中，语音不引入第三方代码 |
| README 和 App 中的参考项目致谢 | PASS | `README.md` 的 Acknowledgements；App 的"关于 → 设计致谢"页（`About.kt`） |

G5 因此不能判定通过：真机项（延迟、内存、语音识别、手写笔与外接键盘的真实硬件）NOT_RUN，五项"部分"。

## 附录 A：草案章节对应

来源是用户的《Android 中英日三语言智能输入法 完整项目开发计划草案》Draft 2.0。本计划保留草案的全部需求；标注"（本计划补充）"的条目不在草案中。

| 草案 | 本计划 |
| --- | --- |
| 一 项目概述 | 文首、§1、§2.1 |
| 二 输入模式 | §2.3、§8.2–§8.3 |
| 三 整句级智能混合输入 | §5、§9.1–§9.5、§13.2 |
| 四 中文输入系统 | §8.2、§8.4、§9.6、§10.3–§10.4 |
| 五 日语输入系统 | §8.2、§9.3–§9.4、§9.6、§9.10、§10.1–§10.2 |
| 六 统一候选与智能纠错 | §4.4、§9.7–§9.9 |
| 七 词库系统 | §10.5 |
| 八 Emoji 系统 | §8.6、§10.6、§11.5、§15 |
| 九 键盘布局与交互 | §8.1、§8.10、§10.9–§10.10 |
| 十 智能输入框适配 | §8.7、§10.10 |
| 十一 键盘主题系统 | §8.6、§11.4 |
| 十二 持久化剪贴板 | §10.7 |
| 十三 Gemini Nano AI 功能 | §11.1–§11.3 |
| 十四 其他输入效率优化 | §10.8、§12 |
| 十五 数据管理与同步 | §11.6–§11.7、§14 |
| 十六 技术架构 | §4 |
| 十七 性能与隐私 | §13.4、§14 |
| 十八 开发阶段 | §6–§12 |
| 十九 测试与验收 | §13 |
| 二十 LLM 词库生成提示词 | §10.5、附录 B |
| 二十一 参考输入法与致谢 | §15 |
| 二十二 项目最终验收标准 | §18 |
| 二十三 开发 Agent 执行要求 | §1、`AGENTS.md` |

## 附录 B：LLM 词库生成提示词（草案 §20）

提示词的正文不放在本计划里，而在 `lexicon/llm-dictionary-prompt.txt`（73 行，草案 §20 的原文）。应用内提供这段可复制的提示词，帮助用户用 LLM 制作词库；应用内的文本在构建时取自这个文件，不另存副本。§10.5 定下导入格式之后，字段名以导入格式为准，并同步更新这个文件。导入时仍必须校验，不直接信任模型生成的内容。
