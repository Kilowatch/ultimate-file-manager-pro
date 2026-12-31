# 📦 Understanding the Size of Ultimate File Manager Pro: APK Download (~523 MB) & Storage Footprint

When you download the FOSS release of Ultimate File Manager Pro from GitHub or an open-source repository, you can choose between **per-architecture APKs (~152–175 MB)** or the **Universal all-in-one `.apk` (~523 MB, exact: 523.45 MB)**:

| APK Package | Target CPU Architecture | Approx. Download Size |
| :--- | :--- | :---: |
| `*-arm64-v8a.apk` | 64-bit ARM (modern phones, tablets & newer TV boxes) | **~175 MB** |
| `*-armeabi-v7a.apk` | 32-bit ARM (Fire TV Sticks, Mi Box 4/S, older phones/TV boxes) | **~152 MB** |
| `*-x86_64.apk` | 64-bit Intel/AMD (Chromebooks, WSA, Android-x86 PCs) | **~158 MB** |
| `*-x86.apk` | 32-bit Intel (legacy Intel tablets & 32-bit emulators) | **~154 MB** |
| `mobile-foss-release.apk` / `tv-foss-release.apk` | **Universal** (all 4 architectures combined) | **~523 MB** |

When installed on your device (**Settings > Apps > Ultimate File Manager Pro > Storage**), device storage typically uses between **180 MB and 280 MB**.

> [!NOTE]
> **Debug vs. Release Size:** If you build a local **Debug APK** (`mobile-google-debug.apk`), it is **~565 MB** (`565.77 MB`) because debug builds skip R8 code shrinking/obfuscation (`~38 MB` DEX vs. `~12.9 MB` in release), keep unstripped native debug symbols, and leave resources uncompressed. The production **FOSS Release APK** (`mobile-foss-release.apk`) is **~523 MB** (`523.45 MB`).

This document explains in detail:
1. **Why the universal FOSS APK download is ~523 MB.**
2. **The exact byte breakdown across CPU architectures and native engines.**
3. **Why installed device footprint is significantly smaller.**
4. **Why an all-in-one offline architecture benefits your privacy.**

---

## 🚀 Quick Summary: Why is the APK Download ~523 MB?

The ~523 MB download size is driven by two main architectural factors:

1. **4-in-1 Universal Architecture ("FAT" APK):**
   The FOSS APK is packaged as a universal binary that runs out-of-the-box on every Android hardware platform without requiring the user to guess their device's CPU architecture:
   - **`arm64-v8a`** (64-bit ARM): Modern Android smartphones, tablets, and high-end TV boxes (Google TV Streamer, Nvidia Shield).
   - **`armeabi-v7a`** (32-bit ARM): Streaming sticks (e.g. Fire TV Stick Lite / 4K Max Gen 1), budget TV boxes, and older devices.
   - **`x86_64`** (64-bit Intel/AMD): Chromebooks, Windows Subsystem for Android (WSA), and Android desktop PCs.
   - **`x86`** (32-bit Intel): PC emulators and legacy Intel Android tablets.

2. **Uncompressed, 16 KB Page-Aligned Native Libraries + Pre-Bundled Offline AI Models:**
   Android 15+ standards and modern Android runtime (API 23+) mandate that native `.so` files must be 16 KB page-aligned and stored **uncompressed** inside the APK (`android:extractNativeLibs="false"`). This allows Android to directly memory-map (`mmap`) native binaries into RAM with zero extraction lag or double-disk caching.
   
   Because they are stored uncompressed inside the APK, **all four CPU architectures' raw binaries reside inside the download file**, totaling **~484 MB of native code alone**, plus **~8 MB of pre-bundled offline AI/OCR models** (`u2netp.onnx` and Tesseract `eng.traineddata`) so every single tool works in airplane mode with zero runtime downloads.

---

## 📊 Exact APK Breakdown (523.45 MB Total)

An exact audit of the production `mobile-foss-release.apk` reveals where every megabyte goes:

