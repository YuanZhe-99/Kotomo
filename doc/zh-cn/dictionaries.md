# 词库系统

Kotomo 将内置核心词库、用户自定义词库、经严格校验的文件导入词表、设备端按需下载转换的开源词库包，以及分层二进制日语参考词典栈有机结合。实现位于 `app/src/main/java/com/yuanzhe/kotomo/dictionary/`、`ime/JapaneseDict.kt`、`settings/DictionariesPage.kt` 与 `core/rime/data/luna_pinyin_simp.custom.yaml`。

## 来源与优先级分层

| 层级 / 来源 | 内容说明 | `librime` 运行时表 | `librime` 质量权重 | 用户开关 |
|---|---|---|---|---|
| 内置核心词库 | `luna_pinyin`（构建期经 `tool/BuildRimeDict.java` 合并 `rime-ice` `8105`/`base`/`ext` 中 `weight ≥ 100` 的现代常用词）、Mozc `mozc.data` 与 AOSP LatinIME `main_en_us.dict` | 方案自带棱镜与主表 | 基准词库 | 始终启用 |
| 手动添加（`manual`） | 用户在**设置 › 词库**中逐条录入的词条 | `custom_phrase.txt` | `1`（最高用户优先级） | **个人词库** |
| 在线下载（`download`） | 从上游开源仓库经 HTTPS 下载并在本机转换的词库包 | `kotomo_packs.txt`（中小型词包）或 `kotomo_packs_bin.table.bin`（大型编译词包） | `0`（`kotomo_packs.txt`）、`1`（经 `script_translator` 加载的编译包） | **下载的词库**总开关 + 各词包独立开关 |
| 文件导入（`import`） | 用户从本地 TSV、CSV、JSON 或 Rime 文件导入的词条 | `kotomo_low.txt` | `−1`（低优先级隔离层） | **个人词库** |
| AI 模型生成（`generated`） | 导入时勾选**由 AI 模型生成**的词表文件 | `kotomo_low.txt`（权重上限封顶 `20`） | `−1`（最低权重上限） | **个人词库** |

未受信任词源在结构上严格隔离：无论外部文件自身声明何种来源，导入词表与大模型生成词表绝不会写入高优先级 `custom_phrase.txt`。`librime` 纯文本运行时表的每行格式为 `词面<TAB>无空格拼音<TAB>权重`。目前中文词条同时作用于中文模式与混合模式；自定义日文与英文词条已完整校验并存入 `user.json` 以保证格式前向兼容，待后续接入 Mozc 与 LatinIME 运行时用户词表。

## 词条结构与读音校验

每条 `Entry` 包含 `language`（`zh`、`ja`、`en`）、`text`、`reading`、`weight`（`0..100`）、`source` 以及原样保留的任意扩展字段（如标签、备注），按 `(language, text, reading)` 唯一标识：

- **词面文本**：去除首尾空白并做 NFC 归一化；为空、超过 64 个字符，或含控制字符、换行符、`U+FFFD` 替换字符时一律拒绝。
- **中文读音**：小写无声调拼音（自动剥离声调符号与声调数字，将 `ü` 与 `u:` 统一写为 `v`，空格与撇号作为音节边界）。每段必须能合法切分为 `luna_pinyin` 支持的标准音节（取最少音节切分：`xian` 为单音节，`xi'an` 为双音节），且纯汉字词条必须满足一字一音节；规范化存储为空格分隔格式（如 `ni hao`）。
- **日文读音**：仅允许假名；片假名统一折算为平假名，保留长音符号 `ー`。
- **英文词条**：读音字段为空。

## 导入格式与预览校验

| 格式 | 结构规范 |
|---|---|
| TSV | 每行一条词条；可选表头指定列名（`language`、`text` 或 `word`、`reading`、`weight` 及保留的扩展列）；无表头时固定按 `language, text, reading, weight` 解析 |
| CSV | 遵循 RFC 4180（支持双引号包裹逗号、转义双引号 `""` 与跨行字段），列定义同 TSV |
| JSON | 顶层对象含可选 `format_version`（`1`，更高版本拒绝读取）与 `entries` 数组，字段与内置大模型造词提示词（`lexicon/llm-dictionary-prompt.txt`）完全一致 |
| Rime `*.dict.yaml` | YAML 文档结束标记 `...` 之后的制表符分隔行：`词面<TAB>空格分隔拼音[<TAB>权重]`（`zh`） |

