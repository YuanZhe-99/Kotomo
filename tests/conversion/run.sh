#!/usr/bin/env bash
# Runs the conversion corpus (PLAN.md §13.3) on the host: tests/conversion/corpus.tsv through the
# app's own engine facades and candidate assembly (ConversionCorpusTest), compared line by line
# with tests/conversion/baseline.tsv; also the host tests of fuzzy pinyin (FuzzyRimeTest, T08), the
# dictionary tables (DictionaryRimeTest, T17), downloaded packs (DictionaryPacksTest, T17-packs;
# with KOTOMO_PACKS=1 it also converts the pinned dictionary sources in .deps/), and the multi-step
# sequence replay harness (SequenceReplayTest, T10-G01).
#
# Then the same corpus through the mixed-input coordinator's Session (core/mixed), compared with
# tests/conversion/baseline-mixed.tsv.
#
# Usage: tests/conversion/run.sh [--update]
#   --update  accepts this run as the new baselines (copies build/conversion/results.tsv over
#             tests/conversion/baseline.tsv and mixed-results.tsv over baseline-mixed.tsv); review
#             the reports before committing them
# Exit status: 0 when no line regressed, no new line failed, and all baseline checks and host tests
#   passed; non-zero otherwise.
set -euo pipefail

update=0
case "${1:-}" in
  "") ;;
  --update) update=1 ;;
  *) echo "corpus: unknown argument $1" >&2; exit 2 ;;
esac

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
die() { echo "corpus: $*" >&2; exit 1; }
need() { [[ -e "$1" ]] || die "missing $1: run $2"; }

need build/rime-prebuilt/build/default.yaml scripts/prebuild-rime.sh
need build/mozc/out/host/libkotomo_mozc.so "scripts/build-mozc.sh --abi host"
need build/mozc/out/host/mozc.data "scripts/build-mozc.sh --abi host"
need build/lexicon/english/main_en_us.dict "java tool/BuildEnglishDict.java"
need build/emoji/emoji.tsv "java lexicon/EmojiData.java"
need build/emoji/regional-hk.txt "java lexicon/EmojiData.java"
need build/mozc/out/host/kotomo_mozc_service "scripts/build-mozc.sh --abi host"
need build/lexicon/pinyin-ja.tsv "java -Xmx4g lexicon/CrossLexicon.java"
need build/lexicon/en-ja.tsv "java -Xmx4g lexicon/CrossLexicon.java"

cmake -S core/rime -B build/host/rime -G Ninja -DCMAKE_BUILD_TYPE=Release >/dev/null 2>&1 || die "librime configure failed"
cmake --build build/host/rime --target kotomo_rime >/dev/null || die "librime build failed"
cmake -S core/english -B build/host/english -G Ninja -DCMAKE_BUILD_TYPE=Release >/dev/null 2>&1 || die "English configure failed"
cmake --build build/host/english >/dev/null || die "English build failed"

# The coordinator: its library for the app's route, its unit tests and the compiled lexicon.
cmake -S core/mixed -B build/host/mixed -G Ninja -DCMAKE_BUILD_TYPE=Release >/dev/null 2>&1 || die "coordinator configure failed"
cmake --build build/host/mixed >/dev/null || die "coordinator build failed"
ctest --test-dir build/host/mixed --output-on-failure >/dev/null || die "coordinator unit tests failed (ctest --test-dir build/host/mixed)"
build/host/mixed/kotomo_lexicon_compile build/lexicon/pinyin-ja.tsv build/lexicon/en-ja.tsv build/lexicon/cross.klx >/dev/null \
  || die "the cross-language lexicon did not compile"
if [[ ! -f build/lexicon/collocations.kcol || tool/BuildCollocations.java -nt build/lexicon/collocations.kcol ]]; then
  java -Xmx1g tool/BuildCollocations.java build/lexicon/collocations.kcol >/dev/null \
    || die "the static collocation index did not compile"
fi

rm -f build/conversion/report.txt build/conversion/results.tsv
status=0
test_classes=(
  com.yuanzhe.kotomo.ime.ConversionCorpusTest
  com.yuanzhe.kotomo.ime.SequenceReplayTest
  com.yuanzhe.kotomo.ime.FuzzyRimeTest
  com.yuanzhe.kotomo.dictionary.DictionaryRimeTest
  com.yuanzhe.kotomo.dictionary.DictionaryPacksTest
  com.yuanzhe.kotomo.dictionary.JpRefDictTest
  com.yuanzhe.kotomo.dictionary.StudyLexiconTest
)

