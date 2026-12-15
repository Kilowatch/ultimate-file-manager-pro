# Specification: Favorite Home Screen & Main Menu Visibility Clarification (Issue #82)

## Overview
When a user favorites a file or folder in the browser via the "Name Favorite" dialog, the item currently always appears on UFM's Main Menu (the in-app home screen) even when the "Add to home screen" toggle is turned off, because that toggle only controls pinning a shortcut to the Android device launcher. Additionally, opening a folder from a Main Menu Favorite tile currently duplicates the folder name in the breadcrumb trail (e.g., `Home / Apps / Apps` instead of `Home / Internal Storage / Apps`). This specification clarifies and separates in-app Main Menu visibility from device launcher shortcut pinning, adds clear descriptions for each destination option, and fixes the breadcrumb path when opening a favorite folder from the Main Menu.

## Platform & Flavour Scope
- **Platforms:** Both Mobile and Android TV
- **Store Flavours:** All (Google, Amazon, FOSS / F-Droid)
- **Browser Modes:** Standalone, Tabbed, Twin Window, and Flat View

## User Stories
- As a user, I want the "Name Favorite" dialog to clearly distinguish between adding a favorite to UFM's Main Menu and pinning a shortcut to the device launcher home screen, so I am not surprised by items appearing on a home screen when I left a toggle off.
- As a user, I want to be able to save a favorite without it appearing on UFM's Main Menu or the device launcher unless I explicitly opt in.
- As an Android TV user, I want all options and buttons in the "Name Favorite" dialog to have clear D-pad focus highlights and readable unfocused states.

