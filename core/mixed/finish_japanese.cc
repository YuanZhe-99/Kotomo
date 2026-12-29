#include <algorithm>
#include <queue>
#include <set>
#include <string>
#include <unordered_set>
#include <vector>

#include "finish.h"

namespace kotomo::mixed {
namespace {

/// Decides whether an edge must stay outside Mozc's single-call `PinnedConvert` (Q12-B, T10-Q03).
/// Notes: only trailing pending romaji (`kPending`) or edges whose text cannot cross the host
///   span wire format (`:` / whitespace controls) stay outside. English words and locked non-kana
///   pieces enter Mozc as `FIXED_VALUE` spans so Mozc evaluates the full sentence context.
bool Outside(const Edge& edge) {
  if (edge.kind == EdgeKind::kPending) return true;
  if (edge.kind != EdgeKind::kKana && edge.reading.empty()) {
    if (edge.text.empty() || edge.text.find_first_of(":\t\r\n") != std::string::npos) return true;
  }
  return false;
}

/// Returns the reading string sent to Mozc for `edge` (its hiragana reading when present, or its
/// verbatim surface for English / non-kana locked spans entering as `FIXED_VALUE`).
std::string_view SpanReading(const Edge& edge) {
  return edge.reading.empty() ? std::string_view(edge.text) : std::string_view(edge.reading);
}

/// The most Mozc reports for a segment it has no word for and only echoes in kana (0 for the
/// hiragana, 1 for the katakana).
constexpr int32_t kEchoCost = 1;

/// Counts UTF-8 code points in `text`, used to scale `Costs::kana_echo` by echoed kana count.
int32_t CodePoints(std::string_view text) {
  int32_t count = 0;
  for (const char c : text) count += (static_cast<unsigned char>(c) & 0xc0) != 0x80 ? 1 : 0;
  return std::max<int32_t>(1, count);
}

/// Returns: where a pinned edge's text came from.
Origin PinnedOrigin(EdgeKind kind) {
  return kind == EdgeKind::kPinyinJa ? Origin::kPinyinJa
         : kind == EdgeKind::kEnJa   ? Origin::kEnJa
                                     : Origin::kRule;
}

/// Per-piece alternative choices retained from Mozc's per-segment candidate lists (T10-Q03).
struct PieceChoices {
  struct Alt {
    std::string text;
    int32_t delta = 0;  // monotonic cost delta above candidate 0 (>= 0)
  };
  std::vector<Alt> alts;  // index 0 is always the top-1 text with delta 0
};

/// Holds Mozc conversion cost split between normal dictionary cost and echoed-kana penalty, plus
/// whether every non-pinned segment in the stretch was echoed kana (`cost <= kEchoCost`).
struct StretchResult {
  int32_t total = -1;
  int32_t echo_cost = 0;
  bool any_real_segment = false;
  bool any_echo_segment = false;
};

/// Converts the edges [first, last) of a path in one Mozc `PinnedConvert` call, appends one piece
/// per segment, and records per-piece Mozc alternatives for N-best whole-sentence expansion.
/// Returns: StretchResult with total < 0 when Mozc converts nothing.
StretchResult ConvertStretch(const Input& input, const Path& path, size_t first, size_t last,
                             Engines& engines, bool incognito, const Costs& costs,
                             std::vector<Piece>* pieces, std::vector<PieceChoices>* piece_choices,
                             std::vector<JapaneseWord>* only) {
  StretchResult result;
  std::vector<JapaneseSpan> spans;
  bool free_run = false;
  bool fuzzy = false;
  for (size_t i = first; i < last; ++i) {
    const Edge& edge = *path.edges[i];
    fuzzy = fuzzy || (edge.kind == EdgeKind::kKana && edge.fuzzy);
    if (edge.kind == EdgeKind::kKana) {
      // A delimiter the person typed ends the span: Mozc keeps the boundary (feedback A3).
      const bool hinted = edge.begin > 0 && input.hint[edge.begin];
      if (free_run && hinted) spans.back().fixed = true;
      if (!free_run || hinted) spans.push_back({.reading = {}, .surface = {}, .fixed = hinted});
      spans.back().reading += edge.reading;
      free_run = true;
    } else {
      if (free_run && edge.begin > 0 && input.hint[edge.begin]) spans.back().fixed = true;
      spans.push_back({.reading = std::string(SpanReading(edge)), .surface = edge.text});
      free_run = false;
    }
  }
  const auto segments = engines.Japanese(spans, incognito);
  if (!segments || segments->empty()) return result;
  // Mozc's costs are per segment, so more segments cost more for the same sentence. Typed
  // boundaries must not make a reading dearer: it costs what it does without them, if less.
  int32_t unhinted = -1;
  int32_t unhinted_echo = 0;
  if (std::any_of(spans.begin(), spans.end(), [](const JapaneseSpan& s) { return s.fixed; })) {
    std::vector<JapaneseSpan> merged;
    for (const JapaneseSpan& span : spans) {
      if (span.surface.empty() && !merged.empty() && merged.back().surface.empty()) {
        merged.back().reading += span.reading;
      } else {
        merged.push_back({.reading = span.reading, .surface = span.surface});
      }
    }
    if (const auto free_segments = engines.Japanese(merged, incognito)) {
      unhinted = 0;
      for (const JapaneseSegment& segment : *free_segments) {
        if (!segment.pinned && !segment.words.empty()) {
          const int32_t raw_cost = segment.words.front().cost;
          unhinted += raw_cost;
          if (raw_cost <= kEchoCost) {
            const int32_t ep = costs.kana_echo * CodePoints(segment.reading);
            unhinted += ep;
            unhinted_echo += ep;
          }
        }
      }
    }
  }

  int32_t cost = 0;
  int32_t echo_cost = 0;
  size_t edge_index = first;   // the first edge not yet given to a piece
  size_t reading_covered = 0;  // SpanReading bytes of the edges before edge_index
  size_t reading_wanted = 0;   // reading bytes of the segments so far
  const size_t pieces_before = pieces->size();
  for (size_t s = 0; s < segments->size(); ++s) {
    const JapaneseSegment& segment = (*segments)[s];
    if (segment.words.empty()) return result;
    const bool echoed = !segment.pinned && segment.words.front().cost <= kEchoCost;
    if (fuzzy && echoed) return result;
    reading_wanted += segment.reading.size();
    const size_t begin_edge = edge_index;
    while (edge_index < last &&
           (reading_covered < reading_wanted || s + 1 == segments->size())) {
      reading_covered += SpanReading(*path.edges[edge_index]).size();
      ++edge_index;
    }
    if (!segment.pinned) {
      cost += segment.words.front().cost;
      if (echoed) {
        const int32_t ep = costs.kana_echo * CodePoints(segment.reading);
        cost += ep;
        echo_cost += ep;
        result.any_echo_segment = true;
      } else {
        result.any_real_segment = true;
      }
    } else if (begin_edge < edge_index && path.edges[begin_edge]->locked == nullptr) {
      result.any_real_segment = true;
    }
    if (begin_edge == edge_index) {  // no letters left for this segment
      if (pieces->size() == pieces_before) return result;
      pieces->back().text += segment.words.front().text;
      if (!piece_choices->empty() && !piece_choices->back().alts.empty()) {
        piece_choices->back().alts.front().text = pieces->back().text;
        piece_choices->back().alts.resize(1);
      }
      continue;
    }
    const Edge& head = *path.edges[begin_edge];
    if (head.locked != nullptr && segment.pinned && edge_index == begin_edge + 1) {
      pieces->push_back(*head.locked);  // exactly as the person chose it
      piece_choices->push_back({.alts = {{.text = head.locked->text, .delta = 0}}});
      continue;
    }
    if (head.kind == EdgeKind::kEnglish && segment.pinned && edge_index == begin_edge + 1) {
      Piece piece = MakePiece(input, head.begin, head.end, head.text, Lang::kEnglish,
                              Origin::kEnglish, false);
      pieces->push_back(std::move(piece));
      piece_choices->push_back({.alts = {{.text = head.text, .delta = 0}}});
      continue;
    }
    const bool pinned = segment.pinned && edge_index == begin_edge + 1 && Pinned(head.kind);
    Piece piece = MakePiece(input, head.begin, path.edges[edge_index - 1]->end,
                            segment.words.front().text, pinned ? Typed(head.kind) : Lang::kJapanese,
                            pinned ? PinnedOrigin(head.kind) : Origin::kMozc, pinned);
    piece.reading = segment.reading;
    pieces->push_back(std::move(piece));

    PieceChoices choices;
    choices.alts.push_back({.text = segment.words.front().text, .delta = 0});
    const bool has_fixed_boundary =
        std::any_of(spans.begin(), spans.end(), [](const JapaneseSpan& sp) { return sp.fixed; });
    if (!segment.pinned && !pinned && !fuzzy && !has_fixed_boundary) {
      int32_t floor_delta = 0;
      const int32_t top_cost = segment.words.front().cost;
      constexpr size_t kMaxSegAlts = 4;
      constexpr int32_t kMaxSegDelta = 3500;
      for (size_t k = 1; k < segment.words.size() && choices.alts.size() < kMaxSegAlts; ++k) {
        const JapaneseWord& w = segment.words[k];
        if (w.text.empty() || (!w.reading.empty() && w.reading != segment.reading)) continue;
        bool dup = false;
        for (const auto& prev : choices.alts) {
          if (prev.text == w.text) {
            dup = true;
            break;
          }
        }
        if (dup) continue;
        int32_t raw_delta = w.cost - top_cost;
        if (w.cost <= kEchoCost && top_cost > kEchoCost) {
          raw_delta += costs.kana_echo * CodePoints(segment.reading);
        }
        if (raw_delta > kMaxSegDelta) continue;
        floor_delta = std::max(floor_delta + 1, raw_delta);
        choices.alts.push_back({.text = w.text, .delta = floor_delta});
      }
    }
    piece_choices->push_back(std::move(choices));
  }
  if (only != nullptr && segments->size() == 1 && !segments->front().pinned) {
    *only = segments->front().words;
  }
  if (unhinted >= 0 && unhinted < cost) {
    cost = unhinted;
    echo_cost = unhinted_echo;
  }
  result.total = cost;
  result.echo_cost = echo_cost;
  return result;
}

/// Decomposes the non-kana path cost of a Japanese path into `ScoreFeatures` whose sum equals
/// `path.cost - sum(costs.kana * edge.units)` exactly.
ScoreFeatures JapanesePathFeatures(const Path& path, const Costs& costs) {
  ScoreFeatures f;
  f.f_switch = path.transition_cost;
  for (const Edge* e : path.edges) {
    if (e->locked != nullptr) continue;
    switch (e->kind) {
      case EdgeKind::kKana: {
        const int32_t non_kana = e->cost - costs.kana * e->units;
        if (e->fuzzy) {
          const int32_t fuzzy = costs.japanese_fuzzy;
          f.f_match += fuzzy;
          f.f_switch += non_kana - fuzzy;
        } else {
          f.f_match += non_kana;  // doubled_n or crossed_hint
        }
        break;
      }
      case EdgeKind::kPinyinJa:
      case EdgeKind::kEnJa: {
        const int32_t eng = static_cast<int32_t>(e->base_cost) + costs.japanese_word;
        const int32_t match = (e->fuzzy ? costs.english_correction : 0) +
                              (e->transliteration ? costs.transliteration : 0);
        f.f_engine += eng;
        f.f_match += match;
        f.f_switch += e->cost - eng - match;
        break;
      }
      case EdgeKind::kEnglish: {
        const int32_t match = e->fuzzy ? costs.english_correction : 0;
        f.f_match += match;
        f.f_engine += e->cost - match;
        break;
      }
      case EdgeKind::kParticle:
      case EdgeKind::kPending:
        f.f_length += e->cost;
        break;
      default:
        f.f_switch += e->cost;
        break;
    }
  }
  return f;
}

}  // namespace

void FinishJapanese(const Input& input, const Path& path, Engines& engines, const Options& options,
                    std::vector<Candidate>* out, std::vector<ScoreFeatures>* features,
                    CancelToken cancel) {
  if (cancel.Cancelled()) return;
  const Costs& costs = options.costs;
  Candidate sentence{.text = {}, .target = Lang::kJapanese, .cost = path.cost,
                     .flags = PathFlags(path), .pieces = {}};
  ScoreFeatures base_feat = JapanesePathFeatures(path, costs);
  bool any_real = false;
  bool any_echo = false;
  const bool one_free_run = std::all_of(path.edges.begin(), path.edges.end(), [](const Edge* e) {
    return e->kind == EdgeKind::kKana;
  });  // false with any locked piece: a lock is never offered alternatives
  std::vector<JapaneseWord> alternatives;
  std::vector<PieceChoices> piece_choices;
  for (size_t i = 0; i < path.edges.size();) {
    if (cancel.Cancelled()) return;
    const Edge& edge = *path.edges[i];
    if (Outside(edge)) {
      Piece p = edge.locked != nullptr
                    ? *edge.locked
                : edge.kind == EdgeKind::kPending
                    ? MakePiece(input, edge.begin, edge.end, edge.text, Lang::kJapanese,
                                Origin::kRule, false)
                    : MakePiece(input, edge.begin, edge.end, edge.text, Lang::kEnglish,
                                Origin::kEnglish, false);
      if (edge.kind == EdgeKind::kEnglish) any_real = true;
      piece_choices.push_back({.alts = {{.text = p.text, .delta = 0}}});
      sentence.pieces.push_back(std::move(p));
      ++i;
      continue;
    }
    size_t end = i;
    bool has_free = false;
    for (; end < path.edges.size() && !Outside(*path.edges[end]); ++end) {
      if (path.edges[end]->kind == EdgeKind::kKana) {
        // Mozc's cost replaces the decoder's estimate.
        sentence.cost -= costs.kana * path.edges[end]->units;
        has_free = true;
      }
    }
    const StretchResult stretch = ConvertStretch(
        input, path, i, end, engines, options.incognito, costs, &sentence.pieces, &piece_choices,
        one_free_run ? &alternatives : nullptr);
    if (stretch.total < 0) return;
    sentence.cost += stretch.total + (has_free ? costs.japanese_bias : 0);
    base_feat.f_engine += (stretch.total - stretch.echo_cost) + (has_free ? costs.japanese_bias : 0);
    base_feat.f_echo += stretch.echo_cost;
    any_real = any_real || stretch.any_real_segment;
    any_echo = any_echo || stretch.any_echo_segment;
    i = end;
  }
  base_feat.all_echoed_kana = any_echo && !any_real;
  for (const Piece& piece : sentence.pieces) sentence.text += piece.text;
  out->push_back(sentence);
  if (features != nullptr) features->push_back(base_feat);

  // Single-segment free kana path: preserve full Mozc candidate list (up to options.alternatives).
  if (!alternatives.empty()) {
    int32_t floor = sentence.cost;
    for (size_t rank = 1; rank < alternatives.size() && rank < options.alternatives; ++rank) {
      if (alternatives[rank].text.empty() || (!alternatives[rank].reading.empty() &&
          alternatives[rank].reading != sentence.pieces.front().reading)) continue;
      Candidate other = sentence;
      other.text = alternatives[rank].text;
      other.pieces.front().text = alternatives[rank].text;
      // Mozc's rewriters reorder its list without changing costs: keep the list's order.
      floor = std::max(floor + 1,
                       sentence.cost - alternatives.front().cost + alternatives[rank].cost);
      const int32_t delta = floor - sentence.cost;
      other.cost = floor;
      out->push_back(std::move(other));
      if (features != nullptr) {
        ScoreFeatures af = base_feat;
        af.f_engine += delta;
        af.all_echoed_kana = alternatives[rank].cost <= kEchoCost;
        features->push_back(af);
      }
    }
    return;
  }

  // Multi-segment N-best combinations (Q12-B, T10-Q03): vary non-pinned segments while keeping
  // pinned/English/locked pieces intact, emitting up to min(options.alternatives, 4) total.
  const bool has_multi_alt =
      piece_choices.size() == sentence.pieces.size() &&
      std::any_of(piece_choices.begin(), piece_choices.end(),
                  [](const PieceChoices& pc) { return pc.alts.size() > 1; });
  if (!has_multi_alt || options.alternatives <= 1) return;

  const size_t max_total = std::min<size_t>(options.alternatives, 4);
  struct State {
    int32_t delta = 0;
    std::vector<size_t> idx;
    bool operator>(const State& o) const { return delta > o.delta; }
  };
  std::priority_queue<State, std::vector<State>, std::greater<State>> pq;
  std::set<std::vector<size_t>> visited;
  std::unordered_set<std::string> emitted_texts;
  emitted_texts.insert(sentence.text);

  std::vector<size_t> init(piece_choices.size(), 0);
  visited.insert(init);
  for (size_t p = 0; p < piece_choices.size(); ++p) {
    if (piece_choices[p].alts.size() <= 1) continue;
    std::vector<size_t> next_idx = init;
    next_idx[p] = 1;
    if (visited.insert(next_idx).second) {
      pq.push({piece_choices[p].alts[1].delta, std::move(next_idx)});
    }
  }

  size_t emitted = 1;
  while (!pq.empty() && emitted < max_total) {
    if (cancel.Cancelled()) return;
    State cur = pq.top();
    pq.pop();
    Candidate other = sentence;
    other.text.clear();
    for (size_t p = 0; p < other.pieces.size(); ++p) {
      other.pieces[p].text = piece_choices[p].alts[cur.idx[p]].text;
      other.text += other.pieces[p].text;
    }
    other.cost = sentence.cost + cur.delta;
    if (emitted_texts.insert(other.text).second) {
      out->push_back(std::move(other));
      if (features != nullptr) {
        ScoreFeatures af = base_feat;
        af.f_engine += cur.delta;
        features->push_back(af);
      }
      ++emitted;
    }
    if (emitted < max_total) {
      for (size_t p = 0; p < piece_choices.size(); ++p) {
        if (cur.idx[p] + 1 >= piece_choices[p].alts.size()) continue;
        std::vector<size_t> next_idx = cur.idx;
        next_idx[p] += 1;
        if (!visited.insert(next_idx).second) continue;
        const int32_t next_delta = cur.delta - piece_choices[p].alts[cur.idx[p]].delta +
                                   piece_choices[p].alts[next_idx[p]].delta;
        pq.push({next_delta, std::move(next_idx)});
      }
    }
  }
}

}  // namespace kotomo::mixed
