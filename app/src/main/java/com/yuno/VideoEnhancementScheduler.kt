package com.yuno

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.PriorityQueue
import java.util.LinkedHashMap

/**
 * One gate for community metadata requests. It keeps results across app restarts, merges duplicate
 * requests, prioritizes the item being watched, and spaces network calls so RYD and DeArrow do not
 * compete with video extraction or flood their services.
 */
internal enum class EnhancementPriority(val weight: Int) {
    Prefetch(0),
    Visible(1),
    Playing(2),
}

internal object VideoEnhancementScheduler {
    // RYD's own database refreshes dislike data only every 2–3 days; keep a local result for a day.
    internal const val RYD_CACHE_TTL_MS = 24 * 60 * 60 * 1000L
    internal const val DEARROW_CACHE_TTL_MS = 24 * 60 * 60 * 1000L
    // A 404/no-vote answer should not be requested again every five minutes while scrolling.
    internal const val RYD_EMPTY_CACHE_TTL_MS = 5 * 60 * 1000L
    internal const val DEARROW_EMPTY_CACHE_TTL_MS = 12 * 60 * 60 * 1000L
    internal const val ENHANCEMENT_FAILURE_RETRY_MS = 45 * 1000L
    private const val MIN_REQUEST_SPACING_MS = 350L
    internal const val RYD_MIN_REQUEST_SPACING_MS = 750L
    internal const val RYD_MAX_DAILY_REQUESTS = 9_000
    private const val UTC_DAY_MS = 24 * 60 * 60 * 1000L
    private const val RYD_DAY_KEY = "ryd_request_day_utc"
    private const val RYD_COUNT_KEY = "ryd_request_count"
    private const val RYD_RATE_LIMIT_KEY = "retry_at_ryd"
    private const val DEARROW_RATE_LIMIT_KEY = "retry_at_dearrow"
    private const val MAX_CACHE_ENTRIES = 512
    internal const val MAX_TRANSIENT_ENTRIES = 512
    internal const val MAX_PENDING_REQUESTS = 64
    private const val PREFS = "video_enhancement_cache"
    private const val RYD_PREFIX = "cache_ryd_"
    private const val DEARROW_PREFIX = "cache_dearrow_"
    private const val TAG = "YunoEnhancements"

    private data class CacheLookup<T>(val hit: Boolean, val value: T?)
    private data class CacheEntry(val hit: Boolean, val json: JSONObject?)
    private class Task(
        val key: String,
        var priority: Int,
        val sequence: Long,
        val fetch: () -> Any?,
        val store: (Any?) -> Unit,
        val result: CompletableDeferred<Any?> = CompletableDeferred(),
    )

    private val lock = Any()
    private val queue = PriorityQueue<Task>(
        compareByDescending<Task> { it.priority }.thenBy { it.sequence },
    )
    private val pending = HashMap<String, Task>()
    /** A higher-priority request can arrive while its first caller is still reading disk cache. */
    private val priorityOverrides = LinkedHashMap<String, Int>()
    private val retryAfter = LinkedHashMap<String, Long>()
    private val providerBlockedUntil = HashMap<String, Long>()
    private val wakeups = Channel<Unit>(Channel.CONFLATED)
    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var preferences: SharedPreferences? = null
    private var workerStarted = false
    private var sequence = 0L
    private var lastRequestAt = 0L
    private var lastRydRequestAt = 0L
    private var rydBudgetBlockedUntil = 0L

    fun init(context: Context) {
        synchronized(lock) {
            preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (workerStarted) return
            workerStarted = true
            workerScope.launch {
                for (ignored in wakeups) drainQueue()
            }
        }
    }

    suspend fun votes(videoId: String, priority: EnhancementPriority): CommunityVotes? =
        request(
            key = RYD_PREFIX + videoId,
            priority = priority,
            readCache = { readVotes(videoId) },
            fetch = { VideoEnhancementApi.fetchVotes(videoId) },
            store = { writeVotes(videoId, it as CommunityVotes?) },
        )

    suspend fun branding(
        videoId: String,
        fallbackThumbnail: String?,
        fallbackDurationSec: Long,
        originalTitle: String,
        priority: EnhancementPriority,
    ): DeArrowBranding? = request(
        key = DEARROW_PREFIX + videoId,
        priority = priority,
        readCache = { readBranding(videoId) },
        fetch = { VideoEnhancementApi.fetchBranding(videoId, fallbackThumbnail, fallbackDurationSec, originalTitle) },
        store = { writeBranding(videoId, it as DeArrowBranding?) },
    )

