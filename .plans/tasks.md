# Task List: Full Application Dependency Audit & Modernization

> **Clarified Constraints (`.plans/clarifications.md`):**
> - Keep & upgrade all existing dependencies (`leanback 1.2.0`, all 4 `ktor-server-* 3.6.3`, `sshd-scp 2.21.0`, existing catalog aliases); remove only the 6 stale `io.netty:*:4.1.136.Final` pins (Ktor `3.6.3` natively pulls in Netty `4.2.22.Final`).
> - Hold `com.github.skydoves:balloon` at `1.7.6` and `org.apache.poi` at `3.17` with explanatory comments.
> - Migrate to AGP built-in Kotlin (removing `android.builtInKotlin` / `android.newDsl` & `kotlin-android` plugin) if AGP `9.5.3` requires it.
> - Touch `app/proguard-rules.pro` **only** where strictly required by upgraded libraries (leave existing dead rules untouched; never add blanket wildcards).
> - Strict in-place upgrade backwards compatibility (`NFR-06`): zero Room DB version/schema/hash changes, preserved WorkManager class/work names, preserved MSAL/OAuth/Vault/Biometric/SSH/TLS/Gson/Billing state.
> - Produce standalone `Fix/dependency_upgrade_test_checklist.md` for post-upgrade manual testing.

---

## Setup
- [x] [T001] [P] Upgrade Gradle Wrapper in `gradle/wrapper/gradle-wrapper.properties` (`9.4.1 → 9.9.4`, SHA-256 `b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b`) — required baseline for AGP `9.5.3` and Kotlin `2.5.0`
- [x] [T002] [P] Update all 49 outdated versions and centralize previously hardcoded versions (`licensee`, `billing`, `amazonAppstore`, `ktor`, `commonsNet`, `sshd`, `ftpserver`, `bouncycastle`, `slf4jAndroid`, `desugarJdkLibs`, `work`, `biometric`, `documentfile`, `gson`, `robolectric`, `androidxTestCore`) in `gradle/libs.versions.toml`, keeping existing catalog aliases intact and adding explanatory hold comments on `balloon = "1.7.6"` and `poi = "3.17"`
- [x] [T003] Update `build.gradle.kts` (`alias(libs.plugins.licensee) apply false`) and remove dead `oss-licenses-plugin` `resolutionStrategy` in `settings.gradle.kts:12-18`
- [x] [T004] [P] Update `app/build.gradle.kts`: migrate `kotlinOptions { jvmTarget = "11" }` (`L315-317`) to top-level `kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }`, switch hardcoded dependencies to `libs.*`, upgrade all 4 `ktor-server-*` to `3.6.3`, remove the 6 stale `io.netty:*:4.1.136.Final` pins (`L384-389`), update `zstd-jni` AAR to `1.6.0-3@aar` (`L461`), remove empty `configurations.all {}` (`L345-347`) and obsolete `check*AarMetadata` disable block (`L638-642`), and retain `StripFtpEncoder` (`L19-48, 342-360`) for `ftpserver-core:1.2.1`
- [x] [T005] [P] Verify `gradle.properties:23-24` (`android.builtInKotlin=false`, `android.newDsl=false`) against AGP `9.5.3` via initial Gradle sync; if AGP `9.5.3` rejects them, remove both flags and drop `alias(libs.plugins.kotlin.android)` from `build.gradle.kts` & `app/build.gradle.kts` to use AGP built-in Kotlin

---

## Foundation
- [x] [T006] [P] Run initial compilation probe (`.\gradlew.bat compileMobileGoogleDebugKotlin`) to surface any immediate Kotlin `2.5.0`, `core-ktx 1.20.0`, `avif-coder 3.0.2`, `billing-ktx 9.2.1`, or `media3 1.11.2` compile diagnostics and verify `avif-coder:3.0.2` / `zstd-jni:1.6.0-3@aar` artifact resolution

---

## Feature Implementation (Parallel Execution Tracks)

