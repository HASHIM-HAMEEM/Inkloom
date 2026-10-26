package com.hashim.notepad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.hashim.notepad.ui.icons.AppIcons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.zIndex
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.Notebook
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.SplitPair
import com.hashim.notepad.export.ExportSourceProtector
import com.hashim.notepad.export.NoOpExportSourceProtector
import com.hashim.notepad.recognition.InkRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

internal fun snapSplitDividerRatio(value: Float): Float =
    listOf(0.33f, 0.5f, 0.67f).minBy { abs(value - it) }

internal fun splitVisualOrder(leftNotebookId: String, rightNotebookId: String, swapped: Boolean): Pair<String, String> =
    if (swapped) rightNotebookId to leftNotebookId else leftNotebookId to rightNotebookId

/** Positions belong to notebooks, not to the visual side they currently occupy. */
internal fun splitPagePosition(
    positions: Map<String, String?>,
    notebookId: String,
    fallback: String? = null,
): String? = positions[notebookId] ?: fallback

@Composable
fun SplitViewScreen(
    repo: NotePadRepository,
    recognizer: InkRecognizer,
    sourceProtector: ExportSourceProtector = NoOpExportSourceProtector,
    persistScope: CoroutineScope,
    openedNotebookId: String,
    openedPageId: String,
    onClose: (notebookId: String, pageId: String) -> Unit,
    initialSearchQuery: String? = null,
    onInitialSearchApplied: (String) -> Unit = {},
) {
    val notebooks by remember(repo) { repo.notebooks() }.collectAsState(initial = emptyList())
    var pair by remember(openedNotebookId) { mutableStateOf<SplitPair?>(null) }
    var pairLoaded by remember(openedNotebookId) { mutableStateOf(false) }
    LaunchedEffect(openedNotebookId) {
        pair = repo.splitPair(openedNotebookId)
        pairLoaded = true
    }

    val savedPair = pair
    if (!pairLoaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AppSpinner()
        }
        return
    }
    if (savedPair == null) {
        SplitRecoveryState(
            message = stringResource(com.hashim.notepad.R.string.split_view_pair_missing),
            onClose = { onClose(openedNotebookId, openedPageId) },
        )
        return
    }

    var swapped by rememberSaveable(savedPair.id) { mutableStateOf(savedPair.swapped) }
    val (visualLeftId, visualRightId) =
        splitVisualOrder(savedPair.leftNotebookId, savedPair.rightNotebookId, swapped)
    val leftNotebook = notebooks.firstOrNull { it.id == visualLeftId }
    val rightNotebook = notebooks.firstOrNull { it.id == visualRightId }
    if (leftNotebook == null || rightNotebook == null) {
        SplitRecoveryState(
            message = stringResource(com.hashim.notepad.R.string.split_view_partner_missing),
            onClose = { onClose(openedNotebookId, openedPageId) },
        )
        return
    }

    val leftPages by remember(repo, visualLeftId) { repo.pages(visualLeftId) }.collectAsState(initial = emptyList())
    val rightPages by remember(repo, visualRightId) { repo.pages(visualRightId) }.collectAsState(initial = emptyList())
    var pagePositions by rememberSaveable(savedPair.id) {
        mutableStateOf(
            mapOf(
                savedPair.leftNotebookId to openedPageId.takeIf { openedNotebookId == savedPair.leftNotebookId },
                savedPair.rightNotebookId to openedPageId.takeIf { openedNotebookId == savedPair.rightNotebookId },
            ),
        )
    }
    val leftPageId = splitPagePosition(pagePositions, visualLeftId)
    val rightPageId = splitPagePosition(pagePositions, visualRightId)
    LaunchedEffect(leftPages, leftNotebook, openedNotebookId, openedPageId, initialSearchQuery) {
        if (!initialSearchQuery.isNullOrBlank() &&
            openedNotebookId == visualLeftId &&
            leftPages.any { it.id == openedPageId }
        ) {
            pagePositions = pagePositions + (visualLeftId to openedPageId)
        } else if (leftPageId == null || leftPages.none { it.id == leftPageId }) {
            pagePositions = pagePositions + (visualLeftId to (if (openedNotebookId == visualLeftId) openedPageId else
                leftPages.getOrNull(leftNotebook.lastPageIndex.coerceIn(0, (leftPages.size - 1).coerceAtLeast(0)))?.id
                    ?: leftPages.firstOrNull()?.id))
        }
    }
    LaunchedEffect(rightPages, rightNotebook, openedNotebookId, openedPageId, initialSearchQuery) {
        if (!initialSearchQuery.isNullOrBlank() &&
            openedNotebookId == visualRightId &&
            rightPages.any { it.id == openedPageId }
        ) {
            pagePositions = pagePositions + (visualRightId to openedPageId)
        } else if (rightPageId == null || rightPages.none { it.id == rightPageId }) {
            pagePositions = pagePositions + (visualRightId to (if (openedNotebookId == visualRightId) openedPageId else
                rightPages.getOrNull(rightNotebook.lastPageIndex.coerceIn(0, (rightPages.size - 1).coerceAtLeast(0)))?.id
                    ?: rightPages.firstOrNull()?.id))
        }
    }

    var ratio by remember(savedPair.id) { mutableFloatStateOf(savedPair.dividerRatio.coerceIn(0.33f, 0.67f)) }
    var compactPane by rememberSaveable(savedPair.id, openedNotebookId) {
        mutableStateOf(openedNotebookId == visualRightId)
    }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(NotePadTheme.tokens.bg)
            .onSizeChanged { containerSize = it },
    ) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val dividerLabelWidth = listOf("Restore", "Swap", "Close").maxOf { label ->
            textMeasurer.measure(label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)).size.width
        }
        val dividerWidth = maxOf(72.dp, with(density) { dividerLabelWidth.toDp() } + 52.dp)
        // Each editor must keep all existing 48dp header actions reachable.
        val availablePaneWidth = (maxWidth - dividerWidth).value
        val compact = maxWidth < 840.dp || availablePaneWidth < 720f
        val minRatio = if (compact) 0.5f else 360f / availablePaneWidth
        val paneRatio = ratio.coerceIn(minRatio, 1f - minRatio)
        if (compact) {
            val selectedNotebook = if (compactPane) rightNotebook else leftNotebook
            val selectedPage = if (compactPane) rightPageId else leftPageId
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                        .background(NotePadTheme.tokens.sidebar).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AppChip(leftNotebook.title, selected = !compactPane, onClick = { compactPane = false }, modifier = Modifier.widthIn(min = 112.dp, max = 180.dp))
                    AppChip(rightNotebook.title, selected = compactPane, onClick = { compactPane = true }, modifier = Modifier.widthIn(min = 112.dp, max = 180.dp))
                    AppTextButton("Swap", icon = AppIcons.Swap, onClick = {
                        swapped = !swapped
                        persistScope.launch { repo.updateSplitPair(savedPair.id, ratio, swapped) }
                    })
                    AppTextButton("Close", icon = AppIcons.Close, onClick = { onClose(selectedNotebook.id, selectedPage.orEmpty()) })
                }
                SplitDocumentPane(
                    repo = repo,
                    notebookId = selectedNotebook.id,
                    initialPageId = selectedPage,
                    recognizer = recognizer,
                    sourceProtector = sourceProtector,
                    initialSearchQuery = initialSearchQuery.takeIf { selectedNotebook.id == openedNotebookId },
                    searchTargetPageId = openedPageId.takeIf {
                        !initialSearchQuery.isNullOrBlank() && selectedNotebook.id == openedNotebookId
                    },
                    onInitialSearchApplied = onInitialSearchApplied,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onPageChange = { pageId -> pagePositions = pagePositions + (selectedNotebook.id to pageId) },
                    onClose = { onClose(selectedNotebook.id, selectedPage.orEmpty()) },
                )
            }
        } else {
            Row(Modifier.fillMaxSize().statusBarsPadding().onSizeChanged { containerSize = it }) {
                SplitDocumentPane(
                    repo = repo,
                    notebookId = leftNotebook.id,
                    initialPageId = leftPageId,
                    recognizer = recognizer,
                    sourceProtector = sourceProtector,
                    initialSearchQuery = initialSearchQuery.takeIf { leftNotebook.id == openedNotebookId },
                    searchTargetPageId = openedPageId.takeIf {
                        !initialSearchQuery.isNullOrBlank() && leftNotebook.id == openedNotebookId
                    },
                    onInitialSearchApplied = onInitialSearchApplied,
                    modifier = Modifier.weight(paneRatio),
                    onPageChange = { pagePositions = pagePositions + (leftNotebook.id to it) },
                    onClose = { onClose(leftNotebook.id, leftPageId.orEmpty()) },
                )
                SplitDivider(
                    ratio = paneRatio,
                    dividerWidth = dividerWidth,
                    minRatio = minRatio,
                    widthPx = containerSize.width,
                    swapped = swapped,
                    onRatioChange = { ratio = it },
                    onSwap = {
                        swapped = !swapped
                        persistScope.launch { repo.updateSplitPair(savedPair.id, ratio, swapped) }
                    },
                    onClose = { onClose(leftNotebook.id, leftPageId.orEmpty()) },
                    onDragFinished = { finalRatio ->
                        persistScope.launch { repo.updateSplitPair(savedPair.id, finalRatio, swapped) }
                    },
                )
                SplitDocumentPane(
                    repo = repo,
                    notebookId = rightNotebook.id,
                    initialPageId = rightPageId,
                    recognizer = recognizer,
                    sourceProtector = sourceProtector,
                    initialSearchQuery = initialSearchQuery.takeIf { rightNotebook.id == openedNotebookId },
                    searchTargetPageId = openedPageId.takeIf {
                        !initialSearchQuery.isNullOrBlank() && rightNotebook.id == openedNotebookId
                    },
                    onInitialSearchApplied = onInitialSearchApplied,
                    modifier = Modifier.weight(1f - paneRatio),
                    onPageChange = { pagePositions = pagePositions + (rightNotebook.id to it) },
                    onClose = { onClose(rightNotebook.id, rightPageId.orEmpty()) },
                )
            }
        }
    }
}

