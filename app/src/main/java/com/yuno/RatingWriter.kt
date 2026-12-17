package com.yuno

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.LinkedHashMap

/**
 * Serializes YouTube rating writes per video. Rapid Like/Dislike taps must reach InnerTube
 * in tap order; a failed earlier request must not overwrite a newer optimistic selection.
 *
 * Fixed lock stripes and a bounded confirmation LRU prevent an endless Shorts session from
 * retaining one Mutex and one rating for every video ever visited.
 */
internal class RatingWriter {
    // Hash collisions only serialize unrelated videos; they never allow same-video writes to race.
    private val locks = Array(64) { Mutex() }
    private val confirmed = object : LinkedHashMap<String, LikeStatus>(CONFIRMED_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LikeStatus>?): Boolean =
            size > CONFIRMED_CAPACITY
    }

    fun confirm(videoId: String, rating: LikeStatus) {
        synchronized(confirmed) { confirmed[videoId] = rating }
    }

    internal val retainedConfirmationCount: Int
        get() = synchronized(confirmed) { confirmed.size }

    suspend fun write(
        videoId: String,
        before: LikeStatus,
        target: LikeStatus,
        call: suspend () -> Unit,
        rollback: (LikeStatus) -> Unit,
    ) {
        val mutex = locks[(videoId.hashCode() and Int.MAX_VALUE) % locks.size]
        mutex.withLock {
            try {
                call()
                confirm(videoId, target)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val lastConfirmed = synchronized(confirmed) { confirmed[videoId] } ?: before
                rollback(lastConfirmed)
                throw error
            }
        }
    }

    private companion object {
        const val CONFIRMED_CAPACITY = 256
    }
}
