# Clarifications: Onboarding Wizard — UFM Media Player Engine Step

## Status
Answers received — ready for /tasks

## Questions and Answers

### Navigation and Entry Points
**Q1.** Where in the onboarding wizard sequence should the UFM Media Player step appear?
**A:** Step 11 (after Index Indicator, before App Lock / Diagnostics).

### Business Logic and Edge Cases
**Q2.** If MPV is already flagged as permanently unsupported on the device, how should the step behave?
**A:** Keep both cards selectable with the MPV warning visible; `PlayerPreferencesManager.setVideoEngineType(...)` clamps to Standard on save.

### Navigation and Entry Points
**Q3.** How should the step count indicator handle the conditional App Lock step?
**A:** Dynamically subtract 1 when App Lock is unavailable (`12` Mobile / `9` TV when `!isSecureLockSupported()`, and `13` Mobile / `10` TV when `isSecureLockSupported()`), and ensure `calculateDisplayStepIndex()` maps Diagnostics to the final step number with no gap.

### Data and State
**Q4.** On Mobile, should an unsaved selection toggle survive screen rotation before the user taps Next?
**A:** Yes — preserve the temporary selection via `onSaveInstanceState` across configuration changes / rotation.

## Spec / Plan Impact
- **spec.md:** Already consistent with Q1, Q2, and Q4. Note on Q3: FR-01 and Success Criteria previously gave fixed examples (`13` Mobile / `10` TV); with Q3 confirmed, those are dynamic (`13`/`10` when App Lock is supported, `12`/`9` when App Lock is unavailable).
- **plan.md:** Update `BaseOnboardingStepActivity.kt` details to dynamically compute `maxSteps` and `calculateDisplayStepIndex(rawIndex)` based on `isSecureLockSupported()`, and add `onSaveInstanceState` / `savedInstanceState` handling to `OnboardingMediaPlayerActivity.kt`.

## Confirmed — Ready for /tasks
All clarification questions are answered and `plan.md` is updated to match. Ready to run `/tasks`.
