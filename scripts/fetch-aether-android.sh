#!/usr/bin/env bash
set -euo pipefail

VERSION="${AETHER_VERSION:-2.5.0}"
SHA256="24e5ada7cab528da4c876c6686c3b67f3500a70e4a146139f18a620800c12c5f"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/android/app/src/main/jniLibs/arm64-v8a/libaether.so"
LICENSE="$ROOT/android/app/src/main/assets/aether-LICENSE.txt"

if [[ -f "$DEST" && -f "$LICENSE" ]]; then
  exit 0
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
ARCHIVE="$TMP/aether-android-arm64.tar.gz"

curl -fsSL "https://github.com/CluvexStudio/Aether/releases/download/v${VERSION}/aether-android-arm64.tar.gz" -o "$ARCHIVE"
echo "${SHA256}  ${ARCHIVE}" | sha256sum -c -
tar -xzf "$ARCHIVE" -C "$TMP" aether LICENSES/aether-LICENSE.txt

mkdir -p "$(dirname "$DEST")" "$(dirname "$LICENSE")"
install -m 0755 "$TMP/aether" "$DEST"
install -m 0644 "$TMP/LICENSES/aether-LICENSE.txt" "$LICENSE"
