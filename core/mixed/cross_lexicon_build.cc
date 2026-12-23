#include "cross_lexicon_build.h"

#include <algorithm>
#include <charconv>
#include <cstdint>
#include <unordered_map>
#include <vector>

#include "cross_lexicon.h"

namespace kotomo::mixed {
namespace {

/// Base columns: key, syllables or class, surface, reading, lid, rid, cost, source.
/// KOLX v2 generator tables append two metadata columns: base_cost and `pos:common:deriv:flags`.
constexpr size_t kMinColumns = 8;
constexpr size_t kMaxColumns = 10;

/// Holds one parsed line.
struct Row {
  std::string_view key, surface, reading;
  uint16_t cost = 0;
  uint16_t base_cost = 0;
  uint8_t syllables = 0;
  CrossClass kind = CrossClass::kPinyin;
  CrossPos pos = CrossPos::kCommonNoun;
  uint8_t common_tier = 1;
  uint8_t deriv_tier = 0;
  uint8_t flags = 0;
};

/// Orders rows by key, then cost; the surface and reading break ties so the output is stable.
bool Less(const Row& a, const Row& b) {
  if (a.key != b.key) return a.key < b.key;
  if (a.cost != b.cost) return a.cost < b.cost;
  if (a.surface != b.surface) return a.surface < b.surface;
  return a.reading < b.reading;
}

/// Parses an unsigned integer in `[0, max_val]`.
bool ParseUInt(std::string_view s, uint32_t max_val, uint32_t* out) {
  if (s.empty()) return false;
  uint32_t value = 0;
  const char* end = s.data() + s.size();
  const auto res = std::from_chars(s.data(), end, value);
  if (res.ec != std::errc() || res.ptr != end || value > max_val) return false;
  *out = value;
  return true;
}

/// Parses `pos:common:deriv:flags` metadata string emitted by `CrossLexicon.java` (KOLX v2).
bool ParseMeta(std::string_view meta, Row* row) {
  std::string_view parts[4];
  size_t at = 0;
  for (size_t i = 0; i < 4; ++i) {
    const size_t colon = i < 3 ? meta.find(':', at) : meta.size();
    if (colon == std::string_view::npos) return false;
    parts[i] = meta.substr(at, colon - at);
    at = colon + 1;
  }
  uint32_t pos = 0, common = 0, deriv = 0, flags = 0;
  if (!ParseUInt(parts[0], static_cast<uint32_t>(CrossPos::kDependent), &pos) ||
      !ParseUInt(parts[1], 3, &common) || !ParseUInt(parts[2], 3, &deriv) ||
      !ParseUInt(parts[3], 15, &flags)) {
    return false;
  }
  row->pos = static_cast<CrossPos>(pos);
  row->common_tier = static_cast<uint8_t>(common);
  row->deriv_tier = static_cast<uint8_t>(deriv);
  row->flags = static_cast<uint8_t>(flags);
  return true;
}

/// Parses one table. Returns: false with `error` set for the first bad line.
bool Parse(std::string_view text, bool english, std::vector<Row>* rows, std::string* error) {
  size_t line_start = text.find('\n');  // the header line is skipped
  size_t number = 1;
  if (line_start == std::string_view::npos) {
    *error = "no header line";
    return false;
  }
  ++line_start;
  while (line_start < text.size()) {
    size_t line_end = text.find('\n', line_start);
    if (line_end == std::string_view::npos) line_end = text.size();
    std::string_view line = text.substr(line_start, line_end - line_start);
    if (!line.empty() && line.back() == '\r') line.remove_suffix(1);
    line_start = line_end + 1;
    ++number;
    if (line.empty()) continue;
    const auto fail = [&](const char* why) {
      *error = std::string(english ? "en-ja" : "pinyin-ja") + " line " + std::to_string(number) +
               ": " + why;
      return false;
    };
    std::string_view field[kMaxColumns];
    size_t count = 0;
    size_t at = 0;
    while (at <= line.size() && count < kMaxColumns) {
      const size_t tab = line.find('\t', at);
      if (tab == std::string_view::npos) {
        field[count++] = line.substr(at);
        at = line.size() + 1;
        break;
      }
      field[count++] = line.substr(at, tab - at);
      at = tab + 1;
    }
    if (count < kMinColumns) return fail("fewer than eight columns");
    if (count != kMinColumns && count != kMaxColumns) return fail("bad column count");
    Row row{.key = field[0], .surface = field[2], .reading = field[3]};
    if (row.key.empty() || row.surface.empty() || row.reading.empty()) return fail("empty field");
    if (row.key.size() > 255 || row.surface.size() > 255 || row.reading.size() > 255) {
      return fail("a string over 255 bytes");
    }
    uint32_t cost = 0;
    if (!ParseUInt(field[6], 65535, &cost)) return fail("cost outside 0-65535");
    row.cost = static_cast<uint16_t>(cost);
    if (!english) {
      row.syllables = static_cast<uint8_t>(
          std::min<size_t>(255, 1 + std::count(field[1].begin(), field[1].end(), ' ')));
    } else if (field[1] == "semantic") {
      row.kind = CrossClass::kSemantic;
    } else if (field[1] == "gairaigo") {
      row.kind = CrossClass::kLoanword;
    } else if (field[1] == "translit") {
      row.kind = CrossClass::kTransliteration;
    } else {
      return fail("unknown class");
    }
    if (count == kMaxColumns) {
      uint32_t base_cost = 0;
      if (!ParseUInt(field[8], 65535, &base_cost)) return fail("base_cost outside 0-65535");
      row.base_cost = static_cast<uint16_t>(base_cost);
      if (!ParseMeta(field[9], &row)) return fail("bad metadata column");
    } else {
      // Legacy 8-column tables (synthetic unit tests): default to in-sentence Mozc common noun
      // for non-transliteration entries so existing tests remain concise.
      row.base_cost = row.cost;
      row.pos = CrossPos::kCommonNoun;
      row.common_tier = 1;
      row.deriv_tier = row.kind == CrossClass::kTransliteration ? 3 : 0;
      const bool in_sent =
          row.kind != CrossClass::kTransliteration &&
          (english ? row.key.size() >= 4 : row.syllables >= 2);
      row.flags = static_cast<uint8_t>((in_sent ? kCrossInSentence : 0) | kCrossInMozc);
    }
    rows->push_back(row);
  }
  std::sort(rows->begin(), rows->end(), Less);
  return true;
}

/// Appends a little-endian integer of `bytes` bytes.
void Put(std::string* out, uint32_t value, int bytes) {
  for (int i = 0; i < bytes; ++i) out->push_back(static_cast<char>((value >> (8 * i)) & 0xff));
}

/// Holds the string pool: every distinct string once, length byte first.
class Pool {
 public:
  uint32_t Offset(std::string_view text) {
    const auto [found, added] = offsets_.try_emplace(text, static_cast<uint32_t>(bytes_.size()));
    if (added) {
      bytes_.push_back(static_cast<char>(text.size()));
      bytes_.append(text);
    }
    return found->second;
  }
  const std::string& bytes() const { return bytes_; }

