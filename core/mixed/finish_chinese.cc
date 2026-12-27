#include "finish.h"

#include <algorithm>
#include <limits>
#include <queue>
#include <set>
#include <vector>

namespace kotomo::mixed {
namespace {

/// Converts librime's native log-probability weight (`word.weight_milli`) and source type into an
/// additive surprisal cost penalty in Mozc cost units (Q12-B, T10-Q02).
/// Returns: 0 when `has_weight` is false or the word is a user dictionary / common entry; larger
///   positive penalty for rare dictionary entries (`刬革`, `讷口`, `染革`) and low-probability
///   composed sentences (`在刘`, `产个`).
int32_t ChineseWeightPenalty(const ChineseWord& word, size_t syllables, const Costs& costs) {
  if (!word.has_weight) return 0;
  if (word.source == ChineseSource::kUserPhrase || word.source == ChineseSource::kUserTable) {
    return 0;
  }
  const int32_t neg_w = std::max<int32_t>(0, -word.weight_milli);
  if (word.composed || word.source == ChineseSource::kSentence) {
    const int32_t baseline =
        std::max<int32_t>(1, static_cast<int32_t>(syllables)) * costs.chinese_composed_base;
    const int32_t excess = std::max<int32_t>(0, neg_w - baseline);
    return std::min<int32_t>(14000, static_cast<int32_t>((static_cast<int64_t>(excess) *
                                                          costs.chinese_weight_scale) /
                                                         1000));
  }
  const int32_t excess = std::max<int32_t>(0, neg_w - costs.chinese_weight_base);
  return std::min<int32_t>(14000, static_cast<int32_t>((static_cast<int64_t>(excess) *
                                                        costs.chinese_weight_scale) /
                                                       1000));
}

/// Computes the extra cost of candidate `rank` within one pinyin run of `syllables` syllables.
int32_t ChineseRunCost(const ChineseWord& word, size_t rank, size_t syllables,
                       int32_t prev_cost, const Costs& costs) {
  const int32_t composed = word.composed ? costs.chinese_composed : 0;
  if (!word.has_weight) {
    return composed + static_cast<int32_t>(rank) * costs.chinese_rank;
  }
  const int32_t weight_pen = ChineseWeightPenalty(word, syllables, costs);
  const int32_t rank_pen = static_cast<int32_t>(rank) * costs.chinese_rank_weighted;
  const int32_t raw = composed + weight_pen + rank_pen;
  return rank == 0 ? raw : std::max(prev_cost + 1, raw);
}

/// Holds one piece slot of a decoded Chinese path and its N-best realizations.
struct ChineseSlot {
  struct Choice {
    Piece piece;
    int32_t extra_cost = 0;    // relative to the slot's best choice (0 for index 0)
    int32_t engine_cost = 0;   // librime surprisal + rank cost
    int32_t length_cost = 0;   // chinese_composed cost when composed
  };
  std::vector<Choice> choices;
};

/// Decomposes the static path cost of a Chinese path into `ScoreFeatures` whose sum equals
/// `path.cost` exactly.
ScoreFeatures ChinesePathFeatures(const Path& path, const Costs& costs) {
  ScoreFeatures f;
  f.f_switch = path.transition_cost;
  for (const Edge* e : path.edges) {
    if (e->locked != nullptr) continue;
    if (e->kind == EdgeKind::kPinyin) {
      int32_t match = (e->fuzzy ? costs.fuzzy : 0) + (e->partial ? costs.unfinished : 0);
      int32_t len = costs.pinyin_syllable;
      int32_t rem = e->cost - match - len;
      f.f_match += match;
      f.f_length += len;
      f.f_switch += rem;  // crossed_hint if any
    } else if (e->kind == EdgeKind::kEnglish) {
      int32_t match = e->fuzzy ? costs.english_correction : 0;
      f.f_match += match;
      f.f_engine += e->cost - match;
    } else {
      f.f_switch += e->cost;
    }
  }
  return f;
}

}  // namespace

Piece MakePiece(const Input& input, size_t begin, size_t end, std::string text, Lang typed,
                Origin origin, bool pinned) {
  const auto [raw_begin, raw_end] = input.Range(begin, end);
  return {.begin = raw_begin,
          .end = raw_end,
          .text = std::move(text),
          .reading = input.letters.substr(begin, end - begin),
          .typed = typed,
          .origin = origin,
          .pinned = pinned};
}

uint8_t PathFlags(const Path& path) {
  uint8_t flags = kSentence;
  for (const Edge* edge : path.edges) {
    if (edge->fuzzy) flags |= kFuzzy;
    if (edge->kind == EdgeKind::kPinyinJa || edge->kind == EdgeKind::kEnJa) flags |= kCross;
  }
  return flags;
}

void FinishChinese(const Input& input, const Path& path, Engines& engines, const Options& options,
                   std::vector<Candidate>* out, bool* cut, std::vector<ScoreFeatures>* features,
                   CancelToken cancel) {
  if (cancel.Cancelled()) return;
  const Costs& costs = options.costs;
  const uint8_t flags = PathFlags(path);
  const ScoreFeatures path_feat = ChinesePathFeatures(path, costs);
  std::vector<ChineseSlot> slots;
  int32_t base_cost = path.cost;
  bool whole_run_only = false;

  for (size_t i = 0; i < path.edges.size();) {
    if (cancel.Cancelled()) return;
    const Edge& first = *path.edges[i];
    if (first.locked != nullptr) {
      slots.push_back({.choices = {{.piece = *first.locked, .extra_cost = 0}}});
      ++i;
      continue;
    }
    if (first.kind != EdgeKind::kPinyin) {
      slots.push_back({.choices = {{.piece = MakePiece(input, first.begin, first.end, first.text,
                                                       Lang::kEnglish, Origin::kEnglish, false),
                                    .extra_cost = 0}}});
      ++i;
      continue;
    }
    std::string syllables;
    size_t end = i;
    for (; end < path.edges.size() && path.edges[end]->kind == EdgeKind::kPinyin; ++end) {
      if (!syllables.empty()) syllables += '\'';
      syllables += path.edges[end]->text;
    }
    const size_t syl_count = end - i;
    const bool whole_run = (i == 0 && end == path.edges.size());
    whole_run_only = whole_run;
    // Adaptive in-sentence N-best recall (Q12-B, T10-Q02): query top 4 homophones for pinyin
    // sub-runs inside mixed sentences instead of hardcoded 1, pruned by librime weight margin.
    const size_t sub_limit = std::min<size_t>(options.alternatives, 4);
    const bool contextual = whole_run && options.contextual_chinese && !(flags & kFuzzy);
    const size_t recall = syl_count == 1 ? kContextRecall : syl_count == 2 ? 16 : 0;
    const size_t limit = whole_run ? (contextual ? std::max(options.alternatives, recall) : options.alternatives)
                                   : std::max<size_t>(1, sub_limit);
    std::vector<ChineseWord> conversions = engines.Chinese(syllables, limit);
    if (conversions.empty()) return;
    if (whole_run && conversions.size() >= limit) *cut = true;

    ChineseSlot slot;
    const size_t span_begin = first.begin;
    const size_t span_end = path.edges[end - 1]->end;
    const int32_t best_weight = conversions.front().weight_milli;
    const bool best_has_weight = conversions.front().has_weight;
    int32_t best_run_cost = 0;
    int32_t prev_run_cost = 0;
    constexpr int32_t kSubRunWeightMargin = 7000;  // ~7 nats below best in mixed sub-runs

    for (size_t rank = 0; rank < conversions.size(); ++rank) {
      const ChineseWord& w = conversions[rank];
      if (!whole_run && rank > 0 && best_has_weight && w.has_weight &&
          (best_weight - w.weight_milli) > kSubRunWeightMargin) {
        continue;
      }
      const int32_t run_cost = ChineseRunCost(w, rank, syl_count, prev_run_cost, costs);
      const int32_t comp_cost = w.composed ? costs.chinese_composed : 0;
      if (rank == 0) {
        best_run_cost = run_cost;
        base_cost += best_run_cost;
      }
      prev_run_cost = run_cost;
      slot.choices.push_back(
          {.piece = MakePiece(input, span_begin, span_end, w.text, Lang::kChinese, Origin::kRime,
                              false),
           .extra_cost = run_cost - best_run_cost,
           .engine_cost = run_cost - comp_cost,
           .length_cost = comp_cost});
    }
    slots.push_back(std::move(slot));
    i = end;
  }

  if (slots.empty()) return;
  if (whole_run_only) {
    // Fast path: single whole-input pinyin run emits every conversion in order.
    for (const ChineseSlot::Choice& ch : slots.front().choices) {
      out->push_back(Candidate{.text = ch.piece.text,
                               .target = Lang::kChinese,
                               .cost = base_cost + ch.extra_cost,
                               .flags = flags,
                               .pieces = {ch.piece}});
      if (features != nullptr) {
        ScoreFeatures f = path_feat;
        f.f_engine += ch.engine_cost;
        f.f_length += ch.length_cost;
        features->push_back(f);
      }
    }
    return;
  }

  // Multi-slot mixed Chinese sentence: best-first N-best expansion across slots (capped cleanly).
  const size_t max_emit = std::min<size_t>(std::max<size_t>(1, options.alternatives), 6);
  struct State {
    int32_t extra = 0;
    std::vector<size_t> idx;
    bool operator>(const State& o) const { return extra > o.extra; }
  };
  std::priority_queue<State, std::vector<State>, std::greater<State>> pq;
  std::set<std::vector<size_t>> visited;
  std::vector<size_t> init(slots.size(), 0);
  visited.insert(init);
  pq.push({0, std::move(init)});

  size_t emitted = 0;
  while (!pq.empty() && emitted < max_emit) {
    if (cancel.Cancelled()) return;
    State cur = pq.top();
    pq.pop();
    Candidate sentence{.text = {},
                       .target = Lang::kChinese,
                       .cost = base_cost + cur.extra,
                       .flags = flags,
                       .pieces = {}};
    ScoreFeatures f = path_feat;
    sentence.pieces.reserve(slots.size());
    for (size_t s = 0; s < slots.size(); ++s) {
      const ChineseSlot::Choice& ch = slots[s].choices[cur.idx[s]];
      sentence.text += ch.piece.text;
      sentence.pieces.push_back(ch.piece);
      f.f_engine += ch.engine_cost;
      f.f_length += ch.length_cost;
    }
    out->push_back(std::move(sentence));
    if (features != nullptr) features->push_back(f);
    ++emitted;

    if (emitted < max_emit) {
      for (size_t s = 0; s < slots.size(); ++s) {
        if (cur.idx[s] + 1 >= slots[s].choices.size()) continue;
        std::vector<size_t> next_idx = cur.idx;
        next_idx[s] += 1;
        if (!visited.insert(next_idx).second) continue;
        const int32_t next_extra = cur.extra - slots[s].choices[cur.idx[s]].extra_cost +
                                   slots[s].choices[next_idx[s]].extra_cost;
        pq.push({next_extra, std::move(next_idx)});
      }
    }
  }
}

void FinishChinesePrefixes(const Input& input, const Lattice& lattice, std::span<const Path> paths,
                           Engines& engines, const Options& options, std::vector<Candidate>* out,
                           bool* cut, std::vector<ScoreFeatures>* features, CancelToken cancel) {
  if (cancel.Cancelled()) return;
  if (options.paths == 1 && input.size() >= 16) return;
  constexpr size_t kMaxPrefixSyllables = 3;
  std::vector<const Edge*> leading;
  if (!paths.empty()) {
    for (const Edge* edge : paths.front().edges) {
      if (edge->kind != EdgeKind::kPinyin || edge->fuzzy || edge->partial) break;
      leading.push_back(edge);
      if (leading.size() == kMaxPrefixSyllables) break;
    }
  } else {
    size_t pos = 0;
    while (pos < input.size() && leading.size() < kMaxPrefixSyllables) {
      const Edge* best = nullptr;
      for (const Edge& edge : lattice.From(pos)) {
        if (edge.kind != EdgeKind::kPinyin || edge.fuzzy || edge.partial) continue;
        if (best == nullptr || edge.cost < best->cost ||
            (edge.cost == best->cost && edge.end > best->end)) {
          best = &edge;
        }
      }
      if (best == nullptr) break;
      leading.push_back(best);
      pos = best->end;
    }
  }
  if (leading.empty()) return;

  int32_t zh_best = std::numeric_limits<int32_t>::max();
  int32_t any_best = std::numeric_limits<int32_t>::max();
  std::vector<std::pair<int32_t, std::string_view>> whole_sentences;
  for (const Candidate& c : *out) {
    if (!(c.flags & kSentence)) continue;
    any_best = std::min(any_best, c.cost);
    if (c.target == Lang::kChinese) zh_best = std::min(zh_best, c.cost);
    whole_sentences.emplace_back(c.cost, c.text);
  }
  int32_t shield = 0;
  if (any_best != std::numeric_limits<int32_t>::max()) {
    std::stable_sort(whole_sentences.begin(), whole_sentences.end(),
                     [](const auto& a, const auto& b) { return a.first < b.first; });
    size_t kept = 0;
    std::string_view prev[3];
    for (const auto& [cost, text] : whole_sentences) {
      if (cost > any_best + 3500) break;
      bool dup = false;
      for (size_t k = 0; k < kept; ++k) dup = dup || prev[k] == text;
      if (dup) continue;
      shield = cost;
      prev[kept++] = text;
      if (kept == 3) break;
    }
  }
  if (zh_best == std::numeric_limits<int32_t>::max()) {
    if (any_best != std::numeric_limits<int32_t>::max()) {
      zh_best = any_best;
    } else if (!paths.empty()) {
      zh_best = paths.front().cost + options.costs.chinese_composed;
    } else {
      zh_best = static_cast<int32_t>(leading.size()) * options.costs.pinyin_syllable +
                options.costs.chinese_composed;
    }
  }
  const int32_t base = std::max(
      {shield > 0 ? shield + 200 : 0, zh_best + options.costs.chinese_prefix_margin,
       options.costs.chinese_prefix});

  for (size_t count = leading.size(); count >= 1; --count) {
    if (cancel.Cancelled()) return;
    const size_t end = leading[count - 1]->end;
    if (end >= input.size()) continue;
    std::string syllables;
    for (size_t i = 0; i < count; ++i) {
      if (!syllables.empty()) syllables += '\'';
      syllables += leading[i]->text;
    }
    const size_t limit =
        count == 1 ? std::min<size_t>(options.alternatives, 60) : std::min<size_t>(options.alternatives, 6);
    if (limit == 0) continue;
    std::vector<ChineseWord> conversions = engines.Chinese(syllables, limit);
    if (conversions.size() >= options.alternatives) *cut = true;
    const int32_t length_step = static_cast<int32_t>(kMaxPrefixSyllables - count) * 400;
    for (size_t rank = 0; rank < conversions.size(); ++rank) {
      if (count >= 2 && conversions[rank].composed) continue;
      const int32_t weight_pen = ChineseWeightPenalty(conversions[rank], count, options.costs) / 4;
      const int32_t cost = base + length_step + static_cast<int32_t>(rank) * 1200 + weight_pen +
                           (conversions[rank].composed ? options.costs.chinese_composed : 0);
      std::string text = std::move(conversions[rank].text);
      Candidate candidate{.text = text,
                          .target = Lang::kChinese,
                          .cost = cost,
                          .flags = 0,
                          .pieces = {MakePiece(input, 0, end, text, Lang::kChinese, Origin::kRime,
                                               false)}};
      out->push_back(std::move(candidate));
      if (features != nullptr) {
        features->push_back(ScoreFeatures{.f_length = cost});
      }
    }
  }
}

void FinishEnglish(const Input& input, const Path& path, std::vector<Candidate>* out,
                   std::vector<ScoreFeatures>* features) {
  Candidate sentence{.text = {}, .target = Lang::kEnglish, .cost = path.cost,
                     .flags = PathFlags(path), .pieces = {}};
  ScoreFeatures f{.f_switch = path.transition_cost};
  for (const Edge* edge : path.edges) {
    if (!sentence.text.empty()) sentence.text += ' ';
    sentence.text += edge->text;
    sentence.pieces.push_back(edge->locked != nullptr
                                  ? *edge->locked
                                  : MakePiece(input, edge->begin, edge->end, edge->text,
                                              Lang::kEnglish, Origin::kEnglish, false));
    if (edge->locked != nullptr) continue;
    // Split English edge cost into engine probability vs fuzzy match penalty cleanly.
    if (edge->fuzzy) {
      // Exact match penalty is approximated cleanly by splitting correction from base score.
      f.f_match += edge->cost;
    } else {
      f.f_engine += edge->cost;
    }
  }
  out->push_back(std::move(sentence));
  if (features != nullptr) features->push_back(f);
}

}  // namespace kotomo::mixed
