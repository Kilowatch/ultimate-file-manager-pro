# Task List: System-Wide HTTP/HTTPS Download Interception

## Setup
- [x] [T001] [P] Add all new English string resources (toggle labels/subtitles, explanatory confirmation dialog title/subtitle/points/buttons, system chooser label `"Download with UFM"`, validation/disabled toast messages, and Download Manager backup label) to `app/src/main/res/values/strings.xml` — blocking dependency for manifest, layouts, and Kotlin code.

## Foundation
- [x] [T002] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadPreferencesManager.kt` to expose `PREFS_NAME = "ufm_download_prefs"` and add `isHttpInterceptEnabled(context)` (default `false`) and `setHttpInterceptEnabled(context, enabled)` — foundation for state persistence and settings backup.
- [x] [T003] [P] Create pure-Kotlin `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadUrlExtractor.kt` (zero `android.*` imports) implementing `extractHttpUrl(rawText)` and `isValidHttpUrl(url)` with strict `http://`/`https://` scheme checks, length limits (8 KB raw text / 4 KB URL), and trailing punctuation cleanup — security gate for untrusted external intents.
- [x] [T004] [P] Create `app/src/main/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadInterceptManager.kt` coordinating `DownloadPreferencesManager` and `PackageManager.setComponentEnabledSetting(..., DONT_KILL_APP)` for `HttpDownloadInterceptAlias` (`isEnabled`, `setEnabled`, `syncComponentState`).
- [x] [T005] [P] Update `app/src/main/AndroidManifest.xml` to set `android:launchMode="singleTop"` on `DownloadManagerActivity` and declare `<activity-alias android:name=".download.HttpDownloadInterceptAlias">` (`enabled="false"`, `exported="true"`, `label="@string/download_intercept_chooser_label"`) with scoped downloadable MIME-type `ACTION_VIEW`, multi-dot extension `pathPattern` `ACTION_VIEW`, and `text/plain` `ACTION_SEND` intent filters.

## Feature Implementation
- [x] [T006] Create Mobile `UFMStandard` glass confirmation dialog layout `app/src/main/res/layout/dialog_http_intercept_explain.xml` (`@drawable/bg_dialog_glass`, 56dp frosted badge, 3-point frosted explanation card, stacked `btnInterceptEnable` and `btnInterceptCancel`).
- [x] [T007] Create Android TV `UFMStandard` glass confirmation dialog layout `app/src/main/res/layout/dialog_http_intercept_explain_tv.xml` (`650dp` width, `@drawable/bg_dialog_glass`, compact horizontal header, `NestedScrollView` 3-point card, stacked D-pad focusable `btnInterceptEnable` yellow selector and `btnInterceptCancel` standard TV selector).
- [x] [T008] Add the inline `UFMStandard` glass toggle card (`cardHttpIntercept`, `txtHttpInterceptStatus`, `switchHttpIntercept`) to Mobile `app/src/main/res/layout/activity_download_manager.xml` below `layoutTopCards` and re-anchor `txtTransfersHeader`.
- [x] [T009] Add the inline `UFMStandard` TV glass toggle card (`cardHttpIntercept`, `txtHttpInterceptStatus`, `switchHttpIntercept`) to Android TV `app/src/main/res/layout/activity_download_manager_tv.xml` in the left sidebar below `cardTorrentDownloads` with explicit D-pad focus wiring.
- [x] [T010] [P] Update `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadManagerActivity.kt` to sync alias state in `onCreate()`, wire `cardHttpIntercept` click + `showHttpInterceptExplanationDialog()` (`R.style.UFM_Dialog`, transparent window, Cancel/dismiss leaves OFF), deduplicate `activeDirectDownloadDialog`, handle `ACTION_SEND` (`text/plain`) and validated `ACTION_VIEW` (`http`/`https`) intents (gating on enabled state, Legal Gate in `onNewIntent()`, and finishing cleanly on invalid cold-launched external shares).
- [x] [T011] Register `ufm_download_prefs` in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsBackupManager.kt` (`getAvailableBackupItems()`, `parseBackupContent()`) and invoke `HttpDownloadInterceptManager.syncComponentState(context)` in `performRestore()`.

## Polish & Testing
- [x] [T012] Sweep all flavour resource source sets (`app/src/*/res/`, especially `app/src/foss/res/` and `app/src/tv/res/`) to verify no conflicting or stale overrides exist for modified Download Manager layouts or strings.
- [x] [T013] Create plain-JUnit tests in `app/src/test/java/za/kilowatch/ultimatefilemanager/download/HttpDownloadUrlExtractorTest.kt` (verifying both positive extraction and negative rejection cases) and run `./gradlew testMobileGoogleDebugUnitTest` and `./gradlew assembleMobileGoogleDebug assembleTvGoogleDebug` to confirm green tests and builds.
- [x] [T014] Update `CHANGELOG.md` with a batched `### Added` entry under the current top version header (no version bump).
- [x] [T015] Run `python -u translate_strings.py verify` to sync translations across all supported locale `strings.xml` files.
