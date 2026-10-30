package com.hashim.notepad

import android.net.Uri
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.os.Parcelable
import android.content.ComponentCallbacks2
import android.view.KeyEvent
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import com.hashim.notepad.ui.NotePadApp
import com.hashim.notepad.ui.NotePadTheme
import com.hashim.notepad.ui.Settings
import com.hashim.notepad.ui.AuthCallbackPolicy
import com.hashim.notepad.audio.AudioRecordingService
import com.hashim.notepad.ink.StylusInputDiagnostics
import com.hashim.notepad.ink.InkSurfaceView
import com.hashim.notepad.ui.trimPreviewCaches
import com.hashim.notepad.pdf.PdfPageSource
import com.hashim.notepad.pdf.PdfiumDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class InboundShare(val uris: List<Uri>, val mimeType: String?)
data class InboundShareEvent(val id: String, val share: InboundShare)
data class InboundViewEvent(val id: String, val uri: Uri)

internal fun shouldHandleInboundEvent(eventId: String?, handledId: String?): Boolean =
    !eventId.isNullOrBlank() && eventId != handledId

internal fun authCallbackFrom(uri: Uri?): Uri? =
    uri?.takeIf { AuthCallbackPolicy.isAuthCallback(it) }

class MainActivity : ComponentActivity() {
    private val launchUri = mutableStateOf<InboundViewEvent?>(null)
    private val launchShare = mutableStateOf<InboundShareEvent?>(null)
    private var handledShareKey: String? = null
    private var handledViewKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AudioRecordingService.cleanupInterruptedFiles(applicationContext)
        if (BuildConfig.DEBUG && intent?.action == "com.hashim.notepad.DUMP_PDF_TEXT") {
            val file = File(intent.getStringExtra("path").orEmpty())
            val page = intent.getIntExtra("page", 0)
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).launch {
                val (text, boxes) = withContext(PdfiumDispatcher.dispatcher) {
                    PdfPageSource(this@MainActivity, file).use { source ->
                        source.text(page) to source.textCharBoxes(page)
                    }
                }
                Log.i("PdfTextDump", "page=$page text=${text.codePoints().toArray().joinToString(" ") { "U+%04X".format(it) }}")
                val codePoints = text.codePoints().toArray()
                boxes.forEachIndexed { index, box ->
                    val codePoint = codePoints.getOrNull(index) ?: return@forEachIndexed
                    Log.i(
                        "PdfTextDump",
                        "char[$index] U+%04X box=%.3f,%.3f,%.3f,%.3f".format(
                            codePoint, box.left, box.top, box.right, box.bottom,
                        ),
                    )
                }
                finish()
            }
            return
        }
        handledShareKey = savedInstanceState?.getString(SHARE_HANDLED_KEY)
        handledViewKey = savedInstanceState?.getString(VIEW_HANDLED_KEY)
        val restoredViewUri = savedInstanceState?.getString(VIEW_URI_KEY)?.let(Uri::parse)
        val restoredViewId = savedInstanceState?.getString(VIEW_EVENT_KEY)
        if (restoredViewUri != null && !restoredViewId.isNullOrBlank()) {
            launchUri.value = InboundViewEvent(restoredViewId, restoredViewUri)
        }
        val incomingView = intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW }
        if (incomingView != null) {
            val key = intent?.getStringExtra(VIEW_EVENT_KEY) ?: restoredViewId ?: UUID.randomUUID().toString()
            intent?.putExtra(VIEW_EVENT_KEY, key)
            if (shouldHandleInboundEvent(key, handledViewKey)) {
                handledViewKey = key
                launchUri.value = InboundViewEvent(key, incomingView)
            }
        }
        val incomingShare = shareFrom(intent)
        if (incomingShare != null) {
            val shareKey = intent?.getStringExtra(SHARE_EVENT_KEY)
            val key = shareKey ?: UUID.randomUUID().toString()
            intent?.putExtra(SHARE_EVENT_KEY, key)
            if (shouldHandleInboundEvent(key, handledShareKey)) {
                handledShareKey = key
                launchShare.value = InboundShareEvent(key, incomingShare)
            }
        }
        if (incomingView != null || incomingShare != null) setIntent(Intent())
        if (launchShare.value == null) {
            val restoredShareId = savedInstanceState?.getString(SHARE_EVENT_KEY)
            val restoredUris = savedInstanceState?.getStringArrayList(SHARE_URIS_KEY).orEmpty().map(Uri::parse)
            if (!restoredShareId.isNullOrBlank() && restoredUris.isNotEmpty()) {
                launchShare.value = InboundShareEvent(restoredShareId, InboundShare(restoredUris, savedInstanceState?.getString(SHARE_MIME_KEY)))
            }
        }
        setContent {
            var mode by remember { mutableStateOf(Settings.themeMode(this)) }
            var dynamic by remember { mutableStateOf(Settings.useDynamicColor(this)) }
            NotePadTheme(mode, dynamic) {
                CrashReportPrompt()
                val uri by launchUri
                val share by launchShare
                val authCallback = authCallbackFrom(uri?.uri)
                val initialPdf = uri?.takeIf { authCallback == null }?.uri
                NotePadApp(
                    initialPdf,
                    authCallback,
                    themeMode = mode,
                    dynamicColor = dynamic,
                    initialShare = share,
                    initialPdfEventId = uri?.id,
                    onShareConsumed = { key -> if (launchShare.value?.id == key) launchShare.value = null },
                    onInboundViewConsumed = { key -> if (launchUri.value?.id == key) launchUri.value = null },
                    onThemeChange = { mode = it; Settings.setThemeMode(this, it) },
                    onDynamicChange = { dynamic = it; Settings.setUseDynamicColor(this, it) })
            }
        }
    }

    private val stableHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val markStable = Runnable { CrashLoopGuard.markStable() }

    override fun onStart() {
        super.onStart()
        CrashLoopGuard.markForeground()
        stableHandler.postDelayed(markStable, CrashLoopPolicy.STABLE_AFTER_MS)
    }

    override fun onStop() {
        stableHandler.removeCallbacks(markStable)
        CrashLoopGuard.markStable()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        // Android reports pressure on the main thread. Evict only decoded/derived render data;
        // source files, strokes, notes, and the existing cache budgets are never discarded.
        trimPreviewCaches(level)
        InkSurfaceView.trimAllImageBitmaps(level)
        super.onTrimMemory(level)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incomingView = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW }
        if (incomingView != null) {
            val key = intent.getStringExtra(VIEW_EVENT_KEY) ?: UUID.randomUUID().toString()
            intent.putExtra(VIEW_EVENT_KEY, key)
            if (shouldHandleInboundEvent(key, handledViewKey)) {
                handledViewKey = key
                launchUri.value = InboundViewEvent(key, incomingView)
            }
        }
        val incomingShare = shareFrom(intent)
        if (incomingShare != null) {
            val key = intent.getStringExtra(SHARE_EVENT_KEY) ?: UUID.randomUUID().toString()
            intent.putExtra(SHARE_EVENT_KEY, key)
            if (shouldHandleInboundEvent(key, handledShareKey)) {
                handledShareKey = key
                launchShare.value = InboundShareEvent(key, incomingShare)
            }
        }
        if (incomingView != null || incomingShare != null) setIntent(Intent())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SHARE_HANDLED_KEY, handledShareKey)
        outState.putString(VIEW_HANDLED_KEY, handledViewKey)
        launchUri.value?.takeUnless { authCallbackFrom(it.uri) != null }?.let {
            outState.putString(VIEW_EVENT_KEY, it.id)
            outState.putString(VIEW_URI_KEY, it.uri.toString())
        }
        launchShare.value?.let {
            outState.putString(SHARE_EVENT_KEY, it.id)
            outState.putStringArrayList(SHARE_URIS_KEY, ArrayList(it.share.uris.map(Uri::toString)))
            outState.putString(SHARE_MIME_KEY, it.share.mimeType)
        }
        super.onSaveInstanceState(outState)
    }

    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (StylusInputDiagnostics.isStylusKey(event) && StylusInputDiagnostics.recordKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun shareFrom(intent: Intent?): InboundShare? {
        if (intent?.action != Intent.ACTION_SEND && intent?.action != Intent.ACTION_SEND_MULTIPLE) return null
        val uris = buildList {
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                val multiple = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                multiple?.let(::addAll)
            } else {
                val single = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM) as? Uri
                }
                single?.let(::add)
            }
            intent.clipData?.let { clip ->
                for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let(::add)
            }
        }.distinct()
        return uris.takeIf { it.isNotEmpty() }?.let { InboundShare(it, intent.type) }
    }

    @Composable
    private fun CrashReportPrompt() {
        val promptState = remember { CrashReporter.PendingReportState(CrashReporter.pendingReport(this)) }
        var report by remember { mutableStateOf(promptState.current()) }
        val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            // A canceled chooser and a returned result are both non-confirmation of delivery. Keep the report.
            promptState.onChooserResult(result.resultCode)
            report = promptState.current()
        }
        val pending = report ?: return
        com.hashim.notepad.ui.AppAlertDialog(
            onDismissRequest = {},
            title = { androidx.compose.material3.Text("NotePad closed unexpectedly") },
            text = {
                androidx.compose.material3.Text(
                    "A sanitized technical report was saved only on this device. It contains " +
                        "app, device, and structural crash details; note contents are not included. " +
                        "Sharing opens the system chooser and nothing is sent automatically. " +
                        "You can delete the local report at any time.",
                )
            },
            confirmButton = {
                com.hashim.notepad.ui.AppTextButton("Share report", onClick = {
                    // Starting or canceling the chooser is not confirmation that a recipient received it.
                    // Keep the local report so a canceled chooser can be retried; deletion is explicit below.
                    promptState.onChooserLaunched()
                    runCatching { shareLauncher.launch(CrashReporter.shareIntent(pending)) }
                        .onFailure { Log.w("CrashReporter", "Could not open share chooser", it) }
                })
            },
            dismissButton = {
                com.hashim.notepad.ui.AppTextButton("Delete report", onClick = {
                    promptState.delete()
                    CrashReporter.clear(this)
                    report = null
                })
            },
        )
    }

    private companion object {
        const val SHARE_HANDLED_KEY = "inbound_share_handled_key"
        const val SHARE_EVENT_KEY = "com.hashim.notepad.extra.SHARE_EVENT_KEY"
        const val SHARE_URIS_KEY = "inbound_share_uris"
        const val SHARE_MIME_KEY = "inbound_share_mime"
        const val VIEW_HANDLED_KEY = "inbound_view_handled_key"
        const val VIEW_EVENT_KEY = "com.hashim.notepad.extra.VIEW_EVENT_KEY"
        const val VIEW_URI_KEY = "inbound_view_uri"
    }
}
