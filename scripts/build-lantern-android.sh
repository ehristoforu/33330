#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BRIDGE_DIR="$ROOT_DIR/native/lanternbridge"
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$ANDROID_HOME" ]]; then
  echo "ANDROID_HOME or ANDROID_SDK_ROOT must point to the Android SDK" >&2
  exit 2
fi

NDK_VERSION="${ANDROID_NDK_VERSION:-29.0.14206865}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/$NDK_VERSION}"
export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
if [[ ! -d "$ANDROID_NDK_HOME" ]]; then
  echo "Android NDK not found: $ANDROID_NDK_HOME" >&2
  exit 2
fi

export GOTOOLCHAIN="go1.26.10"
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$TOOLCHAIN/aarch64-linux-android28-clang"
CXX="$TOOLCHAIN/aarch64-linux-android28-clang++"
if [[ ! -x "$CC" ]]; then
  echo "Android NDK clang toolchain not found under $TOOLCHAIN" >&2
  exit 2
fi

TAGS="with_gvisor,with_quic,with_wireguard,with_utls,with_grpc"
LDFLAGS="-s -w -checklinkname=0 -extldflags '-Wl,-z,max-page-size=16384 -Wl,-z,relro -Wl,-z,now'"

ABI="arm64-v8a"
GOARCH="arm64"
OUT_DIR="$ROOT_DIR/android/app/src/main/jniLibs/$ABI"
mkdir -p "$OUT_DIR"
LIBCXX="$("$CC" --print-file-name=libc++_shared.so)"
if [[ -s "$LIBCXX" ]]; then
  cp "$LIBCXX" "$OUT_DIR/libc++_shared.so"
fi

cd "$BRIDGE_DIR"
go mod download
go mod tidy
env GOOS=android GOARCH="$GOARCH" CGO_ENABLED=1 CC="$CC" CXX="$CXX" \
  go build -trimpath -buildmode=pie -tags="$TAGS" -ldflags="$LDFLAGS" \
    -o "$OUT_DIR/liblantern.so" ./cmd/lanternsidecar
"$TOOLCHAIN/llvm-strip" --strip-unneeded "$OUT_DIR/liblantern.so" || true
test -s "$OUT_DIR/liblantern.so"
ls -lh "$OUT_DIR/liblantern.so"
