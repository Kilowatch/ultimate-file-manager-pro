# Specification: Download Manager & P2P Notice Dialog Scrollability and Action Accessibility

## Overview
A user on a Samsung Galaxy S24 Ultra reported being unable to complete the Download Manager & P2P Notice acknowledgement because the action button below the "I understand" checkbox is cut off and unreachable. This specification ensures the notice content scrolls properly on mobile screens of any effective height while keeping the acknowledgement and action buttons always visible and tappable.

## Platform & Flavour Scope
- **Platforms:** Mobile (primary fix); Android TV (no functional change required — existing layout already separates scrollable content from action buttons)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (modal dialog shown when accessing Download Manager & P2P features or reviewing terms)

## User Stories
- As a mobile user (including users with large font scaling, display zoom, landscape orientation, or split-screen mode), I want to read the full P2P notice, check the acknowledgement box, and tap **Agree & Continue** (or **Cancel**) without any control being cut off or unreachable.
- As a mobile user reviewing the P2P terms later from settings, I want the **Understood** button to remain visible and tappable regardless of screen height or text size.
- As a user on a standard-sized phone with default text scaling, I want the dialog to look clean and compact without unnecessary scrolling when all content fits on screen.

## Functional Requirements
- FR-01: On mobile, the P2P notice dialog must constrain its content height to fit comfortably within the available viewport, accounting for system bars and display cutouts.
- FR-02: The disclosure content (header details and/or the three P2P disclosure sections) must be vertically scrollable when it exceeds the available vertical space on the screen.
- FR-03: The primary and secondary action buttons (**Agree & Continue** and **Cancel** in acknowledgement mode; **Understood** in review-only mode) must always remain visible and tappable at the bottom of the dialog without needing to scroll past the disclosure text to reach them.
- FR-04: The "I understand" acknowledgement checkbox row must remain reachable and tappable in acknowledgement mode, whether placed inside the scrollable area (with clear scrollability cues) or pinned alongside the action buttons.
- FR-05: In acknowledgement mode, **Agree & Continue** must remain disabled until the user checks the acknowledgement checkbox, and immediately become enabled once checked.
- FR-06: In review-only mode (launched from Download Settings), the acknowledgement checkbox remains hidden and the **Understood** button dismisses the dialog reliably.
- FR-07: When the dialog content fits entirely within the available viewport height, no unnecessary empty space or forced scrolling should appear.

## Non-Functional Requirements
- NFR-01: **Accessibility & Font Scaling:** The dialog must remain fully usable at large and largest system font scales and increased display zoom settings (such as those commonly configured on Samsung Galaxy S24 Ultra devices).
- NFR-02: **Scroll Discoverability:** When disclosure content overflows the visible area, a vertical scrollbar or visual overflow cue should indicate that additional content can be scrolled.
- NFR-03: **Visual Consistency:** The dialog must preserve the existing visual styling, frosted glass aesthetic, spacing, and typography standards on mobile.
- NFR-04: **Touch Target Size:** All interactive controls (acknowledgement row, continue/understood button, cancel button) must remain easy to tap with adequate touch target area and unobstructed hit zones.
- NFR-05: **Localization Resilience:** The dialog must handle longer translated strings across supported languages without pushing action buttons off-screen.

## Edge Cases & Error States
- Large system font size or bold text enabled on high-DPI phones (e.g., Galaxy S24 Ultra).
- Increased display size / screen zoom reducing effective vertical viewport height.
- Landscape orientation on mobile phones where vertical height is severely limited.
- Multi-window / split-screen mode on phones and foldables.
- Long translated text in non-English locales causing the disclosure points and checkbox statement to wrap onto extra lines.
- Rapid orientation change or configuration change while the dialog is open (if applicable, dialog remains dismissible and interactive).

## Out of Scope
- Changing the wording or legal content of the P2P swarm, zero-seeding, or lawful-use disclosures.
- Modifying the P2P acknowledgement persistence logic or when the gate is triggered.
- Redesigning the Android TV version of the P2P notice dialog (already uses a horizontal layout with scrollable body and pinned buttons).
- Adding new settings or user preferences for the notice dialog.

## Success Criteria
- [ ] On a mobile phone with default font/display settings, the full P2P notice, checkbox, **Agree & Continue**, and **Cancel** buttons are visible and tappable with no clipping.
- [ ] On a mobile phone with large/largest font scaling or high display zoom (simulating the S24 Ultra report), the disclosure text scrolls smoothly and **Agree & Continue** / **Cancel** are always visible and tappable.
- [ ] In landscape orientation and split-screen mode on mobile, all controls remain reachable and the user can acknowledge the notice and proceed.
- [ ] Checking the "I understand" checkbox enables **Agree & Continue**, and tapping it completes acknowledgement and dismisses the dialog.
- [ ] In review-only mode, the **Understood** button is always visible and tappable regardless of font scale or orientation.
- [ ] Long localized strings do not push the action buttons off-screen.
