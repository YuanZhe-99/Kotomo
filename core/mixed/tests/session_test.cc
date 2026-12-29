// Host test of the session (the engine side of the engine ↔ app contract, version 7) against
// the fake engines: keys, deletion, replacing and clearing the composition, options, selection.

#include <chrono>
#include <cstdio>

#include "check.h"
#include "fake_engines.h"
#include "fuzzy_kana.h"
#include "input.h"
#include "session.h"

using namespace kotomo::mixed;
using kotomo::mixed::test::Check;

namespace {

uint64_t generation = 0;

/// Sends one key with the next generation.
Snapshot Key(Session* session, char c) {
  return session->Handle({.generation = ++generation, .command = Command::kKey,
                          .code_point = static_cast<uint32_t>(c), .x = 100, .y = 75});
}

/// Sends a command without fields with the next generation.
Snapshot Send(Session* session, Command command) {
  return session->Handle({.generation = ++generation, .command = command});
}

/// Returns: the 0-based place of `text` in the snapshot, or -1.
int Place(const Snapshot& snapshot, const std::string& text) {
  for (size_t i = 0; i < snapshot.candidates.size(); ++i) {
    if (snapshot.candidates[i].text == text) return static_cast<int>(i);
  }
  return -1;
}

}  // namespace

/// Counts the English lookups that reach the engines.
class Counting : public test::FakeEngines {
 public:
  std::vector<EnglishForm> English(std::string_view word) override {
    ++english;
    return test::FakeEngines::English(word);
  }
  int english = 0;
};

