package com.yuno

import android.content.Context
import android.os.Handler
import android.os.Debug
import android.os.Looper
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Player
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Multilingual Whisper Tiny INT8, pinned to an upstream model revision.
 * The ~104 MB model is downloaded only after the user taps Download.
 */
object WhisperTinyModelManager {
    private const val REVISION = "65176e2deb88badc814a94058666cadccc29b61c"
    private const val MODEL_REPO = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/$REVISION/"
    private data class Asset(val name: String, val bytes: Long, val sha256: String)

    private val assets = listOf(
        Asset("tiny-encoder.int8.onnx", 12_937_772L, "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434"),
        Asset("tiny-decoder.int8.onnx", 89_855_401L, "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925"),
        Asset("tiny-tokens.txt", 816_730L, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
    )
    private const val TOTAL_BYTES = 103_609_903L
    private var directory: File? = null

    var installed by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set
    var downloadProgress by mutableFloatStateOf(0f)
        private set
    var downloadError by mutableStateOf<String?>(null)
        private set

    fun init(context: Context) {
        directory = File(context.filesDir, "models/sherpa-whisper-tiny-multilingual").also { dir ->
            dir.mkdirs()
            installed = assets.all { asset ->
                File(dir, asset.name).let { it.isFile && it.length() == asset.bytes }
            }
        }
    }

    fun modelFile(name: String): File? = directory?.let { File(it, name) }

    suspend fun download() = withContext(Dispatchers.IO) {
        val dir = directory ?: error("Whisper model manager is not initialized")
        if (downloading) return@withContext
        downloading = true
        downloadError = null
        downloadProgress = 0f
        try {
            var completed = 0L
            for (asset in assets) {
                val target = File(dir, asset.name)
                if (target.isFile && target.length() == asset.bytes && sha256(target) == asset.sha256) {
                    completed += asset.bytes
                    downloadProgress = completed.toFloat() / TOTAL_BYTES
                    continue
                }
                target.delete()
                val partial = File(dir, asset.name + ".part")
                partial.delete()
                val request = Request.Builder()
                    .url(MODEL_REPO + asset.name + "?download=true")
                    .header("User-Agent", Net.USER_AGENT)
                    .build()
                Net.client.newBuilder().readTimeout(180, TimeUnit.SECONDS).build()
                    .newCall(request).execute().use { response ->
                        if (!response.isSuccessful) error("Model download failed (" + response.code + ")")
                        val body = response.body ?: error("Model download returned an empty response")
                        val digest = MessageDigest.getInstance("SHA-256")
                        var written = 0L
                        body.byteStream().use { input ->
                            FileOutputStream(partial).buffered().use { output ->
                                val block = ByteArray(64 * 1024)
                                while (true) {
                                    val count = input.read(block)
                                    if (count < 0) break
                                    output.write(block, 0, count)
                                    digest.update(block, 0, count)
                                    written += count
                                    downloadProgress = (completed + written).toFloat() / TOTAL_BYTES
                                }
                            }
                        }
                        if (written != asset.bytes) error("Unexpected file size for " + asset.name)
                        val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                        if (actualHash != asset.sha256) error("SHA-256 verification failed for " + asset.name)
                    }
                if (!partial.renameTo(target)) error("Could not install " + asset.name)
                completed += asset.bytes
            }
            installed = true
            downloadProgress = 1f
        } catch (failure: Exception) {
            downloadError = failure.message ?: "Whisper model download failed"
            throw failure
        } finally {
            downloading = false
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(bytes)
                if (read < 0) break
                digest.update(bytes, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

/** Playback position sampled on the player looper and extrapolated on the audio sink thread. */
private data class AudioPlaybackSnapshot(
    val videoId: String?,
    val positionMs: Long,
    val sampledAtNs: Long,
    val speed: Float,
    val playing: Boolean,
) {
    fun estimatedPositionMs(nowNs: Long = System.nanoTime()): Long =
        positionMs + (((nowNs - sampledAtNs).coerceAtLeast(0L) / 1_000_000.0) * speed).toLong()
}

private object AudioPlaybackClock {
    @Volatile var snapshot = AudioPlaybackSnapshot(null, 0L, 0L, 1f, false)

    fun update(player: Player) {
        snapshot = AudioPlaybackSnapshot(
            videoId = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() },
            positionMs = player.currentPosition.coerceAtLeast(0L),
            sampledAtNs = System.nanoTime(),
            speed = player.playbackParameters.speed.coerceIn(0.25f, 4f),
            playing = player.isPlaying,
        )
    }
}

/** Keeps ExoPlayer access on its application looper; the tee reads only the volatile snapshot. */
class AudioAnalysisClockUpdater(private val player: Player) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            publish()
            if (player.isPlaying) handler.postDelayed(this, 200L)
        }
    }

    init { publish() }

    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) = publish()
    override fun onIsPlayingChanged(isPlaying: Boolean) = publish()
    override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) = publish()
    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) = publish()

    private fun publish() {
        handler.removeCallbacks(tick)
        AudioPlaybackClock.update(player)
        if (player.isPlaying) handler.postDelayed(tick, 200L)
    }

    fun release() {
        handler.removeCallbacks(tick)
        AudioPlaybackClock.snapshot = AudioPlaybackSnapshot(null, 0L, 0L, 1f, false)
    }
}