    /** Raises a queued request without creating another API call. */
    fun promoteVotes(videoId: String, priority: EnhancementPriority) =
        promote(RYD_PREFIX + videoId, priority)

    /** DeArrow prefetches can be promoted when their Short becomes visible. */
    fun promoteBranding(videoId: String, priority: EnhancementPriority) =
        promote(DEARROW_PREFIX + videoId, priority)

    private fun promote(key: String, priority: EnhancementPriority) {
        synchronized(lock) {
            val task = pending[key]
            if (task == null) {
                putBounded(priorityOverrides, key, maxOf(priorityOverrides[key] ?: -1, priority.weight), MAX_TRANSIENT_ENTRIES)
            } else if (priority.weight > task.priority && queue.remove(task)) {
                task.priority = priority.weight
                queue.add(task)
                wakeups.trySend(Unit)
            }
        }
    }

    private suspend fun <T : Any> request(
        key: String,
        priority: EnhancementPriority,
        readCache: () -> CacheLookup<T>,
        fetch: () -> T?,
        store: (T?) -> Unit,
    ): T? {
        check(synchronized(lock) { workerStarted }) { "VideoEnhancementScheduler was not initialized" }

        val cached = withContext(Dispatchers.IO) { readCache() }
        if (cached.hit) {
            synchronized(lock) { priorityOverrides.remove(key) }
            return cached.value
        }

        // Back off per video after transient failures and per provider after HTTP 429.
        // The provider deadline is persisted so relaunching the app cannot bypass Retry-After.
        val waitForRetry = synchronized(lock) {
            val nowElapsed = SystemClock.elapsedRealtime()
            val nowWall = System.currentTimeMillis()
            val provider = providerFor(key)
            val savedUntil = preferences?.getLong(rateLimitKey(provider), 0L) ?: 0L
            val persistedWait = (savedUntil - nowWall).coerceAtLeast(0L)
            val providerWait = maxOf(
                providerBlockedUntil[provider]?.minus(nowElapsed)?.coerceAtLeast(0L) ?: 0L,
                persistedWait,
            )
            maxOf((retryAfter[key] ?: 0L) - nowElapsed, providerWait).coerceAtLeast(0L)
        }
        if (waitForRetry > 0L) delay(waitForRetry)

        val refreshed = withContext(Dispatchers.IO) { readCache() }
        if (refreshed.hit) {
            synchronized(lock) { priorityOverrides.remove(key) }
            return refreshed.value
        }

        if (key.startsWith(RYD_PREFIX) && synchronized(lock) {
                rydBudgetBlockedUntil > SystemClock.elapsedRealtime()
            }
        ) return null

        val task = synchronized(lock) {
            pending[key]?.also { existing ->
                if (priority.weight > existing.priority && queue.remove(existing)) {
                    existing.priority = priority.weight
                    queue.add(existing)
                }
            } ?: run {
                val effectivePriority = maxOf(priority.weight, priorityOverrides.remove(key) ?: -1)
                // Keep the queue bounded. A visible/playing request may displace speculative
                // prefetch work, but equal- or higher-priority work is never evicted.
                val lowestQueued = if (pending.size >= MAX_PENDING_REQUESTS) {
                    queue.minWithOrNull(compareBy<Task> { it.priority }.thenBy { it.sequence })
                } else null
                if (!shouldAcceptPendingRequest(
                        pendingCount = pending.size,
                        maxPending = MAX_PENDING_REQUESTS,
                        incomingPriority = effectivePriority,
                        lowestQueuedPriority = lowestQueued?.priority,
                    )
                ) {
                    null
                } else {
                    if (pending.size >= MAX_PENDING_REQUESTS) {
                        val evicted = checkNotNull(lowestQueued)
                        queue.remove(evicted)
                        if (pending[evicted.key] === evicted) pending.remove(evicted.key)
                        evicted.result.complete(null)
                    }
                    createTask(key, effectivePriority, fetch, store).also {
                        pending[key] = it
                        queue.add(it)
                    }
                }
            }
        } ?: return null
        wakeups.trySend(Unit)
        @Suppress("UNCHECKED_CAST")
        return task.result.await() as T?
    }

    private fun <T : Any> createTask(
        key: String,
        priority: Int,
        fetch: () -> T?,
        store: (T?) -> Unit,
    ): Task = Task(
        key = key,
        priority = priority,
        sequence = ++sequence,
        fetch = fetch,
        store = { value -> @Suppress("UNCHECKED_CAST") store(value as T?) },
    )

