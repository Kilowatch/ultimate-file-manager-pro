package za.kilowatch.ultimatefilemanager.viewer

/**
 * Pure-JVM TIFF / Adobe DNG binary header and SubIFD preview parser.
 *
 * Intentionally has ZERO Android SDK imports and ZERO `android.util.Log` calls so it can be
 * exercised directly by plain JUnit tests and over any [SeekableSource] (local files, SAF
 * ParcelFileDescriptors, or network `IRandomAccessFile` streams).
 */
object RawTiffParser {

    const val COMPRESSION_JPEG_OLD = 6
    const val COMPRESSION_JPEG = 7
    const val COMPRESSION_JXL = 52546

    private const val TAG_NEW_SUBFILE_TYPE = 0x00FE
    private const val TAG_IMAGE_WIDTH = 0x0100
    private const val TAG_IMAGE_LENGTH = 0x0101
    private const val TAG_COMPRESSION = 0x0103
    private const val TAG_STRIP_OFFSETS = 0x0111
    private const val TAG_ORIENTATION = 0x0112
    private const val TAG_STRIP_BYTE_COUNTS = 0x0117
    private const val TAG_SUB_IFDS = 0x014A
    private const val TAG_JPEG_INTERCHANGE_FORMAT = 0x0201
    private const val TAG_JPEG_INTERCHANGE_FORMAT_LENGTH = 0x0202
    private const val TAG_DNG_VERSION = 0xC612

    private const val TYPE_BYTE = 1
    private const val TYPE_SHORT = 3
    private const val TYPE_LONG = 4
    private const val TYPE_IFD = 13

    private const val MAX_PREVIEW_BYTES = 20 * 1024 * 1024
    private const val MAX_IFD_ENTRIES = 512
    private const val MAX_SUB_IFDS = 16

    /**
     * Minimal random-access reader abstraction for local, SAF, network, and test sources.
     */
    interface SeekableSource {
        fun size(): Long
        fun readAt(offset: Long, buffer: ByteArray, length: Int): Int
    }

    /**
     * In-memory [SeekableSource] backed by a [ByteArray].
     */
    class ByteArraySeekableSource(private val data: ByteArray) : SeekableSource {
        override fun size(): Long = data.size.toLong()
        override fun readAt(offset: Long, buffer: ByteArray, length: Int): Int {
            if (offset < 0 || offset >= data.size || length <= 0) return -1
            val toCopy = minOf(length, data.size - offset.toInt(), buffer.size)
            System.arraycopy(data, offset.toInt(), buffer, 0, toCopy)
            return toCopy
        }
    }

    /**
     * Describes an embedded JPEG or JPEG-XL preview slice located inside a TIFF/DNG/RAW container.
     */
    data class PreviewSlice(
        val offset: Long,
        val length: Int,
        val compression: Int,
        val width: Int,
        val height: Int,
        val orientation: Int
    )

    private data class IfdInfo(
        val newSubfileType: Int = -1,
        val width: Int = 0,
        val height: Int = 0,
        val compression: Int = 0,
        val orientation: Int = 0,
        val stripOffset: Long = -1L,
        val stripByteCount: Long = -1L,
        val stripCount: Int = 0,
        val jpegOffset: Long = -1L,
        val jpegLength: Long = -1L,
        val subIfdOffsets: List<Long> = emptyList(),
        val hasDngVersion: Boolean = false,
        val nextIfdOffset: Long = 0L
    )

