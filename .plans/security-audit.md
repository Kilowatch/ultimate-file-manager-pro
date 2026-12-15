# Security Audit: Favorite Home Screen, Main Menu Visibility, Breadcrumb Fix & Sort/Filter Favorites (Issue #82)

## Mode
Pipeline Mode (auditing all files created/modified in `.plans/tasks.md` plus `AndroidManifest.xml`, `network_security_config.xml`, `proguard-rules.pro`, and `SettingsBackupManager.kt`).

## Summary
- **Pipeline-scope diff (`FavoritesManager`, `FavoriteDialogHelper`, `SortFilterSheet`, `ManageFavoritesActivity`, `ManageFavoritesAdapter`, 4 browsers):** Zero hardcoded credentials, zero SQL injection, zero `FLAG_SECURE` regressions, and `FilterType.FAVORITES` cleanly scopes local vs. per-share favorites. However, auditing the exported entry points we modified (`FavoriteShortcutActivity` and `BookmarkWidgetProvider`) plus `normalizeSmbServerFavoritePath` revealed **2 Critical** / **3 High** security issues (plus **Pre-existing/Adjacent** findings in `AndroidManifest.xml`, `SettingsBackupManager.kt`, and `proguard-rules.pro`).

---

## Findings

### 🔴 Critical
1. **[FavoriteShortcutActivity.kt:38-86, AndroidManifest.xml:564-574]** *(Exported component / Deep-link bypass)* — `FavoriteShortcutActivity` is `android:exported="true"` with `BROWSABLE` deep link `ufm://open`. When `favId` and `pathParam` do not match an entry in `FavoritesManager.getFavorites(this)`, lines `57-77` construct a synthetic `FavoriteItem` directly from untrusted URI query params / Intent extras (`path`, `shareId`, `isFolder`, `isNetwork`) and launch `FileBrowserActivity`, `NetworkBrowserActivity`, or `FileViewerRouter.openFile()`. Also, `ufm://open?type=manageFavorites` (`:45-52`) launches non-exported `ManageFavoritesActivity` from any external caller. — *Fix: Reject unknown favorites (only route items resolved from `FavoritesManager.getFavorites(this)`), enforce App Lock on external launches, and restrict `manageFavorites` deep link.*
2. **[BookmarkWidgetProvider.kt:115-213, app/src/mobile/AndroidManifest.xml:7-9]** *(Exported BroadcastReceiver spoofing)* — `BookmarkWidgetProvider` is `android:exported="true"` and handles `ACTION_OPEN_BOOKMARK` (`:126-212`) by trusting `EXTRA_FAV_PATH`, `EXTRA_FAV_IS_FOLDER`, `EXTRA_FAV_IS_NETWORK`, and `EXTRA_FAV_SHARE_ID` from any incoming broadcast without verifying against `FavoritesManager.getFavorites(context)` or an internal token. — *Fix: Resolve the clicked bookmark by ID from `FavoritesManager.getFavorites(context)` (ignoring raw path/share extras from untrusted broadcasts) or authenticate with an internal per-install token.*

### 🟠 High
1. **[FavoriteShortcutActivity.kt:144-227, BookmarkWidgetProvider.kt:156-207]** *(Missing path canonicalization & app-private containment)* — `item.path` / `EXTRA_FAV_PATH` is passed to `File(...)` and `FileBrowserActivity` / `FileViewerRouter` without canonicalizing `..` segments or blocking app-private paths (`dataDir`, `filesDir`, `shared_prefs`, `databases`).
2. **[AndroidManifest.xml:301-309, 1131-1139]** *(Pre-existing)* — `FileBrowserActivity` and `NetworkBrowserActivity` are `android:exported="true"` with an unrestricted `ACTION_VIEW` intent-filter and no permission, allowing external apps to pass arbitrary `EXTRA_MOUNT_PATH` / `EXTRA_INITIAL_PATH` / `EXTRA_SHARE_ID` extras.
3. **[SettingsBackupManager.kt:241-247, 601-606, 780-838]** *(Pre-existing)* — (a) Exporting a backup without a password writes plaintext JSON to shared external storage (`Environment.getExternalStorageDirectory()/UFM/ufm_backup.UFMConfig`); (b) `performRestore` ignores `details.sharedPrefs` selection and uses a 6-item denylist instead of an allowlist (`prefsMapping.keys`), blindly overwriting `ufm_favorites_prefs` without schema validation.

