# Clarifications: Light Theme Visibility & Contrast Fixes

## Status
Answers received — ready for `/plan` and `/tasks`

## Questions and Answers

### UI and Layout — Icon Tinting & Default Icon Color
**Q1.** In the Icons customization screen and Built-in Icons picker, how should monochrome icon tinting interact with the user's Default Icon Color setting?
**A:** Use the standard Light Theme icon tint (dark/on-surface) for monochrome default icons, and respect `DefaultIconColorManager` if configured. Multi-color/semantic icons and custom user-imported images retain their original colors.

### UI and Layout — Text Editor / Notepad & Viewers
**Q2.** For Text Editor / Notepad (and any code/text viewers), how should the editor canvas and text behave in Light Theme?
**A:** Follow the app's active Light Theme (light surface + dark text, with Light-compatible syntax/search highlight colors).

### Scope — Full-App Mobile Layouts & Tabs
**Q3.** Should the full-app Light Theme audit also include translucent/glass surfaces such as glass dialogs and floating action bars?
**A:** Look at all mobile layouts, including tabs / Tabbed Browser, dialogs, floating bars, viewers, editors, and settings, and make sure that all of them follow the white/Light Theme cleanly with proper contrast.

### Testing and Acceptance
**Q4.** What theme combinations should be verified during testing?
**A:** Verify in Light Theme (default + custom accent) and spot-check Dark & AMOLED themes for zero regressions.

## Spec / Plan Impact
- **Spec (`spec.md`):** No breaking changes required; **Q3** reinforces that all mobile layouts—specifically including **tabs / Tabbed Browser**, translucent/glass dialogs, and floating bars—must follow the Light (white) theme with high-contrast text and icons (already within FR-04, FR-05, and Platform & Flavour Scope).
- **Plan (`plan.md`):** Not yet created; will incorporate all four clarifications directly.

## Confirmed — Ready for /tasks
All clarification questions are answered and no spec changes are outstanding. Proceed to `/plan` (or `/tasks` if planning is skipped, though per the SDD pipeline `/plan` comes next).
