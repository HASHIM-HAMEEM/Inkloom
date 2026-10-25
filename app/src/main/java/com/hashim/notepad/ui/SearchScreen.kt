package com.hashim.notepad.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.hashim.notepad.data.NotePadRepository
import com.hashim.notepad.data.SearchHit
import com.hashim.notepad.data.SearchResults
import com.hashim.notepad.search.SearchFilter
import com.hashim.notepad.search.SearchSource
import com.hashim.notepad.search.SearchSourcePolicy
import com.hashim.notepad.search.TextNormalizer
import com.hashim.notepad.ui.icons.AppIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onStart

/** Search across handwriting, typed text, PDF text layers and PDF annotations. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    repo: NotePadRepository,
    onBack: () -> Unit,
    onOpenPage: (notebookId: String, pageId: String, query: String) -> Unit,
    showBack: Boolean = true,
) {
    val t = NotePadTheme.tokens
    // `showBack` is false only for the expanded sidebar shell. Medium drawer-backed windows still
    // need the larger search hierarchy; only an actual <600dp window gets the phone treatment.
    val widthDp = LocalConfiguration.current.screenWidthDp
    val phoneWindow = isPhoneWindow(widthDp)
    val wide = !phoneWindow
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var resultQuery by remember { mutableStateOf("") }
    var truncated by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(SearchFilter.All) }
    LaunchedEffect(repo, query) {
        if (query.isBlank()) {
            hits = emptyList()
            resultQuery = ""
            truncated = false
            searching = false
            return@LaunchedEffect
        }
        repo.searchChanges().onStart { emit(Unit) }.collectLatest {
            searching = true
            delay(200)
            val result = repo.searchResults(query)
            hits = result.hits
            truncated = result.truncated
            resultQuery = query
            searching = false
        }
    }
    val shown = remember(hits, filter) { hits.filter(filter::accepts) }
    val groups = remember(shown) { shown.groupBy { it.notebookId }.values.toList() }
    val counts = remember(hits) { SearchFilter.entries.associateWith { f -> hits.count(f::accepts) } }

    Column(Modifier.fillMaxSize().background(t.bg).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.statusBarsPadding().widthIn(max = 760.dp).fillMaxWidth()
                .padding(start = if (wide) 28.dp else 12.dp, end = if (wide) 28.dp else 16.dp, top = if (wide) 40.dp else 8.dp),
        ) {
            if (wide) {
                Text("Search", style = MaterialTheme.typography.displaySmall, color = t.ink, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(6.dp))
                Text("Handwriting, typed text, PDF text layers, OCR and PDF notes", style = MaterialTheme.typography.bodyMedium, color = t.ink2)
                Spacer(Modifier.height(20.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showBack) {
                    AppIconButton(AppIcons.Back, "Back", onClick = onBack)
                    Spacer(Modifier.width(4.dp))
                }
                AppSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    modifier = Modifier.weight(1f),
            placeholder = "Search handwriting, text layers, OCR and PDFs",
                    autoFocus = true,
                    elevated = wide,
                )
            }
            if (hits.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = if (showBack && phoneWindow) 52.dp else 0.dp)) {
                    items(SearchFilter.entries.filter { it == SearchFilter.All || (counts[it] ?: 0) > 0 }) { f ->
                        AppChip(f.label, selected = filter == f, onClick = { filter = f }, count = counts[f])
                    }
                }
            }
        }

        val state = when {
            query.isBlank() -> 0
            shown.isNotEmpty() -> 2
            searching || resultQuery != query -> 3
            else -> 1
        }
        AnimatedContent(state, transitionSpec = { fadeIn(tween(Motion.medium, easing = Motion.emphasized)) togetherWith fadeOut(tween(Motion.short)) }, label = "search-state", modifier = Modifier.weight(1f)) { s ->
            when (s) {
                0 -> SearchIntro(Modifier.fillMaxSize())
                3 -> LoadingState("Searching…", Modifier.fillMaxSize().padding(top = 48.dp))
                1 -> EmptyState(
                    AppIcons.SearchX,
                    if (hits.isEmpty()) "No matches for “$query”" else "No ${filter.label.lowercase()} matches",
                    if (hits.isEmpty()) "Handwriting becomes searchable after Recognise handwriting in a notebook’s menu." else "Try another filter to see the other ${hits.size} result${if (hits.size == 1) "" else "s"}.",
                    Modifier.fillMaxSize().padding(top = 48.dp),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(start = if (wide) 28.dp else 16.dp, end = if (wide) 28.dp else 16.dp, top = 16.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    item(key = "summary") {
                        Text(
                            if (truncated) {
                                "Showing first ${SearchResults.MAX_DISPLAY_RESULTS} matches — more matches omitted"
                            } else {
                                "${shown.size} result${if (shown.size == 1) "" else "s"} in ${groups.size} notebook${if (groups.size == 1) "" else "s"}"
                            },
                            style = MaterialTheme.typography.labelLarge, color = t.ink3,
                            modifier = Modifier.widthIn(max = if (wide) 704.dp else 760.dp).fillMaxWidth().padding(start = 4.dp),
                        )
                    }
                    items(groups, key = { it.first().notebookId }) { group ->
                        ResultGroup(group, resultQuery, Modifier.widthIn(max = if (wide) 704.dp else 760.dp).fillMaxWidth().animateItem()) { hit ->
                            onOpenPage(hit.notebookId, hit.pageId, resultQuery)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchIntro(modifier: Modifier) {
    val t = NotePadTheme.tokens
    Column(modifier.padding(horizontal = 24.dp).padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp).background(t.surface2, RoundedCornerShape(Radius.lg)), contentAlignment = Alignment.Center) {
            Icon(AppIcons.TextSearch, null, tint = t.ink2, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("Search everything", style = MaterialTheme.typography.titleLarge, color = t.ink)
        Spacer(Modifier.height(6.dp))
        Text(
            "Type a word in Arabic, Urdu or English.",
            style = MaterialTheme.typography.bodyMedium, color = t.ink2,
        )
        Spacer(Modifier.height(24.dp))
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            IntroRow(AppIcons.PenLine, "Handwriting", "After Recognise handwriting in a notebook’s menu")
            IntroRow(AppIcons.Type, "Typed text", "Text boxes on every page")
            IntroRow(AppIcons.FileText, "PDFs", "Text layers, OCR words and recognised handwriting, plus your typed notes")
        }
    }
}

@Composable
private fun IntroRow(icon: ImageVector, title: String, body: String) {
    val t = NotePadTheme.tokens
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(t.surface).border(Spec.hairline, t.border, RoundedCornerShape(Radius.md)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = t.ink2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = t.ink)
            Text(body, style = MaterialTheme.typography.bodySmall, color = t.ink3)
        }
    }
}

/** One notebook's hits in a single card: serif notebook name, then hairline-separated snippets. */
@Composable
private fun ResultGroup(group: List<SearchHit>, query: String, modifier: Modifier, onOpen: (SearchHit) -> Unit) {
    val t = NotePadTheme.tokens
    val shape = RoundedCornerShape(Radius.lg)
    Column(modifier.clip(shape).background(t.surface).border(Spec.hairline, t.border, shape)) {
        val title = group.first().notebookTitle
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Notebook, null, tint = t.ink3, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = titleFontFamily(title)),
                color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text("${group.size}", style = MaterialTheme.typography.labelMedium, color = t.ink3)
        }
        group.forEachIndexed { i, hit ->
            if (i > 0) Box(Modifier.padding(start = 62.dp).fillMaxWidth().height(Spec.hairline).background(t.border))
            ResultRow(hit, query) { onOpen(hit) }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ResultRow(hit: SearchHit, query: String, onClick: () -> Unit) {
    val t = NotePadTheme.tokens
    val interaction = remember { MutableInteractionSource() }
    val snippet = highlight(hit.snippet, query, SpanStyle(background = t.accentSoft, color = t.accentInk, fontWeight = FontWeight.SemiBold))
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(interactionSource = interaction, indication = null, onClickLabel = "Open page ${hit.pageIndex}", onClick = onClick)
            .pressable(interaction)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 2.dp).size(34.dp).background(t.surface2, RoundedCornerShape(Radius.sm)), contentAlignment = Alignment.Center) {
            Icon(sourceIcon(hit.source), null, tint = t.ink2, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(snippet, style = MaterialTheme.typography.bodyMedium, color = t.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text("Page ${hit.pageIndex}  ·  ${sourceLabel(hit.source)}", style = MaterialTheme.typography.labelMedium, color = t.ink3)
        }
        Icon(AppIcons.ChevronRight, null, tint = t.ink3, modifier = Modifier.padding(start = 8.dp, top = 8.dp).size(16.dp))
    }
}

