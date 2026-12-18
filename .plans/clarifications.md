# Clarifications: MPV Pro Parity & Power-User Enhancements

Confirmed answers to specification ambiguities:

1. **Built-in Anime4K Presets Packaging:**
   - **Decision:** Bundle official MIT-licensed Anime4K v4 `.glsl` shaders in `app/src/main/assets/shaders/anime4k/` (extracted to `filesDir/mpv_shaders/builtin/` on first use) with 1-tap **Fast**, **Balanced**, and **High** preset chips in `ShaderManagerDialog`, alongside custom `.glsl`/`.hook` imports.

2. **Shader-Safe `HW+` Auto-Switch Behavior:**
   - **Decision:** Session-only override to `HW+` (`mediacodec-copy`) while shaders are active under `Auto` or `HW` Decoder Mode, without overwriting the user's saved Decoder Mode preference; restore the saved Decoder Mode when shaders are disabled.

3. **Custom `mpv.conf` Backup & Restore:**
   - **Decision:** Include `filesDir/mpv_config/mpv.conf` in `SettingsBackupManager` export/restore (with a 64 KB size cap and safe fallback if invalid).

4. **Smooth Motion (Interpolation) & Rendering Quality Profile Placement:**
   - **Decision:** Expose both in `VideoTuningDialog` (for live in-player toggling) and in `MediaPlayerSettingsActivity` (Mobile + Android TV), persisted via `PlayerPreferencesManager` and backed up via `SettingsBackupManager`.