/** Converts read-only PCM16 or float buffers into mono float samples for Whisper. */
internal object PcmAudioDecoder {
    private fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }

    fun frameCount(buffer: ByteBuffer, channels: Int, encoding: Int): Int {
        val bytes = bytesPerSample(encoding)
        if (channels <= 0 || bytes == 0) return 0
        return buffer.remaining() / (channels * bytes)
    }

    /** Decodes into a caller-owned scratch array; the input buffer's position is unchanged. */
    fun decodeInto(buffer: ByteBuffer, channels: Int, encoding: Int, output: FloatArray): Int {
        val bytes = bytesPerSample(encoding)
        if (channels <= 0 || bytes == 0) return 0
        val input = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val frameBytes = channels * bytes
        val frames = input.remaining() / frameBytes
        if (frames == 0 || output.size < frames) return 0

        for (frame in 0 until frames) {
            var sum = 0f
            repeat(channels) {
                sum += when (encoding) {
                    C.ENCODING_PCM_16BIT -> input.short / 32768f
                    C.ENCODING_PCM_FLOAT -> input.float.coerceIn(-1f, 1f)
                    else -> 0f
                }
            }
            output[frame] = (sum / channels).coerceIn(-1f, 1f)
        }
        return frames
    }

    /** Convenience wrapper for tests and non-real-time callers. */
    fun toMono(buffer: ByteBuffer, channels: Int, encoding: Int): FloatArray {
        val frames = frameCount(buffer, channels, encoding)
        if (frames == 0) return FloatArray(0)
        return FloatArray(frames).also { decodeInto(buffer, channels, encoding, it) }
    }
}

/**
 * Copies only decoded PCM into bounded 15-second windows. It never modifies or stores
 * the player's original ByteBuffer; analysis runs off the playback thread.
 */
private data class AudioPcmPacket(
    val bytes: ByteArray,
    val sampleRateHz: Int,
    val channelCount: Int,
    val encoding: Int,
    val clock: AudioPlaybackSnapshot,
    val generation: Long,
)

/**
 * The Media3 callback performs only a bounded byte copy and a non-blocking queue offer.
 * PCM decoding, mono conversion, chunk assembly and Whisper submission run on one worker.
 */
@OptIn(UnstableApi::class)
class LocalAudioAnalysisTap : TeeAudioProcessor.AudioBufferSink {
    private val queue = ArrayBlockingQueue<AudioPcmPacket>(MAX_QUEUED_PACKETS)
    private val generation = AtomicLong(0L)
    private val pendingDiscontinuity = AtomicBoolean(false)
    private val captureWasActive = AtomicBoolean(false)

    @Volatile private var sampleRateHz = 0
    @Volatile private var channelCount = 0
    @Volatile private var encoding = C.ENCODING_INVALID
    @Volatile private var released = false

    // Worker-thread-owned state. Never accessed or mutated by Media3's audio callback.
    private var workerSampleRateHz = 0
    private var workerVideoId: String? = null
    private var chunkStartMs = 0L
    private var chunkSpeed = 1f
    private var sampleCount = 0
    private val emptyBuffer = FloatArray(0)
    private var samples = emptyBuffer
    private var monoScratch = emptyBuffer

