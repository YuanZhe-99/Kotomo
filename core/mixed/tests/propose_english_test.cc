// Host test of the English proposer (spike S6; PLAN.md §5.2) against the fake engines.

#include "check.h"
#include "fake_engines.h"
#include "propose.h"

using namespace kotomo::mixed;
using kotomo::mixed::test::Check;

namespace {

/// Returns: the edge of `kind` over [begin, end), or nullptr.
const Edge* Find(const Lattice& lattice, EdgeKind kind, size_t begin, size_t end) {
  for (const Edge& edge : lattice.From(begin)) {
    if (edge.kind == kind && edge.end == end) return &edge;
  }
  return nullptr;
}

}  // namespace

int main() {
  test::FakeEngines engines;
  const Options options;
  const Costs& costs = options.costs;

  // T08-R01: spaces retain original offsets. Partial or invalid coordinates use spelling only.
  {
    class Contacts final : public test::FakeEngines {
     public:
      bool touched = false;
      std::string previous;
      int calls = 0;
      /// Captures only the public synthetic token, including its first and last touch.
      std::vector<EnglishSuggestion> EnglishSuggest(std::string_view word, const int32_t* xs,
          const int32_t* ys, std::string_view prev, size_t) override {
        if (word != "helo") return {};
        ++calls;
        touched = xs && ys && xs[0] == 100 && ys[3] == 400;
        previous = prev;
        return {{.text = "hello", .score = 480000, .correction = true}};
      }
    } contacts;
    const Input sample = *ParseInput("book  helo");
    std::vector<std::pair<int16_t, int16_t>> coordinates(sample.raw.size(), {-1, -1});
    for (int i = 0; i < 4; ++i) coordinates[6 + i] = {100 + i, (i + 1) * 100};
    Options request;
    request.touches = coordinates;
    Lattice first(sample.size());
    ProposeEnglish(sample, contacts, request, &first);
    Check(contacts.touched && contacts.previous == "book" && contacts.calls == 1 &&
          Find(first, EdgeKind::kEnglish, 4, 8), "T08-R01-delimited-touch-slice");
    coordinates[7] = {-1, -1};
    request.incognito = true;
    Lattice second(sample.size());
    ProposeEnglish(sample, contacts, request, &second);
    Check(!contacts.touched && contacts.previous.empty(), "T08-R01-hard-key-and-private-context");
    request.touches = request.touches.first(3);
    Lattice third(sample.size());
    ProposeEnglish(sample, contacts, request, &third);
    Check(!contacts.touched && contacts.calls == 3, "T08-R01-incomplete-tap-slice");
  }

  // English: dictionary words as the dictionary writes them.
  {
    const Input input = *ParseInput("aibook");
    Lattice lattice(input.size());
    ProposeEnglish(input, engines, options, &lattice);
    const Edge* ai = Find(lattice, EdgeKind::kEnglish, 0, 2);
    const Edge* book = Find(lattice, EdgeKind::kEnglish, 2, 6);
    Check(ai && ai->text == "AI" && book && book->text == "book" && lattice.size() == 2,
          "S6-propose-english-words");
    Check(book->cost == costs.english_base + costs.english_step * 55, "S6-propose-english-cost");
  }
  {
    // As typed first: apple is a word, so Apple pays for the change of case.
    const Input input = *ParseInput("apple");
    Lattice lattice(input.size());
    ProposeEnglish(input, engines, options, &lattice);
    const Edge* first = lattice.From(0).empty() ? nullptr : &lattice.From(0)[0];
    Check(lattice.size() == 2 && first->text == "Apple" &&
              first->cost == costs.english_base + costs.english_step * 55 + costs.english_recased &&
              lattice.From(0)[1].text == "apple" &&
              lattice.From(0)[1].cost == costs.english_base + costs.english_step * 55,
          "S6-propose-english-as-typed-first");
  }
  {
    // Negative: inside an input a short word needs a higher probability (shu is at 85).
    const Input input = *ParseInput("shubook");
    Lattice lattice(input.size());
    ProposeEnglish(input, engines, options, &lattice);
    Check(!Find(lattice, EdgeKind::kEnglish, 0, 3) && Find(lattice, EdgeKind::kEnglish, 3, 7),
          "S6-propose-english-short-word-floor");
  }
  {
    // A short word or a possibly offensive one is proposed as the whole input only (negative
    // inside a longer one).
    const Input alone = *ParseInput("tv");
    Lattice one(alone.size());
    ProposeEnglish(alone, engines, options, &one);
    const Input inside = *ParseInput("tvbook");
    Lattice longer(inside.size());
    ProposeEnglish(inside, engines, options, &longer);
    Check(one.size() == 1 && one.From(0)[0].text == "TV" && !Find(longer, EdgeKind::kEnglish, 0, 2) &&
              Find(longer, EdgeKind::kEnglish, 2, 6),
          "S6-propose-english-short-word-whole-input-only");
    // The fake dictionary marks the made-up word blorp possibly offensive.
    const Input word = *ParseInput("blorp");
    Lattice typed(word.size());
    ProposeEnglish(word, engines, options, &typed);
    const Input split = *ParseInput("blorpbook");
    Lattice parts(split.size());
    ProposeEnglish(split, engines, options, &parts);
    Check(typed.size() == 1 && !Find(parts, EdgeKind::kEnglish, 0, 5) &&
              Find(parts, EdgeKind::kEnglish, 5, 9),
          "S6-propose-english-sensitive-whole-input-only");
    // AI is marked the same way upstream, and rarer than the short-word floor, by mistake: the
    // allow list lets it stand inside an input (the fake copies both marks). Negative: ZZ, made
    // up with the same marks and not on the list, stays out.
    const Input mid = *ParseInput("bookaizz");
    Lattice allowed(mid.size());
    ProposeEnglish(mid, engines, options, &allowed);
    const Edge* ai = Find(allowed, EdgeKind::kEnglish, 4, 6);
    Check(ai && ai->text == "AI" && !Find(allowed, EdgeKind::kEnglish, 6, 8),
          "Q7-propose-english-allowed-inside");
  }
  {
    // Negative: too rare a word, and a single letter, are not proposed.
    const Input input = *ParseInput("xqa");
    Lattice lattice(input.size());
    ProposeEnglish(input, engines, options, &lattice);
    Check(lattice.size() == 0, "S6-propose-english-rare-none");
  }
  {
    // Shift capitalization the person typed (`Book` / `BOOK`) stays ahead without recasing penalty.
    const Input title = *ParseInput("Book");
    Lattice t_lat(title.size());
    ProposeEnglish(title, engines, options, &t_lat);
    Check(!t_lat.From(0).empty() && t_lat.From(0)[0].text == "Book" &&
              t_lat.From(0)[0].cost == costs.english_base + costs.english_step * 55 &&
              t_lat.From(0).size() == 2 && t_lat.From(0)[1].text == "book" &&
              t_lat.From(0)[1].cost == costs.english_base + costs.english_step * 55 + costs.english_recased,
          "Q7-propose-english-preserves-user-title-case");
    const Input upper = *ParseInput("BOOK");
    Lattice u_lat(upper.size());
    ProposeEnglish(upper, engines, options, &u_lat);
    Check(!u_lat.From(0).empty() && u_lat.From(0)[0].text == "BOOK" &&
              u_lat.From(0)[0].cost == costs.english_base + costs.english_step * 55,
          "Q7-propose-english-preserves-user-all-caps");
  }
  return kotomo::mixed::test::Result();
}