### Track A — Room Databases (`2.6.1 → 2.8.5`, In-Place Upgrade Safe)
- **Owned files:** `BookmarkDatabase.kt`, `DownloadDatabase.kt`, `UfmIndexingDatabase.kt`, `RecycleBinDatabase.kt`, `StorageRenameDatabase.kt`, `HiddenFilesDatabase.kt`, `LocalThumbnailDatabase.kt`, `NetworkThumbnailDatabase.kt`, `PlaybackHistoryDatabase.kt`
- [x] [T007] [P] Replace deprecated `.fallbackToDestructiveMigration()` with `.fallbackToDestructiveMigration(dropAllTables = true)` across all 9 `RoomDatabase` builders without modifying any `@Database(version = ...)`, `@Entity`, or `@Fts4` schema definitions, and verify `DownloadDatabase.MIGRATION_1_2` and KSP-generated Kotlin `_Impl` schema identity hashes remain backwards compatible (`NFR-06`)

### Track B — AndroidX Biometric (`1.4.0`), Media3 (`1.11.2`) & Core/Activity
- **Owned files:** `BookmarkHubActivity.kt`, `TransferSettingsActivity.kt`, `SecurityDialogHelper.kt`, `SecurityUnlockActivity.kt`, `MjpegExtractor.kt`, `UFMPlaybackService.kt`, `MediaSessionCallback.kt`
- [x] [T008] Verify `setDeviceCredentialAllowed(true)` in API < 30 branches across `BookmarkHubActivity.kt:793`, `TransferSettingsActivity.kt:183`, `SecurityDialogHelper.kt:346`, and `SecurityUnlockActivity.kt:283` compiles cleanly under `androidx.biometric:1.4.0` (ensuring consistent `@Suppress("DEPRECATION")` or backwards-compatible authenticators)
- [x] [T009] Verify `MjpegExtractor.kt:159-160, 257-258, 309-317` (`Ac3Extractor` / `Ac3Util`) and `UFMPlaybackService.kt:702-722` / `MediaSessionCallback.kt:19-43` (main-looper `MediaSession` thread assertions) under `androidx.media3:1.11.2`, adding `@OptIn(UnstableApi::class)` or threading fixes if required
- [x] [T010] Fix any Kotlin nullability or compat warnings/errors surfaced by `core-ktx:1.20.0`, `appcompat:1.8.0`, `activity:1.13.1`, `lifecycle:2.11.1`, `documentfile:1.1.0`, or `tvprovider:1.1.0`

### Track C — Store/Cloud SDKs (Play Billing `9.2.1`, Firebase `24`, MSAL `8.7.1`) & Networking/Crypto
- **Owned files:** `SupporterLoyaltyActivity.kt`, `BillingManager.kt`, `Analytics.kt`, `MsalProvider.kt`, `OnedriveShareClient.kt`, `AmazonBillingManager.kt`, `FtpResponseEncoder.java`, `WebShareServer.kt`, `FileServer.kt`, `DlnaRendererServer.kt`, `UfmDlnaServer.kt`, `UfmSftpServer.kt`
- [x] [T011] [P] Update `SupporterLoyaltyActivity.kt:305-311` (`priceFor`) to prefer `oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice` with fallback to `oneTimePurchaseOfferDetails?.formattedPrice`, and verify `BillingManager.kt:54-177` against `billing-ktx:9.2.1`
- [x] [T012] Update `app/src/main/java/org/apache/ftpserver/listener/nio/FtpResponseEncoder.java` Javadoc header noting `ftpserver-core:1.2.1` fixed `FTPSERVER-499` upstream while this shadow remains required for Android ICU `CodingErrorAction.REPLACE` lone-surrogate safety
- [x] [T013] Verify `Analytics.kt` (`firebase-analytics:24.0.0`), `MsalProvider.kt` & `OnedriveShareClient.kt` (`msal:8.7.1`), `AmazonBillingManager.kt` (`amazon-appstore-sdk:3.0.9`), all 4 Ktor servers (`ktor 3.6.3` + `netty 4.2.22.Final`), `UfmSftpServer.kt` (`sshd:2.21.0`), and BouncyCastle `1.87` call sites compile cleanly with zero backwards-compatibility regressions

