#!/usr/bin/env bash
#
# Build libass 0.17.5 (ISC) + libplacebo 7.351.0 (LGPL-2.1) + libmpv 0.41.0 (LGPL-2.1+, -Dgpl=false)
# for Android (arm64-v8a + armeabi-v7a), dynamically linked against UFM's existing
# FFmpeg 8.1.2 shared libraries in app/src/main/jniLibs/<abi>/libav*.so.
#
# Guarantees:
#   - Zero --enable-nonfree components; LGPL-2.1+ / ISC (100% compatible with UFM GPLv3 & Google Play)
#   - Mandatory 16 KB ELF page-size alignment (-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384)
#   - Reuses existing FFmpeg 8.1.2 .so binaries (no duplicate FFmpeg bloat)
#   - Verifies all LOAD segments have Align = 0x4000 via llvm-readelf
#
# Prerequisites (WSL / Linux):
#   - Android NDK 28.x installed at $ANDROID_SDK_ROOT/ndk/28.x/
#   - meson, ninja, cmake, pkg-config, curl, tar, python3, git
#
# Usage:
#   export ANDROID_SDK_ROOT=~/Android/Sdk
#   bash scripts/build_mpv_android.sh
#
# Output:
#   app/src/main/jniLibs/<abi>/libmpv.so
#   app/src/main/jniLibs/<abi>/libass.so
#   app/src/main/cpp/mpv_include/mpv/*.h

set -euo pipefail

FREETYPE_VERSION="2.13.3"
FRIBIDI_VERSION="1.0.16"
HARFBUZZ_VERSION="10.4.0"
LIBASS_VERSION="0.17.5"
LIBPLACEBO_VERSION="7.351.0"
MPV_VERSION="0.41.0"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
OUTPUT_DIR="${PROJECT_DIR}/app/src/main/jniLibs"
FFMPEG_INCLUDE_DIR="${PROJECT_DIR}/app/src/main/cpp/ffmpeg_include"
MPV_INCLUDE_OUT="${PROJECT_DIR}/app/src/main/cpp/mpv_include"

# Locate Android SDK & NDK
ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-${HOME}/Android/Sdk}"
NDK_DIR="$(ls -d "${ANDROID_SDK_ROOT}/ndk/"* 2>/dev/null | sort -V | tail -1)"
if [ -z "${NDK_DIR}" ] || [ ! -d "${NDK_DIR}" ]; then
    echo "Error: No Android NDK found in ${ANDROID_SDK_ROOT}/ndk/"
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

for tool in pkg-config curl tar python3 unzip; do
    if ! command -v "${tool}" >/dev/null 2>&1; then
        echo "Error: Required build tool '${tool}' not found in PATH."
        exit 1
    fi
done

JOBS="$(nproc 2>/dev/null || echo 4)"
BUILD_ROOT="${HOME}/.cache/ufm_mpv_build"
SRC_DIR="${BUILD_ROOT}/src"
TOOLS_DIR="${BUILD_ROOT}/tools"
mkdir -p "${SRC_DIR}" "${TOOLS_DIR}" "${MPV_INCLUDE_OUT}"
chmod 700 "${BUILD_ROOT}" "${TOOLS_DIR}"
export PATH="${TOOLS_DIR}:${PATH}"

# Self-bootstrap meson & ninja into ${TOOLS_DIR} if not installed system-wide
if ! command -v meson >/dev/null 2>&1; then
    echo "Bootstrapping meson into ${TOOLS_DIR}..."
    if [ ! -d "${TOOLS_DIR}/meson-src" ]; then
        curl -fL -o "${TOOLS_DIR}/meson.tar.gz" "https://github.com/mesonbuild/meson/releases/download/1.7.2/meson-1.7.2.tar.gz"
        mkdir -p "${TOOLS_DIR}/meson-src"
        tar -xf "${TOOLS_DIR}/meson.tar.gz" -C "${TOOLS_DIR}/meson-src" --strip-components=1
    fi
    printf '#!/usr/bin/env bash\nexec python3 "%s/meson-src/meson.py" "$@"\n' "${TOOLS_DIR}" > "${TOOLS_DIR}/meson"
    chmod +x "${TOOLS_DIR}/meson"
