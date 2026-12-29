// Runs the conversion corpus (tests/conversion/corpus.tsv, PLAN.md §13.2, §13.3, §9.12 T10-Q01)
// through the mixed-input coordinator's Session on the host, feeding context (preserving trailing
// spaces), recording Stage 0/Stage 1 ranks, internal candidate-pool recall, cross-language noise,
// and five-category mechanistic failure attribution (`lattice_missing_edge`, `beam_pruned`,
// `finish_truncated`, `ranked_too_low`, `display_reranked`, plus `negative_too_high`).
//
// Usage: kotomo_mixed_corpus <repository root> [--baseline <file>] [--update] [--corpus <file>]
//                            [--out-prefix <name>] [--summary-only]
//                            [--verify-split <calibration.tsv> <holdout.tsv> <holdout.sha256>]
//        kotomo_mixed_corpus <repository root> --convert <composition>
//        kotomo_mixed_corpus <repository root> --refine <composition>
//        kotomo_mixed_corpus <repository root> --bench-stages
// Writes: build/conversion/<prefix>-results.tsv (omitted with --summary-only),
//         <prefix>-metrics.tsv, and <prefix>-report.txt.
// Exit status: 0 when all checks pass (or --update); 1 on a regression, failing new Mixed line,
//   missing baseline, missing baseline row, zero executed lines, or split/freeze violation;
//   2 on usage/engine error.

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <functional>
#include <map>
#include <optional>
#include <set>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

#include "collocations.h"
#include "coordinator.h"
#include "fuzzy_kana.h"
#include "host_engines.h"
#include "session.h"

namespace fs = std::filesystem;
using namespace kotomo::mixed;

namespace {

constexpr size_t kShown = 5;

struct Line {
  std::string id, mode, context, input, notes;
  std::vector<std::string> wanted;
  bool negative = false;
  int rank = 1;
};

struct Outcome {
  bool pass = false;
  int position = 0;         // 1-based place in final snapshot; 0 when absent
  int stage0_position = 0;  // 1-based place in Stage 0 snapshot; 0 when absent
  int pool_position = 0;    // 1-based place in full pre-truncation pool; 0 when absent
  bool staged = false;
  bool top1_changed = false;
  bool top1_cross = false;
  bool expected_cross = false;
  FailureCause cause = FailureCause::kNone;
  std::string shown;
  std::string gap;
};

struct BaselineRow {
  std::string status;
  int position = 0;
};

struct Metrics {
  int count = 0, top1 = 0, top3 = 0, top5 = 0, pool_hit = 0, s0_hit = 0, s0_top3 = 0;
  int miss = 0, low = 0, staged = 0, flip = 0;
  int non_cross = 0, cross_noise = 0;
  int causes[7] = {};  // indexed by FailureCause
  double mrr_sum = 0.0;

  void Add(const Outcome& o, bool negative) {
    if (!o.pass) ++causes[static_cast<int>(o.cause)];
    if (negative) return;
    ++count;
    if (o.pool_position != 0) ++pool_hit;
    if (o.position == 0) {
      ++miss;
    } else {
      if (o.position == 1) ++top1;
      if (o.position <= 3) ++top3;
      if (o.position <= 5) ++top5;
      mrr_sum += 1.0 / o.position;
      if (!o.pass) ++low;
    }
    if (o.stage0_position != 0) {
      ++s0_hit;
      if (o.stage0_position <= 3) ++s0_top3;
    }
    if (o.staged) ++staged;
    if (o.top1_changed) ++flip;
    if (!o.expected_cross) {
      ++non_cross;
      if (o.top1_cross) ++cross_noise;
    }
  }

  std::string Format(const char* label) const {
    auto pct = [](int a, int b) { return b == 0 ? 0.0 : 100.0 * a / b; };
    char buf[512];
    std::snprintf(buf, sizeof buf,
                  "  %-14s n=%3d top1=%3d (%.1f%%) top3=%3d (%.1f%%) top5=%3d (%.1f%%) "
                  "pool=%3d (%.1f%%) s0_hit=%3d s0_top3=%3d MRR=%.4f staged=%d flip=%d (%.1f%%) "
                  "xnoise=%d/%d (%.1f%%) miss=%d low=%d\n",
                  label, count, top1, pct(top1, count), top3, pct(top3, count), top5,
                  pct(top5, count), pool_hit, pct(pool_hit, count), s0_hit, s0_top3,
                  count == 0 ? 0.0 : mrr_sum / count, staged, flip, pct(flip, staged),
                  cross_noise, non_cross, pct(cross_noise, non_cross), miss, low);
    return buf;
  }

  std::string FormatAttribution() const {
    char buf[512];
    std::snprintf(buf, sizeof buf,
                  "  attribution: lattice_missing_edge=%d beam_pruned=%d finish_truncated=%d "
                  "ranked_too_low=%d display_reranked=%d negative_too_high=%d\n",
                  causes[static_cast<int>(FailureCause::kLatticeMissingEdge)],
                  causes[static_cast<int>(FailureCause::kBeamPruned)],
                  causes[static_cast<int>(FailureCause::kFinishTruncated)],
                  causes[static_cast<int>(FailureCause::kRankedTooLow)],
                  causes[static_cast<int>(FailureCause::kDisplayReranked)],
                  causes[static_cast<int>(FailureCause::kNegativeTooHigh)]);
    return buf;
  }
};

/// Minimal self-contained SHA-256 (FIPS 180-4) for verifying `tests/conversion/holdout.sha256`.
std::string Sha256Hex(std::string_view data) {
  static constexpr uint32_t k[64] = {
      0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
      0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
      0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
      0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
      0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
      0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
      0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
      0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2};
  uint32_t h[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
                   0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
  const auto rotr = [](uint32_t x, unsigned n) { return (x >> n) | (x << (32 - n)); };
  std::vector<uint8_t> buf(data.begin(), data.end());
  const uint64_t bit_len = static_cast<uint64_t>(buf.size()) * 8;
  buf.push_back(0x80);
  while ((buf.size() % 64) != 56) buf.push_back(0);
  for (int i = 7; i >= 0; --i) buf.push_back(static_cast<uint8_t>((bit_len >> (i * 8)) & 0xff));
  for (size_t off = 0; off < buf.size(); off += 64) {
    uint32_t w[64];
    for (int i = 0; i < 16; ++i) {
      w[i] = (uint32_t(buf[off + i * 4]) << 24) | (uint32_t(buf[off + i * 4 + 1]) << 16) |
             (uint32_t(buf[off + i * 4 + 2]) << 8) | uint32_t(buf[off + i * 4 + 3]);
    }
    for (int i = 16; i < 64; ++i) {
      const uint32_t s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3);
      const uint32_t s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10);
      w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }
    uint32_t a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7];
    for (int i = 0; i < 64; ++i) {
      const uint32_t s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
      const uint32_t ch = (e & f) ^ ((~e) & g);
      const uint32_t t1 = hh + s1 + ch + k[i] + w[i];
      const uint32_t s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
      const uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
      const uint32_t t2 = s0 + maj;
      hh = g; g = f; f = e; e = d + t1;
      d = c; c = b; b = a; a = t1 + t2;
    }
    h[0] += a; h[1] += b; h[2] += c; h[3] += d;
    h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
  }
  char hex[65];
  for (int i = 0; i < 8; ++i) std::snprintf(hex + i * 8, 9, "%08x", h[i]);
  return std::string(hex, 64);
}

