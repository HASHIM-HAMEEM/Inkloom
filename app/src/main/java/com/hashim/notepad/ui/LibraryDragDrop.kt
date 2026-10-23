package com.hashim.notepad.ui

import android.content.ClipData
import android.content.ClipDescription
import android.view.DragEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draganddrop.mimeTypes
import com.hashim.notepad.data.Folder

/** Deliberately app-private: no global flag means the drag cannot leave this app window. */
internal const val LIBRARY_DRAG_MIME = "application/vnd.com.hashim.notepad.library-notebook"

internal data class LibraryDragItem(val id: String, val title: String, val folderId: String?)
internal data class SubjectDropTarget(val key: String, val folderId: String?, val label: String, val bounds: Rect, val priority: Int)
internal data class LibraryDropRequest(val item: LibraryDragItem, val folderId: String?, val label: String)
internal data class LibraryDragSource(val item: LibraryDragItem, val bounds: Rect, val onDrop: (LibraryDropRequest) -> Unit)

/**
 * Same-window identity and the source callback travel in localState. ClipData contains only an
 * empty marker item; notebook titles, file paths, PDF bytes, and URIs never enter the payload.
 */
internal class NativeLibraryDragSession(
    val item: LibraryDragItem,
    val onDrop: (LibraryDropRequest) -> Unit = {},
)

internal fun nativeLibraryTransferData(session: NativeLibraryDragSession): DragAndDropTransferData =
    DragAndDropTransferData(
        clipData = ClipData(
            ClipDescription("NotePad library notebook", arrayOf(LIBRARY_DRAG_MIME)),
            ClipData.Item(""),
        ),
        localState = session,
    )

internal fun isNativeLibraryDrag(event: DragEvent): Boolean =
    event.clipDescription?.hasMimeType(LIBRARY_DRAG_MIME) == true &&
        event.localState is NativeLibraryDragSession

internal fun isNativeLibraryDrag(event: DragAndDropEvent): Boolean =
    event.mimeTypes().contains(LIBRARY_DRAG_MIME) &&
        event.toAndroidDragEvent().localState is NativeLibraryDragSession

/** All coordinates are in the same Compose root, including the expanded tablet sidebar. */
@Stable
internal class LibraryDragState {
    var item: LibraryDragItem? by mutableStateOf(null)
        private set
    var pointer: Offset by mutableStateOf(Offset.Zero)
        private set
    var hovered: SubjectDropTarget? by mutableStateOf(null)
        private set

    private val targets = linkedMapOf<String, SubjectDropTarget>()
    private val sources = linkedMapOf<String, LibraryDragSource>()
    private var nativeSession: NativeLibraryDragSession? = null
    internal var cancelPlatformDrag: (() -> Unit)? = null

    fun registerSource(source: LibraryDragSource) { sources[source.item.id] = source }
    fun unregisterSource(id: String) { sources.remove(id) }
    fun sourceAt(position: Offset): LibraryDragSource? = sources.values.lastOrNull { it.bounds.contains(position) }

    fun register(target: SubjectDropTarget) {
        if (targets[target.key] == target) return
        targets[target.key] = target
        updateHover()
    }

    fun unregister(key: String) {
        targets.remove(key)
        updateHover()
    }

    /** Kept as a small pure state seam for existing unit coverage and native-session tests. */
    fun start(value: LibraryDragItem, rootPosition: Offset) {
        item = value
        pointer = rootPosition
        updateHover()
    }

    fun moveBy(delta: Offset) {
        if (item == null) return
        pointer += delta
        updateHover()
    }

    fun moveTo(rootPosition: Offset) {
        if (item == null) return
        pointer = rootPosition
        updateHover()
    }

    internal fun beginNative(session: NativeLibraryDragSession): Boolean {
        if (nativeSession != null || item != null) return false
        nativeSession = session
        start(session.item, Offset.Zero)
        return true
    }

    internal fun updateNativeLocation(rootPosition: Offset): Boolean {
        if (nativeSession == null) return false
        moveTo(rootPosition)
        return true
    }

    /** Validates both the localState identity and the target coordinate before producing a drop. */
    internal fun finishNative(
        session: NativeLibraryDragSession,
        targetKey: String,
        rootPosition: Offset,
    ): LibraryDropRequest? {
        if (nativeSession !== session) return null
        moveTo(rootPosition)
        val source = item
        val destination = targets[targetKey]
        val result = if (
            source != null && destination != null &&
            destination.bounds.contains(rootPosition) &&
            source.folderId != destination.folderId
        ) {
            LibraryDropRequest(source, destination.folderId, destination.label)
        } else {
            null
        }
        cancel(cancelPlatform = false)
        return result
    }

    fun finish(): LibraryDropRequest? {
        val source = item
        val destination = hovered
        val result = if (source != null && destination != null && source.folderId != destination.folderId) {
            LibraryDropRequest(source, destination.folderId, destination.label)
        } else {
            null
        }
        cancel()
        return result
    }