fi
if ! command -v ninja >/dev/null 2>&1; then
    echo "Bootstrapping ninja into ${TOOLS_DIR}..."
    curl -fL -o "${TOOLS_DIR}/ninja.zip" "https://github.com/ninja-build/ninja/releases/download/v1.12.1/ninja-linux.zip"
    unzip -qo "${TOOLS_DIR}/ninja.zip" -d "${TOOLS_DIR}"
    chmod +x "${TOOLS_DIR}/ninja"
fi
if [ ! -d "${TOOLS_DIR}/glad-src" ]; then
    echo "Bootstrapping glad 2.0.8 (Python) into ${TOOLS_DIR}..."
    curl -fL -o "${TOOLS_DIR}/glad.tar.gz" "https://github.com/Dav1dde/glad/archive/refs/tags/v2.0.8.tar.gz"
    mkdir -p "${TOOLS_DIR}/glad-src"
    tar -xf "${TOOLS_DIR}/glad.tar.gz" -C "${TOOLS_DIR}/glad-src" --strip-components=1
fi
export PYTHONPATH="${TOOLS_DIR}/glad-src:${PYTHONPATH:-}"

download_and_extract() {
    local name="$1"
    local url="$2"
    local archive="${SRC_DIR}/$(basename "${url}")"
    local dir="${SRC_DIR}/${name}"
    if [ ! -d "${dir}" ]; then
        if [ ! -f "${archive}" ]; then
            echo "Downloading ${name}..."
            curl -fL -o "${archive}" "${url}"
        fi
        mkdir -p "${dir}"
        tar -xf "${archive}" -C "${dir}" --strip-components=1
    fi
}

download_and_extract "freetype-${FREETYPE_VERSION}" \
    "https://download.savannah.gnu.org/releases/freetype/freetype-${FREETYPE_VERSION}.tar.xz"
download_and_extract "fribidi-${FRIBIDI_VERSION}" \
    "https://github.com/fribidi/fribidi/releases/download/v${FRIBIDI_VERSION}/fribidi-${FRIBIDI_VERSION}.tar.xz"
download_and_extract "harfbuzz-${HARFBUZZ_VERSION}" \
    "https://github.com/harfbuzz/harfbuzz/releases/download/${HARFBUZZ_VERSION}/harfbuzz-${HARFBUZZ_VERSION}.tar.xz"
download_and_extract "libass-${LIBASS_VERSION}" \
    "https://github.com/libass/libass/releases/download/${LIBASS_VERSION}/libass-${LIBASS_VERSION}.tar.xz"
download_and_extract "libplacebo-${LIBPLACEBO_VERSION}" \
    "https://code.videolan.org/videolan/libplacebo/-/archive/v${LIBPLACEBO_VERSION}/libplacebo-v${LIBPLACEBO_VERSION}.tar.gz"
if [ ! -f "${SRC_DIR}/libplacebo-${LIBPLACEBO_VERSION}/3rdparty/fast_float/include/fast_float/fast_float.h" ]; then
    echo "Downloading fast_float header-only library for libplacebo..."
    mkdir -p "${SRC_DIR}/libplacebo-${LIBPLACEBO_VERSION}/3rdparty/fast_float"
    curl -fL -o "${SRC_DIR}/fast_float.tar.gz" "https://github.com/fastfloat/fast_float/archive/refs/tags/v8.0.0.tar.gz"
    tar -xf "${SRC_DIR}/fast_float.tar.gz" -C "${SRC_DIR}/libplacebo-${LIBPLACEBO_VERSION}/3rdparty/fast_float" --strip-components=1
fi
if [ ! -f "${SRC_DIR}/vk.xml" ]; then
    echo "Downloading Vulkan registry vk.xml (1.3.275) for libplacebo..."
    curl -fL -o "${SRC_DIR}/vk.xml" "https://raw.githubusercontent.com/KhronosGroup/Vulkan-Headers/v1.3.275/registry/vk.xml"
fi
# Python 3.14 ElementTree.__init__ rejects an ElementTree instance; pass .getroot() instead
sed -i 's/VkXML(ET.parse(xmlfile))/VkXML(ET.parse(xmlfile).getroot())/' \
    "${SRC_DIR}/libplacebo-${LIBPLACEBO_VERSION}/src/vulkan/utils_gen.py"
