#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="${1:-android/app/src/main/jniLibs}"
if ! command -v readelf >/dev/null 2>&1; then
  echo "check-16kb-elf: readelf not found, skipping"
  exit 0
fi
if [[ ! -d "$ROOT" ]]; then
  echo "check-16kb-elf: $ROOT missing, skipping"
  exit 0
fi
checked=0
bad=0
while IFS= read -r -d '' f; do
  checked=$((checked + 1))
  aligns=$(readelf -lW "$f" 2>/dev/null | awk '$1 == "LOAD" { print $NF }')
  if [[ -z "$aligns" ]]; then
    echo "FAIL $f: no LOAD segments"
    bad=$((bad + 1))
    continue
  fi
  ok=1
  for a in $aligns; do
    if (( a < 16384 )); then
      ok=0
      break
    fi
  done
  if (( ok == 0 )); then
    echo "FAIL $f: LOAD align $(echo $aligns | tr '\n' ' ') < 16384"
    bad=$((bad + 1))
  fi
done < <(find "$ROOT" -type f -name '*.so' -print0 | sort -z)
echo "check-16kb-elf: checked=$checked bad=$bad"
if (( bad > 0 )); then
  exit 1
fi
