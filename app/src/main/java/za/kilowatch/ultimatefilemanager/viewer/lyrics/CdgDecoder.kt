package za.kilowatch.ultimatefilemanager.viewer.lyrics

/**
 * Pure-Kotlin CD+G (CD+Graphics / MP3+G) binary packet decoder (zero Android dependencies).
 *
 * Standard CD+G spec:
 * - 300x216 ARGB pixel buffer (16-color indexed palette)
 * - 24 bytes per packet at 300 packets/second (75 sectors/sec * 4 packets/sector)
 * - Supports Memory Preset (1), Border Preset (2), Tile Block Normal (6), Tile Block XOR (38),
 *   Scroll Preset (20), Scroll Copy (24), Transparent Color (28), and Load Color Table Low/High (30/31).
 */
class CdgDecoder(private val data: ByteArray) {

    companion object {
        const val WIDTH = 300
        const val HEIGHT = 216
        const val PACKET_SIZE = 24
        const val PACKETS_PER_SECOND = 300L
        private const val TILE_W = 6
        private const val TILE_H = 12
    }

    val totalPackets: Int = data.size / PACKET_SIZE
    val pixels: IntArray = IntArray(WIDTH * HEIGHT)

    private val colorIndices = ByteArray(WIDTH * HEIGHT)
    private val palette = IntArray(16) { 0xFF000000.toInt() }
    private var transparentColorIndex: Int = -1
    private var borderColorIndex: Int = 0
    private var currentPacket: Int = 0

    fun reset() {
        currentPacket = 0
        transparentColorIndex = -1
        borderColorIndex = 0
        palette.fill(0xFF000000.toInt())
        colorIndices.fill(0)
        pixels.fill(0xFF000000.toInt())
    }

    /**
     * Decodes packets up to [timeMs]. Returns true if at least one packet was processed.
     */
    fun decodeToTimeMs(timeMs: Long): Boolean {
        if (totalPackets == 0) return false
        val targetPacket = ((timeMs.coerceAtLeast(0L) * PACKETS_PER_SECOND) / 1000L)
            .toInt()
            .coerceIn(0, totalPackets)

        if (targetPacket < currentPacket) {
            reset()
        }
        if (targetPacket == currentPacket) {
            return false
        }

        var changed = false
        while (currentPacket < targetPacket) {
            if (processPacket(currentPacket * PACKET_SIZE)) {
                changed = true
            }
            currentPacket++
        }
        if (changed) {
            renderPixels()
        }
        return changed
    }

    private fun processPacket(offset: Int): Boolean {
        if (offset + PACKET_SIZE > data.size) return false
        val command = data[offset].toInt() and 0x3F
        if (command != 9) return false

        val instruction = data[offset + 1].toInt() and 0x3F
        val d = offset + 4 // 16 bytes of subcode data at offset+4..offset+19

        return when (instruction) {
            1 -> { // Memory Preset
                val color = data[d].toInt() and 0x0F
                val repeat = data[d + 1].toInt() and 0x0F
                if (repeat == 0) {
                    colorIndices.fill(color.toByte())
                    true
                } else {
                    false
                }
            }
            2 -> { // Border Preset
                borderColorIndex = data[d].toInt() and 0x0F
                applyBorder(borderColorIndex)
                true
            }
            6 -> { // Tile Block Normal
                drawTile(d, xor = false)
            }
            20 -> { // Scroll Preset
                scrollScreen(d, copy = false)
                true
            }
            24 -> { // Scroll Copy
                scrollScreen(d, copy = true)
                true
            }
            28 -> { // Define Transparent Color
                transparentColorIndex = data[d].toInt() and 0x0F
                true
            }
            30 -> { // Load Color Table Low (0..7)
                loadPalette(d, startIndex = 0)
                true
            }
            31 -> { // Load Color Table High (8..15)
                loadPalette(d, startIndex = 8)
                true
            }
            38 -> { // Tile Block XOR
                drawTile(d, xor = true)
            }
            else -> false
        }
    }

    private fun loadPalette(d: Int, startIndex: Int) {
        for (i in 0 until 8) {
            val high = data[d + i * 2].toInt() and 0x3F
            val low = data[d + i * 2 + 1].toInt() and 0x3F
            val r4 = (high ushr 2) and 0x0F
            val g4 = ((high and 0x03) shl 2) or ((low ushr 4) and 0x03)
            val b4 = low and 0x0F
            val r = r4 * 17
            val g = g4 * 17
            val b = b4 * 17
            palette[startIndex + i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun drawTile(d: Int, xor: Boolean): Boolean {
        val c0 = data[d].toInt() and 0x0F
        val c1 = data[d + 1].toInt() and 0x0F
        val row = data[d + 2].toInt() and 0x1F
        val col = data[d + 3].toInt() and 0x3F

        val startY = row * TILE_H
        val startX = col * TILE_W
        if (startY + TILE_H > HEIGHT || startX + TILE_W > WIDTH) return false

        for (y in 0 until TILE_H) {
            val rowBits = data[d + 4 + y].toInt() and 0x3F
            val py = startY + y
            val rowOffset = py * WIDTH + startX
            for (x in 0 until TILE_W) {
                val bit = (rowBits ushr (5 - x)) and 0x01
                val color = if (bit == 0) c0 else c1
                val idx = rowOffset + x
                if (xor) {
                    colorIndices[idx] = ((colorIndices[idx].toInt() and 0x0F) xor color).toByte()
                } else {
                    colorIndices[idx] = color.toByte()
                }
            }
        }
        return true
    }

    private fun applyBorder(color: Int) {
        val c = color.toByte()
        for (y in 0 until HEIGHT) {
            val rowOffset = y * WIDTH
            if (y < 12 || y >= HEIGHT - 12) {
                for (x in 0 until WIDTH) colorIndices[rowOffset + x] = c
            } else {
                for (x in 0 until 6) colorIndices[rowOffset + x] = c
                for (x in WIDTH - 6 until WIDTH) colorIndices[rowOffset + x] = c
            }
        }
    }

    private fun scrollScreen(d: Int, copy: Boolean) {
        val color = (data[d].toInt() and 0x0F).toByte()
        val hScroll = data[d + 1].toInt() and 0x3F
        val vScroll = data[d + 2].toInt() and 0x3F
        val hCmd = (hScroll ushr 4) and 0x03
        val vCmd = (vScroll ushr 4) and 0x03

        val dx = when (hCmd) {
            1 -> -TILE_W
            2 -> TILE_W
            else -> 0
        }
        val dy = when (vCmd) {
            1 -> -TILE_H
            2 -> TILE_H
            else -> 0
        }
        if (dx == 0 && dy == 0) return

        val copyBuf = colorIndices.copyOf()
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                var sx = x - dx
                var sy = y - dy
                val outOfBounds = sx < 0 || sx >= WIDTH || sy < 0 || sy >= HEIGHT
                if (outOfBounds) {
                    if (copy) {
                        sx = ((sx % WIDTH) + WIDTH) % WIDTH
                        sy = ((sy % HEIGHT) + HEIGHT) % HEIGHT
                        colorIndices[y * WIDTH + x] = copyBuf[sy * WIDTH + sx]
                    } else {
                        colorIndices[y * WIDTH + x] = color
                    }
                } else {
                    colorIndices[y * WIDTH + x] = copyBuf[sy * WIDTH + sx]
                }
            }
        }
    }

    private fun renderPixels() {
        for (i in colorIndices.indices) {
            val cIdx = colorIndices[i].toInt() and 0x0F
            pixels[i] = if (cIdx == transparentColorIndex) 0x00000000 else palette[cIdx]
        }
    }
}
