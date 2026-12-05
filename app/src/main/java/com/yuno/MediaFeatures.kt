package com.yuno

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Privacy controls for the optional media-intelligence features.
 *
 * Local transcript analysis is performed in-process. External processing and external lyrics
 * providers remain disabled until the user explicitly opts in. These switches are deliberately
 * separate from SponsorBlock's master enable switch.
 */
object MediaFeatureSettings {
    private var prefs: SharedPreferences? = null

    var localSponsorDetectionEnabled by mutableStateOf(true)
        private set
    var communitySponsorSegmentsEnabled by mutableStateOf(true)
        private set
    var externalSponsorAnalysisEnabled by mutableStateOf(false)
        private set
    var localLyricsExtractionEnabled by mutableStateOf(false)
        private set
    var externalLyricsProvidersEnabled by mutableStateOf(false)
        private set
    var localAudioLyricsEnabled by mutableStateOf(false)
        private set
    var localAudioSponsorDetectionEnabled by mutableStateOf(false)
        private set
    var localVideoSponsorOcrEnabled by mutableStateOf(false)
        private set
    @Volatile var audioAnalysisCaptureEnabled: Boolean = false
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("media_features", Context.MODE_PRIVATE)
        localSponsorDetectionEnabled = prefs?.getBoolean("local_sponsor_detection", true) ?: true
        communitySponsorSegmentsEnabled = prefs?.getBoolean("community_sponsor_segments", true) ?: true
        externalSponsorAnalysisEnabled = prefs?.getBoolean("external_sponsor_analysis", false) ?: false
        localLyricsExtractionEnabled = prefs?.getBoolean("local_lyrics_extraction", false) ?: false
        externalLyricsProvidersEnabled = prefs?.getBoolean("external_lyrics_providers", false) ?: false
        localAudioLyricsEnabled = prefs?.getBoolean("local_audio_lyrics", false) ?: false
        localAudioSponsorDetectionEnabled = prefs?.getBoolean("local_audio_sponsor_detection", false) ?: false
        localVideoSponsorOcrEnabled = prefs?.getBoolean("local_video_sponsor_ocr", false) ?: false
        updateAudioCaptureEnabled()
    }

    fun setLocalSponsorDetection(value: Boolean) {
        localSponsorDetectionEnabled = value
        prefs?.edit()?.putBoolean("local_sponsor_detection", value)?.apply()
    }

    fun setCommunitySponsorSegments(value: Boolean) {
        communitySponsorSegmentsEnabled = value
        prefs?.edit()?.putBoolean("community_sponsor_segments", value)?.apply()
    }

    fun setExternalSponsorAnalysis(value: Boolean) {
        externalSponsorAnalysisEnabled = value
        prefs?.edit()?.putBoolean("external_sponsor_analysis", value)?.apply()
    }

    fun setLocalLyricsExtraction(value: Boolean) {
        localLyricsExtractionEnabled = value
        prefs?.edit()?.putBoolean("local_lyrics_extraction", value)?.apply()
    }

    fun setExternalLyricsProviders(value: Boolean) {
        externalLyricsProvidersEnabled = value
        prefs?.edit()?.putBoolean("external_lyrics_providers", value)?.apply()
    }

    fun setLocalAudioLyrics(value: Boolean) {
        localAudioLyricsEnabled = value
        prefs?.edit()?.putBoolean("local_audio_lyrics", value)?.apply()
        updateAudioCaptureEnabled()
    }

    fun setLocalAudioSponsorDetection(value: Boolean) {
        localAudioSponsorDetectionEnabled = value
        prefs?.edit()?.putBoolean("local_audio_sponsor_detection", value)?.apply()
        updateAudioCaptureEnabled()
    }

    fun setLocalVideoSponsorOcr(value: Boolean) {
        localVideoSponsorOcrEnabled = value
        prefs?.edit()?.putBoolean("local_video_sponsor_ocr", value)?.apply()
    }

    private fun updateAudioCaptureEnabled() {
        val enabled = localAudioLyricsEnabled || localAudioSponsorDetectionEnabled
        audioAnalysisCaptureEnabled = enabled
        if (enabled) {
            LocalAudioAi.resumeAfterMemoryPressure()
        } else {
            // The optional Whisper model is no longer useful; release native memory promptly.
            LocalAudioAi.trimMemory()
        }
    }
}

/** YouTube watch-history reporting is opt-in; Yuno's local history is independent. */
object YouTubeHistorySync {
    private var prefs: SharedPreferences? = null

    var enabled by mutableStateOf(false)
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("youtube_history_sync", Context.MODE_PRIVATE)
        enabled = prefs?.getBoolean("enabled", false) ?: false
    }

    fun updateEnabled(value: Boolean) {
        enabled = value
        prefs?.edit()?.putBoolean("enabled", value)?.apply()
    }
}

data class LocalSponsorCandidate(
    val startMs: Long,
    val endMs: Long,
    val confidence: Float,
    val evidence: String,
) {
    init {
        require(startMs >= 0L)
        require(endMs > startMs)
        require(confidence in 0f..1f)
    }
}

/**
 * Conservative, on-device transcript heuristic. It detects explicit sponsorship language
 * in timed captions and returns suggestions only; it never silently skips a candidate.
 *
 * This is a first-stage local detector, not an ML audio classifier. It does not upload
 * captions, audio, video frames, or account identifiers.
 */
