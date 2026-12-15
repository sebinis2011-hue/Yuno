package com.yuno

/**
 * Deduplicates remote Shorts history pings, honors the user's sync setting, and backs off after
 * failures. The completed-ID window is bounded so a long Shorts session cannot grow forever.
 */
internal class ShortsHistorySyncGate(
    private val retryDelayMs: Long = 30_000L,
    private val maxCompletedIds: Int = 512,
    private val maxRetryEntries: Int = 128,
) {
    private val completed = LinkedHashSet<String>()
    private val inFlight = HashSet<String>()
    private val retryAt = LinkedHashMap<String, Long>()

    @Synchronized
    fun tryStart(videoId: String, signedIn: Boolean, syncEnabled: Boolean, nowElapsedMs: Long): Boolean {
        if (!signedIn || !syncEnabled || videoId.isBlank()) return false
        if (videoId in completed || videoId in inFlight) return false
        if (nowElapsedMs < (retryAt[videoId] ?: 0L)) return false
        retryAt.remove(videoId)
        return inFlight.add(videoId)
    }

    @Synchronized
    fun finish(videoId: String, succeeded: Boolean, nowElapsedMs: Long) {
        inFlight.remove(videoId)
        if (succeeded) {
            retryAt.remove(videoId)
            completed.remove(videoId)
            completed.add(videoId)
            while (completed.size > maxCompletedIds) {
                completed.remove(completed.first())
            }
        } else {
            retryAt.remove(videoId)
            retryAt[videoId] = nowElapsedMs + retryDelayMs
            while (retryAt.size > maxRetryEntries) {
                retryAt.remove(retryAt.keys.first())
            }
        }
    }
}
