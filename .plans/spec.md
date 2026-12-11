# Specification: Android TV UFM Built-in Elevated Access (Direct Local ADB Without PIN)

## Overview
On Android TV and Fire TV devices, Android does not provide the mobile "Wireless Debugging" 6-digit PIN pairing workflow. Currently, attempting to enable UFM Built-in Elevated Access on TV opens a Wireless Debugging PIN pairing screen, which prevents TV users from activating built-in elevated access.

This specification defines a direct, PIN-free local ADB activation flow for UFM Built-in Elevated Access on Android TV so it works like Porter and Shizuku on TV—connecting directly to local ADB debugging on port 5555 using the TV's native "Allow debugging?" authorization prompt, while leaving the mobile Wireless Debugging flow unchanged.

## Platform & Flavour Scope
- **Platforms:** Android TV (including Fire TV). Mobile remains unchanged.
- **Store Flavours:** All (Google Play, Amazon Appstore / Fire TV, FOSS / F-Droid).
- **Browser Modes (if applicable):** N/A (Elevated Access management screen and elevated storage backend used across all browser modes).

## User Stories
- As an Android TV or Fire TV user, I want to enable UFM Built-in Elevated Access directly without being asked for a Wireless Debugging 6-digit PIN or pairing port, so that I can activate elevated access on TV just like Porter or Shizuku.
- As an Android TV user with ADB / Network Debugging enabled, I want tapping Enable/Connect on UFM Built-in to trigger the TV's native "Allow debugging?" prompt and immediately activate elevated access once I approve it.
- As an Android TV user running an older Android TV or Fire TV version (below Android 11), I want UFM Built-in Elevated Access to be available on my TV since local ADB debugging does not require Android 11 Wireless Debugging.
- As an Android TV user, I want the UFM Built-in status labels, buttons, and guidance text on TV to accurately describe ADB / Network Debugging rather than mobile Wireless Debugging or PIN pairing.

## Functional Requirements
- **FR-01 (No Wireless PIN Pairing on TV):** On Android TV, activating UFM Built-in Elevated Access must never open a Wireless Debugging PIN pairing screen, request a 6-digit pairing code, ask for a pairing port, or request mobile notification permission for pairing-code entry.
- **FR-02 (Direct Local ADB Connection on Port 5555):** On Android TV, initiating UFM Built-in Elevated Access must connect directly to the device's local ADB debugging endpoint on port 5555 (localhost only), allowing the TV's native system "Allow USB/Network debugging?" RSA authorization dialog to appear when UFM is not yet trusted.
- **FR-03 (Immediate Activation & Persistent Session):** Once the local ADB connection on TV is authorized, UFM must immediately start its persistent elevated background service, mark UFM Built-in Elevated Access as active/connected, and close the transient ADB connection so elevated access remains active across app restarts until device reboot (matching Porter/Shizuku behavior).
- **FR-04 (Automatic Reconnect & Post-Reboot Recovery):** When UFM Built-in Elevated Access has been enabled on TV, returning to the app or re-enabling after a device reboot must automatically attempt to re-attach to an already-running elevated service first, and if not running, reconnect directly via local ADB on port 5555 without requiring any PIN pairing.
- **FR-05 (Support Below Android 11 on TV):** On Android TV, UFM Built-in Elevated Access must be visible and functional on all supported Android TV / Fire TV versions, including devices running below Android 11. On Mobile, availability remains unchanged (Android 11+ for Wireless Debugging).
- **FR-06 (TV-Specific Labels & Guidance):** On Android TV, all visible labels, status lines, badges, buttons, and error messages for UFM Built-in Elevated Access must use TV-accurate terminology (referencing local ADB / Network Debugging and Developer Options rather than "Wireless Debugging", "Pair Wireless Debugging", "Not Paired", or "Open Wireless Debugging"). Mobile wording remains unchanged.
- **FR-07 (Connecting & Cancellation Feedback):** While UFM is attempting to connect to local ADB on TV and waiting for the user to approve the system authorization prompt, the TV screen must clearly indicate that it is connecting / awaiting authorization and allow the user to cancel cleanly using the D-pad or Back button.
- **FR-08 (Developer Options Shortcut):** On Android TV, the UFM Built-in card must provide a clear action to open Developer Options so the user can easily enable USB / Network / ADB Debugging if it is currently turned off.
- **FR-09 (Enable, Disable & Reset Controls):** On Android TV, users must be able to toggle UFM Built-in Elevated Access off (disabling elevated access in UFM without losing trust or requiring re-authorization when re-enabled) and reset/disconnect the saved built-in state cleanly if needed.
- **FR-10 (Mobile Behavior Preserved):** On Mobile devices, the existing Wireless Debugging 6-digit PIN pairing flow, notification-based pairing, and labels must remain completely unchanged.
- **FR-11 (Coexistence with Third-Party Managers):** Porter, Shizuku, and Shevery must continue to work normally alongside UFM Built-in Elevated Access on Android TV without interference.

