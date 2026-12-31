# Specification: Full Application Dependency Audit & Modernization

## Overview
Audit every Gradle plugin, build tool, AndroidX library, third-party SDK, networking/crypto library, media/archive/UI dependency, and test dependency in **Ultimate File Manager Pro (UFM)** against authoritative Maven/Google/JitPack/Gradle repositories, upgrade all eligible outdated dependencies to their latest stable versions, and apply all required source-code, build-DSL, ProGuard/R8, test, and legal/policy updates.

This upgrade also resolves **60+ known security CVEs** across BouncyCastle (`1.84 → 1.87`), Apache MINA SSHD (`2.17.1 → 2.21.0`), Ktor (`3.5.0 → 3.6.3` with Netty `4.2.22.Final`), and MSAL (`8.2.3 → 8.7.1`), while explicitly preserving Android View compatibility (`skydoves:balloon 1.7.6`), legacy OLE2 Office compatibility (`org.apache.poi 3.17`), and UFM's Android ICU lone-surrogate FTP fix (`FtpResponseEncoder.java`).

## Platform & Flavour Scope
- **Platforms:** Both (Mobile phones/tablets and Android TV / Fire TV)
- **Store Flavours:** All (`mobileGoogle`, `tvGoogle`, `mobileAmazon`, `tvAmazon`, `mobileFoss`, `tvFoss`)
- **Browser Modes:** All (Standalone, Tabbed, Twin Window — all share the same dependency graph)
- **SDK Baseline:** `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`

## User Stories
- As a UFM user, I want all bundled cryptographic, SSH/SFTP, HTTP server, and authentication libraries on their latest patched releases so my files, credentials, and network transfers are protected against known CVEs.
- As a UFM user on Mobile and Android TV, I want updated AndroidX, Media3, Coil, AVIF/JXL, and archive codecs so media playback, image decoding, biometrics, and background tasks remain fast and bug-free on Android 8–17 (API 26–37).
- As a maintainer, I want a clean, centralized `gradle/libs.versions.toml` with modern AGP 9.5 / Kotlin 2.5 / KSP 2.3.16 DSL, zero deprecated build options, passing Robolectric/unit tests, clean R8 rules, and synchronized open-source license/policy files.

---

## Complete Dependency Audit Summary (72 Dependencies Checked)

### A. Outdated Dependencies — Planned for Upgrade (49)

