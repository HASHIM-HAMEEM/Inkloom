package com.hashim.notepad

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Writes the last uncaught exception to app storage so the next launch can offer to share it.
 * No network, no third-party SDK: the sanitized report leaves the device only when the user shares it.
 *
 * Reports deliberately contain structural diagnostics only. Throwable messages, descriptions, paths,
 * URIs, tokens, credentials and arbitrary tombstone text are never copied into the report.
 */
object CrashReporter {
    private const val TAG = "CrashReporter"
    private const val FILE_NAME = "last-crash.txt"

    /** The report and every input read used to construct one are bounded independently. */
    internal const val MAX_REPORT_CHARS = 24_000
    internal const val MAX_TRACE_INPUT_BYTES = 32 * 1024
    private const val MAX_THROWABLES = 16
    private const val MAX_FRAMES_PER_THROWABLE = 12
    private const val MAX_SUPPRESSED_PER_THROWABLE = 8
    private const val MAX_TOMBSTONE_RUN_CHARS = 256
    private const val MAX_TOMBSTONE_MARKERS = 160
    private const val MAX_IDENTIFIER_CHARS = 96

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
            val details = formatSystemExit(
                reason = info.reason,
                status = info.status,
                descriptionPresent = info.description != null,
                pssKb = info.pss / 1024,
                rssKb = info.rss / 1024,
                importance = info.importance,
                trace = info.traceInputStream,
                versionName = BuildConfig.VERSION_NAME,
                time = Date(info.timestamp),
                label = label,
            )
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

    /**
     * Produces bounded, category-only diagnostics from a binary tombstone. The original strings are never returned:
     * a tombstone can contain paths, URIs, credentials, abort descriptions and other arbitrary process data.
     */
    internal fun readableStrings(bytes: ByteArray, minLength: Int = 5): List<String> {
        val out = LinkedHashSet<String>()
        val run = StringBuilder(minOf(MAX_TOMBSTONE_RUN_CHARS, 64))
        var runOverflowed = false

        fun flush() {
            if (run.length >= minLength) {
                val text = run.toString()
                val kind = when {
                    text.contains("SIG", ignoreCase = true) -> "signal"
                    text.contains("abort", ignoreCase = true) -> "abort"
                    text.contains(".so", ignoreCase = true) -> "native-library"
                    text.contains("::") -> "native-symbol"
                    text.contains("pdfium", ignoreCase = true) -> "pdfium"
                    text.contains("oom", ignoreCase = true) || text.contains("out of memory", ignoreCase = true) -> "memory"
                    text.contains("Java_", ignoreCase = false) -> "jni"
                    text.contains("notepad", ignoreCase = true) -> "app-module"
                    else -> null
                }
                if (kind != null) out += kind
            }
            run.setLength(0)
            runOverflowed = false
        }

        for (b in bytes) {
            val c = b.toInt() and 0xff
            if (c in 0x20..0x7e) {
                if (run.length < MAX_TOMBSTONE_RUN_CHARS) run.append(c.toChar()) else runOverflowed = true
            } else {
                flush()
            }
        }
        if (runOverflowed || run.isNotEmpty()) flush()
        return out.take(MAX_TOMBSTONE_MARKERS)
    }

    fun pendingReport(context: Context): String? =
        reportFile(context).takeIf { it.isFile }?.let { file ->
            runCatching { file.inputStream().use { readBoundedText(it, MAX_REPORT_CHARS) } }.getOrNull()
        }

    fun clear(context: Context) {
        reportFile(context).delete()
    }

