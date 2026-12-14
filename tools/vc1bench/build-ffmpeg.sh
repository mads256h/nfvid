#!/usr/bin/env bash
# Builds a minimal armeabi-v7a FFmpeg for vc1bench: the same FFmpeg source and
# configure flags as nextlib (third_party/nextlib/ffmpeg/setup.sh), but only
# the VC-1 decoder and Matroska demuxer, and unstripped (for simpleperf).
# Fast to rebuild, so FFmpeg-level experiments don't need the full nextlib
# build. See PERFORMANCE.md.
#
#   tools/vc1bench/build-ffmpeg.sh <output dir> [extra configure args...]
#
# Run inside the dev shell (nix develop). EXTRA_CFLAGS adds compiler flags.
# FFMPEG_SRC overrides the source tree (e.g. a patched copy).
set -euo pipefail
OUT=$(mkdir -p "$1" && cd "$1" && pwd)
shift
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
NEXTLIB=$ROOT/third_party/nextlib
FFMPEG_VERSION=$(sed -n 's/^FFMPEG_VERSION=//p' "$NEXTLIB/ffmpeg/setup.sh")
SRC=${FFMPEG_SRC:-$NEXTLIB/ffmpeg/sources/ffmpeg-$FFMPEG_VERSION}
NDK=$ANDROID_HOME/ndk/$(sed -n 's/^ndk = "\(.*\)"/\1/p' "$NEXTLIB/gradle/libs.versions.toml")
TOOLCHAIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
# nextlib configures its source tree in place, which rules out out-of-tree
# builds: build in a clean copy.
if [[ ! -f "$OUT/src/configure" || -n "${FFMPEG_SRC:-}" ]]; then
  rm -rf "$OUT/src"
  rsync -a --exclude='*.o' --exclude='*.d' --exclude='*.so*' --exclude='*.a' "$SRC/" "$OUT/src/"
  make -C "$OUT/src" distclean >/dev/null 2>&1 || true
fi
cd "$OUT/src"
./configure \
  --prefix="$OUT/install" \
  --enable-cross-compile \
  --arch=arm \
  --cpu=armv7-a \
  --cross-prefix="$TOOLCHAIN/armv7a-linux-androideabi21-" \
  --nm="$TOOLCHAIN/llvm-nm" \
  --ar="$TOOLCHAIN/llvm-ar" \
  --ranlib="$TOOLCHAIN/llvm-ranlib" \
  --strip="$TOOLCHAIN/llvm-strip" \
  --extra-cflags="-O3 -fPIC -g ${EXTRA_CFLAGS:-}" \
  --extra-ldflags="-Wl,-z,max-page-size=16384" \
  --target-os=android \
  --enable-shared \
  --disable-static \
  --disable-doc \
  --disable-programs \
  --disable-everything \
  --disable-vulkan \
  --disable-avdevice \
  --disable-avfilter \
  --disable-symver \
  --disable-stripping \
  --enable-swresample \
  --enable-avformat \
  --enable-demuxer=matroska \
  --enable-protocol=file \
  --enable-parser=vc1 \
  --enable-decoder=vc1 \
  --enable-version3 \
  --extra-ldexeflags=-pie \
  "$@" >/dev/null
make -j"$(nproc)" >/dev/null
make install >/dev/null
echo "$OUT/install/lib"
