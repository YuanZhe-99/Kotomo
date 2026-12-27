#include "decode.h"

#include <algorithm>
#include <cctype>
#include <set>
#include <tuple>

namespace kotomo::mixed {
namespace {

/// Holds a partial path's stateful beam entry: `(position, target, prev_source_lang,
/// prev_pos_class, boundary_state, switches)`.
struct Node {
  int32_t cost = 0;
  int32_t preference = 0;  // beam ordering only, never charged again in the finished path
  int32_t transition_cost = 0;
  const Edge* edge = nullptr;  // null only for the start node
  int32_t parent = -1;         // index among the nodes at edge->begin
  uint8_t switches = 0;        // prior language switches along this partial path
  uint8_t prev_lang = 3;       // 0..2 = Lang, 3 = start/locked
  uint8_t prev_pos = 0;        // CrossPos of previous edge
  bool boundary_hinted = false;
};

/// Returns true for an interior lowercase English token of at most 2 letters that is not bounded
/// by explicit user delimiters on both sides (`米an接`, `新宿的他be有`, `电车你no如`).
bool IsUnspacedShortInteriorEnglish(const Edge& edge, const Input* input) {
  if (edge.kind != EdgeKind::kEnglish || input == nullptr) return false;
  const size_t len = edge.end - edge.begin;
  if (len == 0 || len > 2) return false;
  if (edge.begin == 0 || edge.end >= input->size()) return false;
  if (!edge.text.empty() && std::isupper(static_cast<unsigned char>(edge.text.front()))) {
    return false;  // explicit uppercase acronym (`AI`, `TV`)
  }
  const bool left_hint = input->hint[edge.begin];
  const bool right_hint = input->hint[edge.end];
  return !left_hint || !right_hint;
}

/// Computes a structural signature of a decoded path so Stage-0 diversity picks paths with
/// genuinely different language/cross-language structure (e.g. pure-kana vs `PinyinJa` vs `EnJa`
/// vs embedded English, and distinct cross-language edge spans).
std::tuple<bool, bool, bool, std::vector<std::pair<uint16_t, uint16_t>>> PathStructure(
    const Path& path) {
  bool has_p2j = false, has_e2j = false, has_en = false;
  std::vector<std::pair<uint16_t, uint16_t>> cross_spans;
  for (const Edge* e : path.edges) {
    if (e->kind == EdgeKind::kPinyinJa) {
      has_p2j = true;
      cross_spans.emplace_back(e->begin, e->end);
    } else if (e->kind == EdgeKind::kEnJa) {
      has_e2j = true;
      cross_spans.emplace_back(e->begin, e->end);
    } else if (e->kind == EdgeKind::kEnglish) {
      has_en = true;
    }
  }
  return {has_p2j, has_e2j, has_en, std::move(cross_spans)};
}

}  // namespace

int32_t Transition(const Edge* previous, const Edge& next, Lang target, const Costs& costs) {
  return StatefulTransition(previous, next, target, 0, nullptr, costs, nullptr);
}

int32_t StatefulTransition(const Edge* previous, const Edge& next, Lang target,
                           uint8_t prev_switches, const Input* input, const Costs& costs,
                           bool* switched) {
  if (switched != nullptr) *switched = false;
  int32_t cost = 0;
  if (next.kind == EdgeKind::kParticle) {
    if (previous == nullptr || previous->kind == EdgeKind::kParticle) return -1;
    if (previous->kind == EdgeKind::kPinyinJa || previous->kind == EdgeKind::kEnJa) {
      if (previous->pos == CrossPos::kDependent) return -1;
      if (previous->pos == CrossPos::kContentOther) cost += costs.particle_non_noun;
    }
  }
  if (next.kind == EdgeKind::kPending) {
    // Letters that begin a kana continue Japanese, not an English word or nothing.
    if (previous == nullptr || previous->kind == EdgeKind::kEnglish ||
        previous->kind == EdgeKind::kPending) {
      return -1;
    }
  }
  if (next.kind == EdgeKind::kEnglish) {
    if (target == Lang::kChinese) cost += costs.english_in_chinese;
    if (target == Lang::kJapanese) cost += costs.english_in_japanese;
    if ((target == Lang::kChinese || target == Lang::kJapanese) &&
        IsUnspacedShortInteriorEnglish(next, input)) {
      cost += costs.short_english_unspaced;
    }
  }
  const bool locked = next.kind == EdgeKind::kLocked ||
                      (previous != nullptr && previous->kind == EdgeKind::kLocked);
  if (!locked && previous != nullptr && Typed(previous->kind) != Typed(next.kind)) {
    if (switched != nullptr) *switched = true;
    const bool hinted =
        input != nullptr && next.begin > 0 && next.begin < input->hint.size() && input->hint[next.begin];
    cost += hinted ? costs.language_switch_hinted : costs.language_switch;
    // Escalate repeated switches without an explicit user delimiter (`Zh -> En -> Zh` inside a
    // single unspaced token) while allowing clean single switches or space-delimited tokens.
    if (!hinted && prev_switches >= 1) {
      const int32_t repeat = std::min<int32_t>(prev_switches, 3);
      cost += costs.repeated_switch * repeat;
    }
  }
  return cost;
}

std::vector<Path> Decode(const Lattice& lattice, Lang target, const Options& options,
                         const Input* input) {
  std::vector<std::vector<Node>> nodes(lattice.end() + 1);
  nodes[0].push_back({});
  const auto cheaper = [](const Node& a, const Node& b) {
    return a.cost + a.preference < b.cost + b.preference;
  };
  for (size_t position = 0; position <= lattice.end(); ++position) {
    std::vector<Node>& here = nodes[position];
    const size_t outgoing = position < lattice.end() ? lattice.From(position).size() : 0;
    const size_t adaptive_beam =
        outgoing >= 10 ? std::min<size_t>(options.beam * 2, 32) : options.beam;
    const size_t keep = position == lattice.end() ? options.paths : adaptive_beam;
    std::stable_sort(here.begin(), here.end(), cheaper);
    if (here.size() > keep) {
      if (position < lattice.end() && keep >= 6) {
        // Retain state diversity across `(prev_lang, switches > 0)` so high-ambiguity positions do
        // not prune all cross-language or pure-language partial paths before engine finishing.
        std::vector<Node> kept;
        kept.reserve(keep);
        std::vector<bool> taken(here.size(), false);
        const size_t top_direct = (keep * 2) / 3;
        for (size_t i = 0; i < top_direct && i < here.size(); ++i) {
          kept.push_back(here[i]);
          taken[i] = true;
        }
        std::set<std::pair<uint8_t, bool>> seen_buckets;
        for (const Node& n : kept) seen_buckets.emplace(n.prev_lang, n.switches > 0);
        for (size_t i = top_direct; i < here.size() && kept.size() < keep; ++i) {
          const auto bucket = std::pair{here[i].prev_lang, here[i].switches > 0};
          if (seen_buckets.insert(bucket).second) {
            kept.push_back(here[i]);
            taken[i] = true;
          }
        }
        for (size_t i = top_direct; i < here.size() && kept.size() < keep; ++i) {
          if (!taken[i]) kept.push_back(here[i]);
        }
        here = std::move(kept);
      } else {
        here.resize(keep);
      }
    }
    if (position == lattice.end()) break;
    for (size_t index = 0; index < here.size(); ++index) {
      const Node& prev = here[index];
      for (const Edge& edge : lattice.From(position)) {
        if (!Allowed(edge.kind, target)) continue;
        bool did_switch = false;
        const int32_t transition = StatefulTransition(prev.edge, edge, target, prev.switches,
                                                      input, options.costs, &did_switch);
        if (transition < 0) continue;
        const uint8_t next_switches =
            static_cast<uint8_t>(std::min<int>(255, prev.switches + (did_switch ? 1 : 0)));
        const bool hinted_end =
            input != nullptr && edge.end < input->hint.size() && input->hint[edge.end];
        // Preserve promising continuations before the beam narrows. A single leading preference
        // per path prevents fragmented spellings from earning it again at every syllable.
        int32_t preference = prev.preference;
        if (prev.edge == nullptr && edge.kind != EdgeKind::kLocked) {
          const int lang = static_cast<int>(Typed(edge.kind));
          const int manual = options.bias[lang];
          const int recent = options.incognito ? 0 : options.context_bias[lang];
          if (recent != 0 || std::abs(manual) > 400) {
            preference = std::clamp((manual + recent) / 3, -1200, 1200);
          }
        }
        nodes[edge.end].push_back({
            .cost = prev.cost + edge.cost + transition,
            .preference = preference,
            .transition_cost = prev.transition_cost + transition,
            .edge = &edge,
            .parent = static_cast<int32_t>(index),
            .switches = next_switches,
            .prev_lang = edge.kind == EdgeKind::kLocked ? uint8_t{3}
                                                        : static_cast<uint8_t>(Typed(edge.kind)),
            .prev_pos = static_cast<uint8_t>(edge.pos),
            .boundary_hinted = hinted_end,
        });
      }
    }
  }
  std::vector<Path> paths;
  for (const Node& last : nodes[lattice.end()]) {
    Path path{.edges = {}, .cost = last.cost, .transition_cost = last.transition_cost};
    for (const Node* node = &last; node->edge != nullptr;
         node = &nodes[node->edge->begin][node->parent]) {
      path.edges.push_back(node->edge);
    }
    std::reverse(path.edges.begin(), path.edges.end());
    if (!path.edges.empty()) paths.push_back(std::move(path));
  }
  return paths;
}

std::vector<Path> SelectDiversePaths(const std::vector<Path>& paths, size_t limit) {
  if (paths.size() <= limit || limit == 0) return paths;
  std::vector<Path> chosen;
  chosen.reserve(limit);
  std::vector<bool> used(paths.size(), false);
  // Always keep the cheapest decoded path first.
  chosen.push_back(paths.front());
  used[0] = true;
  std::set<std::tuple<bool, bool, bool>> seen_kinds;
  const auto first_sig = PathStructure(paths.front());
  seen_kinds.emplace(std::get<0>(first_sig), std::get<1>(first_sig), std::get<2>(first_sig));

  // Pass 1: prefer paths with a different coarse language/cross-language composition (e.g. pure
  // kana vs PinyinJa vs EnJa vs English-embedded).
  for (size_t i = 1; i < paths.size() && chosen.size() < limit; ++i) {
    const auto sig = PathStructure(paths[i]);
    const auto coarse = std::tuple{std::get<0>(sig), std::get<1>(sig), std::get<2>(sig)};
    if (seen_kinds.insert(coarse).second) {
      chosen.push_back(paths[i]);
      used[i] = true;
    }
  }
  // Pass 2: prefer paths with distinct cross-language surface spans (e.g. `明日+ミーティング` vs
  // `明日+会議` on long mixed sentences).
  std::set<std::vector<std::pair<uint16_t, uint16_t>>> seen_spans;
  for (const Path& p : chosen) seen_spans.insert(std::get<3>(PathStructure(p)));
  for (size_t i = 1; i < paths.size() && chosen.size() < limit; ++i) {
    if (used[i]) continue;
    const auto sig = PathStructure(paths[i]);
    if (seen_spans.insert(std::get<3>(sig)).second) {
      chosen.push_back(paths[i]);
      used[i] = true;
    }
  }
  // Pass 3: fill remaining budget with next cheapest paths.
  for (size_t i = 1; i < paths.size() && chosen.size() < limit; ++i) {
    if (!used[i]) chosen.push_back(paths[i]);
  }
  return chosen;
}

}  // namespace kotomo::mixed
