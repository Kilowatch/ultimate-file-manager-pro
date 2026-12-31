#!/usr/bin/env bash
#
# Build FFmpeg 8.1.2 + static VideoLAN dav1d 1.6.0 (BSD-2-Clause, AOM Patent License 1.0)
# for Android (arm64-v8a + armeabi-v7a)
#
# Guarantees:
#   - LGPL-2.1-or-later (--disable-gpl --disable-nonfree) — zero GPL, zero nonfree
#   - dav1d 1.6.0 compiled statically (libdav1d.a) and linked into libavcodec.so with
#     -Wl,--exclude-libs,libdav1d.a so zero dav1d_* symbols are exported globally and
#     zero packaging collision occurs with avif-coder's bundled shared libdav1d.so
#   - Full ARM NEON assembly (-Denable_asm=true) + 8-bit SDR & 10-bit HDR (['8','16'])
#   - Mandatory 16 KB ELF page-size alignment (0x4000) on arm64-v8a
#   - Zero TEXTREL dynamic entries on both arm64-v8a and armeabi-v7a
#   - Preserves LIBAVCODEC_62 ABI and av_jni_set_java_vm for drop-in libmpv.so compatibility
#
# Prerequisites (WSL / Linux):
#   - Android NDK 28.x installed at $ANDROID_SDK_ROOT/ndk/28.x/
#   - clang, lld, make, pkg-config, curl, tar, python3, unzip (meson & ninja self-bootstrap)
#
# Usage:
#   export ANDROID_SDK_ROOT=~/Android/Sdk   # or /mnt/c/Users/<user>/AppData/Local/Android/Sdk
#   bash scripts/build_ffmpeg.sh
#
# Output: app/src/main/jniLibs/<abi>/*.so

set -euo pipefail

FFMPEG_VERSION="8.1.2"
DAV1D_VERSION="1.6.0"
FFMPEG_DIR="ffmpeg-${FFMPEG_VERSION}"
FFMPEG_ARCHIVE="${FFMPEG_DIR}.tar.xz"
FFMPEG_URL="https://ffmpeg.org/releases/${FFMPEG_ARCHIVE}"
DAV1D_DIR="dav1d-${DAV1D_VERSION}"
DAV1D_ARCHIVE="${DAV1D_DIR}.tar.bz2"
DAV1D_URL="https://code.videolan.org/videolan/dav1d/-/archive/${DAV1D_VERSION}/${DAV1D_ARCHIVE}"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
OUTPUT_DIR="${PROJECT_DIR}/app/src/main/jniLibs"

# Locate Android SDK & NDK
if [ -z "${ANDROID_SDK_ROOT:-}" ]; then
    if [ -d "${HOME}/Android/Sdk/ndk" ]; then
        ANDROID_SDK_ROOT="${HOME}/Android/Sdk"
    else
        WIN_SDK="$(ls -d /mnt/c/Users/*/AppData/Local/Android/Sdk/ndk 2>/dev/null | head -1 || true)"
        if [ -n "${WIN_SDK}" ]; then
            ANDROID_SDK_ROOT="$(dirname "${WIN_SDK}")"
        fi
    fi
fi

if [ -z "${ANDROID_SDK_ROOT:-}" ] || [ ! -d "${ANDROID_SDK_ROOT}/ndk" ]; then
    echo "Error: ANDROID_SDK_ROOT is not set and no Android NDK was auto-detected."
    echo "Usage: export ANDROID_SDK_ROOT=~/Android/Sdk"
    exit 1
fi

NDK_DIR="$(ls -d "${ANDROID_SDK_ROOT}/ndk/"* 2>/dev/null | sort -V | tail -1)"
if [ -z "${NDK_DIR}" ] || [ ! -d "${NDK_DIR}" ]; then
    echo "Error: No NDK found in ${ANDROID_SDK_ROOT}/ndk/"
    exit 1
fi
echo "Using NDK: ${NDK_DIR}"