int main() {
  {
    // PLAN.md §5.5: a key more asks the engines only about the spans that end at the new
    // letter; what was asked for the letters before it is remembered until the composition ends.
    Counting counting;
    const auto counted_lexicon = test::FakeLexicon();
    Session incremental(counting, *counted_lexicon);
    int before_last = 0;
    for (const char c : std::string("tushuguanbook")) {
      before_last = counting.english;
      Key(&incremental, c);
    }
    const int for_last_key = counting.english - before_last;
    Check(for_last_key > 0 && for_last_key <= 13, "Q7E-incremental-only-new-spans");
    const int whole = counting.english;
    Send(&incremental, Command::kBackspace);
    Check(counting.english == whole, "Q7E-incremental-backspace-asks-nothing");
    // Negative: the memory does not outlive the composition.
    Send(&incremental, Command::kClear);
    Key(&incremental, 'b');
    Key(&incremental, 'o');
    Check(counting.english > whole, "Q7E-incremental-forgotten-with-the-composition");
  }
  test::FakeEngines engines;
  const auto lexicon = test::FakeLexicon();
  Session session(engines, *lexicon);

  // Keys build the composition; every answer carries the request's generation.
  Key(&session, 's');
  Key(&session, 'h');
  Snapshot s = Key(&session, 'u');
  Check(s.input == "shu" && s.cursor == 3 && s.generation == generation && s.stage == 0 &&
            s.commit.empty() && Place(s, "书") == 0 && Place(s, "書") > 0,
        "Q7-session-keys");
  // Negative: a digit is not part of a composition and changes nothing.
  Snapshot digit = Key(&session, '7');
  Check(digit.input == "shu" && digit.generation == generation && Place(digit, "书") == 0,
        "Q7-session-other-key-ignored");
  // A space is a boundary hint inside the composition, not a commit (ADR-010).
  s = Key(&session, ' ');
  Check(s.input == "shu " && s.commit.empty() && Place(s, "书") == 0, "Q7-session-space-separates");
  s = Send(&session, Command::kBackspace);
  s = Send(&session, Command::kBackspace);
  Check(s.input == "sh" && session.composition() == "sh", "Q7-session-backspace");

  // Set replaces the composition (a mode switch hands its letters over); Clear drops it.
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "book"});
  Check(s.input == "book" && Place(s, "book") == 0 && Place(s, "本") > 0, "Q7-session-set");
  s = Send(&session, Command::kClear);
  Check(s.input.empty() && s.candidates.empty() && s.commit.empty(), "Q7-session-clear");
  // Negative: deleting from an empty composition is harmless.
  s = Send(&session, Command::kBackspace);
  Check(s.input.empty() && s.candidates.empty(), "Q7-session-backspace-empty");

  // Options: each cross-language switch (PLAN.md §9.10) and the weights reach the coordinator.
  {
    // T04-002 toggles the high bit on a live composition, including a cached refinement.
    std::string error;
    const auto words = CrossLexicon::FromBytes(*CompileLexicon(
        "key\tsyllables\tsurface\treading\tlid\trid\tcost\tsource\n"
        "kafei\tka1 fei1\t珈琲\tこーひー\t1\t1\t3000\ttest\n"
        "kafei\tka1 fei1\tコーヒー\tこーひー\t1\t1\t3100\ttest\n",
        "key\tclass\tsurface\treading\tlid\trid\tcost\tsource\n", &error));
    Session scripts(engines, *words);
    scripts.Handle({.generation = ++generation, .command = Command::kSet, .text = "kafei"});
    const auto kana = scripts.Handle({.generation = ++generation, .command = Command::kOptions,
                                      .switches = kSwitchPinyinToKatakana, .targets = 2});
    Check(Place(kana, "コーヒー") >= 0 && Place(kana, "珈琲") < 0, "T04-002-only-katakana");
    const auto off = scripts.Handle({.generation = ++generation, .command = Command::kOptions,
                                     .switches = 0, .targets = 2});
    const auto full = scripts.Handle({.generation = off.generation, .command = Command::kRefine});
    Check(Place(off, "コーヒー") < 0 && Place(full, "コーヒー") < 0, "T04-002-no-stale-katakana");
    const auto kanji = scripts.Handle({.generation = ++generation, .command = Command::kOptions,
                                       .switches = kSwitchPinyinToJapanese, .targets = 2});
    Check(Place(kanji, "珈琲") >= 0 && Place(kanji, "コーヒー") < 0, "T04-002-only-kanji");
  }
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "book"});
  s = session.Handle({.generation = ++generation, .command = Command::kOptions, .level = 1,
                      .switches = kSwitchPinyinToJapanese | kSwitchEnglishToKatakana |
                                  kSwitchWholeSentence});
  Check(s.input == "book" && Place(s, "本") < 0 && Place(s, "ブック") > 0,
        "Q7-session-switch-english-to-kanji-off");
  s = session.Handle({.generation = ++generation, .command = Command::kOptions, .level = 1,
                      .switches = kSwitchPinyinToJapanese | kSwitchEnglishToKanji |
                                  kSwitchWholeSentence});
  Check(Place(s, "本") > 0 && Place(s, "ブック") < 0, "Q7-session-switch-english-to-katakana-off");
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
  s = session.Handle({.generation = ++generation, .command = Command::kOptions, .level = 1,
                      .switches = kSwitchEnglishToKanji | kSwitchEnglishToKatakana |
                                  kSwitchWholeSentence});
  Check(Place(s, "书") == 0 && Place(s, "書") < 0, "Q7-session-switch-pinyin-to-japanese-off");
  Check(!session.options().incognito, "Q7-session-incognito-off-by-default");
  const Snapshot plain = session.Handle({.generation = ++generation, .command = Command::kOptions});
  s = session.Handle({.generation = ++generation, .command = Command::kOptions,
                      .weight = {-100, 0, 0}});
  // A lower Chinese weight makes Chinese candidates cost more; the order of a language's own
  // candidates stays, and the original language still comes first below the aggressive level.
  Check(s.candidates[Place(s, "书")].cost ==
                plain.candidates[Place(plain, "书")].cost + 4000 &&
            s.candidates[Place(s, "書")].cost == plain.candidates[Place(plain, "書")].cost,
        "Q7-session-weights");
  s = session.Handle({.generation = ++generation, .command = Command::kOptions,
                      .switches = kSwitchAll});
  Check(session.options().incognito, "Q7-session-incognito");
  session.Handle({.generation = ++generation, .command = Command::kOptions});

  // Targets: Japanese mode asks for Japanese candidates only (contract version 3).
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "book"});
  s = session.Handle({.generation = ++generation, .command = Command::kOptions, .targets = 2});
  bool japanese_only = !s.candidates.empty();
  for (const Candidate& c : s.candidates) japanese_only = japanese_only && c.target == Lang::kJapanese;
  Check(Place(s, "本") >= 0 && japanese_only, "Q7B-session-targets-japanese-only");
  s = session.Handle({.generation = ++generation, .command = Command::kOptions});
  Check(Place(s, "book") == 0 && s.candidates[0].target == Lang::kEnglish, "Q7B-session-targets-default-all");
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});

  // T10 (PLAN.md §9.7, §9.11): Japanese context makes Japanese cheaper relative to Chinese while
  // keeping original language first, and sentence-end punctuation resets bias to zero.
  const Snapshot no_context = s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
  s = session.Handle({.generation = ++generation, .command = Command::kContext, .text = "これは本"});
  const int32_t base_gap = no_context.candidates[Place(no_context, "書")].cost -
                           no_context.candidates[Place(no_context, "书")].cost;
  const int32_t jp_gap = s.candidates[Place(s, "書")].cost - s.candidates[Place(s, "书")].cost;
  Check(s.input == "shu" && Place(s, "书") == 0 && jp_gap < base_gap &&
            !(s.candidates[Place(s, "書")].flags & kLearned),
        "T10-context-japanese");
  s = session.Handle({.generation = ++generation, .command = Command::kContext, .text = "前。"});
  Check(s.candidates[Place(s, "书")].cost == no_context.candidates[Place(no_context, "书")].cost &&
            s.candidates[Place(s, "書")].cost == no_context.candidates[Place(no_context, "書")].cost,
        "T10-context-negative-punctuation-says-nothing");
  // T10-C02: trailing space after English preserves English tendency ("We use "), and a short
  // uppercase acronym inside Chinese does not override Chinese preference.
  const Snapshot ai_base = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "ai"});
  session.Handle({.generation = ++generation, .command = Command::kContext, .text = "We use "});
  const Snapshot ai_en = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "ai"});
  Check(ai_en.candidates[Place(ai_en, "AI")].cost < ai_base.candidates[Place(ai_base, "AI")].cost &&
            Place(ai_en, "AI") <= Place(ai_base, "AI") && Place(ai_en, "爱") >= 0 && Place(ai_en, "愛") >= 0,
        "T10-C02-trailing-space-preserves-english");
  session.Handle({.generation = ++generation, .command = Command::kContext, .text = "我在用API "});
  const Snapshot ai_acr = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "ai"});
  Check(ai_acr.candidates[Place(ai_acr, "爱")].cost < ai_acr.candidates[Place(ai_acr, "AI")].cost,
        "T10-C02-acronym-does-not-lock-english");
  // T10-C05: identical Han text with different confirmed readings and all three strengths.
  {
    Session preference(engines, *lexicon);
    preference.Handle({.generation = ++generation, .command = Command::kSet, .text = "ai"});
    const auto gap = [&](uint8_t level, std::array<uint8_t, 3> evidence) {
      preference.Handle({.generation = ++generation, .command = Command::kOptions, .level = level});
      auto snap = preference.Handle({.generation = ++generation, .command = Command::kContext,
                                     .text = "日本", .evidence = evidence});
      return snap.candidates.at(Place(snap, "愛")).cost - snap.candidates.at(Place(snap, "爱")).cost;
    };
    const auto conservative = gap(0, {0, 75, 0});
    const auto balanced = gap(1, {0, 75, 0});
    const auto aggressive = gap(2, {0, 75, 0});
    Check(conservative > balanced && balanced > aggressive && gap(1, {75, 0, 0}) > balanced,
          "T10-C05-confirmed-language-and-level");
  }
  session.Handle({.generation = ++generation, .command = Command::kContext, .text = ""});
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});

  // T10 (PLAN.md §9.8, §9.9): what the person chose before comes first, even across languages;
  // a demoted reading sinks, a blocked one is not offered, forgetting restores the order.
  const auto learn = [&session](const char* letters, const char* text, int16_t adjust) {
    return session.Handle({.generation = ++generation, .command = Command::kLearn, .text = letters,
                           .chosen = text, .adjust = adjust});
  };
  s = learn("shu", "書", -6000);
  Check(s.input == "shu" && Place(s, "書") == 0 && (s.candidates[0].flags & kLearned) &&
            s.candidates[0].cost == no_context.candidates[Place(no_context, "書")].cost - 6000,
        "T10-learned-reading-first");
  // Negative: a field that must leave no trace gets no personalized order.
  s = session.Handle({.generation = ++generation, .command = Command::kOptions, .switches = kSwitchAll});
  Check(Place(s, "书") == 0 && !(s.candidates[Place(s, "書")].flags & kLearned), "T12-incognito-ignores-history");
  session.Handle({.generation = ++generation, .command = Command::kOptions});
  s = learn("shu", "書", 0);
  Check(Place(s, "书") == 0 && Place(s, "書") == Place(no_context, "書"), "T10-forgotten");
  s = learn("shu", "书", 3000);
  Check(Place(s, "书") > 0, "T10-demoted");
  s = learn("shu", "书", kBlocked);
  Check(Place(s, "书") < 0 && !s.candidates.empty(), "T10-blocked");
  s = learn("", "", 0);
  Check(Place(s, "书") == 0, "T10-cleared");
  // A piece's reading is learned too: coverage-normalized boost moves the sentence holding it
  // without allowing fragmented paths to farm unbounded bonus (PLAN.md §9.12 Q12-E, T10-Q08).
  const Snapshot before_piece = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "tushuguan book"});
  s = learn("book", "本", -2500);
  Check(s.candidates[Place(s, "図書館本")].cost == before_piece.candidates[Place(before_piece, "図書館本")].cost - 1250 &&
            s.candidates[Place(s, "图书馆book")].cost == before_piece.candidates[Place(before_piece, "图书馆book")].cost,
        "T10-learned-piece");
  learn("", "", 0);
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});

  // PLAN.md §5.5 + §9.12 Q12-D (T10-Q05): a long composition is answered in two stages. Stage 0
  // holds a bounded diverse set (up to 6 candidates across 2–3 Japanese & 2 Chinese paths) and
  // says more follows; kRefine answers for the same generation as stage 1.
  const Snapshot quick = session.Handle({.generation = ++generation, .command = Command::kSet,
                                         .text = "tushuguan book tushuguan"});
  Check(quick.stage == 0 && quick.more && !quick.candidates.empty() && quick.candidates.size() <= 6,
        "Q7E-stage-0-quick");
  const Snapshot full = session.Handle({.generation = generation, .command = Command::kRefine});
  Check(full.stage == 1 && !full.more && full.generation == quick.generation && full.input == quick.input &&
            full.candidates.size() >= quick.candidates.size() &&
            full.candidates[0].text == quick.candidates[0].text && Replaces(full.generation, full.stage, quick.generation, quick.stage),
        "Q7E-stage-1-refines-the-same-generation");
  // What is on screen can be chosen at either stage.
  s = session.Handle({.generation = ++generation, .command = Command::kSelect, .shown = full.generation, .shown_stage = full.stage, .index = 0});
  Check(s.commit == full.candidates[0].text && !s.more, "Q7E-select-after-refine");
  // Negative: a short composition is answered in full at once.
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "tushuguan book"});
  Check(!s.more && s.stage == 0 && s.candidates.size() > 3, "Q7E-short-input-one-stage");
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});

  // Feedback A9: the first answer lists librime's best few conversions and says more follows;
  // kRefine lists every one, in librime's order, and nothing the first answer held is lost.
  const Snapshot few = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
  Check(few.more && few.stage == 0 && Place(few, "与") == 0 && Place(few, "语") < 0,
        "A9-first-answer-is-cut-and-says-so");
  const Snapshot all = session.Handle({.generation = generation, .command = Command::kRefine});
  bool every = all.stage == 1 && !all.more;
  int before = 0;
  for (const char* text : {"与", "于", "鱼", "雨", "玉", "余", "语", "欲", "遇", "育", "预", "域"}) {
    const int at = Place(all, text);
    every = every && at >= before;
    before = at;
  }
  Check(every, "A9-refine-lists-every-chinese-conversion-in-order");
  for (const Candidate& candidate : few.candidates) {
    Check(Place(all, candidate.text) >= 0, "A9-refine-keeps-the-first-answer");
  }
  // Negative: a list that was not cut asks for nothing more.
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
  Check(!s.more, "A9-N-short-list-is-complete");

  // Feedback B6: with abbreviated pinyin allowed, two initials are a Chinese word; with the
  // switch off they are not read as pinyin.
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "tq"});
  Check(Place(s, "天气") >= 0, "B6-abbreviated-pinyin");
  session.Handle({.generation = ++generation, .command = Command::kOptions,
                  .switches = static_cast<uint8_t>(kSwitchAll & ~kSwitchIncognito & ~kSwitchAbbreviation)});
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "tq"});
  Check(Place(s, "天气") < 0, "B6-N-abbreviated-pinyin-off");

  // Feedback B4: a Japanese fuzzy rule adds the word it finds, marked fuzzy, after the kOptions
  // request that turns it on and never before.
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "igu"});
  Check(Place(s, "行く") < 0, "B4-N-fuzzy-off-by-default");
  session.Handle({.generation = ++generation, .command = Command::kOptions, .fuzzy = kFuzzyVoiced});
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "igu"});
  Check(Place(s, "行く") >= 0 && (s.candidates[Place(s, "行く")].flags & kFuzzy), "B4-fuzzy-voiced-word");
  // Negative: the exact reading keeps its place before the rule's reading of the same letters.
  s = session.Handle({.generation = ++generation, .command = Command::kSet, .text = "iku"});
  Check(Place(s, "行く") >= 0 && !(s.candidates[Place(s, "行く")].flags & kFuzzy), "B4-N-exact-word-not-fuzzy");
  session.Handle({.generation = ++generation, .command = Command::kOptions});
  session.Handle({.generation = ++generation, .command = Command::kOptions});
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});

  // T08 (PLAN.md §9.7, layer 1): `l` touched at the edge towards `k` also offers the reading
  // with `k`, marked as a correction; a touch on the middle of the key offers none.
  const auto typed = [&session](const char* word, int16_t last_x) {
    Send(&session, Command::kClear);
    Snapshot out;
    for (const char* c = word; *c; ++c) {
      out = session.Handle({.generation = ++generation, .command = Command::kKey,
                            .code_point = static_cast<uint32_t>(*c),
                            .x = static_cast<int16_t>(c[1] ? -1 : last_x), .y = static_cast<int16_t>(c[1] ? -1 : 225)});
    }
    return out;
  };
  s = typed("bool", 855);
  Check(s.input == "bool" && Place(s, "book") >= 0 && (s.candidates[Place(s, "book")].flags & kFuzzy),
        "T08-key-correction");
  s = typed("bool", 900);
  Check(Place(s, "book") < 0, "T08-key-correction-negative-touch-on-the-key");
  // Feedback A4: the outer quarter of the key counts (x 875 is a quarter key from the border
  // at 850), a touch nearer the middle than that does not.
  s = typed("bool", 872);
  Check(Place(s, "book") >= 0 && (s.candidates[Place(s, "book")].flags & kFuzzy), "A4-key-correction-outer-quarter");
  s = typed("bool", 880);
  Check(Place(s, "book") < 0, "A4-key-correction-negative-inner-half");
  s = typed("book", 745);  // `k` touched at its edge towards `j`: the word as typed stays first
  Check(Place(s, "book") == 0, "T08-key-correction-never-first");
  session.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
  s = Send(&session, Command::kBackspace);
  s = Key(&session, 'u');

  // Selection commits a candidate of the snapshot on screen and empties the composition.
  const uint64_t shown = s.generation;
  const uint16_t cross = static_cast<uint16_t>(Place(s, "書"));
  // Negative: an index the snapshot does not have, and a stale snapshot, commit nothing.
  Snapshot bad = session.Handle({.generation = ++generation, .command = Command::kSelect,
                                 .shown = shown, .index = 99});
  Check(bad.commit.empty() && bad.input == "shu", "Q7-session-select-bad-index");
  bad = session.Handle({.generation = ++generation, .command = Command::kSelect, .shown = shown,
                        .index = cross});
  Check(bad.commit.empty() && bad.input == "shu", "Q7-session-select-stale-snapshot-refused");
  s = session.Handle({.generation = ++generation, .command = Command::kSelect,
                      .shown = bad.generation, .index = cross});
  Check(s.commit == "書" && s.input.empty() && s.candidates.empty() &&
            session.composition().empty(),
        "Q7-session-select-commits");

  // Negative: a composition cannot grow past the limit.
  for (size_t i = 0; i < kMaxInput + 10; ++i) Key(&session, 'a');
  Check(session.composition().size() == kMaxInput, "Q7-session-length-limit");
  // T09 (PLAN.md §5.6, §9.5): local changes. `tushuguan book` reads as 图书馆 + book or
  // 図書館 + 本; the person changes one piece at a time.
  const auto set = [&session](const char* text) {
    return session.Handle({.generation = ++generation, .command = Command::kSet, .text = text});
  };
  const auto alternatives = [&session](uint16_t begin, uint16_t end) {
    return session.Handle({.generation = ++generation, .command = Command::kAlternatives,
                           .begin = begin, .end = end});
  };
  const auto lock = [&session](const Snapshot& shown, int index) {
    return session.Handle({.generation = ++generation, .command = Command::kLock,
                           .shown = shown.generation, .index = static_cast<uint16_t>(index)});
  };
  const auto all_hold = [](const Snapshot& snapshot, const std::string& text, uint16_t begin) {
    if (snapshot.candidates.empty()) return false;
    for (const Candidate& c : snapshot.candidates) {
      bool found = false;
      for (const Piece& piece : c.pieces) {
        found = found || (piece.locked && piece.text == text && piece.begin == begin);
      }
      if (!found || c.text.find(text) == std::string::npos) return false;
    }
    return true;
  };
  // T09-R01: looking at another piece must not invalidate the still-visible whole selection.
  const Snapshot shown_sentence = set("tushuguan book");
  alternatives(10, 14);
  const Snapshot returned = session.Handle({.generation = ++generation, .command = Command::kSelect,
      .shown = shown_sentence.generation, .index = 0});
  Check(!shown_sentence.candidates.empty() && returned.commit == shown_sentence.candidates[0].text,
        "T09-whole-after-inspecting-span");
  set("tushuguan book");
  const Snapshot only_span = alternatives(10, 14);
  const Snapshot wrong = session.Handle({.generation = ++generation, .command = Command::kSelect,
      .shown = only_span.generation, .index = 0});
  Check(wrong.commit.empty() && wrong.input == "tushuguan book", "T09-span-is-not-whole");
  const Snapshot free_run = set("tushuguan book");
  Check(Place(free_run, "图书馆book") >= 0 && Place(free_run, "図書館本") >= 0, "T09-free");
  Snapshot span = alternatives(10, 14);
  Check(span.focus_begin == 10 && span.focus_end == 14 && span.input == "tushuguan book" &&
            Place(span, "book") >= 0 && Place(span, "本") >= 0 && Place(span, "ブック") >= 0 &&
            span.candidates[0].pieces[0].begin == 10,
        "T09-alternatives-of-a-span");
  s = lock(span, Place(span, "本"));
  Check(s.focus_end == 0 && all_hold(s, "本", 10) && Place(s, "图书馆本") >= 0 &&
            Place(s, "図書館本") >= 0 && Place(s, "图书馆book") < 0,
        "T09-lock-and-convert-around");
  // The other piece changes; the locked one is not rewritten.
  span = alternatives(0, 9);
  Check(Place(span, "图书馆") >= 0 && Place(span, "図書館") >= 0, "T09-alternatives-of-another-span");
  s = lock(span, Place(span, "図書館"));
  Check(all_hold(s, "本", 10) && all_hold(s, "図書館", 0) && s.candidates[0].text == "図書館本",
        "T09-confirmed-piece-not-rewritten");
  // Typing on keeps the locks.
  s = Key(&session, ' ');
  s = Key(&session, 'a');
  s = Key(&session, 'i');
  Check(all_hold(s, "本", 10) && all_hold(s, "図書館", 0), "T09-locks-stay-while-typing");
  // Deleting into a lock drops it, and only it.
  for (int i = 0; i < 4; ++i) s = Send(&session, Command::kBackspace);
  Check(s.input == "tushuguan boo", "T09-backspace-into-a-lock");
  s = Key(&session, 'k');
  Check(s.input == "tushuguan book" && all_hold(s, "図書館", 0) && !all_hold(s, "本", 10),
        "T09-backspace-into-a-lock-drops-it");
  // Restore: the raw input converts as if nothing had been chosen.
  set("tushuguan book");
  span = alternatives(10, 14);
  lock(span, Place(span, "本"));
  s = Send(&session, Command::kRestore);
  Check(s.candidates.size() == free_run.candidates.size() &&
            s.candidates[0].text == free_run.candidates[0].text && !all_hold(s, "本", 10),
        "T09-restore-raw-input");
  // Keep the English as typed.
  span = alternatives(10, 14);
  s = lock(span, kAsTyped);
  Check(all_hold(s, "book", 10) && Place(s, "図書館本") < 0, "T09-keep-as-typed");
  // Negative: a span that cuts a lock, a stale answer and a lock without a span change nothing.
  Snapshot cut = alternatives(8, 12);
  Check(cut.focus_end == 0 && all_hold(cut, "book", 10), "T09-span-cutting-a-lock-refused");
  span = alternatives(0, 9);
  Send(&session, Command::kContext);
  s = lock(span, 0);
  Check(!all_hold(s, span.candidates[0].text, 0), "T09-stale-lock-refused");
  s = lock(s, 0);
  Check(!all_hold(s, s.candidates[0].text, 0) && all_hold(s, "book", 10), "T09-lock-needs-a-span");
  // Partial commit: the first piece goes to the field, the rest stays composed with its lock.
  const int chinese = Place(s, "图书馆book");
  Check(chinese >= 0, "T09-sentence-before-partial-commit");
  alternatives(0, 9);
  Snapshot partial = session.Handle({.generation = ++generation, .command = Command::kCommitPrefix,
                                     .shown = s.generation, .index = static_cast<uint16_t>(chinese),
                                     .end = 9});
  Check(partial.commit == "图书馆" && partial.input == "book" && all_hold(partial, "book", 0),
        "T09-partial-commit");
  // Undo brings the composition and its locks back, once.
  s = Send(&session, Command::kUndo);
  Check(s.commit.empty() && s.input == "tushuguan book" && all_hold(s, "book", 10), "T09-undo");
  s = Send(&session, Command::kUndo);
  Check(s.input == "tushuguan book", "T09-undo-only-once");
  // Negative: a boundary inside a piece commits nothing.
  partial = session.Handle({.generation = ++generation, .command = Command::kCommitPrefix,
                            .shown = s.generation, .index = 0, .end = 5});
  Check(partial.commit.empty() && partial.input == "tushuguan book", "T09-partial-commit-needs-a-boundary");
  // Undo after a whole commit; a key typed after the commit ends it.
  s = session.Handle({.generation = ++generation, .command = Command::kSelect,
                      .shown = partial.generation, .index = 0});
  Check(!s.commit.empty() && s.input.empty(), "T09-select-with-a-lock");
  s = Send(&session, Command::kUndo);
  Check(s.input == "tushuguan book" && all_hold(s, "book", 10), "T09-undo-a-whole-commit");
  s = session.Handle({.generation = ++generation, .command = Command::kSelect,
                      .shown = s.generation, .index = 0});
  Key(&session, 'a');
  s = Send(&session, Command::kUndo);
  Check(s.input == "a", "T09-a-key-ends-undo");
  Send(&session, Command::kClear);

  // Prefix candidate select commits the prefix and drops only the consumed bytes, leaving the
  // rest composed; undo takes the prefix commit back, while selecting a kSentence clears all.
  s = set("nihao");
  const int p_ni = Place(s, "你");
  Check(p_ni > 0 && !(s.candidates[p_ni].flags & kSentence), "Q7-session-prefix-offered");
  s = session.Handle({.generation = ++generation, .command = Command::kSelect,
                      .shown = s.generation, .index = static_cast<uint16_t>(p_ni)});
  Check(s.commit == "你" && s.input == "hao" && session.composition() == "hao",
        "Q7-session-prefix-select-keeps-remainder");
  s = Send(&session, Command::kUndo);
  Check(s.input == "nihao" && Place(s, "你好") >= 0, "Q7-session-prefix-undo");
  const int whole_nihao = Place(s, "你好");
  s = session.Handle({.generation = ++generation, .command = Command::kSelect,
                      .shown = s.generation, .index = static_cast<uint16_t>(whole_nihao)});
  Check(s.commit == "你好" && s.input.empty() && session.composition().empty(),
        "Q7-session-whole-select-clears");

  s = set("tushuguan book");
  const int p_lib = Place(s, "图书馆");
  Check(p_lib >= 0 && !(s.candidates[p_lib].flags & kSentence), "Q7-session-mixed-prefix-offered");
  s = session.Handle({.generation = ++generation, .command = Command::kSelect,
                      .shown = s.generation, .index = static_cast<uint16_t>(p_lib)});
  Check(s.commit == "图书馆" && s.input == "book" && session.composition() == "book",
        "Q7-session-mixed-prefix-skips-delimiter");
  Send(&session, Command::kClear);

  // T09-R01: identical surfaces with different commit ranges must remain independently selectable.
  {
    class SameText final : public test::FakeEngines {
     public:
      /// Produces one shared prefix/whole spelling and a duplicate whole action.
      std::vector<ChineseWord> Chinese(std::string_view syllables, size_t limit) override {
        if (syllables == "ni'hao") return {{"你", false}, {"你", false}};
        return test::FakeEngines::Chinese(syllables, limit);
      }
    } same;
    Session ranges(same, *lexicon);
    for (bool whole : {false, true}) {
      auto first = ranges.Handle({.generation = ++generation, .command = Command::kSet, .text = "ni hao"});
      int index = -1;
      int count = 0;
      for (size_t i = 0; i < first.candidates.size(); ++i) {
        const auto& word = first.candidates[i];
        if (word.text != "你") continue;
        ++count;
        if (static_cast<bool>(word.flags & kSentence) == whole) index = static_cast<int>(i);
      }
      Check(count == 2 && index >= 0, "T09-R01-both-ranges");
      if (first.more) ranges.Handle({.generation = first.generation, .command = Command::kRefine});
      const auto chosen = ranges.Handle({.generation = ++generation, .command = Command::kSelect,
          .shown = first.generation, .index = static_cast<uint16_t>(index)});
      Check(chosen.commit == "你" && chosen.input == (whole ? "" : "hao"), "T09-R01-exact-range");
      Check(Send(&ranges, Command::kUndo).input == "ni hao", "T09-R01-undo-range");
    }
  }

  // Contract v10: kLockText locks an explicit surface and reading on a span, reconverts around it,
  // survives commitPrefix and undo, is cleared by restore, and rejects invalid/partial spans.
  s = set("tushuguan book");
  s = session.Handle({.generation = ++generation, .command = Command::kLockText,
                      .text = "トショカン", .reading = "としょかん", .target = 1,
                      .begin = 0, .end = 9});
  Check(all_hold(s, "トショカン", 0) && Place(s, "トショカン本") >= 0, "V10-lock-text-japanese-kana");
  const int lock_idx = Place(s, "トショカン本");
  Snapshot prefix = session.Handle({.generation = ++generation, .command = Command::kCommitPrefix,
                                    .shown = s.generation, .index = static_cast<uint16_t>(lock_idx),
                                    .end = 9});
  Check(prefix.commit == "トショカン" && prefix.input == "book", "V10-lock-text-commit-prefix");
  s = Send(&session, Command::kUndo);
  Check(s.input == "tushuguan book" && all_hold(s, "トショカン", 0), "V10-lock-text-undo");
  // Negative: cutting an existing lock, pointing at delimiter, or out-of-bounds does nothing.
  s = session.Handle({.generation = ++generation, .command = Command::kLockText,
                      .text = "bad", .reading = "", .target = 2, .begin = 4, .end = 14});
  Check(all_hold(s, "トショカン", 0) && !all_hold(s, "bad", 4), "V10-lock-text-cutting-lock-refused");
  s = session.Handle({.generation = ++generation, .command = Command::kLockText,
                      .text = "bad", .reading = "", .target = 2, .begin = 9, .end = 14});
  Check(all_hold(s, "トショカン", 0) && !all_hold(s, "bad", 9), "V10-lock-text-delimiter-refused");
  // Restore clears the explicit text lock.
  s = Send(&session, Command::kRestore);
  Check(!all_hold(s, "トショカン", 0) && Place(s, "図書館本") >= 0, "V10-lock-text-restore");
  Send(&session, Command::kClear);

  // T12-C01: enabling incognito clears prior context (without needing an explicit empty kContext),
  // ignores context while incognito, and does not reuse the old context after exiting incognito.
  {
    Session with_ctx(engines, *lexicon);
    Session clean(engines, *lexicon);
    with_ctx.Handle({.generation = ++generation, .command = Command::kContext, .text = "これは本", .evidence = {0, 80, 0}});
    Send(&with_ctx, Command::kClear);
    with_ctx.Handle({.generation = ++generation, .command = Command::kOptions, .switches = kSwitchAll});
    const Snapshot a = with_ctx.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    clean.Handle({.generation = ++generation, .command = Command::kOptions, .switches = kSwitchAll});
    const Snapshot b = clean.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    Check(a.candidates == b.candidates, "T12-C01-incognito-ignores-prior-context");
    // Context sent while incognito is discarded too.
    with_ctx.Handle({.generation = ++generation, .command = Command::kContext, .text = "これは本", .evidence = {0, 80, 0}});
    const Snapshot during = with_ctx.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    Check(during.candidates == b.candidates, "T12-C01-incognito-drops-incoming-context");
    with_ctx.Handle({.generation = ++generation, .command = Command::kOptions});
    const Snapshot after = with_ctx.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    Check(after.candidates == no_context.candidates, "T12-C01-exit-incognito-no-stale-context");
  }

  // T12-C03: kClear and switching to incognito drop the pending native undo state.
  {
    Session isolated(engines, *lexicon);
    const Snapshot shown_shu = isolated.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    const Snapshot committed = isolated.Handle({.generation = ++generation, .command = Command::kSelect,
                                                .shown = shown_shu.generation, .index = 0});
    Check(!committed.commit.empty(), "T12-C03-setup-commit");
    Send(&isolated, Command::kClear);
    const Snapshot after_clear = Send(&isolated, Command::kUndo);
    Check(after_clear.input.empty() && isolated.composition().empty(), "T12-C03-clear-drops-undo");
    const Snapshot again = isolated.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    isolated.Handle({.generation = ++generation, .command = Command::kSelect, .shown = again.generation, .index = 0});
    isolated.Handle({.generation = ++generation, .command = Command::kOptions, .switches = kSwitchAll});
    const Snapshot after_incog = Send(&isolated, Command::kUndo);
    Check(after_incog.input.empty() && isolated.composition().empty(), "T12-C03-incognito-drops-undo");
  }

  // T09-C01: stage-aware kSelect preserves Stage 0 candidate identity after kRefine changes slot 0.
  {
    Session staged(engines, *lexicon);
    staged.Handle({.generation = ++generation, .command = Command::kLearn, .text = "yu", .chosen = "语", .adjust = -20000});
    const Snapshot s0 = staged.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
    const Snapshot s1 = staged.Handle({.generation = s0.generation, .command = Command::kRefine});
    Check(s0.stage == 0 && s1.stage == 1 && s0.candidates[0].text == "与" && s1.candidates[0].text == "语",
          "T09-C01-setup-refine-reorders-top1");
    // Tapping index 0 of Stage 0 commits "与", not Stage 1's "语".
    const Snapshot pick0 = staged.Handle({.generation = ++generation, .command = Command::kSelect,
                                          .shown = s0.generation, .shown_stage = 0, .index = 0});
    Check(pick0.commit == "与", "T09-C01-select-stage0-after-refine");
    // Invalid stage commits nothing and keeps the composition intact.
    const Snapshot s0b = staged.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
    const Snapshot bad_stage = staged.Handle({.generation = ++generation, .command = Command::kSelect,
                                              .shown = s0b.generation, .shown_stage = 1, .index = 0});
    Check(bad_stage.commit.empty() && bad_stage.input == "yu", "T09-C01-missing-stage-refused");
  }

  // T09-P01: a pinned/strongly learned single-syllable prefix (`ni` -> 你) stays first on `ni`,
  // never overtakes the whole sentence `你好` on `nihao`, and can still be explicitly selected.
  {
    Session pinned(engines, *lexicon);
    for (const int16_t adjust : {static_cast<int16_t>(-9000), static_cast<int16_t>(-20000)}) {
      pinned.Handle({.generation = ++generation, .command = Command::kLearn,
                     .text = "ni", .chosen = "你", .adjust = adjust});
      const Snapshot exact = pinned.Handle({.generation = ++generation, .command = Command::kSet, .text = "ni"});
      Check(!exact.candidates.empty() && exact.candidates[0].text == "你" &&
                (exact.candidates[0].flags & kSentence),
            "T09-P01-pinned-exact-first");
      const Snapshot longer = pinned.Handle({.generation = ++generation, .command = Command::kSet, .text = "nihao"});
      Check(!longer.candidates.empty() && longer.candidates[0].text == "你好" &&
                (longer.candidates[0].flags & kSentence),
            "T09-P01-prefix-does-not-overtake-whole");
      const int prefix_at = Place(longer, "你");
      Check(prefix_at > 0 && !(longer.candidates[prefix_at].flags & kSentence),
            "T09-P01-prefix-still-offered");
      const Snapshot picked = pinned.Handle({.generation = ++generation, .command = Command::kSelect,
                                             .shown = longer.generation, .shown_stage = longer.stage,
                                             .index = static_cast<uint16_t>(prefix_at)});
      Check(picked.commit == "你" && picked.input == "hao", "T09-P01-explicit-prefix-keeps-remainder");
    }
  }

  // T09-P02: kCommitPrefix preserves inter-piece spaces and trailing space for English multi-word
  // candidates (both spaced and concatenated) so staged commits equal a single commit, and undo restores all.
  {
    Session eng(engines, *lexicon);
    const Snapshot spaced = eng.Handle({.generation = ++generation, .command = Command::kSet, .text = "the book note"});
    const int eng_idx = Place(spaced, "the book note");
    Check(eng_idx >= 0, "T09-P02-setup-spaced");
    const Snapshot part = eng.Handle({.generation = ++generation, .command = Command::kCommitPrefix,
                                      .shown = spaced.generation, .shown_stage = spaced.stage,
                                      .index = static_cast<uint16_t>(eng_idx), .end = 8});
    Check(part.commit == "the book " && part.input == "note", "T09-P02-spaced-prefix-keeps-spaces");
    const Snapshot undone = Send(&eng, Command::kUndo);
    Check(undone.input == "the book note", "T09-P02-undo-restores");
    const Snapshot joined = eng.Handle({.generation = ++generation, .command = Command::kSet, .text = "thebooknote"});
    const int j_idx = Place(joined, "the book note");
    if (j_idx >= 0) {
      const Snapshot j_part = eng.Handle({.generation = ++generation, .command = Command::kCommitPrefix,
                                          .shown = joined.generation, .shown_stage = joined.stage,
                                          .index = static_cast<uint16_t>(j_idx), .end = 7});
      Check(j_part.commit == "the book " && j_part.input == "note", "T09-P02-joined-prefix-keeps-spaces");
    }
  }

  // T08-P01: when the original spelling has no exact candidate, it stays at index 0 ahead of a
  // key correction; blocks/boosts on corrections are checked under the original spelling, not the
  // neighbour spelling.
  {
    Session corr(engines, *lexicon);
    const auto edge = [&corr](const char* word, int16_t last_x) {
      Send(&corr, Command::kClear);
      Snapshot out;
      for (const char* c = word; *c; ++c) {
        out = corr.Handle({.generation = ++generation, .command = Command::kKey,
                           .code_point = static_cast<uint32_t>(*c),
                           .x = static_cast<int16_t>(c[1] ? -1 : last_x), .y = static_cast<int16_t>(c[1] ? -1 : 225)});
      }
      return out;
    };
    const Snapshot raw_first = edge("bool", 855);
    Check(!raw_first.candidates.empty() && raw_first.candidates[0].text == "bool" &&
              Place(raw_first, "book") == 1 && (raw_first.candidates[1].flags & kFuzzy),
          "T08-P01-raw-spelling-stays-first");
    // Blocking the neighbour spelling `book` does not suppress the correction for `bool`.
    corr.Handle({.generation = ++generation, .command = Command::kLearn,
                 .text = "book", .chosen = "book", .adjust = kBlocked});
    Check(Place(edge("bool", 855), "book") == 1, "T08-P01-neighbour-block-does-not-leak");
    // Blocking `bool -> book` hides the correction under the original spelling.
    corr.Handle({.generation = ++generation, .command = Command::kLearn,
                 .text = "bool", .chosen = "book", .adjust = kBlocked});
    Check(Place(edge("bool", 855), "book") < 0, "T08-P01-original-block-hides-correction");
  }

  // T15-L01: kLearnBatch loads 0 / 200 / 2000 entries in one call with zero engine calls when the
  // composition is empty, and at most one conversion pass when a composition is open.
  {
    Counting counted;
    const auto lex = test::FakeLexicon();
    Session perf(counted, *lex);
    for (const int n : {0, 200, 2000}) {
      std::vector<LearnItem> items;
      items.reserve(static_cast<size_t>(n));
      for (int i = 0; i < n; ++i) {
        std::string key = "aaaa";
        int v = i;
        for (int k = 0; k < 4; ++k) {
          key[static_cast<size_t>(k)] = static_cast<char>('a' + (v % 26));
          v /= 26;
        }
        items.push_back(LearnItem{.input = std::move(key), .chosen = "詞", .adjust = -1500});
      }
      const int zh_before = counted.chinese_calls;
      const int en_before = counted.english;
      const auto t0 = std::chrono::steady_clock::now();
      const Snapshot batch_snap = perf.Handle({.generation = ++generation, .command = Command::kLearnBatch,
                                               .clear_first = true, .learn_items = std::move(items)});
      const auto us = std::chrono::duration_cast<std::chrono::microseconds>(
          std::chrono::steady_clock::now() - t0).count();
      Check(batch_snap.input.empty() && counted.chinese_calls == zh_before && counted.english == en_before,
            "T15-L01-empty-composition-zero-engine-calls");
      // Measure a single lookup/conversion pass latency on host.
      const auto k0 = std::chrono::steady_clock::now();
      perf.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
      const auto key_us = std::chrono::duration_cast<std::chrono::microseconds>(
          std::chrono::steady_clock::now() - k0).count();
      std::printf("T15-L01 bench n=%d batch_us=%lld key_us=%lld\n", n,
                  static_cast<long long>(us), static_cast<long long>(key_us));
      Send(&perf, Command::kClear);
    }
    // Delta update with raw_pattern isolation (`xi'an` vs `xian`).
    perf.Handle({.generation = ++generation, .command = Command::kLearnBatch, .clear_first = true,
                 .learn_items = {{.input = "shu", .chosen = "書", .adjust = -9000,
                                  .flags = kLearnRawPattern, .raw_pattern = "sh'u"}}});
    const Snapshot plain_shu = perf.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    Check(!(plain_shu.candidates[Place(plain_shu, "書")].flags & kLearned), "T15-L01-raw-pattern-isolated");
    // Deleting via adjust=0 in delta batch removes the entry.
    perf.Handle({.generation = ++generation, .command = Command::kLearnBatch, .clear_first = false,
                 .learn_items = {{.input = "shu", .chosen = "書", .adjust = 0}}});
  }

  // T10-L02: recallable whole-word entry outside Stage-0 cutoff (`yu` -> 语, rank 7 in FakeEngines)
  // enters Top 3 in both Stage 0 and Stage 1, jumps to #1 when pinned, disappears when blocked,
  // and does not recall on mismatched spelling or disabled cross-language direction.
  {
    Session rec(engines, *lexicon);
    const Snapshot base0 = rec.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
    Check(Place(base0, "语") < 0, "T10-L02-baseline-absent-from-stage0");
    rec.Handle({.generation = ++generation, .command = Command::kLearnBatch, .clear_first = true,
                .learn_items = {{.input = "yu", .chosen = "语", .adjust = -9000,
                                 .flags = kLearnRecallable, .target = 0, .typed = 0, .origin = 0}}});
    const Snapshot r0 = rec.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
    const Snapshot r1 = rec.Handle({.generation = r0.generation, .command = Command::kRefine});
    const int p0 = Place(r0, "语");
    const int p1 = Place(r1, "语");
    Check(p0 >= 0 && p0 < 3 && p1 >= 0 && p1 < 3, "T10-L02-recalled-top3-both-stages");
    // Pinned -> #1 in both Stage 0 and Stage 1.
    rec.Handle({.generation = ++generation, .command = Command::kLearnBatch, .clear_first = true,
                .learn_items = {{.input = "yu", .chosen = "语", .adjust = -20000,
                                 .flags = kLearnRecallable | kLearnPinned, .target = 0, .typed = 0, .origin = 0}}});
    const Snapshot pin0 = rec.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
    const Snapshot pin1 = rec.Handle({.generation = pin0.generation, .command = Command::kRefine});
    Check(Place(pin0, "语") == 0 && Place(pin1, "语") == 0, "T10-L02-pinned-first-both-stages");
    // Blocked -> absent from both Stage 0 and Stage 1.
    rec.Handle({.generation = ++generation, .command = Command::kLearnBatch, .clear_first = true,
                .learn_items = {{.input = "yu", .chosen = "语", .adjust = kBlocked}}});
    const Snapshot blk0 = rec.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
    const Snapshot blk1 = rec.Handle({.generation = blk0.generation, .command = Command::kRefine});
    Check(Place(blk0, "语") < 0 && Place(blk1, "语") < 0, "T10-L02-blocked-hidden-both-stages");
    // Cross-language switch gate: pinyin_to_japanese off suppresses recall of kPinyinJa entry.
    rec.Handle({.generation = ++generation, .command = Command::kLearnBatch, .clear_first = true,
                .learn_items = {{.input = "yu", .chosen = "魚介", .adjust = -9000,
                                 .flags = kLearnRecallable, .target = 1, .typed = 0,
                                 .origin = static_cast<int8_t>(Origin::kPinyinJa), .reading = "ぎょかい"}}});
    rec.Handle({.generation = ++generation, .command = Command::kOptions,
                .switches = static_cast<uint8_t>((kSwitchAll & ~kSwitchIncognito) & ~kSwitchPinyinToJapanese)});
    const Snapshot gated = rec.Handle({.generation = ++generation, .command = Command::kSet, .text = "yu"});
    Check(Place(gated, "魚介") < 0, "T10-L02-respects-cross-switch");
    // T04-002 tests the same gate for a learned katakana word absent from the static lexicon.
    rec.Handle({.generation = ++generation, .command = Command::kLearnBatch,
                .learn_items = {{.input = "yu", .chosen = "フィッシュ", .adjust = -9000,
                                 .flags = kLearnRecallable, .target = 1, .typed = 0,
                                 .origin = static_cast<int8_t>(Origin::kPinyinJa), .reading = "ふぃっしゅ"}}});
    const auto kana = rec.Handle({.generation = ++generation, .command = Command::kOptions,
                                   .switches = kSwitchPinyinToKatakana});
    const auto kanji = rec.Handle({.generation = ++generation, .command = Command::kOptions,
                                    .switches = kSwitchPinyinToJapanese});
    Check(Place(kana, "フィッシュ") >= 0 && Place(kana, "魚介") < 0 &&
              Place(kanji, "フィッシュ") < 0 && Place(kanji, "魚介") >= 0,
          "T04-002-learned-script-switches");
    // Similar spelling does not recall `yu`.
    rec.Handle({.generation = ++generation, .command = Command::kOptions});
    const Snapshot other = rec.Handle({.generation = ++generation, .command = Command::kSet, .text = "shu"});
    Check(Place(other, "魚介") < 0, "T10-L02-no-similar-spelling-recall");
  }

  // Q12-E (T10-Q08): Session cross-sentence fragment recall via kLearnBatch respects T09-P01
  // (prefix never overtakes whole sentence) and disappears in incognito (T12-C01).
  {
    Session frag(engines, *lexicon);
    frag.Handle({.generation = ++generation, .command = Command::kLearnBatch, .clear_first = true,
                 .learn_items = {
                     {.input = "book", .chosen = "本", .adjust = -6000,
                      .flags = kLearnRecallable, .target = 1, .typed = 2,
                      .origin = static_cast<int8_t>(Origin::kEnJa), .reading = "ほん"},
                     {.input = "ni", .chosen = "你", .adjust = -20000,
                      .flags = kLearnRecallable | kLearnPinned, .target = 0, .typed = 0,
                      .origin = static_cast<int8_t>(Origin::kRime)},
                 }});
    const Snapshot s_mix = frag.Handle({.generation = ++generation, .command = Command::kSet, .text = "tushuguan book"});
    Check(Place(s_mix, "図書館本") >= 0 && Place(s_mix, "図書館本") < 3 &&
              (s_mix.candidates[Place(s_mix, "図書館本")].flags & kLearned) != 0,
          "T10-Q08-session-piece-learned-top3");
    const Snapshot s_p01 = frag.Handle({.generation = ++generation, .command = Command::kSet, .text = "nihao"});
    Check(!s_p01.candidates.empty() && s_p01.candidates[0].text == "你好" &&
              (s_p01.candidates[0].flags & kSentence) != 0,
          "T10-Q08-preserves-T09-P01-whole-first");
    frag.Handle({.generation = ++generation, .command = Command::kOptions, .switches = kSwitchAll});
    const Snapshot s_inc = frag.Handle({.generation = ++generation, .command = Command::kSet, .text = "tushuguan book"});
    Check(Place(s_inc, "図書館本") >= 0 &&
              !(s_inc.candidates[Place(s_inc, "図書館本")].flags & kLearned),
          "T10-Q08-incognito-zero-personal-boost");
  }

  // Q12-F (T15-Q01): incremental Lattice prefix cache produces bit-for-bit identical Stage-0 and
  // Stage-1 snapshots to fresh kSet across 30+ letter typing, backspaces, retyping, and fuzzy mode;
  // skips prefix proposers on kKey/kRefine; cooperative atomic cancel aborts kRefine mid-loop
  // without corrupting Stage-0 state.
  {
    // 1. Incremental key-by-key + backspace + retype matches fresh kSet bit-for-bit.
    Session inc(engines, *lexicon);
    const std::string long_seq = "tushuguan book tushuguan book tushu";
    for (const char c : long_seq) Key(&inc, c);
    for (int i = 0; i < 6; ++i) Send(&inc, Command::kBackspace);
    for (const char c : std::string(" book")) Key(&inc, c);
    const Snapshot inc_s0 = Key(&inc, 's');
    const Snapshot inc_s1 = inc.Handle({.generation = inc_s0.generation, .command = Command::kRefine});

    Session fresh(engines, *lexicon);
    const Snapshot fresh_s0 = fresh.Handle({.generation = ++generation, .command = Command::kSet,
                                            .text = inc.composition()});
    const Snapshot fresh_s1 =
        fresh.Handle({.generation = fresh_s0.generation, .command = Command::kRefine});
    Check(inc_s0.candidates == fresh_s0.candidates && inc_s1.candidates == fresh_s1.candidates &&
              !inc_s1.candidates.empty(),
          "T15-Q01-incremental-matches-fresh");

    // Also verify with Japanese fuzzy enabled.
    inc.Handle({.generation = ++generation, .command = Command::kClear});
    inc.Handle({.generation = ++generation, .command = Command::kOptions, .fuzzy = kFuzzyVoiced});
    for (const char c : std::string("tushuguan igu")) Key(&inc, c);
    const Snapshot fz_inc = Send(&inc, Command::kBackspace);
    const Snapshot fz_inc2 = Key(&inc, 'u');
    fresh.Handle({.generation = ++generation, .command = Command::kClear});
    fresh.Handle({.generation = ++generation, .command = Command::kOptions, .fuzzy = kFuzzyVoiced});
    const Snapshot fz_fresh = fresh.Handle({.generation = ++generation, .command = Command::kSet,
                                            .text = fz_inc2.input});
    (void)fz_inc;
    Check(fz_inc2.candidates == fz_fresh.candidates, "T15-Q01-incremental-fuzzy-matches-fresh");

    // 2. Prefix proposer savings on kKey and zero proposer calls on Stage-1 kRefine.
    class ProposerCounter : public test::FakeEngines {
     public:
      void Spellings(std::string_view letters, std::vector<Spelling>* out) override {
        ++spellings_calls;
        test::FakeEngines::Spellings(letters, out);
      }
      std::vector<EnglishForm> English(std::string_view word) override {
        ++english_calls;
        return test::FakeEngines::English(word);
      }
      int spellings_calls = 0;
      int english_calls = 0;
    };
    ProposerCounter pc;
    Session counted_sess(pc, *lexicon);
    int sp_before_last = 0;
    for (const char c : std::string("tushuguanbooktushug")) {
      sp_before_last = pc.spellings_calls;
      Key(&counted_sess, c);
    }
    const int sp_last = pc.spellings_calls - sp_before_last;
    Check(sp_last > 0 && sp_last <= 9, "T15-Q01-incremental-skips-prefix-spellings");
    const Snapshot stage0 = Key(&counted_sess, 'u');
    Check(stage0.more, "T15-Q01-setup-staged-long-input");
    const int sp_before_refine = pc.spellings_calls;
    const int en_before_refine = pc.english_calls;
    const Snapshot stage1 =
        counted_sess.Handle({.generation = stage0.generation, .command = Command::kRefine});
    Check(stage1.stage == 1 && !stage1.more &&
              pc.spellings_calls == sp_before_refine && pc.english_calls == en_before_refine,
          "T15-Q01-refine-reuses-stage0-lattice");

    // 3. Cooperative mid-loop kRefine cancellation aborts early without corrupting Stage 0.
    class CancellingEngines : public test::FakeEngines {
     public:
      std::atomic<uint64_t> epoch{0};
      bool trigger_on_japanese = false;
      std::optional<std::vector<JapaneseSegment>> Japanese(
          const std::vector<JapaneseSpan>& spans, bool incognito) override {
        if (trigger_on_japanese) {
          epoch.fetch_add(1, std::memory_order_relaxed);
          trigger_on_japanese = false;
        }
        return test::FakeEngines::Japanese(spans, incognito);
      }
    };
    CancellingEngines ce;
    Session csess(ce, *lexicon);
    const Snapshot cs0 = csess.Handle({.generation = ++generation, .command = Command::kSet,
                                       .text = "tushuguan book tushuguan"});
    Check(cs0.stage == 0 && cs0.more && !cs0.candidates.empty(), "T15-Q01-cancel-setup");
    // Pre-triggered cancel aborts immediately with zero engine calls.
    const int ja_pre = ce.japanese_calls;
    ce.epoch.store(1, std::memory_order_relaxed);
    const Snapshot pre_cancelled = csess.Handle(
        {.generation = cs0.generation, .command = Command::kRefine}, nullptr,
        CancelToken{&ce.epoch, 0});
    Check(pre_cancelled.stage == 1 && pre_cancelled.more && pre_cancelled.candidates.empty() &&
              ce.japanese_calls == ja_pre,
          "T15-Q01-pre-cancelled-refine-zero-calls");
    // Mid-loop cancel fires on the first Stage-1 uncached Mozc path and stops before remaining paths.
    const uint64_t threshold = ce.epoch.load(std::memory_order_relaxed);
    ce.trigger_on_japanese = true;
    const int ja_before_mid = ce.japanese_calls;
    const Snapshot cancelled = csess.Handle(
        {.generation = cs0.generation, .command = Command::kRefine}, nullptr,
        CancelToken{&ce.epoch, threshold});
    const int ja_during_cancel = ce.japanese_calls - ja_before_mid;
    Check(cancelled.stage == 1 && cancelled.more && cancelled.candidates.empty() &&
              ja_during_cancel == 1,
          "T15-Q01-cancellable-refine-aborts-mid-loop");
    // Session Stage-0 state remains completely intact after mid-loop cancel.
    const Snapshot uncancelled =
        csess.Handle({.generation = cs0.generation, .command = Command::kRefine});
    Check(uncancelled.stage == 1 && !uncancelled.more && !uncancelled.candidates.empty() &&
              uncancelled.candidates[0].text == cs0.candidates[0].text,
          "T15-Q01-session-intact-after-cancelled-refine");

    // 4. Host microbenchmark: 2000 learned items + 34-letter rapid typing + 6 backspaces.
    std::vector<LearnItem> learned_2k;
    learned_2k.reserve(2000);
    for (int i = 0; i < 2000; ++i) {
      std::string key = "aaaa";
      int v = i;
      for (int k = 0; k < 4; ++k) {
        key[static_cast<size_t>(k)] = static_cast<char>('a' + (v % 26));
        v /= 26;
      }
      learned_2k.push_back({.input = std::move(key), .chosen = "詞", .adjust = -1500});
    }
    Session bench(engines, *lexicon);
    bench.Handle({.generation = ++generation, .command = Command::kLearnBatch,
                  .clear_first = true, .learn_items = std::move(learned_2k)});
    const std::string rapid = "tushuguan book tushuguan book book";
    long long key_total_us = 0, key_max_us = 0;
    Snapshot last_rapid;
    for (const char c : rapid) {
      const auto t0 = std::chrono::steady_clock::now();
      last_rapid = Key(&bench, c);
      const auto dt = std::chrono::duration_cast<std::chrono::microseconds>(
                          std::chrono::steady_clock::now() - t0)
                          .count();
      key_total_us += dt;
      if (dt > key_max_us) key_max_us = dt;
    }
    const auto r0 = std::chrono::steady_clock::now();
    bench.Handle({.generation = last_rapid.generation, .command = Command::kRefine});
    const auto refine_us = std::chrono::duration_cast<std::chrono::microseconds>(
                               std::chrono::steady_clock::now() - r0)
                               .count();
    long long bs_total_us = 0;
    for (int i = 0; i < 6; ++i) {
      const auto b0 = std::chrono::steady_clock::now();
      Send(&bench, Command::kBackspace);
      bs_total_us += std::chrono::duration_cast<std::chrono::microseconds>(
                         std::chrono::steady_clock::now() - b0)
                         .count();
    }
    std::printf("T15-Q01 host-fake bench (2000 learned, len=%zu): key_mean_us=%lld key_max_us=%lld refine_us=%lld bs_mean_us=%lld\n",
                rapid.size(), key_total_us / static_cast<long long>(rapid.size()), key_max_us,
                refine_us, bs_total_us / 6);
  }

  return kotomo::mixed::test::Result();
}
