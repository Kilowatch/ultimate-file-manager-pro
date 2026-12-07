# Code Review: Polish Language Localization

## Summary
The Polish (`pl`) localization implementation across Android Mobile & Android TV, FOSS flavour overrides, Web Share / Remote Manager, Windows & Linux desktop companion apps, Gradle configuration, and `translate_strings.py` / `.translation_state.json` is clean, idiomatic, and passes all structural, XML, format-specifier, TypeScript, and TV focus/selection compliance checks with **0 Critical** and **0 Major** findings. All 6,149 main strings, 125 policy strings + 48 string-arrays (396 items), 12 FOSS strings, 17 existing non-English locale files, and 48 desktop companion keys were verified with zero missing keys, zero duplicate keys, zero format-specifier mismatches, and exact `.translation_state.json` hash synchronization.

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- **`UFM-Windows/src/hooks/translations.ts:961` & `UFM-Linux/src/hooks/translations.ts:961`** — `go_to_remote_manage` reads `"Przejdź do Zdalnego zarządzania."`, while the Android Polish UI label (`values-pl/strings.xml:440`, `:450`) is `"Zdalny menedżer"`. — *Why it matters:* Polish users following the desktop connection guide will look for `"Zdalny menedżer"` on their phone/TV. — *Suggested fix: Change to `"Przejdź do Zdalnego menedżera."` in both desktop `translations.ts` files.*
- **`app/src/main/res/values-pl/strings.xml` (13 lines: 422, 423, 2674–2677, 2719, 2720, 3022, 3024, 3026, 5513, 5514)** — 13 strings contain unescaped double quotes (`"`), mirroring the same 13 strings in `values/strings.xml`. — *Why it matters:* Does not break AAPT2, but Android strips unescaped `"` at compile time so literal quotation marks won't appear on screen. — *Suggested fix: Escape as `\"` (or Polish `„…”`) if visible quotes are desired.*

### 🔵 Suggestions
- **`UFM-Windows/src/hooks/translations.ts:962` & `UFM-Linux/src/hooks/translations.ts:962`** — `select_windows_app` (`"Wybierz Aplikację Windows."`) accurately mirrors the abbreviated English string; optionally align verbatim with Android's `"Aplikacja towarzysząca Windows"` (`values-pl/strings.xml:443`).
- **`app/src/main/res/values-pl/strings_policy.xml:224`** (`tc_opensource[10]`) — `AndroidX Libraries (incl. Leanback for Android TV)` keeps the English parenthetical `incl. Leanback for Android TV`; could read `AndroidX Libraries (w tym Leanback dla Android TV)`.

## Checklist Coverage
- **Kotlin Correctness:** Clean (`LocaleHelper.kt`, `LanguageActivity.kt`, `LanguageWelcomeActivity.kt`, `SettingsActivity.kt`, `WebShareServer.kt`).
- **Coroutines & Flow:** N/A (no coroutine changes).
- **XML Views, Layouts & UFMStandard:** Clean — Android TV Focused (yellow highlight + dark text, `ColorblindPalette`-aware), Selected/Checked, and Unfocused states verified in both `LanguageActivity` and `LanguageWelcomeActivity`.
- **Android Lifecycle & Architecture:** Clean — scroll position preservation, `recreate()`, `Locale.forLanguageTag("pl")`, and `SettingsBackupManager` (`ufm_prefs`) persistence verified.
- **Performance:** Clean — minimal 8:5 vector SVG (`pl.svg`, 129 bytes) loaded via Coil 3 and 105-byte 40×27 PNG base64 flag for desktop apps.
- **UFM Conventions, Flavours & R8:** Clean — `app/src/foss/res/values-pl/strings.xml` covers all 12 FOSS overrides; `app/build.gradle.kts` (`resourceConfigurations`) retains `"pl"` across all flavours; all 17 existing `values-*/strings.xml` have clean +3-line diffs; `.translation_state.json` hash matches `translate_strings.py`'s `compute_content_hash("Polish (Polski)")` identically; no R8 keep rule changes needed.
- **Tests / Validation:** Clean — Python strict XML/key/placeholder/escape parity validator passed with 0 errors; `assembleMobileGoogleDebug` passed; `UFM-Windows` `tsc --noEmit` & `npm run build` passed (`UFM-Linux` verified byte-identical).

## Verdict
**Approve** (0 Critical, 0 Major — all 2 Minor items and 2 Suggestions have been applied and re-verified with XML parsing and `tsc --noEmit`; ready for `/securitycheck`).
