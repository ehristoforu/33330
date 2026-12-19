#!/usr/bin/env bash
# Builds core + server assets + APK. Does not run tests.
set -euo pipefail
cd "$(dirname "$0")/.."
./scripts/build-server.sh
./scripts/build-core-android.sh
./scripts/fetch-slipnet-key.sh
cd android
./gradlew assembleDebug --no-daemon
echo "APK: android/app/build/outputs/apk/debug/app-debug.apk"
