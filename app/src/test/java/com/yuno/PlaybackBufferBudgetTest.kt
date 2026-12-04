package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackBufferBudgetTest {
    private val mib = 1024L * 1024L

    @Test
    fun normalMemoryClassUsesQuarterBudget() {
        assertEquals(64L * mib, calculatePlaybackBufferBudgetBytes(256, false))
    }

    @Test
    fun lowRamDeviceUsesSmallerBudget() {
        assertEquals(51L * mib + 200L * 1024L, calculatePlaybackBufferBudgetBytes(256, true))
    }

    @Test
    fun budgetIsClampedForSmallAndLargeDevices() {
        assertEquals(32L * mib, calculatePlaybackBufferBudgetBytes(64, true))
        assertEquals(96L * mib, calculatePlaybackBufferBudgetBytes(1024, false))
    }
}
