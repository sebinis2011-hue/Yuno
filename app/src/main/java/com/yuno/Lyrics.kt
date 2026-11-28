package com.yuno

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/** Local LRC source files, keyed by YouTube video ID. No lyrics text is uploaded. */
object LyricsStore {
    private var prefs: SharedPreferences? = null
    private const val MAX_LRC_CHARS = 1_000_000

    fun init(context: Context) {
        prefs = context.getSharedPreferences("local_lyrics", Context.MODE_PRIVATE)
    }

    fun read(videoId: String): Pair<String, String>? {
        if (videoId.isBlank()) return null
        val p = prefs ?: return null
        val text = p.getString("lrc:$videoId", null) ?: return null
        val language = p.getString("language:$videoId", "en") ?: "en"
        return text to language
    }

    fun write(videoId: String, lrc: String, sourceLanguageTag: String) {
        require(videoId.isNotBlank())
        require(lrc.length <= MAX_LRC_CHARS) { "LRC file is too large" }
        require(sourceLanguageTag.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*"))) {
            "Invalid language tag"
        }
        prefs?.edit()
            ?.putString("lrc:$videoId", lrc)
            ?.putString("language:$videoId", sourceLanguageTag)
            ?.apply()
    }

    fun delete(videoId: String) {
        prefs?.edit()
            ?.remove("lrc:$videoId")
            ?.remove("language:$videoId")
            ?.apply()
    }
}

/**
 * Lyrics for the current video. Original timed cues are preserved; translations are a
 * second local layer so switching languages never destroys the imported source.
 */
@Stable
class LyricsState(private val scope: CoroutineScope) {
    var videoId by mutableStateOf<String?>(null)
        private set
    var original by mutableStateOf<List<CaptionCue>?>(null)
        private set
    var translated by mutableStateOf<List<CaptionCue>?>(null)
        private set
    var sourceLanguageTag by mutableStateOf("en")
        private set
    var targetLanguageTag by mutableStateOf(CaptionSettings.appLanguage)
        private set
    var translating by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var translationJob: Job? = null

    val displayCues: List<CaptionCue>? get() = translated ?: original
    val hasLyrics: Boolean get() = !original.isNullOrEmpty()

    fun load(id: String) {
        clear()
        videoId = id
        val stored = LyricsStore.read(id) ?: return
        sourceLanguageTag = stored.second
        original = LrcParser.parse(stored.first).takeIf { it.isNotEmpty() }
        if (original == null) error = "The saved LRC file contains no timed lyric lines."
    }

    /** The user selected an LRC file through Android's document picker. */
    fun importLrc(text: String, sourceLanguage: String) {
        val id = videoId ?: throw IllegalStateException("No video is open")
        val parsed = LrcParser.parse(text)
        require(parsed.isNotEmpty()) { "No timed lyrics were found in this LRC file" }
        LyricsStore.write(id, text, sourceLanguage.trim())
        translationJob?.cancel()
        original = parsed
        translated = null
        sourceLanguageTag = sourceLanguage.trim()
        targetLanguageTag = CaptionSettings.appLanguage
        error = null
    }

    fun translateTo(targetLanguage: String = CaptionSettings.appLanguage) {
        val source = original ?: return
        val target = targetLanguage.trim()
        if (target.isBlank()) {
            error = "Choose a target language."
            return
        }
        translationJob?.cancel()
        targetLanguageTag = target
        translating = true
        error = null
        translationJob = scope.launch {
            try {
                translated = LyricsTranslator.translate(source, sourceLanguageTag, target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Lyrics translation failed."
                translated = null
            } finally {
                translating = false
            }
        }
    }

    fun setSourceLanguage(languageTag: String) {
        val normalized = languageTag.trim()
        sourceLanguageTag = normalized
        if (normalized.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*"))) {
            videoId?.let { id ->
                LyricsStore.read(id)?.first?.let { saved -> LyricsStore.write(id, saved, normalized) }
            }
        }
    }

    /** Creates an editable local lyrics draft from the current timed subtitle track. */
    fun importTimedCaptionDraft(cues: List<CaptionCue>, sourceLanguage: String = sourceLanguageTag) {
        val draft = LocalLyricsDraft.fromTimedCaptions(cues)
        require(draft.isNotEmpty()) { "The current subtitle track contains no usable lyric lines." }
        val lrc = draft.joinToString("\n") { cue ->
            val centiseconds = cue.startMs.coerceAtLeast(0L) / 10L
            val minutes = centiseconds / 6_000L
            val seconds = (centiseconds / 100L) % 60L
            val fraction = centiseconds % 100L
            String.format(Locale.ROOT, "[%02d:%02d.%02d]%s", minutes, seconds, fraction, cue.text)
        }
        importLrc(lrc, sourceLanguage)
    }

    fun showOriginal() {
        translationJob?.cancel()
        translating = false
        translated = null
        error = null
    }

    fun delete() {
        videoId?.let(LyricsStore::delete)
        original = null
        translated = null
        error = null
        translationJob?.cancel()
        translationJob = null
        translating = false
    }

    fun clear() {
        translationJob?.cancel()
        translationJob = null
        videoId = null
        original = null
        translated = null
        sourceLanguageTag = "en"
        targetLanguageTag = CaptionSettings.appLanguage
        translating = false
        error = null
    }
}
