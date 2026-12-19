package com.yuno

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import java.text.DateFormat
import java.util.Date

/**
 * Small, local-only diagnostics store. It records service/player lifecycle and memory
 * snapshots, then asks Android for this app's own historical process-exit records.
 * It does not need Shizuku: Android exposes this information to the owning app.
 */
object YunoDiagnostics {
    private const val PREFS = "yuno_diagnostics"
    private const val EVENTS_KEY = "events"
    private const val MAX_EVENTS = 160
    private val lock = Any()

    fun record(context: Context, event: String, detail: String = "") {
        runCatching {
            val app = context.applicationContext
            val activityManager = app.getSystemService(ActivityManager::class.java)
            val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
            val processMemory = Debug.MemoryInfo().also(Debug::getMemoryInfo)
            val runtime = Runtime.getRuntime()
            val javaHeapUsedKb = (runtime.totalMemory() - runtime.freeMemory()) / 1024L
            val javaHeapMaxKb = runtime.maxMemory() / 1024L
            val nativeHeapAllocatedKb = Debug.getNativeHeapAllocatedSize() / 1024L
            val importance = activityManager.runningAppProcesses
                ?.firstOrNull { it.pid == android.os.Process.myPid() }
                ?.importance ?: -1
            val safeDetail = detail.replace('\n', ' ').replace('\r', ' ').take(240)
            val line = buildString {
                append("EVENT ")
                append(System.currentTimeMillis())
                append(" | ")
                append(event.take(64))
                append(" | state=")
                append(safeDetail)
                append(" | pss_kb=")
                append(processMemory.totalPss)
                append(" | native_pss_kb=")
                append(processMemory.nativePss)
                append(" | dalvik_pss_kb=")
                append(processMemory.dalvikPss)
                append(" | java_heap_used_kb=")
                append(javaHeapUsedKb)
                append(" | java_heap_max_kb=")
                append(javaHeapMaxKb)
                append(" | native_heap_allocated_kb=")
                append(nativeHeapAllocatedKb)
                append(" | avail_mb=")
                append(memory.availMem / (1024L * 1024L))
                append(" | low_memory=")
                append(memory.lowMemory)
                append(" | importance=")
                append(importance)
                append(" | pid=")
                append(android.os.Process.myPid())
            }
            synchronized(lock) {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val previous = prefs.getString(EVENTS_KEY, "").orEmpty()
                val updated = (previous.lineSequence().filter { it.isNotBlank() } + line)
                    .toList().takeLast(MAX_EVENTS).joinToString("\n")
                prefs.edit().putString(EVENTS_KEY, updated).apply()
            }
        }
    }

    fun report(context: Context): String = runCatching {
        val app = context.applicationContext
        val activityManager = app.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val processMemory = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        val runtime = Runtime.getRuntime()
        val exits = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activityManager.getHistoricalProcessExitReasons(app.packageName, 0, 20) }
                .getOrDefault(emptyList())
        } else emptyList()

        buildString {
            appendLine("YUNO DEEP DIAGNOSTICS")
            appendLine("Version: " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
            appendLine("Android: " + Build.VERSION.RELEASE + " / API " + Build.VERSION.SDK_INT)
            appendLine("Device: " + Build.MANUFACTURER + " " + Build.MODEL)
            appendLine("Build: " + Build.DISPLAY)
            appendLine("Process: " + app.packageName + " pid=" + android.os.Process.myPid())
            appendLine("Current PSS: " + processMemory.totalPss + " KB (native=" + processMemory.nativePss + " KB, dalvik=" + processMemory.dalvikPss + " KB)")
            appendLine("Java heap: " + (runtime.totalMemory() - runtime.freeMemory()) / 1024L + " KB used / " + runtime.maxMemory() / 1024L + " KB max")
            appendLine("Native heap allocated: " + Debug.getNativeHeapAllocatedSize() / 1024L + " KB")
            appendLine("System available: " + memory.availMem / (1024L * 1024L) + " MB; lowMemory=" + memory.lowMemory)
            appendLine()
            appendLine("ANDROID HISTORICAL PROCESS EXITS (newest first)")
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                appendLine("Unavailable: Android 11/API 30 or newer is required.")
            } else if (exits.isEmpty()) {
                appendLine("No historical exit records returned by Android.")
            } else {
                exits.forEach { exit ->
                    appendLine(
                        "EXIT " + DateFormat.getDateTimeInstance().format(Date(exit.timestamp)) +
                            " | process=" + exit.processName +
                            " | reason=" + reasonName(exit.reason) + "(" + exit.reason + ")" +
                            " | status=" + exit.status +
                            " | importance=" + exit.importance +
                            " | pss_kb=" + exit.pss +
                            " | rss_kb=" + exit.rss +
                            " | description=" + (exit.description ?: "none").replace('\n', ' ').take(220)
                    )
                }
            }
            appendLine()
            appendLine("RECORDED YUNO EVENTS (oldest first)")
            val events = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(EVENTS_KEY, "").orEmpty()
            if (events.isBlank()) appendLine("No events recorded yet.") else appendLine(events)
            appendLine()
            appendLine("Notes: RSS/PSS in Android exit records are final samples, not guaranteed peak memory.")
            appendLine("Shizuku/root are not used. Android's own exit-history API is the primary source.")
        }
    }.getOrElse { "Yuno diagnostics could not be read: " + (it.message ?: it.javaClass.simpleName) }

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        else -> "UNKNOWN"
    }
}
