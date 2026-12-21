package za.kilowatch.ultimatefilemanager.storage.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class MediaAlbumGrouperTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolveDisplayName returns rootLabel for storage root and handles trailing slash`() {
        assertEquals(
            "Internal Storage",
            MediaAlbumGrouper.resolveDisplayName("/storage/emulated/0", "/storage/emulated/0", "Internal Storage")
        )
        assertEquals(
            "Internal Storage",
            MediaAlbumGrouper.resolveDisplayName("/storage/emulated/0/", "/storage/emulated/0", "Internal Storage")
        )
        assertEquals(
            "Internal Storage",
            MediaAlbumGrouper.resolveDisplayName("/", "/storage/emulated/0", "Internal Storage")
        )
        assertEquals(
            "Screenshots",
            MediaAlbumGrouper.resolveDisplayName("/storage/emulated/0/DCIM/Screenshots/", "/storage/emulated/0", "Internal Storage")
        )
    }

    @Test
    fun `groupFiles groups by folder picks newest cover and sorts newest first then A-Z`() {
        val root = tempFolder.newFolder("storage")
        val cam = File(root, "Camera").apply { mkdirs() }
        val alpha = File(root, "Alpha").apply { mkdirs() }
        val beta = File(root, "beta").apply { mkdirs() }

        val rootFile = File(root, "root.jpg").apply {
            writeText("r")
            setLastModified(1_000L)
        }
        val camOld = File(cam, "old.jpg").apply {
            writeText("o")
            setLastModified(2_000L)
        }
        val camNew = File(cam, "new.jpg").apply {
            writeText("n")
            setLastModified(5_000L)
        }
        val betaFile = File(beta, "b.jpg").apply {
            writeText("b")
            setLastModified(3_000L)
        }
        val alphaFile = File(alpha, "a.jpg").apply {
            writeText("a")
            setLastModified(3_000L)
        }

        val albums = MediaAlbumGrouper.groupFiles(
            files = listOf(rootFile, camOld, camNew, betaFile, alphaFile),
            rootPath = root.absolutePath,
            rootLabel = "Internal Storage"
        )

        assertEquals(4, albums.size)
        // Newest album first
        assertEquals("Camera", albums[0].folderName)
        assertEquals(2, albums[0].itemCount)
        assertEquals(camNew.absolutePath, albums[0].coverPath)
        assertEquals(5_000L, albums[0].latestModified)
        // Tied at 3_000L -> sorted case-insensitively A-Z
        assertEquals("Alpha", albums[1].folderName)
        assertEquals("beta", albums[2].folderName)
        // Root-level file uses rootLabel
        assertEquals("Internal Storage", albums[3].folderName)
        assertEquals(1, albums[3].itemCount)
    }

    @Test
    fun `filterAlbums and filterItems are case insensitive and return all on blank query`() {
        val albums = listOf(
            MediaAlbum("/a/Screenshots", "Screenshots", 5, 100L, "/a/Screenshots/1.jpg"),
            MediaAlbum("/a/WhatsApp Images", "WhatsApp Images", 10, 200L, "/a/WhatsApp Images/1.jpg")
        )
        assertEquals(2, MediaAlbumGrouper.filterAlbums(albums, "   ").size)
        assertEquals(listOf("Screenshots"), MediaAlbumGrouper.filterAlbums(albums, "screen").map { it.folderName })
        assertTrue(MediaAlbumGrouper.filterAlbums(albums, "missing").isEmpty())

        val items = listOf(
            MediaListEntry.Item("/a/IMG_001.jpg", "IMG_001.jpg", 100L, 1L),
            MediaListEntry.Item("/a/Screenshot_1.png", "Screenshot_1.png", 200L, 2L)
        )
        assertEquals(2, MediaAlbumGrouper.filterItems(items, "").size)
        assertEquals(listOf("IMG_001.jpg"), MediaAlbumGrouper.filterItems(items, "img_").map { it.name })
        assertTrue(MediaAlbumGrouper.filterItems(items, "xyz").isEmpty())
    }

    @Test
    fun `groupItemsByDay inserts headers newest first and preserves day groups`() {
        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val dispFmt = SimpleDateFormat("dd/MM/yy", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

        val day1 = requireNotNull(keyFmt.parse("2026-12-20")).time + 1_000L
        val day2a = requireNotNull(keyFmt.parse("2026-12-21")).time + 2_000L
        val day2b = requireNotNull(keyFmt.parse("2026-12-21")).time + 5_000L

        val entries = MediaAlbumGrouper.groupItemsByDay(
            items = listOf(
                MediaListEntry.Item("/1", "old.jpg", 10L, day1),
                MediaListEntry.Item("/2", "mid.jpg", 10L, day2a),
                MediaListEntry.Item("/3", "new.jpg", 10L, day2b)
            ),
            formatKey = { keyFmt.format(Date(it)) },
            formatDisplay = { dispFmt.format(Date(it)) }
        )

        assertEquals(5, entries.size)
        assertEquals(MediaListEntry.DayHeader("2026-12-21", "21/12/26"), entries[0])
        assertEquals("new.jpg", (entries[1] as MediaListEntry.Item).name)
        assertEquals("mid.jpg", (entries[2] as MediaListEntry.Item).name)
        assertEquals(MediaListEntry.DayHeader("2026-12-20", "20/12/26"), entries[3])
        assertEquals("old.jpg", (entries[4] as MediaListEntry.Item).name)
    }

    @Test
    fun `empty inputs return empty lists and resolveDisplayName handles edge paths`() {
        assertTrue(MediaAlbumGrouper.groupFiles(emptyList(), "/storage/emulated/0", "Internal Storage").isEmpty())
        assertTrue(
            MediaAlbumGrouper.groupItemsByDay(
                items = emptyList(),
                formatKey = { "" },
                formatDisplay = { "" }
            ).isEmpty()
        )
        assertEquals(
            "Internal Storage",
            MediaAlbumGrouper.resolveDisplayName("/storage/emulated/0///", "/storage/emulated/0", "Internal Storage")
        )
        assertEquals(
            "Internal Storage",
            MediaAlbumGrouper.resolveDisplayName("", "/storage/emulated/0", "Internal Storage")
        )
        assertEquals(
            "Photos",
            MediaAlbumGrouper.resolveDisplayName("Photos", "/storage/emulated/0", "Internal Storage")
        )
    }
}