    private val worker = Thread({ consumeQueue() }, "Yuno-Audio-Analysis").apply {
        isDaemon = true
        start()
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        if (released) return
        val changed = this.sampleRateHz != sampleRateHz || this.channelCount != channelCount || this.encoding != encoding
        this.sampleRateHz = sampleRateHz
        this.channelCount = channelCount
        this.encoding = encoding
        if (changed) CrashLog.record("audio", "pcm-format", "rate=$sampleRateHz channels=$channelCount encoding=$encoding")
        generation.incrementAndGet()
        queue.clear()
        pendingDiscontinuity.set(true)
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (released) return
        if (!WhisperTinyModelManager.installed ||
            !MediaFeatureSettings.audioAnalysisCaptureEnabled ||
            LocalAudioAi.captureSuspendedForMemoryPressure
        ) {
            if (captureWasActive.getAndSet(false)) CrashLog.record("audio", "capture-paused", "model=${WhisperTinyModelManager.installed} enabled=${MediaFeatureSettings.audioAnalysisCaptureEnabled} memoryPressure=${LocalAudioAi.captureSuspendedForMemoryPressure}")
            generation.incrementAndGet()
            queue.clear()
            pendingDiscontinuity.set(true)
            return
        }

        if (captureWasActive.compareAndSet(false, true)) CrashLog.record("audio", "capture-started", "model installed; local analysis enabled")
        val rate = sampleRateHz
        val channels = channelCount
        val pcmEncoding = encoding
        val byteCount = buffer.remaining()
        if (rate <= 0 || channels <= 0 || byteCount <= 0) return
        if (byteCount > MAX_PACKET_BYTES) {
            generation.incrementAndGet()
            queue.clear()
            pendingDiscontinuity.set(true)
            return
        }

        // TeeAudioProcessor owns/reuses its input buffer. Copy before returning; never enqueue it.
        val bytes = ByteArray(byteCount)
        buffer.duplicate().get(bytes)
        val packet = AudioPcmPacket(
            bytes = bytes,
            sampleRateHz = rate,
            channelCount = channels,
            encoding = pcmEncoding,
            clock = AudioPlaybackClock.snapshot,
            generation = generation.get(),
        )

        if (!queue.offer(packet)) {
            CrashLog.record("audio", "pcm-queue-overflow", "queued=${queue.size} packetBytes=$byteCount rate=$rate channels=$channels")
            // Invalidate in-flight packets before clearing the queue, then start a fresh timeline.
            val nextGeneration = generation.incrementAndGet()
            queue.clear()
            pendingDiscontinuity.set(true)
            val newest = packet.copy(generation = nextGeneration)
            if (!queue.offer(newest)) {
                pendingDiscontinuity.set(true)
                android.util.Log.w("YunoAudioAI", "PCM queue remained full after reset; dropping packet")
            }
        }
    }

