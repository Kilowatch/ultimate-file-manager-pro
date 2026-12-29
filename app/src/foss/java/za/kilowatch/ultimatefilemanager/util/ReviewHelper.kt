package za.kilowatch.ultimatefilemanager.util

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import za.kilowatch.ultimatefilemanager.BuildConfig
import za.kilowatch.ultimatefilemanager.R

/**
 * FOSS build override for ReviewHelper.
 *
 * Google Play In-App Review is not available in the FOSS build.
 * Redirects the user to the F-Droid store details page for the FOSS package
 * once [BuildConfig.FDROID_RATING_ENABLED] is enabled.
 */
object ReviewHelper {

    /** Launches the F-Droid store page (or shows a coming-soon message until published). */
    fun launchInAppReview(activity: Activity) {
        if (!BuildConfig.FDROID_RATING_ENABLED) {
            Toast.makeText(activity, R.string.rating_unavailable_fdroid_msg, Toast.LENGTH_LONG).show()
            return
        }
        redirectToPlayStore(activity)
    }

    /** Opens the app's details page in the F-Droid app or browser. */
    fun redirectToPlayStore(activity: Activity) {
        if (!BuildConfig.FDROID_RATING_ENABLED) {
            Toast.makeText(activity, R.string.rating_unavailable_fdroid_msg, Toast.LENGTH_LONG).show()
            return
        }
        val packageName = activity.packageName
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/$packageName")).apply {
                setPackage("org.fdroid.fdroid")
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/$packageName")))
            } catch (_: android.content.ActivityNotFoundException) {
                Toast.makeText(activity, R.string.rating_unavailable_fdroid_msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** No-op — Amazon Appstore is not used in the FOSS build. */
    fun launchAmazonReview(activity: Activity) { /* no-op */ }
}
