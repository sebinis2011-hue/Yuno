package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsMemoryBoundsTest {
    @Test fun recentIdSetEvictsOldEntriesAndRefreshesRepeatedIds() {
        val ids = BoundedIdSet(3)
        ids.add("a")
        ids.add("b")
        ids.add("c")
        assertFalse(ids.add("a"))
        ids.add("d")

        assertEquals(3, ids.size)
        assertTrue("a" in ids)
        assertFalse("b" in ids)
        assertTrue("d" in ids)
    }

    @Test fun recentIdSetNeverExceedsItsCapacity() {
        val ids = BoundedIdSet(128)
        repeat(5_000) { ids.add("video-$it") }

        assertEquals(128, ids.size)
        assertFalse("video-0" in ids)
        assertTrue("video-4999" in ids)
    }
}
