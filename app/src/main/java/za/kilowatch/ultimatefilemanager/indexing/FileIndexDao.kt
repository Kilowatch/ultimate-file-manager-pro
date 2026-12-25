package za.kilowatch.ultimatefilemanager.indexing

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for [FileIndex].
 * DB v2: isDeleted removed — all deletes are hard deletes.
 */
@Dao
@JvmSuppressWildcards
interface FileIndexDao {

    // ============ INSERT ============

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(fileIndex: FileIndex): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(fileIndices: List<FileIndex>): List<Long>

    // ============ UPDATE ============

    @Update
    suspend fun update(fileIndex: FileIndex): Int

    @Update
    suspend fun updateAll(fileIndices: List<FileIndex>): Int

    // ============ DELETE ============

    /** Hard-delete a single entry by path. */
    @Query("DELETE FROM file_index WHERE path = :path")
    suspend fun deleteByPath(path: String): Int

    /** Hard-delete multiple entries by paths. */
    @Query("DELETE FROM file_index WHERE path IN (:paths)")
    suspend fun deleteByPaths(paths: List<String>): Int

    /** Hard-delete all entries whose path starts with [pathPrefix]. Used for folder deletes. */
    @Query("DELETE FROM file_index WHERE path = :pathPrefix OR path LIKE :pathPrefix || '/%'")
    suspend fun deleteByPathPrefix(pathPrefix: String): Int

    /** Hard-delete all entries for a storage device. */
    @Query("DELETE FROM file_index WHERE storageId = :storageId")
    suspend fun deleteByStorageId(storageId: String): Int

    /** Hard-delete everything. */
    @Query("DELETE FROM file_index")
    suspend fun deleteAll(): Int

    @Delete
    suspend fun delete(fileIndex: FileIndex): Int

    // ============ SEARCH & QUERY ============

    @Query("SELECT * FROM file_index WHERE path = :path")
    suspend fun getByPath(path: String): FileIndex?

    /** All paths for a storage — used by deletion reconcile to find stale entries. */
    @Query("SELECT path FROM file_index WHERE storageId = :storageId")
    suspend fun getAllPathsForStorage(storageId: String): List<String>

    @Query("SELECT path FROM file_index WHERE path = :pathPrefix OR path LIKE :pathPrefix || '/%'")
    suspend fun getPathsByPrefix(pathPrefix: String): List<String>

    /** All files (debug viewer). */
    @Query("SELECT * FROM file_index ORDER BY id DESC LIMIT :limit")
    suspend fun getAll(limit: Int = 1000): List<FileIndex>

