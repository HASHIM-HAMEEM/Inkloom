package com.hashim.notepad.ui

import com.hashim.notepad.CrashLoopGuard

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.IntentSenderRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.zIndex
import com.hashim.notepad.data.Folder
import com.hashim.notepad.data.Notebook
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.Page
import com.hashim.notepad.data.PageKind
import com.hashim.notepad.data.Tag
import com.hashim.notepad.data.displayWidthPt
import com.hashim.notepad.data.displayHeightPt
import com.hashim.notepad.export.BundleCodec
import com.hashim.notepad.export.BundleFileClassifier
import com.hashim.notepad.export.ImportFileKind
import com.hashim.notepad.export.PdfExporter
import com.hashim.notepad.pdf.PdfImporter
import com.hashim.notepad.pdf.FileImporter
import com.hashim.notepad.pdf.ImportProgress
import com.hashim.notepad.pdf.ImportStorage
import com.hashim.notepad.pdf.PdfPasswordRequiredException
import com.hashim.notepad.pdf.PdfPasswordIncorrectException
import com.hashim.notepad.pdf.PageImageImporter
import com.hashim.notepad.data.ImportedImageContent
import com.hashim.notepad.ui.icons.AppIcons
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.hashim.notepad.recognition.InkRecognizer
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import java.io.File
import java.text.DateFormat
import java.util.Date

internal const val ALL_FOLDERS = "all"

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun showScannerFallback(host: SnackbarHostState, scope: kotlinx.coroutines.CoroutineScope, choosePhotos: () -> Unit) {
    scope.launch {
        if (host.showSnackbar(
                message = "Scanner isn't available on this device",
                actionLabel = "Choose photos",
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            ) == SnackbarResult.ActionPerformed
        ) choosePhotos()
    }
}

private data class FolderSnapshot(val value: List<Folder>?)

