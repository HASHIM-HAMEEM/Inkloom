package com.hashim.notepad.ui

import com.hashim.notepad.pdf.PdfSourceCache

import android.content.Context
import android.graphics.Rect as AndroidRect
import android.os.Build
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemGesturesPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.hashim.notepad.ui.icons.AppIcons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import android.view.MotionEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.audio.AudioPlaybackBar
import com.hashim.notepad.audio.AudioRecorderButton
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PdfMark
import com.hashim.notepad.data.PdfMarkKind
import com.hashim.notepad.data.InkTimestamp
import com.hashim.notepad.audio.AudioTimeline
import com.hashim.notepad.data.displayHeightPt
import com.hashim.notepad.data.displayWidthPt
import com.hashim.notepad.pdf.PdfMarkGeometry
import com.hashim.notepad.pdf.PdfPageSource
import com.hashim.notepad.pdf.PdfPageCoordinates
import com.hashim.notepad.pdf.PdfPasswordVault
import com.hashim.notepad.pdf.PdfTextCache
import com.hashim.notepad.pdf.PdfOcrWorker
import com.hashim.notepad.pdf.OcrModelCatalog
import com.hashim.notepad.pdf.OcrModelDownloadWorker
import com.hashim.notepad.pdf.loadPdfTextLayer
import com.hashim.notepad.pdf.PdfTextRect
import com.hashim.notepad.pdf.PdfGeometryTextLayer
import com.hashim.notepad.pdf.PdfTextSearchHit
import com.hashim.notepad.pdf.PdfWordSnap
import com.hashim.notepad.pdf.TextSelectionRange
import com.hashim.notepad.pdf.PdfSelectionHandle
import com.hashim.notepad.pdf.PdfSelectionGesturePhase
import com.hashim.notepad.pdf.PdfSelectionInputPolicy
import com.hashim.notepad.pdf.PdfSelectionLoadToken
import com.hashim.notepad.pdf.PdfSelectionPointerType
import com.hashim.notepad.pdf.PdfSelectionGestureTracker
import com.hashim.notepad.pdf.PdfSelectionCopyPolicy
import com.hashim.notepad.pdf.PdfiumDispatcher
import com.hashim.notepad.pdf.PdfRenderPriority
import com.hashim.notepad.pdf.pdfRenderRequestPlan
import com.hashim.notepad.pdf.pdfRenderScaleForPriority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

private data class PdfReadSelection(
    val pageId: String,
    val start: Int,
    val end: Int,
    val text: String,
    val rects: List<PdfTextRect>,
    val mark: PdfMark? = null,
    val layer: PdfGeometryTextLayer? = null,
    val ocrWordOnly: Boolean = false,
)

internal data class PdfReadZoomTransform(
    val zoom: Float,
    val panX: Float,
    val panY: Float,
)

internal fun zoomPdfAtFocus(
    currentZoom: Float,
    currentPanX: Float,
    currentPanY: Float,
    previousFocusX: Float,
    previousFocusY: Float,
    currentFocusX: Float,
    currentFocusY: Float,
    requestedZoom: Float,
): PdfReadZoomTransform {
    val nextZoom = requestedZoom.coerceIn(1f, 4f)
    if (nextZoom == 1f) return PdfReadZoomTransform(1f, 0f, 0f)
    val zoomFactor = nextZoom / currentZoom.coerceAtLeast(1f)
    return PdfReadZoomTransform(
        zoom = nextZoom,
        panX = currentFocusX - (previousFocusX - currentPanX) * zoomFactor,
        panY = currentFocusY - (previousFocusY - currentPanY) * zoomFactor,
    )
}

internal fun clampPdfReadZoomTransform(
    transform: PdfReadZoomTransform,
    viewportWidth: Float,
    viewportHeight: Float,
): PdfReadZoomTransform {
    val zoom = transform.zoom.coerceIn(1f, 4f)
    if (zoom == 1f) return PdfReadZoomTransform(1f, 0f, 0f)
    if (viewportWidth <= 0f || viewportHeight <= 0f) return transform.copy(zoom = zoom)
    return transform.copy(
        zoom = zoom,
        panX = transform.panX.coerceIn(viewportWidth * (1f - zoom), 0f),
        panY = transform.panY.coerceIn(viewportHeight * (1f - zoom), 0f),
    )
}

