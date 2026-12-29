// Host test of the request encoding (the engine ↔ app contract's input,
// doc/en-us/engine-contract.md): round trip of every command and refusal of damaged buffers.

#include <vector>

#include "check.h"
#include "fuzzy_kana.h"
#include "request.h"
#include "snapshot.h"

using namespace kotomo::mixed;
using kotomo::mixed::test::Check;

int main() {
  std::vector<Request> samples(16);
  samples[0] = {.generation = 1, .command = Command::kSet, .text = "ni hao"};
  samples[1] = {.generation = 2, .command = Command::kKey, .code_point = 'n', .x = 650, .y = 375};
  samples[2] = {.generation = 3, .command = Command::kBackspace};
  samples[3] = {.generation = 4, .command = Command::kClear};
  samples[4] = {.generation = 5, .command = Command::kOptions, .level = 2,
                .switches = kSwitchPinyinToKatakana | kSwitchEnglishToKanji | kSwitchIncognito |
                            kSwitchAbbreviation, .targets = 2, .weight = {-100, 0, 100},
                .fuzzy = kFuzzyVoiced | kFuzzyCu};
  samples[5] = {.generation = 6, .command = Command::kContext, .text = "前文", .evidence = {1, 100, 0}};
  samples[6] = {.generation = 1ull << 40, .command = Command::kSelect, .shown = 9, .shown_stage = 1, .index = 3};
  samples[7] = {.generation = 8, .command = Command::kAlternatives, .begin = 3, .end = 9};
  samples[8] = {.generation = 9, .command = Command::kLock, .shown = 8, .index = kAsTyped};
  samples[9] = {.generation = 10, .command = Command::kRestore};
  samples[10] = {.generation = 11, .command = Command::kCommitPrefix, .shown = 10, .shown_stage = 1, .index = 2, .end = 9};
  samples[11] = {.generation = 12, .command = Command::kUndo};
  samples[12] = {.generation = 13, .command = Command::kLearn, .text = "shu", .chosen = "書", .adjust = -1500};
  samples[13] = {.generation = 14, .command = Command::kRefine};
  samples[14] = {.generation = 15, .command = Command::kLockText, .text = "イケブクロ",
                 .reading = "いけぶくろ", .target = 1, .begin = 0, .end = 6};
  samples[15] = {.generation = 16, .command = Command::kLearnBatch, .clear_first = true,
                 .learn_items = {
                     {.input = "yu", .chosen = "语", .adjust = -20000,
                      .flags = kLearnRecallable | kLearnPinned, .target = 0, .typed = 0, .origin = 0},
                     {.input = "xian", .chosen = "西安", .adjust = -3000,
                      .flags = kLearnRawPattern, .raw_pattern = "xi'an"},
                 }};
  bool round_trip = true, truncated_refused = true, trailing_refused = true;
  for (const Request& sample : samples) {
    const std::string bytes = Encode(sample);
    const auto back = DecodeRequest(bytes);
    round_trip = round_trip && back && *back == sample;
    for (size_t n = 0; n < bytes.size(); ++n) {
      if (DecodeRequest(std::string_view(bytes).substr(0, n))) truncated_refused = false;
    }
    if (DecodeRequest(bytes + "x")) trailing_refused = false;
  }
  Check(round_trip, "Q7-request-roundtrip");
  samples[5].evidence[2] = 101;
  Check(!DecodeRequest(Encode(samples[5])), "T10-context-score-limit");
  // Negative: every truncation and a trailing byte are refused, never half-read.
  Check(truncated_refused, "Q7-request-truncated-refused");
  Check(trailing_refused, "Q7-request-trailing-refused");

  // Negative: another version, another magic, an unknown command, level, target bit or weight.
  const std::string options = Encode(samples[4]);
  const size_t body = 2 + 2 + 8 + 1;  // magic, version, generation, command
  const auto damaged = [&options](size_t at, char value) {
    std::string bytes = options;
    bytes[at] = value;
    return bytes;
  };
  Check(!DecodeRequest(damaged(2, static_cast<char>(kContractVersion + 1))),
        "Q7-request-version-refused");
  Check(!DecodeRequest(damaged(0, 'X')), "Q7-request-magic-refused");
  Check(!DecodeRequest(damaged(body - 1, 16)), "Q7-request-unknown-command-refused");
  Check(!DecodeRequest(Encode(Request{.generation = 16, .command = Command::kLockText, .text = "", .target = 1, .begin = 0, .end = 2})),
        "Q10-lock-text-empty-refused");
  Check(!DecodeRequest(Encode(Request{.generation = 17, .command = Command::kLockText, .text = "x", .target = 3, .begin = 0, .end = 2})),
        "Q10-lock-text-bad-target-refused");
  Check(!DecodeRequest(Encode(Request{.generation = 18, .command = Command::kLockText, .text = "x", .target = 1, .begin = 3, .end = 3})),
        "Q10-lock-text-empty-span-refused");
  Check(!DecodeRequest(damaged(body, 3)), "Q7-request-level-refused");
  Check(DecodeRequest(damaged(body + 1, kSwitchPinyinCorrection)).has_value(), "T08-R01-recovery-switch");
  const auto katakana = DecodeRequest(damaged(body + 1, static_cast<char>(128)));
  Check(katakana && katakana->switches == kSwitchPinyinToKatakana, "T04-002-katakana-only");
  Check(!DecodeRequest(damaged(2, 14)), "T04-002-older-contract-refused");
  Check(!DecodeRequest(damaged(2, 13)), "T08-R01-older-recovery-contract-refused");
  Check(!DecodeRequest(damaged(body + 2, 8)), "Q7B-request-target-bit-refused");
  Check(!DecodeRequest(damaged(body + 3, 101)) && !DecodeRequest(damaged(body + 5, -101)),
        "Q7-request-weight-refused");
  Check(DecodeRequest(damaged(body + 3, 100)).has_value(), "Q7-request-weight-limit-accepted");
  // Feedback B4: a Japanese fuzzy rule this version does not know is refused.
  Request rules = samples[4];
  rules.fuzzy = kFuzzyAll + 1;
  Check(!DecodeRequest(Encode(rules)), "B4-N-request-fuzzy-bit-refused");
  return kotomo::mixed::test::Result();
}
