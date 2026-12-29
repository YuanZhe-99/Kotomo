#include "coordinator.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <limits>
#include <map>
#include <optional>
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

/// Builds a stable internal-identity key `(surface, target, piece ranges + origins, reading)`
/// so candidates with different target languages or segmentations remain distinct in the internal
/// pool until the final display-layer merge (PLAN.md §9.12 Q12-D, T10-Q06).
std::string InternalIdentity(const Candidate& c) {
  std::string key;
  key.reserve(c.text.size() + c.pieces.size() * 12 + 8);
  key.push_back(static_cast<char>('0' + static_cast<int>(c.target)));
  key.push_back((c.flags & kSentence) ? 'S' : 'P');
  key.push_back('\x1f');
  key += c.text;
  for (const Piece& p : c.pieces) {
    key.push_back('\x1e');
    key += std::to_string(p.begin);
    key.push_back('-');
    key += std::to_string(p.end);
    key.push_back(':');
    key.push_back(static_cast<char>('0' + static_cast<int>(p.origin)));
    key.push_back(':');
    key += p.reading;
  }
  return key;
}

/// Holds an internal candidate paired with its explainable 7-feature breakdown.
struct PoolEntry {
  Candidate cand;
  ScoreFeatures feat;
};

/// Returns true when `c` is a genuine whole-input candidate typed purely in `lang` (not a
/// multi-language fallback hybrid like `米an接`, `在刘card` or `电车你no如`).
bool IsPureOriginalSentence(const Candidate& c, int lang) {
  if (!(c.flags & kSentence) || (c.flags & kCross) || static_cast<int>(c.target) != lang) {
    return false;
  }
  if (c.pieces.empty()) return false;
  for (const Piece& p : c.pieces) {
    if (p.locked) continue;
    if (static_cast<int>(p.typed) != lang) return false;
  }
  return true;
}

/// Extracts the trailing 1 and 2 UTF-8 non-ASCII characters (CJK/kana) from `text` without
/// allocating, leaving outputs empty when `text` ends with ASCII.
void TrailingCjk(std::string_view text, std::string_view* cjk1, std::string_view* cjk2) {
  *cjk1 = {};
  *cjk2 = {};
  if (text.empty()) return;
  size_t b1 = text.size() - 1;
  while (b1 > 0 && (static_cast<unsigned char>(text[b1]) & 0xc0) == 0x80) --b1;
  if (static_cast<unsigned char>(text[b1]) < 0x80) return;
  *cjk1 = text.substr(b1);
  if (b1 > 0) {
    size_t b2 = b1 - 1;
    while (b2 > 0 && (static_cast<unsigned char>(text[b2]) & 0xc0) == 0x80) --b2;
    if (static_cast<unsigned char>(text[b2]) >= 0x80) *cjk2 = text.substr(b2);
  }
}

/// Recognizes written volitional inflections in a genuine Mozc candidate after a case particle.
/// The Han stem and matching kana suffix exclude all-kana echoes and uninflected homophones.
bool VolitionalAfterParticle(std::string_view particle, const Piece& piece) {
  if (particle != "に" && particle != "へ" && particle != "で" && particle != "を") return false;
  if (piece.origin != Origin::kMozc || piece.locked || piece.text.size() < 9 ||
      !piece.text.ends_with("う") || piece.text < "\u4e00" || piece.text >= "\ua000") return false;
  const auto ending = std::string_view(piece.text).substr(piece.text.size() - 6);
  if (!piece.reading.ends_with(ending)) return false;
  return std::string_view("こごそとのぼもろおよ").find(ending.substr(0, 3)) != std::string_view::npos;
}

/// Normalizes typed text into lowercase ASCII letters (`key`) and boundary-preserving lowercase
/// letters plus spaces/apostrophes (`pattern`) for `PersonalIndex` lookup.
void NormalizeLearnedKey(std::string_view typed, std::string* key, std::string* pattern) {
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
}

/// Returns whether the active target/cross-language switches permit recalling `item`.
bool LearnedSwitchAllows(const LearnItem& item, const Options& options) {
  if (item.target < 0 || item.target > 2 || !options.targets[item.target]) return false;
  if (item.typed < 0 || item.typed > 2 || item.origin < 0 || item.origin > 5) return false;
  const auto origin = static_cast<Origin>(item.origin);
  if (origin == Origin::kPinyinJa && !options.AllowsPinyin(item.chosen)) return false;
  if (origin == Origin::kEnJa && !options.english_to_kanji && !options.english_to_katakana) {
    return false;
  }
  return true;
}