internal fun firstPdfTextSearchHitOnPage(
    hits: List<PdfTextSearchHit>,
    pageId: String,
): PdfTextSearchHit? = hits.firstOrNull { it.pageId == pageId }

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
fun PdfReadScreen(
    repo: NotePadRepository,
    notebookId: String,
    startPageId: String,
    onBack: () -> Unit,
    onWrite: (String) -> Unit,
    onOpenSideBySide: ((String, String) -> Unit)? = null,
    initialSearchQuery: String? = null,
    onInitialSearchApplied: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val selectionAccent = NotePadTheme.tokens.accent
    val reducedMotion = remember {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
    val notebooks by repo.notebooks().collectAsState(initial = emptyList())
    val notebook = notebooks.firstOrNull { it.id == notebookId }
    val pages by repo.pages(notebookId).collectAsState(initial = emptyList())
    val marks by repo.pdfMarks(notebookId).collectAsState(initial = emptyList())
    val initialIndex = pages.indexOfFirst { it.id == startPageId }.coerceAtLeast(0)
    val listState = rememberLazyListState()
    val pageIds = remember(pages) { pages.map { it.id } }
    val latestPageIds = rememberUpdatedState(pageIds)
    val anchorCoordinator = remember(notebookId) { PdfReadAnchorCoordinator() }
    val scope = rememberCoroutineScope()
    val preferences = remember(context) { context.getSharedPreferences("notepad", Context.MODE_PRIVATE) }
    var fitPage by remember(notebookId) {
        mutableStateOf(preferences.getBoolean("pdf_fit_page_$notebookId", false))
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var chromeVisible by remember { mutableStateOf(true) }
    // Layout settling right after open can report a scroll; never let that eat the user's first tap.
    val openedAt = remember { System.currentTimeMillis() }
    var showMenu by remember { mutableStateOf(false) }
    var scrubValue by remember { mutableFloatStateOf(initialIndex.toFloat()) }
    var scrubbing by remember { mutableStateOf(false) }
    var backPage by remember { mutableStateOf<Int?>(null) }
    var sidebarOpen by remember { mutableStateOf(false) }
    var sidebarTab by rememberSaveable { mutableStateOf(PageSidebarTab.PAGES) }
    var selectedAudioRecordingId by rememberSaveable(notebookId) { mutableStateOf<String?>(null) }
    var audioPlaybackPositionMs by remember { mutableStateOf<Long?>(null) }
    var audioPlaybackTimestamps by remember { mutableStateOf(emptyList<InkTimestamp>()) }
    var requestedAudioSeekMs by remember { mutableStateOf<Long?>(null) }
    var currentHit by remember { mutableStateOf<PdfTextSearchHit?>(null) }
    var searchResults by remember { mutableStateOf(emptyList<PdfTextSearchHit>()) }
    var searchHitIndex by remember { mutableIntStateOf(-1) }
    var selection by remember { mutableStateOf<PdfReadSelection?>(null) }
    var draggingSelectionHandle by remember { mutableStateOf(false) }
    var selectionMagnifierPoint by remember { mutableStateOf<Offset?>(null) }
    val selectionLoadToken = remember { PdfSelectionLoadToken() }
    var selectionPointerType by remember { mutableStateOf(PdfSelectionPointerType.UNKNOWN) }
    var selectionGesturePhase by remember { mutableStateOf(PdfSelectionGesturePhase.IDLE) }
    var textHighlightingMode by rememberSaveable(notebookId) { mutableStateOf(false) }
    val selectionState = rememberUpdatedState(selection)
    var searchQuery by remember { mutableStateOf("") }
    val ocrWorkName = PdfOcrWorker.uniqueWorkName(notebookId)
    val ocrWorkManager = remember(context) { androidx.work.WorkManager.getInstance(context) }
    val ocrWorkInfosOrNull by ocrWorkManager.getWorkInfosForUniqueWorkFlow(ocrWorkName).collectAsState(initial = null)
    val ocrWorkInfos = ocrWorkInfosOrNull ?: emptyList()
    val ocrWorkInfo = ocrWorkInfos.firstOrNull { !it.state.isFinished }
    val ocrProgress = ocrWorkInfo?.progress?.getInt(PdfOcrWorker.KEY_COMPLETED, 0) ?: 0
    val ocrTotal = ocrWorkInfo?.progress?.getInt(PdfOcrWorker.KEY_TOTAL, 0) ?: 0
    var hasObservedOcrWork by remember(notebookId) { mutableStateOf(false) }
    var handledOcrWorkIds by remember(notebookId) { mutableStateOf(emptySet<String>()) }
    val optionalOcrModel = OcrModelCatalog.optionalCodeFor(notebook?.language ?: "ar")
    val modelWorkName = optionalOcrModel?.let { "ocr-model-$it" } ?: "ocr-model-none"
    val modelWorkInfos by ocrWorkManager.getWorkInfosForUniqueWorkFlow(modelWorkName).collectAsState(initial = emptyList())
    val modelWorkInfo = modelWorkInfos.firstOrNull { !it.state.isFinished }
    val modelFile = optionalOcrModel?.let { java.io.File(context.filesDir, "tessdata/$it.traineddata") }
    var optionalModelVerified by remember(optionalOcrModel) { mutableStateOf(false) }
    LaunchedEffect(optionalOcrModel, modelWorkInfos) {
        optionalModelVerified = optionalOcrModel?.let { code ->
            withContext(kotlinx.coroutines.Dispatchers.IO) { OcrModelCatalog.isAvailable(context, code) }
        } ?: true
    }
    val optionalModelMissing = optionalOcrModel != null &&
        optionalOcrModel !in OcrModelCatalog.bundledModels && !optionalModelVerified
    var selectedMarkColor by remember { mutableIntStateOf(0x66FFF176) }
    var noteDialog by remember { mutableStateOf(false) }
    var noteDraft by remember { mutableStateOf("") }
    val snackbarHost = remember { androidx.compose.material3.SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    var pageTextSelectionLoading by remember { mutableStateOf(false) }
    var ocrResultSummary by remember { mutableStateOf<String?>(null) }
    var ocrResultText by remember { mutableStateOf("") }
    var showOcrResult by remember { mutableStateOf(false) }
    var showOcrStatus by remember(notebookId) { mutableStateOf(false) }
    var latestOcrStatus by remember(notebookId) { mutableStateOf<com.hashim.notepad.pdf.PdfOcrStatus?>(null) }
    val activeOcrStatus = ocrWorkInfo?.let(com.hashim.notepad.pdf.PdfOcrStatusCodec::fromWorkInfo)
    val displayedOcrStatus = activeOcrStatus ?: latestOcrStatus
    fun closeSelection() {
        selectionLoadToken.invalidate()
        selectionMagnifierPoint = null
        selection = null
    }
    fun toggleSidebar(tab: PageSidebarTab) {
        val next = sidebarOpenState(PageSidebarOpenState(sidebarOpen, sidebarTab), tab)
        sidebarOpen = next.open
        sidebarTab = next.tab
        chromeVisible = true
    }
    LaunchedEffect(ocrWorkInfosOrNull) {
        // Wait for WorkManager's first real emission; the placeholder must not mark anything handled,
        // otherwise the previous session's finished job pops the result sheet on every open.
        if (ocrWorkInfosOrNull == null) return@LaunchedEffect
        if (!hasObservedOcrWork) {
            handledOcrWorkIds = ocrWorkInfos.map { it.id.toString() }.toSet()
            hasObservedOcrWork = true
            return@LaunchedEffect
        }
        val finishedWork = ocrWorkInfos.firstOrNull {
            it.state.isFinished && it.id.toString() !in handledOcrWorkIds
        } ?: return@LaunchedEffect
        handledOcrWorkIds = handledOcrWorkIds + finishedWork.id.toString()
        latestOcrStatus = com.hashim.notepad.pdf.PdfOcrStatusCodec.fromWorkInfo(finishedWork)
        if (finishedWork.outputData.getBoolean(PdfOcrWorker.KEY_AUTOMATIC, false)) {
            if (finishedWork.outputData.getInt(PdfOcrWorker.KEY_RECOGNIZED_WORDS, 0) > 0) {
                snackbarHost.showSnackbar("Scanned pages are now searchable")
            }
            return@LaunchedEffect
        }
        val message = if (finishedWork.state == androidx.work.WorkInfo.State.SUCCEEDED) {
            val count = finishedWork.outputData.getInt(PdfOcrWorker.KEY_RECOGNIZED_WORDS, 0)
            val pageCount = finishedWork.outputData.getInt(PdfOcrWorker.KEY_RECOGNIZED_PAGES, 0)
            if (count > 0) {
                val summary = "Recognized $count words on $pageCount pages"
                val info = listState.layoutInfo
                val visibleIndex = info.visibleItemsInfo.maxByOrNull {
                    minOf(it.offset + it.size, info.viewportEndOffset) - maxOf(it.offset, info.viewportStartOffset)
                }?.index ?: initialIndex
                val current = pages.getOrNull(visibleIndex)
                ocrResultText = if (current != null) {
                    val asset = current.assetId?.let { repo.asset(it) }
                    if (asset != null) {
                        ocrWordsAsText(repo.ocrWords(current.id, asset.sha256, current.pdfPageIndex ?: visibleIndex))
                    } else ""
                } else ""
                ocrResultSummary = summary
                showOcrResult = true
                summary
            } else if (latestOcrStatus?.preservedPages?.isNotEmpty() == true) {
                showOcrStatus = true
                "Kept the existing text layer. The retry did not replace it."
            } else "No text found on these pages. Scanned pages must be sharp and upright; try re-importing at higher quality."
        } else if (finishedWork.state == androidx.work.WorkInfo.State.CANCELLED) {
            "Recognition canceled. Completed pages were kept."
        } else {
            finishedWork.outputData.getString(PdfOcrWorker.KEY_ERROR)
                ?.takeIf(String::isNotBlank)
                ?: "Recognition failed. Check the app log for details."
        }
        snackbarHost.showSnackbar(message)
    }
    val clipboard = LocalClipboardManager.current
    if (showOcrResult) {
        AppSheet(onDismissRequest = { showOcrResult = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Text recognized", style = MaterialTheme.typography.titleLarge)
                Text(
                    (ocrResultSummary ?: "") + ". The text is now searchable (search icon) and selectable on the page — long-press a word to select it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NotePadTheme.tokens.ink2,
                )
                latestOcrStatus?.takeIf { it.hasQualityWarning || it.preservedPages.isNotEmpty() }?.let { status ->
                    PdfOcrStatusBanner(status, onRetry = { showOcrResult = false; showOcrStatus = true })
                }
                Hairline()
                Text("This page", style = MaterialTheme.typography.labelLarge, color = NotePadTheme.tokens.ink2)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        ocrResultText.ifBlank { "No text was recognized on the page you are viewing." },
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    )
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTextButton("Copy text", onClick = {
                        clipboard.setText(AnnotatedString(ocrResultText))
                        if (PdfSelectionCopyPolicy.shouldShowAppFeedback(Build.VERSION.SDK_INT)) {
                            scope.launch { snackbarHost.showSnackbar("Copied") }
                        }
                    }, enabled = ocrResultText.isNotBlank())
                    AppTextButton("Search document", onClick = { showOcrResult = false; toggleSidebar(PageSidebarTab.SEARCH) })
                    AppTextButton("Done", onClick = { showOcrResult = false })
                }
            }
        }
    }
    fun recordSavedMark(mark: com.hashim.notepad.data.PdfMark) {
        scope.launch {
            val recording = repo.activeAudioRecording(notebookId) ?: return@launch
            val recordingElapsed = (System.currentTimeMillis() - recording.startedAt).coerceAtLeast(0)
            val pauses = AudioTimeline.pausesFromMarkers(repo.audioMarkers(recording.id))
            repo.addInkTimestamp(
                recording.id,
                mark.pageId,
                "mark",
                mark.id,
                AudioTimeline.audioPositionAt(recordingElapsed, pauses),
            )
        }
    }
    val currentIndex by remember(listState, pages) {
        derivedStateOf {
            val info = listState.layoutInfo
            info.visibleItemsInfo.maxByOrNull {
                minOf(it.offset + it.size, info.viewportEndOffset) - maxOf(it.offset, info.viewportStartOffset)
            }?.index ?: initialIndex
        }
    }
    val currentPageId = pages.getOrNull(currentIndex)?.id
    val latestPages = rememberUpdatedState(pages)
    val latestCurrentIndex = rememberUpdatedState(currentIndex)
    fun pageStillAtIndex(page: Page, index: Int): Boolean =
        latestPages.value.getOrNull(index)?.id == page.id
    fun pageIsCurrent(page: Page, index: Int): Boolean =
        latestCurrentIndex.value == index && pageStillAtIndex(page, index)
    LaunchedEffect(notebookId, startPageId, pageIds) {
        anchorCoordinator.setNavigationIntent(notebookId, startPageId)
        anchorCoordinator.reconcile(pageIds)?.let { scroll ->
            listState.scrollToItem(scroll.index, scroll.offset)
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                anchorCoordinator.observe(latestPageIds.value, index, offset)
            }
    }
    LaunchedEffect(currentIndex, pages) {
        if (pages.isEmpty() || currentIndex !in pages.indices) return@LaunchedEffect
        delay(350)
        repo.setReadingPosition(notebookId, currentIndex)
    }
    LaunchedEffect(currentIndex, currentPageId) {
        if (!scrubbing) scrubValue = currentIndex.toFloat()
        if (selection?.pageId != currentPageId) closeSelection()
    }
    LaunchedEffect(backPage) {
        if (backPage != null) {
            delay(6000)
            backPage = null
        }
    }
    fun showSearchHit(index: Int) {
        if (index !in searchResults.indices) return
        val hit = searchResults[index]
        searchHitIndex = index
        currentHit = hit
        val target = pages.indexOfFirst { it.id == hit.pageId }.coerceAtLeast(0)
        if (kotlin.math.abs(target - currentIndex) > 3) backPage = currentIndex
        scope.launch { listState.animateScrollToItem(target) }
    }
    fun acceptSearchResults(hits: List<PdfTextSearchHit>) {
        searchResults = hits
        if (!initialSearchQuery.isNullOrBlank()) {
            val targetHit = firstPdfTextSearchHitOnPage(hits, startPageId)
            if (targetHit == null) {
                currentHit = null
                searchHitIndex = -1
            } else {
                val targetIndex = hits.indexOf(targetHit)
                if (searchHitIndex != targetIndex || currentHit != targetHit) {
                    showSearchHit(targetIndex)
                }
            }
        } else if (hits.isEmpty()) {
            currentHit = null
            searchHitIndex = -1
        } else if (searchHitIndex < 0) {
            val hit = hits.first()
            searchHitIndex = 0
            currentHit = hit
            val target = pages.indexOfFirst { it.id == hit.pageId }.coerceAtLeast(0)
            if (kotlin.math.abs(target - currentIndex) > 3) backPage = currentIndex
            scope.launch { listState.animateScrollToItem(target) }
        }
    }
    LaunchedEffect(initialSearchQuery, startPageId, pages) {
        val query = initialSearchQuery?.takeIf(String::isNotBlank) ?: return@LaunchedEffect
        if (pages.none { it.id == startPageId }) return@LaunchedEffect
        searchQuery = query
        currentHit = null
        searchHitIndex = -1
        searchResults = emptyList()
        listState.scrollToItem(initialIndex.coerceIn(pages.indices))
        val initialMarks = repo.pdfMarks(notebookId).first()
        val hits = try {
            searchPageSidebar(
                context = context,
                repo = repo,
                assetId = pages.firstOrNull()?.assetId,
                pages = pages,
                marks = initialMarks,
                query = query,
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        searchResults = hits
        firstPdfTextSearchHitOnPage(hits, startPageId)?.let { hit ->
            showSearchHit(hits.indexOf(hit))
        }
        onInitialSearchApplied(query)
    }
    fun enqueueOcr(pageId: String?) {
        val data = androidx.work.Data.Builder().putString(PdfOcrWorker.KEY_NOTEBOOK_ID, notebookId)
            .putBoolean(PdfOcrWorker.KEY_FORCE_RECOGNITION, true)
            .putBoolean(PdfOcrWorker.KEY_MANUAL_REPAIR, true)
        pageId?.let { data.putString(PdfOcrWorker.KEY_PAGE_ID, it) }
        val request = androidx.work.OneTimeWorkRequestBuilder<PdfOcrWorker>()
            .setInputData(data.build())
            .build()
        android.util.Log.i(
            "PdfOcrRequest",
            "Replacing unique work=$ocrWorkName activeId=${ocrWorkInfo?.id} activeState=${ocrWorkInfo?.state}; OCR request has no network/charging constraints",
        )
        ocrWorkManager.enqueueUniqueWork(ocrWorkName, androidx.work.ExistingWorkPolicy.REPLACE, request)
    }

    if (showOcrStatus) {
        AppSheet(onDismissRequest = { showOcrStatus = false }) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("On-device recognition", style = MaterialTheme.typography.titleLarge)
                displayedOcrStatus?.let { status ->
                    PdfOcrStatusBanner(
                        status,
                        onRetry = {
                            val visiblePage = pages.getOrNull(currentIndex)?.id
                            val retryPage = visiblePage?.takeIf { it in status.lowConfidencePages }
                                ?: status.lowConfidencePages.firstOrNull() ?: visiblePage
                            if (retryPage != null) enqueueOcr(retryPage)
                        },
                        onCancel = { ocrWorkManager.cancelUniqueWork(ocrWorkName) },
                    )
                } ?: Text("Choose Recognize this page from More to start.", color = NotePadTheme.tokens.ink2)
                Text("Recognition confidence is not an accuracy score. Check important copied passages against the page.",
                    style = MaterialTheme.typography.bodySmall, color = NotePadTheme.tokens.ink2)
                AppTextButton("Done", onClick = { showOcrStatus = false })
            }
        }
    }

    fun copySelectionText(text: String) {
        val copyable = PdfSelectionCopyPolicy.copyableText(text)
        if (copyable == null) {
            scope.launch { snackbarHost.showSnackbar("Nothing to copy") }
            return
        }
        clipboard.setText(AnnotatedString(copyable))
        // API 33+ already gives clipboard feedback. Keep the app snackbar only for older Android.
        if (PdfSelectionCopyPolicy.shouldShowAppFeedback(Build.VERSION.SDK_INT)) {
            scope.launch { snackbarHost.showSnackbar("Copied") }
        }
        closeSelection()
    }

    fun requestPageTextSelection() {
        if (pageTextSelectionLoading) return
        val requestedIndex = currentIndex
        val page = pages.getOrNull(requestedIndex) ?: return
        closeSelection()
        pageTextSelectionLoading = true
        showMenu = false
        chromeVisible = true
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        val requestToken = selectionLoadToken.begin()
        scope.launch {
            try {
                val found = try {
                    loadPdfPageSelection(context, repo, page, requestedIndex, notebook?.language)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.util.Log.w("PdfSelection", "Unable to load page text", error)
                    null
                }
                if (selectionLoadToken.isCurrent(requestToken) && pageIsCurrent(page, requestedIndex)) {
                    val text = found?.text.orEmpty()
                    if (found != null && PdfSelectionCopyPolicy.copyableText(text) != null) {
                        selection = found
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else {
                        snackbarHost.showSnackbar(PdfSelectionCopyPolicy.pageSelectionFeedback(false))
                    }
                }
            } finally {
                pageTextSelectionLoading = false
            }
        }
    }

        BoxWithConstraints(Modifier.fillMaxSize().background(NotePadTheme.tokens.bg)) {
        val tabletWidth = maxWidth >= 840.dp
        LaunchedEffect(initialSearchQuery, tabletWidth) {
            if (!initialSearchQuery.isNullOrBlank() && tabletWidth) {
                sidebarTab = PageSidebarTab.SEARCH
                sidebarOpen = true
            }
        }
        val dockedSidebar = maxWidth >= 840.dp && sidebarOpen
        val sidebarWidth = if (dockedSidebar) 300.dp else 0.dp
        val pageWidth = maxWidth - sidebarWidth - 32.dp
        val compactBar = maxWidth < 600.dp
        val density = LocalDensity.current
        val pagePaper = NotePadTheme.tokens.page
        val bookmarkColor = NotePadTheme.tokens.accent
        LaunchedEffect(listState, pages, pageWidth, maxHeight, fitPage, zoom, pagePaper, bookmarkColor) {
            suspend fun schedulePdfRenderPlan(
                visible: Set<Int>,
                current: Int,
                maxPrefetchPages: Int,
            ) {
                if (visible.isEmpty() || current !in pages.indices) return
                pdfRenderRequestPlan(
                    pageCount = pages.size,
                    currentIndex = current,
                    visibleIndices = visible,
                    maxPrefetchPages = maxPrefetchPages,
                ).forEach { request ->
                    val page = pages[request.pageIndex]
                    val displayWidth = if (fitPage) {
                        minOf(pageWidth, maxHeight * page.displayWidthPt / page.displayHeightPt)
                    } else {
                        pageWidth
                    }
                    val renderScale = pdfRenderScaleForPriority(request.priority, zoom)
                    val widthPx = with(density) { (displayWidth * renderScale).roundToPx() }
                    precomposeReadPage(
                        context,
                        repo,
                        page,
                        widthPx,
                        pagePaper,
                        bookmarkColor,
                        request.priority,
                    )
                }
            }

            // Observe both scroll state and visible indices. LazyColumn can move through several
            // pages while isScrollInProgress remains true; sharp work must be scheduled for each
            // viewport, not deferred until the final idle transition.
            snapshotFlow {
                val layout = listState.layoutInfo
                val visible = layout.visibleItemsInfo
                    .map { it.index }
                    .filter { it in pages.indices }
                    .toSet()
                val current = layout.visibleItemsInfo.maxByOrNull {
                    minOf(it.offset + it.size, layout.viewportEndOffset) -
                        maxOf(it.offset, layout.viewportStartOffset)
                }?.index ?: -1
                Triple(listState.isScrollInProgress, current, visible)
            }
                .distinctUntilChanged()
                .collect { (scrolling, current, visible) ->
                    if (scrolling) {
                        // The bar hides only when the reader scrolls, never on a timer, so the
                        // first tap on an icon always lands on a visible, enabled control.
                        if (!scrubbing && selection == null && System.currentTimeMillis() - openedAt > 800) chromeVisible = false
                        // Visible work is deliberately the only movement-time work. This keeps
                        // the sharp queue responsive; bounded neighbor warm-up happens at idle.
                        schedulePdfRenderPlan(visible, current, maxPrefetchPages = 0)
                    } else {
                        delay(150)
                        // A new scroll can begin during the settling delay. In that case the
                        // movement branch will schedule the latest viewport instead.
                        if (!listState.isScrollInProgress) {
                            schedulePdfRenderPlan(visible, current, maxPrefetchPages = 2)
                        }
                    }
                }
        }
        val pageTransform = if (zoom != 1f || panX != 0f || panY != 0f) {
            Modifier.graphicsLayer {
                val bounded = clampPdfReadZoomTransform(
                    PdfReadZoomTransform(zoom, panX, panY),
                    size.width,
                    size.height,
                )
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = bounded.zoom
                scaleY = bounded.zoom
                translationX = bounded.panX
                translationY = bounded.panY
            }
        } else {
            Modifier
        }
        LazyColumn(
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.testTag("pdf-read-list").fillMaxSize().padding(start = sidebarWidth).clipToBounds().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointers = event.changes.filter { it.pressed }
                        if (pointers.size >= 2) {
                            val first = pointers[0]
                            val second = pointers[1]
                            val previousCenter = (first.previousPosition + second.previousPosition) * 0.5f
                            val currentCenter = (first.position + second.position) * 0.5f
                            val previousDistance = (first.previousPosition - second.previousPosition).getDistance().coerceAtLeast(1f)
                            val currentDistance = (first.position - second.position).getDistance()
                            val transform = zoomPdfAtFocus(
                                currentZoom = zoom,
                                currentPanX = panX,
                                currentPanY = panY,
                                previousFocusX = previousCenter.x,
                                previousFocusY = previousCenter.y,
                                currentFocusX = currentCenter.x,
                                currentFocusY = currentCenter.y,
                                requestedZoom = zoom * currentDistance / previousDistance,
                            )
                            val bounded = clampPdfReadZoomTransform(
                                transform,
                                size.width.toFloat(),
                                size.height.toFloat(),
                            )
                            zoom = bounded.zoom
                            panX = bounded.panX
                            panY = bounded.panY
                            pointers.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }.then(pageTransform),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 84.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                pages,
                key = { _, page -> page.id },
                contentType = { _, _ -> "pdf-page" },
            ) { index, page ->
                var pageCoordinates by remember(page.id) { mutableStateOf<LayoutCoordinates?>(null) }
                val gestureTracker = remember(page.id) {
                    PdfSelectionGestureTracker(
                        holdTimeoutMs = android.view.ViewConfiguration.getLongPressTimeout().toLong(),
                        touchSlopPx = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat(),
                    )
                }
                val pageDescription = androidx.compose.ui.res.stringResource(
                    com.hashim.notepad.R.string.accessibility_pdf_page, index + 1, pages.size,
                )
                Box(
                    Modifier.width(
                        if (fitPage) minOf(pageWidth, maxHeight * page.displayWidthPt / page.displayHeightPt) else pageWidth,
                    ).aspectRatio(page.displayWidthPt / page.displayHeightPt)
                        .testTag("pdf-read-page-${page.id}")
                        .semantics(mergeDescendants = true) {
                            contentDescription = pageDescription
                            onClick(label = "Show or hide reader controls") {
                                chromeVisible = !chromeVisible
                                true
                            }
                        }
                        .clip(RoundedCornerShape(4.dp))
                        .onGloballyPositioned { pageCoordinates = it }
                        .pointerInput(page.id, page.rotation, marks, notebook?.language, textHighlightingMode) {
                            if (textHighlightingMode) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!PdfSelectionInputPolicy.acceptsDirectSelection(gestureTracker.pointerType)) {
                                        return@awaitEachGesture
                                    }
                                    val coordinates = pageCoordinates?.takeIf { it.isAttached } ?: return@awaitEachGesture
                                    val directToken = selectionLoadToken.begin()
                                    selection = null
                                    down.consume()
                                    var latestPoint = down.position
                                    var gestureSelection: PdfReadSelection? = null
                                    var movingHandle: PdfSelectionHandle? = null
                                    var fixedAnchor = 0

                                    fun updateSelectionAt(point: Offset) {
                                        val current = gestureSelection ?: return
                                        val layer = current.layer ?: return
                                        if (!coordinates.isAttached || !selectionLoadToken.isCurrent(directToken)) return
                                        val textPoint = pagePointForText(point, coordinates, page)
                                        val toleranceY = page.displayHeightPt * 12f / coordinates.size.height
                                        val targetOffset = layer.nearestBoundaryOffset(textPoint.x, textPoint.y, toleranceY) ?: return
                                        if (movingHandle == null) {
                                            when {
                                                targetOffset > current.end -> {
                                                    movingHandle = PdfSelectionHandle.END
                                                    fixedAnchor = current.start
                                                }
                                                targetOffset < current.start -> {
                                                    movingHandle = PdfSelectionHandle.START
                                                    fixedAnchor = current.end
                                                }
                                            }
                                        }
                                        val handle = movingHandle
                                        val range = if (handle == null) null else if (current.ocrWordOnly) {
                                            PdfWordSnap.ocrWordBoundary(
                                                layer = layer, x = textPoint.x, y = textPoint.y,
                                                toleranceX = page.displayWidthPt * 4f / coordinates.size.width,
                                                toleranceY = toleranceY, handle = handle,
                                                anchorOffset = fixedAnchor,
                                                locale = Locale.forLanguageTag(notebook?.language ?: "und"),
                                            )
                                        } else {
                                            PdfWordSnap.rangeForHandle(fixedAnchor, targetOffset, handle)
                                        }
                                        val next = if (range == null) current else current.copy(
                                            start = range.start, end = range.end,
                                            text = layer.text.substring(range.start, range.end),
                                            rects = layer.rectsForRange(range.start, range.end),
                                        )
                                        gestureSelection = next
                                        selection = next
                                        chromeVisible = true
                                    }

                                    scope.launch {
                                        val found = try {
                                            loadPdfSelectionAt(
                                                context, repo, page, index, coordinates,
                                                down.position, notebook?.language,
                                            )
                                        } catch (error: kotlinx.coroutines.CancellationException) {
                                            throw error
                                        } catch (error: Exception) {
                                            android.util.Log.w("PdfSelection", "Unable to load selection geometry", error)
                                            null
                                        }
                                        if (found != null && selectionLoadToken.isCurrent(directToken) &&
                                            coordinates.isAttached && pageStillAtIndex(page, index)
                                        ) {
                                            gestureSelection = found
                                            // Retain the latest endpoint even when the first text-layer load finishes after release.
                                            updateSelectionAt(latestPoint)
                                        }
                                    }
                                    do {
                                        val event = awaitPointerEvent()
                                        if (event.changes.count { it.pressed } >= 2) {
                                            selectionLoadToken.invalidate()
                                            selectionGesturePhase = PdfSelectionGesturePhase.CANCELED
                                            selection = null
                                            return@awaitEachGesture
                                        }
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        latestPoint = change.position
                                        if (!selectionLoadToken.isCurrent(directToken) || !pageStillAtIndex(page, index)) {
                                            selectionLoadToken.invalidate()
                                            selection = null
                                            return@awaitEachGesture
                                        }
                                        updateSelectionAt(latestPoint)
                                        change.consume()
                                    } while (event.changes.any { it.pressed })
                                }
                            } else {
                                var localPhase = PdfSelectionGesturePhase.PRESSED
                                var latestPoint = Offset.Zero
                                var holdPoint = Offset.Zero
                                var gestureSelection: PdfReadSelection? = null
                                var movingHandle: PdfSelectionHandle? = null
                                var fixedAnchor = 0
                                var loadToken = 0L

                                fun updateSelectionAt(point: Offset) {
                                    val current = gestureSelection ?: return
                                    val layer = current.layer ?: return
                                    val coordinates = pageCoordinates?.takeIf { it.isAttached } ?: return
                                    if (!selectionLoadToken.isCurrent(loadToken)) return
                                    val textPoint = pagePointForText(point, coordinates, page)
                                    val toleranceY = page.displayHeightPt * 12f / coordinates.size.height
                                    val targetOffset = layer.nearestBoundaryOffset(textPoint.x, textPoint.y, toleranceY) ?: return
                                    if (movingHandle == null) {
                                        when {
                                            targetOffset > current.end -> {
                                                movingHandle = PdfSelectionHandle.END
                                                fixedAnchor = current.start
                                            }
                                            targetOffset < current.start -> {
                                                movingHandle = PdfSelectionHandle.START
                                                fixedAnchor = current.end
                                            }
                                        }
                                    }
                                    val handle = movingHandle
                                    val range = if (handle == null) {
                                        if (targetOffset in current.start..current.end) {
                                            TextSelectionRange(current.start, current.end)
                                        } else {
                                            null
                                        }
                                    } else if (current.ocrWordOnly) {
                                        PdfWordSnap.ocrWordBoundary(
                                            layer = layer, x = textPoint.x, y = textPoint.y,
                                            toleranceX = page.displayWidthPt * 4f / coordinates.size.width,
                                            toleranceY = toleranceY, handle = handle,
                                            anchorOffset = fixedAnchor,
                                            locale = Locale.forLanguageTag(notebook?.language ?: "und"),
                                        )
                                    } else {
                                        PdfWordSnap.rangeForHandle(fixedAnchor, targetOffset, handle)
                                    }
                                    val next = if (range == null) current else current.copy(
                                        start = range.start, end = range.end,
                                        text = layer.text.substring(range.start, range.end),
                                        rects = layer.rectsForRange(range.start, range.end),
                                    )
                                    gestureSelection = next
                                    selection = next
                                    chromeVisible = true
                                }

                                fun handleTap(point: Offset) {
                                    selectionLoadToken.invalidate()
                                    gestureSelection = null
                                    localPhase = PdfSelectionGesturePhase.TAP
                                    selectionGesturePhase = localPhase
                                    val coordinates = pageCoordinates?.takeIf { it.isAttached } ?: return
                                    val textPoint = pagePointForText(point, coordinates, page)
                                    val mark = marks.firstOrNull { item ->
                                        item.pageId == page.id && PdfWordSnap.topLeftRects(item.quads, page.heightPt).any {
                                            textPoint.x in it.left..it.right && textPoint.y in it.top..it.bottom
                                        }
                                    }
                                    // A normal tap outside an active selection dismisses it instead of
                                    // unexpectedly toggling reader chrome beneath the action bar.
                                    if (selection != null && mark == null) {
                                        closeSelection()
                                        chromeVisible = true
                                        return
                                    }
                                    chromeVisible = !chromeVisible
                                    val audioItem = mark?.let { selected ->
                                        audioPlaybackTimestamps.firstOrNull { it.itemKind == "mark" && it.itemKey == selected.id }
                                    }
                                    if (audioItem != null) requestedAudioSeekMs = audioItem.timeMs
                                    if (mark != null) {
                                        selectionLoadToken.begin()
                                        selection = PdfReadSelection(
                                            page.id, mark.charStart ?: 0, mark.charEnd ?: 0, mark.text,
                                            PdfWordSnap.topLeftRects(mark.quads, page.heightPt), mark,
                                        )
                                        chromeVisible = true
                                    } else if (PdfSelectionInputPolicy.entersWritingOnTap(
                                            gestureTracker.pointerType, localPhase,
                                            selection != null, textHighlightingMode,
                                        )) {
                                        onWrite(page.id)
                                    }
                                }

                                awaitPdfHoldSelectionInput(
                                    tracker = gestureTracker,
                                    onPress = {
                                        // Keep late geometry after normal release only until the
                                        // next real page interaction, including a short tap.
                                        selectionLoadToken.invalidate()
                                        gestureSelection = null
                                    },
                                    onTap = ::handleTap,
                                    onHold = { point ->
                                        latestPoint = point
                                        holdPoint = point
                                        localPhase = PdfSelectionGesturePhase.HELD
                                        selectionGesturePhase = localPhase
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        val requestToken = selectionLoadToken.begin()
                                        loadToken = requestToken
                                        gestureSelection = null
                                        movingHandle = null
                                        fixedAnchor = 0
                                        scope.launch {
                                            val coordinates = pageCoordinates?.takeIf { it.isAttached } ?: return@launch
                                            val found = try {
                                                loadPdfSelectionAt(
                                                    context, repo, page, index, coordinates,
                                                    point, notebook?.language,
                                                )
                                            } catch (error: kotlinx.coroutines.CancellationException) {
                                                throw error
                                            } catch (error: Exception) {
                                                android.util.Log.w("PdfSelection", "Unable to load selection geometry", error)
                                                null
                                            }
                                            if (found != null && selectionLoadToken.isCurrent(requestToken) &&
                                                coordinates.isAttached && pageStillAtIndex(page, index)
                                            ) {
                                                gestureSelection = found
                                                // Retain the latest endpoint even when the first text-layer load finishes after release.
                                                updateSelectionAt(latestPoint)
                                                if (selection == found) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }
                                    },
                                    onDrag = { point ->
                                        latestPoint = point
                                        if (localPhase == PdfSelectionGesturePhase.HELD &&
                                            kotlin.math.hypot(
                                                point.x - holdPoint.x,
                                                point.y - holdPoint.y,
                                            ) > android.view.ViewConfiguration.get(context).scaledTouchSlop
                                        ) {
                                            localPhase = PdfSelectionGesturePhase.DRAGGING
                                            selectionGesturePhase = localPhase
                                        }
                                        updateSelectionAt(point)
                                    },
                                    onRelease = { point ->
                                        // Keep the true native release endpoint for a late geometry result.
                                        latestPoint = point
                                        updateSelectionAt(latestPoint)
                                    },
                                    onCanceled = {
                                        selectionLoadToken.invalidate()
                                        selectionGesturePhase = PdfSelectionGesturePhase.CANCELED
                                        selection = null
                                    },
                                )
                            }
                        }
                        .pdfSelectionMotionObserver(
                            tracker = gestureTracker,
                            onPointer = { selectionPointerType = it },
                            onPhase = { selectionGesturePhase = it },
                            onCanceled = {
                                selectionLoadToken.invalidate()
                                selectionGesturePhase = PdfSelectionGesturePhase.CANCELED
                                if (textHighlightingMode) selection = null
                            },
                        ),
                ) {
                    PagePreview(
                        repo = repo,
                        page = page,
                        paperColor = pagePaper,
                        renderEnabled = true,
                        // LazyColumn only composes the viewport plus a small bounded window;
                        // every composed page therefore requests reading resolution, including
                        // first-time and evicted pages encountered during a drag.
                        renderScale = pdfRenderScaleForPriority(PdfRenderPriority.VISIBLE, zoom),
                        precomposedOnly = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                    audioPlaybackPositionMs?.let { playhead ->
                        Canvas(Modifier.fillMaxSize()) {
                            val pageTimes = audioPlaybackTimestamps.filter { it.pageId == page.id }
                            val latest = AudioTimeline.latestVisible(audioPlaybackTimestamps, page.id, playhead)
                            val sx = size.width / page.displayWidthPt
                            val sy = size.height / page.displayHeightPt
                            marks.filter { it.pageId == page.id }.forEach { mark ->
                                val itemTime = pageTimes.firstOrNull { it.itemKind == "mark" && it.itemKey == mark.id }?.timeMs
                                    ?: return@forEach
                                PdfMarkGeometry.quads(mark.quads).forEach { quad ->
                                    val pageRect = android.graphics.RectF(
                                        quad.left,
                                        page.heightPt - quad.bottom,
                                        quad.right,
                                        page.heightPt - quad.top,
                                    )
                                    val shown = pageRectToDisplay(
                                        page.widthPt,
                                        page.heightPt,
                                        page.rotation,
                                        PdfTextRect(pageRect.left, pageRect.top, pageRect.right, pageRect.bottom),
                                    )
                                    val topLeft = Offset(shown.left * sx, shown.top * sy)
                                    val rectSize = Size((shown.right - shown.left) * sx, (shown.bottom - shown.top) * sy)
                                    if (itemTime > playhead) {
                                        drawRect(Color.Black.copy(alpha = 0.55f), topLeft, rectSize)
                                    } else if (latest?.itemKind == "mark" && latest.itemKey == mark.id) {
                                        drawRect(Color(0x33FFD54F), topLeft, rectSize)
                                    }
                                }
                            }
                        }
                    }
                    currentHit?.takeIf { it.pageId == page.id }?.let { hit ->
                        Canvas(Modifier.fillMaxSize()) {
                            hit.rects.forEach { rect ->
                                val shown = pageRectToDisplay(page.widthPt, page.heightPt, page.rotation, rect)
                                val sx = size.width / page.displayWidthPt
                                val sy = size.height / page.displayHeightPt
                                drawRect(
                                    Color(0xFFFFD54F).copy(alpha = 0.35f),
                                    Offset(shown.left * sx, shown.top * sy),
                                    Size((shown.right - shown.left) * sx, (shown.bottom - shown.top) * sy),
                                )
                            }
                        }
                    }
                    var renderedSelection by remember(page.id) { mutableStateOf<PdfReadSelection?>(null) }
                    LaunchedEffect(selection?.pageId, selection?.start, selection?.end, selection?.text) {
                        if (selection?.pageId == page.id) {
                            renderedSelection = selection
                        } else if (renderedSelection != null) {
                            delay(110)
                            if (selection?.pageId != page.id) renderedSelection = null
                        }
                    }
                    PdfSelectionOverlayVisibility(
                        visible = selection?.pageId == page.id,
                        reducedMotion = reducedMotion,
                    ) {
                            val currentSelected = selection?.takeIf { it.pageId == page.id } ?: renderedSelection
                            if (currentSelected == null) return@PdfSelectionOverlayVisibility
                            Canvas(
                                Modifier.fillMaxSize().pointerInput(page.id, page.rotation, zoom) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val current = selectionState.value?.takeIf { it.pageId == page.id }
                                        ?: return@awaitEachGesture
                                    val anchors = selectionHandleAnchors(
                                        current,
                                        page,
                                        size.width.toFloat(),
                                        size.height.toFloat(),
                                    )
                                    val handleMetrics = pdfSelectionHandleMetrics(density.density, zoom)
                                    val hitRadius = handleMetrics.hitRadiusPx
                                    val startDistance = (down.position - anchors.first.point).getDistance()
                                    val endDistance = (down.position - anchors.second.point).getDistance()
                                    val activeHandle = when {
                                        startDistance <= hitRadius && startDistance <= endDistance -> PdfSelectionHandle.START
                                        endDistance <= hitRadius -> PdfSelectionHandle.END
                                        else -> return@awaitEachGesture
                                    }
                                    down.consume()
                                    draggingSelectionHandle = true
                                    val dragToken = selectionLoadToken.begin()
                                    val initialHandleAnchor = when (activeHandle) {
                                        PdfSelectionHandle.START -> anchors.first.point
                                        PdfSelectionHandle.END -> anchors.second.point
                                    }
                                    // The finger normally lands on the handle's bulb, below the glyph.
                                    // Keep that grab offset; feeding down.position directly to text snapping
                                    // would put the first sample outside the line tolerance.
                                    val grabOffset = down.position - initialHandleAnchor
                                    val fixedAnchor = when (activeHandle) {
                                        PdfSelectionHandle.START -> current.end
                                        PdfSelectionHandle.END -> current.start
                                    }
                                    selectionMagnifierPoint = selectionLineCenterPoint(
                                        selection = current,
                                        handle = activeHandle,
                                        page = page,
                                        widthPx = size.width.toFloat(),
                                        heightPx = size.height.toFloat(),
                                        fallback = initialHandleAnchor,
                                    )
                                    val pointerId = down.id
                                    try {
                                        do {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                            if (change.position != change.previousPosition) {
                                                change.consume()
                                                val currentSelection = selectionState.value
                                                    ?.takeIf { it.pageId == page.id && it.layer != null }
                                                    ?.takeIf { selectionLoadToken.isCurrent(dragToken) }
                                                    ?: break
                                                val coordinates = pageCoordinates?.takeIf { it.isAttached } ?: break
                                                val layer = currentSelection.layer ?: break
                                                val effectivePoint = change.position - grabOffset
                                                val textPoint = pagePointForText(effectivePoint, coordinates, page)
                                                val scaleToleranceY = page.displayHeightPt * 12f / coordinates.size.height
                                                val targetRange = if (currentSelection.ocrWordOnly) {
                                                    PdfWordSnap.ocrWordBoundary(
                                                        layer = layer,
                                                        x = textPoint.x,
                                                        y = textPoint.y,
                                                        toleranceX = page.displayWidthPt * 4f / coordinates.size.width,
                                                        toleranceY = scaleToleranceY,
                                                        handle = activeHandle,
                                                        anchorOffset = fixedAnchor,
                                                        locale = Locale.forLanguageTag(notebook?.language ?: "und"),
                                                    )
                                                } else {
                                                    val targetOffset = PdfWordSnap.nearestBoundaryOffset(
                                                        layer,
                                                        textPoint.x,
                                                        textPoint.y,
                                                        scaleToleranceY,
                                                    ) ?: continue
                                                    PdfWordSnap.rangeForHandle(
                                                        anchorOffset = fixedAnchor,
                                                        targetOffset = targetOffset,
                                                        handle = activeHandle,
                                                    )
                                                }
                                                if (targetRange != null) {
                                                    selection = currentSelection.copy(
                                                        start = targetRange.start,
                                                        end = targetRange.end,
                                                        text = layer.text.substring(targetRange.start, targetRange.end),
                                                        rects = layer.rectsForRange(targetRange.start, targetRange.end),
                                                    )
                                                    selectionMagnifierPoint = selectionLineCenterPoint(
                                                        selection = currentSelection.copy(
                                                            start = targetRange.start,
                                                            end = targetRange.end,
                                                        ),
                                                        handle = activeHandle,
                                                        page = page,
                                                        widthPx = size.width.toFloat(),
                                                        heightPx = size.height.toFloat(),
                                                        fallback = effectivePoint,
                                                        movingTextOffset = layer.nearestBoundaryOffset(textPoint.x, textPoint.y, scaleToleranceY),
                                                    )
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })
                                    } finally {
                                        selectionLoadToken.invalidate()
                                        draggingSelectionHandle = false
                                        selectionMagnifierPoint = null
                                    }
                                }
                                },
                            ) {
                            val sx = size.width / page.displayWidthPt
                            val sy = size.height / page.displayHeightPt
                            currentSelected.rects.forEach { rect ->
                                val shown = pageRectToDisplay(page.widthPt, page.heightPt, page.rotation, rect)
                                drawRect(
                                    selectionAccent.copy(alpha = 0.18f),
                                    Offset(shown.left * sx, shown.top * sy),
                                    Size((shown.right - shown.left) * sx, (shown.bottom - shown.top) * sy),
                                )
                            }
                            val (startHandle, endHandle) = selectionHandleAnchors(
                                currentSelected,
                                page,
                                size.width,
                                size.height,
                            )
                            listOf(startHandle, endHandle).forEach { anchor ->
                                // Keep this a compact solid glyph. The separate hit radius above is
                                // deliberately larger and is not part of the visual silhouette.
                                drawPdfSelectionHandle(
                                    anchor = anchor.point,
                                    outwardX = anchor.outwardX,
                                    rotation = page.rotation,
                                    density = density.density,
                                    ancestorZoom = zoom,
                                    color = selectionAccent,
                                )
                            }
                        }
                            if (draggingSelectionHandle && selectionMagnifierPoint != null) {
                                PdfSelectionMagnifier(
                                    pagePoint = selectionMagnifierPoint!!,
                                    pageCoordinates = pageCoordinates,
                                )
                            }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(Motion.chrome)) + slideInVertically(tween(Motion.chrome)) { -it },
            exit = fadeOut(tween(Motion.chrome)) + slideOutVertically(tween(Motion.chrome)) { -it },
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(start = sidebarWidth),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .background(NotePadTheme.tokens.bg.copy(alpha = 0.97f))
                    .statusBarsPadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BackButton(
                        onClick = { closeSelection(); onBack() },
                        contentDescription = "Back to notebook",
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)
                        .clickable(enabled = displayedOcrStatus != null) { showOcrStatus = true }) {
                        Text(
                            notebook?.title.orEmpty(), maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = sansTitleFontFamily(notebook?.title.orEmpty())),
                            color = NotePadTheme.tokens.ink,
                        )
                        Text(
                            if (activeOcrStatus != null) "OCR $ocrProgress/$ocrTotal · Status"
                            else if (latestOcrStatus?.hasQualityWarning == true) "Page ${currentIndex + 1} · Review text"
                            else "Page ${currentIndex + 1} of ${pages.size.coerceAtLeast(1)}",
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = NotePadTheme.tokens.ink3,
                        )
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            val statusLabel = when {
                                ocrWorkInfo != null -> "Recognizing $ocrProgress/$ocrTotal"
                                modelWorkInfo != null -> "Downloading model"
                                else -> null
                            }
                            if (!compactBar) statusLabel?.let { AppChip(it, selected = false, onClick = {}, modifier = Modifier.widthIn(max = 150.dp)) }
                            if (searchResults.isNotEmpty()) {
                                val previousIcon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) AppIcons.ChevronRight else AppIcons.ChevronLeft
                                val nextIcon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) AppIcons.ChevronLeft else AppIcons.ChevronRight
                                AppIconButton(previousIcon, "Previous search result", onClick = { showSearchHit(searchHitIndex - 1) })
                                Text(
                                    "${(searchHitIndex + 1).coerceIn(1, searchResults.size)} / ${searchResults.size}",
                                    style = MaterialTheme.typography.labelMedium, color = NotePadTheme.tokens.ink2,
                                )
                                AppIconButton(nextIcon, "Next search result", onClick = { showSearchHit(searchHitIndex + 1) })
                            }
                            if (!compactBar) {
                                ToolCell(
                                    AppIcons.List,
                                    "Open pages and contents",
                                    selected = sidebarOpen && sidebarTab == PageSidebarTab.PAGES,
                                    onClick = { toggleSidebar(PageSidebarTab.PAGES) },
                                )
                                ToolCell(
                                    AppIcons.Bookmark,
                                    "Open saved marks",
                                    selected = sidebarOpen && sidebarTab == PageSidebarTab.MARKS,
                                    onClick = { toggleSidebar(PageSidebarTab.MARKS) },
                                )
                                AudioRecorderButton(
                                    repo = repo,
                                    notebookId = notebookId,
                                    notebookTitle = notebook?.title ?: "Lecture",
                                    onRecordingSelected = { selectedAudioRecordingId = it },
                                )
                            }
                            ToolCell(AppIcons.Edit, "Write on current page", onClick = { onWrite(pages.getOrNull(currentIndex)?.id ?: startPageId) })
                            ToolCell(
                                AppIcons.ScanText,
                                "Select text to highlight",
                                selected = textHighlightingMode,
                                onClick = {
                                    textHighlightingMode = !textHighlightingMode
                                    closeSelection()
                                    chromeVisible = true
                                },
                            )
                            Box {
                        ToolCell(AppIcons.MoreVertical, "More", onClick = { showMenu = true })
                        AppMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            AppMenuItem(
                                if (textHighlightingMode) "Exit text highlighting mode" else "Select text to highlight",
                                onClick = {
                                    textHighlightingMode = !textHighlightingMode
                                    closeSelection()
                                    chromeVisible = true
                                    showMenu = false
                                },
                                icon = AppIcons.ScanText,
                            )
                            AppMenuItem(
                                "Select page text",
                                onClick = ::requestPageTextSelection,
                                icon = AppIcons.TextSelect,
                                enabled = !pageTextSelectionLoading,
                                trailingText = if (pageTextSelectionLoading) "Loading…" else null,
                            )
                            if (compactBar) {
                                AppMenuItem("Pages and contents", onClick = { showMenu = false; toggleSidebar(PageSidebarTab.PAGES) }, icon = AppIcons.List)
                                AppMenuItem("Saved marks", onClick = { showMenu = false; toggleSidebar(PageSidebarTab.MARKS) }, icon = AppIcons.Bookmark)
                            }
                            if (notebook?.documentKind == "pdf") {
                                if (optionalModelMissing) {
                                    val spec = OcrModelCatalog.optionalModels[optionalOcrModel]
                                    if (spec != null) {
                                        val downloaded = modelWorkInfo?.progress?.getLong(OcrModelDownloadWorker.KEY_DOWNLOADED, 0L) ?: 0L
                                        val sizeLabel = "%.1f".format(spec.sizeBytes / 1_048_576f)
                                        AppMenuItem(
                                            if (modelWorkInfo != null) "Downloading ${spec.displayName} model" else "Download ${spec.displayName} model ($sizeLabel MB)",
                                            onClick = {
                                                val constraints = androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()
                                                val request = androidx.work.OneTimeWorkRequestBuilder<OcrModelDownloadWorker>()
                                                    .setInputData(androidx.work.workDataOf(OcrModelDownloadWorker.KEY_MODEL to spec.code))
                                                    .setConstraints(constraints)
                                                    .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                                                    .build()
                                                ocrWorkManager.enqueueUniqueWork(modelWorkName, androidx.work.ExistingWorkPolicy.KEEP, request)
                                                showMenu = false
                                            }, icon = AppIcons.Download,
                                        )
                                    }
                                } else if (ocrWorkInfo != null) {
                                    AppMenuItem("Cancel recognition", onClick = { ocrWorkManager.cancelUniqueWork(ocrWorkName); showMenu = false }, icon = AppIcons.Stop)
                                } else {
                                    AppMenuItem("Recognize this page", onClick = { pages.getOrNull(currentIndex)?.id?.let(::enqueueOcr); showMenu = false }, icon = AppIcons.ScanText)
                                    AppMenuItem("Recognize whole document", onClick = { enqueueOcr(null); showMenu = false }, icon = AppIcons.Scan)
                                }
                            }
                            if (tabletWidth && onOpenSideBySide != null) {
                                AppMenuItem("Open side by side", onClick = { showMenu = false; pages.getOrNull(currentIndex)?.let { onOpenSideBySide(notebookId, it.id) } }, icon = AppIcons.PanelLeft)
                            }
                            AppMenuItem(if (fitPage) "Fit width" else "Fit page", onClick = {
                                fitPage = !fitPage
                                preferences.edit().putBoolean("pdf_fit_page_$notebookId", fitPage).apply()
                                showMenu = false
                            }, icon = AppIcons.Maximize)
                            AppMenuItem("Rotate page 90°", onClick = {
                                pages.getOrNull(currentIndex)?.let { page -> scope.launch { repo.setPageRotation(page.id, page.rotation + 90) } }
                                showMenu = false
                            }, icon = AppIcons.RotateCw)
                        }
                    }
                }
                    }
                }
                Hairline()
            }
        }

        if (pages.size > 1) AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(Motion.chrome)) + slideInVertically(tween(Motion.chrome)) { it },
            exit = fadeOut(tween(Motion.chrome)) + slideOutVertically(tween(Motion.chrome)) { it },
            modifier = Modifier.align(Alignment.BottomCenter).padding(start = sidebarWidth)
                .navigationBarsPadding().systemGesturesPadding().padding(bottom = 16.dp),
        ) {
            FloatingPill(
                Modifier.fillMaxWidth().widthIn(max = 720.dp).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PageScrubber(
                        modifier = Modifier.weight(1f),
                        value = scrubValue,
                        maxValue = (pages.size - 1).coerceAtLeast(0).toFloat(),
                        onValueChange = { scrubValue = it; scrubbing = true; chromeVisible = true },
                        onValueChangeFinished = {
                            val old = currentIndex
                            val next = scrubValue.toInt().coerceIn(pages.indices)
                            scope.launch { listState.animateScrollToItem(next) }
                            if (kotlin.math.abs(next - old) > 3) backPage = old
                            scrubbing = false
                        },
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "${currentIndex + 1} / ${pages.size}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        backPage?.let { previous ->
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)
                    .softShadow(RoundedCornerShape(24.dp), 8.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(NotePadTheme.tokens.ink),
            ) {
                AppTextButton(
                    "Back to p. ${previous + 1}",
                    onClick = {
                        scope.launch { listState.animateScrollToItem(previous) }
                        backPage = null
                    },
                    color = NotePadTheme.tokens.bg,
                    icon = AppIcons.Undo,
                )
            }
        }
        AudioPlaybackBar(
            repo = repo,
            notebookId = notebookId,
            pages = pages,
            recordingId = selectedAudioRecordingId,
            onRecordingIdChange = { selectedAudioRecordingId = it },
            onPlaybackState = { recordingId, positionMs, timestamps ->
                audioPlaybackPositionMs = positionMs.takeIf { recordingId != null }
                audioPlaybackTimestamps = if (recordingId != null) timestamps else emptyList()
            },
            seekToMs = requestedAudioSeekMs,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
        )
        selection?.takeUnless { draggingSelectionHandle }?.let { selected ->
            PdfSelectionActionBar(
                selectedMarkColor = selectedMarkColor,
                hasSavedMark = selected.mark != null,
                copyEnabled = PdfSelectionCopyPolicy.copyableText(selected.text) != null,
                onColorSelected = { selectedMarkColor = it },
                onCopy = { copySelectionText(selected.text) },
                onHighlight = {
                    saveSelection(repo, scope, pages, notebookId, selected, PdfMarkKind.HIGHLIGHT, selectedMarkColor, onSaved = ::recordSavedMark)
                    closeSelection()
                },
                onUnderline = {
                    saveSelection(repo, scope, pages, notebookId, selected, PdfMarkKind.UNDERLINE, selectedMarkColor, onSaved = ::recordSavedMark)
                    closeSelection()
                },
                onStrike = {
                    saveSelection(repo, scope, pages, notebookId, selected, PdfMarkKind.STRIKE, selectedMarkColor, onSaved = ::recordSavedMark)
                    closeSelection()
                },
                onNote = {
                    noteDraft = selected.mark?.note.orEmpty()
                    noteDialog = true
                },
                onSearch = {
                    searchQuery = selected.text
                    toggleSidebar(PageSidebarTab.SEARCH)
                    closeSelection()
                },
                onDelete = {
                    selected.mark?.let { mark ->
                        scope.launch {
                            repo.deletePdfMark(mark.id)
                            val result = snackbarHost.showSnackbar("Mark deleted", "Undo")
                            if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                                repo.savePdfMark(mark.copy(updatedAt = System.currentTimeMillis(), deleted = false))
                            }
                        }
                    }
                    closeSelection()
                },
                onClose = ::closeSelection,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding().systemGesturesPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = if (chromeVisible) 118.dp else 24.dp),
            )
        }
        AppSnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp),
        )
        if (noteDialog) {
            AppAlertDialog(
                onDismissRequest = { noteDialog = false },
                title = { Text("Mark note") },
                text = {
                    AppTextField(
                        value = noteDraft,
                        onValueChange = { noteDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        minLines = 3,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            textDirection = androidx.compose.ui.text.style.TextDirection.Content,
                        ),
                    )
                },
                confirmButton = {
                    AppTextButton("Save", onClick = {
                        selection?.let {
                            saveSelection(
                                repo, scope, pages, notebookId, it, it.mark?.kind ?: PdfMarkKind.HIGHLIGHT,
                                selectedMarkColor, noteDraft, ::recordSavedMark,
                            )
                        }
                        noteDialog = false
                        closeSelection()
                    })
                },
                dismissButton = { AppTextButton("Cancel", onClick = { noteDialog = false }) },
            )
        }
        if (dockedSidebar) {
            Box(
                Modifier.align(Alignment.CenterStart).width(sidebarWidth).fillMaxSize()
                    .background(NotePadTheme.tokens.sidebar)
                    .softShadow(RoundedCornerShape(0.dp), 8.dp),
            ) {
                PageSidebar(
                    repo = repo,
                    pages = pages,
                    currentPageId = pages.getOrNull(currentIndex)?.id ?: startPageId,
                    onPageSelected = { pageId ->
                        val target = pages.indexOfFirst { it.id == pageId }.coerceAtLeast(0)
                        if (kotlin.math.abs(target - currentIndex) > 3) backPage = currentIndex
                        scope.launch { listState.animateScrollToItem(target) }
                        chromeVisible = true
                    },
                    onClose = { sidebarOpen = false },
                    onSearchHit = { hit -> showSearchHit(searchResults.indexOf(hit).coerceAtLeast(0)) },
                    onSearchResults = ::acceptSearchResults,
                    initialQuery = searchQuery,
                    onQueryChange = { searchQuery = it },
                    searchRefreshKey = ocrWorkInfos.map { it.id to it.state },
                    onAudioRecordingSelected = { selectedAudioRecordingId = it; sidebarOpen = false },
                    initialTab = sidebarTab,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else if (sidebarOpen) {
            AppSheet(onDismissRequest = { sidebarOpen = false }) {
                PageSidebar(
                    repo = repo,
                    pages = pages,
                    currentPageId = pages.getOrNull(currentIndex)?.id ?: startPageId,
                    onPageSelected = { pageId ->
                        val target = pages.indexOfFirst { it.id == pageId }.coerceAtLeast(0)
                        if (kotlin.math.abs(target - currentIndex) > 3) backPage = currentIndex
                        scope.launch { listState.animateScrollToItem(target) }
                        chromeVisible = true
                    },
                    onClose = { sidebarOpen = false },
                    onSearchHit = { hit -> showSearchHit(searchResults.indexOf(hit).coerceAtLeast(0)) },
                    onSearchResults = ::acceptSearchResults,
                    initialQuery = searchQuery,
                    onQueryChange = { searchQuery = it },
                    searchRefreshKey = ocrWorkInfos.map { it.id to it.state },
                    onAudioRecordingSelected = { selectedAudioRecordingId = it; sidebarOpen = false },
                    initialTab = sidebarTab,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp),
                )
            }
        }
    }
}