 private:
  std::unordered_map<std::string_view, uint32_t> offsets_;  // views into the tables' text
  std::string bytes_;
};

}  // namespace

std::optional<std::string> CompileLexicon(std::string_view pinyin_ja, std::string_view en_ja,
                                          std::string* error) {
  std::vector<Row> tables[2];
  if (!Parse(pinyin_ja, false, &tables[0], error) || !Parse(en_ja, true, &tables[1], error)) {
    return std::nullopt;
  }
  Pool pool;
  std::string keys, records;
  uint32_t key_counts[2] = {0, 0}, entries = 0, longest = 0;
  for (int t = 0; t < 2; ++t) {
    std::string_view previous;
    for (const Row& row : tables[t]) {
      if (row.key != previous) {
        Put(&keys, pool.Offset(row.key), 4);
        Put(&keys, entries, 4);
        ++key_counts[t];
        longest = std::max<uint32_t>(longest, static_cast<uint32_t>(row.key.size()));
        previous = row.key;
      }
      Put(&records, pool.Offset(row.surface), 4);
      Put(&records, pool.Offset(row.reading), 4);
      Put(&records, row.cost, 2);
      Put(&records, row.base_cost, 2);
      Put(&records, row.syllables, 1);
      Put(&records, static_cast<uint8_t>(row.kind), 1);
      Put(&records,
          static_cast<uint8_t>((row.common_tier << 4) | static_cast<uint8_t>(row.pos)), 1);
      Put(&records, static_cast<uint8_t>((row.flags << 4) | row.deriv_tier), 1);
      ++entries;
    }
    Put(&keys, 0, 4);  // the sentinel: where the last key's entries end
    Put(&keys, entries, 4);
  }
  std::string out = "KOLX";
  Put(&out, kLexiconVersion, 4);
  Put(&out, key_counts[0], 4);
  Put(&out, key_counts[1], 4);
  Put(&out, entries, 4);
  Put(&out, static_cast<uint32_t>(pool.bytes().size()), 4);
  Put(&out, longest, 4);
  Put(&out, 0, 4);
  out += keys;
  out += records;
  out += pool.bytes();
  return out;
}

}  // namespace kotomo::mixed
