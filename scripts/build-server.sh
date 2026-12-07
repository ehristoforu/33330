#!/usr/bin/env bash
# Builds static Linux server binaries and stages them as Android assets.
set -euo pipefail
cd "$(dirname "$0")/.."
VERSION="${UNITT_VERSION:-$(tr -d '[:space:]' < VERSION)}"
if ! [[ "$VERSION" =~ ^[0-9]\.[0-9]\.[0-9]$ ]]; then
  echo "invalid version: $VERSION" >&2
  exit 1
fi
mkdir -p dist android/app/src/main/assets
for pair in "amd64 amd64" "arm64 arm64"; do
  set -- $pair
  goarch="$1"; suffix="$2"
  echo "building linux/$goarch ($VERSION)"
  CGO_ENABLED=0 GOOS=linux GOARCH="$goarch" \
    go build -trimpath -ldflags="-s -w -X github.com/unitt/unitt/internal/server.Version=$VERSION" \
    -o "dist/unitt-server-linux-$suffix" ./cmd/unitt-server
  cp "dist/unitt-server-linux-$suffix" "android/app/src/main/assets/unitt-server-linux-$suffix"
done
printf '%s\n' "$VERSION" > android/app/src/main/assets/server-version.txt
cp deploy/install.sh android/app/src/main/assets/install.sh
echo "done: dist/ and android assets"
