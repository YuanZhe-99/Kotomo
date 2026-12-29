#include <algorithm>
#include <array>
#include <cctype>
#include <string>
#include <vector>

#include "propose.h"

namespace kotomo::mixed {
namespace {

/// The longest English word looked up, in letters.
constexpr size_t kMaxWord = 24;

/// Words that may stand inside a longer input although the rules below would keep them to the
/// whole input. Each entry needs its reason here; the upstream word list itself is never edited.
///   AI: the upstream list (aosp-dictionaries en_US) marks it possibly offensive, which is a
///       mislabel, and lists it rarer than the floor for two-letter words; it is an everyday
///       word in all three languages' text (user decision, 2026-11-11).
constexpr std::string_view kAllowedInside[] = {"AI"};

/// Returns: whether `text`, as the dictionary writes it, is on the list above.
bool AllowedInside(std::string_view text) {
  return std::find(std::begin(kAllowedInside), std::end(kAllowedInside), text) !=
         std::end(kAllowedInside);
}

/// Returns: what an English word costs, by the probability of its most common spelling.
int32_t EnglishCost(const std::vector<EnglishForm>& forms, const Costs& costs) {
  return costs.english_base +
         costs.english_step * (255 - std::min(forms.front().probability, 255));
}

/// Extracts the trailing ASCII word from `context_text` (if any) for LatinIME suggestion context.
std::string LastAsciiWord(std::string_view context_text) {
  size_t end = context_text.size();
  while (end > 0 && context_text[end - 1] == ' ') --end;
  size_t begin = end;
  while (begin > 0) {
    const unsigned char c = static_cast<unsigned char>(context_text[begin - 1]);
    if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '\'') --begin;
    else break;
  }
  return std::string(context_text.substr(begin, end - begin));
}

/// Normalizes a literal word for case-insensitive LatinIME lookup.
std::string LowerAscii(std::string_view text) {
  std::string out(text);
  for (char& c : out) {
    if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
  }
  return out;
}

/// Returns whether a LatinIME suggestion is clean enough for Mixed-mode lattice edges: printable
/// ASCII letters/apostrophe (plus at most one space when `allow_split` is true), no hyphens.
bool CleanSuggestion(std::string_view text, bool allow_split) {
  if (text.size() < 2) return false;
  int spaces = 0;
  for (const unsigned char c : text) {
    if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '\'') continue;
    if (c == ' ' && allow_split && ++spaces <= 1) continue;
    return false;
  }
  return true;
}

}  // namespace