/// Proposes verified multi-selection learned cross-language / English fragments into `lattice` so
/// words actively picked 3+ times (`kLearnRecallable`) generalize into new longer mixed sentences
/// even when `KOLX` v2 in-sentence gating or pruning would otherwise omit them (PLAN.md §9.12
/// Q12-E, T10-Q08). Runs only when `!options.incognito && learned.has_recallable()`.
void ProposeLearnedFragments(const Input& input, const Learned& learned, const Options& options,
                             Lattice* lattice, size_t min_end = 0) {
  if (options.incognito || !options.whole_sentence || !learned.has_recallable()) return;
  const size_t n = input.size();
  if (n < 4) return;
  const size_t max_len = std::min(n - 1, learned.max_input_len());
  if (max_len < 2) return;
  const std::string_view letters = input.letters;
  std::string key_buf, pattern_buf;
  const size_t start_begin = min_end > max_len ? min_end - max_len : 0;
  for (size_t begin = start_begin; begin < n; ++begin) {
    const size_t limit = std::min(n - begin, max_len);
    const size_t start_len = std::max<size_t>(2, min_end > begin ? min_end - begin : 2);
    for (size_t len = start_len; len <= limit; ++len) {
      const size_t end = begin + len;
      if (begin == 0 && end == n) continue;
      const bool left_bound = begin == 0 || input.hint[begin];
      const bool right_bound = end == n || input.hint[end];
      const bool delimited = left_bound && right_bound && input.HintsInside(begin, end) == 0;
      if (len < 4 && !delimited) continue;
      const std::span<const LearnItem> items = learned.ForInput(letters.substr(begin, len));
      if (items.empty()) continue;
      const size_t raw_begin = input.offset[begin];
      const size_t raw_end = input.offset[end - 1] + 1;
      const std::string_view raw_slice =
          std::string_view(input.raw).substr(raw_begin, raw_end - raw_begin);
      const int32_t hint_cost = options.costs.crossed_hint * input.HintsInside(begin, end);
      size_t added = 0;
      for (const LearnItem& item : items) {
        if (added >= 2) break;
        if (item.adjust == kBlocked || item.adjust >= 0) continue;
        if (!(item.flags & kLearnRecallable)) continue;
        if (!LearnedSwitchAllows(item, options)) continue;
        if (item.flags & kLearnRawPattern) {
          NormalizeLearnedKey(raw_slice, &key_buf, &pattern_buf);
          if (item.raw_pattern != pattern_buf) continue;
        }
        const auto origin = static_cast<Origin>(item.origin);
        Edge edge;
        edge.begin = static_cast<uint16_t>(begin);
        edge.end = static_cast<uint16_t>(end);
        if ((origin == Origin::kPinyinJa || origin == Origin::kEnJa) &&
            item.target == static_cast<int8_t>(Lang::kJapanese) && !item.reading.empty()) {
          const EdgeKind ek =
              origin == Origin::kPinyinJa ? EdgeKind::kPinyinJa : EdgeKind::kEnJa;
          const int32_t penalty = origin == Origin::kPinyinJa ? options.costs.pinyin_to_japanese
                                                              : options.costs.english_to_japanese;
          edge.kind = ek;
          edge.base_cost = 4800;
          edge.cost = 4800 + options.costs.japanese_word + options.Cross(penalty) + hint_cost;
          edge.pos = CrossPos::kCommonNoun;
          edge.text = item.chosen;
          edge.reading = item.reading;
        } else if (origin == Origin::kEnglish &&
                   item.target == static_cast<int8_t>(Lang::kEnglish) && !item.chosen.empty() &&
                   std::all_of(item.chosen.begin(), item.chosen.end(),
                               [](unsigned char c) { return c >= 0x21 && c <= 0x7e; })) {
          edge.kind = EdgeKind::kEnglish;
          edge.cost = options.costs.english_base + 1200 + hint_cost;
          edge.text = item.chosen;
        } else {
          continue;
        }
        const auto existing = lattice->From(begin);
        const bool dup = std::any_of(existing.begin(), existing.end(), [&](const Edge& e) {
          return e.end == edge.end && e.kind == edge.kind && e.text == edge.text;
        });
        if (dup) continue;
        if (lattice->Add(std::move(edge))) ++added;
      }
    }
  }
}

/// Applies "original language first" (AGENTS.md, behavior contract; Q12-D T10-Q06) on the full
/// internal candidate pool before display-layer surface merge and truncation: a cross-language
/// candidate never stands before a genuine pure original-language whole-input candidate typed in
/// the same language (within `max_gap` cost), while multi-language hybrids (`米an接`, `在刘card`,
/// `电车你no如`), high-surprisal garbage compositions, partial prefixes and user-learned/aggressive
/// cross-language preferences stay in natural order.
void OriginalLanguageFirst(std::vector<PoolEntry>* pool, int32_t max_gap) {
  for (int lang = 0; lang < 3; ++lang) {
    const auto crossed = std::find_if(pool->begin(), pool->end(), [lang](const PoolEntry& e) {
      if (!(e.cand.flags & kCross) || (e.cand.flags & kLearned)) return false;
      return std::any_of(e.cand.pieces.begin(), e.cand.pieces.end(), [lang](const Piece& piece) {
        return (piece.origin == Origin::kPinyinJa || piece.origin == Origin::kEnJa) &&
               static_cast<int>(piece.typed) == lang;
      });
    });
    if (crossed == pool->end()) continue;
    const bool before = std::any_of(pool->begin(), crossed, [lang](const PoolEntry& e) {
      return IsPureOriginalSentence(e.cand, lang);
    });
    if (before) continue;
    const auto original = std::find_if(crossed, pool->end(), [lang, max_gap, crossed](const PoolEntry& e) {
      if (!IsPureOriginalSentence(e.cand, lang)) return false;
      if (e.feat.all_echoed_kana) return false;
      return e.cand.cost <= crossed->cand.cost + max_gap;
    });
    if (original != pool->end()) std::rotate(crossed, original, original + 1);
  }
}

