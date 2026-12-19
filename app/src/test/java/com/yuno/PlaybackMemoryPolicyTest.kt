package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackMemoryPolicyTest {
    @Test
    fun allocatorBudgetIsCappedForLargeHeapDevices() {
        assertEquals(64L * 1024L * 1024L, PlaybackMemoryPolicy.allocatorBudgetBytes(256))
        assertEquals(128L * 1024L * 1024L, PlaybackMemoryPolicy.allocatorBudgetBytes(512))
        assertEquals(128L * 1024L * 1024L, PlaybackMemoryPolicy.allocatorBudgetBytes(1024))
    }

    @Test
    fun allocatorBudgetKeepsMinimumOnSmallHeapDevices() {
        assertEquals(64L * 1024L * 1024L, PlaybackMemoryPolicy.allocatorBudgetBytes(64))
    }

    @Test
    fun playbackBuffersHaveFiniteBounds() {
        assertEquals(15_000, PlaybackMemoryPolicy.MIN_AHEAD_MS)
        assertEquals(90_000, PlaybackMemoryPolicy.MAX_BUFFER_MS)
        assertEquals(30_000, PlaybackMemoryPolicy.BACK_BUFFER_MS)
    }
}
