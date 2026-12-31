# Implementation Plan: Full Application Dependency Audit & Modernization

## Goals
Upgrade all **49 eligible outdated Gradle dependencies** (build toolchain, AndroidX, Store/Cloud SDKs, networking/crypto/server libraries, archive/document/image/UI/elevated-access libraries, and testing stack) to their latest stable versions, remediating **60+ known CVEs** while preserving Android View compatibility (`skydoves:balloon 1.7.6`), legacy OLE2 Office support (`org.apache.poi 3.17`), and UFM's Android ICU lone-surrogate FTP guard (`FtpResponseEncoder.java`).

Success matches every criterion in `.plans/spec.md`:
- All 49 dependencies upgraded and centralized in `gradle/libs.versions.toml`
- Zero compile errors across all 6 build flavours (`mobileGoogle`, `tvGoogle`, `mobileAmazon`, `tvAmazon`, `mobileFoss`, `tvFoss`)
- Clean `mobileGoogleRelease` R8 build with zero missing-class warnings and no new blanket wildcard keeps
- All unit tests passing (including all 33 Robolectric test classes)
- `licenseeAndroidMobileGoogleDebug` succeeding and regenerating `app/src/main/res/raw/licenses.json`
- All policy/terms HTML & XML files synchronized with updated library versions (with non-English `strings_policy.xml` translation cleanup applied)

---

## Architecture Overview

### Phased Rollout Strategy (Safe Dependency Layering)
Upgrading 49 dependencies simultaneously in one blind commit makes compile/runtime regressions difficult to isolate. Execution is structured into **Setup & Foundation first**, followed by **6 non-overlapping parallel tracks** (Tracks A–F), with an incremental Gradle compilation gate between the toolchain upgrade and the library tracks:

```mermaid
flowchart TD
    S["Phase 0: Setup & Foundation<br/>(Gradle 9.9.4, AGP 9.5.3, Kotlin 2.5.0, KSP 2.3.16,<br/>libs.versions.toml, app/build.gradle.kts, proguard-rules.pro)"]
    S --> A["Track A: Room 2.8.5<br/>(9 RoomDatabase builders)"]
    S --> B["Track B: AndroidX / Biometric / Media3<br/>(4 Biometric callers, MjpegExtractor, MediaSession)"]
    S --> C["Track C: SDKs & Net/Crypto<br/>(Billing 9.2.1, Firebase 24, MSAL 8.7.1,<br/>Ktor 3.6.3 / Netty 4.2.22, SSHD 2.21, FtpServer 1.2.1, BC 1.87)"]
    S --> D["Track D: Media / Docs / Porter<br/>(AvifCoder 3.0.2, JxlCoder 2.6.1, Coil 3.7.0,<br/>CommonMark 0.33.0, zstd-jni 1.6.0-3, Porter 0.9.1)"]
    S --> E["Track E: Testing Stack<br/>(Robolectric 4.18.1, AndroidX Test 1.7.0 / 1.3.0)"]
    A & B & C & D & E --> V["Verification Gate<br/>(Debug + Flavour Builds + Release R8 + Unit Tests)"]
    V --> F["Track F: Policy & License Sync<br/>(strings_policy.xml + 18 locale cleanups, HTML Terms/Privacy,<br/>LicensesActivity.kt, licensee -> res/raw/licenses.json, CHANGELOG.md)"]
```

