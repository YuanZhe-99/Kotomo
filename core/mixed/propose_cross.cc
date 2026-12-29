#include <algorithm>
#include <string>
#include <vector>

#include "propose.h"

namespace kotomo::mixed {
namespace {

/// The longest English key that is read as Japanese only when it is the whole input.
constexpr size_t kShortKey = 3;

/// Decides whether the switches let an entry in.
bool Enabled(const CrossEntry& entry, const Options& options) {
  switch (entry.kind) {
    case CrossClass::kPinyin: return options.AllowsPinyin(entry.surface);
    case CrossClass::kSemantic: return options.english_to_kanji;
    case CrossClass::kLoanword: return options.english_to_katakana;
    case CrossClass::kTransliteration: return options.english_to_katakana && options.transliteration;
  }
  return false;
}

/// Returns: true if `seen` already contains `surface`, otherwise records it and returns false.
bool SeenSurface(std::string_view surface, std::vector<std::string>* seen) {
  for (const std::string& prev : *seen) {
    if (prev == surface) return true;
  }
  seen->emplace_back(surface);
  return false;
}

/// Returns the extra confidence penalty for a KOLX v2 cross-language entry (T10-Q04).
/// Notes: high-confidence common entries (`deriv_tier <= 1`, normal POS) pay 0 so default costs
///   stay unchanged; weak derivations, dependent POS and in-sentence person names pay extra.
int32_t QualityPenalty(const CrossEntry& entry, bool whole, const Costs& costs) {
  int32_t extra = 0;
  if (entry.kind != CrossClass::kTransliteration && entry.deriv_tier >= 3) {
    extra += costs.cross_deriv_polyphone;
  }
  if (entry.pos == CrossPos::kDependent) {
    extra += costs.cross_dependent_pos;
  } else if (!whole && entry.pos == CrossPos::kPersonName) {
    extra += costs.cross_person_in_sentence;
  }
  return extra;
}

/// Tracks adaptive per-bucket counts and best cost so a span admits up to its cap within the
/// cost margin without fixed-count truncation dropping a competitive 4th/5th meaning (T10-Q04).
struct SpanBudget {
  size_t semantic = 0, loanword = 0, translit = 0, pinyin = 0;
  int32_t best_semantic = -1, best_loanword = -1, best_pinyin = -1;
};

/// Adds cross-language edges of `kind` for one span's entries, deduplicated by surface within
/// `seen` using KOLX v2 in-sentence gating and cost-margin adaptive pruning (T10-Q04).
/// Inputs: `whole` is true when the span is the whole input; `delimited` is true when the span is
///   whole or bounded on both sides by explicit user delimiters; `extra_cost` adds to each entry
///   (e.g. plural-stem fallback or fuzzy English correction penalty).
/// Returns: whether any `CrossClass::kLoanword` entry was added for this span.
bool AddEntries(const std::vector<CrossEntry>& entries, EdgeKind kind, size_t begin, size_t end,
                bool whole, bool delimited, int32_t hint_cost, int32_t extra_cost, bool fuzzy,
                const Options& options, std::vector<std::string>* seen, SpanBudget* budget,
                Lattice* lattice) {
  const Costs& costs = options.costs;
  const int32_t margin = whole ? costs.cross_margin_whole : costs.cross_margin_inside;
  const size_t min_keep = whole ? 2 : 1;
  const size_t pinyin_cap = whole ? options.cross_words : std::min<size_t>(options.cross_words, 4);
  const size_t semantic_cap =
      whole ? options.cross_words : std::min<size_t>(options.cross_words, 3);
  const size_t loanword_cap =
      whole ? options.cross_loanwords : std::min<size_t>(options.cross_loanwords, 2);

  for (const CrossEntry& entry : entries) {
    if (!Enabled(entry, options)) continue;
    // Gate unspaced in-sentence spans by KOLX v2 `kCrossInSentence` and POS so surnames, rare
    // proper nouns, affixes, weak glosses and low-confidence polyphones stay out of chance splits.
    if (!whole && entry.pos == CrossPos::kDependent) continue;
    if (!delimited && !(entry.flags & kCrossInSentence)) continue;

    if (kind == EdgeKind::kPinyinJa) {
      if (entry.syllables == 1 && !whole) continue;
      if (budget->pinyin >= pinyin_cap) break;
      if (budget->pinyin >= min_keep && budget->best_pinyin >= 0 &&
          entry.cost > budget->best_pinyin + margin) {
        break;
      }
    } else {
      switch (entry.kind) {
        case CrossClass::kSemantic:
          if (budget->semantic >= semantic_cap) continue;
          if (budget->semantic >= min_keep && budget->best_semantic >= 0 &&
              entry.cost > budget->best_semantic + margin) {
            continue;
          }
          break;
        case CrossClass::kLoanword:
          if (budget->loanword >= loanword_cap) continue;
          if (budget->loanword >= min_keep && budget->best_loanword >= 0 &&
              entry.cost > budget->best_loanword + margin) {
            continue;
          }
          break;
        case CrossClass::kTransliteration:
          if (budget->loanword > 0 || budget->translit >= 1) continue;
          break;
        case CrossClass::kPinyin:
          continue;
      }
    }
    if (SeenSurface(entry.surface, seen)) continue;
    const bool made_up = entry.kind == CrossClass::kTransliteration;
    const int32_t penalty =
        (kind == EdgeKind::kPinyinJa ? costs.pinyin_to_japanese : costs.english_to_japanese) +
        (made_up ? costs.transliteration : 0);
    const int32_t quality = QualityPenalty(entry, whole, costs);
    lattice->Add({.begin = static_cast<uint16_t>(begin),
                  .end = static_cast<uint16_t>(end),
                  .kind = kind,
                  .cost = entry.cost + costs.japanese_word + options.Cross(penalty) + hint_cost +
                          extra_cost + quality,
                  .fuzzy = fuzzy,
                  .transliteration = made_up,
                  .pos = entry.pos,
                  .cross_common = entry.common_tier,
                  .cross_deriv = entry.deriv_tier,
                  .cross_flags = entry.flags,
                  .base_cost = static_cast<uint16_t>(std::clamp(entry.base_cost, 0, 65535)),
                  .text = std::string(entry.surface),
                  .reading = std::string(entry.reading)});
    if (kind == EdgeKind::kPinyinJa) {
      if (budget->best_pinyin < 0) budget->best_pinyin = entry.cost;
      ++budget->pinyin;
    } else if (entry.kind == CrossClass::kSemantic) {
      if (budget->best_semantic < 0) budget->best_semantic = entry.cost;
      ++budget->semantic;
    } else if (entry.kind == CrossClass::kLoanword) {
      if (budget->best_loanword < 0) budget->best_loanword = entry.cost;
      ++budget->loanword;
    } else if (entry.kind == CrossClass::kTransliteration) {
      ++budget->translit;
    }
  }
  return budget->loanword > 0;
}

/// Appends candidate singular stems for common English plurals (length >= 4) without allocating
/// when none applies.
void PluralStems(std::string_view key, std::vector<std::string>* out) {
  out->clear();
  if (key.size() < 4 || key.back() != 's') return;
  if (key.size() >= 5 && key.ends_with("ies")) {
    std::string stem(key.substr(0, key.size() - 3));
    stem.push_back('y');
    out->push_back(std::move(stem));
    return;
  }
  if (key.ends_with("ss") || key.ends_with("us") || key.ends_with("is")) return;
  if (key.ends_with("es") && key.size() >= 4) {
    out->emplace_back(key.substr(0, key.size() - 1));
    if (key.size() >= 4) out->emplace_back(key.substr(0, key.size() - 2));
    return;
  }
  out->emplace_back(key.substr(0, key.size() - 1));
}

}  // namespace

void ProposeCross(const Input& input, const CrossLexicon& lexicon, const Options& options,
                  Lattice* lattice, size_t min_end) {
  const bool english = options.english_to_kanji || options.english_to_katakana;
  const bool pinyin = options.pinyin_to_japanese || options.pinyin_to_katakana;
  if (!pinyin && !english) return;
  const std::string_view letters = input.letters;
  std::vector<CrossEntry> entries;
  std::vector<std::string> seen;
  std::vector<std::string> stems;
  const size_t max_key = lexicon.longest_key();
  const size_t start_begin = min_end > max_key ? min_end - max_key : 0;
  for (size_t begin = start_begin; begin < input.size(); ++begin) {
    const size_t longest = std::min(input.size() - begin, max_key);
    const size_t start_len = std::max<size_t>(1, min_end > begin ? min_end - begin : 1);
    for (size_t length = start_len; length <= longest; ++length) {
      const size_t end = begin + length;
      const bool whole = begin == 0 && end == input.size();
      if (!whole && !options.whole_sentence) continue;
      const bool left_bound = begin == 0 || input.hint[begin];
      const bool right_bound = end == input.size() || input.hint[end];
      const bool delimited = whole || (left_bound && right_bound && input.HintsInside(begin, end) == 0);
      const std::string_view key = letters.substr(begin, length);
      const int32_t hint_cost = options.costs.crossed_hint * input.HintsInside(begin, end);
      if (pinyin) {
        lexicon.PinyinJa(key, &entries);
        seen.clear();
        SpanBudget budget;
        AddEntries(entries, EdgeKind::kPinyinJa, begin, end, whole, delimited, hint_cost, 0, false,
                   options, &seen, &budget, lattice);
      }
      // Two or three letters inside a longer input are far more often a chance split than an
      // English word meant as Japanese (`fune` is not fun + へ): only the whole input may be
      // one, as for the English proposer's short words and the one-syllable pinyin keys.
      if (english && length > 1 && (whole || length > kShortKey)) {
        lexicon.EnJa(key, &entries);
        seen.clear();
        SpanBudget budget;
        AddEntries(entries, EdgeKind::kEnJa, begin, end, whole, delimited, hint_cost, 0, false,
                   options, &seen, &budget, lattice);
        if (budget.loanword == 0 && length >= 4 && options.english_to_katakana) {
          PluralStems(key, &stems);
          for (const std::string& stem : stems) {
            lexicon.EnJa(stem, &entries);
            AddEntries(entries, EdgeKind::kEnJa, begin, end, whole, delimited, hint_cost,
                       options.costs.english_plural_stem, false, options, &seen, &budget, lattice);
            if (budget.loanword > 0) break;
          }
        }
      }
    }
  }
  // Q12-B (T08-Q01): feed high-confidence corrected whole-input English words into En->Ja
  // loanword lookup (`coffe` -> `coffee` -> `コーヒー`) marked fuzzy.
  if (english && input.size() >= 3 && input.HintsInside(0, input.size()) == 0) {
    std::vector<std::string> fuzzy_english;
    for (const Edge& edge : lattice->From(0)) {
      if (edge.end != input.size() || edge.kind != EdgeKind::kEnglish || !edge.fuzzy) continue;
      if (edge.text.find(' ') != std::string::npos) continue;
      std::string lower = edge.text;
      for (char& c : lower) {
        if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
      }
      if (std::find(fuzzy_english.begin(), fuzzy_english.end(), lower) == fuzzy_english.end()) {
        fuzzy_english.push_back(std::move(lower));
        if (fuzzy_english.size() >= 2) break;
      }
    }
    for (const std::string& key : fuzzy_english) {
      lexicon.EnJa(key, &entries);
      seen.clear();
      SpanBudget budget;
      AddEntries(entries, EdgeKind::kEnJa, 0, input.size(), /*whole=*/true, /*delimited=*/true, 0,
                 options.costs.english_correction, /*fuzzy=*/true, options, &seen, &budget,
                 lattice);
    }
  }
}

}  // namespace kotomo::mixed