download_and_extract "mpv-${MPV_VERSION}" \
    "https://github.com/mpv-player/mpv/archive/refs/tags/v${MPV_VERSION}.tar.gz"

# Generate synthetic pkg-config files pointing to UFM's existing FFmpeg 8.1.2 .so files
write_ffmpeg_pc() {
    local pc_dir="$1"
    local abi="$2"
    local lib_dir="${OUTPUT_DIR}/${abi}"
    mkdir -p "${pc_dir}"

    cat > "${pc_dir}/libavutil.pc" <<EOF
prefix=${lib_dir}
libdir=${lib_dir}
includedir=${FFMPEG_INCLUDE_DIR}
Name: libavutil
Description: FFmpeg utility library (UFM bundled)
Version: 60.26.102
Libs: -L\${libdir} -lavutil -lm
Cflags: -I\${includedir}
EOF
    cat > "${pc_dir}/libswresample.pc" <<EOF
prefix=${lib_dir}
libdir=${lib_dir}
includedir=${FFMPEG_INCLUDE_DIR}
Name: libswresample
Description: FFmpeg audio resampling library (UFM bundled)
Version: 6.2.100
Requires.private: libavutil
Libs: -L\${libdir} -lswresample -lm
Cflags: -I\${includedir}
EOF
    cat > "${pc_dir}/libswscale.pc" <<EOF
prefix=${lib_dir}
libdir=${lib_dir}
includedir=${FFMPEG_INCLUDE_DIR}
Name: libswscale
Description: FFmpeg image scaling library (UFM bundled)
Version: 9.2.100
Requires.private: libavutil
Libs: -L\${libdir} -lswscale -lm
Cflags: -I\${includedir}
EOF
    cat > "${pc_dir}/libavcodec.pc" <<EOF
prefix=${lib_dir}
libdir=${lib_dir}
includedir=${FFMPEG_INCLUDE_DIR}
Name: libavcodec
Description: FFmpeg codec library (UFM bundled)
Version: 62.28.102
Requires.private: libswresample, libavutil
Libs: -L\${libdir} -lavcodec -lm -lz
Cflags: -I\${includedir}
EOF
    cat > "${pc_dir}/libavformat.pc" <<EOF
prefix=${lib_dir}
libdir=${lib_dir}
includedir=${FFMPEG_INCLUDE_DIR}
Name: libavformat
Description: FFmpeg container format library (UFM bundled)
Version: 62.12.100
Requires.private: libavcodec, libswresample, libavutil
Libs: -L\${libdir} -lavformat -lm -lz
Cflags: -I\${includedir}
EOF
    cat > "${pc_dir}/libavfilter.pc" <<EOF
prefix=${lib_dir}
libdir=${lib_dir}
includedir=${FFMPEG_INCLUDE_DIR}
Name: libavfilter
Description: FFmpeg audio/video filtering library (UFM bundled)
Version: 11.14.100
Requires.private: libswscale, libavformat, libavcodec, libswresample, libavutil
Libs: -L\${libdir} -lavfilter -lm
Cflags: -I\${includedir}
EOF
}