| Category | Coordinate | Current | Target (Latest Stable) | Risk / Code Impact |
| :--- | :--- | :--- | :--- | :--- |
| **Build** | Gradle Wrapper | `9.4.1` | `9.9.4` | Low — verify AGP 9.5.3 compatibility |
| **Build** | `com.android.tools.build:gradle` (AGP) | `9.2.1` | `9.5.3` | **High** — `kotlinOptions` → `compilerOptions`; verify `android.builtInKotlin`/`newDsl` flags |
| **Build** | `org.jetbrains.kotlin:kotlin-gradle-plugin` | `2.2.10` | `2.5.0` | **High** — `kotlinOptions` removed/deprecated; strict compiler checks |
| **Build** | `com.google.devtools.ksp` | `2.3.2` | `2.3.16` | Low — fixes AGP built-in Kotlin & incremental caching |
| **Build** | `com.google.gms:google-services` | `4.4.4` | `4.6.0` | Low |
| **Build** | `com.android.tools:desugar_jdk_libs` | `2.1.4` | `2.1.5` | Low |
| **AndroidX** | `androidx.core:core-ktx` | `1.10.1` | `1.20.0` | Medium — large jump; check Kotlin nullability on compat helpers |
| **AndroidX** | `androidx.appcompat:appcompat` | `1.6.1` | `1.8.0` | Low |
| **AndroidX** | `androidx.activity:activity` & `activity-ktx` | `1.8.0` | `1.13.1` | Medium — lifecycle/back-stack tightening; 14 deprecated `onBackPressed()` overrides |
| **AndroidX** | `androidx.constraintlayout:constraintlayout` | `2.1.4` | `2.2.2` | Low |
| **AndroidX** | `androidx.leanback:leanback` | `1.0.0` | `1.2.0` | Low — keep & upgrade per clarification A1 |
| **AndroidX** | `androidx.tvprovider:tvprovider` | `1.0.0` | `1.1.0` | Low — nullability updates in 2 files |
| **AndroidX** | `androidx.lifecycle:*` (`runtime-ktx`, `viewmodel-ktx`, `process`) | `2.6.2` | `2.11.1` | Low — 0 removed `launchWhen*` usages found |
| **AndroidX** | `androidx.recyclerview:recyclerview` | `1.3.2` | `1.4.0` | Low |
| **AndroidX** | `androidx.viewpager2:viewpager2` | `1.0.0` | `1.1.0` | Low |
| **AndroidX** | `androidx.work:work-runtime-ktx` | `2.10.1` | `2.12.0` | Low — `minSdk` bumped to 24 (UFM is 26) |
| **AndroidX** | `androidx.biometric:biometric` | `1.1.0` | `1.4.0` | **Medium** — verify deprecated `setDeviceCredentialAllowed(true)` in 4 files on API < 30 |
| **AndroidX** | `androidx.documentfile:documentfile` | `1.0.1` | `1.1.0` | Low — nullability annotations |
| **AndroidX** | `androidx.room:*` (`runtime`, `compiler`, `ktx`) | `2.6.1` | `2.8.5` | **Medium** — KSP generates Kotlin by default; migrate `.fallbackToDestructiveMigration()` in 9 DBs |
| **AndroidX** | `androidx.browser:browser` | `1.9.0` | `1.10.0` | Low |
| **AndroidX** | `androidx.webkit:webkit` | `1.16.0` | `1.18.0` | Low — only `WebViewAssetLoader` used |
| **AndroidX** | `androidx.media3:*` (`exoplayer`, `hls`, `dash`, `rtsp`, `ui`, `session`) | `1.10.1` | `1.11.2` | **Medium** — verify `MjpegExtractor.kt` (`Ac3Extractor`/`Ac3Util`) & `MediaSession` main-thread checks |
| **Kotlin** | `org.jetbrains.kotlinx:kotlinx-coroutines-core` & `android` | `1.7.3` | `1.11.0` | Low — 0 deprecated APIs found; check `CoroutineStart.ATOMIC` / `NonCancellable` |
| **SDK** | `com.google.firebase:firebase-analytics` | `23.0.0` | `24.0.0` | Low — uses Java `FirebaseAnalytics.getInstance()`, unaffected by KTX removal |
| **SDK** | `com.android.billingclient:billing-ktx` | `8.3.0` | `9.2.1` | **High (Major)** — verify `ProductDetails.oneTimePurchaseOfferDetails` → `oneTimePurchaseOfferDetailsList` & v9 response codes |
| **SDK** | `com.amazon.device:amazon-appstore-sdk` | `3.0.8` | `3.0.9` | Low — update ProGuard comment |
| **SDK** | `com.microsoft.identity.client:msal` | `8.2.3` | `8.7.1` | **Security** — fixes `CVE-2026-54399` (HttpCore 5.4.3); V1 public client APIs unchanged |
| **Network** | `io.ktor:ktor-server-*` (`core`, `netty`, `content-negotiation`, `status-pages`) | `3.5.0` | `3.6.3` | **Security** — fixes `KTOR-10091` & `KTOR-10240`; keep all 4 artifacts & upgrade per clarification A1 |
| **Network** | `io.netty:*` (transitive via Ktor) | `4.1.136.Final` | **Remove 4.1 pins** (Ktor 3.6.3 uses `4.2.22.Final`) | **High** — mixing 4.1 pins with Ktor 3.6.3's Netty 4.2.22.Final would break runtime! |
| **Network** | `commons-net:commons-net` | `3.11.1` | `3.13.0` | Low |
| **Network** | `org.apache.sshd:sshd-core`, `sshd-sftp`, `sshd-scp` | `2.17.1` | `2.21.0` | **Security** — fixes 10+ CVEs (`CVE-2026-113878`, `120321`, `124322`, `145781`, `147699`, `77185`, `93994-96`) |
| **Network** | `org.apache.ftpserver:ftpserver-core` | `1.2.0` | `1.2.1` | **Medium** — **KEEP** `FtpResponseEncoder.java` shadow + `StripFtpEncoder` for Android ICU lone-surrogate replacement |
| **Crypto** | `org.bouncycastle:bcpkix/bcprov/bcutil-jdk18on` | `1.84` | `1.87` | **Security** — fixes ~50+ CVEs across 1.85–1.87 |
| **Logging** | `uk.uuid.slf4j:slf4j-android` | `2.0.17-0` | `2.0.20-0` | Low |
| **Archive** | `net.lingala.zip4j:zip4j` | `2.11.5` | `2.12.0` | Low |
| **Archive** | `org.tukaani:xz` | `1.9` | `1.13` | Low |
| **Archive** | `com.github.luben:zstd-jni` (AAR + test JAR) | `1.5.7-16` | `1.6.0-3` | Medium — verify 16 KB page alignment & remove obsolete `checkAarMetadata` disable block |
| **Docs** | `org.commonmark:commonmark` & `ext-gfm-tables` | `0.24.0` | `0.33.0` | Low — 0.32.0 explicitly fixes minSdk 24 compatibility |
| **Image** | `io.coil-kt.coil3:*` (`coil`, `coil-gif`, `coil-svg`) | `3.4.0` | `3.7.0` | Low — requires Kotlin 2.3+ & minSdk 24 (both satisfied) |
| **Image** | `io.github.awxkee:avif-coder` | `2.2.1` | `3.0.2` | **High (Major)** — verify `HeifCoder` API signatures (`getSize`, `decode`, `decodeSampled`, `PreferredColorConfig`) & ProGuard package in 3.0.2 |
| **Image** | `io.github.awxkee:jxl-coder` | `2.5.2` | `2.6.1` | Low — latest stable (3.0.0 is still alpha12) |
| **Image** | `com.github.penfeizhou.android.animation:apng` | `3.0.0` | `3.0.5` | Low |
| **Utils** | `com.google.zxing:core` | `3.5.4` | `3.6.0` | Low |
| **Utils** | `com.google.code.gson:gson` | `2.11.0` | `2.15.0` | Low — move into `libs.versions.toml` |
| **UI** | `com.airbnb.android:lottie` | `6.3.0` | `6.7.1` | Low — fixes Android 34+ MULTIPLY blend & huge Bitmap OOM |
| **Elevated** | `com.github.d4rken-org.porter-api:sdk-extras` & `shizuku-compat` | `0.7.0` | `0.9.1` | Low — adds `Porter.state` & fixes main-thread hangs / cancelled permission races |
| **Test** | `org.robolectric:robolectric` | `4.12.1` | `4.18.1` | **Medium** — requires JDK 21 for SDK 36/37; check 23 tests without `@Config(sdk)` & 3 `@Config(manifest = Config.NONE)` |
| **Test** | `androidx.test:core` | `1.6.1` | `1.7.0` | Low — move into `libs.versions.toml` |
| **Test** | `androidx.test.ext:junit` | `1.1.5` | `1.3.0` | Low |
| **Test** | `androidx.test.espresso:espresso-core` | `3.5.1` | `3.7.0` | Low |

