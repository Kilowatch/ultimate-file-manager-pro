# Clarifications: Modern Android TV Selection Bar, Slide-Over Action Drawer & Header Focus Hints

## Status
Answers received — minor spec.md alignment flagged below before proceeding to `/plan` / `/tasks`

## Questions and Answers

### Business Logic and Edge Cases
**Q1.** When 2+ items are selected, how should Rename / Batch Rename behave on the TV contextual top bar?
**A:** We should not be able to do batch rename on TV. (Rename is strictly single-item only on TV — shown when exactly 1 eligible item is selected, and hidden from both the top bar and the "More" drawer when 2+ items are selected.)

**Q2.** When edit mode is active with 0 items selected yet, how should the contextual top bar appear?
**A:** Show only Close (`×`), the `"Select items…"` prompt, and `Select All` until ≥1 item is checked.

### UI and Layout
**Q3.** Where should the focus hint label appear when highlighting an icon on the normal TV header?
**A:** Floating frosted pill anchored just below the focused header icon (zero layout shift).

### Navigation and Entry Points
**Q4.** Should pressing the TV remote's Menu button while items are selected open the "More" side drawer directly?
**A:** Yes — pressing the remote's Menu button in selection mode (when ≥1 item is selected) toggles the "More" drawer directly.

### Data and State
**Q5.** Should user preferences in Settings → Toolbar Icons hide disabled actions from the TV primary top bar as well as the "More" drawer?
**A:** Yes — respect Toolbar Icons settings for both primary top-bar pills and the "More" drawer (matching Mobile).

## Spec / Plan Impact
The following confirmed answers refine `.plans/spec.md` and should be reflected in `spec.md`:
1. **FR-10 (Remove Batch Rename on TV):** Remove `Batch Rename` from the TV "More" drawer examples and explicitly state that **Batch Rename is excluded on TV** (Rename is strictly single-item only).
2. **FR-03 / Edge Cases (0-item edit mode state):** Explicitly note that when edit mode is active with `0` items selected, only Close, `"Select items…"`, and `Select All` are shown until ≥1 item is selected.
3. **FR-08 (Remote Menu Key Shortcut):** Add that pressing the TV remote's **Menu** button while ≥1 item is selected toggles the "More" slide-over drawer directly.
4. **FR-15 (Focus Hint Placement):** Specify that the normal TV header focus hint renders as a **floating frosted pill anchored just below the focused header icon**.
5. **FR-04 (Toolbar Preferences on Primary Bar):** Clarify that user Toolbar Icons visibility preferences apply to both the primary top-bar pills and the "More" drawer.

*(Note: `.plans/plan.md` does not exist yet — run `/plan` before `/tasks` per the SDD pipeline.)*

## Confirmed — Next Steps
All clarification questions are answered and recorded. Once the minor `spec.md` updates above are confirmed/applied, run `/plan` to design the implementation architecture, followed by `/tasks`.
