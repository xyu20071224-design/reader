#!/usr/bin/env bash
# Exercise the real fetcher offline. Only the HTTP transport is a fixture.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
base="$(cd "${TMPDIR:-/tmp}" && pwd)"
work="$(mktemp -d "$base/lr-corpus-XXXXXXXX")"
cleanup() {
  if [[ -n "$base" && "$work" == "$base"/lr-corpus-???????? && -d "$work" && ! -L "$work" ]]; then
    rm -rf -- "$work"
  fi
}
trap cleanup EXIT
tool="$work/src/tools/alignment-eval"
target="$work/artifacts/generalization/sample.txt"
mkdir -p "$tool" "$(dirname "$target")"
cp "$here/fetch-corpus.sh" "$tool/"
printf 'pinned corpus\n' > "$work/pinned"
hash="$(sha256sum "$work/pinned" | cut -d' ' -f1)"
printf 'sample\tartifacts/generalization/sample.txt\t%s\t14\tfixture\thttps://example.invalid/sample\ttest\n' "$hash" > "$tool/corpus-manifest.tsv"

export fixture="$work/upstream"
curl() {
  while (( $# )); do
    if [[ "$1" == -o ]]; then
      cat "$fixture" > "$2"
      return
    fi
    shift
  done
  return 2
}
export -f curl
fetch() { bash "$tool/fetch-corpus.sh" "$@"; }
expect_failure() {
  local marker="$1"
  shift
  if fetch "$@" > "$work/output" 2>&1; then
    echo "Expected download to fail" >&2
    exit 1
  fi
  grep -Fq "$marker" "$work/output" || { cat "$work/output" >&2; exit 1; }
}

# A failed first download must never publish bytes or leave a partial file.
printf 'truncated' > "$fixture"
expect_failure '[bad]'
[[ ! -e "$target" && -z "$(ls -A "$(dirname "$target")")" ]]

# Refresh must leave the previously verified corpus available for offline use.
cp "$work/pinned" "$target"
expect_failure '[bad]' --refresh
cmp "$work/pinned" "$target"
fetch --check

# Never overwrite a partial download belonging to another process.
printf 'another download' > "$target.part"
printf 'outdated' > "$target"
cp "$work/pinned" "$fixture"
fetch --refresh
cmp "$work/pinned" "$target"
[[ "$(cat "$target.part")" == 'another download' ]]

# A directory at the destination must neither be removed nor receive any files.
mv "$target" "$work/result"
mkdir "$target"
expect_failure '[fail]' --refresh
[[ -d "$target" && -z "$(ls -A "$target")" ]]
echo "Corpus download tests passed (4 cases)"