### Key Architectural Decisions
1. **Remove Netty 4.1.136.Final manual pins when upgrading Ktor to 3.6.3:** Ktor `3.6.3` (`ktor-server-netty-jvm-3.6.3.pom`) natively depends on Netty `4.2.22.Final` (the latest 4.2 release). Retaining the 6 `io.netty:*:4.1.136.Final` pins in `app/build.gradle.kts` would force a Netty 4.1/4.2 classpath mismatch and crash all 4 embedded Ktor servers at runtime.
2. **Retain `FtpResponseEncoder.java` shadow + `StripFtpEncoder` transform on FtpServer 1.2.1:** Although `ftpserver-core:1.2.1` fixed `FTPSERVER-499` (`ThreadLocal<CharsetEncoder>`), it does not include UFM's `.onMalformedInput(REPLACE).onUnmappableCharacter(REPLACE)` guard against Android ICU `U_ILLEGAL_ARGUMENT_ERROR` on lone UTF-16 surrogates.
3. **Hold `skydoves:balloon` at `1.7.6` and `org.apache.poi` at `3.17`:** Balloon `2.0.0+` is Compose Multiplatform-only (breaks `Balloon.Builder` Views). Apache POI `5.x/6.x` pulls in `java.awt.*` (used by `HSLFSlideShow`/`HSLFTextShape`/`HSLFPictureShape`) and `log4j-api`, and `6.x` requires Java 17 bytecode.
4. **Keep & upgrade all existing dependencies (per clarification A1):** Keep and upgrade `androidx.leanback:leanback` (`1.0.0 → 1.2.0`), `io.ktor:ktor-server-content-negotiation` (`3.5.0 → 3.6.3`), `io.ktor:ktor-server-status-pages` (`3.5.0 → 3.6.3`), `org.apache.sshd:sshd-scp` (`2.17.1 → 2.21.0`), and leave existing `libs.versions.toml` aliases intact. Only the 6 manual `io.netty:*:4.1.136.Final` pins are removed because Ktor `3.6.3` natively pulls in Netty `4.2.22.Final`.
5. **Centralize versions in `gradle/libs.versions.toml`:** Move hardcoded dependency versions in `build.gradle.kts` and `app/build.gradle.kts` (`licensee`, `billing-ktx`, `amazon-appstore-sdk`, `ktor`, `commons-net`, `sshd`, `ftpserver-core`, `bouncycastle`, `slf4j-android`, `desugar_jdk_libs`, `work`, `biometric`, `documentfile`, `gson`, `robolectric`, `androidx.test:core`) into the version catalog.
6. **AGP 9.5.3 + Kotlin 2.5.0 DSL:** Migrate `kotlinOptions { jvmTarget = "11" }` to top-level `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_11) } }`. Test `gradle.properties:23-24` (`android.builtInKotlin=false`, `android.newDsl=false`) under AGP 9.5.3; if AGP 9.5.3 rejects them, remove both flags and drop `alias(libs.plugins.kotlin.android)` in favor of AGP's built-in Kotlin.

---

## Files to Create
### `Fix/dependency_upgrade_test_checklist.md`
- **What:** Standalone copy of the 10-section Manual Regression & Feature Test Checklist (per clarification A5) for easy post-implementation verification across Mobile, Android TV, Google, Amazon, and FOSS builds.

### `app/src/test/resources/robolectric.properties` *(conditional — only if JDK < 21 is used for unit tests)*
- **What:** Sets default Robolectric test SDK (`sdk=35`) if the local Gradle JVM is JDK 17 (since Robolectric `4.16+` requires JDK 21 to run SDK 36/37 sandboxes).
- **Key details:** Omit this file if Gradle executes on JDK 21 and all 33 Robolectric test classes pass on SDK 37.

---

## Files to Modify

### Phase 0: Setup & Foundation
#### `gradle/wrapper/gradle-wrapper.properties`
- **What:** Upgrade Gradle Wrapper `9.4.1 → 9.9.4`.
- **Key details:**
  - Line 4: `distributionUrl=https\://services.gradle.org/distributions/gradle-9.9.4-bin.zip`
  - Line 7: `distributionSha256Sum=b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b`

