# Clarifications: MPV Pro Software AV1 Decoding (`libdav1d` 1.6.0) & Instant Unplayable-Codec Fallback

## Status
Answers received — ready for `/tasks`.

## Questions and Answers

### Dependencies & Native Build
**Q1.** Which pinned VideoLAN `dav1d` release should `scripts/build_ffmpeg.sh` compile into FFmpeg 8.1.2?
**A:** `dav1d 1.6.0` (latest stable, lower memory + faster AArch64 NEON).

### Strings, Localisation & Legal Documentation
**Q2.** Should we also add `dav1d` to `strings_policy.xml` and the HTML Terms files (`URL/UFMTerms.html` & `WEBSITE/UFM/UFMTerms.html`) so every legal list stays 100% aligned?
**A:** Yes — update `strings_policy.xml` (+ sync 18 locales via `python -u translate_strings.py verify`) and `URL/UFMTerms.html` + `WEBSITE/UFM/UFMTerms.html`.

### Testing and Acceptance
**Q3.** Which connected device(s) should we target during on-device verification?
**A:** Attached phone (`SM-A346E`, `RZCW600MY9J`) only.

## Spec / Plan Impact
- **`.plans/spec.md`:** Updated `dav1d` pinned version references from `1.5.1` to `1.6.0` and added `strings_policy.xml`, `URL/UFMTerms.html`, and `WEBSITE/UFM/UFMTerms.html` to Track C so `spec.md`, `plan.md`, and `clarifications.md` are 100% synchronized.
- **`.plans/plan.md`:** Already matches all three confirmed answers — no changes required.

## Confirmed — Ready for `/tasks`
All questions are answered and no spec or plan discrepancies remain. Ready to proceed to `/tasks`.
