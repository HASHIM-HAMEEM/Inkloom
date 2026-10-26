package com.hashim.notepad.ui

import com.hashim.notepad.pdf.PdfSourceCache

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.AudioRecording
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.displayHeightPt
import com.hashim.notepad.data.displayWidthPt
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.PdfMark
import com.hashim.notepad.pdf.PdfOutlineItem
import com.hashim.notepad.pdf.PdfOutlineRow
import com.hashim.notepad.pdf.PdfPageSource
import com.hashim.notepad.pdf.PdfPasswordVault
import com.hashim.notepad.pdf.PdfTextSearchHit
import com.hashim.notepad.pdf.PdfMarkGeometry
import com.hashim.notepad.pdf.PdfSearchResultKey
import com.hashim.notepad.pdf.PdfiumDispatcher
import com.hashim.notepad.pdf.chapterForPage
import com.hashim.notepad.pdf.flattenOutline
import com.hashim.notepad.pdf.outlinePathForPage
import com.hashim.notepad.pdf.searchPdfText
import com.hashim.notepad.pdf.PdfWordSnap
import com.hashim.notepad.search.TextNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import com.hashim.notepad.ui.icons.AppIcons
import java.util.Date
import java.text.DateFormat
import kotlinx.coroutines.launch

/** Tabs that can be requested by a toolbar shortcut. Keep this separate from the visual chip order. */
internal enum class PageSidebarTab(val index: Int) {
    PAGES(0),
    CONTENTS(1),
    MARKS(2),
    BOOKMARKS(3),
    SEARCH(4),
    AUDIO(5),
}

internal data class PageSidebarOpenState(
    val open: Boolean,
    val tab: PageSidebarTab,
)

/** A shortcut opens its requested tab, and tapping the same open shortcut collapses the pane. */
internal fun sidebarOpenState(
    current: PageSidebarOpenState,
    requested: PageSidebarTab,
): PageSidebarOpenState = if (current.open && current.tab == requested) {
    current.copy(open = false)
} else {
    PageSidebarOpenState(open = true, tab = requested)
}

/** The exact source tuple passed to the native search path; injectable only at its IO boundary. */
internal data class PdfSidebarAssetSearchRequest(
    val assetId: String,
    val file: File,
    val password: String?,
    val pages: List<Page>,
    val sourceRevision: String,
    val loadOcrWords: suspend (String, Int) -> List<com.hashim.notepad.data.OcrWord>,
    val loadManualRepairAccepted: suspend (String, Int, List<com.hashim.notepad.data.OcrWord>) -> Boolean,
)

private suspend fun searchSidebarAsset(
    context: Context,
    request: PdfSidebarAssetSearchRequest,
    query: String,
    onHit: suspend (PdfTextSearchHit) -> Unit,
) = searchPdfText(
    context = context,
    assetId = request.assetId,
    file = request.file,
    password = request.password,
    pages = request.pages,
    query = query,
    sourceRevision = request.sourceRevision,
    loadOcrWords = request.loadOcrWords,
    loadManualRepairAccepted = request.loadManualRepairAccepted,
    onHit = onHit,
)

