#include "session.h"

#include "input.h"

#include <algorithm>
#include <cmath>
#include <limits>

namespace kotomo::mixed {
namespace {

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

/// Estimates a decayed token-level language bias from the text before the cursor (PLAN.md §9.11,
/// T10-C02, T10-C03). Spaces preserve tendency, commas attenuate it, sentence-end punctuation and
/// newlines reset it, and short all-uppercase acronyms/single letters are down-weighted so an
/// inline acronym inside Chinese does not lock the language to English.
void AnalyzeContextBias(std::string_view context, const std::array<uint8_t, 3>& evidence,
                        Level level, int32_t out_bias[3]) {
  out_bias[0] = out_bias[1] = out_bias[2] = 0;
  if (context.empty()) return;
  constexpr double kDecay = 0.65;
  constexpr double kCommaDecay = 0.45;
  constexpr double kPrior = 0.6;
  constexpr double kMaxScale = 10500.0;
  double e[3] = {0.0, 0.0, 0.0};
  double total_w = 0.0;
  bool seen_kana_in_clause = false;
  auto push = [&](double w0, double w1, double w2, double w) {
    for (int i = 0; i < 3; ++i) e[i] *= kDecay;
    total_w *= kDecay;
    e[0] += w0 * w;
    e[1] += w1 * w;
    e[2] += w2 * w;
    total_w += w;
  };
  size_t i = 0;
  while (i < context.size()) {
    const unsigned char lead = static_cast<unsigned char>(context[i]);
    if (lead == ' ' || lead == '\t') {
      ++i;  // spaces preserve current clause tendency ("We use ")
      continue;
    }
    if ((lead >= 'a' && lead <= 'z') || (lead >= 'A' && lead <= 'Z')) {
      const size_t start = i;
      size_t upper = 0;
      while (i < context.size()) {
        const char ch = context[i];
        if (ch >= 'A' && ch <= 'Z') {
          ++upper;
          ++i;
        } else if ((ch >= 'a' && ch <= 'z') || ch == '\'') {
          ++i;
        } else {
          break;
        }
      }
      const size_t len = i - start;
      const bool acronym = (len >= 2 && len <= 4 && upper == len) || len == 1;
      if (acronym) push(0.0, 0.0, 1.0, 0.25);
      else push(0.0, 0.0, 1.0, 1.0);
      continue;
    }
    if (lead >= '0' && lead <= '9') {
      while (i < context.size() && context[i] >= '0' && context[i] <= '9') ++i;
      for (int k = 0; k < 3; ++k) e[k] *= 0.85;
      total_w *= 0.85;
      continue;
    }
    // Decode one UTF-8 code point.
    size_t len = 1;
    uint32_t cp = lead;
    if ((lead & 0xe0) == 0xc0 && i + 1 < context.size()) {
      len = 2;
      cp = ((lead & 0x1f) << 6) | (static_cast<unsigned char>(context[i + 1]) & 0x3f);
    } else if ((lead & 0xf0) == 0xe0 && i + 2 < context.size()) {
      len = 3;
      cp = ((lead & 0x0f) << 12) | ((static_cast<unsigned char>(context[i + 1]) & 0x3f) << 6) |
           (static_cast<unsigned char>(context[i + 2]) & 0x3f);
    } else if ((lead & 0xf8) == 0xf0 && i + 3 < context.size()) {
      len = 4;
      cp = ((lead & 0x07) << 18) | ((static_cast<unsigned char>(context[i + 1]) & 0x3f) << 12) |
           ((static_cast<unsigned char>(context[i + 2]) & 0x3f) << 6) |
           (static_cast<unsigned char>(context[i + 3]) & 0x3f);
    }
    i += len;
    if (cp == '.' || cp == '!' || cp == '?' || cp == '\n' || cp == '\r' ||
        cp == 0x3002 /* 。 */ || cp == 0xff01 /* ！ */ || cp == 0xff1f /* ？ */) {
      e[0] = e[1] = e[2] = 0.0;
      total_w = 0.0;
      seen_kana_in_clause = false;
    } else if (cp == ',' || cp == ';' || cp == ':' || cp == 0xff0c /* ， */ ||
               cp == 0x3001 /* 、 */ || cp == 0xff1b /* ； */ || cp == 0xff1a /* ： */) {
      for (int k = 0; k < 3; ++k) e[k] *= kCommaDecay;
      total_w *= kCommaDecay;
    } else if ((cp >= 0x3040 && cp <= 0x30ff) || (cp >= 0x31f0 && cp <= 0x31ff)) {
      seen_kana_in_clause = true;
      push(0.0, 1.0, 0.0, 1.0);
    } else if ((cp >= 0x4e00 && cp <= 0x9fff) || (cp >= 0x3400 && cp <= 0x4dbf)) {
      if (seen_kana_in_clause) push(0.35, 0.65, 0.0, 0.9);
      else push(0.75, 0.25, 0.0, 0.9);
    }
  }
  // A verified reading distinguishes shared Han text. Blend it with a smaller share of the
  // script estimate to avoid counting the same word twice. Never revive a finished sentence.
  if (total_w < 0.05) return;
  const int sum = evidence[0] + evidence[1] + evidence[2];
  if (sum > 0) {
    const double retain = 1.0 - 0.008 * std::min(sum, 100);
    total_w = total_w * retain + sum * 0.05;
    for (int k = 0; k < 3; ++k) e[k] = e[k] * retain + evidence[k] * 0.05;
  }
  const double denom = e[0] + e[1] + e[2] + 3.0 * kPrior;
  const double level_scale = level == Level::kConservative ? 0.35 : level == Level::kAggressive ? 1.3 : 1.0;
  const int32_t cap = static_cast<int32_t>(3200 * level_scale);
  for (int k = 0; k < 3; ++k) {
    const double share = (e[k] + kPrior) / denom;
    // Subtracted from cost (negative favors language k).
    const int32_t raw = -static_cast<int32_t>(std::lround(kMaxScale * level_scale * (share - 1.0 / 3.0)));
    out_bias[k] = std::clamp(raw, -cap, cap);
  }
}

}  // namespace

Options Session::Biased() const {
  Options options = options_;
  if (options_.incognito || context_.empty()) return options;
  AnalyzeContextBias(context_, evidence_, options_.level, options.context_bias);
  options.context_text = context_;
  return options;
}

void Session::AddKeyCorrections(const Options& options, Snapshot* snapshot, CancelToken cancel) const {
  if (cancel.Cancelled()) return;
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
    if (cancel.Cancelled()) return;
    std::string variant = composition_;
    variant[key.at] = key.key;
    Snapshot other = Coordinator(engines_, lexicon_, options, nullptr, collocations_)
                         .Convert(variant, snapshot->generation, locks_, nullptr, nullptr, 0, cancel);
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
        [&candidate](const Candidate& c) {
          if (c.text != candidate.text || ((c.flags ^ candidate.flags) & kSentence)) return false;
          return (c.flags & kSentence) || (!c.pieces.empty() && !candidate.pieces.empty() &&
                                         c.pieces.back().end == candidate.pieces.back().end);
        });
    if (known) continue;
    // By cost, but never first: a correction is a suggestion (PLAN.md §9.7).
    auto at = std::find_if(snapshot->candidates.begin(), snapshot->candidates.end(),
                           [&candidate](const Candidate& c) { return c.cost > candidate.cost; });
    if (at == snapshot->candidates.begin() && !snapshot->candidates.empty()) ++at;
    snapshot->candidates.insert(at, std::move(candidate));
  }
}