@Composable
private fun SplitRecoveryState(message: String, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(com.hashim.notepad.R.string.split_view_unavailable_title), style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        Text(message, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = NotePadTheme.tokens.ink2)
        Spacer(Modifier.height(16.dp))
        AppButton(stringResource(com.hashim.notepad.R.string.action_close_split_view), onClick = onClose, kind = ButtonKind.Tonal)
    }
}

@Composable
private fun SplitDivider(
    ratio: Float,
    dividerWidth: Dp,
    minRatio: Float,
    widthPx: Int,
    swapped: Boolean,
    onRatioChange: (Float) -> Unit,
    onSwap: () -> Unit,
    onClose: () -> Unit,
    onDragFinished: (Float) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dividerWidthPx = with(density) { dividerWidth.toPx() }
    val draggableState = androidx.compose.foundation.gestures.rememberDraggableState { delta ->
        onRatioChange((ratio + delta / (widthPx - dividerWidthPx).coerceAtLeast(1f)).coerceIn(minRatio, 1f - minRatio))
    }
    Column(
        Modifier.width(dividerWidth).fillMaxHeight().zIndex(1f)
            .draggable(
                state = draggableState,
                orientation = Orientation.Horizontal,
                onDragStopped = {
                    val target = snapSplitDividerRatio(ratio).coerceIn(minRatio, 1f - minRatio)
                    onDragFinished(target)
                    scope.launch {
                        val animation = Animatable(ratio)
                        animation.animateTo(target, spring(dampingRatio = 0.72f, stiffness = 420f)) {
                            onRatioChange(value)
                        }
                    }
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        AppTextButton(
            if (swapped) "Restore" else "Swap",
            onClick = onSwap,
            icon = AppIcons.Swap,
            modifier = Modifier.heightIn(min = 48.dp),
        )
        Box(
            Modifier.width(4.dp).height(56.dp)
                .background(NotePadTheme.tokens.borderStrong, androidx.compose.foundation.shape.CircleShape),
        )
        AppTextButton(
            "Close",
            onClick = onClose,
            icon = AppIcons.Close,
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
}

@Composable
private fun SplitDocumentPane(
    repo: NotePadRepository,
    notebookId: String,
    initialPageId: String?,
    recognizer: InkRecognizer,
    sourceProtector: ExportSourceProtector,
    modifier: Modifier = Modifier,
    initialSearchQuery: String? = null,
    searchTargetPageId: String? = null,
    onInitialSearchApplied: (String) -> Unit = {},
    onPageChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val pages by remember(repo, notebookId) { repo.pages(notebookId) }.collectAsState(initial = emptyList())
    var pageId by rememberSaveable(notebookId) { mutableStateOf(initialPageId) }
    var editingPdfPageId by rememberSaveable(notebookId) { mutableStateOf<String?>(null) }
    LaunchedEffect(initialPageId, pages, initialSearchQuery) {
        if (!initialSearchQuery.isNullOrBlank() &&
            initialPageId != null &&
            pages.any { it.id == initialPageId }
        ) {
            pageId = initialPageId
        } else if (pageId == null || pages.none { it.id == pageId }) {
            pageId = initialPageId ?: pages.firstOrNull()?.id
        }
    }
    val page = pages.firstOrNull { it.id == pageId }
    if (page == null) {
        SplitRecoveryState(
            message = stringResource(com.hashim.notepad.R.string.split_view_page_missing),
            onClose = onClose,
        )
        return
    }
    val writePdf = page.kind == PageKind.PDF && editingPdfPageId == page.id
    Box(modifier.fillMaxSize().clipToBounds()) {
        if (page.kind == PageKind.PDF && !writePdf) {
            PdfReadScreen(
                repo = repo,
                notebookId = notebookId,
                startPageId = page.id,
                onBack = onClose,
                initialSearchQuery = initialSearchQuery.takeIf { page.id == searchTargetPageId },
                onInitialSearchApplied = onInitialSearchApplied,
                onWrite = {
                    pageId = it
                    onPageChange(it)
                    editingPdfPageId = it
                },
            )
        } else {
            EditorScreen(
                repo = repo,
                notebookId = notebookId,
                pageId = page.id,
                recognizer = recognizer,
                sourceProtector = sourceProtector,
                onBack = {
                    if (writePdf) editingPdfPageId = null else onClose()
                },
                onNavigateToPage = {
                    pageId = it
                    onPageChange(it)
                },
            )
        }
    }
}
