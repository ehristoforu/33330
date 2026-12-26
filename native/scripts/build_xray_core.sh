#!/usr/bin/env bash
set -euo pipefail
ABI=${1:-arm64-v8a}
ROOT=$(pwd)
if [[ "$ABI" != "arm64-v8a" ]]; then
  echo "xray core is built for arm64-v8a only"
  exit 2
fi
REF=$(sed -n 's/^THRONE_CORE_REF=//p' nb4a.properties | tr -d '\r[:space:]')
[[ "$REF" =~ ^[0-9a-f]{40}$ ]]
SOURCE=$(mktemp -d "${RUNNER_TEMP:?}/framecraft-xray.XXXXXX")
OUT="$ROOT/deployment/xray/$ABI"
mkdir -p "$OUT"
git init -q "$SOURCE"
git -C "$SOURCE" fetch -q --depth=1 https://github.com/ttrroyy/qThrone.git "$REF"
git -C "$SOURCE" checkout -q --detach FETCH_HEAD
test "$(git -C "$SOURCE" rev-parse HEAD)" = "$REF"
mkdir -p "$SOURCE/core/cmd/framecraft-xray"
cp "$ROOT/xray-core/cmd/framecraft-xray/"*.go "$SOURCE/core/cmd/framecraft-xray/"
TAGS="with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api,with_openvpn,with_openconnect,with_naive_outbound,badlinkname,tfogo_checklinkname0,with_purego"
(
  cd "$SOURCE/core"
  SINGBOX_VERSION=$(go list -m -f '{{.Version}}' github.com/sagernet/sing-box)
  python3 ../script/reality_overlay.py --in-place
  CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -trimpath -buildmode=pie \
    -tags "$TAGS" \
    -ldflags "-s -w -checklinkname=0 -X github.com/sagernet/sing-box/constant.Version=${SINGBOX_VERSION} -X runtime.godebugDefault=multipathtcp=0" \
    -o "$OUT/libframecraft_xray.so" ./cmd/framecraft-xray
  cp "$SOURCE/LICENSE" "$OUT/qThrone-LICENSE"
  for module in github.com/sagernet/sing-box github.com/xtls/xray-core github.com/sagernet/sing; do
    dir=$(go list -m -f '{{.Dir}}' "$module")
    name=${module##*/}
    for candidate in "$dir/LICENSE" "$dir/LICENSE.md" "$dir/LICENSE.txt"; do
      if [[ -f "$candidate" ]]; then
        cp "$candidate" "$OUT/${name}-LICENSE"
        break
      fi
    done
  done
)
test -s "$OUT/libframecraft_xray.so"
chmod 0755 "$OUT/libframecraft_xray.so"
printf 'FrameCraft %s\nqThrone core %s\nAndroid ABI %s\n' "${GITHUB_SHA:-local}" "$REF" "$ABI" > "$OUT/SOURCES.txt"
(cd "$OUT"; sha256sum libframecraft_xray.so > SHA256SUMS)
