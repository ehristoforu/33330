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
  CGO_ENABLED=0 GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="-s -w" \
    -o "$OUT/$abi/libunitt.so" ./cmd/unitt-core
done
echo "done: $OUT"
