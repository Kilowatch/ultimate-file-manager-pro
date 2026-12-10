# Specification: Root Storage Reliability on Android 17+ & Rooted Emulator Test Environment

## Overview
Users on modern rooted Android devices (such as OnePlus 13R running Android 17) see Ultimate File Manager Pro report **"Rooted (su binary)"** in the About screen, yet opening **Root Storage** displays **"This folder is empty"** with no explanation or recovery path. This specification defines the requirements to make Root Storage detection, permission granting, directory browsing, file operations, and error reporting reliable across modern root managers (Magisk, KernelSU, APatch, and standard `su`) on Android 17 and earlier versions, along with a repeatable rooted Android emulator test environment located in `F:\Share\UFM\Emulator`.

## Platform & Flavour Scope
- **Platforms:** Mobile (full Root Storage browsing, file operations, Root Access Settings, and About Root Status) + Android TV (passive Root Status display in About only, preserving Mobile-only Root Storage `SEC-POLICY`)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes:** All Mobile modes (Standalone, Tabbed, Twin Window)

## User Stories
- As a **rooted Android power user** (e.g., on OnePlus 13R with Android 17 using Magisk, KernelSU, APatch, or standard `su`), I want Root Storage to reliably list `/` and protected system/data directories so that I can browse and manage system files without seeing a false "This folder is empty" state.
- As a **rooted user whose root manager has not yet granted superuser access to UFM** (or has hidden/denied it), I want UFM to clearly tell me why Root Storage cannot be read and offer a one-tap **Request Root / Retry** action so that I can grant access and immediately browse.
- As a **user checking the About screen**, I want **Root Status** to accurately distinguish between root being detected on the device vs. root access actually being granted and working for UFM, so I am not misled by a "Rooted" status when UFM lacks working root privileges.
- As a **developer / QA tester**, I want a working rooted Android emulator environment and repeatable setup script/guide inside `F:\Share\UFM\Emulator` (using the local Android Studio SDK) so that I can reliably test root-granted, root-denied, and Android 17+ Root Storage flows without needing a physical rooted device.

## Functional Requirements

### Root Detection & Status Reporting
- **FR-01 — Accurate Root Status States:** The About screen's Root Status indicator MUST distinguish between at least:
  1. **Not Rooted** — no root capability detected.
  2. **Root Detected (Access Not Granted / Restricted)** — a root binary or root environment is detected, but UFM has not been granted working superuser access (e.g., pending/denied in Magisk, KernelSU, or APatch, or blocked by namespace/denylist).
  3. **Rooted (Access Granted)** — UFM has verified working superuser execution.
- **FR-02 — Root Manager Compatibility:** Root detection, permission prompting, and privileged execution MUST work reliably across **Magisk** (including Zygisk/mount namespace modes), **KernelSU / KernelSU Next**, **APatch**, and **standard `su` / emulator root** on Android 17 and all supported older Android versions.
- **FR-03 — Passive Open & On-Demand Root Re-check:** Opening the About screen MUST remain strictly passive (checking only cached/active grant state without triggering a `su` prompt). On Mobile, tapping Root Status in About MUST allow the user to actively test/request root access, view concise technical diagnostics, copy diagnostics, and refresh the displayed status immediately. On Android TV, tapping Root Status opens the passive diagnostics dialog with Copy Diagnostics only.

### Root Storage Browsing & File Operations
- **FR-04 — Reliable Root Directory Listing:** Opening **Root Storage** (`/`) and navigating into protected directories (e.g., `/data`, `/data/data`, `/data/adb`, `/system`, `/vendor`, `/proc`, `/etc`, `/mnt`) MUST accurately list directories, regular files, and symbolic links (including proper names, sizes, timestamps, permissions/ownership indicators, and symlink targets) across all three browser modes (Standalone, Tabbed, and Twin Window).
- **FR-05 — Full Root File Operations:** All core file operations supported in Root Storage MUST execute reliably with elevated privileges when required:
  - Read / open / preview files
  - Copy and Move (within Root Storage, between Root Storage and normal local storage, and across panes in Twin Window)
  - Create new file / folder
  - Rename and Delete
  - View and modify file permissions (chmod) and properties where supported