#### `gradle/libs.versions.toml`
- **What:** Update all 49 outdated versions (including `leanback = "1.2.0"`) and add catalog entries for previously hardcoded dependencies, keeping existing aliases intact (per clarification A1).
- **Key details:**
  - Build/Plugins: `agp = "9.5.3"`, `kotlin = "2.5.0"`, `ksp = "2.3.16"`, `googleGmsGoogleServices = "4.6.0"`, `licensee = "1.14.1"`, `desugarJdkLibs = "2.1.5"`
  - AndroidX: `coreKtx = "1.20.0"`, `appcompat = "1.8.0"`, `activity = "1.13.1"`, `constraintlayout = "2.2.2"`, `leanback = "1.2.0"`, `tvprovider = "1.1.0"`, `lifecycleRuntimeKtx = "2.11.1"`, `recyclerview = "1.4.0"`, `viewpager2 = "1.1.0"`, `work = "2.12.0"`, `biometric = "1.4.0"`, `documentfile = "1.1.0"`, `room = "2.8.5"`, `browser = "1.10.0"`, `webkit = "1.18.0"`, `media3 = "1.11.2"`
  - Coroutines & SDKs: `coroutines = "1.11.0"`, `firebaseAnalytics = "24.0.0"`, `billing = "9.2.1"`, `amazonAppstore = "3.0.9"`, `msal = "8.7.1"`
  - Net/Server/Crypto: `ktor = "3.6.3"`, `commonsNet = "3.13.0"`, `sshd = "2.21.0"`, `ftpserver = "1.2.1"`, `bouncycastle = "1.87"`, `slf4jAndroid = "2.0.20-0"`
  - Archive/Docs/Image/UI/Elevated: `zip4j = "2.12.0"`, `xz = "1.13"`, `zstd = "1.6.0-3"`, `commonmark = "0.33.0"`, `coil = "3.7.0"`, `avif-coder = "3.0.2"`, `jxl-coder = "2.6.1"`, `apng4android = "3.0.5"`, `zxing = "3.6.0"`, `gson = "2.15.0"`, `lottie = "6.7.1"`, `porter = "0.9.1"`
  - Held (with comments): `balloon = "1.7.6"` (Compose-only 2.x), `poi = "3.17"` (Android OLE2/AWT compat)
  - Test: `robolectric = "4.18.1"`, `androidxTestCore = "1.7.0"`, `junitVersion = "1.3.0"`, `espressoCore = "3.7.0"`

#### `build.gradle.kts`
- **What:** Replace hardcoded `id("app.cash.licensee") version "1.14.1" apply false` (L7) with `alias(libs.plugins.licensee) apply false`.

#### `settings.gradle.kts`
- **What:** Remove dead `resolutionStrategy` block for `com.google.android.gms.oss-licenses-plugin` (L12–18).

#### `gradle.properties`
- **What:** Verify `android.builtInKotlin=false` and `android.newDsl=false` (L23–24) with AGP `9.5.3`. If deprecated/unsupported in 9.5.3, remove both lines and migrate `plugins {}` to built-in Kotlin.

#### `app/build.gradle.kts`
- **What:** Modernize Kotlin DSL, switch hardcoded deps to `libs.*`, remove Netty 4.1 pins, remove obsolete `checkAarMetadata` workaround.
- **Key details:**
  - L315–317: Replace `kotlinOptions { jvmTarget = "11" }` with top-level `kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }`.
  - L345–347: Remove empty `configurations.all { }`.
  - L372–389: Upgrade all 4 `ktor-server-*` deps (`core`, `netty`, `content-negotiation`, `status-pages`) to `3.6.3` via `libs.ktor.*`, and **remove all 6 `io.netty:*:4.1.136.Final` pins**.
  - L461: Update `com.github.luben:zstd-jni:1.5.7-16@aar` → `"com.github.luben:zstd-jni:${libs.versions.zstd.get()}@aar"`.
  - L638–642: Remove `if (name.startsWith("check") && name.endsWith("AarMetadata")) { enabled = false }`.
  - Keep `StripFtpEncoder` (`L19–48, 342–360`) for `ftpserver-core:1.2.1`.

#### `app/proguard-rules.pro`
- **What:** Only modify where strictly required by upgraded libraries (per clarification A4; leave existing dead rules untouched and never add blanket wildcards).
- **Key details:**
  - Verify `avif-coder 3.0.2` JNI class names match L433–438 (`com.radzivon.bartoshyk.avif.coder.**`) and add only surgical `-dontwarn` / reflection-point keeps if `assembleMobileGoogleRelease` flags any new missing classes (e.g., Netty 4.2 optional deps).

---

### Track A — Room Databases (`2.6.1 → 2.8.5`)
Modify all 9 `RoomDatabase` builders to replace deprecated `.fallbackToDestructiveMigration()` with `.fallbackToDestructiveMigration(dropAllTables = true)`:
1. `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/db/BookmarkDatabase.kt:30`
2. `app/src/main/java/za/kilowatch/ultimatefilemanager/download/db/DownloadDatabase.kt:43` (also verify `MIGRATION_1_2` at L26–27)
3. `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/UfmIndexingDatabase.kt:65`
4. `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinDatabase.kt:23`
5. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/renamer/StorageRenameDatabase.kt:26`
6. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/HiddenFilesDatabase.kt:26`
7. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailDatabase.kt:26`
8. `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailDatabase.kt:26`
9. `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/history/PlaybackHistoryDatabase.kt:30`

---

### Track B — AndroidX Biometric (`1.4.0`), Media3 (`1.11.2`) & Core/Activity
- `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkHubActivity.kt:793`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TransferSettingsActivity.kt:183`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/security/SecurityDialogHelper.kt:346`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/security/SecurityUnlockActivity.kt:283`
  - **What:** Verify `setDeviceCredentialAllowed(true)` in API < 30 branches compiles under `androidx.biometric:1.4.0` (add `@Suppress("DEPRECATION")` on `TransferSettingsActivity.kt:183` and `SecurityDialogHelper.kt:346` for consistency, or switch to `setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)` if removed).
