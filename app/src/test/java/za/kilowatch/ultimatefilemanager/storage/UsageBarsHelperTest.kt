package za.kilowatch.ultimatefilemanager.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageBarsHelperTest {
    @Test fun percentFormatting() {
        assertEquals("0.0%", UsageBarsHelper.formatPercent(0f, 0L))
        assertEquals("<0.1%", UsageBarsHelper.formatPercent(0.04f, 10L))
        assertEquals("42.5%", UsageBarsHelper.formatPercent(42.5f, 100L))
        assertEquals("100.0%", UsageBarsHelper.formatPercent(100f, 100L))
    }

    @Test fun globEscapeEscapesMetacharacters() {
        assertEquals("/a[*]b[?]c[[]d", UsageBarsHelper.globEscape("/a*b?c[d"))
        assertEquals("/plain_name%", UsageBarsHelper.globEscape("/plain_name%"))
    }
}