- **严格编码与预览门禁**：文件按严格 UTF-8 解码（自动剥离 BOM；含非法字节、`U+FFFD` 或体积超过 `16 MB` 时整文件拒绝）。不合法行单独计数并展示前 5 条出错行号；文件内重复行自动跳过；与现有 `user.json` 冲突的词条默认保留既有词条（除非用户在预览页选择用导入文件覆盖）。
- **权重归一化**：缺失权重默认记 `50`；若文件最大权重超过 `100`，先按最大权重的对数比例缩放到 `0..100`；勾选**由 AI 模型生成**（JSON 默认开启，其余格式默认关闭）时权重上限强制封顶为 `20`。在用户确认导入预览前不会向磁盘写入任何数据。

## 导出格式

支持导出为 TSV、CSV、JSON 及 Rime `.dict.yaml`（仅导出中文词条）。导出文件一律不写入内部信任来源 `source` 字段，因此导出后再重新导入的文件仍按普通外部导入词表校验。

## 磁盘文件布局

所有词库文件均存放在应用凭据保护存储目录内，由进程内单一互斥锁保护，在 `Dispatchers.IO` 上通过临时文件加原子重命名更新：

| 路径 | 内容说明 |
|---|---|
| `files/dictionaries/user.json` | 当前个人词库（含 `format_version: 1`、`updated_utc_ms`、`entries`；遇到更高格式版本时界面自动进入只读保护模式，绝不覆盖） |
| `files/dictionaries/user.prev.json` | 最近一次修改前的完整副本，点击**恢复上一版本**即可原子对调回滚 |
| `files/dictionaries/user.kenc`、`user.prev.kenc` | 开启密码保护后替代明文 `.json` 的加密词库文件 |
| `files/dictionaries/state.json` | 总开关与分词包开关（`custom_enabled`、`downloads_enabled`、`packs`）、下载告知确认版本号 `online_accepted` 及可选的 `protection` 密钥派生参数 |
| `files/dictionaries/packs/<id>/` | 已安装词库包目录（归一化 `entries.tsv`、无空格 `table.txt`、带空格 `dict.txt`、`pack.json`）及回滚副本 `<id>.prev/` |
| `files/rime/user/custom_phrase.txt`、`kotomo_packs.txt`、`kotomo_packs_bin.dict.yaml`、`kotomo_low.txt` | 生成的 `librime` 运行时词表；`:deploy` 后台进程将 `kotomo_packs_bin.dict.yaml` 编译为 `build/kotomo_packs_bin.table.bin` |

## 密码保护

