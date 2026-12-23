// The candidate lattice (PLAN.md §5.2): nodes are positions between the typed letters, edges are
// "this span of letters, read this way". Proposers add edges; the decoder walks them.

#ifndef KOTOMO_CORE_MIXED_LATTICE_H_
#define KOTOMO_CORE_MIXED_LATTICE_H_

#include <cstdint>
#include <span>
#include <string>
#include <utility>
#include <vector>

#include "cross_lexicon.h"
#include "snapshot.h"

namespace kotomo::mixed {

/// Names how an edge reads its span.
enum class EdgeKind : uint8_t {
  kPinyin,    // one pinyin syllable; librime converts the run it belongs to
  kKana,      // romaji for one or more kana; Mozc converts the run it belongs to
  kEnglish,   // an English word of the English dictionary, kept as written
  kPinyinJa,  // a Japanese word typed by its Chinese reading (cross-language lexicon)
  kEnJa,      // a Japanese word typed as its English counterpart (cross-language lexicon)
  kParticle,  // は, を or へ typed wa, o or e (PLAN.md §5.4)
  kPending,   // the last letters, which begin a kana and do not finish one (`r`, `ky`): kept as
              // typed at the end of a Japanese sentence
  kLocked,    // a piece the person chose (PLAN.md §5.6): fixed text, in every target language
};

/// Holds one edge of the lattice.
struct Edge {
  uint16_t begin = 0;  // first letter position
  uint16_t end = 0;    // one past the last letter
  EdgeKind kind = EdgeKind::kPinyin;
  int32_t cost = 0;    // the proposer's cost of this reading; lower is likelier
  bool fuzzy = false;  // reached through fuzzy pinyin or a spelling correction
  bool partial = false;  // kPinyin only: unfinished syllable or single-initial abbreviation
  uint8_t units = 1;   // kKana only: the kana edges the span takes when read as typed (a fuzzy
                       // word edge stands for several), so the decoder's estimate matches theirs
  bool transliteration = false;  // kEnJa only: a made-up katakana spelling, not a dictionary word
  CrossPos pos = CrossPos::kCommonNoun;  // kPinyinJa / kEnJa: Mozc POS class from KOLX v2 (T10-Q04)
  uint8_t cross_common = 1;              // kPinyinJa / kEnJa: commonness tier (0..3)
  uint8_t cross_deriv = 0;               // kPinyinJa / kEnJa: derivation tier (0..3)
  uint8_t cross_flags = 0;               // kPinyinJa / kEnJa: CrossFlag bitmask
  uint16_t base_cost = 0;                // kPinyinJa / kEnJa: pure Mozc word cost (KOLX v2)
  std::string text;     // the syllable or romaji as spelled, the English word as the dictionary
                        // writes it, or the Japanese surface
  std::string reading;  // hiragana, for the edges that enter a Japanese sentence
  const Piece* locked = nullptr;  // kLocked only: the piece, owned by the caller of Convert
};

/// Returns: the language the edge's span was typed in.
Lang Typed(EdgeKind kind);

/// Decides whether an edge may be part of a sentence in `target` (PLAN.md §5.3): pinyin only in
/// Chinese; kana, particles, pending letters and both cross-language kinds only in Japanese; an
/// English word in any sentence, kept as written.
bool Allowed(EdgeKind kind, Lang target);

/// Returns: true for the edges that enter Mozc as a fixed value (cross-language words, particles).
bool Pinned(EdgeKind kind);

/// Holds the edges of one composition, grouped by the position they start at.
class Lattice {
 public:
  /// Inputs: `letters` is the number of letters, so positions run from 0 to `letters`.
  explicit Lattice(size_t letters) : from_(letters + 1) {}

  /// Adds an edge. Returns: false, adding nothing, for an empty span, one outside the lattice,
  ///   or one that touches a locked span (only the lock's own edge stands there).
  bool Add(Edge edge);
  /// Locks the letters [begin, end): adds the one edge that reads them as `piece` and refuses
  /// every other edge that overlaps them, so no reading crosses or rewrites a locked piece.
  /// Inputs: `piece` must outlive the lattice; its reading is hiragana for Japanese text.
  /// Returns: false for an empty span, one outside the lattice or one overlapping another lock.
  bool Lock(size_t begin, size_t end, const Piece& piece);

  /// Returns: the edges that start at `position`, in the order they were added.
  std::span<const Edge> From(size_t position) const { return from_[position]; }

  /// Returns: the last position, which every whole path ends at.
  size_t end() const { return from_.size() - 1; }

  /// Returns: the number of edges.
  size_t size() const { return size_; }

 private:
  std::vector<std::vector<Edge>> from_;
  std::vector<std::pair<size_t, size_t>> locks_;
  size_t size_ = 0;
};

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_LATTICE_H_