bool HoldsEmoji(const std::string& text) {
  for (size_t i = 0; i + 2 < text.size(); ++i) {
    const auto a = static_cast<unsigned char>(text[i]), b = static_cast<unsigned char>(text[i + 1]);
    if ((a == 0xf0 && b == 0x9f) || (a == 0xe2 && b >= 0x98 && b <= 0x9e)) return true;
  }
  return false;
}

/// Splits `text` on `separator`, preserving trailing empty fields and whitespace inside fields.
std::vector<std::string> Split(const std::string& text, char separator) {
  std::vector<std::string> out;
  size_t start = 0;
  while (true) {
    const size_t pos = text.find(separator, start);
    if (pos == std::string::npos) {
      out.push_back(text.substr(start));
      return out;
    }
    out.push_back(text.substr(start, pos - start));
    start = pos + 1;
  }
}

std::string NormalizeInput(std::string_view input) {
  std::string out;
  out.reserve(input.size());
  for (const char c : input) {
    if (c >= 'A' && c <= 'Z') out.push_back(static_cast<char>(c - 'A' + 'a'));
    else if (c >= 'a' && c <= 'z') out.push_back(c);
  }
  return out;
}

std::string ExtractTag(std::string_view notes, std::string_view key) {
  const std::string needle = std::string(key) + "=";
  const size_t pos = notes.find(needle);
  if (pos == std::string_view::npos) return {};
  const size_t start = pos + needle.size();
  size_t end = notes.find_first_of("; \t", start);
  if (end == std::string_view::npos) end = notes.size();
  return std::string(notes.substr(start, end - start));
}

bool ReadCorpus(const fs::path& file, std::vector<Line>* lines) {
  std::ifstream in(file, std::ios::binary);
  if (!in) return false;
  for (std::string row; std::getline(in, row);) {
    if (!row.empty() && row.back() == '\r') row.pop_back();
    if (row.empty() || row[0] == '#') continue;
    const std::vector<std::string> f = Split(row, '\t');
    if (f.size() < 7) return false;
    if (f[0] == "id") continue;
    Line line{.id = f[0], .mode = f[1], .context = f[2], .input = f[3], .notes = f[6], .wanted = {}};
    for (std::string want : Split(f[4], '|')) {
      if (!want.empty() && want[0] == '!') {
        line.negative = true;
        want.erase(0, 1);
      }
      line.wanted.push_back(want);
    }
    line.rank = std::atoi(f[5].c_str());
    if (line.wanted.empty() || line.rank < 0) return false;
    lines->push_back(std::move(line));
  }
  return true;
}

/// Verifies physical isolation (zero ID, normalized-input, stem=, or pattern= leakage) between
/// calibration and holdout corpora and checks the frozen SHA-256 of `holdout_file` (T10-Q01).
bool VerifySplitAndFreeze(const fs::path& corpus_file, const fs::path& cal_file,
                          const fs::path& holdout_file, const fs::path& freeze_file,
                          std::vector<std::string>* errors) {
  std::vector<Line> base, cal, hold;
  if (!ReadCorpus(corpus_file, &base)) errors->push_back("cannot read " + corpus_file.string());
  if (!ReadCorpus(cal_file, &cal)) errors->push_back("cannot read " + cal_file.string());
  if (!ReadCorpus(holdout_file, &hold)) errors->push_back("cannot read " + holdout_file.string());
  if (!errors->empty()) return false;

  // Verify holdout SHA-256 freeze lock (normalizing CRLF -> LF for Windows checkout parity).
  std::ifstream hf(holdout_file, std::ios::binary);
  std::ifstream ff(freeze_file, std::ios::binary);
  if (!hf || !ff) {
    errors->push_back("missing holdout or freeze file: " + freeze_file.string());
  } else {
    std::string raw((std::istreambuf_iterator<char>(hf)), std::istreambuf_iterator<char>());
    std::string norm;
    norm.reserve(raw.size());
    for (const char c : raw) {
      if (c != '\r') norm.push_back(c);
    }
    const std::string got = Sha256Hex(norm);
    std::string want_line;
    std::getline(ff, want_line);
    const std::string want = want_line.substr(0, want_line.find_first_of(" \t\r\n"));
    if (got != want) {
      errors->push_back("holdout SHA-256 mismatch: got " + got + ", frozen " + want);
    }
  }

  std::set<std::string> seen_ids;
  for (const auto* set_ptr : {&base, &cal, &hold}) {
    for (const Line& l : *set_ptr) {
      if (!seen_ids.insert(l.id).second) errors->push_back("duplicate id across sets: " + l.id);
    }
  }
  std::set<std::string> cal_inputs, cal_stems, cal_patterns;
  for (const Line& l : cal) {
    cal_inputs.insert(NormalizeInput(l.input));
    const std::string stem = ExtractTag(l.notes, "stem");
    const std::string pat = ExtractTag(l.notes, "pattern");
    if (stem.empty()) errors->push_back("calibration line missing stem= tag: " + l.id);
    else cal_stems.insert(stem);
    if (pat.empty()) errors->push_back("calibration line missing pattern= tag: " + l.id);
    else cal_patterns.insert(pat);
  }
  for (const Line& l : hold) {
    const std::string norm = NormalizeInput(l.input);
    if (cal_inputs.count(norm)) errors->push_back("holdout input leakage (" + l.id + "): " + norm);
    const std::string stem = ExtractTag(l.notes, "stem");
    const std::string pat = ExtractTag(l.notes, "pattern");
    if (stem.empty()) errors->push_back("holdout line missing stem= tag: " + l.id);
    else if (cal_stems.count(stem)) errors->push_back("holdout stem leakage (" + l.id + "): " + stem);
    if (pat.empty()) errors->push_back("holdout line missing pattern= tag: " + l.id);
    else if (cal_patterns.count(pat)) {
      errors->push_back("holdout pattern leakage (" + l.id + "): " + pat);
    }
  }
  return errors->empty();
}