可选密码保护（[decisions.md](decisions.md#adr-012-个人词库的可选密码保护机制)，默认关闭）使用用户设定密码派生的密钥加密 `user.kenc`、`user.prev.kenc` 及导出的加密文件 `kotomo-dictionary.<format>.kenc`（`PBKDF2-HMAC-SHA256` 600,000 次迭代 + 随机 16 字节盐 → 256 位 `AES-256-GCM` 密钥，每次写入生成全新 12 字节 IV 并将头部作为关联认证数据 AAD）。Kotomo 绝不落盘存储密码或派生密钥，遗忘密码后无法找回。

```text
offset  size  content
0       4     magic "KDIC"
4       1     container version (1)
5       4     PBKDF2 iteration count (big-endian)
9       1     salt length (16), followed by 16-byte salt
26      1     kind byte length, followed by UTF-8 kind ("user", "check", or export format)
…       12    AES-GCM IV
…       n     AES-256-GCM ciphertext + 128-bit authentication tag (AAD = all bytes preceding IV)
```

输入法进程重启后，个人词库页面默认处于**已锁定**状态（不展示也不允许编辑词条，直至输入密码**解锁**），但上一次解锁生成的 `librime` 运行时纯文本词表仍保留在应用私有目录内，保证日常打字不受频繁进程回收打断；若点击**立即锁定**，则会当场清空 `custom_phrase.txt` 与 `kotomo_low.txt`，直至下次解锁。

## 可下载开源词库包

Kotomo 不自建词库托管服务器（[ADR-011](decisions.md#adr-011-词库直接取自上游发布源并在设备端转换)）：**设置 › 词库 › 获取词库**直接经 HTTPS 从上游作者发布地址获取原始发布包，在设备后台以单遍流式扫描完成校验与转换（`DictionaryDownloads`）。

### 当前提供的词库包

| 词包 ID | 上游来源 | 完整性校验方式 | 运行时加载形态 |
|---|---|---|---|
| `zh-ice-base`、`zh-ice-ext` | `iDvel/rime-ice` 最新发行版 `cn_dicts.zip`（`base.dict.yaml`、`ext.dict.yaml`） | GitHub Release 发布的 SHA-256 摘要与字节大小 | 由 `:deploy` 进程编译为 `kotomo_packs_bin.table.bin` |
| `zh-web-slang` | `felixonmars/fcitx5-pinyin-zhwiki` 最新发行版 `web-slang-<date>.dict.yaml` | GitHub Release 发布的 SHA-256 摘要与字节大小 | 纯文本表 `kotomo_packs.txt` |
| `zh-thuocl-it`、`-animal`、`-finance`、`-car`、`-idioms`、`-places`、`-food`、`-law`、`-people`、`-medical`、`-poetry` | `thunlp/THUOCL`（`THUOCL_<domain>.txt`）+ `rime-ice` `8105.dict.yaml` 单字读音表 | HTTPS 传输保护（`raw.githubusercontent.com` 不发布文件摘要） | 纯文本表 `kotomo_packs.txt`（主读音频率未达次读音 `10` 倍以上的多音字词自动丢弃，绝不强赋错音） |
| `en-ice-tech` | `iDvel/rime-ice` 最新发行版 `en_dicts.zip`（`en_ext.dict.yaml`） | GitHub Release 发布的 SHA-256 摘要与字节大小 | 已按词包格式保存（待英文运行时用户词表接入） |

### 上游数据源评估结论

针对各候选开源词库在手机端流式转换与内存占用的评估结论：

| 数据源 | 上游形态与体积 | 是否发布校验和 | 手机端转换与加载表现 | 是否提供下载 |
|---|---|---|---|---|
| `rime-ice` `base`、`ext` | `cn_dicts.zip`（约 14.7 MB） | GitHub SHA-256 | 可在常规 Android 堆内存预算内流式转换，并由 `:deploy` 编译为 `kotomo_packs_bin.table.bin` 实现毫秒级方案加载 | 是（`zh-ice-base`、`zh-ice-ext`） |
| `rime-ice` `en_ext`、`8105` | `en_dicts.zip`（约 0.2 MB）、`8105.dict.yaml`（约 0.1 MB） | `en_dicts.zip` 有 SHA-256；`8105` 仅 HTTPS | 亚秒级即时完成 | 是（`en-ice-tech`；`8105` 用于推导 THUOCL 拼音） |
| `fcitx5-pinyin-zhwiki` `web-slang` / `zhwiki` | `web-slang`（约 9 KB）/ `zhwiki`（约 58 MB，170 万行） | GitHub SHA-256 | `web-slang` 瞬间完成；完整 `zhwiki` 超出移动端转换与常驻开销预算 | `web-slang` 是；`zhwiki` 否 |
| `THUOCL`（11 个专业领域） | `0.1`–`1 MB` 纯文本词频表 | 仅 HTTPS | 最大的 4.3 万词地名包转换耗时不足 5 秒 | 是 |
| `rime-frost` | `44`–`88 MB` 整包归档 | 归档带 SHA-256 | 词表范围与 `rime-ice` 高度重合 | 否 |
| `SudachiDict`、`mozcdic-ut`、`neologd`、`SCOWLv2` | S3 压缩包 / `.bz2` / `.xz` / Python+SQLite 源码包 | 无 | 需额外解压编解码器或桌面构建工具，且有待日/英运行时用户词表接入 | 否 |

### 下载安全与校验边界

- **强制 HTTPS 与体积硬上限**：拒绝一切 `http://` 明文地址及降级重定向。单文件下载上限 64 MB、归档解压上限 256 MB（边流式读取边累计字节数，不盲信响应头）；GitHub Release 资产必须同时精确匹配公开字节长度与 `sha256:` 摘要。
- **首次下载告知与原子替换**：首次联网前弹窗列出将访问的 GitHub 域名（`api.github.com`、`github.com`、`release-assets.githubusercontent.com`、`raw.githubusercontent.com`）并声明绝不发送任何输入文本。下载中途取消或出错会自动清理缓存并完整保留已安装的旧版词包；更新成功时旧版自动移入 `<id>.prev/`，并在 `pack.json` 中持久化许可证与署名信息。

## 键盘实时联动

输入法服务与设置界面在同一进程内共享单例 `DictionaryStore`。每次词库变更后，`DictionaryStore` 会将已启用的非编译词包 `table.txt` 合并写入 `kotomo_packs.txt`，为已启用的编译词包生成或清理 `kotomo_packs_bin.dict.yaml`，递增词库代号并刷新 `librime` 当前会话，同时在需要重编二进制包时触发 `KotomoService.syncRimeBuild` 交由 `:deploy` 后台进程编译。敏感输入框使用的 `luna_pinyin_simp_private` 方案同样可读取上述词表，但绝不向用户词典写入新记录。

## 测试覆盖

自动化测试覆盖 `FormatsTest`（读音、编码、四类导入导出格式、对数权重缩放与冲突预览）、`DictionaryStoreTest`（版本控制、回滚、开关与 `pack.json`）、`ProtectionTest`（`KDIC` 加密格式、错误密码、篡改检测与锁定生命周期）、`SourcesTest`（各上游格式转换器）、`DownloadsTest`（本地自签 TLS 服务器模拟摘要核验、重定向拦截、截断与取消）、主机 `librime` 信任分层测试（`DictionaryRimeTest` 及 `KOTOMO_PACKS=1` 全量 `DictionaryPacksTest`）、模拟器端到端测试（`DictionaryKeyboardTest`、`DictionaryDownloadTest`）以及日语参考词典测试集（`JapaneseDictTest`、`JpRefDictTest`、`JapaneseResolverTest`、`PitchAccentTest`、`VocabStoreTest`、`GrammarPatternsTest`）。

## 内置日语词典与分层参考词典包

Kotomo 在 APK 中随附未压缩只读二进制日语词典 `assets/jp_dict.kdic`（构建期由 `lexicon/BuildJpDict.java` 从 GPL-3.0 词典种子 `lexicon/jp-dict-seed.json` 编译生成），运行时由 `ime/JapaneseDict.kt` 直接只读内存映射：

```text
offset  size  content (big-endian)
0       4     magic "KJPD"
4       4     format version (1)
8       16    entryCount, indexCount, indexOffset (32), keysOffset
24      8     postingsOffset, recordsOffset
index[] 12*N  sorted unsigned UTF-8 key slots (keyRelOffset, keyByteLen, count, postingStartIndex)
```

每条解码记录包含词条原型、词性、自他动词标记、带 NHK 声调核（pitch nucleus）的多假名读音，以及按读音关联的中英双语释义。

在此基础上，**设置 › 词库**（`dictionary/JpRefDict.kt`）支持在 `files/dictionaries/jp_ref/` 下叠加任意多层只读 `"KJPD"` `.kdic` 参考词典：
- **开源词典下载（`JpRefSources`）**：直接从 `scriptin/jmdict-simplified` GitHub Releases 下载经 SHA-256 摘要校验的 **JMdict 常用词**与 **JMdict 完整版**（`CC BY-SA 4.0`），通过流式 JSON 解析器（`StreamJsonReader`）与磁盘缓冲写入器（`KdicWriter`）在本机编译为 `.kdic`。
- **本地词典导入（`JpRefCompiler`）**：支持导入 **Yomitan / Yomichan** `.zip` 词典包（兼容 `index.json` 第 1–3 版、`term_bank_*.json` 纯文本及 v3 `structured-content` 结构化释义，以及 `term_meta_bank_*.json` 音调高低层）、`jmdict-simplified` JSON 压缩包或预编译 `.kdic` 文件（强制执行 128 MB 压缩包 / 512 MB 解压 / 2,048 个条目文件上限与 Zip-Slip 路径穿越拦截）。
- **多层叠加查询（`JapaneseDictStack`）**：已启用的参考词典层按用户自定义顺序叠加在内置 `assets/jp_dict.kdic` 之上（完全脱离打字按键路径），自动跨层合并音调声调核数据，并在长按查词时默认保持输入词原型（支持一键切换查看**原型 / 当前变形**）。

## 当前已知缺口

- `user.json` 中的自定义词条与 `en-ice-tech` 目前仅接入中文（`librime`）及混合模式中文查词；自定义日文与英文词条待接入 Mozc 与 LatinIME 运行时用户词表。
- 取自 `raw.githubusercontent.com` 的原始文本源（`THUOCL` 与 `rime-ice` `8105.dict.yaml`）上游未发布独立校验摘要，依靠强制 HTTPS 传输与逐行模式校验保证安全。
- 开启密码保护且已解锁期间（以及进程重启后点击**立即锁定**之前），供 `librime` 读取的纯文本运行时表（`custom_phrase.txt`、`kotomo_low.txt`）仍以明文存在于应用私有保护存储内，以避免每次系统回收输入法进程后要求重新输入密码。
