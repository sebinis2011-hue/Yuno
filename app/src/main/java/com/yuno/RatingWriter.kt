package com.yuno

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Serializes YouTube rating writes per video. Rapid Like/Dislike taps must reach InnerTube
 * in tap order; a failed earlier request must not overwrite a newer optimistic selection.
 */
internal class RatingWriter {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val confirmed = ConcurrentHashMap<String, LikeStatus>()

    fun confirm(videoId: String, rating: LikeStatus) {
        confirmed[videoId] = rating
    }

    suspend fun write(
        videoId: String,
        before: LikeStatus,
        target: LikeStatus,
        call: suspend () -> Unit,
        rollback: (LikeStatus) -> Unit,
    ) {
        val mutex = locks.getOrPut(videoId) { Mutex() }
        mutex.withLock {
            try {
                call()
                confirmed[videoId] = target
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                rollback(confirmed[videoId] ?: before)
                throw error
            }
        }
    }
}
