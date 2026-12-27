// Host test of the decoder (spike S6; PLAN.md §5.3) on lattices built by hand and by the
// proposers over the fake engines.

#include "check.h"
#include "decode.h"
#include "fake_engines.h"
#include "propose.h"

using namespace kotomo::mixed;
using kotomo::mixed::test::Check;

namespace {

/// Joins a path's edge texts with `|`.
std::string Texts(const Path& path) {
  std::string out;
  for (const Edge* edge : path.edges) out += (out.empty() ? "" : "|") + edge->text;
  return out;
}

/// Builds the full lattice for `raw` with every proposer.
Lattice Build(const Input& input, test::FakeEngines& engines, const CrossLexicon& lexicon,
              const Options& options) {
  Lattice lattice(input.size());
  ProposePinyin(input, engines, options, &lattice);
  ProposeJapanese(input, engines, options, &lattice);
  ProposeEnglish(input, engines, options, &lattice);
  ProposeCross(input, lexicon, options, &lattice);
  return lattice;
}

}  // namespace

int main() {
  const Options options;
  const Costs& costs = options.costs;

  // T10-C03: a language preference changes which path survives, without altering its base cost.
  {
    Lattice lattice(3);
    lattice.Add({.begin = 0, .end = 3, .kind = EdgeKind::kPinyin, .cost = 1600, .text = "fan"});
    lattice.Add({.begin = 0, .end = 3, .kind = EdgeKind::kEnglish, .cost = 300, .text = "Fan"});
    Options one;
    one.paths = 1;
    const auto plain = Decode(lattice, Lang::kChinese, one);
    one.context_bias[2] = -1800;
    const auto english = Decode(lattice, Lang::kChinese, one);
    one.incognito = true;
    const auto private_path = Decode(lattice, Lang::kChinese, one);
    Check(plain.size() == 1 && Texts(plain.front()) == "fan" && english.size() == 1 &&
              Texts(english.front()) == "Fan" && english.front().cost == 300 + costs.english_in_chinese &&
              private_path.size() == 1 && Texts(private_path.front()) == "fan", "T10-context-beam");
  }

  // Not greedy: the long first edge leads nowhere cheap, the short one wins.
  {
    Lattice lattice(6);
    lattice.Add({.begin = 0, .end = 4, .kind = EdgeKind::kPinyin, .cost = 100, .text = "long"});
    lattice.Add({.begin = 4, .end = 6, .kind = EdgeKind::kPinyin, .cost = 9000, .text = "xx"});
    lattice.Add({.begin = 0, .end = 2, .kind = EdgeKind::kPinyin, .cost = 500, .text = "ab"});
    lattice.Add({.begin = 2, .end = 6, .kind = EdgeKind::kPinyin, .cost = 500, .text = "cdef"});
    const auto paths = Decode(lattice, Lang::kChinese, options);
    Check(paths.size() == 2 && Texts(paths[0]) == "ab|cdef" && paths[0].cost == 1000 &&
              Texts(paths[1]) == "long|xx" && paths[1].cost == 9100,
          "S6-decode-k-best-not-greedy");
    // Negative: no edge of the lattice is allowed in a Japanese sentence.
    Check(Decode(lattice, Lang::kJapanese, options).empty(), "S6-decode-target-filter");
  }
  // Negative: a gap no edge covers leaves no path.
  {
    Lattice lattice(5);
    lattice.Add({.begin = 0, .end = 2, .kind = EdgeKind::kPinyin, .cost = 1, .text = "ab"});
    lattice.Add({.begin = 3, .end = 5, .kind = EdgeKind::kPinyin, .cost = 1, .text = "de"});
    Check(Decode(lattice, Lang::kChinese, options).empty(), "S6-decode-gap-no-path");
  }
  // Transition costs.
  {
    const Edge pinyin{.kind = EdgeKind::kPinyin};
    const Edge english{.kind = EdgeKind::kEnglish};
    const Edge kana{.kind = EdgeKind::kKana};
    const Edge particle{.kind = EdgeKind::kParticle};
    const Edge cross{.kind = EdgeKind::kPinyinJa};
    Check(Transition(&pinyin, pinyin, Lang::kChinese, costs) == 0 &&
              Transition(nullptr, english, Lang::kEnglish, costs) == 0,
          "S6-transition-same-language-free");
    Check(Transition(&pinyin, english, Lang::kChinese, costs) ==
              costs.english_in_chinese + costs.language_switch,
          "S6-transition-english-in-chinese");
    Check(Transition(&cross, kana, Lang::kJapanese, costs) == costs.language_switch,
          "S6-transition-switch");
    Check(Transition(&kana, particle, Lang::kJapanese, costs) == 0 &&
              Transition(&cross, particle, Lang::kJapanese, costs) == costs.language_switch,
          "S6-transition-particle-after-word");
    Check(Transition(nullptr, particle, Lang::kJapanese, costs) < 0 &&
              Transition(&particle, particle, Lang::kJapanese, costs) < 0,
          "S6-transition-particle-refused");
  }

  test::FakeEngines engines;
  const auto lexicon = test::FakeLexicon();
  // A pinyin word read as Japanese, a particle, then kana: one Japanese path through all three.
  {
    const Input input = *ParseInput("tushuguan e iku");
    const Lattice lattice = Build(input, engines, *lexicon, options);
    const auto japanese = Decode(lattice, Lang::kJapanese, options);
    Check(!japanese.empty() && Texts(japanese[0]) == "図書館|へ|i|ku", "S6-decode-cross-particle-kana",
          japanese.empty() ? "no path" : Texts(japanese[0]));
    // Negative: no Chinese or English sentence covers iku.
    Check(Decode(lattice, Lang::kChinese, options).empty() &&
              Decode(lattice, Lang::kEnglish, options).empty(),
          "S6-decode-no-chinese-or-english-path");
  }
  // English kept in a Chinese sentence; the English target takes only English words.
  {
    const Input input = *ParseInput("henhaobook");
    const Lattice lattice = Build(input, engines, *lexicon, options);
    const auto chinese = Decode(lattice, Lang::kChinese, options);
    Check(!chinese.empty() && Texts(chinese[0]) == "hen|hao|book" &&
              chinese[0].cost == 2 * costs.pinyin_syllable + costs.english_base +
                                     55 * costs.english_step + costs.english_in_chinese +
                                     costs.language_switch,
          "S6-decode-english-in-chinese");
    Check(Decode(lattice, Lang::kEnglish, options).empty(), "S6-decode-english-needs-all-words");
  }
  // The delimiter hint: xi'an prefers two syllables, xian prefers one.
  {
    const Input hinted = *ParseInput("xi'an");
    const Input plain = *ParseInput("xian");
    const auto two = Decode(Build(hinted, engines, *lexicon, options), Lang::kChinese, options);
    const Lattice plain_lattice = Build(plain, engines, *lexicon, options);
    const auto one = Decode(plain_lattice, Lang::kChinese, options);
    Check(!two.empty() && two[0].edges.size() == 2 && !one.empty() && one[0].edges.size() == 1,
          "S6-decode-delimiter-hint");
  }
  // The beam bounds the answer: never more than Options::paths.
  {
    Options narrow = options;
    narrow.paths = 1;
    narrow.beam = 2;
    const Input input = *ParseInput("xianxianxian");
    const Lattice lattice = Build(input, engines, *lexicon, narrow);
    Check(Decode(lattice, Lang::kChinese, narrow).size() == 1, "S6-decode-paths-bound");
  }
  // Q12-D (T10-Q05): stateful transitions — explicit delimiter reduces switch cost, repeated
  // unspaced switches escalate, interior unspaced <=2-letter lowercase EN is penalized while
  // uppercase acronym/start EN is kept, dependent-POS particle is forbidden, and Stage-0 path
  // diversity preserves structurally distinct paths.
  {
    const Input unspaced = *ParseInput("xinsudetabeyou");
    const Input spaced = *ParseInput("xinsu de tabeyou");
    const Edge py1{.begin = 0, .end = 5, .kind = EdgeKind::kPinyin, .text = "xinsu"};
    const Edge en_short{.begin = 9, .end = 11, .kind = EdgeKind::kEnglish, .text = "be"};
    const Edge py2{.begin = 11, .end = 14, .kind = EdgeKind::kPinyin, .text = "you"};
    const Edge en_acron{.begin = 0, .end = 2, .kind = EdgeKind::kEnglish, .text = "AI"};
    const Edge en_word{.begin = 5, .end = 9, .kind = EdgeKind::kEnglish, .text = "book"};
    const int32_t unhinted_sw =
        StatefulTransition(&py1, en_word, Lang::kChinese, 0, &unspaced, costs);
    const int32_t hinted_sw =
        StatefulTransition(&py1, en_word, Lang::kChinese, 0, &spaced, costs);
    Check(hinted_sw < unhinted_sw &&
              unhinted_sw - hinted_sw == costs.language_switch - costs.language_switch_hinted,
          "T10-Q05-hinted-delimiter-lowers-switch");
    const int32_t short_pen =
        StatefulTransition(&py1, en_short, Lang::kChinese, 0, &unspaced, costs);
    const int32_t back_switch =
        StatefulTransition(&en_short, py2, Lang::kChinese, 1, &unspaced, costs);
    const int32_t start_ai =
        StatefulTransition(nullptr, en_acron, Lang::kChinese, 0, &unspaced, costs);
    Check(short_pen >= costs.english_in_chinese + costs.language_switch + costs.short_english_unspaced &&
              back_switch >= costs.language_switch + costs.repeated_switch &&
              start_ai == costs.english_in_chinese,
          "T10-Q05-repeated-switch-and-short-en");
    const Edge dep_cross{.kind = EdgeKind::kPinyinJa, .pos = CrossPos::kDependent};
    const Edge verb_cross{.kind = EdgeKind::kPinyinJa, .pos = CrossPos::kContentOther};
    const Edge noun_cross{.kind = EdgeKind::kPinyinJa, .pos = CrossPos::kCommonNoun};
    const Edge particle{.kind = EdgeKind::kParticle};
    Check(StatefulTransition(&dep_cross, particle, Lang::kJapanese, 0, nullptr, costs) < 0 &&
              StatefulTransition(&verb_cross, particle, Lang::kJapanese, 0, nullptr, costs) ==
                  costs.language_switch + costs.particle_non_noun &&
              StatefulTransition(&noun_cross, particle, Lang::kJapanese, 0, nullptr, costs) ==
                  costs.language_switch,
          "T10-Q05-pos-aware-particle");
    // Diverse path selector keeps pure-kana and cross-language paths alongside cheapest path.
    const Edge k1{.begin = 0, .end = 4, .kind = EdgeKind::kKana};
    const Edge p2j{.begin = 0, .end = 4, .kind = EdgeKind::kPinyinJa};
    const Edge e2j{.begin = 0, .end = 4, .kind = EdgeKind::kEnJa};
    const std::vector<Path> pool = {
        {.edges = {&k1}, .cost = 100},
        {.edges = {&k1}, .cost = 120},
        {.edges = {&p2j}, .cost = 200},
        {.edges = {&e2j}, .cost = 250},
    };
    const auto picked = SelectDiversePaths(pool, 3);
    Check(picked.size() == 3 && picked[0].edges[0]->kind == EdgeKind::kKana &&
              picked[1].edges[0]->kind == EdgeKind::kPinyinJa &&
              picked[2].edges[0]->kind == EdgeKind::kEnJa,
          "T10-Q05-stage0-diverse-paths");
  }
  return kotomo::mixed::test::Result();
}
