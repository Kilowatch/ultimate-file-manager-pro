# Clarifications: Tools Suite Full Audit, Defect Remediation & Per-Tool Verification

## Status
Answers received — ready for `/tasks`

## Questions and Answers

### Business Logic & Edge Cases
**Q1.** In Compress to Exact Size (`img_exact_size`), how should PNG output be handled (since PNG is lossless)?
**A:** Auto-convert to JPEG (`.jpg`) with clear notice (`compress_exact_size_png_note`), preserving resolution and ensuring output file extension always matches encoded bytes (with white-matte compositing for transparent pixels).

**Q4.** What controls should Watermark PDF (`pdf_watermark`) support?
**A:** Text watermark with **Opacity**, **Color**, and **Style** (**Centered Diagonal** / **Tiled** / **Corners**), dynamically scaled to page dimensions and respecting `CropBox`, origin offset, and page rotation.

### Android TV & Navigation
**Q2.** How should Document Scanner (`util_scanner`) appear in Tools Hub on Android TV?
**A:** Hide Document Scanner from the Tools Hub on Android TV (matching the Main Menu behavior, since Android TV lacks a camera). Still harden `DocumentScannerActivity` fallback guard on TV just in case it is ever launched directly.

### Background Execution & Data State
**Q3.** How should we handle the currently unused `ToolOperationWorker.kt`?
**A:** Fix and wire `ToolOperationWorker.kt` for long-running **Video**, **Audio**, and **PDF/Image OCR** background jobs (fixing static map leaks on cancel/process death, wrapping `setForeground` in `try/catch` for `ForegroundServiceStartNotAllowedException`/`SecurityException`, clamping notification IDs positive, guarding SAF/remote media scans, and guaranteeing temp cleanup) so heavy operations survive backgrounding with a progress notification.

### Testing and Acceptance
**Q5.** How should per-tool verification be executed?
**A:** Run **JVM unit tests** + **on-device instrumented suite (`ToolsSuiteVerificationTest`)** verifying real output content for all 40 tools (e.g., sped-up video duration/PTS, rendered watermark PDF pixels, non-destructive EXIF/XMP GPS removal, 48 kHz audio pitch/speed, RNNoise delay alignment, `.docx` XML validity) + **Android TV D-pad focus/selected/unfocused check**.

## Spec / Plan Impact
- **No spec breaking changes.** All 5 answers resolve open options already anticipated in `.plans/spec.md` and `.plans/plan.md`.
- **Plan refinement locked in for `/tasks`:**
  - `ToolOperationWorker.kt` MUST be fixed and wired into Video Tools (`VideoToolsActivity`), Audio Tools (`AudioToolsActivity`, `AudioConvertActivity`), and OCR (`PdfPageToolsActivity` `PDF_OCR_SEARCHABLE`, `ImageOcrActivity`) rather than removed.
  - `ToolsHubActivity` filters out `ToolIds.UTIL_SCANNER` when `isTv == true`.
  - `ImageCompressActivity` in `MODE_EXACT_SIZE` switches PNG output to `.jpg` with `compress_exact_size_png_note`.
  - `PdfPageToolsActivity` (`PDF_WATERMARK`) exposes text, opacity, color, and style (`Centered Diagonal` / `Tiled` / `Corners`).

## Confirmed — Ready for `/tasks`
All ambiguities are resolved and no spec/plan rewrites are required. Proceed to `/tasks` to generate the per-tool task breakdown.
