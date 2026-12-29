// Kotomo's mixed-input coordinator (PLAN.md §5, spike S6): one lattice over the typed letters with
// Chinese, Japanese, English and cross-language edges, a k-best decode per target language, and
// finishing through the engines, which keeps every candidate's pieces.
//
// The coordinator links no engine: it asks them through `Engines` (PLAN.md §2.5 decision 4 (b),
// doc/en-us/engine-contract.md).

#ifndef KOTOMO_CORE_MIXED_COORDINATOR_H_
#define KOTOMO_CORE_MIXED_COORDINATOR_H_

#include <algorithm>
#include <cstdint>
#include <span>
#include <string>
#include <string_view>
#include <vector>

#include "collocations.h"
#include "cross_lexicon.h"
#include "engines.h"
#include "lattice.h"
#include "options.h"
#include "request.h"
#include "snapshot.h"

namespace kotomo::mixed {

/// Sorted flat-vector index of the person's learned readings (PLAN.md §9.9, T15-L01), ordered by
/// `(input, chosen)` for O(log N) lookup and contiguous range scans per input with no linear scans
/// on the key path.
class PersonalIndex {
 public:
  bool empty() const { return entries_.empty(); }
  size_t size() const { return entries_.size(); }
  /// Returns the maximum input length across stored entries (0 when empty).
  size_t max_input_len() const { return max_input_len_; }
  /// Returns whether any stored entry carries `kLearnRecallable` and positive preference (`adjust < 0`).
  bool has_recallable() const { return has_recallable_; }
  void Clear() {
    entries_.clear();
    max_input_len_ = 0;
    has_recallable_ = false;
  }

  /// Returns the adjustment for `(input, chosen)` (0 when absent or mismatched `raw_pattern`).
  int16_t Adjust(std::string_view input, std::string_view chosen,
                 std::string_view raw_pattern = {}) const {
    const auto it = Find(input, chosen);
    if (it == entries_.end()) return 0;
    if ((it->flags & kLearnRawPattern) && !raw_pattern.empty() && it->raw_pattern != raw_pattern) {
      return 0;
    }
    return it->adjust;
  }

  /// Returns the contiguous slice of entries whose `input` equals `input` in O(log N + k).
  std::span<const LearnItem> ForInput(std::string_view input) const {
    const auto lo = std::lower_bound(entries_.begin(), entries_.end(), input,
                                     [](const LearnItem& e, std::string_view k) { return e.input < k; });
    const auto hi = std::upper_bound(lo, entries_.end(), input,
                                     [](std::string_view k, const LearnItem& e) { return k < e.input; });
    return std::span<const LearnItem>(lo, hi);
  }

  /// Inserts or updates `item`, or erases it when `item.adjust == 0`.
  void Upsert(LearnItem item) {
    if (item.adjust == 0) {
      Erase(item.input, item.chosen);
      return;
    }
    const bool recallable = (item.flags & kLearnRecallable) != 0 && item.adjust < 0;
    const size_t len = item.input.size();
    const auto it = Lower(item.input, item.chosen);
    if (it != entries_.end() && it->input == item.input && it->chosen == item.chosen) {
      const bool was_recallable = (it->flags & kLearnRecallable) != 0 && it->adjust < 0;
      *it = std::move(item);
      if (len > max_input_len_) max_input_len_ = len;
      if (recallable) has_recallable_ = true;
      else if (was_recallable) RefreshMeta();
    } else {
      entries_.insert(it, std::move(item));
      if (len > max_input_len_) max_input_len_ = len;
      if (recallable) has_recallable_ = true;
    }
  }

  /// Removes `(input, chosen)` if present.
  void Erase(std::string_view input, std::string_view chosen) {
    const auto it = Find(input, chosen);
    if (it != entries_.end()) {
      entries_.erase(it);
      RefreshMeta();
    }
  }

  /// Applies a whole batch from `Command::kLearnBatch` in one pass (T15-L01).
  void ApplyBatch(bool clear_first, const std::vector<LearnItem>& items) {
    if (clear_first) {
      entries_.clear();
      entries_.reserve(items.size());
      for (const LearnItem& item : items) {
        if (item.adjust != 0) entries_.push_back(item);
      }
      CompactLastWins();
      return;
    }
    if (items.size() <= 16) {
      for (const LearnItem& item : items) Upsert(item);
      return;
    }
    // Larger delta batch: append, stable-sort by key (keeping later entries last), then compact.
    entries_.reserve(entries_.size() + items.size());
    for (const LearnItem& item : items) entries_.push_back(item);
    CompactLastWins();
  }

