# Kotomo 文档

Kotomo 是面向 **Android** 的本地优先中英日三语输入法，由 Kotlin 输入法服务、自定义 Canvas 键盘界面与 Jetpack Compose 设置应用，配合基于 [librime](https://github.com/rime/librime)、[Mozc](https://github.com/google/mozc)、AOSP LatinIME 原生建议核心及 [OpenCC](https://github.com/BYVoid/OpenCC) 的 C++ 混合输入协调层构建而成。

`doc/en-us/` 为英文源文档，`doc/zh-cn/` 为结构完整对应的简体中文文档。

## 使用指南与开发参考

| 文档 | 面向读者 | 内容概览 |
|---|---|---|
| [user-guide.md](user-guide.md) | 一般用户 | 下载安装、输入模式切换、混合模式整句输入、片段编辑、日语词典与活用变形、各语言工具、键盘布局、词库、剪贴板、设备端 AI 与备份同步 |
| [dictionaries.md](dictionaries.md) | 用户与开发者 | 词库优先级分层、词条与读音校验、TSV/CSV/JSON/Rime 导入导出、密码加密保护、在线词库包下载与分层 `.kdic` 日语参考词典 |
| [clipboard.md](clipboard.md) | 用户与开发者 | 文本与图片剪贴板记录规则、Keystore 硬件密钥加密（`KCLP` / `KCLI`）、内容自动分类、验证码提取与等高快捷粘贴条 |
| [ai.md](ai.md) | 用户与开发者 | 可选设备端 AI 隐私规则、前台 `AiActivity` 内存交接、Gemini Nano 校对/改写与日语词义解析、ML Kit 离线翻译 |
| [backup.md](backup.md) | 用户与开发者 | `.kbak` 备份归档格式、可选密码封装、恢复预览与 Keystore 加密撤销快照（`KUND`）、自动文件夹备份与文件夹 / HTTPS WebDAV 同步 |
| [settings-format.md](settings-format.md) | 开发者 | Preferences DataStore 键值与默认值、主题与主题库 JSON 结构、Emoji 样式文件、键盘记忆、生词本、已学习读法（`KLRN`）与直接启动 |
| [engine-contract.md](engine-contract.md) | 开发者 | 引擎 ↔ 应用二进制契约（第 13 版）、请求命令、语言证据、候选快照、过期更新顺序、Stage-1 取消与引擎 C 函数表 |
| [lexicon-format.md](lexicon-format.md) | 开发者 | 跨语言词库 `cross.klx`（`KOLX` v2）与静态搭配索引 `collocations.kcol`（`KCOL` v1）的构建流程、二进制布局、校验与内存映射读取 |
| [decisions.md](decisions.md) | 开发者 | 架构决策记录（ADR-001 至 ADR-017）：引擎选型、动态库符号隔离、UI 框架分工、预编译方案、权限边界与存储加密 |
| [platform-notes.md](platform-notes.md) | 用户与开发者 | 支持的 Android 设备形态与系统版本、系统能力集成细节、构建主机工具链要求、测试验证覆盖范围与当前已知限制 |
| [upstream.md](upstream.md) | 开发者 | `librime`、Mozc、OpenCC、LatinIME、Android 输入法框架、ML Kit 与各词表数据源的已核实契约及集成细节 |
| [third-party.md](third-party.md) | 用户与开发者 | 内置与按需下载的第三方开源代码、词典数据集、字体、许可证义务、来源合规审查与交互设计致谢 |
| [development.md](development.md) | 开发者 | Linux、macOS 与 Windows（WSL2）构建环境要求、原生库与词库编译命令、转换语料评估、模拟器配置、发布签名与 CI 工作流 |
| [translation-guide.md](translation-guide.md) | 贡献者 | `doc/en-us/` 与 `doc/zh-cn/` 的镜像结构规范、写作风格与中英术语对照表 |
| [version-history.md](version-history.md) | 用户与开发者 | 历次版本发布说明及锁定的上游版本记录 |
| [functions/INDEX.md](functions/INDEX.md) | 开发者 | 按包与模块组织的职责速查表及核心入口类型、函数索引 |

## 当前锁定的上游版本

Kotomo 跟随各上游引擎、Android 工具链与数据源的最新稳定版本，并通过 `build-lock.json` 与 `gradle/libs.versions.toml` 锁定提交号和校验哈希。

| 组件 | 版本 | 权威定义位置 |
|---|---|---|
| librime | 1.19.0 | `build-lock.json`、`third_party/librime` |
| Mozc | 3.35.6354 | `build-lock.json`、`third_party/mozc` |
| OpenCC | ver.1.4.2 | `build-lock.json`、`third_party/opencc` |
| 英文引擎（HeliBoard 维护的 AOSP LatinIME 核心） | HeliBoard v4.2 | `build-lock.json`、`third_party/heliboard` |
| Boost（头文件） / LevelDB / marisa-trie / yaml-cpp | 1.93.0 / 1.23 / v0.3.1 / 0.9.0 | `build-lock.json` |
| Android SDK（`compileSdk` / `targetSdk` / `minSdk`） | API 37.2 / 37 / 26 | `app/build.gradle.kts`、`build-lock.json` |
| Gradle / Android Gradle Plugin / Kotlin / NDK | 9.9.4 / 9.5.3 / 2.5.0 / 30.0.16248370 | `gradle/libs.versions.toml`、`build-lock.json` |
| Compose BOM / Activity Compose / DataStore | 2026.12.00 / 1.13.1 / 1.3.0 | `gradle/libs.versions.toml` |
| ML Kit GenAI（校对与改写 / Prompt） | 1.0.0-beta1 / 1.0.0 | `gradle/libs.versions.toml` |
| ML Kit（设备端翻译 / 手写笔迹识别） | 17.0.3 / 19.0.0 | `gradle/libs.versions.toml` |
| JMdict（`jmdict-simplified`） | 3.6.2+20261228215504 | `build-lock.json` |
| CC-CEDICT | 2026-12-28T09:15:13Z | `build-lock.json` |
| 中文和日文维基词典提取数据（Kaikki / Wiktextract） | 2026-10-30 | `build-lock.json`、`lexicon/study.tsv` |
| 词库解压组件（Commons Compress / IO / zstd-jni） | 1.28.0 / 2.22.0 / 1.6.0-3 | `gradle/libs.versions.toml`、`build-lock.json` |
| Unicode / Unihan / CLDR（`cldr-json`） | 18.0.0 / 49.1.0 | `build-lock.json` |
| Noto Color Emoji / Twemoji | v2026-09-24-unicode18_0 / 17.0.3 | `app/src/main/java/com/yuanzhe/kotomo/ime/EmojiStyles.kt`、`third-party.md` |