### B. Intentionally Pinned / Held Dependencies (2 — Do NOT Upgrade)

| Coordinate | Current | Latest Upstream | Reason to Hold |
| :--- | :--- | :--- | :--- |
| `com.github.skydoves:balloon` | `1.7.6` | `2.0.1` | **Breaking Architecture Rewrite:** Balloon `2.0.0+` is a Compose Multiplatform-only rewrite; upstream explicitly states `1.7.6` is the maintained release for Android View (`Balloon.Builder`) apps. |
| `org.apache.poi:poi` & `poi-scratchpad` | `3.17` | `6.0.1` (5.5.1 on Java 8) | **Android Compatibility Risk:** UFM uses POI exclusively for legacy binary OLE2 formats (`.doc`/`.xls`/`.ppt`, including `HSLFSlideShow`/`HSLFTextShape`/`HSLFPictureShape`). POI 5.x/6.x pull in `log4j-api` (multi-release JAR) and `java.awt.*` drawing classes missing on Android, and POI 6.x requires Java 17 bytecode. |

### C. Already Up-to-Date Dependencies (21 — No Change Needed)
- `app.cash.licensee:licensee-gradle-plugin` (`1.14.1`) — move to `libs.versions.toml`
- `org.gradle.toolchains:foojay-resolver` (`1.0.0`)
- `com.google.android.material:material` (`1.14.0`)
- `androidx.security:security-crypto` (`1.1.0`)
- `androidx.exifinterface:exifinterface` (`1.4.2`)
- `androidx.heifwriter:heifwriter` (`1.2.0`)
- `com.google.android.play:review-ktx` (`2.0.2`)
- `org.nanohttpd:nanohttpd` (`2.3.1`)
- `net.i2p.crypto:eddsa` (`0.3.0`)
- `org.conscrypt:conscrypt-android` (`2.10.0`)
- `org.libtorrent4j:libtorrent4j` (+ 4 ABI artifacts) (`2.1.0-39`)
- `org.apache.commons:commons-compress` (`1.28.0`)
- `com.tom-roush:pdfbox-android` (`2.0.27.0`)
- `cz.adaptech.tesseract4android:tesseract4android` (`4.9.0`)
- `com.microsoft.onnxruntime:onnxruntime-android` (`1.32.0`)
- `com.squareup:gifencoder` (`0.10.1`)
- `com.github.Dimezis:BlurView` (`version-4.0.0`)
- `com.github.AdrienPoupa:jaudiotagger` (`2.2.3`)
- `com.github.MuntashirAkon:libadb-android` (`3.1.1`)
- `com.github.topjohnwu.libsu:core` & `nio` (`6.0.0`)
- `junit:junit` (`4.13.2`)

---

