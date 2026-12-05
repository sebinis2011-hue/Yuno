package com.yuno

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Crash reports (0.5.109, GitHub #55: an OPPO K13 Turbo Pro that "keeps closing"). Skipii has no crash
 * service, so a crash only ever reached us as words. [install] (first thing in YunoApplication) keeps
 * the stack trace of every uncaught exception in filesDir/crashes (the newest [Kept]), then hands the
 * crash on to Android as before. [report] adds the phone, the build and Android's own record of how the
 * app's last processes ended (getHistoricalProcessExitReasons, Android 11+): low memory, native crashes,
 * ANRs and ROM kills leave no stack trace of ours, only that. Shared from Settings › About › Crash report
 * as Markdown, to paste into an issue. Nothing about the account or what was watched goes in.
 */
object CrashLog {
    private const val Kept = 3
    private const val Exits = 6
    private const val MaxTrace = 12_000
    private const val MaxEvents = 100
    private const val MaxEventFileBytes = 48 * 1024
    private val eventLock = Any()
    private val recentEvents = ArrayDeque<String>()
    private val eventWriter = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Yuno-CrashLog").apply { isDaemon = true }
    }
    private lateinit var dir: File
    private lateinit var prefs: android.content.SharedPreferences

    /** When the newest saved crash happened (0 = none). */
    var newest by mutableLongStateOf(0L)
        private set
    private var sharedAt by mutableLongStateOf(0L)
    /** The newest crash was saved after the report was last shared: Settings' About tile says so. */
    val unshared get() = newest > sharedAt

    fun install(context: Context) {
        dir = File(context.filesDir, "crashes")
        prefs = context.getSharedPreferences("crashes", Context.MODE_PRIVATE)
        newest = files().firstOrNull()?.lastModified() ?: 0L
        sharedAt = prefs.getLong(KEY_SHARED, 0L)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Never in the way of the crash itself: whatever happens here, Android still gets it.
            try { write(thread, error) } catch (_: Throwable) {}
            if (previous != null) previous.uncaughtException(thread, error)
            else { Process.killProcess(Process.myPid()); exitProcess(10) }
        }
    }

    /**
     * Low-volume diagnostic breadcrumb. Events are bounded in memory and persisted
     * asynchronously so playback is never blocked on disk I/O. Never include video IDs,
     * URLs, transcripts, account data or other watched-content data.
     */
    fun record(component: String, event: String, details: String = "") {
        val line = "${stamp(System.currentTimeMillis())} [${component.take(24)}] ${event.take(64)}" +
            details.takeIf { it.isNotBlank() }?.let { " · " + it.replace(Regex("[\\r\\n]+"), " ").take(240) }.orEmpty()
        synchronized(eventLock) {
            recentEvents.addLast(line)
            while (recentEvents.size > MaxEvents) recentEvents.removeFirst()
        }
        runCatching {
            eventWriter.execute {
                runCatching {
                    dir.mkdirs()
                    val file = File(dir, "audio-events.log")
                    if (file.length() > MaxEventFileBytes) {
                        val tail = file.readLines().takeLast(MaxEvents / 2)
                        file.writeText(tail.joinToString(separator = "\n", postfix = if (tail.isEmpty()) "" else "\n"))
                    }
                    file.appendText(line + "\n")
                }
            }
        }
    }

    private fun eventSnapshot(): List<String> = synchronized(eventLock) { recentEvents.toList() }

    private fun appendAudioDiagnostics(context: Context, destination: StringBuilder) {
        runCatching { eventWriter.submit {}.get(750, TimeUnit.MILLISECONDS) }
        destination.appendLine("## Local audio diagnostics")
        val eventFile = File(dir, "audio-events.log")
        val persisted = runCatching { eventFile.readLines().takeLast(MaxEvents) }.getOrDefault(emptyList())
        val events = persisted.ifEmpty { eventSnapshot() }
        if (events.isEmpty()) destination.appendLine("No local audio diagnostic events recorded.")
        else {
            destination.appendLine("Recent events (no video IDs, transcripts or account data):")
            destination.appendLine("```text")
            events.forEach { destination.appendLine(it) }
            destination.appendLine("```")
        }
        val rt = Runtime.getRuntime()
        val am = context.getSystemService(ActivityManager::class.java)
        val ram = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        destination.appendLine("Heap now: ${mb(rt.totalMemory() - rt.freeMemory())}/${mb(rt.maxMemory())} MB; device free: ${mb(ram.availMem)} MB")
        destination.appendLine()
    }
    fun markShared() {
        sharedAt = System.currentTimeMillis()
        prefs.edit().putLong(KEY_SHARED, sharedAt).apply()
    }

    private fun files(): List<File> =
        dir.listFiles { f -> f.name.startsWith("crash-") }.orEmpty().sortedByDescending { it.lastModified() }

    private fun write(thread: Thread, error: Throwable) {
        dir.mkdirs()
        val now = System.currentTimeMillis()
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        val rt = Runtime.getRuntime()
        val up = (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()) / 1000
        File(dir, "crash-$now.txt").writeText(buildString {
            appendLine("### Crash ${stamp(now)}")
            appendLine("Thread \"${thread.name}\" · up ${up} s · heap ${mb(rt.totalMemory() - rt.freeMemory())} of ${mb(rt.maxMemory())} MB")
            appendLine("```")
            appendLine(trace.take(MaxTrace).trimEnd())
            appendLine("```")
            appendLine()
            appendLine("## Recent diagnostic events")
            appendLine("```text")
            eventSnapshot().forEach { appendLine(it) }
            appendLine("```")
        })
        files().drop(Kept).forEach { it.delete() }
    }

    /** The whole report, Markdown. Reads files and Android's exit records: call it off the main thread. */
    fun report(context: Context): String = buildString {
        val am = context.getSystemService(ActivityManager::class.java)
        val ram = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        appendLine("**Yuno ${BuildConfig.VERSION_NAME}** (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
        appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Build: ${Build.DISPLAY}")
        appendLine("Memory: app heap ${am.largeMemoryClass} MB (large) / ${am.memoryClass} MB, phone ${mb(ram.totalMem)} MB, ${mb(ram.availMem)} MB free now")
        appendLine("Settings: Shorts ${onOff(ShortsSetting.enabled)}, controls ${if (PlayerControls.inBar) "in the bar" else "on the video"}, signed in ${onOff(Account.signedIn)}")
        appendLine("Local audio: model ${onOff(WhisperTinyModelManager.installed)}, capture ${onOff(MediaFeatureSettings.audioAnalysisCaptureEnabled)}, lyrics ${onOff(MediaFeatureSettings.localAudioLyricsEnabled)}, sponsor detection ${onOff(MediaFeatureSettings.localAudioSponsorDetectionEnabled)}")
        appendLine()
        appendAudioDiagnostics(context, this)
        appendLine("## Crashes")
        val saved = files()
        if (saved.isEmpty()) appendLine("None saved. (A native crash, low memory or the system closing Yuno leaves no trace here, only in the list below.)")
        saved.forEach { appendLine(); append(it.readText()) }
        appendLine()
        appendLine("## How Android ended Yuno")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) appendLine("Android 10 and older don't keep this.")
        else exits(am)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun StringBuilder.exits(am: ActivityManager) {
        val list = am.getHistoricalProcessExitReasons(BuildConfig.APPLICATION_ID, 0, Exits)
        if (list.isEmpty()) appendLine("No record.")
        list.forEach { e ->
            append("- ${stamp(e.timestamp)}: **${reasonName(e.reason)}** while ${importanceName(e.importance)}")
            append(" · status ${e.status} · pss ${e.pss / 1024} MB · rss ${e.rss / 1024} MB")
            e.description?.takeIf { it.isNotBlank() }?.let { append(" · \"$it\"") }
            appendLine()
            // An ANR's trace says where the main thread was stuck (a native crash's is a binary tombstone).
            if (e.reason == ApplicationExitInfo.REASON_ANR) e.traceInputStream?.use { s ->
                appendLine("  ```")
                appendLine(s.bufferedReader().readText().take(MaxTrace).trimEnd().prependIndent("  "))
                appendLine("  ```")
            }
        }
    }

    private fun reasonName(reason: Int) = when (reason) {
        1 -> "exited itself"
        2 -> "killed by a signal"
        3 -> "low memory"
        4 -> "crash"
        5 -> "native crash"
        6 -> "not responding (ANR)"
        7 -> "failed to start"
        8 -> "permission changed"
        9 -> "used too many resources"
        10 -> "closed by the user"
        11 -> "stopped by the user"
        12 -> "a dependency died"
        13 -> "other (the system)"
        14 -> "frozen"
        15 -> "package state changed"
        16 -> "app updated"
        else -> "unknown ($reason)"
    }

    private fun importanceName(importance: Int) = when {
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "on screen"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "playing in the background"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "visible"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "perceptible"
        importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "a background service"
        else -> "cached in the background"
    }.let { "$it ($importance)" }

    private fun onOff(on: Boolean) = if (on) "on" else "off"
    private fun mb(bytes: Long) = bytes / (1024 * 1024)
    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(ms))

    private const val KEY_SHARED = "shared"
}