### Track D — AvifCoder (`3.0.2`), JxlCoder (`2.6.1`), Coil3 (`3.7.0`), CommonMark (`0.33.0`) & Porter (`0.9.1`)
- **Owned files:** `AvifDecoder.kt`, `ToolImageDecoder.kt`, `LocalThumbnailCacheManager.kt`, `NetworkThumbnailCacheManager.kt`, `PdfToolboxEngine.kt`, `ShizukuShellWrapper.kt`, `ElevatedAccessProbe.kt`, `ElevatedAccessActivity.kt`
- [x] [T014] [P] Verify `HeifCoder` (`getSize`, `decode`, `decodeSampled`, `PreferredColorConfig`) across `AvifDecoder.kt:61-72`, `ToolImageDecoder.kt:143,215-226`, `LocalThumbnailCacheManager.kt:427-430`, and `NetworkThumbnailCacheManager.kt:893-896` under `avif-coder:3.0.2` and adapt any changed API signatures
- [x] [T015] Verify `PdfToolboxEngine.kt` (`commonmark:0.33.0`), `ShizukuShellWrapper.kt` / `ElevatedAccessProbe.kt` / `ElevatedAccessActivity.kt` (`porter:0.9.1`), and Coil3 (`3.7.0`) / JxlCoder (`2.6.1`) / APNG (`3.0.5`) / ZXing (`3.6.0`) / Gson (`2.15.0`) / Lottie (`6.7.1`) call sites compile cleanly

### Track E — Unit & Instrumented Tests (Robolectric `4.18.1`)
- **Owned files:** `MediaFormatSupportTest.kt`, `SvgAnimationHelperTest.kt`, `VideoInfoExtractorTest.kt`, `app/src/test/resources/robolectric.properties` (conditional)
- [x] [T016] Remove deprecated `@Config(manifest = Config.NONE)` from `MediaFormatSupportTest.kt:17`, `SvgAnimationHelperTest.kt:16`, and `VideoInfoExtractorTest.kt:19`, and fix any Robolectric `4.18.1` / SDK-37 / JDK-21 test sandbox compatibility issues (adding `app/src/test/resources/robolectric.properties` with `sdk=35` only if Gradle runs on JDK 17)

### Track F — Policy, Licensing, ProGuard & Standalone Test Checklist
- **Owned files:** `app/src/main/res/values/strings_policy.xml`, `app/src/main/res/values-*/strings_policy.xml`, `LicensesActivity.kt`, `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, `URL/UFMPrivacyPolicy.html`, `app/proguard-rules.pro`, `Fix/dependency_upgrade_test_checklist.md`
- [x] [T017] Update hardcoded library versions in `app/src/main/res/values/strings_policy.xml` (BouncyCastle `1.87`, Lottie `v6.7.1`, ONNX Runtime `1.32.0`, CommonMark `0.33.0`) AND delete every modified string key from all 18 non-English `app/src/main/res/values-*/strings_policy.xml` files (String Updates & Translation Cleanup Rule)
- [x] [T018] Update `LicensesActivity.kt:265,328` (Porter `"0.1.0" → "0.9.1"`), `WEBSITE/UFMTerms.html`, `URL/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html` (also replacing stale `avif-android` reference with `avif-coder`), and `URL/UFMPrivacyPolicy.html`
- [x] [T019] Create standalone `Fix/dependency_upgrade_test_checklist.md` containing Section 0 (In-Place Upgrade Backwards Compatibility via `adb install -r`) and Sections 1–10 covering every upgraded dependency family

---

## Code Review
- [x] [T020] [P] Run `/review` (producing `.plans/review.md`) and apply all findings — Critical, Major, Minor, and Suggestions (all changes including suggestions are pre-approved; do not pause for approval)

---

## Polish & Testing
- [x] [T021] [P] Run `.\gradlew.bat assembleMobileGoogleDebug` and confirm clean compilation with zero errors
- [ ] [T022] [P] Run `.\gradlew.bat assembleMobileGoogleRelease` to verify R8 minification; if R8 reports any missing classes from upgraded libraries (e.g., Netty `4.2.22.Final` or `avif-coder 3.0.2`), add only surgical `-dontwarn` / reflection-point keeps in `app/proguard-rules.pro` (leave existing dead rules untouched per clarification A4; never add blanket wildcards) and re-verify
- [ ] [T023] [P] Run `.\gradlew.bat testMobileGoogleDebugUnitTest` and verify all unit tests (including all 33 Robolectric test classes) pass
- [x] [T024] [P] Run `.\gradlew.bat licenseeAndroidMobileGoogleDebug` to validate licenses for all upgraded transitive dependencies and regenerate `app/src/main/res/raw/licenses.json`
- [x] [T025] Update `CHANGELOG.md` with a single batched `### Changed` / `### Security` entry under the current top version header (no version bump)
- [x] [T026] Stage all feature changes (excluding any unrelated dirty submodules) and make a git commit
- [x] [T027] Run `/reddit` (producing `.plans/reddit-post.md`) — pre-approved; do not pause for approval
