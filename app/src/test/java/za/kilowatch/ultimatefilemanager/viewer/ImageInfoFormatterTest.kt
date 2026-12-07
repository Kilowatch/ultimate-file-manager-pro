package za.kilowatch.ultimatefilemanager.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageInfoFormatterTest {

    @Test
    fun orientationSwapsWidthAndHeightFor90And270() {
        assertEquals(3000 to 4000, ImageInfoFormatter.applyExifOrientationToDimensions(4000, 3000, 6))
        assertEquals(3000 to 4000, ImageInfoFormatter.applyExifOrientationToDimensions(4000, 3000, 8))
        assertEquals(4000 to 3000, ImageInfoFormatter.applyExifOrientationToDimensions(4000, 3000, 1))
        assertEquals(4000 to 3000, ImageInfoFormatter.applyExifOrientationToDimensions(4000, 3000, 3))
    }

    @Test
    fun exifFormattersHandleValidAndMissingValuesGracefully() {
        assertEquals("f/1.8", ImageInfoFormatter.formatAperture("1.8"))
        assertEquals("f/2", ImageInfoFormatter.formatAperture("20/10"))
        assertEquals("f/16", ImageInfoFormatter.formatApertureFromApex("8.0"))
        assertEquals("f/2.8", ImageInfoFormatter.formatApertureFromApex("3.0"))
        assertNull(ImageInfoFormatter.formatAperture("0/0"))
        assertNull(ImageInfoFormatter.formatAperture(null))

        assertEquals("1/125 s", ImageInfoFormatter.formatShutterSpeed("0.008"))
        assertEquals("2 s", ImageInfoFormatter.formatShutterSpeed("2.0"))
        assertNull(ImageInfoFormatter.formatShutterSpeed(""))

        assertEquals("ISO 400", ImageInfoFormatter.formatIso("400"))
        assertNull(ImageInfoFormatter.formatIso("0"))

        assertEquals("24 mm", ImageInfoFormatter.formatFocalLength("24/1"))
        assertEquals("4.3 mm", ImageInfoFormatter.formatFocalLength("4.25"))

        assertEquals("37.77490, -122.41940", ImageInfoFormatter.formatGps(37.7749, -122.4194))
        assertNull(ImageInfoFormatter.formatGps(0.0, 0.0))
        assertNull(ImageInfoFormatter.formatGps(null, 12.0))

        assertEquals("Samsung Galaxy S24", ImageInfoFormatter.formatCameraMakeModel("Samsung", "Samsung Galaxy S24"))
        assertEquals("Canon EOS R5", ImageInfoFormatter.formatCameraMakeModel("Canon", "EOS R5"))
        assertNull(ImageInfoFormatter.formatCameraMakeModel("", null))
    }
}
