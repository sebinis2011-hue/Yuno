package com.yuno

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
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
    var revision by mutableIntStateOf(0)
        private set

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

    fun source(videoId: String): String = prefs?.getString("source:$videoId", "manual") ?: "manual"

    fun readOcrDraft(videoId: String): List<CaptionCue> =
        if (videoId.isBlank()) emptyList()
        else prefs?.getString("ocr-draft:$videoId", null)?.let(LrcParser::parse).orEmpty()

    fun write(videoId: String, lrc: String, sourceLanguageTag: String, source: String = "manual") {
        require(videoId.isNotBlank())
        require(lrc.length <= MAX_LRC_CHARS) { "LRC file is too large" }
        require(sourceLanguageTag.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*"))) {
            "Invalid language tag"
        }
        prefs?.edit()
            ?.putString("lrc:$videoId", lrc)
            ?.putString("language:$videoId", sourceLanguageTag)
            ?.putString("source:$videoId", source)
            ?.apply()
        revision++
    }

    /** Merge audio-recognized speech/singing into the saved LRC; provenance remains explicit. */
    fun appendTranscription(videoId: String, cues: List<CaptionCue>, languageTag: String = "en"): Int {
        if (cues.isEmpty() || videoId.isBlank()) return 0
        val previous = read(videoId)
        val language = previous?.second ?: languageTag.takeIf {
            it.matches(Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*"))
        } ?: "en"
        val oldCues = previous?.first?.let(LrcParser::parse).orEmpty()
        val known = oldCues.mapTo(HashSet()) { it.startMs to it.text.trim() }
        val additions = cues.filter { cue ->
            cue.text.isNotBlank() && known.add(cue.startMs to cue.text.trim())
        }
        if (additions.isEmpty()) return 0
        val merged = (oldCues + additions).sortedBy { it.startMs }
        write(videoId, LrcFormatter.format(merged), language, mergeSource(source(videoId).takeIf { previous != null }, "whisper"))
        return additions.size
    }

    /** Store OCR output separately as a reviewable draft; repeated frame text is collapsed. */
    fun appendOcrDraft(videoId: String, cues: List<CaptionCue>): Int {
        if (videoId.isBlank() || cues.isEmpty()) return 0
        val p = prefs ?: return 0
        val old = readOcrDraft(videoId)
        val additions = mergeOcrDraftCues(old, cues)
        if (additions.isEmpty()) return 0
        val merged = (old + additions).sortedBy { it.startMs }
        p.edit().putString("ocr-draft:$videoId", LrcFormatter.format(merged)).apply()
        revision++
        return additions.size
    }

    /** Accept the reviewed OCR draft and merge it into the saved local LRC. */
    fun saveOcrDraft(videoId: String, languageTag: String = "und"): Int {
        if (videoId.isBlank()) return 0
        val draft = readOcrDraft(videoId)
        if (draft.isEmpty()) return 0
        val previous = read(videoId)
        val language = previous?.second ?: languageTag
        val old = previous?.first?.let(LrcParser::parse).orEmpty()
        val known = old.mapTo(HashSet()) { it.startMs to it.text.trim() }
        val additions = draft.filter { cue -> cue.text.isNotBlank() && known.add(cue.startMs to cue.text.trim()) }
        if (additions.isNotEmpty()) {
            write(videoId, LrcFormatter.format((old + additions).sortedBy { it.startMs }), language,
                mergeSource(source(videoId).takeIf { previous != null }, "ocr"))
        }
        prefs?.edit()?.remove("ocr-draft:$videoId")?.apply()
        revision++
        return additions.size
    }

    fun delete(videoId: String) {
        prefs?.edit()
            ?.remove("lrc:$videoId")
            ?.remove("language:$videoId")
            ?.remove("source:$videoId")
            ?.remove("ocr-draft:$videoId")
            ?.apply()
        revision++
    }

    private fun mergeSource(existing: String?, incoming: String): String =
        when {
            existing.isNullOrBlank() -> incoming
            existing == incoming -> existing
            existing == "mixed" -> "mixed"
            else -> "mixed"
        }
}