/** The library: every notebook as a true miniature of its first page. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun NotebooksScreen(
    repo: NotePadRepository,
    importer: PdfImporter,
    bundles: BundleCodec,
    exporter: PdfExporter,
    importing: Boolean,
    onImportingChanged: (Boolean) -> Unit,
    onOpen: (String) -> Unit,
    onContinueAtPosition: (String, Int) -> Unit = { id, _ -> onOpen(id) },
    onSearch: () -> Unit,
    onAccount: () -> Unit = {},
    selectedFolderId: String,
    onSelectedFolderChange: (String) -> Unit,
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    onThemeChange: (ThemeMode) -> Unit,
    onDynamicChange: (Boolean) -> Unit,
    compact: Boolean = false,
    showAccountButton: Boolean = true,
    sharedItems: List<Uri> = emptyList(),
    sharedMimeType: String? = null,
    sharedIntentId: String? = null,
    onSharedIntentConsumed: (String) -> Unit = {},
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    onMenu: (() -> Unit)? = null,
    externalRequest: LibraryActionRequest? = null,
    onConsumeExternalRequest: (LibraryActionRequest) -> Boolean = { false },
) {
    val context = LocalContext.current
    val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val tabletLayout = screenWidthDp >= 600 && !compact
    val phoneLayout = screenWidthDp < 600 && !compact
    val scope = rememberCoroutineScope()
    val libraryModals = LocalLibraryModalState.current ?: remember { LibraryModalState() }
    val haptics = LocalHapticFeedback.current
    val libraryDrag = LocalLibraryDragState.current
    var libraryBounds by remember { mutableStateOf(Rect.Zero) }
    var movingNotebookId by remember { mutableStateOf<String?>(null) }
    val notebooks by repo.notebooks().collectAsState(initial = emptyList())
    val foldersFlow = remember(repo) { repo.folders().map(::FolderSnapshot) }
    val folderSnapshot by foldersFlow.collectAsState(initial = FolderSnapshot(null))
    val folders = folderSnapshot.value.orEmpty()
    val tags by repo.tags().collectAsState(initial = emptyList())
    val gridState = rememberLazyGridState()
    val headerCollapsed by remember {
        derivedStateOf { gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 36 }
    }
    val renderThumbnails = !gridState.isScrollInProgress || libraryDrag?.item != null
    val libraryPrefs = remember(context) { context.getSharedPreferences("notepad", 0) }
    var librarySort by remember {
        mutableStateOf(runCatching { LibrarySort.valueOf(libraryPrefs.getString("library_sort", "RECENT") ?: "RECENT") }.getOrDefault(LibrarySort.RECENT))
    }
    var selectedTagId by remember { mutableStateOf<String?>(null) }
    var showAppearance by remember(libraryModals) { libraryModals.flag(LibraryModal.APPEARANCE) }
    var showNew by remember(libraryModals) { libraryModals.flag(LibraryModal.ADD) }
    var showCreate by remember(libraryModals) { libraryModals.flag(LibraryModal.CREATE_NOTEBOOK) }
    var actionsFor by remember(libraryModals) { libraryModals.value<Notebook>(LibraryModal.NOTEBOOK_ACTIONS) }
    var renameFor by remember(libraryModals) { libraryModals.value<Notebook>(LibraryModal.RENAME_NOTEBOOK) }
    var deleteFor by remember(libraryModals) { libraryModals.value<Notebook>(LibraryModal.DELETE_NOTEBOOK) }
    var showCreateFolder by remember(libraryModals) { libraryModals.flag(LibraryModal.CREATE_SUBJECT) }
    var libraryView by remember {
        mutableStateOf(runCatching { LibraryView.valueOf(libraryPrefs.getString("library_view", "GRID") ?: "GRID") }.getOrDefault(LibraryView.GRID))
    }
    LaunchedEffect(libraryView) { libraryPrefs.edit().putString("library_view", libraryView.name).apply() }
    var newFolderForNotebook by remember { mutableStateOf<Notebook?>(null) }
    var folderActionsFor by remember(libraryModals) { libraryModals.value<Folder>(LibraryModal.SUBJECT_ACTIONS) }
    var renameFolderFor by remember(libraryModals) { libraryModals.value<Folder>(LibraryModal.RENAME_SUBJECT) }
    var deleteFolderFor by remember(libraryModals) { libraryModals.value<Folder>(LibraryModal.DELETE_SUBJECT) }
    var moveNotebookFor by remember(libraryModals) { libraryModals.value<Notebook>(LibraryModal.MOVE_NOTEBOOK) }
    var tagsForNotebook by remember(libraryModals) { libraryModals.value<Notebook>(LibraryModal.TAGS) }
    var selectedTagIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var newTagName by remember { mutableStateOf("") }
    var importProgress by remember { mutableStateOf<ImportProgress?>(null) }
    var importJob by remember { mutableStateOf<Job?>(null) }
    var showSaveShared by remember(libraryModals) { libraryModals.flag(LibraryModal.IMPORT_DETAILS) }
    var handledSharedIntentId by rememberSaveable { mutableStateOf("") }
    var sharedTitle by remember { mutableStateOf("") }
    var sharedFolderId by remember { mutableStateOf<String?>(null) }
    var pendingImportUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var pendingImportMimeType by remember { mutableStateOf<String?>(null) }
    var passwordUri by remember(libraryModals) { libraryModals.value<Uri>(LibraryModal.PDF_PASSWORD) }
    var passwordEntry by remember { mutableStateOf("") }
    var passwordFolderId by remember { mutableStateOf<String?>(null) }
    var passwordTitle by remember { mutableStateOf<String?>(null) }
    var passwordFolderPending by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val pageImageImporter = remember(context) { PageImageImporter(context) }
    val fileImporter = remember(context, repo) { FileImporter(context, repo) }
    fun requestImportDetails(uris: List<Uri>, title: String? = null, mimeType: String? = null) {
        if (uris.isEmpty()) return
        pendingImportUris = uris
        pendingImportMimeType = mimeType
        val filename = runCatching { ImportStorage(context).displayName(uris.first()) }.getOrDefault("Imported file")
        sharedTitle = title ?: filename.substringBeforeLast('.', filename)
        sharedFolderId = selectedFolderId.takeUnless { it == ALL_FOLDERS }
        showSaveShared = true
    }
    fun openStoredFile(notebook: Notebook) {
        scope.launch {
            val asset = notebook.fileAssetId?.let { repo.asset(it) }
            if (asset == null) {
                snackbarHostState.showSnackbar("This file is no longer available")
                return@launch
            }
            val contentUri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", File(asset.localPath))
            val viewIntent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, notebook.fileMimeType ?: "*/*")
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (context.packageManager.resolveActivity(viewIntent, 0) == null) {
                snackbarHostState.showSnackbar("No app can open this file")
            } else {
                runCatching { context.startActivity(android.content.Intent.createChooser(viewIntent, "Open file")) }
                    .onFailure { snackbarHostState.showSnackbar("No app can open this file") }
            }
        }
    }
    LaunchedEffect(sharedIntentId) {
        val intentId = sharedIntentId ?: return@LaunchedEffect
        if (sharedItems.isNotEmpty() && intentId != handledSharedIntentId) {
            handledSharedIntentId = intentId
            requestImportDetails(sharedItems, mimeType = sharedMimeType)
            onSharedIntentConsumed(intentId)
        }
    }
    LaunchedEffect(librarySort) { libraryPrefs.edit().putString("library_sort", librarySort.name).apply() }
    LaunchedEffect(folderSnapshot, selectedFolderId) {
        val loadedFolders = folderSnapshot.value ?: return@LaunchedEffect
        if (selectedFolderId != ALL_FOLDERS && loadedFolders.none { it.id == selectedFolderId }) {
            onSelectedFolderChange(ALL_FOLDERS)
        }
    }
    LaunchedEffect(tags, selectedTagId) {
        if (selectedTagId != null && tags.none { it.id == selectedTagId }) selectedTagId = null
    }
    val visibleNotebooks = remember(notebooks, selectedFolderId, selectedTagId) {
        notebooks.filter { notebook ->
            (selectedFolderId == ALL_FOLDERS || notebook.folderId == selectedFolderId) &&
                (selectedTagId == null || selectedTagId in notebook.tagIds)
        }
    }
    val sortedNotebooks = remember(visibleNotebooks, librarySort) { sortNotebooks(visibleNotebooks, librarySort) }

    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        requestImportDetails(uris)
    }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        requestImportDetails(uris)
    }
    val pickAnyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        requestImportDetails(uris)
    }
    val scannerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val pdfUri = scan?.pdf?.uri
            val imageUris = scan?.pages.orEmpty().map { it.imageUri }
            if (pdfUri != null) requestImportDetails(listOf(pdfUri), "Scanned notes")
            else if (imageUris.isNotEmpty()) requestImportDetails(imageUris, "Scanned notes")
            else showScannerFallback(snackbarHostState, scope) { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        } else {
            showScannerFallback(snackbarHostState, scope) { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
    }
    fun startScanner() {
        val activity = context.findActivity()
        if (activity == null) {
            showScannerFallback(snackbarHostState, scope) { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            return
        }
        val options = GmsDocumentScannerOptions.Builder()
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF, GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setPageLimit(100)
            .setGalleryImportAllowed(true)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
            .addOnSuccessListener { scannerLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener {
                showScannerFallback(snackbarHostState, scope) { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
    }
    val pickBundle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            onImportingChanged(true)
            runCatching {
                val name = ImportStorage(context).displayName(uri)
                val kind = context.contentResolver.openInputStream(uri)!!.use { BundleFileClassifier.classify(name, it) }
                check(kind == ImportFileKind.NOTEPAD_BUNDLE) { "This file is not a NotePad bundle" }
                context.contentResolver.openInputStream(uri)!!.use { bundles.import(it) }
            }
                .onSuccess { onOpen(it) }
                .onFailure { Toast.makeText(context, "Could not import bundle: ${it.message}", Toast.LENGTH_LONG).show() }
            onImportingChanged(false)
        }
    }

    val consumeExternalRequest by rememberUpdatedState(onConsumeExternalRequest)
    LaunchedEffect(externalRequest?.id) {
        val request = externalRequest ?: return@LaunchedEffect
        // Claim before side effects: an overlapping outgoing composition cannot
        // launch the same picker or open the same sheet a second time.
        if (!consumeExternalRequest(request)) return@LaunchedEffect
        libraryModals.clear()
        when (request.action) {
            LibraryAction.ADD -> showNew = true
            LibraryAction.NEW_SUBJECT -> {
                newFolderForNotebook = null
                showCreateFolder = true
            }
            LibraryAction.IMPORT -> pickPdf.launch(arrayOf("application/pdf"))
        }
    }

    fun moveByDrop(request: LibraryDropRequest) {
        if (movingNotebookId != null) return
        val current = notebooks.firstOrNull { it.id == request.item.id } ?: return
        if (current.folderId == request.folderId) return
        movingNotebookId = current.id
        scope.launch {
            try {
                repo.moveNotebookToFolder(current.id, request.folderId)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch {
                    if (snackbarHostState.showSnackbar("Moved to ${request.label}", actionLabel = "Undo", withDismissAction = true) == SnackbarResult.ActionPerformed) {
                        try { repo.moveNotebookToFolder(current.id, current.folderId) }
                        catch (error: Throwable) {
                            if (error is CancellationException) throw error
                            snackbarHostState.showSnackbar("Could not undo this move")
                        }
                    }
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                scope.launch { snackbarHostState.showSnackbar("Could not move this item. The subject may no longer exist.") }
            } finally { movingNotebookId = null }
        }
    }
    LaunchedEffect(libraryDrag?.item?.id, gridState) {
        while (libraryDrag?.item != null) {
            val p = libraryDrag.pointer
            if (libraryDrag.hovered == null && p.x in libraryBounds.left..libraryBounds.right && libraryBounds.height > 0f) {
                val direction = when {
                    p.y > libraryBounds.bottom - 80f -> 1
                    p.y < libraryBounds.top + 80f -> -1
                    else -> 0
                }
                if (direction != 0) gridState.scrollBy(direction * 10f)
            }
            kotlinx.coroutines.delay(32)
        }
    }

    val crashLoop by CrashLoopGuard.status.collectAsState()
    Scaffold(
        snackbarHost = { AppSnackbarHost(snackbarHostState) },
        containerColor = NotePadTheme.tokens.bg,
        floatingActionButton = {
            if (phoneLayout) AppFab(
                AppIcons.Plus,
                "New notebook",
                onClick = { showNew = true },
                modifier = Modifier.navigationBarsPadding().padding(bottom = 8.dp),
            )
        },
    ) { padding ->
        Row(Modifier.fillMaxSize().padding(padding)) {
        Box(Modifier.weight(1f).fillMaxHeight().onGloballyPositioned { libraryBounds = it.boundsInRoot() }, contentAlignment = Alignment.TopCenter) {
        LazyVerticalGrid(
            state = gridState,
            userScrollEnabled = libraryDrag?.item == null,
            columns = when {
                libraryView == LibraryView.LIST && phoneLayout -> GridCells.Fixed(1)
                libraryView == LibraryView.LIST -> GridCells.Adaptive(400.dp)
                tabletLayout -> GridCells.Adaptive(190.dp)
                phoneLayout -> GridCells.Adaptive(148.dp)
                else -> GridCells.Fixed(1)
            },
            modifier = Modifier.fillMaxHeight().libraryWidth(),
            contentPadding = if (phoneLayout) {
                PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 168.dp)
            } else {
                PaddingValues(start = 28.dp, end = 28.dp, top = 4.dp, bottom = 88.dp)
            },
            horizontalArrangement = Arrangement.spacedBy(if (libraryView == LibraryView.LIST) 8.dp else if (phoneLayout) 12.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(if (libraryView == LibraryView.LIST) 2.dp else 20.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "library-header") {
                LibraryHeader(
                    count = visibleNotebooks.size, compact = compact, collapsed = headerCollapsed, importing = importing, progress = importProgress,
                    onCancelImport = { importJob?.cancel() }, showAccountButton = showAccountButton,
                    tabletLayout = tabletLayout,
                    onSearch = onSearch, onAccount = onAccount, onAppearance = { showAppearance = true },
                    onNew = { showNew = true }, onMenu = onMenu,
                    folders = folders, selectedFolderId = selectedFolderId,
                    onSelectFolder = onSelectedFolderChange,
                    onAddFolder = { newFolderForNotebook = null; showCreateFolder = true }, onFolderLongPress = { folderActionsFor = it },
                )
            }
            if (crashLoop.safeMode) {
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "safe-mode") {
                    InlineBanner(
                        title = "Safe mode",
                        text = "NotePad closed unexpectedly more than once, so automatic sync and PDF previews are paused. Your notes are safe.",
                        tone = Tone.Warning,
                        icon = AppIcons.CircleAlert,
                        actionLabel = "Turn on",
                        onAction = { CrashLoopGuard.leaveSafeMode() },
                    )
                }
            }
            val recent = notebooks.filter { it.lastOpenedAt != null }.sortedByDescending { it.lastOpenedAt }.take(3)
            if (recent.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "continue-reading") {
                    Column {
                        SectionLabel("Continue")
                        Spacer(Modifier.height(8.dp))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            recent.forEach { nb ->
                                ContinueReadingCard(
                                    repo = repo,
                                    notebook = nb,
                                    subjectColor = subjectColor(nb, folders),
                                    renderThumbnail = renderThumbnails,
                                    phoneLayout = phoneLayout,
                                    onOpen = { onContinueAtPosition(nb.id, nb.lastPageIndex) },
                                )
                            }
                        }
                    }
                }
            }
            if (tags.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = "tag-row") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tags.forEach { tag ->
                        AppChip(
                            "#${tag.name}",
                            selected = selectedTagId == tag.id,
                            onClick = { selectedTagId = if (selectedTagId == tag.id) null else tag.id },
                        )
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, contentType = "library-title") {
                var sortExpanded by remember { mutableStateOf(false) }
                val selectedFolderName = folders.firstOrNull { it.id == selectedFolderId }?.name
                LibrarySectionBar(
                    title = selectedFolderName ?: "All notebooks",
                    count = visibleNotebooks.size,
                    sortLabel = librarySortLabel(librarySort),
                    onSortClick = { sortExpanded = true },
                    gridView = libraryView == LibraryView.GRID,
                    onViewChange = { grid -> libraryView = if (grid) LibraryView.GRID else LibraryView.LIST },
                    modifier = Modifier.padding(top = 0.dp),
                    sortMenu = {
                        AppMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }) {
                            SheetSection("Sort by")
                            LibrarySort.entries.forEach { sort ->
                                AppMenuItem(librarySortLabel(sort), onClick = { librarySort = sort; sortExpanded = false }, selected = librarySort == sort)
                            }
                        }
                    },
                )
            }
            if (notebooks.isEmpty() && !importing) item(span = { GridItemSpan(maxLineSpan) }, contentType = "empty-state") {
                androidx.compose.animation.AnimatedVisibility(
                    visible = notebooks.isEmpty() && !importing,
                    enter = fadeIn(tween(Motion.medium)),
                    exit = fadeOut(tween(Motion.short)),
                ) {
                    EmptyLibrary(onNew = { showNew = true }, onImport = { pickPdf.launch(arrayOf("application/pdf")) })
                }
            }
            if (notebooks.isNotEmpty() && visibleNotebooks.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = "filtered-empty-state") {
                Text("No notebooks match these filters.", modifier = Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(sortedNotebooks, key = { it.id }, contentType = { if (libraryView == LibraryView.LIST) "notebook-row" else "notebook-card" }) { nb ->
                val subject = folders.firstOrNull { it.id == nb.folderId }
                val open = { if (nb.documentKind == "file") openStoredFile(nb) else onContinueAtPosition(nb.id, nb.lastPageIndex) }
                val more = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); actionsFor = nb }
                val dragModifier = libraryDrag?.let {
                    Modifier.libraryDragSource(it, LibraryDragItem(nb.id, nb.title, nb.folderId), enabled = !importing && movingNotebookId == null,
                        onDrop = ::moveByDrop, onAccessibleMove = { moveNotebookFor = nb })
                } ?: Modifier
                if (libraryView == LibraryView.LIST) {
                    NotebookListRow(
                        repo, nb, subject, renderThumbnails, onOpen = open, onMore = more,
                        modifier = Modifier.animateItem(placementSpec = spring(dampingRatio = 1f, stiffness = 400f)).then(dragModifier),
                        coverModifier = sharedCoverModifier(nb, sharedTransitionScope, animatedVisibilityScope),
                        longPressForActions = libraryDrag == null,
                    )
                } else {
                    NotebookTile(
                        repo, nb, subject, renderThumbnails, onOpen = open, onMore = more,
                        modifier = Modifier.animateItem(placementSpec = spring(dampingRatio = 1f, stiffness = 400f)).then(dragModifier),
                        coverModifier = sharedCoverModifier(nb, sharedTransitionScope, animatedVisibilityScope),
                        longPressForActions = libraryDrag == null,
                    )
                }
            }
        }
        LibrarySubjectDropShelf(folders, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp).zIndex(10f))
        }
        }
    }

    // ---- sheets & dialogs
    if (showNew) AppSheet(onDismissRequest = { showNew = false }, title = "Add to library", subtitle = "Start a notebook or bring in your files") {
        SheetSection("Create")
        SheetRow(AppIcons.NotebookPen, "Blank notebook", "Plain, lined, grid, dotted or Cornell pages") { showNew = false; showCreate = true }
        SheetSection("Import")
        SheetRow(AppIcons.FileText, "PDF", "Lecture notes, books and handouts") { showNew = false; pickPdf.launch(arrayOf("application/pdf")) }
        SheetRow(AppIcons.ImagePlus, "Images", "Turn photos into notebook pages") { showNew = false; pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        SheetRow(AppIcons.Scan, "Scan document", "Capture paper pages with the camera") { showNew = false; startScanner() }
        SheetRow(AppIcons.Paperclip, "Any file", "Keep a copy and open it in another app") { showNew = false; pickAnyFile.launch(arrayOf("*/*")) }
        SheetRow(AppIcons.ArchiveRestore, "NotePad bundle", ".notepad.zip exported from NotePad") { showNew = false; pickBundle.launch(arrayOf("application/zip", "application/octet-stream")) }
        Spacer(Modifier.height(8.dp))
    }

    actionsFor?.let { nb ->
        val pages by repo.pages(nb.id).collectAsState(initial = emptyList())
        AppSheet(onDismissRequest = { actionsFor = null }) {
            Row(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                NotebookMiniCover(repo, nb, pages, Modifier.width(62.dp).height(78.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(nb.title, style = MaterialTheme.typography.titleLarge.copy(fontFamily = titleFontFamily(nb.title)), color = NotePadTheme.tokens.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text("${pageCountLabel(nb.pageCount)} · Edited ${friendlyDate(nb.updatedAt)}", style = MaterialTheme.typography.bodySmall, color = NotePadTheme.tokens.ink3)
                }
            }
            AppDivider(Modifier.padding(bottom = 4.dp))
            SheetSection("Open")
            SheetRow(AppIcons.Grid, "Browse pages", "See every page at a glance") {
                actionsFor = null
                onOpen(nb.id)
            }
            SheetSection("Organise")
            SheetRow(AppIcons.FolderOpen, "Move to subject", "Choose a subject or create one") {
                actionsFor = null
                moveNotebookFor = nb
            }
            SheetRow(AppIcons.Tag, "Tags", "Add or remove notebook tags") {
                actionsFor = null
                selectedTagIds = nb.tagIds
                newTagName = ""
                tagsForNotebook = nb
            }
            SheetRow(AppIcons.SquarePen, "Rename") { actionsFor = null; renameFor = nb }
            AppDivider(Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
            SheetSection("Appearance")
            PaperRow(nb.coverColor) { hex -> scope.launch { repo.setNotebookPaper(nb.id, hex) } }
            LanguageRow(nb.language) { tag -> scope.launch { repo.setNotebookLanguage(nb.id, tag) } }
            SheetSection("Export and share")
            SheetRow(AppIcons.Share, "Export as PDF", "Flattened, opens anywhere") {
                actionsFor = null
                scope.launch { runCatching { exporter.exportNotebook(nb.id, nb.title) }.onSuccess { exporter.share(it) }.onFailure { Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show() } }
            }
            SheetRow(AppIcons.Archive, "Export notebook bundle", "Lossless .notepad.zip, re-importable") {
                actionsFor = null
                scope.launch {
                    runCatching {
                        val dir = java.io.File(context.cacheDir, "exports").apply { mkdirs() }
                        val f = java.io.File(dir, nb.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "notebook" } + ".notepad.zip")
                        f.outputStream().use { bundles.export(nb.id, it) }
                        f
                        }.onSuccess { f ->
                        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", f)
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply { type = "application/zip"; putExtra(android.content.Intent.EXTRA_STREAM, uri); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        context.startActivity(android.content.Intent.createChooser(send, "Export notebook bundle"))
                    }.onFailure { Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show() }
                }
            }
            AppDivider(Modifier.padding(vertical = 4.dp))
            SheetSection("Danger zone")
            SheetRow(AppIcons.Trash, "Delete notebook", tint = NotePadTheme.tokens.danger) { actionsFor = null; deleteFor = nb }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (passwordUri != null) AppAlertDialog(
        onDismissRequest = { passwordUri = null; passwordFolderId = null; passwordTitle = null; passwordFolderPending = false },
        title = { Text("Password-protected PDF") },
        text = {
            AppTextField(value = passwordEntry, onValueChange = { passwordEntry = it }, label = "PDF password", singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        },
        confirmButton = {
            AppTextButton("Open", enabled = passwordEntry.isNotEmpty(), onClick = {
                val uri = passwordUri ?: return@AppTextButton
                importJob = scope.launch {
                    onImportingChanged(true)
                    try {
                        val id = importer.importAsNotebook(
                            uri,
                            if (passwordFolderPending) passwordFolderId else selectedFolderId.takeUnless { it == ALL_FOLDERS },
                            passwordTitle,
                            passwordEntry,
                        ) { importProgress = it }
                        passwordUri = null
                        passwordFolderId = null
                        passwordTitle = null
                        passwordFolderPending = false
                        onContinueAtPosition(id, 0)
                    } catch (error: Throwable) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        if (error is PdfPasswordIncorrectException) Toast.makeText(context, "Incorrect PDF password", Toast.LENGTH_LONG).show()
                        else Toast.makeText(context, error.message ?: "Could not open PDF", Toast.LENGTH_LONG).show()
                    } finally {
                        importProgress = null
                        onImportingChanged(false)
                    }
                }
            })
        },
        dismissButton = { AppTextButton("Cancel", onClick = { passwordUri = null; passwordFolderId = null; passwordTitle = null; passwordFolderPending = false }) },
    )

    val saveItems = pendingImportUris.ifEmpty { sharedItems }
    if (showSaveShared) AppSheet(
        onDismissRequest = {
            showSaveShared = false
            pendingImportUris = emptyList()
            pendingImportMimeType = null
        },
        title = "Save to NotePad",
        subtitle = "${saveItems.size} item${if (saveItems.size == 1) "" else "s"} ready to import",
    ) {
        AppTextField(value = sharedTitle, onValueChange = { sharedTitle = it }, label = "Title", singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        SheetSection("Subject")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppChip("No subject", selected = sharedFolderId == null, onClick = { sharedFolderId = null })
            folders.forEach { folder ->
                AppChip(folder.name, selected = sharedFolderId == folder.id, onClick = { sharedFolderId = folder.id }, dot = parseHexColor(folder.color))
            }
        }
        Spacer(Modifier.height(16.dp))
        AppButton(
            text = "Save ${saveItems.size} item${if (saveItems.size == 1) "" else "s"}",
            size = ButtonSize.Large,
            onClick = {
                val folder = sharedFolderId
                val itemsToSave = saveItems
                val mimeTypeForImport = pendingImportMimeType
                showSaveShared = false
                pendingImportUris = emptyList()
                pendingImportMimeType = null
                importJob = scope.launch {
                    onImportingChanged(true)
                    try {
                        var firstOpenedId: String? = null
                        var firstOpenedIsBundle = false
                        val imageUris = itemsToSave.filter { uri ->
                            val name = ImportStorage(context).displayName(uri)
                            context.contentResolver.getType(uri)?.startsWith("image/") == true ||
                                (uri in sharedItems && sharedMimeType?.startsWith("image/") == true) ||
                                (uri in itemsToSave && mimeTypeForImport?.startsWith("image/") == true) ||
                                name.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp")
                        }
                        if (imageUris.isNotEmpty()) {
                            val images = mutableListOf<ImportedImageContent>()
                            var committed = false
                            try {
                                imageUris.forEachIndexed { index, uri ->
                                    importProgress = ImportProgress("image ${index + 1} of ${imageUris.size}", (index * 100 / imageUris.size).coerceIn(0, 99))
                                    val image = pageImageImporter.import(uri)
                                    val fit = PageImageImporter.fitToA4(image.widthPx, image.heightPx)
                                    images += ImportedImageContent(image.asset, fit[0], fit[1], fit[2], fit[3])
                                }
                                val id = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                                    repo.createImageNotebook(sharedTitle.ifBlank { "Image notes" }, images, folder).also { committed = true }
                                }
                                if (firstOpenedId == null) firstOpenedId = id
                            } catch (error: Throwable) {
                                if (!committed) images.forEach { File(it.asset.localPath).delete() }
                                throw error
                            }
                        }
                        itemsToSave.filterNot { it in imageUris }.forEachIndexed { index, uri ->
                            if (passwordUri != null) return@forEachIndexed
                            val name = ImportStorage(context).displayName(uri).ifBlank { "Shared file" }
                            val title = sharedTitle.takeIf { index == 0 && it.isNotBlank() }
                            val kind = context.contentResolver.openInputStream(uri)!!.use {
                                BundleFileClassifier.classify(name, it)
                            }
                            val id = try {
                                when (kind) {
                                    ImportFileKind.NOTEPAD_BUNDLE ->
                                        context.contentResolver.openInputStream(uri)!!.use { bundles.import(it) }
                                    ImportFileKind.PDF ->
                                        importer.importAsNotebook(uri, folder, title) { importProgress = it }
                                    ImportFileKind.ZIP, ImportFileKind.OTHER ->
                                        fileImporter.import(uri, folder, title) { importProgress = it }
                                }
                            } catch (error: PdfPasswordRequiredException) {
                                passwordUri = uri
                                passwordEntry = ""
                                passwordFolderId = folder
                                passwordTitle = title
                                passwordFolderPending = true
                                return@forEachIndexed
                            }
                            if (firstOpenedId == null && kind in setOf(ImportFileKind.PDF, ImportFileKind.NOTEPAD_BUNDLE)) {
                                firstOpenedId = id
                                firstOpenedIsBundle = kind == ImportFileKind.NOTEPAD_BUNDLE
                            }
                        }
                        if (passwordUri == null) {
                            firstOpenedId?.let { if (firstOpenedIsBundle) onOpen(it) else onContinueAtPosition(it, 0) }
                        }
                    } catch (error: Throwable) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        Toast.makeText(context, error.message ?: "Could not save shared items", Toast.LENGTH_LONG).show()
                    } finally {
                        importProgress = null
                        onImportingChanged(false)
                    }
                }
            },
            enabled = sharedTitle.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(16.dp))
    }

    if (showCreate) NameDialog(title = "New notebook", initial = "", confirm = "Create", onDismiss = { showCreate = false }) { name ->
        scope.launch {
            val id = repo.createNotebook(name, null, selectedFolderId.takeUnless { it == ALL_FOLDERS })
            repo.addPage(id, PageKind.BLANK)
            showCreate = false
            onOpen(id)
        }
    }
    if (showCreateFolder) SubjectDialog(
        title = "New subject", initial = "", initialColor = null,
        onDismiss = { showCreateFolder = false; newFolderForNotebook = null },
    ) { name, color ->
        val creationToken = libraryModals.token
        val notebook = newFolderForNotebook
        scope.launch {
            val id = repo.createFolder(name, color)
            if (notebook == null) {
                onSelectedFolderChange(id)
            } else {
                repo.moveNotebookToFolder(notebook.id, id)
            }
            if (libraryModals.token == creationToken) {
                newFolderForNotebook = null
                libraryModals.dismissToken(creationToken)
            }
        }
    }
    folderActionsFor?.let { folder ->
        AppAlertDialog(
            onDismissRequest = { folderActionsFor = null },
            title = { Text(folder.name) },
            text = { Text("Subject actions") },
            confirmButton = {
                AppTextButton("Rename", onClick = { renameFolderFor = folder; folderActionsFor = null })
            },
            dismissButton = {
                Row {
                    AppTextButton("Delete", onClick = { deleteFolderFor = folder; folderActionsFor = null }, color = NotePadTheme.tokens.danger)
                    AppTextButton("Cancel", onClick = { folderActionsFor = null })
                }
            },
        )
    }
    renameFolderFor?.let { folder ->
        SubjectDialog(title = "Rename subject", initial = folder.name, initialColor = folder.color, onDismiss = { renameFolderFor = null }) { name, color ->
            scope.launch { repo.renameFolder(folder.id, name, color) }
            renameFolderFor = null
        }
    }
    deleteFolderFor?.let { folder ->
        AppAlertDialog(
            onDismissRequest = { deleteFolderFor = null },
            title = { Text("Delete “${folder.name}”?") },
            text = { Text("The notebooks in this subject will be kept and moved to All.") },
            confirmButton = {
                AppTextButton(
                    "Delete",
                    onClick = {
                        scope.launch { repo.deleteFolder(folder.id) }
                        if (selectedFolderId == folder.id) onSelectedFolderChange(ALL_FOLDERS)
                        deleteFolderFor = null
                    },
                    color = NotePadTheme.tokens.danger,
                )
            },
            dismissButton = { AppTextButton("Cancel", onClick = { deleteFolderFor = null }) },
        )
    }
    moveNotebookFor?.let { notebook ->
        AppAlertDialog(
            onDismissRequest = { moveNotebookFor = null },
            title = { Text("Move to subject") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    PickRow("No subject", selected = notebook.folderId == null, icon = AppIcons.Inbox) {
                        scope.launch { repo.moveNotebookToFolder(notebook.id, null) }
                        moveNotebookFor = null
                    }
                    folders.forEach { folder ->
                        PickRow(folder.name, selected = notebook.folderId == folder.id, dot = parseHexColor(folder.color) ?: NotePadTheme.tokens.ink3) {
                            scope.launch { repo.moveNotebookToFolder(notebook.id, folder.id) }
                            moveNotebookFor = null
                        }
                    }
                    PickRow("New subject…", selected = false, icon = AppIcons.FolderPlus, accent = true) {
                        moveNotebookFor = null
                        newFolderForNotebook = notebook
                        showCreateFolder = true
                    }
                }
            },
            confirmButton = { AppTextButton("Cancel", onClick = { moveNotebookFor = null }) },
        )
    }
    tagsForNotebook?.let { notebook ->
        AppAlertDialog(
            onDismissRequest = { tagsForNotebook = null },
            title = { Text("Tags") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    if (tags.isEmpty()) {
                        Text("No tags yet. Add one below.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    tags.forEach { tag ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm))
                                .clickable { selectedTagIds = if (tag.id in selectedTagIds) selectedTagIds - tag.id else selectedTagIds + tag.id }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AppCheckbox(
                                checked = tag.id in selectedTagIds,
                                onCheckedChange = { checked ->
                                    selectedTagIds = if (checked) selectedTagIds + tag.id else selectedTagIds - tag.id
                                },
                            )
                            Text(tag.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppTextField(value = newTagName, onValueChange = { newTagName = it }, singleLine = true, label = "New tag", modifier = Modifier.weight(1f))
                        AppTextButton("Add", onClick = {
                                val name = newTagName.trim()
                                if (name.isNotEmpty()) scope.launch {
                                    val id = repo.createTag(name)
                                    selectedTagIds = selectedTagIds + id
                                    newTagName = ""
                                }
                            }, enabled = newTagName.isNotBlank())
                    }
                }
            },
            confirmButton = {
                AppTextButton("Save", onClick = {
                    scope.launch { repo.setNotebookTags(notebook.id, selectedTagIds) }
                    tagsForNotebook = null
                })
            },
            dismissButton = { AppTextButton("Cancel", onClick = { tagsForNotebook = null }) },
        )
    }
    renameFor?.let { nb ->
        NameDialog(title = "Rename notebook", initial = nb.title, confirm = "Save", onDismiss = { renameFor = null }) { name -> scope.launch { repo.renameNotebook(nb.id, name) }; renameFor = null }
    }
    deleteFor?.let { nb ->
        AppAlertDialog(
            onDismissRequest = { deleteFor = null },
            icon = { Icon(AppIcons.Trash, null) },
            title = { Text("Delete “${nb.title}”?") },
            text = { Text("${nb.pageCount} pages and their ink will be removed from this device and from sync.") },
            confirmButton = { AppTextButton("Delete", onClick = { scope.launch { repo.deleteNotebook(nb.id) }; deleteFor = null }, color = NotePadTheme.tokens.danger) },
            dismissButton = { AppTextButton("Cancel", onClick = { deleteFor = null }) },
        )
    }
    if (showAppearance) AppearanceSheet(themeMode, dynamicColor, onThemeChange, onDynamicChange) { showAppearance = false }
}

/* ---------------------------------------------------------------- pieces */

@Composable
private fun NotebookMiniCover(repo: NotePadRepository, notebook: Notebook, pages: List<Page>, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    val isPdf = pages.any { it.kind == PageKind.PDF }
    val paper = libraryPreviewPaper()
    val shape = RoundedCornerShape(Radius.sm)
    Box(
        modifier
            .softShadow(shape, 2.dp)
            .clip(shape)
            .background(paper)
            .border(Spec.hairline, t.border, shape),
    ) {
        when {
            notebook.documentKind == "file" -> FileCover(notebook, Modifier.fillMaxSize())
            pages.isNotEmpty() -> PagePreview(
                repo,
                pages.first(),
                paper,
                Modifier.fillMaxSize(),
                renderEnabled = true,
                cropScale = 1.8f,
                cropToContent = true,
            )
            else -> BookCover(notebook.title, paper, false, Modifier.fillMaxSize())
        }
    }
}

@Composable
internal fun AppearanceSheet(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    onThemeChange: (ThemeMode) -> Unit,
    onDynamicChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AppSheet(onDismissRequest = onDismiss, title = "Appearance", subtitle = "Choose a theme for your workspace") {
        SheetSection("Theme")
        AppearanceOptions(themeMode, onThemeChange, Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        Spacer(Modifier.height(12.dp))
        SettingsGroup(title = "Personalisation", modifier = Modifier.padding(horizontal = 16.dp)) {
            SettingsRow("Use wallpaper colours", subtitle = "Use your device palette for accents", icon = AppIcons.Palette, trailing = { AppSwitch(dynamicColor, onDynamicChange) })
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun LibraryHeader(
    count: Int, compact: Boolean, collapsed: Boolean, importing: Boolean, progress: ImportProgress?, onCancelImport: () -> Unit,
    tabletLayout: Boolean, showAccountButton: Boolean,
    onSearch: () -> Unit, onAccount: () -> Unit, onAppearance: () -> Unit, onNew: () -> Unit,
    onMenu: (() -> Unit)?, folders: List<Folder>,
    selectedFolderId: String, onSelectFolder: (String) -> Unit, onAddFolder: () -> Unit, onFolderLongPress: (Folder) -> Unit,
) {
    val t = NotePadTheme.tokens
    // The drawer owns medium-width navigation too; keep its menu and phone search affordance visible.
    val phoneLayout = compact || onMenu != null || androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    val gutter = if (phoneLayout) 4.dp else 12.dp
    val subtitle = if (importing) "Importing…" else "$count ${if (count == 1) "notebook" else "notebooks"}"
    Column(Modifier.statusBarsPadding().padding(bottom = 4.dp)) {
        if (phoneLayout && collapsed) {
            CompactTopBar(
                title = "Library", subtitle = subtitle,
                navigation = { AppIconButton(AppIcons.Menu, "Open navigation", onClick = { onMenu?.invoke() ?: onAppearance() }) },
                actions = { if (showAccountButton) AppIconButton(AppIcons.User, "Sync and account", onClick = onAccount) },
                serifTitle = false,
            )
        } else if (phoneLayout) {
            LargeHeader(
                title = "Library", subtitle = subtitle,
                navigation = { AppIconButton(AppIcons.Menu, "Open navigation", onClick = { onMenu?.invoke() ?: onAppearance() }) },
                actions = {
                    if (showAccountButton) AppIconButton(AppIcons.User, "Sync and account", onClick = onAccount)
                },
                horizontalPadding = gutter + 4.dp,
            )
            SearchPill("Search notes, PDFs and handwriting", onSearch, modifier = Modifier.padding(horizontal = gutter).fillMaxWidth())
        } else {
            LibraryWideHeader(
                title = "Library", subtitle = subtitle, horizontalPadding = gutter,
                actions = {
                    SearchPill("Search everything", onSearch, modifier = Modifier.width(300.dp))
                    if (!tabletLayout) AppButton("New notebook", onClick = onNew, kind = ButtonKind.Accent, icon = AppIcons.Plus, size = ButtonSize.Small)
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth().drawWithCache {
                val fadeWidth = 36.dp.toPx()
                onDrawWithContent {
                    drawContent()
                    drawRect(
                        Brush.horizontalGradient(listOf(t.bg.copy(alpha = 0f), t.bg), size.width - fadeWidth, size.width),
                        topLeft = Offset(size.width - fadeWidth, 0f),
                        size = androidx.compose.ui.geometry.Size(fadeWidth, size.height),
                    )
                }
            },
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = gutter),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppChip("All", selected = selectedFolderId == ALL_FOLDERS, onClick = { onSelectFolder(ALL_FOLDERS) })
                folders.forEach { folder ->
                    Box(Modifier.librarySubjectDropTarget("header-${folder.id}", folder.id, folder.name, priority = 50)
                        .combinedClickable(onClick = { onSelectFolder(folder.id) }, onLongClick = { onFolderLongPress(folder) })) {
                        AppChip(folder.name, selected = selectedFolderId == folder.id, onClick = { onSelectFolder(folder.id) })
                    }
                }
                AppChip("Subject", selected = false, onClick = onAddFolder, leading = AppIcons.Plus)
            }
        }
        AnimatedVisibility(importing || progress != null, enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 12.dp)) {
                if (progress != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(importProgressLabel(progress.filename, progress.percent), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = t.ink2)
                    AppIconButton(AppIcons.Close, "Cancel import", onClick = onCancelImport, size = 40.dp, glyphSize = 18.dp)
                }
                AppProgressBar(progress?.percent?.div(100f), Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** Perplexity-Library-style row: small page thumbnail, title, meta, kebab; hairline between rows. */
@Composable
private fun NotebookRow(
    repo: NotePadRepository,
    notebook: Notebook,
    modifier: Modifier,
    subjectColor: Color,
    renderThumbnail: Boolean,
    onOpen: () -> Unit,
    onMore: () -> Unit,
) {
    val t = NotePadTheme.tokens
    val pages by repo.pages(notebook.id).collectAsState(initial = emptyList())
    val interaction = remember { MutableInteractionSource() }
    val isPdf = pages.any { it.kind == PageKind.PDF }
    val radius = RoundedCornerShape(6.dp)
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(interactionSource = interaction, indication = null, onClick = onOpen, onLongClick = onMore)
                .pressable(interaction)
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 44.dp, height = 58.dp).clip(radius).border(Spec.hairline, t.border, radius).background(if (isPdf) t.page else paperOf(notebook))) {
                when {
                    notebook.documentKind == "file" -> FileCover(notebook, Modifier.fillMaxSize())
                    pages.isNotEmpty() -> PagePreview(repo, pages.firstOrNull(), if (isPdf) t.page else paperOf(notebook), Modifier.fillMaxSize(), renderEnabled = renderThumbnail)
                    else -> BookCover(notebook.title, bookCoverColor(notebook), false, Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(notebook.title, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = titleFontFamily(notebook.title)), fontWeight = FontWeight.Medium, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(subjectColor))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        buildString {
                            if (isPdf) append("PDF · ")
                            append(meta(notebook))
                            if (notebook.lastOpenedAt != null && notebook.pageCount > 0) append(" · ").append(progressLabel(notebook.lastPageIndex, notebook.pageCount))
                        },
                        style = MaterialTheme.typography.bodySmall, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (notebook.lastOpenedAt != null && notebook.pageCount > 0) {
                Spacer(Modifier.width(12.dp))
                LibraryProgressTrack(((notebook.lastPageIndex + 1f) / notebook.pageCount).coerceIn(0f, 1f), subjectColor, Modifier.width(56.dp))
            }
            AppIconButton(AppIcons.MoreVertical, "More", onClick = onMore, size = 36.dp, tint = t.ink3)
        }
        Hairline(Modifier.padding(start = 66.dp))
    }
}

@Composable
private fun LibrarySearchButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val t = NotePadTheme.tokens
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = t.surface,
        border = BorderStroke(Spec.hairline, t.border),
        shadowElevation = Spec.pillShadow,
        modifier = modifier.height(Spec.pillHeight),
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Search, null, tint = t.ink3, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Search notes, PDFs and handwriting", style = MaterialTheme.typography.bodyMedium, color = t.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibrarySidebar(
    repo: NotePadRepository,
    selectedFolderId: String,
    onSelectFolder: (String) -> Unit,
    screen: Screen,
    onNavigate: (Screen) -> Unit,
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    onThemeChange: (ThemeMode) -> Unit,
    onDynamicChange: (Boolean) -> Unit,
) {
    val folders by repo.folders().collectAsState(initial = emptyList())
    val notebooks by repo.notebooks().collectAsState(initial = emptyList())
    val counts = remember(notebooks) { notebooks.groupingBy { it.folderId }.eachCount() }
    val scope = rememberCoroutineScope()
    var folderActionsFor by remember { mutableStateOf<Folder?>(null) }
    var renameFolderFor by remember { mutableStateOf<Folder?>(null) }
    var deleteFolderFor by remember { mutableStateOf<Folder?>(null) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var showAppearance by remember { mutableStateOf(false) }
    val selectedLibrary = screen == Screen.Notebooks || screen is Screen.Pages || screen is Screen.Read

    NavRail(
        items = listOf(
            NavItem("Library", AppIcons.Book, selectedLibrary) { onNavigate(Screen.Notebooks) },
            NavItem("Search", AppIcons.Search, screen == Screen.Search) { onNavigate(Screen.Search) },
            NavItem("Sync", AppIcons.Cloud, screen == Screen.Account) { onNavigate(Screen.Account) },
        ),
        modifier = Modifier.statusBarsPadding(),
        bottom = { ToolCell(AppIcons.Palette, "Appearance", onClick = { showAppearance = true }) },
    )
    // Subjects are managed from the chip rail in the library header; only the dialogs remain here.
    if (folders.isEmpty() && counts.isEmpty()) Unit

    if (showCreateFolder) SubjectDialog(
        title = "New subject",
        initial = "",
        initialColor = null,
        onDismiss = { showCreateFolder = false },
    ) { name, color ->
        scope.launch {
            onSelectFolder(repo.createFolder(name, color))
            showCreateFolder = false
        }
    }
    folderActionsFor?.let { folder ->
        AppAlertDialog(
            onDismissRequest = { folderActionsFor = null },
            title = { Text(folder.name) },
            text = { Text("Subject actions") },
            confirmButton = {
                AppTextButton("Rename", onClick = { renameFolderFor = folder; folderActionsFor = null })
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = { deleteFolderFor = folder; folderActionsFor = null },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete") }
                    AppTextButton("Cancel", onClick = { folderActionsFor = null })
                }
            },
        )
    }
    renameFolderFor?.let { folder ->
        SubjectDialog(
            title = "Rename subject",
            initial = folder.name,
            initialColor = folder.color,
            onDismiss = { renameFolderFor = null },
        ) { name, color ->
            scope.launch { repo.renameFolder(folder.id, name, color) }
            renameFolderFor = null
        }
    }
    deleteFolderFor?.let { folder ->
        AppAlertDialog(
            onDismissRequest = { deleteFolderFor = null },
            title = { Text("Delete “${folder.name}”?") },
            text = { Text("The notebooks in this subject will be kept and moved to All.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch { repo.deleteFolder(folder.id) }
                        if (selectedFolderId == folder.id) onSelectFolder(ALL_FOLDERS)
                        deleteFolderFor = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete") }
            },
            dismissButton = { AppTextButton("Cancel", onClick = { deleteFolderFor = null }) },
        )
    }
    if (showAppearance) {
        AppearanceSheet(themeMode, dynamicColor, onThemeChange, onDynamicChange) { showAppearance = false }
    }
}

@Composable
private fun SidebarDestination(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().height(44.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = contentColor)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = contentColor)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SidebarFolderRow(
    name: String,
    count: Int,
    selected: Boolean,
    dotColor: Color? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().height(40.dp).clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(if (dotColor == null) 8.dp else 10.dp)
                    .clip(CircleShape)
                    .background(dotColor ?: MaterialTheme.colorScheme.onSurfaceVariant),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SidebarActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ContinueReadingCard(
    repo: NotePadRepository,
    notebook: Notebook,
    subjectColor: Color,
    renderThumbnail: Boolean,
    phoneLayout: Boolean,
    onOpen: () -> Unit,
) {
    val pages by repo.pages(notebook.id).collectAsState(initial = emptyList())
    val page = pages.getOrNull(notebook.lastPageIndex)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) Motion.pressScale else 1f,
        tween(Motion.press, easing = Motion.emphasized),
        label = "continue-press",
    )
    Surface(
        modifier = Modifier.width(if (phoneLayout) 280.dp else 360.dp).height(150.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onOpen),
        shape = RoundedCornerShape(Spec.coverRadius),
        color = NotePadTheme.tokens.surface,
        shadowElevation = Spec.pillShadow,
        border = BorderStroke(Spec.hairline, NotePadTheme.tokens.border),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(if (phoneLayout) 92.dp else 120.dp).fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = Spec.coverRadius, bottomStart = Spec.coverRadius)),
            ) {
                PagePreview(
                    repo = repo,
                    page = page,
                    paperColor = libraryPreviewPaper(),
                    modifier = Modifier.fillMaxSize(),
                    renderEnabled = renderThumbnail,
                    cropScale = 2.2f,
                    cropToContent = true,
                )
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.035f)))
            }
            Column(Modifier.fillMaxHeight().weight(1f).padding(horizontal = 12.dp, vertical = 14.dp)) {
                Text(notebook.title, style = MaterialTheme.typography.titleMedium.copy(fontFamily = titleFontFamily(notebook.title)), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Page ${notebook.lastPageIndex + 1} of ${notebook.pageCount.coerceAtLeast(1)} · ${recentlyOpenedLabel(notebook.lastOpenedAt)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                LibraryProgressTrack(
                    ((notebook.lastPageIndex + 1f) / notebook.pageCount.coerceAtLeast(1)).coerceIn(0f, 1f),
                    subjectColor,
                    Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun LibraryProgressTrack(progress: Float, color: Color, modifier: Modifier = Modifier) {
    // Quiet reading-progress line: ChatGPT-style neutral ink, never the accent.
    val ink = NotePadTheme.tokens.ink
    Box(modifier.height(2.dp).clip(CircleShape).background(ink.copy(alpha = 0.10f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).clip(CircleShape).background(ink.copy(alpha = 0.55f)))
    }
}

private fun recentlyOpenedLabel(openedAt: Long?): String {
    val elapsed = (System.currentTimeMillis() - (openedAt ?: System.currentTimeMillis())).coerceAtLeast(0L)
    val minutes = elapsed / 60_000
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} d ago"
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun NotebookCard(
    repo: NotePadRepository,
    notebook: Notebook,
    tags: List<Tag>,
    compact: Boolean,
    modifier: Modifier,
    subjectColor: Color,
    renderThumbnail: Boolean,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?,
    onOpen: () -> Unit,
    onMore: () -> Unit,
) {
    val pages by repo.pages(notebook.id).collectAsState(initial = emptyList())
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) Motion.pressScale else 1f,
        tween(Motion.press, easing = Motion.emphasized),
        label = "press",
    )
    val cover = remember(notebook.id, notebook.coverColor) { bookCoverColor(notebook) }
    val tagNames = remember(tags, notebook.tagIds) { tags.filter { it.id in notebook.tagIds }.take(2).map { it.name } }
    val coverAspect = pages.firstOrNull()?.let { (it.displayWidthPt / it.displayHeightPt).coerceIn(0.58f, 1.3f) } ?: 0.72f
    val radius = RoundedCornerShape(Spec.coverRadius)
    val t = NotePadTheme.tokens
    val sharedModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) {
            Modifier.sharedElement(
                sharedContentState = rememberSharedContentState("notebook-cover-${notebook.id}"),
                animatedVisibilityScope = animatedVisibilityScope,
                boundsTransform = { _, _ -> tween(Motion.shared, easing = Motion.emphasized) },
            )
        }
    } else Modifier
    Column(modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(coverAspect)
                .shadow(Spec.pillShadow, radius, ambientColor = t.shadow, spotColor = t.shadow)
                .clip(radius)
                .border(Spec.hairline, t.border, radius)
                .then(sharedModifier)
                .combinedClickable(interactionSource = interaction, indication = null, onClick = onOpen, onLongClick = onMore),
        ) {
            when {
                notebook.documentKind == "file" -> FileCover(notebook, Modifier.fillMaxSize())
                pages.any { it.kind == PageKind.PDF } -> Box(Modifier.fillMaxSize().background(t.page)) {
                    PagePreview(repo, pages.firstOrNull(), t.page, Modifier.fillMaxSize(), renderEnabled = renderThumbnail)
                    Surface(Modifier.align(Alignment.TopStart).padding(8.dp), color = t.ink.copy(alpha = 0.85f), shape = RoundedCornerShape(6.dp)) {
                        Text("PDF", Modifier.padding(horizontal = 6.dp, vertical = 3.dp), color = t.bg, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp))
                    }
                }
                pages.isNotEmpty() -> Box(Modifier.fillMaxSize().background(paperOf(notebook))) {
                    PagePreview(repo, pages.firstOrNull(), paperOf(notebook), Modifier.fillMaxSize(), renderEnabled = renderThumbnail)
                }
                else -> BookCover(notebook.title, cover, false, Modifier.fillMaxSize(), tagNames)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(notebook.title, style = MaterialTheme.typography.titleSmall.copy(fontFamily = titleFontFamily(notebook.title)), fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(subjectColor))
                    Spacer(Modifier.width(6.dp))
                    Text(meta(notebook), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (notebook.lastOpenedAt != null && notebook.pageCount > 0) {
                    Text(progressLabel(notebook.lastPageIndex, notebook.pageCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LibraryProgressTrack(
                        ((notebook.lastPageIndex + 1f) / notebook.pageCount).coerceIn(0f, 1f),
                        subjectColor,
                        Modifier.fillMaxWidth().padding(top = 5.dp),
                    )
                }
            }
            if (!compact) AppIconButton(AppIcons.MoreVertical, "More", onClick = onMore, size = 28.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun subjectColor(notebook: Notebook, folders: List<Folder>): Color {
    val hex = folders.firstOrNull { it.id == notebook.folderId }?.color ?: return MaterialTheme.colorScheme.primary
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color(0xFF75885C))
}

@Composable
internal fun FileCover(notebook: Notebook, modifier: Modifier = Modifier) {
    val coverColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val titleColor = accessibleTextColor(coverColor, MaterialTheme.colorScheme.onSurface)
    val badgeColor = MaterialTheme.colorScheme.primaryContainer
    val badgeTextColor = accessibleTextColor(badgeColor, MaterialTheme.colorScheme.onPrimaryContainer)
    Box(modifier.background(coverColor)) {
        Text(notebook.originalFilename ?: notebook.title, Modifier.fillMaxWidth().padding(18.dp), style = MaterialTheme.typography.titleSmall, color = titleColor, maxLines = 4, overflow = TextOverflow.Ellipsis)
        Surface(Modifier.align(Alignment.Center).padding(top = 12.dp), color = badgeColor, shape = RoundedCornerShape(18.dp)) {
            Text(
                fileTypeBadge(notebook.fileMimeType, notebook.originalFilename),
                Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = badgeTextColor,
            )
        }
    }
}

@Composable
internal fun BookCover(title: String, color: Color, isPdf: Boolean, modifier: Modifier = Modifier, tagNames: List<String> = emptyList()) {
    val titleColor = if (android.graphics.Color.luminance(color.toArgb()) < 0.55f) {
        Color.White.copy(alpha = 0.95f)
    } else {
        Color(0xFF202020)
    }
    Box(modifier.background(color)) {
        Text(
            title,
            Modifier.fillMaxWidth().padding(start = 18.dp, top = 20.dp, end = if (isPdf) 56.dp else 16.dp),
            color = titleColor,
            style = MaterialTheme.typography.titleMedium.copy(fontFamily = titleFontFamily(title), fontWeight = FontWeight.SemiBold),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (tagNames.isNotEmpty()) {
            Text(
                tagNames.joinToString("  ") { "#$it" },
                Modifier.align(Alignment.BottomStart).padding(start = 20.dp, end = 8.dp, bottom = 12.dp),
                color = titleColor.copy(alpha = 0.82f),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isPdf) {
            Surface(
                Modifier.align(Alignment.TopEnd).padding(8.dp),
                color = Color(0xCC15161A),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text("PDF", Modifier.padding(horizontal = 6.dp, vertical = 3.dp), color = Color.White, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp))
            }
        }
    }
}

private val coverPalette = listOf(
    Color(0xFF7A2E2A), Color(0xFF2F5D50), Color(0xFF233A5E), Color(0xFFC08A2E),
    Color(0xFF5B3A5E), Color(0xFF4B5563), Color(0xFFB4532A), Color(0xFF6B6B2F),
)

internal fun bookCoverColor(notebook: Notebook): Color {
    notebook.coverColor?.let { hex -> runCatching { return Color(android.graphics.Color.parseColor(hex)) } }
    return coverPalette[Math.floorMod(notebook.id.hashCode(), coverPalette.size)]
}

@Composable
private fun EmptyLibrary(onNew: () -> Unit, onImport: () -> Unit) {
    EmptyState(icon = AppIcons.NotebookPen, title = "Your library is empty", body = "Start a blank notebook, or open a textbook PDF and write straight onto it.", modifier = Modifier.padding(top = 28.dp), action = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppButton("New notebook", onNew, kind = ButtonKind.Accent, icon = AppIcons.Plus, size = ButtonSize.Small)
            AppButton("Open a PDF", onImport, kind = ButtonKind.Outlined, size = ButtonSize.Small)
        }
    })
}

@Composable
internal fun SheetTitle(text: String) { SheetHeader(text) }

@Composable
internal fun SheetRow(icon: ImageVector, title: String, subtitle: String? = null, tint: Color = NotePadTheme.tokens.ink, onClick: () -> Unit) {
    SheetAction(icon = icon, label = title, supporting = subtitle, destructive = tint == NotePadTheme.tokens.danger, onClick = onClick)
}

/** Sheet row with the same icon tile and label as [SheetAction], and a control line underneath. */
@Composable
private fun SheetControlRow(icon: ImageVector, label: String, supporting: String?, content: @Composable () -> Unit) {
    val t = NotePadTheme.tokens
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(t.surface2, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = t.ink, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp), color = t.ink)
                if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall, color = t.ink3)
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.padding(start = 52.dp)) { content() }
    }
}

@Composable
private fun PaperRow(current: String?, onPick: (String) -> Unit) {
    val t = NotePadTheme.tokens
    val selectedHex = current ?: "#FFFFFF"
    SheetControlRow(AppIcons.Palette, "Paper colour", PAPER_COLORS.firstOrNull { it.first == selectedHex }?.second) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PAPER_COLORS.forEach { (hex, label) ->
                val sel = selectedHex == hex
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .border(2.dp, if (sel) t.accent else Color.Transparent, CircleShape)
                        .padding(4.dp).clip(CircleShape)
                        .background(parseHexColor(hex) ?: Color.White)
                        .border(Spec.hairline, t.borderStrong, CircleShape)
                        .clickable(onClickLabel = label) { onPick(hex) }
                        .semantics { contentDescription = "$label paper"; selected = sel },
                )
            }
        }
    }
}

