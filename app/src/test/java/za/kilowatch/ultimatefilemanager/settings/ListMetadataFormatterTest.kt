package za.kilowatch.ultimatefilemanager.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ListMetadataFormatterTest {

    @Test
    fun folderSubtitle_allEightCombinations() {
        val items = "12 items"
        val size = "245 MB"
        val date = "Dec 18, 2026"

        val cases = listOf(
            Triple(true, true, true) to "12 items · 245 MB · Dec 18, 2026",
            Triple(true, true, false) to "12 items · 245 MB",
            Triple(true, false, true) to "12 items · Dec 18, 2026",
            Triple(true, false, false) to "12 items",
            Triple(false, true, true) to "245 MB · Dec 18, 2026",
            Triple(false, true, false) to "245 MB",
            Triple(false, false, true) to "Dec 18, 2026",
            Triple(false, false, false) to ""
        )

        for ((flags, expected) in cases) {
            val actual = ListMetadataFormatter.formatFolderSubtitle(
                itemCountText = items,
                showItemCount = flags.first,
                sizeText = size,
                showSize = flags.second,
                dateText = date,
                showDate = flags.third
            )
            assertEquals("Flags $flags", expected, actual)
            assertFalse("Leading separator for $flags", actual.startsWith(" · "))
            assertFalse("Trailing separator for $flags", actual.endsWith(" · "))
            assertFalse("Double separator for $flags", actual.contains(" ·  · "))
        }
    }

    @Test
    fun fileSubtitle_allFourCombinations_dotAndBullet() {
        val size = "4.2 MB"
        val date = "Dec 18, 2026"

        val cases = listOf(
            (true to true) to "4.2 MB • Dec 18, 2026",
            (true to false) to "4.2 MB",
            (false to true) to "Dec 18, 2026",
            (false to false) to ""
        )

        for ((flags, expected) in cases) {
            val actual = ListMetadataFormatter.formatFileSubtitle(
                sizeText = size,
                showSize = flags.first,
                dateText = date,
                showDate = flags.second,
                separator = ListMetadataFormatter.SEPARATOR_BULLET
            )
            assertEquals("Bullet flags $flags", expected, actual)
            assertFalse("Leading bullet for $flags", actual.startsWith(" • "))
            assertFalse("Trailing bullet for $flags", actual.endsWith(" • "))
            assertFalse("Double bullet for $flags", actual.contains(" •  • "))
        }

        assertEquals(
            "4.2 MB · Dec 18, 2026",
            ListMetadataFormatter.formatFileSubtitle(
                sizeText = size,
                showSize = true,
                dateText = date,
                showDate = true,
                separator = ListMetadataFormatter.SEPARATOR_DOT
            )
        )
    }

    @Test
    fun storageLabel_remainsVisibleWhenAllTogglesOff() {
        assertEquals(
            "SD Card",
            ListMetadataFormatter.formatFolderSubtitle(
                storageLabel = "SD Card",
                itemCountText = "4 items",
                showItemCount = false,
                sizeText = "20 MB",
                showSize = false,
                dateText = "Dec 04, 2026",
                showDate = false
            )
        )
        assertEquals(
            "Internal · 4 items · Dec 04, 2026",
            ListMetadataFormatter.formatFolderSubtitle(
                storageLabel = "Internal",
                itemCountText = "4 items",
                showItemCount = true,
                sizeText = null,
                showSize = true,
                dateText = "Dec 04, 2026",
                showDate = true
            )
        )
        assertEquals(
            "Internal",
            ListMetadataFormatter.formatFileSubtitle(
                storageLabel = "Internal",
                sizeText = "1.5 MB",
                showSize = false,
                dateText = "Dec 04, 2026",
                showDate = false
            )
        )
    }

    @Test
    fun nullAndBlankSegments_skippedCleanly() {
        assertEquals(
            "4 items",
            ListMetadataFormatter.formatFolderSubtitle(
                storageLabel = "   ",
                itemCountText = "4 items",
                showItemCount = true,
                sizeText = null,
                showSize = true,
                dateText = "",
                showDate = true
            )
        )
        assertEquals(
            "",
            ListMetadataFormatter.formatFileSubtitle(
                storageLabel = null,
                sizeText = "",
                showSize = true,
                dateText = "  ",
                showDate = true
            )
        )
    }
}
