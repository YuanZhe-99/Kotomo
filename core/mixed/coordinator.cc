#include "coordinator.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <unordered_map>

#include "decode.h"
#include "finish.h"
#include "input.h"
#include "lattice.h"
#include "propose.h"
#include "request.h"

namespace kotomo::mixed {

const char* FailureCauseName(FailureCause cause) {
  switch (cause) {
    case FailureCause::kNone: return "none";
    case FailureCause::kLatticeMissingEdge: return "lattice_missing_edge";
    case FailureCause::kBeamPruned: return "beam_pruned";
    case FailureCause::kFinishTruncated: return "finish_truncated";
    case FailureCause::kRankedTooLow: return "ranked_too_low";
    case FailureCause::kDisplayReranked: return "display_reranked";
    case FailureCause::kNegativeTooHigh: return "negative_too_high";
  }
  return "none";
}

namespace {

/// Returns whether `text` matches any expected surface in `wanted`.
bool MatchesWanted(std::string_view text, const std::vector<std::string>& wanted) {
  return std::find(wanted.begin(), wanted.end(), text) != wanted.end();
}

/// Checks whether finishing `path` with expanded per-segment engine limits can produce any text
/// in `wanted` (diagnostic only, never called on the key path).
bool ExpandedChineseHits(const Path& path, Engines& engines,
                         const std::vector<std::string>& wanted) {
  std::vector<std::string> partial = {""};
  constexpr size_t kMaxCombo = 256;
  for (size_t i = 0; i < path.edges.size();) {
    const Edge& first = *path.edges[i];
    std::vector<std::string> pieces;
    if (first.locked != nullptr || first.kind != EdgeKind::kPinyin) {
      pieces.push_back(first.text);
      ++i;
    } else {
      std::string syllables;
      size_t end = i;
      for (; end < path.edges.size() && path.edges[end]->kind == EdgeKind::kPinyin; ++end) {
        if (!syllables.empty()) syllables += '\'';
        syllables += path.edges[end]->text;
      }
      const auto words = engines.Chinese(syllables, 32);
      if (words.empty()) return false;
      for (const ChineseWord& w : words) pieces.push_back(w.text);
      i = end;
    }
    std::vector<std::string> next;
    for (const std::string& prefix : partial) {
      for (const std::string& p : pieces) {
        next.push_back(prefix + p);
        if (next.size() >= kMaxCombo) break;
      }
      if (next.size() >= kMaxCombo) break;
    }
    partial = std::move(next);
  }
  for (const std::string& s : partial) {
    if (MatchesWanted(s, wanted)) return true;
  }
  return false;
}

/// Checks whether finishing a Japanese `path` while allowing per-segment N-best combinations can
/// produce any text in `wanted` (diagnostic only, never called on the key path).
bool ExpandedJapaneseHits(const Input& input, const Path& path, Engines& engines,
                          const Options& options, const std::vector<std::string>& wanted) {
  std::vector<std::string> partial = {""};
  constexpr size_t kMaxCombo = 256;
  const auto is_outside = [](const Edge& e) {
    if (e.kind == EdgeKind::kPending) return true;
    if (e.kind != EdgeKind::kKana && e.reading.empty()) {
      if (e.text.empty() || e.text.find_first_of(":\t\r\n") != std::string::npos) return true;
    }
    return false;
  };
  for (size_t i = 0; i < path.edges.size();) {
    const Edge& edge = *path.edges[i];
    if (is_outside(edge)) {
      const std::string text = edge.locked != nullptr ? edge.locked->text : edge.text;
      for (std::string& s : partial) s += text;
      ++i;
      continue;
    }
    size_t end = i;
    std::vector<JapaneseSpan> spans;
    bool free_run = false;
    for (; end < path.edges.size() && !is_outside(*path.edges[end]); ++end) {
      const Edge& e = *path.edges[end];
      if (e.kind == EdgeKind::kKana) {
        const bool hinted = e.begin > 0 && input.hint[e.begin];
        if (free_run && hinted) spans.back().fixed = true;
        if (!free_run || hinted) spans.push_back({.reading = {}, .surface = {}, .fixed = hinted});
        spans.back().reading += e.reading;
        free_run = true;
      } else {
        if (free_run && e.begin > 0 && input.hint[e.begin]) spans.back().fixed = true;
        spans.push_back({.reading = e.reading.empty() ? e.text : e.reading, .surface = e.text});
        free_run = false;
      }
    }
    const auto segments = engines.Japanese(spans, options.incognito);
    if (!segments || segments->empty()) return false;
    for (const JapaneseSegment& seg : *segments) {
      if (seg.words.empty()) return false;
      std::vector<std::string> next;
      const size_t cap = seg.pinned ? 1 : std::min<size_t>(seg.words.size(), 8);
      for (const std::string& prefix : partial) {
        for (size_t k = 0; k < cap; ++k) {
          next.push_back(prefix + seg.words[k].text);
          if (next.size() >= kMaxCombo) break;
        }
        if (next.size() >= kMaxCombo) break;
      }
      partial = std::move(next);
    }
    i = end;
  }
  for (const std::string& s : partial) {
    if (MatchesWanted(s, wanted)) return true;
  }
  return false;
}

/// Checks whether finishing an English `path` produces any text in `wanted`.
bool ExpandedEnglishHits(const Path& path, const std::vector<std::string>& wanted) {
  std::string text;
  for (const Edge* e : path.edges) {
    if (!text.empty()) text += ' ';
    text += e->locked != nullptr ? e->locked->text : e->text;
  }
  return MatchesWanted(text, wanted);
}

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
                              std::span<const Piece> locks, ConvertTrace* trace) {
  if (trace != nullptr) {
    trace->pool.clear();
    trace->pre_display.clear();
  }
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
  // T08-P01 / T08-Q01: when every whole-sentence candidate is an unlearned English fuzzy
  // correction/completion (no exact word in any language), preserve the raw spelling at slot 0 so
  // suggestions remain opt-in and never hijack slot 0.
  if (locks.empty() && !found.empty()) {
    bool has_sentence = false;
    bool all_en_fuzzy = true;
    int32_t min_cost = std::numeric_limits<int32_t>::max();
    for (const Candidate& c : found) {
      if (!(c.flags & kSentence)) continue;
      has_sentence = true;
      min_cost = std::min(min_cost, c.cost);
      const bool from_en_fuzzy =
          (c.flags & kFuzzy) != 0 && !(c.flags & kLearned) && !c.pieces.empty() &&
          std::all_of(c.pieces.begin(), c.pieces.end(), [](const Piece& p) {
            return p.typed == Lang::kEnglish;
          });
      if (!from_en_fuzzy) all_en_fuzzy = false;
    }
    if (has_sentence && all_en_fuzzy) {
      found.push_back(Candidate{
          .text = input->raw,
          .target = Lang::kEnglish,
          .cost = min_cost - 1,
          .flags = kSentence,
          .pieces = {Piece{
              .begin = 0,
              .end = static_cast<uint16_t>(input->raw.size()),
              .text = input->raw,
              .reading = input->letters,
              .typed = Lang::kEnglish,
              .origin = Origin::kRule,
          }},
      });
    }
  }

  for (Candidate& candidate : found) candidate.cost += options_.bias[static_cast<int>(candidate.target)];
  // T10-C02/C03: apply ambiguity-scaled dynamic context language bias (never modifying manual bias
  // and never setting kLearned). Ambiguity is measured across non-cross whole-sentence candidates.
  if (!options_.incognito &&
      (options_.context_bias[0] != 0 || options_.context_bias[1] != 0 || options_.context_bias[2] != 0)) {
    int32_t best_nc[3] = {std::numeric_limits<int32_t>::max(),
                          std::numeric_limits<int32_t>::max(),
                          std::numeric_limits<int32_t>::max()};
    for (const Candidate& c : found) {
      if (!(c.flags & kSentence) || (c.flags & kCross)) continue;
      const int t = static_cast<int>(c.target);
      if (t >= 0 && t < 3) best_nc[t] = std::min(best_nc[t], c.cost);
    }
    int32_t first_nc = std::numeric_limits<int32_t>::max();
    int32_t second_nc = std::numeric_limits<int32_t>::max();
    for (int t = 0; t < 3; ++t) {
      if (best_nc[t] < first_nc) {
        second_nc = first_nc;
        first_nc = best_nc[t];
      } else if (best_nc[t] < second_nc) {
        second_nc = best_nc[t];
      }
    }
    double ambiguity = 0.0;
    if (first_nc < std::numeric_limits<int32_t>::max() && second_nc < std::numeric_limits<int32_t>::max()) {
      const int32_t gap = second_nc - first_nc;
      if (gap <= 4500) ambiguity = 1.0;
      else if (gap < 7500) ambiguity = (7500.0 - gap) / 3000.0;
    }
    if (ambiguity > 0.0) {
      for (Candidate& c : found) {
        const int t = static_cast<int>(c.target);
        if (t >= 0 && t < 3) {
          c.cost += static_cast<int32_t>(std::lround(options_.context_bias[t] * ambiguity));
        }
      }
    }
  }
  // T10-C01/C04: apply static collocation / English bigram lift to the first unlocked piece.
  if (!options_.incognito && !options_.context_text.empty()) {
    const std::string_view ctx = options_.context_text;
    size_t trim = ctx.size();
    bool trailing_space = false;
    while (trim > 0 && ctx[trim - 1] == ' ') {
      trailing_space = true;
      --trim;
    }
    // Check if context ends with sentence-terminating punctuation.
    bool sentence_end = false;
    if (trim == 0) {
      sentence_end = true;
    } else {
      size_t b = trim - 1;
      while (b > 0 && (static_cast<unsigned char>(ctx[b]) & 0xc0) == 0x80) --b;
      const std::string_view last_cp = ctx.substr(b, trim - b);
      if (last_cp == "." || last_cp == "!" || last_cp == "?" || last_cp == "\n" || last_cp == "\r" ||
          last_cp == "。" || last_cp == "！" || last_cp == "？") {
        sentence_end = true;
      }
    }
    if (!sentence_end) {
      std::string_view cjk1, cjk2;
      std::string prev_en;
      if (!trailing_space && trim > 0) {
        size_t e1 = trim;
        size_t b1 = e1 - 1;
        while (b1 > 0 && (static_cast<unsigned char>(ctx[b1]) & 0xc0) == 0x80) --b1;
        if (static_cast<unsigned char>(ctx[b1]) >= 0x80) {
          cjk1 = ctx.substr(b1, e1 - b1);
          if (b1 > 0) {
            size_t b2 = b1 - 1;
            while (b2 > 0 && (static_cast<unsigned char>(ctx[b2]) & 0xc0) == 0x80) --b2;
            if (static_cast<unsigned char>(ctx[b2]) >= 0x80) {
              cjk2 = ctx.substr(b2, e1 - b2);
            }
          }
        }
      }
      if (trim > 0 && ((ctx[trim - 1] >= 'a' && ctx[trim - 1] <= 'z') ||
                       (ctx[trim - 1] >= 'A' && ctx[trim - 1] <= 'Z'))) {
        size_t b = trim - 1;
        while (b > 0 && ((ctx[b - 1] >= 'a' && ctx[b - 1] <= 'z') ||
                         (ctx[b - 1] >= 'A' && ctx[b - 1] <= 'Z') || ctx[b - 1] == '\'')) {
          --b;
        }
        prev_en.reserve(trim - b);
        for (size_t i = b; i < trim; ++i) {
          const char ch = ctx[i];
          prev_en.push_back(ch >= 'A' && ch <= 'Z' ? static_cast<char>(ch - 'A' + 'a') : ch);
        }
      }
      if ((collocations_ != nullptr && !cjk1.empty()) || !prev_en.empty()) {
        for (Candidate& c : found) {
          if (c.pieces.empty() || c.pieces[0].locked) continue;
          const std::string_view head = c.pieces[0].text;
          if (head.empty()) continue;
          int32_t gain = 0;
          if (collocations_ != nullptr && !cjk1.empty() &&
              (c.target == Lang::kChinese || c.target == Lang::kJapanese)) {
            const int lf = static_cast<int>(c.target);
            uint8_t w = 0;
            if (!cjk2.empty()) w = std::max(w, collocations_->Lookup(cjk2, head, lf));
            w = std::max(w, collocations_->Lookup(cjk1, head, lf));
            if (w >= 60) gain = std::min<int32_t>(static_cast<int32_t>(w) * 50, 6500);
          } else if (c.target == Lang::kEnglish && !prev_en.empty()) {
            const int bi = engines_.EnglishBigram(prev_en, head);
            if (bi > 0) gain = std::min<int32_t>(bi * 10, 2000);
          }
          c.cost -= gain;
        }
      }
    }
  }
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
  if (trace != nullptr) trace->pool = found;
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
  if (trace != nullptr) trace->pre_display = snapshot.candidates;
  if (options_.level != Level::kAggressive) OriginalLanguageFirst(&snapshot.candidates);
  snapshot.more = cut;
  return snapshot;
}

FailureCause Coordinator::DiagnoseFailure(std::string_view composition,
                                          const std::vector<std::string>& wanted,
                                          const Lang* target, int rank, bool negative,
                                          const ConvertTrace& trace,
                                          std::span<const Piece> locks) {
  if (negative) return FailureCause::kNegativeTooHigh;
  // 1. Check whether the expected output passed before post-ranking/display reordering.
  int pre_pos = 0;
  for (const Candidate& c : trace.pre_display) {
    if (target != nullptr && c.target != *target) continue;
    ++pre_pos;
    if (MatchesWanted(c.text, wanted)) {
      if (rank == 0 || pre_pos <= rank) return FailureCause::kDisplayReranked;
      break;
    }
  }
  // 2. Check whether the expected output was produced anywhere in the internal candidate pool.
  for (const Candidate& c : trace.pool) {
    if (target != nullptr && c.target != *target) continue;
    if (MatchesWanted(c.text, wanted)) return FailureCause::kRankedTooLow;
  }
  // 3. Rebuild the lattice and separate finish truncation, beam pruning, and missing lattice edges.
  const auto input = ParseInput(composition);
  if (!input) return FailureCause::kLatticeMissingEdge;
  Lattice lattice(input->size());
  for (const Piece& lock : locks) {
    const auto begin = std::find(input->offset.begin(), input->offset.end() - 1, lock.begin);
    const auto last = std::find(input->offset.begin(), input->offset.end() - 1, lock.end - 1);
    if (lock.begin >= lock.end || begin == input->offset.end() - 1 ||
        last == input->offset.end() - 1) {
      continue;
    }
    lattice.Lock(begin - input->offset.begin(), last - input->offset.begin() + 1, lock);
  }
  ProposePinyin(*input, engines_, options_, &lattice);
  ProposeJapanese(*input, engines_, options_, &lattice);
  ProposeEnglish(*input, engines_, options_, &lattice);
  ProposeCross(*input, lexicon_, options_, &lattice);

  const auto check_decode = [&](const Options& decode_opts) -> bool {
    const auto try_lang = [&](Lang lang) {
      if (target != nullptr && *target != lang) return false;
      if (!options_.targets[static_cast<int>(lang)]) return false;
      for (const Path& path : Decode(lattice, lang, decode_opts)) {
        if (lang == Lang::kChinese && ExpandedChineseHits(path, engines_, wanted)) {
          return true;
        }
        if (lang == Lang::kJapanese &&
            ExpandedJapaneseHits(*input, path, engines_, options_, wanted)) {
          return true;
        }
        if (lang == Lang::kEnglish && ExpandedEnglishHits(path, wanted)) return true;
      }
      return false;
    };
    return try_lang(Lang::kChinese) || try_lang(Lang::kJapanese) || try_lang(Lang::kEnglish);
  };

  if (check_decode(options_)) return FailureCause::kFinishTruncated;
  Options wide = options_;
  wide.beam = std::max<size_t>(wide.beam * 6, 96);
  wide.paths = std::max<size_t>(wide.paths * 6, 48);
  if (check_decode(wide)) return FailureCause::kBeamPruned;
  return FailureCause::kLatticeMissingEdge;
}

}  // namespace kotomo::mixed