    /**
     * Returns true iff [bytes] begins with a valid TIFF header (`II*\0` or `MM\0*`) AND
     * IFD0 contains TIFF Tag `0xC612` (`DNGVersion`). Plain TIFF files return `false`.
     */
    fun isDngHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        return isDngSource(ByteArraySeekableSource(bytes))
    }

    /**
     * Returns true iff [seekable] begins with a valid TIFF header AND IFD0 contains Tag `0xC612` (`DNGVersion`).
     */
    fun isDngSource(seekable: SeekableSource): Boolean {
        val header = readExact(seekable, 0L, 8) ?: return false
        val littleEndian = parseTiffMagic(header) ?: return false
        val ifd0Offset = readUInt32(header, 4, littleEndian)
        if (ifd0Offset < 8L || ifd0Offset >= seekable.size()) return false
        val ifd0 = parseIfd(seekable, ifd0Offset, littleEndian) ?: return false
        return ifd0.hasDngVersion
    }

    /**
     * Scans IFD0, its `SubIFDs` (`0x014A`), and IFD1 to locate the best embedded JPEG or JPEG-XL
     * preview slice without reading the full RAW sensor payload.
     */
    fun findBestEmbeddedPreview(seekable: SeekableSource): PreviewSlice? {
        val fileSize = seekable.size()
        if (fileSize < 16L) return null
        val header = readExact(seekable, 0L, 8) ?: return null
        val littleEndian = parseTiffMagic(header) ?: return null
        val ifd0Offset = readUInt32(header, 4, littleEndian)
        if (ifd0Offset < 8L || ifd0Offset >= fileSize) return null

        val ifd0 = parseIfd(seekable, ifd0Offset, littleEndian) ?: return null
        val orientation = ifd0.orientation.takeIf { it in 1..8 } ?: 1

        val visited = HashSet<Long>()
        val queue = ArrayDeque<Pair<Long, IfdInfo?>>()
        visited.add(ifd0Offset)
        queue.add(ifd0Offset to ifd0)

        val candidates = mutableListOf<PreviewSlice>()

        while (queue.isNotEmpty() && visited.size <= 32) {
            val (offset, parsed) = queue.removeFirst()
            val ifd = parsed ?: parseIfd(seekable, offset, littleEndian) ?: continue
            val effectiveOrient = ifd.orientation.takeIf { it in 1..8 } ?: orientation

            // Candidate 1: JPEGInterchangeFormat (0x0201 / 0x0202) — common in IFD1 & SubIFDs
            if (ifd.jpegOffset > 0L && ifd.jpegLength in 128L..MAX_PREVIEW_BYTES.toLong() &&
                ifd.jpegOffset + ifd.jpegLength <= fileSize
            ) {
                candidates.add(
                    PreviewSlice(
                        offset = ifd.jpegOffset,
                        length = ifd.jpegLength.toInt(),
                        compression = COMPRESSION_JPEG,
                        width = ifd.width,
                        height = ifd.height,
                        orientation = effectiveOrient
                    )
                )
            }

            // Candidate 2: Single-strip JPEG (6/7) or JPEG-XL (52546) preview
            val isPreviewCompression = ifd.compression == COMPRESSION_JPEG_OLD ||
                ifd.compression == COMPRESSION_JPEG ||
                ifd.compression == COMPRESSION_JXL
            if (isPreviewCompression && ifd.stripCount == 1 &&
                ifd.stripOffset > 0L && ifd.stripByteCount in 128L..MAX_PREVIEW_BYTES.toLong() &&
                ifd.stripOffset + ifd.stripByteCount <= fileSize
            ) {
                candidates.add(
                    PreviewSlice(
                        offset = ifd.stripOffset,
                        length = ifd.stripByteCount.toInt(),
                        compression = ifd.compression,
                        width = ifd.width,
                        height = ifd.height,
                        orientation = effectiveOrient
                    )
                )
            }

            for (subOff in ifd.subIfdOffsets) {
                if (subOff in 8L until fileSize && visited.add(subOff)) {
                    queue.add(subOff to null)
                }
            }
            if (ifd.nextIfdOffset in 8L until fileSize && visited.add(ifd.nextIfdOffset)) {
                queue.add(ifd.nextIfdOffset to null)
            }
        }

        if (candidates.isEmpty()) return null

        // Prefer JPEG previews over JXL previews; among equals prefer largest pixel area (or byte length)
        return candidates.maxWithOrNull(
            compareBy<PreviewSlice> { if (it.compression == COMPRESSION_JXL) 0 else 1 }
                .thenBy { it.width.toLong() * it.height.toLong() }
                .thenBy { it.length }
        )
    }

    /**
     * Reads full-resolution sensor dimensions (width x height) from TIFF/DNG IFDs, preferring
     * `NewSubfileType == 0` (full-resolution main image) over reduced-resolution previews.
     */
    fun readTiffDimensions(seekable: SeekableSource): Pair<Int, Int>? {
        val fileSize = seekable.size()
        if (fileSize < 16L) return null
        val header = readExact(seekable, 0L, 8) ?: return null
        val littleEndian = parseTiffMagic(header) ?: return null
        val ifd0Offset = readUInt32(header, 4, littleEndian)
        if (ifd0Offset < 8L || ifd0Offset >= fileSize) return null

        val ifd0 = parseIfd(seekable, ifd0Offset, littleEndian) ?: return null
        val allIfds = mutableListOf(ifd0)
        for (subOff in ifd0.subIfdOffsets) {
            if (subOff in 8L until fileSize) {
                parseIfd(seekable, subOff, littleEndian)?.let { allIfds.add(it) }
            }
        }

        // Prefer NewSubfileType == 0 (full-resolution image) with largest area
        val fullRes = allIfds
            .filter { it.newSubfileType == 0 && it.width > 0 && it.height > 0 }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
        if (fullRes != null) return fullRes.width to fullRes.height

        // Fallback: largest dimensions across IFD0 + SubIFDs
        val largest = allIfds
            .filter { it.width > 0 && it.height > 0 }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
        return largest?.let { it.width to it.height }
    }

    private fun parseTiffMagic(header: ByteArray): Boolean? {
        if (header.size < 4) return null
        val b0 = header[0].toInt() and 0xFF
        val b1 = header[1].toInt() and 0xFF
        val b2 = header[2].toInt() and 0xFF
        val b3 = header[3].toInt() and 0xFF
        return when {
            b0 == 0x49 && b1 == 0x49 && b2 == 0x2A && b3 == 0x00 -> true  // "II*\0" little-endian
            b0 == 0x4D && b1 == 0x4D && b2 == 0x00 && b3 == 0x2A -> false // "MM\0*" big-endian
            else -> null
        }
    }

    private fun parseIfd(seekable: SeekableSource, offset: Long, littleEndian: Boolean): IfdInfo? {
        val countBytes = readExact(seekable, offset, 2) ?: return null
        val entryCount = readUInt16(countBytes, 0, littleEndian)
        if (entryCount <= 0 || entryCount > MAX_IFD_ENTRIES) return null

        val tableSize = entryCount * 12 + 4
        val table = readExact(seekable, offset + 2L, tableSize) ?: return null

        var newSubfileType = -1
        var width = 0
        var height = 0
        var compression = 0
        var orientation = 0
        var stripOffset = -1L
        var stripByteCount = -1L
        var stripCount = 0
        var jpegOffset = -1L
        var jpegLength = -1L
        val subIfdOffsets = mutableListOf<Long>()
        var hasDngVersion = false

        for (i in 0 until entryCount) {
            val base = i * 12
            val tag = readUInt16(table, base, littleEndian)
            val type = readUInt16(table, base + 2, littleEndian)
            val count = readUInt32(table, base + 4, littleEndian)

            when (tag) {
                TAG_DNG_VERSION -> hasDngVersion = true
                TAG_NEW_SUBFILE_TYPE -> newSubfileType = readScalarValue(table, base + 8, type, littleEndian).toInt()
                TAG_IMAGE_WIDTH -> width = readScalarValue(table, base + 8, type, littleEndian).toInt()
                TAG_IMAGE_LENGTH -> height = readScalarValue(table, base + 8, type, littleEndian).toInt()
                TAG_COMPRESSION -> compression = readScalarValue(table, base + 8, type, littleEndian).toInt()
                TAG_ORIENTATION -> orientation = readScalarValue(table, base + 8, type, littleEndian).toInt()
                TAG_STRIP_OFFSETS -> {
                    stripCount = count.toInt()
                    if (count == 1L) {
                        stripOffset = readScalarValue(table, base + 8, type, littleEndian)
                    }
                }
                TAG_STRIP_BYTE_COUNTS -> {
                    if (count == 1L) {
                        stripByteCount = readScalarValue(table, base + 8, type, littleEndian)
                    }
                }
                TAG_JPEG_INTERCHANGE_FORMAT -> {
                    jpegOffset = readScalarValue(table, base + 8, type, littleEndian)
                }
                TAG_JPEG_INTERCHANGE_FORMAT_LENGTH -> {
                    jpegLength = readScalarValue(table, base + 8, type, littleEndian)
                }
                TAG_SUB_IFDS -> {
                    if (count == 1L) {
                        val sub = readScalarValue(table, base + 8, type, littleEndian)
                        if (sub > 0L) subIfdOffsets.add(sub)
                    } else if (count in 2L..MAX_SUB_IFDS.toLong() && (type == TYPE_LONG || type == TYPE_IFD)) {
                        val arrayOff = readUInt32(table, base + 8, littleEndian)
                        val arrBytes = readExact(seekable, arrayOff, count.toInt() * 4)
                        if (arrBytes != null) {
                            for (j in 0 until count.toInt()) {
                                val sub = readUInt32(arrBytes, j * 4, littleEndian)
                                if (sub > 0L) subIfdOffsets.add(sub)
                            }
                        }
                    }
                }
            }
        }

        val nextIfdOffset = readUInt32(table, entryCount * 12, littleEndian)
        return IfdInfo(
            newSubfileType = newSubfileType,
            width = width,
            height = height,
            compression = compression,
            orientation = orientation,
            stripOffset = stripOffset,
            stripByteCount = stripByteCount,
            stripCount = stripCount,
            jpegOffset = jpegOffset,
            jpegLength = jpegLength,
            subIfdOffsets = subIfdOffsets,
            hasDngVersion = hasDngVersion,
            nextIfdOffset = nextIfdOffset
        )
    }

    private fun readScalarValue(buf: ByteArray, offset: Int, type: Int, littleEndian: Boolean): Long {
        return when (type) {
            TYPE_BYTE -> (buf[offset].toInt() and 0xFF).toLong()
            TYPE_SHORT -> readUInt16(buf, offset, littleEndian).toLong()
            TYPE_LONG, TYPE_IFD -> readUInt32(buf, offset, littleEndian)
            else -> readUInt32(buf, offset, littleEndian)
        }
    }

    private fun readUInt16(buf: ByteArray, offset: Int, littleEndian: Boolean): Int {
        val b0 = buf[offset].toInt() and 0xFF
        val b1 = buf[offset + 1].toInt() and 0xFF
        return if (littleEndian) (b0 or (b1 shl 8)) else ((b0 shl 8) or b1)
    }

    private fun readUInt32(buf: ByteArray, offset: Int, littleEndian: Boolean): Long {
        val b0 = (buf[offset].toInt() and 0xFF).toLong()
        val b1 = (buf[offset + 1].toInt() and 0xFF).toLong()
        val b2 = (buf[offset + 2].toInt() and 0xFF).toLong()
        val b3 = (buf[offset + 3].toInt() and 0xFF).toLong()
        return if (littleEndian) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    private fun readExact(seekable: SeekableSource, offset: Long, length: Int): ByteArray? {
        if (offset < 0L || length <= 0 || offset + length > seekable.size()) return null
        val buf = ByteArray(length)
        var total = 0
        while (total < length) {
            val chunk = if (total == 0) {
                seekable.readAt(offset, buf, length)
            } else {
                val tmp = ByteArray(length - total)
                val n = seekable.readAt(offset + total, tmp, tmp.size)
                if (n > 0) System.arraycopy(tmp, 0, buf, total, n)
                n
            }
            if (chunk <= 0) return null
            total += chunk
        }
        return buf
    }
}