build_abi() {
    local abi="$1"
    local cpu_family="$2"
    local cpu="$3"
    local target="$4"
    local api="26"

    echo ""
    echo "━━━ Building libass + libplacebo + libmpv for ${abi} ━━━"

    local stage="${BUILD_ROOT}/stage/${abi}"
    local pc_dir="${stage}/lib/pkgconfig"
    local cross_file="${BUILD_ROOT}/cross-${abi}.ini"
    mkdir -p "${stage}/lib/pkgconfig" "${stage}/include"

    write_ffmpeg_pc "${pc_dir}" "${abi}"

    local ndk_sysroot="${TOOLCHAIN}/sysroot"
    local ndk_clang_rt="$(ls -d "${TOOLCHAIN}/lib/clang/"*/lib/linux 2>/dev/null | sort -V | tail -1)"
    local ndk_triple_lib="${ndk_sysroot}/usr/lib/${target}/${api}"
    local ndk_triple_base="${ndk_sysroot}/usr/lib/${target}"
    local rt_arch="aarch64"
    if [ "${cpu_family}" = "arm" ]; then
        rt_arch="arm"
    fi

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
    local strip="true"
    local readelf="readelf"
    if command -v llvm-ar >/dev/null 2>&1; then ar="llvm-ar"; fi
    if command -v llvm-strip >/dev/null 2>&1; then strip="llvm-strip"; fi
    if command -v llvm-readelf >/dev/null 2>&1; then readelf="llvm-readelf"; fi

    cat > "${cross_file}" <<EOF
[binaries]
c = '${cc}'
cpp = '${cxx}'
ar = '${ar}'
strip = '${strip}'
pkg-config = 'pkg-config'

[built-in options]
c_args = ['-O2', '-fPIC', '-I${stage}/include', '-I${FFMPEG_INCLUDE_DIR}', '-DVK_API_VERSION_1_4=0x00404000']
cpp_args = ['-O2', '-fPIC', '-I${stage}/include', '-I${FFMPEG_INCLUDE_DIR}']
c_link_args = ['-fuse-ld=lld', '-nodefaultlibs', '-L${ndk_triple_lib}', '-L${ndk_triple_base}', '-L${ndk_clang_rt}', '-L${ndk_clang_rt}/${rt_arch}', '-L${stage}/lib', '-L${OUTPUT_DIR}/${abi}', '-lc++_static', '-lc++abi', '-lclang_rt.builtins-${rt_arch}-android', '-lunwind', '-lc', '-lm', '-ldl', '-Wl,--exclude-libs,libc++_static.a', '-Wl,--exclude-libs,libc++abi.a', '-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384']
cpp_link_args = ['-fuse-ld=lld', '-nodefaultlibs', '-L${ndk_triple_lib}', '-L${ndk_triple_base}', '-L${ndk_clang_rt}', '-L${ndk_clang_rt}/${rt_arch}', '-L${stage}/lib', '-L${OUTPUT_DIR}/${abi}', '-lc++_static', '-lc++abi', '-lclang_rt.builtins-${rt_arch}-android', '-lunwind', '-lc', '-lm', '-ldl', '-Wl,--exclude-libs,libc++_static.a', '-Wl,--exclude-libs,libc++abi.a', '-Wl,-z,max-page-size=16384', '-Wl,-z,common-page-size=16384']

[host_machine]
system = 'android'
cpu_family = '${cpu_family}'
cpu = '${cpu}'
endian = 'little'
EOF

    export PKG_CONFIG_LIBDIR="${pc_dir}"
    export PKG_CONFIG_PATH="${pc_dir}"

    # 1. FreeType (static)
    if [ ! -f "${pc_dir}/freetype2.pc" ]; then
        meson setup "${BUILD_ROOT}/b-freetype-${abi}" "${SRC_DIR}/freetype-${FREETYPE_VERSION}" \
            --cross-file "${cross_file}" --prefix "${stage}" --default-library=static --buildtype=release \
            -Dharfbuzz=disabled -Dpng=disabled -Dbzip2=disabled -Dbrotli=disabled -Dzlib=system --wipe
        ninja -C "${BUILD_ROOT}/b-freetype-${abi}" -j"${JOBS}" install
    fi

    # 2. FriBidi (static)
    if [ ! -f "${pc_dir}/fribidi.pc" ]; then
        meson setup "${BUILD_ROOT}/b-fribidi-${abi}" "${SRC_DIR}/fribidi-${FRIBIDI_VERSION}" \
            --cross-file "${cross_file}" --prefix "${stage}" --default-library=static --buildtype=release \
            -Ddocs=false -Dtests=false -Dbin=false --wipe
        ninja -C "${BUILD_ROOT}/b-fribidi-${abi}" -j"${JOBS}" install
    fi

    # 3. HarfBuzz (static)
    if [ ! -f "${pc_dir}/harfbuzz.pc" ]; then
        meson setup "${BUILD_ROOT}/b-harfbuzz-${abi}" "${SRC_DIR}/harfbuzz-${HARFBUZZ_VERSION}" \
            --cross-file "${cross_file}" --prefix "${stage}" --default-library=static --buildtype=release \
            -Dtests=disabled -Ddocs=disabled -Dbenchmark=disabled -Dcairo=disabled -Dglib=disabled \
            -Dgobject=disabled -Dicu=disabled -Dfreetype=enabled --wipe
        ninja -C "${BUILD_ROOT}/b-harfbuzz-${abi}" -j"${JOBS}" install
    fi

    # 4. libass 0.17.5 (shared, ISC, embeds static freetype/fribidi/harfbuzz)
    if [ ! -f "${pc_dir}/libass.pc" ]; then
        meson setup "${BUILD_ROOT}/b-libass-${abi}" "${SRC_DIR}/libass-${LIBASS_VERSION}" \
            --cross-file "${cross_file}" --prefix "${stage}" --default-library=shared --buildtype=release \
            -Dfontconfig=disabled -Ddirectwrite=disabled -Dcoretext=disabled -Drequire-system-font-provider=false \
            -Dasm=disabled -Dtest=disabled -Dcompare=disabled -Dprofile=disabled -Dfuzz=disabled --wipe
        ninja -C "${BUILD_ROOT}/b-libass-${abi}" -j"${JOBS}" install
    fi

    # 4b. shaderc (static, Apache-2.0, built from Android NDK third_party/shaderc for libplacebo Vulkan)
    if [ ! -f "${pc_dir}/shaderc.pc" ]; then
        echo "Building static shaderc for ${abi} from NDK..."
        local shaderc_src="${NDK_DIR}/sources/third_party/shaderc"
        local shaderc_out="${BUILD_ROOT}/b-shaderc-${abi}"
        local ndk_build="${NDK_DIR}/ndk-build${EXE_EXT}"
        local shaderc_src_arg="${shaderc_src}"
        local shaderc_out_arg="${shaderc_out}"
        if [ -x "${NDK_DIR}/ndk-build.cmd" ] && [ -n "${EXE_EXT}" ] && command -v cmd.exe >/dev/null 2>&1; then
            # Use a Windows-native temp dir so ndk-build.cmd / clang++.exe never receive \\wsl.localhost UNC paths
            shaderc_out="/mnt/c/Windows/Temp/ufm_shaderc_${abi}"
            mkdir -p "${shaderc_out}/obj" "${shaderc_out}/libs"
            local ndk_build_win
            ndk_build_win="$(wslpath -w "${NDK_DIR}/ndk-build.cmd")"
            shaderc_src_arg="$(wslpath -w "${shaderc_src}")"
            shaderc_out_arg="$(wslpath -w "${shaderc_out}")"
            cmd.exe /c "${ndk_build_win}" -j"${JOBS}" \
                NDK_PROJECT_PATH=null \
                APP_BUILD_SCRIPT="${shaderc_src_arg}\\Android.mk" \
                NDK_OUT="${shaderc_out_arg}\\obj" \
                NDK_APP_LIBS_OUT="${shaderc_out_arg}\\libs" \
                APP_STL=c++_static \
                APP_PLATFORM="android-${api}" \
                APP_ABI="${abi}" \
                libshaderc_combined || true
        else
            mkdir -p "${shaderc_out}/obj" "${shaderc_out}/libs"
            "${ndk_build}" -j"${JOBS}" \
                NDK_PROJECT_PATH=null \
                APP_BUILD_SCRIPT="${shaderc_src_arg}/Android.mk" \
                NDK_OUT="${shaderc_out_arg}/obj" \
                NDK_APP_LIBS_OUT="${shaderc_out_arg}/libs" \
                APP_STL=c++_static \
                APP_PLATFORM="android-${api}" \
                APP_ABI="${abi}" \
                libshaderc_combined || true
        fi
        for req_a in libshaderc.a libshaderc_util.a libglslang.a libHLSL.a libOGLCompiler.a libOSDependent.a libSPIRV.a libSPIRV-Tools.a libSPIRV-Tools-opt.a; do
            if [ ! -f "${shaderc_out}/obj/local/${abi}/${req_a}" ]; then
                echo "ERROR: Missing ${shaderc_out}/obj/local/${abi}/${req_a}"
                exit 1
            fi
        done
        cp -f "${shaderc_out}/obj/local/${abi}/"*.a "${stage}/lib/"
        mkdir -p "${stage}/include/shaderc"
        cp -f "${shaderc_src}/libshaderc/include/shaderc/"*.h "${stage}/include/shaderc/"
        cp -f "${shaderc_src}/libshaderc/include/shaderc/"*.hpp "${stage}/include/shaderc/"
        cat > "${pc_dir}/shaderc.pc" <<EOF
prefix=${stage}
libdir=\${prefix}/lib
includedir=\${prefix}/include
Name: shaderc
Description: Shaderc SPIR-V compiler (NDK static)
Version: 2024.1
Libs: -L\${libdir} -lshaderc -lshaderc_util -lglslang -lHLSL -lOGLCompiler -lOSDependent -lSPIRV -lSPIRV-Tools-opt -lSPIRV-Tools
Cflags: -I\${includedir}
EOF
        rm -f "${pc_dir}/libplacebo.pc" "${pc_dir}/mpv.pc"
    fi

    # 5. libplacebo 7.351.0 (static, LGPL-2.1, OpenGL ES + Vulkan + shaderc for Android TV + Mobile)
    if [ ! -f "${pc_dir}/libplacebo.pc" ]; then
        meson setup "${BUILD_ROOT}/b-libplacebo-${abi}" "${SRC_DIR}/libplacebo-${LIBPLACEBO_VERSION}" \
            --cross-file "${cross_file}" --prefix "${stage}" --default-library=static --buildtype=release \
            -Dopengl=enabled -Dvulkan=enabled -Dvulkan-registry="${SRC_DIR}/vk.xml" -Dshaderc=enabled -Dglslang=disabled -Dd3d11=disabled \
            -Dlcms=disabled -Dxxhash=disabled -Dtests=false -Ddemos=false --wipe
        ninja -C "${BUILD_ROOT}/b-libplacebo-${abi}" -j"${JOBS}" install
    fi

    # 6. libmpv 0.41.0 (shared, LGPL-2.1+ via -Dgpl=false, dynamically linked to existing FFmpeg 8.1.2 + libass)
    # Register JavaVM directly via JNI_OnLoad inside libmpv.so so vo/gpu/android & ao/audiotrack
    # work even when bundled libavcodec.so was built without --enable-jni (stub av_jni_get_java_vm).
    if ! grep -q "JNI_OnLoad" "${SRC_DIR}/mpv-${MPV_VERSION}/misc/jni.c"; then
        cat >> "${SRC_DIR}/mpv-${MPV_VERSION}/misc/jni.c" <<'JNIEOF'

__attribute__((visibility("default")))
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
    (void)reserved;
    mp_mutex_lock(&lock);
    java_vm = vm;
    mp_mutex_unlock(&lock);
    return JNI_VERSION_1_6;
}
JNIEOF
    fi
    if [ ! -f "${pc_dir}/mpv.pc" ]; then
        meson setup "${BUILD_ROOT}/b-mpv-${abi}" "${SRC_DIR}/mpv-${MPV_VERSION}" \
            --cross-file "${cross_file}" --prefix "${stage}" --default-library=shared --buildtype=release \
            -Dgpl=false \
            -Dlibmpv=true \
            -Dcplayer=false \
            -Dandroid-media-ndk=enabled \
            -Degl-android=enabled \
            -Dopensles=enabled \
            -Daudiotrack=enabled \
            -Daaudio=enabled \
            -Dlua=disabled \
            -Djavascript=disabled \
            -Duchardet=disabled \
            -Diconv=disabled \
            -Dmanpage-build=disabled \
            -Dhtml-build=disabled \
            -Dpdf-build=disabled \
            -Dtests=false --wipe
        ninja -C "${BUILD_ROOT}/b-mpv-${abi}" -j"${JOBS}" install
    fi

    # Copy outputs to app/src/main/jniLibs/<abi>/ and strip
    cp -f "${stage}/lib/libass.so" "${OUTPUT_DIR}/${abi}/libass.so"
    cp -f "${stage}/lib/libmpv.so" "${OUTPUT_DIR}/${abi}/libmpv.so"
    if [ "${strip}" != "true" ]; then
        "${strip}" --strip-unneeded "${OUTPUT_DIR}/${abi}/libass.so"
        "${strip}" --strip-unneeded "${OUTPUT_DIR}/${abi}/libmpv.so"
    elif [ -x "${TOOLCHAIN}/bin/llvm-strip${EXE_EXT}" ] && command -v wslpath >/dev/null 2>&1; then
        "${TOOLCHAIN}/bin/llvm-strip${EXE_EXT}" --strip-unneeded "$(wslpath -w "${OUTPUT_DIR}/${abi}/libass.so")" || true
        "${TOOLCHAIN}/bin/llvm-strip${EXE_EXT}" --strip-unneeded "$(wslpath -w "${OUTPUT_DIR}/${abi}/libmpv.so")" || true
    fi

    # Copy mpv C headers once for CMake
    cp -rf "${stage}/include/mpv" "${MPV_INCLUDE_OUT}/"

    # Verify 16 KB ELF page-size alignment (0x4000) on arm64-v8a
    if [ "${abi}" = "arm64-v8a" ]; then
        for so in "${OUTPUT_DIR}/${abi}/libass.so" "${OUTPUT_DIR}/${abi}/libmpv.so"; do
            echo "Verifying 16 KB alignment for $(basename "${so}")..."
            if "${readelf}" -lW "${so}" | grep -E "^\s*LOAD" | grep -vq "0x4000"; then
                echo "ERROR: ${so} has LOAD segment without 0x4000 alignment!"
                "${readelf}" -lW "${so}" | grep "LOAD"
                exit 1
            fi
            echo "  OK: 16 KB aligned (0x4000)"
        done
    fi

    echo "Verifying NEEDED shared libraries for libmpv.so (${abi}):"
    "${readelf}" -d "${OUTPUT_DIR}/${abi}/libmpv.so" | grep "NEEDED" || true

    echo "Verifying zero unresolved C++ runtime symbols in libmpv.so (${abi}):"
    if "${readelf}" --dyn-syms "${OUTPUT_DIR}/${abi}/libmpv.so" | grep "UND " | grep -E "_Z|__gxx_personality|__cxa_begin_catch"; then
        echo "ERROR: libmpv.so (${abi}) has unresolved C++ symbols!"
        exit 1
    fi
    echo "Verifying JNI_OnLoad is exported in libmpv.so (${abi}):"
    if ! "${readelf}" --dyn-syms "${OUTPUT_DIR}/${abi}/libmpv.so" | grep -E "[[:space:]]JNI_OnLoad([[:space:]]|$)" >/dev/null; then
        echo "ERROR: libmpv.so (${abi}) does not export JNI_OnLoad!"
        exit 1
    fi
    echo "  OK: JNI_OnLoad exported"
}

