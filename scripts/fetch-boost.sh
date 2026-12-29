#!/usr/bin/env bash
# Downloads the Boost release archive into .deps/boost/, verifies its SHA-256 and unpacks the
# headers and the license (librime needs no compiled Boost library).
#
# Usage: scripts/fetch-boost.sh
# Reuses the locked release in .deps/boost/ after verifying Boost's published digest.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
read -r version sha256 url < <(python3 -c 'import json,sys
pin=json.load(open(sys.argv[1]))["upstreams"]["boost"]
print(pin["version"],pin["sha256"],pin["url"])' "$root/build-lock.json")
name="boost_${version//./_}"
dir="${root}/.deps/boost"
archive="${dir}/${name}.tar.gz"
mkdir -p "${dir}"

verify() {
  local actual
  actual="$(sha256sum "$1" | cut -d' ' -f1)"
  [[ "${actual}" == "${sha256}" ]]
}

if [[ ! -f "${archive}" ]] || ! verify "$archive"; then
  part=$(mktemp "$dir/.boost.XXXXXXXX")
  trap 'rm -f "$part"' EXIT
  curl --fail --location --retry 3 --output "$part" "${url}"
  if ! verify "$part"; then
    echo "error: ${archive} does not match SHA-256 ${sha256}" >&2
    exit 1
  fi
  mv "$part" "$archive"
fi

if [[ ! -f "${dir}/${name}/boost/version.hpp" ]]; then
  tar -xzf "${archive}" -C "${dir}" "${name}/boost" "${name}/LICENSE_1_0.txt"
fi
echo "Boost ${version} headers: ${dir}/${name}"
