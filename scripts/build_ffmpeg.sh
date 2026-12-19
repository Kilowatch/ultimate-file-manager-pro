#!/usr/bin/env bash
#
# Build FFmpeg 8.1.2 for Android (arm64-v8a + armeabi-v7a)
# LGPL build — no GPL codecs.
#
# Based on research from:
#   - https://developer.android.com/ndk/guides/other_builds
#   - https://stackoverflow.com/questions/79931262/linking-ffmpeg-8-1-cli-into-an-android-ndk-shared-library
#   - https://github.com/yearsyan/ffmpeg-android-build
#
# Prerequisites (WSL2 / Linux):
#   - Android NDK 28.x installed at $ANDROID_SDK_ROOT/ndk/28.x/
#   - cmake, ninja, make, pkg-config
#   - yasm, nasm
#
# Usage:
#   export ANDROID_SDK_ROOT=~/Android/Sdk
#   cd project/
#   bash scripts/build_ffmpeg.sh
#
# Output: app/src/main/jniLibs/<abi>/*.so

set -euo pipefail

FFMPEG_VERSION="8.1.2"
FFMPEG_DIR="ffmpeg-${FFMPEG_VERSION}"
FFMPEG_ARCHIVE="${FFMPEG_DIR}.tar.xz"
FFMPEG_URL="https://ffmpeg.org/releases/${FFMPEG_ARCHIVE}"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
OUTPUT_DIR="${PROJECT_DIR}/app/src/main/jniLibs"

# Locate NDK
if [ -z "${ANDROID_SDK_ROOT:-}" ]; then
    echo "Error: ANDROID_SDK_ROOT is not set."
    echo "Usage: export ANDROID_SDK_ROOT=~/Android/Sdk"
    exit 1
fi

NDK_DIR="$(ls -d "${ANDROID_SDK_ROOT}/ndk/"* 2>/dev/null | sort -V | tail -1)"
if [ -z "${NDK_DIR}" ]; then
    echo "Error: No NDK found in ${ANDROID_SDK_ROOT}/ndk/"
    exit 1
fi
echo "Using NDK: ${NDK_DIR}"

TOOLCHAIN="${NDK_DIR}/toolchains/llvm/prebuilt/windows-x86_64"
SYSROOT="${TOOLCHAIN}/sysroot"
JOBS="$(nproc 2>/dev/null || echo 4)"

BUILD_ROOT="/home/nibiru/ffmpeg_build_tmp"
mkdir -p "${BUILD_ROOT}"

# Copy archive from project if it was already downloaded to avoid redownloads
if [ -f "${PROJECT_DIR}/${FFMPEG_ARCHIVE}" ]; then
    cp "${PROJECT_DIR}/${FFMPEG_ARCHIVE}" "${BUILD_ROOT}/"
fi

cd "${BUILD_ROOT}"

if [ ! -d "${FFMPEG_DIR}" ]; then
    if [ ! -f "${FFMPEG_ARCHIVE}" ]; then
        echo "Downloading FFmpeg ${FFMPEG_VERSION}..."
        curl -L -o "${FFMPEG_ARCHIVE}" "${FFMPEG_URL}"
    fi
    tar xf "${FFMPEG_ARCHIVE}"
fi

cd "${FFMPEG_DIR}"