## Functional Requirements
- **FR-01 (Home Screen Destination Options with Descriptions):** In the "Name Favorite" dialog across all browser modes (Standalone, Tabbed, Twin Window, Flat View) on both Mobile and Android TV, replace the single ambiguous "Add to home screen" toggle with clear destination options, each displaying a concise label and explanatory subtitle telling the user what it does:
  1. **Favorite only (None)** — *"Save as a favorite without adding it to any home screen"* (marks the item as favorited in the browser and Favorites widget without creating a UFM Main Menu tile or device shortcut).
  2. **UFM Main Menu** — *"Show as a tile on UFM's in-app Main Menu"* (saves the favorite and adds a quick-access tile to UFM's Main Menu only).
  3. **Device Home Screen** — *"Pin a shortcut to your Android home screen"* (on Mobile) / *"Add to your Android TV home channel"* (on TV) (saves the favorite and pins a launcher/TV channel shortcut without adding a UFM Main Menu tile).
  4. **Both** — *"Add to UFM Main Menu and pin to your device home screen"* (saves the favorite and adds it to both UFM's Main Menu and the device launcher / TV channel).
- **FR-02 (Default Selection):** When opening the "Name Favorite" dialog for a new favorite, **Favorite only (None)** is selected by default (or no home screen destination is forced), so items never appear on UFM's Main Menu or the device home screen unless the user explicitly chooses one of those options.
- **FR-03 (Unsupported Device Launcher Pinning):** On Mobile devices where the launcher does not support pinned shortcuts, **Device Home Screen** and **Both** are hidden or unavailable, leaving **Favorite only (None)** and **UFM Main Menu** available.
- **FR-04 (Preserve Existing Favorites & Smart Bookmarks):** Keep Smart Bookmarks (including its Starred tab) and the Favorites system separate as they currently operate, and preserve existing saved Favorites without destructive migration.
- **FR-05 (Accurate Breadcrumb Trail for Main Menu Favorite Shortcuts):** When opening a favorited folder from UFM's Main Menu, the breadcrumb trail must display the real storage hierarchy without duplicating the folder name (for example, `Home / Internal Storage / Apps` instead of `Home / Apps / Apps`), and tapping parent segments in the breadcrumb must navigate to the actual parent directory.
- **FR-06 (Manage Favorites in Settings):** The Manage Favorites screen in Settings must clearly display a visible status label/badge on each saved favorite telling the user its current destination state (**Favorite only (None)**, **UFM Main Menu**, **Device Home Screen**, or **Both**), and allow the user to update that state consistently on both Mobile and Android TV.
- **FR-07 (Context-Aware Delete / Remove Options in Manage Favorites):** When tapping the delete (trashcan) action on a favorite in Manage Favorites, the removal dialog must adapt to the item's active destination state:
  - **Favorite only (None):** Prompts to delete the favorite completely.
  - **UFM Main Menu only:** Offers **Remove from UFM Main Menu** (keeping it as **Favorite only (None)**) or **Delete favorite**.
  - **Device Home Screen only:** Offers **Remove from Device Home Screen** (keeping it as **Favorite only (None)**) or **Delete favorite**.
  - **Both:** Offers **Remove from UFM Main Menu**, **Remove from Device Home Screen**, **Remove from both (keep as Favorite only)**, or **Delete favorite**.
- **FR-08 (Favorites Filter in Sort & Filter — Global & This Folder):** Add a **Favorites** filter option in **Sort & Filter** (supported for both **Global** and **This Folder** scopes) across all browser modes (Standalone, Tabbed, Twin Window) on both Mobile and Android TV, so users can filter any folder (or globally) to show only favorited files and folders—including items saved as **Favorite only (None)**.
- **FR-09 (Android TV Focus & Readability Compliance):** On Android TV, every focusable control, option card/button, filter chip, input field, and action button in the "Name Favorite" dialog, Manage Favorites Settings screen, and Sort & Filter sheet must adhere to the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus highlight (respecting the active Colorblind Palette) with high-contrast dark text and icons.
  - **Selected / Checked State (Unfocused):** The active destination option (**Favorite only**, **UFM Main Menu**, **Device Home Screen**, or **Both**) must visibly highlight its selected state even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text) so the user can always tell both which option is selected and where D-pad focus currently is.
  - **Unfocused State:** All buttons and interactive option cards must remain clearly readable with a visible frosted glass surface/outline and bright white text/icons (never dark/grey text on transparent dark glass).

## Non-Functional Requirements
- **NFR-01 (Localization):** All new or modified user-facing labels must be defined as translatable string resources, with stale non-English translations cleaned up for any modified English keys and translation verification run for new keys.
- **NFR-02 (Consistency):** The dialog layout, wording, and behavior must be consistent across Mobile and Android TV, and across Standalone, Tabbed, Twin Window, and Flat View browsers.
- **NFR-03 (Performance):** Checking Main Menu visibility when loading UFM's Main Menu must not add noticeable latency.
- **NFR-04 (Upgrade & Backup Backward Compatibility):** Upgrading from an older app version (or restoring an older settings backup) must be 100% backward compatible:
  - Favorites saved prior to this update without an explicit Main Menu visibility flag must default to appearing on **UFM Main Menu** (or **Both** if already pinned to Device Home Screen) so existing users do not lose any Main Menu tiles or shortcuts.
  - Settings backup/restore must import older backups cleanly without bumping the backup version, and older app versions must not break on unknown keys.

## Edge Cases & Error States
- **Empty Favorite Name:** Submitting with an empty or whitespace-only name must still show a validation message and not dismiss the dialog.
- **Device Launcher Pinning Unsupported:** On Mobile devices where the launcher does not support pinned shortcuts, the "Pin to device home screen" row is hidden while the "Show on UFM Main Menu" toggle remains visible and functional.
- **Re-favoriting / Updating an Existing Favorite:** If an item is already favorited, updating or toggling its Main Menu or device launcher status should not create duplicate entries.
- **Existing Saved Favorites:** Favorites saved prior to this change that do not have an explicit Main Menu visibility flag should retain their existing Main Menu visibility so users do not unexpectedly lose existing Main Menu tiles.

## Out of Scope
- Merging Favorites into Smart Bookmarks or building a new centralized Favorites management screen.
- Migrating existing Favorites into Smart Bookmarks' Starred tab.
- Changing how Smart Bookmarks' own "Starred" tab or Room database works.

## Success Criteria
- [ ] Saving a favorite with **Favorite only (None)** does not add a tile to UFM's Main Menu and does not pin a device launcher / TV channel shortcut.
- [ ] Saving a favorite with **UFM Main Menu** adds a tile to UFM's Main Menu only (no device launcher / TV channel shortcut).
- [ ] Saving a favorite with **Device Home Screen** pins a shortcut to the device launcher / TV channel only (no tile on UFM's Main Menu).
- [ ] Saving a favorite with **Both** adds a tile to UFM's Main Menu AND pins a shortcut to the device launcher / TV channel.
- [ ] On Mobile devices where pinned shortcuts are unsupported, **Device Home Screen** and **Both** are hidden while **Favorite only (None)** and **UFM Main Menu** work normally.
- [ ] Behavior is consistent across Standalone, Tabbed, Twin Window, and Flat View on both Mobile and Android TV.
- [ ] Manage Favorites in Settings shows a clear status label/badge on each item (**Favorite only (None)**, **UFM Main Menu**, **Device Home Screen**, or **Both**) and lets users update it on both Mobile and Android TV.
- [ ] Tapping delete (trashcan) in Manage Favorites presents context-aware removal options matching the item's active destinations (**UFM Main Menu**, **Device Home Screen**, **Both**, or **Favorite only (None)**).
- [ ] Android TV "Name Favorite" dialog and Manage Favorites Settings screen pass Focused, Selected/Checked, and Unfocused readability checks.
- [ ] Selecting the **Favorites** filter in **Sort & Filter** works for both **Global** and **This Folder** scopes across Local and Network/Cloud browsers (Standalone, Tabbed, Twin Window) on Mobile and Android TV, showing favorited files and folders including **Favorite only (None)** items.
- [ ] Opening a favorited folder from UFM's Main Menu displays the accurate, non-duplicated breadcrumb path (e.g., `Home / Internal Storage / Apps`).
- [ ] Upgrading from a previous version preserves all existing saved Favorites (defaulting missing Main Menu flags to **UFM Main Menu** or **Both** if pinned) and imports older settings backups cleanly.
- [ ] Existing Favorites and Smart Bookmarks continue to work without regressions.