    private fun consumeQueue() {
        while (!released && !Thread.currentThread().isInterrupted) {
            val packet = try {
                queue.poll(250L, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
            if (packet == null) {
                if (pendingDiscontinuity.getAndSet(false)) {
                    clearWorkerChunk()
                    if (!WhisperTinyModelManager.installed ||
                        !MediaFeatureSettings.audioAnalysisCaptureEnabled ||
                        LocalAudioAi.captureSuspendedForMemoryPressure
                    ) {
                        // Disabled capture must not retain the large optional PCM working arrays.
                        samples = emptyBuffer
                        monoScratch = emptyBuffer
                        AudioChunkBufferPool.clear()
                    }
                }
                continue
            }

            if (packet.generation != generation.get()) {
                clearWorkerChunk()
                continue
            }
            if (pendingDiscontinuity.getAndSet(false)) clearWorkerChunk()

            try {
                processPacket(packet)
            } catch (failure: Exception) {
                CrashLog.record("audio", "pcm-worker-error", "${failure.javaClass.simpleName}: ${failure.message.orEmpty()}")
                clearWorkerChunk()
                android.util.Log.w("YunoAudioAI", "PCM analysis packet failed; capture will continue", failure)
            }
        }
    }

    private fun processPacket(packet: AudioPcmPacket) {
        val clock = packet.clock
        val id = clock.videoId ?: return
        if (!clock.playing) return

        val input = ByteBuffer.wrap(packet.bytes).order(ByteOrder.LITTLE_ENDIAN)
        val frames = PcmAudioDecoder.frameCount(input, packet.channelCount, packet.encoding)
        if (frames <= 0) return
        if (monoScratch.size < frames) monoScratch = FloatArray(frames)
        val decodedFrames = PcmAudioDecoder.decodeInto(
            input, packet.channelCount, packet.encoding, monoScratch,
        )
        if (decodedFrames <= 0) return

        workerSampleRateHz = packet.sampleRateHz
        val position = clock.estimatedPositionMs()
        val expected = if (sampleCount == 0) position else
            chunkStartMs + (sampleCount * 1000.0 / workerSampleRateHz * chunkSpeed).toLong()
        val changedVideo = workerVideoId != null && workerVideoId != id
        val seeked = sampleCount > 0 && abs(position - expected) > 2_500L
        val speedChanged = sampleCount > 0 && abs(chunkSpeed - clock.speed) > 0.08f
        if (changedVideo || seeked || speedChanged) clearWorkerChunk()

        var offset = 0
        while (offset < decodedFrames) {
            if (sampleCount == 0) {
                CrashLog.record("audio", "pcm-window-start", "rate=$workerSampleRateHz channels=${packet.channelCount} encoding=${packet.encoding} targetSeconds=$CHUNK_SECONDS")
                workerVideoId = id
                chunkStartMs = position +
                    (offset * 1000.0 / workerSampleRateHz * clock.speed).toLong()
                chunkSpeed = clock.speed
                ensureSampleBuffer()
            }

            val available = samples.size - sampleCount
            if (available <= 0) {
                submitChunk()
                clearWorkerChunk()
                ensureSampleBuffer()
                continue
            }

            val copy = min(decodedFrames - offset, available)
            monoScratch.copyInto(samples, sampleCount, offset, offset + copy)
            sampleCount += copy
            offset += copy

            if (sampleCount == samples.size) {
                submitChunk()
                clearWorkerChunk()
            }
        }
    }

    private fun ensureSampleBuffer() {
        val required = workerSampleRateHz * CHUNK_SECONDS
        if (samples.size != required) {
            AudioChunkBufferPool.recycle(samples)
            samples = AudioChunkBufferPool.acquire(required)
        }
    }

    private fun submitChunk() {
        val id = workerVideoId ?: return
        val count = sampleCount
        if (count < workerSampleRateHz * MIN_CHUNK_SECONDS) return

        val accepted = LocalAudioAi.submit(
                videoId = id,
                startMs = chunkStartMs,
                durationMs = (count * 1000.0 / workerSampleRateHz).toLong(),
                samples = samples,
                sampleCount = count,
                sampleRate = workerSampleRateHz,
            )
        if (accepted) {
            CrashLog.record("audio", "pcm-window-submitted", "samples=$count rate=$workerSampleRateHz durationMs=${(count * 1000.0 / workerSampleRateHz).toLong()}")
            samples = emptyBuffer
        } else {
            CrashLog.record("audio", "pcm-window-dropped", "samples=$count rate=$workerSampleRateHz")
        }
    }

    private fun clearWorkerChunk() {
        workerVideoId = null
        chunkStartMs = 0L
        chunkSpeed = 1f
        sampleCount = 0
    }

    fun release() {
        CrashLog.record("audio", "tap-release", "queued=${queue.size}")
        released = true
        generation.incrementAndGet()
        queue.clear()
        worker.interrupt()
    }

    private companion object {
        const val CHUNK_SECONDS = 15
        const val MIN_CHUNK_SECONDS = 4
        const val MAX_QUEUED_PACKETS = 12
        const val MAX_PACKET_BYTES = 256 * 1024
    }
}

/** One reusable PCM window. The inference worker returns it after decoding. */
private object AudioChunkBufferPool {
    private val reusable = AtomicReference<FloatArray?>(null)

    fun acquire(size: Int): FloatArray {
        val cached = reusable.getAndSet(null)
        return if (cached?.size == size) cached else FloatArray(size)
    }

    fun recycle(buffer: FloatArray) {
        if (buffer.isNotEmpty()) reusable.compareAndSet(null, buffer)
    }

    fun clear() {
        reusable.set(null)
    }
}
private data class TimedAudioTranscription(
    val languageTag: String,
    val cues: List<CaptionCue>,
)

/** Offline Whisper output feeds local lyrics and an independent local sponsor heuristic. */
object LocalAudioAi {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inferenceRunning = AtomicBoolean(false)
    @Volatile private var recognizer: OfflineRecognizer? = null
    @Volatile
    var captureSuspendedForMemoryPressure = false
        private set
    private var releaseAfterInference = false

    fun resumeAfterMemoryPressure() {
        captureSuspendedForMemoryPressure = false
    }

    fun submit(
        videoId: String,
        startMs: Long,
        durationMs: Long,
        samples: FloatArray,
        sampleCount: Int,
        sampleRate: Int,
    ): Boolean {
        if (!WhisperTinyModelManager.installed ||
            !MediaFeatureSettings.audioAnalysisCaptureEnabled ||
            captureSuspendedForMemoryPressure
        ) return false
        if (sampleCount <= 0 || sampleCount > samples.size) return false
        // At most one model run can own a PCM window; a busy recognizer drops rather than queues.
        if (!inferenceRunning.compareAndSet(false, true)) {
            CrashLog.record("whisper", "busy-drop", "samples=$sampleCount rate=$sampleRate")
            android.util.Log.d("YunoAudioAI", "Whisper busy; dropping one audio chunk")
            return false
        }

        CrashLog.record("whisper", "inference-queued", "samples=$sampleCount rate=$sampleRate durationMs=$durationMs heapUsedMb=${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)} nativeHeapMb=${Debug.getNativeHeapAllocatedSize() / (1024 * 1024)}")
        scope.launch {
            CrashLog.record("whisper", "inference-started", "samples=$sampleCount rate=$sampleRate durationMs=$durationMs")
            try {
                // Partial windows are compacted here, off the audio callback thread.
                val input = if (sampleCount == samples.size) samples else samples.copyOf(sampleCount)
                val transcription = runCatching {
                    transcribe(input, sampleRate, startMs, durationMs)
                }.onFailure {
                    CrashLog.record("whisper", "inference-failed", "${it.javaClass.simpleName}: ${it.message.orEmpty()}")
                    android.util.Log.w("YunoAudioAI", "Whisper transcription failed", it)
                }.getOrNull() ?: return@launch
                CrashLog.record("whisper", "inference-complete", "cues=${transcription.cues.size} language=${transcription.languageTag}")
                if (transcription.cues.isEmpty()) return@launch
                if (MediaFeatureSettings.localAudioLyricsEnabled) {
                    runCatching {
                        LyricsStore.appendTranscription(videoId, transcription.cues, transcription.languageTag)
                    }.onFailure { android.util.Log.w("YunoAudioAI", "Could not save timed lyrics", it) }
                }
                if (MediaFeatureSettings.localAudioSponsorDetectionEnabled) {
                    val suggestions = LocalSponsorDetector.detect(transcription.cues)
                    CrashLog.record("sponsor", "transcript-scan-complete", "cues=${transcription.cues.size} suggestions=${suggestions.size}")
                    SponsorBlock.addLocalSuggestions(videoId, suggestions)
                }
            } finally {
                CrashLog.record("whisper", "inference-finished", "heapUsedMb=${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)}")
                synchronized(this@LocalAudioAi) {
                    AudioChunkBufferPool.recycle(samples)
                    inferenceRunning.set(false)
                    if (releaseAfterInference) {
                        CrashLog.record("whisper", "release-after-inference")
                        releaseRecognizerLocked()
                        AudioChunkBufferPool.clear()
                        releaseAfterInference = false
                    }
                }
            }
        }
        return true
    }

    /** Stop local inference while backgrounded under pressure and release the model safely. */
    fun trimMemory(suspendCapture: Boolean = false) {
        CrashLog.record("whisper", "memory-trim", "suspendCapture=$suspendCapture inferenceRunning=${inferenceRunning.get()}")
        if (suspendCapture) captureSuspendedForMemoryPressure = true
        scope.launch {
            synchronized(this@LocalAudioAi) {
                if (inferenceRunning.get()) {
                    releaseAfterInference = true
                } else {
                    releaseRecognizerLocked()
                }
                AudioChunkBufferPool.clear()
            }
        }
    }

    private fun releaseRecognizerLocked() {
        runCatching { recognizer?.release() }
            .onFailure { android.util.Log.w("YunoAudioAI", "Could not release Whisper model", it) }
        recognizer = null
    }

    private suspend fun transcribe(
        samples: FloatArray,
        sampleRate: Int,
        startMs: Long,
        durationMs: Long,
    ): TimedAudioTranscription = withContext(Dispatchers.Default) {
        val engine = getRecognizer()
        CrashLog.record("whisper", "stream-created", "rate=$sampleRate samples=${samples.size}")
        val stream = engine.createStream()
        try {
            CrashLog.record("whisper", "accept-waveform-start", "rate=$sampleRate samples=${samples.size}")
            stream.acceptWaveform(samples, sampleRate)
            CrashLog.record("whisper", "decode-start", "rate=$sampleRate samples=${samples.size}")
            engine.decode(stream)
            CrashLog.record("whisper", "decode-complete")
            cuesFromResult(engine.getResult(stream), startMs, durationMs)
        } finally {
            stream.release()
        }
    }

    private suspend fun getRecognizer(): OfflineRecognizer = withContext(Dispatchers.IO) {
        // The same monitor protects explicit native release during onTrimMemory().
        synchronized(this@LocalAudioAi) {
            recognizer ?: run {
                CrashLog.record("whisper", "model-init-start", "threads=${minOf(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))}")
                val dir = WhisperTinyModelManager.modelFile("tiny-encoder.int8.onnx")?.parentFile
                    ?: error("Whisper model directory is missing")
                require(WhisperTinyModelManager.installed) { "Download the Whisper model first" }
                val modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = File(dir, "tiny-encoder.int8.onnx").absolutePath,
                        decoder = File(dir, "tiny-decoder.int8.onnx").absolutePath,
                        // sherpa-onnx uses an empty string for automatic language detection.
                        // Passing the literal "auto" is treated as an invalid language and
                        // can terminate the native process with exit(-1) during decode().
                        language = "",
                        task = "transcribe",
                        enableTokenTimestamps = true,
                        enableSegmentTimestamps = true,
                    ),
                    tokens = File(dir, "tiny-tokens.txt").absolutePath,
                    // Keep Whisper from occupying too many CPU cores alongside Media3 playback.
                    numThreads = minOf(2, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)),
                    debug = false,
                    provider = "cpu",
                    modelType = "whisper",
                )
                OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = modelConfig))
                    .also {
                        recognizer = it
                        CrashLog.record("whisper", "model-init-complete")
                    }
            }
        }
    }

    private fun cuesFromResult(
        result: com.k2fsa.sherpa.onnx.OfflineRecognizerResult,
        chunkStartMs: Long,
        chunkDurationMs: Long,
    ): TimedAudioTranscription {
        val language = result.lang
            .lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "en"
        val tokens = result.tokens
        val timestamps = result.timestamps
        if (tokens.isEmpty() || timestamps.size != tokens.size) {
            return TimedAudioTranscription(
                language,
                fallbackCues(result.text, chunkStartMs, chunkDurationMs),
            )
        }
        val cues = ArrayList<CaptionCue>()
        val text = StringBuilder()
        var cueStart = -1f
        var cueEnd = -1f

        fun flush() {
            val line = text.toString().trim()
            if (line.isNotBlank() && cueStart >= 0f) {
                // TeeAudioProcessor is placed before SonicAudioProcessor: these samples
                // retain media-time duration even while the player changes playback speed.
                val start = chunkStartMs + (cueStart * 1000f).toLong().coerceAtLeast(0L)
                val end = (chunkStartMs + (cueEnd * 1000f).toLong()).coerceAtMost(chunkStartMs + chunkDurationMs)
                cues += CaptionCue(start, maxOf(start + 250L, end), line)
            }
            text.clear()
            cueStart = -1f
            cueEnd = -1f
        }

        for (index in tokens.indices) {
            val token = tokens[index]
            if (token.isBlank() || token.startsWith("<|")) continue
            val at = timestamps[index].takeIf { it.isFinite() } ?: continue
            if (cueStart < 0f) cueStart = at
            if (text.isNotEmpty() && (at - cueStart >= 3.5f || text.length > 68)) flush()
            if (cueStart < 0f) cueStart = at
            text.append(token)
            val tokenDuration = result.durations.getOrNull(index)?.takeIf { it.isFinite() && it > 0f } ?: 0.25f
            cueEnd = at + tokenDuration
            if (token.trimEnd().endsWithAny(".", "!", "?", "。", "！", "？") || at - cueStart >= 3.0f) flush()
        }
        flush()
        return TimedAudioTranscription(
            language,
            cues.ifEmpty { fallbackCues(result.text, chunkStartMs, chunkDurationMs) },
        )
    }

    private fun fallbackCues(text: String, startMs: Long, durationMs: Long): List<CaptionCue> {
        val lines = text.trim().split(Regex("(?<=[.!?。！？])\\s+|\\n+"))
            .map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        val each = (durationMs / lines.size).coerceAtLeast(500L)
        return lines.mapIndexed { index, line ->
            val start = startMs + index * each
            CaptionCue(start, minOf(start + each, startMs + durationMs).coerceAtLeast(start + 250L), line)
        }
    }

    private fun String.endsWithAny(vararg endings: String): Boolean = endings.any { endsWith(it) }
}

