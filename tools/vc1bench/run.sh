#!/usr/bin/env bash
# Builds vc1bench against nextlib's FFmpeg output (armeabi-v7a, the TV's ABI),
# pushes it with the libraries to the TV and runs it. See PERFORMANCE.md.
#
#   tools/vc1bench/run.sh <sample on the TV> <frames> [args...]
#
# Run inside the dev shell (nix develop). FFMPEG_LIBS overrides the library
# directory (to test an FFmpeg build other than the app's).
set -euo pipefail
cd "$(dirname "$0")"
ROOT=$(cd ../.. && pwd)
FFMPEG=$ROOT/third_party/nextlib/ffmpeg/output
if [[ -n "${FFMPEG_LIBS:-}" ]]; then
  LIBS=$FFMPEG_LIBS INCLUDE=$FFMPEG_LIBS/../include
else
  LIBS=$FFMPEG/lib/armeabi-v7a INCLUDE=$FFMPEG/include/armeabi-v7a
fi
NDK=$ANDROID_HOME/ndk/$(sed -n 's/^ndk = "\(.*\)"/\1/p' "$ROOT/third_party/nextlib/gradle/libs.versions.toml")
CC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/armv7a-linux-androideabi33-clang
OUT=${TMPDIR:-/tmp}/vc1bench
mkdir -p "$OUT"
"${CC}++" -O2 -std=c++17 -static-libstdc++ -o "$OUT/vc1bench" vc1bench.cc -I"$INCLUDE" -I"$ROOT/third_party/nextlib/media3ext/src/main/cpp" \
  -L"$LIBS" -lavformat -lavcodec -lswscale -lswresample -lavutil
DEVICE_DIR=/data/local/tmp/vc1bench
adb shell mkdir -p $DEVICE_DIR
adb push -q --sync "$OUT/vc1bench" "$LIBS"/libav*.so "$LIBS"/libsw*.so $DEVICE_DIR/ >/dev/null
adb shell "cd $DEVICE_DIR && LD_LIBRARY_PATH=. ./vc1bench $*"