/** Merge OCR cues while collapsing the same visible line across adjacent sampled frames. */
internal fun mergeOcrDraftCues(existing: List<CaptionCue>, incoming: List<CaptionCue>, windowMs: Long = 18_000L): List<CaptionCue> {
    val known = existing.toMutableList()
    val additions = ArrayList<CaptionCue>()
    for (cue in incoming.sortedBy { it.startMs }) {
        val normalized = cue.text.replace(Regex("\\\\s+"), " ").trim().lowercase(Locale.ROOT)
        if (normalized.isBlank()) continue
        val duplicate = known.any { old ->
            old.text.replace(Regex("\\\\s+"), " ").trim().lowercase(Locale.ROOT) == normalized &&
                kotlin.math.abs(old.startMs - cue.startMs) <= windowMs
        }
        if (!duplicate) { additions += cue; known += cue }
    }
    return additions
}

/** Writes timed cues as standard LRC with centisecond precision. */
object LrcFormatter {
    fun format(cues: List<CaptionCue>): String = cues
        .filter { it.text.isNotBlank() }
        .sortedBy { it.startMs }
        .joinToString("\n") { cue ->
            val centiseconds = cue.startMs.coerceAtLeast(0L) / 10L
            val minutes = centiseconds / 6_000L
            val seconds = (centiseconds / 100L) % 60L
            val fraction = centiseconds % 100L
            String.format(Locale.ROOT, "[%02d:%02d.%02d]%s", minutes, seconds, fraction, cue.text.trim())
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
    var ocrDraft by mutableStateOf<List<CaptionCue>>(emptyList())
        private set
    var source by mutableStateOf("manual")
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
        ocrDraft = LyricsStore.readOcrDraft(id)
        val stored = LyricsStore.read(id) ?: return
        sourceLanguageTag = stored.second
        source = LyricsStore.source(id)
        original = LrcParser.parse(stored.first).takeIf { it.isNotEmpty() }
        if (original == null) error = "The saved LRC file contains no timed lyric lines."
    }

    /** The user selected an LRC file through Android's document picker. */
    fun importLrc(text: String, sourceLanguage: String, source: String = "manual") {
        val id = videoId ?: throw IllegalStateException("No video is open")
        val parsed = LrcParser.parse(text)
        require(parsed.isNotEmpty()) { "No timed lyrics were found in this LRC file" }
        LyricsStore.write(id, text, sourceLanguage.trim(), source)
        translationJob?.cancel()
        original = parsed
        translated = null
        sourceLanguageTag = sourceLanguage.trim()
        this.source = source
        ocrDraft = LyricsStore.readOcrDraft(id)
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
                LyricsStore.read(id)?.first?.let { saved -> LyricsStore.write(id, saved, normalized, LyricsStore.source(id)) }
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
        importLrc(lrc, sourceLanguage, "captions")
    }

    fun saveOcrDraft(): Int {
        val id = videoId ?: throw IllegalStateException("No video is open")
        val saved = LyricsStore.saveOcrDraft(id)
        refreshFromStore()
        ocrDraft = LyricsStore.readOcrDraft(id)
        return saved
    }

    fun refreshFromStore() {
        val id = videoId ?: return
        ocrDraft = LyricsStore.readOcrDraft(id)
        val saved = LyricsStore.read(id) ?: return
        sourceLanguageTag = saved.second
        source = LyricsStore.source(id)
        original = LrcParser.parse(saved.first).takeIf { it.isNotEmpty() }
        translated = null
        error = null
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
        source = "manual"
        ocrDraft = emptyList()
        targetLanguageTag = CaptionSettings.appLanguage
        translating = false
        error = null
    }
}