## Non-Functional Requirements
- **NFR-01 (Localhost-Only Security):** TV UFM Built-in Elevated Access must strictly restrict connections to the local device loopback interface and never attempt to connect to external/LAN IP addresses.
- **NFR-02 (Bounded Timeouts & Responsiveness):** Connection attempts on TV must use bounded timeouts and never block the UI thread; the screen must remain responsive to D-pad navigation and Back-button cancellation at all times.
- **NFR-03 (Android TV D-Pad Focus & Readability Standard):**
  - **Focused State:** Every focusable item on the Android TV Elevated Access screen and any confirmation/progress dialogs (cards, buttons, toggles, switches) must display the standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons when focused via D-pad.
  - **Selected / Checked State (Unfocused):** Every selectable, checkable, or toggleable TV control (such as the Allow App Access toggle) must visibly highlight its active selection even when unfocused using an accent-tinted surface and 2dp bright accent border with crisp white text (respecting Colorblind Palette).
  - **Unfocused State:** Every unfocused TV button and interactive control must remain clearly readable with a visible frosted glass surface/outline and bright primary white text and icons—never dark/black or low-contrast grey text on a near-transparent dark background.
- **NFR-04 (Focus Preservation):** State updates on TV (connecting, connected, failed, disabled) must preserve predictable D-pad focus without losing the focus cursor.

## Edge Cases & Error States
- **ADB / Network Debugging Disabled:** If USB / Network / ADB Debugging is turned off in TV Developer Options (or port 5555 is not listening), the connection attempt must fail promptly without hanging and display clear guidance instructing the user to enable ADB / Network Debugging in Developer Options and try again.
- **User Denies or Dismisses TV System Prompt:** If the user declines or dismisses the TV's native "Allow USB/Network debugging?" dialog, UFM must not mark itself as connected/active; it must cleanly return to a disconnected state with a clear message and allow retrying.
- **Timeout Waiting for Approval:** If the user does not respond to the system prompt before the timeout expires, the attempt must cancel cleanly and allow the user to retry.
- **User Cancels Mid-Connection:** Pressing Cancel or the TV remote Back button during a connection attempt must abort the attempt cleanly and restore interactive controls.
- **Device Reboot:** After a TV reboot, the elevated background service is no longer running; UFM must accurately reflect the stopped/disconnected state and reconnect smoothly via local ADB on port 5555 once ADB debugging is active, without asking for a PIN.
- **Older Android TV / Fire TV (Below Android 11):** UFM Built-in Elevated Access appears on the TV Elevated Access screen and connects directly via port 5555 without crashing or referencing Android 11-only Wireless Debugging APIs.
- **Repeated Button Presses:** Rapidly pressing Connect/Enable multiple times on the TV remote must not launch overlapping connection attempts.

## Out of Scope
- Changing or redesigning the Mobile Wireless Debugging (6-digit PIN) pairing flow.
- Adding a PC-connected `adb shell` command guide or automatic root (`su`) bootstrap workflow for TV.
- Changing the remote ADB Terminal pairing flow used to connect to *other* devices over the network.

## Success Criteria
- [ ] On Android TV (including Android 11+ and pre-Android 11 / Fire TV devices), activating UFM Built-in Elevated Access never opens a Wireless Debugging PIN pairing screen or asks for a 6-digit PIN.
- [ ] On Android TV with ADB / Network Debugging enabled, activating UFM Built-in Elevated Access connects directly on port 5555, triggers the TV's native "Allow debugging?" prompt if not yet trusted, and transitions to Connected once approved.
- [ ] Once connected on Android TV, elevated file operations work across app restarts until reboot without re-prompting, and reconnecting after a reboot works directly without PIN pairing.
- [ ] When ADB / Network Debugging is off or the user denies the TV authorization prompt, UFM displays a clear, TV-accurate message and remains in a clean retryable state.
- [ ] All UFM Built-in labels, status text, and buttons on Android TV use TV-accurate ADB / Developer Options wording (no "Wireless Debugging" or "Pair" PIN references), while Mobile retains its existing Wireless Debugging flow and copy unchanged.
- [ ] All Android TV UI elements on the Elevated Access screen and dialogs pass D-pad focus, selected/checked, and unfocused readability standards (yellow focus highlight with dark text/icons, visible unfocused selected/checked accent state, bright white text on frosted glass when unfocused, respecting Colorblind Palette).
- [ ] Behaviour is consistent across all store flavours (Google Play, Amazon / Fire TV, FOSS / F-Droid).
