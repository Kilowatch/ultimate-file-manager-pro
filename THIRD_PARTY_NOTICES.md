# Third-Party Native Library Notices

Ultimate File Manager Pro bundles the following open-source native libraries across its Android builds (`arm64-v8a` and `armeabi-v7a` for media libraries; all 4 ABIs where supported). This file documents exact versions, licenses, linking models, build scripts, and local patches used to produce the distributed binaries.

For Java/Kotlin and Maven dependencies, see the in-app **Settings → Legal → Open Source Licenses** screen (`app/src/main/res/raw/licenses.json` and `app/src/main/res/raw/licenses_manual.json`).

---

## Bundled Native Media, Graphics & Network Libraries

| Library | Version | License | Linking Model | Upstream Source |
| :--- | :--- | :--- | :--- | :--- |
| **libmpv** | `0.41.0` | LGPL-2.1-or-later (`-Dgpl=false`) | Dynamic (`libmpv.so`) | https://github.com/mpv-player/mpv/tree/v0.41.0 |
| **libass** | `0.17.5` | ISC | Dynamic (`libass.so`) | https://github.com/libass/libass/tree/0.17.5 |
| **FFmpeg** (`libavutil`, `libavcodec`, `libavformat`, `libavfilter`, `libavdevice`, `libswresample`, `libswscale`) | `8.1.2` | LGPL-2.1-or-later (`--disable-gpl --disable-nonfree`) | Dynamic (`libav*.so`, `libsw*.so`) | https://ffmpeg.org/releases/ffmpeg-8.1.2.tar.xz |
| **dav1d** (`libdav1d`) | `1.6.0` | BSD-2-Clause (AV1 covered by AOM Patent License 1.0) | Static inside `libavcodec.so` | https://code.videolan.org/videolan/dav1d/-/tags/1.6.0 |
| **libplacebo** | `7.351.0` | LGPL-2.1-or-later | Static inside `libmpv.so` | https://code.videolan.org/videolan/libplacebo/-/tree/v7.351.0 |
| **FreeType** | `2.13.3` | Freetype Project License (FTL) | Static inside `libass.so` | https://download.savannah.gnu.org/releases/freetype/freetype-2.13.3.tar.xz |
| **FriBidi** | `1.0.16` | LGPL-2.1-or-later | Static inside `libass.so` | https://github.com/fribidi/fribidi/releases/tag/v1.0.16 |
| **HarfBuzz** | `10.4.0` | MIT | Static inside `libass.so` | https://github.com/harfbuzz/harfbuzz/releases/tag/10.4.0 |
| **shaderc / glslang / SPIRV-Tools** | `2024.1` (NDK) | Apache-2.0 / BSD-3-Clause | Static inside `libmpv.so` | https://github.com/google/shaderc (Android NDK `sources/third_party/shaderc`) |
| **fast_float** | `8.0.0` | Apache-2.0 / MIT | Header-only inside `libplacebo` | https://github.com/fastfloat/fast_float/releases/tag/v8.0.0 |
| **LibRaw** | `0.22.3` | CDDL-1.0 / LGPL-2.1-or-later | Built from repo source (`libraw.so`) | https://github.com/LibRaw/LibRaw/releases/tag/0.22.3 |
| **libnfs** | Bundled source | LGPL-2.1-or-later / BSD-2-Clause | Static inside `libnfs_jni.so` | https://github.com/sahlberg/libnfs |
| **Anime4K** | `4.0.1` | MIT | GLSL shader assets | https://github.com/bloc97/Anime4K |

---

## Corresponding Source & Reproducible Build Scripts

All bundled native media binaries are compiled from unmodified upstream release archives (plus the two minimal inline patches listed below) using the scripts checked into this repository:

- **FFmpeg 8.1.2 (LGPL-2.1-or-later, zero GPL, zero nonfree) + static libdav1d 1.6.0 (BSD-2-Clause):** [`scripts/build_ffmpeg.sh`](scripts/build_ffmpeg.sh)
  - Built with `--disable-gpl --disable-nonfree --enable-shared --disable-static --enable-jni --enable-mediacodec --enable-libdav1d --enable-decoder=libdav1d`.
  - Mandatory 16 KB ELF page-size alignment: `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384`.
- **libmpv 0.41.0 + libass 0.17.5 + static sub-libraries:** [`scripts/build_mpv_android.sh`](scripts/build_mpv_android.sh)
  - Built with `-Dgpl=false -Dlibmpv=true -Dcplayer=false -Dandroid-media-ndk=enabled -Degl-android=enabled`.
  - Mandatory 16 KB ELF page-size alignment: `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384`.
- **LibRaw & libnfs:** Built directly from in-repo source via [`app/src/main/cpp/CMakeLists.txt`](app/src/main/cpp/CMakeLists.txt).

---

## Local Source Patches Applied During Build

The following minimal patches are applied automatically by [`scripts/build_mpv_android.sh`](scripts/build_mpv_android.sh):

1. **`mpv-0.41.0/misc/jni.c`** — Appends a `JNI_OnLoad(JavaVM *vm, void *reserved)` function that stores the Android `JavaVM *` directly so `vo/gpu/android` and `ao/audiotrack` initialize cleanly regardless of how `libavcodec.so` exports `av_jni_get_java_vm`:
   ```c
   __attribute__((visibility("default")))
   JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
   {
       (void)reserved;
       mp_mutex_lock(&lock);
       java_vm = vm;
       mp_mutex_unlock(&lock);
       return JNI_VERSION_1_6;
   }
   ```
2. **`libplacebo-7.351.0/src/vulkan/utils_gen.py`** — Changes `VkXML(ET.parse(xmlfile))` to `VkXML(ET.parse(xmlfile).getroot())` for Python 3.14 `ElementTree` compatibility during code generation.

---

## LGPLv2.1 §6 Replacement & Relinking Notice (Store Editions)

In the Google Play and Amazon Appstore editions, `libmpv.so`, `libass.so`, and the FFmpeg shared libraries (`libavutil.so`, `libavcodec.so`, `libavformat.so`, `libavfilter.so`, `libavdevice.so`, `libswresample.so`, `libswscale.so`) are **dynamically linked** as separate shared objects and loaded at runtime via `System.loadLibrary(...)` in `MpvNativeBridge.kt`.

Users may modify and rebuild any of these LGPL libraries using the scripts above and replace the corresponding `.so` files in `lib/<abi>/` inside an unpacked APK (and re-sign for personal installation). Reverse engineering solely for debugging such modifications is expressly permitted under LGPLv2.1 Section 6.
