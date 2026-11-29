package com.yuno

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.Random
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Community estimates and DeArrow branding fetched from their public, read-only APIs. */
data class CommunityVotes(val likes: Long, val dislikes: Long)
data class DeArrowBranding(
    val title: String?,
    val thumbnailUrl: String?,
    /** A community submission explicitly marks the original thumbnail as the preferred one. */
    val useOriginalThumbnail: Boolean = false,
)

object VideoEnhancementApi {
    private const val RYD_BASE = "https://returnyoutubedislikeapi.com"
    private const val DEARROW_BASE = "https://sponsor.ajay.app"
    private const val THUMBNAIL_BASE = "https://dearrow-thumb.ajay.app"

    fun fetchVotes(videoId: String): CommunityVotes? {
        requireValidVideoId(videoId)
        val url = "$RYD_BASE/votes".toHttpUrl().newBuilder()
            .addQueryParameter("videoId", videoId)
            .build()
        val json = getJson(url.toString())
        if (json.optBoolean("deleted", false)) return null
        val likes = json.optLong("likes", -1L)
        val dislikes = json.optLong("dislikes", -1L)
        if (likes < 0L || dislikes < 0L) return null
        return CommunityVotes(likes, dislikes)
    }

    /**
     * Mirrors DeArrow's fallback behavior: use a trusted community title/thumbnail when present;
     * otherwise de-clickbait all-caps titles and request a stable random video frame.
     */
    fun fetchBranding(videoId: String, fallbackThumbnail: String?, fallbackDurationSec: Long, originalTitle: String): DeArrowBranding? {
        requireValidVideoId(videoId)
        val url = "$DEARROW_BASE/api/branding".toHttpUrl().newBuilder()
            .addQueryParameter("videoID", videoId)
            .addQueryParameter("service", "YouTube")
            .addQueryParameter("fetchAll", "false")
            .build()
        // A 404 means this video has no branding record. That is not a fatal error:
        // DeArrow still applies its random-thumbnail and title-formatting fallbacks.
        val json = getJson(url.toString())
        val titles = json.optJSONArray("titles")
        val selectedTitle = titles?.let { list ->
            (0 until list.length()).asSequence()
                .mapNotNull { list.optJSONObject(it) }
                .firstOrNull { !it.optBoolean("original", false) &&
                    (it.optBoolean("locked", false) || it.optInt("votes", -1) >= 0) }
                ?.optString("title")
                ?.replace("‹", "<")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }
        val formattedFallbackTitle = fallbackTitle(originalTitle)
        val title = selectedTitle ?: formattedFallbackTitle.takeIf { it.isNotBlank() }

        val thumbnails = json.optJSONArray("thumbnails")
        val selectedThumbnail = thumbnails?.let { list ->
            (0 until list.length()).asSequence()
                .mapNotNull { list.optJSONObject(it) }
                .firstOrNull { it.optBoolean("original", false) ||
                    it.optBoolean("locked", false) || it.optInt("votes", -1) >= 0 }
        }
        val useOriginal = selectedThumbnail?.optBoolean("original", false) == true
        val submittedTime = selectedThumbnail
            ?.takeIf { !it.optBoolean("original", false) && !it.isNull("timestamp") }
            ?.optDouble("timestamp", Double.NaN)
            ?.takeIf { it.isFinite() && it >= 0.0 }

        val apiDuration = json.optDouble("videoDuration", Double.NaN)
        val duration = if (apiDuration.isFinite() && apiDuration > 0.0) apiDuration else fallbackDurationSec.toDouble()
        val apiRandomTime = json.optDouble("randomTime", Double.NaN)
        val randomFraction = if (apiRandomTime.isFinite() && apiRandomTime in 0.0..1.0) {
            if (apiRandomTime > 0.9) apiRandomTime - 0.9 else apiRandomTime
        } else {
            // Stable across launches, matching DeArrow's deterministic random-time fallback.
            Random(videoId.hashCode().toLong()).nextDouble() * 0.9
        }
        val randomTimestamp = if (duration > 0.0) randomFraction * duration else null
        val thumbnailTime = when {
            useOriginal -> null
            submittedTime != null -> submittedTime
            else -> randomTimestamp
        }
        val thumbnail = thumbnailTime?.let { timestamp ->
            "$THUMBNAIL_BASE/api/v1/getThumbnail".toHttpUrl().newBuilder()
                .addQueryParameter("videoID", videoId)
                .addQueryParameter("time", timestamp.toString())
                .build()
                .toString()
        }

        return DeArrowBranding(title, thumbnail, useOriginal)
    }

    /**
     * Conservative fallback formatting: only normalize titles that are effectively shouting
     * (mostly uppercase). Mixed-case titles keep proper names and acronyms intact.
     */
    private fun fallbackTitle(raw: String): String {
        val value = raw.trim().replace(Regex("\\s+"), " ")
        if (value.isEmpty()) return value
        val letters = value.filter { it.isLetter() }
        if (letters.isEmpty()) return value
        val uppercase = letters.count { it.isUpperCase() }
        if (uppercase.toDouble() / letters.length < 0.80) return value
        val lowered = value.lowercase(Locale.ROOT)
        val firstLetter = lowered.indexOfFirst { it.isLetter() }
        return if (firstLetter < 0) lowered else
            lowered.substring(0, firstLetter) + lowered[firstLetter].uppercase(Locale.ROOT) + lowered.substring(firstLetter + 1)
    }

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "Yuno/1.1.1 (Android)")
            .get()
            .build()
        Net.client.newCall(request).execute().use { response ->
            if (response.code == 404) return JSONObject()
            if (response.code == 429) {
                throw EnhancementRateLimitException(parseRetryAfterMs(response.header("Retry-After")))
            }
            if (!response.isSuccessful) throw IOException("Enhancement API returned HTTP ${response.code}")
            return JSONObject(response.body?.string() ?: throw IOException("Empty enhancement API response"))
        }
    }

    /** Parse either Retry-After's delta-seconds or its HTTP-date form. */
    internal fun parseRetryAfterMs(value: String?, nowEpochMs: Long = System.currentTimeMillis()): Long {
        val millis = value?.trim()?.toLongOrNull()?.let { seconds ->
            seconds.coerceIn(1L, MAX_RATE_LIMIT_BACKOFF_MS / 1_000L) * 1_000L
        } ?: value?.trim()?.let { raw ->
                runCatching {
                    ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowEpochMs
                }.getOrNull()
            }
            ?: DEFAULT_RATE_LIMIT_BACKOFF_MS
        return millis.coerceIn(1_000L, MAX_RATE_LIMIT_BACKOFF_MS)
    }

    private fun requireValidVideoId(id: String) {
        require(id.matches(Regex("[A-Za-z0-9_-]{11}"))) { "Not a YouTube video ID" }
    }
}

internal class EnhancementRateLimitException(
    val retryAfterMs: Long,
) : IOException("Enhancement API rate limit; retry after ${retryAfterMs} ms")

private const val DEFAULT_RATE_LIMIT_BACKOFF_MS = 5 * 60 * 1_000L
private const val MAX_RATE_LIMIT_BACKOFF_MS = 24 * 60 * 60 * 1_000L
