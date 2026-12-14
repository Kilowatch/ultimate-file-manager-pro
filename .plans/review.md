# Code Review: TV Connection Stability, Standby Reliability & Cold-Launch Fallback

## Summary
Three parallel review passes audited all modified and newly created Kotlin, XML, and test files across the TV server/discovery, cold-launch fallback/multi-browser recovery, and UI/guidance/test layers. The architecture and root-cause fixes are sound, and no flavour overrides (`foss`, `tv`, `amazon`, `google`) are missed. However, the review uncovered **4 Critical** issues (including 3 compile errors and 1 `runBlocking` in production code), **15 Major** issues (concurrency/race conditions, missing `recyclerFiles` visibility restore on retry, main-thread `registerNetworkCallback`, and unit test gaps), and several **Minor** / **Suggestion** items.

---

## Findings

### 🔴 Critical
1. **[TvShareClient.kt:294,299]** Unresolved reference `targetShare` in `getXapkInstallStatus` — `getXapkInstallStatus` was not wrapped in `withRediscoveryRetry(share) { targetShare -> ... }`, causing a Kotlin compile error. — *Suggested fix: Wrap `getXapkInstallStatus` in `withRediscoveryRetry(share)` or use `share`.*
2. **[WelcomeActivity.kt:539]** Unresolved `lifecycleScope` and `launch` references — `navigateToDefaultStartScreen()` calls `lifecycleScope.launch`, but neither `androidx.lifecycle.lifecycleScope` nor `kotlinx.coroutines.launch` is imported. — *Suggested fix: Add the missing imports.*
3. **[LastLocationManager.kt:571-572]** Type mismatch `String?` passed to `TabSessionManager.saveSession(..., activeTabId: String)` — `activeId` is `String?` and is not smart-cast to non-null. — *Suggested fix: Use `reachableTabs.firstOrNull { it.id == activeId }?.id ?: reachableTabs.first().id`.*
4. **[TvShareClient.kt:42]** `runBlocking` in production code (`resolveUpdatedShare`) — blocks the calling thread for up to 2000ms and ignores coroutine cancellation. — *Suggested fix: Use a non-coroutine blocking UDP resolve helper for synchronous `TvShareClient` callers, or convert callers to `suspend`.*

---

