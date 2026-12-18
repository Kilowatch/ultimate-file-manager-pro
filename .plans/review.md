# Code Review: Download Manager & P2P Notice Dialog Scrollability

## Summary
The diff is minimal, targeted, and follows existing repository conventions (`dialog_add_favorite.xml` and `dialog_download_legal_gate_tv.xml`). Wrapping the header, three disclosure sections, and `cardLegalAgree` inside an `androidx.core.widget.NestedScrollView` (`layout_height="0dp"`, `layout_weight="1"`, `fadeScrollbars="false"`) with a `1dp` `@color/mobile_file_divider` separator and pinned action button footer directly addresses the S24 Ultra overflow bug while preserving all view IDs, `UFMStandard` glass styling, and review-only mode behavior. No Critical or Major issues were found.

## Findings

### 🔴 Critical
- None.

### 🟠 Major
- None.

### 🟡 Minor
- **[app/src/main/res/layout/dialog_download_legal_gate.xml:31-265]** Child elements inside the new `NestedScrollView` inner `LinearLayout` retain their previous 4-space indentation instead of being indented under the new wrapper — cosmetic readability issue only, no functional impact. — *Suggested fix: Re-indent lines 31–265 if desired.*

### 🔵 Suggestions
- **[app/src/main/res/layout/dialog_download_legal_gate.xml:231-265]** `cardLegalAgree` is clickable/focusable while its child `checkLegalAgree` is `clickable="false"` and `focusable="false"` (pre-existing). For TalkBack users, verify the checked state is announced on the parent card or consider adding an accessibility delegate in a future accessibility pass.
- **[app/src/main/res/layout/dialog_download_legal_gate.xml:15-21]** Confirm on a physical/emulated Android 14–16 device with large font scale and display zoom that `AlertDialog` passes an `AT_MOST` height spec so the `0dp`/`weight="1"` `NestedScrollView` constrains cleanly without leaving extra blank space or failing to scroll.

## Checklist Coverage
- **Kotlin Correctness:** N/A (no Kotlin files modified; `DownloadLegalGateHelper.kt` verified unchanged).
- **Coroutines & Flow:** N/A.
- **XML Views, Layouts & UFMStandard:** Clean (`bg_dialog_glass`, `R.style.UFM_Dialog`, embedded buttons, transparent window, existing color tokens). One pre-existing TalkBack suggestion noted above.
- **Android Lifecycle & Architecture:** N/A / Clean.
- **Performance:** Clean (static dialog with 3 sections; no unbounded lists).
- **UFM Conventions, Flavours & R8:** Clean (no flavour overrides in `app/src/*/res/`; no `strings.xml` changes; no R8 rule changes; `CHANGELOG.md` updated with no version bump).
- **Tests:** `.\gradlew.bat testMobileGoogleDebugUnitTest` currently running in background (`task-76`).

## Verdict
**Approve with minor fixes** — Ready to proceed; no Critical or Major findings remain open.
