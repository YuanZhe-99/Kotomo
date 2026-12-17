# 编译后的跨语言词库

跨语言词库把用一种语言键入的内容对应到日文词：拼音对应汉字词，英文词对应外来语与同义词。
`lexicon/CrossLexicon.java` 把它生成为两张文本表；应用从不读取它们。一个主机工具把它们编译成一个只读文件
`cross.klx`，混合输入协调层把它映射进内存、按键查找。这是**格式第 1 版**（`core/mixed/cross_lexicon.h`
中的 `kLexiconVersion`）。

## 构建

```bash
java -Xmx4g lexicon/CrossLexicon.java    # build/lexicon/pinyin-ja.tsv and en-ja.tsv
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/host/mixed --target kotomo_lexicon_compile
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx
```

编译器拒绝含有坏行的表并指出那一行（不足八列，键、表层形式或读音为空，字符串超过 255 字节，代价不在
0–65535 之内，未知的类别），并在报告成功之前把自己的输出重新映射一遍。应用的构建把
`build/lexicon/cross.klx` 不压缩地打包为资产 `cross.klx`；没有这个文件时应用照常构建、但没有跨语言转换，
`KOTOMO_REQUIRE_LEXICON=1` 使它的缺失成为错误。不压缩存放使 APK 增加它的全部大小（2026-11-10 的表为 41.6 MB），用户已于 2026-11-11 为就地映射追认这一点。这个文件是构建产物，从不提交；它沿用所派生数据的许可证
（`third-party.md`）。

## 布局

所有整数为小端。各段依次相接，没有填充。

| 段 | 内容 |
|---|---|
| 头部，32 字节 | `KOLX`；u32 版本；u32 拼音键数；u32 英文键数；u32 条目数；u32 字符串段的大小；u32 最长键的长度；u32 零 |
| 拼音键 | 每个键一条记录，外加一条哨兵：u32 键在字符串段中的偏移，u32 该键第一个条目的序号。一个键的条目止于下一条记录的起点；哨兵记录最后一个键的终点 |
| 英文键 | 同上，用于英文 → 日文表 |
| 条目，每条 12 字节 | u32 表层形式的偏移，u32 读音的偏移，u16 代价，u8 音节数，u8 类别 |
| 字符串 | 每个不同的字符串只存一次：一个长度字节，然后是相应字节数的 UTF-8 |

键在各自的表内按字节排序，所以查找就是在键记录上二分；一个键的条目按代价、再按表层形式排序。拼音表的条目
在前，英文表的条目在后。

| 条目字段 | 含义 |
|---|---|
| 表层形式 | 日文词 |
| 读音 | 它的平假名读音 |
| 代价 | 该条目在 Mozc 中的词代价；越低越常用 |
| 音节数 | 对拼音键，是它的音节数；否则为 0 |
| 类别 | 0 拼音 → 日文；1 英文 → 同义的日文词；2 英文 → 它的片假名外来语；3 英文 → 造出来的片假名拼写 |

文本表中的词性 ID 不在文件里：一个词作为固定片段进入转换时，Mozc 的胶水层按读音与表层形式自己查出它的 ID。

## 读取

协调层把文件只读映射（就地从 APK 中、按资产的偏移），启动时什么都不解析；一次查找只触及它读到的页。这个文件
是一处边界：读取方在打开时检查魔数、版本以及各段大小之和等于文件大小，并在跟随每个偏移、范围与类别时检查
它们。损坏的文件什么都查不到，绝不读到映射之外。读取方拒绝任何其他版本。

## 版本

布局或字段含义的任何改动，都在同一组变更中同时提高编译器与读取方的版本；这个文件随应用重新构建，所以不存在
迁移。

## 静态搭配索引（`collocations.kcol`）

`tool/BuildCollocations.java` 编译第二份只读二进制资产 `collocations.kcol`（**格式第 1 版**，魔数 `"KCOL"`），
用于结合前文的同音词区分、复合词重排与高置信度空闲下一词联想（`PLAN.md` §9.11，`T10-C01`、`T10-C04`、`T10-N01`）：

```bash
java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol
```

中文搭配由 `third_party/rime-essay/essay.txt`（经 OpenCC `TSCharacters.txt` 对齐繁简两种字形）按平滑点互信息（PMI）
计算，避免高频泛用字单凭自身词频占优；日文搭配由 Mozc `dictionary00–09.txt`（`.deps/mozc/`）中的 3–4 字全汉字复合词按词代价推导。
每个前缀按 `（语言，后词字数）` 独立分桶截断，使多字词不会挤占单字搭配、繁体词也不会在共用汉字上挤占日文词条。与 `cross.klx`
一样，该文件在 APK 中不压缩存放（`noCompress += "kcol"`），在设置 `KOTOMO_REQUIRE_LEXICON=1` 时缺失即报错，从不提交，并沿用各输入数据源的许可证（`third-party.md`）。

| 段 | 内容 |
|---|---|
| 头部，20 字节 | `KCOL`；u16 版本（1）；u16 零；u32 前缀数；u32 条目数；u32 字符串池字节大小 |
| 前缀，每条 12 字节 | u32 在字符串池中的偏移；u16 字节长度；u16 条目数；u32 该前缀首条目的序号。按 UTF-8 字节序排列以支持 `O(log P)` 二分查找 |
| 条目，每条 8 字节 | u32 在字符串池中的偏移；u16 字节长度；u8 权重（1–255）；u8 语言（0 中文，1 日文）。同一前缀内按权重降序排列 |
| 字符串池 | 去重后的原始 UTF-8 字节，按 `(偏移, 长度)` 引用 |

C++ 协调层的 `core/mixed/collocations.h`（按页对齐偏移 `mmap` 映射）与应用侧的 `ime/Collocations.kt`（基于绝对偏移的无锁
`ByteBuffer` 读取，用于单语重排与空闲下一词建议）在读取时均完整校验魔数、版本、段总长与每处字符串边界；文件损坏或版本不符时安全返回空结果。
