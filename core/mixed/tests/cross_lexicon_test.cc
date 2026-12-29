// Host test of the cross-language lexicon's run-time lookup (spike S6; PLAN.md §5.9) and of the
// cross-language proposer.

#include <cstdio>
#include <fstream>

#include "check.h"
#include "fake_engines.h"
#include "propose.h"

using namespace kotomo::mixed;
using kotomo::mixed::test::Check;

namespace {

/// Counts the lattice's edges of `kind` over the letters [begin, end).
int Count(const Lattice& lattice, EdgeKind kind, size_t begin, size_t end) {
  int n = 0;
  for (const Edge& edge : lattice.From(begin)) n += edge.kind == kind && edge.end == end ? 1 : 0;
  return n;
}

}  // namespace

int main() {
  const auto lexicon = test::FakeLexicon();
  Check(lexicon && lexicon->size() == 8 && lexicon->longest_key() == 9, "S6-cross-load");
  std::vector<CrossEntry> found, other;
  lexicon->PinyinJa("xian", &found);
  Check(found.size() == 2 && found[0].surface == "線" && found[0].reading == "せん" &&
            found[0].cost == 3200 && found[0].syllables == 1 && found[1].surface == "県",
        "S6-cross-cheapest-first");
  lexicon->EnJa("book", &found);
  Check(found.size() == 2 && found[0].surface == "本" && found[0].kind == CrossClass::kSemantic &&
            found[1].kind == CrossClass::kLoanword,
        "S6-cross-en-ja");
  lexicon->EnJa("xq", &found);
  Check(found.size() == 1 && found[0].kind == CrossClass::kTransliteration,
        "S6-cross-transliteration-class");
  // Negative: a prefix, a longer key and the other table's key find nothing.
  const auto none = [&](bool english, const char* key) {
    english ? lexicon->EnJa(key, &other) : lexicon->PinyinJa(key, &other);
    return other.empty();
  };
  Check(none(false, "xia") && none(false, "xiang") && none(false, "book") && none(true, "shu") &&
            none(false, "") && none(true, "zzzz"),
        "S6-cross-exact-key-only");
  // Negative: malformed tables are refused by the compiler, with the line named.
  std::string error;
  Check(!CompileLexicon("key\nshu\t書\n", "key\n", &error) && error == "pinyin-ja line 2: fewer than eight columns",
        "S6-cross-short-line-refused");
  Check(!CompileLexicon("h\na\tb\tc\td\t1\t1\tcheap\tx\n", "h\n", &error),
        "S6-cross-bad-cost-refused");
  Check(!CompileLexicon("h\na\tb\tc\td\t1\t1\t70000\tx\n", "h\n", &error),
        "Q7-lexicon-cost-range-refused");
  Check(!CompileLexicon("h\n", "h\na\tslang\tc\td\t1\t1\t5\tx\n", &error),
        "Q7-lexicon-unknown-class-refused");
  Check(!CrossLexicon::Map("/nonexistent/cross.klx"), "S6-cross-missing-file-refused");
  // Unsorted input is sorted by the compiler.
  const auto unsorted = CrossLexicon::FromBytes(*CompileLexicon(
      "h\nzz\ts\tb\tび\t1\t1\t5\tx\naa\ts\ta\tあ\t1\t1\t9\tx\naa\ts\tc\tし\t1\t1\t2\tx\n", "h\n",
      &error));
  unsorted->PinyinJa("aa", &found);
  unsorted->PinyinJa("zz", &other);
  Check(found.size() == 2 && found[0].surface == "c" && other.size() == 1, "S6-cross-sorted-on-load");

  // Q7 + Q12-C (KOLX v2): the compiled file (doc/en-us/lexicon-format.md). A file read from disk
  // is a boundary.
  {
    const std::string bytes = *CompileLexicon(
        "h\naa\ts\ta\tあ\t1\t1\t9\tx\n", "h\nbb\tsemantic\ta\tあ\t1\t1\t7\tx\n", &error);
    // The string あ and the string a are stored once each; KOLX v2 entries are 16 bytes.
    Check(bytes.size() == 32 + 4 * 8 + 2 * 16 + (1 + 2) + (1 + 1) + (1 + 3) + (1 + 2),
          "Q7-lexicon-size-and-shared-strings");
    Check(!CrossLexicon::FromBytes(bytes.substr(0, bytes.size() - 1)) &&
              !CrossLexicon::FromBytes(bytes + "x") && !CrossLexicon::FromBytes("KOLX") &&
              !CrossLexicon::FromBytes(""),
          "Q7-lexicon-wrong-size-refused");
    std::string version_v1 = bytes;
    version_v1[4] = 1;
    std::string version_v3 = bytes;
    version_v3[4] = 3;
    std::string magic = bytes;
    magic[0] = 'X';
    Check(!CrossLexicon::FromBytes(version_v1) && !CrossLexicon::FromBytes(version_v3) &&
              !CrossLexicon::FromBytes(magic),
          "T10-Q04-v1-and-other-version-refused");
    // A damaged offset finds nothing instead of reading outside the file.
    std::string damaged = bytes;
    damaged[32] = damaged[33] = damaged[34] = damaged[35] = '\x7f';  // the first key's string
    const auto broken = CrossLexicon::FromBytes(damaged);
    broken->PinyinJa("aa", &found);
    Check(broken && found.empty(), "Q7-lexicon-damaged-offset-finds-nothing");
    std::string entry = bytes;
    entry[32 + 4 * 8 + 13] = 9;  // the first entry's class (byte 13 in KOLX v2)
    CrossLexicon::FromBytes(entry)->PinyinJa("aa", &found);
    Check(found.empty(), "Q7-lexicon-damaged-class-finds-nothing");
    std::string bad_pos = bytes;
    bad_pos[32 + 4 * 8 + 14] = 0x17;  // invalid CrossPos nibble 7 (> kDependent=6)
    CrossLexicon::FromBytes(bad_pos)->PinyinJa("aa", &found);
    Check(found.empty(), "T10-Q04-damaged-pos-finds-nothing");
    std::string bad_tier = bytes;
    bad_tier[32 + 4 * 8 + 15] = 0x15;  // invalid deriv_tier nibble 5 (> 3)
    CrossLexicon::FromBytes(bad_tier)->PinyinJa("aa", &found);
    Check(found.empty(), "T10-Q04-damaged-deriv-finds-nothing");
    // Mapped from a file at an offset, as from an uncompressed APK asset.
    const std::string path = "kotomo_lexicon_test.klx";
    {
      std::ofstream out(path, std::ios::binary | std::ios::trunc);
      out << std::string(5000, '#') << bytes << "tail";
    }
    const auto mapped = CrossLexicon::Map(path, 5000, bytes.size());
    if (mapped) mapped->EnJa("bb", &found);
    Check(mapped && found.size() == 1 && found[0].surface == "a" && found[0].cost == 7 &&
              found[0].base_cost == 7,
          "Q7-lexicon-mapped-at-offset");
    Check(!CrossLexicon::Map(path, 5000, bytes.size() + 100) && !CrossLexicon::Map(path, 4999, bytes.size()),
          "Q7-lexicon-wrong-range-refused");
    std::remove(path.c_str());
    const auto empty = CrossLexicon::Empty();
    empty->PinyinJa("aa", &found);
    Check(empty->size() == 0 && empty->longest_key() == 0 && found.empty(), "Q7-lexicon-empty");
  }

  // The proposer: tushuguan and its inner shu; booknote as two English keys.
  Options options;
  {
    const Input input = *ParseInput("tushuguan");
    Lattice lattice(input.size());
    ProposeCross(input, *lexicon, options, &lattice);
    // Negative: the one-syllable shu inside tushuguan is not proposed.
    Check(Count(lattice, EdgeKind::kPinyinJa, 0, 9) == 1 &&
              Count(lattice, EdgeKind::kPinyinJa, 2, 5) == 0 && lattice.size() == 1,
          "S6-propose-cross-pinyin");
    const Input alone = *ParseInput("shu");
    Lattice single(alone.size());
    ProposeCross(alone, *lexicon, options, &single);
    Check(Count(single, EdgeKind::kPinyinJa, 0, 3) == 1, "S6-propose-cross-one-syllable-whole-input");
    const Edge& edge = lattice.From(0)[0];
    Check(edge.text == "図書館" && edge.reading == "としょかん" &&
              edge.cost == 3000 + options.costs.japanese_word + options.costs.pinyin_to_japanese,
          "S6-propose-cross-cost");
  }
  {
    const Input input = *ParseInput("book note");
    Lattice lattice(input.size());
    ProposeCross(input, *lexicon, options, &lattice);
    Check(Count(lattice, EdgeKind::kEnJa, 0, 4) == 2 && Count(lattice, EdgeKind::kEnJa, 4, 8) == 1,
          "S6-propose-cross-english");
  }
  {
    // The switches (negative): each direction and transliteration can be turned off.
    const Input input = *ParseInput("tushuguanxqbook");
    Options off = options;
    off.pinyin_to_japanese = false;
    off.transliteration = false;
    Lattice lattice(input.size());
    ProposeCross(input, *lexicon, off, &lattice);
    Check(Count(lattice, EdgeKind::kPinyinJa, 0, 9) == 0 &&
              Count(lattice, EdgeKind::kEnJa, 9, 11) == 0 &&
              Count(lattice, EdgeKind::kEnJa, 11, 15) == 2,
          "S6-propose-cross-switches");
    // Kanji and katakana from English are separate switches (PLAN.md §9.10).
    Options kanji = options;
    kanji.english_to_katakana = false;
    Lattice semantic(input.size());
    ProposeCross(input, *lexicon, kanji, &semantic);
    Options katakana = options;
    katakana.english_to_kanji = false;
    Lattice loan(input.size());
    ProposeCross(input, *lexicon, katakana, &loan);
    Check(Count(semantic, EdgeKind::kEnJa, 11, 15) == 1 && Count(semantic, EdgeKind::kEnJa, 9, 11) == 0 &&
              Count(loan, EdgeKind::kEnJa, 11, 15) == 1,
          "Q7-propose-cross-kanji-katakana-switches");
    // A two-letter English key is read as Japanese only as the whole input (feedback A8).
    const Input two_letters = *ParseInput("xq");
    Lattice only(two_letters.size());
    ProposeCross(two_letters, *lexicon, katakana, &only);
    Lattice made_up_off(two_letters.size());
    ProposeCross(two_letters, *lexicon, off, &made_up_off);
    Check(Count(only, EdgeKind::kEnJa, 0, 2) == 1 && Count(loan, EdgeKind::kEnJa, 9, 11) == 0 &&
              Count(made_up_off, EdgeKind::kEnJa, 0, 2) == 0,
          "A8-propose-cross-short-english-key-whole-input");
    off.english_to_kanji = off.english_to_katakana = false;
    off.pinyin_to_katakana = false;
    Lattice nothing(input.size());
    ProposeCross(input, *lexicon, off, &nothing);
    Check(nothing.size() == 0, "S6-propose-cross-all-off");
    // Without whole-sentence recognition a cross-language word must be the whole input.
    Options word = options;
    word.whole_sentence = false;
    Lattice inside(input.size());
    ProposeCross(input, *lexicon, word, &inside);
    const Input alone = *ParseInput("tushuguan");
    Lattice whole(alone.size());
    ProposeCross(alone, *lexicon, word, &whole);
    Check(inside.size() == 0 && Count(whole, EdgeKind::kPinyinJa, 0, 9) == 1,
          "Q7-propose-cross-word-level-only");
    // The level scales the penalty.
    Options careful = options;
    careful.level = Level::kConservative;
    Lattice strict(input.size());
    ProposeCross(input, *lexicon, careful, &strict);
    Check(strict.From(0)[0].cost ==
              3000 + options.costs.japanese_word + 2 * options.costs.pinyin_to_japanese,
          "S6-propose-cross-level");
  }
  {
    // Separate budgets keep katakana loanwords alive alongside many semantic entries, and
    // duplicate surfaces are collapsed per span; plurals fall back to the singular stem.
    const auto rich = CrossLexicon::FromBytes(*CompileLexicon(
        "key\tsyllables\tsurface\treading\tlid\trid\tcost\tsource\n",
        "key\tclass\tsurface\treading\tlid\trid\tcost\tsource\n"
        "power\tsemantic\t力\tりょく\t1\t1\t2500\ttest\n"
        "power\tsemantic\t強さ\tつよさ\t1\t1\t2800\ttest\n"
        "power\tsemantic\t権\tけん\t1\t1\t3300\ttest\n"
        "power\tsemantic\t力\tりき\t1\t1\t3700\ttest\n"
        "power\tgairaigo\tパワー\tぱわー\t1\t1\t3900\ttest\n",
        &error));
    const Input input = *ParseInput("power");
    Lattice lattice(input.size());
    ProposeCross(input, *rich, options, &lattice);
    bool has_power = false;
    int chikara_count = 0;
    for (const Edge& e : lattice.From(0)) {
      if (e.text == "パワー") has_power = true;
      if (e.text == "力") ++chikara_count;
    }
    Check(has_power && chikara_count == 1 && Count(lattice, EdgeKind::kEnJa, 0, 5) == 4,
          "Q7-propose-cross-loanword-budget-and-surface-dedup");

    const Input plural = *ParseInput("powers");
    Lattice p_lattice(plural.size());
    ProposeCross(plural, *rich, options, &p_lattice);
    bool plural_power = false;
    for (const Edge& e : p_lattice.From(0)) plural_power |= (e.text == "パワー");
    Check(plural_power, "Q7-propose-cross-plural-stem-fallback");
  }
  {
    // Q12-C (T10-Q04): KOLX v2 structured metadata round-trip, in-sentence gating of person names
    // & dependent POS, and cost-margin adaptive pruning (allowing a close 4th entry while dropping
    // weak tail entries).
    const auto v2 = CrossLexicon::FromBytes(*CompileLexicon(
        "key\tsyllables\tsurface\treading\tlid\trid\tcost\tsource\tbase_cost\tmeta\n"
        "zhongtian\tzhong1 tian2\t中田\tなかた\t1923\t1923\t4200\tunihan\t3900\t3:1:2:2\n"
        "mianbao\tmian4 bao1\tパン\tぱん\t1851\t1851\t4100\ttest\t3500\t0:0:1:3\n"
        "mianjie\tmian4 jie1\t面接\tめんせつ\t1841\t1841\t3200\tcedict\t3200\t1:0:0:3\n"
        "mianjie\tmian4 jie1\t面結\tめんけつ\t1851\t1851\t3600\tunihan\t3300\t0:1:2:3\n"
        "mianjie\tmian4 jie1\t免節\tめんせつ\t1851\t1851\t4100\tunihan\t3800\t0:1:2:3\n"
        "mianjie\tmian4 jie1\t綿節\tめんせつ\t1851\t1851\t4700\tunihan\t4400\t0:1:2:3\n"
        "mianjie\tmian4 jie1\t遠詞\tとおし\t1851\t1851\t9500\tunihan\t8600\t0:3:3:3\n",
        "key\tclass\tsurface\treading\tlid\trid\tcost\tsource\tbase_cost\tmeta\n"
        "card\tgairaigo\tカード\tかーど\t1851\t1851\t3100\tjmdict:1+mozc\t3100\t0:0:0:7\n"
        "card\tsemantic\t札\tふだ\t1851\t1851\t5000\tjmdict:2+mozc\t4500\t0:1:1:3\n"
        "card\tsemantic\t接尾札\tふだ\t10\t10\t5200\tjmdict:3+mozc\t4800\t6:3:2:2\n",
        &error));
    Check(v2 != nullptr, "T10-Q04-v2-compile-and-load");
    // T04-002 applies whole_sentence to pinyin-derived katakana independently of kanji.
    Options kana;
    kana.pinyin_to_japanese = kana.english_to_kanji = kana.english_to_katakana = false;
    const Input sentence = *ParseInput("mianbaowo");
    Lattice inside(sentence.size()), disabled(sentence.size());
    ProposeCross(sentence, *v2, kana, &inside);
    kana.whole_sentence = false;
    ProposeCross(sentence, *v2, kana, &disabled);
    const Input bread = *ParseInput("mianbao");
    Lattice standalone(bread.size());
    ProposeCross(bread, *v2, kana, &standalone);
    Check(Count(inside, EdgeKind::kPinyinJa, 0, 7) == 1 && disabled.size() == 0 &&
              standalone.size() == 1 && standalone.From(0)[0].text == "パン",
          "T04-002-katakana-word-and-sentence");
    v2->PinyinJa("zhongtian", &found);
    Check(found.size() == 1 && found[0].base_cost == 3900 &&
              found[0].pos == CrossPos::kPersonName && found[0].common_tier == 1 &&
              found[0].deriv_tier == 2 && (found[0].flags & kCrossInSentence) == 0 &&
              (found[0].flags & kCrossInMozc) != 0,
          "T10-Q04-v2-metadata-roundtrip");
    // Person name is offered when typed as whole input or explicitly delimited, never inside an
    // unspaced sentence.
    const Input whole_name = *ParseInput("zhongtian");
    Lattice wn_lat(whole_name.size());
    ProposeCross(whole_name, *v2, options, &wn_lat);
    const Input unspaced = *ParseInput("zhongtianniiku");
    Lattice us_lat(unspaced.size());
    ProposeCross(unspaced, *v2, options, &us_lat);
    const Input delimited = *ParseInput("zhongtian niiku");
    Lattice dl_lat(delimited.size());
    ProposeCross(delimited, *v2, options, &dl_lat);
    Check(Count(wn_lat, EdgeKind::kPinyinJa, 0, 9) == 1 &&
              Count(us_lat, EdgeKind::kPinyinJa, 0, 9) == 0 &&
              Count(dl_lat, EdgeKind::kPinyinJa, 0, 9) == 1 &&
              wn_lat.From(0)[0].pos == CrossPos::kPersonName,
          "T10-Q04-person-name-in-sentence-gating");
    // Adaptive margin pruning keeps 4 close entries (cost 3200..4700 within 3500 margin) and
    // prunes the distant 5th entry (9500 > 3200 + 3500).
    const Input mj = *ParseInput("mianjie");
    Lattice mj_lat(mj.size());
    ProposeCross(mj, *v2, options, &mj_lat);
    Check(Count(mj_lat, EdgeKind::kPinyinJa, 0, 7) == 4 &&
              mj_lat.From(0)[0].pos == CrossPos::kSuruNoun,
          "T10-Q04-adaptive-margin-pruning");
    // Dependent POS stays out of sentences even when delimited.
    const Input sent_card = *ParseInput("my card");
    Lattice sc_lat(sent_card.size());
    ProposeCross(sent_card, *v2, options, &sc_lat);
    bool has_dependent = false;
    for (const Edge& e : sc_lat.From(2)) has_dependent |= (e.text == "接尾札");
    Check(!has_dependent && Count(sc_lat, EdgeKind::kEnJa, 2, 6) == 2,
          "T10-Q04-dependent-pos-excluded-in-sentence");
    // Malformed v2 metadata column is refused by CompileLexicon.
    Check(!CompileLexicon(
              "h\naa\ta a\t漢\tかん\t1\t1\t100\ts\t100\t9:0:0:3\n", "h\n", &error),
          "T10-Q04-bad-meta-refused");
  }
  return kotomo::mixed::test::Result();
}
