package za.kilowatch.ultimatefilemanager.download

import com.google.gson.Gson
import za.kilowatch.ultimatefilemanager.storage.VaultCrypto
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Encrypts and decrypts per-download HTTP headers & Basic Auth credentials via AndroidKeyStore
 * AES-256-GCM ([VaultCrypto]), sanitizes against CRLF header injection, redacts sensitive values
 * for UI/logs, and strips sensitive headers on cross-origin redirects.
 */
object DownloadCredentialStore {

    private val gson = Gson()

    private val SENSITIVE_HEADER_NAMES = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "x-api-key",
        "x-auth-token"
    )

    data class HttpRequestHeaders(
        val userAgent: String? = null,
        val referer: String? = null,
        val cookie: String? = null,
        val basicAuthUser: String? = null,
        val basicAuthPassword: String? = null,
        val customHeaders: Map<String, String> = emptyMap()
    ) {
        fun isEmpty(): Boolean {
            return userAgent.isNullOrBlank() &&
                referer.isNullOrBlank() &&
                cookie.isNullOrBlank() &&
                basicAuthUser.isNullOrBlank() &&
                basicAuthPassword.isNullOrBlank() &&
                customHeaders.isEmpty()
        }
    }

    fun encryptHeaders(headers: HttpRequestHeaders?): String? {
        if (headers == null || headers.isEmpty()) return null
        return try {
            val json = gson.toJson(headers)
            VaultCrypto.encryptString(json)
        } catch (_: Exception) {
            null
        }
    }

    fun decryptHeaders(encryptedBlob: String?): HttpRequestHeaders {
        if (encryptedBlob.isNullOrBlank()) return HttpRequestHeaders()
        return try {
            val json = VaultCrypto.decryptString(encryptedBlob)
            gson.fromJson(json, HttpRequestHeaders::class.java) ?: HttpRequestHeaders()
        } catch (_: Exception) {
            HttpRequestHeaders()
        }
    }

    /**
     * Parses multi-line `Header-Name: value` text into a sanitized map.
     */
    fun parseCustomHeadersText(rawText: String?): Map<String, String> {
        if (rawText.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (line in rawText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val colon = trimmed.indexOf(':')
            if (colon <= 0) continue
            val name = sanitizeHeaderComponent(trimmed.substring(0, colon))
            val value = sanitizeHeaderComponent(trimmed.substring(colon + 1))
            if (name.isNotEmpty() && !name.equals("Range", ignoreCase = true)) {
                result[name] = value
            }
        }
        return result
    }

    /**
     * Builds the outgoing HTTP header map for a request.
     * Strips sensitive credentials (`Authorization`, `Cookie`, etc.) on cross-origin redirects.
     */
    fun buildEffectiveHeaders(
        headers: HttpRequestHeaders,
        defaultUserAgent: String = DownloadPreferencesManager.UA_DEFAULT,
        isCrossOriginRedirect: Boolean = false
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()

        val effectiveUa = sanitizeHeaderComponent(headers.userAgent ?: "")
            .ifBlank { sanitizeHeaderComponent(defaultUserAgent) }
            .ifBlank { DownloadPreferencesManager.UA_DEFAULT }
        out["User-Agent"] = effectiveUa

        headers.referer?.let { ref ->
            val clean = sanitizeHeaderComponent(ref)
            if (clean.isNotEmpty()) out["Referer"] = clean
        }

        if (!isCrossOriginRedirect) {
            headers.cookie?.let { cookie ->
                val clean = sanitizeHeaderComponent(cookie)
                if (clean.isNotEmpty()) out["Cookie"] = clean
            }
            if (!headers.basicAuthUser.isNullOrEmpty() || !headers.basicAuthPassword.isNullOrEmpty()) {
                val user = sanitizeHeaderComponent(headers.basicAuthUser ?: "")
                val pass = sanitizeHeaderComponent(headers.basicAuthPassword ?: "")
                val encoded = Base64.getEncoder().encodeToString("$user:$pass".toByteArray(StandardCharsets.UTF_8))
                out["Authorization"] = "Basic $encoded"
            }
        }

        for ((rawKey, rawVal) in headers.customHeaders) {
            val key = sanitizeHeaderComponent(rawKey)
            val value = sanitizeHeaderComponent(rawVal)
            if (key.isEmpty() || key.equals("Range", ignoreCase = true)) continue
            if (isCrossOriginRedirect && SENSITIVE_HEADER_NAMES.contains(key.lowercase())) continue
            out[key] = value
        }

        return out
    }

    /**
     * Checks whether two URLs share the exact same scheme, host (case-insensitive), and effective port.
     */
    fun isSameOrigin(urlA: String, urlB: String): Boolean {
        return try {
            val a = URL(urlA)
            val b = URL(urlB)
            val portA = if (a.port != -1) a.port else a.defaultPort
            val portB = if (b.port != -1) b.port else b.defaultPort
            a.protocol.equals(b.protocol, ignoreCase = true) &&
                a.host.equals(b.host, ignoreCase = true) &&
                portA == portB
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns a non-sensitive summary suitable for UI display (never leaks passwords or cookies).
     */
    fun redactedSummary(headers: HttpRequestHeaders): String {
        val parts = mutableListOf<String>()
        if (!headers.userAgent.isNullOrBlank()) parts.add("Custom UA")
        if (!headers.referer.isNullOrBlank()) parts.add("Referer")
        if (!headers.cookie.isNullOrBlank()) parts.add("Cookie (••••)")
        if (!headers.basicAuthUser.isNullOrBlank()) parts.add("Basic Auth (${headers.basicAuthUser})")
        if (headers.customHeaders.isNotEmpty()) parts.add("${headers.customHeaders.size} custom header(s)")
        return if (parts.isEmpty()) "None" else parts.joinToString(" • ")
    }

    private fun sanitizeHeaderComponent(value: String): String {
        return value.replace("\r", "").replace("\n", "").trim()
    }
}
