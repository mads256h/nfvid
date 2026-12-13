#!/usr/bin/env bash
# Prepares the nextlib submodule (FFmpeg decoders) for nfvid's build: applies
# third_party/patches/nextlib.patch (VC-1 decoder, ARM ABIs only, skips an
# up-to-date native build) and makes nextlib use nfvid's Android Gradle plugin
# version (a build may contain only one). Safe to run again; run it after
# `git submodule update` and after bumping AGP.
set -euo pipefail
cd "$(dirname "$0")"
patch=$PWD/patches/nextlib.patch
if git -C nextlib apply --reverse --check "$patch" 2>/dev/null; then
  echo "nextlib is already patched"
else
  git -C nextlib apply "$patch"
  echo "Patched nextlib"
fi
agp=$(sed -n 's/^agp = "\(.*\)"$/\1/p' ../gradle/libs.versions.toml)
sed -i "s/^agp = \".*\"$/agp = \"$agp\"/" nextlib/gradle/libs.versions.toml
echo "nextlib uses AGP $agp"
