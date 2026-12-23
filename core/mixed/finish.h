// Finishing (PLAN.md §5.4): a decoded path becomes candidates in its target language. The
// engines convert the runs typed in their language; every candidate keeps its pieces, so a later
// edit can lock or change one piece without rewriting the others (PLAN.md §5.6).

#ifndef KOTOMO_CORE_MIXED_FINISH_H_
#define KOTOMO_CORE_MIXED_FINISH_H_

#include <span>
#include <vector>

#include "calibration.h"
#include "decode.h"
#include "engines.h"
#include "input.h"
#include "lattice.h"
#include "options.h"
#include "snapshot.h"

namespace kotomo::mixed {

/// Finishes a Chinese path: each run of pinyin syllables goes to librime as one sentence, and
/// English words stay as written.
/// Side effects: appends candidates to `out` and matching explainable feature breakdowns to
///   `features` when non-null. Sets `*cut` when librime may hold more conversions. Aborts early
///   when `cancel.Cancelled()` becomes true during `kRefine` (T15-Q01).
void FinishChinese(const Input& input, const Path& path, Engines& engines, const Options& options,
                   std::vector<Candidate>* out, bool* cut,
                   std::vector<ScoreFeatures>* features = nullptr, CancelToken cancel = {});

/// Adds syllable-aligned Chinese prefix candidates (2–3 syllable non-composed phrases and
/// 1st-syllable characters strictly shorter than `input`) when Chinese is a target language.
/// Side effects: appends non-sentence (`flags = 0`) candidates to `out` and matching feature
///   breakdowns to `features` when non-null. Aborts early when `cancel.Cancelled()` becomes true.
void FinishChinesePrefixes(const Input& input, const Lattice& lattice, std::span<const Path> paths,
                           Engines& engines, const Options& options, std::vector<Candidate>* out,
                           bool* cut, std::vector<ScoreFeatures>* features = nullptr,
                           CancelToken cancel = {});

/// Finishes a Japanese path: runs of kana go to Mozc as free spans, cross-language words,
/// English words, non-kana locks and particles as pinned spans of the same conversion, and
/// trailing pending letters stay as written.
/// Side effects: appends candidates to `out` and matching feature breakdowns (including unknown-kana
///   echo flags for Decision 19) to `features` when non-null. Aborts early when
///   `cancel.Cancelled()` becomes true during `kRefine` (T15-Q01).
void FinishJapanese(const Input& input, const Path& path, Engines& engines, const Options& options,
                    std::vector<Candidate>* out, std::vector<ScoreFeatures>* features = nullptr,
                    CancelToken cancel = {});

/// Finishes an English path: the words as the dictionary writes them, separated by spaces.
/// Side effects: appends one candidate to `out` and its feature breakdown to `features` if non-null.
void FinishEnglish(const Input& input, const Path& path, std::vector<Candidate>* out,
                   std::vector<ScoreFeatures>* features = nullptr);

/// Builds the piece for the letters [begin, end) of the input.
Piece MakePiece(const Input& input, size_t begin, size_t end, std::string text, Lang typed,
                Origin origin, bool pinned);

/// Returns: the candidate flags a path's edges imply (kSentence always; kCross, kFuzzy).
uint8_t PathFlags(const Path& path);

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_FINISH_H_