## Functional Requirements
- **FR-01 (Build Toolchain & DSL):** Upgrade Gradle Wrapper (`9.4.1 → 9.9.4`), AGP (`9.2.1 → 9.5.3`), Kotlin (`2.2.10 → 2.5.0`), KSP (`2.3.2 → 2.3.16`), Google Services (`4.4.4 → 4.6.0`), and `desugar_jdk_libs` (`2.1.4 → 2.1.5`). Migrate deprecated `kotlinOptions { jvmTarget = "11" }` to `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_11) } }`, remove the obsolete `checkAarMetadata` disable block, and centralize hardcoded dependency versions (`gson`, `robolectric`, `androidx.test:core`, `licensee`, `zstd-jni`) into `gradle/libs.versions.toml` (keeping existing catalog aliases intact per clarification A1).
- **FR-02 (Room 2.8.5 Migration):** Upgrade Room (`2.6.1 → 2.8.5`) and update all 9 `RoomDatabase` builders from deprecated `.fallbackToDestructiveMigration()` to `.fallbackToDestructiveMigration(dropAllTables = true)`. Verify KSP Kotlin code generation compiles cleanly for all 12 `@Entity` classes (including `@Fts4`) and 10 `@Dao` interfaces.
- **FR-03 (AndroidX Core, UI, Biometric, Activity, Lifecycle, Work, Media3):** Upgrade all 14 outdated AndroidX dependency families (including `androidx.leanback:leanback` `1.0.0 → 1.2.0` per clarification A1) to their latest stable versions. Verify `androidx.biometric 1.4.0` compatibility with `setDeviceCredentialAllowed(true)` (API 26–29 branch in 4 files), verify `MjpegExtractor.kt` (`Ac3Extractor`/`Ac3Util`) and `MediaSession` main-thread invariants under `media3 1.11.2`, and resolve any Kotlin nullability / deprecation errors from `core-ktx 1.20.0` and `activity 1.13.1`.
- **FR-04 (Store/Cloud SDKs & Play Billing 9.2.1):** Upgrade `firebase-analytics` (`23.0.0 → 24.0.0`), `billing-ktx` (`8.3.0 → 9.2.1`), `amazon-appstore-sdk` (`3.0.8 → 3.0.9`), and `msal` (`8.2.3 → 8.7.1`). Update `SupporterLoyaltyActivity.kt` to use `oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice` (with safe fallback) and verify `BillingManager.kt` against Billing 9.2.1 APIs.
- **FR-05 (Networking, Servers & Crypto Security Upgrades):** Upgrade all 4 `ktor-server-*` artifacts (`core`, `netty`, `content-negotiation`, `status-pages`: `3.5.0 → 3.6.3`), remove stale Netty `4.1.136.Final` pins (so Ktor 3.6.3's Netty `4.2.22.Final` resolves cleanly without version conflicts), upgrade `commons-net` (`3.11.1 → 3.13.0`), `apache-sshd` (`2.17.1 → 2.21.0`), `apache-ftpserver` (`1.2.0 → 1.2.1`, retaining `FtpResponseEncoder.java` shadow + `StripFtpEncoder` transform), `bouncycastle` (`1.84 → 1.87`), and `slf4j-android` (`2.0.17-0 → 2.0.20-0`).
- **FR-06 (Archive, Docs, Image, UI & Porter Upgrades):** Upgrade `zip4j` (`2.11.5 → 2.12.0`), `tukaani:xz` (`1.9 → 1.13`), `zstd-jni` (`1.5.7-16 → 1.6.0-3` AAR + test JAR), `commonmark` (`0.24.0 → 0.33.0`), `coil3` (`3.4.0 → 3.7.0`), `avif-coder` (`2.2.1 → 3.0.2`, updating any changed `HeifCoder` API signatures or ProGuard rules across the 4 call sites), `jxl-coder` (`2.5.2 → 2.6.1`), `apng` (`3.0.0 → 3.0.5`), `zxing` (`3.5.4 → 3.6.0`), `gson` (`2.11.0 → 2.15.0`), `lottie` (`6.3.0 → 6.7.1`), and `porter-api` (`0.7.0 → 0.9.1`). Keep `skydoves:balloon` at `1.7.6` and `org.apache.poi` at `3.17` with explicit explanatory comments.
- **FR-07 (Testing Stack Upgrade):** Upgrade `robolectric` (`4.12.1 → 4.18.1`), `androidx.test:core` (`1.6.1 → 1.7.0`), `androidx.test.ext:junit` (`1.1.5 → 1.3.0`), and `androidx.test.espresso:espresso-core` (`3.5.1 → 3.7.0`). Fix any Robolectric 4.18.1 SDK-37 / JDK-21 or deprecated `@Config(manifest = Config.NONE)` issues across the 33 Robolectric test classes.
- **FR-08 (ProGuard / R8 & Policy/License Synchronization):** Only touch `app/proguard-rules.pro` where strictly required by upgraded libraries (leave existing dead rules alone per clarification A4; never add blanket wildcards). Update all hardcoded library versions in `app/src/main/res/values/strings_policy.xml` (plus translation cleanup rule for modified string keys), `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, `URL/UFMPrivacyPolicy.html`, and `LicensesActivity.kt`, regenerate `app/src/main/res/raw/licenses.json` via the `licensee` Gradle task, and output a standalone `Fix/dependency_upgrade_test_checklist.md` (per clarification A5).

## Non-Functional Requirements
- **NFR-01 (Flavour Isolation):** Amazon (`mobileAmazon`, `tvAmazon`) and FOSS (`mobileFoss`, `tvFoss`) variants must continue to exclude all Google Play Services / Firebase / MSAL / Billing artifacts.
- **NFR-02 (R8 Compliance):** Do not introduce new blanket `-keep class X.** { *; }` rules; verify `mobileGoogleRelease` R8 minification succeeds with zero missing-class errors.
- **NFR-03 (16 KB Page Size & Native Alignment):** Verify `zstd-jni:1.6.0-3@aar`, `avif-coder:3.0.2`, and `jxl-coder:2.6.1` ship 16 KB-aligned `.so` libraries for all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`).
- **NFR-04 (String Translation Cleanup Rule):** Any existing key modified in `app/src/main/res/values/strings_policy.xml` must have that key removed from all non-English `app/src/main/res/values-*/strings_policy.xml` files.
- **NFR-05 (No Version Bump):** Do not bump `appVersionCode` or `appVersionName`; record the completed upgrade in `CHANGELOG.md` under the current top version header during `/implement`.
- **NFR-06 (Strict In-Place Upgrade Backwards Compatibility):** Existing users upgrading from previous UFM releases must retain 100% of their data and sessions with zero wipes or forced re-logins:
  - All 9 Room databases must preserve their exact DB versions, table/column schemas, and Room identity hashes (verifying Room 2.8.5 KSP Kotlin generation does not alter schema hashes and `DownloadDatabase.MIGRATION_1_2` remains intact).
  - Existing WorkManager periodic job classes and unique work names must remain unchanged so scheduled syncs/backups/cleanups survive upgrade.
  - Existing MSAL OneDrive tokens, OAuth tokens, EncryptedSharedPreferences / Vault keys, saved SSH/SFTP host keys & `.ppk`/PEM keys, self-signed TLS certs, Gson-serialized preferences/backups, and Play Billing / Amazon IAP supporter records must deserialize and function seamlessly across upgrade.

