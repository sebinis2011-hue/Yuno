package com.yuno

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEnhancementSchedulerTest {
    @Test fun rydResultsAreReusedForTwentyFourHours() {
        val now = 100_000_000L
        assertTrue(
            VideoEnhancementScheduler.isCacheFresh(
                savedAt = now - VideoEnhancementScheduler.RYD_CACHE_TTL_MS + 1L,
                now = now,
                ttl = VideoEnhancementScheduler.RYD_CACHE_TTL_MS,
            ),
        )
        assertFalse(
            VideoEnhancementScheduler.isCacheFresh(
                savedAt = now - VideoEnhancementScheduler.RYD_CACHE_TTL_MS,
                now = now,
                ttl = VideoEnhancementScheduler.RYD_CACHE_TTL_MS,
            ),
        )
    }

    @Test fun rydRequestsAreSpacedByAtLeast750Milliseconds() {
        assertEquals(750L, VideoEnhancementScheduler.requestSpacingMs(isRyd = true))
        assertEquals(350L, VideoEnhancementScheduler.requestSpacingMs(isRyd = false))
    }

    @Test fun rydDailyBudgetLeavesHeadroomBelowProviderLimit() {
        assertTrue(VideoEnhancementScheduler.canUseRydBudget(8_999))
        assertFalse(VideoEnhancementScheduler.canUseRydBudget(9_000))
        assertFalse(VideoEnhancementScheduler.canUseRydBudget(10_000))
        assertFalse(VideoEnhancementScheduler.canUseRydBudget(-1))
    }

    @Test fun deArrowResultsAreReusedForTwentyFourHours() {
        val now = 120_000_000L
        assertTrue(
            VideoEnhancementScheduler.isCacheFresh(
                savedAt = now - VideoEnhancementScheduler.DEARROW_CACHE_TTL_MS + 1L,
                now = now,
                ttl = VideoEnhancementScheduler.DEARROW_CACHE_TTL_MS,
            ),
        )
        assertFalse(
            VideoEnhancementScheduler.isCacheFresh(
                savedAt = now - VideoEnhancementScheduler.DEARROW_CACHE_TTL_MS,
                now = now,
                ttl = VideoEnhancementScheduler.DEARROW_CACHE_TTL_MS,
            ),
        )
    }

    @Test fun retryAfterSupportsDeltaSeconds() {
        assertEquals(30_000L, VideoEnhancementApi.parseRetryAfterMs("30", nowEpochMs = 0L))
    }

    @Test fun retryAfterSupportsHttpDate() {
        val now = java.time.Instant.parse("2026-11-28T12:00:00Z").toEpochMilli()
        assertEquals(
            60_000L,
            VideoEnhancementApi.parseRetryAfterMs("Sat, 28 Nov 2026 12:01:00 GMT", nowEpochMs = now),
        )
    }

    @Test fun emptyRydResultsAreCachedForFiveMinutes() {
        val ttl = VideoEnhancementScheduler.RYD_EMPTY_CACHE_TTL_MS
        assertEquals(5 * 60 * 1000L, ttl)
        val now = 200_000_000L
        assertTrue(VideoEnhancementScheduler.isCacheFresh(now - ttl + 1L, now, ttl))
        assertFalse(VideoEnhancementScheduler.isCacheFresh(now - ttl, now, ttl))
    }

    @Test fun emptyDeArrowResultsKeepTheirSeparateTwelveHourCooldown() {
        assertEquals(12 * 60 * 60 * 1000L, VideoEnhancementScheduler.DEARROW_EMPTY_CACHE_TTL_MS)
    }

    @Test fun failedEnhancementRequestsUseTheFortyFiveSecondCooldown() {
        assertEquals(45 * 1000L, VideoEnhancementScheduler.ENHANCEMENT_FAILURE_RETRY_MS)
    }

    @Test fun pendingQueueAcceptsRequestsBelowItsLimit() {
        assertTrue(
            VideoEnhancementScheduler.shouldAcceptPendingRequest(
                pendingCount = 63,
                maxPending = 64,
                incomingPriority = 1,
                lowestQueuedPriority = 0,
            ),
        )
    }

    @Test fun visibleRequestCanDisplaceSpeculativePrefetchWhenQueueIsFull() {
        assertTrue(
            VideoEnhancementScheduler.shouldAcceptPendingRequest(
                pendingCount = 64,
                maxPending = 64,
                incomingPriority = 1,
                lowestQueuedPriority = 0,
            ),
        )
    }

    @Test fun fullQueueDoesNotDisplaceEqualOrHigherPriorityWork() {
        assertFalse(
            VideoEnhancementScheduler.shouldAcceptPendingRequest(
                pendingCount = 64,
                maxPending = 64,
                incomingPriority = 1,
                lowestQueuedPriority = 1,
            ),
        )
        assertFalse(
            VideoEnhancementScheduler.shouldAcceptPendingRequest(
                pendingCount = 64,
                maxPending = 64,
                incomingPriority = 0,
                lowestQueuedPriority = 1,
            ),
        )
    }

    @Test fun fullQueueRejectsWhenThereIsNoEvictableQueuedTask() {
        assertFalse(
            VideoEnhancementScheduler.shouldAcceptPendingRequest(
                pendingCount = 64,
                maxPending = 64,
                incomingPriority = 2,
                lowestQueuedPriority = null,
            ),
        )
    }

    @Test fun transientRetryAndPriorityMapsStayBounded() {
        val retries = LinkedHashMap<String, Long>()
        val priorities = LinkedHashMap<String, Int>()
        repeat(VideoEnhancementScheduler.MAX_TRANSIENT_ENTRIES * 3) { index ->
            putBounded(retries, "retry-$index", index.toLong(), VideoEnhancementScheduler.MAX_TRANSIENT_ENTRIES)
            putBounded(priorities, "priority-$index", index, VideoEnhancementScheduler.MAX_TRANSIENT_ENTRIES)
        }
        assertEquals(VideoEnhancementScheduler.MAX_TRANSIENT_ENTRIES, retries.size)
        assertEquals(VideoEnhancementScheduler.MAX_TRANSIENT_ENTRIES, priorities.size)
        assertFalse(retries.containsKey("retry-0"))
        assertFalse(priorities.containsKey("priority-0"))
        assertEquals(1535L, retries["retry-1535"])
    }

    @Test fun cacheIsNotTrustedWhenDeviceClockMovesBackwards() {
        assertFalse(
            VideoEnhancementScheduler.isCacheFresh(
                savedAt = 2_000L,
                now = 1_000L,
                ttl = VideoEnhancementScheduler.RYD_CACHE_TTL_MS,
            ),
        )
    }
}
