# Specification: Fix Media Player Crash from Integer/Float Preference Type Mismatch

## Overview
A crash occurs when resuming the UFM Media Player on devices where a floating-point preference (such as the custom subtitle text size multiplier) is stored as an integer instead of a floating-point number. Whole-number floating-point values can lose their decimal type during settings backup and restore (for example, `1.0` restored as integer `1`), leaving affected devices with a mismatched stored type that crashes playback resume on every launch.

This change ensures that floating-point preferences are safely preserved across backup and restore and gracefully read on already-affected devices without crashing.

## Platform & Flavour Scope
- **Platforms:** Both (Mobile and Android TV)
- **Store Flavours:** All (Google Play, Amazon, FOSS / F-Droid)
- **Browser Modes (if applicable):** N/A (applies to the Media Player and Settings Backup & Restore; also protects Twin Window split ratio if affected)

## User Stories
- As a user who restored a settings backup onto a device, I want to open and resume videos in the UFM Media Player without the app crashing.
- As a user whose device already has a mismatched integer value stored for a floating-point preference, I want the app to recover automatically without requiring me to clear app data or reinstall.
- As a user backing up and restoring settings, I want my decimal/floating-point settings (subtitle text size, hold-to-speed multiplier, and Twin Window split ratio) to round-trip with their original type and value intact.

## Functional Requirements
- FR-01: When reading any floating-point user preference from local storage (including custom subtitle text size, hold-to-speed multiplier, and Twin Window split ratio), if the stored value is an integer or another numeric type instead of a float, the app must convert it to its equivalent floating-point value (preserving the user's configured value) rather than throwing a type-cast error.
- FR-02: When a mismatched numeric type is detected while reading a floating-point preference, the app should repair the stored entry in place as a floating-point value so subsequent reads succeed directly.
- FR-03: If the stored value is corrupt or cannot be converted to a valid floating-point number, the app must fall back safely to that preference's default value without crashing.
- FR-04: When restoring settings from a backup, numeric values whose keys are known floating-point preferences must be written as floating-point values even if the backup format represents whole numbers (such as `1`, `2`, or `1.0`) as integers.
- FR-05: When exporting settings to a backup, floating-point values must be exported cleanly so whole-number values round-trip without losing their intended floating-point meaning.
- FR-06: Both Mobile and Android TV experiences must benefit identically from this fix across all store flavours, including the FOSS (F-Droid) build where the crash was reported.

## Non-Functional Requirements
- NFR-01: Zero crashes during Media Player launch, resume, or subtitle style application caused by integer-to-float preference type mismatches.
- NFR-02: Existing user preference values must be preserved during automatic repair (for example, integer `1` becomes float `1.0`, integer `2` becomes float `2.0`, subject to each preference's valid min/max bounds).
- NFR-03: No changes to UI layouts, strings, translations, or Android TV D-pad focus/unfocused visuals.
- NFR-04: No noticeable latency impact when opening or resuming the Media Player.
- NFR-05: Behavior must be covered by automated checks verifying backup/restore round-trips and recovery from pre-existing integer values.

## Edge Cases & Error States
- Already-affected device upgrading from version 2.3.4-FOSS (code 330) or earlier with integer `1` or `2` already stored for subtitle text size: opening or resuming the Media Player must succeed immediately and preserve the numeric value.
- Restoring an older backup file created before this fix that contains whole-number integers for floating-point preference keys: restore must write them as floating-point values.
- Out-of-range numeric value stored under a floating-point preference (e.g., negative or extremely large integer): value must be clamped to the preference's allowed range after conversion.
- Non-numeric or malformed value (e.g., unexpected string or boolean) stored under a floating-point preference: app must not crash and must fall back to the default value.
- Non-whole floating-point values (e.g., `1.25`, `1.5`, `0.85`): must continue to be backed up, restored, and read with full precision unchanged.

## Out of Scope
- Changing default values, min/max ranges, or UI controls for subtitle styling, hold-to-speed, or Twin Window split ratio.
- Modifying the visual appearance or layout of the UFM Media Player on Mobile or Android TV.
- Refactoring unrelated preferences or migrating storage away from existing Android preferences.
- Changing backup file encryption, cloud sync, or auto-backup scheduling.

## Success Criteria
- [ ] Resuming the Media Player on a device where the custom subtitle text size preference is stored as an integer succeeds with no crash and applies the equivalent floating-point text size.
- [ ] Reading hold-to-speed multiplier and Twin Window split ratio when stored as integers succeeds with no crash and returns the equivalent floating-point value (clamped to valid bounds).
- [ ] Backing up and restoring whole-number floating-point preferences (such as `1.0` and `2.0`) stores them back as floating-point values, not integers.
- [ ] Restoring a legacy backup containing integer values for known floating-point preference keys stores them as floating-point values.
- [ ] Malformed or non-numeric values for these preferences fall back to their documented defaults without crashing.
- [ ] Both the affected FOSS build and all other flavours (Google Play, Amazon) behave consistently on Mobile and Android TV.
