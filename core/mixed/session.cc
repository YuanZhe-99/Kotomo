#include "session.h"

#include "input.h"

#include <algorithm>
#include <cmath>

namespace kotomo::mixed {
namespace {

/// The cost one step of a language's weight is worth (PLAN.md §2.3): the whole range of the
/// setting moves a language by about one cross-language penalty either way.
constexpr int32_t kWeightStep = 40;

/// Decides whether a key belongs in a composition: a letter or a boundary hint (PLAN.md §5.1).
bool Composes(uint32_t c) {
  return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == ' ' || c == '\'';
}

/// The letter rows of the layout the touches are measured in (the English engine's 1000 × 600
/// space, `English.touchPoint` in the app): each row's keys and where its first key starts.
constexpr std::pair<std::string_view, int> kRows[] = {{"qwertyuiop", 0}, {"asdfghjkl", 50}, {"zxcvbnm", 150}};
constexpr int kKeyWidth = 100, kKeyHeight = 150;

/// How much nearer its own key's centre than a neighbour's a touch may be and still count as
/// possibly meant for the neighbour: a touch up to 25 units from the border between two keys,
/// the outer quarter of the key on that side.
/// Notes: 35 before the first device round (feedback A4): the outer sixth of a key is about a
///   millimetre on a phone, narrower than a touch meant for the neighbour usually lands.
constexpr int kNearKey = 50;

/// From this many letters on, a composition is answered in two stages (PLAN.md §5.5).
constexpr size_t kStagedLetters = 16;

/// Returns: the number of letters in a composition (delimiters are not letters).
size_t Letters(std::string_view composition) {
  return static_cast<size_t>(std::count_if(composition.begin(), composition.end(), [](char c) {
    return c != ' ' && c != '\'';
  }));
}

/// The most alternative readings of the keys converted per request.
constexpr size_t kKeyVariants = 2;

/// Holds one key that may have been meant for its neighbour.
struct NearKey {
  size_t at;    // byte of the composition
  char key;     // the neighbouring letter, in lower case
  int margin;   // how much nearer the touch was to the typed key, 0…kNearKey
};

/// Finds the neighbouring key a touch nearly hit (PLAN.md §9.7, layer 1).
/// Inputs: `typed` a lower-case letter; `x`, `y` the touch in the layout space.
/// Returns: the nearest other letter and its margin, or nullopt when the touch has no position,
///   fell outside the typed key's own area or was clearly on the key.
std::optional<std::pair<char, int>> Neighbour(char typed, int x, int y) {
  if (x < 0 || y < 0) return std::nullopt;
  int own = -1, best = -1;
  char other = 0;
  for (int row = 0; row < 3; ++row) {
    for (size_t i = 0; i < kRows[row].first.size(); ++i) {
      const int dx = x - (kRows[row].second + static_cast<int>(i) * kKeyWidth + kKeyWidth / 2);
      const int dy = y - (row * kKeyHeight + kKeyHeight / 2);
      const int distance = static_cast<int>(std::lround(std::hypot(dx, dy)));
      if (kRows[row].first[i] == typed) {
        if (std::abs(dx) > kKeyWidth * 6 / 10 || std::abs(dy) > kKeyHeight * 6 / 10) return std::nullopt;
        own = distance;
      } else if (best < 0 || distance < best) {
        best = distance;
        other = kRows[row].first[i];
      }
    }
  }
  if (own < 0 || best - own > kNearKey) return std::nullopt;
  return std::pair{other, std::max(best - own, 0)};
}

/// Names the language the text before the cursor is written in (PLAN.md §9.7, layer 4).
/// Returns: Japanese when its last letter is kana, or a Han character with kana before it;
///   Chinese for a Han character without; English for a Latin letter; nullopt when it ends in
///   anything else or is empty.
std::optional<Lang> ContextLanguage(std::string_view context) {
  // Decode backwards; malformed bytes end the scan (the app sends valid UTF-8).
  std::optional<Lang> last;
  for (size_t end = context.size(), seen = 0; end > 0 && seen < 32; ++seen) {
    size_t begin = end - 1;
    while (begin > 0 && (static_cast<unsigned char>(context[begin]) & 0xc0) == 0x80) --begin;
    const unsigned char lead = static_cast<unsigned char>(context[begin]);
    uint32_t c = lead < 0x80 ? lead : lead < 0xe0 ? lead & 0x1f : lead < 0xf0 ? lead & 0x0f : lead & 0x07;
    for (size_t i = begin + 1; i < end; ++i) c = (c << 6) | (static_cast<unsigned char>(context[i]) & 0x3f);
    end = begin;
    const bool kana = c >= 0x3040 && c <= 0x30ff;
    const bool han = c >= 0x4e00 && c <= 0x9fff;
    const bool latin = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    if (!last) {
      if (kana) return Lang::kJapanese;
      if (latin) return Lang::kEnglish;
      if (!han) return std::nullopt;
      last = Lang::kChinese;
    } else if (kana) {
      return Lang::kJapanese;
    }
  }
  return last;
}

}  // namespace

Options Session::Biased() const {
  Options options = options_;
  if (options_.incognito) return options;
  if (const auto lang = ContextLanguage(context_)) {
    options.bias[static_cast<int>(*lang)] -= options.costs.context;
  }
  return options;
}

void Session::AddKeyCorrections(const Options& options, Snapshot* snapshot) const {
  std::vector<NearKey> near;
  for (size_t i = 0; i < composition_.size(); ++i) {
    const char c = composition_[i];
    if (c < 'a' || c > 'z') continue;
    const bool locked = std::any_of(locks_.begin(), locks_.end(), [i](const Piece& lock) {
      return i >= lock.begin && i < lock.end;
    });
    if (locked) continue;
    if (const auto found = Neighbour(c, touches_[i].first, touches_[i].second)) {
      near.push_back({i, found->first, found->second});
    }
  }
  std::stable_sort(near.begin(), near.end(), [](const NearKey& a, const NearKey& b) { return a.margin < b.margin; });
  if (near.size() > kKeyVariants) near.resize(kKeyVariants);
  std::vector<Candidate> corrected;
  // T08-P01: look up blocks/boosts under the original typed spelling, not the neighbour variant.
  std::string orig_key;
  orig_key.reserve(composition_.size());
  for (const char c : composition_) {
    if (c >= 'A' && c <= 'Z') orig_key.push_back(static_cast<char>(c - 'A' + 'a'));
    else if (c >= 'a' && c <= 'z') orig_key.push_back(c);
  }
  const auto orig_adjust = [&](std::string_view text) -> int32_t {
    if (options.incognito || learned_.empty()) return 0;
    return learned_.Adjust(orig_key, text, composition_);
  };
  for (const NearKey& key : near) {
    std::string variant = composition_;
    variant[key.at] = key.key;
    Snapshot other = Coordinator(engines_, lexicon_, options, nullptr).Convert(variant, snapshot->generation, locks_);
    if (other.candidates.empty()) continue;
    Candidate& best = other.candidates.front();
    const int32_t adj = orig_adjust(best.text);
    if (adj == kBlocked) continue;
    best.cost += options.costs.key_correction + options.costs.key_correction_step * key.margin + adj;
    if (adj < 0) best.flags |= kLearned;
    best.flags |= kFuzzy;
    corrected.push_back(std::move(best));
  }
  if (!corrected.empty() && snapshot->candidates.empty() && !composition_.empty()) {
    // T08-P01: when the original spelling yields no candidates, keep the raw spelling first so a
    // key correction remains a suggestion rather than hijacking slot 0.
    const int32_t min_cost = std::min_element(
        corrected.begin(), corrected.end(),
        [](const Candidate& a, const Candidate& b) { return a.cost < b.cost; })->cost;
    const Lang raw_lang = options.targets[static_cast<int>(Lang::kEnglish)]
                              ? Lang::kEnglish
                              : options.targets[static_cast<int>(Lang::kJapanese)]
                                    ? Lang::kJapanese
                                    : Lang::kChinese;
    snapshot->candidates.push_back(Candidate{
        .text = composition_,
        .target = raw_lang,
        .cost = min_cost - 1,
        .flags = kSentence,
        .pieces = {Piece{
            .begin = 0,
            .end = static_cast<uint16_t>(composition_.size()),
            .text = composition_,
            .reading = orig_key,
            .typed = raw_lang,
            .origin = Origin::kRule,
        }},
    });
  }
  for (Candidate& candidate : corrected) {
    const bool known = std::any_of(snapshot->candidates.begin(), snapshot->candidates.end(),
                                   [&candidate](const Candidate& c) { return c.text == candidate.text; });
    if (known) continue;
    // By cost, but never first: a correction is a suggestion (PLAN.md §9.7).
    auto at = std::find_if(snapshot->candidates.begin(), snapshot->candidates.end(),
                           [&candidate](const Candidate& c) { return c.cost > candidate.cost; });
    if (at == snapshot->candidates.begin() && !snapshot->candidates.empty()) ++at;
    snapshot->candidates.insert(at, std::move(candidate));
  }
}

void Session::DropPrefix(size_t bytes) {
  while (bytes < composition_.size() && (composition_[bytes] == ' ' || composition_[bytes] == '\'')) ++bytes;
  composition_.erase(0, bytes);
  touches_.erase(touches_.begin(), touches_.begin() + static_cast<std::ptrdiff_t>(bytes));
  std::vector<Piece> kept;
  for (Piece lock : locks_) {
    if (lock.begin < bytes) continue;
    lock.begin = static_cast<uint16_t>(lock.begin - bytes);
    lock.end = static_cast<uint16_t>(lock.end - bytes);
    kept.push_back(std::move(lock));
  }
  locks_ = std::move(kept);
}

Snapshot Session::Handle(const Request& request) {
  std::string commit;
  bool alternatives = false;
  const bool answers_last = request.shown == last_generation_;
  switch (request.command) {
    case Command::kSet:
      composition_ = request.text.substr(0, kMaxInput);
      touches_.assign(composition_.size(), {kNoCoordinate, kNoCoordinate});
      locks_.clear();
      undo_.reset();
      break;
    case Command::kKey:
      if (Composes(request.code_point) && composition_.size() < kMaxInput) {
        composition_.push_back(static_cast<char>(request.code_point));
        touches_.emplace_back(request.x, request.y);
        undo_.reset();
      }
      break;
    case Command::kBackspace:
      if (!composition_.empty()) {
        composition_.pop_back();
        touches_.pop_back();
        // A lock that lost a letter is no longer what the person chose.
        if (!locks_.empty() && locks_.back().end > composition_.size()) locks_.pop_back();
      }
      break;
    case Command::kClear:
      composition_.clear();
      touches_.clear();
      locks_.clear();
      undo_.reset();
      break;
    case Command::kOptions:
      options_.level = static_cast<Level>(request.level);
      options_.pinyin_to_japanese = request.switches & kSwitchPinyinToJapanese;
      options_.english_to_kanji = request.switches & kSwitchEnglishToKanji;
      options_.english_to_katakana = request.switches & kSwitchEnglishToKatakana;
      options_.whole_sentence = request.switches & kSwitchWholeSentence;
      options_.incognito = request.switches & kSwitchIncognito;
      options_.abbreviation = request.switches & kSwitchAbbreviation;
      options_.japanese_fuzzy = request.fuzzy;
      if (options_.incognito) {
        context_.clear();
        undo_.reset();
      }
      for (int i = 0; i < 3; ++i) {
        options_.targets[i] = request.targets & (1 << i);
        options_.bias[i] = -kWeightStep * request.weight[i];
      }
      break;
    case Command::kContext:
      context_ = options_.incognito ? std::string() : request.text;
      break;
    case Command::kSelect:
      if (answers_last && last_focus_end_ == 0 && request.shown_stage < 2 &&
          has_stage_[request.shown_stage] &&
          request.index < last_stages_[request.shown_stage].size()) {
        const Candidate& chosen = last_stages_[request.shown_stage][request.index];
        commit = chosen.text;
        undo_ = State{composition_, touches_, locks_};
        const size_t consumed = chosen.pieces.empty() ? 0 : chosen.pieces.back().end;
        if (!(chosen.flags & kSentence) && consumed > 0 && consumed < composition_.size()) {
          DropPrefix(consumed);
        } else {
          composition_.clear();
          touches_.clear();
          locks_.clear();
        }
      }
      break;
    case Command::kAlternatives: {
      // The span must hold letters and may not cut a lock (it may be one, to change it).
      bool whole = request.end <= composition_.size();
      for (const Piece& lock : locks_) {
        const bool overlaps = request.begin < lock.end && request.end > lock.begin;
        if (overlaps && !(request.begin <= lock.begin && request.end >= lock.end)) whole = false;
      }
      alternatives = whole;
      break;
    }
    case Command::kLock:
      if (answers_last && last_focus_end_ != 0 &&
          (request.index == kAsTyped || request.index < last_.size())) {
        Piece lock{.begin = last_focus_begin_, .end = last_focus_end_, .text = {}, .reading = {},
                   .typed = Lang::kEnglish, .origin = Origin::kEnglish, .pinned = false,
                   .locked = true};
        if (request.index == kAsTyped) {
          lock.text = composition_.substr(lock.begin, lock.end - lock.begin);
        } else {
          const Candidate& chosen = last_[request.index];
          lock.text = chosen.text;
          if (!chosen.pieces.empty()) {
            lock.typed = chosen.pieces.front().typed;
            lock.origin = chosen.pieces.front().origin;
          }
          if (chosen.target == Lang::kJapanese) {
            // Hiragana for Mozc; an English word kept inside leaves the piece without one.
            for (const Piece& piece : chosen.pieces) {
              const bool letters = !piece.reading.empty() && static_cast<unsigned char>(piece.reading.back()) < 0x80;
              if (piece.origin == Origin::kEnglish || letters) {  // pending letters have no kana either
                lock.reading.clear();
                break;
              }
              lock.reading += piece.reading;
            }
          }
        }
        std::erase_if(locks_, [&lock](const Piece& old) {
          return old.begin < lock.end && old.end > lock.begin;
        });
        locks_.insert(std::find_if(locks_.begin(), locks_.end(),
                                   [&lock](const Piece& old) { return old.begin > lock.begin; }),
                      std::move(lock));
      }
      break;
    case Command::kLockText: {
      const auto parsed = ParseInput(composition_);
      if (parsed && request.begin < request.end && request.end <= composition_.size() &&
          !request.text.empty()) {
        const auto ends_begin = parsed->offset.end() - 1;
        const bool has_begin =
            std::find(parsed->offset.begin(), ends_begin, request.begin) != ends_begin;
        const bool has_end =
            std::find(parsed->offset.begin(), ends_begin, request.end - 1) != ends_begin;
        bool whole = has_begin && has_end;
        for (const Piece& old : locks_) {
          const bool overlaps = request.begin < old.end && request.end > old.begin;
          if (overlaps && !(request.begin <= old.begin && request.end >= old.end)) whole = false;
        }
        if (whole) {
          const Lang typed = static_cast<Lang>(request.target);
          const Origin origin = (typed == Lang::kJapanese && !request.reading.empty())
                                    ? Origin::kMozc
                                    : (typed == Lang::kChinese ? Origin::kRime : Origin::kEnglish);
          Piece lock{.begin = request.begin,
                     .end = request.end,
                     .text = request.text,
                     .reading = request.reading,
                     .typed = typed,
                     .origin = origin,
                     .pinned = true,
                     .locked = true};
          std::erase_if(locks_, [&lock](const Piece& old) {
            return old.begin < lock.end && old.end > lock.begin;
          });
          locks_.insert(std::find_if(locks_.begin(), locks_.end(),
                                     [&lock](const Piece& old) { return old.begin > lock.begin; }),
                        std::move(lock));
        }
      }
      break;
    }
    case Command::kRestore:
      locks_.clear();
      break;
    case Command::kCommitPrefix:
      if (answers_last && last_focus_end_ == 0 && request.shown_stage < 2 &&
          has_stage_[request.shown_stage] &&
          request.index < last_stages_[request.shown_stage].size()) {
        const Candidate& cand = last_stages_[request.shown_stage][request.index];
        std::string text;
        size_t out_pos = 0;
        bool boundary = false;
        bool has_more = false;
        for (const Piece& piece : cand.pieces) {
          if (piece.end > request.end) {
            has_more = true;
            break;
          }
          // T09-P02: preserve inter-piece spaces inserted into cand.text (e.g. FinishEnglish).
          if (out_pos < cand.text.size() && cand.text[out_pos] == ' ' &&
              cand.text.compare(out_pos + 1, piece.text.size(), piece.text) == 0) {
            text += ' ';
            out_pos += 1;
          } else if (cand.target == Lang::kEnglish && !text.empty() && text.back() != ' ') {
            text += ' ';
          }
          if (out_pos + piece.text.size() <= cand.text.size() &&
              cand.text.compare(out_pos, piece.text.size(), piece.text) == 0) {
            out_pos += piece.text.size();
          }
          text += piece.text;
          boundary = piece.end == request.end;
        }
        if (boundary && request.end < composition_.size()) {
          if (has_more && ((out_pos < cand.text.size() && cand.text[out_pos] == ' ') ||
                           cand.target == Lang::kEnglish) &&
              !text.empty() && text.back() != ' ') {
            text += ' ';
          }
          commit = std::move(text);
          undo_ = State{composition_, touches_, locks_};
          DropPrefix(request.end);
        }
      }
      break;
    case Command::kLearn:
      if (request.text.empty() && request.chosen.empty()) {
        learned_.Clear();
      } else if (request.adjust == 0) {
        learned_.Erase(request.text, request.chosen);
      } else {
        learned_.Upsert(LearnItem{.input = request.text, .chosen = request.chosen, .adjust = request.adjust});
      }
      break;
    case Command::kLearnBatch:
      learned_.ApplyBatch(request.clear_first, request.learn_items);
      break;
    case Command::kRefine:
      break;  // nothing changes: the composition converts in full below
    case Command::kUndo:
      if (undo_) {
        composition_ = std::move(undo_->composition);
        touches_ = std::move(undo_->touches);
        locks_ = std::move(undo_->locks);
        undo_.reset();
      }
      break;
  }
  if ((request.command == Command::kLearn || request.command == Command::kLearnBatch) &&
      composition_.empty()) {
    // T15-L01: updating personal history while no composition is open triggers zero engine calls.
    Snapshot empty_snap{.generation = request.generation, .stage = 0, .more = false};
    if (empty_snap.generation != last_generation_) {
      last_stages_[0].clear();
      last_stages_[1].clear();
      has_stage_[0] = false;
      has_stage_[1] = false;
    }
    last_generation_ = empty_snap.generation;
    last_.clear();
    last_stages_[0].clear();
    has_stage_[0] = true;
    last_focus_begin_ = 0;
    last_focus_end_ = 0;
    return empty_snap;
  }
  Snapshot snapshot;
  const Options options = Biased();
  if (alternatives) {
    // The span alone, in every language the options allow; its pieces are placed in the input.
    snapshot = Coordinator(engines_, lexicon_, options, &learned_)
                   .Convert(std::string_view(composition_).substr(request.begin, request.end - request.begin),
                            request.generation);
    for (Candidate& candidate : snapshot.candidates) {
      for (Piece& piece : candidate.pieces) {
        piece.begin = static_cast<uint16_t>(piece.begin + request.begin);
        piece.end = static_cast<uint16_t>(piece.end + request.begin);
      }
    }
    snapshot.input = composition_;
    snapshot.cursor = static_cast<uint16_t>(composition_.size());
    snapshot.focus_begin = request.begin;
    snapshot.focus_end = request.end;
    snapshot.more = false;  // kRefine converts the composition, not a span
  } else if (request.command != Command::kRefine && commit.empty() && Letters(composition_) >= kStagedLetters) {
    // Stage 0 of a long composition (PLAN.md §5.5): the best path of each target language,
    // finished once, and no key corrections; kRefine brings the rest.
    Options quick = options;
    quick.paths = 1;
    snapshot = Coordinator(engines_, lexicon_, quick, &learned_).Convert(composition_, request.generation, locks_);
    snapshot.more = !snapshot.candidates.empty();
  } else {
    // A refinement is the later stage of the generation it was asked for, and lists everything;
    // any other answer says so (Snapshot::more) when it was cut short.
    const bool refine = request.command == Command::kRefine;
    const Options listed = refine ? options.Full() : options;
    snapshot = Coordinator(engines_, lexicon_, listed, &learned_).Convert(composition_, request.generation, locks_);
    AddKeyCorrections(options, &snapshot);
    if (snapshot.candidates.size() > listed.candidates) snapshot.candidates.resize(listed.candidates);
    if (refine) {
      snapshot.stage = 1;
      snapshot.more = false;
    }
  }
  snapshot.commit = std::move(commit);
  if (composition_.empty()) engines_.Clear();  // the next composition asks afresh
  if (snapshot.generation != last_generation_) {
    last_stages_[0].clear();
    last_stages_[1].clear();
    has_stage_[0] = false;
    has_stage_[1] = false;
  }
  last_generation_ = snapshot.generation;
  last_ = snapshot.candidates;
  if (snapshot.stage < 2) {
    last_stages_[snapshot.stage] = snapshot.candidates;
    has_stage_[snapshot.stage] = true;
  }
  last_focus_begin_ = snapshot.focus_begin;
  last_focus_end_ = snapshot.focus_end;
  return snapshot;
}

}  // namespace kotomo::mixed
