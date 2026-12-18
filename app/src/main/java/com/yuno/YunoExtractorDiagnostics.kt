package com.yuno

import android.util.Log
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** Local-only bounded diagnostics for extraction and playback failures. */
internal object YunoExtractorDiagnostics {
    private const val TAG = "Yuno.Extractor"
    private const val EXTRACTOR_VERSION = "0.27.1"
    private const val MAX_EVENTS = 80
    private val events = CopyOnWriteArrayList<String>()

    fun extractionSucceeded(videoId: String, info: StreamInfo, elapsedMs: Long) {
        val kind = if (info.isShortFormContent) "short" else "video"
        record(
            "extract-ok kind=$kind id=$videoId ms=$elapsedMs " +
                "video=${info.videoStreams.size} videoOnly=${info.videoOnlyStreams.size} " +
                "audio=${info.audioStreams.size} subtitles=${info.subtitles.orEmpty().size} " +
                "dash=${info.dashMpdUrl != null} hls=${info.hlsUrl != null}",
            null,
        )
    }

    fun extractionFailed(videoId: String, origin: String, error: Throwable) {
        record(
            "extract-failed origin=$origin id=$videoId category=${category(error)} " +
                "exception=${error.javaClass.simpleName} message=${safeMessage(error)}",
            error,
        )
    }

    fun playbackFailed(videoId: String, kind: String, errorCode: String, error: Throwable) {
        record(
            "playback-failed kind=$kind id=$videoId code=$errorCode " +
                "category=${category(error)} exception=${error.javaClass.simpleName} " +
                "message=${safeMessage(error)}",
            error,
        )
    }

    /** Bounded local report for a future in-app copy/share diagnostics action. */
    fun recentReport(): String = events.joinToString(separator = "\n")

    private fun record(message: String, error: Throwable?) {
        val line = "${Instant.now()} extractor=$EXTRACTOR_VERSION $message"
        events += line
        while (events.size > MAX_EVENTS) events.removeAt(0)
        if (error == null) Log.i(TAG, line) else Log.e(TAG, line, error)
    }

    private fun category(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        return when {
            chain.any { it is org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException } -> "bot-check"
            chain.any { it is org.schabi.newpipe.extractor.exceptions.ReCaptchaException } -> "captcha"
            chain.any { it is org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException } -> "age-restricted"
            chain.any { it is org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException } -> "geo-restricted"
            chain.any { it is java.net.UnknownHostException } -> "dns"
            chain.any { it is java.net.SocketTimeoutException } -> "timeout"
            chain.any { it is java.io.IOException } -> "network-or-http"
            chain.any { it.javaClass.name.contains("Parsing", ignoreCase = true) } -> "parser"
            chain.any { it.javaClass.name.contains("Extraction", ignoreCase = true) } -> "extractor"
            else -> "unknown"
        }
    }

    private fun safeMessage(error: Throwable): String =
        error.message.orEmpty()
            .replace(Regex("https?://\\S+"), "<url-redacted>")
            .replace(Regex("[?&](sig|signature|lsig|pot|potc|n)=[^&\\s]+", RegexOption.IGNORE_CASE), "?token=<redacted>")
            .take(240)
}