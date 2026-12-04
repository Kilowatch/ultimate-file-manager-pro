# Specification: Restore Root Storage Access & Error Reporting Hotfix

## Overview
Since v2.2.7, rooted users who have granted superuser access to Ultimate File Manager Pro experience a regression where opening **Root Storage** (`/`) displays *"This folder is empty"* instead of listing the root filesystem. This hotfix restores reliable Root Storage directory listing, navigation, and file operations across rooted environments, and replaces misleading empty-folder states with a clear, actionable error and retry state whenever root enumeration fails.

## Platform & Flavour Scope
- **Platforms:** Mobile only (matching existing `RootPreferenceManager` SEC-POLICY; Android TV remains intentionally excluded from Root Access)
- **Store Flavours:** All (Google, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** Standalone, Tabbed, Twin Window

## User Stories
- As a user on any rooted Android device, I want UFM to reliably detect that my device is rooted and grant access to **Root Storage** (`/`) just as it did prior to v2.2.7 so that no rooted device is mistakenly treated as unrooted or locked out.
- As a rooted power user, I want opening **Root Storage** (`/`) to immediately display all root directories, files, and symlinks so that I can browse and manage system and protected folders as expected.
- As a rooted power user, I want to navigate into root-protected subdirectories (such as `/data`, `/data/data`, `/system`, `/vendor`) and perform standard file operations (open/view, copy, move, rename, delete, properties) reliably without silent failures.
- As a user encountering a root permission denial, timeout, or enumeration failure, I want to see a clear error message with a **Retry** action rather than a misleading *"This folder is empty"* screen so that I know root access failed and can recover immediately.

## Functional Requirements
- **FR-01 (Universal Passive Root Detection & Access Parity):** UFM's passive root-detection check remains the strict gate for showing/enabling the Root Access toggle in Settings (zero `su` calls at startup), and must be expanded (additional known binaries, root manager packages with Android 11+ package visibility `<queries>`, and filesystem/kernel markers) to reliably identify any rooted Android device (including Magisk, KernelSU, KernelSU Next, APatch, SuperSU, and generic or custom-path `su` setups) without false negatives, ensuring **Root Storage** is detectable, accessible, and functional just as it was before the v2.2.7 regression.
- **FR-02 (Root Directory Enumeration):** When root access is granted and the user opens **Root Storage** (`/`), the browser must accurately list all entries in `/` (directories, files, and symlinks), respecting the active *Show hidden files* preference and sort/filter settings.
- **FR-03 (Subdirectory Navigation & Symlinks):** Navigating from `/` into root-protected directories (e.g., `/data`, `/data/data`, `/system`, `/vendor`, `/proc`) and following symlinks at `/` (e.g., `/sdcard`, `/bin`, `/etc`) must list their contents accurately without falling back to an empty list when root access is available.
- **FR-04 (Root Environment Compatibility):** Root detection, directory listing, metadata reading (name, size, timestamp, permissions, symlink target, directory status), and file operations must work consistently across all common Android root providers (Magisk, KernelSU, KernelSU Next, APatch, SuperSU, and generic `su`) and standard device shell toolsets (Toybox, BusyBox, and stock Android shells), regardless of locale, SELinux context output, or whitespace/special characters in file names.
- **FR-05 (Root File Operations Parity):** Standard file operations performed inside Root Storage (view/open, copy, move, rename, delete, create file/folder, view properties) must continue to function reliably with root privileges when navigating from Root Storage.
- **FR-06 (Distinguish Empty Folder vs. Root Failure):** The browser must distinguish between a genuinely empty directory and a failed root listing (e.g., permission denied, shell error, output parse failure, or command timeout). A genuinely empty directory may show *"This folder is empty"*; a failed root enumeration must never show *"This folder is empty"*.
- **FR-07 (Actionable Error & Retry State):** When root enumeration fails inside Root Storage or any root-protected directory, the browser must display a clear, localized error state explaining that root access or directory listing failed, accompanied by a **Retry** action that re-checks root availability and reloads the current directory.
- **FR-08 (Container Parity):** Root Storage detection, listing, navigation, file operations, and error/retry states must behave identically across Standalone, Tabbed, and Twin Window browser modes on Mobile.

## Non-Functional Requirements
- **NFR-01 (Responsiveness & ANR Safety):** All root checks, directory listings, and retry attempts must execute off the main thread with bounded timeouts so the UI remains responsive and never triggers an ANR.
- **NFR-02 (Startup & Non-Rooted Impact):** Non-rooted devices and users who do not open Root Storage must not experience extra superuser prompts, startup delays, or regressions in normal Local, SD/USB/SAF, Network, or Cloud browsing.
- **NFR-03 (Localization):** Any newly introduced user-facing error or retry strings must be localized via standard string resources and synchronized across supported locales without breaking existing translations.
- **NFR-04 (Security & Command Safety):** File paths containing spaces, quotes, newlines, or shell metacharacters inside Root Storage must be handled safely without command injection or broken listing output.

## Edge Cases & Error States
- **Diverse root implementations & detection:** Devices using Magisk (including DenyList/Zygisk configurations where UFM is granted root), KernelSU / KernelSU Next (mountless / app-profile root where `su` may only be visible or executable once granted), APatch, SuperSU, or non-standard `su` locations must still be reliably detected as rooted and able to access Root Storage.
- **Root granted before launch vs. granted on demand:** Opening Root Storage when root was previously granted (no prompt shown) or granted interactively on first access must both immediately populate `/`.
- **Root revoked mid-session:** If the user revokes UFM's superuser grant in Magisk/KernelSU/APatch while browsing Root Storage and navigates or refreshes, the browser must display the root error/retry state instead of *"This folder is empty"*.
- **Root daemon timeout or busy shell:** If the `su` process hangs or times out during enumeration, the operation must abort cleanly within a bounded time and display the error/retry state without freezing the UI.
- **Special characters & symlinks:** Entries at `/` or in subdirectories with spaces, unicode characters, broken symlinks, or special device/socket/FIFO nodes must not abort listing of the remaining entries in the directory.
- **Read-only system partitions:** Navigating read-only partitions (e.g., `/system`, `/vendor`) must still list contents normally, and write operations on read-only partitions must surface a clear failure message rather than failing silently.
- **Empty root subdirectory:** Navigating into a genuinely empty directory inside Root Storage (e.g., an empty folder under `/data/local/tmp/`) must still show *"This folder is empty"* (not an error).
- **Twin Window & Tabbed switching:** Switching tabs or refreshing either pane in Twin Window while viewing Root Storage must preserve root listing state independently per tab/pane.

## Out of Scope
- Enabling Root Access or Root Storage on Android TV (remains Mobile-only per `RootPreferenceManager` SEC-POLICY).
- Adding new root-only features (such as a partition remount manager, SELinux policy editor, or custom root shell terminal).
- Modifying non-root elevated access backends (Shizuku, Porter, Shevery) or Android/data SAF workflows unless directly impacted by Root Storage.
- Adding new Main Menu tiles or changing Root Storage tile visibility rules on non-rooted devices.
- Version bumping for release (handled separately during `/release`).

## Success Criteria
- [ ] Any rooted device (Magisk, KernelSU / KernelSU Next, APatch, SuperSU, and generic/custom-path `su`) is reliably detected as rooted and can access **Root Storage** (`/`) just as it could prior to v2.2.7, without false negatives or unwanted prompts on non-rooted devices.
- [ ] Opening **Root Storage** (`/`) on a rooted device with root access granted displays all root filesystem entries instead of *"This folder is empty"* across Standalone, Tabbed, and Twin Window modes.
- [ ] Navigating into root-protected subdirectories (e.g., `/data`, `/data/data`, `/system`) and symlinks at `/` lists their contents accurately across Magisk, KernelSU/KernelSU Next, APatch, and generic `su` environments (Toybox and BusyBox).
- [ ] Standard file operations (open/view, copy, move, rename, delete, properties) continue to work reliably inside Root Storage.
- [ ] When root enumeration fails (revoked grant, denied permission, or shell timeout), the browser displays a clear error state with a working **Retry** action rather than *"This folder is empty"*.
- [ ] A genuinely empty directory inside Root Storage still displays *"This folder is empty"*.
- [ ] All root operations run off the main thread with bounded timeouts and no ANRs; non-rooted browsing experiences zero regressions or unwanted root prompts.
- [ ] Automated tests verify root shell fallback behavior, root listing parsing/edge cases (Toybox 8-column & BusyBox 9-column, symlinks, special characters), and distinction between empty directories and enumeration failures.