std::vector<const Candidate*> Filter(const std::vector<Candidate>& all, const Lang* target) {
  std::vector<const Candidate*> list;
  for (const Candidate& candidate : all) {
    if (target == nullptr || candidate.target == *target) list.push_back(&candidate);
  }
  return list;
}

int FindPosition(const std::vector<const Candidate*>& list, const std::vector<std::string>& wanted) {
  for (size_t i = 0; i < list.size(); ++i) {
    if (std::find(wanted.begin(), wanted.end(), list[i]->text) != wanted.end()) {
      return static_cast<int>(i) + 1;
    }
  }
  return 0;
}

Outcome Judge(const Line& line, const Snapshot& snapshot, const Snapshot* stage0,
              const ConvertTrace& trace, const Lang* target,
              const std::function<FailureCause()>& diagnose) {
  const auto list = Filter(snapshot.candidates, target);
  const auto pool_list = Filter(trace.pool, target);
  Outcome outcome;
  for (size_t i = 0; i < std::min(list.size(), kShown); ++i) {
    outcome.shown += (i ? " / " : "") + list[i]->text;
  }
  outcome.position = FindPosition(list, line.wanted);
  outcome.pool_position = FindPosition(pool_list, line.wanted);
  outcome.top1_cross = !list.empty() && ((list.front()->flags & kCross) != 0);
  if (outcome.position > 0) {
    outcome.expected_cross = (list[outcome.position - 1]->flags & kCross) != 0;
  } else if (outcome.pool_position > 0) {
    outcome.expected_cross = (pool_list[outcome.pool_position - 1]->flags & kCross) != 0;
  } else {
    outcome.expected_cross = line.notes.find("p2j") != std::string::npos ||
                             line.notes.find("en2ja") != std::string::npos;
  }
  if (stage0 != nullptr) {
    const auto s0_list = Filter(stage0->candidates, target);
    outcome.staged = true;
    outcome.stage0_position = FindPosition(s0_list, line.wanted);
    const std::string s0_top = s0_list.empty() ? "" : s0_list.front()->text;
    const std::string s1_top = list.empty() ? "" : list.front()->text;
    outcome.top1_changed = s0_top != s1_top;
  } else {
    outcome.stage0_position = outcome.position;
  }
  const bool within =
      outcome.position != 0 && (line.rank == 0 || outcome.position <= line.rank);
  outcome.pass = line.negative ? !within : within;
  if (!outcome.pass) {
    outcome.cause = diagnose();
    outcome.gap = FailureCauseName(outcome.cause);
  }
  return outcome;
}

/// Reads a baseline TSV into id → BaselineRow. Returns nullopt when the file cannot be opened.
std::optional<std::map<std::string, BaselineRow>> ReadBaseline(const fs::path& file) {
  std::ifstream in(file, std::ios::binary);
  if (!in) return std::nullopt;
  std::map<std::string, BaselineRow> out;
  for (std::string row; std::getline(in, row);) {
    if (!row.empty() && row.back() == '\r') row.pop_back();
    if (row.empty() || row[0] == '#') continue;
    const std::vector<std::string> f = Split(row, '\t');
    if (f.size() >= 2 && f[0] != "id") {
      int pos = 0;
      if (f.size() >= 3 && !f[2].empty() && f[2] != "-") pos = std::atoi(f[2].c_str());
      out[f[0]] = BaselineRow{.status = f[1], .position = pos};
    }
  }
  return out;
}

void Print(const Snapshot& snapshot, const ConvertTrace* trace = nullptr, bool explain = false) {
  const char* const targets[] = {"zh", "ja", "en"};
  for (size_t i = 0; i < snapshot.candidates.size(); ++i) {
    const Candidate& c = snapshot.candidates[i];
    std::printf("%2zu %s %6d %s  [", i + 1, targets[static_cast<int>(c.target)], c.cost,
                c.text.c_str());
    for (const Piece& piece : c.pieces) {
      std::printf(" %s<%s>%s", piece.text.c_str(), piece.reading.c_str(), piece.pinned ? "*" : "");
      if (explain) {
        std::printf("@%u..%u/%s/%u%s", piece.begin, piece.end, targets[static_cast<int>(piece.typed)],
                    static_cast<unsigned>(piece.origin), piece.locked ? "/locked" : "");
      }
    }
    std::printf(" ]");
    if (explain) std::printf(" %s%s", (c.flags & kSentence) ? "whole" : "prefix",
                             (c.flags & kFuzzy) ? "/fuzzy" : "");
    if (explain && trace != nullptr && i < trace->final_features.size()) {
      const ScoreFeatures& f = trace->final_features[i];
      std::printf("  {eng=%d len=%d sw=%d mat=%d echo=%d ctx=%d per=%d%s}", f.f_engine, f.f_length,
                  f.f_switch, f.f_match, f.f_echo, f.f_context, f.f_personal,
                  f.all_echoed_kana ? " ECHO" : "");
    }
    std::printf("\n");
  }
}

}  // namespace