    @Query("SELECT * FROM file_index WHERE hash = :hash AND hash != ''")
    suspend fun getByHash(hash: String): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE filename LIKE :pattern
        AND storageId LIKE :storageId
        ORDER BY lastModified DESC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun searchByFilename(
        pattern: String,
        storageId: String,
        limit: Int,
        offset: Int
    ): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE extension = :extension
        AND storageId LIKE :storageId
        ORDER BY lastModified DESC
        LIMIT :limit
    """)
    suspend fun searchByExtension(
        extension: String,
        storageId: String,
        limit: Int
    ): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE mimeType LIKE :mimePattern
        AND storageId LIKE :storageId
        ORDER BY lastModified DESC
        LIMIT :limit
    """)
    suspend fun searchByMimeType(
        mimePattern: String,
        storageId: String,
        limit: Int
    ): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE folderPath = :folderPath
        ORDER BY isDirectory DESC, filename ASC
    """)
    suspend fun getFilesInFolder(folderPath: String): List<FileIndex>

    @Query("SELECT COUNT(*) FROM file_index WHERE folderPath = :folderPath")
    suspend fun getFileCountInFolder(folderPath: String): Int

    @Query("""
        SELECT SUM(size)
        FROM file_index
        WHERE isDirectory = 0
          AND (:storageId = '' OR storageId = :storageId)
          AND isHidden = 0
          AND filename NOT LIKE '.%'
          AND (
              folderPath = :folderPath COLLATE NOCASE
              OR folderPath = :folderPath || '/' COLLATE NOCASE
              OR folderPath LIKE :folderPath || '/%' COLLATE NOCASE
          )
    """)
    suspend fun getFolderTotalSize(storageId: String, folderPath: String): Long?

    /**
     * Storage Usage Bars: aggregates indexed FILE sizes under [parentPath], grouped by the
     * immediate child segment. For a direct file the segment is the file name (1 row);
     * for a folder it is the folder name (sum of all descendant files).
     * [globPrefix] must be the GLOB-escaped parent path followed by a slash and a star wildcard (GLOB is case-sensitive, like Android filesystems).
     * [prefixLen] is parentPath.length + 2 (1-based start of the child segment).
     */
    @Query("""
        SELECT substr(path, :prefixLen, instr(substr(path, :prefixLen) || '/', '/') - 1) AS childName,
               COALESCE(SUM(size), 0) AS totalSize,
               COUNT(*) AS fileCount
        FROM file_index
        WHERE storageId = :storageId
          AND isDirectory = 0
          AND path GLOB :globPrefix
        GROUP BY childName
    """)
    suspend fun getChildUsage(storageId: String, globPrefix: String, prefixLen: Int): List<ChildUsageRow>
    @Query("SELECT path FROM file_index WHERE folderPath = :folderPath")
    suspend fun getIndexedPathsInFolder(folderPath: String): List<String>

    @Query("SELECT path FROM file_index WHERE path IN (:paths)")
    suspend fun getIndexedPaths(paths: List<String>): List<String>

    @Query("""
        SELECT * FROM file_index
        WHERE folderPath = :folderPath
        ORDER BY isDirectory DESC, filename ASC
    """)
    fun getFilesInFolderFlow(folderPath: String): Flow<List<FileIndex>>

    @Query("""
        SELECT * FROM file_index
        WHERE size >= :minSize AND size <= :maxSize
        AND storageId = :storageId
        ORDER BY size DESC
        LIMIT :limit
    """)
    suspend fun getFilesBySize(
        minSize: Long,
        maxSize: Long,
        storageId: String,
        limit: Int
    ): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE hash = :hash AND size = :size AND hash != ''
          AND LOWER(filename) != '.nomedia'
        ORDER BY storageId, path
    """)
    suspend fun getDuplicates(hash: String, size: Long): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE lastModified >= :sinceTimestamp
        AND storageId = :storageId
        ORDER BY lastModified DESC
        LIMIT :limit
    """)
    suspend fun getRecentlyModified(
        sinceTimestamp: Long,
        storageId: String,
        limit: Int
    ): List<FileIndex>

    /**
     * Fast query to get top recently modified files across all indexed storages.
     * Uses idx_lastModified index for instant retrieval.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0 AND isHidden = 0 AND filename NOT LIKE '.%'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        ORDER BY lastModified DESC
        LIMIT :limit
    """)
    suspend fun getTopRecentlyModifiedFiles(limit: Int): List<FileIndex>


    @Query("""
        SELECT * FROM file_index
        WHERE indexedAt >= :sinceTimestamp
        AND storageId = :storageId
        ORDER BY indexedAt DESC
        LIMIT :limit
    """)
    suspend fun getRecentlyIndexed(
        sinceTimestamp: Long,
        storageId: String,
        limit: Int
    ): List<FileIndex>

    // ============ FTS SEARCH ============

    /**
     * Fast FTS4-backed filename search.
     * Results are ranked: exact filename match first, then by recency.
     * Only works when storage is indexed.
     */
    @Query("""
        SELECT fi.* FROM file_index fi
        INNER JOIN file_index_fts fts ON fi.rowid = fts.rowid
        WHERE file_index_fts MATCH :ftsQuery
        AND fi.storageId LIKE :storageId
        ORDER BY
            CASE WHEN fi.filename = :exactName THEN 0 ELSE 1 END,
            fi.lastModified DESC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun searchFts(
        ftsQuery: String,
        storageId: String,
        exactName: String,
        limit: Int,
        offset: Int
    ): List<FileIndex>

    /**
     * Folder-scoped FTS search — limits results to a subtree.
     */
    @Query("""
        SELECT fi.* FROM file_index fi
        INNER JOIN file_index_fts fts ON fi.rowid = fts.rowid
        WHERE file_index_fts MATCH :ftsQuery
        AND fi.folderPath LIKE :folderPrefix
        AND fi.storageId LIKE :storageId
        ORDER BY fi.lastModified DESC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun searchFtsInFolder(
        ftsQuery: String,
        folderPrefix: String,
        storageId: String,
        limit: Int,
        offset: Int
    ): List<FileIndex>

    /**
     * Fully-filtered search driven by [SearchQueryParser].
     * Any null parameter is ignored (acts as no filter for that column).
     * Falls back to regular indexed columns — does NOT require FTS.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE (:namePattern IS NULL OR filename LIKE :namePattern ESCAPE '\')
        AND (:extension IS NULL OR extension = :extension)
        AND (:mimePrefix IS NULL OR mimeType LIKE :mimePrefix)
        AND (:minSize IS NULL OR size >= :minSize)
        AND (:maxSize IS NULL OR size <= :maxSize)
        AND (:sinceDate IS NULL OR lastModified >= :sinceDate)
        AND (:folderPrefix IS NULL OR folderPath LIKE :folderPrefix)
        AND storageId LIKE :storageId
        ORDER BY
            CASE WHEN filename = :exactName THEN 0 ELSE 1 END,
            lastModified DESC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun searchFiltered(
        namePattern: String?,
        extension: String?,
        mimePrefix: String?,
        minSize: Long?,
        maxSize: Long?,
        sinceDate: Long?,
        folderPrefix: String?,
        storageId: String,
        exactName: String,
        limit: Int,
        offset: Int
    ): List<FileIndex>

    /**
     * Literal filename substring search for special-character terms.
     * [pattern] is an already-escaped `%...%` LIKE pattern (the wildcards
     * `%`, `_` and the escape char `\` are escaped), matched case-insensitively
     * (ASCII) via `ESCAPE '\'`. Used by FileSearchEngine.searchSmart when the
     * plain-text term is not FTS-safe.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE filename LIKE :pattern ESCAPE '\'
        AND storageId LIKE :storageId
        AND (:folderPrefix IS NULL OR folderPath LIKE :folderPrefix)
        ORDER BY
            CASE WHEN filename = :exactName THEN 0 ELSE 1 END,
            lastModified DESC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun searchByFilenameLiteral(
        pattern: String,
        storageId: String,
        folderPrefix: String?,
        exactName: String,
        limit: Int,
        offset: Int
    ): List<FileIndex>

    // ============ ANALYTICS ============

    @Query("""
        SELECT storageId, SUM(size) as totalSize
        FROM file_index
        WHERE isDirectory = 0
        GROUP BY storageId
    """)
    suspend fun getStorageUsageByDevice(): List<StorageUsage>

    @Query("""
        SELECT extension, COUNT(*) as fileCount, SUM(size) as totalSize
        FROM file_index
        WHERE isDirectory = 0 AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        GROUP BY extension
        ORDER BY totalSize DESC
    """)
    suspend fun getStorageUsageByType(storageId: String): List<FileTypeUsage>

    @Query("""
        SELECT mimeType as extension, COUNT(*) as fileCount, SUM(size) as totalSize
        FROM file_index
        WHERE isDirectory = 0 AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        GROUP BY mimeType
        ORDER BY totalSize DESC
    """)
    suspend fun getStorageUsageByMimeType(storageId: String): List<FileTypeUsage>

    @Query("SELECT COUNT(*) FROM file_index WHERE storageId = :storageId")
    suspend fun getFileCountByStorage(storageId: String): Long

    // ============ CHANGE DETECTION ============

    @Query("""
        SELECT * FROM file_index
        WHERE lastScannedAt < :beforeTimestamp
        AND storageId = :storageId
        LIMIT :limit
    """)
    suspend fun getFilesNeedingRescan(
        beforeTimestamp: Long,
        storageId: String,
        limit: Int
    ): List<FileIndex>

    // ============ STATISTICS ============

    @Query("""
        SELECT COUNT(*) as totalFiles,
               SUM(size) as totalSize,
               COUNT(DISTINCT storageId) as deviceCount
        FROM file_index
    """)
    suspend fun getIndexStats(): IndexStats?

    @Query("SELECT COUNT(*) FROM file_index")
    suspend fun getTotalIndexEntries(): Long

    @Query("""
        SELECT * FROM file_index
        WHERE storageId = :storageId AND isDirectory = 0
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        ORDER BY size DESC
        LIMIT :limit
    """)
    suspend fun getLargestFiles(storageId: String, limit: Int): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0 
          AND (:storageId = '' OR storageId = :storageId)
          AND size >= :minSize
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (
              folderPath = :folderPath COLLATE NOCASE
              OR folderPath = :folderPath || '/' COLLATE NOCASE
              OR folderPath LIKE :folderPath || '/%' COLLATE NOCASE
          )
        ORDER BY size DESC
        LIMIT :limit
    """)
    suspend fun getLargestFilesForFolder(
        storageId: String,
        folderPath: String,
        minSize: Long = 10L * 1024 * 1024,
        limit: Int = 500
    ): List<FileIndex>

    // ============ ANALYZER — FOLDER USAGE ============

    @Query("""
        SELECT folderPath, SUM(size) as totalSize, COUNT(*) as fileCount
        FROM file_index
        WHERE isDirectory = 0 AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        GROUP BY folderPath
        ORDER BY totalSize DESC
        LIMIT :limit
    """)
    suspend fun getTopFoldersBySize(storageId: String, limit: Int = 50): List<FolderUsage>

    // ============ ANALYZER — DUPLICATES ============

    /**
     * Returns all hash groups that have more than one file (potential duplicates).
     * Only considers files with a non-empty hash.
     */
    @Query("""
        SELECT hash, COUNT(*) as fileCount, SUM(size) as totalSize
        FROM file_index
        WHERE hash != '' AND isDirectory = 0 AND storageId = :storageId
          AND LOWER(filename) != '.nomedia'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        GROUP BY hash
        HAVING fileCount > 1
        ORDER BY totalSize DESC
        LIMIT :limit
    """)
    suspend fun getDuplicateGroups(storageId: String, limit: Int = 200): List<DuplicateGroupSummary>

    @Query("""
        SELECT * FROM file_index
        WHERE hash = :hash AND isDirectory = 0 AND storageId = :storageId
          AND LOWER(filename) != '.nomedia'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        ORDER BY path ASC
    """)
    suspend fun getFilesForHash(hash: String, storageId: String): List<FileIndex>

    /**
     * Batch variant: fetches all candidate files for a list of quick-hashes in one query.
     * Used by the two-phase duplicate-detection pipeline to avoid N+1 calls.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE hash IN (:hashes) AND hash != '' AND isDirectory = 0 AND (:storageId = '' OR storageId = :storageId)
          AND LOWER(filename) != '.nomedia'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        ORDER BY hash, path ASC
    """)
    suspend fun getFilesForHashes(hashes: List<String>, storageId: String): List<FileIndex>

    /**
     * Folder-scoped variant: returns hash groups that have at least one file in [folderPath] or its subfolders,
     * and have more than one file total across the storage.
     */
    @Query("""
        SELECT hash, COUNT(*) as fileCount, SUM(size) as totalSize
        FROM file_index
        WHERE hash != '' AND isDirectory = 0 
          AND (:storageId = '' OR storageId = :storageId)
          AND LOWER(filename) != '.nomedia'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND hash IN (
              SELECT DISTINCT hash FROM file_index
              WHERE (:storageId = '' OR storageId = :storageId) 
                AND isDirectory = 0 AND hash != ''
                AND LOWER(filename) != '.nomedia'
                AND path NOT LIKE '%/.UFM_Recyclebin/%'
                AND path NOT LIKE '%/.UFM_Recyclebin'
                AND (
                    folderPath = :folderPath COLLATE NOCASE
                    OR folderPath = :folderPath || '/' COLLATE NOCASE
                    OR folderPath LIKE :folderPath || '/%' COLLATE NOCASE
                )
          )
        GROUP BY hash
        HAVING fileCount > 1
        ORDER BY totalSize DESC
        LIMIT :limit
    """)
    suspend fun getDuplicateGroupsForFolder(storageId: String, folderPath: String, limit: Int = 500): List<DuplicateGroupSummary>




    /**
     * Folder-scoped batch variant: fetches candidate files for hashes inside [folderPath] or its subfolders.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE hash IN (:hashes) AND hash != '' AND isDirectory = 0 AND storageId = :storageId
          AND LOWER(filename) != '.nomedia'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (folderPath = :folderPath OR folderPath LIKE :folderPath || '/%')
        ORDER BY hash, path ASC
    """)
    suspend fun getFilesForHashesInFolder(hashes: List<String>, storageId: String, folderPath: String): List<FileIndex>

    /**
     * Fetches only files that share an exact (size, filename) pair with at least one other file
     * on [storageId] (excluding recycle bin and .nomedia marker files), avoiding loading non-duplicate rows into memory.
     */
    @Query("""
        SELECT f.* FROM file_index f
        INNER JOIN (
            SELECT size, filename FROM file_index
            WHERE isDirectory = 0 AND storageId = :storageId
              AND LOWER(filename) != '.nomedia'
              AND path NOT LIKE '%/.UFM_Recyclebin/%'
              AND path NOT LIKE '%/.UFM_Recyclebin'
            GROUP BY size, filename
            HAVING COUNT(*) > 1
        ) d ON f.size = d.size AND f.filename = d.filename
        WHERE f.isDirectory = 0 AND f.storageId = :storageId
          AND LOWER(f.filename) != '.nomedia'
          AND f.path NOT LIKE '%/.UFM_Recyclebin/%'
          AND f.path NOT LIKE '%/.UFM_Recyclebin'
        ORDER BY f.size DESC, f.path ASC
    """)
    suspend fun getSizeNameDuplicateCandidates(storageId: String): List<FileIndex>

    /**
     * Fetches indexed image files on [storageId] (excluding recycle bin and .nomedia) for Perceptual Similarity.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0 AND storageId = :storageId
          AND LOWER(filename) != '.nomedia'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (mimeType LIKE 'image/%' OR LOWER(extension) IN ('jpg','jpeg','png','webp','bmp','heic','heif','gif'))
        ORDER BY size DESC, path ASC
    """)
    suspend fun getImageFilesForStorage(storageId: String): List<FileIndex>

    /**
     * Fetches indexed image files inside [folderPath] or its subfolders on [storageId].
     */
    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0 AND storageId = :storageId
          AND LOWER(filename) != '.nomedia'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (folderPath = :folderPath OR folderPath LIKE :folderPath || '/%')
          AND (mimeType LIKE 'image/%' OR LOWER(extension) IN ('jpg','jpeg','png','webp','bmp','heic','heif','gif'))
        ORDER BY size DESC, path ASC
    """)
    suspend fun getImageFilesInFolder(storageId: String, folderPath: String): List<FileIndex>



    // ============ ANALYZER — OLD FILES ============

    /**
     * Files not modified since [beforeTimestamp].
     * Excludes directories and hidden system paths.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0
          AND storageId = :storageId
          AND lastModified < :beforeTimestamp
          AND path NOT LIKE '%/Android/data/%'
          AND path NOT LIKE '%/Android/obb/%'
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
        ORDER BY lastModified ASC
        LIMIT :limit
    """)
    suspend fun getOldFiles(storageId: String, beforeTimestamp: Long, limit: Int = 200): List<FileIndex>

    // ============ ANALYZER — JUNK / CACHE FILES ============

    /**
     * Files living in well-known cache/temp directories.
     */
    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0
          AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (
              path LIKE '%/cache/%'
           OR path LIKE '%/.cache/%'
           OR path LIKE '%/tmp/%'
           OR path LIKE '%/.tmp/%'
           OR path LIKE '%/.temp/%'
           OR path LIKE '%/logs/%'
           OR path LIKE '%/.crash/%'
           OR path LIKE '%/Thumbs.db'
           OR path LIKE '%/.DS_Store'
           OR path LIKE '%/thumbdata%'
          )
        ORDER BY size DESC
        LIMIT :limit
    """)
    suspend fun getJunkFiles(storageId: String, limit: Int = 500): List<FileIndex>

    /** Aggregate size + count of all junk files for the banner summary. */
    @Query("""
        SELECT SUM(size) as totalSize, COUNT(*) as fileCount
        FROM file_index
        WHERE isDirectory = 0
          AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (
              path LIKE '%/cache/%'
           OR path LIKE '%/.cache/%'
           OR path LIKE '%/tmp/%'
           OR path LIKE '%/.tmp/%'
           OR path LIKE '%/.temp/%'
           OR path LIKE '%/logs/%'
           OR path LIKE '%/.crash/%'
           OR path LIKE '%/Thumbs.db'
           OR path LIKE '%/.DS_Store'
           OR path LIKE '%/thumbdata%'
          )
    """)
    suspend fun getJunkFilesAggregated(storageId: String): JunkAggregate?

    // ============ ANALYZER — DOWNLOAD FOLDER ============

    @Query("""
        SELECT extension, COUNT(*) as fileCount, SUM(size) as totalSize
        FROM file_index
        WHERE isDirectory = 0
          AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (folderPath LIKE '%/Download%' OR folderPath LIKE '%/Downloads%')
        GROUP BY extension
        ORDER BY totalSize DESC
    """)
    suspend fun getDownloadStatsByExtension(storageId: String): List<FileTypeUsage>

    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0
          AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (folderPath LIKE '%/Download%' OR folderPath LIKE '%/Downloads%')
        ORDER BY size DESC
        LIMIT :limit
    """)
    suspend fun getLargestDownloads(storageId: String, limit: Int = 50): List<FileIndex>

    // ============ ANALYZER — APP STORAGE ============

    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0
          AND storageId = :storageId
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (
              (:filterType = 0) OR
              (:filterType = 1 AND (extension IN ('jpg','jpeg','png','gif','bmp','webp','svg','heic','heif','avif','jxl','dng','cr2','cr3','crw','nef','nrw','arw','srf','sr2','raf','rw2','orf','pef','ptx','srw','x3f','erf','kdc','dcr','k25','mrw','mos','mef','3fr','rwl','iiq','raw'))) OR
              (:filterType = 2 AND (extension IN ('mp4','mkv','avi','mov','wmv','flv','webm','3gp','m4v'))) OR
              (:filterType = 3 AND (extension IN ('mp3','wav','aac','flac','ogg','wma','m4a','opus'))) OR
              (:filterType = 4 AND (extension IN ('pdf','doc','docx','docm','dot','dotx','dotm','xls','xlsx','xlsm','xlt','xltx','xltm','xlsb','ppt','pptx','pptm','pps','ppsx','pot','potx','potm','txt','csv','rtf','odt','dat','vsd','vsdx','pub','accdb','mdb'))) OR
              (:filterType = 5 AND (extension IN ('zip','rar','7z','tar','gz','bz2','xz','iso','tgz','tbz2','zst','cab','lzma','lzh','arj'))) OR
              (:filterType = 6 AND (extension IN ('apk','xapk','apks'))) OR
              (:filterType = 7 AND (extension NOT IN ('jpg','jpeg','png','gif','bmp','webp','svg','heic','heif','avif','jxl','dng','cr2','cr3','crw','nef','nrw','arw','srf','sr2','raf','rw2','orf','pef','ptx','srw','x3f','erf','kdc','dcr','k25','mrw','mos','mef','3fr','rwl','iiq','raw','mp4','mkv','avi','mov','wmv','flv','webm','3gp','m4v','mp3','wav','aac','flac','ogg','wma','m4a','opus','pdf','doc','docx','docm','dot','dotx','dotm','xls','xlsx','xlsm','xlt','xltx','xltm','xlsb','ppt','pptx','pptm','pps','ppsx','pot','potx','potm','txt','csv','rtf','odt','dat','vsd','vsdx','pub','accdb','mdb','zip','rar','7z','tar','gz','bz2','xz','iso','tgz','tbz2','zst','cab','lzma','lzh','arj','apk','xapk','apks')))
          )
        ORDER BY
            CASE WHEN :sortMode = 0 AND :sortOrder = 0 THEN filename END ASC,
            CASE WHEN :sortMode = 0 AND :sortOrder = 1 THEN filename END DESC,
            CASE WHEN :sortMode = 1 AND :sortOrder = 0 THEN size END ASC,
            CASE WHEN :sortMode = 1 AND :sortOrder = 1 THEN size END DESC,
            CASE WHEN :sortMode = 2 AND :sortOrder = 0 THEN lastModified END ASC,
            CASE WHEN :sortMode = 2 AND :sortOrder = 1 THEN lastModified END DESC,
            CASE WHEN :sortMode = 3 AND :sortOrder = 0 THEN extension END ASC,
            CASE WHEN :sortMode = 3 AND :sortOrder = 1 THEN extension END DESC,
            filename ASC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun getFilesByCategory(
        storageId: String,
        filterType: Int,
        sortMode: Int = 2,
        sortOrder: Int = 1,
        limit: Int = 1000,
        offset: Int = 0
    ): List<FileIndex>

    @Query("""
        SELECT SUM(size) as totalSize, COUNT(*) as fileCount
        FROM file_index
        WHERE isDirectory = 0
          AND storageId = :storageId
          AND path LIKE :pathPrefix || '%'
    """)
    suspend fun getAppStorageByPrefix(storageId: String, pathPrefix: String): AppStorageAggregate?

    /**
     * Retrieves all files for Flat View on an indexed storage.
     * Optionally excludes Android system folders (Android/data and Android/obb).
     */
    @Query("""
        SELECT * FROM file_index
        WHERE storageId = :storageId
          AND isDirectory = 0
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (:excludeSystem = 0 OR (path NOT LIKE '%/Android/data%' AND path NOT LIKE '%/Android/obb%'))
        ORDER BY folderPath ASC, filename COLLATE NOCASE ASC
    """)
    suspend fun getFlatViewFiles(storageId: String, excludeSystem: Boolean): List<FileIndex>

    /**
     * Aggregated folder-based albums for Media Gallery (Images=1, Videos=2, Audio=3).
     * Aggregates across all local storage IDs passed via [storageIds].
     * Uses a correlated subquery for deterministic newest [coverPath].
     */
    @Query("""
        SELECT
            f1.folderPath AS folderPath,
            COUNT(*) AS itemCount,
            MAX(f1.lastModified) AS latestModified,
            COALESCE(
                (SELECT f2.path FROM file_index f2
                 WHERE f2.isDirectory = 0
                   AND f2.folderPath = f1.folderPath
                   AND f2.storageId IN (:storageIds)
                   AND f2.path NOT LIKE '%/.UFM_Recyclebin/%'
                   AND f2.path NOT LIKE '%/.UFM_Recyclebin'
                   AND (:includeHidden = 1 OR (f2.filename NOT LIKE '.%' AND f2.folderPath NOT LIKE '%/.%'))
                   AND (
                       (:filterType = 1 AND LOWER(f2.extension) IN ('jpg','jpeg','png','gif','bmp','webp','svg','heic','heif','avif','jxl','dng','cr2','cr3','crw','nef','nrw','arw','srf','sr2','raf','rw2','orf','pef','ptx','srw','x3f','erf','kdc','dcr','k25','mrw','mos','mef','3fr','rwl','iiq','raw')) OR
                       (:filterType = 2 AND LOWER(f2.extension) IN ('mp4','mkv','avi','mov','wmv','flv','webm','3gp','m4v')) OR
                       (:filterType = 3 AND LOWER(f2.extension) IN ('mp3','wav','aac','flac','ogg','wma','m4a','opus'))
                   )
                 ORDER BY f2.lastModified DESC, f2.filename COLLATE NOCASE ASC
                 LIMIT 1),
                ''
            ) AS coverPath
        FROM file_index f1
        WHERE f1.isDirectory = 0
          AND f1.storageId IN (:storageIds)
          AND f1.path NOT LIKE '%/.UFM_Recyclebin/%'
          AND f1.path NOT LIKE '%/.UFM_Recyclebin'
          AND (:includeHidden = 1 OR (f1.filename NOT LIKE '.%' AND f1.folderPath NOT LIKE '%/.%'))
          AND (
              (:filterType = 1 AND LOWER(f1.extension) IN ('jpg','jpeg','png','gif','bmp','webp','svg','heic','heif','avif','jxl','dng','cr2','cr3','crw','nef','nrw','arw','srf','sr2','raf','rw2','orf','pef','ptx','srw','x3f','erf','kdc','dcr','k25','mrw','mos','mef','3fr','rwl','iiq','raw')) OR
              (:filterType = 2 AND LOWER(f1.extension) IN ('mp4','mkv','avi','mov','wmv','flv','webm','3gp','m4v')) OR
              (:filterType = 3 AND LOWER(f1.extension) IN ('mp3','wav','aac','flac','ogg','wma','m4a','opus'))
          )
        GROUP BY f1.folderPath
        ORDER BY latestModified DESC, f1.folderPath COLLATE NOCASE ASC
    """)
    suspend fun getCategoryAlbums(
        storageIds: List<String>,
        filterType: Int,
        includeHidden: Boolean
    ): List<MediaAlbumRow>

    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0
          AND storageId IN (:storageIds)
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (:includeHidden = 1 OR (filename NOT LIKE '.%' AND folderPath NOT LIKE '%/.%'))
          AND (
              (:filterType = 1 AND LOWER(extension) IN ('jpg','jpeg','png','gif','bmp','webp','svg','heic','heif','avif','jxl','dng','cr2','cr3','crw','nef','nrw','arw','srf','sr2','raf','rw2','orf','pef','ptx','srw','x3f','erf','kdc','dcr','k25','mrw','mos','mef','3fr','rwl','iiq','raw')) OR
              (:filterType = 2 AND LOWER(extension) IN ('mp4','mkv','avi','mov','wmv','flv','webm','3gp','m4v')) OR
              (:filterType = 3 AND LOWER(extension) IN ('mp3','wav','aac','flac','ogg','wma','m4a','opus'))
          )
        ORDER BY lastModified DESC, filename COLLATE NOCASE ASC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun getFilesByCategoryAcrossStorages(
        storageIds: List<String>,
        filterType: Int,
        includeHidden: Boolean,
        limit: Int = 50000,
        offset: Int = 0
    ): List<FileIndex>

    @Query("""
        SELECT * FROM file_index
        WHERE isDirectory = 0
          AND storageId IN (:storageIds)
          AND folderPath = :folderPath
          AND path NOT LIKE '%/.UFM_Recyclebin/%'
          AND path NOT LIKE '%/.UFM_Recyclebin'
          AND (:includeHidden = 1 OR filename NOT LIKE '.%')
          AND (
              (:filterType = 1 AND LOWER(extension) IN ('jpg','jpeg','png','gif','bmp','webp','svg','heic','heif','avif','jxl','dng','cr2','cr3','crw','nef','nrw','arw','srf','sr2','raf','rw2','orf','pef','ptx','srw','x3f','erf','kdc','dcr','k25','mrw','mos','mef','3fr','rwl','iiq','raw')) OR
              (:filterType = 2 AND LOWER(extension) IN ('mp4','mkv','avi','mov','wmv','flv','webm','3gp','m4v')) OR
              (:filterType = 3 AND LOWER(extension) IN ('mp3','wav','aac','flac','ogg','wma','m4a','opus'))
          )
        ORDER BY lastModified DESC, filename COLLATE NOCASE ASC
        LIMIT :limit OFFSET :offset
    """)
    suspend fun getFilesByCategoryInFolder(
        storageIds: List<String>,
        filterType: Int,
        folderPath: String,
        includeHidden: Boolean,
        limit: Int = 50000,
        offset: Int = 0
    ): List<FileIndex>
}

data class MediaAlbumRow(
    val folderPath: String,
    val itemCount: Int,
    val latestModified: Long,
    val coverPath: String
)

data class StorageUsage(val storageId: String, val totalSize: Long)

data class FileTypeUsage(val extension: String, val fileCount: Long, val totalSize: Long)

data class IndexStats(val totalFiles: Long, val totalSize: Long, val deviceCount: Long)

data class FolderUsage(val folderPath: String, val totalSize: Long, val fileCount: Long)

data class DuplicateGroupSummary(val hash: String, val fileCount: Long, val totalSize: Long)

data class JunkAggregate(val totalSize: Long, val fileCount: Long)

data class AppStorageAggregate(val totalSize: Long, val fileCount: Long)

/** Result row for [FileIndexDao.getChildUsage]. */
data class ChildUsageRow(
    val childName: String,
    val totalSize: Long,
    val fileCount: Int
)
