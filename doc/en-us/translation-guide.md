# Translation guide

## 1. Scope

`doc/en-us/` is the authoritative English documentation tree and `doc/zh-cn/` is its complete Simplified Chinese mirror. Every documentation change updates both directories in the same commit. User-interface strings live separately in Android string resources (`app/src/main/res/values*/strings.xml`) across English, Simplified Chinese, Traditional Chinese, and Japanese.

## 2. Structural parity

Every language directory under `doc/` must contain the exact same Markdown files, with identical heading levels in the exact same order, identical table row counts, and byte-identical fenced code blocks. `java tool/CheckDocs.java` enforces structural parity and verifies relative Markdown links automatically in local builds and CI.

## 3. Never translated

Source code, shell commands, file paths, DataStore/JSON configuration keys, Kotlin/C++/Java identifiers, binary magic tags (`KOLX`, `KCOL`, `KJPD`, `KDIC`, `KCLP`, `KCLI`, `KLRN`, `KUND`), version numbers, API and standard names (`JNI`, `NDK`, `InputMethodService`, `EditorInfo`, `InputConnection`, `AICore`, `ML Kit`, `Gemini Nano`, `Unicode`, `CLDR`, `JMdict`, `Unihan`, `Yomitan`, `WebDAV`, `JSON`), and upstream/project names (`Kotomo`, `librime`, `Rime`, `Mozc`, `OpenCC`, `HeliBoard`, `Gboard`, `SwiftKey`) always keep their original spelling. Products with established Chinese names use them naturally in Chinese prose (`玛嗒玛嗒`, `微软拼音`, `搜狗输入法`).

## 4. Style

Write clear, natural, idiomatic prose aimed at general users and external developers rather than stiff word-for-word literal translations. Chinese prose uses standard full-width punctuation, adding spaces around inline Latin identifiers or numbers where it improves readability. The input modes are **Mixed** (`混合`), **Chinese** (`中文`), **Japanese** (`日文`), **English** (`英文`), and **PC** (`PC`).

## 5. Glossary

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
| proofreading / rewriting / word explanation | 校对 / 改写 / 词义解析 |
| IME insets / plain text / formatted preview | 键盘避让区域 / 纯文本 / 排版预览 |
| physical (hardware) keyboard | 外接实体键盘 |
| handwriting / stylus handwriting | 手写输入 / 手写笔直写 |
| voice typing / on-device speech recognition | 语音输入 / 设备端语音识别 |
| backup / restore / undo snapshot / sync | 备份 / 恢复 / 恢复撤销快照 / 同步 |
| conversion corpus / frozen holdout | 转换语料库 / 冻结留出集（holdout） |
| architecture decision record (ADR) | 架构决策记录（ADR） |

## 6. Review checklist

- `java tool/CheckDocs.java` passes (`docs: ok`) with identical file lists, heading levels, table row counts, and fenced code blocks.
- Chinese phrasing reads naturally and uses glossary terms consistently without literal machine-translation artifacts.
- Internal relative links in `doc/zh-cn/` point to the corresponding documents and headings inside `doc/zh-cn/`.
