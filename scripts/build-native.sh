#!/usr/bin/env bash
set -euo pipefail
# Builds the native libraries from the sources that fetch-native.sh fetches.
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TINYASR_SRC="$(cd "${TINYASR_SRC:-$ROOT/deps/tinyasr}" && pwd)"
SHERPA_SRC="$(cd "${SHERPA_SRC:-$ROOT/deps/sherpa-onnx}" && pwd)"
# What sherpa-onnx downloads as ONNX Runtime 1.32.0, the only library that is not built from source.
ONNX_RUNTIME_SHA256=2755ac5d4c7267738aa555266fb62e1af7507221c99df65cdbe27df36b879a22
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:?Path to Android NDK r28+}"
NDK="$ANDROID_NDK_HOME"
export ANDROID_NDK_ROOT="$NDK"
export ANDROID_NDK="$NDK"
HOST=linux-x86_64
[[ "$(uname -s)" == Darwin ]] && HOST=darwin-x86_64
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
CXX="$BIN/aarch64-linux-android26-clang++"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$BIN/aarch64-linux-android26-clang"
export CARGO_TARGET_DIR="$ROOT/deps/tinyasr-target"
# Patch a copy, so that the checkout stays identical to upstream. It has no dependencies to lock.
PATCHED="$ROOT/deps/tinyasr-patched"
rm -rf "$PATCHED"
mkdir -p "$PATCHED"
git -C "$TINYASR_SRC" archive HEAD src include Cargo.toml README.md LICENSE | tar -x -C "$PATCHED"
patch -d "$PATCHED" -p1 < "$ROOT/patches/tinyasr-explicit-phrases.patch"
# The adapter uses the v10-style file API; Rust staticlib and C interface.
(cd "$PATCHED" && cargo build --release --target aarch64-linux-android --features c-api)
# See upstream Android source-build docs; inspect/pin all transitive dependencies for F-Droid.
# Some of its dependencies ask for a CMake version that CMake 4 no longer supports.
(cd "$SHERPA_SRC" && export CMAKE_POLICY_VERSION_MINIMUM=3.5 BUILD_SHARED_LIBS=ON SHERPA_ONNX_ENABLE_TTS=OFF SHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION=ON SHERPA_ONNX_ENABLE_C_API=ON SHERPA_ONNX_ENABLE_JNI=OFF SHERPA_ONNX_ANDROID_PLATFORM=android-26 && bash build-android-arm64-v8a.sh)
INSTALL="$SHERPA_SRC/build-android-arm64-v8a/install"
echo "$ONNX_RUNTIME_SHA256  $INSTALL/lib/libonnxruntime.so" | shasum -a 256 --check
cp "$INSTALL/lib/libsherpa-onnx-c-api.so" "$INSTALL/lib/libonnxruntime.so" "$OUT/"
# link against exported native ABI. NDK r28 uses appropriate flexible page alignment.
# Rust's standard library comes with sockets. TinyASR does not use them, so they are left out by not
# exporting what the static libraries define; scripts/check-privacy.py checks this.
"$CXX" -std=c++17 -O2 -fPIC -shared -static-libstdc++ -Wl,-z,max-page-size=16384 \
  -Wl,--exclude-libs,ALL -Wl,--gc-sections \
  -I"$PATCHED/include" -I"$SHERPA_SRC" "$ROOT/app/src/main/cpp/bridge.cpp" \
  "$CARGO_TARGET_DIR/aarch64-linux-android/release/libtinyasr.a" \
  -L"$OUT" -lsherpa-onnx-c-api -llog -ldl -lm -o "$OUT/libtablescribe.so"
echo "Native libraries prepared in $OUT"
{ echo "tinyasr $(git -C "$TINYASR_SRC" rev-parse HEAD)"; echo "sherpa-onnx $(git -C "$SHERPA_SRC" rev-parse HEAD)"; } | tee "$ROOT/deps/native-revisions.txt"
