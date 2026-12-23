// Versioned read-only score calibration table and explainable 7-feature breakdown for the
// mixed-input coordinator (PLAN.md §9.12, T10-Q06).
//
// Weights are fixed-point integers in milli-units (1000 = 1.0x) so scoring is identical across
// host Linux and Android ARM64/x86_64 with zero floating-point drift. Calibration values are
// fitted strictly on `tests/conversion/calibration.tsv` by `tests/conversion/calibrate.sh` (never
// on the frozen holdout set).

#ifndef KOTOMO_CORE_MIXED_CALIBRATION_H_
#define KOTOMO_CORE_MIXED_CALIBRATION_H_

#include <cstdint>

#include "snapshot.h"

namespace kotomo::mixed {

/// Version of the compiled read-only calibration table.
inline constexpr uint32_t kCalibrationVersion = 1;

/// Explainable 7-feature cost decomposition of one candidate (PLAN.md §9.12).
/// Notes: at identity weights (1000) and zero offsets, the sum of the first five features equals
///   the raw engine+lattice cost before context, manual bias and personal adjustments.
struct ScoreFeatures {
  int32_t f_match = 0;     // fuzzy pinyin/kana, unfinished/abbrev, spelling correction, translit
  int32_t f_engine = 0;    // librime surprisal/rank, Mozc free/base cost, LatinIME probability
  int32_t f_length = 0;    // syllable count, Chinese composition overhead, particle/pending/prefix
  int32_t f_context = 0;   // context language bias + collocation / bigram lift (negative = boost)
  int32_t f_switch = 0;    // language switch, repeated switch, unspaced short EN, cross penalties
  int32_t f_echo = 0;      // Mozc unknown-kana echo penalty (cost <= 1; Decision 19)
  int32_t f_personal = 0;  // personal learning adjustment / pin / recall anchor
  bool all_echoed_kana = false;  // true when every non-locked piece was echoed kana (Mozc cost <= 1)
};

/// Read-only linear calibration parameters in milli-units (1000 = 1.0x) and additive cost offsets.
/// Notes: every Japanese candidate (pure-kana and cross-language alike) shares `w_engine_ja` for
///   its Mozc log-likelihood so cross-language sentences do not suffer length-amplified drift vs
///   pure-kana paths; cross-language penalties are weighted cleanly through `w_switch`.
struct CalibrationTable {
  uint32_t version = kCalibrationVersion;
  int32_t w_match = 1000;
  int32_t w_engine_zh = 1000;
  int32_t w_engine_ja = 1000;
  int32_t w_engine_en = 1000;
  int32_t w_length = 1000;
  int32_t w_switch = 1000;
  int32_t w_echo = 1000;
  int32_t offset_zh = 0;
  int32_t offset_ja = 0;
  int32_t offset_en = 0;
};

/// Returns: the compiled read-only calibration table fitted strictly on
/// `tests/conversion/calibration.tsv` via `tests/conversion/calibrate.sh --fit` (Q12-D, T10-Q06).
inline constexpr CalibrationTable DefaultCalibration() {
  return CalibrationTable{
      .version = kCalibrationVersion,
      .w_match = 1000,
      .w_engine_zh = 1075,
      .w_engine_ja = 1000,
      .w_engine_en = 850,
      .w_length = 1050,
      .w_switch = 1065,
      .w_echo = 1000,
      .offset_zh = 0,
      .offset_ja = 35,
      .offset_en = -100,
  };
}

/// Computes the calibrated base cost (before manual weights, context and personal adjustments)
/// from `feat` and `target` using fixed-point integer arithmetic.
inline int32_t CalibratedBaseCost(const ScoreFeatures& feat, Lang target, bool /*has_cross*/,
                                  const CalibrationTable& cal) {
  const int32_t w_engine =
      target == Lang::kChinese ? cal.w_engine_zh
                               : (target == Lang::kJapanese ? cal.w_engine_ja : cal.w_engine_en);
  const int32_t offset =
      target == Lang::kChinese ? cal.offset_zh
                               : (target == Lang::kJapanese ? cal.offset_ja : cal.offset_en);
  const int64_t weighted =
      static_cast<int64_t>(feat.f_match) * cal.w_match +
      static_cast<int64_t>(feat.f_engine) * w_engine +
      static_cast<int64_t>(feat.f_length) * cal.w_length +
      static_cast<int64_t>(feat.f_switch) * cal.w_switch +
      static_cast<int64_t>(feat.f_echo) * cal.w_echo;
  return static_cast<int32_t>(weighted / 1000) + offset;
}

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_CALIBRATION_H_
