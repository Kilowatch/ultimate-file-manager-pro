package za.kilowatch.ultimatefilemanager.util

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.StringRes
import za.kilowatch.ultimatefilemanager.R

/**
 * Defensive Activity launcher that prevents [ActivityNotFoundException] and
 * [SecurityException] crashes when starting Activities across build flavours.
 *
 * Pure launch flow lives in [launchSafely] (free of `android.util.Log` and `Toast`)
 * so unit tests can exercise resolution checks and exception handling directly.
 */
object SafeActivityLauncher {

    private const val TAG = "SafeActivityLauncher"
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun launchSafely(
        canResolve: () -> Boolean,
        launch: () -> Unit,
        onUnavailable: (Throwable?) -> Unit = {}
    ): Boolean {
        if (!canResolve()) {
            onUnavailable(null)
            return false
        }
        return try {
            launch()
            true
        } catch (e: ActivityNotFoundException) {
            onUnavailable(e)
            false
        } catch (e: SecurityException) {
            onUnavailable(e)
            false
        }
    }

    private fun hasActivityContext(context: Context): Boolean {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return true
            current = current.baseContext
        }
        return current is Activity
    }

    private fun showUnavailableToast(context: Context, @StringRes messageResId: Int) {
        val appCtx = context.applicationContext ?: context
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(appCtx, messageResId, Toast.LENGTH_SHORT).show()
        } else {
            mainHandler.post {
                Toast.makeText(appCtx, messageResId, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun shouldPreCheckResolution(context: Context, intent: Intent): Boolean {
        // On Android 11+ (API 30+), PackageManager.resolveActivity() filters external/implicit
        // intents unless declared in <queries>. Restrict pre-checking to same-package explicit
        // intents; rely on try/catch for external or implicit intents.
        return intent.component?.packageName == context.packageName
    }

    fun startActivitySafely(
        context: Context,
        intent: Intent,
        @StringRes fallbackMessageResId: Int = R.string.error_screen_unavailable
    ): Boolean {
        val launchIntent = if (hasActivityContext(context)) {
            intent
        } else {
            Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchSafely(
            canResolve = {
                !shouldPreCheckResolution(context, launchIntent) ||
                    launchIntent.resolveActivity(context.packageManager) != null
            },
            launch = { context.startActivity(launchIntent) },
            onUnavailable = { error ->
                Log.w(
                    TAG,
                    "Unable to launch activity component=${launchIntent.component?.flattenToShortString()} action=${launchIntent.action}",
                    error
                )
                showUnavailableToast(context, fallbackMessageResId)
            }
        )
    }

    fun launchForResultSafely(
        context: Context,
        launcher: ActivityResultLauncher<Intent>,
        intent: Intent,
        @StringRes fallbackMessageResId: Int = R.string.error_screen_unavailable
    ): Boolean {
        return launchSafely(
            canResolve = {
                !shouldPreCheckResolution(context, intent) ||
                    intent.resolveActivity(context.packageManager) != null
            },
            launch = { launcher.launch(intent) },
            onUnavailable = { error ->
                Log.w(
                    TAG,
                    "Unable to launch activity for result component=${intent.component?.flattenToShortString()} action=${intent.action}",
                    error
                )
                showUnavailableToast(context, fallbackMessageResId)
            }
        )
    }
}

fun Context.startActivitySafely(
    intent: Intent,
    @StringRes fallbackMessageResId: Int = R.string.error_screen_unavailable
): Boolean = SafeActivityLauncher.startActivitySafely(this, intent, fallbackMessageResId)