# ── Build function ──────────────────────────────────────────────────────────
build_abi() {
    local arch="$1"
    local abi="$2"
    local api="$3"
    local target="$4"   # e.g. aarch64-linux-android / armv7a-linux-androideabi
    local cpu="$5"

    echo ""
    echo "━━━ Building for ${abi} ────────────────────────────────────────────"

    local prefix="${OUTPUT_DIR}/${abi}"
    mkdir -p "${prefix}"

    local cc="${TOOLCHAIN}/bin/${target}${api}-clang"
    local cxx="${TOOLCHAIN}/bin/${target}${api}-clang++"
    local ar="${TOOLCHAIN}/bin/llvm-ar.exe"
    local nm="${TOOLCHAIN}/bin/llvm-nm.exe"
    local ranlib="${TOOLCHAIN}/bin/llvm-ranlib.exe"
    local strip="${TOOLCHAIN}/bin/llvm-strip.exe"

    make distclean 2>/dev/null || true

    # Quick compiler sanity check
    echo "Testing compiler: ${cc}"
    echo 'int main(){return 0;}' | "${cc}" -x c - -o test_cc 2>&1 && echo "✅ Compiler works" || { echo "❌ Compiler failed"; "${cc}" -x c - -o test_cc -v 2>&1; return 1; }
    rm -f test_cc

    mkdir -p ffmpeg_tmp
    export TMPDIR="ffmpeg_tmp"

    ./configure \
        --prefix="${prefix}" \
        --target-os=android \
        --ln_s="cp -rf" \
        --arch="${arch}" \
        --cpu="${cpu}" \
        --enable-cross-compile \
        --cc="${cc}" \
        --cxx="${cxx}" \
        --ar="${ar}" \
        --nm="${nm}" \
        --ranlib="${ranlib}" \
        --strip="${strip}" \
        --extra-cflags="-O3 -fPIC" \
        --extra-ldflags="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384" \
        --enable-shared \
        --disable-static \
        --disable-programs \
        --disable-doc \
        --disable-htmlpages \
        --disable-manpages \
        --disable-podpages \
        --disable-txtpages \
        --enable-pic \
        --enable-avfilter \
        --enable-jni \
        --enable-mediacodec \
        --disable-gpl \
        --disable-nonfree \
        --enable-decoder=h264,hevc,av1,vp9,mpeg4,vp8 \
        --enable-decoder=h264_mediacodec,hevc_mediacodec,vp8_mediacodec,vp9_mediacodec,av1_mediacodec,mpeg4_mediacodec,mpeg2_mediacodec \
        --enable-decoder=aac,mp3,ac3,eac3,flac,opus,vorbis \
        --enable-bsf=h264_mp4toannexb,hevc_mp4toannexb \
        --enable-demuxer=mov,matroska,avi,flv,mkv,m4v,mp4 \
        --enable-parser=h264,hevc,aac,mpegaudio \
        --enable-muxer=image2,image2pipe \
        --enable-encoder=mjpeg,apng \
        --enable-protocol=file \
        --disable-ffplay \
        --disable-ffprobe \
        --disable-ffmpeg \
        --disable-debug \
        --disable-indevs \
        --disable-outdevs \
        --disable-stripping

    echo "Config done. Building..."
    make -j"${JOBS}"
    make install

    # Copy headers for CMake
    local cpp_include="${PROJECT_DIR}/app/src/main/cpp/ffmpeg_include"
    mkdir -p "${cpp_include}"
    cp -r "${prefix}/include/"* "${cpp_include}/" 2>/dev/null || true

    # Strip
    echo "Stripping..."
    for lib in "${prefix}/lib"/*.so; do
        "${strip}" "${lib}" 2>/dev/null || true
    done

    # Move libraries directly to prefix and clean up lib/include/share
    mv "${prefix}/lib"/*.so "${prefix}/" 2>/dev/null || true
    rm -rf "${prefix}/lib"
    rm -rf "${prefix}/include"
    rm -rf "${prefix}/share"

    # Verify 16 KB ELF page-size alignment (0x4000) on arm64-v8a
    if [ "${abi}" = "arm64-v8a" ]; then
        local readelf="${TOOLCHAIN}/bin/llvm-readelf.exe"
        if [ ! -x "${readelf}" ]; then readelf="${TOOLCHAIN}/bin/llvm-readelf"; fi
        for so in "${prefix}"/*.so; do
            if "${readelf}" -lW "${so}" | grep -E "^\s*LOAD" | grep -vq "0x4000"; then
                echo "ERROR: ${so} has LOAD segment without 0x4000 alignment!"
                "${readelf}" -lW "${so}" | grep "LOAD"
                return 1
            fi
        done
        echo "  OK: all ${abi} FFmpeg .so files are 16 KB aligned (0x4000)"
    fi

    echo "✅ ${abi} done — $(du -sh "${prefix}" | cut -f1)"
}

# ── Build both ABIs (API 26+ required for AMediaCodec / AHardwareBuffer) ─────
build_abi "aarch64" "arm64-v8a"  26 "aarch64-linux-android"    "armv8-a"
build_abi "armv7a"  "armeabi-v7a" 26 "armv7a-linux-androideabi" "armv7-a"

echo ""
echo "━━━ All builds complete ──────────────────────────────────────────────"
find "${OUTPUT_DIR}" -name "*.so" -type f | sort
echo "Total: $(find "${OUTPUT_DIR}" -name "*.so" | wc -l) .so files"