    fun shareIntent(report: String): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "NotePad crash report")
                putExtra(Intent.EXTRA_TEXT, report.take(MAX_REPORT_CHARS))
            },
            "Share crash report",
        )

    /**
     * Formats an uncaught exception without using the raw stack serializer: that serializer would copy arbitrary
     * messages, causes and suppressed exception text. Only bounded class/frame metadata is retained.
     */
    internal fun format(thread: Thread, error: Throwable, versionName: String, time: Date = Date()): String {
        val out = BoundedReport()
        out.line("NotePad ${safeIdentifier(versionName)} crash report")
        out.line("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(time)}")
        out.line("Device: ${safeIdentifier(Build.MANUFACTURER)} ${safeIdentifier(Build.MODEL)} (${safeIdentifier(Build.DEVICE)})")
        out.line("Android: ${safeIdentifier(Build.VERSION.RELEASE)} (API ${Build.VERSION.SDK_INT})")
        out.line("ABIs: ${Build.SUPPORTED_ABIS?.joinToString { safeIdentifier(it) }.orEmpty()}")
        out.line("Thread: id=${thread.id} state=${thread.state.name}")
        out.line()
        appendThrowableTree(out, error)
        return out.toString()
    }

    /** Production-path seam used by captureSystemExit and Robolectric tests. */
    internal fun formatSystemExit(
        reason: Int,
        status: Int,
        descriptionPresent: Boolean,
        pssKb: Long,
        rssKb: Long,
        importance: Int,
        trace: InputStream?,
        versionName: String,
        time: Date,
        label: String = exitLabel(reason) ?: "Process exit",
    ): String {
        val out = BoundedReport()
        out.line("NotePad ${safeIdentifier(versionName)} stop report")
        out.line("Reason: ${safeIdentifier(label)} (code $reason, status $status)")
        out.line("When: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(time)}")
        if (descriptionPresent) out.line("Description: present (sanitized)") else out.line("Description: none")
        out.line("Memory: pss=${pssKb.coerceAtLeast(0)} KB rss=${rssKb.coerceAtLeast(0)} KB, importance=$importance")
        out.line("Device: ${safeIdentifier(Build.MANUFACTURER)} ${safeIdentifier(Build.MODEL)} (${safeIdentifier(Build.DEVICE)})")
        out.line("Android: ${safeIdentifier(Build.VERSION.RELEASE)} (API ${Build.VERSION.SDK_INT})")
        out.line("ABIs: ${Build.SUPPORTED_ABIS?.joinToString { safeIdentifier(it) }.orEmpty()}")
        out.line()

        val boundedTrace = trace?.let { input -> runCatching { input.use { readBoundedBytes(it, MAX_TRACE_INPUT_BYTES) } }.getOrNull() }
        when {
            boundedTrace == null -> Unit
            reason == ApplicationExitInfo.REASON_CRASH_NATIVE -> {
                val markers = readableStrings(boundedTrace)
                out.line("Native diagnostics: ${markers.ifEmpty { listOf("present") }.joinToString(", ")} (sanitized)")
            }
            reason == ApplicationExitInfo.REASON_ANR -> {
                out.line("ANR trace: present, ${boundedTrace.size} bytes inspected (sanitized)")
            }
            else -> out.line("Exit trace: present, ${boundedTrace.size} bytes inspected (sanitized)")
        }
        return out.toString()
    }

    /** Reads no more than [maxBytes], before any String allocation is attempted. */
    internal fun readBoundedBytes(input: InputStream, maxBytes: Int = MAX_TRACE_INPUT_BYTES): ByteArray {
        require(maxBytes >= 0)
        val buffer = ByteArray(maxBytes)
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == buffer.size) buffer else buffer.copyOf(offset)
    }

    /**
     * State shared by the Compose prompt and the Activity Result chooser callback. A chooser result, including
     * RESULT_CANCELED, is deliberately not treated as delivery confirmation; only the explicit delete action clears it.
     */
    internal class PendingReportState(initialReport: String?) {
        private var pending: String? = initialReport

        fun current(): String? = pending

        fun onChooserLaunched(): String? = pending

        fun onChooserResult(@Suppress("UNUSED_PARAMETER") resultCode: Int): String? = pending

        fun delete() {
            pending = null
        }
    }

    private fun readBoundedText(input: InputStream, maxChars: Int): String {
        val bytes = readBoundedBytes(input, maxChars * 2)
        return String(bytes, Charsets.UTF_8).take(maxChars)
    }

    private fun appendThrowableTree(out: BoundedReport, root: Throwable) {
        val seen = IdentityHashMap<Throwable, Boolean>()
        var current: Throwable? = root
        var depth = 0
        while (current != null && depth < MAX_THROWABLES && seen.put(current, true) == null) {
            out.line("Throwable[$depth]: ${safeIdentifier(current.javaClass.simpleName.ifBlank { current.javaClass.name })}")
            current.stackTrace.take(MAX_FRAMES_PER_THROWABLE).forEachIndexed { index, frame ->
                // File paths are intentionally omitted. Class/method/line are structural code metadata only.
                out.line(
                    "Frame[$depth.$index]: ${safeIdentifier(frame.className.substringAfterLast('.'))}" +
                        "#${safeIdentifier(frame.methodName)}:${frame.lineNumber}",
                )
            }
            if (current.stackTrace.size > MAX_FRAMES_PER_THROWABLE) out.line("Frames: truncated")
            current.suppressed.take(MAX_SUPPRESSED_PER_THROWABLE).forEach { suppressed ->
                if (seen.containsKey(suppressed)) return@forEach
                out.line("Suppressed: ${safeIdentifier(suppressed.javaClass.simpleName.ifBlank { suppressed.javaClass.name })}")
            }
            if (current.suppressed.size > MAX_SUPPRESSED_PER_THROWABLE) out.line("Suppressed: truncated")
            current = current.cause
            depth++
            if (current != null) out.line("Cause:")
        }
        if (current != null) out.line("Throwable tree: truncated")
    }

    private fun safeIdentifier(value: String): String {
        val bounded = value.take(MAX_IDENTIFIER_CHARS)
        val result = StringBuilder(bounded.length)
        bounded.forEach { c ->
            result.append(if (c.isLetterOrDigit() || c in "_.$-/:()[]") c else '_')
        }
        return result.toString()
    }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val file = reportFile(context)
        file.parentFile?.mkdirs()
        file.writeText(format(thread, error, BuildConfig.VERSION_NAME))
    }

    private fun reportFile(context: Context) = File(File(context.filesDir, "crash"), FILE_NAME)

    private class BoundedReport {
        private val builder = StringBuilder(MAX_REPORT_CHARS)

        fun line(value: String = "") {
            append(value)
            append("\n")
        }

        private fun append(value: String) {
            val remaining = MAX_REPORT_CHARS - builder.length
            if (remaining > 0) builder.append(value, 0, minOf(value.length, remaining))
        }

        override fun toString(): String = builder.toString()
    }
}