void Session::RecoverPinyin(Snapshot* snapshot, CancelToken cancel) const {
  if (cancel.Cancelled() || !engines_.English(composition_).empty()) return;
  std::vector<Spelling> first, second;
  // Require two exact syllables. A fuzzy rule, abbreviation or completion cannot license an edit.
  const auto split = [&](std::string_view word) -> size_t {
    engines_.Spellings(word, &first);
    for (const auto& s : first) {
      if (s.partial || s.fuzzy || !s.length || s.length >= word.size()) continue;
      engines_.Spellings(word.substr(s.length), &second);
      for (const auto& tail : second) {
        if (!tail.partial && !tail.fuzzy && s.length + tail.length == word.size()) return s.length;
      }
    }
    return 0;
  };
  if (split(composition_)) return;
  int queries = 0;
  std::string best, reading;
  int32_t weight = std::numeric_limits<int32_t>::min();
  const auto consider = [&](const std::string& alternative) {
    if (queries >= 4 || cancel.Cancelled()) return;
    const size_t boundary = split(alternative);
    if (!boundary || cancel.Cancelled()) return;
    ++queries;
    const auto words = engines_.Chinese(alternative.substr(0, boundary) + "'" + alternative.substr(boundary), 1);
    if (words.empty()) return;
    const auto& word = words.front();
    if (word.composed || word.source == ChineseSource::kCompletion || word.text.empty() ||
        word.weight_milli <= weight || (word.has_weight && word.weight_milli < -12000)) return;
    if (!options_.incognito && learned_.Adjust(composition_, word.text, composition_) > 0) return;
    best = word.text;
    weight = word.weight_milli;
    reading = alternative;
  };
  for (size_t i = 1; i < composition_.size() && queries < 4 && !cancel.Cancelled(); ++i) {
    std::string alternate = composition_;
    if (alternate[i] == alternate[i - 1]) {
      if (i + 1 == alternate.size() || alternate[i] != alternate[i + 1]) consider(alternate.erase(i, 1));
    } else {
      std::swap(alternate[i], alternate[i - 1]);
      consider(alternate);
    }
  }
  // Restore one missing copy of a letter shared by adjacent syllables.
  for (size_t i = 1; i + 1 < composition_.size() && queries < 4 && !cancel.Cancelled(); ++i) {
    if (composition_[i] == composition_[i - 1] || composition_[i] == composition_[i + 1]) continue;
    std::string alternate = composition_;
    alternate.insert(i, 1, composition_[i]);
    if (split(alternate) == i + 1) consider(alternate);
  }
  if (best.empty() || cancel.Cancelled()) return;
  auto& list = snapshot->candidates;
  const auto duplicate = std::find_if(list.begin(), list.end(), [&](const Candidate& c) {
    return c.text == best && (c.flags & kSentence);
  });
  if (duplicate != list.end()) {
    if (duplicate <= list.begin() + 1 || (duplicate->flags & kLearned)) return;
    list.erase(duplicate);
  }
  const auto end = static_cast<uint16_t>(composition_.size());
  list.insert(list.begin() + 1, Candidate{.text = best, .target = Lang::kChinese,
      .cost = list.front().cost + options_.costs.key_correction, .flags = kFuzzy | kSentence,
      .pieces = {{.begin = 0, .end = end, .text = best, .reading = reading,
                  .typed = Lang::kChinese, .origin = Origin::kRime}}});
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

Snapshot Session::Handle(const Request& request, ConvertTrace* trace, CancelToken cancel) {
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
      options_.pinyin_to_katakana = request.switches & kSwitchPinyinToKatakana;
      options_.english_to_kanji = request.switches & kSwitchEnglishToKanji;
      options_.english_to_katakana = request.switches & kSwitchEnglishToKatakana;
      options_.whole_sentence = request.switches & kSwitchWholeSentence;
      options_.incognito = request.switches & kSwitchIncognito;
      options_.abbreviation = request.switches & kSwitchAbbreviation;
      options_.pinyin_correction = request.switches & kSwitchPinyinCorrection;
      options_.japanese_fuzzy = request.fuzzy;
      if (options_.incognito) {
        context_.clear();
        evidence_ = {};
        undo_.reset();
      }
      for (int i = 0; i < 3; ++i) {
        options_.targets[i] = request.targets & (1 << i);
        options_.bias[i] = -kWeightStep * request.weight[i];
      }
      break;
    case Command::kContext:
      context_ = options_.incognito ? std::string() : request.text;
      evidence_ = context_.empty() ? std::array<uint8_t, 3>{} : request.evidence;
      break;
    case Command::kSelect:
      if (answers_last && request.shown_stage < 2 &&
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
      if (request.shown == focus_generation_ && last_focus_end_ != 0 &&
          (request.index == kAsTyped || request.index < focused_.size())) {
        Piece lock{.begin = last_focus_begin_, .end = last_focus_end_, .text = {}, .reading = {},
                   .typed = Lang::kEnglish, .origin = Origin::kEnglish, .pinned = false,
                   .locked = true};
        if (request.index == kAsTyped) {
          lock.text = composition_.substr(lock.begin, lock.end - lock.begin);
        } else {
          const Candidate& chosen = focused_[request.index];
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
      if (answers_last && request.shown_stage < 2 &&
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
      ++learn_epoch_;
      break;
    case Command::kLearnBatch:
      learned_.ApplyBatch(request.clear_first, request.learn_items);
      ++learn_epoch_;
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
    focused_.clear();
    last_stages_[0].clear();
    has_stage_[0] = true;
    last_focus_begin_ = 0;
    last_focus_end_ = 0;
    return empty_snap;
  }
  Snapshot snapshot;
  Options options = Biased();
  options.touches = touches_;
  if (alternatives) {
    // The span alone, in every language the options allow; its pieces are placed in the input.
    options.touches = options.touches.subspan(request.begin, request.end - request.begin);
    snapshot = Coordinator(engines_, lexicon_, options, &learned_, collocations_)
                   .Convert(std::string_view(composition_).substr(request.begin, request.end - request.begin),
                            request.generation, {}, trace);
    // A span choice locks the entire selection. A shorter prefix here would swallow its tail.
    std::erase_if(snapshot.candidates, [](const Candidate& c) { return !(c.flags & kSentence); });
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
    focus_generation_ = snapshot.generation;
    focused_ = snapshot.candidates;
    last_focus_begin_ = request.begin;
    last_focus_end_ = request.end;
    return snapshot;
  } else if (request.command != Command::kRefine && commit.empty() && Letters(composition_) >= kStagedLetters) {
    // Stage 0 of a long composition (PLAN.md §5.5, §9.12 Q12-D T10-Q05): keep 2–3 structurally
    // diverse Japanese paths and 2 Chinese paths so Stage 0 evaluates both pure-language and
    // cross-language / English-embedded readings without waiting for kRefine.
    Options quick = options;
    quick.paths = 1;
    quick.stage0_japanese_paths = 3;
    quick.stage0_chinese_paths = 2;
    quick.candidates = std::min<size_t>(options.candidates, 6);
    snapshot = Coordinator(engines_, lexicon_, quick, &learned_, collocations_)
                   .Convert(composition_, request.generation, locks_, trace, &lattice_cache_,
                            learn_epoch_);
    snapshot.more = !snapshot.candidates.empty();
  } else {
    // A refinement is the later stage of the generation it was asked for, and lists everything;
    // any other answer says so (Snapshot::more) when it was cut short.
    const bool refine = request.command == Command::kRefine;
    const Options listed = refine ? options.Full() : options;
    const CancelToken active_cancel = refine ? cancel : CancelToken{};
    snapshot = Coordinator(engines_, lexicon_, listed, &learned_, collocations_)
                   .Convert(composition_, request.generation, locks_, trace, &lattice_cache_,
                            learn_epoch_, active_cancel);
    if (refine && active_cancel.Cancelled()) {
      // Cooperatively cancelled mid-flight (T15-Q01): leave Stage-0 state untouched.
      return Snapshot{.generation = request.generation, .stage = 1, .more = true};
    }
    // A neighbor spelling already accounts for touch distance. Never score its taps twice.
    options.touches = {};
    AddKeyCorrections(options, &snapshot, active_cancel);
    if (options.pinyin_correction && options.targets[0] && locks_.empty() && !snapshot.candidates.empty() &&
        composition_.size() >= 4 && composition_.size() <= 12 &&
        composition_.find_first_not_of("abcdefghijklmnopqrstuvwxyz") == std::string::npos) {
      const Candidate& first = snapshot.candidates.front();
      if (!(first.flags & (kLearned | kCross)) &&
          ((first.flags & kFuzzy) || first.cost >= options.costs.chinese_composed * 3)) {
        if (refine) RecoverPinyin(&snapshot, active_cancel);
        else snapshot.more = true;
      }
    }
    if (active_cancel.Cancelled()) return Snapshot{.generation = request.generation, .stage = 1, .more = true};
    if (snapshot.candidates.size() > listed.candidates) snapshot.candidates.resize(listed.candidates);
    if (refine) {
      snapshot.stage = 1;
      snapshot.more = false;
    }
  }
  snapshot.commit = std::move(commit);
  if (composition_.empty()) {
    engines_.Clear();  // the next composition asks afresh
    lattice_cache_.Clear();
  }
  if (snapshot.generation != last_generation_) {
    last_stages_[0].clear();
    last_stages_[1].clear();
    has_stage_[0] = false;
    has_stage_[1] = false;
  }
  last_generation_ = snapshot.generation;
  focused_.clear();
  if (snapshot.stage < 2) {
    last_stages_[snapshot.stage] = snapshot.candidates;
    has_stage_[snapshot.stage] = true;
  }
  last_focus_begin_ = snapshot.focus_begin;
  last_focus_end_ = snapshot.focus_end;
  return snapshot;
}

FailureCause Session::DiagnoseFailure(const std::vector<std::string>& wanted, const Lang* target,
                                      int rank, bool negative, const ConvertTrace& trace) const {
  return Coordinator(engines_, lexicon_, Biased().Full(), &learned_, collocations_)
      .DiagnoseFailure(composition_, wanted, target, rank, negative, trace, locks_);
}

}  // namespace kotomo::mixed
