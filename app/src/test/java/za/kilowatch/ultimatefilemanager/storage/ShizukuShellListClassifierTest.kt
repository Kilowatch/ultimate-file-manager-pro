package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuShellListClassifierTest {

    @Test
    fun `permission denied stderr classifies as PermissionDenied`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/data",
            exitCode = 1,
            output = listOf("ls: /storage/emulated/0/Android/data: Permission denied")
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.PermissionDenied)
        val denied = result as ShizukuShellWrapper.ShizukuListResult.PermissionDenied
        assertEquals("/storage/emulated/0/Android/data", denied.workingPath)
    }

    @Test
    fun `operation not permitted classifies as PermissionDenied`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/mnt/pass_through/0/emulated/0/Android/data",
            exitCode = 1,
            output = listOf("ls: Operation not permitted")
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.PermissionDenied)
    }

    @Test
    fun `eacces classifies as PermissionDenied`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/obb",
            exitCode = 13,
            output = listOf("stat: EACCES")
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.PermissionDenied)
    }

    @Test
    fun `missing directory classifies as PATH_NOT_FOUND Error not PermissionDenied`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/obb",
            exitCode = 2,
            output = listOf("ls: /storage/emulated/0/Android/obb: No such file or directory")
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.Error)
        val err = result as ShizukuShellWrapper.ShizukuListResult.Error
        assertEquals(2, err.exitCode)
        assertEquals(ShizukuShellWrapper.ElevatedFailureReason.PATH_NOT_FOUND, err.error.reason)
    }

    @Test
    fun `unauthorized or disconnected session classifies as NOT_CONNECTED`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/data",
            exitCode = 1,
            output = listOf("permission denied"),
            isAuthorized = false,
            backendLabel = "UFM Internal"
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.Error)
        val err = result as ShizukuShellWrapper.ShizukuListResult.Error
        assertEquals(ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED, err.error.reason)
        assertEquals("UFM Internal", err.error.backendLabel)
    }

    @Test
    fun `empty error output classifies as NOT_CONNECTED when exitCode is -1`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/data",
            exitCode = -1,
            output = emptyList()
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.Error)
        val err = result as ShizukuShellWrapper.ShizukuListResult.Error
        assertEquals(ShizukuShellWrapper.ElevatedFailureReason.NOT_CONNECTED, err.error.reason)
    }

    @Test
    fun `unknown non-zero failure classifies as COMMAND_FAILED`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/data",
            exitCode = 127,
            output = listOf("sh: toybox: inaccessible or not found")
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.Error)
        val err = result as ShizukuShellWrapper.ShizukuListResult.Error
        assertEquals(ShizukuShellWrapper.ElevatedFailureReason.COMMAND_FAILED, err.error.reason)
    }

    @Test
    fun `selectBestMountCandidate prefers highest entry count over zero`() {
        val winner = ShizukuShellWrapper.selectBestMountCandidate(
            listOf(
                "/mnt/pass_through/0/emulated/0" to 2,
                "/mnt/runtime/full/emulated/0" to 84,
                "/storage/emulated/0" to 0
            )
        )
        assertEquals("/mnt/runtime/full/emulated/0", winner)
    }

    @Test
    fun `selectBestMountCandidate returns null for empty input`() {
        assertEquals(null, ShizukuShellWrapper.selectBestMountCandidate(emptyList()))
    }

    @Test
    fun `parseLsEntryDescriptors distinguishes dirs files and skips dot entries`() {
        val parsed = ShizukuShellWrapper.parseLsEntryDescriptors(
            listOf("./", "../", "com.example.app/", ".nomedia", "cache.bin")
        )
        assertEquals(
            listOf("com.example.app" to true, ".nomedia" to false, "cache.bin" to false),
            parsed
        )
    }

    @Test
    fun `parseFindNames extracts direct children and ignores root path`() {
        val parsed = ShizukuShellWrapper.parseFindNames(
            workingPath = "/mnt/runtime/full/emulated/0/Android/data",
            lines = listOf(
                "/mnt/runtime/full/emulated/0/Android/data",
                "/mnt/runtime/full/emulated/0/Android/data/com.example.one",
                "/mnt/runtime/full/emulated/0/Android/data/com.example.two/",
                "/mnt/runtime/full/emulated/0/Android/data/com.example.one/nested"
            )
        )
        assertEquals(listOf("com.example.one", "com.example.two"), parsed)
    }
}
