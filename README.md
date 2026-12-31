<div align="center">
  <img src="app/src/main/assets/remote/logo.png" width="128" height="128" alt="Ultimate File Manager Pro Logo" />

  <h1>Ultimate File Manager Pro</h1>

  <p><b>The Ultimate Dual-Pane File Manager for Android Mobile, Android TV, Windows PC, and Linux.</b></p>

  <p>
    <a href="https://www.kilowatch.co.za"><img src="https://img.shields.io/badge/Website-kilowatch.co.za-0066CC?style=for-the-badge&logo=googlechrome&logoColor=white" alt="Website" /></a>
    <a href="https://github.com/Kilowatch/ultimate-file-manager-pro/releases"><img src="https://img.shields.io/github/v/release/Kilowatch/ultimate-file-manager-pro?style=for-the-badge&logo=github&color=2ea44f" alt="Latest Release" /></a>
    <a href="https://play.google.com/store/apps/details?id=za.kilowatch.ultimatefilemanager"><img src="https://img.shields.io/badge/Google%20Play-Ultimate%20File%20Manager%20Pro-00875A?style=for-the-badge&logo=google-play&logoColor=white" alt="Google Play" /></a>
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL_v3-blue?style=for-the-badge&logo=gnu" alt="GPL v3 License" /></a>
    <a href="https://github.com/sponsors/Kilowatch"><img src="https://img.shields.io/badge/Sponsor-Kilowatch-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="Sponsor" /></a>
    <a href="https://xdaforums.com/t/app-free-ultimate-file-manager-pro-dual-pane-android-mobile-android-tv-foss-edition-available.4791958/"><img src="https://img.shields.io/badge/XDA-Forum-F6821F?style=for-the-badge&logo=xda-developers&logoColor=white" alt="XDA Forum" /></a>
    <a href="https://www.reddit.com/r/UFManagerPro/"><img src="https://img.shields.io/badge/Reddit-r%2FUFManagerPro-FF4500?style=for-the-badge&logo=reddit&logoColor=white" alt="Subreddit" /></a>
  </p>
</div>

---

## 📋 Table of Contents