- `app/src/main/java/za/kilowatch/ultimatefilemanager/media/MjpegExtractor.kt:159-160, 257-258, 309-317`
  - **What:** Verify `Ac3Extractor` & `Ac3Util.parseAc3SyncframeInfo` compile under `media3:1.11.2`; add `@OptIn(UnstableApi::class)` if required.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlaybackService.kt:702-722` & `MediaSessionCallback.kt:19-43`
  - **What:** Verify `MediaSession` thread assertions (Media3 1.11.0+ throws `IllegalStateException` on off-main-thread state access).

---

### Track C — Store/Cloud SDKs & Networking/Crypto
- `app/src/google/java/za/kilowatch/ultimatefilemanager/billing/SupporterLoyaltyActivity.kt:307-309`
  - **What:** Update `priceFor(sku)` for Billing 9.2.1 multi-offer forward compatibility:
    ```kotlin
    return billingManager.productDetails[sku]?.let { details ->
        details.oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice
            ?: details.oneTimePurchaseOfferDetails?.formattedPrice
    } ?: ""
    ```
- `app/src/google/java/za/kilowatch/ultimatefilemanager/billing/BillingManager.kt:54-177`
  - **What:** Verify all `BillingClient` / KTX coroutine extension calls compile cleanly against `billing-ktx:9.2.1`.
- `app/src/main/java/org/apache/ftpserver/listener/nio/FtpResponseEncoder.java:1-25`
  - **What:** Update class Javadoc comment to document that `ftpserver-core:1.2.1` fixed `FTPSERVER-499` thread safety upstream, while this local shadow is retained specifically for Android ICU `.onMalformedInput(REPLACE).onUnmappableCharacter(REPLACE)` lone-surrogate safety.
- Verify zero compile regressions in `Analytics.kt`, `MsalProvider.kt`, `OnedriveShareClient.kt`, `AmazonBillingManager.kt`, `WebShareServer.kt`, `FileServer.kt`, `DlnaRendererServer.kt`, `UfmDlnaServer.kt`, `UfmSftpServer.kt`, `PpkKeyParser.kt`, `AdbManager.kt`.

---

### Track D — AvifCoder (`3.0.2`), JxlCoder (`2.6.1`), Coil3 (`3.7.0`), CommonMark (`0.33.0`) & Porter (`0.9.1`)
- `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/AvifDecoder.kt:12-13, 61-72`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolImageDecoder.kt:13-14, 143, 215-226`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailCacheManager.kt:427-430`
- `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailCacheManager.kt:893-896`
  - **What:** Verify `HeifCoder.getSize(bytes)`, `decode(bytes, PreferredColorConfig)`, and `decodeSampled(bytes, w, h, PreferredColorConfig)` signatures under `avif-coder:3.0.2`; adapt call sites if v3.0.x changed signatures or constructors.
- Verify zero compile regressions in `PdfToolboxEngine.kt` (CommonMark 0.33.0), `ShizukuShellWrapper.kt` / `ElevatedAccessProbe.kt` / `ElevatedAccessActivity.kt` (Porter 0.9.1), and all 27 Coil3 callers.

---

### Track E — Unit & Instrumented Tests
- `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MediaFormatSupportTest.kt:17`
- `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/SvgAnimationHelperTest.kt:16`
- `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/VideoInfoExtractorTest.kt:19`
  - **What:** Remove deprecated `@Config(manifest = Config.NONE)` (unsupported/legacy in Robolectric 4.18.1).
- Verify all 33 Robolectric test classes pass under Robolectric `4.18.1` + `androidx.test:core:1.7.0` (if Gradle runs on JDK 17 instead of JDK 21, add `app/src/test/resources/robolectric.properties` with `sdk=35`).

---

### Track F — Policy, Licensing & Compliance Sync
- `app/src/main/res/values/strings_policy.xml:248, 257, 263, 264, 736`
  - **What:** Update hardcoded versions: BouncyCastle `1.83 → 1.87`, Lottie `v6.3.0 → v6.7.1`, ONNX Runtime `1.20.0 → 1.32.0`, CommonMark `0.24.0 → 0.33.0`.
  - **Translation Cleanup Rule:** For every string key modified in English `app/src/main/res/values/strings_policy.xml`, delete that same key from all 18 non-English `app/src/main/res/values-*/strings_policy.xml` files.
- `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt:265, 328`
  - **What:** Update stale Porter SDK display version `"0.1.0" → "0.9.1"`.
- `WEBSITE/UFMTerms.html:1839, 1859, 1865, 1866` & `URL/UFMTerms.html:1720, 1740, 1746, 1747`
  - **What:** Sync BouncyCastle (`1.87`), Lottie (`v6.7.1`), ONNX Runtime (`1.32.0`), CommonMark (`0.33.0`).
- `WEBSITE/UFMPrivacyPolicy.html:2220, 2232` & `URL/UFMPrivacyPolicy.html:2056`
  - **What:** Replace stale `avif-android (org.aomedia.avif.android)` reference with `avif-coder (io.github.awxkee:avif-coder)` and update Lottie to `v6.7.1`.
- `app/src/main/res/raw/licenses.json`
  - **What:** Auto-regenerated by `./gradlew licenseeAndroidMobileGoogleDebug`.
- `CHANGELOG.md`
  - **What:** Add a single batched `### Changed` / `### Security` entry under the current top version header (no version bump).

