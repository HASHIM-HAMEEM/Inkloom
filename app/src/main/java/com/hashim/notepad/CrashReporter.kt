package com.hashim.notepad

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Writes the last uncaught exception to app storage so the next launch can offer to share it.
 * No network, no third-party SDK: the report leaves the device only when the user shares it.
 */
object CrashReporter {
    private const val TAG = "CrashReporter"
    private const val FILE_NAME = "last-crash.txt"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(app, thread, error) }
                .onFailure { Log.e(TAG, "Could not persist crash report", it) }
            if (previous != null) previous.uncaughtException(thread, error) else exitProcess(10)
        }
    }

    /**
     * Android records why the previous process ended. Native crashes, ANRs and low-memory kills never reach the
     * Java uncaught-exception handler, so this turns them into the same shareable report on the next launch.
     */
    fun captureSystemExit(context: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching {
            val prefs = context.getSharedPreferences("notepad.crash", Context.MODE_PRIVATE)
            val lastSeen = prefs.getLong("exit_seen", 0L)
            val am = context.getSystemService(ActivityManager::class.java) ?: return
            val info = am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() ?: return
            if (info.timestamp <= lastSeen) return
            prefs.edit().putLong("exit_seen", info.timestamp).commit()
            val label = exitLabel(info.reason) ?: return
            if (reportFile(context).isFile) return // a Java stack trace already describes this death
            val details = buildString {
                appendLine("NotePad ${BuildConfig.VERSION_NAME} stop report")
                appendLine("Reason: $label (code ${info.reason}, status ${info.status})")
                appendLine("When: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(info.timestamp))}")
                appendLine("Description: ${info.description.orEmpty()}")
                appendLine("Memory: pss=${info.pss / 1024} MB rss=${info.rss / 1024} MB, importance=${info.importance}")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
                appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("ABIs: ${Build.SUPPORTED_ABIS?.joinToString().orEmpty()}")
                appendLine()
                val trace = runCatching { info.traceInputStream?.use { it.readBytes() } }.getOrNull()
                if (trace != null) {
                    when (info.reason) {
                        ApplicationExitInfo.REASON_ANR -> append(String(trace, Charsets.UTF_8).take(MAX_TRACE_CHARS))
                        // API 31+ provides the native tombstone as protobuf; its readable strings carry the signal,
                        // abort message, libraries and symbol names, which is what is needed to locate the crash.
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> append(readableStrings(trace).joinToString("\n").take(MAX_TRACE_CHARS))
                        else -> Unit
                    }
                }
            }
            reportFile(context).also { it.parentFile?.mkdirs() }.writeText(details)
        }.onFailure { Log.w(TAG, "Could not read process exit history", it) }
    }

    internal fun exitLabel(reason: Int): String? = when (reason) {
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
        ApplicationExitInfo.REASON_ANR -> "App not responding"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Stopped by Android for low memory"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Stopped by Android for excessive resource use"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Start-up failure"
        else -> null
    }

    /** Printable runs from a binary tombstone, de-duplicated, keeping the ones that identify code. */
    internal fun readableStrings(bytes: ByteArray, minLength: Int = 5): List<String> {
        val out = LinkedHashSet<String>()
        val run = StringBuilder()
        fun flush() {
            if (run.length >= minLength) {
                val s = run.toString()
                if (s.contains(".so") || s.contains("::") || s.contains("SIG") || s.contains("abort", true) ||
                    s.contains("Abort") || s.contains("notepad") || s.contains("pdfium", true) || s.contains("oom", true) ||
                    s.contains("Out of memory", true) || s.contains("Java_")
                ) out += s
            }
            run.setLength(0)
        }
        for (b in bytes) {
            val c = b.toInt() and 0xff
            if (c in 0x20..0x7e) run.append(c.toChar()) else flush()
        }
        flush()
        return out.take(160)
    }

    fun pendingReport(context: Context): String? =
        reportFile(context).takeIf { it.isFile }?.let { file -> runCatching { file.readText() }.getOrNull() }

    fun clear(context: Context) {
        reportFile(context).delete()
    }

    fun shareIntent(report: String): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "NotePad crash report")
                putExtra(Intent.EXTRA_TEXT, report)
            },
            "Share crash report",
        )

    internal fun format(thread: Thread, error: Throwable, versionName: String, time: Date = Date()): String {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        return buildString {
            appendLine("NotePad $versionName crash report")
            appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(time)}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) ${Build.DISPLAY}")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS?.joinToString().orEmpty()}")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(trace.take(MAX_TRACE_CHARS))
        }
    }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val file = reportFile(context)
        file.parentFile?.mkdirs()
        file.writeText(format(thread, error, BuildConfig.VERSION_NAME))
    }

    private fun reportFile(context: Context) = File(File(context.filesDir, "crash"), FILE_NAME)

    private const val MAX_TRACE_CHARS = 24_000
}
