package za.kilowatch.ultimatefilemanager

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import za.kilowatch.ultimatefilemanager.onboarding.WelcomeActivity
import za.kilowatch.ultimatefilemanager.storage.StorageBrowserActivity
import za.kilowatch.ultimatefilemanager.storage.TwinWindowActivity
import za.kilowatch.ultimatefilemanager.settings.FontSizeHelper
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper

/**
 * Main Activity — serves as a routing entry point.
 * Checks if onboarding is complete:
 *   - No → redirects to WelcomeActivity
 *   - Yes → redirects to StorageBrowserActivity
 */
class MainActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        za.kilowatch.ultimatefilemanager.settings.ThemeHelper.applyTheme(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val onboardingComplete = za.kilowatch.ultimatefilemanager.onboarding.PolicyAcceptanceManager.isOnboardingComplete(this)

        if (onboardingComplete) {
            val startScreenId = za.kilowatch.ultimatefilemanager.settings.DefaultStartScreenPreferenceManager.getStartScreenId(this)
            if (startScreenId == za.kilowatch.ultimatefilemanager.settings.DefaultStartScreenPreferenceManager.ID_LAST_OPENED) {
                lifecycleScope.launch {
                    val destination = za.kilowatch.ultimatefilemanager.storage.LastLocationManager.resolveStartIntentAsync(this@MainActivity)
                    if (!isFinishing && !isDestroyed) {
                        launchDestination(destination)
                    }
                }
                return
            }
            val isDefaultTwinWindow = za.kilowatch.ultimatefilemanager.settings.TwinWindowPreferenceManager.isDefaultStartup(this)
            val destination = if (isDefaultTwinWindow || startScreenId == za.kilowatch.ultimatefilemanager.settings.DefaultStartScreenPreferenceManager.ID_TWIN_WINDOW) {
                Intent(this, TwinWindowActivity::class.java).also {
                    it.putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_PATH,
                        android.os.Environment.getExternalStorageDirectory().absolutePath)
                    it.putExtra(TwinWindowActivity.EXTRA_TOP_LOCAL_LABEL,
                        getString(R.string.storage_internal))
                }
            } else {
                Intent(this, StorageBrowserActivity::class.java)
            }
            launchDestination(destination)
        } else {
            launchDestination(Intent(this, WelcomeActivity::class.java))
        }
    }

    private fun launchDestination(destination: Intent) {
        if (destination.component?.className == StorageBrowserActivity::class.java.name ||
            destination.component?.className == WelcomeActivity::class.java.name
        ) {
            destination.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(destination)
        } else {
            val mainIntent = Intent(this, StorageBrowserActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivities(arrayOf(mainIntent, destination))
        }
        finish()
    }
}