## Edge Cases & Error States
- **Netty 4.1 vs 4.2 Conflict:** Leaving `io.netty:*:4.1.136.Final` in `app/build.gradle.kts` while upgrading Ktor to `3.6.3` (which targets Netty `4.2.22.Final`) will cause `NoSuchMethodError`/`NoClassDefFoundError` at runtime in `FileServer`, `WebShareServer`, `UfmDlnaServer`, and `DlnaRendererServer`.
- **AGP 9.5.3 Built-in Kotlin Flag:** `gradle.properties:23-24` sets `android.builtInKotlin=false` and `android.newDsl=false`. If AGP 9.5.3 deprecates or removes these opt-out flags, `org.jetbrains.kotlin.android` must be removed from `plugins {}` and AGP built-in Kotlin enabled.
- **FtpResponseEncoder ICU Surrogates:** Even though Apache FtpServer `1.2.1` fixes `FTPSERVER-499` (`ThreadLocal<CharsetEncoder>`), it does NOT include UFM's `.onMalformedInput(REPLACE).onUnmappableCharacter(REPLACE)` guard against Android ICU crashes on lone UTF-16 surrogates — so `FtpResponseEncoder.java` and `StripFtpEncoder` MUST be kept.
- **Robolectric 4.18.1 + JDK 21:** Robolectric 4.16+ requires JDK 21 to run SDK 36/37 sandboxes; if the Gradle JVM is JDK 17, unit tests without `@Config(sdk = ...)` will throw `UnsupportedOperationException` unless Gradle runs on JDK 21 or `testOptions` / `robolectric.properties` specifies a compatible SDK.
- **`avif-coder` 3.0.2 Native/API Changes:** Version `3.0.0` reworked the native engine (AV2, HDR gainmaps, `libavif 1.4.2`, `dav1d 1.5.3`); verify `HeifCoder.getSize`, `decode`, `decodeSampled`, and `PreferredColorConfig` method signatures and R8 keep rules.
- **Licensee Plugin Verification:** Upgrading dependencies may introduce new transitive SPDX licenses or POM URLs; verify `licenseeAndroidMobileGoogleDebug` passes and regenerates `app/src/main/res/raw/licenses.json`.

## Out of Scope
- Upgrading native C/C++ bundled sources (`app/src/main/cpp/libnfs`, `lame`, `rnnoise`, `libraw`, prebuilt `ffmpeg` / `libmpv` `.so` files) or the Go `app/libs/rclone.aar` / `smb-wrapper` / `rar-wrapper` / `gohttp-wrapper` binaries.
- Migrating UFM from Android ViewBinding/XML to Jetpack Compose (therefore `skydoves:balloon` stays on `1.7.6`).
- Rewriting legacy OLE2 Office (`.doc`/`.xls`/`.ppt`) rendering to replace `org.apache.poi:3.17` with POI 5.x/6.x + AWT shims.
- Migrating the 14 existing `override fun onBackPressed()` activities to `OnBackPressedCallback` unless forced by a compile error in `activity 1.13.1` (can be tracked separately).
- Refactoring existing `GlobalScope` usages (4 files) unless required by Kotlin 2.5 / Coroutines 1.11 compilation.

