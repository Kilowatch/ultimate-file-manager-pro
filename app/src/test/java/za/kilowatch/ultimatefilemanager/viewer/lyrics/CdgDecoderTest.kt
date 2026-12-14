package za.kilowatch.ultimatefilemanager.viewer.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CdgDecoderTest {

    @Test
    fun decodesPaletteMemoryPresetAndTileBlock() {
        val packets = mutableListOf<Byte>()

        // Packet 0: Load Color Table Low (color 0 = black, color 1 = bright white 0xFFF)
        val p0 = ByteArray(24)
        p0[0] = 0x09
        p0[1] = 30
        // color 1 (index 1 -> d + 2, d + 3): r=15, g=15, b=15 -> high=0b0011_1111, low=0b0011_1111
        p0[4 + 2] = 0x3F
        p0[4 + 3] = 0x3F
        packets.addAll(p0.toList())

        // Packet 1: Memory Preset to color 0
        val p1 = ByteArray(24)
        p1[0] = 0x09
        p1[1] = 1
        p1[4] = 0
        p1[5] = 0
        packets.addAll(p1.toList())

        // Packet 2: Tile Block Normal at row 1, col 1 (y=12, x=6), c0=0, c1=1, all bits 1
        val p2 = ByteArray(24)
        p2[0] = 0x09
        p2[1] = 6
        p2[4] = 0 // c0
        p2[5] = 1 // c1
        p2[6] = 1 // row
        p2[7] = 1 // col
        for (r in 0 until 12) p2[8 + r] = 0x3F
        packets.addAll(p2.toList())

        val decoder = CdgDecoder(packets.toByteArray())
        assertEquals(3, decoder.totalPackets)
        // 3 packets at 300 pps = 10ms
        assertTrue(decoder.decodeToTimeMs(15L))

        // Pixel at (6, 12) should be white (0xFFFFFFFF), pixel at (0, 0) should be black (0xFF000000)
        assertEquals(0xFF000000.toInt(), decoder.pixels[0])
        assertEquals(0xFFFFFFFF.toInt(), decoder.pixels[12 * CdgDecoder.WIDTH + 6])

        // Seeking backward resets cleanly
        decoder.decodeToTimeMs(0L)
        assertEquals(0xFF000000.toInt(), decoder.pixels[12 * CdgDecoder.WIDTH + 6])
    }
}