/// Uses the keyboard's default language preference and optional host calibration overrides.
Options CalibratedOptions() {
  Options options;
  options.bias[0] = -kDefaultChineseWeight * kWeightStep;
  if (const char* cal_spec = std::getenv("KOTOMO_CALIBRATION"); cal_spec != nullptr) {
    const std::pair<std::string_view, int32_t CalibrationTable::*> cnames[] = {
        {"w_match", &CalibrationTable::w_match},
        {"w_engine_zh", &CalibrationTable::w_engine_zh},
        {"w_engine_ja", &CalibrationTable::w_engine_ja},
        {"w_engine_en", &CalibrationTable::w_engine_en},
        {"w_length", &CalibrationTable::w_length},
        {"w_switch", &CalibrationTable::w_switch},
        {"w_echo", &CalibrationTable::w_echo},
        {"offset_zh", &CalibrationTable::offset_zh},
        {"offset_ja", &CalibrationTable::offset_ja},
        {"offset_en", &CalibrationTable::offset_en}};
    std::string_view rest = cal_spec;
    while (!rest.empty()) {
      const std::string_view item = rest.substr(0, rest.find(','));
      rest.remove_prefix(std::min(rest.size(), item.size() + 1));
      const size_t equals = item.find('=');
      const auto name = std::find_if(std::begin(cnames), std::end(cnames), [&](const auto& n) {
        return n.first == item.substr(0, equals);
      });
      char* end = nullptr;
      const std::string value(equals == std::string_view::npos ? "" : item.substr(equals + 1));
      const long number = std::strtol(value.c_str(), &end, 10);
      if (name == std::end(cnames) || value.empty() || *end != 0) {
        std::fprintf(stderr, "mixed corpus: KOTOMO_CALIBRATION: cannot read '%.*s'\n",
                     static_cast<int>(item.size()), item.data());
        std::exit(2);
      }
      options.calibration.*(name->second) = static_cast<int32_t>(number);
    }
  }
  const char* spec = std::getenv("KOTOMO_COSTS");
  if (spec == nullptr) return options;
  const std::pair<std::string_view, int32_t Costs::*> names[] = {
      {"pinyin_syllable", &Costs::pinyin_syllable}, {"chinese_rank", &Costs::chinese_rank},
      {"chinese_composed", &Costs::chinese_composed}, {"japanese_bias", &Costs::japanese_bias},
      {"english_base", &Costs::english_base}, {"english_step", &Costs::english_step},
      {"japanese_word", &Costs::japanese_word}, {"pinyin_to_japanese", &Costs::pinyin_to_japanese},
      {"english_to_japanese", &Costs::english_to_japanese},
      {"english_in_chinese", &Costs::english_in_chinese},
      {"english_in_japanese", &Costs::english_in_japanese}, {"particle", &Costs::particle},
      {"language_switch", &Costs::language_switch}, {"crossed_hint", &Costs::crossed_hint}};
  std::string_view rest = spec;
  while (!rest.empty()) {
    const std::string_view item = rest.substr(0, rest.find(','));
    rest.remove_prefix(std::min(rest.size(), item.size() + 1));
    const size_t equals = item.find('=');
    const auto name = std::find_if(std::begin(names), std::end(names), [&](const auto& n) {
      return n.first == item.substr(0, equals);
    });
    char* end = nullptr;
    const std::string value(equals == std::string_view::npos ? "" : item.substr(equals + 1));
    const long number = std::strtol(value.c_str(), &end, 10);
    if (name == std::end(names) || value.empty() || *end != 0) {
      std::fprintf(stderr, "mixed corpus: KOTOMO_COSTS: cannot read '%.*s'\n",
                   static_cast<int>(item.size()), item.data());
      std::exit(2);
    }
    options.costs.*(name->second) = static_cast<int32_t>(number);
  }
  return options;
}

std::optional<uint16_t> FuzzyRules(std::string* mode) {
  const size_t plus = mode->find('+');
  if (plus == std::string::npos) return 0;
  const std::string option = mode->substr(plus + 1);
  if (option.rfind("jfuzzy:", 0) != 0) return std::nullopt;
  mode->resize(plus);
  const std::pair<std::string_view, uint16_t> names[] = {
      {"long_vowel", kFuzzyLongVowel}, {"sokuon", kFuzzySokuon}, {"moraic_n", kFuzzyMoraicN},
      {"voiced", kFuzzyVoiced}, {"semi_voiced", kFuzzySemiVoiced}, {"yoon", kFuzzyYoon},
      {"yotsugana", kFuzzyYotsugana}, {"ra_na_da", kFuzzyRaNaDa}, {"hi_shi", kFuzzyHiShi},
      {"loanword", kFuzzyLoanword}, {"l_as_r", kFuzzyLAsR}, {"cu", kFuzzyCu}, {"all", kFuzzyAll}};
  uint16_t rules = 0;
  std::string_view rest = std::string_view(option).substr(7);
  while (!rest.empty()) {
    const std::string_view item = rest.substr(0, rest.find(','));
    rest.remove_prefix(std::min(rest.size(), item.size() + 1));
    const auto name = std::find_if(std::begin(names), std::end(names), [&](const auto& n) { return n.first == item; });
    if (name == std::end(names)) return std::nullopt;
    rules |= name->second;
  }
  return rules;
}