| Category | Component / Folder | Size (MB) | % of APK | Description |
| :--- | :--- | :---: | :---: | :--- |
| 🤖 **Native Code** | `lib/arm64-v8a` | **135.92 MB** | 26.0% | 64-bit ARM engines (ONNX, Go/Rclone/SMB, BitTorrent, FFmpeg/LAME/RNNoise, mpv/libass, Tesseract, JXL, AVIF, LibRaw, NFS, ZSTD) |
| 🤖 **Native Code** | `lib/x86_64` | **119.47 MB** | 22.8% | 64-bit x86 native engines (ONNX, Go, BitTorrent, Tesseract, Conscrypt, JXL, AVIF, LibRaw, NFS, ZSTD) |
| 🤖 **Native Code** | `lib/x86` | **115.06 MB** | 22.0% | 32-bit x86 native engines (ONNX, Go, BitTorrent, Tesseract, Conscrypt, JXL, AVIF, LibRaw, NFS, ZSTD) |
| 🤖 **Native Code** | `lib/armeabi-v7a` | **113.10 MB** | 21.6% | 32-bit ARM native engines (same full suite for 32-bit streaming sticks & TV boxes) |
| 🎨 **UI Resources** | `res/` & `resources.arsc` | **16.31 MB** | 3.1% | Compiled layouts, vector drawables, 18 full language bundles & adaptive theme resources |
| ⚡ **App Logic** | `classes.dex` (DEX) | **12.89 MB** | 2.5% | Compiled & R8-optimized Kotlin/Java application code (38.25 MB unminified in debug builds) |
| 📦 **App Assets** | `assets/` | **7.83 MB** | 1.5% | Pre-bundled offline AI/OCR models (`u2netp.onnx`, `eng.traineddata`), Anime4K shaders & Web companion remote UI |
| 📜 **Packaging** | `META-INF` & Other | **1.45 MB** | 0.3% | APK v2/v3 signatures, certificates, Kotlin metadata & open-source license manifests |
| **GRAND TOTAL** | **Universal FOSS APK** | **523.45 MB** | **100%** | **Self-contained, 100% offline standalone workstation** |

---

## 🔬 Cross-Architecture Native Library Matrix

Here is the exact size in megabytes of each native library (`.so`) packaged inside `mobile-foss-release.apk` for each CPU architecture:

