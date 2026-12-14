# Task List: User-Reported Fixes & Player Enhancements (v2.3.1 Feedback)

## Setup
- [x] [T001] Add new English string resources to `app/src/main/res/values/strings.xml` for Local Network Access onboarding (`perm_local_network_title`, `perm_local_network_desc`), external audio / picker options (`player_add_external_audio`, `player_ext_audio_mpv_hint`, `player_picker_title`, `player_picker_ufm`, `player_picker_system`), and Twin Window root picker (`twin_root_picker_title`, `twin_root_picker_section_local`, `twin_root_picker_section_network`, `twin_root_picker_section_cloud`, `twin_root_picker_apps`), and check `app/src/*/res/` (including `app/src/foss/res/`) for any overriding resource keys.

## Foundation
- [x] [T002] [P] Extend `LocalNetworkPermissionManager.kt` with `extractHost(hostOrUrl)` and `isLocalOrLanHost(hostOrUrl)` (supporting URL parsing, private IPv4 ranges, link-local, `.local`/`.lan`/`.home`, single-label hostnames, and IPv6 ULA/link-local while excluding loopback) — blocking for WebDAV & onboarding.
- [x] [T003] [P] Extend `ShareReceiverHelper.kt` with `SharedTextPayload`, `extractTextPayload(intent)` (reading `Intent.EXTRA_TEXT` / `ClipData.Item.text` + `EXTRA_SUBJECT` / `EXTRA_TITLE` + MIME extension fallback), updated `sanitizeFileName()` preserving Unicode dashes/dots, and `formatDuplicateName(fileName, counter)` (`name (1).ext`) — blocking for `ShareReceiverActivity`.
- [x] [T004] [P] Fix `SafTreeManager.getDocumentUriForPath()` so `docUriCache[norm]` is only populated when the document actually exists, and ensure `openOutputStream()` handles unmapped MIME extensions (`.md`, `.csv`) cleanly.
- [x] [T005] [P] Add `addExternalAudio(pathOrUri: String, isUri: Boolean = false)` to `VideoPlaybackEngine.kt` and `StandardVideoEngine.kt` (no-op), and implement it in `MpvVideoEngine.kt` via `MpvNativeBridge.command("audio-add", resolvedPath, "select")` (handling `content://` temp copy, `http://127.0.0.1:` proxy URLs, and local paths, plus `refreshTracksAndChapters()` and non-fatal error callback).

## Feature Implementation

### Area 1: Local Network Access & Onboarding
- [x] [T006] Add `local_network` `PermissionItem` (`isOptional = true`, gated by `LocalNetworkPermissionManager.isEnforced()` for Android 17+ / API 37+) in `PermissionItem.kt`, and handle it in `WelcomeActivity.kt` (`checkPermissionStatus`, `requestPermissionForItem`).
- [x] [T007] Gate `WebDavSetupActivity.kt` `attemptConnect(...)` with `LocalNetworkPermissionManager.checkOrRequest(...)` for local/LAN hosts before `WebDavShareClient.verifyConnection`, and also prompt with retry on connection timeout/unreachable errors if `!isLoopbackAddress(host) && !hasPermission(this)`.
- [x] [T008] Gate `ElevatedAccessActivity.kt` (`startLocalAdbPairing()`, `reconnectLocalAdb()`, and `onCreate` auto-connect) with `LocalNetworkPermissionManager.checkOrRequest(...)` before starting `LocalAdbPairingService` or `LocalElevatedAdbManager`.
- [x] [T009] Update `AdbPairingActivity.kt` and `AdbPairingTvActivity.kt` to store `pendingLocalNetAction` so granting permission via the OS dialog immediately runs the pending Scan/Connect action, and gate `AdbPairingTvActivity.onCreate` `LocalAdbDiscovery.observePairingService` with `LocalNetworkPermissionManager.hasPermission(this)`.

