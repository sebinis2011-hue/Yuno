package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class ShortsCountFormatTest {
    @Test fun japaneseCountsUseManAndOkuUnits() {
        assertEquals("1万", formatShortCount(10_000, Locale.JAPANESE))
        assertEquals("1.2万", formatShortCount(12_345, Locale.JAPANESE))
        assertEquals("1.2億", formatShortCount(123_456_789, Locale.JAPANESE))
    }

    @Test fun englishCountsKeepKAndMUnits() {
        assertEquals("1.2K", formatShortCount(1_234, Locale.US))
        assertEquals("10K", formatShortCount(10_000, Locale.US))
        assertEquals("1.2M", formatShortCount(1_234_567, Locale.US))
    }
}