### 🟠 Major
1. **[PairingServer.kt:488-571]** `GlobalScope.launch` and uncancelled UDP listener loop — `stop()` does not cancel a coroutine `Job`, so a suspended `delay(backoffMs)` lingers up to 5s. — *Suggested fix: Track a `Job` on a server-owned `CoroutineScope(SupervisorJob() + Dispatchers.IO)` and cancel it in `stop()`.*
2. **[PairingServer.kt:471-486,569,574-581]** Race condition on `isListeningUdp` — unsynchronized check-then-act allows two concurrent UDP listeners to fight over port 8086. — *Suggested fix: Synchronize listener startup/teardown on a lock or single-threaded `Job` check.*
3. **[UfmApplication.kt:891-897 & PairingServer.kt:82-84]** Resource leak if `PairingServer.startSecure()` throws — `PairingServer.init` starts the UDP listener immediately, and `ensurePairingServerRunning()` never calls `server.stop()` in `catch`. — *Suggested fix: Move `startUdpListener()` out of `init` into `startSecure()`, or call `server.stop()` in `catch`.*
4. **[PairingServer.kt:57,201-207,300,328,334,383]** `activePin` is not thread-safe — mutated on caller thread and read/cleared on NanoHTTPD threads without `@Volatile`. — *Suggested fix: Mark `activePin` `@Volatile`.*
5. **[TvServerForegroundService.kt:189,227-244]** Synchronous `registerNetworkCallback()` on main thread in `onCreate()` — synchronous binder call to `system_server` risks ANR on slow TVs. — *Suggested fix: Dispatch registration to a background thread with a lifecycle guard.*
6. **[TvServerForegroundService.kt:190,202,217-225,236]** Unbounded raw `Thread` spawning in `revivePairingServerAsync()` — `onCreate`, `onStartCommand`, and `NetworkCallback.onAvailable` each spawn a new `Thread` without deduplication. — *Suggested fix: Use a single-thread executor or coalesced job.*
7. **[PairingManager.kt:463-487]** Lost-update race in `pingOrRediscoverDevice()` — `device.copy(lastIp = newIp)` can overwrite concurrent updates to `manuallyDisconnected` / `authToken`. — *Suggested fix: Re-fetch `getPairedDevice(device.deviceId)` before mutating `lastIp`.*
8. **[PairingDiscovery.kt:65-72,166-187 & PairingManager.kt:467-486]** Timeout budget overrun & `IOException` abort — `discoverDevices` doesn't shrink `soTimeout` per packet; `resolveDeviceIp` aborts remaining probes on non-timeout `IOException`; `pingOrRediscoverDevice` `.coerceAtLeast(400L)` can exceed `timeoutMs`. — *Suggested fix: Enforce remaining deadline in all loops and catch transient `IOException` per probe.*
9. **[DevicePairingActivity.kt:161-174]** Stale IP not refreshed in UI when `isOnline == device.isConnected`, and sequential 2s pings stall later devices. — *Suggested fix: Refresh adapter if `updated.lastIp != device.lastIp` as well, and parallelize pings with `async`.*
10. **[TvShareClient.kt:190-379,411-468]** Rediscovery retry missing from `openInputStream`, `installXapk`, `getXapkInstallStatus`, `isAdbEnabled`, `transferSettings`, and `getDownloadManagerStatus`. — *Suggested fix: Wrap all remaining non-streaming endpoints (and pre-stream `openInputStream`) with rediscovery retry.*
11. **[NetworkBrowserFragment.kt:1246]** `recyclerFiles` remains `View.GONE` after Retry succeeds — `recyclerFiles.visibility = View.GONE` is set on error, and never restored to `View.VISIBLE` in `loadDirectory()` / `submitAdapterList()`. — *Suggested fix: Restore `recyclerFiles.visibility = View.VISIBLE` when `loadDirectory()` succeeds or starts.*
12. **[LastLocationManager.kt:531,543,548,561-572]** Async `ioWriter` race on cold launch — `saveSession` / `clearSession` / `recordStorageBrowser` commit asynchronously while `TabbedBrowserActivity` / `StorageBrowserActivity` launches immediately and may read stale `SharedPreferences`. — *Suggested fix: Provide a synchronous `commit()` option when called from `resolveStartIntentAsync` on `Dispatchers.IO`.*
13. **[NetworkBrowserActivity.kt:1188 & NetworkBrowserFragment.kt:792]** `share` mutated on `Dispatchers.IO` during TV retry — creates a data race with main-thread reads (and `fileAdapter.share` in Fragment isn't updated). — *Suggested fix: Reassign `share` inside `withContext(Dispatchers.Main)`.*
14. **[SettingsActivity.kt:603-618,1029-1060]** Stale `txtTvBatteryGuidanceSubtitle` after returning from system battery settings — `onResume()` does not refresh the subtitle. — *Suggested fix: Refresh `txtTvBatteryGuidanceSubtitle` in `onResume()`.*
15. **[activity_network_browser_tv.xml:415-443 & fragment_network_browser_tv.xml:429-457]** D-pad focus gap when `layoutEmptyActions` appears on TV — when `recyclerFiles` is hidden, focus is not moved to `btnRetryConnection`. — *Suggested fix: Request focus on `btnRetryConnection` when `layoutEmptyActions` becomes visible on TV.*
16. **[TvConnectionFallbackTest.kt:28-35,66-111]** Unit tests short-circuit `resolveStartIntentAsync` via `manuallyDisconnected = true` (never exercising `tvTimeoutMs` / `pingOrRediscoverDevice`), and `PairingManager` in-memory `cachedDevices` is not reset between tests. — *Suggested fix: Add a `resetForTesting()` on `PairingManager` and test `manuallyDisconnected = false` against an unreachable loopback port.*

---

### 🟡 Minor
1. **[PairingDiscovery.kt:202]** Unsafe `as WifiManager` cast in `getBroadcastAddress()` (use `as? WifiManager`).
2. **[PairingDiscovery.kt:7,59,74,149,173 & PairingServer.kt:517,528,539]** Unused `delay` import in `PairingDiscovery.kt`; UDP string encode/decode should specify `Charsets.UTF_8`.
3. **[TvShareClient.kt:115,164,205-206,236,276,304,373]** Raw `Exception(...)` thrown instead of `IOException`; `openInputStream` reads `connection.responseCode` after `connection.disconnect()`.
4. **[TvServerForegroundService.kt:321-341]** Clear `wakeLock = null` and `wifiLock = null` in `finally` inside `releaseLocks()`.
5. **[PairingManager.kt:53-65]** Synchronize `getMyDeviceId()` first-run UUID initialization.
6. **[DevicePairingActivity.kt:136,332,368,490-494]** Avoid duplicate `refreshList()` on initial `onCreate` + `onResume`; dismiss `progressDialog` / `tvPairingDialog` in `onDestroy()`.
7. **[TabSessionManager.kt:211-249 & LastLocationManager.kt:554-558]** Parallelize TV reachability checks in `pruneUnreachableTvTabs` so multiple offline TVs don't exceed the outer 2s timeout sequentially.
8. **[LastLocationManager.kt:574-576]** Pass `EXTRA_TV_UNREACHABLE_REDIRECT` (or snackbar hint) when collapsing 2+ tabs down to 1 tab after pruning an offline TV tab.
9. **[NetworkBrowserActivity.kt:1178-1179]** Guard `::share.isInitialized` in `btnRetryConnection` click listener.
10. **[dialog_tv_battery_guidance_tv.xml:5-13,74-123]** Wrap dialog body in `ScrollView` for 720p TVs, use `minHeight="48dp"` instead of fixed `48dp` on buttons, and add `android:focusableInTouchMode="false"`.
11. **[TvBatteryOptimizationHelper.kt:37-43,79]** Post `btnDisableOpt.post { btnDisableOpt.requestFocus() }` after `dialog.show()`, and avoid calling `hasPairedDevices()` synchronously on the main thread if uncached.
12. **[fragment_network_browser_compact.xml:536-599]** Use `app:layout_constrainedWidth="true"` on `layoutEmpty` and stack compact buttons vertically or wrap cleanly in narrow Twin Window panes.
13. **[activity_settings_tv.xml:3120-3126]** Set `android:contentDescription="@null"` on decorative row icon in `cardTvBatteryGuidance` and fix XML indentation.

---

### 🔵 Suggestions
1. **[PairingDiscovery.kt]** Hook `DatagramSocket.close()` to coroutine cancellation via `coroutineContext[Job]?.invokeOnCompletion`.
2. **[TwinWindowActivity.kt:496,543]** Consider labelling `btnReturnMainMenu` as "Switch Storage" when `isTwinWindow == true` since `onExitToMainMenu` opens `showInPaneRootPicker(index)`.
3. **[TvBatteryOptimizationHelper.kt:54-59]** When `fromSettings == true` and already exempt, label `btnDisableOpt` as "Open Battery Settings".

---

## Checklist Coverage
- **Clean:** Flavour resource overrides (`foss`, `tv`, `amazon`, `google`), no `android.util.Log` in pure JUnit value classes, no blanket R8 wildcards, `UFMStandard` glass dialog styling (`bg_dialog_glass`, `R.style.UFM_Dialog`, `selector_tv_button_yellow`).
- **Had Findings:** Kotlin correctness (compile errors, thread safety), Coroutines (`runBlocking`, `GlobalScope`), Android lifecycle (`registerNetworkCallback`, `onResume` refresh), Fragment `recyclerFiles` visibility, and Unit Test coverage.

## Verdict
**Needs changes before merge** — fix the 4 Critical and 16 Major findings (and Minor items as appropriate), then run unit tests, builds, `translate_strings.py verify`, and `/securitycheck`.