@Composable
private fun PageScrubber(
    modifier: Modifier = Modifier,
    value: Float,
    maxValue: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val primary = NotePadTheme.tokens.accent
    val track = NotePadTheme.tokens.border
    val surface = NotePadTheme.tokens.surface
    val view = LocalView.current
    Canvas(
        modifier.fillMaxWidth().height(32.dp)
            .systemGestureExclusion(view)
            .pointerInput(maxValue) {
                detectTapGestures { point ->
                    val start = 8.dp.toPx()
                    val end = size.width - start
                    onValueChange((((point.x - start) / (end - start)).coerceIn(0f, 1f) * maxValue))
                    onValueChangeFinished()
                }
            }
            .pointerInput(maxValue) {
                detectDragGestures(
                    onDragStart = {},
                    onDragEnd = onValueChangeFinished,
                    onDragCancel = onValueChangeFinished,
                ) { change, _ ->
                    val start = 8.dp.toPx()
                    val end = size.width - start
                    onValueChange((((change.position.x - start) / (end - start)).coerceIn(0f, 1f) * maxValue))
                }
            },
    ) {
        val start = 8.dp.toPx()
        val end = size.width - start
        val y = size.height / 2f
        val x = start + (end - start) * (value.coerceIn(0f, maxValue.coerceAtLeast(1f)) / maxValue.coerceAtLeast(1f))
        drawLine(track, Offset(start, y), Offset(end, y), 4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(primary, Offset(start, y), Offset(x, y), 4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(primary, 8.dp.toPx(), Offset(x, y))
        drawCircle(surface, 3.dp.toPx(), Offset(x, y))
    }
}

private fun Modifier.systemGestureExclusion(view: View): Modifier =
    onGloballyPositioned { coordinates ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bounds = coordinates.boundsInRoot()
            view.systemGestureExclusionRects = listOf(
                AndroidRect(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt()),
            )
        }
    }

private fun pagePointForText(
    point: Offset,
    coordinates: LayoutCoordinates,
    page: Page,
): Offset {
    val pagePoint = PdfPageCoordinates.screenToPageTopLeft(
        screenX = point.x,
        screenY = point.y,
        pageLeft = 0f,
        pageTop = 0f,
        pageWidthPx = coordinates.size.width.toFloat(),
        pageHeightPx = coordinates.size.height.toFloat(),
        pageWidthPt = page.widthPt,
        pageHeightPt = page.heightPt,
        rotation = page.rotation,
    )
    return Offset(pagePoint.x, pagePoint.y)
}

private fun pageRectToDisplay(
    pageWidth: Float,
    pageHeight: Float,
    rotation: Int,
    rect: PdfTextRect,
): androidx.compose.ui.geometry.Rect = when ((rotation % 360 + 360) % 360) {
    90 -> androidx.compose.ui.geometry.Rect(pageHeight - rect.bottom, rect.left, pageHeight - rect.top, rect.right)
    180 -> androidx.compose.ui.geometry.Rect(pageWidth - rect.right, pageHeight - rect.bottom, pageWidth - rect.left, pageHeight - rect.top)
    270 -> androidx.compose.ui.geometry.Rect(rect.top, pageWidth - rect.right, rect.bottom, pageWidth - rect.left)
    else -> androidx.compose.ui.geometry.Rect(rect.left, rect.top, rect.right, rect.bottom)
}

@Composable
private fun PdfSelectionMagnifier(
    pagePoint: Offset,
    pageCoordinates: LayoutCoordinates?,
) {
    val view = LocalView.current
    val magnifier = remember(view) { runCatching { android.widget.Magnifier.Builder(view).build() }.getOrNull() }
        ?: return
    DisposableEffect(magnifier) {
        onDispose { magnifier.dismiss() }
    }
    LaunchedEffect(pagePoint, pageCoordinates, view) {
        val coordinates = pageCoordinates?.takeIf { it.isAttached }
        val source = coordinates?.let { pagePointToComposeView(pagePoint, it, view) }
        if (source == null) {
            magnifier.dismiss()
        } else {
            runCatching { magnifier.show(source.x, source.y) }.onFailure { magnifier.dismiss() }
        }
    }
}

private fun pagePointToComposeView(
    pagePoint: Offset,
    pageCoordinates: LayoutCoordinates,
    view: View,
): Offset? {
    if (!pageCoordinates.isAttached) return null
    val screenPoint = pageCoordinates.localToScreen(pagePoint)
    val viewLocation = IntArray(2)
    view.getLocationOnScreen(viewLocation)
    return Offset(
        screenPoint.x - viewLocation[0],
        screenPoint.y - viewLocation[1],
    )
}

private fun selectionLineCenterPoint(
    selection: PdfReadSelection,
    handle: PdfSelectionHandle,
    page: Page,
    widthPx: Float,
    heightPx: Float,
    fallback: Offset,
    movingTextOffset: Int? = null,
): Offset {
    val layer = selection.layer ?: return fallback
    val offset = movingTextOffset ?: if (handle == PdfSelectionHandle.START) selection.start else selection.end
    val line = layer.lineBoundsForOffset(offset) ?: return fallback
    val display = pageRectToDisplay(page.widthPt, page.heightPt, page.rotation, line)
    val scaled = androidx.compose.ui.geometry.Rect(
        display.left * widthPx / page.displayWidthPt,
        display.top * heightPx / page.displayHeightPt,
        display.right * widthPx / page.displayWidthPt,
        display.bottom * heightPx / page.displayHeightPt,
    )
    return selectionMagnifierSource(scaled, fallback, page.rotation)
}

private data class SelectionHandleAnchor(
    val point: Offset,
    val outwardX: Float,
)

private fun selectionHandleAnchors(
    selection: PdfReadSelection,
    page: Page,
    widthPx: Float,
    heightPx: Float,
): Pair<SelectionHandleAnchor, SelectionHandleAnchor> {
    val first = selection.rects.firstOrNull() ?: PdfTextRect(0f, 0f, 0f, 0f)
    val last = selection.rects.lastOrNull() ?: first
    val scaleX = widthPx / page.displayWidthPt
    val scaleY = heightPx / page.displayHeightPt
    fun displayBoundary(offset: Int, start: Boolean, fallback: PdfTextRect): SelectionHandleAnchor {
        val boundary = selection.layer?.boundaryForOffset(offset, start)
        val display = if (boundary != null) {
            pageRectToDisplay(
                page.widthPt,
                page.heightPt,
                page.rotation,
                PdfTextRect(boundary.x, boundary.y, boundary.x, boundary.y),
            )
        } else {
            pageRectToDisplay(page.widthPt, page.heightPt, page.rotation, fallback)
        }
        val rtl = boundary?.isRtl ?: false
        val outwardX = if (start == rtl) 1f else -1f
        return SelectionHandleAnchor(
            point = Offset(display.left * scaleX, display.top * scaleY),
            outwardX = outwardX,
        )
    }
    return displayBoundary(selection.start, start = true, first) to
        displayBoundary(selection.end, start = false, last)
}

private suspend fun loadPdfSelectionAt(
    context: Context,
    repo: NotePadRepository,
    page: Page,
    pageIndex: Int,
    pageCoordinates: LayoutCoordinates,
    point: Offset,
    language: String?,
): PdfReadSelection? {
    val assetId = page.assetId ?: return null
    val asset = repo.asset(assetId) ?: return null
    if (!pageCoordinates.isAttached || pageCoordinates.size.width <= 0 || pageCoordinates.size.height <= 0) return null
    val textPoint = pagePointForText(point, pageCoordinates, page)
    val pdfIndex = page.pdfPageIndex ?: pageIndex
    val ocrWords = repo.ocrWords(page.id, asset.sha256, pdfIndex)
    val manualRepairAccepted = com.hashim.notepad.pdf.FilePdfOcrManualRepairStore(context).isAccepted(
        page.id,
        com.hashim.notepad.pdf.PdfOcrSourceToken(asset.id, asset.sha256, pdfIndex),
        ocrWords,
    )
    return withContext(PdfiumDispatcher.dispatcher) {
        PdfSourceCache.withSource(context, File(asset.localPath), PdfPasswordVault(context).read(asset.id), asset.sha256) { source ->
            val text = loadPdfTextLayer(
                context = context,
                assetId = asset.id,
                pageIndex = pdfIndex,
                loadOcrWords = { ocrWords },
                pageHeightPt = page.heightPt,
                sourceRevision = asset.sha256,
                loadEmbeddedText = { source.textGeometry(pdfIndex) },
                manualRepairAccepted = manualRepairAccepted,
            )
            val charIndex = PdfWordSnap.nearestCharacterIndex(
                text,
                textPoint.x,
                textPoint.y,
                page.displayWidthPt * 4f / pageCoordinates.size.width,
                page.displayHeightPt * 12f / pageCoordinates.size.height,
            ) ?: return@withSource null
            val range = PdfWordSnap.wordRange(
                text.text,
                charIndex,
                Locale.forLanguageTag(language ?: "und"),
            ) ?: return@withSource null
            PdfReadSelection(
                page.id,
                range.start,
                range.end,
                text.text.substring(range.start, range.end),
                text.rectsForRange(range.start, range.end),
                layer = text,
                ocrWordOnly = ocrWords.isNotEmpty(),
            )
        }
    }
}

private suspend fun loadPdfPageSelection(
    context: Context,
    repo: NotePadRepository,
    page: Page,
    pageIndex: Int,
    language: String?,
): PdfReadSelection? {
    val assetId = page.assetId ?: return null
    val asset = repo.asset(assetId) ?: return null
    val pdfIndex = page.pdfPageIndex ?: pageIndex
    val ocrWords = repo.ocrWords(page.id, asset.sha256, pdfIndex)
    val manualRepairAccepted = com.hashim.notepad.pdf.FilePdfOcrManualRepairStore(context).isAccepted(
        page.id,
        com.hashim.notepad.pdf.PdfOcrSourceToken(asset.id, asset.sha256, pdfIndex),
        ocrWords,
    )
    return withContext(PdfiumDispatcher.dispatcher) {
        PdfSourceCache.withSource(context, File(asset.localPath), PdfPasswordVault(context).read(asset.id), asset.sha256) { source ->
            val text = loadPdfTextLayer(
                context = context,
                assetId = asset.id,
                pageIndex = pdfIndex,
                loadOcrWords = { ocrWords },
                pageHeightPt = page.heightPt,
                sourceRevision = asset.sha256,
                loadEmbeddedText = { source.textGeometry(pdfIndex) },
                manualRepairAccepted = manualRepairAccepted,
            )
            if (text.text.isEmpty()) return@withSource null
            PdfReadSelection(
                pageId = page.id,
                start = 0,
                end = text.text.length,
                text = text.text,
                rects = text.rectsForRange(0, text.text.length),
                layer = text,
                ocrWordOnly = ocrWords.isNotEmpty(),
            )
        }
    }
}

private fun saveSelection(
    repo: NotePadRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    pages: List<Page>,
    notebookId: String,
    selection: PdfReadSelection,
    kind: PdfMarkKind,
    colorArgb: Int,
    note: String? = selection.mark?.note,
    onSaved: ((com.hashim.notepad.data.PdfMark) -> Unit)? = null,
) {
    val page = pages.firstOrNull { it.id == selection.pageId } ?: return
    val now = System.currentTimeMillis()
    val mark = selection.mark?.copy(
        kind = kind,
        colorArgb = colorArgb,
        quads = PdfWordSnap.quadPoints(selection.rects, page.heightPt),
        text = selection.text,
        note = note?.takeIf(String::isNotBlank),
        updatedAt = now,
        deleted = false,
    ) ?: PdfMark(
        id = UUID.randomUUID().toString(),
        notebookId = notebookId,
        pageId = page.id,
        kind = kind,
        colorArgb = colorArgb,
        quads = PdfWordSnap.quadPoints(selection.rects, page.heightPt),
        charStart = selection.start,
        charEnd = selection.end,
        text = selection.text,
        note = note?.takeIf(String::isNotBlank),
        createdAt = now,
        updatedAt = now,
    )
    scope.launch {
        repo.savePdfMark(mark)
        onSaved?.invoke(mark)
    }
}

/** Joins OCR words in recognition order, breaking lines where the baseline jumps. */
internal fun ocrWordsAsText(words: List<com.hashim.notepad.data.OcrWord>): String {
    if (words.isEmpty()) return ""
    val ordered = words.sortedBy { it.index }
    val sb = StringBuilder()
    var previous: com.hashim.notepad.data.OcrWord? = null
    for (word in ordered) {
        if (word.text.isBlank()) continue
        if (previous != null) {
            val height = (previous.bottom - previous.top).coerceAtLeast(1f)
            val lineBreak = kotlin.math.abs(word.top - previous.top) > height * 0.6f
            sb.append(if (lineBreak) '\n' else ' ')
        }
        sb.append(word.text.trim())
        previous = word
    }
    return sb.toString()
}