---

## Data Model
No Room schema or database version changes. All 9 Room databases keep their current schema versions and `exportSchema = false`; only the builder call `.fallbackToDestructiveMigration()` is updated to `.fallbackToDestructiveMigration(dropAllTables = true)` for Room 2.8.5 compatibility.

---

## Dependencies
- **49 Upgraded:** See Complete Dependency Audit Summary in `.plans/spec.md` (including `leanback 1.2.0`, all 4 `ktor-server-* 3.6.3`, and `sshd-scp 2.21.0` per clarification A1).
- **Netty Pins Removed:** The 6 stale `io.netty:*:4.1.136.Final` manual pins are removed because Ktor `3.6.3` natively pulls in Netty `4.2.22.Final`.
- **2 Held:** `com.github.skydoves:balloon:1.7.6` (View-only) and `org.apache.poi:poi:3.17` + `poi-scratchpad:3.17` (Android OLE2/AWT compat).

---

## Test Plan
1. **Incremental Compilation Gate (Debug Google):**
   ```powershell
   .\gradlew.bat assembleMobileGoogleDebug
   ```
2. **All Flavour Verification (Amazon, FOSS, TV):**
   ```powershell
   .\gradlew.bat assembleMobileAmazonDebug assembleMobileFossDebug assembleTvGoogleDebug
   ```
3. **Release R8 / ProGuard Verification:**
   ```powershell
   .\gradlew.bat assembleMobileGoogleRelease
   ```
   Verify zero R8 missing-class errors and confirm `zstd-jni:1.6.0-3@aar` & `avif-coder:3.0.2` package cleanly.
4. **Unit Test Suite (All 33 Robolectric + Plain JUnit Tests):**
   ```powershell
   .\gradlew.bat testMobileGoogleDebugUnitTest
   ```
5. **Licensee Compliance & Regeneration:**
   ```powershell
   .\gradlew.bat licenseeAndroidMobileGoogleDebug
   ```
   Verify `app/src/main/res/raw/licenses.json` is regenerated cleanly with zero disallowed licenses.
