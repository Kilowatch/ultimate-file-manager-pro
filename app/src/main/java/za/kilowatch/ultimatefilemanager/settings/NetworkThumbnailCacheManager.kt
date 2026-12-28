package za.kilowatch.ultimatefilemanager.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import za.kilowatch.ultimatefilemanager.network.*
import za.kilowatch.ultimatefilemanager.network.DlnaShareClient
import za.kilowatch.ultimatefilemanager.util.ApkIconHelper
import za.kilowatch.ultimatefilemanager.util.GoRoLog
import za.kilowatch.ultimatefilemanager.viewer.DocumentThumbnailPolicy
import za.kilowatch.ultimatefilemanager.viewer.DocumentThumbnailRenderer
import za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter
import android.content.Intent
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

class NetworkThumbnailCacheManager(private val context: Context) {

    private val db = NetworkThumbnailDatabase.getInstance(context)

    companion object {
        /**
         * Global semaphore that caps simultaneous thumbnail extractions to 3.
         *
         * A permit must be acquired BEFORE opening any SMB/SFTP/FTP connection or
         * creating a MediaMetadataRetriever instance.  This has two effects:
         *   1. Memory: at most 3 native retriever buffers exist at any time, preventing
         *      the OOM / process-kill seen with large HDR video files.
         *   2. Connections: at most 3 dedicated SMB TCP sessions are opened for thumbnails,
         *      staying well below the typical home-NAS limit of 10-20 sessions.
         */
        private val extractionSemaphore = Semaphore(3)

        val VIDEO_EXTENSIONS = za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.VIDEO_EXTENSIONS

        /**
         * Containers where MediaMetadataRetriever is known to hang / OOM on HDR content
         * (MPEG-TS, BDMV, FLV, VOB).  On SMB we skip these entirely; on non-SMB shares
         * we still attempt the download-then-ThumbnailUtils path but skip the retriever.
         */
        private val SKIP_RETRIEVER_EXTENSIONS = setOf("ts", "m2ts", "mts", "flv", "vob")

        /** Max width/height for cached thumbnails. */
        private const val THUMB_MAX_PX = 512

        /** Timeout for a single retriever session (connect → probe → first sync frame). */
        private const val RETRIEVER_TIMEOUT_MS = 15_000L
    }

    private fun normalizePath(path: String): String {
        val clean = path.replace('\\', '/').trim()
        return if (clean.startsWith("/")) clean else "/$clean"
    }

    private fun resolveEffectiveShareAndPath(share: NetworkShare, path: String): Pair<NetworkShare, String> {
        if (share.type == ShareType.SMB && share.isServerMode) {
            val basePath = if (share.remotePath.isNotEmpty()) {
                share.remotePath
            } else {
                val trimmed = path.trimStart('/')
                if (trimmed.contains('/')) "/" + trimmed.substringBefore('/') else "/$trimmed"
            }
            val eff = share.copy(remotePath = basePath)
            val prefix = basePath.trimStart('/')
            val clean = path.trimStart('/')
            val sub = when {
                clean.startsWith("$prefix/") -> clean.removePrefix("$prefix/")
                clean == prefix -> ""
                else -> clean
            }
            return Pair(eff, sub)
        }
        return Pair(share, path)
    }

    /**
     * Main entry point for the adapter to get a thumbnail.
     * Tries cache first, then generates and caches if missing.
     */
    suspend fun getThumbnail(share: NetworkShare, networkFile: NetworkFile, force: Boolean = false): String? = withContext(Dispatchers.IO) {
        GoRoLog.d("UFM_CACHE", "🚀 [GoRo] getThumbnail entry: ${networkFile.path}")
        val cached = getCachedThumbnailPath(share.id, networkFile.path, force = force)
        if (cached != null) return@withContext cached

        return@withContext generateAndCache(share, networkFile, force = force)
    }

    private suspend fun openRemoteInputStream(effectiveShare: NetworkShare, effectivePath: String): InputStream =
        when (effectiveShare.type) {
            ShareType.SMB          -> SmbShareClient.openInputStream(effectiveShare, effectivePath, dedicated = false)
            ShareType.FTP          -> FtpShareClient.openInputStream(effectiveShare, effectivePath)
            ShareType.TV           -> TvShareClient.openInputStream(effectiveShare, effectivePath)
            ShareType.SFTP,
            ShareType.SCP          -> SshShareClient.openInputStream(effectiveShare, effectivePath)
            ShareType.ONEDRIVE     -> OnedriveShareClient.openInputStream(effectiveShare, effectivePath).first
            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(effectiveShare, effectivePath).first
            ShareType.DROPBOX      -> DropboxShareClient.openInputStream(effectiveShare, effectivePath).first
            ShareType.AWS_S3,
            ShareType.IDRIVE_E2    -> S3ShareClient.openInputStream(effectiveShare, effectivePath).first
            ShareType.WEBDAV       -> WebDavShareClient.openInputStream(effectiveShare, effectivePath).first
            ShareType.NFS          -> NfsShareClient.openInputStream(effectiveShare, effectivePath)
            ShareType.DLNA         -> DlnaShareClient.openInputStream(effectiveShare, effectivePath)
        }

    /**
     * Checks if a thumbnail already exists in the cache database and on disk.
     */
    suspend fun getCachedThumbnailPath(shareId: String, networkPath: String, force: Boolean = false): String? = withContext(Dispatchers.IO) {
        if (!force && !NetworkThumbnailPreferenceManager.isEnabled(context)) return@withContext null

        val fileName = networkPath.replace('\\', '/').trimEnd('/').substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (!force && FileViewerRouter.isDocumentThumbnailSupported(ext, fileName) &&
            !NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)) {
            return@withContext null
        }