internal suspend fun searchPageSidebar(
    context: Context,
    repo: NotePadRepository,
    assetId: String?,
    pages: List<Page>,
    marks: List<PdfMark>,
    query: String,
    searchAsset: suspend (PdfSidebarAssetSearchRequest, String, suspend (PdfTextSearchHit) -> Unit) -> Unit =
        { request, term, emit -> searchSidebarAsset(context, request, term, emit) },
    onResults: suspend (List<PdfTextSearchHit>) -> Unit = {},
): List<PdfTextSearchHit> {
    if (query.isBlank()) return emptyList()
    var results = emptyList<PdfTextSearchHit>()
    // A notebook can contain pages from its original PDF and one or more appended PDFs. Search
    // each asset with its own file, password, SHA and page-index subset; using the first asset for
    // every page would render/search later pages against the wrong source revision.
    val pagesByAsset = pages.asSequence()
        .filter { it.kind == PageKind.PDF && !it.assetId.isNullOrBlank() }
        .groupBy { it.assetId!! }
    val assetIds = buildList {
        assetId?.takeIf { it in pagesByAsset }?.let(::add)
        pagesByAsset.keys.filterNot { it in this }.forEach(::add)
    }
    for (id in assetIds) {
        val asset = repo.asset(id) ?: continue
        val request = PdfSidebarAssetSearchRequest(
            assetId = id,
            file = File(asset.localPath),
            password = PdfPasswordVault(context).read(asset.id),
            pages = pagesByAsset.getValue(id),
            loadOcrWords = { pageId, pageIndex -> repo.ocrWords(pageId, asset.sha256, pageIndex) },
            sourceRevision = asset.sha256,
            loadManualRepairAccepted = { pageId, pageIndex, words ->
                com.hashim.notepad.pdf.FilePdfOcrManualRepairStore(context).isAccepted(
                    pageId,
                    com.hashim.notepad.pdf.PdfOcrSourceToken(id, asset.sha256, pageIndex),
                    words,
                )
            },
        )
        searchAsset(request, query) { hit ->
            // The native PDF index is local to an asset, but reader navigation/labels are global.
            val notebookIndex = pages.indexOfFirst { it.id == hit.pageId }
            if (notebookIndex < 0) return@searchAsset
            results = results + hit.copy(pageIndex = notebookIndex)
            onResults(results)
        }
    }
    val normalizedQuery = TextNormalizer.normalize(query).text
    if (normalizedQuery.isNotEmpty()) {
        val markHits = marks.asSequence().filterNot(PdfMark::deleted).mapNotNull { mark ->
            val combined = listOf(mark.text, mark.note.orEmpty()).filter(String::isNotBlank).joinToString(" ")
            val normalized = TextNormalizer.normalize(combined)
            val at = normalized.text.indexOf(normalizedQuery)
            if (mark.pageId.isBlank() || at < 0) null else {
                val pageIndex = pages.indexOfFirst { it.id == mark.pageId }.coerceAtLeast(0)
                PdfTextSearchHit(
                    pageId = mark.pageId,
                    pageIndex = pageIndex,
                    snippet = combined,
                    matchStart = mark.charStart ?: at,
                    matchEnd = mark.charEnd ?: at + normalizedQuery.length,
                    snippetMatchStart = at,
                    snippetMatchEnd = at + normalizedQuery.length,
                    rects = PdfWordSnap.topLeftRects(mark.quads, pages.getOrNull(pageIndex)?.heightPt ?: 0f),
                    resultKey = PdfSearchResultKey.mark(mark.id),
                )
            }
        }.toList()
        if (markHits.isNotEmpty()) {
            results = results + markHits
            onResults(results)
        }
    }
    return results
}

internal fun outlinePageTarget(pages: List<Page>, assetId: String?, pageIndex: Int): Page? =
    if (assetId == null) null else pages.firstOrNull {
        it.kind == PageKind.PDF && it.assetId == assetId && it.pdfPageIndex == pageIndex
    }

