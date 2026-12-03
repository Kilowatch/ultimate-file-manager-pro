# Specification: Android TV Elevated Access Redesign & Network Browser Crash Fix

## Overview
This specification covers two Android TV UI fixes and improvements:
1. **Elevated Access Screen Redesign:** The current Android TV Elevated Access screen uses an oversized single-column vertical layout with disproportionately large typography, icons, and card padding, causing the Hero Status card to consume most of the TV viewport and forcing heavy scrolling. It will be completely redesigned into a clean, balanced, professional two-column widescreen dashboard that fits primary content at a glance while adhering to all Android TV D-pad and readability standards.
2. **TV Network Browser Launch Crash Fix:** Opening any network or cloud share (SMB, SFTP, FTP, NFS, WebDAV, or cloud storage) on Android TV currently crashes immediately on launch across Standalone, Tabbed, and Twin Window modes due to missing loading indicator and local network permission banner elements after the recent TV selection header update. Both must be restored and properly positioned so network browsing works reliably without crashes.

## Platform & Flavour Scope
- **Platforms:** Android TV only (Mobile layouts remain untouched)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):**
  - Elevated Access screen: Standalone Settings / Elevated Access screen
  - Network Browser crash fix: Standalone, Tabbed, and Twin Window modes

## User Stories
- As an Android TV user, I want the Elevated Access screen to present my current status and all available managers at a glance on one widescreen view so that I do not have to scroll through oversized cards to see what is installed or active.
- As an Android TV user navigating with a D-pad remote, I want to reach the Recheck Status action immediately from the top header bar and move smoothly between the status panel and manager cards without getting lost or trapped.
- As an Android TV user viewing from across the room (10-foot UI), I want every button, toggle, icon, and status badge to have crisp contrast whether focused or unfocused, including when a Colorblind Palette is active.
- As a power user managing Porter, Shizuku, or Shevery on Android TV, I want each manager card to display its status, app-access toggle, and action buttons in a compact, organized format without clipping or overlapping text.
- As an Android TV user opening an SMB or other network/cloud share in Standalone, Tabbed, or Twin Window mode, I want the network browser to open cleanly, show loading feedback while connecting/listing files, and display the local network permission recovery banner when local network access is denied — without crashing.

## Functional Requirements

### Part A — Android TV Elevated Access Screen Redesign
- **FR-01 — Two-Column Widescreen Dashboard Layout:** Replace the full-width single-column vertical stack with a balanced two-column widescreen dashboard below the TV header bar, optimized for 16:9 TV displays (both 1080p and 720p safe areas):
  - **Left Column (Status & Guidance Pane):** Contains the compact Hero Status card, the conditional Active Service Information card, and the compact Setup Guide card.
  - **Right Column (Managers Pane):** Contains the initial detection progress indicator, the Managers section heading, and all manager cards stacked cleanly in canonical order (Porter → Shizuku → Shevery).
- **FR-02 — Header Bar with Quick Recheck Action:** Place the **Recheck Status** button in the top TV header bar (aligned to the trailing edge, opposite the Back button and screen title) so users can trigger a status refresh immediately via D-pad without scrolling to the bottom of the screen.
- **FR-03 — Compact, Proportionate Hero Status Card:** Redesign the Hero Status card so it occupies a compact, well-proportioned footprint in the left column rather than dominating the entire screen:
  - Display the status icon/badge, active manager name (when applicable), overall status headline, status pill badge, concise status description, capability indicators (Protected folders, Speed, Security — visible when active), and the conditional primary enable/authorize action button.
  - Scale typography, icon sizes, and padding down to balanced TV dashboard proportions so the Hero card, Service Info (when visible), and Setup Guide coexist cleanly in the left column.
- **FR-04 — Compact Active Service Info & Setup Guide Cards:**
  - Keep Active Service Information (Provider and Permission) visible in the left column whenever an elevated service is active, using compact key-value rows.
  - Keep the 3-step Setup Guide inline in the left column with concise spacing and readable TV typography so it stays helpful without pushing core controls off-screen.
