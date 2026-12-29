#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
if (( $# == 0 )); then
  set -- arm64-v8a
fi
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-/usr/local/lib/android/sdk/ndk/29.0.14206865}"
if [[ ! -d "$ANDROID_NDK_HOME" ]]; then
  for d in "$ANDROID_HOME"/ndk/* "$ANDROID_SDK_ROOT"/ndk/*; do
    [[ -d "$d" ]] && ANDROID_NDK_HOME="$d" && break
  done
fi
export ANDROID_NDK_HOME
test -d "$ANDROID_NDK_HOME"

cd "$ROOT/native"
export ANDROID_NDK_HOME
LIC_OUT="$ROOT/android/app/src/main/assets/carrier-licenses"
mkdir -p "$LIC_OUT"
for ABI in "$@"; do
  if [[ "$ABI" == armeabi-v7a ]]; then
    export HOST_CC="${HOST_CC:-gcc -m32}"
  else
    unset HOST_CC || true
  fi
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_carrier_clients.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_dns_engines.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_sstp.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_mrtt.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_freeturn.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_aivpn.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_csqttr.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_csqtt_compat.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_jorey.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_tots.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_mirrlyengine.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_masquevpn.sh "$ABI"
  GITHUB_SHA="${GITHUB_SHA:-local}" bash scripts/build_xray_core.sh "$ABI"

  LIBS_OUT="$ROOT/android/app/src/main/jniLibs/$ABI"
  mkdir -p "$LIBS_OUT"
  for d in "$ROOT/native/deployment/carriers/$ABI" "$ROOT/native/deployment/dns/$ABI" \
    "$ROOT/native/deployment/sstp/$ABI" "$ROOT/native/deployment/mrtt/$ABI" \
    "$ROOT/native/deployment/freeturn/$ABI" "$ROOT/native/deployment/aivpn/$ABI" \
    "$ROOT/native/deployment/csqttr/$ABI" "$ROOT/native/deployment/csqtt-compat/$ABI" \
    "$ROOT/native/deployment/jorey/$ABI" "$ROOT/native/deployment/tots/$ABI" \
    "$ROOT/native/deployment/mirrlyengine/$ABI" "$ROOT/native/deployment/masquevpn/$ABI" \
    "$ROOT/native/deployment/xray/$ABI"; do
    [[ -d "$d" ]] || continue
    for f in "$d"/*.so; do
      [[ -f "$f" ]] || continue
      base="$(basename "$f")"
      cp "$f" "$LIBS_OUT/$base"
      chmod 0755 "$LIBS_OUT/$base"
    done
    for f in "$d"/*-LICENSE "$d"/*-NOTICE "$d"/SOURCES.txt; do
      [[ -f "$f" ]] || continue
      dest="$LIC_OUT/$(basename "$f")"
      rm -f "$dest"
      cp "$f" "$dest"
      chmod 0644 "$dest"
    done
  done
done
echo "Native carriers built for $*"