## Success Criteria
- [ ] All 49 eligible dependencies are upgraded to their latest stable versions in `gradle/libs.versions.toml` and `app/build.gradle.kts`, and the 2 held dependencies (`balloon 1.7.6`, `poi 3.17`) are documented with clear rationale comments.
- [ ] `./gradlew assembleMobileGoogleDebug` succeeds cleanly with zero compile errors.
- [ ] `./gradlew assembleMobileAmazonDebug assembleMobileFossDebug assembleTvGoogleDebug` succeed cleanly (verifying all flavour source sets and GMS/MSAL exclusion).
- [ ] `./gradlew assembleMobileGoogleRelease` succeeds cleanly with R8 minification enabled and zero missing-class errors.
- [ ] `./gradlew testMobileGoogleDebugUnitTest` passes all unit tests (including all 33 Robolectric test classes).
- [ ] `./gradlew licenseeAndroidMobileGoogleDebug` succeeds and updates `app/src/main/res/raw/licenses.json`.
- [ ] `strings_policy.xml`, `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, `URL/UFMPrivacyPolicy.html`, and `LicensesActivity.kt` reflect all updated library versions, with stale non-English `strings_policy.xml` keys cleaned up.

---

## Technical Audit Findings & Exact Fix Blueprint (Per Track)
> Grouped into non-overlapping file-ownership tracks so `/plan`, `/tasks`, and `/implement` can execute tracks concurrently via parallel subagents without re-auditing.

### Setup & Foundation (Build System, Catalog, ProGuard)
- **Owned files:** `gradle/wrapper/gradle-wrapper.properties`, `gradle.properties`, `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/proguard-rules.pro`
- `gradle/wrapper/gradle-wrapper.properties:4,7` — Gradle `9.4.1` → upgrade to `9.9.4` (update `distributionUrl` and `distributionSha256Sum`).
- `gradle/libs.versions.toml:1-127` — Bump all 49 catalog versions (including `leanback = "1.2.0"`); add catalog entries for `licensee = "1.14.1"`, `gson = "2.15.0"`, `robolectric = "4.18.1"`, `androidxTestCore = "1.7.0"`, `billing = "9.2.1"`, `amazonAppstore = "3.0.9"`, `ktor = "3.6.3"`, `commonsNet = "3.13.0"`, `sshd = "2.21.0"`, `ftpserver = "1.2.1"`, `bouncycastle = "1.87"`, `slf4jAndroid = "2.0.20-0"`, `desugarJdkLibs = "2.1.5"`, `work = "2.12.0"`, `biometric = "1.4.0"`, `documentfile = "1.1.0"`. Keep existing catalog aliases intact (per clarification A1).
- `build.gradle.kts:7` — Replace hardcoded `id("app.cash.licensee") version "1.14.1"` with `alias(libs.plugins.licensee) apply false`.
- `settings.gradle.kts:12-18` — Remove dead `resolutionStrategy` for `com.google.android.gms.oss-licenses-plugin`.
- `gradle.properties:23-24` — Verify `android.builtInKotlin=false` and `android.newDsl=false` under AGP `9.5.3`; if AGP 9.5.3 rejects them, remove both flags and drop `alias(libs.plugins.kotlin.android)`.
- `app/build.gradle.kts:315-317` — Migrate `kotlinOptions { jvmTarget = "11" }` → top-level `kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }`.
- `app/build.gradle.kts:345-347` — Remove empty `configurations.all { }` block.
- `app/build.gradle.kts:372-389` — Upgrade all 4 `ktor-server-*` artifacts (`core`, `netty`, `content-negotiation`, `status-pages`) to `3.6.3`; **remove the 6 manual `io.netty:*:4.1.136.Final` pins** (Ktor `3.6.3` natively uses Netty `4.2.22.Final`).
- `app/build.gradle.kts:461` — Update hardcoded `com.github.luben:zstd-jni:1.5.7-16@aar` to `1.6.0-3@aar` (or reference `libs.versions.zstd.get()`).
- `app/build.gradle.kts:638-642` — Remove obsolete `check*AarMetadata` disable block (app is already on `compileSdk = 37`).
- `app/build.gradle.kts:401` — Upgrade `ftpserver-core` to `1.2.1` and **retain** `StripFtpEncoder` (`L19-48, 342-360`).
- `app/proguard-rules.pro` — Only touch where strictly required by upgraded libraries (e.g., verify `avif-coder 3.0.2` package/JNI keep rules at L433-438 or Netty 4.2 `-dontwarn` rules if R8 reports any); leave dead rules for previously removed libraries untouched (per clarification A4).

### Track A — Room Databases (`2.6.1 → 2.8.5`)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/db/BookmarkDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/download/db/DownloadDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/indexing/UfmIndexingDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/recycle/RecycleBinDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/renamer/StorageRenameDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/HiddenFilesDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailDatabase.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/history/PlaybackHistoryDatabase.kt`
- **FR-02** (`BookmarkDatabase.kt:30`, `DownloadDatabase.kt:43`, `UfmIndexingDatabase.kt:65`, `RecycleBinDatabase.kt:23`, `StorageRenameDatabase.kt:26`, `HiddenFilesDatabase.kt:26`, `LocalThumbnailDatabase.kt:26`, `NetworkThumbnailDatabase.kt:26`, `PlaybackHistoryDatabase.kt:30`) — `.fallbackToDestructiveMigration()` is deprecated in Room 2.7+/2.8.5 → replace with `.fallbackToDestructiveMigration(dropAllTables = true)`.
- **FR-02** (`DownloadDatabase.kt:26-27`) — Verify `MIGRATION_1_2` (`SupportSQLiteDatabase`) compiles cleanly under Room 2.8.5 KSP Kotlin generation.