- **FR-06 — Mount Namespace & Symbolic Link Consistency:** Root browsing and file operations MUST handle modern Android mount namespaces, SELinux contexts, special characters/spaces in filenames, and symlinks without silently truncating or dropping directory entries.
- **FR-07 — Consistent Behavior Across Mobile Browser Modes:** Root Storage browsing, error recovery, and file operations MUST behave identically across Standalone, Tabbed, and Twin Window modes on Mobile. Android TV MUST continue enforcing the Mobile-only Root Storage `SEC-POLICY`.

### Actionable Error & Permission UX
- **FR-08 — Never Show False "Empty Folder" on Root Failure:** When Root Storage fails to list a directory because root access is denied, not granted, timed out, or failed with a shell/permission error, UFM MUST NOT display the generic `"This folder is empty"` state.
- **FR-09 — Actionable Root Error / Grant State & Copy Diagnostics:** When root access is unavailable, disabled in Settings, or fails while opening or browsing Root Storage, UFM MUST display a clear, actionable state that:
  - Explains the reason (e.g., Root Access disabled in Settings, root permission not granted, denied by root manager, root command failed/timed out, or listing parse failure).
  - Provides a **Request Root / Retry** action button that triggers a superuser prompt and automatically enables the Root Access setting upon grant.
  - Shows a concise technical diagnostic summary with a **Copy Diagnostics** action.
  - Guides users of Magisk, KernelSU, and APatch (e.g., checking superuser grant or DenyList/umount settings if access was previously denied).
- **FR-10 — Android TV Focus & Button Readability Compliance:** The Android TV About screen's passive Root Status card and diagnostics dialog MUST adhere to the Android TV Focus & Button Readability Standard:
  - **Focused State:** Standard yellow focus background highlight (respecting the active Colorblind Palette focus fill and leading-edge focus marker when enabled) with high-contrast dark text and icons via D-pad.
  - **Selected / Checked State (Unfocused):** Any selectable/toggleable control visibly highlights its active state with an accent-tinted surface and 2dp bright accent border with crisp white text (respecting Colorblind Palette).
  - **Unfocused State:** All unfocused buttons and interactive controls remain clearly readable with a visible frosted glass surface/outline and bright primary (white) text and icons — never unreadable dark/grey text on dark glass.

### Rooted Emulator Test Environment
- **FR-11 — Local Rooted Emulator in `F:\Share\UFM\Emulator`:** A working rooted Android emulator AVD MUST be provisioned and stored/managed under `F:\Share\UFM\Emulator` using the installed Android Studio SDK, targeting the latest available Android API level in the SDK (Android 17 if available, otherwise the highest available API level).
- **FR-12 — Repeatable Setup & Launch Scripts/Guide:** `F:\Share\UFM\Emulator` MUST include repeatable scripts and documentation to:
  - Create/rebuild the rooted AVD using the local Android Studio SDK
  - Launch the emulator with working root (`su`) access
  - Verify root access and test both **root-granted** and **root-denied** scenarios with UFM installed
- **FR-13 — Repository Hygiene for Emulator Artifacts:** Large binary emulator artifacts (AVD disk images, snapshots, system images) stored in `F:\Share\UFM\Emulator` MUST be excluded from version control so they are never accidentally committed to the repository, while the repeatable setup scripts and guide may be tracked.

## Non-Functional Requirements
- **NFR-01 — Responsiveness & Non-Blocking UI:** Root detection, permission prompts, and directory listing MUST NOT block the UI thread; operations must have sensible timeouts so a hung or unresponsive `su` daemon does not freeze the app.
- **NFR-02 — Performance:** Listing standard root directories (e.g., `/` or `/system/bin` with hundreds of entries) MUST complete quickly without spawning excessive per-file privileged processes.
- **NFR-03 — Security & Least Privilege:** Elevated root commands MUST safely handle arbitrary filenames (preventing shell injection from special characters like quotes, `$`, backticks, or newlines) and MUST only invoke root privileges for paths/operations that require them.
- **NFR-04 — Diagnostics:** Failures in root detection or listing MUST record clear, non-sensitive diagnostic details (e.g., exit code / stderr summary) so future user reports from devices like OP13R on Android 17 can be diagnosed quickly.
- **NFR-05 — Localization Hygiene:** Any new or updated English user-facing strings MUST follow project string/translation rules (updating base English strings and removing stale translated entries for any modified existing keys).
- **NFR-06 — Play / Store Policy & Optimization Compatibility:** Changes MUST remain compatible with all store flavours (Google Play, Amazon, FOSS) and maintain release build optimization standards.

