# 编译后的跨语言词库与搭配索引

Kotomo 在 APK 中随附两份不压缩存放、运行时直接只读内存映射（`mmap`）的二进制索引文件：
1. **`cross.klx`**（**`KOLX` 格式第 2 版**，`core/mixed/cross_lexicon.h`）将中文拼音和英文单词映射到日语汉字词、片假名外来语及同义日语词。
2. **`collocations.kcol`**（**`KCOL` 格式第 1 版**，`core/mixed/collocations.h` 与 `ime/Collocations.kt`）：存储静态中、日文相邻词搭配权重，用于前文同音词消歧、混合句内相邻片段接续提权以及高置信度空闲下一词联想。

两份文件均为可复现的构建产物（绝不提交至 Git 仓库），并沿用各自上游源数据的开源许可证（详见 [third-party.md](third-party.md)）。

## 构建流程

```bash
java -Xmx4g lexicon/CrossLexicon.java    # build/lexicon/pinyin-ja.tsv and en-ja.tsv
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
```

`CrossLexicon.java` 自动下载（或复用 `.deps/` 下经 SHA-256 校验的）Mozc `dictionary_oss`、Unihan、CC-CEDICT、OpenCC 日语新字体异体字表与 JMdict（`jmdict-simplified`），生成包含 Mozc 原始词代价、词性分类、常用度分层、派生置信度与句内准入标志的 10 列 TSV 中间表。

对于日语写法不同的中文词，生成器还会交叉核对 `lexicon/study.tsv` 中的中日、日中词条。中文词条的释义必须包含对应的日语词，日语词条则须将该中文词或其异体写法列为一条完整释义。仅在比对时忽略词尾长音符 `ー`，输出沿用日语词头的写法，例如“电脑”（電腦）对应「コンピューター」，“冰箱”对应「冷蔵庫」。中文整词在 CC-CEDICT 中须有唯一读音，至少两个音节，且每字对应一个音节。日语词面与读音的组合必须收录在 Mozc 中。汉字和片假名共用拼音类别 `0` 及现有代价和句内准入标志。键盘输入时无需反查词典。

`kotomo_lexicon_compile` 支持 10 列 v2 表（及 8 列合成测试表），遇到任何格式非法行（列数不符、键/词面/读音为空、UTF-8 字符串超过 255 字节、`cost` 或 `base_cost` 超出 `0..65535`、未知类别或元数据越界）会报出具体文件名与行号并中止；写出 `cross.klx` 后还会用 `CrossLexicon` 内存映射回读自检，确认无误后才返回成功。

`app/build.gradle.kts` 将 `build/lexicon/cross.klx` 以不压缩方式（`noCompress += "klx"`，约 44.1 MiB）打入 APK，使系统可直接从 APK 文件页对齐偏移处映射，无需在手机存储中额外解压副本。设置 `KOTOMO_REQUIRE_LEXICON=1` 时，缺失 `cross.klx` 或 `collocations.kcol` 会直接令构建失败。

## 二进制布局（`cross.klx`）

所有整数字段均为小端序（little-endian），各节紧密排列无填充字节：

| 节（Section） | 内容说明 |
|---|---|
| 文件头（`32` 字节） | 魔数 `"KOLX"`（4 B）；`u32` 版本号（`2`）；`u32` 拼音键数量；`u32` 英文键数量；`u32` 词条总数；`u32` 字符串池字节总长；`u32` 最长键字节数；`u32` 保留字段（`0`） |
| 拼音键目录 | `(pinyin_keys + 1)` 条记录，每条 `8` 字节（`u32` 键在字符串池中的偏移、`u32` 首个词条下标）；第 `i` 个键的词条范围为 `[record[i].first, record[i+1].first)` |
| 英文键目录 | `(english_keys + 1)` 条 `8` 字节记录，结构同上 |
| 词条表（每条 `16` 字节） | `u32` 词面偏移；`u32` 读音偏移；`u16` `cost`；`u16` `base_cost`；`u8` `syllables`；`u8` `class`；`u8` `pos_common`；`u8` `deriv_flags` |
| 字符串池 | 去重存放的前缀长度 UTF-8 字符串（1 字节无符号长度后接对应 UTF-8 字节） |

每张键目录内部按 UTF-8 原始字节字典序升序排列，支持 `O(log K)` 二分查找；同一键下的词条按 `cost` 升序、再按 `surface` 字典序排列。拼音词条整体排在英文词条之前。

