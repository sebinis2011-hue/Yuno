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

    @Test fun rydRequestSpacingStaysBelowTheDocumentedPerMinuteLimit() {
        assertTrue(VideoEnhancementScheduler.requestSpacingMs(isRyd = true) >= 600L)
        assertTrue(VideoEnhancementScheduler.requestSpacingMs(isRyd = false) < 600L)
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

    @Test fun emptyVoteResultsAreCachedLongerThanAQuickSwipeSession() {
        assertTrue(VideoEnhancementScheduler.RYD_EMPTY_CACHE_TTL_MS >= 6 * 60 * 60 * 1000L)
        assertTrue(VideoEnhancementScheduler.DEARROW_EMPTY_CACHE_TTL_MS >= 12 * 60 * 60 * 1000L)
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