 private:
  static bool Less(const LearnItem& a, const LearnItem& b) {
    return a.input != b.input ? a.input < b.input : a.chosen < b.chosen;
  }

  std::vector<LearnItem>::iterator Lower(std::string_view input, std::string_view chosen) {
    return std::lower_bound(entries_.begin(), entries_.end(), std::pair{input, chosen},
                            [](const LearnItem& e, const std::pair<std::string_view, std::string_view>& k) {
                              return e.input != k.first ? e.input < k.first : e.chosen < k.second;
                            });
  }

  std::vector<LearnItem>::const_iterator Find(std::string_view input, std::string_view chosen) const {
    const auto it = std::lower_bound(entries_.begin(), entries_.end(), std::pair{input, chosen},
                                     [](const LearnItem& e, const std::pair<std::string_view, std::string_view>& k) {
                                       return e.input != k.first ? e.input < k.first : e.chosen < k.second;
                                     });
    return (it != entries_.end() && it->input == input && it->chosen == chosen) ? it : entries_.end();
  }

  void CompactLastWins() {
    std::stable_sort(entries_.begin(), entries_.end(), Less);
    size_t write = 0;
    for (size_t i = 0; i < entries_.size();) {
      size_t j = i + 1;
      while (j < entries_.size() && entries_[j].input == entries_[i].input &&
             entries_[j].chosen == entries_[i].chosen) {
        ++j;
      }
      if (entries_[j - 1].adjust != 0) {
        if (write != j - 1) entries_[write] = std::move(entries_[j - 1]);
        ++write;
      }
      i = j;
    }
    entries_.resize(write);
    RefreshMeta();
  }

  void RefreshMeta() {
    max_input_len_ = 0;
    has_recallable_ = false;
    for (const LearnItem& e : entries_) {
      if (e.input.size() > max_input_len_) max_input_len_ = e.input.size();
      if ((e.flags & kLearnRecallable) != 0 && e.adjust < 0) has_recallable_ = true;
    }
  }

  std::vector<LearnItem> entries_;
  size_t max_input_len_ = 0;
  bool has_recallable_ = false;
};

using Learned = PersonalIndex;

/// Five-category failure attribution for conversion corpus evaluation (PLAN.md §9.12, T10-Q01).
enum class FailureCause : uint8_t {
  kNone = 0,
  kLatticeMissingEdge,  // No lattice edge sequence can produce the expected output
  kBeamPruned,          // Reachable in the lattice with wider beam/paths, pruned by normal decode
  kFinishTruncated,     // Decoded path reached finishing, dropped by engine finishing limits
  kRankedTooLow,        // Present in the internal candidate pool, ranked below target rank
  kDisplayReranked,     // Passed pre-display list, pushed out by post-ranking/display layer
  kNegativeTooHigh,     // Forbidden output appeared within the negative rank bound
};

/// Returns: stable lowercase identifier for `cause`.
const char* FailureCauseName(FailureCause cause);

/// Optional diagnostic trace populated by `Coordinator::Convert` when non-null (corpus/tests only;
/// never populated on the typing key path).
struct ConvertTrace {
  /// Records host-only phase durations without copying the diagnostic candidate pool.
  struct Timings {
    int64_t query = 0, decode = 0, chinese = 0, japanese = 0, english = 0, ranking = 0;
  };
  Timings* timings = nullptr;
  std::vector<Candidate> pool;               // Full internal pool (distinct internal identities)
  std::vector<ScoreFeatures> pool_features;  // Parallel 7-feature breakdown for `pool` (T10-Q06)
  std::vector<Candidate> pre_display;        // Display-merged list before OriginalLanguageFirst
  std::vector<ScoreFeatures> final_features; // Parallel 7-feature breakdown for returned snapshot
};

/// Per-session incremental lattice cache (PLAN.md §9.12 Q12-F, T15-Q01): retains the unlocked
/// lattice of the previous composition so appending a key reuses invariant prefix edges and
/// proposes only spans touching the new tail, backspace truncates without prefix re-proposing,
/// and `kRefine` reuses the Stage-0 lattice directly with zero proposer calls.
struct LatticeCache {
  std::string raw;
  std::vector<std::pair<int16_t, int16_t>> touches;
  std::string letters;
  std::vector<uint16_t> offset;
  std::vector<bool> hint;
  Level level = Level::kBalanced;
  bool pinyin_to_japanese = true;
  bool pinyin_to_katakana = true;
  bool english_to_kanji = true;
  bool english_to_katakana = true;
  bool transliteration = true;
  bool whole_sentence = true;
  bool abbreviation = true;
  bool incognito = false;
  uint16_t japanese_fuzzy = 0;
  bool targets[3] = {true, true, true};
  size_t cross_words = 0;
  size_t cross_loanwords = 0;
  std::string prev_en_word;
  uint64_t learn_epoch = 0;
  bool has_recallable = false;
  Lattice lattice{0};
  bool valid = false;

