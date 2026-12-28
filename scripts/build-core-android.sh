#!/usr/bin/env bash
# Cross-compiles the pure-Go client core to Android PIE binaries.
# No NDK and no CGO are required.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=android/app/src/main/jniLibs
for pair in "arm64-v8a arm64" "armeabi-v7a arm" "x86_64 amd64"; do
  set -- $pair
  abi="$1"; goarch="$2"
  mkdir -p "$OUT/$abi"
  echo "building $abi"
  if [[ "$abi" == "armeabi-v7a" ]]; then
    export GOARM=7
  else
    unset GOARM || true
  fi
  # pion/transport(stdnet) -> anet использует //go:linkname: на Go>=1.23
  # нужен -checklinkname=0, как в examples (scripts/build-go-lib.sh).
  CGO_ENABLED=0 GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="-s -w -checklinkname=0" \
    -o "$OUT/$abi/libframecraft.so" ./cmd/framecraft-core
  CGO_ENABLED=0 GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="-s -w -checklinkname=0" \
    -o "$OUT/$abi/libframecraft_tgcheck.so" ./cmd/framecraft-tgcheck
  CGO_ENABLED=0 GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="-s -w -checklinkname=0" \
    -o "$OUT/$abi/libframecraft_base.so" ./cmd/framecraft-base
  CGO_ENABLED=0 GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="-s -w -checklinkname=0" \
    -o "$OUT/$abi/libframecraft_modes.so" ./cmd/framecraft-modes
done
echo "done: $OUT"
