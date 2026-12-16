#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOCK="$ROOT/transport-sources.lock.json"
URL="${RAWLINE_APK_URL:-$(grep -o '"apk_url": "[^"]*"' "$LOCK" | head -1 | cut -d'"' -f4)}"
SHA="${RAWLINE_APK_SHA256:-$(grep -o '"apk_sha256": "[^"]*"' "$LOCK" | head -1 | cut -d'"' -f4)}"
CACHE="${RAWLINE_APK_CACHE:-$ROOT/.cache/rawline/RawlineMobile-arm64-v8a.apk}"
LIBS_OUT="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
LIC_OUT="$ROOT/android/app/src/main/assets/carrier-licenses"

mkdir -p "$(dirname "$CACHE")"
if [[ ! -f "$CACHE" ]] || ! printf '%s  %s\n' "$SHA" "$CACHE" | sha256sum -c --status -; then
  echo "Downloading RawlineMobile transports: $URL"
  curl -fsSL --retry 3 --max-time 300 "$URL" -o "$CACHE.part"
  printf '%s  %s\n' "$SHA" "$CACHE.part" | sha256sum -c -
  mv "$CACHE.part" "$CACHE"
fi
printf '%s  %s\n' "$SHA" "$CACHE" | sha256sum -c -

LIBS="libopenflux.so libopenfluxkey.so libolcrtc.so libqwdtt.so libmrtt.so libwdttplus.so libfreeturn.so"
mkdir -p "$LIBS_OUT" "$LIC_OUT"
for lib in $LIBS; do
  unzip -p "$CACHE" "lib/arm64-v8a/$lib" >"$LIBS_OUT/$lib.part"
  mv "$LIBS_OUT/$lib.part" "$LIBS_OUT/$lib"
  chmod 0755 "$LIBS_OUT/$lib"
done

rm -rf "$LIC_OUT"
mkdir -p "$LIC_OUT"
unzip -q "$CACHE" "assets/carrier-licenses/arm64-v8a/*" -d "$ROOT/.cache/rawline/licenses" 2>/dev/null || true
if [[ -d "$ROOT/.cache/rawline/licenses/assets/carrier-licenses/arm64-v8a" ]]; then
  cp -a "$ROOT/.cache/rawline/licenses/assets/carrier-licenses/arm64-v8a/." "$LIC_OUT/"
  rm -rf "$ROOT/.cache/rawline/licenses"
fi
echo "Native carriers staged into $LIBS_OUT"