int main(int argc, char** argv) {
  if (argc < 2) {
    std::fprintf(stderr,
                 "usage: %s <repository root> [--baseline <file>] [--update] [--corpus <file>]\n"
                 "                            [--out-prefix <name>] [--summary-only]\n"
                 "                            [--verify-split <cal> <holdout> <sha256>]\n"
                 "       %s <repository root> --convert <composition>\n"
                 "       %s <repository root> --refine <composition>\n",
                 argv[0], argv[0], argv[0]);
    return 2;
  }
  const fs::path root = argv[1];
  std::string baseline_path, corpus_path, convert_arg, refine_arg, out_prefix = "mixed";
  std::string split_cal, split_holdout, split_freeze, dump_features_path;
  bool compare = false, update = false, summary_only = false, verify_split = false, explain = false;
  bool bench_q12 = false, bench_stages = false;
  for (int i = 2; i < argc; ++i) {
    const std::string arg = argv[i];
    if (arg == "--baseline" && i + 1 < argc) {
      compare = true;
      baseline_path = argv[++i];
    } else if (arg == "--corpus" && i + 1 < argc) {
      corpus_path = argv[++i];
    } else if (arg == "--out-prefix" && i + 1 < argc) {
      out_prefix = argv[++i];
    } else if (arg == "--summary-only") {
      summary_only = true;
    } else if (arg == "--explain") {
      explain = true;
    } else if (arg == "--bench-q12") {
      bench_q12 = true;
    } else if (arg == "--bench-stages") {
      bench_stages = true;
    } else if (arg == "--dump-features" && i + 1 < argc) {
      dump_features_path = argv[++i];
    } else if (arg == "--verify-split" && i + 3 < argc) {
      verify_split = true;
      split_cal = argv[++i];
      split_holdout = argv[++i];
      split_freeze = argv[++i];
    } else if (arg == "--update") {
      update = true;
    } else if (arg == "--convert" && i + 1 < argc) {
      convert_arg = argv[++i];
    } else if (arg == "--refine" && i + 1 < argc) {
      refine_arg = argv[++i];
    } else {
      std::fprintf(stderr, "mixed corpus: unknown argument '%s'\n", arg.c_str());
      return 2;
    }
  }
  if (fs::path(corpus_path).filename() == "unseen.tsv") summary_only = true;
  if (!dump_features_path.empty() &&
      (summary_only || corpus_path.find("holdout") != std::string::npos)) {
    std::fprintf(stderr, "mixed corpus: --dump-features is forbidden on holdout/summary-only runs\n");
    return 2;
  }

  if (verify_split) {
    std::vector<std::string> errors;
    const fs::path base_corpus = root / "tests" / "conversion" / "corpus.tsv";
    if (!VerifySplitAndFreeze(base_corpus, split_cal, split_holdout, split_freeze, &errors)) {
      std::fprintf(stderr, "T10-Q01 split/freeze check FAILED:\n");
      for (const std::string& e : errors) std::fprintf(stderr, "  %s\n", e.c_str());
      return 1;
    }
    std::printf("T10-Q01 split/freeze check: PASS (%s vs %s, freeze %s)\n", split_cal.c_str(),
                split_holdout.c_str(), split_freeze.c_str());
    if (corpus_path.empty() && !compare && convert_arg.empty() && refine_arg.empty()) return 0;
  }

  const fs::path build = root / "build";
  const fs::path scratch = build / "conversion" / ("mixed-work-" + out_prefix);
  std::error_code ignored;
  fs::remove_all(scratch, ignored);
  fs::create_directories(scratch / "rime-user");
  fs::create_directories(scratch / "mozc-profile");

  std::string error;
  const auto engines = host::Open({.rime_shared = (build / "rime-prebuilt").string(),
                                   .rime_user = (scratch / "rime-user").string(),
                                   .english_dict = (build / "lexicon/english/main_en_us.dict").string(),
                                   .mozc_service = (build / "mozc/out/host/kotomo_mozc_service").string(),
                                   .mozc_data = (build / "mozc/out/host/mozc.data").string(),
                                   .mozc_profile = (scratch / "mozc-profile").string()},
                                  &error);
  if (!engines) {
    std::fprintf(stderr, "mixed corpus: %s\n", error.c_str());
    return 2;
  }
  const auto lexicon = CrossLexicon::Map((build / "lexicon/cross.klx").string());
  if (!lexicon) {
    std::fprintf(stderr, "mixed corpus: no compiled cross-language lexicon in build/lexicon "
                         "(run java -Xmx4g lexicon/CrossLexicon.java, then kotomo_lexicon_compile)\n");
    return 2;
  }
  auto collocations = Collocations::Map((build / "lexicon/collocations.kcol").string());
  if (!collocations) collocations = Collocations::Empty();
  if (!convert_arg.empty()) {
    std::string composition = convert_arg, rules = "x+" + composition.substr(0, composition.find(' '));
    Options options = CalibratedOptions();
    if (const auto fuzzy = FuzzyRules(&rules); fuzzy && *fuzzy != 0) {
      options.japanese_fuzzy = *fuzzy;
      composition.erase(0, composition.find(' ') + 1);
    }
    const auto start = std::chrono::steady_clock::now();
    ConvertTrace trace;
    const Snapshot snap =
        Coordinator(*engines, *lexicon, options, nullptr, collocations.get())
            .Convert(composition, 1, {}, explain ? &trace : nullptr);
    Print(snap, explain ? &trace : nullptr, explain);
    std::printf("%.1f ms\n", std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count());
    return 0;
  }
  if (bench_stages) {
    // T15-R01: use the same fixed samples at both loads. Record no text, only counts and time.
    using Clock = std::chrono::steady_clock;
    std::puts("learned\tletters\tstage\tn\tp50_us\tp95_us\tp99_us\tquery_avg_us\tdecode_avg_us\tzh_avg_us\tja_avg_us\ten_avg_us\trank_avg_us");
    for (const size_t count : {0, 2000}) {
      Session session(*engines, *lexicon, collocations.get());
      std::vector<LearnItem> items;
      for (size_t i = 0; i < count; ++i) {
        std::string key(4, 'a');
        for (size_t k = 0; k < 4; ++k) key[k] += (i >> (4 * k)) & 15;
        items.push_back({.input = key, .chosen = "詞", .adjust = -1500});
      }
      uint64_t gen = 0;
      session.Handle({.generation = ++gen, .command = Command::kLearnBatch, .clear_first = true,
                      .learn_items = std::move(items)});
      std::array<std::array<std::vector<int64_t>, 3>, 3> samples;
      ConvertTrace::Timings totals[3][3]{};
      for (const std::string input : {"chidai ni kai ni ikou chocolate o kau", "womingtianqubeijingmaichocolate",
                                      "ashitameetinggaarunodecoffeewokau"}) {
        session.Handle({.generation = ++gen, .command = Command::kClear});
        const auto measure = [&](size_t size, size_t stage, const Request& request) {
          const auto letters = std::count_if(input.begin(), input.begin() + size, [](char c) { return c != ' '; });
          const size_t bucket = letters <= 15 ? 0 : letters <= 30 ? 1 : 2;
          ConvertTrace trace{.timings = &totals[bucket][stage]};
          const auto start = Clock::now();
          const Snapshot result = session.Handle(request, &trace);
          samples[bucket][stage].push_back(std::chrono::duration_cast<std::chrono::microseconds>(Clock::now() - start).count());
          if (result.input != input.substr(0, size)) throw std::runtime_error("replay composition diverged");
          return result.more;
        };
        for (size_t end = 1; end <= input.size(); ++end) {
          if (measure(end, 0, {.generation = ++gen, .command = Command::kKey, .code_point = static_cast<uint32_t>(input[end - 1])})) {
            measure(end, 1, {.generation = gen, .command = Command::kRefine});
          }
        }
        for (size_t end = input.size() - 1; end > 0; --end) {
          measure(end, 2, {.generation = ++gen, .command = Command::kBackspace});
        }
      }
      constexpr const char* stages[] = {"key", "refine", "delete"};
      constexpr const char* lengths[] = {"1-15", "16-30", "31+"};
      for (size_t b = 0; b < 3; ++b) for (size_t s = 0; s < 3; ++s) {
        auto& times = samples[b][s];
        const auto& t = totals[b][s];
        const auto n = times.size();
        if (!n) return 1;
        std::sort(times.begin(), times.end());
        std::printf("%zu\t%s\t%s\t%zu", count, lengths[b], stages[s], n);
        for (size_t p : {50, 95, 99}) std::printf("\t%lld", static_cast<long long>(times[(p * n - 1) / 100]));
        for (auto v : {t.query, t.decode, t.chinese, t.japanese, t.english, t.ranking}) {
          std::printf("\t%.1f", static_cast<double>(v) / n);
        }
        std::puts("");
      }
    }
    return 0;
  }
  if (bench_q12) {
    // T15-Q01 host benchmark over real librime + Mozc + LatinIME + KOLX v2 + KCOL v1:
    // 2000 learned items, 30+ letter rapid typing, backspace edits, Stage-0 vs Stage-1 refine,
    // incremental-vs-fresh parity, and pre-triggered cancel. Host only; never device latency.
    Session session(*engines, *lexicon, collocations.get());
    std::vector<LearnItem> items;
    items.reserve(2000);
    for (int i = 0; i < 2000; ++i) {
      std::string key = "aaaa";
      int v = i;
      for (int k = 0; k < 4; ++k) {
        key[static_cast<size_t>(k)] = static_cast<char>('a' + (v % 26));
        v /= 26;
      }
      items.push_back({.input = std::move(key), .chosen = "詞", .adjust = -1500});
    }
    uint64_t gen = 0;
    const auto lb0 = std::chrono::steady_clock::now();
    session.Handle({.generation = ++gen, .command = Command::kLearnBatch, .clear_first = true,
                    .learn_items = std::move(items)});
    const double batch_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - lb0).count();

    const std::vector<std::string> sentences = {
        "chidai ni kai ni ikou chocolate o kau",
        "womingtianqubeijingmaichocolate",
        "ashitameetinggaarunodecoffeewokau",
    };
    std::vector<double> key_ms, bs_ms, refine_ms;
    bool parity_ok = true;
    for (const std::string& sentence : sentences) {
      session.Handle({.generation = ++gen, .command = Command::kClear});
      Snapshot last_s0;
      for (const char c : sentence) {
        const auto t0 = std::chrono::steady_clock::now();
        last_s0 = session.Handle({.generation = ++gen, .command = Command::kKey,
                                  .code_point = static_cast<uint32_t>(c)});
        key_ms.push_back(
            std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0)
                .count());
      }
      const auto r0 = std::chrono::steady_clock::now();
      const Snapshot s1 = session.Handle({.generation = last_s0.generation, .command = Command::kRefine});
      refine_ms.push_back(
          std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - r0).count());
      // Verify real-engine incremental-vs-fresh Stage-0 and Stage-1 exact parity.
      Session fresh(*engines, *lexicon, collocations.get());
      fresh.Handle({.generation = 1, .command = Command::kSet, .text = sentence});
      const Snapshot fresh_s1 = fresh.Handle({.generation = 1, .command = Command::kRefine});
      if (s1.candidates != fresh_s1.candidates) parity_ok = false;
      for (int b = 0; b < 6; ++b) {
        const auto b0 = std::chrono::steady_clock::now();
        session.Handle({.generation = ++gen, .command = Command::kBackspace});
        bs_ms.push_back(
            std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - b0)
                .count());
      }
    }
    // Verify pre-cancelled kRefine aborts immediately (~0 ms).
    std::atomic<uint64_t> cancel_epoch{1};
    const auto c0 = std::chrono::steady_clock::now();
    const Snapshot cancelled = session.Handle({.generation = gen, .command = Command::kRefine},
                                              nullptr, CancelToken{&cancel_epoch, 0});
    const double cancel_ms =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - c0).count();
    const auto pct = [](std::vector<double> v, double p) {
      if (v.empty()) return 0.0;
      std::sort(v.begin(), v.end());
      return v[std::min(v.size() - 1, static_cast<size_t>(p * static_cast<double>(v.size() - 1)))];
    };
    std::printf(
        "T15-Q01 real-engine host bench (2000 learned, 3x31-37ch; host only, never device latency):\n"
        "  learn_batch_2000=%.2f ms\n"
        "  key_stage0 (n=%zu): p50=%.2f ms p95=%.2f ms max=%.2f ms\n"
        "  backspace  (n=%zu): p50=%.2f ms p95=%.2f ms max=%.2f ms\n"
        "  refine_s1  (n=%zu): p50=%.2f ms max=%.2f ms\n"
        "  cancelled_refine=%.3f ms (stage=%u more=%d cands=%zu)\n"
        "  incremental_vs_fresh_parity=%s\n",
        batch_ms, key_ms.size(), pct(key_ms, 0.50), pct(key_ms, 0.95), pct(key_ms, 1.0),
        bs_ms.size(), pct(bs_ms, 0.50), pct(bs_ms, 0.95), pct(bs_ms, 1.0),
        refine_ms.size(), pct(refine_ms, 0.50), pct(refine_ms, 1.0),
        cancel_ms, cancelled.stage, cancelled.more ? 1 : 0, cancelled.candidates.size(),
        parity_ok ? "PASS" : "FAIL");
    return (parity_ok && cancelled.stage == 1 && cancelled.more && cancelled.candidates.empty()) ? 0 : 1;
  }
  if (!refine_arg.empty()) {
    Session session(*engines, *lexicon, collocations.get());
    session.Handle({.generation = 1, .command = Command::kSet, .text = refine_arg});
    const auto start = std::chrono::steady_clock::now();
    const Snapshot full = session.Handle({.generation = 1, .command = Command::kRefine});
    const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - start).count();
    Print(full);
    std::printf("%zu candidates, %lld ms\n", full.candidates.size(), static_cast<long long>(ms));
    return 0;
  }

  std::vector<Line> lines;
  const fs::path corpus_file = corpus_path.empty() ? (root / "tests" / "conversion" / "corpus.tsv") : fs::path(corpus_path);
  if (!ReadCorpus(corpus_file, &lines)) {
    std::fprintf(stderr, "mixed corpus: cannot read %s\n", corpus_file.string().c_str());
    return 2;
  }
  const auto baseline = compare ? ReadBaseline(baseline_path) : std::nullopt;
  const bool use_calibrated = std::getenv("KOTOMO_COSTS") != nullptr;
  const bool use_cal_table = std::getenv("KOTOMO_CALIBRATION") != nullptr;
  std::ofstream features_out;
  if (!dump_features_path.empty()) {
    features_out.open(dump_features_path, std::ios::binary | std::ios::trunc);
    features_out << "id\tnegative\trank\ttext\ttarget\tcross\tsentence\tmatches\tcost\tf_match\tf_engine\t"
                    "f_length\tf_switch\tf_echo\tf_context\tf_personal\techo_only\n";
  }

  Session session(*engines, *lexicon, collocations.get());
  if (use_cal_table) session.SetCalibration(CalibratedOptions().calibration);
  std::string results = "id\tstatus\tposition\tshown\n";
  std::string metrics_tsv =
      "id\tmode\thas_context\tnegative\trank\tstatus\tposition\tpool_position\tstage0_position\t"
      "staged\ttop1_changed\ttop1_cross\texpected_cross\tcause\n";
  std::string mixed_report, single_report;
  std::vector<std::pair<std::string, std::string>> skipped;
  std::vector<std::string> regressed, fixed, failing_new, passing_new, known_fail, rank_slip, missing;
  std::set<std::string> executed_ids;
  std::vector<double> millis;
  Metrics mixed_metrics, single_metrics, all_metrics;
  int mixed_pass = 0, mixed_total = 0, single_pass = 0, single_total = 0;
  uint64_t generation = 0;
  const std::map<std::string, Lang> single = {{"chinese", Lang::kChinese},
                                              {"japanese", Lang::kJapanese},
                                              {"english", Lang::kEnglish}};
  for (Line& line : lines) {
    const std::string full_mode = line.mode;
    const bool no_correction = line.mode == "mixed+nocorrection";
    if (no_correction) line.mode = "mixed";
    const auto fuzzy_opt = FuzzyRules(&line.mode);
    const uint16_t fuzzy = fuzzy_opt.value_or(0);
    if (!fuzzy_opt.has_value()) line.mode = full_mode;
    const bool mixed = line.mode == "mixed";
    const bool emoji = std::any_of(line.wanted.begin(), line.wanted.end(), HoldsEmoji);
    if (line.input.empty()) {
      skipped.emplace_back(line.id, "empty_input");
      continue;
    }
    if (emoji) {
      skipped.emplace_back(line.id, "emoji_expected");
      continue;
    }
    if (!mixed && !single.count(line.mode)) {
      skipped.emplace_back(line.id, "mode_option:" + full_mode);
      continue;
    }

    const auto start = std::chrono::steady_clock::now();
    Snapshot snapshot;
    std::optional<Snapshot> stage0;
    ConvertTrace trace;
    const Lang* target_ptr = mixed ? nullptr : &single.at(line.mode);
    Outcome outcome;
    if (use_calibrated) {
      Options with_rules = CalibratedOptions();
      with_rules.japanese_fuzzy = fuzzy;
      Coordinator coord(*engines, *lexicon, with_rules, nullptr, collocations.get());
      snapshot = coord.Convert(line.input, ++generation, {}, &trace);
      if (snapshot.more) {
        stage0 = snapshot;
        Coordinator full_coord(*engines, *lexicon, with_rules.Full(), nullptr, collocations.get());
        snapshot = full_coord.Convert(line.input, generation, {}, &trace);
        outcome = Judge(line, snapshot, &*stage0, trace, target_ptr, [&]() {
          return full_coord.DiagnoseFailure(line.input, line.wanted, target_ptr, line.rank,
                                            line.negative, trace);
        });
      } else {
        outcome = Judge(line, snapshot, nullptr, trace, target_ptr, [&]() {
          return coord.DiagnoseFailure(line.input, line.wanted, target_ptr, line.rank,
                                       line.negative, trace);
        });
      }
    } else {
      session.Handle({.generation = ++generation, .command = Command::kClear});
      // Same 70/60/60 Mixed sliders and shared midpoint as Core.Options on Android.
      session.Handle({.generation = ++generation, .command = Command::kOptions,
                      .switches = static_cast<uint8_t>(kSwitchAll & ~kSwitchIncognito &
                          ~(no_correction ? kSwitchPinyinCorrection : 0)),
                      .weight = {5, 0, 0}, .fuzzy = fuzzy});
      session.Handle({.generation = ++generation, .command = Command::kContext, .text = line.context});
      snapshot = session.Handle({.generation = ++generation, .command = Command::kSet, .text = line.input}, &trace);
      if (snapshot.more) {
        stage0 = snapshot;
        snapshot = session.Handle({.generation = generation, .command = Command::kRefine}, &trace);
      }
      outcome = Judge(line, snapshot, stage0 ? &*stage0 : nullptr, trace, target_ptr, [&]() {
        return session.DiagnoseFailure(line.wanted, target_ptr, line.rank, line.negative, trace);
      });
      session.Handle({.generation = ++generation, .command = Command::kClear});
      session.Handle({.generation = ++generation, .command = Command::kContext, .text = ""});
    }
    millis.push_back(std::chrono::duration<double, std::milli>(
                         std::chrono::steady_clock::now() - start).count());
    if (features_out.is_open() && trace.pool.size() == trace.pool_features.size()) {
      for (size_t idx = 0; idx < trace.pool.size(); ++idx) {
        const Candidate& c = trace.pool[idx];
        const ScoreFeatures& f = trace.pool_features[idx];
        const bool match =
            std::find(line.wanted.begin(), line.wanted.end(), c.text) != line.wanted.end();
        features_out << line.id << '\t' << (line.negative ? 1 : 0) << '\t' << line.rank << '\t'
                     << c.text << '\t' << static_cast<int>(c.target) << '\t'
                     << ((c.flags & kCross) ? 1 : 0) << '\t' << ((c.flags & kSentence) ? 1 : 0)
                     << '\t' << (match ? 1 : 0) << '\t' << c.cost << '\t' << f.f_match << '\t'
                     << f.f_engine << '\t' << f.f_length << '\t' << f.f_switch << '\t' << f.f_echo
                     << '\t' << f.f_context << '\t' << f.f_personal << '\t'
                     << (f.all_echoed_kana ? 1 : 0) << '\n';
      }
    }
    executed_ids.insert(line.id);
    all_metrics.Add(outcome, line.negative);
    (mixed ? mixed_metrics : single_metrics).Add(outcome, line.negative);
    if (!summary_only) {
      const std::string ctx_tag = line.context.empty() ? "" : (" ctx='" + line.context + "'");
      const std::string s0_tag = outcome.staged
                                     ? (" s0=" + (outcome.stage0_position ? std::to_string(outcome.stage0_position) : "-") +
                                        (outcome.top1_changed ? "*" : ""))
                                     : "";
      char row[2048];
      std::snprintf(row, sizeof row, "%s %s %s%s '%s' want %s%s within %d: at %s (pool=%s)%s [%s]%s%s\n",
                    outcome.pass ? "PASS" : "FAIL", line.id.c_str(), full_mode.c_str(),
                    ctx_tag.c_str(), line.input.c_str(), line.negative ? "!" : "",
                    line.wanted.front().c_str(), line.rank,
                    outcome.position ? std::to_string(outcome.position).c_str() : "-",
                    outcome.pool_position ? std::to_string(outcome.pool_position).c_str() : "-",
                    s0_tag.c_str(), outcome.shown.c_str(), outcome.gap.empty() ? "" : " -- cause: ",
                    outcome.gap.c_str());
      (mixed ? mixed_report : single_report) += row;
      results += line.id + "\t" + (outcome.pass ? "PASS" : "FAIL") + "\t" +
                 (outcome.position ? std::to_string(outcome.position) : "-") + "\t" + outcome.shown + "\n";
    }
    (mixed ? mixed_total : single_total) += 1;
    (mixed ? mixed_pass : single_pass) += outcome.pass ? 1 : 0;
    metrics_tsv += (summary_only ? std::string("REDACTED") : line.id) + "\t" + line.mode + "\t" +
                   (line.context.empty() ? "0" : "1") + "\t" + (line.negative ? "1" : "0") + "\t" +
                   std::to_string(line.rank) + "\t" + (outcome.pass ? "PASS" : "FAIL") + "\t" +
                   (outcome.position ? std::to_string(outcome.position) : "-") + "\t" +
                   (outcome.pool_position ? std::to_string(outcome.pool_position) : "-") + "\t" +
                   (outcome.stage0_position ? std::to_string(outcome.stage0_position) : "-") + "\t" +
                   (outcome.staged ? "1" : "0") + "\t" + (outcome.top1_changed ? "1" : "0") + "\t" +
                   (outcome.top1_cross ? "1" : "0") + "\t" + (outcome.expected_cross ? "1" : "0") +
                   "\t" + FailureCauseName(outcome.cause) + "\n";
    if (baseline && mixed) {
      const auto before = baseline->find(line.id);
      if (before == baseline->end()) {
        (outcome.pass ? passing_new : failing_new).push_back(line.id);
      } else if (before->second.status == "PASS" && !outcome.pass) {
        regressed.push_back(line.id);
      } else if (before->second.status == "FAIL" && outcome.pass) {
        fixed.push_back(line.id);
      } else if (before->second.status == "FAIL" && !outcome.pass) {
        known_fail.push_back(line.id);
      } else if (before->second.status == "PASS" && outcome.pass && !line.negative &&
                 before->second.position > 0 && outcome.position > before->second.position) {
        rank_slip.push_back(line.id + " (" + std::to_string(before->second.position) + " -> " +
                            std::to_string(outcome.position) + ")");
      }
    }
  }
  if (baseline) {
    for (const auto& [id, _] : *baseline) {
      if (!executed_ids.count(id)) missing.push_back(id);
    }
  }
  std::sort(millis.begin(), millis.end());
  char summary[512];
  std::snprintf(summary, sizeof summary,
                "Mixed lines through the coordinator: %d/%d pass\n"
                "Single-language lines through the coordinator, judged among the candidates of "
                "their language: %d/%d pass (%zu lines skipped)\n"
                "Host time per line: median %.1f ms, max %.1f ms (host only; never device latency)\n",
                mixed_pass, mixed_total, single_pass, single_total, skipped.size(),
                millis.empty() ? 0.0 : millis[millis.size() / 2],
                millis.empty() ? 0.0 : millis.back());
  std::string report = "Conversion corpus through the mixed-input coordinator (" + out_prefix +
                       ", host" + (summary_only ? ", summary-only" : "") + ")\n\n" +
                       std::string("Metrics (positive lines):\n") +
                       all_metrics.Format("ALL") + mixed_metrics.Format("mixed") +
                       single_metrics.Format("single") + all_metrics.FormatAttribution() + "\n";
  if (!summary_only) {
    report += mixed_report + "\n" + single_report + "\n";
  }
  report += summary;
  if (!summary_only && !skipped.empty()) {
    report += "\nSkipped (" + std::to_string(skipped.size()) + "):\n";
    for (const auto& [id, reason] : skipped) report += "  SKIPPED " + id + " " + reason + "\n";
  }
  bool failed = (mixed_total + single_total == 0);
  if (compare) {
    report += "\nAgainst " + baseline_path + " (Mixed lines): " +
              std::to_string(regressed.size()) + " regressed, " + std::to_string(fixed.size()) +
              " fixed, " + std::to_string(passing_new.size() + failing_new.size()) + " new (" +
              std::to_string(failing_new.size()) + " failing), " + std::to_string(missing.size()) +
              " missing, " + std::to_string(known_fail.size()) + " known_fail, " +
              std::to_string(rank_slip.size()) + " rank_slip\n";
    if (!baseline) {
      report += "  MISSING_BASELINE " + baseline_path + "\n";
      if (!update) failed = true;
    }
    for (const std::string& id : regressed) report += "  REGRESSED " + id + "\n";
    for (const std::string& id : failing_new) report += "  NEW_FAIL " + id + "\n";
    for (const std::string& id : missing) report += "  MISSING " + id + "\n";
    for (const std::string& id : fixed) report += "  FIXED " + id + "\n";
    for (const std::string& id : passing_new) report += "  NEW_PASS " + id + "\n";
    if (!known_fail.empty()) {
      report += "KNOWN_FAIL (" + std::to_string(known_fail.size()) + "):\n";
      for (const std::string& id : known_fail) report += "  KNOWN_FAIL " + id + "\n";
    }
    if (!rank_slip.empty()) {
      report += "RANK_SLIP (" + std::to_string(rank_slip.size()) + "):\n";
      for (const std::string& id : rank_slip) report += "  RANK_SLIP " + id + "\n";
    }
    if (!update && (!regressed.empty() || !failing_new.empty() || !missing.empty())) failed = true;
  }
  if (mixed_total + single_total == 0) {
    report += "ERROR: zero corpus lines executed\n";
  }
  fs::create_directories(build / "conversion");
  if (!summary_only) {
    std::ofstream(build / "conversion" / (out_prefix + "-results.tsv")) << results;
  }
  std::ofstream(build / "conversion" / (out_prefix + "-metrics.tsv")) << metrics_tsv;
  std::ofstream(build / "conversion" / (out_prefix + "-report.txt")) << report;
  std::fputs(report.c_str(), stdout);
  return failed ? 1 : 0;
}
