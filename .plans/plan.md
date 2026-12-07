# Implementation Plan: Polish Language Localization

## Goals
Add Polish (`pl` — *Polski*) as a first-class, fully localized language across Ultimate File Manager Pro — covering Android Mobile & Android TV (Google Play, Amazon, and FOSS flavours; Standalone, Tabbed, and Twin Window browser modes), the built-in Web Share / Remote Manager web interface, and the Windows & Linux desktop companion apps — with 100% of translatable strings authored directly in natural, formal/standard Polish (without using `translate_strings.py` to auto-translate), matching all Success Criteria in `.plans/spec.md` and all confirmed decisions in `.plans/clarifications.md`.

## Architecture Overview
The codebase already uses clean, locale-driven resolution across all four surfaces:

1. **Android Locale & Resource Resolution:**
   - `LocaleHelper.applyTo()` uses `Locale.forLanguageTag(lang)`, so adding `LOCALE_PL = "pl"` resolves automatically to `res/values-pl/` with zero special-casing.
   - `SettingsBackupManager` backs up and restores `ufm_prefs` (which holds `app_locale`) generically, so Polish persistence across backup/restore works automatically.
   - `FFmpegMediaHelper` (L85) and `UFMPlayerActivity` (L3185, L3225) already map `"pl"` / `"pol"` → `"Polish"`.
   - `LanguageActivity` (Settings) and `LanguageWelcomeActivity` (Onboarding) load flag SVGs via Coil 3 from `file:///android_asset/remote/flags/<flag>.svg` and build Mobile and TV layouts dynamically from their language lists — so appending Polish automatically inherits all existing Android TV Focused (yellow highlight + dark text, `ColorblindPalette`-aware), Selected/Checked (unfocused accent border/highlight + white text), and Unfocused (frosted glass + bright white text) visual states.
   - `app/build.gradle.kts` (`resourceConfigurations`) explicitly whitelists packaged locales, so `"pl"` must be added there so release builds for Google, Amazon, and FOSS flavours retain `values-pl/`.

2. **Built-in Web Share & Remote Manager UI:**
   - Both `WebShareServer.kt` and `FileServer.kt` already resolve `Locale.forLanguageTag(langCode)` dynamically, serve `/api/flags/{code}.svg` for any `[a-z]{2,5}` asset in `assets/remote/flags/`, and substitute `web_portal_html_*` / `{{remote_*}}` strings from Android `values-<lang>/strings.xml`.
   - Therefore, adding `pl.svg` + registering `"pl"` in `WebShareServer.kt` and `assets/remote/index.html` immediately localizes both Web Share and Remote Manager once `values-pl/strings.xml` is complete.

3. **Desktop Companion Apps (`UFM-Windows` & `UFM-Linux`):**
   - Both apps share an identical `src/hooks/translations.ts` (48 keys per language, `flagsBase64` 40×27 PNG data URIs, `languagesList`, and `translations`).
   - `App.tsx` and `useUfmApi.ts` render the language picker and resolve translations dynamically from `translations.ts`, so no other `.ts`/`.tsx` files require edits.

4. **Direct Translation & Validation Strategy (No `translate_strings.py` Auto-Translation):**
   - `app/src/main/res/values/strings.xml` contains **6,148 `<string>` entries** (plus **125 `<string>` + 48 `<string-array>` / 396 `<item>` entries** in `strings_policy.xml`, **12 `<string>` entries** in `app/src/foss/res/values/strings.xml`, and **48 keys** in desktop `translations.ts`).
   - To guarantee 100% direct, idiomatic, formal/standard Polish translations without dropping keys or corrupting placeholders:
     - Partition `values/strings.xml` into ~12–15 ordered chunks (~400–500 strings each), translate each chunk directly into formal/standard UI Polish (preserving all XML attributes like `formatted="false"`, CDATA blocks, HTML tags, positional/simple format specifiers, and escape sequences), and assemble `values-pl/strings.xml`.
     - Directly translate `values-pl/strings_policy.xml` (125 strings + 48 string-arrays), `app/src/foss/res/values-pl/strings.xml` (12 strings), desktop `translations.ts` (48 keys), and `language_polish` across English and all 17 existing non-English `values-*/strings.xml` folders.
     - Run a dedicated read-only Python validation script (in scratch/temp, not committed) that parses every XML file with `xml.etree.ElementTree`, checks 100% key parity against English, verifies exact format-specifier multiset parity (`%s`, `%d`, `%1$s`, etc.), checks unescaped apostrophe/quote/ampersand hygiene, and checks UTF-8 encoding.

---

## Files to Create