@Composable
private fun LanguageRow(current: String, onPick: (String) -> Unit) {
    SheetControlRow(AppIcons.Languages, "Handwriting language", "Used by Recognise handwriting and search") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InkRecognizer.LANGUAGES.forEach { (tag, label) ->
                AppChip(label, selected = current == tag, onClick = { onPick(tag) })
            }
        }
    }
}

@Composable
private fun ThemeSwatch(mode: ThemeMode) {
    val (bg, fg) = when (mode) {
        ThemeMode.LIGHT -> LightTokens.bg to LightTokens.ink
        ThemeMode.DARK -> DarkTokens.bg to DarkTokens.ink
        ThemeMode.SEPIA -> PaperTokens.bg to PaperTokens.ink
        ThemeMode.SYSTEM -> NotePadTheme.tokens.surface to NotePadTheme.tokens.accent
    }
    Box(Modifier.size(40.dp, 28.dp).clip(RoundedCornerShape(6.dp)).background(bg).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))) {
        Box(Modifier.padding(6.dp).size(14.dp, 3.dp).background(fg, CircleShape))
        Box(Modifier.padding(start = 6.dp, top = 13.dp).size(22.dp, 3.dp).background(fg.copy(alpha = 0.5f), CircleShape))
    }
}

@Composable
internal fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AppAlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { AppTextField(text, { text = it }, label = "Title", placeholder = "Give this notebook a name", autoFocus = true) }, confirmButton = { AppButton(confirm, { onConfirm(text.trim()) }, enabled = text.isNotBlank(), size = ButtonSize.Small) }, dismissButton = { AppTextButton("Cancel", onDismiss, color = NotePadTheme.tokens.ink2) })
}