void ProposeEnglish(const Input& input, Engines& engines, const Options& options,
                    Lattice* lattice, size_t min_end) {
  const Costs& costs = options.costs;
  const std::string_view letters = input.letters;
  const std::string prev_word =
      options.incognito ? std::string() : LastAsciiWord(options.context_text);

  const size_t start_begin = min_end > kMaxWord ? min_end - kMaxWord : 0;
  for (size_t begin = start_begin; begin < input.size(); ++begin) {
    const size_t longest = std::min(input.size() - begin, kMaxWord);
    const size_t start_len = std::max<size_t>(2, min_end > begin ? min_end - begin : 2);
    for (size_t length = start_len; length <= longest; ++length) {
      const size_t end = begin + length;
      const std::string_view typed = letters.substr(begin, length);
      std::vector<EnglishForm> forms = engines.English(typed);
      // Inside a longer input a short or possibly offensive word is more likely a chance split
      // of something else: only the whole input may be one, except the words kAllowedInside
      // names. No word rarer than the general floor is ever proposed.
      const bool whole = begin == 0 && end == input.size();
      const int floor = !whole && length <= 3 ? costs.english_short_probability
                                              : costs.english_min_probability;
      std::erase_if(forms, [whole, floor, &costs](const EnglishForm& f) {
        if (f.probability < costs.english_min_probability) return true;
        if (whole || AllowedInside(f.text)) return false;
        return f.probability < floor || f.sensitive;
      });
      const auto [raw_begin, raw_end] = input.Range(begin, end);
      const std::string_view raw_word =
          input.HintsInside(begin, end) == 0
              ? std::string_view(input.raw).substr(raw_begin, raw_end - raw_begin)
              : typed;
      const bool user_cased = raw_word != typed;
      if (!forms.empty()) {
        // Keep the cased spelling the person typed (`Power` / `POWER`) without recase penalty;
        // otherwise prefer the dictionary form matching the typed lowercase word (`apple` before
        // `Apple`), or its most common spelling (`ai` → `AI`). Other spellings pay `english_recased`.
        const bool has_raw = std::any_of(forms.begin(), forms.end(), [raw_word](const EnglishForm& f) {
          return f.text == raw_word;
        });
        const bool has_typed_lower = std::any_of(forms.begin(), forms.end(), [typed](const EnglishForm& f) {
          return f.text == typed;
        });
        const bool all_upper = user_cased && std::all_of(raw_word.begin(), raw_word.end(), [](unsigned char c) {
                                 return c >= 'A' && c <= 'Z';
                               });
        const int32_t cost = EnglishCost(forms, costs) +
                             costs.crossed_hint * input.HintsInside(begin, end);
        const bool synthesize_raw = !has_raw && user_cased && (has_typed_lower || all_upper);
        if (synthesize_raw) {
          lattice->Add({.begin = static_cast<uint16_t>(begin),
                        .end = static_cast<uint16_t>(end),
                        .kind = EdgeKind::kEnglish,
                        .cost = cost,
                        .text = std::string(raw_word),
                        .reading = {}});
        }
        for (size_t i = 0; i < forms.size(); ++i) {
          const bool as_typed = !synthesize_raw && (has_raw ? forms[i].text == raw_word : i == 0);
          lattice->Add({.begin = static_cast<uint16_t>(begin),
                        .end = static_cast<uint16_t>(end),
                        .kind = EdgeKind::kEnglish,
                        .cost = cost + (as_typed ? 0 : costs.english_recased),
                        .text = forms[i].text,
                        .reading = {}});
        }
      }

      // Q12-B (T08-Q01): query LatinIME's full suggestion engine on unbroken whole inputs or
      // explicit delimiter-bounded tokens (>= 3 letters) that have no exact English dictionary
      // match above the frequency floor, preventing morphological completions (`coffees`,
      // `computers`, `powers`) from crowding out exact words and En->Ja loanwords.
      const bool delimited_token =
          input.HintsInside(begin, end) == 0 &&
          (begin == 0 || input.hint[begin]) && (end == input.size() || input.hint[end]);
      if (!delimited_token || length < 3 || !forms.empty()) continue;
      // Explicitly delimited all-capitals are literal initialisms even when the dictionary
      // omits them. Do not infer abbreviations from short runs inside pinyin or romaji.
      if (!whole && length <= 8 && std::all_of(raw_word.begin(), raw_word.end(),
                                              [](char c) { return c >= 'A' && c <= 'Z'; })) {
        lattice->Add({.begin = static_cast<uint16_t>(begin), .end = static_cast<uint16_t>(end),
                      .kind = EdgeKind::kEnglish, .cost = costs.english_base,
                      .text = std::string(raw_word), .reading = {}});
        continue;
      }
      const int32_t min_score =
          whole ? costs.english_suggest_min_score : costs.english_suggest_inner_score;
      const size_t sug_limit = whole ? 3 : 2;
      std::array<int32_t, kMaxWord> xs, ys;
      bool touched = options.touches.size() == input.raw.size() && raw_end - raw_begin == length;
      for (size_t i = 0; touched && i < length; ++i) {
        const auto [x, y] = options.touches[raw_begin + i];
        touched = x >= 0 && y >= 0 && x < 1000 && y < 600;
        xs[i] = x;
        ys[i] = y;
      }
      std::string previous = begin == 0 ? prev_word : std::string();
      if (!options.incognito && begin > 0 && input.raw[raw_begin - 1] == ' ') {
        const std::string prior = LastAsciiWord(std::string_view(input.raw).substr(0, raw_begin));
        if (prior.size() >= 2 && prior.size() <= kMaxWord) {
          const auto prior_forms = engines.English(LowerAscii(prior));
          if (std::any_of(prior_forms.begin(), prior_forms.end(), [&](const EnglishForm& form) {
                return !form.sensitive && form.probability >= costs.english_short_probability;
              })) previous = prior;
        }
      }
      const std::vector<EnglishSuggestion> suggested =
          engines.EnglishSuggest(typed, touched ? xs.data() : nullptr, touched ? ys.data() : nullptr,
                                 previous, sug_limit);
      size_t added = 0;
      for (const EnglishSuggestion& s : suggested) {
        if (added >= sug_limit) break;
        if (s.score < min_score) continue;
        if (s.split && (!whole || s.score < 320000)) continue;
        if (!CleanSuggestion(s.text, /*allow_split=*/whole && s.split)) continue;
        const std::string lower = LowerAscii(s.text);
        if (lower == typed) continue;  // exact spelling already handled above
        // Preserve leading capital if the user typed an initial capital (`Helo` -> `Hello`).
        std::string text = s.text;
        if (user_cased && !raw_word.empty() && raw_word[0] >= 'A' && raw_word[0] <= 'Z' &&
            text[0] >= 'a' && text[0] <= 'z') {
          text[0] = static_cast<char>(text[0] - 'a' + 'A');
        }
        const int32_t score_pen = std::clamp((500000 - s.score) / 130, 0, 4000);
        const int32_t cost = costs.english_base + costs.english_correction + score_pen +
                             (s.split ? 800 : 0);
        lattice->Add({.begin = static_cast<uint16_t>(begin),
                      .end = static_cast<uint16_t>(end),
                      .kind = EdgeKind::kEnglish,
                      .cost = cost,
                      .fuzzy = true,
                      .text = std::move(text),
                      .reading = {}});
        ++added;
      }
    }
  }
}

}  // namespace kotomo::mixed