- [Overview](#-overview)
- [Screenshots](#-screenshots)
- [Download Releases](#-download-releases)
- [Features](#-features)
- [Complete Feature Reference (FEATURES.md)](FEATURES.md)
- [FOSS Edition vs. Store Edition](#-foss-edition-vs-store-edition)
- [App Size & Storage Footprint](#-app-size--storage-footprint)
- [Windows Companion App](#-windows-companion-app)
- [Linux Companion App](#-linux-companion-app)
- [Building the Android App](#-building-the-android-app)
- [AI Usage & Quality Assurance](#-ai-usage--quality-assurance)
- [Community & Support](#-community--support)
- [License](#-license)

---

## 🌟 Overview

**Ultimate File Manager Pro (UFM)** is a high-performance, 100% offline-first dual-pane file manager and all-in-one workstation designed for power users across **Android Mobile**, **Android TV / Fire TV**, **Windows PC**, and **Linux**. Built with privacy, efficiency, and speed in mind, UFM combines dual-pane and tabbed browsing, a **40-tool offline suite** (PDF, Image, Video, Audio & Utilities), a **dual-engine `libmpv` Pro + ExoPlayer media player**, a **multi-segment HTTP & zero-seeding BitTorrent 2.0 download manager**, **multi-protocol network/cloud/sync & built-in servers**, a **hardware-backed AES-256-GCM Encrypted Vault & `.ufmenc` encryption**, **elevated access**, and **native Windows & Linux desktop companions** — see [`FEATURES.md`](FEATURES.md) for the complete area-by-area reference.

This repository contains the official **Free and Open Source Software (FOSS)** edition of UFM.

> [!NOTE]
> **Development & Quality Assurance:** AI assistance is utilized during development—primarily for UX/UI design—accounting for only about 20% of the application. All code is thoroughly inspected and must pass strict QA, UAT, and security reviews before being committed. [Learn more about our verification steps below](#-ai-usage--quality-assurance).

---

## 📦 Download Releases

Pre-compiled production binaries for all supported platforms are published on every [GitHub Release](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest).

| Target Platform | Asset File Name | Architecture / Description | Approx. Size |
|---|---|---|---|
| 📱 **Android Mobile (Recommended)** | [`mobile-foss-release-arm64-v8a.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/mobile-foss-release-arm64-v8a.apk) | **ARM64 (64-bit)** — Modern phones & tablets | ~175 MB |
| 📱 **Android Mobile (32-bit)** | [`mobile-foss-release-armeabi-v7a.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/mobile-foss-release-armeabi-v7a.apk) | **ARMv7 (32-bit)** — Older / budget Android phones | ~152 MB |
| 📱 **Android Mobile (64-bit Intel/AMD)** | [`mobile-foss-release-x86_64.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/mobile-foss-release-x86_64.apk) | **x86_64** — Chromebooks, WSA & 64-bit PCs | ~158 MB |
| 📱 **Android Mobile (32-bit Intel)** | [`mobile-foss-release-x86.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/mobile-foss-release-x86.apk) | **x86** — Legacy Intel tablets & 32-bit emulators | ~154 MB |
| 📱 **Android Mobile (Universal)** | [`mobile-foss-release.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/mobile-foss-release.apk) | **All 4 ABIs combined** — Works on any device | ~523 MB |
| 📺 **Android TV / Fire TV (64-bit)** | [`tv-foss-release-arm64-v8a.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/tv-foss-release-arm64-v8a.apk) | **ARM64 (64-bit)** — Nvidia Shield, Google TV Streamer, Fire TV Cube Gen 3 | ~175 MB |
| 📺 **Android TV / Fire TV (32-bit)** | [`tv-foss-release-armeabi-v7a.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/tv-foss-release-armeabi-v7a.apk) | **ARMv7 (32-bit)** — Fire TV Stick, Mi Box 4/S, budget TV boxes | ~152 MB |
| 📺 **Android TV (64-bit Intel/AMD)** | [`tv-foss-release-x86_64.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/tv-foss-release-x86_64.apk) | **x86_64** — 64-bit Android TV emulators / x86 boxes | ~158 MB |
| 📺 **Android TV (32-bit Intel)** | [`tv-foss-release-x86.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/tv-foss-release-x86.apk) | **x86** — 32-bit Intel TV emulators | ~154 MB |
| 📺 **Android TV / Fire TV (Universal)** | [`tv-foss-release.apk`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/tv-foss-release.apk) | **All 4 ABIs combined** — Works on any TV box or stick | ~523 MB |
| 💻 **Windows Desktop** | [`ufm-windows-portable.exe`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/ufm-windows-portable.exe) | Single-file portable companion (No installation required) | Standalone EXE |
| 💻 **Windows Desktop** | [`UltimateFileManagerProCompanion_x64-setup.exe`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/UltimateFileManagerProCompanion_x64-setup.exe) | 64-bit Windows Setup Installer | Setup EXE |
| 💻 **Windows Desktop** | [`UltimateFileManagerProCompanion_x64_en-US.msi`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/UltimateFileManagerProCompanion_x64_en-US.msi) | 64-bit Windows MSI Package Installer | MSI Installer |
| 🐧 **Linux Desktop** | [`ufm-companion-x86_64.AppImage`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/ufm-companion-x86_64.AppImage) | Universal Wayland-first Linux AppImage (No installation required) | AppImage |
| 🐧 **Linux Desktop** | [`ufm-companion_amd64.deb`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/ufm-companion_amd64.deb) | Debian / Ubuntu 64-bit package installer | DEB Package |
| 🐧 **Linux Desktop** | [`ufm-companion-x86_64.rpm`](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest/download/ufm-companion-x86_64.rpm) | Fedora / RHEL / openSUSE 64-bit package installer | RPM Package |
| 🐧 **Linux Desktop** | [`ufm-companion-bin (AUR)`](https://aur.archlinux.org/packages/ufm-companion-bin) | Arch Linux AUR package (wraps the official AppImage) | AUR |
| 📦 **Source Code** | [GitHub Releases](https://github.com/Kilowatch/ultimate-file-manager-pro/releases/latest) | Complete source code archives | Zip / Tarball |

### 🧭 Which APK Should I Download?

Choosing the architecture-specific APK cuts your download size by **~65–70%** (from **~523 MB** down to **~152–175 MB**) with identical features:

1. **`arm64-v8a` (Most phones, tablets & newer TV boxes — Recommended):**
   - Pick `mobile-foss-release-arm64-v8a.apk` for almost any Android phone or tablet made after 2017 (Samsung Galaxy, Google Pixel, OnePlus, Xiaomi, Sony, Motorola, modern tablets).
   - Pick `tv-foss-release-arm64-v8a.apk` for 64-bit Android TV devices (Nvidia Shield TV Pro, Google TV Streamer, Fire TV Cube Gen 3).
2. **`armeabi-v7a` (32-bit TV sticks, older boxes & budget phones):**
   - Pick `tv-foss-release-armeabi-v7a.apk` for **Fire TV Stick** (Lite / HD / 4K / 4K Max Gen 1), **Xiaomi Mi Box 4 / Mi Box S**, **Chromecast with Google TV** (32-bit OS), **onn. 4K** boxes running 32-bit Android TV, and older budget Android TV boxes.
   - Pick `mobile-foss-release-armeabi-v7a.apk` for older or entry-level 32-bit Android phones.
3. **`x86_64` (Chromebooks, Windows WSA & 64-bit PCs):**
   - Pick `*-x86_64.apk` if you are running Android on an Intel/AMD Chromebook, Windows Subsystem for Android (WSA), or a 64-bit Android-x86 PC/emulator.
4. **`x86` (Legacy 32-bit Intel devices):**
   - Pick `*-x86.apk` only for older 32-bit Intel Android tablets or 32-bit x86 emulators.
5. **Universal (`mobile-foss-release.apk` / `tv-foss-release.apk`):**
   - Contains all four architectures combined in a single file (**~523 MB**). Choose this if you are unsure which CPU your device has or want one APK that installs on any device.

> [!NOTE]
> **How to check your device's CPU:** If you aren't sure, try **`arm64-v8a`** first on phones/tablets (or **`armeabi-v7a`** on TV sticks/boxes). If an APK does not match your device's CPU, Android safely stops with *"App not installed"* — simply install the **`armeabi-v7a`** or **Universal** APK instead. You can also check with `adb shell getprop ro.product.cpu.abi`.

> [!TIP]
> **Quick Installation on Android TV / Fire TV:**
> You can quickly install the TV edition on TV devices using the popular **Downloader** app by AFTVnews (available on Amazon Appstore & Google Play Store):
> 1. Open the **Downloader** app on your TV device.
> 2. Enter Quick Code **`1581139`** in the URL / Search bar.
> 3. The TV APK will automatically download and start installation.

---

## ✨ Features

- ⚡ **Dual-Pane, Tabbed, Flat & Custom Canvas Browsing**: Standalone, Tabbed Mobile Browser, Dual-Pane Twin Window (10%–90% draggable split, cross-pane Copy/Move/Compare, embedded side-by-side video player), Flat View, Mobile Custom Canvas Bento Dashboard, 7 browser view modes, natural sorting, multi-facet filters, and 22 hardware keyboard / Vim shortcuts.
- 🧰 **40-Tool Offline Suite (Unified Tools Hub)**: 14 PDF tools (Edit/Fill & Sign, Merge, Split, AES-256 Lock/Unlock, PDF↔Word, OCR Searchable PDF, Watermark, Crop, Markdown→PDF, and more), 8 Image tools (including offline ONNX AI Background Remover, Tesseract 5 OCR, QR Scanner, Collage, EXIF Privacy Suite), 7 Video tools (Trim, Join, Crop, Rotate, Mute, Speed, Video→GIF), 7 Audio tools (including neural RNNoise Voice Cleaner, Video→MP3, Convert, Cut, Join, Remove Silence, Speed & Pitch), and 4 Utilities (Document Scanner, GIF Creator, Storage Analyzer, Private Vault).
- 🎬 **Dual-Engine Media Player (`libmpv` Pro + ExoPlayer)**: Plays 41 video and 41 audio formats with HW/SW decoding, HDR-to-SDR tone mapping, Anime4K v4 & custom `.glsl` shaders, `libass` ASS/SSA & dual subtitles, synced `.lrc`/`.cdg` karaoke lyrics, 5-band EQ & 200% volume boost, PiP, background playback, and a built-in Mobile Music Tagger with MusicBrainz & cover art lookup.
- 🖼️ **Universal Image, Document & Archive Viewers**: Native LibRaw decoding for 27 Camera RAW formats, AVIF/JXL/HEIC/SVGZ, Mobile Swipe Cleaner Mode (Tinder-style triage), PDF/Office (`.pptx`/`.xlsx`/`.docx`/`.odp`/`.csv`) & EPUB 2/3 readers, 30+-language syntax-highlighted code editor, multi-format archives (`.zip` AES-256, `.7z`, `.rar` RAR1.5–RAR5 & split RARs, `.tar.*`, `.zst`), and First-Page Document Thumbnails.
- ☁️ **Multi-Protocol Network, Cloud & Sync**: Native Go SMB2/3 (with Server Mode & parallel transfers), SFTP/SCP, FTP/FTPS, WebDAV, Native C NFSv2–4, DLNA, AWS S3 / IDrive e2 / Custom S3, 7 built-in RClone providers (Filen, Drime, Mega, Koofr, Premiumize, Proton Drive, plus Box on Store builds) + Store OAuth clouds (Google Drive, Dropbox, OneDrive), and Two-Way Bidirectional & Instant Folder Sync.
- 📡 **Built-in Servers & Remote Control**: Built-in FTP (2121), SFTP (2222), DLNA Media Server (8200) & Renderer/DMR (8201), Embedded HTTPS Web Remote Manage (8444), Mobile TV Remote (Bluetooth HID & ADB over Wi-Fi), Wi-Fi Device Pairing, QR+PIN LAN Share, and 1-Click APK/XAPK Sideloading.
- 📥 **Multi-Segment HTTP & Zero-Seeding BitTorrent 2.0 Download Manager**: 1–16 parallel HTTP/HTTPS segments with dynamic work-stealing, live speed limiter, batch/wildcard expander, privacy-hardened `libtorrent4j` BitTorrent 2.0 / Magnet engine (`active_seeds = 0` strict zero-seeding), opt-in Smart Link Router, and Remote TV Download Manager.
- 🔐 **Security & Privacy**: Hardware-backed AES-256-GCM Encrypted Vault (AndroidKeyStore, PBKDF2 260k PIN, 16-char recovery code, `FLAG_SECURE`), 1 MB streaming `.ufmenc` file/folder encryption, Mobile App Lock, Protected Files guard, Conscrypt BoringSSL TLS 1.3, and TOFU certificate pinning.
- 🛠️ **Elevated Access & System Integration**: Built-in Local Wireless ADB, Porter, Shizuku, Shevery, and Root access; `UfmDocumentsProvider` SAF integration, custom Ringtone/SAF picker, 3 Home Screen Widgets, 3 Mobile Quick Settings Tiles, Pinned Shortcuts, Android TV Preview Channels, and Favorites Notification Badges (`1`–`99+`).
- 🎨 **UI/UX, Accessibility & 18 Languages**: 3 Mobile UI Styles (Default, Glassmorphism, Material Design), 15 Mobile / 4 TV themes, Material You, Colorblind Accessibility Mode, custom icons & tile colors, encrypted `.UFMConfig` Backup & Scheduled Auto-Backup, native Android TV interface (488 dedicated TV layouts, 3-state D-pad focus), and 18 full languages.
- 🖥️ **Native Windows & Linux Desktop Companions**: Rust + Tauri 2 desktop companions (Wayland-first on Linux, Sway/Hyprland/Niri ready) with dual-pane LAN browsing, streaming transfers, 1-click APK/XAPK sideloading, Remote TV Download Manager, TOFU TLS pinning, and 18 languages.

> [!TIP]
> **Looking for the full breakdown?** See [**`FEATURES.md`**](FEATURES.md) for the complete area-by-area reference covering every supported format, tool, protocol, setting, platform difference, and flavour distinction.

---

## 📸 Screenshots

### 📱 Mobile

<table align="center">
  <tr>
    <td align="center"><img src="docs/screenshots/mobile-main.jpeg" alt="Main file manager screen" width="280"></td>
    <td align="center"><img src="docs/screenshots/mobile-cloud.jpeg" alt="Network and cloud storage - SMB, SFTP, WebDAV, and more" width="280"></td>
    <td align="center"><img src="docs/screenshots/mobile-storage-access.jpeg" alt="Storage access" width="280"></td>
  </tr>
  <tr>
    <td align="center"><b>Main screen</b></td>
    <td align="center"><b>Network &amp; cloud</b></td>
    <td align="center"><b>Storage access</b></td>
  </tr>
</table>

> 🔐 When you first set up UFM you choose how much storage it can reach: grant access to the **specific folders** you select, or allow **full access** to all files on your device. No root required.

### 📺 Android TV / Fire TV

**Big-screen browser**

![Android TV and Fire TV big-screen browser](docs/screenshots/tv-browser.jpeg)

---

## ⚖️ FOSS Edition vs. Store Edition

To comply with open-source software guidelines and maximize privacy, the **FOSS build** removes all proprietary analytics, billing, and closed-source cloud SDK dependencies:

| Feature / Component | FOSS (GitHub / F-Droid) | Google Play | Amazon Appstore |
|---|---|---|---|
| **Privacy & Analytics** | 🚫 Zero Trackers / Zero Telemetry | Opt-in Firebase Analytics (EU Consent API); zero Crashlytics | 🚫 Zero Firebase / Zero GMS |
| **Proprietary Cloud (Google Drive, Dropbox, Box)** | 🚫 Omitted | ✅ Included | ✅ Included |
| **Microsoft OneDrive (MSAL)** | 🚫 Omitted | ✅ Included | 🚫 Omitted (MSAL requires GMS) |
| **Open Network & Cloud (SMB2/3, SFTP/SCP, FTP/FTPS, WebDAV, NFSv2–4, DLNA, S3/IDrive e2, RClone: Filen, Drime, Mega, Koofr, Premiumize, Proton Drive)** | ✅ Full Access | ✅ Full Access | ✅ Full Access |
| **In-App Support / Billing** | Direct GitHub Sponsors | Google Play Billing (Optional Tip Jar / Loyalty) | Amazon IAP (Optional Tip Jar) |
| **Updates** | Built-in GitHub Release Updater | Google Play Store | Amazon Appstore |
| **Source Code License** | GPL v3.0 | Proprietary Store Build Variants | Proprietary Store Build Variants |

> [!NOTE]
> All three flavours use UFM's local opt-in `CrashReportManager` (no Firebase Crashlytics SDK is bundled in any build) and strip ONNX Runtime telemetry.

---

## 📦 App Size & Storage Footprint

The standalone FOSS release is packaged as a universal, all-in-one APK (**~523 MB**, exact: `523.45 MB`) that includes native support for all 4 major Android CPU architectures (**ARM64**, **ARMv7**, **x86_64**, and **x86**) plus pre-bundled offline AI/OCR models. When installed on a device, only the device's specific architecture is used, resulting in an installed device footprint of **~180–280 MB** (Google Play AAB delivers a device-tailored **~135–155 MB** download; local unminified Debug APKs are **~565 MB**).

Instead of a barebones file explorer that offloads file operations to external cloud servers or requires 3rd-party companion apps, UFM is a **complete, 100% offline, privacy-first standalone workstation**:

| Component / Engine | Download Size (FOSS Release) | Installed Footprint (ARM64) | What It Does |
| :--- | :---: | :---: | :--- |
| 🧠 **ONNX Runtime 1.32 AI Engine** (`libonnxruntime.so`) | **143.43 MB** *(All 4 ABIs)* | **34.63 MB** | 16 KB-aligned offline neural network inference for Background Remover |
| ☁️ **Go Cloud & SMB2/3 Engine** (`libgojni.so`) | **98.40 MB** *(All 4 ABIs)* | **24.50 MB** | Go runtime, Rclone cloud backends & native SMB2/3 transfers |
| 📥 **BitTorrent 2.0 Engine** (`libtorrent4j.so`) | **59.31 MB** *(All 4 ABIs)* | **15.11 MB** | Native C++ `libtorrent` engine with zero-seeding compliance |
| 🖼️ **AVIF / AV1 Image Decoders** (`libaom`, `libdav1d`, `libcoder`, `libheif`) | **41.75 MB** *(All 4 ABIs)* | **8.60 MB** | Offline AVIF, AV1 & HEIF image decoding |
| 🎬 **FFmpeg 8.1.2 Media Engine** (`libavcodec`, `libavfilter`, `libavformat`, `libswscale`, `libavutil`) | **38.93 MB** *(ARM64 + ARMv7)* | **20.46 MB** | Offline Video/Audio Tools (Trim, Join, Crop, Rotate, Speed, GIF, Convert) & thumbnails |
| 🌈 **JPEG XL & HEVC Image Decoders** (`libjxl`, `libjxlcoder`, `libx265`, `libde265`, `libbrotlienc`, `libjxl_cms`, `libjxl_threads`) | **33.00 MB** *(All 4 ABIs)* | **7.81 MB** | Offline JPEG XL (`.jxl`) & HEVC/HEIC image decoding |
| 🔍 **Tesseract 5 & Leptonica OCR** (`libtesseract.so`, `libleptonica.so`) | **25.71 MB** *(All 4 ABIs)* | **6.71 MB** | Offline optical character recognition for Image OCR & Searchable PDFs |
| ▶️ **Built-in `mpv` Video Player** (`libmpv.so`) | **16.25 MB** *(ARM64 + ARMv7)* | **9.41 MB** | Hardware/software video playback with HDR & Anime4K shader support |
| 🔐 **Conscrypt TLS 1.3 Provider** (`libconscrypt_jni.so`) | **10.08 MB** *(All 4 ABIs)* | **2.70 MB** | Modern BoringSSL TLS 1.3 security for network & cloud connections |
| 📷 **Camera RAW Decoder** (`libraw.so`) | **5.32 MB** *(All 4 ABIs)* | **1.38 MB** | Offline camera RAW photo viewing & conversion (DNG, CR2, CR3, NEF, ARW, RAF) |
| 💬 **ASS/SSA Subtitle Renderer** (`libass.so`) | **3.79 MB** *(ARM64 + ARMv7)* | **1.93 MB** | Styled anime/movie subtitle rendering inside the built-in player |
| 🎙️ **LAME MP3, RNNoise & Native Bridges** (`libmp3lame`, `libffmpeg_jni`, `libswresample`, `libspake2`, etc.) | **2.59 MB** *(All 4 ABIs)* | **1.10 MB** | Offline MP3 encoding, neural Voice Cleaner (RNNoise), pairing & JNI bridges |
| 🗜️ **Zstandard Compression** (`libzstd-jni`) | **1.85 MB** *(All 4 ABIs)* | **0.45 MB** | High-speed `.zst` / `.tar.zst` archive compression & extraction |
| 🎨 **Native JPEG & PNG Codecs** (`libjpeg.so`, `libpngx.so`) | **1.76 MB** *(All 4 ABIs)* | **0.45 MB** | Hardware-independent JPEG & PNG codec acceleration |
| 🌐 **Native NFS Client** (`libnfs_jni.so`) | **1.38 MB** *(All 4 ABIs)* | **0.38 MB** | Native NFS v2/v3/v4 network share browsing & transfers |
| 📦 **Pre-Bundled AI/OCR Models & Assets** (`u2netp.onnx`, `eng.traineddata`, shaders, Web UI) | **7.83 MB** | **~8.5 MB** | Offline U²-Net-P cutout model, English OCR LSTM data, Anime4K shaders & remote UI |
| 🖌️ **UI Layouts, Icons & 18 Languages** (`res/` & `resources.arsc`) | **16.31 MB** | **16.31 MB** | Mobile + Android TV layouts, custom icon sets & 18 full translations |
| ⚡ **App Logic & Packaging** (`classes.dex` & `META-INF`) | **14.34 MB** *(R8-optimized)* | **~45–85 MB** *(with ART cache)* | 40-tool suite, dual-pane browser, PDF/Office viewers, Vault & Wi-Fi server |
| **TOTAL FOOTPRINT** | **523.45 MB** *(Universal FOSS APK)* | **~180–280 MB** *(Device)* | **Replaces 8+ separate apps (1 GB+ combined) completely offline** |

> 📖 *For a detailed non-technical and technical cross-architecture breakdown (including Debug vs. Release sizes), see [`size.md`](size.md).*

---

## 🖥️ Windows Companion App

UFM includes a native Windows desktop companion built with Rust and Tauri for ultra-low resource usage and instant performance.

| Feature | Details |
|---|---|
| 📁 **Dual-Pane File Browser** | Browse local Windows drives alongside connected Android filesystems |
| ⬆️⬇️ **Wi-Fi Transfer** | Fast folder tree sync and byte-accurate transfer progress |
| 📦 **Remote Sideloading** | Instantly sideload applications onto TV or Mobile from your desktop |
| 📥 **Remote TV Download Manager** | Dispatch HTTP/HTTPS URLs, Magnet links & `.torrent` files and monitor/control downloads on paired devices |
| 🌐 **18 Languages** | Full UI localization with offline Base64 flags |
| 🔐 **Local Security** | High-security TLS handshake with dynamic PIN verification |
| 🔍 **Zero-Conf Discovery** | Multi-NIC subnet UDP broadcast auto-discovery on local Wi-Fi (port 8086) |

### Building the Windows Companion
```bash
cd UFM-Windows
npm install
npm run tauri dev      # Development mode
npm run tauri build    # Production build (.exe & .msi)
```
*Detailed Windows documentation can be found at [UFM-Windows/README.md](UFM-Windows/README.md).*

---

## 🐧 Linux Companion App

UFM includes a native, Wayland-first Linux desktop companion built with Rust, GTK3, WebKitGTK, and Tauri 2. Designed for power users, it seamlessly integrates with standard desktop environments (GNOME, KDE Plasma) as well as modern Wayland tiling window managers (Hyprland, Sway, Niri).

| Feature | Details |
|---|---|
| 🪟 **Wayland-First Architecture** | Native Wayland protocol support, compositor server-side decorations (SSD), and proper `app_id` (`za.kilowatch.ufm-companion`) for window manager rules |
| 📁 **Dual-Pane File Browser** | Browse local POSIX storage (`/`, `$HOME`, `/media`, `/mnt`) side-by-side with connected Android devices |
| ⬆️⬇️ **Wi-Fi Streaming Transfer** | High-throughput chunked streaming transfer with real-time byte progress callbacks |
| 📦 **Remote Sideloading** | Drag-and-drop `.apk` or `.xapk` files onto the sideload zone to install applications remotely on your TV or phone |
| 📥 **Remote TV Download Manager** | Dispatch HTTP/HTTPS URLs, Magnet links & `.torrent` files and monitor/control downloads on paired devices |
| 🌐 **18 Languages** | Full UI localization with offline Base64 flags |
| 🔐 **TOFU TLS Pinning** | Trust-On-First-Use SHA-256 certificate fingerprint verification and dynamic PIN authentication |
| 🔍 **Zero-Conf Discovery** | Multi-NIC subnet UDP broadcast auto-discovery on local Wi-Fi (port 8086) |

### Building & Running the Linux Companion

#### Install (pick one)

```bash
# ⚡ One-line install (Linux: auto-picks .deb / .rpm / AUR / AppImage)
curl -fsSL https://raw.githubusercontent.com/Kilowatch/ultimate-file-manager-pro/main/UFM-Linux/scripts/install.sh | sh

# Pinned release, non-interactive:
curl -fsSL https://raw.githubusercontent.com/Kilowatch/ultimate-file-manager-pro/main/UFM-Linux/scripts/install.sh | sh -s -- --tag v2.3.9 --yes
```

> *Note: `install.sh` also includes experimental native source-build support for **FreeBSD** (see [`UFM-Linux/README.md`](UFM-Linux/README.md) for details).*

```bash
# AppImage (universal, no install)
chmod +x ufm-companion-x86_64.AppImage
./ufm-companion-x86_64.AppImage

# Debian / Ubuntu
sudo apt install ./ufm-companion_amd64.deb

# Fedora / RHEL / openSUSE
sudo dnf install ./ufm-companion-x86_64.rpm
# openSUSE: sudo zypper install ./ufm-companion-x86_64.rpm

# Arch Linux (AUR wraps the official AppImage → /opt/ufm-companion)
yay -S ufm-companion-bin
# or: paru -S ufm-companion-bin
```

> AUR sources live in [`UFM-Linux/packaging/aur/`](UFM-Linux/packaging/aur/) and the
> published package is at https://aur.archlinux.org/packages/ufm-companion-bin.

#### Prerequisites (Debian / Ubuntu / Pop!_OS)
```bash
sudo apt update && sudo apt install -y \
  libwebkit2gtk-4.1-dev \
  build-essential \
  curl \
  wget \
  file \
  libssl-dev \
  libayatana-appindicator3-dev \
  librsvg2-dev
```

#### Development & Packaging
```bash
cd UFM-Linux
npm install

# Run in development mode
npm run tauri dev

# Build universal AppImage, Debian and RPM packages
npm run tauri build -- --bundles appimage,deb,rpm
```
*Detailed Linux companion documentation can be found at [UFM-Linux/README.md](UFM-Linux/README.md).*
*AUR packaging sources: [UFM-Linux/packaging/aur/](UFM-Linux/packaging/aur/).*

---

## 🛠️ Building the Android App

To compile UFM from source using Gradle:

### Debug Builds (For local development)
```bash
# Android Mobile
./gradlew assembleMobileFossDebug

# Android TV
./gradlew assembleTvFossDebug
```

### Production Release Builds
```bash
# Android Mobile Release
./gradlew assembleMobileFossRelease

# Android TV Release
./gradlew assembleTvFossRelease
```
*Note: Signed release packages require configured signing keys in `app/build.gradle.kts` or `apksigner`.*

---

## 🛡️ AI Usage & Quality Assurance

Ultimate File Manager Pro maintains a transparent and disciplined approach to software development. While artificial intelligence is leveraged to accelerate development workflows, human oversight, rigorous engineering, and uncompromising security standards govern every single commit.

### 🤖 Role and Scope of AI (~20% of the Application)

AI tooling accounts for **approximately 20%** of the project's overall codebase, focused primarily on:
- **UX/UI Design & Ergonomics**: Designing modern layout structures, theme palettes (including high-contrast and colorblind modes), responsive dual-pane split views, and TV Leanback UI cards.
- **UI Prototyping & Styling**: Refining CSS/Tauri styles for the Windows companion and XML layouts for Android mobile and TV.
- **Micro-Interactions & Polish**: Scaffolding visual transitions, focus states, and user feedback cues.

> [!IMPORTANT]
> **Critical Systems Are 100% Human-Architected**: AI is never used autonomously for security-critical logic, low-level I/O primitives, cryptographic handshakes (TLS pinning / PIN pairing), background transfer engines, or protocol implementations (Go SMB/Rclone, SFTP, NFS, WebDAV, AWS S3).

### 🔍 How We Do It: The 4-Step Verification Gate

Every contribution—whether AI-assisted or human-written—must advance through four mandatory validation stages before it can be merged or committed to the repository:

```
┌────────────────────────┐
│  AI / Developer Draft  │
└───────────┬────────────┘
            │
            ▼
┌────────────────────────┐
│ 1. Code Inspection     │ ──► Manual review, static analysis & architectural validation
└───────────┬────────────┘
            │
            ▼
┌────────────────────────┐
│ 2. Quality Assurance   │ ──► Automated unit tests, syntax linters & layout regression
└───────────┬────────────┘
            │
            ▼
┌────────────────────────┐
│ 3. User Acceptance     │ ──► Real-device testing (Phone, Tablet, TV remote, PC)
└───────────┬────────────┘
            │
            ▼
┌────────────────────────┐
│ 4. Security Audit      │ ──► Zero-telemetry audit, scoped storage, R8 rules & pre-commit gate
└───────────┬────────────┘
            │
            ▼
┌────────────────────────┐
│   Committed to Repo    │
└────────────────────────┘
```

#### 1. 👁️ Step 1: Code Inspection & Human Peer Review
- **Full Source Inspection**: Every generated line or suggestion is critically audited line-by-line by human maintainers before entering the codebase.
- **Architectural Conformance**: Code must adhere strictly to repository patterns, including dual-pane coordination, clean separation of concerns, and Kotlin/Rust best practices.
- **Anti-Bloat & Dependency Minimization**: Generated code is stripped of unnecessary abstractions, unused dependencies, or boilerplate that could inflate APK/binary size or degrade runtime performance.

#### 2. 🧪 Step 2: Quality Assurance (QA)
- **Automated Test Execution**: All existing unit and integration tests (such as transfer preflight checks, conflict resolution, and state engines) are run to verify zero regressions.
- **Cross-Form-Factor Consistency**: Layouts are validated across dynamic aspect ratios, split-screen multi-window modes, and orientations (portrait and landscape).
- **TV D-Pad Focus Validation**: Android TV interfaces undergo specialized focus-engine verification to ensure smooth 5-way D-pad navigation without dead zones or focus traps.

#### 3. 📱 Step 3: User Acceptance Testing (UAT)
- **Physical Hardware Testing**: Builds are deployed and tested on physical hardware—including Android smartphones, tablets, Android TV / Fire TV streaming sticks/boxes, and Windows 10/11 desktops.
- **Real-World File Workflows**: Core file operations are tested under actual operating conditions: handling thousands of files, large multi-gigabyte transfers over local Wi-Fi, background task persistence, and network disconnect/resume scenarios.
- **Touch & Remote Ergonomics**: Real-world usability checks ensure touch targets meet accessibility standards on mobile, while remote navigation feels natural and fast on TV screens.

#### 4. 🔒 Step 4: Security & Privacy Audits (Pre-Commit Gate)
- **Zero-Telemetry & Privacy Enforcement**: The FOSS build is verified to ensure zero analytics SDKs, trackers, third-party network pings, or background data collection are present.
- **Least-Privilege Scoped Storage**: Permissions are audited to guarantee UFM only requests the exact Android permissions required for user-selected storage access.
- **Cryptographic & Network Safety**: TLS certificate pinning and PIN authentication logic for the Windows companion app are audited for tamper resistance.
- **R8 / ProGuard Optimization Audits**: Custom keep rules are reviewed to prevent reflection vulnerabilities and maintain >80% optimization, obfuscation, and shrinking scores without leaking symbols.
- **Commit Gate Sign-Off**: Only after passing all four verification levels is code authorized to be committed to the repository.

---

## 💖 Community & Support

Support project development, ask questions, or connect with the community:

- 🌐 **Website**: [www.kilowatch.co.za](https://www.kilowatch.co.za)
- 💖 **GitHub Sponsors**: [Sponsor @Kilowatch](https://github.com/sponsors/Kilowatch)
- 💬 **XDA Developers Forum**: [Ultimate File Manager Pro on XDA](https://xdaforums.com/t/app-free-ultimate-file-manager-pro-dual-pane-android-mobile-android-tv-foss-edition-available.4791958/)
- Reddit Community: [r/UFManagerPro](https://www.reddit.com/r/UFManagerPro/)

---

## 📄 License

Ultimate File Manager Pro is licensed under the **GNU General Public License v3.0**. See the [LICENSE](LICENSE) file for complete details.

For bundled native media, graphics, and network libraries (including `libmpv`, `libass`, `FFmpeg`, `libplacebo`, `FreeType`, `FriBidi`, `HarfBuzz`, `shaderc`, `fast_float`, `LibRaw`, and `libnfs`), exact build scripts, and local patches, see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
