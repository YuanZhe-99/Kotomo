// The decoder (PLAN.md §5.3, §9.12 Q12-D): a stateful k-best beam search over the lattice for
// one target language, tracking `(position, target, prev_source_lang, prev_pos_class,
// boundary_state, switches)`.

#ifndef KOTOMO_CORE_MIXED_DECODE_H_
#define KOTOMO_CORE_MIXED_DECODE_H_

#include <cstdint>
#include <vector>

#include "input.h"
#include "lattice.h"
#include "options.h"

namespace kotomo::mixed {

/// Holds one way to read the whole input: edges that cover it end to end.
struct Path {
  std::vector<const Edge*> edges;  // in input order; they point into the lattice
  int32_t cost = 0;                // the edges' costs plus the transition costs between them
  int32_t transition_cost = 0;     // sum of transition costs alone (for ScoreFeatures::f_switch)
};

/// Returns: what it costs to let `next` follow `previous` in a `target` sentence without explicit
///   boundary/switch state, or a negative number when it may not.
/// Inputs: `previous` is null at the start of the input.
int32_t Transition(const Edge* previous, const Edge& next, Lang target, const Costs& costs);

/// Stateful transition cost (Q12-D, T10-Q05): extends `Transition` with explicit delimiter hints,
/// escalating repeated unspaced switches, interior unspaced short-English suppression, and KOLX v2
/// POS-aware particle attachment.
/// Inputs: `prev_switches` is the number of prior language switches on the path; `input` may be
///   null when no delimiter hints are available.
/// Side effects: writes whether this step is a language switch to `*switched` when non-null.
int32_t StatefulTransition(const Edge* previous, const Edge& next, Lang target,
                           uint8_t prev_switches, const Input* input, const Costs& costs,
                           bool* switched = nullptr);

/// Finds the cheapest whole paths for one target language.
/// Inputs: `input` supplies explicit delimiter hints when non-null.
/// Returns: up to `Options::paths` paths, cheapest first, each made only of edges allowed in
///   `target`; empty when the lattice has no such path.
/// Notes: keeps `Options::beam` partial paths per position (expanding adaptively up to 32 at
///   high-ambiguity positions with state-bucket diversity), bounded by positions × beam × edges.
std::vector<Path> Decode(const Lattice& lattice, Lang target, const Options& options,
                         const Input* input = nullptr);

/// Selects up to `limit` structurally diverse paths from `paths` (cheapest first) for Stage-0
/// long-sentence conversion (`>= 16` letters, T10-Q05), preserving distinct combinations of
/// pure-kana, cross-language (`kPinyinJa`/`kEnJa`) and embedded English spans.
std::vector<Path> SelectDiversePaths(const std::vector<Path>& paths, size_t limit);

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_DECODE_H_