        GoRoLog.d("UFM_CACHE", "🚀 [GoRo] Querying DB for: $networkPath")
        val normPath = normalizePath(networkPath)
        var entity = db.dao().get(shareId, normPath)
        if (entity == null && normPath != networkPath) {
            entity = db.dao().get(shareId, networkPath)
        }
        if (entity == null) {
            entity = db.dao().get(shareId, networkPath.trimStart('/'))
        }
        if (entity != null) {
            val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
            val file = File(cacheFolderPath, entity.localFileName)
            if (file.exists()) {
                GoRoLog.d("UFM_CACHE", "🚀 [GoRo] Cache hit for ${networkPath}")
                return@withContext file.absolutePath
            } else {
                // If it's in DB but not on disk, clean up DB
                db.dao().delete(shareId, entity.networkPath)
            }
        } else {
            val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
            val md = MessageDigest.getInstance("MD5")
            val input = shareId + normPath
            val hashBytes = md.digest(input.toByteArray())
            val hashName = hashBytes.joinToString("") { "%02x".format(it) } + ".webp"
            val destFile = File(cacheFolderPath, hashName)
            if (destFile.exists() && destFile.length() > 0) {
                return@withContext destFile.absolutePath
            }
        }
        return@withContext null
    }

    /**
     * Evicts a cached thumbnail from database and disk (e.g. after tags or cover art are updated).
     */
    suspend fun evictThumbnail(shareId: String, networkPath: String) = withContext(Dispatchers.IO) {
        val normPath = normalizePath(networkPath)
        val entity = db.dao().get(shareId, normPath)
            ?: db.dao().get(shareId, networkPath)
            ?: db.dao().get(shareId, networkPath.trimStart('/'))
        if (entity != null) {
            val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
            val file = File(cacheFolderPath, entity.localFileName)
            if (file.exists()) {
                file.delete()
            }
            db.dao().delete(shareId, entity.networkPath)
            GoRoLog.d("UFM_CACHE", "Evicted cached thumbnail for $networkPath")
        }
    }

    /**
     * Fast check for existing remote thumbnail file on disk.
     * Returns absolute path of cached .webp if present and non-empty.
     * Never executes on the main thread to prevent UI freezing and ANRs.
     */
    fun getExistingDiskThumbnail(share: NetworkShare, networkFile: NetworkFile): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return null
        }
        if (!NetworkThumbnailPreferenceManager.isEnabled(context)) return null
        val ext = networkFile.name.substringAfterLast('.', "").lowercase()
        if (FileViewerRouter.isDocumentThumbnailSupported(ext, networkFile.name) &&
            !NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)) {
            return null
        }
        try {
            val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
            val normPath = normalizePath(networkFile.path)
            val md = MessageDigest.getInstance("MD5")
            val input = share.id + normPath
            val hashBytes = md.digest(input.toByteArray())
            val hashName = hashBytes.joinToString("") { "%02x".format(it) } + ".webp"
            val destFile = File(cacheFolderPath, hashName)
            if (destFile.exists() && destFile.length() > 0) {
                return destFile.absolutePath
            }
        } catch (_: Exception) {}
        return null
    }

    /**
     * Pre-warms the in-memory thumbnail cache for an entire network folder using Room DB queries.
     */
    suspend fun warmCacheForFolder(shareId: String, parentFolder: String) = withContext(Dispatchers.IO) {
        try {
            val normFolder = normalizePath(parentFolder)
            val rawFolder = parentFolder.trimStart('/')
            val entries = (db.dao().getByParentFolder(shareId, normFolder) + db.dao().getByParentFolder(shareId, rawFolder)).distinctBy { it.localFileName }
            val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
            val docThumbEnabled = NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)
            for (entry in entries) {
                val entryName = entry.networkPath.replace('\\', '/').trimEnd('/').substringAfterLast('/')
                val entryExt = entryName.substringAfterLast('.', "").lowercase()
                if (!docThumbEnabled && FileViewerRouter.isDocumentThumbnailSupported(entryExt, entryName)) {
                    continue
                }
                val f = File(cacheFolderPath, entry.localFileName)
                if (f.exists() && f.length() > 0) {
                    za.kilowatch.ultimatefilemanager.network.NetworkFileAdapter.putCachedPath(entry.networkPath, f.absolutePath)
                }
            }
        } catch (_: Throwable) {}
    }

    /**
     * Pre-warms in-memory cache directly from the files in the directory.
     * Computes deterministic MD5 filenames and registers any existing .webp files in memory.
     */
    suspend fun warmCacheForFiles(share: NetworkShare, files: List<NetworkFile>) = withContext(Dispatchers.IO) {
        if (files.isEmpty() || !NetworkThumbnailPreferenceManager.isEnabled(context)) return@withContext
        try {
            val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
            val cacheFolder = File(cacheFolderPath)
            val md = MessageDigest.getInstance("MD5")
            val docThumbEnabled = NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context)
            for (file in files) {
                if (file.isDirectory) continue
                val fileExt = file.name.substringAfterLast('.', "").lowercase()
                if (!docThumbEnabled && FileViewerRouter.isDocumentThumbnailSupported(fileExt, file.name)) {
                    continue
                }
                val normPath = normalizePath(file.path)
                val input = share.id + normPath
                val hashBytes = md.digest(input.toByteArray())
                val hashName = hashBytes.joinToString("") { "%02x".format(it) } + ".webp"
                val f = File(cacheFolder, hashName)
                if (f.exists() && f.length() > 0) {
                    za.kilowatch.ultimatefilemanager.network.NetworkFileAdapter.putCachedPath(file.path, f.absolutePath)
                }
            }
        } catch (_: Throwable) {}
    }

    /**
     * Retrieves the stream and caches the thumbnail to disk.
     * Returns the absolute path of the generated cache file, or null if failed/limit reached.
     *
     * The global [extractionSemaphore] is acquired here — before any network connection is
     * opened — so that at most 2 extractions (and therefore 2 SMB connections) run at once.
     */
    suspend fun generateAndCache(
        share: NetworkShare,
        networkFile: NetworkFile,
        force: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        if (!force && !NetworkThumbnailPreferenceManager.isEnabled(context)) return@withContext null

        val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
        val cacheFolder = File(cacheFolderPath)
        if (!cacheFolder.exists()) {
            cacheFolder.mkdirs()
        }

        // 1. Check max size boundary
        val currentSize = db.dao().getTotalSizeBytes() ?: 0L
        val limitMb = NetworkThumbnailPreferenceManager.getCacheLimitMb(context)
        val limitBytes = limitMb * 1024L * 1024L
        if (currentSize >= limitBytes) {
            GoRoLog.w("UFM_CACHE", "Cache limit reached ($limitMb MB). Skipping generation.")
            return@withContext null
        }

        val ext = networkFile.name.substringAfterLast('.', "").lowercase()
        val isImage = ext in FileViewerRouter.IMAGE_EXTENSIONS
        val isVideo = ext in VIDEO_EXTENSIONS
        val isApk = ApkIconHelper.isApkOrBundle(ext)
        val isAudio = FileViewerRouter.isAudio(ext)
        val isDoc = FileViewerRouter.isDocumentThumbnailSupported(ext, networkFile.name) &&
            (force || NetworkThumbnailPreferenceManager.isDocumentThumbnailsEnabled(context))

        if (!isImage && !isVideo && !isApk && !isAudio && !isDoc) return@withContext null

        if (isDoc && !DocumentThumbnailPolicy.isHeadStreamableText(ext, networkFile.name) &&
            networkFile.size > DocumentThumbnailPolicy.MAX_REMOTE_BINARY_DOC_BYTES) {
            GoRoLog.d("UFM_CACHE", "Skipping remote binary document >20MB: ${networkFile.path} (${networkFile.size} bytes)")
            return@withContext null
        }

        // RClone: whole-file downloads are avoided when range reads work. When they do,
        // large/4K videos flow into the SMB-style random-access retriever below (no full
        // download). When range reads are NOT supported, keep skipping large/unknown videos
        // so thumbnail-only work never triggers a whole-file download.
        if (isVideo && za.kilowatch.ultimatefilemanager.network.RCloneShareClient.isRCloneShare(share)) {
            val rangeOk = za.kilowatch.ultimatefilemanager.network.RCloneShareClient.supportsRangeReads(share, networkFile.path, networkFile.size)
            if (!rangeOk) {
                val size = networkFile.size
                if (size <= 0L || size > 20 * 1024 * 1024L) {
                    return@withContext null
                }
            }
        }

        // Hash the combination of shareId and normalized network path to use as unique local filename
        val normPath = normalizePath(networkFile.path)
        val md = MessageDigest.getInstance("MD5")
        val input = share.id + normPath
        val hashBytes = md.digest(input.toByteArray())
        val hashName = hashBytes.joinToString("") { "%02x".format(it) } + ".webp"
        val destFile = File(cacheFolder, hashName)

        val isRaw = ext in za.kilowatch.ultimatefilemanager.viewer.FileViewerRouter.RAW_EXTENSIONS
        val tempFile = if (isVideo || isApk || isAudio) File(context.cacheDir, "temp_thumb_${System.currentTimeMillis()}.$ext") else null

        var finalBitmap: Bitmap? = null

        // ── Acquire semaphore BEFORE opening any network connection ────────────
        // This caps both simultaneous MediaMetadataRetriever instances (memory) and
        // simultaneous dedicated SMB TCP sessions (NAS connection limit).
        extractionSemaphore.withPermit {
            try {
                GoRoLog.d("UFM_CACHE", "Semaphore acquired for: ${networkFile.path}")
                GoRoLog.d("UFM_CACHE", "Generating thumbnail for: ${networkFile.path} on share: ${share.id}")

                val (effectiveShare, effectivePath) = resolveEffectiveShareAndPath(share, networkFile.path)

                val rCloneRangeOk = za.kilowatch.ultimatefilemanager.network.RCloneShareClient.isRCloneShare(effectiveShare) &&
                    za.kilowatch.ultimatefilemanager.network.RCloneShareClient.supportsRangeReads(effectiveShare, effectivePath, networkFile.size)
                val isRandomAccessCapable = effectiveShare.type in listOf(
                    ShareType.SMB, ShareType.SFTP, ShareType.SCP, ShareType.FTP, ShareType.NFS,
                    ShareType.GOOGLE_DRIVE, ShareType.ONEDRIVE, ShareType.DROPBOX,
                    ShareType.AWS_S3, ShareType.IDRIVE_E2, ShareType.DLNA, ShareType.WEBDAV
                ) || rCloneRangeOk
                val skipRetriever = ext in SKIP_RETRIEVER_EXTENSIONS

                if (isAudio) {
                    // Fast path for FLAC via stream (reads only initial metadata blocks)
                    if (ext == "flac") {
                        try {
                            val flacStream: InputStream = when (effectiveShare.type) {
                                ShareType.SMB          -> SmbShareClient.openInputStream(effectiveShare, effectivePath, dedicated = false)
                                ShareType.FTP          -> FtpShareClient.openInputStream(effectiveShare, effectivePath)
                                ShareType.TV           -> TvShareClient.openInputStream(effectiveShare, effectivePath)
                                ShareType.SFTP,
                                ShareType.SCP          -> SshShareClient.openInputStream(effectiveShare, effectivePath)
                                ShareType.ONEDRIVE     -> OnedriveShareClient.openInputStream(effectiveShare, effectivePath).first
                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openInputStream(effectiveShare, effectivePath).first
                                ShareType.DROPBOX      -> DropboxShareClient.openInputStream(effectiveShare, effectivePath).first
                                ShareType.AWS_S3,
                                ShareType.IDRIVE_E2    -> S3ShareClient.openInputStream(effectiveShare, effectivePath).first
                                ShareType.WEBDAV       -> WebDavShareClient.openInputStream(effectiveShare, effectivePath).first
                                ShareType.NFS          -> NfsShareClient.openInputStream(effectiveShare, effectivePath)
                                ShareType.DLNA         -> DlnaShareClient.openInputStream(effectiveShare, effectivePath)
                            }
                            flacStream.use { stream ->
                                val artBytes = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.extractFlacArtwork(stream)
                                if (artBytes != null && artBytes.isNotEmpty()) {
                                    val rawBmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.decodeSampledBitmap(artBytes, THUMB_MAX_PX)
                                    finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                }
                            }
                        } catch (e: Exception) {
                            GoRoLog.d("UFM_CACHE", "FLAC stream thumbnail extraction failed: ${e.message}")
                        }
                    }

                    // Random-access path for audio (MP3, M4A, etc. via MediaMetadataRetriever)
                    if (finalBitmap == null && isRandomAccessCapable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        var randomAccess: IRandomAccessFile? = null
                        var dataSource: RemoteMediaDataSource? = null
                        val retriever = android.media.MediaMetadataRetriever()
                        try {
                            randomAccess = when (effectiveShare.type) {
                                ShareType.SMB          -> SmbShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.SFTP,
                                ShareType.SCP          -> SshShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.FTP          -> FtpShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.DROPBOX      -> DropboxShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.AWS_S3,
                                ShareType.IDRIVE_E2    -> S3ShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.ONEDRIVE     -> OnedriveShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.NFS          -> NfsShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.DLNA         -> DlnaShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                ShareType.WEBDAV       -> WebDavShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                                else -> null
                            }
                            if (randomAccess != null) {
                                val ds = RemoteMediaDataSource(randomAccess)
                                dataSource = ds
                                withTimeout(RETRIEVER_TIMEOUT_MS) {
                                    try {
                                        retriever.setDataSource(ds)
                                        val picture = retriever.embeddedPicture
                                        if (picture != null && picture.isNotEmpty()) {
                                            val rawBmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.decodeSampledBitmap(picture, THUMB_MAX_PX)
                                            finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                        }
                                    } catch (oom: OutOfMemoryError) {
                                        finalBitmap = null
                                        System.gc()
                                    } catch (e: Exception) {
                                        GoRoLog.d("UFM_CACHE", "Audio MediaMetadataRetriever failed: ${e.message}")
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            GoRoLog.d("UFM_CACHE", "Remote Random Access audio thumbnail failed: ${e.message}")
                        } finally {
                            try { retriever.release() } catch (_: Exception) {}
                            try { dataSource?.close() } catch (_: Exception) {}
                            randomAccess?.close()
                        }
                    }
                }

                if (isVideo && isRandomAccessCapable && !skipRetriever && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    // ── Random-access path (SMB / SFTP / FTP / cloud) ─────────────────────
                    var randomAccess: IRandomAccessFile? = null
                    var dataSource: RemoteMediaDataSource? = null
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        randomAccess = when (effectiveShare.type) {
                            ShareType.SMB          -> SmbShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.SFTP,
                            ShareType.SCP          -> SshShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.FTP          -> FtpShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.DROPBOX      -> DropboxShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.AWS_S3,
                            ShareType.IDRIVE_E2    -> S3ShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.ONEDRIVE     -> OnedriveShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.NFS          -> NfsShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.DLNA         -> DlnaShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.WEBDAV       -> WebDavShareClient.openRandomAccessFile(effectiveShare, effectivePath) // redirects RClone to RCloneShareClient
                            else -> throw IllegalStateException("Unsupported RandomAccess ShareType")
                        }
                        val ds = RemoteMediaDataSource(randomAccess)
                        dataSource = ds

                        // Fix 2: 15-second timeout covers the entire retriever session
                        // (NTLM handshake + container probe + first-frame decode).
                        // TimeoutCancellationException is caught below and treated as a miss.
                        withTimeout(RETRIEVER_TIMEOUT_MS) {
                            // Fix 3: catch Throwable so OutOfMemoryError is handled gracefully.
                            try {
                                retriever.setDataSource(ds)
                                val durationUs = retriever.extractMetadata(
                                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                                )?.toLongOrNull()?.times(1000) ?: 0L
                                val pct = VideoThumbnailTimePreferenceManager.getPercent(context)
                                val timeUs = if (durationUs > 0) durationUs * pct / 100L else 0L
                                val rawFrame = retriever.getFrameAtTime(
                                    timeUs,
                                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                                )
                                // Fix 6: Downscale immediately — do NOT hold a full 4K frame in memory.
                                finalBitmap = rawFrame?.let { scaleBitmap(it) }
                            } catch (oom: OutOfMemoryError) {
                                GoRoLog.e("UFM_CACHE", "OOM decoding frame for ${networkFile.path} — nudging GC", oom)
                                finalBitmap = null
                                System.gc()
                            } catch (e: Exception) {
                                GoRoLog.e("UFM_CACHE", "MediaMetadataRetriever failed on remote data stream", e)
                            }
                        }
                    } catch (tce: TimeoutCancellationException) {
                        GoRoLog.w("UFM_CACHE", "Retriever timed out for ${networkFile.path} — skipping")
                    } catch (e: Exception) {
                        GoRoLog.e("UFM_CACHE", "Remote Random Access video thumbnail failed for ${networkFile.path}", e)
                    } finally {
                        try { retriever.release() } catch (_: Exception) {}
                        try { dataSource?.close() } catch (_: Exception) {}
                        randomAccess?.close()
                    }
                }

                if (isRaw && isRandomAccessCapable) {
                    // ── Random-access RAW/DNG embedded preview path (reads only TIFF header + preview) ──
                    var randomAccess: IRandomAccessFile? = null
                    try {
                        randomAccess = when (effectiveShare.type) {
                            ShareType.SMB          -> SmbShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.SFTP,
                            ShareType.SCP          -> SshShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.FTP          -> FtpShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.GOOGLE_DRIVE -> GoogleDriveShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.DROPBOX      -> DropboxShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.AWS_S3,
                            ShareType.IDRIVE_E2    -> S3ShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.ONEDRIVE     -> OnedriveShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.NFS          -> NfsShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.DLNA         -> DlnaShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            ShareType.WEBDAV       -> WebDavShareClient.openRandomAccessFile(effectiveShare, effectivePath)
                            else -> null
                        }
                        if (randomAccess != null) {
                            val seekable = za.kilowatch.ultimatefilemanager.viewer.DngDecodeHelper.fromIRandomAccessFile(randomAccess)
                            withTimeout(RETRIEVER_TIMEOUT_MS) {
                                val rawBmp = za.kilowatch.ultimatefilemanager.viewer.DngDecodeHelper.extractEmbeddedPreview(seekable, THUMB_MAX_PX)
                                finalBitmap = rawBmp?.let { scaleBitmap(it) }
                            }
                        }
                    } catch (e: Exception) {
                        GoRoLog.d("UFM_CACHE", "Remote random-access RAW preview failed for ${networkFile.path}: ${e.message}")
                    } finally {
                        try { randomAccess?.close() } catch (_: Exception) {}
                    }
                }

                if (isDoc) {
                    // ── Document & readable file first-page thumbnail path ────────────────
                    try {
                        if (DocumentThumbnailPolicy.isHeadStreamableText(ext, networkFile.name)) {
                            // Fast head-only stream path: read at most 64 KB and close immediately
                            val bytes = withTimeoutOrNull(RETRIEVER_TIMEOUT_MS) {
                                openRemoteInputStream(effectiveShare, effectivePath).use { stream ->
                                    val maxBytes = DocumentThumbnailPolicy.MAX_REMOTE_TEXT_BYTES
                                    val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
                                    val buf = ByteArray(8192)
                                    var totalRead = 0
                                    while (totalRead < maxBytes) {
                                        currentCoroutineContext().ensureActive()
                                        val toRead = minOf(buf.size, maxBytes - totalRead)
                                        val n = stream.read(buf, 0, toRead)
                                        if (n == -1) break
                                        out.write(buf, 0, n)
                                        totalRead += n
                                    }
                                    out.toByteArray()
                                }
                            }
                            if (bytes != null && bytes.isNotEmpty()) {
                                val rawBmp = DocumentThumbnailRenderer.renderFromTextBytes(
                                    bytes, networkFile.name, ext, THUMB_MAX_PX
                                )
                                finalBitmap = rawBmp?.let { scaleBitmap(it) }
                            }
                        } else {
                            // Bounded temp-file path for binary/ZIP documents (PDF, Office, EPUB, Visio, etc.)
                            val safeExt = ext.filter { it.isLetterOrDigit() }.ifEmpty { "bin" }
                            val docTempFile = File(
                                context.cacheDir,
                                "temp_doc_thumb_${System.currentTimeMillis()}_${System.nanoTime()}.$safeExt"
                            )
                            try {
                                val downloadedOk = withTimeoutOrNull(RETRIEVER_TIMEOUT_MS) {
                                    openRemoteInputStream(effectiveShare, effectivePath).use { stream ->
                                        var totalRead = 0L
                                        var exceeded = false
                                        FileOutputStream(docTempFile).use { fos ->
                                            val buf = ByteArray(65536)
                                            var n: Int
                                            while (stream.read(buf).also { n = it } != -1) {
                                                currentCoroutineContext().ensureActive()
                                                totalRead += n
                                                if (totalRead > DocumentThumbnailPolicy.MAX_REMOTE_BINARY_DOC_BYTES) {
                                                    exceeded = true
                                                    break
                                                }
                                                fos.write(buf, 0, n)
                                            }
                                        }
                                        !exceeded && totalRead > 0L
                                    }
                                } ?: false

                                if (downloadedOk) {
                                    val rawBmp = DocumentThumbnailRenderer.renderFromFile(
                                        docTempFile, ext, THUMB_MAX_PX, displayName = networkFile.name
                                    )
                                    finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                }
                            } finally {
                                if (docTempFile.exists()) docTempFile.delete()
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (oom: OutOfMemoryError) {
                        GoRoLog.w("UFM_CACHE", "OOM rendering document thumbnail for ${networkFile.path}: ${oom.message}")
                        finalBitmap = null
                    } catch (e: Exception) {
                        GoRoLog.d("UFM_CACHE", "Failed to render remote document thumbnail for ${networkFile.path}: ${e.message}")
                    }
                } else if (finalBitmap == null) {
                    // ── Stream / download path ─────────────────────────────────────────────
                    try {
                        val inputStream: InputStream = openRemoteInputStream(effectiveShare, effectivePath)

                        inputStream.use { stream: InputStream ->
                            if (isRaw) {
                                // Disk-backed temp-file fallback for stream-only shares or RAWs without an embedded TIFF preview.
                                // Capped at 40 MB on Mobile and 20 MB on Android TV; falls back to generic RAW icon if exceeded.
                                val isTv = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                                val rawLimit = if (isTv) 20L * 1024 * 1024 else 40L * 1024 * 1024
                                if (networkFile.size <= 0L || networkFile.size <= rawLimit) {
                                    val rawTempFile = File(context.cacheDir, "temp_raw_thumb_${System.nanoTime()}.$ext")
                                    try {
                                        var totalRead = 0L
                                        var exceeded = false
                                        FileOutputStream(rawTempFile).use { fos ->
                                            val buf = ByteArray(65536)
                                            var n: Int
                                            while (stream.read(buf).also { n = it } != -1) {
                                                totalRead += n
                                                if (totalRead > rawLimit) {
                                                    exceeded = true
                                                    break
                                                }
                                                fos.write(buf, 0, n)
                                            }
                                        }
                                        if (!exceeded && totalRead > 0L) {
                                            val rawBmp = za.kilowatch.ultimatefilemanager.viewer.DngDecodeHelper.decodeForThumbnail(
                                                context, rawTempFile, null, THUMB_MAX_PX
                                            )
                                            finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                        }
                                    } finally {
                                        if (rawTempFile.exists()) rawTempFile.delete()
                                    }
                                }
                            } else if (isImage) {
                                // Read the complete image (up to 5 MB) for reliable decode.
                                // A partial-read strategy does not work for JPEG: BitmapFactory
                                // returns a non-null but incomplete bitmap from truncated data,
                                // so the fallback path would never trigger.
                                val maxImageSize = 5 * 1024 * 1024
                                val data = ByteArray(256 * 1024)
                                val buffer = ByteArrayOutputStream()
                                var totalRead = 0
                                var bytesRead: Int
                                while (stream.read(data, 0, data.size).also { bytesRead = it } != -1) {
                                    buffer.write(data, 0, bytesRead)
                                    totalRead += bytesRead
                                    if (totalRead > maxImageSize) break
                                }
                                val imageBytes = buffer.toByteArray()
                                if (ext == "jxl") {
                                    val rawBmp = decodeJxlBitmap(imageBytes)
                                    finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                } else if (ext == "avif") {
                                    val rawBmp = decodeAvifBitmap(imageBytes)
                                    finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                } else {
                                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, options)
                                    val sampledOptions = BitmapFactory.Options().apply {
                                        inSampleSize = calculateInSampleSize(options, THUMB_MAX_PX, THUMB_MAX_PX)
                                    }
                                    finalBitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, sampledOptions)
                                    if (finalBitmap == null) {
                                        val exifBmp = try {
                                            val exif = android.media.ExifInterface(java.io.ByteArrayInputStream(imageBytes))
                                            exif.thumbnailBitmap ?: exif.thumbnailBytes?.let { bytes ->
                                                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                                                val sampledOpts = BitmapFactory.Options().apply {
                                                    inSampleSize = calculateInSampleSize(opts, THUMB_MAX_PX, THUMB_MAX_PX)
                                                }
                                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sampledOpts)
                                            }
                                        } catch (_: Exception) { null }
                                        val rawBmp = exifBmp ?: decodeAvifBitmap(imageBytes)
                                        finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                    }
                                }

                            } else if (tempFile != null) {
                                // Video, APK, or Audio: download into a temp file
                                FileOutputStream(tempFile).use { fos: FileOutputStream ->
                                    val data = ByteArray(16384)
                                    var totalRead = 0
                                    var bytesRead: Int
                                    // 50 MB limit for APKs; 5 MB for audio; 10 MB for non-random-access video fallback
                                    val limitSize = if (isApk) 50 * 1024 * 1024 else if (isAudio) 5 * 1024 * 1024 else 10 * 1024 * 1024
                                    while (stream.read(data, 0, data.size).also { bytesRead = it } != -1) {
                                        fos.write(data, 0, bytesRead)
                                        totalRead += bytesRead
                                        if (totalRead > limitSize) break
                                    }
                                }

                                if (isAudio) {
                                    if (ext == "flac") {
                                        val artBytes = try {
                                            tempFile.inputStream().use { za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.extractFlacArtwork(it) }
                                        } catch (_: Exception) { null }
                                        if (artBytes != null && artBytes.isNotEmpty()) {
                                            val rawBmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.decodeSampledBitmap(artBytes, THUMB_MAX_PX)
                                            finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                        }
                                    }
                                    if (finalBitmap == null) {
                                        val tags = za.kilowatch.ultimatefilemanager.audio.AudioTagManager.readTags(context, tempFile)
                                        val artBytes = tags?.artworkBytes
                                        if (artBytes != null && artBytes.isNotEmpty()) {
                                            val rawBmp = za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.decodeSampledBitmap(artBytes, THUMB_MAX_PX)
                                            finalBitmap = rawBmp?.let { scaleBitmap(it) }
                                        }
                                    }
                                } else if (isApk) {
                                    val drawable = ApkIconHelper.resolveIcon(context, tempFile)
                                    if (drawable != null) {
                                        finalBitmap = Bitmap.createBitmap(
                                            drawable.intrinsicWidth.coerceIn(1, THUMB_MAX_PX),
                                            drawable.intrinsicHeight.coerceIn(1, THUMB_MAX_PX),
                                            Bitmap.Config.ARGB_8888
                                        )
                                        val canvas = android.graphics.Canvas(finalBitmap!!)
                                        drawable.setBounds(0, 0, canvas.width, canvas.height)
                                        drawable.draw(canvas)
                                    }
                                } else if (isVideo) {
                                    val pct = VideoThumbnailTimePreferenceManager.getPercent(context)
                                    var extractedFrame: Bitmap? = za.kilowatch.ultimatefilemanager.media.FFmpegThumbnailHelper.extractVideoFrame(
                                        tempFile.absolutePath,
                                        pct,
                                        THUMB_MAX_PX,
                                        THUMB_MAX_PX
                                    )

                                    if (extractedFrame == null) {
                                        extractedFrame = try {
                                            val localRetriever = android.media.MediaMetadataRetriever()
                                            try {
                                                localRetriever.setDataSource(tempFile.absolutePath)
                                                val durationMs = localRetriever.extractMetadata(
                                                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
                                                )?.toLongOrNull() ?: 0L
                                                val timeUs = if (durationMs > 0) durationMs * 1000L * pct / 100L else 0L
                                                localRetriever.getFrameAtTime(timeUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                            } finally {
                                                localRetriever.release()
                                            }
                                        } catch (_: Exception) {
                                            null
                                        }
                                    }

                                    finalBitmap = extractedFrame?.let { scaleBitmap(it) }
                                }
                            }
                        }
                    } catch (oom: OutOfMemoryError) {
                        GoRoLog.w("UFM_CACHE", "OOM decoding thumbnail for ${networkFile.path}: ${oom.message}")
                        finalBitmap = null
                    } catch (e: Exception) {
                        GoRoLog.e("UFM_CACHE", "Failed to fetch/decode ${networkFile.path}", e)
                    }
                }
            } finally {
                tempFile?.delete()
                GoRoLog.d("UFM_CACHE", "Semaphore released for: ${networkFile.path}")
            }
        } // ── end semaphore.withPermit ──────────────────────────────────────────

        if (isAudio && finalBitmap == null) {
            za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.markNoArt(networkFile.path)
        }

        if (finalBitmap != null) {
            try {
                FileOutputStream(destFile).use { out: FileOutputStream ->
                    finalBitmap?.compress(Bitmap.CompressFormat.WEBP, 80, out)
                }

                if (isAudio) {
                    za.kilowatch.ultimatefilemanager.audio.AudioCoverHelper.putCachedArt(networkFile.path, finalBitmap!!)
                }

                // Add to DB
                val rawParent = if (networkFile.path.contains("/")) {
                    networkFile.path.substringBeforeLast("/", "")
                } else {
                    ""
                }
                val parentFolder = if (rawParent.isNotEmpty()) normalizePath(rawParent) else ""
                val entity = NetworkThumbnailEntity(
                    shareId = share.id,
                    networkPath = networkFile.path,
                    localFileName = hashName,
                    sizeBytes = destFile.length(),
                    parentFolder = parentFolder
                )
                db.dao().insert(entity)

                GoRoLog.d("UFM_CACHE", "Successfully cached thumb: ${destFile.name}")

                // Broadcast so UI adapters can refresh if they are listening
                try {
                    val intent = Intent("za.kilowatch.ultimatefilemanager.ACTION_NETWORK_THUMBNAIL_CREATED")
                    intent.putExtra("shareId", share.id)
                    intent.putExtra("networkPath", networkFile.path)
                    intent.putExtra("localPath", destFile.absolutePath)
                    context.sendBroadcast(intent)
                } catch (broadcastEx: Exception) {
                    GoRoLog.w("UFM_CACHE", "Failed to send thumbnail-created broadcast: ${broadcastEx.message}")
                }

                return@withContext destFile.absolutePath
            } catch (e: Exception) {
                GoRoLog.e("UFM_CACHE", "Failed to write cache file", e)
                destFile.delete()
            }
        } else {
            GoRoLog.w("UFM_CACHE", "Final bitmap was null for ${networkFile.path}")
        }

        return@withContext null
    }

    /**
     * Fix 6: Scale a bitmap down so neither dimension exceeds [THUMB_MAX_PX].
     * Returns the original bitmap unchanged if it is already within bounds
     * (so the caller can detect equality and skip recycling the original).
     */
    private fun scaleBitmap(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= THUMB_MAX_PX && h <= THUMB_MAX_PX) return src
        val scale = THUMB_MAX_PX.toFloat() / maxOf(w, h)
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val (height: Int, width: Int) = options.outHeight to options.outWidth
        var inSampleSize = 1

        if (height > reqHeight || width > reqWidth) {
            val halfHeight: Int = height / 2
            val halfWidth: Int = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun decodeJxlBitmap(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        return try {
            com.awxkee.jxlcoder.JxlCoder.decodeSampled(bytes, THUMB_MAX_PX, THUMB_MAX_PX)
        } catch (e: Throwable) {
            GoRoLog.e("UFM_CACHE", "Failed to decode JXL bitmap", e)
            null
        }
    }

    private fun decodeAvifBitmap(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                return android.graphics.ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (t: Throwable) {
                GoRoLog.e("UFM_CACHE", "System ImageDecoder failed for AVIF thumbnail, falling back to HeifCoder", t)
            }
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        return try {
            com.radzivon.bartoshyk.avif.coder.HeifCoder().decodeSampled(
                bytes, THUMB_MAX_PX, THUMB_MAX_PX,
                com.radzivon.bartoshyk.avif.coder.PreferredColorConfig.RGBA_8888
            )
        } catch (e: Throwable) {
            GoRoLog.e("UFM_CACHE", "Failed to decode AVIF bitmap with HeifCoder", e)
            null
        }
    }

    /**
     * Cleans up database entries for the current folder that no longer exist,
     * and deletes their physical cache files.
     */
    suspend fun pruneStaleThumbnails(share: NetworkShare, currentFiles: List<NetworkFile>) = withContext(Dispatchers.IO) {
        if (currentFiles.isEmpty()) return@withContext

        val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
        val cacheFolder = File(cacheFolderPath)

        // Use the first file to determine the parent folder
        val firstFile = currentFiles.first()
        val remoteFolder = if (firstFile.path.contains("/")) {
            firstFile.path.substringBeforeLast("/", "")
        } else {
            "" // Root
        }

        val currentRemotePaths = currentFiles.map { it.path }.toSet()
        val cachedEntries = db.dao().getByParentFolder(share.id, remoteFolder)

        for (entry in cachedEntries) {
            if (!currentRemotePaths.contains(entry.networkPath)) {
                // File deleted remotely, erase cache and DB entry
                val f = File(cacheFolder, entry.localFileName)
                if (f.exists()) f.delete()
                db.dao().delete(share.id, entry.networkPath)
                GoRoLog.d("UFM_CACHE", "Pruned stale thumb: ${entry.localFileName}")
            }
        }
    }

    /**
     * Returns the total usage of cached thumbnails in bytes.
     */
    suspend fun getCurrentCacheSize(): Long = withContext(Dispatchers.IO) {
        return@withContext db.dao().getTotalSizeBytes() ?: 0L
    }

    /**
     * Deletes all cached remote thumbnails from disk and clears the database.
     */
    suspend fun clearAllCache() = withContext(Dispatchers.IO) {
        db.dao().deleteAll()

        val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
        if (cacheFolderPath.isNotEmpty()) {
            val cacheFolder = File(cacheFolderPath)
            if (cacheFolder.exists() && cacheFolder.isDirectory) {
                cacheFolder.listFiles()?.forEach { file: File ->
                    if (file.name.endsWith(".webp")) file.delete()
                }
            }
        }
        GoRoLog.i("UFM_CACHE", "Cache cleared completely.")
    }

    /**
     * Deletes cached thumbnail for a single path from disk and database.
     */
    suspend fun clearCacheForPath(shareId: String, path: String) = withContext(Dispatchers.IO) {
        val entity = db.dao().get(shareId, path)
        if (entity != null) {
            val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
            val file = File(cacheFolderPath, entity.localFileName)
            if (file.exists()) {
                file.delete()
            }
            db.dao().delete(shareId, path)
        }
    }

    /**
     * Deletes all cached remote thumbnails under a folder path from disk and database.
     */
    suspend fun clearCacheForFolder(shareId: String, folderPath: String) = withContext(Dispatchers.IO) {
        val prefix = if (folderPath.endsWith("/")) "$folderPath%" else "$folderPath/%"
        val entities = db.dao().getUnderFolder(shareId, folderPath, prefix)
        val cacheFolderPath = NetworkThumbnailPreferenceManager.getCachePath(context)
        for (entity in entities) {
            val file = File(cacheFolderPath, entity.localFileName)
            if (file.exists()) {
                file.delete()
            }
        }
        db.dao().deleteUnderFolder(shareId, folderPath, prefix)
    }

    /**
     * Deletes all cached remote thumbnails for selection from disk and database.
     */
    suspend fun clearCacheForSelection(shareId: String, selectedItems: List<za.kilowatch.ultimatefilemanager.network.NetworkFile>) = withContext(Dispatchers.IO) {
        for (item in selectedItems) {
            if (item.isDirectory) {
                clearCacheForFolder(shareId, item.path)
            } else {
                clearCacheForPath(shareId, item.path)
            }
        }
    }
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
class RemoteMediaDataSource(
    private val randomAccess: IRandomAccessFile
) : android.media.MediaDataSource() {

    // 256 KB sliding read-ahead buffer to coalesce hundreds of tiny MediaMetadataRetriever
    // container-probing reads (8B, 16B, 64B) into single network calls.
    private val WINDOW_SIZE = 256 * 1024
    private var windowBuffer = ByteArray(WINDOW_SIZE)
    private var winStart = -1L
    private var winEnd = -1L

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        synchronized(this) {
            return try {
                val totalFileSize = randomAccess.size
                if (totalFileSize > 0L && position >= totalFileSize) return -1
                val bytesToRead = minOf(size.toLong(), if (totalFileSize > 0L) totalFileSize - position else size.toLong()).toInt()
                if (bytesToRead <= 0) return 0

                // 1. Fast path: fulfill from sliding window
                if (position in winStart until winEnd) {
                    val available = (winEnd - position).toInt()
                    val toCopy = minOf(bytesToRead, available, buffer.size - offset)
                    if (toCopy > 0) {
                        System.arraycopy(windowBuffer, (position - winStart).toInt(), buffer, offset, toCopy)
                        return toCopy
                    }
                }

                // 2. Window miss: fetch at least WINDOW_SIZE from randomAccess
                val fetchLen = if (totalFileSize > 0L) {
                    minOf(maxOf(WINDOW_SIZE.toLong(), bytesToRead.toLong()), totalFileSize - position).toInt()
                } else {
                    maxOf(WINDOW_SIZE, bytesToRead)
                }
                if (fetchLen <= 0) return -1

                if (windowBuffer.size < fetchLen) {
                    windowBuffer = ByteArray(fetchLen)
                }

                val readCount = randomAccess.read(position, windowBuffer, fetchLen)
                if (readCount <= 0) return -1

                winStart = position
                winEnd = position + readCount

                val toCopy = minOf(bytesToRead, readCount, buffer.size - offset)
                if (toCopy > 0) {
                    System.arraycopy(windowBuffer, 0, buffer, offset, toCopy)
                    return toCopy
                }
                -1
            } catch (e: Exception) {
                GoRoLog.w("UFM_CACHE", "readAt error at pos=$position size=$size: ${e.message}")
                -1
            }
        }
    }

    override fun getSize(): Long = randomAccess.size

    override fun close() {
        randomAccess.close()
    }
}
