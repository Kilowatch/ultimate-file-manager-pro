package za.kilowatch.ultimatefilemanager.settings

/**
 * Pure Kotlin formatter for list item metadata subtitles.
 * Contains zero Android framework or Log dependencies so it can run in plain JUnit tests.
 */
object ListMetadataFormatter {

    const val SEPARATOR_DOT = " · "
    const val SEPARATOR_BULLET = " • "

    fun formatFolderSubtitle(
        storageLabel: String? = null,
        itemCountText: String?,
        showItemCount: Boolean,
        sizeText: String?,
        showSize: Boolean,
        dateText: String?,
        showDate: Boolean,
        separator: String = SEPARATOR_DOT
    ): String {
        val parts = ArrayList<String>(4)
        if (!storageLabel.isNullOrBlank()) parts.add(storageLabel)
        if (showItemCount && !itemCountText.isNullOrBlank()) parts.add(itemCountText)
        if (showSize && !sizeText.isNullOrBlank()) parts.add(sizeText)
        if (showDate && !dateText.isNullOrBlank()) parts.add(dateText)
        return parts.joinToString(separator)
    }

    fun formatFileSubtitle(
        storageLabel: String? = null,
        sizeText: String?,
        showSize: Boolean,
        dateText: String?,
        showDate: Boolean,
        separator: String = SEPARATOR_DOT
    ): String {
        val parts = ArrayList<String>(3)
        if (!storageLabel.isNullOrBlank()) parts.add(storageLabel)
        if (showSize && !sizeText.isNullOrBlank()) parts.add(sizeText)
        if (showDate && !dateText.isNullOrBlank()) parts.add(dateText)
        return parts.joinToString(separator)
    }
}
