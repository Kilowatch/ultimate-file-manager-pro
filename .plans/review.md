# Code Review: Full Application Dependency Audit & Modernization

## Summary
Reviewed all 46 modified files and 1 new file (`Fix/dependency_upgrade_test_checklist.md`) across Gradle build configuration, Kotlin/Java source code, Room databases, AndroidX/Media3/Billing/AvifCoder/FtpServer call sites, Robolectric tests, and legal/policy resources against `.plans/spec.md`, `.plans/plan.md`, `.plans/clarifications.md`, and the `/securitycheck` checklist.

## Verdict
**PASS** — Zero Critical, Major, or Minor defects found. All 60+ security CVE remediations, backwards-compatibility invariants (`NFR-06`), clarified constraints (`A1`–`A6`), and translation cleanup rules are satisfied.

## Checklist Audit

### Correctness & Backwards Compatibility (`NFR-06`)
- **Room (`2.6.1 → 2.8.5`):** All 9 `RoomDatabase` builders migrated from deprecated `.fallbackToDestructiveMigration()` to `.fallbackToDestructiveMigration(dropAllTables = true)`. All `@Database(version = ...)`, `@Entity`, `@Fts4`, and `DownloadDatabase.MIGRATION_1_2` remain completely untouched — guaranteeing zero schema-hash or migration breakage for in-place app upgrades.
- **Play Billing (`8.3.0 → 9.2.1`):** `SupporterLoyaltyActivity.priceFor(sku)` prefers `oneTimePurchaseOfferDetailsList?.firstOrNull()?.formattedPrice` with a safe fallback to `oneTimePurchaseOfferDetails?.formattedPrice`.
- **AvifCoder (`2.2.1 → 3.0.2`):** All 4 call sites (`AvifDecoder.kt`, `ToolImageDecoder.kt`, `LocalThumbnailCacheManager.kt`, `NetworkThumbnailCacheManager.kt`) migrated cleanly from `HeifCoder` to `com.radzivon.bartoshyk.avif.coder.Coder` (same package, so existing R8 JNI keep rules remain valid).
- **Activity (`1.13.1`) & Kotlin (`2.5.0`):** `StorageBrowserActivity.onNewIntent(intent: Intent)` updated to non-null signature; `QueueManager.moveItem` converted to block body preserving identical early-return semantics.
- **FtpServer (`1.2.0 → 1.2.1`):** `StripFtpEncoder` transform and `FtpResponseEncoder.java` shadow retained with updated Javadoc documenting `FTPSERVER-499` vs Android ICU lone-surrogate replacement.
- **Ktor (`3.5.0 → 3.6.3`) & Netty (`4.2.22.Final`):** All 4 `ktor-server-*` artifacts upgraded to `3.6.3` and the 6 stale `io.netty:*:4.1.136.Final` pins removed to prevent a 4.1/4.2 classpath clash.
- **Held Dependencies:** `skydoves:balloon` (`1.7.6`) and `org.apache.poi` (`3.17`) intentionally held with explicit comments in `gradle/libs.versions.toml` and `app/build.gradle.kts`.

### Security Check (`/securitycheck`)
- **CVE Remediations Applied:** BouncyCastle `1.84 → 1.87` (~50+ CVEs), Apache MINA SSHD `2.17.1 → 2.21.0` (10+ CVEs), Ktor `3.5.0 → 3.6.3` (`KTOR-10091`, `KTOR-10240`), MSAL `8.2.3 → 8.7.1` (`CVE-2026-54399`).
- **No Secrets / Insecure Patterns:** No credentials, tokens, or secrets added. Flavour isolation (`googleImplementation` for Firebase/Billing/MSAL, `amazonImplementation` for Amazon Appstore SDK) preserved cleanly.
- **R8 Hygiene:** No blanket wildcard keep rules added; `app/proguard-rules.pro` left untouched pending `assembleMobileGoogleRelease` R8 verification (`T022`).

### Localization & Policy Compliance
- `app/src/main/res/values/strings_policy.xml` updated (`tc_opensource`, `pp_compliance_details`) and both modified keys deleted from all 18 non-English `values-*/strings_policy.xml` files (all 19 XML files verified well-formed).
- `LicensesActivity.kt`, `WEBSITE/UFMTerms.html`, `WEBSITE/UFMPrivacyPolicy.html`, `URL/UFMTerms.html`, `URL/UFMPrivacyPolicy.html` synchronized.
- Standalone `Fix/dependency_upgrade_test_checklist.md` created with Section 0 (In-Place Upgrade) + Sections 1–10.

## Findings
- **Critical:** 0
- **Major:** 0
- **Minor:** 0
- **Suggestions:** 0 (Note: `app/src/main/cpp/libnfs` is an unrelated dirty submodule and must be excluded from git staging in `T026`.)