| 词条字段 | 含义 |
|---|---|
| `surface` | 目标日语词面（汉字、片假名或混写） |
| `reading` | 平假名读音 |
| `cost` | 综合排序代价（Mozc 词代价加上读音派生或释义惩罚；越小越优先） |
| `base_cost` | 叠加派生惩罚前的纯 Mozc 词典代价（Mozc 未收录词为 `9000`） |
| `syllables` | 拼音键所含的拼音音节数；英文键固定为 `0` |
| `class` | `0` 拼音 → 日语；`1` 英文 → 同义日语词；`2` 英文 → 词典收录的片假名外来语；`3` 英文 → 按音译规则生成的片假名 |
| `pos_common` | 低 4 位：Mozc 词性大类（`CrossPos`：`0` 普通名词、`1` `する` 动名词、`2` 地名、`3` 人名、`4` 其他专有名词、`5` 其他实词、`6` 附属词/词缀/符号）；高 4 位：常用度等级（`0` 极常用 … `3` 生僻/古语） |
| `deriv_flags` | 低 4 位：派生/释义置信度等级（`0` CC-CEDICT 整词匹配或首义项 … `3` 多音字推导/弱匹配/规则音译）；高 4 位：标志位（`0x1` 允许进入无空格长句内部、`0x2` 存在于 Mozc 词典、`0x4` JMdict `common` 常用词、`0x8` 非英语语源外来语） |

`cross.klx` 不保存原始 Mozc `lid`/`rid` 编号；当跨语言词作为固定片段送入 `MozcEngine::PinnedConvert` 时，Mozc 胶水层按 `(reading, surface)` 实时查表补齐精确词性 ID。

## 内存映射读取与边界校验

`CrossLexicon::Map` 直接从 APK 资源偏移处只读映射文件，启动时零解析开销，查词时仅按需触发所访问内存页缺页加载。由于外部文件属于信任边界，打开文件时严格核验 `"KOLX"` 魔数、版本号 `2` 以及各节字节总和与文件总长度的一致性；每次二分查词时逐一核验字符串偏移、切片上下界、类别码与半字节范围。遇到文件损坏或版本不符（含旧版 v1）时安全返回空结果，绝不越界读取。

## 版本演进规则

凡改动记录字节布局、字节序或字段/标志位语义，均须在同一提交中同步递增 `kotomo_lexicon_compile` 与 `CrossLexicon` 的 `kLexiconVersion`。由于文件随 APK 一同构建分发，无需设备端历史迁移。

## 静态搭配索引（`collocations.kcol`）

`tool/BuildCollocations.java` 编译第二份只读二进制资源 `collocations.kcol`（**格式第 1 版**，魔数 `"KCOL"`），用于前文同音词消歧、混合整句内部片段接续加权及高置信度空闲下一词联想：

```bash
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol
```

中文搭配来自 `third_party/rime-essay/essay.txt`，通过 OpenCC `TSCharacters.txt` 同时生成繁体与简体字形。平滑点互信息（PMI）用于过滤过于泛化的搭配。出现次数较多的双字词按对数词频设置权重下限，让能接多种宾语的动词保留常用搭配。每个前缀最多保留 128 个中文单字和 8 个中文多字续词。日文搭配取自 Mozc `dictionary00–09.txt` 中的 3–4 字全汉字复合词，每个前缀独立保留最多 16 个。

| 节（Section） | 内容说明 |
|---|---|
| 文件头（`20` 字节） | 魔数 `"KCOL"`（4 B）；`u16` 版本号（`1`）；`u16` 保留字段（`0`）；`u32` 前缀总数；`u32` 搭配条目总数；`u32` 字符串池字节大小 |
| 前缀目录（每条 `12` 字节） | `u32` 字符串池偏移；`u16` UTF-8 字节长度；`u16` 该前缀下的条目数；`u32` 首个条目下标——按 UTF-8 字节序升序排列，支持 `O(log P)` 二分查找 |
| 搭配条目表（每条 `8` 字节） | `u32` 字符串池偏移；`u16` UTF-8 字节长度；`u8` 量化 PMI 权重（`1..255`）；`u8` 语种（`0` 中文、`1` 日文）——同一前缀下按权重降序排列 |
| 字符串池 | 去重后的原始 UTF-8 字节池，按 `(offset, length)` 切片寻址 |

`core/mixed/collocations.h`（`libkotomo_core.so` 内的页对齐 `mmap` 读取器）与 `ime/Collocations.kt`（应用侧无锁定位 `ByteBuffer` 读取器）均在打开和查询时严格校验文件头、版本号、各节边界与字符串区间，遇到损坏或版本不匹配时安全返回空结果。
