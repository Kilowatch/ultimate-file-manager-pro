package za.kilowatch.ultimatefilemanager.download

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import za.kilowatch.ultimatefilemanager.R
import za.kilowatch.ultimatefilemanager.settings.LocaleHelper

/**
 * Transparent, no-history Smart Link Router (1DM-style) targeted by `HttpDownloadInterceptAlias`.
 *
 * When UFM is enabled and set as the Default Browser:
 * - Downloadable HTTP/HTTPS links (APK, ZIP, PDF, MP4, ISO, non-HTML MIME types, download query hints)
 *   and Share intents ("Download with UFM") are routed immediately to [DownloadManagerActivity].
 * - Normal web pages are forwarded transparently to the user's chosen fallback browser
 *   (e.g., Samsung Internet, Chrome, Firefox) with strict loop protection and zero UI flash.
 */
class HttpLinkRouterActivity : Activity() {

    companion object {
        private const val TAG = "HttpLinkRouter"
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        routeIntent(intent)
        finish()
    }

    private fun routeIntent(incoming: Intent?) {
        if (incoming == null) return

        // 1. "Download with UFM" from the Android Share sheet
        if (incoming.action == Intent.ACTION_SEND) {
            val forward = Intent(this, DownloadManagerActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = incoming.type ?: "text/plain"
                incoming.getStringExtra(Intent.EXTRA_TEXT)?.let { putExtra(Intent.EXTRA_TEXT, it) }
                incoming.getStringExtra(Intent.EXTRA_SUBJECT)?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
                clipData = incoming.clipData
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(forward)
            return
        }

        // 2. HTTP/HTTPS ACTION_VIEW link (direct tap in WhatsApp, browser, or external app)
        val uri = incoming.data ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return

        val rawUrl = uri.toString()
        if (!HttpDownloadUrlExtractor.isValidHttpUrl(rawUrl)) {
            Toast.makeText(this, R.string.download_intercept_invalid_url, Toast.LENGTH_SHORT).show()
            return
        }

        // If user disabled interception, forward to fallback browser transparently
        if (!HttpDownloadInterceptManager.isEnabled(this)) {
            forwardToFallbackBrowser(uri)
            return
        }

        // Decide: downloadable file -> UFM Download Manager, normal web page -> Fallback Browser
        if (HttpDownloadUrlExtractor.isDownloadableUrl(rawUrl, incoming.type)) {
            val downloadIntent = Intent(this, DownloadManagerActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = uri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            startActivity(downloadIntent)
        } else {
            if (!forwardToFallbackBrowser(uri)) {
                Toast.makeText(this, R.string.download_intercept_no_other_browser, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Forwards [uri] to the user's chosen fallback browser (strictly excluding UFM itself
     * to guarantee no infinite redirect loop). Returns `true` if a browser was launched.
     */
    private fun forwardToFallbackBrowser(uri: Uri): Boolean {
        val preferred = HttpDownloadInterceptManager.resolveFallbackBrowser(this)
        val candidates = buildList {
            if (preferred != null && preferred.packageName != packageName) {
                add(preferred.packageName)
            }
            for (browser in HttpDownloadInterceptManager.getInstalledBrowsers(this@HttpLinkRouterActivity)) {
                if (browser.packageName != packageName && browser.packageName !in this) {
                    add(browser.packageName)
                }
            }
        }

        for (targetPkg in candidates) {
            val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                setPackage(targetPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                startActivity(browserIntent)
                return true
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "Fallback browser $targetPkg could not handle URI, trying next", e)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException launching fallback browser $targetPkg", e)
            }
        }

        return false
    }
}
