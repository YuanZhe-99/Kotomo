// The engine side of the engine ↔ app contract (doc/en-us/engine-contract.md): one composition,
// changed by the app's requests, answered with snapshots. It owns what the coordinator needs
// between keys: the letters typed, where each key was touched, the options and the context.

#ifndef KOTOMO_CORE_MIXED_SESSION_H_
#define KOTOMO_CORE_MIXED_SESSION_H_

#include <array>
#include <cstdint>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "cached_engines.h"
#include "collocations.h"
#include "coordinator.h"
#include "request.h"

namespace kotomo::mixed {

/// Holds one Mixed-mode composition and answers the app's requests about it.
///
/// Notes: not thread-safe; the engine thread owns it. Nothing here learns by itself: a selection only says
/// what to commit, and the app decides what is remembered and tells it with kLearn (in memory
/// only; the app keeps the versioned file). It keeps the pieces the person locked (PLAN.md §5.6) and what the last commit
/// took away, so one commit can be undone. The touch positions
/// feed key correction and the text before the cursor a small language bias (PLAN.md §9.7).
class Session {
 public:
  /// Inputs: `engines`, `lexicon` (and optional `collocations`) must outlive the session.
  Session(Engines& engines, const CrossLexicon& lexicon, const Collocations* collocations = nullptr)
      : engines_(engines), lexicon_(lexicon), collocations_(collocations) {}
  Session(const Session&) = delete;
  Session& operator=(const Session&) = delete;

  /// Applies one request and converts the composition it leaves.
  /// Returns: the snapshot for the request's generation (stage 0). A key that is not a letter, a
  ///   space or an apostrophe, a key beyond kMaxInput and an invalid selection leave the
  ///   composition intact. A valid selection in either retained stage commits the chosen
  ///   candidate's text and consumes its input range. A span query has an independent generation.
  ///   kAlternatives answers with the readings of one span (`focus_begin`, `focus_end`) and
  ///   changes nothing; kLock fixes that span to one of them (or to its letters) and converts
  ///   the rest around it; kLockText fixes a span to an explicit surface and optional reading;
  ///   kRestore drops every lock; kCommitPrefix commits a candidate's pieces
  ///   up to a piece boundary and keeps the rest composed; kUndo brings back what the last
  ///   kSelect or kCommitPrefix took, until a key is typed. A span that cuts a lock, a boundary
  ///   that is not one, and an answer to another snapshot change nothing.
  ///   A composition of sixteen letters or more is answered in two stages (PLAN.md §5.5): the
  ///   snapshot of any other request holds each target language's best sentence only and sets
  ///   `more`; kRefine then answers with the full list for the same generation, as stage 1.
  ///   A shorter composition whose list was cut short (Options::candidates, Options::alternatives)
  ///   sets `more` as well, and kRefine lists everything (Options::Full, feedback A9).
  ///   Shorter compositions get the full list at once. A commit (kSelect, kCommitPrefix) is
  ///   always answered in full.
  ///   kLearn sets, forgets (adjust 0) or clears (both strings empty) what history adds to a
  ///   reading's cost.
  ///   `cancel` (optional) enables lock-free cooperative early abort during `Command::kRefine`
  ///   when a newer key arrives (T15-Q01); an aborted `kRefine` returns an empty Stage-1 snapshot
  ///   with `more = true` without modifying session state.
  /// Side effects: asks the engines through the coordinator.
  Snapshot Handle(const Request& request, ConvertTrace* trace = nullptr, CancelToken cancel = {});

  /// Attributes a failed conversion of the active composition to one of the five failure causes
  /// (T10-Q01). Only called by host evaluation tools; never on the typing key path.
  FailureCause DiagnoseFailure(const std::vector<std::string>& wanted, const Lang* target, int rank,
                               bool negative, const ConvertTrace& trace) const;

  /// Returns: the composition as typed.
  const std::string& composition() const { return composition_; }

  /// Returns: the options in force (the defaults until a kOptions request).
  const Options& options() const { return options_; }

  /// Overrides the session's calibration table (host calibration tools / tests only).
  void SetCalibration(const CalibrationTable& calibration) { options_.calibration = calibration; }

 private:
  /// The engines, with their answers remembered while one composition is typed (PLAN.md §5.5):
  /// a key more asks only about the spans that end at the new letter.
  mutable CachedEngines engines_;
  const CrossLexicon& lexicon_;
  const Collocations* collocations_;
  Options options_;
  std::string composition_;
  std::vector<std::pair<int16_t, int16_t>> touches_;  // one per character of the composition
  std::string context_;
  std::array<uint8_t, 3> evidence_{};
  /// Holds what a commit can bring back.
  struct State {
    std::string composition;
    std::vector<std::pair<int16_t, int16_t>> touches;
    std::vector<Piece> locks;
  };

  /// Returns: the options in force with the language of the text before the cursor made a
  ///   little cheaper (PLAN.md §9.7, layer 4): it moves near ties and never decides alone.
  Options Biased() const;

  /// Adds readings that take a key touched near its edge for the neighbouring key (PLAN.md
  /// §9.7, layer 1): the best candidate of at most two such variants of the composition, marked
  /// kFuzzy, placed by cost with a penalty and never first.
  /// Notes: a key without a touch position, a touch clearly on its key and a locked piece are
  ///   left alone, so input without positions converts exactly as before.
  void AddKeyCorrections(const Options& options, Snapshot* snapshot, CancelToken cancel) const;

  /// Offers one exact two-syllable word for one transposition or repeated-letter error.
  /// Runs during refinement on a weak, unlocked reading without boundary hints.
  void RecoverPinyin(Snapshot* snapshot, CancelToken cancel) const;

  /// Removes the first `bytes` of the composition with their touches and locks, and the
  /// delimiters that then lead it.
  void DropPrefix(size_t bytes);

  uint64_t last_generation_ = 0;         // of the latest whole composition
  uint64_t focus_generation_ = 0;        // read-only span queries leave whole selections intact
  std::vector<Candidate> focused_;       // latest alternatives, for kLock only
  std::vector<Candidate> last_stages_[2];  // stage 0 and stage 1 candidates of `last_generation_`
  bool has_stage_[2] = {false, false};
  uint16_t last_focus_begin_ = 0, last_focus_end_ = 0;  // its span when it answered kAlternatives
  std::vector<Piece> locks_;             // in input order, never overlapping
  std::optional<State> undo_;            // the state before the last commit
  Learned learned_;                      // what the person's history adds to readings' costs
  uint64_t learn_epoch_ = 0;             // incremented on kLearn / kLearnBatch for LatticeCache
  LatticeCache lattice_cache_;           // incremental prefix lattice cache (Q12-F, T15-Q01)
};

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_SESSION_H_
