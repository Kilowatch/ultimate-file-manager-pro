package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageEditHistoryTest {

    @Test
    fun `rotateNormPoint rotates 90 degree increments accurately and round-trips`() {
        val p = NormalizedPoint(0.2f, 0.3f)
        val r90 = ImageEditMath.rotateNormPoint(p.x, p.y, 90f)
        assertEquals(0.7f, r90.x, 1e-4f)
        assertEquals(0.2f, r90.y, 1e-4f)

        val rBack = ImageEditMath.rotateNormPoint(r90.x, r90.y, -90f)
        assertEquals(p.x, rBack.x, 1e-4f)
        assertEquals(p.y, rBack.y, 1e-4f)

        val r180 = ImageEditMath.rotateNormPoint(p.x, p.y, 180f)
        assertEquals(0.8f, r180.x, 1e-4f)
        assertEquals(0.7f, r180.y, 1e-4f)

        val r270 = ImageEditMath.rotateNormPoint(p.x, p.y, 270f)
        assertEquals(0.3f, r270.x, 1e-4f)
        assertEquals(0.8f, r270.y, 1e-4f)

        val r0 = ImageEditMath.rotateNormPoint(0f, 1f, 0f)
        assertEquals(0f, r0.x, 1e-4f)
        assertEquals(1f, r0.y, 1e-4f)
    }

    @Test
    fun `rotateNormRect transforms bounds accurately and preserves bounds across 4 rotations`() {
        val rect = NormalizedRect(0.1f, 0.2f, 0.6f, 0.8f)
        val r90 = ImageEditMath.rotateNormRect(rect, 90f)
        assertEquals(0.2f, r90.left, 1e-4f)
        assertEquals(0.1f, r90.top, 1e-4f)
        assertEquals(0.8f, r90.right, 1e-4f)
        assertEquals(0.6f, r90.bottom, 1e-4f)

        val r180 = ImageEditMath.rotateNormRect(r90, 90f)
        assertEquals(0.4f, r180.left, 1e-4f)
        assertEquals(0.2f, r180.top, 1e-4f)
        assertEquals(0.9f, r180.right, 1e-4f)
        assertEquals(0.8f, r180.bottom, 1e-4f)

        val r360 = ImageEditMath.rotateNormRect(ImageEditMath.rotateNormRect(r180, 90f), 90f)
        assertEquals(rect.left, r360.left, 1e-4f)
        assertEquals(rect.top, r360.top, 1e-4f)
        assertEquals(rect.right, r360.right, 1e-4f)
        assertEquals(rect.bottom, r360.bottom, 1e-4f)
    }

    @Test
    fun `main undo stack pops committed operations in reverse chronological order`() {
        val state = ImageViewerEditState()
        state.enterEditMode(isImage = true, isGif = false)

        val crop = NormalizedRect(0.15f, 0.15f, 0.85f, 0.85f)
        state.pushCommittedOp(CommittedEditOp.DrawSessionOp(3))
        state.pushCommittedOp(CommittedEditOp.CropOp(null, crop))
        state.pushCommittedOp(CommittedEditOp.RotateOp(90f))

        assertTrue(state.canUndoMain())
        assertEquals(3, state.committedOpCount())

        assertEquals(CommittedEditOp.RotateOp(90f), state.popCommittedOp())
        assertEquals(CommittedEditOp.CropOp(null, crop), state.popCommittedOp())
        assertEquals(CommittedEditOp.DrawSessionOp(3), state.popCommittedOp())
        assertNull(state.popCommittedOp())
        assertFalse(state.canUndoMain())
    }
}