/** Marks occurrences in normalized text, then maps the ranges back onto the original snippet. */
internal fun highlight(text: String, query: String, style: SpanStyle): AnnotatedString {
    val needle = TextNormalizer.normalize(query).text
    if (needle.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    val normalized = TextNormalizer.normalize(text)
    return buildAnnotatedString {
        var sourceStart = 0
        var normalizedStart = 0
        while (normalizedStart < normalized.text.length) {
            val at = normalized.text.indexOf(needle, normalizedStart)
            if (at < 0) break
            val (matchStart, matchEnd) = normalized.sourceRange(text, at, at + needle.length)
            if (matchStart < sourceStart) {
                normalizedStart = at + needle.length
                continue
            }
            append(text.substring(sourceStart, matchStart))
            withStyle(style) { append(text.substring(matchStart, matchEnd)) }
            sourceStart = matchEnd
            normalizedStart = at + needle.length
        }
        append(text.substring(sourceStart))
    }
}

private fun sourceIcon(source: String): ImageVector = when (source) {
    SearchSource.INK -> AppIcons.PenLine
    SearchSource.TEXT -> AppIcons.Type
    SearchSource.PDF, SearchSource.OCR -> AppIcons.FileText
    SearchSource.PDF_ANNOT, SearchSource.PDF_MARK -> AppIcons.StickyNote
    SearchSource.TITLE -> AppIcons.BookText
    SearchSource.FILENAME -> AppIcons.FileSearch
    else -> AppIcons.Search
}

private fun sourceLabel(source: String) = SearchSourcePolicy.label(source)