    /** Whether a new request can enter a full queue, optionally displacing lower-priority work. */
    internal fun shouldAcceptPendingRequest(
        pendingCount: Int,
        maxPending: Int,
        incomingPriority: Int,
        lowestQueuedPriority: Int?,
    ): Boolean = pendingCount < maxPending ||
        (lowestQueuedPriority != null && incomingPriority > lowestQueuedPriority)

    private suspend fun drainQueue() {
        while (true) {
            val task = synchronized(lock) { queue.poll() } ?: return
            try {
                val provider = providerFor(task.key)
                val providerWait = synchronized(lock) {
                    val elapsed = SystemClock.elapsedRealtime()
                    val wall = System.currentTimeMillis()
                    val memoryWait = (providerBlockedUntil[provider] ?: 0L) - elapsed
                    val persistedUntil = preferences?.getLong(rateLimitKey(provider), 0L) ?: 0L
                    maxOf(memoryWait, persistedUntil - wall).coerceAtLeast(0L)
                }
                // Tasks already queued before a 429 must obey the same provider-wide cooldown.
                if (providerWait > 0L) delay(providerWait)

                val isRyd = provider == "ryd"
                val spacing = if (isRyd) RYD_MIN_REQUEST_SPACING_MS else MIN_REQUEST_SPACING_MS
                val previousRequestAt = if (isRyd) lastRydRequestAt else lastRequestAt
                val now = SystemClock.elapsedRealtime()
                val wait = if (previousRequestAt == 0L) 0L
                    else (spacing - (now - previousRequestAt)).coerceAtLeast(0L)
                if (wait > 0L) delay(wait)

                if (isRyd && !reserveRydRequest()) {
                    // Stop asking until the next UTC day; do not burn the provider's daily quota.
                    task.store(null)
                    synchronized(lock) {
                        rydBudgetBlockedUntil = SystemClock.elapsedRealtime() + millisUntilUtcReset()
                        if (pending[task.key] === task) pending.remove(task.key)
                    }
                    task.result.complete(null)
                    continue
                }

                val requestedAt = SystemClock.elapsedRealtime()
                if (isRyd) lastRydRequestAt = requestedAt else lastRequestAt = requestedAt
                Log.d(TAG, "request ${task.key}")
                val value = task.fetch()
                task.store(value)

                synchronized(lock) {
                    retryAfter.remove(task.key)
                    if (pending[task.key] === task) pending.remove(task.key)
                }
                task.result.complete(value)
            } catch (error: Exception) {
                Log.w(TAG, "request failed: ${task.key}", error)
                val retryMs = (error as? EnhancementRateLimitException)?.retryAfterMs
                    ?: ENHANCEMENT_FAILURE_RETRY_MS
                synchronized(lock) {
                    putBounded(retryAfter, task.key, SystemClock.elapsedRealtime() + retryMs, MAX_TRANSIENT_ENTRIES)
                    if (error is EnhancementRateLimitException) {
                        val provider = providerFor(task.key)
                        providerBlockedUntil[provider] = SystemClock.elapsedRealtime() + retryMs
                        preferences?.edit()
                            ?.putLong(rateLimitKey(provider), System.currentTimeMillis() + retryMs)
                            ?.commit()
                    }
                    if (pending[task.key] === task) pending.remove(task.key)
                }
                task.result.completeExceptionally(error)
            }
        }
    }

    /** Persist a conservative daily budget below RYD's documented 10,000-request ceiling. */
    private fun reserveRydRequest(): Boolean {
        val prefs = preferences ?: return false
        val utcDay = System.currentTimeMillis() / UTC_DAY_MS
        val savedDay = prefs.getLong(RYD_DAY_KEY, -1L)
        val count = if (savedDay == utcDay) prefs.getInt(RYD_COUNT_KEY, 0) else 0
        if (!canUseRydBudget(count)) return false
        return prefs.edit()
            .putLong(RYD_DAY_KEY, utcDay)
            .putInt(RYD_COUNT_KEY, count + 1)
            .commit()
    }

    private fun millisUntilUtcReset(): Long {
        val now = System.currentTimeMillis()
        return UTC_DAY_MS - (now % UTC_DAY_MS)
    }

    private fun providerFor(key: String): String =
        if (key.startsWith(RYD_PREFIX)) "ryd" else "dearrow"

    private fun rateLimitKey(provider: String): String =
        if (provider == "ryd") RYD_RATE_LIMIT_KEY else DEARROW_RATE_LIMIT_KEY

    internal fun canUseRydBudget(requestsToday: Int): Boolean =
        requestsToday >= 0 && requestsToday < RYD_MAX_DAILY_REQUESTS