6. **Manual Regression & Feature Test Checklist (Post-Build on Mobile & Android TV):**

   #### 0. In-Place Upgrade Backwards Compatibility (`adb install -r` over existing `v2.3.9` install)
   - [ ] **Pre-upgrade seed (on current `v2.3.9` build):** Create bookmarks, start/complete a download, run file indexing, move a file to Recycle Bin, set a playback resume position, configure a scheduled Sync/AutoBackup worker, sign in to OneDrive (MSAL), save an SFTP/FTP connection & local SFTP host key, enable App Lock / Vault, and export a settings backup.
   - [ ] **Install upgraded APK over existing install** (`adb install -r` — do NOT uninstall or clear app data).
   - [ ] **Verify zero data loss on launch:** App starts cleanly with zero Room schema/migration crashes; all bookmarks, download history, indexed search results, Recycle Bin items, thumbnails, hidden-file rules, renamed storage tiles, and playback resume positions are intact.
   - [ ] **Verify persisted sessions & credentials:** OneDrive silent token refresh succeeds without re-login (`MSAL 8.7.1`), saved FTP/SFTP/cloud connections & `.ppk`/PEM/host keys work (`SSHD 2.21.0`, `BouncyCastle 1.87`), App Lock / Vault unlocks with existing biometric/PIN (`Biometric 1.4.0`), previously scheduled WorkManager periodic jobs remain scheduled (`Work 2.12.0`), and a pre-upgrade settings backup imports cleanly (`Gson 2.15.0`).

   #### 1. App Startup, Core UI, Navigation & Flavours (`core-ktx 1.20.0`, `appcompat 1.8.0`, `activity 1.13.1`, `constraintlayout 2.2.2`, `recyclerview 1.4.0`, `viewpager2 1.1.0`, `lifecycle 2.11.1`, `lottie 6.7.1`, `coroutines 1.11.0`)
   - [ ] Cold-start app on **Mobile** and **Android TV** (no startup crash, edge-to-edge system bar insets render cleanly on Android 15+/16/17).
   - [ ] Switch Light / Dark / System themes and accent colors (`AppCompatDelegate`).
   - [ ] Navigate Standalone, Tabbed (`TabbedBrowserActivity` ViewPager2 tabs), and Twin Window modes; verify smooth scrolling in large folders (`RecyclerView`) and hardware Back / predictive back gesture on both Mobile and TV.
   - [ ] Open an empty folder / empty storage view to confirm **Lottie** empty-state animations play without OOM or blend artifacts.
   - [ ] Verify **Balloon** tooltips in Browser Guide / Tab Guide still anchor and dismiss properly (confirms `balloon 1.7.6` hold).
   - [ ] Verify **Amazon** (`mobileAmazon` / `tvAmazon`) and **FOSS** (`mobileFoss` / `tvFoss`) installs launch cleanly with OneDrive/Google Drive/Billing appropriately hidden/disabled.

   #### 2. Room Databases & Persistent State (`room 2.8.5`)
   - [ ] **Bookmarks (`BookmarkDatabase`):** Add, rename, group, reorder, and delete bookmarks; restart app and confirm persistence.
   - [ ] **Downloads (`DownloadDatabase`):** Start, pause/resume, and inspect download history (also verify upgrade from existing DB v1→v2 if testing over an existing install).
   - [ ] **Indexing & Recents (`UfmIndexingDatabase` + `@Fts4`):** Trigger file indexing, run a full-text search query, and open Recents.
   - [ ] **Recycle Bin (`RecycleBinDatabase`):** Delete a test file to Recycle Bin, view it, restore it, and permanently empty Recycle Bin.
   - [ ] **Thumbnails & Hidden Files (`LocalThumbnailDatabase`, `NetworkThumbnailDatabase`, `HiddenFilesDatabase`, `StorageRenameDatabase`):** Browse local & network image folders, toggle hidden files, and rename a storage tile.
   - [ ] **Playback History (`PlaybackHistoryDatabase`):** Play a video partway, exit, and verify resume position is saved.

   #### 3. Security & Biometrics (`biometric 1.4.0`, `bouncycastle 1.87`, `slf4j-android 2.0.20-0`)
   - [ ] Enable App Lock / Vault / Bookmark Hub / Transfer Settings lock and authenticate with **Biometrics** (fingerprint/face) AND **Device Credential** (PIN/pattern fallback, especially on API 26–29 if available).
   - [ ] Cancel biometric prompt and verify clean error handling without crash.
   - [ ] Test SSH key import (`.ppk` / PEM / Ed25519 / ECDSA / RSA) and self-signed TLS certificate generation (`BouncyCastle 1.87`).

   #### 4. Storage, SAF & Archives (`documentfile 1.1.0`, `zip4j 2.12.0`, `xz 1.13`, `zstd-jni 1.6.0-3`)
   - [ ] Grant and browse an external SD card / USB OTG / SAF tree folder (`DocumentFile.fromTreeUri`), create/rename/delete a file inside it.
   - [ ] **ZIP (`zip4j`):** Compress files into a password-protected AES ZIP, browse inside `ZipViewerActivity`, test wrong-password error prompt, then extract with correct password.
   - [ ] **ZSTD (`zstd-jni:1.6.0-3@aar`):** Compress and extract a `.zst` and `.tar.zst` archive (verifies Android native `libzstd-jni.so` loads cleanly with 16 KB page alignment).
   - [ ] **XZ / 7z (`tukaani:xz 1.13`):** Compress and extract a `.xz` / `.tar.xz` and `.7z` (LZMA2) archive.

   #### 5. Networking, Servers & Remote Protocols (`ktor 3.6.3` + `netty 4.2.22.Final`, `commons-net 3.13.0`, `sshd 2.21.0`, `ftpserver 1.2.1`)
   - [ ] **Remote Manager (`FileServer` / Ktor + Netty 4.2):** Start Remote Manager, open the web UI from a desktop/phone browser, upload and download a large file (>50 MB) to verify streaming & keep-alive.
   - [ ] **Web Share (`WebShareServer` / Ktor + Netty 4.2):** Share a file/folder over HTTP/HTTPS and download it from another device.
   - [ ] **DLNA Server & Renderer (`UfmDlnaServer`, `DlnaRendererServer` / Ktor + Netty 4.2):** Start DLNA server, discover it from a DLNA client/TV, and stream a video/audio file.
   - [ ] **Local FTP Server (`UfmFtpServer` / FtpServer 1.2.1 + `FtpResponseEncoder`):** Start local FTP server, connect from an FTP client, list/upload/download files, and test a non-ASCII / unusual username to confirm no ICU crash.
   - [ ] **Local SFTP Server (`UfmSftpServer` / SSHD 2.21.0):** Start local SFTP server, connect with password AND public-key auth, browse/upload/download files.
   - [ ] **FTP / FTPS Client (`FtpShareClient` / Commons-Net 3.13.0):** Connect to an FTP and explicit/implicit FTPS server, list directories, upload, and download.
   - [ ] **SFTP Client (`SshShareClient` / SSHD 2.21.0):** Connect to a remote SFTP server (password & key auth), browse, transfer, and disconnect.

   #### 6. Media Playback & Image Decoding (`media3 1.11.2`, `coil 3.7.0`, `avif-coder 3.0.2`, `jxl-coder 2.6.1`, `apng 3.0.5`, `webkit 1.18.0`)
   - [ ] **Video & Audio (`UFMPlayerActivity`, `UFMPlaybackService`, `TwinWindowPlayerFragment`, `SlideShowActivity`):** Play MP4/MKV, HLS/DASH/RTSP stream, an AC3/MJPEG file (`MjpegExtractor`), toggle subtitles & audio tracks, and test background playback + notification/headset media button controls (`MediaSession` main-thread check).
   - [ ] **AVIF (`avif-coder 3.0.2`):** View `.avif` images in `ImageViewerActivity`, check thumbnails in local & network grids, and convert/process an AVIF in Image Tools (`ToolImageDecoder`).
   - [ ] **JPEG XL (`jxl-coder 2.6.1`):** View `.jxl` images, check thumbnails, and save/export an image as `.jxl` (`ImageSaveHelper`).
   - [ ] **Animated Images & SVG (`coil 3.7.0`, `apng 3.0.5`, `webkit 1.18.0`):** Open animated GIF, animated WebP, animated PNG (`.apng`), static `.svg`/`.svgz`, and an animated SVG (`SvgAnimationPlayerView` using `WebViewAssetLoader`).

   #### 7. Documents, QR, JSON & Background Tasks (`commonmark 0.33.0`, `zxing 3.6.0`, `gson 2.15.0`, `work 2.12.0`, `poi 3.17`)
   - [ ] **Markdown to PDF (`CommonMark 0.33.0`):** Convert a `.md` file containing GFM tables to PDF via PDF Toolbox and verify table rendering.
   - [ ] **Legacy Office (`poi 3.17` hold):** Open a `.doc`, `.xls`, and `.ppt` file in their viewers and confirm thumbnails render.
   - [ ] **QR Code (`zxing 3.6.0`):** Generate a QR code (Web Share / TV pairing) and scan a QR code using Photo QR Scanner.
   - [ ] **JSON / Metadata (`gson 2.15.0`):** Fetch album cover art / MusicBrainz tags in Audio Tag Editor and test cloud/download credential JSON persistence.
   - [ ] **Background Workers (`work 2.12.0`):** Run a sync job (`SyncWorker` expedited + `AdvancedSyncWorker`), a media tool job (`MediaOperationWorker` / `ToolOperationWorker`), and verify foreground progress notifications & completion status.

   #### 8. Store, Billing, Analytics & Cloud Auth (`billing-ktx 9.2.1`, `amazon-appstore-sdk 3.0.9`, `firebase-analytics 24.0.0`, `msal 8.7.1`, `browser 1.10.0`)
   - [ ] **Google Play Billing (`SupporterLoyaltyActivity` — Google flavour):** Open Tip Jar / Supporter screen, verify all 5 tip tier prices load cleanly (`oneTimePurchaseOfferDetailsList`), and initiate a test purchase flow (cancel or complete via license tester).
   - [ ] **Amazon IAP (`AmazonBillingManager` — Amazon flavour):** Open Tip Jar on Amazon build and verify SKU prices load via App Tester / Appstore SDK `3.0.9`.
   - [ ] **Firebase Analytics (`Analytics.kt` — Google flavour):** Toggle analytics consent in Settings and verify zero runtime errors.
   - [ ] **OneDrive (`MsalProvider` / `OnedriveShareClient` — Google flavour):** Sign in / silent token refresh and browse OneDrive folders.
   - [ ] **Google Drive & Dropbox OAuth (`browser 1.10.0`):** Launch Chrome Custom Tabs OAuth flow and verify redirect back into UFM.

   #### 9. Elevated Access & Android TV Specific (`porter 0.9.1`, `tvprovider 1.1.0`)
   - [ ] **Porter / Shizuku (`ElevatedAccessActivity`, `ShizukuShellWrapper`):** Open Elevated Access settings, verify Porter/Shizuku status probe, request permission, and browse `/Android/data` via shell execution.
   - [ ] **Android TV Home Preview Channels (`TvPreviewManager` / `tvprovider 1.1.0`):** On Android TV, verify UFM's Preview Channel & programs publish/update on the TV home screen without crash, and confirm D-pad navigation across all TV screens.

   #### 10. Legal, Policy & Open-Source Licenses (`licensee 1.14.1`)
   - [ ] Open **Settings → Open-Source Licenses** (`LicensesActivity`) and verify `res/raw/licenses.json` loads with updated versions (including Porter `0.9.1`).
   - [ ] Open **Terms & Conditions** and **Privacy Policy** in-app (`strings_policy.xml`) and verify updated library versions (BouncyCastle `1.87`, Lottie `v6.7.1`, ONNX Runtime `1.32.0`, CommonMark `0.33.0`, `avif-coder`) and clean fallback in a non-English locale.