# Detect host prebuilt toolchain (Linux native or Windows under WSL)
if [ -d "${NDK_DIR}/toolchains/llvm/prebuilt/linux-x86_64" ]; then
    TOOLCHAIN="${NDK_DIR}/toolchains/llvm/prebuilt/linux-x86_64"
    EXE_EXT=""
elif [ -d "${NDK_DIR}/toolchains/llvm/prebuilt/windows-x86_64" ]; then
    TOOLCHAIN="${NDK_DIR}/toolchains/llvm/prebuilt/windows-x86_64"
    EXE_EXT=".exe"
else
    echo "Error: Could not locate LLVM prebuilt toolchain in ${NDK_DIR}"
    exit 1
fi

for tool in clang pkg-config curl tar python3 unzip make; do
    if ! command -v "${tool}" >/dev/null 2>&1; then
        echo "Error: Required build tool '${tool}' not found in PATH."
        exit 1
    fi
done

JOBS="$(nproc 2>/dev/null || echo 4)"
BUILD_ROOT="${HOME}/.cache/ufm_ffmpeg_build"
TOOLS_DIR="${BUILD_ROOT}/tools"
mkdir -p "${BUILD_ROOT}" "${TOOLS_DIR}"
export PATH="${TOOLS_DIR}:${PATH}"

# Reuse existing meson/ninja from ufm_mpv_build if present, else self-bootstrap
if [ -d "${HOME}/.cache/ufm_mpv_build/tools" ]; then
    export PATH="${HOME}/.cache/ufm_mpv_build/tools:${PATH}"
fi
if ! command -v meson >/dev/null 2>&1; then
    echo "Bootstrapping meson 1.7.2 into ${TOOLS_DIR}..."
    if [ ! -d "${TOOLS_DIR}/meson-src" ]; then
        curl -fL -o "${TOOLS_DIR}/meson.tar.gz" "https://github.com/mesonbuild/meson/releases/download/1.7.2/meson-1.7.2.tar.gz"
        mkdir -p "${TOOLS_DIR}/meson-src"
        tar -xf "${TOOLS_DIR}/meson.tar.gz" -C "${TOOLS_DIR}/meson-src" --strip-components=1
    fi
    printf '#!/usr/bin/env bash\nexec python3 "%s/meson-src/meson.py" "$@"\n' "${TOOLS_DIR}" > "${TOOLS_DIR}/meson"
    chmod +x "${TOOLS_DIR}/meson"
fi
if ! command -v ninja >/dev/null 2>&1; then
    echo "Bootstrapping ninja 1.12.1 into ${TOOLS_DIR}..."
    curl -fL -o "${TOOLS_DIR}/ninja.zip" "https://github.com/ninja-build/ninja/releases/download/v1.12.1/ninja-linux.zip"
    unzip -qo "${TOOLS_DIR}/ninja.zip" -d "${TOOLS_DIR}"
    chmod +x "${TOOLS_DIR}/ninja"
fi

# Copy FFmpeg archive from project if already downloaded
if [ -f "${PROJECT_DIR}/${FFMPEG_ARCHIVE}" ] && [ ! -f "${BUILD_ROOT}/${FFMPEG_ARCHIVE}" ]; then
    cp "${PROJECT_DIR}/${FFMPEG_ARCHIVE}" "${BUILD_ROOT}/"
fi

cd "${BUILD_ROOT}"

if [ ! -d "${FFMPEG_DIR}" ]; then
    if [ ! -f "${FFMPEG_ARCHIVE}" ]; then
        echo "Downloading FFmpeg ${FFMPEG_VERSION}..."
        curl -fL -o "${FFMPEG_ARCHIVE}" "${FFMPEG_URL}"
    fi
    tar xf "${FFMPEG_ARCHIVE}"
fi

if [ ! -d "${DAV1D_DIR}" ]; then
    if [ ! -f "${DAV1D_ARCHIVE}" ]; then
        echo "Downloading VideoLAN dav1d ${DAV1D_VERSION}..."
        curl -fL -o "${DAV1D_ARCHIVE}" "${DAV1D_URL}"
    fi
    tar xf "${DAV1D_ARCHIVE}"
fi