| Native Shared Library | Primary Engine / Purpose | ARM64 (`arm64-v8a`) | ARMv7 (`armeabi-v7a`) | x86_64 | x86 | Total Across All ABIs |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: |
| **`libonnxruntime.so`** | Offline AI Inference Engine (16 KB-aligned ONNX Runtime 1.32, Background Remover U²-Net-P) | 34.63 MB | 24.60 MB | 42.89 MB | 41.32 MB | **143.43 MB** |
| **`libgojni.so`** | Go Runtime + Rclone Cloud Storage + Native Go SMB2/3 Engine | 24.50 MB | 23.65 MB | 26.25 MB | 24.00 MB | **98.40 MB** |
| **`libtorrent4j.so`** | Native C++ BitTorrent 2.0 Engine (libtorrent rasterbar via libtorrent4j) | 15.11 MB | 13.07 MB | 15.56 MB | 15.57 MB | **59.31 MB** |
| **`libaom.so`** | AV1 Software Decoder (`avif-coder`) | 4.48 MB | 6.12 MB | 6.99 MB | 7.59 MB | **25.17 MB** |
| **`libavcodec.so`** | FFmpeg 8.1.2 Codec Engine + static `libdav1d` 1.6.0 (Software AV1, Video/Audio Tools & Thumbnails) | 13.04 MB | 12.29 MB | — | — | **25.33 MB** |
| **`libmpv.so`** | Built-in `mpv` Media Player Engine (HDR, Anime4K, Hardware/Software Playback) | 9.41 MB | 6.84 MB | — | — | **16.25 MB** |
| **`libtesseract.so`** | Offline Tesseract 5 LSTM OCR Engine (Image & Searchable PDF OCR) | 3.97 MB | 2.87 MB | 4.13 MB | 4.14 MB | **15.11 MB** |
| **`libleptonica.so`** | Image Processing Backend for Tesseract OCR | 2.74 MB | 2.06 MB | 2.96 MB | 2.83 MB | **10.60 MB** |
| **`libconscrypt_jni.so`** | Modern OpenSSL / BoringSSL TLS 1.3 Network Security Provider | 2.70 MB | 1.74 MB | 2.93 MB | 2.72 MB | **10.08 MB** |
| **`libjxl.so`** | JPEG XL Reference Decoder | 1.93 MB | 1.52 MB | 2.55 MB | 2.40 MB | **8.40 MB** |
| **`libx265.so`** | HEVC / H.265 Decoder (bundled in `jxl-coder`) | 1.87 MB | 1.65 MB | 2.25 MB | 2.27 MB | **8.05 MB** |
| **`libcoder.so`** | AVIF JNI Coder Bridge | 1.95 MB | 1.16 MB | 2.04 MB | 2.08 MB | **7.23 MB** |
| **`libavfilter.so`** | FFmpeg Filter Engine (Crop, Rotate, Speed, GIF Palette, Silence/Pitch) | 3.76 MB | 3.02 MB | — | — | **6.78 MB** |
| **`libjxlcoder.so`** | JPEG XL JNI Bridge | 1.54 MB | 1.12 MB | 1.61 MB | 1.65 MB | **5.93 MB** |
| **`libde265.so`** | H.265 Decoder Support (bundled in `jxl-coder`) | 1.54 MB | 1.02 MB | 1.64 MB | 1.68 MB | **5.88 MB** |
| **`libheif.so`** | HEIF / ISO Media Container Parser | 1.49 MB | 0.99 MB | 1.58 MB | 1.53 MB | **5.58 MB** |
| **`libraw.so`** | Camera RAW Photo Decoder (DNG, CR2, CR3, NEF, ARW, ORF, RAF) | 1.38 MB | 1.07 MB | 1.46 MB | 1.42 MB | **5.32 MB** |
| **`libavformat.so`** | FFmpeg Demuxer / Muxer Engine | 2.54 MB | 2.38 MB | — | — | **4.92 MB** |
| **`libass.so`** | Styled ASS/SSA Subtitle Renderer (`mpv`) | 1.93 MB | 1.86 MB | — | — | **3.79 MB** |
| **`libdav1d.so`** | Fast AV1 Image Decoder (`avif-coder` copy; FFmpeg links `libdav1d` 1.6.0 statically inside `libavcodec.so`) | 0.68 MB | 0.64 MB | 1.54 MB | 0.90 MB | **3.77 MB** |
| **`libbrotlienc.so`** | Brotli Compression Engine (for JXL) | 0.67 MB | 0.54 MB | 0.78 MB | 0.70 MB | **2.68 MB** |
| **`libswscale.so`** | FFmpeg Video Frame Rescaler & Color Converter | 1.11 MB | 0.75 MB | — | — | **1.86 MB** |
| **`libzstd-jni-*.so`** | Zstandard High-Speed Compression Engine | 0.45 MB | 0.35 MB | 0.52 MB | 0.53 MB | **1.85 MB** |
| **`libnfs_jni.so`** | Native NFS v2/v3/v4 Client Engine (C / CMake) | 0.38 MB | 0.25 MB | 0.37 MB | 0.37 MB | **1.38 MB** |
| **`libavutil.so`** | FFmpeg Core Utilities | 0.70 MB | 0.62 MB | — | — | **1.32 MB** |
| **`libjxl_cms.so`** | Color Management Engine (LittleCMS for JXL) | 0.31 MB | 0.21 MB | 0.34 MB | 0.33 MB | **1.20 MB** |
| **`libjpeg.so` & `libpngx.so`** | Native JPEG / PNG Image Codec Acceleration | 0.45 MB | 0.33 MB | 0.49 MB | 0.48 MB | **1.76 MB** |
| **`libjxl_threads.so`** | Multi-threaded JXL Decoding Engine | 0.25 MB | 0.15 MB | 0.25 MB | 0.21 MB | **0.86 MB** |
| **Other Helper Libs** | `libmp3lame`, `libffmpeg_jni` (+ RNNoise), `libswresample`, `libbrotlicommon/dec`, `libspake2`, `libmpv_jni`, `libraw_jni` | 1.10 MB | 0.83 MB | 0.33 MB | 0.33 MB | **2.59 MB** |
| **TOTAL NATIVE LIBS** | | **135.92 MB** | **113.10 MB** | **119.47 MB** | **115.06 MB** | **483.55 MB** |

---

## 📱 What Happens on Your Device When Installed?

When you install `mobile-foss-release.apk` on a specific Android phone (e.g. an `arm64-v8a` device):
1. **Android only runs the matching architecture:** The operating system uses only the **135.92 MB** of ARM64 native libraries. The other three architectures (**347.63 MB**) sit dormant in the APK container and are never loaded into memory.
2. **Real-world installed footprint:**
   - On an ARM64 phone or tablet, the active application binary footprint is approximately **~175 MB**.
   - As you use the app, the Android runtime (ART) compiles frequently used code into an optimized oat/odex execution cache and baseline profile (~40–70 MB), plus one-time extraction of the offline OCR/AI model files (~8.5 MB).
   - This brings the typical **Settings > Apps** storage footprint to **~180–280 MB**.

> [!NOTE]
> On the Google Play Store, users download an **Android App Bundle (AAB)**. Google Play automatically strips out the 3 unused architectures on Google's servers and delivers a device-tailored APK of only **~135–155 MB**. The FOSS edition is **~523 MB** because GitHub Releases provides a single, universal APK that works everywhere without Google Play.

---

## 🛠️ Detailed Breakdown of the Built-In Engines

