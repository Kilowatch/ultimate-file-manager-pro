# Clarifications: Usability, UI Consistency & Navigation Polish Pack (6 Enhancements)

## Status
Answers received — `spec.md` and `plan.md` updated to match — ready for `/tasks`.

## Questions and Answers

### Storage Indexer ("Index Now" / "Refresh Index")
**Q1.** Storage Indexer: What should tapping 'Index Now' on the main Storage Indexer screen do when 0 volumes are indexed yet?
**A:** Show a UFMStandard glass dialog listing **All Storages** plus each available detected storage volume individually so the user can choose either all storages or any specific storage (indexed or un-indexed) to index/refresh immediately.

### Tool Shortcuts on Main Menu
**Q2.** Tool Shortcuts: Should users be able to pin the 3 tools that already have built-in Main Menu tiles (Scanner, Analyzer, Vault)?
**A:** Allow pinning all tools (40 on Mobile, 39 on TV excluding `util_scanner`) so users can group any tool under the dedicated **Tools** category on the Main Menu (hidden when 0 tools are pinned). All original Tools Hub entries and built-in Main Menu tiles remain intact.

### F-Droid Rating Placeholder
**Q3.** F-Droid Placeholder: What should happen when a FOSS user taps 'Rate on F-Droid' while `FDROID_RATING_ENABLED` is false?
**A:** Show a friendly "F-Droid listing coming soon" toast (mirroring the existing Amazon placeholder) without opening any URL.

### Settings Accessibility — Report Bugs
**Q4.** Settings → Report Bugs: On FOSS builds, where should tapping 'Report Bugs' in Settings navigate?
**A:** Open UFM's in-app `SupportActivity` directly on the Bug Report form (`EXTRA_INITIAL_FORM = "bug"`) across all flavors (Google, Amazon, and FOSS).

### Icon Tooltips on Long-Press (Android TV)
**Q5.** Icon Tooltips: Should long-press icon tooltips be enabled on Android TV as well as Mobile?
**A:** Enable on **Mobile only** (skip Android TV so holding OK slightly too long on a TV remote never suppresses a click). Accessibility `contentDescription` cleanup still applies to both Mobile and TV layouts for TalkBack.

### Pre-Clarify User Confirmations (Captured from Spec/Plan Review)
- **Modern Categorized "Tools" Category:** Pinned tools appear under a dedicated built-in **Tools** category (`MainMenuViewModeManager.CATEGORY_TOOLS`, expanded by default), which stays hidden unless at least 1 tool is pinned. Original tools in Tools Hub and built-in Main Menu tiles stay intact.
- **UI Consistency Zero-Clipping Rule:** Every converted `MaterialSwitch` row (XML and programmatic Kotlin, Mobile and TV) must allow multi-line label wrapping (`0dp` + `layout_weight="1"`) and unclipped `wrap_content` switch dimensions so no text or toggle is ever cut off or squished.

## Spec / Plan Impact
- **Q1 (`FR-02`, Track A):** Updated `.plans/spec.md` and `.plans/plan.md` so tapping **"Index Now" / "Refresh Index"** on `StorageIndexerActivity` opens a UFMStandard glass selection dialog (Mobile & TV) offering **All Storages** or any individual detected storage volume.
- **Q5 (`FR-16`, `FR-17`, Track F):** Updated `.plans/spec.md` and `.plans/plan.md` to gate `IconTooltipHelper` attachment to **Mobile only** (`if (DeviceUtils.isTvDevice(context)) return`), while preserving `contentDescription` XML cleanup across both Mobile and TV layouts.

## Confirmed — Ready for /tasks
All 5 questions are answered, both impacted areas have been synced into `.plans/spec.md` and `.plans/plan.md`, and no plan gaps remain. Proceed with `/tasks`.
