package com.yuno

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsHistorySyncGateTest {
    @Test
    fun doesNotSendHistoryWhenSignedOutOrSyncIsDisabled() {
        val gate = ShortsHistorySyncGate()
        assertFalse(gate.tryStart("abcdefghijk", signedIn = false, syncEnabled = true, nowElapsedMs = 0L))
        assertFalse(gate.tryStart("abcdefghijk", signedIn = true, syncEnabled = false, nowElapsedMs = 0L))
    }

    @Test
    fun preventsDuplicateConcurrentHistoryPings() {
        val gate = ShortsHistorySyncGate()
        assertTrue(gate.tryStart("abcdefghijk", signedIn = true, syncEnabled = true, nowElapsedMs = 0L))
        assertFalse(gate.tryStart("abcdefghijk", signedIn = true, syncEnabled = true, nowElapsedMs = 1L))
    }

    @Test
    fun retriesAfterAFailedRequestCooldownAndStopsAfterSuccess() {
        val gate = ShortsHistorySyncGate(retryDelayMs = 30_000L)
        assertTrue(gate.tryStart("abcdefghijk", true, true, 0L))
        gate.finish("abcdefghijk", succeeded = false, nowElapsedMs = 1L)

        assertFalse(gate.tryStart("abcdefghijk", true, true, 30_000L))
        assertTrue(gate.tryStart("abcdefghijk", true, true, 30_001L))
        gate.finish("abcdefghijk", succeeded = true, nowElapsedMs = 30_002L)

        assertFalse(gate.tryStart("abcdefghijk", true, true, 90_000L))
    }

    @Test
    fun boundsCompletedAndFailedVideoTracking() {
        val gate = ShortsHistorySyncGate(retryDelayMs = 1L, maxCompletedIds = 2, maxRetryEntries = 2)
        listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc").forEachIndexed { index, id ->
            assertTrue(gate.tryStart(id, true, true, index.toLong()))
            gate.finish(id, succeeded = true, nowElapsedMs = index.toLong())
        }
        // The oldest completed ID is evicted, while the most recent two remain deduplicated.
        assertTrue(gate.tryStart("aaaaaaaaaaa", true, true, 10L))
        assertFalse(gate.tryStart("bbbbbbbbbbb", true, true, 10L))
        assertFalse(gate.tryStart("ccccccccccc", true, true, 10L))
    }
}
