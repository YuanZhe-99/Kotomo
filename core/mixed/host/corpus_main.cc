// Runs the conversion corpus (tests/conversion/corpus.tsv, PLAN.md §13.2, §13.3) through the
// mixed-input coordinator's Session on the host, feeding context (preserving trailing spaces) and
// recording both Stage 0 and Stage 1 positions, compared against tests/conversion/baseline-mixed.tsv.
//
// Usage: kotomo_mixed_corpus <repository root> [--baseline <file>] [--update]
//        kotomo_mixed_corpus <repository root> --convert <composition>
//        kotomo_mixed_corpus <repository root> --refine <composition>
// Writes: build/conversion/mixed-results.tsv, mixed-metrics.tsv and mixed-report.txt.
// Exit status: 0 when all checks pass (or --update); 1 on a regression, failing new Mixed line,
//   missing baseline, missing baseline row, or zero executed lines; 2 on usage/engine error.

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <map>
#include <optional>
#include <set>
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
  std::string id, mode, context, input;
  std::vector<std::string> wanted;
  bool negative = false;
  int rank = 1;
};

struct Outcome {
  bool pass = false;
  int position = 0;        // 1-based place in final snapshot; 0 when absent
  int stage0_position = 0; // 1-based place in Stage 0 snapshot; 0 when absent
  bool staged = false;
  bool top1_changed = false;
  std::string shown;
  std::string gap;
};

struct BaselineRow {
  std::string status;
  int position = 0;
};

struct Metrics {
  int count = 0, top1 = 0, top3 = 0, s0_hit = 0, s0_top3 = 0;
  int miss = 0, low = 0, staged = 0, flip = 0;
  double mrr_sum = 0.0;

  void Add(const Outcome& o) {
    ++count;
    if (o.position == 0) {
      ++miss;
    } else {
      if (o.position == 1) ++top1;
      if (o.position <= 3) ++top3;
      mrr_sum += 1.0 / o.position;
      if (!o.pass) ++low;
    }
    if (o.stage0_position != 0) {
      ++s0_hit;
      if (o.stage0_position <= 3) ++s0_top3;
    }
    if (o.staged) ++staged;
    if (o.top1_changed) ++flip;
  }

  std::string Format(const char* label) const {
    auto pct = [](int a, int b) { return b == 0 ? 0.0 : 100.0 * a / b; };
    char buf[256];
    std::snprintf(buf, sizeof buf,
                  "  %-14s n=%3d top1=%3d (%.1f%%) top3=%3d (%.1f%%) s0_hit=%3d s0_top3=%3d "
                  "MRR=%.4f miss=%d low=%d staged=%d flip=%d\n",
                  label, count, top1, pct(top1, count), top3, pct(top3, count), s0_hit, s0_top3,
                  count == 0 ? 0.0 : mrr_sum / count, miss, low, staged, flip);
    return buf;
  }
};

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