private val subjectColors = listOf("#B96C5C", "#C48C50", "#75885C", "#4F8278", "#62809A", "#7E7195", "#A66F82", "#84796B")

@Composable
private fun SubjectDialog(
    title: String, initial: String, initialColor: String?, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial) }
    var color by remember(initialColor) { mutableStateOf(initialColor ?: subjectColors.first()) }
    AppAlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AppTextField(name, { name = it }, label = "Subject name", placeholder = "e.g. Biology", autoFocus = true)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                subjectColors.forEach { hex -> ColorSwatch(Color(android.graphics.Color.parseColor(hex)), selected = color.equals(hex, true), onClick = { color = hex }) }
            }
        }
    }, confirmButton = { AppButton("Save", { onConfirm(name.trim(), color) }, enabled = name.isNotBlank(), size = ButtonSize.Small) }, dismissButton = { AppTextButton("Cancel", onDismiss, color = NotePadTheme.tokens.ink2) })
}

internal fun paperOf(nb: Notebook): Color = nb.coverColor?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: Color.White
private fun meta(nb: Notebook) = "${nb.pageCount} page${if (nb.pageCount == 1) "" else "s"} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(nb.updatedAt))}"

private fun librarySortLabel(sort: LibrarySort) = when (sort) {
    LibrarySort.RECENT -> "Recent"
    LibrarySort.NAME -> "Name"
    LibrarySort.DATE_ADDED -> "Date added"
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun sharedCoverModifier(
    notebook: Notebook,
    sharedTransitionScope: SharedTransitionScope?,
    animatedVisibilityScope: AnimatedVisibilityScope?,
): Modifier {
    if (sharedTransitionScope == null || animatedVisibilityScope == null) return Modifier
    return with(sharedTransitionScope) {
        Modifier.sharedElement(
            sharedContentState = rememberSharedContentState("notebook-cover-${notebook.id}"),
            animatedVisibilityScope = animatedVisibilityScope,
            boundsTransform = { _, _ -> tween(Motion.shared, easing = Motion.emphasized) },
        )
    }
}

/** Single-choice row used in pickers: leading dot or icon, label, check when selected. */
@Composable
private fun PickRow(text: String, selected: Boolean, dot: Color? = null, icon: ImageVector? = null, accent: Boolean = false, onClick: () -> Unit) {
    val t = NotePadTheme.tokens
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.sm))
            .background(if (selected) t.surface2 else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            dot != null -> Box(Modifier.size(10.dp).background(dot, CircleShape))
            icon != null -> Icon(icon, null, tint = if (accent) t.accentInk else t.ink2, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = if (accent) t.accentInk else t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (selected) Icon(AppIcons.Check, null, tint = t.accentInk, modifier = Modifier.size(18.dp))
    }
}
