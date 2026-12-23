#!/usr/bin/env bash
# Regularized linear calibration & cost sweep tool for Kotomo (PLAN.md §5.3, §9.12, §13.3).
#
# Usage:
#   tests/conversion/calibrate.sh --fit
#       Dumps 7-feature breakdowns on tests/conversion/calibration.tsv ONLY (never holdout.tsv),
#       fits L2-regularized CalibrationTable weights via fit_calibration.py, and evaluates them on
#       calibration.tsv and baseline-mixed.tsv (zero regression gate).
#   tests/conversion/calibrate.sh [name=value,... ...]
#       Legacy sweep of KOTOMO_COSTS against baseline-mixed.tsv.
#
# Hard anti-overfitting rule: this script NEVER reads tests/conversion/holdout.tsv.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
runner=build/host/mixed/kotomo_mixed_corpus
[[ -x $runner ]] || { echo "calibrate: missing $runner: run tests/conversion/run.sh" >&2; exit 1; }

if [[ ${1:-} == "--fit" ]]; then
  feat_tsv=build/conversion/calibration-features.tsv
  "$runner" . --corpus tests/conversion/calibration.tsv --out-prefix calfit --dump-features "$feat_tsv" >/dev/null
  fit_out=$(python3 tests/conversion/fit_calibration.py "$feat_tsv")
  printf '%s\n' "$fit_out"
  spec=$(sed -n 's/^KOTOMO_CALIBRATION=//p' <<<"$fit_out")
  if [[ -n $spec ]]; then
    echo "--- Verifying fitted KOTOMO_CALIBRATION on calibration.tsv ---"
    KOTOMO_CALIBRATION="$spec" "$runner" . --corpus tests/conversion/calibration.tsv --out-prefix calfit-check | grep -E "^  ALL|^  attribution|^Mixed lines"
    echo "--- Verifying zero regressions on baseline-mixed.tsv ---"
    KOTOMO_CALIBRATION="$spec" "$runner" . --baseline tests/conversion/baseline-mixed.tsv --out-prefix calfit-base | grep -E "^  ALL|^  mixed|^Against|^Mixed lines"
  fi
  exit 0
fi

measure() {
  local out
  out=$(KOTOMO_COSTS="$1" "$runner" . --baseline tests/conversion/baseline-mixed.tsv || true)
  printf '%-34s mixed %s  single %s  %s\n' "${1:-defaults}" \
    "$(sed -n 's/^Mixed lines through the coordinator: \([0-9/]*\) pass.*/\1/p' <<<"$out")" \
    "$(sed -n 's/^Single-language lines.*language: \([0-9/]*\) pass.*/\1/p' <<<"$out")" \
    "$(sed -n 's/^Against .*(Mixed lines): //p' <<<"$out")"
}

if (($# > 0)); then
  for setting in "$@"; do measure "$setting"; done
  exit 0
fi
measure ""
while read -r name value; do
  for factor in 50 75 125 150 200; do
    measure "$name=$((value * factor / 100))"
  done
done <<'COSTS'
pinyin_syllable 1000
chinese_rank 2500
chinese_composed 4000
english_base 800
english_step 25
japanese_word 1500
pinyin_to_japanese 500
english_to_japanese 500
english_in_chinese 1500
english_in_japanese 4000
particle 1200
language_switch 500
crossed_hint 2500
COSTS
