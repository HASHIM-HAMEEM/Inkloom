package com.hashim.notepad.sync

import com.hashim.notepad.data.NotePadRepository

/**
 * Marks a locally-built row as the already-synced baseline expected by legacy replacement fixtures.
 * The caller must build/capture the local snapshot first; only the exact target outbox key is acked.
 */
internal fun acknowledgeAlreadySyncedFixture(
    engine: SyncEngine,
    repo: NotePadRepository,
    capturedUserId: String,
    table: String,
    rowId: String,
    serverVersion: Long,
) {
    // This is the legitimate public lazy-v2 initializer; direct applyRemote/pull adapters must not
    // invoke the private helper or silently bypass production conflict safety.
    engine.pendingConflicts(capturedUserId)
    val db = repo.helper.writableDatabase
    db.delete("outbox", "table_name = ? and row_id = ?", arrayOf(table, rowId))
    db.execSQL(
        "insert or replace into ${SyncConvergence.LOCAL_VERSIONS}(user_id, table_name, row_id, server_version) values (?, ?, ?, ?)",
        arrayOf<Any>(capturedUserId, table, rowId, serverVersion),
    )
}