### Area 2: "Save to…" (`ShareReceiverActivity`)
- [x] [T010] Update `ShareReceiverActivity.kt` `extractShareIntent()` to accept `ShareReceiverHelper.extractTextPayload(intent)` when no stream URI is present, always populate `layoutFileInfo` (`showFileInfo`), improve `resolveCallingApp()` with `referrer` fallback (hiding `txtFileSource` when unknown), and update `saveToLocal()` and `saveToNetwork()` to auto-rename collisions using `ShareReceiverHelper.formatDuplicateName(name, counter)` (`name (1).ext`).

### Area 3: Internal Player (mpv Pro) — External Subtitles & Audio
- [x] [T011] Update `PlayerQuickMenuDialog.kt` (`Listener.onAddExternalAudio()` and Section 5 action row) to expose "Add External Audio" alongside "Add External Subtitle".
- [x] [T012] Update `UFMPlayerActivity.kt` to add `unifiedMediaPickerLauncher` (`StorageBrowserActivity` with `EXTRA_PICKER_MODE = true` and `EXTRA_PICKER_EXTENSIONS` for Local + Network/Cloud browsing, plus optional System Picker fallback), wire `onAddExternalAudio()` and `onAddExternalSubtitle()`, and add "Add External Audio…" / "Add External Subtitle…" rows directly in `showTrackSheet(MODE_AUDIO / MODE_SUBTITLE)` with full Android TV Focused/Selected/Unfocused readability compliance.

### Area 4: Internal Player — Landscape Menu Button Insets
- [x] [T013] Fix `UFMPlayerActivity.kt` `initViews()` window insets listener on `topBar` to apply `max(systemBars.left, cutout.left) + dp(16)` on the left and `max(systemBars.right, cutout.right) + dp(16)` on the right (plus `max(systemBars.top, cutout.top) + dp(8)` on top), and call `ViewCompat.requestApplyInsets(mainView)` after `onConfigurationChanged` re-inflates the layout.

### Area 5: Twin Window — Independent Pane Navigation
- [x] [T014] Create `TwinPaneRootPickerFragment.kt` and its Mobile (`fragment_twin_pane_root_picker.xml`) and Android TV (`fragment_twin_pane_root_picker_tv.xml`) layouts listing Local/SD/USB/SAF volumes, saved Network Shares, Online Cloud Storages, and Apps, following `UFMStandard` and Android TV Focus/Unfocused Readability Standards.
- [x] [T015] Add `var onNavigateAtRoot: (() -> Unit)? = null` to `FileBrowserFragment.kt` and `NetworkBrowserFragment.kt` and invoke it instead of `activity?.onBackPressedDispatcher?.onBackPressed()` when `isTwinWindow && onNavigateAtRoot != null` and `handleBackPress()` returns `false`.
- [x] [T016] Wire `fragment.onNavigateAtRoot = { showInPaneRootPicker(index) }` in `TwinWindowActivity.kt` (`setupLocalPane`, `setupNetworkPane`), implement `showInPaneRootPicker(paneIndex)`, preserve pending Copy/Move "Paste Here (N)" state across pane switches, and guard `onStop()` / `onActionRequested()` when a pane is showing `TwinPaneRootPickerFragment`.

## Polish & Testing
- [x] [T017] Write unit tests `ShareReceiverHelperTest` (text payload extraction, Unicode filename sanitization, `name (1).ext` duplicate formatting) and `LocalNetworkPermissionManagerTest` (`extractHost`, `isLocalOrLanHost`), verify they fail against the pre-fix behavior before confirming green passes, and run `./gradlew testFossDebugUnitTest`.
- [x] [T018] Build and verify compilation across flavours sequentially: run `./gradlew assembleFossDebug`, then run `./gradlew assembleGoogleDebug`.
- [x] [T019] Update `CHANGELOG.md` under the current top version header (no version bump) with batched `### Added` and `### Fixed` entries.
- [x] [T020] Run `python -u translate_strings.py verify` to sync translations.