### 1. ☁️ Native Go Cloud & SMB2/3 Engine (~98 MB across 4 ABIs / ~24.5 MB per device)
* **What it does:** Powers both cloud storage synchronization (Koofr, Drime, Filen, MEGA, Nextcloud, WebDAV, AWS S3) and native wire-speed SMB2/3 network transfers.
* **Why it needs space:** Gomobile compiles the full Go runtime (memory allocator, garbage collector, concurrency scheduler) alongside Rclone cloud backends and pure Go SMB clients with 16 KB page alignment.

### 2. 🧠 Offline AI & OCR Suite — ONNX Runtime 1.32 + Tesseract 5 (~169 MB across 4 ABIs + ~8 MB models / ~41 MB per device)
* **What it does:** Powers 100% offline **Remove Background** (U²-Net-P ONNX model), **Copy Text from Image**, and **Searchable OCR PDF** (Tesseract 5 LSTM + Leptonica) with zero cloud uploads and zero telemetry.
* **Why it needs space:** Bundles the 16 KB-aligned native ONNX Runtime 1.32 (`libonnxruntime.so`, 143.43 MB across 4 ABIs), Tesseract/Leptonica engines (25.71 MB across 4 ABIs), and pre-bundled `u2netp.onnx` (4.36 MB) + `eng.traineddata` (3.92 MB) directly in the app.

### 3. 📥 Native BitTorrent Engine (libtorrent4j) (~59 MB across 4 ABIs / ~15 MB per device)
* **What it does:** Powers the integrated Download Manager for torrent files and magnet links with piece validation and zero-seeding privacy enforcement.
* **Why it needs space:** Bundles the high-performance C++ `libtorrent` (rasterbar) engine compiled natively across all 4 ABIs with 16 KB page alignment and uncompressed storage.

### 4. 🎬 FFmpeg 8.1.2 + LAME MP3 + RNNoise + `mpv` Media Engine (~60 MB across 2 ARM ABIs / ~33 MB per device)
* **What it does:** Powers the built-in `mpv` video player (with ASS/SSA subtitles and Anime4K shaders), instant video thumbnails, and all 14 offline **Video & Audio Tools** (Trim, Join, Crop, Rotate, Speed, Video-to-GIF, Video-to-MP3, Audio Convert/Cut/Join, Remove Silence, Speed & Pitch, and neural RNNoise Voice Cleaner).
* **Why it needs space:** Bundles native `libavcodec` (with statically-linked `libdav1d` 1.6.0 for 8-bit/10-bit software AV1 decoding), `libavfilter`, `libavformat`, `libswscale`, `libmp3lame`, `rnnoise`, `libmpv`, and `libass` shared libraries completely offline.

### 5. 🖼️ Modern Image & RAW Decoders (JPEG XL, AVIF, HEIF, LibRaw) (~82 MB across 4 ABIs / ~19 MB per device)
* **What it does:** Allows instant, hardware-independent viewing and conversion of JPEG XL (`.jxl`), AVIF, HEIC/HEIF, and camera RAW (`.dng`, `.cr2`, `.cr3`, `.nef`, `.arw`, `.raf`) files without needing external viewer apps.
* **Why it needs space:** Bundles standalone software decoders (`libjxl`, `libaom`, `libdav1d`, `libheif`, `libx265`, `libde265`, and `libraw`).

### 6. 🔐 Modern TLS, High-Speed Archives & NFS Engine (~13.5 MB across 4 ABIs / ~3.5 MB per device)
* **What it does:** Provides BoringSSL/Conscrypt TLS 1.3, high-speed Zstandard (`zstd`) compression, and native low-latency Network File System (NFS v2/v3/v4) mounts over JNI.

---

## 🔒 100% Private, Local & Standalone

Many other file managers keep their download size below 30 MB by doing one of two things:
1. **Relying on external apps:** Prompting you to install a separate video player, PDF/office suite, AI background remover, OCR scanner, torrent client, and cloud sync tool.
2. **Uploading your files to remote cloud servers:** Sending your photos, PDFs, or recordings to third-party servers for OCR, background removal, watermarking, or format conversion.

**Ultimate File Manager Pro never does this:**
* 🚫 **No data leaves your device**
* 🚫 **No external server conversions or runtime model downloads**
* 🚫 **Zero proprietary trackers or closed-source telemetry**

---

## 💡 The Result

Instead of having to install **8+ separate apps** (a torrent downloader, a full video player, a PDF editor/OCR tool, an AI background remover, an audio/video converter, an archive utility, a PC transfer tool, and cloud clients) that would easily take up **over 1 GB combined**, Ultimate File Manager Pro delivers an all-in-one, fully offline, privacy-first workstation in a single package.
