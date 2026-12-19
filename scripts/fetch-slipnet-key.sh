#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOCAL_PROPS="$ROOT/android/local.properties"
CACHE_DIR="$ROOT/android/.gradle/slipnet-key"
APK_NAME="SlipNet-v2.5.6-lite-release-arm64-v8a.apk"
APK_URL="https://github.com/anonvector/SlipNet/releases/download/v2.5.6/$APK_NAME"
APK_SHA256="63137cacde94e0d19812c650c39bbc78f02869b285be656caceb98e467c80e80"
SO_SHA256="4976b633d35432094f21b01eafc2c4b4fd0acfa0e92e2b20c1270560d1489e0e"

validate_key() {
  [[ "$1" =~ ^[0-9a-fA-F]{64}$ ]]
}

if [[ -n "${CONFIG_ENCRYPTION_KEY:-}" ]]; then
  validate_key "$CONFIG_ENCRYPTION_KEY" || {
    echo "CONFIG_ENCRYPTION_KEY must be 64 hex characters" >&2
    exit 1
  }
  echo "SlipNet key: using CONFIG_ENCRYPTION_KEY from environment"
  exit 0
fi

if [[ -f "$LOCAL_PROPS" ]]; then
  existing="$(grep -E '^CONFIG_ENCRYPTION_KEY=' "$LOCAL_PROPS" | tail -n 1 | cut -d= -f2- || true)"
  if [[ -n "$existing" ]]; then
    validate_key "$existing" || {
      echo "CONFIG_ENCRYPTION_KEY in android/local.properties must be 64 hex characters" >&2
      exit 1
    }
    echo "SlipNet key: using android/local.properties"
    exit 0
  fi
fi

verify_sha() {
  python3 - "$1" "$2" <<'PY'
import hashlib
import sys

with open(sys.argv[1], "rb") as f:
    digest = hashlib.sha256(f.read()).hexdigest()
if digest != sys.argv[2]:
    raise SystemExit(1)
PY
}

APK="${SLIPNET_APK_PATH:-$CACHE_DIR/$APK_NAME}"
if [[ ! -f "$APK" ]] || ! verify_sha "$APK" "$APK_SHA256" 2>/dev/null; then
  mkdir -p "$(dirname "$APK")"
  echo "SlipNet key: downloading official SlipNet APK"
  tmp="$APK.tmp"
  curl -fSL --retry 3 --connect-timeout 20 -o "$tmp" "$APK_URL"
  verify_sha "$tmp" "$APK_SHA256" || {
    rm -f "$tmp"
    echo "SlipNet APK SHA-256 mismatch" >&2
    exit 1
  }
  mv "$tmp" "$APK"
fi

KEY="$(python3 - "$APK" "$SO_SHA256" <<'PY'
import hashlib
import struct
import sys
import zipfile

apk_path, so_sha = sys.argv[1], sys.argv[2]
target = "Java_app_slipnet_util_LockPasswordUtil_nativeGetConfigKey"
with zipfile.ZipFile(apk_path) as archive:
    data = archive.read("lib/arm64-v8a/libslipstream.so")
if hashlib.sha256(data).hexdigest() != so_sha:
    raise SystemExit("libslipstream.so SHA-256 mismatch")
if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
    raise SystemExit("unsupported libslipstream.so format")


def u16(off):
    return struct.unpack_from("<H", data, off)[0]


def u32(off):
    return struct.unpack_from("<I", data, off)[0]


def u64(off):
    return struct.unpack_from("<Q", data, off)[0]


shoff, shentsize, shnum, shstrndx = u64(0x28), u16(0x3A), u16(0x3C), u16(0x3E)
sections = []
for index in range(shnum):
    off = shoff + index * shentsize
    sections.append(
        {
            "type": u32(off + 4),
            "addr": u64(off + 16),
            "offset": u64(off + 24),
            "size": u64(off + 32),
            "link": u32(off + 40),
            "entsize": u64(off + 56),
        }
    )


def cstr(base, offset):
    end = data.find(b"\x00", base + offset)
    return data[base + offset:end].decode("utf-8", "replace")


dynsym = next((s for s in sections if s["type"] == 11), None)
if dynsym is None:
    raise SystemExit(".dynsym not found")
dynstr = sections[dynsym["link"]]
symbol = None
for off in range(dynsym["offset"], dynsym["offset"] + dynsym["size"], dynsym["entsize"]):
    if cstr(dynstr["offset"], u32(off)) == target:
        symbol = (u64(off + 8), u64(off + 16))
        break
if symbol is None:
    raise SystemExit("config key symbol not found")

addr, size = symbol
func_off = None
for section in sections:
    if section["type"] != 8 and section["addr"] <= addr < section["addr"] + section["size"]:
        func_off = section["offset"] + addr - section["addr"]
        break
if func_off is None:
    raise SystemExit("config key code not found")

mask64 = (1 << 64) - 1
regs = {}
writes = {}
pos = func_off
end = func_off + size
while pos + 4 <= end:
    word = u32(pos)
    pos += 4
    if (word & 0xFF800000) == 0xD2800000:
        hw = (word >> 21) & 3
        regs[word & 31] = ((word >> 5) & 0xFFFF) << (hw * 16)
    elif (word & 0xFF800000) == 0xF2800000:
        hw = (word >> 21) & 3
        rd = word & 31
        keep = mask64 ^ (0xFFFF << (hw * 16))
        regs[rd] = ((regs.get(rd, 0) & keep) | (((word >> 5) & 0xFFFF) << (hw * 16))) & mask64
    elif (word & 0xFFC00000) == 0xA9000000:
        rt, rn, rt2 = word & 31, (word >> 5) & 31, (word >> 10) & 31
        imm7 = (word >> 15) & 0x7F
        if imm7 & 0x40:
            imm7 -= 0x80
        if rn == 31:
            off = imm7 * 8
            writes[off] = struct.pack("<Q", regs.get(rt, 0))
            writes[off + 8] = struct.pack("<Q", regs.get(rt2, 0))
    elif (word & 0xFC000000) == 0x94000000:
        break

runs = []
for off in sorted(writes):
    if runs and off == runs[-1][-1] + 8:
        runs[-1].append(off)
    else:
        runs.append([off])

arrays = []
for run in runs:
    if len(run) == 4:
        block = b"".join(writes[off] for off in run)
        if any(block):
            arrays.append(block)
if len(arrays) != 2:
    raise SystemExit("unexpected config key layout")
key = bytes(a ^ b for a, b in zip(arrays[0], arrays[1]))
print(key.hex())
PY
)"

validate_key "$KEY" || {
  echo "failed to extract SlipNet key" >&2
  exit 1
}
umask 077
if [[ -f "$LOCAL_PROPS" ]]; then
  grep -v '^CONFIG_ENCRYPTION_KEY=' "$LOCAL_PROPS" > "$LOCAL_PROPS.tmp" || true
else
  : > "$LOCAL_PROPS.tmp"
fi
printf 'CONFIG_ENCRYPTION_KEY=%s\n' "$KEY" >> "$LOCAL_PROPS.tmp"
mv "$LOCAL_PROPS.tmp" "$LOCAL_PROPS"
chmod 0600 "$LOCAL_PROPS"
echo "SlipNet key: extracted from official APK into android/local.properties"
