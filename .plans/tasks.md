# Task List: Download Manager & P2P Notice Dialog Scrollability and Action Accessibility

## Setup
- [x] [T001] [P] Audit resource flavour overrides across `app/src/*/res/` for `dialog_download_legal_gate.xml` — confirmed only `app/src/main/res/layout/dialog_download_legal_gate.xml` and `app/src/main/res/layout/dialog_download_legal_gate_tv.xml` exist (no `foss` or `tv` overrides).

## Foundation
- [x] [T002] [P] Double-check `app/src/main/res/layout/dialog_download_legal_gate.xml` padding, IDs (`cardLegalAgree`, `checkLegalAgree`, `btnLegalContinue`, `btnLegalCancel`), and divider color token (`@color/mobile_file_divider`) before restructuring.

## Feature Implementation
- [x] [T003] [P] Restructure `app/src/main/res/layout/dialog_download_legal_gate.xml` to wrap the header, 3-section disclosure `MaterialCardView`, and `cardLegalAgree` checkbox card inside an `androidx.core.widget.NestedScrollView` (`layout_height="0dp"`, `layout_weight="1"`, `fillViewport="false"`, `scrollbars="vertical"`, `fadeScrollbars="false"`), add a `1dp` `@color/mobile_file_divider` separator, and pin the action button container (`btnLegalContinue` and `btnLegalCancel`) below the divider. Move dialog horizontal/vertical padding off the root onto the scroll child (`paddingHorizontal="24dp"`, `paddingTop="24dp"`, `paddingBottom="16dp"`) and pinned footer (`paddingHorizontal="24dp"`, `paddingTop="12dp"`, `paddingBottom="20dp"`). Done when all view IDs are preserved and layout XML is well-formed.
- [x] [T004] Verify `app/src/main/java/za/kilowatch/ultimatefilemanager/download/DownloadLegalGateHelper.kt` requires no changes for both `checkAndGate()` and `showLegalNoticeDialog()` (all referenced view IDs unchanged; `btnLegalContinue` and `btnLegalCancel` remain pinned at the bottom in both modes). Only apply a defensive window height cap if testing reveals `AlertDialog` fails to pass an `AT_MOST` height constraint.

## Polish & Testing
- [x] [T005] Update `CHANGELOG.md` with a single `### Fixed` entry under the current top version header (no version bump).
- [ ] [T006] Run `.\gradlew.bat testGoogleDebugUnitTest` (single variant) to verify resource merging, compilation, and unit tests pass.
- [ ] [T007] Manually verify on mobile (portrait default, large/largest font scale + display zoom simulating S24 Ultra, landscape, split-screen, acknowledgement flow, and review-only mode) that disclosure text + checkbox scroll smoothly with an always-visible scrollbar when overflowing and **Agree & Continue** / **Cancel** / **Understood** remain pinned and tappable.