### `app/src/main/assets/remote/flags/pl.svg` — Bundled Polish Flag SVG
- **What:** Clean vector SVG of the official Polish flag (white `#FFFFFF` top half, crimson `#DC143C` bottom half).
- **Key details:** Single-line minimal SVG with `xmlns="http://www.w3.org/2000/svg"` and `viewBox="0 0 8 5"` (official 8:5 ratio, matching the minimal SVG convention of `ua.svg`), used offline by Coil 3 in `LanguageWelcomeActivity` & `LanguageActivity` and served via `/api/flags/pl.svg` by `WebShareServer` & `FileServer`.

### `app/src/main/res/values-pl/strings.xml` — Main Polish String Resources
- **What:** Complete direct Polish translation of all **6,149** `<string>` entries (6,148 existing + new `language_polish`) from `app/src/main/res/values/strings.xml`.
- **Key details:**
  - Formal/standard Polish UI terminology (e.g., *Kopiuj*, *Przenieś*, *Usuń*, *Ustawienia*, *Anuluj*, *Zapisz*).
  - Keep app name ("Ultimate File Manager" / "UFM") and technical protocol/format acronyms (SMB, SFTP, WebDAV, FTP, RClone, APK, PDF, etc.) in English; translate UI feature names (*Podwójne okno*, *Sejf*, *Udostępnianie w sieci*, *Zdalny menedżer*, etc.) naturally.
  - Preserve `formatted="false"` on `authorized_keys_bad_format`, `<![CDATA[...]]>` on `ufm_first_tv_setup_guide`, raw `<b>`/`<br>` tags, `&lt;font ...&gt;` markup in `tv_pairing_step2`/`tv_pairing_step3`, all 792 positional and 72 simple format specifiers, and all `\'`, `\"`, `\n`, `&amp;` escapes.
  - Includes all `web_portal_html_*` (13 keys) and `remote_*` (233 keys) strings consumed by Web Share and Remote Manager.

### `app/src/main/res/values-pl/strings_policy.xml` — Polish Privacy Policy & Legal Notices
- **What:** Complete direct Polish translation of all **125** `<string>` entries and **48** `<string-array>` entries (**396** `<item>` entries) from `app/src/main/res/values/strings_policy.xml`.
- **Key details:** Preserve the `<b>` tag in `pp_s13b_location_body` and all escapes (`\'`, `\"`, `\n`, `&amp;`).

### `app/src/foss/res/values-pl/strings.xml` — FOSS Flavour Polish String Overrides
- **What:** Complete direct Polish translation of all **12** `<string>` entries from `app/src/foss/res/values/strings.xml` (`about_foss_gpl_notice`, `about_source_code`, `about_report_bug`, `foss_donation_*`, `online_storages_subtitle_foss`, `rate_us_*_foss`, `about_rate_subtitle`).
- **Key details:** Preserve `%s`, `%1$d`, and `\n\n` formatting; keep GPL-3.0, GitHub, F-Droid, WebDAV, AWS, and UFM names intact.

---

## Files to Modify

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocaleHelper.kt` — Register Polish Locale Constant
- **What:** Add `const val LOCALE_PL = "pl"` after `LOCALE_SV = "sv"` (line 31).
- **Key details:** No changes needed in `applyTo()` — `Locale.forLanguageTag("pl")` resolves `values-pl` automatically.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LanguageActivity.kt` — Add Polish to Language Settings
- **What:** Append `LanguageItem(LocaleHelper.LOCALE_PL, R.string.language_polish, "Polski", "pl.svg")` to `supportedLanguages` after `LOCALE_UK` (line 114).
- **Key details:** Automatically populates both Mobile glass-card rows (`buildMobileLayout`) and Android TV focusable cards (`buildTvLayout`, `updateSelection`, `setupTvCardFocus`) with compliant Focused/Selected/Unfocused TV states.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/LanguageWelcomeActivity.kt` — Add Polish to Onboarding
- **What:** Append `LanguageItem(LocaleHelper.LOCALE_PL, "Polish", "Polski", "pl.svg")` to `languages` after `LOCALE_UK` (line 61).
- **Key details:** Automatically enables first-launch Polish device-locale detection in `detectDeviceLanguage()` (lines 136–152) and renders in both Mobile `BottomSheetDialog` and TV `DialogLanguageAdapter` with compliant TV Focused/Selected/Unfocused states.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` — Update Settings Language Summary
- **What:** Add `LocaleHelper.LOCALE_PL -> getString(R.string.language_polish)` to the `txtLanguageSubtitle` `when` expression after `LocaleHelper.LOCALE_SV` (line 1184).
- **Key details:** Ensures the Settings screen's Language card displays the localized Polish name when Polish is active.

