#!/usr/bin/env bash
set -euo pipefail
ABI=${1:?Android ABI is required}
ROOT=$(pwd)
JOREY=669a2a06e6ab46ba4edd5e01ca63ca5fb659be75
SOURCE=$(mktemp -d "${RUNNER_TEMP:?}/framecraft-jorey.XXXXXX")
OUT="$ROOT/deployment/jorey/$ABI"
mkdir -p "$OUT"
git init -q "$SOURCE"
git -C "$SOURCE" fetch -q --depth=1 https://github.com/Endlad2/Jorey.git "$JOREY"
git -C "$SOURCE" checkout -q --detach FETCH_HEAD
test "$(git -C "$SOURCE" rev-parse HEAD)" = "$JOREY"
case "$ABI" in
  arm64-v8a) CLANG=aarch64-linux-android; RUST=aarch64-linux-android ;;
  armeabi-v7a) CLANG=armv7a-linux-androideabi; RUST=armv7-linux-androideabi ;;
  x86_64) CLANG=x86_64-linux-android; RUST=x86_64-linux-android ;;
  *) exit 2 ;;
esac
if [[ "$ABI" == armeabi-v7a ]]; then
  export HOST_CC="${HOST_CC:-gcc -m32}"
fi
rustup toolchain install 1.97.1 --profile minimal
rustup target add --toolchain 1.97.1 "$RUST"
cargo +1.97.1 install cargo-ndk --version 4.1.2 --locked --root "$RUNNER_TEMP/framecraft-cargo-tools"
export PATH="$RUNNER_TEMP/framecraft-cargo-tools/bin:$PATH"
export CARGO_TARGET_DIR="$SOURCE/target"
export CC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/${CLANG}24-clang"
test -x "$CC"
if [[ "$ABI" == armeabi-v7a || "$ABI" == arm64-v8a ]]; then
  builtins=$("$CC" --print-libgcc-file-name)
  test -f "$builtins"
  if [[ "$ABI" == arm64-v8a ]]; then
    export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=$builtins"
  else
    export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_RUSTFLAGS="-C link-arg=$builtins"
  fi
fi
(cd "$SOURCE"; cargo +1.97.1 ndk -t "$ABI" -P 24 build --release --locked)
cp "$SOURCE/target/$RUST/release/jorey" "$OUT/libjorey.so"
chmod 0755 "$OUT/libjorey.so"
if [[ -f "$SOURCE/LICENSE" ]]; then cp "$SOURCE/LICENSE" "$OUT/Jorey-LICENSE"; fi
cp "$SOURCE/README.md" "$OUT/Jorey-NOTICE"
python3 - "$ABI" "$OUT" "$JOREY" <<'PY'
import hashlib,json,subprocess,sys
from pathlib import Path
abi,out,jorey=sys.argv[1],Path(sys.argv[2]),sys.argv[3]
commit=subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip()
paths=[Path('scripts/build_jorey.sh')]
inputs={p.as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}
(out/'Jorey.json').write_text(json.dumps({'build_commit':commit,'abi':abi,'inputs':inputs},indent=2)+'\n')
(out/'SOURCES.txt').write_text(f'FrameCraftMobile {commit}\nJorey {jorey}\nAndroid ABI {abi}\n')
digest=hashlib.sha256((out/'libjorey.so').read_bytes()).hexdigest()
(out/'SHA256SUMS').write_text(f'{digest}  libjorey.so\n')
PY