/** Sparse OCR of the already-rendered video; bitmaps are never retained or uploaded. */
object LocalVideoSponsorOcr {
    private val lock = Any()
    private var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null
    private var releasePending = false
    private var inFlight = false
    private var lastSampleMs = 0L

    fun onFrame(view: TextureView, player: Player) {
        if (!MediaFeatureSettings.localVideoSponsorOcrEnabled || !player.isPlaying) return
        val videoId = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: return
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (inFlight || now - lastSampleMs < MIN_SAMPLE_GAP_MS) return
        }
        if (!view.isAvailable || view.width < 2 || view.height < 2) return

        val scale = min(1f, MAX_EDGE.toFloat() / maxOf(view.width, view.height))
        val width = (view.width * scale).toInt().coerceAtLeast(1)
        val height = (view.height * scale).toInt().coerceAtLeast(1)
        val bitmap = runCatching { view.getBitmap(width, height) }.getOrNull() ?: return
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val activeRecognizer = synchronized(lock) {
            if (inFlight || now - lastSampleMs < MIN_SAMPLE_GAP_MS) {
                bitmap.recycle()
                return
            }
            val instance = runCatching {
                recognizer ?: com.google.mlkit.vision.text.TextRecognition
                    .getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    .also { recognizer = it }
            }.onFailure { android.util.Log.w("YunoVideoAI", "Could not initialize frame OCR", it) }
                .getOrNull()
            if (instance == null) {
                bitmap.recycle()
                return
            }
            inFlight = true
            lastSampleMs = now
            instance
        }

