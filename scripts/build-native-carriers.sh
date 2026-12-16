#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ABI="${1:-arm64-v8a}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-/usr/local/lib/android/sdk/ndk/29.0.14206865}"
if [[ ! -d "$ANDROID_NDK_HOME" ]]; then
  for d in "$ANDROID_HOME"/ndk/* "$ANDROID_SDK_ROOT"/ndk/*; do
    [[ -d "$d" ]] && ANDROID_NDK_HOME="$d" && break
  done
fi
export ANDROID_NDK_HOME
test -d "$ANDROID_NDK_HOME"

cd "$ROOT/native"
GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_carrier_clients.sh "$ABI"
GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_mrtt.sh "$ABI"
GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_freeturn.sh "$ABI"

LIBS_OUT="$ROOT/android/app/src/main/jniLibs/$ABI"
LIC_OUT="$ROOT/android/app/src/main/assets/carrier-licenses"
mkdir -p "$LIBS_OUT" "$LIC_OUT"
rm -f "$LIBS_OUT"/libopenflux.so "$LIBS_OUT"/libopenfluxkey.so "$LIBS_OUT"/libolcrtc.so \
  "$LIBS_OUT"/libqwdtt.so "$LIBS_OUT"/libmrtt.so "$LIBS_OUT"/libwdttplus.so "$LIBS_OUT"/libfreeturn.so
for d in "$ROOT/native/deployment/carriers/$ABI" "$ROOT/native/deployment/mrtt/$ABI" "$ROOT/native/deployment/freeturn/$ABI"; do
  [[ -d "$d" ]] || continue
  for f in "$d"/*.so; do
    [[ -f "$f" ]] || continue
    base="$(basename "$f")"
    case "$base" in
      libopenflux.so|libopenfluxkey.so|libolcrtc.so|libqwdtt.so|libmrtt.so|libwdttplus.so|libfreeturn.so)
        cp "$f" "$LIBS_OUT/$base"
        chmod 0755 "$LIBS_OUT/$base"
        ;;
    esac
  done
  for f in "$d"/*-LICENSE "$d"/SOURCES.txt; do
    [[ -f "$f" ]] && cp "$f" "$LIC_OUT/"
  done
done
echo "Native carriers built for $ABI"
