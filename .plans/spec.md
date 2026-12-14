# Specification: TV Connection Stability, Standby Reliability & Cold-Launch Fallback

## Overview
Users on recent builds (post-2.2.8) are experiencing frequent TV connection dropouts, inability to reach certain TVs (such as Sony Bravia 7) unless the TV app is kept open in the foreground, and getting stuck on a "Connection Failed" TV browser screen when reopening the mobile app. This specification defines the required fixes and UX improvements to restore reliable TV connectivity, handle aggressive TV OEM standby/battery policies, and ensure the mobile app never gets trapped on an unreachable TV screen on launch.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** All (Standalone, Tabbed, Twin Window)

## User Stories
- As a mobile user with "Resume Last Location" (or saved tabs) enabled, I want the app to fall back to the Main Menu with a clear message if my last-opened TV is unreachable on cold launch, so that I am never trapped on a failed TV screen even after force-closing the app.
- As a mobile user viewing an active TV share or the Paired TVs screen, I want the app to automatically rediscover and reconnect to my paired TVs when they wake up or change local IP address, so that connections do not stay permanently broken.
- As an Android TV user (especially on Sony Bravia and other TVs with aggressive standby/energy-saver policies), I want the TV background server to remain stable without dropping connections, and I want clear guidance/prompts to exempt the app from battery or energy-saver restrictions so transfers work reliably even when the TV is in standby or the app is in the background.
- As a mobile user when a TV connection fails during normal browsing, I want clear recovery options (such as Retry and Return to Main Menu) so I can recover without force-closing or clearing cache.

## Functional Requirements
- **FR-01 (Cold-Launch Unreachable TV Fallback):** When the mobile app launches and attempts to restore the last-opened location (or a saved tab/window) pointing to a TV share, if the TV is unreachable or offline, the app must gracefully fall back to the Main Menu (or prune/switch away from the unreachable TV tab) and display a non-blocking notification (toast or banner) explaining that the TV could not be reached.
- **FR-02 (Recoverable Error State During Browsing):** When a TV connection fails while the user is actively browsing a TV share (Standalone, Tabbed, or Twin Window), the "Connection Failed" state must provide clear, accessible actions to Retry the connection or Return to Main Menu / close the failed view, rather than leaving the user with a dead-end screen.
- **FR-03 (TV Background Server & Connection Stability):** Restore and harden TV server stability (addressing post-2.2.8 regressions) so that paired TVs do not drop active or idle connections unexpectedly, and foreground/background server lifecycle transitions on Android TV remain reliable.
- **FR-04 (Android TV Battery / Energy-Saver Exemption & Guidance):** On Android TV, detect when battery optimization or background/energy-saver restrictions may terminate or throttle the TV background server (e.g., on Sony Bravia Google TVs). Provide an in-app prompt and/or Settings guidance allowing the user to grant battery optimization exemption (where supported by the OS) and displaying clear OEM-specific instructions (e.g., disabling Energy Saver / restricting background app limits on Sony Bravia) when needed.
- **FR-05 (Mobile-Side TV Rediscovery & Auto-Reconnect):** Improve mobile-side TV discovery and reconnection so that when a paired TV wakes from standby, restarts its server, or receives a new local IP address on the same network, the mobile app automatically updates the connection state and reconnects without requiring the user to delete and re-pair the TV.
- **FR-06 (Paired TVs Status Accuracy):** On the Paired TVs management screen, ensure connection status indicators (connected vs. disconnected) and Connect/Disconnect actions accurately reflect live reachability and allow one-tap reconnection when a TV comes back online.
- **FR-07 (Android TV D-Pad Focus & Unfocused Readability):** Any new or updated Android TV UI (including the battery/energy-saver exemption prompt, guidance dialogs, and Settings entries) must comply with the Android TV Focus & Button Readability Standard:
  - **Focused State:** Every focusable item displays the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Any selectable, checkable, or toggleable control visibly highlights its active selection even when unfocused (accent-tinted surface + 2dp bright accent border with crisp white text, respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV button and interactive control remains clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons—never dark/greyish text on a near-transparent dark background.
- **FR-08 (Localization):** All new user-facing strings must be defined as translatable string resources in English (`strings.xml`), and any modified existing string keys must be cleaned up across non-English translation files per repository rules.

## Non-Functional Requirements
- **NFR-01 (Fast Cold-Launch Timeout):** Cold-launch reachability checks for a restored TV location must fail fast (within a short, bounded timeout) so the user is not stuck waiting on a blank or frozen screen before falling back to the Main Menu.
- **NFR-02 (Power & Network Efficiency):** TV rediscovery, keepalive, and reconnection checks must be lightweight and bounded so they do not cause excessive battery drain on mobile or trigger OS background abuse limits on TV.
- **NFR-03 (Security):** All TV pairing, rediscovery, and auto-reconnect flows must continue to enforce existing device pairing authentication and never expose TV files to unpaired devices or unencrypted/unauthenticated endpoints.

## Edge Cases & Error States
- **TV Powered Off / Unplugged:** TV is completely offline on cold launch -> mobile app falls back to Main Menu with a clear toast/banner; paired TV remains saved in Paired TVs as disconnected.
- **TV IP Address Changed (DHCP Lease Renewal):** TV restarts or wakes with a different local IP -> mobile rediscovers the paired TV via its device identity on the local network and reconnects seamlessly.
- **Different Wi-Fi Network / Mobile Data:** Mobile device is not on the same LAN as the TV -> cold launch falls back to Main Menu without hanging; Paired TVs shows disconnected state cleanly.
- **Aggressive OEM Standby (e.g., Sony Bravia):** TV OS kills background services or restricts network access in standby -> TV app surfaces clear exemption prompt/guidance when background server is enabled and detects missing exemptions; if the TV cannot be woken by software alone, the user is informed clearly.
- **Tabbed & Twin Window Modes:** If one pane/tab is a TV share and the other is local storage, only the unreachable TV pane/tab falls back or shows the recoverable error state; the local pane remains unaffected.

## Out of Scope
- Wake-on-LAN (WoL) magic-packet support for powering on TVs from deep hardware off/standby.
- Modifying Sony Bravia or third-party TV firmware/OS settings outside of standard Android intents and user-facing guidance.
- Adding new cloud or non-TV network protocols.

## Success Criteria
- [ ] Reopening the mobile app after force-closing while on a TV share whose TV is offline automatically falls back to the Main Menu with an informative message instead of trapping the user on "Connection Failed".
- [ ] During active browsing, a TV "Connection Failed" state offers working Retry and Return to Main Menu actions across Standalone, Tabbed, and Twin Window modes.
- [ ] Paired TVs maintain stable connections during idle periods and transfers without the post-2.2.8 dropout regression.
- [ ] When a paired TV wakes up or changes its local IP address, the mobile app rediscovers and reconnects to it without manual re-pairing.
- [ ] Android TV users with the background server enabled receive clear battery/energy-saver exemption prompts and OEM guidance (including Sony Bravia tips).
- [ ] All new/updated Android TV prompts and Settings controls pass D-pad Focused, Selected/Checked, and Unfocused readability checks (including Colorblind Palette support).