- **FR-05 — Compact Manager Cards:** Redesign the TV manager card layout so all three manager cards (Porter, Shizuku, Shevery) fit comfortably on screen at a glance in the right column:
  - Preserve canonical display order (Porter with "Recommended" badge, Shizuku, Shevery).
  - Display each manager's bare icon (no circular backdrop/frame around installed launcher icons), title, optional "Recommended" badge, concise subtitle/description, and current status text in a tight, scannable header/body arrangement.
  - Preserve the Porter waiting/hold-out notice when applicable.
  - Preserve the conditional "Allow App Access" toggle row with clear label and switch state.
  - Preserve all conditional manager action buttons (Start/Enable/Authorize, Download, Open Manager) arranged cleanly in a compact horizontal action row.
- **FR-06 — Preserve All Existing Screen States & Behaviors:** Retain 100% of existing Elevated Access functionality, including initial detection progress indication, live status updates, manager actions (enable/authorize, download, open), per-manager app access toggling, neutral placeholder state before detection completes, and status recheck feedback.
- **FR-07 — Scroll Fallback & Scrollbar Standard:** Both columns (or the dashboard content area) must support smooth vertical scrolling as a fallback when content grows (for example, when Active Service Info, Porter waiting notice, and all buttons are simultaneously visible, or with long localized strings or large system font sizes), displaying fading vertical scrollbars when scrollable.
- **FR-08 — Predictable D-Pad Navigation:**
  - Provide clean, predictable D-pad traversal across the top header bar (Back ↔ Recheck Status), Left column interactive controls (e.g., Hero Enable button when visible), and Right column manager controls (Allow App Access rows and manager action buttons).
  - Switching focus between the Left column and Right column via D-pad Left/Right must work intuitively without dead ends or focus traps.
  - Refreshing screen state (e.g., after pressing Recheck Status or returning from a manager app) must not unexpectedly lose D-pad focus.
- **FR-09 — Android TV Focus, Selection & Unfocused Readability Standard:**
  - **Focused State:** Every focusable element (Back button, Recheck Status button, Hero Enable button, Allow App Access rows, and all manager action buttons) must display the standard TV yellow focus fill (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) paired with high-contrast dark text and dark icons.
  - **Selected / Checked State (Unfocused):** Any toggleable or checked control (such as the Allow App Access toggle state) must remain clearly distinguishable when unfocused, respecting the active Colorblind Palette.
  - **Unfocused State:** Every unfocused button and interactive control must render with a visible frosted glass surface/outline and crisp bright white text and icons — eliminating any dark/black icons or low-contrast text on dark translucent glass (specifically fixing unfocused Download and Open button icons and focused Allow App Access row text contrast).

### Part B — Android TV Network Browser Launch Crash Fix
- **FR-10 — Restore Loading Indicator on TV Network Browsers:** Ensure the loading progress indicator is present and centered in the content area of the Android TV network browser across Standalone, Tabbed, and Twin Window modes so opening any SMB, SFTP, FTP, NFS, WebDAV, or cloud share never crashes on launch and visibly indicates loading progress.
- **FR-11 — Restore Local Network Permission Recovery Banner on TV Network Browsers:** Restore the TV-styled local network permission recovery banner in Standalone, Tabbed, and Twin Window TV network browsers, positioned directly below the active top bar/selection header/search bar and above the file list, so that:
  - The file list anchors cleanly below the banner without broken layout references.
  - When local network permission is denied on Android 17+, the banner appears properly and its Grant action button is D-pad focusable and compliant with the Android TV focus/readability standard.
  - When local network permission is granted (or not required), the banner remains hidden and takes no vertical space.

## Non-Functional Requirements
- **NFR-01 — 10-Foot Readability & Visual Polish:** Typography, spacing, card surfaces, and visual hierarchy on the Elevated Access screen must feel cohesive with the rest of UFM's Android TV glass aesthetic — compact enough to look refined and modern, yet clearly legible from normal living-room viewing distance.
- **NFR-02 — Overscan Safe Area Compliance:** All content must respect TV horizontal and vertical overscan safe margins so nothing is clipped on TVs with overscan enabled.
- **NFR-03 — Single-Screen At-a-Glance Density:** On standard 1080p and 720p Android TV displays at default font scale, the overall status, active service info/setup guide, and all three manager cards should be visible simultaneously with minimal or zero scrolling required in common states.
- **NFR-04 — Localization Resilience:** All labels, badges, descriptions, and button captions must wrap or ellipsize gracefully without overlapping or pushing buttons off-card in longer non-English translations.
- **NFR-05 — No Mobile Regression:** Mobile Elevated Access and Mobile Network Browser layouts and behaviors must remain completely unchanged.
- **NFR-06 — Zero Missing-View Crash Guarantee on TV Browsers:** All TV browser screens (Network Browser and Local File Browser across Standalone, Tabbed, and Twin Window modes) must launch cleanly without missing-view runtime exceptions or broken layout references.

