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
    fun `missing directory classifies as Error not PermissionDenied`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/obb",
            exitCode = 2,
            output = listOf("ls: /storage/emulated/0/Android/obb: No such file or directory")
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.Error)
        assertEquals(2, (result as ShizukuShellWrapper.ShizukuListResult.Error).exitCode)
    }

    @Test
    fun `empty error output classifies as Error`() {
        val result = ShizukuShellWrapper.classifyListFailure(
            workingPath = "/storage/emulated/0/Android/data",
            exitCode = -1,
            output = emptyList()
        )
        assertTrue(result is ShizukuShellWrapper.ShizukuListResult.Error)
    }
}