  /// Drops the cached lattice (called when the composition clears or becomes empty).
  void Clear() {
    valid = false;
    touches.clear();
    raw.clear();
    letters.clear();
    offset.clear();
    hint.clear();
    prev_en_word.clear();
    lattice = Lattice(0);
  }
};

/// Converts typed letters into a snapshot of whole-input candidates in three target languages.
///
/// Notes: not thread-safe; the engine thread owns it, as it owns the engines. The prototype
/// rebuilds the lattice for every call and delivers one stage; incremental decoding and the
/// second stage (PLAN.md §5.5), the emoji and symbol proposers, language-model state, frequency
/// calibration and user history come with P2 (PLAN.md §7, S6).
class Coordinator {
 public:
  /// Inputs: `engines` and `lexicon` must outlive the coordinator.
  ///   `learned` may be null; it is not read when `options.incognito` is set, so a field that
  ///   must leave no trace gets no personalized order (PLAN.md §14).
  Coordinator(Engines& engines, const CrossLexicon& lexicon, Options options = {},
              const Learned* learned = nullptr, const Collocations* collocations = nullptr)
      : engines_(engines), lexicon_(lexicon), options_(options),
        learned_(options.incognito ? nullptr : learned),
        collocations_(collocations) {}

  /// Converts one composition.
  /// Inputs: `composition` holds letters, with spaces and apostrophes as boundary hints (PLAN.md
  ///   §5.1); `generation` is the app's count of keys and commands, returned in the snapshot.
  /// Returns: a snapshot (stage 0) with the composition, the cursor at its end and up to
  ///   `Options::candidates` candidates in the languages of `Options::targets`, cheapest first after `Options::bias` of their target
  ///   language, each covering the whole input and no text twice. Below the aggressive level a cross-language candidate is never first while a
  ///   candidate in the language its cross-language pieces were typed in exists, unless the
  ///   person's history put it there. A learned reading of the whole input and of each piece moves a candidate's cost; a blocked one removes the candidate. A composition
  ///   ParseInput refuses gets no candidates. `more` is set when the list was cut short: more
  ///   candidates were found than `Options::candidates`, or librime may hold more conversions of
  ///   a whole-input pinyin run than `Options::alternatives`.
  /// Side effects: asks the engines (librime's spelling table and conversion, Mozc's romaji table
  ///   and converter, the English dictionary); nothing learns.
  ///   `locks` are the pieces the person chose (PLAN.md §5.6), by their byte ranges in
  ///   `composition`; every candidate keeps them as they are and converts the rest around them.
  ///   A lock that does not start and end at letters of the composition is ignored. They must
  ///   outlive the call.
  ///   `cache` (optional, owned by `Session`) enables incremental prefix lattice reuse on key
  ///   appends, backspaces, and Stage-1 `kRefine` (T15-Q01); `learn_epoch` invalidates cached
  ///   fragments when personal history changes; `cancel` enables cooperative early abort during
  ///   `kRefine` without mutating caller state.
  Snapshot Convert(std::string_view composition, uint64_t generation,
                   std::span<const Piece> locks = {}, ConvertTrace* trace = nullptr,
                   LatticeCache* cache = nullptr, uint64_t learn_epoch = 0,
                   CancelToken cancel = {});

  /// Attributes a failed corpus line to one of the five mechanistic failure categories (or
  /// `kNegativeTooHigh` for a failed negative line, T10-Q01). Never called on the typing key path.
  FailureCause DiagnoseFailure(std::string_view composition,
                               const std::vector<std::string>& wanted, const Lang* target,
                               int rank, bool negative, const ConvertTrace& trace,
                               std::span<const Piece> locks = {});

 private:
  Engines& engines_;
  const CrossLexicon& lexicon_;
  Options options_;
  const Learned* learned_;
  const Collocations* collocations_;
};

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_COORDINATOR_H_