# On aarch64 WSL2 with WSLInterop, AGP's bundled Linux x86_64 aapt2 cannot run; compile unit tests
# and dump the mockable-android classpath through Windows gradlew.bat, then execute JUnitCore under
# WSL's aarch64 JDK so it can load the Linux aarch64 host engine libraries.
if [[ "$(uname -m)" == "aarch64" ]] && [[ -e /proc/sys/fs/binfmt_misc/WSLInterop ]] && command -v cmd.exe >/dev/null 2>&1; then
  rm -f build/conversion/unit-test-classpath.txt
  study_task=''
  [[ "${KOTOMO_PACKS:-}" == "1" ]] && study_task=':app:studyData'
  cmd.exe /c "set KOTOMO_CORPUS=1&& gradlew.bat --no-daemon -q $study_task :app:compileDebugUnitTestKotlin :app:bundleDebugClassesToRuntimeJar :app:writeDebugUnitTestClasspath" \
    || die "Windows Gradle unit-test classpath export failed"
  [[ -f build/conversion/unit-test-classpath.txt ]] || die "missing build/conversion/unit-test-classpath.txt"
  cp_joined=$(tr -d '\r' < build/conversion/unit-test-classpath.txt | while IFS= read -r entry; do
    [[ -n "$entry" ]] && wslpath -u "$entry"
  done | paste -sd: -)
  heap=2g
  [[ "${KOTOMO_PACKS:-}" == "1" ]] && heap=4g
  java_opts=(
    "-Xmx$heap"
    "-Djava.library.path=build/host/rime:build/host/english:build/mozc/out/host:build/host/mixed"
    "-Dkotomo.corpus.root=$PWD"
  )
  [[ "${KOTOMO_PACKS:-}" == "1" ]] && java_opts+=("-Dkotomo.packs=1" "-Dkotomo.study=$PWD/app/build/generated/study")
  (( update )) && java_opts+=("-Dkotomo.corpus.update=1")
  java "${java_opts[@]}" -cp "$cp_joined" org.junit.runner.JUnitCore "${test_classes[@]}" || status=$?
else
  gradle_args=(--no-daemon -q :app:testDebugUnitTest --rerun)
  for cls in "${test_classes[@]}"; do
    gradle_args+=(--tests "$cls")
  done
  (( update )) && gradle_args+=("-Dkotomo.corpus.update=1")
  KOTOMO_CORPUS=1 ./gradlew "${gradle_args[@]}" || status=$?
fi

[[ -f build/conversion/report.txt ]] || die "the corpus did not run (JVM exit $status)"
cat build/conversion/report.txt

# The same corpus through the coordinator Session, with the three host engines linked in.
echo
build/host/mixed/kotomo_mixed_corpus "$PWD" \
  --verify-split tests/conversion/calibration.tsv tests/conversion/holdout.tsv tests/conversion/holdout.sha256 \
  || die "Q12 split/freeze isolation check failed"

echo
mixed_status=0
mixed_args=("$PWD" --baseline tests/conversion/baseline-mixed.tsv)
(( update )) && mixed_args+=(--update)
build/host/mixed/kotomo_mixed_corpus "${mixed_args[@]}" || mixed_status=$?
(( mixed_status < 2 )) || die "the coordinator's corpus run did not start (exit $mixed_status)"

echo
build/host/mixed/kotomo_mixed_corpus "$PWD" \
  --corpus tests/conversion/calibration.tsv --out-prefix calibration \
  || die "the Q12 calibration run failed"

echo
build/host/mixed/kotomo_mixed_corpus "$PWD" \
  --corpus tests/conversion/holdout.tsv --out-prefix holdout --summary-only \
  || die "the Q12 holdout summary run failed"

if (( update )); then
  cp build/conversion/results.tsv tests/conversion/baseline.tsv
  cp build/conversion/mixed-results.tsv tests/conversion/baseline-mixed.tsv
  echo "corpus: baselines updated from this run"
  exit 0
fi
(( status == 0 )) || exit "$status"
exit "$mixed_status"
