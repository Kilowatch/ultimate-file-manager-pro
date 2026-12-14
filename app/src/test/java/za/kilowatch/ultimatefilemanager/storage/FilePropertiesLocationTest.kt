package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FilePropertiesLocationTest {

    private fun normalizeSep(path: String?): String? = path?.replace('\\', '/')

    @Test
    fun `same local folder returns shared parent path`() {
        val paths = listOf(
            "/storage/emulated/0/Documents/UFM/Notes/Notepad.txt",
            "/storage/emulated/0/Documents/UFM/Notes/Todo.txt"
        )
        val result = normalizeSep(FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = false))
        assertEquals("/storage/emulated/0/Documents/UFM/Notes", result)
    }

    @Test
    fun `different local folders return null for multiple locations`() {
        val paths = listOf(
            "/storage/emulated/0/Documents/UFM/Notes/Notepad.txt",
            "/storage/emulated/0/Pictures/Screenshots/Screenshot_20261212.jpg"
        )
        val result = FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = false)
        assertNull(result)
    }

    @Test
    fun `same network folder returns shared parent path`() {
        val paths = listOf(
            "/Media/Movies/Action/film1.mkv",
            "/Media/Movies/Action/film2.mkv"
        )
        val result = FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = true)
        assertEquals("/Media/Movies/Action", result)
    }

    @Test
    fun `different network folders return null for multiple locations`() {
        val paths = listOf(
            "/Media/Movies/Action/film1.mkv",
            "/Media/Music/Rock/track1.mp3"
        )
        val result = FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = true)
        assertNull(result)
    }

    @Test
    fun `same SAF content URI folder returns shared decoded parent`() {
        val paths = listOf(
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2FNotes%2Fa.txt",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2FNotes%2Fb.txt"
        )
        val result = FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = false)
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary:Documents/document/primary:Documents/Notes",
            result
        )
    }

    @Test
    fun `different SAF content URI folders return null for multiple locations`() {
        val paths = listOf(
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2FNotes%2Fa.txt",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3APictures%2Fshot.jpg"
        )
        val result = FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = false)
        assertNull(result)
    }

    @Test
    fun `single item returns its parent path`() {
        val paths = listOf("/storage/emulated/0/Download/archive.zip")
        val result = normalizeSep(FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = false))
        assertEquals("/storage/emulated/0/Download", result)
    }

    @Test
    fun `root level files return slash`() {
        val paths = listOf("/a.txt", "/b.txt")
        val result = normalizeSep(FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = false))
        assertEquals("/", result)
    }

    @Test
    fun `empty list returns empty string`() {
        val result = FilePropertiesBottomSheet.resolveMultiLocationDisplay(emptyList(), isNetwork = false)
        assertEquals("", result)
    }

    @Test
    fun `SAF URIs with plus signs do not collide with spaces`() {
        val paths = listOf(
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2FNotes+2026%2Fa.txt",
            "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2FNotes%202026%2Fb.txt"
        )
        val result = FilePropertiesBottomSheet.resolveMultiLocationDisplay(paths, isNetwork = false)
        assertNull(result)
    }

    @Test
    fun `SAF URI preserves plus sign in parent path`() {
        val path = "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/primary%3ADocuments%2FC%2B%2B%2Fmain.cpp"
        val parent = FilePropertiesBottomSheet.extractParentPath(path, isNetwork = false)
        assertEquals(
            "content://com.android.externalstorage.documents/tree/primary:Documents/document/primary:Documents/C++",
            parent
        )
    }

    @Test
    fun `trailing slashes on network folders resolve identically`() {
        val paths = listOf(
            "/Media/Movies/",
            "/Media/Movies"
        )
        val parent1 = FilePropertiesBottomSheet.extractParentPath(paths[0], isNetwork = true)
        val parent2 = FilePropertiesBottomSheet.extractParentPath(paths[1], isNetwork = true)
        assertEquals("/Media", parent1)
        assertEquals("/Media", parent2)
    }

    @Test
    fun `malformed percent encoding falls back safely`() {
        val path = "content://com.android.externalstorage.documents/document/bad%ZZpath/file.txt"
        val parent = FilePropertiesBottomSheet.extractParentPath(path, isNetwork = false)
        assertEquals("content://com.android.externalstorage.documents/document/bad%ZZpath", parent)
    }

    @Test
    fun `authority-only URIs return empty parent`() {
        assertEquals("", FilePropertiesBottomSheet.extractParentPath("content://authority", isNetwork = false))
        assertEquals("", FilePropertiesBottomSheet.extractParentPath("smb://server", isNetwork = true))
        assertEquals("", FilePropertiesBottomSheet.extractParentPath("", isNetwork = false))
    }
}
