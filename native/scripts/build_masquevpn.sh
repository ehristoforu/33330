#!/usr/bin/env bash
set -euo pipefail
ABI=${1:?Android ABI is required}
ROOT=$(pwd)
PROPS="$ROOT/mirrlytg.properties"
TAG=$(sed -n 's/^MIRRLY_TG_TAG=//p' "$PROPS" | tr -d '\r[:space:]')
REF=$(sed -n 's/^MIRRLY_TG_REF=//p' "$PROPS" | tr -d '\r[:space:]')
[[ -n "$TAG" ]]
[[ "$REF" =~ ^[0-9a-f]{40}$ ]]
SOURCE=$(mktemp -d "${RUNNER_TEMP:?}/framecraft-mirrlytg.XXXXXX")
trap 'rm -rf "$SOURCE"' EXIT
OUT="$ROOT/deployment/masquevpn/$ABI"
mkdir -p "$OUT"
git init -q "$SOURCE"
git -C "$SOURCE" fetch -q --depth=1 https://github.com/MirrlyDev/Mirrly-TG-Proxy.git "$REF"
git -C "$SOURCE" checkout -q --detach FETCH_HEAD
test "$(git -C "$SOURCE" rev-parse HEAD)" = "$REF"
case "$ABI" in
  arm64-v8a)
    RUST=aarch64-linux-android
    CLANG_PREFIX=aarch64-linux-android
    ENV_LOWER=aarch64_linux_android
    ENV_UPPER=AARCH64_LINUX_ANDROID
    ;;
  armeabi-v7a)
    RUST=armv7-linux-androideabi
    CLANG_PREFIX=armv7a-linux-androideabi
    ENV_LOWER=armv7_linux_androideabi
    ENV_UPPER=ARMV7_LINUX_ANDROIDEABI
    ;;
  x86)
    RUST=i686-linux-android
    CLANG_PREFIX=i686-linux-android
    ENV_LOWER=i686_linux_android
    ENV_UPPER=I686_LINUX_ANDROID
    ;;
  x86_64)
    RUST=x86_64-linux-android
    CLANG_PREFIX=x86_64-linux-android
    ENV_LOWER=x86_64_linux_android
    ENV_UPPER=X86_64_LINUX_ANDROID
    ;;
  *) exit 2 ;;
esac
if [[ "$ABI" == armeabi-v7a ]]; then
  export HOST_CC="${HOST_CC:-gcc -m32}"
fi
NDK_BIN=$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -maxdepth 2 -type d -name bin | head -n 1)
[[ -d "$NDK_BIN" ]]
API_LEVEL=26
CC_TOOL="$NDK_BIN/${CLANG_PREFIX}${API_LEVEL}-clang"
CXX_TOOL="$NDK_BIN/${CLANG_PREFIX}${API_LEVEL}-clang++"
AR_TOOL="$NDK_BIN/llvm-ar"
RANLIB_TOOL="$NDK_BIN/llvm-ranlib"
test -x "$CC_TOOL"
test -x "$CXX_TOOL"
test -x "$AR_TOOL"
test -x "$RANLIB_TOOL"
export "CC_${ENV_LOWER}=$CC_TOOL"
export "CXX_${ENV_LOWER}=$CXX_TOOL"
export "AR_${ENV_LOWER}=$AR_TOOL"
export "RANLIB_${ENV_LOWER}=$RANLIB_TOOL"
export "CARGO_TARGET_${ENV_UPPER}_LINKER=$CC_TOOL"
export "CARGO_TARGET_${ENV_UPPER}_AR=$AR_TOOL"
rustup toolchain install 1.97.1 --profile minimal
rustup target add --toolchain 1.97.1 "$RUST"
export CARGO_TARGET_DIR="$SOURCE/target"
(cd "$SOURCE/masquevpn"; cargo +1.97.1 build --release --locked --lib --target "$RUST")
cp "$SOURCE/target/$RUST/release/libmasquevpn.so" "$OUT/libmasquevpn.so"
chmod 0755 "$OUT/libmasquevpn.so"
cp "$SOURCE/masquevpn/LICENSE" "$OUT/MasqueVpn-LICENSE"
cp "$SOURCE/masquevpn/NOTICE.md" "$OUT/MasqueVpn-NOTICE"
printf 'FrameCraft %s\nMirrly-TG-Proxy masquevpn %s (%s)\nAndroid ABI %s\n' "${GITHUB_SHA:-local}" "$REF" "$TAG" "$ABI" > "$OUT/SOURCES.txt"
(cd "$OUT"; sha256sum libmasquevpn.so > SHA256SUMS)
