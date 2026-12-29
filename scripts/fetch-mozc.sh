#!/usr/bin/env bash
# Reuses a complete, verified local Mozc bundle, or locates a matching trusted main build.
#
# Usage: scripts/fetch-mozc.sh
# Needs: Python 3.11+, sha256sum, and gh only when downloading.
# Side effects: replaces build/mozc-prebuilt/ with jniLibs/<abi>/libkotomo_mozc.so and
#   assets/mozc.data; fails without touching it when a hash does not match.
set -euo pipefail

die() { echo "fetch-mozc: $*" >&2; exit 1; }
[[ -f build-lock.json ]] || die "run from the repository root"

# Reuse only a complete, unmodified local bundle.
cached_bundle_matches() {
  local root=build/mozc-prebuilt file path want got
  [[ -d $root && ! -L $root ]] || return 1
  [[ -z $(find "$root" -type l -print -quit) ]] || return 1
  [[ $(find "$root" -type f | wc -l) -eq 3 ]] || return 1
  for file in arm64-v8a/libkotomo_mozc.so x86_64/libkotomo_mozc.so mozc.data; do
    path="$root/jniLibs/$file"
    if [[ $file == mozc.data ]]; then path="$root/assets/$file"; fi
    [[ -f $path ]] || return 1
    want=$(python3 -c 'import json,sys; print(json.load(open("build-lock.json"))["upstreams"]["mozc"]["prebuilt"]["sha256"][sys.argv[1]])' "$file") || return 1
    got=$(sha256sum "$path" | cut -d' ' -f1) || return 1
    [[ $want == "$got" ]] || return 1
  done
}
if cached_bundle_matches; then
  echo "fetch-mozc: verified existing bundle"
  exit 0
fi

exec python3 scripts/mozc_bundle.py fetch
