#include "coordinator.h"

#include <algorithm>
#include <limits>
#include <unordered_map>

#include "decode.h"
#include "finish.h"
#include "input.h"
#include "lattice.h"
#include "propose.h"
#include "request.h"

namespace kotomo::mixed {

namespace {

/// Applies "original language first" (AGENTS.md, behavior contract): a cross-language candidate
/// never stands before every whole-input candidate written in the language its cross-language
/// pieces were typed in. The best such candidate moves just in front of it, wherever in the list
/// that is: `change` read as a Japanese word does not outrank the English word itself, while a
/// partial prefix candidate does not hijack a cross-language whole sentence (`chidai ni kai...`).
/// Notes: a cross-language candidate with no reading in the typed language stays where it is:
///   there is no original-language candidate to prefer. So does one the person's history moved
///   up (kLearned). The level decides how far cross-language goes; this runs below aggressive.
void OriginalLanguageFirst(std::vector<Candidate>* candidates) {
  // One pass per typed language: its best own candidate moves in front of the first
  // cross-language candidate typed in it.
  for (int lang = 0; lang < 3; ++lang) {
    const auto crossed = std::find_if(candidates->begin(), candidates->end(), [lang](const Candidate& c) {
      if (!(c.flags & kCross) || (c.flags & kLearned)) return false;
      return std::any_of(c.pieces.begin(), c.pieces.end(), [lang](const Piece& piece) {
        return (piece.origin == Origin::kPinyinJa || piece.origin == Origin::kEnJa) &&
               static_cast<int>(piece.typed) == lang;
      });
    });
    if (crossed == candidates->end()) continue;
    const auto original = std::find_if(crossed, candidates->end(), [lang](const Candidate& c) {
      return (c.flags & kSentence) && !(c.flags & kCross) && static_cast<int>(c.target) == lang;
    });
    const bool before = std::any_of(candidates->begin(), crossed, [lang](const Candidate& c) {
      return (c.flags & kSentence) && !(c.flags & kCross) && static_cast<int>(c.target) == lang;
    });
    if (!before && original != candidates->end()) std::rotate(crossed, original, original + 1);
  }
}

}  // namespace

Snapshot Coordinator::Convert(std::string_view composition, uint64_t generation,
                              std::span<const Piece> locks) {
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

  Lattice lattice(input->size());
  for (const Piece& lock : locks) {
    // Byte offsets back to letter positions; the proposers then add nothing over the span.
    const auto begin = std::find(input->offset.begin(), input->offset.end() - 1, lock.begin);
    const auto last = std::find(input->offset.begin(), input->offset.end() - 1, lock.end - 1);
    if (lock.begin >= lock.end || begin == input->offset.end() - 1 || last == input->offset.end() - 1) continue;
    lattice.Lock(begin - input->offset.begin(), last - input->offset.begin() + 1, lock);
  }
  ProposePinyin(*input, engines_, options_, &lattice);
  ProposeJapanese(*input, engines_, options_, &lattice);
  ProposeEnglish(*input, engines_, options_, &lattice);
  ProposeCross(*input, lexicon_, options_, &lattice);

  std::vector<Candidate> found;
  bool cut = false;  // whether a fuller conversion (Options::Full) would list more
  const auto wanted = [this](Lang lang) { return options_.targets[static_cast<int>(lang)]; };
  std::vector<Path> chinese_paths;
  if (wanted(Lang::kChinese)) {
    chinese_paths = Decode(lattice, Lang::kChinese, options_);
    for (const Path& path : chinese_paths) {
      FinishChinese(*input, path, engines_, options_, &found, &cut);
    }
  }
  if (wanted(Lang::kJapanese)) {
    for (const Path& path : Decode(lattice, Lang::kJapanese, options_)) {
      FinishJapanese(*input, path, engines_, options_, &found);
    }
  }
  if (wanted(Lang::kEnglish)) {
    for (const Path& path : Decode(lattice, Lang::kEnglish, options_)) {
      FinishEnglish(*input, path, &found);
    }
  }
  if (wanted(Lang::kChinese) && locks.empty()) {
    FinishChinesePrefixes(*input, lattice, chinese_paths, engines_, options_, &found, &cut);
  }

  for (Candidate& candidate : found) candidate.cost += options_.bias[static_cast<int>(candidate.target)];
  if (learned_ != nullptr && !learned_->empty()) {
    // The whole input's reading, and each piece's when there are several.
    const auto adjust = [this](std::string_view typed, std::string_view text) -> int32_t {
      std::string key;
      std::string pattern;
      key.reserve(typed.size());
      pattern.reserve(typed.size());
      for (const char c : typed) {
        if (c >= 'A' && c <= 'Z') {
          const char lo = static_cast<char>(c - 'A' + 'a');
          key.push_back(lo);
          pattern.push_back(lo);
        } else if (c >= 'a' && c <= 'z') {
          key.push_back(c);
          pattern.push_back(c);
        } else if (c == '\'' || c == ' ') {
          pattern.push_back(c);
        }
      }
      return learned_->Adjust(key, text, pattern);
    };
    std::erase_if(found, [&](Candidate& candidate) {
      const std::string_view whole_key =
          !(candidate.flags & kSentence) && !candidate.pieces.empty()
              ? std::string_view(input->raw).substr(0, candidate.pieces.back().end)
              : std::string_view(input->raw);
      int32_t total = adjust(whole_key, candidate.text);
      bool blocked = total == kBlocked;
      if (candidate.pieces.size() > 1) {
        for (const Piece& piece : candidate.pieces) {
          if (piece.locked) continue;  // the person chose it here; history has no say
          const int32_t one = adjust(std::string_view(input->raw).substr(piece.begin, piece.end - piece.begin), piece.text);
          blocked = blocked || one == kBlocked;
          total += one;
        }
      }
      if (blocked) return true;
      candidate.cost += total;
      if (total < 0) candidate.flags |= kLearned;
      return false;
    });
  }
  // T09-P01: a learned or pinned prefix must never overtake a whole-input candidate.
  int32_t best_whole = std::numeric_limits<int32_t>::max();
  for (const Candidate& candidate : found) {
    if (candidate.flags & kSentence) best_whole = std::min(best_whole, candidate.cost);
  }
  std::stable_sort(found.begin(), found.end(),
                   [](const Candidate& a, const Candidate& b) { return a.cost < b.cost; });
  if (best_whole < std::numeric_limits<int32_t>::max()) {
    const int32_t margin = options_.costs.chinese_prefix_margin;
    const int32_t floor = best_whole > std::numeric_limits<int32_t>::max() - margin
                              ? std::numeric_limits<int32_t>::max()
                              : best_whole + margin;
    for (Candidate& candidate : found) {
      if (!(candidate.flags & kSentence) && candidate.cost < floor) candidate.cost = floor;
    }
    std::stable_sort(found.begin(), found.end(),
                     [](const Candidate& a, const Candidate& b) { return a.cost < b.cost; });
  }
  std::unordered_map<std::string, size_t> seen;
  for (Candidate& candidate : found) {
    const auto existing = seen.find(candidate.text);
    if (existing != seen.end()) {
      Candidate& kept = snapshot.candidates[existing->second];
      if ((kept.flags & kSentence) && (candidate.flags & kSentence) &&
          ((kept.target == Lang::kChinese && candidate.target == Lang::kJapanese) ||
           (kept.target == Lang::kJapanese && candidate.target == Lang::kChinese))) {
        kept.flags |= kSharedZhJa;
      }
      continue;
    }
    if (snapshot.candidates.size() == options_.candidates) {
      cut = true;
      continue;
    }
    seen.emplace(candidate.text, snapshot.candidates.size());
    snapshot.candidates.push_back(std::move(candidate));
  }
  if (options_.level != Level::kAggressive) OriginalLanguageFirst(&snapshot.candidates);
  snapshot.more = cut;
  return snapshot;
}

}  // namespace kotomo::mixed