object LocalSponsorDetector {
    private val phrases = listOf(
        Regex("""\b(this video|this episode|today'?s video) is sponsored by\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(sponsored by|brought to you by|thanks to .* for sponsoring)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(patrocinado por|este video cuenta con el patrocinio de|gracias a .* por patrocinar)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(in collaboration with|paid partnership with|en colaboraci[oó]n con)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(paid promotion|sponsored content|paid placement|promotional partner)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(publicidad pagada|contenido patrocinado|colaboración comercial|anuncio patrocinado)\b""", RegexOption.IGNORE_CASE),
    )

    fun detect(cues: List<CaptionCue>): List<LocalSponsorCandidate> {
        if (cues.isEmpty()) return emptyList()
        val sorted = cues.sortedBy { it.startMs }
        val matches = sorted.indices.mapNotNull { index ->
            val text = sorted[index].text
            val phrase = phrases.firstOrNull { it.containsMatchIn(text) } ?: return@mapNotNull null
            val first = (index - 1).coerceAtLeast(0)
            val last = (index + 1).coerceAtMost(sorted.lastIndex)
            val start = sorted[first].startMs
            val end = sorted[last].endMs
            if (end - start !in MIN_SEGMENT_MS..MAX_SEGMENT_MS) return@mapNotNull null
            LocalSponsorCandidate(
                startMs = start,
                endMs = end,
                confidence = 0.92f,
                evidence = phrase.find(text)?.value ?: text.take(120),
            )
        }

        if (matches.size < 2) return matches
        val merged = ArrayList<LocalSponsorCandidate>()
        for (candidate in matches) {
            val previous = merged.lastOrNull()
            if (previous != null && candidate.startMs - previous.endMs <= MERGE_GAP_MS &&
                candidate.endMs - previous.startMs <= MAX_SEGMENT_MS
            ) {
                merged[merged.lastIndex] = previous.copy(
                    endMs = maxOf(previous.endMs, candidate.endMs),
                    confidence = maxOf(previous.confidence, candidate.confidence),
                    evidence = listOf(previous.evidence, candidate.evidence).distinct().joinToString(" · "),
                )
            } else {
                merged += candidate
            }
        }
        return merged
    }

    private const val MIN_SEGMENT_MS = 1_500L
    private const val MAX_SEGMENT_MS = 120_000L
    private const val MERGE_GAP_MS = 1_500L
}

/** Parses ordinary LRC files, including multiple timestamps and the optional global offset. */
object LrcParser {
    private val timestamp = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")
    private val offset = Regex("""(?im)^\[offset:([+-]?\d+)]\s*$""")

    fun parse(text: String): List<CaptionCue> {
        val shiftMs = offset.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val parsed = text.lineSequence().flatMap { line ->
            val times = timestamp.findAll(line).mapNotNull { match ->
                val minutes = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val seconds = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                if (seconds >= 60L) return@mapNotNull null
                val fraction = match.groupValues[3]
                val fractionMs = when (fraction.length) {
                    1 -> (fraction.toLongOrNull() ?: 0L) * 100L
                    2 -> (fraction.toLongOrNull() ?: 0L) * 10L
                    3 -> fraction.toLongOrNull() ?: 0L
                    else -> 0L
                }
                (minutes * 60_000L + seconds * 1_000L + fractionMs + shiftMs).coerceAtLeast(0L)
            }.toList()
            val lyric = timestamp.replace(line, "").trim()
            if (times.isEmpty() || lyric.isBlank() || lyric.startsWith("[", ignoreCase = true)) {
                emptySequence()
            } else {
                times.asSequence().map { it to lyric }
            }
        }.distinct().sortedBy { it.first }.toList()

        return parsed.mapIndexedNotNull { index, (start, lyric) ->
            if (index > 0 && parsed[index - 1].first == start && parsed[index - 1].second == lyric) return@mapIndexedNotNull null
            val next = parsed.getOrNull(index + 1)?.first
            val end = next?.takeIf { it > start } ?: (start + LAST_LINE_DURATION_MS)
            CaptionCue(startMs = start, endMs = end, text = lyric)
        }
    }
}

/**
 * Translates timed lyric lines with the same on-device ML Kit models used by captions.
 * Timestamps are preserved and the original cues remain untouched for side-by-side display.
 */
object LyricsTranslator {
    suspend fun translate(
        cues: List<CaptionCue>,
        sourceLanguageTag: String,
        targetLanguageTag: String,
    ): List<CaptionCue> = withContext(Dispatchers.Default) {
        val source = CaptionTranslator.code(sourceLanguageTag)
            ?: throw IllegalArgumentException("Unsupported source language: $sourceLanguageTag")
        val target = CaptionTranslator.code(targetLanguageTag)
            ?: throw IllegalArgumentException("Unsupported target language: $targetLanguageTag")
        if (source == target || cues.isEmpty()) return@withContext cues

        CaptionTranslator.prepare(source, target)
        val translated = HashMap<Int, String>(cues.size)
        CaptionTranslator.translate(
            source,
            target,
            cues.mapIndexed { index, cue -> index to cue.text },
        ) { index, text ->
            translated[index] = text
        }
        cues.mapIndexed { index, cue -> cue.copy(text = translated[index] ?: cue.text, words = null) }
    }
}

/** A conservative local fallback: timed caption lines can seed a lyrics draft for review. */
object LocalLyricsDraft {
    fun fromTimedCaptions(cues: List<CaptionCue>): List<CaptionCue> =
        cues.filter { !it.sound && it.text.isNotBlank() }
            .distinctBy { it.startMs to it.text }
            .sortedBy { it.startMs }
}

private const val LAST_LINE_DURATION_MS = 5_000L