---

## Risks & Mitigations
- **AGP 9.5.3 rejecting `android.builtInKotlin=false` / `android.newDsl=false`** → Test immediately in Phase 0; if rejected, remove both flags from `gradle.properties` and remove `alias(libs.plugins.kotlin.android)` from `build.gradle.kts` & `app/build.gradle.kts` so AGP's built-in Kotlin compiles the project.
- **Kotlin 2.5.0 / `core-ktx 1.20.0` nullability or smart-cast errors** → Fix any newly surfaced nullability compiler errors in the affected track during the Phase 0 / Track B compilation gate.
- **`avif-coder 3.0.2` breaking `HeifCoder` signatures or ProGuard class names** → Inspect the resolved `avif-coder-3.0.2.aar` `classes.jar` immediately after bumping and update the 4 call sites + `app/proguard-rules.pro` if needed.
- **Robolectric 4.18.1 JDK 21 requirement for SDK 36/37** → Check the Gradle daemon JDK; if JDK 17, add `app/src/test/resources/robolectric.properties` with `sdk=35` (or configure a JDK 21 Gradle toolchain).
- **New transitive licenses flagged by `cashapp/licensee`** → Inspect the licensee report during verification and add only verified SPDX identifiers/URLs to `app/build.gradle.kts` `licensee { ... }` block if needed.
- **Release R8 stripping classes in newly upgraded libraries (Ktor/Netty 4.2, SSHD 2.21, BC 1.87, Room 2.8.5)** → Run `assembleMobileGoogleRelease` and add only surgical `-dontwarn` / reflection-point keeps (never blanket wildcards).
