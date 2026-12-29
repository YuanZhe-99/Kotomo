// The coordinator's options and prior costs (PLAN.md §5.3). The costs are global constants for
// every input, never set for one corpus line (PLAN.md §13.3).

#ifndef KOTOMO_CORE_MIXED_OPTIONS_H_
#define KOTOMO_CORE_MIXED_OPTIONS_H_

#include <atomic>
#include <cstddef>
#include <cstdint>
#include <span>
#include <string>
#include <string_view>
#include <utility>

#include "calibration.h"

namespace kotomo::mixed {

/// Cost adjustment per language weight step and the default Chinese preference in Mixed mode.
constexpr int32_t kWeightStep = 40;
constexpr int32_t kDefaultChineseWeight = 5;

/// Lock-free cooperative cancellation token checked during `Command::kRefine` (PLAN.md §9.12
/// Q12-F, T15-Q01).
/// Notes: `counter` is incremented atomically from the UI/service thread when a newer key arrives;
///   cancellation triggers once `counter->load(std::memory_order_relaxed) > threshold`.
struct CancelToken {
  const std::atomic<uint64_t>* counter = nullptr;
  uint64_t threshold = 0;

  /// Returns true when a newer key has superseded this refinement pass.
  bool Cancelled() const {
    return counter != nullptr && counter->load(std::memory_order_relaxed) > threshold;
  }
};

/// The prior costs, in Mozc's cost units (500 × −ln p), so Mozc's own costs add to them directly.
///
/// Notes: provisional values for spike S6, set once against the whole conversion corpus. PLAN.md
/// §5.3's per-language calibration (fitted, stored in the lexicon metadata) replaces them in P2.
struct Costs {
  int32_t pinyin_syllable = 1000;   // one syllable of a Chinese run
  int32_t fuzzy = 3000;             // on top, a syllable reached only through a rule or correction
  int32_t chinese_rank = 2500;      // each place further down librime's list when weights are absent
  int32_t chinese_weight_base = 9000;   // librime phrase -weight_milli baseline (common words pay 0)
  int32_t chinese_composed_base = 10500;  // per-syllable -weight_milli baseline for composed sentences
  int32_t chinese_weight_scale = 350;   // cost units per nat above baseline (T10-Q02)
  int32_t chinese_rank_weighted = 2200; // intra-run spacing when librime weights are present
  int32_t chinese_composed = 4000;  // a run librime has no entry for and composes from words
  int32_t chinese_prefix = 7600;    // floor cost of a leading Chinese prefix candidate
  int32_t chinese_prefix_margin = 500;  // margin above the best whole Chinese sentence cost
  int32_t unfinished = 3500;        // on top, a last syllable still being typed (`shur`) or abbreviated (`di'ka'n`)
  int32_t pending = 3000;           // letters that begin a kana, kept as typed after a Japanese
                                    // sentence (`shur` → しゅ + r)
  int32_t kana = 2200;              // decoding estimate for one kana edge; Mozc's cost replaces it
  int32_t doubled_n = 200;          // on top, ん typed nn (so n + ni wins over nn + i)
  int32_t japanese_bias = 0;        // added to Mozc's cost of a free run
  int32_t english_base = 800;       // an English word of the highest probability
  int32_t english_step = 25;        // each probability step below 255
  int32_t english_min_probability = 80;  // rarer words are not proposed
  int32_t english_short_probability = 150;  // the floor for two or three letters inside an input
  int32_t english_recased = 800;         // on top, a spelling in another case than typed
  int32_t english_correction = 4600;     // on top, LatinIME spelling correction / completion (T08-Q01)
  int32_t english_suggest_min_score = 180000;    // minimum LatinIME score for whole-input suggestions
  int32_t english_suggest_inner_score = 320000;  // minimum LatinIME score for in-sentence tokens
  // A cross-language word costs Mozc's word cost of it, plus what Mozc's connection costs add
  // to a word on average (a pinned word reports none), plus the direction's penalty.
  int32_t japanese_word = 1500;          // the connection share of a pinned Japanese word
  int32_t pinyin_to_japanese = 500;      // the penalty for a pinyin span read as a Japanese word
  int32_t english_to_japanese = 500;     // the penalty for an English word read as a Japanese word
  int32_t english_plural_stem = 350;     // on top, English → Japanese reached via a singular stem
  int32_t transliteration = 3000;        // on top, a made-up katakana spelling
  int32_t cross_deriv_polyphone = 600;   // on top, low-confidence polyphone/weak cross derivation (T10-Q04)
  int32_t cross_dependent_pos = 1200;    // on top, dependent/affix POS cross entry (T10-Q04)
  int32_t cross_person_in_sentence = 900;  // on top, person-name cross entry inside a longer input
  int32_t cross_margin_whole = 3500;     // adaptive cost margin above best per span (whole input)
  int32_t cross_margin_inside = 2500;    // adaptive cost margin above best per span (in-sentence)
  int32_t kana_echo = 3000;              // per unknown kana echoed unchanged by Mozc (cost <= 1)
  int32_t english_in_chinese = 1500;     // an English word kept in a Chinese sentence
  int32_t english_in_japanese = 4000;    // an English word kept in a Japanese sentence
  int32_t japanese_fuzzy = 1500;         // on top, a reading reached through a Japanese fuzzy rule
  int32_t particle = 1200;               // は, を or へ typed wa, o or e
  int32_t particle_non_noun = 800;       // on top, particle after non-nominal cross POS (T10-Q05)
  int32_t language_switch = 500;         // between spans typed in different languages
  int32_t language_switch_hinted = 150;  // reduced switch penalty at an explicit space/apostrophe
  int32_t repeated_switch = 3200;        // escalating penalty per extra unspaced switch (Zh->En->Zh)
  int32_t short_english_unspaced = 2500; // interior <=2-letter lowercase EN without spaces on both sides
  int32_t echo_suppress_floor = 4500;    // minimum margin pushing unknown kana echo behind real words
  int32_t original_lang_max_gap = 4500;  // max cost gap for OriginalLanguageFirst promotion (T10-Q06)
  int32_t crossed_hint = 2500;           // a span that runs across a delimiter the person typed
  int32_t key_correction = 2500;         // a reading that takes one key for its neighbour
  int32_t key_correction_step = 20;      // on top, each unit the touch was nearer its own key
  int32_t context = 300;                 // off the language the text before the cursor is in
  // Sentence-level internal piece-to-piece collocations and normalized piece learning (Q12-E).
  int32_t internal_colloc_step = 18;     // per KCOL weight unit (weight >= 80) across pieces[k-1]->pieces[k]
  int32_t internal_colloc_max = 2200;    // cap per CJK/JA internal piece boundary (T10-Q07)
  int32_t internal_bigram_step = 8;      // per LatinIME EnglishBigram unit across adjacent EN pieces
  int32_t internal_bigram_max = 1600;    // cap per English internal piece boundary (T10-Q07)
  int32_t internal_colloc_cap = 3600;    // total internal collocation lift cap per candidate
  int32_t piece_personal_boost_cap = 4500;   // max coverage-normalized piece personal boost (T10-Q08)
  int32_t piece_personal_demote_cap = 6000;  // max piece-level personal demotion
};

/// Chooses how strongly cross-language candidates compete (PLAN.md §2.3).
enum class Level : uint8_t { kConservative, kBalanced, kAggressive };

/// Maximum short pinyin readings inspected for a preceding collocation before truncation.
inline constexpr size_t kContextRecall = 48;

/// Holds the coordinator's options; every cross-language conversion has its own switch.
struct Options {
  Level level = Level::kBalanced;
  bool pinyin_to_japanese = true;   // a kanji word typed by its Chinese reading
  bool pinyin_to_katakana = true;   // a katakana equivalent of a Chinese word
  bool english_to_kanji = true;     // an English word read as the Japanese word that means it
  bool english_to_katakana = true;  // an English word read as its katakana loanword
  bool transliteration = true;      // with english_to_katakana: made-up katakana spellings too
  bool whole_sentence = true;       // false: a cross-language word only for the whole input
  bool abbreviation = true;         // a syllable typed by its initial alone (`tq` → 天气)
  bool pinyin_correction = true;    // bounded one-edit fallback in the refined list
  uint16_t japanese_fuzzy = 0;      // the Japanese fuzzy rules in force, JapaneseFuzzy bits
                                    // (fuzzy_kana.h); none by default
  bool incognito = false;           // the field must leave no trace: Mozc converts incognito
  // The languages candidates are written in, indexed by Lang. Mixed mode asks for all three;
  // Japanese mode asks for Japanese only and takes the cross-language candidates (PLAN.md §2.3).
  bool targets[3] = {true, true, true};
  // What each target language's candidates cost on top (the per-language weights of PLAN.md
  // §2.3): 0 at the default weight, negative for a language the person wants more of.
  int32_t bias[3] = {0, 0, 0};      // indexed by Lang (user manual weights; never overwritten)
  // Dynamic context-driven language bias (negative favors language; scaled by input ambiguity
  // inside Coordinator; zero when incognito or no context, T10-C02).
  int32_t context_bias[3] = {0, 0, 0};
  // Confirmed text immediately before the composition (empty when incognito, T10-C01, T10-C04).
  std::string context_text;
  // Borrowed for one conversion only. Delimiters have slots so raw byte offsets stay valid.
  std::span<const std::pair<int16_t, int16_t>> touches;
  bool contextual_chinese = false;  // set only when the index contains matching continuations
  size_t beam = 16;             // partial paths kept per position (expands up to 32 at high ambiguity)
  size_t paths = 8;             // whole paths finished per target language
  size_t stage0_japanese_paths = 1;  // when > 1, structurally diverse Japanese paths in Stage 0 (T10-Q05)
  size_t stage0_chinese_paths = 1;   // when > 1, structurally diverse Chinese paths in Stage 0 (T10-Q05)
  size_t cross_words = 5;       // adaptive upper cap per span for Pinyin→Ja and semantic En→Ja (T10-Q04)
  size_t cross_loanwords = 3;   // adaptive upper cap per span for katakana loanwords (T10-Q04)
  size_t alternatives = 6;      // engine alternatives listed when one run covers the whole input
  size_t candidates = 20;       // candidates in a snapshot
  Costs costs;
  CalibrationTable calibration = DefaultCalibration();

  /// Selects the switch for a dictionary or learned pinyin translation. Each such surface is
  /// entirely kanji or entirely katakana, so the first UTF-8 character distinguishes them.
  bool AllowsPinyin(std::string_view surface) const {
    if (pinyin_to_japanese == pinyin_to_katakana) return pinyin_to_japanese;
    const auto first = surface.substr(0, 3);
    return first >= "ァ" && first <= "ヺ" ? pinyin_to_katakana : pinyin_to_japanese;
  }

  /// Returns: these options with the list sizes of the full answer (kRefine, feedback A9): every
  ///   candidate found, and as many conversions of a whole-input pinyin run as librime has, so
  ///   Mixed mode reaches every character Chinese mode does.
  /// Notes: the first answer keeps the small numbers above; the full one is never on the key path.
  Options Full() const {
    Options full = *this;
    full.alternatives = 1500;
    full.candidates = 2000;
    return full;
  }

  /// Returns: `cost` scaled by the level: doubled when conservative, halved when aggressive.
  /// Inputs: one of the cross-language penalties.
  int32_t Cross(int32_t cost) const {
    return level == Level::kConservative ? cost * 2 : level == Level::kAggressive ? cost / 2 : cost;
  }
};

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_OPTIONS_H_