    internal fun requestSpacingMs(isRyd: Boolean): Long =
        if (isRyd) RYD_MIN_REQUEST_SPACING_MS else MIN_REQUEST_SPACING_MS

    private fun readVotes(videoId: String): CacheLookup<CommunityVotes> {
        val entry = readEntry(RYD_PREFIX + videoId, RYD_CACHE_TTL_MS) ?: return CacheLookup(false, null)
        val json = entry.json ?: return CacheLookup(true, null)
        if (!json.optBoolean("found", false)) return CacheLookup(true, null)
        val likes = json.optLong("likes", -1L)
        val dislikes = json.optLong("dislikes", -1L)
        return if (likes >= 0L && dislikes >= 0L) CacheLookup(true, CommunityVotes(likes, dislikes))
        else CacheLookup(true, null)
    }

    private fun writeVotes(videoId: String, votes: CommunityVotes?) {
        val json = JSONObject()
            .put("at", System.currentTimeMillis())
            .put("found", votes != null)
        if (votes != null) json.put("likes", votes.likes).put("dislikes", votes.dislikes)
        writeEntry(RYD_PREFIX + videoId, json)
    }

    private fun readBranding(videoId: String): CacheLookup<DeArrowBranding> {
        val entry = readEntry(DEARROW_PREFIX + videoId, DEARROW_CACHE_TTL_MS) ?: return CacheLookup(false, null)
        val json = entry.json ?: return CacheLookup(true, null)
        if (!json.optBoolean("found", false)) return CacheLookup(true, null)
        fun optional(name: String) = if (json.isNull(name)) null else json.optString(name).takeIf { it.isNotBlank() }
        return CacheLookup(
            true,
            DeArrowBranding(
                title = optional("title"),
                thumbnailUrl = optional("thumbnail"),
                useOriginalThumbnail = json.optBoolean("useOriginalThumbnail", false),
            ),
        )
    }

    private fun writeBranding(videoId: String, branding: DeArrowBranding?) {
        val json = JSONObject()
            .put("at", System.currentTimeMillis())
            .put("found", branding != null)
        if (branding != null) {
            json.put("title", branding.title ?: JSONObject.NULL)
                .put("thumbnail", branding.thumbnailUrl ?: JSONObject.NULL)
                .put("useOriginalThumbnail", branding.useOriginalThumbnail)
        }
        writeEntry(DEARROW_PREFIX + videoId, json)
    }

    private fun readEntry(key: String, successTtl: Long): CacheEntry? {
        val raw = preferences?.getString(key, null) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: run {
            preferences?.edit()?.remove(key)?.apply()
            return null
        }
        val at = json.optLong("at", 0L)
        val emptyTtl = if (key.startsWith(DEARROW_PREFIX)) DEARROW_EMPTY_CACHE_TTL_MS
            else RYD_EMPTY_CACHE_TTL_MS
        val ttl = if (json.optBoolean("found", false)) successTtl else emptyTtl
        if (!isCacheFresh(at, System.currentTimeMillis(), ttl)) {
            preferences?.edit()?.remove(key)?.apply()
            return null
        }
        return CacheEntry(true, json)
    }

    private fun writeEntry(key: String, json: JSONObject) {
        val prefs = preferences ?: return
        val entries = prefs.all.entries
            .filter { it.key.startsWith(RYD_PREFIX) || it.key.startsWith(DEARROW_PREFIX) }
        val editor = prefs.edit().putString(key, json.toString())
        val excess = (entries.size + if (key in prefs.all) 0 else 1) - MAX_CACHE_ENTRIES
        if (excess > 0) {
            entries.sortedBy { (_, value) ->
                runCatching { JSONObject(value as? String ?: "").optLong("at", 0L) }.getOrDefault(0L)
            }.take(excess).forEach { editor.remove(it.key) }
        }
        editor.apply()
    }

    internal fun isCacheFresh(savedAt: Long, now: Long, ttl: Long): Boolean =
        savedAt > 0L && now >= savedAt && now - savedAt < ttl
}


/** Bounded insertion-ordered storage for transient per-video scheduler metadata. */
internal fun <K, V> putBounded(
    map: LinkedHashMap<K, V>,
    key: K,
    value: V,
    maxEntries: Int,
) {
    require(maxEntries > 0)
    map.remove(key)
    map[key] = value
    while (map.size > maxEntries) {
        val oldest = map.entries.iterator()
        if (!oldest.hasNext()) break
        oldest.next()
        oldest.remove()
    }
}