        val task = runCatching { activeRecognizer.process(InputImage.fromBitmap(bitmap, 0)) }
            .onFailure {
                bitmap.recycle()
                finishRecognition()
                android.util.Log.w("YunoVideoAI", "Could not start frame OCR", it)
            }
            .getOrNull() ?: return

        task.addOnSuccessListener { vision ->
            val recognised = vision.textBlocks
                .flatMap { block -> block.lines }
                .joinToString(" ") { it.text }
                .replace(Regex("\\s+"), " ")
                .trim()
            if (recognised.isNotBlank() && player.currentMediaItem?.mediaId == videoId) {
                val cue = CaptionCue(positionMs, positionMs + OCR_WINDOW_MS, recognised)
                SponsorBlock.addLocalSuggestions(videoId, LocalSponsorDetector.detect(listOf(cue)))
            }
        }
            .addOnFailureListener { android.util.Log.w("YunoVideoAI", "Frame OCR failed", it) }
            .addOnCompleteListener {
                bitmap.recycle()
                finishRecognition()
            }
    }

    /** Close ML Kit's native recognizer now, or immediately after an active frame finishes. */
    fun trimMemory() {
        synchronized(lock) {
            if (inFlight) {
                releasePending = true
            } else {
                closeRecognizerLocked()
            }
        }
    }

    private fun finishRecognition() {
        synchronized(lock) {
            inFlight = false
            if (releasePending) closeRecognizerLocked()
        }
    }

    private fun closeRecognizerLocked() {
        runCatching { recognizer?.close() }
            .onFailure { android.util.Log.w("YunoVideoAI", "Could not release frame OCR", it) }
        recognizer = null
        releasePending = false
    }

    private const val MAX_EDGE = 640
    private const val MIN_SAMPLE_GAP_MS = 7_000L
    private const val OCR_WINDOW_MS = 8_000L
}
