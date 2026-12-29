// Host test of finishing and of the coordinator end to end (spike S6; PLAN.md §5.3, §5.4)
// against the fake engines: what each target language yields, the pieces, the order.

#include "check.h"
#include "coordinator.h"
#include "fake_engines.h"

using namespace kotomo::mixed;
using kotomo::mixed::test::Check;

namespace {

/// Returns: the 0-based place of `text` in the snapshot, or -1.
int Place(const Snapshot& snapshot, const std::string& text) {
  for (size_t i = 0; i < snapshot.candidates.size(); ++i) {
    if (snapshot.candidates[i].text == text) return static_cast<int>(i);
  }
  return -1;
}

/// Returns: the candidate with `text`; the tests ask only for candidates they checked exist.
const Candidate& Get(const Snapshot& snapshot, const std::string& text) {
  return snapshot.candidates[Place(snapshot, text)];
}

/// Lists a snapshot's candidate texts for a failure message.
std::string Shown(const Snapshot& snapshot) {
  std::string out;
  for (const Candidate& c : snapshot.candidates) out += c.text + "(" + std::to_string(c.cost) + ") ";
  return out;
}

/// Returns: true when the candidate's pieces tile the composition's letters in order.
bool Tiles(const Snapshot& snapshot, const Candidate& candidate) {
  uint16_t at = 0;
  for (const Piece& piece : candidate.pieces) {
    if (piece.begin < at || piece.end <= piece.begin) return false;
    at = piece.end;
  }
  return !candidate.pieces.empty() && at <= snapshot.input.size();
}

}  // namespace