bool ReadCorpus(const fs::path& file, std::vector<Line>* lines) {
  std::ifstream in(file, std::ios::binary);
  if (!in) return false;
  for (std::string row; std::getline(in, row);) {
    if (!row.empty() && row.back() == '\r') row.pop_back();
    if (row.empty() || row[0] == '#') continue;
    const std::vector<std::string> f = Split(row, '\t');
    if (f.size() < 6) return false;
    if (f[0] == "id") continue;
    Line line{.id = f[0], .mode = f[1], .context = f[2], .input = f[3], .wanted = {}};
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

std::vector<const Candidate*> Filter(const Snapshot& snapshot, const Lang* target) {
  std::vector<const Candidate*> list;
  for (const Candidate& candidate : snapshot.candidates) {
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

Outcome Judge(const Line& line, const Snapshot& snapshot, const Snapshot* stage0, const Lang* target) {
  const auto list = Filter(snapshot, target);
  Outcome outcome;
  for (size_t i = 0; i < std::min(list.size(), kShown); ++i) {
    outcome.shown += (i ? " / " : "") + list[i]->text;
  }
  outcome.position = FindPosition(list, line.wanted);
  if (stage0 != nullptr) {
    const auto s0_list = Filter(*stage0, target);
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
    outcome.gap = line.negative           ? "a forbidden result ranks too high"
                  : outcome.position == 0 ? "not produced"
                                          : "produced but ranked too low";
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

void Print(const Snapshot& snapshot) {
  const char* const targets[] = {"zh", "ja", "en"};
  for (size_t i = 0; i < snapshot.candidates.size(); ++i) {
    const Candidate& c = snapshot.candidates[i];
    std::printf("%2zu %s %6d %s  [", i + 1, targets[static_cast<int>(c.target)], c.cost,
                c.text.c_str());
    for (const Piece& piece : c.pieces) {
      std::printf(" %s<%s>%s", piece.text.c_str(), piece.reading.c_str(), piece.pinned ? "*" : "");
    }
    std::printf(" ]\n");
  }
}

}  // namespace

Options CalibratedOptions() {
  Options options;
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
                 "       %s <repository root> --convert <composition>\n"
                 "       %s <repository root> --refine <composition>\n",
                 argv[0], argv[0], argv[0]);
    return 2;
  }
  const fs::path root = argv[1];
  std::string baseline_path, corpus_path, convert_arg, refine_arg;
  bool compare = false, update = false;
  for (int i = 2; i < argc; ++i) {
    const std::string arg = argv[i];
    if (arg == "--baseline" && i + 1 < argc) {
      compare = true;
      baseline_path = argv[++i];
    } else if (arg == "--corpus" && i + 1 < argc) {
      corpus_path = argv[++i];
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

  const fs::path build = root / "build";
  const fs::path scratch = build / "conversion" / "mixed-work";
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
    Print(Coordinator(*engines, *lexicon, options).Convert(composition, 1));
    std::printf("%.1f ms\n", std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count());
    return 0;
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

  Session session(*engines, *lexicon, collocations.get());
  std::string results = "id\tstatus\tposition\tshown\n";
  std::string metrics_tsv = "id\tmode\thas_context\tnegative\trank\tstatus\tposition\tstage0_position\tstaged\ttop1_changed\n";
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
    if (use_calibrated) {
      Options with_rules = CalibratedOptions();
      with_rules.japanese_fuzzy = fuzzy;
      snapshot = Coordinator(*engines, *lexicon, with_rules).Convert(line.input, ++generation);
      if (snapshot.more) {
        stage0 = snapshot;
        snapshot = Coordinator(*engines, *lexicon, with_rules.Full()).Convert(line.input, generation);
      }
    } else {
      session.Handle({.generation = ++generation, .command = Command::kClear});
      session.Handle({.generation = ++generation, .command = Command::kOptions, .fuzzy = fuzzy});
      session.Handle({.generation = ++generation, .command = Command::kContext, .text = line.context});
      snapshot = session.Handle({.generation = ++generation, .command = Command::kSet, .text = line.input});
      if (snapshot.more) {
        stage0 = snapshot;
        snapshot = session.Handle({.generation = generation, .command = Command::kRefine});
      }
      session.Handle({.generation = ++generation, .command = Command::kClear});
      session.Handle({.generation = ++generation, .command = Command::kContext, .text = ""});
    }
    millis.push_back(std::chrono::duration<double, std::milli>(
                         std::chrono::steady_clock::now() - start).count());
    const Outcome outcome = Judge(line, snapshot, stage0 ? &*stage0 : nullptr, mixed ? nullptr : &single.at(line.mode));
    executed_ids.insert(line.id);
    if (!line.negative) {
      all_metrics.Add(outcome);
      (mixed ? mixed_metrics : single_metrics).Add(outcome);
    }
    const std::string ctx_tag = line.context.empty() ? "" : (" ctx='" + line.context + "'");
    const std::string s0_tag = outcome.staged
                                   ? (" s0=" + (outcome.stage0_position ? std::to_string(outcome.stage0_position) : "-") +
                                      (outcome.top1_changed ? "*" : ""))
                                   : "";
    char row[2048];
    std::snprintf(row, sizeof row, "%s %s %s%s '%s' want %s%s within %d: at %s%s [%s]%s%s\n",
                  outcome.pass ? "PASS" : "FAIL", line.id.c_str(), full_mode.c_str(),
                  ctx_tag.c_str(), line.input.c_str(), line.negative ? "!" : "",
                  line.wanted.front().c_str(), line.rank,
                  outcome.position ? std::to_string(outcome.position).c_str() : "-",
                  s0_tag.c_str(), outcome.shown.c_str(), outcome.gap.empty() ? "" : " -- gap: ",
                  outcome.gap.c_str());
    (mixed ? mixed_report : single_report) += row;
    (mixed ? mixed_total : single_total) += 1;
    (mixed ? mixed_pass : single_pass) += outcome.pass ? 1 : 0;
    results += line.id + "\t" + (outcome.pass ? "PASS" : "FAIL") + "\t" +
               (outcome.position ? std::to_string(outcome.position) : "-") + "\t" + outcome.shown + "\n";
    metrics_tsv += line.id + "\t" + line.mode + "\t" + (line.context.empty() ? "0" : "1") + "\t" +
                   (line.negative ? "1" : "0") + "\t" + std::to_string(line.rank) + "\t" +
                   (outcome.pass ? "PASS" : "FAIL") + "\t" +
                   (outcome.position ? std::to_string(outcome.position) : "-") + "\t" +
                   (outcome.stage0_position ? std::to_string(outcome.stage0_position) : "-") + "\t" +
                   (outcome.staged ? "1" : "0") + "\t" + (outcome.top1_changed ? "1" : "0") + "\n";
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
  std::string report = "S6: the conversion corpus through the mixed-input coordinator (host)\n\n" +
                       std::string("Metrics (positive lines):\n") +
                       all_metrics.Format("ALL") + mixed_metrics.Format("mixed") +
                       single_metrics.Format("single") + "\n" +
                       mixed_report + "\n" + single_report + "\n" + summary;
  if (!skipped.empty()) {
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
  std::ofstream(build / "conversion" / "mixed-results.tsv") << results;
  std::ofstream(build / "conversion" / "mixed-metrics.tsv") << metrics_tsv;
  std::ofstream(build / "conversion" / "mixed-report.txt") << report;
  std::fputs(report.c_str(), stdout);
  return failed ? 1 : 0;
}
