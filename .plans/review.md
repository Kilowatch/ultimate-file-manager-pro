# Code Review: Comprehensive Documentation Overhaul (`README.md`, `FEATURES.md`, Companion READMEs)

## Summary
Reviewed all 4 modified/created Markdown files (`README.md`, `FEATURES.md`, `UFM-Windows/README.md`, `UFM-Linux/README.md`) against `spec.md`, `plan.md`, `clarifications.md`, and exact source-code invariants (`FileViewerRouter.kt`, `ToolCatalog.kt`, `RCloneProviderData.kt`, `app/build.gradle.kts`). Overall quality is high: all 15 functional areas are thoroughly covered in `FEATURES.md`, all 6 `<details>` blocks are balanced, and 100% of TOC anchors and relative file links pass automated validation. Three small accuracy/consistency items were identified in `README.md` and fixed immediately (pre-approved per `tasks.md` `T011`).

## Findings

### 🔴 Critical
None.

### 🟠 Major
None.

### 🟡 Minor
- **[README.md:93]** The 40-Tool Offline Suite bullet lists the 4 Tools Hub Utilities as `(Smart Sort, Batch Rename, Checksums, Document Scanner / Notepad)`, whereas `ToolCatalog.kt` (`allTools`) actually surfaces **Document Scanner, GIF Creator (Photos), Storage Analyzer, and Private Vault** as the 4 Utilities (Smart Sort, Batch Rename, Checksums, and Notepad are standalone UFM features outside the 40-tool catalog). — *Fixed: Updated bullet to list the exact 4 Utilities from `ToolCatalog.kt`.*
- **[README.md:94]** States `Plays 40 video and 41 audio formats`, whereas `FileViewerRouter.VIDEO_EXTENSIONS` contains **41 video formats** (matching `FEATURES.md`). — *Fixed: Updated to `41 video and 41 audio formats`.*

### 🔵 Suggestions
- **[README.md:214]** Linux Companion table's Zero-Conf Discovery row omits `(port 8086)` while the Windows Companion table right above it includes `(port 8086)`. — *Fixed: Harmonized both rows to include `(port 8086)`.*

## Checklist Coverage
- **Markdown Anchors & Relative Links:** Clean (`0` broken anchors, `0` broken file/image paths across all 4 files).
- **Source-Code Truthfulness:** Clean after applying the 2 Minor fixes above (`41` video, `41` audio, `27` RAW, `40` tools, `7` RClone providers, `18` languages, accurate 3-flavour matrix).
- **Scope & Hygiene:** Clean (documentation-only; zero edits to Kotlin/C++/Rust/XML/Gradle/`SECURITY.md`).

## Verdict
**Approve** — all Minor and Suggestion findings have been applied and verified.
