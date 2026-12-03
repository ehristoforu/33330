#!/usr/bin/env bash
# Builds static Linux server binaries and stages them as Android assets.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p dist android/app/src/main/assets
for pair in "amd64 amd64" "arm64 arm64"; do
  set -- $pair
  goarch="$1"; suffix="$2"
  echo "building linux/$goarch"
  CGO_ENABLED=0 GOOS=linux GOARCH="$goarch" \
    go build -trimpath -ldflags="-s -w" \
    -o "dist/unitt-server-linux-$suffix" ./cmd/unitt-server
  cp "dist/unitt-server-linux-$suffix" "android/app/src/main/assets/unitt-server-linux-$suffix"
done
cp deploy/install.sh android/app/src/main/assets/install.sh
echo "done: dist/ and android assets"
