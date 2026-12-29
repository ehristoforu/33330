#!/usr/bin/env bash
set -euo pipefail
ABI=${1:?Android ABI is required}
ROOT=$(pwd)
PROPS="$ROOT/mirrlyengine.properties"
TAG=$(sed -n 's/^MIRRLY_ENGINE_TAG=//p' "$PROPS" | tr -d '\r[:space:]')
REF=$(sed -n 's/^MIRRLY_ENGINE_REF=//p' "$PROPS" | tr -d '\r[:space:]')
[[ -n "$TAG" ]]
[[ "$REF" =~ ^[0-9a-f]{40}$ ]]
SOURCE=$(mktemp -d "${RUNNER_TEMP:?}/framecraft-mirrlyengine.XXXXXX")
trap 'rm -rf "$SOURCE"' EXIT
OUT="$ROOT/deployment/mirrlyengine/$ABI"
mkdir -p "$OUT"
git init -q "$SOURCE"
git -C "$SOURCE" fetch -q --depth=1 https://github.com/MirrlyDev/mirrlyengine.git "$REF"
git -C "$SOURCE" checkout -q --detach FETCH_HEAD
test "$(git -C "$SOURCE" rev-parse HEAD)" = "$REF"
case "$ABI" in
  arm64-v8a) RUST=aarch64-linux-android ;;
  armeabi-v7a) RUST=armv7-linux-androideabi ;;
  x86_64) RUST=x86_64-linux-android ;;
  *) exit 2 ;;
esac
if [[ "$ABI" == armeabi-v7a ]]; then
  export HOST_CC="${HOST_CC:-gcc -m32}"
fi
rustup toolchain install 1.97.1 --profile minimal
rustup target add --toolchain 1.97.1 "$RUST"
cargo +1.97.1 install cargo-ndk --version 4.1.2 --locked --root "$RUNNER_TEMP/framecraft-cargo-tools"
export PATH="$RUNNER_TEMP/framecraft-cargo-tools/bin:$PATH"
export CARGO_TARGET_DIR="$SOURCE/target"
(cd "$SOURCE"; cargo +1.97.1 ndk -t "$ABI" -P 23 build --release --locked --lib)
cp "$SOURCE/target/$RUST/release/libmirrlyengine.so" "$OUT/libmirrlyengine.so"
chmod 0755 "$OUT/libmirrlyengine.so"
cp "$SOURCE/LICENSE" "$OUT/MirrlyEngine-LICENSE"
printf 'FrameCraft %s\nMirrlyEngine %s (%s)\nAndroid ABI %s\n' "${GITHUB_SHA:-local}" "$REF" "$TAG" "$ABI" > "$OUT/SOURCES.txt"
(cd "$OUT"; sha256sum libmirrlyengine.so > SHA256SUMS)
