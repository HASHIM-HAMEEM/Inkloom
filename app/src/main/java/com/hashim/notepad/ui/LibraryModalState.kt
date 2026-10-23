package com.hashim.notepad.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/** One pending command, never a set of persistent action counters. */
enum class LibraryAction { ADD, IMPORT, NEW_SUBJECT }
data class LibraryActionRequest(val id: Long, val action: LibraryAction)

internal class LibraryActionMailbox {
    var pending by mutableStateOf<LibraryActionRequest?>(null)
        private set
    private var nextId = 0L
    fun issue(action: LibraryAction) { pending = LibraryActionRequest(++nextId, action) }
    fun clear() { pending = null }
    fun consume(request: LibraryActionRequest): Boolean {
        if (pending != request) return false
        pending = null
        return true
    }
}

internal enum class LibraryModal {
    ADD, CREATE_NOTEBOOK, NOTEBOOK_ACTIONS, RENAME_NOTEBOOK, DELETE_NOTEBOOK,
    CREATE_SUBJECT, SUBJECT_ACTIONS, RENAME_SUBJECT, DELETE_SUBJECT,
    MOVE_NOTEBOOK, TAGS, IMPORT_DETAILS, PDF_PASSWORD, APPEARANCE,
}

/** One modal slot; replacing a panel discards its old visibility and payload. */
internal class LibraryModalState {
    private data class Entry(val kind: LibraryModal, val payload: Any, val token: Long)
    private var entry by mutableStateOf<Entry?>(null)
    private var nextToken = 0L
    val active: LibraryModal? get() = entry?.kind
    val token: Long? get() = entry?.token
    fun clear() { entry = null }
    fun dismiss(kind: LibraryModal) { if (entry?.kind == kind) entry = null }
    fun dismissToken(token: Long?) { if (token != null && entry?.token == token) entry = null }

    fun flag(kind: LibraryModal): MutableState<Boolean> = SlotState(
        read = { entry?.kind == kind },
        write = { if (it) entry = Entry(kind, Unit, ++nextToken) else dismiss(kind) },
    )

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> value(kind: LibraryModal): MutableState<T?> = SlotState(
        read = { entry?.takeIf { it.kind == kind }?.payload as T? },
        write = { if (it == null) dismiss(kind) else entry = Entry(kind, it, ++nextToken) },
    )
}

private class SlotState<T>(private val read: () -> T, private val write: (T) -> Unit) : MutableState<T> {
    override var value: T
        get() = read()
        set(value) = write(value)
    override fun component1(): T = value
    override fun component2(): (T) -> Unit = { value = it }
}

internal val LocalLibraryModalState = staticCompositionLocalOf<LibraryModalState?> { null }