### Track B — AndroidX Biometric, Media3 & Core/Activity Compatibility
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/bookmarks/ui/BookmarkHubActivity.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/network/TransferSettingsActivity.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/security/AppSecurityManager.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/security/SecurityDialogHelper.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/security/SecurityUnlockActivity.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/media/MjpegExtractor.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/MediaSessionCallback.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/UFMPlaybackService.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/shortcuts/TvPreviewManager.kt`
- **FR-03 (Biometric 1.4.0)** (`BookmarkHubActivity.kt:793`, `TransferSettingsActivity.kt:183`, `SecurityDialogHelper.kt:346`, `SecurityUnlockActivity.kt:283`) — Deprecated `setDeviceCredentialAllowed(true)` in API < 30 branches → verify compatibility in `androidx.biometric:1.4.0` and ensure `@Suppress("DEPRECATION")` or `setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)` on API 26–29.
- **FR-03 (Media3 1.11.2)** (`MjpegExtractor.kt:159-160, 257-258, 309-317`) — Uses unstable `Ac3Extractor` & `Ac3Util.parseAc3SyncframeInfo(ParsableBitArray)` → verify compilation and add `@OptIn(UnstableApi::class)` if required by 1.11.2 lint/compiler.
- **FR-03 (Media3 1.11.2)** (`UFMPlaybackService.kt:702-722`, `MediaSessionCallback.kt:19-43`) — Verify all `MediaSession` state queries execute on the application main looper thread (strictly enforced in Media3 1.11.0+).

### Track C — Store/Cloud SDKs (Play Billing 9.2.1, Firebase 24, MSAL 8.7.1) & Networking/Crypto
- **Owned files:**
  - `app/src/google/java/za/kilowatch/ultimatefilemanager/billing/BillingManager.kt`
  - `app/src/google/java/za/kilowatch/ultimatefilemanager/billing/SupporterLoyaltyActivity.kt`
  - `app/src/google/java/za/kilowatch/ultimatefilemanager/util/Analytics.kt`
  - `app/src/google/java/za/kilowatch/ultimatefilemanager/network/MsalProvider.kt`
  - `app/src/google/java/za/kilowatch/ultimatefilemanager/network/OnedriveShareClient.kt`
  - `app/src/amazon/java/za/kilowatch/ultimatefilemanager/billing/AmazonBillingManager.kt`
  - `app/src/main/java/org/apache/ftpserver/listener/nio/FtpResponseEncoder.java`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/network/WebShareServer.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/remote/FileServer.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/server/DlnaRendererServer.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/server/UfmDlnaServer.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/server/UfmSftpServer.kt`
- **FR-04 (Billing 9.2.1)** (`SupporterLoyaltyActivity.kt:307-309`) — Uses single legacy `oneTimePurchaseOfferDetails?.formattedPrice` → update to `oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice ?: oneTimePurchaseOfferDetails?.formattedPrice` for Billing 9.x multi-offer forward compatibility.
- **FR-04 (Billing 9.2.1)** (`BillingManager.kt:54-177`) — Verify `PendingPurchasesParams`, `enableAutoServiceReconnection()`, `queryProductDetails`, `consumePurchase`, and `BillingResponseCode` handling compile cleanly under `billing-ktx:9.2.1`.
- **FR-05 (FtpServer 1.2.1)** (`FtpResponseEncoder.java:1-86`) — Update header comment noting that 1.2.1 fixed `FTPSERVER-499` thread safety, while this shadow remains necessary for Android ICU `CodingErrorAction.REPLACE` lone-surrogate safety.
- **FR-05 (Ktor 3.6.3 / Netty 4.2.22.Final / SSHD 2.21.0 / BC 1.87)** — Verify `embeddedServer(Netty, ...)` in all 4 Ktor servers, `UfmSftpServer.kt:288-300` (`SftpFileSystemAccessor.openFile`), and BouncyCastle 1.87 certificate/PPK/PEM helpers compile and run cleanly.