## Edge Cases & Error States
- **Root binary present, access not yet granted:** Device has `su` (or Magisk/KernelSU/APatch), so root is detected, but UFM has not yet been granted superuser permission (prompt pending or never asked).
- **Root access explicitly denied or hidden:** User denied the superuser prompt, or UFM is on Magisk DenyList / KernelSU umount list, causing `su` to fail or return empty output.
- **KernelSU / APatch without `/system/bin/su`:** Device is rooted via KernelSU or APatch where traditional `su` binary paths may not exist or behave differently until the app is explicitly authorized in the manager.
- **Different `ls` / `stat` / `toybox` output formats on Android 17+:** Android 17 or OEM (OxygenOS / OnePlus) `toybox`/`busybox` variations in column formatting, SELinux context columns, date formats, or symlink arrows (`->`) that could cause parsing to drop all entries and produce an empty list.
- **Permission denied on specific subdirectories:** Root is granted, `/` lists fine, but a specific virtual/kernel path (e.g., certain `/proc` or `/sys` entries) returns partial errors while still having valid entries — valid entries must still be displayed.
- **Empty legitimate directory vs. failed listing:** A genuinely empty directory inside Root Storage MUST still show `"This folder is empty"`, whereas a failed command or denied root access MUST show the actionable root error state.
- **Read-only filesystem writes:** Attempting to create, rename, edit, or delete on a read-only mount (e.g., `/system` on dynamic partitions) MUST display a clear read-only filesystem error rather than failing silently.
- **Filenames with spaces, quotes, unicode, or newlines:** Listing and operating on files with unusual characters MUST not break parsing or fail commands.
- **Root revoked mid-session:** If the user revokes UFM's root permission while browsing Root Storage, the next refresh/navigation MUST detect the loss of privilege and show the actionable root error/retry state.
- **Android 17 SDK image unavailability:** If the Android 17 emulator system image is not yet published in the Android Studio SDK Manager, the emulator setup MUST fall back cleanly to the highest available API level and document how to upgrade once Android 17 is available.

## Out of Scope
- Rooting a physical user device or bypassing bootloader/verified boot restrictions.
- Bypassing OEM read-only dynamic partition (`EROFS` / `super` partition) hardware/kernel immutability where remounting read-write is impossible at the OS level.
- Building a custom root manager app or replacing Magisk/KernelSU/APatch.
- Modifying non-root local storage (SAF / standard media storage) or network/cloud storage protocols beyond what is needed for copying/moving to/from Root Storage.

## Success Criteria
- [ ] On a rooted device/emulator (including Android 17 / latest available Android API), opening **Root Storage** lists `/` and protected directories (`/data`, `/system`, etc.) without falsely showing `"This folder is empty"`.
- [ ] All Root Storage file operations (browse, read/open, copy, move, create, rename, permanent delete bypassing Recycle Bin, properties/chmod) work reliably across Standalone, Tabbed, and Twin Window browser modes on Mobile, while Android TV preserves the Mobile-only Root Storage `SEC-POLICY`.
- [ ] About screen **Root Status** stays passive on open, accurately distinguishes between **Not Rooted**, **Root Detected (Not Granted)**, and **Rooted (Access Granted)** on Mobile (with tap-to-probe & Copy Diagnostics), and shows passive Root Status + Copy Diagnostics on Android TV.
- [ ] When root access is disabled, denied, revoked, or fails to list, Root Storage displays an actionable error state with a working **Request Root / Retry** control (auto-enabling Root Access on grant) and **Copy Diagnostics** instead of `"This folder is empty"`.
- [ ] Genuinely empty directories inside Root Storage still display `"This folder is empty"`.
- [ ] Android TV About Root Status card & diagnostics dialog pass Focused (yellow highlight + dark text/icons), Selected/Checked (accent surface + 2dp border + white text), and Unfocused (visible frosted glass + bright white text/icons) readability checks, including with Colorblind Palette enabled.
- [ ] All store flavours (Google Play, Amazon, FOSS) build cleanly with the changes.
- [ ] A working rooted Android emulator AVD is created and verified inside `F:\Share\UFM\Emulator` along with repeatable setup/launch scripts and documentation, and large emulator disk/image files are excluded from Git tracking.