    fun cancel(cancelPlatform: Boolean = true) {
        val hadNativeSession = nativeSession != null
        nativeSession = null
        item = null
        hovered = null
        pointer = Offset.Zero
        if (cancelPlatform && hadNativeSession) cancelPlatformDrag?.invoke()
    }

    private fun updateHover() {
        hovered = if (item == null) null else targets.values
            .filter { it.bounds.width > 0f && it.bounds.height > 0f && it.bounds.contains(pointer) }
            .maxByOrNull { it.priority }
    }
}

/**
 * One stable native target owns the whole library window. Android snapshots interested targets
 * at STARTED, so subject shelf cells composed afterward must be hit-tested by this root at DROP.
 * Native DragEvent x/y are already Compose-root coordinates; never add a cell's layout offset.
 */
internal class LibraryNativeDragEventDispatcher(
    private val drag: LibraryDragState,
    private val rootPosition: (DragEvent) -> Offset = { Offset(it.x, it.y) },
) {
    private var session: NativeLibraryDragSession? = null

    fun dispatch(event: DragEvent): Boolean = when (event.action) {
        DragEvent.ACTION_DRAG_STARTED -> {
            val candidate = event.localState as? NativeLibraryDragSession
            if (!isNativeLibraryDrag(event) || candidate == null || !drag.beginNative(candidate)) {
                false
            } else {
                session = candidate
                true
            }
        }
        DragEvent.ACTION_DRAG_ENTERED,
        DragEvent.ACTION_DRAG_LOCATION ->
            session != null && event.localState === session && drag.updateNativeLocation(rootPosition(event))
        DragEvent.ACTION_DRAG_EXITED -> {
            if (session != null && event.localState === session) {
                drag.updateNativeLocation(Offset(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY))
                true
            } else false
        }
        DragEvent.ACTION_DROP -> {
            val activeSession = session
            if (activeSession == null || event.localState !== activeSession) {
                false
            } else {
                val point = rootPosition(event)
                drag.updateNativeLocation(point)
                val destination = drag.hovered
                val request = destination?.let { drag.finishNative(activeSession, it.key, point) }
                if (request == null) {
                    false
                } else {
                    activeSession.onDrop(request)
                    true
                }
            }
        }
        DragEvent.ACTION_DRAG_ENDED -> {
            if (session != null && event.localState === session) {
                drag.cancel(cancelPlatform = false)
                session = null
                true
            } else false
        }
        else -> false
    }
}

internal val LocalLibraryDragState = staticCompositionLocalOf<LibraryDragState?> { null }

internal fun subjectShelfScrollStep(physicalDirection: Int, rtl: Boolean): Int = physicalDirection * if (rtl) -10 else 10

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Suppress("DEPRECATION") // Supported native overload exposes hold recognition and retains card-copy shadow.
internal fun Modifier.libraryDragSource(
    drag: LibraryDragState,
    item: LibraryDragItem,
    enabled: Boolean,
    onDrop: (LibraryDropRequest) -> Unit,
    onAccessibleMove: () -> Unit,
): Modifier = composed {
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val latestDrop by rememberUpdatedState(onDrop)
    val latestItem by rememberUpdatedState(item)
    val latestAccessibleMove by rememberUpdatedState(onAccessibleMove)
    val lifted = drag.item?.id == item.id
    val alpha by animateFloatAsState(if (lifted) 0.30f else 1f, tween(150), label = "drag-source-alpha")
    DisposableEffect(drag, item.id) { onDispose { drag.unregisterSource(item.id) } }
    val measuredBounds = bounds
    SideEffect {
        if (enabled) drag.registerSource(LibraryDragSource(item, measuredBounds) { latestDrop(it) })
        else drag.unregisterSource(item.id)
    }

    val nativeSource = if (enabled) {
        Modifier.dragAndDropSource(block = {
            // Only pickup recognition is explicit. Android still owns transfer, shadow and drop.
            // The default native detector conflicts with the card's independent clickable node.
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    startTransfer(nativeLibraryTransferData(NativeLibraryDragSession(latestItem, latestDrop)))
                },
                onDrag = { change, _ -> change.consume() },
            )
        })
    } else {
        Modifier
    }

    this
        .testTag("library-drag-${item.id}")
        .onGloballyPositioned {
            bounds = it.boundsInRoot()
            if (enabled) drag.registerSource(LibraryDragSource(item, bounds) { latestDrop(it) })
        }
        .then(nativeSource)
        .graphicsLayer { this.alpha = alpha }
        .semantics {
            customActions = listOf(CustomAccessibilityAction("Move to subject") { latestAccessibleMove(); true })
        }
}

/**
 * Root ownership prevents LazyGrid recycling from cancelling the platform drag. Unlike the old
 * pointer loop, Android owns the gesture and dispatches native STARTED/LOCATION/DROP/ENDED events.
 */
