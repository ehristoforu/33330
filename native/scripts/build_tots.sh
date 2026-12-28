#!/usr/bin/env bash
set -euo pipefail
ABI=${1:?Android ABI is required}
ROOT=$(pwd)
TOTS=5c7dd3e7f0036011dbdac5f6dcad7b86fa10fd0b
SOURCE=$(mktemp -d "${RUNNER_TEMP:?}/framecraft-tots.XXXXXX")
OUT="$ROOT/deployment/tots/$ABI"
mkdir -p "$OUT"
git init -q "$SOURCE"
git -C "$SOURCE" fetch -q --depth=1 https://github.com/Endlad2/ToTS.git "$TOTS"
git -C "$SOURCE" checkout -q --detach FETCH_HEAD
test "$(git -C "$SOURCE" rev-parse HEAD)" = "$TOTS"
case "$ABI" in
  arm64-v8a) TARGET=aarch64-linux-android; CLANG=aarch64-linux-android ;;
  armeabi-v7a) TARGET=armv7-linux-androideabi; CLANG=armv7a-linux-androideabi ;;
  x86_64) TARGET=x86_64-linux-android; CLANG=x86_64-linux-android ;;
  *) exit 2 ;;
esac
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
LINKER="$TOOLCHAIN/${CLANG}24-clang"
CXX="$TOOLCHAIN/${CLANG}24-clang++"
AR="$TOOLCHAIN/llvm-ar"
test -x "$LINKER" && test -x "$CXX" && test -x "$AR"
TARGET_KEY="${TARGET^^}"
TARGET_KEY="${TARGET_KEY//-/_}"
TARGET_LOWER="${TARGET//-/_}"
export "CARGO_TARGET_${TARGET_KEY}_LINKER=$LINKER"
export "CC_${TARGET_LOWER}=$LINKER"
export "CXX_${TARGET_LOWER}=$CXX"
export "AR_${TARGET_LOWER}=$AR"
rustup toolchain install 1.97.1 --profile minimal
rustup target add --toolchain 1.97.1 "$TARGET"
mkdir -p "$SOURCE/target/host-tools"
if [[ "$ABI" == armeabi-v7a ]]; then
  export HOST_CC="${HOST_CC:-gcc -m32}"
fi
RUSTUP_TOOLCHAIN=1.97.1 rustc --edition 2021 "$SOURCE/tots-android/build.rs" -O -o "$SOURCE/target/host-tools/tots-android-builder"
(cd "$SOURCE"; RUSTUP_TOOLCHAIN=1.97.1 TOTS_REPO_ROOT="$SOURCE" TOTS_ANDROID_TARGET="$TARGET" TOTS_ANDROID_ABI="$ABI" TOTS_ANDROID_OUTPUT="$OUT/libtots.so" "$SOURCE/target/host-tools/tots-android-builder")
test -s "$OUT/libtots.so"
chmod 0755 "$OUT/libtots.so"
cp "$SOURCE/LICENSE" "$OUT/ToTS-LICENSE"
cp "$SOURCE/NOTICE" "$OUT/ToTS-NOTICE"
python3 - "$ABI" "$OUT" "$TOTS" <<'PY'
import hashlib,json,subprocess,sys
from pathlib import Path
abi,out,tots=sys.argv[1],Path(sys.argv[2]),sys.argv[3]
commit=subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip()
paths=[Path('scripts/build_tots.sh')]
inputs={p.as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}
(out/'ToTS.json').write_text(json.dumps({'build_commit':commit,'abi':abi,'inputs':inputs},indent=2)+'\n')
(out/'SOURCES.txt').write_text(f'FrameCraftMobile {commit}\nToTS {tots}\nAndroid ABI {abi}\n')
digest=hashlib.sha256((out/'libtots.so').read_bytes()).hexdigest()
(out/'SHA256SUMS').write_text(f'{digest}  libtots.so\n')
PY
