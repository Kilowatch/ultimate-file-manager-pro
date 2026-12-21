package za.kilowatch.ultimatefilemanager.storage.media

import java.io.File

/**
 * Represents a folder-based album in Media Gallery.
 * Pure Kotlin (no Android framework or android.util.Log imports) so plain-JUnit tests run cleanly.
 */
data class MediaAlbum(
    val folderPath: String,
    val folderName: String,
    val itemCount: Int,
    val latestModified: Long,
    val coverPath: String
)

/**
 * Rows displayed in the chronological Items / drill-down RecyclerView.
 */
sealed class MediaListEntry {
    data class DayHeader(
        val dateKey: String,
        val displayDate: String
    ) : MediaListEntry()

    data class Item(
        val path: String,
        val name: String,
        val size: Long,
        val lastModified: Long
    ) : MediaListEntry()
}

/**
 * Pure-Kotlin grouping, naming, sorting, and filtering helpers for Media Gallery.
 */
object MediaAlbumGrouper {

    /**
     * Resolves a human-readable folder name for [folderPath].
     * Returns [rootLabel] when [folderPath] matches a storage root (ignoring trailing slashes,
     * while preserving "/" itself).
     */
    fun resolveDisplayName(folderPath: String, rootPath: String, rootLabel: String): String {
        val normFolder = normalizePath(folderPath)
        val normRoot = normalizePath(rootPath)
        if (normFolder == normRoot || normFolder == "/") {
            return rootLabel
        }
        val lastSlash = normFolder.lastIndexOfAny(charArrayOf('/', '\\'))
        val segment = if (lastSlash >= 0) normFolder.substring(lastSlash + 1) else normFolder
        return segment.ifBlank { rootLabel }
    }

    /**
     * Groups [files] by their immediate parent directory into [MediaAlbum] instances.
     * Picks the newest file (by `lastModified`, tie-broken by filename A-Z) as [MediaAlbum.coverPath],
     * and sorts albums by `latestModified DESC`, tie-broken by `folderName ASC` (case-insensitive).
     */
    fun groupFiles(files: List<File>, rootPath: String, rootLabel: String): List<MediaAlbum> {
        if (files.isEmpty()) return emptyList()
        data class CachedFile(val file: File, val lastModified: Long, val folderPath: String)
        val cached = files.map { file ->
            CachedFile(
                file = file,
                lastModified = file.lastModified(),
                folderPath = normalizePath(file.parentFile?.absolutePath ?: rootPath)
            )
        }
        return cached
            .groupBy { it.folderPath }
            .map { (folderPath, group) ->
                val newest = group.minWithOrNull(
                    compareByDescending<CachedFile> { it.lastModified }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.file.name }
                )
                MediaAlbum(
                    folderPath = folderPath,
                    folderName = resolveDisplayName(folderPath, rootPath, rootLabel),
                    itemCount = group.size,
                    latestModified = newest?.lastModified ?: 0L,
                    coverPath = newest?.file?.absolutePath ?: ""
                )
            }
            .sortedWith(
                compareByDescending<MediaAlbum> { it.latestModified }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.folderName }
            )
    }

    /**
     * Filters [albums] by case-insensitive substring match against [MediaAlbum.folderName].
     */
    fun filterAlbums(albums: List<MediaAlbum>, query: String): List<MediaAlbum> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return albums
        return albums.filter { it.folderName.contains(trimmed, ignoreCase = true) }
    }

    /**
     * Filters [items] by case-insensitive substring match against [MediaListEntry.Item.name].
     */
    fun filterItems(items: List<MediaListEntry.Item>, query: String): List<MediaListEntry.Item> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return items
        return items.filter { it.name.contains(trimmed, ignoreCase = true) }
    }

    /**
     * Sorts [items] newest-first (`lastModified DESC`, tie-broken by name A-Z) and inserts
     * [MediaListEntry.DayHeader] entries before each distinct calendar day returned by [formatKey].
     */
    fun groupItemsByDay(
        items: List<MediaListEntry.Item>,
        formatKey: (Long) -> String,
        formatDisplay: (Long) -> String
    ): List<MediaListEntry> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedWith(
            compareByDescending<MediaListEntry.Item> { it.lastModified }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
        val result = ArrayList<MediaListEntry>(sorted.size + 16)
        var lastKey: String? = null
        for (item in sorted) {
            val key = formatKey(item.lastModified)
            if (key != lastKey) {
                result.add(MediaListEntry.DayHeader(key, formatDisplay(item.lastModified)))
                lastKey = key
            }
            result.add(item)
        }
        return result
    }

    internal fun normalizePath(path: String): String {
        if (path == "/") return "/"
        return path.trimEnd('/').ifEmpty { "/" }
    }
}