### Track D — AvifCoder (`2.2.1 → 3.0.2`), JxlCoder, Coil3, CommonMark & Porter (`0.7.0 → 0.9.1`)
- **Owned files:**
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/viewer/AvifDecoder.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/common/ToolImageDecoder.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocalThumbnailCacheManager.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/NetworkThumbnailCacheManager.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/tools/pdf/PdfToolboxEngine.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/storage/ShizukuShellWrapper.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessProbe.kt`
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/elevated/ElevatedAccessActivity.kt`
- **FR-06 (AvifCoder 3.0.2)** (`AvifDecoder.kt:12-13,61-72`, `ToolImageDecoder.kt:13-14,143,215-226`, `LocalThumbnailCacheManager.kt:427-430`, `NetworkThumbnailCacheManager.kt:893-896`) — Major bump `2.2.1 → 3.0.2`: verify `HeifCoder.getSize`, `decode`, `decodeSampled`, and `PreferredColorConfig.RGBA_8888` signatures (and adapt if 3.0.2 changed method/package names or added required parameters).
- **FR-06 (CommonMark 0.33.0)** (`PdfToolboxEngine.kt:28-52,872-878`) — Verify `TablesExtension.create()` and `AbstractVisitor` against `0.33.0`.
- **FR-06 (Porter 0.9.1)** (`ShizukuShellWrapper.kt:7-10,71-214,589-592`, `ElevatedAccessProbe.kt:6-8,89-114`, `ElevatedAccessActivity.kt:39-41,309,988-990,1124,1234`) — Verify `Porter.connection`, `PermissionState`, `PorterBackend`, `connection.exec()`, and `PorterApiProvider.requestBinderForNonProviderProcess()` under `0.9.1`.

### Track E — Unit & Instrumented Tests (Robolectric `4.12.1 → 4.18.1`, AndroidX Test & Espresso)
- **Owned files:**
  - `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/MediaFormatSupportTest.kt`
  - `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/SvgAnimationHelperTest.kt`
  - `app/src/test/java/za/kilowatch/ultimatefilemanager/viewer/VideoInfoExtractorTest.kt`
  - `app/src/test/resources/robolectric.properties` (create if needed)
  - Any other `app/src/test/**` files affected by Robolectric 4.18.1
- **FR-07** (`MediaFormatSupportTest.kt:17`, `SvgAnimationHelperTest.kt:16`, `VideoInfoExtractorTest.kt:19`) — Remove or modernize deprecated `@Config(manifest = Config.NONE)`.
- **FR-07** (23 Robolectric test classes without explicit `@Config(sdk = ...)`) — Verify SDK 37 execution under Robolectric `4.18.1` (ensure Gradle runs on JDK 21, or configure `sdk=35` in `app/src/test/resources/robolectric.properties` if JDK 17 is used).
- **FR-07** (`MediaFormatSupportTest.kt:82-85`, `VideoInfoExtractorTest.kt:3-7`) — Verify Media3 `1.11.2` test helper signatures (`ByteArrayDataSource`, `DataSpec`, `DefaultExtractorInput`, `ColorInfo`, `Format`, `TrackGroup`, `Tracks`).

### Track F — Policy, Licensing & Compliance Sync
- **Owned files:**
  - `app/src/main/res/values/strings_policy.xml` (+ non-English `app/src/main/res/values-*/strings_policy.xml` for modified key cleanup)
  - `app/src/main/java/za/kilowatch/ultimatefilemanager/ui/policy/LicensesActivity.kt`
  - `WEBSITE/UFMTerms.html`
  - `WEBSITE/UFMPrivacyPolicy.html`
  - `URL/UFMTerms.html`
  - `URL/UFMPrivacyPolicy.html`
  - `app/src/main/res/raw/licenses.json` (auto-generated by `licensee`)
- **FR-08** (`strings_policy.xml:248,257,263,264,736`, `WEBSITE/UFMTerms.html:1839,1859,1865,1866`, `URL/UFMTerms.html:1720,1740,1746,1747`, `WEBSITE/UFMPrivacyPolicy.html:2220,2232`, `URL/UFMPrivacyPolicy.html:2056`) — Update hardcoded library versions: BouncyCastle (`1.83 → 1.87`), Lottie (`v6.3.0 → v6.7.1`), ONNX Runtime (`1.20.0 → 1.32.0`), CommonMark (`0.24.0 → 0.33.0`), and fix stale `avif-android` reference in `WEBSITE/UFMPrivacyPolicy.html:2220` to `avif-coder`. Apply translation cleanup rule to any modified keys in `app/src/main/res/values-*/strings_policy.xml`.
- **FR-08** (`LicensesActivity.kt:265,328`) — Update stale Porter SDK display version (`"0.1.0" → "0.9.1"`).
- **FR-08** (`app/src/main/res/raw/licenses.json`) — Regenerate via `./gradlew licenseeAndroidMobileGoogleDebug` and verify all upgraded dependencies pass license validation.