### `app/build.gradle.kts` — Retain Polish in Packaged Resources
- **What:** Add `"pl"` to `resourceConfigurations` on line 135:
  `resourceConfigurations += setOf("en", "ar", "de", "es", "fr", "hi", "id", "in", "it", "ja", "ko", "nl", "pl", "pt", "ru", "sv", "tr", "uk", "zh")`.
- **Key details:** Applies across all flavours (`google`, `amazon`, `foss`) and form factors (`mobile`, `tv`).

### `app/src/main/res/values/strings.xml` — Add English `language_polish` String
- **What:** Add `<string name="language_polish">Polish (Polski)</string>` immediately after `language_swedish` (line 20).
- **Key details:** Additive English string only (no existing English strings modified).

### `app/src/main/res/values-{ar,de,es,fr,hi,id,in,it,ja,ko,nl,pt,ru,sv,tr,uk,zh}/strings.xml` (17 files) — Localize `language_polish`
- **What:** Insert `<string name="language_polish">` immediately after `language_swedish` (line 58, before `select_language` at line 59) in all 17 existing non-English `strings.xml` files using their existing 3-line format:
  - `ar`: `البولندية (Polski)`
  - `de`: `Polnisch (Polski)`
  - `es`: `Polaco (Polski)`
  - `fr`: `Polonais (Polski)`
  - `hi`: `पोलिश (Polski)`
  - `id` & `in`: `Polandia (Polski)`
  - `it`: `Polacco (Polski)`
  - `ja`: `ポーランド語 (Polski)`
  - `ko`: `폴란드어 (Polski)`
  - `nl`: `Pools (Polski)`
  - `pt`: `Polonês (Polski)`
  - `ru`: `Польский (Polski)`
  - `sv`: `Polska (Polski)`
  - `tr`: `Lehçe (Polski)`
  - `uk`: `Польська (Polski)`
  - `zh`: `波兰语 (Polski)`
- **Key details:** Directly authored for all 16 existing languages (17 folders including legacy `values-in`), avoiding `translate_strings.py`.

### `app/src/main/java/za/kilowatch/ultimatefilemanager/network/WebShareServer.kt` — Add Polish to Web Share Selector
- **What:** Append `Triple("pl", "Polski", "pl")` to `options` inside `renderLangSelectorHtml()` after `Triple("uk", "Українська", "ua")` (line 1124).
- **Key details:** `/api/flags/pl.svg` and `getLocalizedContext(context, "pl")` already work dynamically.

### `app/src/main/assets/remote/index.html` — Add Polish to Remote Manager Web UI
- **What:**
  1. Append `<div class="lang-item" onclick="setLang('pl')"><img src="/api/flags/pl.svg" class="lang-flag"> Polski</div>` to the language dropdown after the `uk` item (line 1689).
  2. Append `'pl': { name: 'Polski', flag: 'pl' }` to `langMap` inside `initLangUI()` after `'uk'` (line 4161).
- **Key details:** All 233 `{{remote_*}}` template strings are automatically served in Polish by `FileServer.serveWebUI()` from `values-pl/strings.xml`.

### `UFM-Windows/src/hooks/translations.ts` & `UFM-Linux/src/hooks/translations.ts` — Add Polish to Desktop Companion Apps
- **What:** Make identical updates to both files:
  1. Add `pl: "data:image/png;base64,..."` (40×27 PNG Polish flag, white top half `#FFFFFF`, crimson bottom half `#DC143C`) to `flagsBase64` after `sv` (line 75).
  2. Append `{ code: "pl", name: "Polski", flag: flagsBase64.pl }` to `languagesList` after `sv` (line 95).
  3. Append `pl: { ... }` containing all 48 directly translated Polish `TranslationSet` keys to `translations` after `sv` (line 948).
- **Key details:** `App.tsx` and `useUfmApi.ts` consume `languagesList` and `translations` dynamically; no other desktop files require edits.

### `translate_strings.py` — Register Polish for Future `verify` Checks Only
- **What:**
  1. Add `'pl': 'polish'` to `PONS_LANG_MAPPING` (lines 34–46).
  2. Add `'pl': 'polish'` to `MYMEMORY_LANG_MAPPING` (lines 49–68).
  3. Add `Choice("Polish (pl)", "pl")` to the interactive menu in `main()` (lines 1318–1332).
- **Key details:** `get_existing_lang_codes()` (lines 1079–1086) automatically discovers `values-pl` for `verify` / `audit` modes once the folder exists. **Never execute `translate_strings.py` to generate Polish translations.**

---

