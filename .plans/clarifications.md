# Clarifications: Full Application Dependency Audit & Modernization

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Dependencies & Scope
**Q1.** How should we handle the verified-unused dependencies discovered in the audit (`androidx.leanback:leanback`, `ktor-server-content-negotiation`, `ktor-server-status-pages`, `sshd-scp`, and unused `libs.versions.toml` aliases)?
**A:** Keep all of them and upgrade to latest versions (`leanback` → `1.2.0`, `ktor-server-content-negotiation` & `ktor-server-status-pages` → `3.6.3`, `sshd-scp` → `2.21.0`; leave existing `libs.versions.toml` aliases intact). Note: the 6 manual `io.netty:*:4.1.136.Final` pins are still removed because Ktor `3.6.3` natively pulls in Netty `4.2.22.Final`.

**Q2.** How should we handle the two high-risk held dependencies (`skydoves:balloon` and `org.apache.poi`)?
**A:** Hold both `com.github.skydoves:balloon` at `1.7.6` (Compose-only 2.x rewrite) and `org.apache.poi:poi` / `poi-scratchpad` at `3.17` (Android OLE2/AWT compatibility) with explanatory comments.

### Build System & Toolchain
**Q3.** If AGP `9.5.3` rejects `android.builtInKotlin=false` / `android.newDsl=false` in `gradle.properties`, how should we proceed?
**A:** Migrate to AGP built-in Kotlin (remove `android.builtInKotlin` / `android.newDsl` flags and the `org.jetbrains.kotlin.android` plugin) if AGP `9.5.3` requires it.

### ProGuard / R8
**Q4.** Should we clean up the stale ProGuard rules for already-removed libraries in `app/proguard-rules.pro`?
**A:** Only touch `app/proguard-rules.pro` where required by the upgraded libraries (leave dead rules for previously removed libraries alone).

### Testing & Deliverables
**Q5.** Where would you like the manual regression test checklist delivered once implementation is done?
**A:** Also write a standalone `Fix/dependency_upgrade_test_checklist.md` during `/implement` for easy re-testing (in addition to `.plans/plan.md`).

### Backwards Compatibility (In-Place App Upgrades)
**Q6.** *(User requirement)* Must all changes preserve full backwards compatibility for existing users upgrading in-place from previous UFM releases?
**A:** Yes — **strict in-place upgrade compatibility is mandatory**:
- All 9 Room databases must keep their exact version numbers, table/column schemas, and identity hashes so upgrading users suffer zero data wipes or migration crashes (and `DownloadDatabase` `MIGRATION_1_2` remains intact).
- Existing WorkManager periodic jobs (`SyncWorker`, `AdvancedSyncWorker`, `AutoBackupWorker`, `RecycleBinCleanupWorker`, `ServerMonitorWorker`, `FavoriteBadgeWorker`) must retain their exact class & unique work names.
- Existing MSAL OneDrive sessions, OAuth tokens, EncryptedSharedPreferences / Vault keys, saved SSH/SFTP host & `.ppk`/PEM keys, self-signed TLS certs, Gson-serialized configs/backups, and Play Billing / Amazon IAP supporter states must continue working without forcing re-login or data reset.
- Add an explicit **In-Place Upgrade (`adb install -r`)** verification section to the manual test checklist.

## Spec / Plan Impact
- **A1 (Keep & upgrade all dependencies):** Updated `.plans/spec.md`, `.plans/plan.md`, and `implementation_plan.md` to keep and upgrade `androidx.leanback:leanback` (`1.0.0 → 1.2.0`), `io.ktor:ktor-server-content-negotiation` (`3.5.0 → 3.6.3`), `io.ktor:ktor-server-status-pages` (`3.5.0 → 3.6.3`), `org.apache.sshd:sshd-scp` (`2.17.1 → 2.21.0`), and preserve existing `libs.versions.toml` aliases.
- **A4 (Minimal ProGuard edits):** Updated `.plans/spec.md`, `.plans/plan.md`, and `implementation_plan.md` so `app/proguard-rules.pro` is only modified where strictly required by upgraded libraries (no dead-rule removals).
- **A5 (Standalone test checklist):** Added `Fix/dependency_upgrade_test_checklist.md` deliverable to `.plans/plan.md` and `implementation_plan.md` (Track F).
- **A6 (In-place upgrade backwards compatibility):** Added NFR-06 to `.plans/spec.md` and Section 0 (In-Place Upgrade Verification) to the test checklist in `.plans/plan.md` and `implementation_plan.md`.

## Confirmed — Ready for `/tasks`
All 5 clarification questions are answered and reflected in `.plans/spec.md` and `.plans/plan.md`. No open questions remain — ready to run `/tasks`.
