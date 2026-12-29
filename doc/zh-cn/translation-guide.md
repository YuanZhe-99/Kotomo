# 翻译指南

## 1. 适用范围

`doc/en-us/` 为权威英文源文档目录，`doc/zh-cn/` 为其完整对应的简体中文镜像目录。任何文档修改必须在同一提交中同步更新两侧。应用界面文案单独存放在 Android 字符串资源目录（`app/src/main/res/values*/strings.xml`，覆盖英文、简体中文、繁体中文与日文）中。

## 2. 结构镜像规范

`doc/` 下的每个语种目录必须拥有完全一致的 Markdown 文件列表、顺序与层级完全相同的标题、行数完全一致的表格，以及逐字节完全一致的围栏代码块（` ``` `）。`java tool/CheckDocs.java` 会在本地门禁与 CI 中自动强制核查结构一致性与全仓相对链接有效性。

## 3. 不翻译的内容

源代码、终端命令、文件路径、DataStore/JSON 配置键名、Kotlin/C++/Java 标识符、二进制魔数（`KOLX`、`KCOL`、`KJPD`、`KDIC`、`KCLP`、`KCLI`、`KLRN`、`KUND`）、版本号、系统接口与标准名称（`JNI`、`NDK`、`InputMethodService`、`EditorInfo`、`InputConnection`、`AICore`、`ML Kit`、`Gemini Nano`、`Unicode`、`CLDR`、`JMdict`、`Unihan`、`Yomitan`、`WebDAV`、`JSON`）以及项目与上游专有名称（`Kotomo`、`librime`、`Rime`、`Mozc`、`OpenCC`、`HeliBoard`、`Gboard`、`SwiftKey`）始终保留原文。拥有公认中文名称的产品在中文正文中使用其通用中文名（`玛嗒玛嗒`、`微软拼音`、`搜狗输入法`）。

## 4. 写作风格

面向一般用户与外部开发者编写清晰、自然、地道的现代中文技术文档，避免生硬的逐词机翻腔。中文正文使用标准全角标点，在中文与行内拉丁字母或数字之间按需保留空格以提升可读性。五种输入模式统一译为**混合**（`Mixed`）、**中文**（`Chinese`）、**日文**（`Japanese`）、**英文**（`English`）与 **PC**（`PC`）。

## 5. 中英术语对照表

| English | 简体中文 |
|---|---|
| user guide | 用户指南 |
| input method (IME) | 输入法（IME） |
| input mode | 输入模式 |
| Mixed mode | 混合模式 |
| PC layout / PC keys | PC 布局 / PC 按键 |
| modifier key (latched, locked, held) | 修饰键（单次锁定、持续锁定、按住） |
| host system (target computer) | 目标主机系统 |
| smart quotes | 智能引号 |
| auto-pairing (brackets) | 括号成对补全 |
| raw input (typed letters) | 原始输入串 |
| composition (uncommitted text) | 组合串（未上屏内容） |
| commit | 上屏（提交） |
| partial prefix commit | 前缀分段上屏 |
| candidate | 候选词 |
| candidate bar | 候选栏 |
| first candidate | 首选词 |
| whole-sentence conversion | 整句转换 |
| segment / piece (of a sentence) | 片段 |
| bunsetsu | 文节 |
| pinned span (`FIXED_VALUE`) | 固定片段（`FIXED_VALUE`） |
| boundary hint | 分词边界提示 |
| particle | 助词 |
| reading | 读音 |
| pitch accent / pitch nucleus | 音调高低 / 声调核 |
| Japanese reference dictionary | 日语参考词典 |
| dictionary family | 词库系列 |
| branch | 分支 |
| download all | 全部下载 |
| definition language | 释义语言 |
| word sense | 义项 |
| vocabulary bookmarks | 生词本 |
| conjugation / politeness register | 活用变形 / 敬体层级 |
| honorific language (keigo) | 敬语 |
| grammar patterns | 语法句型 |
| conversion | 转换 |
| cross-language candidate | 跨语言候选 |
| cross-language lexicon (`cross.klx`) | 跨语言词库（`cross.klx`） |
| static collocation index (`collocations.kcol`) | 静态搭配索引（`collocations.kcol`） |
| candidate lattice | 候选网格（lattice） |
| proposer | 候选提议器 |
| stateful beam decoder | 状态化束搜索解码器 |
| score calibration | 分数校准 |
| finishing (per target language) | 目标语言收尾转换 |
| target language | 目标语言 |
| engine ↔ app contract | 引擎 ↔ 应用契约 |
| facade | 外观类（Facade） |
| C function table | C 函数表 |
| snapshot / generation / stage | 快照 / 代号（generation） / 阶段（stage） |
| refine / cooperative cancellation | 细化（Stage 1） / 协作式取消 |
| fuzzy pinyin / fuzzy-pinyin rule | 模糊音 / 模糊音规则 |
| Japanese fuzzy-kana rule | 日语模糊假名规则 |
| deploy (`:deploy` process) | 部署（`:deploy` 独立进程） |
| prebuilt data | 预编译数据 |
| key-proximity correction | 按键邻近纠错 |
| autocorrect | 自动纠错 |
| next-word prediction | 下一词联想 |
| dictionary / user dictionary / dictionary pack | 词库 / 用户词库 / 词库包 |
| input pack / reference dictionary / automatic updates | 输入词库 / 查词词典 / 自动更新 |
| keyboard preview / key preview / pitch accent | 键盘预览 / 按键预览 / 声调 |
| import preview / rollback | 导入预览 / 回滚 |
| personal learning / learned reading | 个人学习 / 已学习读法 |
| decayed strength (30-day half-life) | 时间衰减强度（30 天半衰期） |
| Keep first / Rank lower / Never offer | 置顶优先 / 降低排序 / 不再提供 |
| preceding context / language bias | 前文上下文 / 语言偏置 |
| language evidence / confirmed reading | 语言证据 / 已确认读法 |
| incognito mode | 无痕模式 |
| Direct Boot (before first unlock) | 直接启动（首次解锁前） |
| schema (Rime) | 方案（schema） |
| double pinyin | 双拼 |
| 9-key / 12-key flick | 九宫格 / 十二键滑行（Flick） |
| romaji / Hepburn romaji | 罗马字 / 平文式罗马字 |
| regional vocabulary | 地区习惯用词 |
| shared `中日` kanji script switching | `中日` 同形汉字字形切换 |
| emoji style pack | Emoji 字体样式包 |
| theme / theme library | 主题 / 主题库 |
| automatic keyboard theme switching | 自动切换键盘主题 |
| toolbar / inline autofill | 工具栏 / 内联自动填充 |
| clipboard history / quick phrase | 剪贴板历史 / 快捷短语 |
| quick-paste strip / verification code | 快捷粘贴条 / 验证码 |
| writing help / on-device AI | 写作助手 / 设备端 AI |
| proofreading / rewriting / word explanation | 校对 / 改写 / 词汇解释 |
| IME insets / plain text / formatted preview | 键盘避让区域 / 纯文本 / 排版预览 |
| physical (hardware) keyboard | 外接实体键盘 |
| handwriting / stylus handwriting | 手写输入 / 手写笔直写 |
| voice typing / on-device speech recognition | 语音输入 / 设备端语音识别 |
| backup / restore / undo snapshot / sync | 备份 / 恢复 / 恢复撤销快照 / 同步 |
| conversion corpus / frozen holdout | 转换语料库 / 冻结留出集（holdout） |
| architecture decision record (ADR) | 架构决策记录（ADR） |

## 6. 审校清单

- `java tool/CheckDocs.java` 检查通过（`docs: ok`），两侧文件列表、各级标题层级、表格行数与代码块完全一致。
- 中文行文自然流畅，术语与对照表保持一致，无生硬直译痕迹。
- `doc/zh-cn/` 内的所有相对链接均准确指向 `doc/zh-cn/` 下的对应中文文档与章节锚点。