@Composable
internal fun PageSidebar(
    repo: NotePadRepository,
    pages: List<Page>,
    currentPageId: String,
    onPageSelected: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onSearchHit: (PdfTextSearchHit) -> Unit = {},
    onSearchResults: (List<PdfTextSearchHit>) -> Unit = {},
    initialQuery: String = "",
    onQueryChange: (String) -> Unit = {},
    searchRefreshKey: Any? = null,
    onAudioRecordingSelected: (String) -> Unit = {},
    initialTab: PageSidebarTab = PageSidebarTab.PAGES,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val t = NotePadTheme.tokens
    var selectedTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var searchHits by remember { mutableStateOf(emptyList<PdfTextSearchHit>()) }
    var searching by remember { mutableStateOf(false) }
    var outline by remember { mutableStateOf(emptyList<PdfOutlineItem>()) }
    var outlineLoading by remember { mutableStateOf(false) }
    var expandedPaths by remember { mutableStateOf(emptySet<List<Int>>()) }
    var marks by remember { mutableStateOf(emptyList<PdfMark>()) }
    var markColorFilter by remember { mutableStateOf<Int?>(null) }
    var deletedAudio by remember { mutableStateOf<AudioRecording?>(null) }
    var renamingAudioId by remember { mutableStateOf<String?>(null) }
    var editedAudioTitle by remember { mutableStateOf("") }
    val tabListState = rememberLazyListState()
    LaunchedEffect(selectedTab) {
        tabListState.animateScrollToItem(selectedTab)
    }
    LaunchedEffect(initialTab) { selectedTab = initialTab.index }
    LaunchedEffect(initialQuery) { if (initialQuery.isNotBlank()) query = initialQuery }
    val assetId = pages.firstOrNull { it.kind == PageKind.PDF }?.assetId
    val currentPage = pages.firstOrNull { it.id == currentPageId }
    val outlineAssetId = currentPage?.takeIf { it.kind == PageKind.PDF }?.assetId
    val outlineAsset by remember(repo, outlineAssetId) {
        outlineAssetId?.let(repo::observeAsset) ?: kotlinx.coroutines.flow.flowOf(null)
    }.collectAsState(initial = null)
    val notebookId = pages.firstOrNull()?.notebookId
    val audioRecordings by (notebookId?.let(repo::audioRecordings)
        ?: remember { kotlinx.coroutines.flow.flowOf(emptyList()) }).collectAsState(initial = emptyList())
    val currentPdfIndex = currentPage?.pdfPageIndex ?: pages.indexOfFirst { it.id == currentPageId }
    val currentOutlinePath = outlinePathForPage(outline, currentPdfIndex)
    val activeChapter = chapterForPage(outline, currentPdfIndex)
    val contextPaths = currentOutlinePath?.indices?.map { currentOutlinePath.take(it + 1) }?.toSet().orEmpty()
    val outlineRows = flattenOutline(outline, expandedPaths)

    LaunchedEffect(outlineAssetId, outlineAsset) {
        expandedPaths = emptySet()
        outlineLoading = outlineAssetId != null
        outline = emptyList()
        val asset = outlineAsset?.takeIf { it.id == outlineAssetId }
        if (asset != null) {
            outline = withContext(PdfiumDispatcher.dispatcher) {
                runCatching {
                    PdfSourceCache.withSource(context, File(asset.localPath), PdfPasswordVault(context).read(asset.id)) { it.tableOfContents() }
                }.getOrDefault(emptyList())
            }
        }
        outlineLoading = false
    }
    LaunchedEffect(currentOutlinePath) {
        if (currentOutlinePath != null) expandedPaths = contextPaths
    }
    LaunchedEffect(pages.firstOrNull()?.notebookId) {
        val notebookId = pages.firstOrNull()?.notebookId ?: return@LaunchedEffect
        repo.pdfMarks(notebookId).collect { marks = it.filterNot(PdfMark::deleted) }
    }
    LaunchedEffect(query, assetId, pages, marks, searchRefreshKey) {
        searchHits = emptyList()
        onSearchResults(emptyList())
        val id = assetId ?: return@LaunchedEffect
        if (query.isBlank()) return@LaunchedEffect
        delay(250)
        searching = true
        try {
            searchPageSidebar(
                context = context,
                repo = repo,
                assetId = id,
                pages = pages,
                marks = marks,
                query = query,
            ) { hit ->
                withContext(Dispatchers.Main.immediate) {
                    searchHits = hit
                    onSearchResults(searchHits)
                }
            }
        } finally {
            searching = false
        }
    }

    Column(modifier.background(t.sidebar).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(
                state = tabListState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(listOf("Pages", "Contents", "Marks", "Bookmarks", "Search", "Audio")) { index, title ->
                    AppChip(title, selected = selectedTab == index, onClick = { selectedTab = index })
                }
            }
            AppIconButton(AppIcons.Close, "Close page sidebar", onClick = onClose, filled = true, tint = t.ink2)
        }
        Hairline(Modifier.padding(horizontal = 12.dp))
        when (selectedTab) {
            0, 3 -> {
                val visible = pages.withIndex().filter { selectedTab == 0 || it.value.bookmarked }
                if (selectedTab == 3 && visible.isEmpty()) {
                    EmptySidebar("No bookmarks yet")
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(visible, key = { _, item -> "page:${item.value.id}" }) { _, indexedPage ->
                            val page = indexedPage.value
                            Column(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(Radius.card))
                                    .background(if (page.id == currentPageId) t.accentSoft else Color.Transparent)
                                    .clickable { onPageSelected(page.id) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(Modifier.height(160.dp).aspectRatio(page.displayWidthPt / page.displayHeightPt)) {
                                    PagePreview(
                                        repo = repo,
                                        page = page,
                                        paperColor = t.page,
                                        modifier = Modifier.fillMaxSize()
                                            .clip(RoundedCornerShape(Radius.sm))
                                            .border(
                                                if (page.id == currentPageId) 2.dp else 1.dp,
                                                if (page.id == currentPageId) t.accent else t.border,
                                                RoundedCornerShape(Radius.sm),
                                            ),
                                    )
                                    Box(
                                        Modifier.align(Alignment.TopStart).padding(6.dp)
                                            .clip(RoundedCornerShape(Radius.sm)).background(t.surface.copy(alpha = 0.94f))
                                            .padding(horizontal = 7.dp, vertical = 3.dp),
                                    ) {
                                        Text("${indexedPage.index + 1}", style = MaterialTheme.typography.labelSmall, color = t.ink)
                                    }
                                    if (page.bookmarked) {
                                        androidx.compose.material3.Icon(
                                            AppIcons.BookmarkCheck,
                                            "Bookmarked page ${indexedPage.index + 1}",
                                            tint = t.accentInk,
                                            modifier = Modifier.align(Alignment.TopEnd).padding(7.dp).size(18.dp),
                                        )
                                    }
                                }
                                Text("Page ${indexedPage.index + 1}", style = MaterialTheme.typography.labelLarge, color = if (page.id == currentPageId) t.accentInk else t.ink2)
                            }
                        }
                    }
                }
            }
            1 -> {
                when {
                    outlineLoading -> EmptySidebar("Loading contents…")
                    outline.isEmpty() -> EmptySidebar("No contents in this PDF")
                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(outlineRows, key = { "contents:${it.path.joinToString(".")}" }) { row ->
                            OutlineRow(
                                row = row,
                                selected = row.item == activeChapter,
                                expanded = row.path in expandedPaths,
                                onExpand = {
                                    expandedPaths = expandedPaths.toMutableSet().apply {
                                        if (contains(row.path)) remove(row.path) else add(row.path)
                                    }
                                },
                                onClick = {
                                    val target = outlinePageTarget(pages, outlineAssetId, row.item.pageIndex)
                                    target?.let { onPageSelected(it.id) }
                                },
                            )
                        }
                    }
                }
            }
            2 -> {
                val visibleMarks = marks.filter { markColorFilter == null || it.colorArgb == markColorFilter }
                    .groupBy { it.pageId }
                if (marks.isEmpty()) {
                    EmptySidebar("No marks yet")
                } else {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("All", Modifier.clickable { markColorFilter = null }, color = MaterialTheme.colorScheme.primary)
                            marks.map { it.colorArgb }.distinct().forEach { color ->
                                Box(
                                    Modifier.padding(2.dp).width(18.dp).height(18.dp)
                                        .clip(RoundedCornerShape(50)).background(Color(color))
                                        .clickable { markColorFilter = if (markColorFilter == color) null else color },
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                "Export",
                                Modifier.clickable {
                                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "text/markdown"
                                        putExtra(android.content.Intent.EXTRA_TEXT, PdfMarkGeometry.markdown(marks))
                                    }
                                    context.startActivity(android.content.Intent.createChooser(send, "Export marks"))
                                },
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        LazyColumn(Modifier.fillMaxSize()) {
                            visibleMarks.forEach { (pageId, pageMarks) ->
                                val pageNumber = pages.indexOfFirst { it.id == pageId } + 1
                                item(key = "marks-page:$pageId") {
                                    Text(
                                        "Page $pageNumber",
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                items(pageMarks, key = { "pdf-mark:${it.id}" }) { mark ->
                                    Column(
                                        Modifier.fillMaxWidth().clickable {
                                            pages.firstOrNull { it.id == pageId }?.let { onPageSelected(it.id) }
                                        }.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(mark.text.ifBlank { mark.kind.db.replaceFirstChar(Char::uppercase) }, maxLines = 2)
                                        mark.note?.takeIf(String::isNotBlank)?.let {
                                            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            5 -> {
                if (audioRecordings.isEmpty() && deletedAudio == null) {
                    EmptySidebar("No recordings yet")
                } else {
                    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        deletedAudio?.let { deleted ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Recording deleted", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                AppTextButton("Undo", onClick = {
                                    scope.launch { repo.setAudioRecordingDeleted(deleted.id, false) }
                                    deletedAudio = null
                                })
                            }
                        }
                        if (audioRecordings.isEmpty()) {
                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Text("No recordings yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                                items(audioRecordings, key = { "audio:${it.id}" }) { recording ->
                                Column(
                                    Modifier.fillMaxWidth().clickable { onAudioRecordingSelected(recording.id) }
                                        .padding(vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    if (renamingAudioId == recording.id) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            AppTextField(value = editedAudioTitle, onValueChange = { editedAudioTitle = it }, modifier = Modifier.weight(1f), singleLine = true)
                                            AppTextButton("Save", onClick = {
                                                scope.launch { repo.renameAudioRecording(recording.id, editedAudioTitle) }
                                                renamingAudioId = null
                                            })
                                        }
                                    } else {
                                        Text(recording.title, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                                    }
                                    Text(
                                        "${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(recording.startedAt))} · ${formatRecordingDuration(recording.durationMs)}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    Row {
                                        AppTextButton("Rename", onClick = {
                                            editedAudioTitle = recording.title
                                            renamingAudioId = recording.id
                                        })
                                        AppTextButton("Delete", onClick = {
                                            scope.launch { repo.setAudioRecordingDeleted(recording.id, true) }
                                            deletedAudio = recording
                                        })
                                    }
                                }
                                AppDivider()
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    AppTextField(value = query, onValueChange = {
                            query = it
                            onQueryChange(it)
                        }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = "Search this PDF")
                    Spacer(Modifier.height(8.dp))
                    if (searching && searchHits.isEmpty()) AppSpinner(Modifier.align(Alignment.CenterHorizontally).padding(16.dp), size = 22.dp)
                    if (searchHits.isEmpty() && !searching && query.isNotBlank()) {
                        Text("No matches", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
                    }
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(searchHits, key = { it.resultKey }) { hit ->
                            val pageNumber = pages.indexOfFirst { it.id == hit.pageId } + 1
                            Column(
                                Modifier.fillMaxWidth().clickable {
                                    onPageSelected(hit.pageId)
                                    onSearchHit(hit)
                                }.padding(vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("Page $pageNumber", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                val scriptFont = rememberScriptFontFamily(hit.snippet)
                                Text(
                                    buildAnnotatedString {
                                        append(hit.snippet.substring(0, hit.snippetMatchStart))
                                        withStyle(SpanStyle(background = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))) {
                                            append(hit.snippet.substring(hit.snippetMatchStart, hit.snippetMatchEnd))
                                        }
                                        append(hit.snippet.substring(hit.snippetMatchEnd))
                                    },
                                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content, fontFamily = scriptFont),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatRecordingDuration(timeMs: Long): String {
    val totalSeconds = (timeMs.coerceAtLeast(0) / 1000).toInt()
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}

@Composable
private fun EmptySidebar(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun OutlineRow(
    row: PdfOutlineRow,
    selected: Boolean,
    expanded: Boolean,
    onExpand: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick)
            .padding(start = (4 + row.depth * 12).dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.item.children.isNotEmpty()) {
            val collapsedIcon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) AppIcons.ChevronLeft else AppIcons.ChevronRight
            AppIconButton(
                if (expanded) AppIcons.ChevronDown else collapsedIcon,
                if (expanded) "Collapse ${row.item.title}" else "Expand ${row.item.title}",
                onClick = onExpand,
                size = 48.dp,
                glyphSize = 18.dp,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Spacer(Modifier.width(48.dp))
        }
        Text(
            row.item.title,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
        )
    }
}
