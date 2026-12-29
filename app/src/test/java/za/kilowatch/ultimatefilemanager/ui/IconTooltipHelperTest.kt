package za.kilowatch.ultimatefilemanager.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IconTooltipHelperTest {

    @Test
    fun `qualifying clickable icon-only control attaches tooltip`() {
        assertTrue(
            IconTooltipHelper.shouldAttachTooltip(
                isClickable = true,
                isLongClickable = false,
                hasExistingTooltip = false,
                isExcluded = false,
                isZeroSizeGone = false,
                isIconOnlyControl = true,
                contentDescription = "Search"
            )
        )
    }

    @Test
    fun `non-clickable decorative icon is rejected to prevent click stealing`() {
        assertFalse(
            IconTooltipHelper.shouldAttachTooltip(
                isClickable = false,
                isLongClickable = false,
                hasExistingTooltip = false,
                isExcluded = false,
                isZeroSizeGone = false,
                isIconOnlyControl = true,
                contentDescription = "Settings icon"
            )
        )
    }

    @Test
    fun `long-clickable button is rejected to protect existing long-press menus`() {
        assertFalse(
            IconTooltipHelper.shouldAttachTooltip(
                isClickable = true,
                isLongClickable = true,
                hasExistingTooltip = false,
                isExcluded = false,
                isZeroSizeGone = false,
                isIconOnlyControl = true,
                contentDescription = "Grid view"
            )
        )
    }

    @Test
    fun `excluded touch-drag view is rejected`() {
        assertFalse(
            IconTooltipHelper.shouldAttachTooltip(
                isClickable = true,
                isLongClickable = false,
                hasExistingTooltip = false,
                isExcluded = true,
                isZeroSizeGone = false,
                isIconOnlyControl = true,
                contentDescription = "Resize handle"
            )
        )
    }

    @Test
    fun `zero-size gone stub and blank contentDescription are rejected`() {
        assertFalse(
            IconTooltipHelper.shouldAttachTooltip(
                isClickable = true,
                isLongClickable = false,
                hasExistingTooltip = false,
                isExcluded = false,
                isZeroSizeGone = true,
                isIconOnlyControl = true,
                contentDescription = "Hidden stub"
            )
        )
        assertFalse(
            IconTooltipHelper.shouldAttachTooltip(
                isClickable = true,
                isLongClickable = false,
                hasExistingTooltip = false,
                isExcluded = false,
                isZeroSizeGone = false,
                isIconOnlyControl = true,
                contentDescription = "   "
            )
        )
        assertFalse(
            IconTooltipHelper.shouldAttachTooltip(
                isClickable = true,
                isLongClickable = false,
                hasExistingTooltip = true,
                isExcluded = false,
                isZeroSizeGone = false,
                isIconOnlyControl = true,
                contentDescription = "Already has tooltip"
            )
        )
    }
}
