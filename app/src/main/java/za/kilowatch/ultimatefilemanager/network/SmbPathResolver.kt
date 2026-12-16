package za.kilowatch.ultimatefilemanager.network

/**
 * Pure Kotlin helper that resolves an effective [NetworkShare] and relative file/directory
 * path for SMB server-mode shares, SMB share-mode shares, and all other network protocols.
 *
 * Normalizes Windows backslashes (`\`), handles `"/"` root overrides cleanly, performs
 * case-insensitive SMB share-name prefix matching, prevents double-stripping, and prevents
 * file paths from collapsing to empty strings.
 *
 * Pure Kotlin (no android.util.Log) so plain-JUnit tests exercise it directly.
 */
object SmbPathResolver {

    data class ResolvedNetworkTarget(
        val share: NetworkShare,
        val filePath: String
    )

    /**
     * Resolves a remote file path against [share] and an optional [shareRootOverride]
     * (such as `EXTRA_REMOTE_PATH` / `QueueItem.remotePath`, which holds the navigated SMB
     * share root like `"/ShareName"` rather than the file path itself).
     */
    fun resolve(
        share: NetworkShare,
        shareRootOverride: String?,
        filePath: String
    ): ResolvedNetworkTarget {
        val trimmedFile = filePath.trim()
        if (share.type != ShareType.SMB) {
            return ResolvedNetworkTarget(share, trimmedFile)
        }

        val normalizedFile = trimmedFile.replace('\\', '/')
        val cleanFile = normalizedFile.trimStart('/')
        if (!share.isServerMode) {
            val basePrefix = share.remotePath.replace('\\', '/').trim().trim('/').substringBefore('/')
            val rel = if (basePrefix.isNotEmpty() && cleanFile.startsWith("$basePrefix/", ignoreCase = true)) {
                cleanFile.substring(basePrefix.length + 1)
            } else {
                cleanFile
            }
            return ResolvedNetworkTarget(share, rel)
        }

        val normalizedOverride = shareRootOverride
            ?.replace('\\', '/')
            ?.trim()
            ?.trim('/')
            ?.substringBefore('/')
            ?.takeIf { it.isNotEmpty() }

        val normalizedShareRemote = share.remotePath
            .replace('\\', '/')
            .trim()
            .trim('/')
            .substringBefore('/')
            .takeIf { it.isNotEmpty() }

        val shareName = normalizedOverride
            ?: normalizedShareRemote
            ?: if (cleanFile.contains('/')) cleanFile.substringBefore('/').takeIf { it.isNotEmpty() } else null

        if (shareName.isNullOrEmpty()) {
            return ResolvedNetworkTarget(share, cleanFile)
        }

        val effectiveBasePath = "/$shareName"
        val effectiveShare = if (share.remotePath == effectiveBasePath) {
            share
        } else {
            share.copy(remotePath = effectiveBasePath)
        }

        val relativeFile = if (cleanFile.startsWith("$shareName/", ignoreCase = true)) {
            cleanFile.substring(shareName.length + 1)
        } else {
            cleanFile
        }

        return ResolvedNetworkTarget(effectiveShare, relativeFile)
    }

    /**
     * Resolves the parent directory of [filePath] for companion subtitle scanning / directory
     * listings. For SMB server-mode files sitting directly in the share root (e.g.
     * `"/ShareName/movie.mp4"`), returns `filePath = ""` with `share.remotePath = "/ShareName"`.
     */
    fun resolveParentDirectory(
        share: NetworkShare,
        shareRootOverride: String?,
        filePath: String
    ): ResolvedNetworkTarget {
        val resolved = resolve(share, shareRootOverride, filePath)
        val normalized = resolved.filePath.replace('\\', '/').trimEnd('/')
        val parentDir = when {
            normalized.isEmpty() -> if (share.type == ShareType.SMB) "" else "/"
            !normalized.contains('/') -> if (share.type == ShareType.SMB) "" else "/"
            else -> {
                val before = normalized.substringBeforeLast('/')
                if (share.type == ShareType.SMB) {
                    before.trimStart('/')
                } else {
                    before.ifEmpty { "/" }
                }
            }
        }
        return ResolvedNetworkTarget(resolved.share, parentDir)
    }
}