/// Merges only identical actions (surface and consumed end), preserving
/// `kSharedZhJa` when Chinese and Japanese whole sentences share the same surface and retaining
/// the winning entry's segmentation metadata.
void DisplayMerge(const std::vector<PoolEntry>& pool, size_t limit,
                  std::vector<Candidate>* out_cands, std::vector<ScoreFeatures>* out_feats,
                  bool* cut) {
  out_cands->clear();
  if (out_feats != nullptr) out_feats->clear();
  // Zero denotes a whole-input action. Prefix ends are positive original byte offsets.
  std::map<std::pair<std::string_view, uint16_t>, size_t> seen;
  for (const PoolEntry& entry : pool) {
    const Candidate& candidate = entry.cand;
    const uint16_t end = (candidate.flags & kSentence) || candidate.pieces.empty()
                             ? 0 : candidate.pieces.back().end;
    const std::pair<std::string_view, uint16_t> action{candidate.text, end};
    const auto existing = seen.find(action);
    if (existing != seen.end()) {
      Candidate& kept = (*out_cands)[existing->second];
      if ((kept.flags & kSentence) && (entry.cand.flags & kSentence) &&
          ((kept.target == Lang::kChinese && entry.cand.target == Lang::kJapanese) ||
           (kept.target == Lang::kJapanese && entry.cand.target == Lang::kChinese))) {
        kept.flags |= kSharedZhJa;
      }
      continue;
    }
    if (out_cands->size() == limit) {
      if (cut != nullptr) *cut = true;
      continue;
    }
    seen.emplace(action, out_cands->size());
    out_cands->push_back(entry.cand);
    if (out_feats != nullptr) out_feats->push_back(entry.feat);
  }
}

/// Reserves space for direct readings without changing the best candidate or dropping alternatives.
/// Only an unhinted, unpersonalized spelling uses this policy. The bounded window also keeps
/// diagnostics paired with their original candidates after reordering.
void BalanceReadings(const Input& input, const Options& options, Snapshot* result, ConvertTrace* trace) {
  auto& list = result->candidates;
  if (list.size() < 3 || options.level == Level::kAggressive || !options.context_text.empty() ||
      input.raw != input.letters || options.japanese_fuzzy || options.bias[1] || options.bias[2] ||
      (options.bias[0] != 0 && options.bias[0] != -kDefaultChineseWeight * kWeightStep) ||
      (!options.incognito && std::any_of(std::begin(options.context_bias), std::end(options.context_bias),
                                         [](int32_t adjustment) { return adjustment != 0; }))) return;
  const auto direct = [](const Candidate& c) {
    return c.target == Lang::kChinese && c.pieces.size() == 1 && !c.pieces.front().locked &&
           c.pieces.front().origin == Origin::kRime && !(c.flags & (kCross | kFuzzy | kLearned));
  };
  const auto whole = [&](const Candidate& c) { return (c.flags & kSentence) && direct(c); };
  const auto stop = list.begin() + std::min<size_t>(list.size(), 64);
  if (std::any_of(list.begin(), stop, [](const Candidate& c) { return c.flags & kLearned; })) return;
  if (list.front().target == Lang::kEnglish && list.front().text == input.raw &&
      !(list.front().flags & kFuzzy) && (list[1].flags & kCross) && whole(list[2]) &&
      list[2].cost - list[1].cost <= options.costs.original_lang_max_gap / 3) {
    std::swap(list[1], list[2]);
    if (trace) std::swap(trace->final_features[1], trace->final_features[2]);
  }
  // Preserve the first five results. In the expanded list, reserve one slot per five for
  // alternate interpretations while both groups still have results, keeping each group's order.
  constexpr size_t head = 5;
  constexpr size_t group = 5;
  if (list.size() <= head || !whole(list.front()) || options.alternatives <= 6) return;
  std::vector<size_t> primary, other;
  for (size_t i = head; i < static_cast<size_t>(stop - list.begin()); ++i) {
    (direct(list[i]) ? primary : other).push_back(i);
  }
  if (primary.empty() || other.empty()) return;
  std::vector<Candidate> ordered;
  std::vector<ScoreFeatures> features;
  ordered.reserve(primary.size() + other.size());
  size_t p = 0, q = 0;
  while (p < primary.size() || q < other.size()) {
    const bool prefer = q == other.size() || (p < primary.size() && ordered.size() % group != group - 1);
    const size_t index = prefer ? primary[p++] : other[q++];
    ordered.push_back(std::move(list[index]));
    if (trace) features.push_back(trace->final_features[index]);
  }
  std::move(ordered.begin(), ordered.end(), list.begin() + head);
  if (trace) std::copy(features.begin(), features.end(), trace->final_features.begin() + head);
}

/// Extracts the trailing ASCII word from `context_text` (matching `ProposeEnglish`) so
/// `LatticeCache` invalidates cleanly whenever English suggestion context changes.
std::string CachePrevEnglishWord(const Options& options) {
  if (options.incognito || options.context_text.empty()) return {};
  const std::string_view ctx = options.context_text;
  size_t end = ctx.size();
  while (end > 0 && ctx[end - 1] == ' ') --end;
  size_t begin = end;
  while (begin > 0) {
    const unsigned char c = static_cast<unsigned char>(ctx[begin - 1]);
    if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '\'') --begin;
    else break;
  }
  return std::string(ctx.substr(begin, end - begin));
}

/// Returns whether `cache` holds lattice edges built under the exact same lattice-affecting
/// options, English context word, and personal-index state.
bool CacheKeyMatches(const LatticeCache& cache, const Options& options,
                     std::string_view prev_en, uint64_t learn_epoch, bool has_recallable) {
  return cache.valid && cache.level == options.level &&
         cache.pinyin_to_japanese == options.pinyin_to_japanese &&
         cache.pinyin_to_katakana == options.pinyin_to_katakana &&
         cache.english_to_kanji == options.english_to_kanji &&
         cache.english_to_katakana == options.english_to_katakana &&
         cache.transliteration == options.transliteration &&
         cache.whole_sentence == options.whole_sentence &&
         cache.abbreviation == options.abbreviation &&
         cache.incognito == options.incognito &&
         cache.japanese_fuzzy == options.japanese_fuzzy &&
         cache.targets[0] == options.targets[0] &&
         cache.targets[1] == options.targets[1] &&
         cache.targets[2] == options.targets[2] &&
         cache.cross_words == options.cross_words &&
         cache.cross_loanwords == options.cross_loanwords &&
         cache.prev_en_word == prev_en &&
         cache.learn_epoch == learn_epoch &&
         cache.has_recallable == has_recallable;
}

