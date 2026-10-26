package com.hashim.notepad.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.displayHeightPt
import com.hashim.notepad.data.displayWidthPt
import com.hashim.notepad.export.BundleCodec
import com.hashim.notepad.export.PdfExportOptions
import com.hashim.notepad.export.PdfExporter
import com.hashim.notepad.ink.StrokeStore
import com.hashim.notepad.pdf.PdfImporter
import com.hashim.notepad.pdf.PdfPasswordIncorrectException
import com.hashim.notepad.pdf.PdfPasswordRequiredException
import com.hashim.notepad.recognition.BulkIndexCoordinator
import com.hashim.notepad.recognition.InkRecognizer
import com.hashim.notepad.recognition.RecognitionCandidatePolicy
import com.hashim.notepad.ui.icons.AppIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

private val PAGE_TEMPLATES = listOf(
    PageKind.BLANK to "Blank",
    PageKind.LINED to "Lined",
    PageKind.GRID to "Grid",
    PageKind.DOTS to "Dots",
    PageKind.CORNELL to "Cornell",
    PageKind.MUSIC to "Music",
)

private data class PageTemplateRequest(val page: Page, val insertAfter: Boolean)

/** One labelled checkbox row in the export dialog; the whole row toggles. */
@Composable
private fun ExportOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.sm))
            .combinedClickable(interactionSource = interaction, indication = null, onClick = { onChange(!checked) })
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = NotePadTheme.tokens.ink)
        AppCheckbox(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PageRangeFields(from: String, onFrom: (String) -> Unit, to: String, onTo: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppTextField(from, onFrom, Modifier.weight(1f), label = "From", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        AppTextField(to, onTo, Modifier.weight(1f), label = "To", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
}

/** One notebook: its pages as live thumbnails. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PagesScreen(
    repo: NotePadRepository, notebookId: String, exporter: PdfExporter, recognizer: InkRecognizer, bundles: BundleCodec,
    importer: PdfImporter,
    onBack: () -> Unit, onOpenPage: (String) -> Unit, showBack: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val t = NotePadTheme.tokens
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    val gutter = if (wide) 28.dp else 16.dp
    var busy by remember { mutableStateOf<String?>(null) }
    val pages by remember(repo, notebookId) { repo.pages(notebookId) }.collectAsState(initial = emptyList())
    var displayedPages by remember(notebookId) { mutableStateOf(emptyList<Page>()) }
    LaunchedEffect(pages) { displayedPages = pages }
    val notebooks by remember(repo) { repo.notebooks() }.collectAsState(initial = emptyList())
    val notebook = notebooks.firstOrNull { it.id == notebookId }
    val title = notebook?.title ?: ""
    val paper = notebook?.let { paperOf(it) } ?: Color.White
    val languageLabel = InkRecognizer.LANGUAGES.firstOrNull { it.first == notebook?.language }?.second
    var showAdd by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showExportOptions by remember { mutableStateOf(false) }
    var showExtractRange by remember { mutableStateOf(false) }
    var extractTitle by remember { mutableStateOf("") }
    var exportFrom by remember { mutableStateOf("1") }
    var exportTo by remember { mutableStateOf(pages.size.coerceAtLeast(1).toString()) }
    var includeInk by remember { mutableStateOf(true) }
    var includeImages by remember { mutableStateOf(true) }
    var includeText by remember { mutableStateOf(true) }
    var includeMarks by remember { mutableStateOf(true) }
    var flattenMarks by remember { mutableStateOf(false) }
    var managePage by remember { mutableStateOf<Page?>(null) }
    var templateRequest by remember { mutableStateOf<PageTemplateRequest?>(null) }
    var deletePage by remember { mutableStateOf<Page?>(null) }
    var appendPasswordUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var appendPassword by remember { mutableStateOf("") }
    var appendPasswordError by remember { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()
    val reorderState = rememberReorderableLazyGridState(gridState) { from, to ->
        val fromIndex = from.index - 1
        val toIndex = to.index - 1
        if (fromIndex in displayedPages.indices && toIndex in displayedPages.indices) {
            displayedPages = displayedPages.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        }
    }

    fun run(label: String, block: suspend () -> Unit) {
        scope.launch {
            busy = label
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                Toast.makeText(context, "${label.trimEnd('…')} failed: ${error.message}", Toast.LENGTH_LONG).show()
            } finally {
                busy = null
            }
        }
    }

    fun openExport() {
        exportTo = pages.size.coerceAtLeast(1).toString()
        showExportOptions = true
    }

    fun appendPdf(uri: android.net.Uri, password: String? = null) {
        run("Appending PDF…") {
            try {
                val result = importer.appendToNotebook(notebookId, uri, password) { progress ->
                    scope.launch {
                        busy = when {
                            progress.percent < 60 -> "Copying PDF ${progress.percent}%…"
                            progress.percent < 75 -> "Validating PDF…"
                            progress.percent < 100 -> "Adding PDF pages…"
                            else -> "PDF pages added"
                        }
                    }
                }
                appendPasswordUri = null
                appendPassword = ""
                appendPasswordError = null
                val message = if (result.ocrQueued) {
                    "PDF pages added; indexing queued"
                } else {
                    "PDF pages added; indexing unavailable — use Recognise handwriting later"
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            } catch (error: PdfPasswordRequiredException) {
                appendPasswordUri = uri
                appendPassword = ""
                appendPasswordError = "This PDF requires a password."
            } catch (error: PdfPasswordIncorrectException) {
                appendPasswordUri = uri
                appendPasswordError = "Incorrect PDF password. Try again."
            }
        }
    }

    val appendPdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { appendPdf(it) }
    }

    Box(Modifier.fillMaxSize().background(t.bg), contentAlignment = Alignment.TopCenter) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(if (wide) 180.dp else 140.dp),
            modifier = Modifier.fillMaxSize().libraryWidth(),
            state = gridState,
            contentPadding = PaddingValues(start = gutter, end = gutter, top = 0.dp, bottom = if (wide) 64.dp else 120.dp),
            horizontalArrangement = Arrangement.spacedBy(if (wide) 24.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (wide) 26.dp else 18.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "pages-header") {
                Column(Modifier.statusBarsPadding().padding(bottom = 2.dp)) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (showBack) BackButton(onClick = onBack, modifier = Modifier.padding(end = 2.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleLarge,
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(pageCountLabel(pages.size), style = MaterialTheme.typography.labelMedium, color = t.ink2)
                        }
                        AppIconButton(AppIcons.Share, "Export notebook as PDF", onClick = ::openExport)
                        AppIconButton(AppIcons.More, "More notebook actions", onClick = { showMore = true })
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(start = if (showBack) 56.dp else 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (languageLabel != null) {
                            Icon(AppIcons.Languages, "Language", tint = t.ink3, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(languageLabel, style = MaterialTheme.typography.labelMedium, color = t.ink2)
                        }
                        Spacer(Modifier.weight(1f))
                        if (wide) AppButton("Add page", onClick = { showAdd = true }, kind = ButtonKind.Accent, icon = AppIcons.Plus, size = ButtonSize.Small)
                    }
                    AnimatedVisibility(busy != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                        Column(Modifier.padding(top = 14.dp)) {
                            Text(busy.orEmpty(), style = MaterialTheme.typography.labelMedium, color = t.ink2)
                            AppProgressBar(null, Modifier.padding(top = 6.dp).fillMaxWidth())
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
            itemsIndexed(displayedPages, key = { _, p -> p.id }, contentType = { _, _ -> "page" }) { index, page ->
                ReorderableItem(reorderState, key = page.id) { isDragging ->
                    val dragHandle: @Composable () -> Unit = {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).longPressDraggableHandle(
                                onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                                onDragStopped = {
                                    haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                    val targetIndex = displayedPages.indexOfFirst { it.id == page.id }
                                    if (targetIndex >= 0) scope.launch {
                                        runCatching { repo.movePage(page.id, targetIndex) }
                                            .onFailure { Toast.makeText(context, "Could not reorder page: ${it.message}", Toast.LENGTH_LONG).show() }
                                    }
                                },
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(AppIcons.Grip, "Hold to reorder page ${index + 1}", modifier = Modifier.size(18.dp), tint = t.ink3)
                        }
                    }
                    PageTile(
                        repo = repo,
                        page = page,
                        number = index + 1,
                        paper = paper,
                        dragging = isDragging,
                        modifier = Modifier.animateItem(),
                        onClick = { onOpenPage(page.id) },
                        onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); managePage = page },
                        dragHandle = dragHandle.takeIf { displayedPages.size > 1 },
                    )
                }
            }
            if (pages.isNotEmpty()) item(key = "add-page", contentType = "add-page") {
                AddPageTile(aspect = pages.last().let { it.displayWidthPt / it.displayHeightPt }, onClick = { showAdd = true })
            }
        }
        if (!wide) AppFab(
            AppIcons.Plus, "Add page", onClick = { showAdd = true }, text = "Page",
            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
        )
    }

    if (appendPasswordUri != null) AppAlertDialog(
        onDismissRequest = {
            appendPasswordUri = null
            appendPassword = ""
            appendPasswordError = null
        },
        title = { Text("Password-protected PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Enter the password to append this PDF. Cancel leaves the notebook unchanged.")
                appendPasswordError?.let { Text(it, color = t.danger) }
                AppTextField(
                    value = appendPassword,
                    onValueChange = { appendPassword = it; appendPasswordError = null },
                    label = "PDF password",
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            AppButton("Append", onClick = {
                val uri = appendPasswordUri ?: return@AppButton
                appendPasswordError = null
                appendPdf(uri, appendPassword)
            }, enabled = appendPassword.isNotEmpty(), size = ButtonSize.Small)
        },
        dismissButton = {
            AppTextButton("Cancel", onClick = {
                appendPasswordUri = null
                appendPassword = ""
                appendPasswordError = null
            }, color = t.ink2)
        },
    )

    if (showMore) AppSheet(onDismissRequest = { showMore = false }, title = title, subtitle = pageCountLabel(pages.size)) {
        SheetSection("Search")
        SheetRow(AppIcons.SpellCheck, "Recognise handwriting", "Index every page for search (${languageLabel ?: "ar"})") {
            showMore = false
            run("Recognising…") {
                val lang = notebook?.language ?: "ar"
                val languages = RecognitionCandidatePolicy.languageOrder(
                    lang,
                    RecognitionCandidatePolicy.fallbackLanguagesFor(lang),
                )
                val summary = BulkIndexCoordinator(
                    loadStrokes = repo::loadStrokes,
                    ensureModel = recognizer::ensureModel,
                    recognizeCandidates = { page, bytes, recognitionLanguage ->
                        val strokes = StrokeStore.decode(bytes)
                        recognizer.recognizeCandidates(
                            strokes,
                            recognitionLanguage,
                            page.widthPt,
                            page.heightPt,
                            preContext = "",
                        )
                    },
                    saveRecognition = { pageId, candidate ->
                        repo.saveRecognition(pageId, "ink", candidate.language, candidate.text)
                    },
                    saveCurrentRecognition = { pageId, bytes, candidate ->
                        repo.saveInkRecognitionIfUnchanged(pageId, bytes, candidate.language, candidate.text)
                    },
                ).index(
                    pages = pages,
                    preferredLanguage = lang,
                    fallbackLanguages = languages.drop(1),
                )
                Toast.makeText(context, summary.message(), Toast.LENGTH_LONG).show()
            }
        }
        SheetSection("Pages")
        SheetRow(AppIcons.FilePlus, "Append PDF", "Add pages from another PDF") {
            showMore = false
            appendPdfPicker.launch(arrayOf("application/pdf"))
        }
        SheetRow(AppIcons.CopyPlus, "Extract page range", "Create a notebook from selected pages") {
            showMore = false
            exportTo = pages.size.coerceAtLeast(1).toString()
            extractTitle = "$title excerpt"
            showExtractRange = true
        }
        SheetSection("Export")
        SheetRow(AppIcons.Share, "Export as PDF", "Flattened, opens anywhere") {
            showMore = false
            openExport()
        }
        SheetRow(AppIcons.Archive, "Export notebook bundle", "Lossless .notepad.zip") {
            showMore = false
            run("Exporting bundle…") {
                val dir = java.io.File(context.cacheDir, "exports").apply { mkdirs() }
                val f = java.io.File(dir, title.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "notebook" } + ".notepad.zip")
                f.outputStream().use { bundles.export(notebookId, it) }
                val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", f)
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply { type = "application/zip"; putExtra(android.content.Intent.EXTRA_STREAM, uri); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                context.startActivity(android.content.Intent.createChooser(send, "Export notebook bundle"))
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (showExportOptions) AppAlertDialog(
        onDismissRequest = { showExportOptions = false },
        icon = { Icon(AppIcons.Share, null, Modifier.size(22.dp)) },
        title = { Text("Export PDF") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Pages 1–${pages.size}", style = MaterialTheme.typography.labelLarge, color = t.ink2)
                PageRangeFields(exportFrom, { exportFrom = it }, exportTo, { exportTo = it })
                Spacer(Modifier.height(6.dp))
                Text("Include", style = MaterialTheme.typography.labelLarge, color = t.ink2)
                ExportOption("Ink", includeInk) { includeInk = it }
                ExportOption("Images", includeImages) { includeImages = it }
                ExportOption("Text", includeText) { includeText = it }
                ExportOption("Marks", includeMarks) { includeMarks = it }
                ExportOption("Flatten marks", flattenMarks) { flattenMarks = it }
            }
        },
        confirmButton = {
            AppButton("Export", onClick = {
                val first = exportFrom.toIntOrNull()
                val last = exportTo.toIntOrNull()
                if (first == null || last == null || first !in 1..pages.size || last !in first..pages.size) {
                    Toast.makeText(context, "Choose a valid page range", Toast.LENGTH_SHORT).show()
                } else {
                    showExportOptions = false
                    run("Exporting…") {
                        val options = PdfExportOptions((first - 1)..(last - 1), includeInk, includeImages, includeText, includeMarks, flattenMarks)
                        val output = exporter.exportNotebook(notebookId, title, options) { completed, total ->
                            if (completed == total || completed % 10 == 0) scope.launch { busy = "Exporting $completed / $total…" }
                        }
                        exporter.share(output)
                    }
                }
            }, size = ButtonSize.Small)
        },
        dismissButton = { AppTextButton("Cancel", onClick = { showExportOptions = false }) },
    )

    if (showExtractRange) AppAlertDialog(
        onDismissRequest = { showExtractRange = false },
        icon = { Icon(AppIcons.CopyPlus, null, Modifier.size(22.dp)) },
        title = { Text("Extract pages") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppTextField(extractTitle, { extractTitle = it }, Modifier.fillMaxWidth(), label = "Notebook name")
                PageRangeFields(exportFrom, { exportFrom = it }, exportTo, { exportTo = it })
            }
        },
        confirmButton = {
            AppButton("Extract", onClick = {
                val first = exportFrom.toIntOrNull()
                val last = exportTo.toIntOrNull()
                if (first == null || last == null || first !in 1..pages.size || last !in first..pages.size) {
                    Toast.makeText(context, "Choose a valid page range", Toast.LENGTH_SHORT).show()
                } else {
                    showExtractRange = false
                    run("Extracting pages…") { repo.extractPageRange(notebookId, first, last, extractTitle) }
                }
            }, size = ButtonSize.Small)
        },
        dismissButton = { AppTextButton("Cancel", onClick = { showExtractRange = false }) },
    )

    managePage?.let { page ->
        val number = displayedPages.indexOfFirst { it.id == page.id } + 1
        AppSheet(onDismissRequest = { managePage = null }, title = "Page $number", subtitle = title) {
            SheetRow(AppIcons.InsertPage, "Insert page after", "Choose a template") {
                templateRequest = PageTemplateRequest(page, insertAfter = true)
                managePage = null
            }
            SheetRow(AppIcons.Copy, "Duplicate", "Copy this page and its content") {
                managePage = null
                run("Duplicating…") { repo.duplicatePage(page.id) }
            }
            SheetRow(if (page.bookmarked) AppIcons.BookmarkCheck else AppIcons.BookmarkPlus, if (page.bookmarked) "Remove bookmark" else "Bookmark page", "Jump back from the page sidebar") {
                managePage = null
                run("Updating bookmark…") { repo.setPageBookmarked(page.id, !page.bookmarked) }
            }
            if (page.kind != PageKind.PDF) SheetRow(AppIcons.LayoutTemplate, "Change template", "Blank, lined, grid, dots, Cornell or music") {
                templateRequest = PageTemplateRequest(page, insertAfter = false)
                managePage = null
            }
            if (page.kind == PageKind.PDF) SheetRow(AppIcons.RotateCw, "Rotate 90°", "Rotate this page in reader and export") {
                managePage = null
                run("Rotating page…") { repo.setPageRotation(page.id, page.rotation + 90) }
            }
            SheetRow(AppIcons.Trash, "Delete", "Remove this page and its content", t.danger) {
                deletePage = page
                managePage = null
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showAdd || templateRequest != null) {
        val request = templateRequest
        val pickerTitle = when {
            showAdd -> "Add page"
            request?.insertAfter == true -> "Insert page after"
            else -> "Change template"
        }
        val currentKind = request?.takeIf { !it.insertAfter }?.page?.kind
        AppSheet(onDismissRequest = { showAdd = false; templateRequest = null }, title = pickerTitle, subtitle = "Choose a paper template", scrollable = false) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(96.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                items(PAGE_TEMPLATES) { (kind, label) ->
                    TemplateOption(
                        repo = repo,
                        notebookId = notebookId,
                        kind = kind,
                        label = label,
                        paper = paper,
                        selected = currentKind == kind,
                        onClick = {
                            scope.launch {
                                runCatching {
                                    when {
                                        request == null -> repo.addPage(notebookId, kind)
                                        request.insertAfter -> repo.addPage(notebookId, kind, afterSortKey = request.page.sortKey)
                                        else -> {
                                            repo.setPageKind(request.page.id, kind)
                                            null
                                        }
                                    }
                                }.onSuccess { newPageId ->
                                    showAdd = false
                                    templateRequest = null
                                    if (request == null) onOpenPage(requireNotNull(newPageId))
                                }.onFailure {
                                    Toast.makeText(context, "Could not update page: ${it.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    deletePage?.let { page ->
        ConfirmDialog(
            title = "Delete page?",
            message = "This page and its content will be removed from the notebook.",
            confirmLabel = "Delete",
            onConfirm = {
                deletePage = null
                run("Deleting…") { repo.deletePage(page.id) }
            },
            onDismiss = { deletePage = null },
            destructive = true,
            icon = AppIcons.Trash,
        )
    }
}

@Composable
private fun TemplateOption(
    repo: NotePadRepository,
    notebookId: String,
    kind: PageKind,
    label: String,
    paper: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(Radius.sm)
    Column(
        Modifier.clip(RoundedCornerShape(Radius.md))
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick)
            .pressable(interaction)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PagePreview(
            repo,
            Page("preview-$kind", notebookId, 0.0, kind, null, null, 595f, 842f, 0, 0),
            paper,
            Modifier.fillMaxWidth().aspectRatio(0.707f).softShadow(shape, 0.dp).clip(shape)
                .border(if (selected) 2.dp else Spec.hairline, if (selected) t.accent else t.border, shape),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) t.accentInk else t.ink,
        )
    }
}

/** Dashed sheet at the end of the grid: the most obvious place to add the next page. */
@Composable
private fun AddPageTile(aspect: Float, onClick: () -> Unit) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val radius = Radius.md
    Column {
        Box(
            Modifier.fillMaxWidth().aspectRatio(aspect.coerceIn(0.5f, 1.6f))
                .clip(RoundedCornerShape(radius))
                .combinedClickable(interactionSource = interaction, indication = null, onClickLabel = "Add page", onClick = onClick)
                .pressable(interaction)
                .drawBehind {
                    val stroke = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())))
                    drawRoundRect(t.borderStrong, cornerRadius = CornerRadius(radius.toPx()), style = stroke)
                },
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(44.dp).background(t.surface2, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(AppIcons.Plus, null, tint = t.ink2, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text("Add page", style = MaterialTheme.typography.labelLarge, color = t.ink2)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PageTile(
    repo: NotePadRepository,
    page: Page,
    number: Int,
    paper: Color,
    dragging: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    dragHandle: (@Composable () -> Unit)?,
) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        when { dragging -> 1.04f; pressed -> Motion.pressScale; else -> 1f },
        tween(Motion.short, easing = Motion.emphasized), label = "page-press",
    )
    val shape = RoundedCornerShape(Radius.sm)
    val isPdf = page.kind == PageKind.PDF
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(page.displayWidthPt / page.displayHeightPt)
                .softShadow(shape, if (dragging) 6.dp else 0.dp)
                .clip(shape)
                .background(if (isPdf) t.page else paper)
                .border(Spec.hairline, t.border, shape)
                .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClickLabel = "Page $number actions", onLongClick = onLongClick),
        ) {
            PagePreview(repo, page, if (isPdf) t.page else paper, Modifier.fillMaxSize())
            Box(
                Modifier.align(Alignment.TopStart).padding(8.dp)
                    .clip(RoundedCornerShape(Radius.sm))
                    .background(t.surface.copy(alpha = 0.94f))
                    .border(Spec.hairline, t.border, RoundedCornerShape(Radius.sm))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("$number", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            }
            if (page.bookmarked) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(30.dp)
                        .clip(CircleShape).background(t.accentSoft)
                        .border(Spec.hairline, t.accent.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.BookmarkCheck, "Bookmarked page $number", tint = t.accentInk, modifier = Modifier.size(17.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Page $number", style = MaterialTheme.typography.labelLarge, color = t.ink, modifier = Modifier.padding(start = 2.dp))
            if (isPdf) Text("  PDF", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = t.ink3)
            Spacer(Modifier.weight(1f))
            dragHandle?.invoke()
            AppIconButton(AppIcons.More, "Page $number actions", onClick = onLongClick, size = 36.dp, glyphSize = 18.dp, tint = t.ink3)
        }
    }
}

/** Small accent ribbon hanging from the top edge of a bookmarked page. */
@Composable
private fun BookmarkRibbon(modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    Box(
        modifier.size(width = 14.dp, height = 22.dp).drawBehind {
            val notch = size.height * 0.28f
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height)
                lineTo(size.width / 2f, size.height - notch); lineTo(0f, size.height); close()
            }
            drawPath(path, t.accent)
        },
    )
}
