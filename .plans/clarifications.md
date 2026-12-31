# Clarifications: Comprehensive Documentation Overhaul (`README.md` Update + In-Depth `FEATURES.md`)

## Status
Answers received — ready for `/tasks`.

## Questions and Answers

### File Structure & Naming
**Q1.** Where should the new in-depth functionality Markdown file be placed and named?  
**A:** Root-level `FEATURES.md` (alongside `README.md`, `CHANGELOG.md`, `size.md`).

### Scope — Desktop Companion READMEs
**Q2.** Should we also sync the minor outdated details found in the Windows and Linux companion READMEs?  
**A:** Yes — also sync the minor outdated details in `UFM-Windows/README.md` and `UFM-Linux/README.md` (18 languages, Remote TV Download Manager, `v2.3.9` tag).

### Formatting & Readability
**Q3.** How should long format lists and tool catalogs be formatted inside `FEATURES.md`?  
**A:** Use collapsible `<details>` blocks for long format/extension tables to keep the page shorter.

## Spec / Plan Impact
- **Q1** confirms `FEATURES.md` at the repository root (already matches `spec.md` and `plan.md`).
- **Q2** expands scope slightly to include syncing minor stale details in `UFM-Windows/README.md` and `UFM-Linux/README.md` (added to Track A in `spec.md` and `plan.md`).
- **Q3** specifies using `<details><summary>...</summary>...</details>` collapsible blocks for long format/extension tables (e.g., 40 video formats, 41 audio formats, 27 Camera RAW formats, 30+ syntax-highlighted languages, 18 languages, and full 40-tool tables where lengthy) so `FEATURES.md` remains scannable and compact.

## Confirmed — Ready for `/tasks`
All questions have been answered, and `spec.md` / `plan.md` have been updated to reflect the confirmed decisions. Proceed to `/tasks`.