/// Returns a cancelled Stage-1 sentinel snapshot (empty candidates, `stage = 1`, `more = true`).
Snapshot CancelledRefine(uint64_t generation) {
  return Snapshot{.generation = generation, .stage = 1, .more = true};
}

}  // namespace

Snapshot Coordinator::Convert(std::string_view composition, uint64_t generation,
                              std::span<const Piece> locks, ConvertTrace* trace,
                              LatticeCache* cache, uint64_t learn_epoch, CancelToken cancel) {
  auto* timings = trace ? trace->timings : nullptr;
  using Clock = std::chrono::steady_clock;
  auto mark = timings ? Clock::now() : Clock::time_point{};
  const auto elapsed = [&] {
    const auto now = Clock::now();
    const auto micros = std::chrono::duration_cast<std::chrono::microseconds>(now - mark).count();
    mark = now;
    return micros;
  };
  if (timings) trace = nullptr;
  if (trace != nullptr) {
    trace->pool.clear();
    trace->pool_features.clear();
    trace->pre_display.clear();
    trace->final_features.clear();
  }
  if (cancel.Cancelled()) return CancelledRefine(generation);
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

  const bool has_recallable = learned_ != nullptr && !options_.incognito && learned_->has_recallable();
  const std::string prev_en = CachePrevEnglishWord(options_);
  const bool can_use_cache = cache != nullptr && locks.empty();
  bool reused_full = false;
  Lattice lattice(input->size());
  if (can_use_cache &&
      CacheKeyMatches(*cache, options_, prev_en, learn_epoch, has_recallable)) {
    if (cache->raw == input->raw && std::ranges::equal(cache->touches, options_.touches)) {
      // Exact cache hit (e.g. Stage-1 `kRefine` immediately following Stage 0): reuse the entire
      // lattice with zero proposer or cross-lexicon calls (T15-Q01).
      lattice = cache->lattice;
      reused_full = true;
    } else {
      // Incremental prefix reuse (append key / backspace): find the longest prefix whose letters,
      // raw byte offsets, casing, and preceding delimiter hints are identical, copy every edge
      // strictly invariant to suffix changes, and only propose spans touching the new tail.
      size_t common = 0;
      const size_t min_n = std::min(cache->letters.size(), input->size());
      while (common < min_n &&
             cache->letters[common] == input->letters[common] &&
             cache->hint[common] == input->hint[common] &&
             cache->offset[common] == input->offset[common] &&
             ((cache->touches.empty() && options_.touches.empty()) ||
              (cache->touches.size() == cache->raw.size() && options_.touches.size() == input->raw.size() &&
               cache->touches[cache->offset[common]] == options_.touches[input->offset[common]])) &&
             cache->raw[cache->offset[common]] == input->raw[input->offset[common]]) {
        ++common;
      }
      if (common >= 2) {
        const size_t safe_end = common - 1;  // strictly < both old and new lengths
        constexpr size_t kMaxPinyinLookahead = 7;
        const size_t pinyin_recompute =
            safe_end > kMaxPinyinLookahead ? safe_end - kMaxPinyinLookahead : 0;
        for (size_t pos = 0; pos < safe_end; ++pos) {
          for (const Edge& e : cache->lattice.From(pos)) {
            if (e.kind == EdgeKind::kPending || e.kind == EdgeKind::kLocked) continue;
            if (e.end > safe_end) continue;
            if (e.kind == EdgeKind::kPinyin && e.begin >= pinyin_recompute) continue;
            lattice.Add(e);
          }
        }
        ProposePinyin(*input, engines_, options_, &lattice, pinyin_recompute);
        ProposeJapanese(*input, engines_, options_, &lattice, safe_end + 1);
        ProposeEnglish(*input, engines_, options_, &lattice, safe_end + 1);
        ProposeCross(*input, lexicon_, options_, &lattice, safe_end + 1);
        if (has_recallable) {
          ProposeLearnedFragments(*input, *learned_, options_, &lattice, safe_end + 1);
        }
        reused_full = false;
        goto lattice_ready;
      }
    }
  }
  if (!reused_full) {
    for (const Piece& lock : locks) {
      // Byte offsets back to letter positions; the proposers then add nothing over the span.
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
    if (has_recallable) {
      ProposeLearnedFragments(*input, *learned_, options_, &lattice);
    }
  }
lattice_ready:
  if (cancel.Cancelled()) return CancelledRefine(generation);
  if (timings) timings->query += elapsed();

  std::vector<Candidate> found;
  std::vector<ScoreFeatures> feats;
  bool cut = false;  // whether a fuller conversion (Options::Full) would list more
  const auto wanted = [this](Lang lang) { return options_.targets[static_cast<int>(lang)]; };
  std::vector<Path> chinese_paths;
  if (wanted(Lang::kChinese)) {
    if (options_.stage0_chinese_paths > options_.paths) {
      Options wide = options_;
      wide.paths = std::max<size_t>(wide.paths, 8);
      chinese_paths = SelectDiversePaths(Decode(lattice, Lang::kChinese, wide, &*input),
                                         options_.stage0_chinese_paths);
    } else {
      chinese_paths = Decode(lattice, Lang::kChinese, options_, &*input);
    }
    if (timings) timings->decode += elapsed();
    std::optional<Options> contextual;
    if (!options_.incognito && collocations_ && !options_.context_text.empty() && input->size() <= 12) {
      std::string_view one, two;
      TrailingCjk(options_.context_text, &one, &two);
      if (collocations_->Lookup(one, {}, 0) >= 200 || collocations_->Lookup(two, {}, 0) >= 200) {
        contextual = options_;
        contextual->contextual_chinese = true;
      }
    }
    for (const Path& path : chinese_paths) {
      if (cancel.Cancelled()) return CancelledRefine(generation);
      FinishChinese(*input, path, engines_, contextual ? *contextual : options_, &found, &cut, &feats, cancel);
    }
    if (timings) timings->chinese += elapsed();
  }
  if (cancel.Cancelled()) return CancelledRefine(generation);
  if (wanted(Lang::kJapanese)) {
    std::vector<Path> japanese_paths;
    if (options_.stage0_japanese_paths > options_.paths) {
      Options wide = options_;
      wide.paths = std::max<size_t>(wide.paths, 8);
      japanese_paths = SelectDiversePaths(Decode(lattice, Lang::kJapanese, wide, &*input),
                                          options_.stage0_japanese_paths);
    } else {
      japanese_paths = Decode(lattice, Lang::kJapanese, options_, &*input);
    }
    if (timings) timings->decode += elapsed();
    for (const Path& path : japanese_paths) {
      if (cancel.Cancelled()) return CancelledRefine(generation);
      FinishJapanese(*input, path, engines_, options_, &found, &feats, cancel);
    }
    if (timings) timings->japanese += elapsed();
  }
  if (cancel.Cancelled()) return CancelledRefine(generation);
  if (wanted(Lang::kEnglish)) {
    const auto english_paths = Decode(lattice, Lang::kEnglish, options_, &*input);
    if (timings) timings->decode += elapsed();
    for (const Path& path : english_paths) {
      if (cancel.Cancelled()) return CancelledRefine(generation);
      FinishEnglish(*input, path, &found, &feats);
    }
    if (timings) timings->english += elapsed();
  }
  if (wanted(Lang::kChinese) && locks.empty() && !cancel.Cancelled()) {
    FinishChinesePrefixes(*input, lattice, chinese_paths, engines_, options_, &found, &cut, &feats,
                          cancel);
    if (timings) timings->chinese += elapsed();
  }
  if (cancel.Cancelled()) return CancelledRefine(generation);

  // Save the freshly built unlocked lattice into the session cache for the next key / kRefine.
  if (can_use_cache && !reused_full) {
    cache->raw = input->raw;
    cache->touches.assign(options_.touches.begin(), options_.touches.end());
    cache->letters = input->letters;
    cache->offset = input->offset;
    cache->hint = input->hint;
    cache->level = options_.level;
    cache->pinyin_to_japanese = options_.pinyin_to_japanese;
    cache->pinyin_to_katakana = options_.pinyin_to_katakana;
    cache->english_to_kanji = options_.english_to_kanji;
    cache->english_to_katakana = options_.english_to_katakana;
    cache->transliteration = options_.transliteration;
    cache->whole_sentence = options_.whole_sentence;
    cache->abbreviation = options_.abbreviation;
    cache->incognito = options_.incognito;
    cache->japanese_fuzzy = options_.japanese_fuzzy;
    cache->targets[0] = options_.targets[0];
    cache->targets[1] = options_.targets[1];
    cache->targets[2] = options_.targets[2];
    cache->cross_words = options_.cross_words;
    cache->cross_loanwords = options_.cross_loanwords;
    cache->prev_en_word = prev_en;
    cache->learn_epoch = learn_epoch;
    cache->has_recallable = has_recallable;
    cache->lattice = std::move(lattice);
    cache->valid = true;
  }

  // Apply calibrated linear weights (PLAN.md §9.12 Q12-D, T10-Q06) on whole-input candidates.
  // Skip target language offsets when every piece is already user-locked (T09-confirmed-piece).
  for (size_t i = 0; i < found.size(); ++i) {
    if (found[i].flags & kSentence) {
      const bool all_locked = !found[i].pieces.empty() &&
                              std::all_of(found[i].pieces.begin(), found[i].pieces.end(),
                                          [](const Piece& p) { return p.locked; });
      CalibrationTable cal = options_.calibration;
      if (all_locked) cal.offset_zh = cal.offset_ja = cal.offset_en = 0;
      found[i].cost =
          CalibratedBaseCost(feats[i], found[i].target, (found[i].flags & kCross) != 0, cal);
    }
  }

  // Systematic unknown-kana echo suppression (PLAN.md §2.5 Decision 19, §9.12 Q12-D): when any
  // real non-echo whole-sentence word exists in any language, push Mozc `cost <= 1` echoed-kana
  // candidates cleanly behind real words while preserving pure-kana fallback when nothing real
  // matches.
  {
    int32_t best_real = std::numeric_limits<int32_t>::max();
    for (size_t i = 0; i < found.size(); ++i) {
      if ((found[i].flags & kSentence) && !feats[i].all_echoed_kana) {
        best_real = std::min(best_real, found[i].cost);
      }
    }
    if (best_real < std::numeric_limits<int32_t>::max()) {
      const int32_t echo_floor = best_real + options_.costs.echo_suppress_floor;
      for (size_t i = 0; i < found.size(); ++i) {
        if ((found[i].flags & kSentence) && feats[i].all_echoed_kana && found[i].cost < echo_floor) {
          const int32_t bump = echo_floor - found[i].cost;
          feats[i].f_echo += bump;
          found[i].cost = echo_floor;
        }
      }
    }
  }

  // T08-P01 / T08-Q01: when every real whole-sentence candidate is an unlearned English fuzzy
  // correction/completion (no exact word in any language), preserve the raw spelling at slot 0 so
  // suggestions remain opt-in and never hijack slot 0.
  if (locks.empty() && !found.empty()) {
    bool has_sentence = false;
    bool all_en_fuzzy = true;
    int32_t min_cost = std::numeric_limits<int32_t>::max();
    for (size_t i = 0; i < found.size(); ++i) {
      const Candidate& c = found[i];
      if (!(c.flags & kSentence) || feats[i].all_echoed_kana) continue;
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
      feats.push_back(ScoreFeatures{.f_engine = min_cost - 1});
    }
  }

  // Pair candidates with their feature vectors so every subsequent pass keeps them aligned.
  std::vector<PoolEntry> pool;
  pool.reserve(found.size());
  for (size_t i = 0; i < found.size(); ++i) {
    pool.push_back({std::move(found[i]), feats[i]});
  }

  for (PoolEntry& entry : pool) {
    entry.cand.cost += options_.bias[static_cast<int>(entry.cand.target)];
    // An exact dictionary word wins a close tie against a coincidental multi-syllable split.
    // A short abbreviation, completion or corrected spelling has no such advantage.
    const Candidate& word = entry.cand;
    if (word.target == Lang::kEnglish && word.pieces.size() == 1 && word.pieces.front().origin == Origin::kEnglish &&
        !word.pieces.front().locked &&
        word.flags == kSentence && word.text.size() >= 4 && word.text == input->letters) {
      entry.cand.cost -= 250;
      entry.feat.f_match -= 250;
    }
  }
  // T10-C02/C03: apply ambiguity-scaled dynamic context language bias (never modifying manual bias
  // and never setting kLearned). Ambiguity is measured across non-cross whole-sentence candidates.
  if (!options_.incognito &&
      (options_.context_bias[0] != 0 || options_.context_bias[1] != 0 || options_.context_bias[2] != 0)) {
    int32_t best_nc[3] = {std::numeric_limits<int32_t>::max(),
                          std::numeric_limits<int32_t>::max(),
                          std::numeric_limits<int32_t>::max()};
    for (const PoolEntry& entry : pool) {
      const Candidate& c = entry.cand;
      if (!(c.flags & kSentence) || (c.flags & (kCross | kFuzzy)) || entry.feat.all_echoed_kana) continue;
      const int t = static_cast<int>(c.target);
      if (t >= 0 && t < 3) best_nc[t] = std::min(best_nc[t], c.cost - options_.bias[t]);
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
      for (PoolEntry& entry : pool) {
        const int t = static_cast<int>(entry.cand.target);
        if (t >= 0 && t < 3) {
          // Do not let a third language's distant or fuzzy reading win on an unrelated close tie.
          const int32_t bias = options_.context_bias[t];
          if (bias < 0 && (best_nc[t] == std::numeric_limits<int32_t>::max() || best_nc[t] - first_nc >= 7500)) continue;
          if (!entry.cand.pieces.empty() && entry.cand.pieces.front().locked) continue;
          const int32_t delta = static_cast<int32_t>(std::lround(bias * ambiguity));
          entry.cand.cost += delta;
          entry.feat.f_context += delta;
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
        TrailingCjk(ctx.substr(0, trim), &cjk1, &cjk2);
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
      if (!cjk1.empty() || !prev_en.empty()) {
        int32_t best_chinese = std::numeric_limits<int32_t>::max();
        size_t chinese_rank = 0;
        for (PoolEntry& entry : pool) {
          Candidate& c = entry.cand;
          if (c.pieces.empty() || c.pieces[0].locked) continue;
          const std::string_view head = c.pieces[0].text;
          if (head.empty()) continue;
          int32_t gain = 0;
          if (collocations_ != nullptr && !cjk1.empty() &&
              (c.target == Lang::kChinese || c.target == Lang::kJapanese)) {
            const int lf = static_cast<int>(c.target);
            uint8_t compound = collocations_->Lookup(cjk2, head, lf);
            uint8_t w = collocations_->Lookup(cjk1, head, lf);
            // Also check the whole surface when a compound splits across multiple pieces (Q12-E).
            if ((c.flags & kSentence) && c.pieces.size() > 1 && c.text != head) {
              compound = std::max(compound, collocations_->Lookup(cjk2, c.text, lf));
              w = std::max(w, collocations_->Lookup(cjk1, c.text, lf));
            }
            w = std::max(w, compound);
            const bool exact = c.target == Lang::kChinese && c.flags == kSentence && c.pieces.size() == 1 &&
                               c.pieces.front().origin == Origin::kRime;
            if (exact) {
              best_chinese = std::min(best_chinese, c.cost);
              ++chinese_rank;
            }
            if (w >= 60) {
              gain = std::min<int32_t>(static_cast<int32_t>(w) * 50, compound >= 200 ? 7500 : 6500);
              // For a strong verified compound the linear rank tax on a deep homophone would
              // swamp all other evidence. Anchor the bounded recall window to the best exact
              // Chinese reading, keeping cheaper matches and all manual demotions intact.
              if (exact && chinese_rank <= kContextRecall && w >= 200 && options_.context_bias[lf] <= 0) {
                const int32_t relative = 3000 + static_cast<int32_t>(chinese_rank) * 40;
                gain += std::max(0, c.cost - best_chinese - relative);
              }
              // A common one-character suffix in the other language is weak evidence against
              // an explicit reading. Keep exact two-character compounds at full strength.
              if (options_.context_bias[lf] > 0 && compound < 60) {
                gain = gain * 1000 / (1000 + options_.context_bias[lf]);
              }
            }
          } else if (c.target == Lang::kEnglish && !prev_en.empty()) {
            const int bi = engines_.EnglishBigram(prev_en, head);
            if (bi > 0) gain = std::min<int32_t>(bi * 10, 2000);
          }
          if (c.target == Lang::kJapanese && c.flags == kSentence && c.pieces.size() == 1 &&
              VolitionalAfterParticle(cjk1, c.pieces.front())) {
            gain = std::max(gain, 1000);
          }
          c.cost -= gain;
          entry.feat.f_context -= gain;
        }
      }
    }
  }
  // Q12-E (T10-Q07): score internal adjacent piece boundaries (`pieces[k-1] -> pieces[k]`) using
  // offline static `collocations.kcol` (CJK/JA) and LatinIME `EnglishBigram` (EN). Capped per
  // candidate (`internal_colloc_cap`) so fragmented paths can never farm unbounded bonus.
  {
    std::string prev_en;
    for (PoolEntry& entry : pool) {
      Candidate& c = entry.cand;
      if (!(c.flags & kSentence) || c.pieces.size() <= 1) continue;
      int32_t internal_gain = 0;
      const int lf = static_cast<int>(c.target);
      for (size_t k = 1; k < c.pieces.size(); ++k) {
        const Piece& prev = c.pieces[k - 1];
        const Piece& curr = c.pieces[k];
        if (prev.text.empty() || curr.text.empty()) continue;
        int32_t step = 0;
        if (collocations_ != nullptr &&
            (c.target == Lang::kChinese || c.target == Lang::kJapanese) &&
            static_cast<unsigned char>(curr.text[0]) >= 0x80) {
          std::string_view cjk1, cjk2;
          TrailingCjk(prev.text, &cjk1, &cjk2);
          if (!cjk1.empty()) {
            uint8_t w = 0;
            if (!cjk2.empty()) w = std::max(w, collocations_->Lookup(cjk2, curr.text, lf));
            w = std::max(w, collocations_->Lookup(cjk1, curr.text, lf));
            if (w >= 80) {
              step = std::min<int32_t>(static_cast<int32_t>(w) * options_.costs.internal_colloc_step,
                                       options_.costs.internal_colloc_max);
            }
          }
        } else if (prev.typed == Lang::kEnglish && curr.typed == Lang::kEnglish) {
          prev_en.clear();
          prev_en.reserve(prev.text.size());
          for (const char ch : prev.text) {
            prev_en.push_back(ch >= 'A' && ch <= 'Z' ? static_cast<char>(ch - 'A' + 'a') : ch);
          }
          const int bi = engines_.EnglishBigram(prev_en, curr.text);
          if (bi > 0) {
            step = std::min<int32_t>(bi * options_.costs.internal_bigram_step,
                                     options_.costs.internal_bigram_max);
          }
        }
        internal_gain = std::min(internal_gain + step, options_.costs.internal_colloc_cap);
        if (internal_gain >= options_.costs.internal_colloc_cap) break;
      }
      if (internal_gain > 0) {
        c.cost -= internal_gain;
        entry.feat.f_context -= internal_gain;
      }
    }
  }
  if (learned_ != nullptr && !learned_->empty()) {
    int32_t same_lang_best[3] = {std::numeric_limits<int32_t>::max(),
                                 std::numeric_limits<int32_t>::max(),
                                 std::numeric_limits<int32_t>::max()};
    int32_t overall_best = std::numeric_limits<int32_t>::max();
    for (const PoolEntry& entry : pool) {
      const Candidate& c = entry.cand;
      if (!(c.flags & kSentence)) continue;
      const int t = static_cast<int>(c.target);
      if (t >= 0 && t < 3) same_lang_best[t] = std::min(same_lang_best[t], c.cost);
      overall_best = std::min(overall_best, c.cost);
    }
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
    std::string whole_norm, whole_pattern;
    NormalizeLearnedKey(input->raw, &whole_norm, &whole_pattern);
    const std::span<const LearnItem> whole_entries = learned_->ForInput(whole_norm);

    const auto adjust = [this](std::string_view typed, std::string_view text) -> int32_t {
      std::string key, pattern;
      NormalizeLearnedKey(typed, &key, &pattern);
      return learned_->Adjust(key, text, pattern);
    };
    std::erase_if(pool, [&](PoolEntry& entry) {
      Candidate& candidate = entry.cand;
      const bool is_whole = (candidate.flags & kSentence) != 0;
      const std::string_view whole_key =
          !is_whole && !candidate.pieces.empty()
              ? std::string_view(input->raw).substr(0, candidate.pieces.back().end)
              : std::string_view(input->raw);
      const int32_t whole_adj = adjust(whole_key, candidate.text);
      bool blocked = whole_adj == kBlocked;
      int32_t total = whole_adj;
      if (candidate.pieces.size() > 1) {
        // Prioritize whole-sentence evidence when present; otherwise apply coverage-normalized
        // piece-level boost capped at `piece_personal_boost_cap` so fragmenting a sentence never
        // farms unbounded bonus while verified >=4-byte fragments still generalize (Q12-E, T10-Q08).
        const size_t total_len = std::max<size_t>(
            1, is_whole ? input->raw.size() : static_cast<size_t>(candidate.pieces.back().end));
        int64_t weighted_neg_num = 0;
        int32_t pos_sum = 0;
        for (const Piece& piece : candidate.pieces) {
          if (piece.locked) continue;
          const size_t plen =
              piece.end > piece.begin ? static_cast<size_t>(piece.end - piece.begin) : 0;
          if (plen == 0) continue;
          const int32_t one = adjust(std::string_view(input->raw).substr(piece.begin, plen), piece.text);
          if (one == kBlocked) {
            blocked = true;
            break;
          }
          if (whole_adj == 0 && one != 0) {
            if (one < 0) {
              const size_t eff_len = (plen >= 4 && plen * 2 < total_len) ? (total_len / 2) : plen;
              weighted_neg_num += static_cast<int64_t>(one) * static_cast<int64_t>(eff_len);
            } else {
              pos_sum += one;
            }
          }
        }
        if (!blocked && whole_adj == 0) {
          const int32_t neg_norm =
              static_cast<int32_t>(weighted_neg_num / static_cast<int64_t>(total_len));
          const int32_t clamped_neg =
              std::max<int32_t>(neg_norm, -options_.costs.piece_personal_boost_cap);
          const int32_t clamped_pos =
              std::min<int32_t>(pos_sum, options_.costs.piece_personal_demote_cap);
          total = clamped_neg + clamped_pos;
        }
      }
      if (blocked) return true;
      const int32_t before_cost = candidate.cost;
      candidate.cost += total;
      if (total <= -800) candidate.flags |= kLearned;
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
      entry.feat.f_personal += candidate.cost - before_cost;
      return false;
    });

    // T10-L02: recall up to 4 verified whole-word entries missing from Stage-0 cutoff.
    if (locks.empty() && !whole_entries.empty() && overall_best < std::numeric_limits<int32_t>::max()) {
      std::vector<const LearnItem*> candidates_to_recall;
      for (const LearnItem& item : whole_entries) {
        if (item.adjust == kBlocked) continue;
        if (!(item.flags & kLearnRecallable)) continue;
        if ((item.flags & kLearnRawPattern) && item.raw_pattern != whole_pattern) continue;
        if (!LearnedSwitchAllows(item, options_)) continue;
        const bool present = std::any_of(pool.begin(), pool.end(), [&](const PoolEntry& e) {
          return (e.cand.flags & kSentence) && e.cand.text == item.chosen;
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
        pool.push_back(PoolEntry{
            .cand = Candidate{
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
            },
            .feat = ScoreFeatures{.f_personal = *anchored},
        });
      }
    }
  }

  // T09-P01: a learned or pinned prefix must never overtake a whole-input candidate.
  int32_t best_whole = std::numeric_limits<int32_t>::max();
  for (const PoolEntry& entry : pool) {
    if (entry.cand.flags & kSentence) best_whole = std::min(best_whole, entry.cand.cost);
  }
  const auto cheaper_pool = [](const PoolEntry& a, const PoolEntry& b) {
    return a.cand.cost < b.cand.cost;
  };
  std::stable_sort(pool.begin(), pool.end(), cheaper_pool);
  if (best_whole < std::numeric_limits<int32_t>::max()) {
    const int32_t margin = options_.costs.chinese_prefix_margin;
    const int32_t floor = best_whole > std::numeric_limits<int32_t>::max() - margin
                              ? std::numeric_limits<int32_t>::max()
                              : best_whole + margin;
    for (PoolEntry& entry : pool) {
      if (!(entry.cand.flags & kSentence) && entry.cand.cost < floor) entry.cand.cost = floor;
    }
    std::stable_sort(pool.begin(), pool.end(), cheaper_pool);
  }

  // Layer 1 dedup by internal identity `(surface, target, piece ranges + origins, reading)` so
  // different target languages and segmentations remain distinct through policy evaluation.
  std::vector<PoolEntry> internal;
  internal.reserve(pool.size());
  {
    std::unordered_map<std::string, bool> seen_id;
    for (PoolEntry& entry : pool) {
      if (seen_id.emplace(InternalIdentity(entry.cand), true).second) {
        internal.push_back(std::move(entry));
      }
    }
  }
  if (trace != nullptr) {
    trace->pool.reserve(internal.size());
    trace->pool_features.reserve(internal.size());
    for (const PoolEntry& entry : internal) {
      trace->pool.push_back(entry.cand);
      trace->pool_features.push_back(entry.feat);
    }
    DisplayMerge(internal, options_.candidates, &trace->pre_display, nullptr, nullptr);
  }

  // Layer 2: apply original-language-first policy on the full internal pool before final display
  // surface merge and snapshot truncation (T10-Q06).
  if (options_.level != Level::kAggressive) {
    OriginalLanguageFirst(&internal, options_.costs.original_lang_max_gap);
  }
  DisplayMerge(internal, options_.candidates, &snapshot.candidates,
               trace != nullptr ? &trace->final_features : nullptr, &cut);
  if (locks.empty() && (!learned_ || options_.incognito || learned_->ForInput(input->letters).empty())) {
    BalanceReadings(*input, options_, &snapshot, trace);
  }
  snapshot.more = cut;
  if (timings) timings->ranking += elapsed();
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
  if (learned_ != nullptr && !options_.incognito && learned_->has_recallable()) {
    ProposeLearnedFragments(*input, *learned_, options_, &lattice);
  }

  const auto check_decode = [&](const Options& decode_opts) -> bool {
    const auto try_lang = [&](Lang lang) {
      if (target != nullptr && *target != lang) return false;
      if (!options_.targets[static_cast<int>(lang)]) return false;
      for (const Path& path : Decode(lattice, lang, decode_opts, &*input)) {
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