## Edge Cases & Error States
- **Initial Detection in Progress (Elevated Access):** Before the first status probe completes, the progress indicator is visible in the managers pane, and the Hero Status card displays neutral styling (never an error color) until resolved.
- **All Managers Not Installed:** Hero card shows the unavailable state; all three manager cards display their not-installed state and Download buttons cleanly without awkward empty gaps.
- **Multiple Managers Installed Simultaneously:** All three cards display their respective states, "Allow App Access" toggles, and Open/Action buttons without overflowing card widths or clipping vertically; scroll fallback activates cleanly if total height exceeds the viewport.
- **Porter Hold-Out / Waiting Notice Visible:** When Porter displays its additional waiting notice alongside the Allow App Access toggle and action buttons, the card expands cleanly and scrolling remains smooth with D-pad focus staying visible.
- **Long Translated Button Labels:** Download/Open/Enable buttons with longer localized text must remain inside card bounds and stay legible without truncating critical meaning or colliding with neighboring buttons.
- **720p TV / High Font Scale / High Display Scaling:** When viewport height is constrained, scrollable panes allow full D-pad access to every card, toggle, button, and the Setup Guide without clipping.
- **Colorblind Palette Enabled:** Focused highlights, leading-edge focus markers, status indicators, and checkmarks adapt to the active Colorblind Palette with high contrast.
- **TV Network Browser with Search Row or Selection Header Active:** Showing the search bar or entering multi-select mode on TV must not overlap the local network permission banner or file list.
- **TV Network Browser Permission Denied → Granted Recovery:** When a user denies local network permission, the recovery banner appears above the file list; after granting permission and returning to the browser, the banner hides cleanly and the share reloads.

## Out of Scope
- Mobile Elevated Access and Mobile Network Browser layout or styling changes.
- TV Elevated Access dialogs (authorization dialog, service starting dialog).
- Changes to elevated access detection logic, manager priority order, Porter/Shizuku/Shevery integration, or download workflows.
- Adding new elevated access managers or new functional settings.
- Changes to the native `rclone.aar` / SMB networking engine.

## Success Criteria
- [ ] On a 1080p Android TV display (and emulator), the redesigned two-column Elevated Access dashboard displays the Hero Status, Setup Guide (and Service Info when active) on the left and all 3 manager cards (Porter, Shizuku, Shevery) on the right at a glance without feeling oversized or cramped.
- [ ] The Recheck Status button is accessible directly from the top TV header bar without scrolling.
- [ ] Every focusable control on the TV Elevated Access screen and the TV Network Browser permission banner displays the standard TV yellow focus highlight (respecting Colorblind Palette focus fill and leading-edge focus marker) with high-contrast dark text and dark icons when focused.
- [ ] Every unfocused TV button and interactive control displays a visible frosted glass surface/outline with crisp bright white text and bright white icons (no black icons or low-contrast grey text on dark glass).
- [ ] Every toggleable/checked control (such as Allow App Access) clearly indicates its active/inactive state even when unfocused, respecting Colorblind Palette.
- [ ] D-pad navigation moves cleanly across header buttons, left-column controls, and all right-column manager cards/toggles/buttons with no dead ends, no focus traps, and no lost focus on refresh.
- [ ] Scroll fallback with fading vertical scrollbars works cleanly on smaller viewports (720p) or when all conditional elements (Service Info, Porter waiting notice, toggles, multiple buttons) are simultaneously visible.
- [ ] Opening an SMB (or any other network/cloud) share on Android TV succeeds without crashing across Standalone, Tabbed, and Twin Window modes, displaying the loading indicator during connection and properly supporting the local network permission banner below the top bar/search row.
- [ ] Mobile Elevated Access and Mobile Network Browser layouts and behaviors remain completely unchanged and functional.
