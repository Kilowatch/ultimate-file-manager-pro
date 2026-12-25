package za.kilowatch.ultimatefilemanager.storage

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.view.View
import android.widget.Spinner
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Lifecycle-aware observer that detects live storage mount/unmount and USB attach/detach events
 * while an Activity is started, debouncing rapid bursts before invoking [onStorageChanged].
 */
class StorageVolumeChangeObserver(
    context: Context,
    private val debounceMs: Long = 400L,
    private val onStorageChanged: () -> Unit
) : DefaultLifecycleObserver {

    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isStarted = false
    private var receiverRegistered = false
    private var storageVolumeCallback: Any? = null

    private val pendingNotify = Runnable {
        if (isStarted) {
            onStorageChanged()
        }
    }

    private val storageEventReceiver = StorageEventReceiver().apply {
        onStorageChanged = { scheduleNotify() }
    }

    private fun scheduleNotify() {
        mainHandler.removeCallbacks(pendingNotify)
        mainHandler.postDelayed(pendingNotify, debounceMs)
    }

    override fun onStart(owner: LifecycleOwner) {
        isStarted = true
        if (!receiverRegistered) {
            runCatching {
                StorageEventReceiver.register(appContext, storageEventReceiver)
                receiverRegistered = true
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageVolumeCallback == null) {
            runCatching {
                val sm = appContext.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                    ?: return@runCatching
                val callback = object : StorageManager.StorageVolumeCallback() {
                    override fun onStateChanged(volume: StorageVolume) {
                        scheduleNotify()
                    }
                }
                sm.registerStorageVolumeCallback(ContextCompat.getMainExecutor(appContext), callback)
                storageVolumeCallback = callback
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        isStarted = false
        mainHandler.removeCallbacks(pendingNotify)
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(storageEventReceiver) }
            receiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageVolumeCallback != null) {
            runCatching {
                val sm = appContext.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
                val cb = storageVolumeCallback as? StorageManager.StorageVolumeCallback
                if (sm != null && cb != null) {
                    sm.unregisterStorageVolumeCallback(cb)
                }
            }
            storageVolumeCallback = null
        }
    }
}

/**
 * Shared UI helper for showing/hiding storage location selector dropdowns cleanly across
 * Mobile and Android TV, handling open-popup dismissal, accessibility exclusion, and
 * Android TV D-pad focus handoff.
 */
object StorageDropdownUiHelper {

    /**
     * Defensively dismisses an open Spinner dropdown popup if one is showing, and clears focus.
     */
    fun dismissSpinnerPopupSafely(spinner: Spinner) {
        runCatching {
            var clazz: Class<*>? = spinner.javaClass
            while (clazz != null) {
                val popupField = runCatching { clazz.getDeclaredField("mPopup") }.getOrNull()
                if (popupField != null) {
                    popupField.isAccessible = true
                    val popup = popupField.get(spinner)
                    if (popup != null) {
                        val isShowing = runCatching {
                            popup.javaClass.getMethod("isShowing").invoke(popup) as? Boolean
                        }.getOrNull() ?: true
                        if (isShowing) {
                            popup.javaClass.getMethod("dismiss").invoke(popup)
                        }
                    }
                    break
                }
                clazz = clazz.superclass
            }
        }
        spinner.clearFocus()
    }

    /**
     * Applies visibility, interactivity, accessibility, and TV D-pad focus continuity to a
     * storage dropdown [spinner] and its wrapper [container].
     */
    fun applyDropdownVisibility(
        container: View,
        spinner: Spinner,
        visible: Boolean,
        isTv: Boolean,
        fallbackFocusTarget: View? = null
    ) {
        if (!visible) {
            val wasVisible = container.visibility == View.VISIBLE
            if (spinner.hasFocus() || container.hasFocus()) {
                fallbackFocusTarget?.takeIf { it.isShown && it.isFocusable }?.requestFocus()
            }
            if (wasVisible || spinner.hasFocus()) {
                dismissSpinnerPopupSafely(spinner)
            }
            spinner.isFocusable = false
            spinner.isFocusableInTouchMode = false
            spinner.isClickable = false
            spinner.isEnabled = false
            container.visibility = View.GONE
            container.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            container.visibility = View.VISIBLE
            container.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            spinner.isEnabled = true
            spinner.isClickable = true
            spinner.isFocusable = isTv
            spinner.isFocusableInTouchMode = false
        }
    }
}
