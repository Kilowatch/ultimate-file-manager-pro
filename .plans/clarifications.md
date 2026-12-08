# Clarifications: mpvRx-Level Video Player Upgrade (Dual-Engine)

## Status
Answers received — ready for /tasks

## Questions and Answers

### Data and State
**Q1.** Which video playback engine should be the default for users?
**A:** **MPV Pro Engine** as default for video playback, with a one-tap fallback toggle to Standard Engine in the Player Quick Menu / Player Settings and automatic fallback to Standard Engine on unsupported ABIs (`x86`/`x86_64`) or GPU initialization errors.

### Business Logic and Edge Cases
**Q2.** Should MPV Pro Engine and mpvRx features be free for all users or gated behind Pro/Supporter?
**A:** **Free for all users** — consistent across Google Play, Amazon, and FOSS/F-Droid builds, with no Pro/Supporter paywall gating.

### Navigation and Entry Points
**Q3.** Where should Playback History be accessible from, and how many entries should it retain?
**A:** Accessible from **Player Quick Menu + Player Settings only** (no new Main Menu tile), capped at the **last 100 videos** with automatic pruning of the oldest entries.

### Video Tuning & Shaders
**Q4.** For Custom GLSL Shaders, should we bundle built-in shader presets or support user-imported `.glsl` files only?
**A:** **User-imported `.glsl` files only** (no bundled shader assets to maintain), paired with MPV's built-in **Deband** and **HDR Tone-Mapping** toggles.

### Screenshots & Storage
**Q5.** What format and location should video frame screenshots use?
**A:** Save **lossless PNG** images to **`Pictures/UFM Screenshots/`** via MediaStore, with a clean-video vs. with-subtitles toggle.

## Spec / Plan Impact
No conflicts or breaking changes to [spec.md](file:///F:/Share/UFM/.plans/spec.md) or [plan.md](file:///F:/Share/UFM/.plans/plan.md). All five answers resolve concrete implementation defaults directly:
- `PlayerPreferencesManager.getVideoEngineType()` defaults to `VideoEngineType.MPV_PRO` (falling back to `STANDARD` when `!MpvNativeBridge.isAvailable()`).
- Zero `PremiumManager` / billing checks required on any new player feature.
- `PlaybackHistoryDao` enforces `LIMIT 100` / prunes entries beyond the newest 100 on upsert; no Main Menu tile registration needed.
- `ShaderManager` handles user-imported `.glsl` files only (no bundled asset extraction).
- Screenshot capture outputs lossless PNG to `Pictures/UFM Screenshots/` via `MediaStore.Images.Media` (`RELATIVE_PATH`), respecting `screenshot_include_subtitles`.

## Confirmed — Ready for /tasks
All questions are answered and no spec or plan changes are outstanding. Ready to proceed to `/tasks`.
