// The proposers (PLAN.md §5.2): each reads the typed letters one way and adds its edges to the
// lattice. The emoji and the symbol proposers are not part of spike S6.

#ifndef KOTOMO_CORE_MIXED_PROPOSE_H_
#define KOTOMO_CORE_MIXED_PROPOSE_H_

#include "cross_lexicon.h"
#include "engines.h"
#include "input.h"
#include "lattice.h"
#include "options.h"

namespace kotomo::mixed {

/// Adds one kPinyin edge for every syllable librime's spelling table finds at every position,
/// and for an unfinished syllable (`r`, `xio`) at the end of the input, at `Costs::unfinished`
/// more: what is still being typed converts as it does in Chinese mode. With
/// `Options::abbreviation` an initial (`t` of `tq`) is an edge before the end too, at the same
/// cost, unless its letters go on to spell a whole syllable (feedback B6).
/// Side effects: one Engines::Spellings call per position from `min_begin`.
void ProposePinyin(const Input& input, Engines& engines, const Options& options, Lattice* lattice,
                   size_t min_begin = 0);

/// Adds kKana edges for the shortest romaji spellings Mozc's table maps to kana (one to four
/// letters; `kai` is ka + i, not an edge of its own), and kParticle edges for wa, o and e after
/// the first position. The last one to three letters that begin a kana without finishing one
/// (`r`, `ky`, `sh`) get a kPending edge, unless the input starts with them.
/// With Options::japanese_fuzzy, also the fuzzy readings of feedback B4: a kana edge for a
/// respelled romaji (`cu` → つ) and one kKana edge per word a kana rule finds in Mozc's
/// dictionary (`tokyo` → とうきょう), marked fuzzy.
/// Inputs: `min_end` skips non-pending spans ending strictly before `min_end` (incremental
///   lattice reuse, Q12-F T15-Q01).
/// Side effects: Engines::Hiragana calls, a bounded number per position; with fuzzy rules,
///   Engines::Known calls, at most 48 per span and rule.
void ProposeJapanese(const Input& input, Engines& engines, const Options& options,
                     Lattice* lattice, size_t min_end = 0);

/// Adds kEnglish edges for every span of two or more letters that is a word of the English
/// dictionary above the probability floor (a higher one for two and three letters inside a longer
/// input, where possibly offensive words are not proposed either): matching the cased slice the
/// person typed (`Power` or `POWER`) first when applicable, otherwise the dictionary's most
/// common spelling, and other spellings at `Costs::english_recased` more.
/// Inputs: `min_end` skips spans ending strictly before `min_end` (incremental lattice reuse).
/// Side effects: exact lookups and bounded suggestions for unknown words at explicit boundaries.
/// Complete raw touch slices are passed through in LatinIME's 1000 by 600 coordinate space.
void ProposeEnglish(const Input& input, Engines& engines, const Options& options,
                    Lattice* lattice, size_t min_end = 0);

/// Adds kPinyinJa and kEnJa edges for the spans that are keys of the cross-language lexicon,
/// deduplicated by surface within each span using KOLX v2 confidence gating and cost-margin
/// adaptive pruning (PLAN.md §9.12, T10-Q04): up to Options::cross_words entries for kPinyinJa
/// and semantic kEnJa and up to Options::cross_loanwords katakana loanwords within the span's
/// cost margin (with a singular-stem fallback for plurals when exact lookup finds no loanword,
/// and whole-input fuzzy English feeding En→Ja loanwords), and at most one transliteration
/// fallback when no loanword was found.
/// Inputs: `min_end` skips spans ending strictly before `min_end` (incremental lattice reuse).
/// Notes: honors the pinyin → Japanese, English → Japanese and transliteration switches; a
///   one-syllable pinyin key and an English key of two or three letters are proposed only as
///   the whole input; unspaced in-sentence spans require `kCrossInSentence` so person names,
///   dependent POS, rare proper nouns and low-confidence derivations stay out of chance splits.
void ProposeCross(const Input& input, const CrossLexicon& lexicon, const Options& options,
                  Lattice* lattice, size_t min_end = 0);

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_PROPOSE_H_