## Data Model
No database schema changes, no new SharedPreferences files, and no new preference keys:
- Existing preference: `ufm_prefs` → `app_locale` now accepts `"pl"` in addition to existing ISO 639-1 codes and `"system"`.
- Existing web cookie: `ufm_lang` now accepts `"pl"`.
- Existing desktop `localStorage`: `ufm_language` now accepts `"pl"`.

---

## Dependencies
- **No new third-party dependencies.**
- Existing tools used for verification only:
  - Python 3 standard library (`xml.etree.ElementTree`, `re`, `zlib`/`struct` for generating the 40×27 Polish flag PNG base64)
  - Gradle (`./gradlew assembleMobileGoogleDebug`, `./gradlew assembleMobileFossDebug`, `./gradlew assembleTvGoogleDebug`, `./gradlew testMobileGoogleDebugUnitTest`)
  - Node/npm (`npm run build` → `tsc && vite build`) in `UFM-Windows` and `UFM-Linux`

---

## Test Plan
1. **Automated Resource & Format Integrity Validation (Python script):**
   - Parse `values-pl/strings.xml`, `values-pl/strings_policy.xml`, `app/src/foss/res/values-pl/strings.xml`, and all 17 updated `values-*/strings.xml` as strict UTF-8 XML.
   - Verify 100% `<string>` and `<string-array>`/`<item>` key parity against English sources (0 missing, 0 extra, 0 empty).
   - Verify exact format-specifier parity (`%s`, `%d`, `%1$s`, `%2$d`, etc.), `formatted="false"` attribute parity, CDATA parity, HTML tag parity, and no unescaped single quotes.
2. **Android Build & Unit Tests:**
   - Run `./gradlew assembleMobileGoogleDebug assembleMobileFossDebug assembleTvGoogleDebug` to confirm AAPT2 resource compilation across Google, FOSS, Mobile, and TV variants (catching any invalid XML/formatting or flavour override errors).
   - Run `./gradlew testMobileGoogleDebugUnitTest` to confirm zero regressions.
3. **Desktop Companion Frontend Build:**
   - Run `npm run build` (`tsc && vite build`) in both `UFM-Windows` and `UFM-Linux` to verify TypeScript `TranslationSet` completeness and Vite bundling.
4. **On-Device Manual Verification (during `/test`):**
   - Mobile & Android TV First-Launch Onboarding: Polish appears at end with Polish flag; selecting Polish immediately localizes onboarding; TV D-pad Focused/Selected/Unfocused states comply with `UFMStandard`.
   - Mobile & Android TV Language Settings: Polish appears at end with Polish flag; selecting Polish updates Settings summary, Standalone, Tabbed, and Twin Window browsers, persists across restart and settings backup/restore; TV Focused/Selected/Unfocused states comply with `UFMStandard`.
   - System Default: Device set to `pl-PL` renders app in Polish automatically when "System Default" is active.
   - Other Languages: Switching to another language (e.g., German, French, Russian) displays Polish with its localized name + `(Polski)`.
   - Web Share / Remote Manager: Polish appears in dropdown with Polish flag (`/api/flags/pl.svg`), selecting it switches web UI to Polish.

---

## Risks & Mitigations
- **Risk: Format-specifier or XML escape errors across 6,149 strings causing AAPT2 build failure or runtime `IllegalFormatException`.**
  → *Mitigation:* Run an automated Python validator comparing every single key's format specifiers, attributes, CDATA, HTML tags, and XML escaping against `values/strings.xml`, followed by full Gradle AAPT2 builds (`mobileGoogle`, `mobileFoss`, `tvGoogle`).
- **Risk: Polish strings being significantly longer than English, causing text clipping on compact Mobile buttons or Android TV cards.**
  → *Mitigation:* Author concise, idiomatic Polish UI labels for buttons, tabs, Quick Action Bar items, and TV labels; verify key screens on device during `/test`.
- **Risk: Accidental invocation of `translate_strings.py` overwriting directly authored Polish translations.**
  → *Mitigation:* Explicitly forbid running `translate_strings.py` translation commands; use our own read-only Python parity validator during implementation and only update `translate_strings.py`'s mapping dictionaries for future `verify` runs.
- **Risk: `app/src/foss/res/values/strings.xml` silently overriding `main` strings in English on FOSS builds.**
  → *Mitigation:* Create `app/src/foss/res/values-pl/strings.xml` with all 12 FOSS strings directly translated, and build `assembleMobileFossDebug` to verify.
- **Risk: Missing `language_polish` in `values-in` (legacy Indonesian folder alongside `values-id`).**
  → *Mitigation:* Explicitly update all 17 `values-*` folders including both `values-id` and `values-in`.
