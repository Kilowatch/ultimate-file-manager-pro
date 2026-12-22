# Code Review: One-Time Permanent Delete Toggle in Recycle Bin Confirmation Dialog

## Summary
The implementation is clean, minimal, and strictly scoped to `.plans/spec.md`, `.plans/plan.md`, and `.plans/clarifications.md`. Defaulting `rowDeletePermanent` to `android:visibility="gone"` protects the 4 other non-Recycle-Bin callers of `dialog_file_delete_confirm(_tv)`. Coroutine dispatching, null safety, string localization, and TV 3-state visual selectors all follow repository conventions. Below are two Minor findings (accessibility & duplicate focus stop) and one Suggestion (deduplicating the copy-swap helper), all of which are straightforward to fix before building.

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- **[`app/src/main/res/layout/dialog_file_delete_confirm_tv.xml:52-76` / `DeleteFlowDialogHelper.kt:75-106`]** TV toggle row lacks checkable accessibility semantics — On Android TV, `cbDeletePermanent` has `importantForAccessibility="no"` and `rowDeletePermanent` is a plain `LinearLayout`, so TalkBack announces the text without its checked/unchecked state. — *Suggested fix: Attach a `ViewCompat.setAccessibilityDelegate` on `rowDeletePermanent` (TV path) reporting `className = CheckBox::class.java.name`, `isCheckable = true`, and `isChecked = forcePermanent`.*
- **[`app/src/main/res/layout/dialog_file_delete_confirm.xml:59-84`]** Redundant focusable/clickable wrapper around `MaterialCheckBox` on Mobile — Both `rowDeletePermanent` and `cbDeletePermanent` are focusable/clickable with ripple backgrounds, which can create two focus stops for keyboard/switch-access users. — *Suggested fix: Keep `rowDeletePermanent` as a non-clickable, non-focusable visibility container on Mobile (`clickable="false"`, `focusable="false"`, remove `selectableItemBackground`), and let `MaterialCheckBox` handle clicks, focus, and ripple cleanly (adding `paddingHorizontal="8dp"` for comfortable touch area).*

### 🔵 Suggestions
- **[`DeleteFlowDialogHelper.kt:132-149`, `SlideShowActivity.kt:1549-1567`, `ViewerFileActionsHelper.kt:639-656`]** Duplicated `applyState(forcePermanent: Boolean)` text-swap helper across three files — *Rationale: Extract `DeleteFlowDialogHelper.applyRecycleBinDialogCopy(...)` so title, warning message, and confirm button copy updates stay in one single source of truth.*

## Checklist Coverage
- **Kotlin Correctness:** Clean (no `!!`, safe nullable handling, no blocking main-thread calls).
- **Coroutines & Flow:** Clean (all IO work stays on `Dispatchers.IO`, lifecycle-aware scopes used).
- **XML Views, Layouts & UFMStandard:** Clean glass dialogs, embedded buttons, TV 3-state selectors using theme attributes (`?attr/ufmFocusFill`, `?attr/ufmFocusAccentSurface`, `?attr/ufmFocusAccent`, `@color/tv_button_text_selector`). Two minor accessibility/focus fixes noted above.
- **Android Lifecycle & Architecture:** Clean (no Activity casts in Fragments, no leaked dialog/context references).
- **Flavour Overrides & Strings:** Clean (no overrides in `app/src/*/res/`; 1 new string `delete_permanently_checkbox`; no modified existing strings).
- **Tests / R8:** No new dependencies or R8 rules; `buildPermanentDeleteMessage` contains no `android.util.Log`.

## Verdict
Approve with minor fixes (fixing all Minor and Suggestion findings before running `T015`).