int main() {
  test::FakeEngines engines;
  const auto lexicon = test::FakeLexicon();
  Coordinator coordinator(engines, *lexicon);

  // Original language first: pinyin typed, Chinese first, the Japanese reading of it after.
  {
    const Snapshot s = coordinator.Convert("shu", 3);
    Check(s.generation == 3 && s.stage == 0 && s.input == "shu" && s.cursor == 3,
          "S6-coordinator-snapshot-header");
    Check(Place(s, "书") == 0 && Place(s, "書") > 0, "S6-coordinator-original-language-first",
          Shown(s));
    Check(Place(s, "树") > 0 &&
              Get(s, "树").cost ==
                  Get(s, "书").cost +
                      (Options().costs.chinese_rank * Options().calibration.w_engine_zh) / 1000,
          "S6-finish-chinese-alternatives");
    const Candidate& cross = Get(s, "書");
    Check(cross.target == Lang::kJapanese && (cross.flags & kCross) && cross.pieces.size() == 1 &&
              cross.pieces[0].pinned && cross.pieces[0].origin == Origin::kPinyinJa &&
              cross.pieces[0].typed == Lang::kChinese && cross.pieces[0].reading == "しょ",
          "S6-finish-japanese-pinned-piece");
    // Negative: Chinese candidates carry no cross-language flag.
    Check(!(Get(s, "书").flags & kCross) && Get(s, "书").target == Lang::kChinese,
          "S6-coordinator-chinese-not-cross");
  }
  // One input, three languages (the behavior contract's `ai`).
  {
    const Snapshot s = coordinator.Convert("ai", 1);
    Check(Place(s, "爱") == 0 && Place(s, "AI") > 0 && Place(s, "愛") > 0,
          "S6-coordinator-three-languages", Shown(s));
    Check(Place(s, "あい") > Place(s, "愛"), "S6-finish-japanese-alternatives", Shown(s));
    int ai = 0;
    for (const Candidate& c : s.candidates) ai += c.text == "AI" ? 1 : 0;
    Check(ai == 1, "S6-coordinator-no-text-twice");
  }
  // A whole sentence: a pinyin word read as Japanese, a particle, kana. Pieces stay separate.
  {
    const Snapshot s = coordinator.Convert("tushuguan e iku", 1);
    Check(Place(s, "図書館へ行く") == 0, "S6-coordinator-cross-sentence", Shown(s));
    if (Place(s, "図書館へ行く") == 0) {
      const Candidate& c = s.candidates[0];
      Check(c.pieces.size() == 3 && c.pieces[0].text == "図書館" && c.pieces[0].pinned &&
                c.pieces[0].begin == 0 && c.pieces[0].end == 9 && c.pieces[1].text == "へ" &&
                c.pieces[1].origin == Origin::kRule && c.pieces[1].begin == 10 &&
                c.pieces[2].origin == Origin::kMozc && !c.pieces[2].pinned &&
                c.pieces[2].begin == 12 && c.pieces[2].end == 15 && Tiles(s, c),
            "S6-finish-japanese-pieces");
    }
  }
  // An English word read as Japanese, then kana; and the same word kept in a Chinese sentence.
  {
    const Snapshot s = coordinator.Convert("bookwokau", 1);
    Check(Place(s, "本を買う") >= 0 && Place(s, "本を買う") < 3, "S6-coordinator-english-to-japanese",
          Shown(s));
    const Snapshot zh = coordinator.Convert("henhaobook", 1);
    Check(Place(zh, "很好book") == 0, "S6-finish-chinese-keeps-english", Shown(zh));
    if (Place(zh, "很好book") == 0) {
      const Candidate& c = zh.candidates[0];
      Check(c.pieces.size() == 2 && c.pieces[0].origin == Origin::kRime &&
                c.pieces[1].origin == Origin::kEnglish && c.pieces[1].typed == Lang::kEnglish &&
                Tiles(zh, c),
            "S6-finish-chinese-pieces");
    }
  }
  // English words only: an English sentence, written with spaces.
  {
    const Snapshot s = coordinator.Convert("thebook", 1);
    Check(Place(s, "the book") == 0 && s.candidates[0].target == Lang::kEnglish &&
              s.candidates[0].pieces.size() == 2,
          "S6-finish-english", Shown(s));
  }
  // Original language first is a rule, not a matter of costs: even when the Japanese reading of
  // a pinyin word is cheaper, the Chinese candidate leads; only the aggressive level lets the
  // cheaper cross-language candidate lead.
  {
    Options dear;
    dear.costs.pinyin_syllable = 9000;
    Coordinator balanced(engines, *lexicon, dear);
    const Snapshot s = balanced.Convert("xian", 1);
    Check(Place(s, "先") == 0 && Place(s, "線") == 1 && Get(s, "線").cost < Get(s, "先").cost,
          "S6-coordinator-original-first-rule", Shown(s));
    dear.level = Level::kAggressive;
    Coordinator aggressive(engines, *lexicon, dear);
    const Snapshot a = aggressive.Convert("xian", 1);
    Check(Place(a, "線") == 0, "S6-coordinator-aggressive-level", Shown(a));
  }
  // The switches: with pinyin → Japanese off, no cross-language candidate (negative).
  {
    Options off;
    off.pinyin_to_japanese = false;
    Coordinator plain(engines, *lexicon, off);
    const Snapshot s = plain.Convert("shu", 1);
    Check(Place(s, "書") == -1 && Place(s, "书") == 0, "S6-coordinator-switch-off", Shown(s));
  }
  // Negative: input no engine reads, and characters outside a composition, get no candidates.
  {
    const Snapshot none = coordinator.Convert("kq", 9);
    Check(none.candidates.empty() && none.generation == 9 && none.input == "kq",
          "S6-coordinator-no-reading-no-candidates");
    const Snapshot digits = coordinator.Convert("shu1", 9);
    Check(digits.candidates.empty() && digits.input == "shu1", "S6-coordinator-refused-input");
    // A run librime cannot convert drops that path instead of showing letters as Chinese.
    const Snapshot unknown = coordinator.Convert("anan", 1);
    bool chinese = false;
    for (const Candidate& c : unknown.candidates) chinese |= c.target == Lang::kChinese;
    Check(!chinese, "S6-finish-chinese-no-conversion-no-candidate", Shown(unknown));
  }
  // An unfinished last syllable (feedback A7): Chinese completes it as Chinese mode does and
  // stands before any cross-language reading; Japanese keeps the letters after its sentence.
  {
    const Snapshot s = coordinator.Convert("shur", 1);
    Check(Place(s, "输入") == 0 && Get(s, "输入").target == Lang::kChinese, "A7-coordinator-unfinished-chinese-first", Shown(s));
    const Snapshot j = coordinator.Convert("shut", 1);
    Check(Place(j, "しゅt") >= 0 && Tiles(j, Get(j, "しゅt")) && Get(j, "しゅt").pieces.back().text == "t",
          "A7-coordinator-pending-japanese", Shown(j));
    // Negative: an English word is not followed by pending letters.
    const Snapshot e = coordinator.Convert("bookt", 1);
    Check(Place(e, "bookt") == -1 && Place(e, "book t") == -1, "A7-coordinator-pending-not-after-english", Shown(e));
  }
  // A delimiter the person typed is a boundary Mozc keeps (feedback A3): the spans on both
  // sides are fixed. Negative: the same letters without it are one free span.
  {
    const auto fixed_spans = [&engines](std::string_view typed) {
      engines.asked.clear();
      Coordinator(engines, *test::FakeLexicon()).Convert(typed, 1);
      for (const auto& spans : engines.asked) {
        if (spans.size() == 2 && spans[0].reading == "ねこ" && spans[1].reading == "よむ") {
          return spans[0].fixed && spans[1].fixed;
        }
      }
      return false;
    };
    Check(fixed_spans("neko yomu"), "A3-finish-japanese-typed-boundary-fixed");
    engines.asked.clear();
    const Snapshot s = coordinator.Convert("nekoyomu", 1);
    bool one_free = false;
    for (const auto& spans : engines.asked) {
      one_free |= spans.size() == 1 && spans[0].reading == "ねこよむ" && !spans[0].fixed;
    }
    Check(one_free && Place(s, "猫読む") >= 0, "A3-finish-japanese-no-boundary-free", Shown(s));
  }
  // Every candidate of every snapshot above encodes and decodes unchanged.
  {
    const Snapshot s = coordinator.Convert("tushuguan e iku", 5);
    const auto back = Decode(Encode(s));
    Check(back && *back == s, "S6-coordinator-snapshot-roundtrip");
  }
  // Echoed unknown kana (Mozc cost <= 1) pays Costs::kana_echo per echoed kana so a real
  // English word or cross-language loanword beats an echoed non-word (`book` vs `ぼおく`), and
  // capitalized English (`Book`) keeps its typed casing without losing Japanese `本`/`ブック`.
  {
    class EchoingEngines : public test::FakeEngines {
     public:
      std::optional<std::vector<JapaneseSegment>> Japanese(
          const std::vector<JapaneseSpan>& spans, bool incognito) override {
        if (spans.size() == 1 && spans[0].surface.empty() && spans[0].reading == "のか") {
          return std::vector<JapaneseSegment>{{.reading = "のか", .pinned = false, .words = {{"のか", "のか", 0}}}};
        }
        return test::FakeEngines::Japanese(spans, incognito);
      }
      std::vector<EnglishForm> English(std::string_view word) override {
        if (word == "noka") return {{"noka", 120}};
        return test::FakeEngines::English(word);
      }
    } echo_engines;
    Coordinator echo_coord(echo_engines, *lexicon);
    const Snapshot echo = echo_coord.Convert("noka", 1);
    Check(Place(echo, "noka") == 0 && Place(echo, "のか") > 0 &&
              Get(echo, "のか").cost >= Options().costs.kana_echo * 2,
          "Q7-finish-japanese-kana-echo-penalized", Shown(echo));
    const Snapshot cased = coordinator.Convert("Book", 1);
    Check(Place(cased, "Book") == 0 && Place(cased, "本") > 0 && Place(cased, "ブック") > 0,
          "Q7-coordinator-cased-english-keeps-cross", Shown(cased));
  }
  // Mixed-mode Pinyin prefix matching: 2–3 syllable non-composed phrases and 1st-syllable
  // characters strictly shorter than the composition appear with kSentence unset, never cutting
  // inside a syllable, and prefix learning keys use only the consumed prefix.
  {
    class PrefixEngines : public test::FakeEngines {
     public:
      void Spellings(std::string_view prefix, std::vector<Spelling>* out) override {
        test::FakeEngines::Spellings(prefix, out);
        static const std::pair<std::string_view, bool> extra[] = {
            {"yuan", false}, {"zhe", false}, {"shi", false}, {"jian", false}, {"ji", false},
        };
        for (const auto& [s, p] : extra) {
          if (prefix.starts_with(s)) out->push_back({static_cast<uint8_t>(s.size()), p, false});
        }
      }
      std::vector<ChineseWord> Chinese(std::string_view syllables, size_t limit) override {
        if (syllables == "yuan'zhe") return {{"元这", true}};
        if (syllables == "yuan") return {{"元", false}, {"袁", false}};
        if (syllables == "ni'hao'shi'jian") return {{"你好时间", true}};
        if (syllables == "ni'hao'shi") return {{"你好市", true}};
        if (syllables == "ni'hao") return {{"你好", false}};
        if (syllables == "shi'jian") return {{"时间", false}};
        if (syllables == "shi'ji") return {{"实际", false}};
        if (syllables == "shi") return {{"是", false}};
        return test::FakeEngines::Chinese(syllables, limit);
      }
    } prefix_engines;
    Learned learned;
    Coordinator pref_coord(prefix_engines, *lexicon, Options{}, &learned);

    const Snapshot yz = pref_coord.Convert("yuanzhe", 1);
    const int whole_yz = Place(yz, "元这");
    const int p_yuan = Place(yz, "元");
    Check(whole_yz == 0 && (yz.candidates[whole_yz].flags & kSentence) && p_yuan > 0 &&
              !(yz.candidates[p_yuan].flags & kSentence) &&
              yz.candidates[p_yuan].pieces.size() == 1 && yz.candidates[p_yuan].pieces[0].begin == 0 &&
              yz.candidates[p_yuan].pieces[0].end == 4 && Place(yz, "袁") > p_yuan,
          "Q7-prefix-first-syllable-chars", Shown(yz));

    const Snapshot nhsj = pref_coord.Convert("nihaoshijian", 1);
    Check(Place(nhsj, "你好时间") == 0 && Place(nhsj, "你好") > 0 && Place(nhsj, "你") > 0 &&
              Place(nhsj, "你好市") < 0,
          "Q7-prefix-noncomposed-phrase-skips-composed", Shown(nhsj));

    const Snapshot sj = pref_coord.Convert("shijian", 1);
    Check(Place(sj, "时间") == 0 && Place(sj, "实际") < 0 && Place(sj, "是") > 0,
          "Q7-prefix-never-cuts-inside-syllable", Shown(sj));

    learned.Upsert(LearnItem{.input = "ni", .chosen = "你", .adjust = -2000});
    const Snapshot boosted = pref_coord.Convert("nihaoshijian", 2);
    Check(Place(boosted, "你") >= 0 && Place(boosted, "你") < Place(nhsj, "你") &&
              (boosted.candidates[Place(boosted, "你")].flags & kLearned),
          "Q7-prefix-learning-slices-consumed-reading", Shown(boosted));
  }
  // Contract v10: candidates produced identically by both Chinese and Japanese carry kSharedZhJa,
  // while distinct candidates (e.g. 书 vs 書, 你好) do not.
  {
    class SharedEngines : public test::FakeEngines {
     public:
      void Spellings(std::string_view prefix, std::vector<Spelling>* out) override {
        test::FakeEngines::Spellings(prefix, out);
        for (const std::string_view s : {"ri", "ben"}) {
          if (prefix.starts_with(s)) out->push_back({static_cast<uint8_t>(s.size()), false, false});
        }
      }
      std::vector<ChineseWord> Chinese(std::string_view syllables, size_t limit) override {
        if (syllables == "ri'ben") return {{"日本", false}};
        return test::FakeEngines::Chinese(syllables, limit);
      }
    } shared_engines;
    std::string error;
    const auto shared_lex = CrossLexicon::FromBytes(*CompileLexicon(
        "key\tsyllables\tsurface\treading\tlid\trid\tcost\tsource\n"
        "riben\tri4 ben3\t日本\tにほん\t1\t1\t3000\ttest\n",
        "key\tclass\tsurface\treading\tlid\trid\tcost\tsource\n",
        &error));
    Coordinator shared_coord(shared_engines, *shared_lex);
    const Snapshot riben = shared_coord.Convert("riben", 1);
    const int at = Place(riben, "日本");
    int count = 0;
    for (const Candidate& c : riben.candidates) count += c.text == "日本" ? 1 : 0;
    Check(at == 0 && count == 1 && (riben.candidates[at].flags & kSharedZhJa),
          "V10-shared-zh-ja-merged-and-flagged", Shown(riben));
    const Snapshot nihao = shared_coord.Convert("nihao", 2);
    Check(Place(nihao, "你好") == 0 && !(Get(nihao, "你好").flags & kSharedZhJa),
          "V10-chinese-only-not-shared", Shown(nihao));
    const Snapshot shu = coordinator.Convert("shu", 3);
    Check(!(Get(shu, "书").flags & kSharedZhJa) && !(Get(shu, "書").flags & kSharedZhJa),
          "V10-distinct-zh-ja-not-shared", Shown(shu));
  }
  // T10-Q01: five-category mechanistic failure attribution on Coordinator::DiagnoseFailure.
  {
    // 1. display_reranked: OriginalLanguageFirst demotes 線 behind 先 when pinyin is costlier.
    {
      Options dear;
      dear.costs.pinyin_syllable = 9000;
      Coordinator balanced(engines, *lexicon, dear);
      ConvertTrace trace;
      const Snapshot s = balanced.Convert("xian", 1, {}, &trace);
      Check(Place(s, "線") == 1, "T10-Q01-setup-display-reranked", Shown(s));
      const FailureCause cause =
          balanced.DiagnoseFailure("xian", {"線"}, nullptr, 1, false, trace);
      Check(cause == FailureCause::kDisplayReranked, "T10-Q01-attr-display-reranked",
            FailureCauseName(cause));
    }
    // 2. ranked_too_low: 树 is in the candidate pool for shu, just ranked below #1.
    {
      ConvertTrace trace;
      coordinator.Convert("shu", 1, {}, &trace);
      const FailureCause cause =
          coordinator.DiagnoseFailure("shu", {"树"}, nullptr, 1, false, trace);
      Check(cause == FailureCause::kRankedTooLow, "T10-Q01-attr-ranked-too-low",
            FailureCauseName(cause));
    }
    // 3. finish_truncated: with `alternatives = 1`, `shu` truncates after rank 0 ("书"), dropping
    //    the 2nd conversion "树" until finish expansion checks wider alternatives.
    {
      Options cut_one;
      cut_one.alternatives = 1;
      Coordinator tight_finish(engines, *lexicon, cut_one);
      ConvertTrace trace;
      tight_finish.Convert("shu", 1, {}, &trace);
      const FailureCause cause =
          tight_finish.DiagnoseFailure("shu", {"树"}, nullptr, 3, false, trace);
      Check(cause == FailureCause::kFinishTruncated, "T10-Q01-attr-finish-truncated",
            FailureCauseName(cause));
    }
    // 4. beam_pruned: with paths=1 on `xian`, the cheaper path keeps `xian` (single syllable) and
    //    prunes `xi'an` (西安); widening paths recovers 西安.
    {
      Options tight;
      tight.paths = 1;
      tight.beam = 1;
      Coordinator narrow(engines, *lexicon, tight);
      ConvertTrace trace;
      narrow.Convert("xian", 1, {}, &trace);
      const FailureCause cause =
          narrow.DiagnoseFailure("xian", {"西安"}, nullptr, 3, false, trace);
      Check(cause == FailureCause::kBeamPruned, "T10-Q01-attr-beam-pruned",
            FailureCauseName(cause));
    }
    // 5. lattice_missing_edge: no edge exists for an out-of-vocabulary English typo ("boko").
    {
      ConvertTrace trace;
      coordinator.Convert("boko", 1, {}, &trace);
      const FailureCause cause =
          coordinator.DiagnoseFailure("boko", {"book"}, nullptr, 3, false, trace);
      Check(cause == FailureCause::kLatticeMissingEdge, "T10-Q01-attr-lattice-missing-edge",
            FailureCauseName(cause));
    }
    // 6. negative_too_high: forbidden candidate ranked within bound.
    {
      ConvertTrace trace;
      coordinator.Convert("shu", 1, {}, &trace);
      const FailureCause cause =
          coordinator.DiagnoseFailure("shu", {"书"}, nullptr, 1, true, trace);
      Check(cause == FailureCause::kNegativeTooHigh, "T10-Q01-attr-negative-too-high",
            FailureCauseName(cause));
    }
  }

  // Q12-B (T10-Q02, T10-Q03, T08-Q01): native score passthrough, in-sentence N-best recall,
  // single-call Mozc PinnedConvert across English/locked spans, and LatinIME English suggestions.
  {
    // T10-Q02: rare Chinese homophone (weight_milli = -54464) loses to common English word, while
    // mixed sentence sub-runs recall top-k Chinese homophones (`书note` and `树note`).
    class WeightedEngines : public test::FakeEngines {
     public:
      std::vector<ChineseWord> Chinese(std::string_view syllables, size_t limit) override {
        if (syllables == "book") {
          return {{.text = "罕词", .composed = false, .weight_milli = -54464, .has_weight = true,
                   .source = ChineseSource::kPhrase}};
        }
        return test::FakeEngines::Chinese(syllables, limit);
      }
      void Spellings(std::string_view letters, std::vector<Spelling>* out) override {
        test::FakeEngines::Spellings(letters, out);
        if (letters.substr(0, 4) == "book") out->push_back({4, false, false});
      }
    };
    WeightedEngines weighted;
    Coordinator wcoord(weighted, *lexicon);
    const Snapshot ws = wcoord.Convert("book", 1);
    Check(Place(ws, "book") == 0 && Place(ws, "罕词") > 0, "T10-Q02-rare-zh-loses-to-common-en",
          Shown(ws));
    const Snapshot sub = coordinator.Convert("shunote", 1);
    Check(Place(sub, "书note") >= 0 && Place(sub, "树note") >= 0,
          "T10-Q02-mixed-subrun-nbest-recalled", Shown(sub));

    // T10-Q03: English word and locked non-kana piece enter the SAME single Mozc PinnedConvert
    // call as `FIXED_VALUE` spans instead of splitting `ConvertStretch`, and multi-segment
    // Japanese sentences emit multi-segment N-best combinations.
    engines.asked.clear();
    const Snapshot en_ja = coordinator.Convert("book o kau", 1);
    bool single_call_en = false;
    for (const auto& spans : engines.asked) {
      if (spans.size() == 3 && spans[0].surface == "book" && spans[1].surface == "を" &&
          spans[2].reading == "かう" && spans[2].surface.empty()) {
        single_call_en = true;
      }
    }
    Check(single_call_en && Place(en_ja, "bookを買う") >= 0,
          "T10-Q03-english-enters-single-mozc-pinned-convert", Shown(en_ja));

    engines.asked.clear();
    const Piece locked_raw{.begin = 0, .end = 4, .text = "book", .reading = "",
                           .typed = Lang::kEnglish, .origin = Origin::kEnglish, .locked = true};
    const Snapshot lock_ja = coordinator.Convert("book yomu", 1, {&locked_raw, 1});
    bool single_call_locked = false;
    for (const auto& spans : engines.asked) {
      if (spans.size() == 2 && spans[0].surface == "book" && spans[1].reading == "よむ" &&
          spans[1].surface.empty()) {
        single_call_locked = true;
      }
    }
    Check(single_call_locked && Place(lock_ja, "book読む") >= 0,
          "T10-Q03-locked-nonkana-enters-single-mozc-pinned-convert", Shown(lock_ja));

    const Snapshot multi = coordinator.Convert("nekoyomu", 1);
    Check(Place(multi, "猫読む") >= 0 && Place(multi, "ねこ読む") >= 0,
          "T10-Q03-japanese-multisegment-nbest", Shown(multi));

    /// Supplies a rewriter completion with a longer reading than the requested segment (T09-R01).
    class OtherReading : public test::FakeEngines {
     public:
      /// Adds both a different reading and a distracting alternative to fixed spans.
      std::optional<std::vector<JapaneseSegment>> Japanese(
          const std::vector<JapaneseSpan>& spans, bool incognito) override {
        auto result = test::FakeEngines::Japanese(spans, incognito);
        if (result) for (auto& segment : *result) {
          if (segment.reading == "ねこ") segment.words.push_back({"猫舌", "ねこじた", 3200});
          if (segment.pinned) segment.words.push_back({"別", segment.reading, 1});
        }
        return result;
      }
    } rewritten;
    Coordinator checked(rewritten, *lexicon);
    const Snapshot single = checked.Convert("neko", 1);
    const Snapshot together = checked.Convert("nekoyomu", 2);
    const Snapshot fixed = checked.Convert("book yomu", 3, {&locked_raw, 1});
    Check(Place(single, "猫") >= 0 && Place(single, "猫舌") < 0 && Place(together, "猫舌読む") < 0 &&
          Place(together, "ねこ読む") >= 0 && Place(fixed, "別読む") < 0,
          "T09-R01-japanese-alternatives-respect-readings-and-pins", Shown(together));

    // T08-Q01: high-confidence LatinIME suggestions propose fuzzy English (with T08-P01 raw
    // spelling slot-0 guard when no non-fuzzy candidate exists) and feed En->Ja loanwords, while
    // low/negative-score noise on exact Chinese words is filtered out.
    class SuggestingEngines : public test::FakeEngines {
     public:
      std::vector<EnglishSuggestion> EnglishSuggest(std::string_view word, const int32_t*,
                                                    const int32_t*, std::string_view,
                                                    size_t) override {
        if (word == "boko") {
          return {{.text = "book", .score = 320000, .correction = true, .autocorrect = true}};
        }
        if (word == "nihao") {
          return {{.text = "Nihon", .score = -296000, .correction = true}};
        }
        return {};
      }
    };
    SuggestingEngines sug_eng;
    Coordinator sug_coord(sug_eng, *lexicon);
    const Snapshot typo = sug_coord.Convert("boko", 1);
    Check(Place(typo, "boko") == 0 && Place(typo, "book") > 0 && Place(typo, "book") < 3 &&
              (Get(typo, "book").flags & kFuzzy) != 0,
          "T08-Q01-english-typo-and-slot0-guard", Shown(typo));
    Check(Place(typo, "本") >= 0 && (Get(typo, "本").flags & (kFuzzy | kCross)) == (kFuzzy | kCross),
          "T08-Q01-english-typo-feeds-en2ja", Shown(typo));
    const Snapshot exact_zh = sug_coord.Convert("nihao", 1);
    Check(Place(exact_zh, "你好") == 0 && Place(exact_zh, "Nihon") < 0,
          "T08-Q01-negative-score-suggestion-filtered", Shown(exact_zh));

    // Q12-D (T10-Q06): unknown-kana echo suppression (Decision 19) pushes Mozc cost<=1 kana echo
    // strictly behind real words, while preserving pure-kana fallback when nothing real matches.
    class EchoEngines : public test::FakeEngines {
     public:
      std::optional<std::vector<JapaneseSegment>> Japanese(
          const std::vector<JapaneseSpan>& spans, bool) override {
        if (spans.size() == 1 && spans[0].surface.empty() && spans[0].reading == "ぼお") {
          return std::vector<JapaneseSegment>{
              {.reading = "ぼお", .pinned = false, .words = {{"ぼお", "ぼお", 0}}}};
        }
        if (spans.size() == 1 && spans[0].surface.empty() && spans[0].reading == "ぼぼ") {
          return std::vector<JapaneseSegment>{
              {.reading = "ぼぼ", .pinned = false, .words = {{"ぼぼ", "ぼぼ", 0}}}};
        }
        return test::FakeEngines::Japanese(spans, false);
      }
      std::string Hiragana(std::string_view r) override {
        if (r == "bo") return "ぼ";
        return test::FakeEngines::Hiragana(r);
      }
      std::vector<EnglishForm> English(std::string_view word) override {
        if (word == "boo") return {{"boo", 180}};
        return test::FakeEngines::English(word);
      }
    };
    EchoEngines echo_eng;
    Coordinator echo_coord(echo_eng, *lexicon);
    ConvertTrace echo_trace;
    const Snapshot echo_snap = echo_coord.Convert("boo", 1, {}, &echo_trace);
    Check(Place(echo_snap, "boo") == 0 &&
              (Place(echo_snap, "ぼお") < 0 || Place(echo_snap, "ぼお") > Place(echo_snap, "boo")),
          "T10-Q06-unknown-kana-echo-suppressed-behind-real-word", Shown(echo_snap));
    // When no real word exists in any language, pure-kana echo fallback stays available.
    const Snapshot echo_only = echo_coord.Convert("bobo", 1);
    Check(Place(echo_only, "ぼぼ") == 0, "T10-Q06-echo-fallback-kept-without-real-word",
          Shown(echo_only));

    // Q12-D (T10-Q06): internal identity vs display merge keeps Chinese and Japanese readings of
    // the same surface (`学校`) separate in `trace.pool`, marks `kSharedZhJa` on display merge,
    // and never lets a multi-language hybrid (`Zh+En`) hijack `OriginalLanguageFirst` over a
    // cheaper cross-language Japanese candidate.
    {
      std::string err;
      const auto id_lex = CrossLexicon::FromBytes(*CompileLexicon(
          "key\tsyllables\tsurface\treading\tlid\trid\tcost\tsource\tbase_cost\tmeta\n"
          "tushuguan\ttu2 shu1 guan3\t図書館\tとしょかん\t1\t1\t3000\tcedict\t3000\t0:0:0:3\n"
          "nihao\tni3 hao3\t你好日\tにーはお\t1\t1\t800\tcedict\t800\t0:0:0:3\n",
          "key\tclass\tsurface\treading\tlid\trid\tcost\tsource\tbase_cost\tmeta\n"
          "note\tgairaigo\tノート\tのーと\t1\t1\t800\tjmdict:1+mozc\t800\t0:0:0:7\n",
          &err));
      // Use a shared zh/ja surface (`书` as both zh and ja via FakeEngines) to test pool identity.
      const auto shared_id_lex = CrossLexicon::FromBytes(*CompileLexicon(
          "key\tsyllables\tsurface\treading\tlid\trid\tcost\tsource\tbase_cost\tmeta\n"
          "shu\tshu1\t书\tしょ\t1\t1\t3200\tcedict\t3200\t0:0:0:3\n",
          "key\tclass\tsurface\treading\tlid\trid\tcost\tsource\tbase_cost\tmeta\n", &err));
      Coordinator id_coord(engines, *shared_id_lex);
      ConvertTrace id_trace;
      const Snapshot id_snap = id_coord.Convert("shu", 1, {}, &id_trace);
      bool has_zh_pool = false, has_ja_pool = false;
      for (const Candidate& c : id_trace.pool) {
        if (c.text == "书" && c.target == Lang::kChinese) has_zh_pool = true;
        if (c.text == "书" && c.target == Lang::kJapanese) has_ja_pool = true;
      }
      Check(has_zh_pool && has_ja_pool && (Get(id_snap, "书").flags & kSharedZhJa) != 0 &&
                id_trace.pool.size() == id_trace.pool_features.size(),
            "T10-Q06-internal-identity-vs-display-merge");

      // Multi-language hybrid (`你好note` / Zh+En) must NOT hijack `OriginalLanguageFirst` ahead of
      // a cheaper PinyinJa+EnJa candidate (`你好日ノート`).
      Coordinator hcoord(engines, *id_lex);
      const Snapshot hsnap = hcoord.Convert("nihaonote", 1);
      Check(Place(hsnap, "你好日ノート") == 0, "T10-Q06-hybrid-does-not-hijack-original-first",
            Shown(hsnap));
    }

    // Q12-E (T10-Q07): internal adjacent-piece collocations (CJK/JA via `collocations.kcol` and
    // English via `EnglishBigram`), total internal cap, and whole-surface context collocation.
    {
      // Helper building a minimal valid `KCOL` v1 binary buffer in memory.
      const auto make_kcol = [](std::vector<std::tuple<std::string, std::string, uint8_t, uint8_t>> rows) {
        std::sort(rows.begin(), rows.end(), [](const auto& a, const auto& b) {
          if (std::get<0>(a) != std::get<0>(b)) return std::get<0>(a) < std::get<0>(b);
          return std::get<2>(a) > std::get<2>(b);
        });
        struct PRec { uint32_t off; uint16_t len; uint16_t cnt; uint32_t first; };
        struct ERec { uint32_t off; uint16_t len; uint8_t w; uint8_t lang; };
        std::vector<PRec> precs;
        std::vector<ERec> erecs;
        std::string pool;
        const auto intern = [&](const std::string& s) -> std::pair<uint32_t, uint16_t> {
          const uint32_t off = static_cast<uint32_t>(pool.size());
          pool += s;
          return {off, static_cast<uint16_t>(s.size())};
        };
        for (size_t i = 0; i < rows.size();) {
          const std::string& pref = std::get<0>(rows[i]);
          size_t j = i;
          while (j < rows.size() && std::get<0>(rows[j]) == pref) ++j;
          const auto [po, pl] = intern(pref);
          const uint32_t first = static_cast<uint32_t>(erecs.size());
          for (size_t k = i; k < j; ++k) {
            const auto [eo, el] = intern(std::get<1>(rows[k]));
            erecs.push_back({eo, el, std::get<2>(rows[k]), std::get<3>(rows[k])});
          }
          precs.push_back({po, pl, static_cast<uint16_t>(j - i), first});
          i = j;
        }
        std::string out;
        const auto u16 = [&](uint16_t v) {
          out.push_back(static_cast<char>(v & 0xff));
          out.push_back(static_cast<char>((v >> 8) & 0xff));
        };
        const auto u32 = [&](uint32_t v) {
          for (int b = 0; b < 4; ++b) out.push_back(static_cast<char>((v >> (8 * b)) & 0xff));
        };
        out += "KCOL";
        u16(1);
        u16(0);
        u32(static_cast<uint32_t>(precs.size()));
        u32(static_cast<uint32_t>(erecs.size()));
        u32(static_cast<uint32_t>(pool.size()));
        for (const PRec& p : precs) { u32(p.off); u16(p.len); u16(p.cnt); u32(p.first); }
        for (const ERec& e : erecs) {
          u32(e.off);
          u16(e.len);
          out.push_back(static_cast<char>(e.w));
          out.push_back(static_cast<char>(e.lang));
        }
        out += pool;
        return Collocations::FromBytes(out);
      };

      const auto kcol = make_kcol({
          {"図書館", "本", 200, 1},  // trailing 2 chars "書館" checked below
          {"書館", "本", 200, 1},
          {"图", "书本", 200, 0},
      });
      Check(kcol != nullptr, "T10-Q07-build-synthetic-kcol");

      // Internal JA piece collocation (`書館 -> 本`) lowers `図書館本` cost and records `f_context < 0`.
      Coordinator plain_ja(engines, *lexicon);
      Coordinator colloc_ja(engines, *lexicon, Options{}, nullptr, kcol.get());
      ConvertTrace tr_plain, tr_colloc;
      const Snapshot s_plain = plain_ja.Convert("tushuguan book", 1, {}, &tr_plain);
      const Snapshot s_colloc = colloc_ja.Convert("tushuguan book", 1, {}, &tr_colloc);
      const int idx_p = Place(s_plain, "図書館本");
      const int idx_c = Place(s_colloc, "図書館本");
      Check(idx_p >= 0 && idx_c >= 0 &&
                s_colloc.candidates[idx_c].cost < s_plain.candidates[idx_p].cost &&
                tr_colloc.final_features[idx_c].f_context < 0,
            "T10-Q07-internal-cjk-piece-collocation", Shown(s_colloc));

      // Internal English adjacent bigram (`the book` + `book note` + `note book`) is lifted and capped.
      class BigramEngines : public test::FakeEngines {
       public:
        int EnglishBigram(std::string_view prev, std::string_view word) override {
          if ((prev == "the" && word == "book") || (prev == "book" && word == "note") ||
              (prev == "note" && word == "book")) {
            return 250;  // 250 * 8 = 2000, capped at 1600 per boundary; 3 boundaries -> cap 3600
          }
          return 0;
        }
      };
      BigramEngines bi_eng;
      Coordinator bi_coord(bi_eng, *lexicon);
      ConvertTrace tr_bi_plain, tr_bi;
      const Snapshot en_plain = plain_ja.Convert("the book note book", 1, {}, &tr_bi_plain);
      const Snapshot en_bi = bi_coord.Convert("the book note book", 1, {}, &tr_bi);
      const int e_p = Place(en_plain, "the book note book");
      const int e_b = Place(en_bi, "the book note book");
      Check(e_p >= 0 && e_b >= 0 &&
                en_plain.candidates[e_p].cost - en_bi.candidates[e_b].cost ==
                    Options{}.costs.internal_colloc_cap &&
                tr_bi.final_features[e_b].f_context == -Options{}.costs.internal_colloc_cap,
            "T10-Q07-internal-english-bigram-lifted-and-capped", Shown(en_bi));

      // Whole-surface context collocation: context `"图"` boosts 2-piece `"书本"` (`pieces = [书, 本]`)
      // even though `pieces[0]` alone (`"书"`) is not in `kcol`.
      Options ctx_opts;
      ctx_opts.context_text = "图";
      class TwoPieceEngines : public test::FakeEngines {
       public:
        std::vector<EnglishForm> English(std::string_view) override { return {}; }
        void Spellings(std::string_view letters, std::vector<Spelling>* out) override {
          test::FakeEngines::Spellings(letters, out);
          if (letters.starts_with("ben")) out->push_back({3, false, false});
        }
        std::vector<ChineseWord> Chinese(std::string_view syllables, size_t limit) override {
          if (syllables == "shu") return {{"书", false}};
          if (syllables == "ben") return {{"本", false}};
          if (syllables == "shu'ben") return {{"书本", false}};
          return test::FakeEngines::Chinese(syllables, limit);
        }
      };
      TwoPieceEngines tp_eng;
      Coordinator tp_plain(tp_eng, *lexicon, Options{}, nullptr, kcol.get());
      Coordinator tp_ctx(tp_eng, *lexicon, ctx_opts, nullptr, kcol.get());
      const Snapshot sb_plain = tp_plain.Convert("shu ben", 1);
      const Snapshot sb_ctx = tp_ctx.Convert("shu ben", 1);
      Check(Place(sb_ctx, "书本") >= 0 &&
                Get(sb_ctx, "书本").cost < Get(sb_plain, "书本").cost - 3000,
            "T10-Q07-whole-surface-context-collocation", Shown(sb_ctx));
    }

    // Q12-E (T10-Q08): verified cross-language fragment recall across new longer sentences,
    // coverage-normalized piece boost cap, whole-sentence priority, and incognito/switch gates.
    {
      class RecallEngines : public test::FakeEngines {
       public:
        std::string Hiragana(std::string_view r) override {
          if (r == "ni") return "に";
          if (r == "ku") return "く";
          if (r == "i") return "い";
          return test::FakeEngines::Hiragana(r);
        }
        std::optional<std::vector<JapaneseSegment>> Japanese(
            const std::vector<JapaneseSpan>& spans, bool incognito) override {
          if (spans.size() >= 2 && spans[0].surface == "小山") {
            std::vector<JapaneseSegment> out;
            out.push_back({.reading = spans[0].reading, .pinned = true,
                           .words = {{spans[0].surface, spans[0].reading, 0}}});
            for (size_t i = 1; i < spans.size(); ++i) {
              if (spans[i].surface.empty() && spans[i].reading == "にいく") {
                out.push_back({.reading = "にいく", .pinned = false,
                               .words = {{"に行く", "にいく", 3200}}});
              } else if (spans[i].surface.empty() && spans[i].reading == "いく") {
                out.push_back({.reading = "いく", .pinned = false,
                               .words = {{"行く", "いく", 2400}}});
              } else {
                out.push_back({.reading = spans[i].reading, .pinned = !spans[i].surface.empty(),
                               .words = {{spans[i].surface.empty() ? spans[i].reading : spans[i].surface,
                                          spans[i].reading, 3500}}});
              }
            }
            return out;
          }
          return test::FakeEngines::Japanese(spans, incognito);
        }
      };
      RecallEngines rec_eng;
      // Without learning: `koyama` is absent from CrossLexicon, so `小山に行く` cannot appear.
      Coordinator rec_none(rec_eng, *lexicon);
      const Snapshot no_learn = rec_none.Convert("koyama ni iku", 1);
      Check(Place(no_learn, "小山に行く") < 0, "T10-Q08-absent-before-learning", Shown(no_learn));

      // With verified 3x-picked `koyama -> 小山` (`kLearnRecallable`), it generalizes into
      // `koyama ni iku` and enters Top 3 with `kLearned` set.
      Learned frag_learned;
      frag_learned.Upsert(LearnItem{
          .input = "koyama",
          .chosen = "小山",
          .adjust = -6000,
          .flags = kLearnRecallable,
          .target = static_cast<int8_t>(Lang::kJapanese),
          .typed = static_cast<int8_t>(Lang::kChinese),
          .origin = static_cast<int8_t>(Origin::kPinyinJa),
          .reading = "こやま",
      });
      Coordinator rec_with(rec_eng, *lexicon, Options{}, &frag_learned);
      const Snapshot with_learn = rec_with.Convert("koyama ni iku", 1);
      const int k_at = Place(with_learn, "小山に行く");
      Check(k_at >= 0 && k_at < 3 && (with_learn.candidates[k_at].flags & kLearned) != 0,
            "T10-Q08-cross-sentence-fragment-recalled-top3", Shown(with_learn));

      // Disabling `pinyin_to_japanese` blocks fragment recall completely.
      Options no_p2j;
      no_p2j.pinyin_to_japanese = false;
      Coordinator rec_gated(rec_eng, *lexicon, no_p2j, &frag_learned);
      Check(Place(rec_gated.Convert("koyama ni iku", 1), "小山に行く") < 0,
            "T10-Q08-switch-off-blocks-fragment-recall");

      // Incognito disables both fragment recall and personal boost completely (T12-C01).
      Options incog;
      incog.incognito = true;
      Coordinator rec_incog(rec_eng, *lexicon, incog, &frag_learned);
      Check(Place(rec_incog.Convert("koyama ni iku", 1), "小山に行く") < 0,
            "T10-Q08-incognito-blocks-fragment-recall");

      // Multi-piece boost is coverage-normalized and capped at `piece_personal_boost_cap`, and
      // whole-sentence evidence takes priority without double-counting pieces.
      Learned piece_cap;
      piece_cap.Upsert(LearnItem{.input = "tushuguan", .chosen = "図書館", .adjust = -6000});
      piece_cap.Upsert(LearnItem{.input = "book", .chosen = "本", .adjust = -6000});
      const Snapshot base_tb = coordinator.Convert("tushuguan book", 1);
      const Snapshot cap_tb = Coordinator(engines, *lexicon, Options{}, &piece_cap).Convert("tushuguan book", 1);
      Check(Get(base_tb, "図書館本").cost - Get(cap_tb, "図書館本").cost ==
                Options{}.costs.piece_personal_boost_cap,
            "T10-Q08-multi-piece-boost-capped");

      piece_cap.Upsert(LearnItem{.input = "tushuguanbook", .chosen = "図書館本", .adjust = -3000});
      const Snapshot whole_tb = Coordinator(engines, *lexicon, Options{}, &piece_cap).Convert("tushuguan book", 1);
      Check(Get(base_tb, "図書館本").cost - Get(whole_tb, "図書館本").cost == 3000,
            "T10-Q08-whole-sentence-priority-no-double-count");

      // Blocking a piece still removes the sentence even when the whole sentence was learned.
      piece_cap.Upsert(LearnItem{.input = "book", .chosen = "本", .adjust = kBlocked});
      const Snapshot blk_tb = Coordinator(engines, *lexicon, Options{}, &piece_cap).Convert("tushuguan book", 1);
      Check(Place(blk_tb, "図書館本") < 0, "T10-Q08-piece-block-overrides-whole-learning");
    }
  }
  return kotomo::mixed::test::Result();
}
