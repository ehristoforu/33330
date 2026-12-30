#!/usr/bin/env bash
# Cross-compiles the pure-Go client core to Android PIE binaries.
# No NDK and no CGO are required.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=android/app/src/main/jniLibs
for pair in "arm64-v8a arm64"; do
  set -- $pair
  abi="$1"; goarch="$2"
  mkdir -p "$OUT/$abi"
  echo "building $abi"
  ldflags="-s -w -checklinkname=0"
  clang=""
  case "$abi" in
    armeabi-v7a)
      export GOARM=7
      clang="armv7a-linux-androideabi24-clang"
      ;;
    x86_64)
      unset GOARM || true
      clang="x86_64-linux-android24-clang"
      ;;
    *)
      unset GOARM CC || true
      ;;
  esac
  if [[ -n "$clang" ]]; then
    ndk="${ANDROID_NDK_HOME:-}"
    if [[ -z "$ndk" || ! -d "$ndk" ]]; then
      for d in "${ANDROID_HOME:-}/ndk/"* "${ANDROID_SDK_ROOT:-}/ndk/"*; do
        [[ -d "$d" ]] && ndk="$d" && break
      done
    fi
    cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/$clang"
    if [[ ! -x "$cc" ]]; then
      echo "$clang not found: $cc" >&2
      exit 1
    fi
    export CC="$cc"
    cgo=1
    ldflags="$ldflags -linkmode=external -extldflags=-Wl,-z,max-page-size=16384"
  else
    cgo=0
  fi
  # pion/transport(stdnet) -> anet использует //go:linkname: на Go>=1.23
  # нужен -checklinkname=0, как в examples (scripts/build-go-lib.sh).
  CGO_ENABLED="$cgo" GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="$ldflags" \
    -o "$OUT/$abi/libframecraft.so" ./cmd/framecraft-core
  CGO_ENABLED="$cgo" GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="$ldflags" \
    -o "$OUT/$abi/libframecraft_tgcheck.so" ./cmd/framecraft-tgcheck
  CGO_ENABLED="$cgo" GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="$ldflags" \
    -o "$OUT/$abi/libframecraft_base.so" ./cmd/framecraft-base
  CGO_ENABLED="$cgo" GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="$ldflags" \
    -o "$OUT/$abi/libframecraft_modes.so" ./cmd/framecraft-modes
  CGO_ENABLED="$cgo" GOOS=android GOARCH="$goarch" \
    go build -buildmode=pie -trimpath -ldflags="$ldflags" \
    -o "$OUT/$abi/libframecraft_mozilla.so" ./cmd/framecraft-mozilla
done
echo "done: $OUT"