# ── Build function ──────────────────────────────────────────────────────────
build_abi() {
    local arch="$1"
    local abi="$2"
    local api="$3"
    local target="$4"      # e.g. aarch64-linux-android / armv7a-linux-androideabi
    local cpu="$5"         # e.g. armv8-a / armv7-a
    local cpu_family="$6"  # e.g. aarch64 / arm

    echo ""
    echo "━━━ Building dav1d ${DAV1D_VERSION} + FFmpeg ${FFMPEG_VERSION} for ${abi} ━━━"

    local prefix="${OUTPUT_DIR}/${abi}"
    local dav1d_stage="${BUILD_ROOT}/dav1d-stage-${abi}"
    local dav1d_build="${BUILD_ROOT}/dav1d-build-${abi}"
    local cross_file="${BUILD_ROOT}/cross-dav1d-${abi}.ini"
    mkdir -p "${prefix}" "${dav1d_stage}"

    local ndk_sysroot="${TOOLCHAIN}/sysroot"
    local ndk_clang_rt
    ndk_clang_rt="$(ls -d "${TOOLCHAIN}/lib/clang/"*/lib/linux 2>/dev/null | sort -V | tail -1)"
    local ndk_triple_base="${ndk_sysroot}/usr/lib/${target}"
    # armv7a target uses arm-linux-androideabi inside sysroot/usr/lib
    if [ ! -d "${ndk_triple_base}" ] && [ "${cpu_family}" = "arm" ]; then
        ndk_triple_base="${ndk_sysroot}/usr/lib/arm-linux-androideabi"
    fi
    local ndk_triple_lib="${ndk_triple_base}/${api}"
    local rt_arch="aarch64"
    if [ "${cpu_family}" = "arm" ]; then
        rt_arch="arm"
    fi

    # Wrapper scripts using native clang + NDK sysroot (works seamlessly on WSL 1 & Linux)
    local cc="${BUILD_ROOT}/cc-${abi}.sh"
    local cxx="${BUILD_ROOT}/cxx-${abi}.sh"
    cat > "${cc}" <<EOF
#!/usr/bin/env bash
exec clang --target=${target}${api} --sysroot="${ndk_sysroot}" -Wno-unused-command-line-argument "\$@"
EOF
    cat > "${cxx}" <<EOF
#!/usr/bin/env bash
exec clang++ --target=${target}${api} --sysroot="${ndk_sysroot}" -stdlib=libc++ -Wno-unused-command-line-argument "\$@"
EOF
    chmod +x "${cc}" "${cxx}"

    local ar="ar"
    local nm="nm"
    local ranlib="ranlib"
    local readelf="readelf"
    if command -v llvm-ar >/dev/null 2>&1; then ar="llvm-ar"; fi
    if command -v llvm-nm >/dev/null 2>&1; then nm="llvm-nm"; fi
    if command -v llvm-ranlib >/dev/null 2>&1; then ranlib="llvm-ranlib"; fi
    if command -v llvm-readelf >/dev/null 2>&1; then readelf="llvm-readelf"; fi

    local ndk_strip="${TOOLCHAIN}/bin/llvm-strip${EXE_EXT}"
    if [ ! -x "${ndk_strip}" ]; then
        ndk_strip="$(command -v llvm-strip || command -v strip || echo true)"
    fi

    local common_link_flags="-fuse-ld=lld -nodefaultlibs -L${ndk_triple_lib} -L${ndk_triple_base} -L${ndk_clang_rt} -L${ndk_clang_rt}/${rt_arch} -lclang_rt.builtins-${rt_arch}-android -lunwind -lc -lm -ldl -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"

    # Quick compiler + linker sanity check
    echo "Testing compiler: ${cc}"
    echo 'int main(){return 0;}' | "${cc}" -x c - ${common_link_flags} -o "${BUILD_ROOT}/test_cc_${abi}" 2>&1 \
        && echo "  OK: compiler & linker work" \
        || { echo "  ERROR: compiler sanity check failed"; return 1; }
    rm -f "${BUILD_ROOT}/test_cc_${abi}"

    # ── 1. Build static VideoLAN dav1d 1.6.0 (BSD-2-Clause) ─────────────────
    cat > "${cross_file}" <<EOF
[binaries]
c = '${cc}'
ar = '${ar}'
strip = 'true'
pkg-config = 'pkg-config'

[built-in options]
c_args = ['-O3', '-fPIC']
c_link_args = ['-fuse-ld=lld', '-nodefaultlibs', '-L${ndk_triple_lib}', '-L${ndk_triple_base}', '-L${ndk_clang_rt}', '-L${ndk_clang_rt}/${rt_arch}', '-lclang_rt.builtins-${rt_arch}-android', '-lunwind', '-lc', '-lm', '-ldl', '-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384']

[host_machine]
system = 'android'
cpu_family = '${cpu_family}'
cpu = '${cpu}'
endian = 'little'
EOF

    if [ ! -f "${dav1d_stage}/lib/libdav1d.a" ]; then
        echo "Building static dav1d ${DAV1D_VERSION} for ${abi}..."
        rm -rf "${dav1d_build}"
        meson setup "${dav1d_build}" "${BUILD_ROOT}/${DAV1D_DIR}" \
            --cross-file "${cross_file}" \
            --prefix="${dav1d_stage}" \
            --default-library=static \
            --buildtype=release \
            -Denable_asm=true \
            -Dbitdepths="['8','16']" \
            -Denable_tools=false \
            -Denable_tests=false \
            -Denable_examples=false \
            -Denable_docs=false
        ninja -C "${dav1d_build}" -j"${JOBS}" install
    fi

    # Android NDK provides pthreads in libc (no libpthread.so)
    if [ -f "${dav1d_stage}/lib/pkgconfig/dav1d.pc" ]; then
        sed -i 's/-lpthread//g; s/-pthread//g' "${dav1d_stage}/lib/pkgconfig/dav1d.pc"
    fi

    # ── 2. Build FFmpeg 8.1.2 (LGPL-2.1-or-later) with static libdav1d ──────
    cd "${BUILD_ROOT}/${FFMPEG_DIR}"
    make distclean 2>/dev/null || true

    mkdir -p ffmpeg_tmp
    export TMPDIR="${BUILD_ROOT}/${FFMPEG_DIR}/ffmpeg_tmp"
    export PKG_CONFIG_LIBDIR="${dav1d_stage}/lib/pkgconfig"
    export PKG_CONFIG_PATH="${dav1d_stage}/lib/pkgconfig"

    local ffmpeg_install="${BUILD_ROOT}/ffmpeg-install-${abi}"
    rm -rf "${ffmpeg_install}"

    ./configure \
        --prefix="${ffmpeg_install}" \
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
        --strip="true" \
        --pkg-config="pkg-config" \
        --pkg-config-flags="--static" \
        --extra-cflags="-O3 -fPIC -I${dav1d_stage}/include" \
        --extra-ldflags="${common_link_flags} -L${dav1d_stage}/lib -Wl,--exclude-libs,libdav1d.a" \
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
        --enable-libdav1d \
        --disable-gpl \
        --disable-nonfree \
        --enable-decoder=h264,hevc,av1,libdav1d,vp9,mpeg4,vp8 \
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

    echo "Config done. Building FFmpeg for ${abi}..."
    make -j"${JOBS}"
    make install

    # Copy headers for CMake
    local cpp_include="${PROJECT_DIR}/app/src/main/cpp/ffmpeg_include"
    mkdir -p "${cpp_include}"
    cp -r "${ffmpeg_install}/include/"* "${cpp_include}/" 2>/dev/null || true

    # Copy shared libs into app/src/main/jniLibs/<abi>/ and strip them in-place
    for so in "${ffmpeg_install}/lib"/lib*.so; do
        cp -f "${so}" "${prefix}/$(basename "${so}")"
    done

    echo "Stripping FFmpeg .so files for ${abi}..."
    (
        cd "${prefix}"
        for so in libavcodec.so libavdevice.so libavfilter.so libavformat.so libavutil.so libswresample.so libswscale.so; do
            if [ -f "${so}" ]; then
                "${ndk_strip}" "${so}"
            fi
        done
    )

    # ── 3. Mandatory Post-Build ELF & Symbol Verification ───────────────────
    local ffmpeg_sos=("${prefix}/libavcodec.so" "${prefix}/libavdevice.so" "${prefix}/libavfilter.so" "${prefix}/libavformat.so" "${prefix}/libavutil.so" "${prefix}/libswresample.so" "${prefix}/libswscale.so")

    # 3a. Verify 16 KB ELF page-size alignment (0x4000) on arm64-v8a
    if [ "${abi}" = "arm64-v8a" ]; then
        for so in "${ffmpeg_sos[@]}"; do
            if "${readelf}" -lW "${so}" | grep -E "^\s*LOAD" | grep -vq "0x4000"; then
                echo "ERROR: ${so} has LOAD segment without 0x4000 alignment!"
                "${readelf}" -lW "${so}" | grep "LOAD"
                return 1
            fi
        done
        echo "  OK: all ${abi} FFmpeg .so files are 16 KB aligned (0x4000)"
    fi

    # 3b. Verify zero TEXTREL on both ABIs (Google Play / Android API 23+ requirement)
    for so in "${ffmpeg_sos[@]}"; do
        if "${readelf}" -dW "${so}" | grep -q "TEXTREL"; then
            echo "ERROR: ${so} contains TEXTREL!"
            "${readelf}" -dW "${so}" | grep "TEXTREL"
            return 1
        fi
    done
    echo "  OK: all ${abi} FFmpeg .so files have zero TEXTREL"

    # 3c. Verify zero global dav1d_* dynamic exports in libavcodec.so (prevents clash with avif-coder's libdav1d.so)
    if "${readelf}" --dyn-syms -W "${prefix}/libavcodec.so" | grep -E "GLOBAL.*dav1d_" | grep -qv "UND"; then
        echo "ERROR: libavcodec.so (${abi}) exports global dav1d_* symbols!"
        "${readelf}" --dyn-syms -W "${prefix}/libavcodec.so" | grep "dav1d_"
        return 1
    fi
    echo "  OK: libavcodec.so (${abi}) exports zero global dav1d_* symbols"

    # 3d. Verify libdav1d decoder is compiled in & av_jni_set_java_vm is intact
    if ! grep -qa "libdav1d" "${prefix}/libavcodec.so"; then
        echo "ERROR: libdav1d decoder string not found in libavcodec.so (${abi})!"
        return 1
    fi
    if ! "${readelf}" --dyn-syms -W "${prefix}/libavcodec.so" | grep "av_jni_set_java_vm" >/dev/null; then
        echo "ERROR: av_jni_set_java_vm missing from libavcodec.so (${abi})!"
        return 1
    fi
    echo "  OK: libdav1d compiled in and av_jni_set_java_vm intact (${abi})"

    echo "Done ${abi} — libavcodec.so size: $(du -sh "${prefix}/libavcodec.so" | cut -f1)"
}

# ── Build requested ABIs (default: both arm64-v8a and armeabi-v7a, API 26+) ──
BUILD_ABIS="${BUILD_ABIS:-arm64-v8a armeabi-v7a}"
for target_abi in ${BUILD_ABIS}; do
    case "${target_abi}" in
        arm64-v8a)
            build_abi "aarch64" "arm64-v8a"   26 "aarch64-linux-android"    "armv8-a" "aarch64"
            ;;
        armeabi-v7a)
            build_abi "armv7a"  "armeabi-v7a" 26 "armv7a-linux-androideabi" "armv7-a" "arm"
            ;;
        *)
            echo "Error: Unsupported ABI '${target_abi}' (expected arm64-v8a or armeabi-v7a)"
            exit 1
            ;;
    esac
done

echo ""
echo "━━━ All builds complete ──────────────────────────────────────────────"
ls -lh "${OUTPUT_DIR}/arm64-v8a/"lib*.so "${OUTPUT_DIR}/armeabi-v7a/"lib*.so
