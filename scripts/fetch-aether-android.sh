#!/usr/bin/env bash
set -euo pipefail

VERSION="${AETHER_VERSION:-2.5.0}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LICENSE="$ROOT/android/app/src/main/assets/aether-LICENSE.txt"
ABIS=(arm64-v8a armeabi-v7a x86_64)
ASSETS=(arm64 armv7 x86_64)
SHAS=(
  24e5ada7cab528da4c876c6686c3b67f3500a70e4a146139f18a620800c12c5f
  15b30531c8357da2181f693cd4d5cc99f17db03b1b8c0f1f3493b41e73ea4581
  5e821701ff77fb083f36101e3a7ed8417a38c407e204e5ff4b270c08221652df
)

missing=0
for i in "${!ABIS[@]}"; do
  [[ -f "$ROOT/android/app/src/main/jniLibs/${ABIS[$i]}/libaether.so" ]] || missing=1
done
[[ -f "$LICENSE" ]] || missing=1
if (( missing == 0 )); then
  exit 0
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

for i in "${!ABIS[@]}"; do
  abi="${ABIS[$i]}"
  asset="${ASSETS[$i]}"
  sha="${SHAS[$i]}"
  dest="$ROOT/android/app/src/main/jniLibs/$abi/libaether.so"
  if [[ -f "$dest" && -f "$LICENSE" ]]; then
    continue
  fi

  archive="$TMP/aether-android-$asset.tar.gz"
  curl -fsSL "https://github.com/CluvexStudio/Aether/releases/download/v${VERSION}/aether-android-${asset}.tar.gz" -o "$archive"
  echo "${sha}  ${archive}" | sha256sum -c -
  tar -xzf "$archive" -C "$TMP" aether LICENSES/aether-LICENSE.txt

  mkdir -p "$(dirname "$dest")" "$(dirname "$LICENSE")"
  install -m 0755 "$TMP/aether" "$dest"
  install -m 0644 "$TMP/LICENSES/aether-LICENSE.txt" "$LICENSE"
done