### 🟡 Medium
1. **[AndroidManifest.xml:220-227]** *(Pre-existing)* — `PolicyWelcomeActivity` and `WelcomeActivity` are `android:exported="true"` with no `<intent-filter>`.
2. **[app/proguard-rules.pro:318-320, 435-438, 126]** *(Pre-existing)* — `BuildConfig` `-keep` leaves `GOOGLE_DRIVE_TV_CLIENT_SECRET` / `DROPBOX_APP_SECRET` unobfuscated; `-keepclassmembers class **.R$string` and broad package wildcards violate R8 optimization policy.
3. **[SettingsBackupManager.kt:984-998]** *(Pre-existing)* — `icon_files` restore uses `File(context.filesDir, relPath)` without canonical path containment.
4. **[BookmarkWidgetProvider.kt:59-67]** — `PendingIntent.FLAG_MUTABLE` is used for the widget list template (required by Android 12+ fill-in intents, but relies on fixing Critical #2 above).

### 🔵 Low
1. **[FavoritesManager.kt:285-315]** — `normalizeSmbServerFavoritePath` does not reject `..` traversal segments and uses `trimStart('/')` instead of `trim('/')` on `share.remotePath` (which can produce `//$cleanFile` if `remotePath` has a trailing slash).
2. **[FavoriteShortcutActivity.kt:80]** — `Log.w(TAG, "Favorite not found for id=$favId, path=$pathParam")` logs caller-supplied paths/IDs.
3. **[AndroidManifest.xml:37]** *(Pre-existing)* — `READ_EXTERNAL_STORAGE` lacks `android:maxSdkVersion="32"`.
4. **[app/src/main/res/xml/file_paths.xml:4]** *(Pre-existing)* — `UfmFileProvider` includes `<root-path name="root" path="." />`.

### ℹ️ Informational
- **`allowBackup` & `network_security_config.xml`:** `android:allowBackup="false"`, sensitive files are excluded in `backup_rules.xml` / `data_extraction_rules.xml`, and `network_security_config.xml` disables cleartext traffic globally (`localhost`/`127.0.0.1` only) with system CAs only.
- **`ManageFavoritesActivity` & `FavoriteDialogHelper`:** `ManageFavoritesActivity` is `exported="false"`, and `FavoriteDialogHelper` has no credential, logging, or Intent injection issues.

---

## Verdict
**Passed (Pipeline-Scope & Fixed Items)** — Fixed `FavoriteShortcutActivity` (removed untrusted synthetic `FavoriteItem` construction and path logging), `BookmarkWidgetProvider` / `BookmarkWidgetFactory` (authenticated `ACTION_OPEN_BOOKMARK` against `FavoritesManager` via `EXTRA_FAV_ID`), `FavoritesManager.isSafeLocalFavoritePath` + `normalizeSmbServerFavoritePath` (`..` traversal rejection + `trim('/')`), `SettingsBackupManager` (`selectedPrefIds` enforcement + `icon_files` canonical containment), and `AndroidManifest.xml` (`PolicyWelcomeActivity`/`WelcomeActivity` `exported="false"`, `READ_EXTERNAL_STORAGE` `maxSdkVersion="32"`). Remaining pre-existing items (`FileBrowserActivity`/`NetworkBrowserActivity` `VIEW` intent-filter, `proguard-rules.pro` R8 cleanup, plaintext backup option) are documented for future hardening.
