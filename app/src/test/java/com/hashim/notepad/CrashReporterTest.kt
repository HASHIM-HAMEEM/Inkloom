package com.hashim.notepad

import android.app.ApplicationExitInfo
import android.content.Context
import android.app.Activity
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Date
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CrashReporterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun removePendingReport() {
        CrashReporter.clear(context)
    }

    @Test
    fun reportContainsStructuralFramesButNeverThrowableMessagesCausesOrSuppressedText() {
        val messageSecret = "NOTE_PRIVATE_7f2a uri=content://private/title bearer=token-secret"
        val causeSecret = "CAUSE_PRIVATE_13c9 path=/data/user/0/com.hashim.notepad/files/note.md"
        val suppressedSecret = "SUPPRESSED_PRIVATE_9b11 https://example.invalid/password" // gitleaks:allow -- synthetic redaction fixture, not a credential
        val error = IllegalStateException(messageSecret)
        val cause = IllegalArgumentException(causeSecret)
        val suppressed = IllegalStateException(suppressedSecret)
        error.initCause(cause)
        error.addSuppressed(suppressed)
        error.stackTrace = arrayOf(
            StackTraceElement("com.hashim.notepad.editor.Editor", "render", "/private/title.txt", 44),
            StackTraceElement("com.hashim.notepad.CrashReporterTest", "reportContainsStructuralFramesButNeverThrowableMessagesCausesOrSuppressedText", null, 45),
        )

        val report = CrashReporter.format(
            thread = Thread.currentThread(),
            error = error,
            versionName = "9.9.9",
            time = Date(0L),
        )

        assertTrue(report.startsWith("NotePad 9.9.9 crash report"))
        assertTrue(report.contains("Throwable[0]: IllegalStateException"))
        assertTrue(report.contains("Cause:"))
        assertTrue(report.contains("Suppressed: IllegalStateException"))
        assertTrue(report.contains("CrashReporterTest"))
        assertFalse(report.contains(messageSecret))
        assertFalse(report.contains(causeSecret))
        assertFalse(report.contains(suppressedSecret))
        assertFalse(report.contains("NOTE_PRIVATE_7f2a"))
        assertFalse(report.contains("/private/title.txt"))
        assertTrue(report.length <= CrashReporter.MAX_REPORT_CHARS)
    }

    @Test
    fun hugeAnrTraceIsReadOnlyToBoundAndNeverCopiedIntoReport() {
        val stream = TrackingInputStream(totalBytes = CrashReporter.MAX_TRACE_INPUT_BYTES * 8) { index ->
            if (index % 2 == 0) 'X'.code.toByte() else '\n'.code.toByte()
        }
        val report = CrashReporter.formatSystemExit(
            reason = ApplicationExitInfo.REASON_ANR,
            status = 17,
            descriptionPresent = true,
            pssKb = 44,
            rssKb = 88,
            importance = 100,
            trace = stream,
            versionName = "9.9.9",
            time = Date(0L),
        )

        assertTrue(report.contains("Description: present (sanitized)"))
        assertTrue(report.contains("ANR trace: present"))
        assertTrue(stream.bytesServed <= CrashReporter.MAX_TRACE_INPUT_BYTES)
        assertTrue(stream.largestRequestedRead <= CrashReporter.MAX_TRACE_INPUT_BYTES)
        assertTrue(report.length <= CrashReporter.MAX_REPORT_CHARS)
    }

    @Test
    fun nativeExitKeepsOnlyDiagnosticCategoriesNotTombstoneSecrets() {
        val secret = "abort /data/user/0/com.hashim.notepad/notes/private-title.txt bearer=credential-123"
        val bytes = ("SIGSEGV\u0000$secret\u0000libpdfium.so\u0000").toByteArray()
        val report = CrashReporter.formatSystemExit(
            reason = ApplicationExitInfo.REASON_CRASH_NATIVE,
            status = 6,
            descriptionPresent = true,
            pssKb = 1,
            rssKb = 2,
            importance = 3,
            trace = ByteArrayInputStream(bytes),
            versionName = "9.9.9",
            time = Date(0L),
        )

        assertTrue(report.contains("Native diagnostics:"))
        assertTrue(report.contains("signal"))
        assertTrue(report.contains("abort"))
        assertTrue(report.contains("native-library"))
        assertFalse(report.contains(secret))
        assertFalse(report.contains("private-title.txt"))
        assertFalse(report.contains("credential-123"))
    }

    @Test
    fun pendingReportReadIsBoundedBeforeReturningToPrompt() {
        val reportFile = context.filesDir.resolve("crash/last-crash.txt")
        reportFile.parentFile?.mkdirs()
        reportFile.writeText("SYNTHETIC_REPORT\n" + "x".repeat(CrashReporter.MAX_REPORT_CHARS * 4))

        val pending = CrashReporter.pendingReport(context)

        assertTrue(pending != null)
        assertTrue(pending!!.length <= CrashReporter.MAX_REPORT_CHARS)
        assertTrue(pending.startsWith("SYNTHETIC_REPORT"))
    }

    @Test
    fun chooserCancellationRetainsReportUntilExplicitDelete() {
        val state = CrashReporter.PendingReportState("sanitized report")

        state.onChooserLaunched()
        state.onChooserResult(Activity.RESULT_CANCELED)

        assertTrue(state.current() == "sanitized report")
        state.delete()
        assertTrue(state.current() == null)
    }

    private class TrackingInputStream(
        private val totalBytes: Int,
        private val byteAt: (Int) -> Byte,
    ) : InputStream() {
        var bytesServed: Int = 0
            private set
        var largestRequestedRead: Int = 0
            private set

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            largestRequestedRead = maxOf(largestRequestedRead, length)
            if (bytesServed >= totalBytes) return -1
            val count = minOf(length, totalBytes - bytesServed)
            repeat(count) { index -> buffer[offset + index] = byteAt(bytesServed + index) }
            bytesServed += count
            return count
        }

        override fun read(): Int = if (bytesServed >= totalBytes) -1 else byteAt(bytesServed++).toInt()
    }
}
