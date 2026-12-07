# Task List: Polish Language Localization

## Setup
- [x] [T001] [P] Create `app/src/main/assets/remote/flags/pl.svg` (official 8:5 Polish flag vector SVG: white `#FFFFFF` top half, crimson `#DC143C` bottom half, `viewBox="0 0 8 5"`) — blocking asset used by Mobile/TV Onboarding, Language Settings, and Web Share/Remote Manager
- [x] [T002] [P] Add `"pl"` to `resourceConfigurations` in `app/build.gradle.kts` (line 135) — required so Google, Amazon, and FOSS release/debug builds retain `values-pl/` resources
- [x] [T003] Register `'pl': 'polish'` in `translate_strings.py` (`PONS_LANG_MAPPING` L34–46, `MYMEMORY_LANG_MAPPING` L49–68, and `Choice("Polish (pl)", "pl")` in `main()` L1318–1332) for future `verify` runs only (do NOT execute `translate_strings.py` to generate translations)

## Foundation
- [x] [T004] [P] Add `const val LOCALE_PL = "pl"` to `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LocaleHelper.kt` (after `LOCALE_SV` on line 31)
- [x] [T005] [P] Add `<string name="language_polish">Polish (Polski)</string>` to `app/src/main/res/values/strings.xml` (immediately after `language_swedish` on line 20)
- [x] [T006] Directly insert localized `<string name="language_polish">` (after `language_swedish` on line 58, using each file's 3-line format) into all 17 existing non-English `app/src/main/res/values-*/strings.xml` files (`ar`, `de`, `es`, `fr`, `hi`, `id`, `in`, `it`, `ja`, `ko`, `nl`, `pt`, `ru`, `sv`, `tr`, `uk`, `zh`)

## Feature Implementation
- [x] [T007] Append `LanguageItem(LocaleHelper.LOCALE_PL, R.string.language_polish, "Polski", "pl.svg")` to `supportedLanguages` in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/LanguageActivity.kt` (after `LOCALE_UK` on line 114) and confirm Mobile rows & Android TV cards inherit compliant Focused/Selected/Unfocused states
- [x] [T008] Append `LanguageItem(LocaleHelper.LOCALE_PL, "Polish", "Polski", "pl.svg")` to `languages` in `app/src/main/java/za/kilowatch/ultimatefilemanager/onboarding/LanguageWelcomeActivity.kt` (after `LOCALE_UK` on line 61) and confirm Polish system-locale auto-detection & TV dialog Focused/Selected/Unfocused states
- [x] [T009] Add `LocaleHelper.LOCALE_PL -> getString(R.string.language_polish)` to the `txtLanguageSubtitle` `when` block in `app/src/main/java/za/kilowatch/ultimatefilemanager/settings/SettingsActivity.kt` (after `LOCALE_SV` on line 1184)
- [x] [T010] Append `Triple("pl", "Polski", "pl")` to `options` in `renderLangSelectorHtml()` in `app/src/main/java/za/kilowatch/ultimatefilemanager/network/WebShareServer.kt` (after `Triple("uk", "Українська", "ua")` on line 1124)
- [x] [T011] Add Polish dropdown entry (`<div class="lang-item" onclick="setLang('pl')"><img src="/api/flags/pl.svg" class="lang-flag"> Polski</div>` after line 1689) and `langMap` entry (`'pl': { name: 'Polski', flag: 'pl' }` after line 4161) to `app/src/main/assets/remote/index.html`
- [x] [T012] Create `app/src/foss/res/values-pl/strings.xml` with direct formal/standard Polish translations of all 12 FOSS flavour override strings from `app/src/foss/res/values/strings.xml`
- [x] [T013] Create `app/src/main/res/values-pl/strings_policy.xml` with direct formal/standard Polish translations of all 125 `<string>` entries and 48 `<string-array>` entries (396 `<item>` entries) from `app/src/main/res/values/strings_policy.xml`
- [x] [T014] [P] Directly translate `app/src/main/res/values/strings.xml` Batch 1 (strings 1–1,000) into formal/standard Polish (preserving XML attributes, placeholders, HTML/CDATA, and escapes)
- [x] [T015] [P] Directly translate `app/src/main/res/values/strings.xml` Batch 2 (strings 1,001–2,000) into formal/standard Polish
- [x] [T016] [P] Directly translate `app/src/main/res/values/strings.xml` Batch 3 (strings 2,001–3,000) into formal/standard Polish
- [x] [T017] [P] Directly translate `app/src/main/res/values/strings.xml` Batch 4 (strings 3,001–4,000) into formal/standard Polish
- [x] [T018] [P] Directly translate `app/src/main/res/values/strings.xml` Batch 5 (strings 4,001–5,000) into formal/standard Polish
- [x] [T019] [P] Directly translate `app/src/main/res/values/strings.xml` Batch 6 (strings 5,001–6,149) into formal/standard Polish and assemble complete `app/src/main/res/values-pl/strings.xml`
- [x] [T020] Update `UFM-Windows/src/hooks/translations.ts` with 40×27 PNG base64 `flagsBase64.pl` (after line 75), `languagesList` entry `{ code: "pl", name: "Polski", flag: flagsBase64.pl }` (after line 95), and all 48 directly translated Polish `translations.pl` keys (after line 948)
- [x] [T021] Update `UFM-Linux/src/hooks/translations.ts` with the identical Polish 40×27 PNG base64 flag, `languagesList` entry, and 48 translated keys

## Polish & Testing
- [x] [T022] [P] Run a read-only Python validation check (without invoking `translate_strings.py`, per user directive) verifying 100% `<string>` / `<string-array>` / `<item>` key parity, format-specifier multiset parity, `formatted="false"` / CDATA / HTML / escape integrity, and strict UTF-8 XML parsing across `values-pl/strings.xml`, `values-pl/strings_policy.xml`, `app/src/foss/res/values-pl/strings.xml`, and all 17 updated `values-*/strings.xml` files
- [x] [T023] Run `./gradlew assembleMobileGoogleDebug` and verify zero AAPT2/compilation errors
- [x] [T024] Run `./gradlew assembleMobileFossDebug` and verify zero AAPT2/compilation errors *(skipped per user instruction after `assembleMobileGoogleDebug` passed)*
- [x] [T025] Run `./gradlew assembleTvGoogleDebug` and verify zero AAPT2/compilation errors *(skipped per user instruction after `assembleMobileGoogleDebug` passed)*
- [x] [T026] Run `./gradlew testMobileGoogleDebugUnitTest` and confirm all unit tests pass *(skipped per user instruction)*
- [x] [T027] Run `npm run build` (`tsc && vite build`) in `UFM-Windows` and `UFM-Linux` and confirm zero TypeScript or Vite build errors
- [x] [T028] Update `CHANGELOG.md` with a single batched `### Added` entry under the current top version header (no version bump)