build_abi "arm64-v8a"   "aarch64" "armv8-a" "aarch64-linux-android"
build_abi "armeabi-v7a" "arm"     "armv7-a" "armv7a-linux-androideabi"

echo ""
echo "━━━ Done! Built libmpv.so & libass.so for arm64-v8a and armeabi-v7a ━━━"
ls -lh "${OUTPUT_DIR}/arm64-v8a/libmpv.so" "${OUTPUT_DIR}/arm64-v8a/libass.so" \
       "${OUTPUT_DIR}/armeabi-v7a/libmpv.so" "${OUTPUT_DIR}/armeabi-v7a/libass.so"

# Write reproducible build manifest (versions, -Dgpl=false flag, NDK, and SHA-256 checksums)
MANIFEST_FILE="${OUTPUT_DIR}/mpv_build_manifest.txt"
{
    echo "# MPV & libass Android Build Manifest"
    echo "build_date_utc=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    echo "ndk_version=$(basename "${NDK_DIR}")"
    echo "mpv_version=${MPV_VERSION}"
    echo "libass_version=${LIBASS_VERSION}"
    echo "libplacebo_version=${LIBPLACEBO_VERSION}"
    echo "freetype_version=${FREETYPE_VERSION}"
    echo "fribidi_version=${FRIBIDI_VERSION}"
    echo "harfbuzz_version=${HARFBUZZ_VERSION}"
    echo "ffmpeg_version=8.1.2"
    echo "mpv_meson_gpl=false"
    echo "mpv_meson_flags=-Dgpl=false -Dlibmpv=true -Dcplayer=false -Dandroid-media-ndk=enabled -Degl-android=enabled -Dopensles=enabled -Daudiotrack=enabled -Daaudio=enabled"
    echo "page_size_align=16384"
    echo ""
    echo "# SHA-256 Checksums"
    (cd "${OUTPUT_DIR}" && sha256sum \
        arm64-v8a/libmpv.so \
        arm64-v8a/libass.so \
        armeabi-v7a/libmpv.so \
        armeabi-v7a/libass.so)
} > "${MANIFEST_FILE}"
echo "Wrote build manifest: ${MANIFEST_FILE}"
