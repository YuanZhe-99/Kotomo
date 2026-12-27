#include "request.h"

#include "fuzzy_kana.h"
#include "input.h"
#include "snapshot.h"
#include "wire.h"

namespace kotomo::mixed {

std::string Encode(const Request& request) {
  std::string out = "KR";
  Writer w(&out);
  w.Int(kContractVersion);
  w.Int(request.generation);
  w.Int(static_cast<uint8_t>(request.command));
  switch (request.command) {
    case Command::kSet:
      w.Str(request.text);
      break;
    case Command::kContext:
      w.Str(request.text);
      for (uint8_t score : request.evidence) w.Int(score);
      break;
    case Command::kKey:
      w.Int(request.code_point);
      w.Int(request.x);
      w.Int(request.y);
      break;
    case Command::kOptions:
      w.Int(request.level);
      w.Int(request.switches);
      w.Int(request.targets);
      for (const int8_t weight : request.weight) w.Int(weight);
      w.Int(request.fuzzy);
      break;
    case Command::kSelect:
      w.Int(request.shown);
      w.Int(request.shown_stage);
      w.Int(request.index);
      break;
    case Command::kLock:
      w.Int(request.shown);
      w.Int(request.index);
      break;
    case Command::kLearn:
      w.Str(request.text);
      w.Str(request.chosen);
      w.Int(request.adjust);
      break;
    case Command::kLearnBatch:
      w.Int(static_cast<uint8_t>(request.clear_first ? 1 : 0));
      w.Int(static_cast<uint16_t>(request.learn_items.size()));
      for (const LearnItem& item : request.learn_items) {
        w.Str(item.input);
        w.Str(item.chosen);
        w.Int(item.adjust);
        w.Int(item.flags);
        w.Int(item.target);
        w.Int(item.typed);
        w.Int(item.origin);
        w.Str(item.raw_pattern);
        w.Str(item.reading);
      }
      break;
    case Command::kAlternatives:
      w.Int(request.begin);
      w.Int(request.end);
      break;
    case Command::kCommitPrefix:
      w.Int(request.shown);
      w.Int(request.shown_stage);
      w.Int(request.index);
      w.Int(request.end);
      break;
    case Command::kLockText:
      w.Int(request.begin);
      w.Int(request.end);
      w.Str(request.text);
      w.Str(request.reading);
      w.Int(request.target);
      break;
    case Command::kBackspace:
    case Command::kClear:
    case Command::kRestore:
    case Command::kUndo:
    case Command::kRefine:
      break;
  }
  return out;
}

std::optional<Request> DecodeRequest(std::string_view bytes) {
  if (bytes.substr(0, 2) != "KR") return std::nullopt;
  Reader r(bytes.substr(2));
  uint16_t version = 0;
  uint8_t command = 0;
  Request request;
  if (!r.Int(&version) || version != kContractVersion || !r.Int(&request.generation) ||
      !r.Int(&command) || command > static_cast<uint8_t>(Command::kLearnBatch)) {
    return std::nullopt;
  }
  request.command = static_cast<Command>(command);
  bool ok = true;
  switch (request.command) {
    case Command::kSet:
      ok = r.Str(&request.text);
      break;
    case Command::kContext:
      ok = r.Str(&request.text);
      for (uint8_t& score : request.evidence) ok = ok && r.Int(&score) && score <= 100;
      break;
    case Command::kKey:
      ok = r.Int(&request.code_point) && r.Int(&request.x) && r.Int(&request.y);
      break;
    case Command::kOptions:
      ok = r.Int(&request.level) && request.level <= 2 && r.Int(&request.switches) &&
           (request.switches & ~kSwitchAll) == 0 && r.Int(&request.targets) &&
           (request.targets & ~kTargetAll) == 0;
      for (int8_t& weight : request.weight) {
        ok = ok && r.Int(&weight) && weight >= -100 && weight <= 100;
      }
      ok = ok && r.Int(&request.fuzzy) && (request.fuzzy & ~kFuzzyAll) == 0;
      break;
    case Command::kSelect:
      ok = r.Int(&request.shown) && r.Int(&request.shown_stage) && r.Int(&request.index);
      break;
    case Command::kLock:
      ok = r.Int(&request.shown) && r.Int(&request.index);
      break;
    case Command::kLearn:
      ok = r.Str(&request.text) && r.Str(&request.chosen) && r.Int(&request.adjust);
      break;
    case Command::kLearnBatch: {
      uint8_t clear = 0;
      uint16_t count = 0;
      ok = r.Int(&clear) && clear <= 1 && r.Int(&count) && count <= kMaxLearnBatch;
      request.clear_first = clear == 1;
      if (ok) {
        request.learn_items.reserve(count);
        for (uint16_t i = 0; i < count && ok; ++i) {
          LearnItem item;
          ok = r.Str(&item.input) && !item.input.empty() && item.input.size() <= kMaxInput &&
               r.Str(&item.chosen) && !item.chosen.empty() && item.chosen.size() <= kMaxInput * 4 &&
               r.Int(&item.adjust) && r.Int(&item.flags) && (item.flags & ~kLearnFlagsAll) == 0 &&
               r.Int(&item.target) && item.target >= -1 && item.target <= 2 &&
               r.Int(&item.typed) && item.typed >= -1 && item.typed <= 2 &&
               r.Int(&item.origin) && item.origin >= -1 && item.origin <= 5 &&
               r.Str(&item.raw_pattern) && item.raw_pattern.size() <= kMaxInput &&
               r.Str(&item.reading) && item.reading.size() <= kMaxInput * 4;
          if (ok) request.learn_items.push_back(std::move(item));
        }
      }
      break;
    }
    case Command::kAlternatives:
      ok = r.Int(&request.begin) && r.Int(&request.end) && request.begin < request.end;
      break;
    case Command::kCommitPrefix:
      ok = r.Int(&request.shown) && r.Int(&request.shown_stage) && r.Int(&request.index) &&
           r.Int(&request.end);
      break;
    case Command::kLockText:
      ok = r.Int(&request.begin) && r.Int(&request.end) && request.begin < request.end &&
           r.Str(&request.text) && !request.text.empty() &&
           request.text.size() <= kMaxInput * 4 &&
           r.Str(&request.reading) && request.reading.size() <= kMaxInput * 4 &&
           r.Int(&request.target) && request.target <= 2;
      break;
    case Command::kBackspace:
    case Command::kClear:
    case Command::kRestore:
    case Command::kUndo:
    case Command::kRefine:
      break;
  }
  if (!ok || !r.Done()) return std::nullopt;
  return request;
}

}  // namespace kotomo::mixed
