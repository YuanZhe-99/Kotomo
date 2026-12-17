#include "coordinator.h"

#include <algorithm>
#include <limits>
#include <unordered_map>

#include "decode.h"
#include "finish.h"
#include "input.h"
#include "lattice.h"
#include "propose.h"
#include "request.h"

namespace kotomo::mixed {

namespace {

/// Applies "original language first" (AGENTS.md, behavior contract): a cross-language candidate
/// never stands before every whole-input candidate written in the language its cross-language
/// pieces were typed in. The best such candidate moves just in front of it, wherever in the list
/// that is: `change` read as a Japanese word does not outrank the English word itself, while a
/// partial prefix candidate does not hijack a cross-language whole sentence (`chidai ni kai...`).
/// Notes: a cross-language candidate with no reading in the typed language stays where it is:
///   there is no original-language candidate to prefer. So does one the person's history moved
///   up (kLearned). The level decides how far cross-language goes; this runs below aggressive.
void OriginalLanguageFirst(std::vector<Candidate>* candidates) {
  // One pass per typed language: its best own candidate moves in front of the first
  // cross-language candidate typed in it.
  for (int lang = 0; lang < 3; ++lang) {
    const auto crossed = std::find_if(candidates->begin(), candidates->end(), [lang](const Candidate& c) {
      if (!(c.flags & kCross) || (c.flags & kLearned)) return false;
      return std::any_of(c.pieces.begin(), c.pieces.end(), [lang](const Piece& piece) {
        return (piece.origin == Origin::kPinyinJa || piece.origin == Origin::kEnJa) &&
               static_cast<int>(piece.typed) == lang;
      });
    });
    if (crossed == candidates->end()) continue;
    const auto original = std::find_if(crossed, candidates->end(), [lang](const Candidate& c) {
      return (c.flags & kSentence) && !(c.flags & kCross) && static_cast<int>(c.target) == lang;
    });
    const bool before = std::any_of(candidates->begin(), crossed, [lang](const Candidate& c) {
      return (c.flags & kSentence) && !(c.flags & kCross) && static_cast<int>(c.target) == lang;
    });
    if (!before && original != candidates->end()) std::rotate(crossed, original, original + 1);
  }
}

}  // namespace

Snapshot Coordinator::Convert(std::string_view composition, uint64_t generation,
                              std::span<const Piece> locks) {
  Snapshot snapshot{.generation = generation, .stage = 0, .input = {}, .cursor = 0,
                    .candidates = {}};
  const auto input = ParseInput(composition);
  if (!input) {
    // Still the app's composition, cut to what the snapshot can address.
    snapshot.input = std::string(composition.substr(0, kMaxInput));
    snapshot.cursor = static_cast<uint16_t>(snapshot.input.size());
    return snapshot;
  }
  snapshot.input = input->raw;
  snapshot.cursor = static_cast<uint16_t>(input->raw.size());

  Lattice lattice(input->size());
  for (const Piece& lock : locks) {
    // Byte offsets back to letter positions; the proposers then add nothing over the span.
    const auto begin = std::find(input->offset.begin(), input->offset.end() - 1, lock.begin);
    const auto last = std::find(input->offset.begin(), input->offset.end() - 1, lock.end - 1);
    if (lock.begin >= lock.end || begin == input->offset.end() - 1 || last == input->offset.end() - 1) continue;
    lattice.Lock(begin - input->offset.begin(), last - input->offset.begin() + 1, lock);
  }
  ProposePinyin(*input, engines_, options_, &lattice);
  ProposeJapanese(*input, engines_, options_, &lattice);
  ProposeEnglish(*input, engines_, options_, &lattice);
  ProposeCross(*input, lexicon_, options_, &lattice);

  std::vector<Candidate> found;
  bool cut = false;  // whether a fuller conversion (Options::Full) would list more
  const auto wanted = [this](Lang lang) { return options_.targets[static_cast<int>(lang)]; };
  std::vector<Path> chinese_paths;
  if (wanted(Lang::kChinese)) {
    chinese_paths = Decode(lattice, Lang::kChinese, options_);
    for (const Path& path : chinese_paths) {
      FinishChinese(*input, path, engines_, options_, &found, &cut);
    }
  }
  if (wanted(Lang::kJapanese)) {
    for (const Path& path : Decode(lattice, Lang::kJapanese, options_)) {
      FinishJapanese(*input, path, engines_, options_, &found);
    }
  }
  if (wanted(Lang::kEnglish)) {
    for (const Path& path : Decode(lattice, Lang::kEnglish, options_)) {
      FinishEnglish(*input, path, &found);
    }
  }
  if (wanted(Lang::kChinese) && locks.empty()) {
    FinishChinesePrefixes(*input, lattice, chinese_paths, engines_, options_, &found, &cut);
  }

  for (Candidate& candidate : found) candidate.cost += options_.bias[static_cast<int>(candidate.target)];
  if (learned_ != nullptr && !learned_->empty()) {
    // Capture best whole-input cost per language before personal adjustments so Stage-0 and
    // Stage-1 recall anchor to the same baseline instead of being buried by linear rank penalties (T10-L02).
    int32_t same_lang_best[3] = {std::numeric_limits<int32_t>::max(),
                                 std::numeric_limits<int32_t>::max(),
                                 std::numeric_limits<int32_t>::max()};
    int32_t overall_best = std::numeric_limits<int32_t>::max();
    for (const Candidate& c : found) {
      if (!(c.flags & kSentence)) continue;
      const int t = static_cast<int>(c.target);
      if (t >= 0 && t < 3) same_lang_best[t] = std::min(same_lang_best[t], c.cost);
      overall_best = std::min(overall_best, c.cost);
    }
    const auto normalize = [](std::string_view typed, std::string* key, std::string* pattern) {
      key->clear();
      pattern->clear();
      key->reserve(typed.size());
      pattern->reserve(typed.size());
      for (const char c : typed) {
        if (c >= 'A' && c <= 'Z') {
          const char lo = static_cast<char>(c - 'A' + 'a');
          key->push_back(lo);
          pattern->push_back(lo);
        } else if (c >= 'a' && c <= 'z') {
          key->push_back(c);
          pattern->push_back(c);
        } else if (c == '\'' || c == ' ') {
          pattern->push_back(c);
        }
      }
    };
    const auto anchor_cost = [&](const LearnItem& item) -> std::optional<int32_t> {
      if (overall_best == std::numeric_limits<int32_t>::max()) return std::nullopt;
      const int32_t lang_best =
          (item.target >= 0 && item.target < 3 && same_lang_best[item.target] < std::numeric_limits<int32_t>::max())
              ? same_lang_best[item.target]
              : overall_best;
      if (item.flags & kLearnPinned) return std::min(lang_best, overall_best) - 10000;
      const int32_t delta = std::clamp<int32_t>(3000 + static_cast<int32_t>(item.adjust) / 3, -500, 4000);
      return lang_best + delta;
    };
    const auto switch_allows = [&](const LearnItem& item) -> bool {
      if (item.target < 0 || item.target > 2 || !options_.targets[item.target]) return false;
      if (item.typed < 0 || item.typed > 2 || item.origin < 0 || item.origin > 5) return false;
      const auto origin = static_cast<Origin>(item.origin);
      if (origin == Origin::kPinyinJa && !options_.pinyin_to_japanese) return false;
      if (origin == Origin::kEnJa && !options_.english_to_kanji && !options_.english_to_katakana) return false;
      return true;
    };
    std::string whole_norm, whole_pattern;
    normalize(input->raw, &whole_norm, &whole_pattern);
    const std::span<const LearnItem> whole_entries = learned_->ForInput(whole_norm);

    // The whole input's reading, and each piece's when there are several.
    const auto adjust = [this, &normalize](std::string_view typed, std::string_view text) -> int32_t {
      std::string key, pattern;
      normalize(typed, &key, &pattern);
      return learned_->Adjust(key, text, pattern);
    };
    std::erase_if(found, [&](Candidate& candidate) {
      const bool is_whole = (candidate.flags & kSentence) != 0;
      const std::string_view whole_key =
          !is_whole && !candidate.pieces.empty()
              ? std::string_view(input->raw).substr(0, candidate.pieces.back().end)
              : std::string_view(input->raw);
      int32_t total = adjust(whole_key, candidate.text);
      bool blocked = total == kBlocked;
      if (candidate.pieces.size() > 1) {
        for (const Piece& piece : candidate.pieces) {
          if (piece.locked) continue;  // the person chose it here; history has no say
          const int32_t one = adjust(std::string_view(input->raw).substr(piece.begin, piece.end - piece.begin), piece.text);
          blocked = blocked || one == kBlocked;
          total += one;
        }
      }
      if (blocked) return true;
      candidate.cost += total;
      // Default-only accepts max out at -450 and never unlock kLearned cross-language override (T10-L03).
      if (total <= -800) candidate.flags |= kLearned;
      // Keep Stage-1 rank aligned with Stage-0 recalled cost for recallable/pinned whole words.
      if (is_whole && locks.empty() && !whole_entries.empty()) {
        for (const LearnItem& item : whole_entries) {
          if (item.chosen != candidate.text) continue;
          if (!(item.flags & (kLearnRecallable | kLearnPinned))) break;
          if ((item.flags & kLearnRawPattern) && item.raw_pattern != whole_pattern) break;
          if (const auto anchored = anchor_cost(item)) {
            candidate.cost = std::min(candidate.cost, *anchored);
            candidate.flags |= kLearned;
          }
          break;
        }
      }
      return false;
    });

    // T10-L02: recall up to 4 verified whole-word entries missing from Stage-0 cutoff.
    if (locks.empty() && !whole_entries.empty() && overall_best < std::numeric_limits<int32_t>::max()) {
      std::vector<const LearnItem*> candidates_to_recall;
      for (const LearnItem& item : whole_entries) {
        if (item.adjust == kBlocked) continue;
        if (!(item.flags & kLearnRecallable)) continue;
        if ((item.flags & kLearnRawPattern) && item.raw_pattern != whole_pattern) continue;
        if (!switch_allows(item)) continue;
        const bool present = std::any_of(found.begin(), found.end(), [&](const Candidate& c) {
          return (c.flags & kSentence) && c.text == item.chosen;
        });
        if (!present) candidates_to_recall.push_back(&item);
      }
      std::stable_sort(candidates_to_recall.begin(), candidates_to_recall.end(),
                       [](const LearnItem* a, const LearnItem* b) {
                         const bool ap = (a->flags & kLearnPinned) != 0;
                         const bool bp = (b->flags & kLearnPinned) != 0;
                         if (ap != bp) return ap;
                         return a->adjust < b->adjust;
                       });
      constexpr size_t kMaxRecalled = 4;
      if (candidates_to_recall.size() > kMaxRecalled) candidates_to_recall.resize(kMaxRecalled);
      for (const LearnItem* item : candidates_to_recall) {
        const auto anchored = anchor_cost(*item);
        if (!anchored) continue;
        const auto origin = static_cast<Origin>(item->origin);
        const bool is_cross = origin == Origin::kPinyinJa || origin == Origin::kEnJa;
        found.push_back(Candidate{
            .text = item->chosen,
            .target = static_cast<Lang>(item->target),
            .cost = *anchored,
            .flags = static_cast<uint8_t>(kSentence | kLearned | (is_cross ? kCross : 0)),
            .pieces = {Piece{
                .begin = 0,
                .end = static_cast<uint16_t>(input->raw.size()),
                .text = item->chosen,
                .reading = item->reading.empty() ? whole_norm : item->reading,
                .typed = static_cast<Lang>(item->typed),
                .origin = origin,
                .pinned = is_cross,
                .locked = false,
            }},
        });
      }
    }
  }
  // T09-P01: a learned or pinned prefix must never overtake a whole-input candidate.
  int32_t best_whole = std::numeric_limits<int32_t>::max();
  for (const Candidate& candidate : found) {
    if (candidate.flags & kSentence) best_whole = std::min(best_whole, candidate.cost);
  }
  std::stable_sort(found.begin(), found.end(),
                   [](const Candidate& a, const Candidate& b) { return a.cost < b.cost; });
  if (best_whole < std::numeric_limits<int32_t>::max()) {
    const int32_t margin = options_.costs.chinese_prefix_margin;
    const int32_t floor = best_whole > std::numeric_limits<int32_t>::max() - margin
                              ? std::numeric_limits<int32_t>::max()
                              : best_whole + margin;
    for (Candidate& candidate : found) {
      if (!(candidate.flags & kSentence) && candidate.cost < floor) candidate.cost = floor;
    }
    std::stable_sort(found.begin(), found.end(),
                     [](const Candidate& a, const Candidate& b) { return a.cost < b.cost; });
  }
  std::unordered_map<std::string, size_t> seen;
  for (Candidate& candidate : found) {
    const auto existing = seen.find(candidate.text);
    if (existing != seen.end()) {
      Candidate& kept = snapshot.candidates[existing->second];
      if ((kept.flags & kSentence) && (candidate.flags & kSentence) &&
          ((kept.target == Lang::kChinese && candidate.target == Lang::kJapanese) ||
           (kept.target == Lang::kJapanese && candidate.target == Lang::kChinese))) {
        kept.flags |= kSharedZhJa;
      }
      continue;
    }
    if (snapshot.candidates.size() == options_.candidates) {
      cut = true;
      continue;
    }
    seen.emplace(candidate.text, snapshot.candidates.size());
    snapshot.candidates.push_back(std::move(candidate));
  }
  if (options_.level != Level::kAggressive) OriginalLanguageFirst(&snapshot.candidates);
  snapshot.more = cut;
  return snapshot;
}

}  // namespace kotomo::mixed