internal fun Modifier.libraryDragGestures(drag: LibraryDragState, enabled: Boolean): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current
    val dispatcher = remember(drag) { LibraryNativeDragEventDispatcher(drag) }
    DisposableEffect(drag, view, enabled) {
        drag.cancelPlatformDrag = { view.cancelDragAndDrop() }
        if (!enabled) drag.cancel()
        onDispose {
            drag.cancel()
            drag.cancelPlatformDrag = null
        }
    }
    val target = remember(drag, haptics) {
        object : DragAndDropTarget {
            override fun onStarted(event: DragAndDropEvent) {
                if (dispatcher.dispatch(event.toAndroidDragEvent())) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }

            override fun onEntered(event: DragAndDropEvent) {
                dispatcher.dispatch(event.toAndroidDragEvent())
            }

            override fun onExited(event: DragAndDropEvent) {
                dispatcher.dispatch(event.toAndroidDragEvent())
            }

            override fun onMoved(event: DragAndDropEvent) {
                dispatcher.dispatch(event.toAndroidDragEvent())
            }

            override fun onDrop(event: DragAndDropEvent): Boolean =
                dispatcher.dispatch(event.toAndroidDragEvent())

            override fun onEnded(event: DragAndDropEvent) {
                dispatcher.dispatch(event.toAndroidDragEvent())
            }
        }
    }
    this.then(
        if (enabled) {
            Modifier.dragAndDropTarget({ event: DragAndDropEvent -> isNativeLibraryDrag(event) }, target)
        } else {
            Modifier
        },
    )
}

internal fun Modifier.librarySubjectDropTarget(
    key: String,
    folderId: String?,
    label: String,
    priority: Int = 0,
): Modifier = composed {
    val drag = LocalLibraryDragState.current ?: return@composed this
    var bounds by remember { mutableStateOf(Rect.Zero) }
    DisposableEffect(drag, key) { onDispose { drag.unregister(key) } }
    val measuredBounds = bounds
    SideEffect { drag.register(SubjectDropTarget(key, folderId, label, measuredBounds, priority)) }
    val active = drag.item != null
    val hovered = active && drag.hovered?.key == key
    val t = NotePadTheme.tokens
    val fill by animateColorAsState(if (hovered) t.accentSoft else Color.Transparent, tween(140), label = "subject-drop-hover")
    val shape = if (priority == 50) RoundedCornerShape(50) else RoundedCornerShape(12.dp)

    this
        .testTag("subject-drop-$key")
        .onGloballyPositioned {
            bounds = it.boundsInRoot()
            drag.register(SubjectDropTarget(key, folderId, label, bounds, priority))
        }
        .background(fill, shape)
        .then(if (active && (hovered || priority >= 200)) Modifier.border(if (hovered) 2.dp else 1.dp, if (hovered) t.accentInk else t.borderStrong, shape) else Modifier)
}

/** Appears during a native drag so subjects remain reachable even after scrolling the library. */
@Composable
internal fun LibrarySubjectDropShelf(folders: List<Folder>, modifier: Modifier = Modifier) {
    val drag = LocalLibraryDragState.current ?: return
    if (drag.item == null) return
    val t = NotePadTheme.tokens
    val scroll = rememberScrollState()
    var shelfBounds by remember { mutableStateOf(Rect.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val edge = with(density) { 32.dp.toPx() }
    // Android owns the finger; scrolling is driven by native LOCATION events recorded by the root.
    LaunchedEffect(drag.item?.id, scroll, layoutDirection) {
        while (drag.item != null) {
            val p = drag.pointer
            if (p.y in shelfBounds.top..shelfBounds.bottom && p.x in (shelfBounds.left - edge)..(shelfBounds.right + edge) && shelfBounds.width > 0f) {
                val direction = when {
                    p.x < shelfBounds.left + edge -> -1
                    p.x > shelfBounds.right - edge -> 1
                    else -> 0
                }
                if (direction != 0) scroll.scrollTo((scroll.value + subjectShelfScrollStep(direction, layoutDirection == LayoutDirection.Rtl)).coerceIn(0, scroll.maxValue))
            }
            kotlinx.coroutines.delay(32)
        }
    }
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = t.surface,
        border = BorderStroke(1.dp, t.border), shadowElevation = 3.dp) {
        Column(Modifier.padding(12.dp)) {
            Text(
                when {
                    drag.hovered == null -> "Drop into a subject"
                    drag.hovered!!.folderId == drag.item?.folderId -> if (drag.hovered!!.folderId == null) "This item has no subject" else "Already in ${drag.hovered!!.label}"
                    else -> "Release to move into ${drag.hovered!!.label}"
                },
                style = MaterialTheme.typography.labelLarge, color = t.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().onGloballyPositioned { shelfBounds = it.boundsInRoot() }
                .horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DropShelfCell("No subject", null, "shelf-none")
                folders.forEach { DropShelfCell(it.name, it.id, "shelf-${it.id}") }
            }
        }
    }
}

@Composable
private fun DropShelfCell(label: String, folderId: String?, key: String) {
    val t = NotePadTheme.tokens
    Box(Modifier.librarySubjectDropTarget(key, folderId, label, priority = 200)
        .heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = t.ink, maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp))
    }
}
