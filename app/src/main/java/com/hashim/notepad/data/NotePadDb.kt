package com.hashim.notepad.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local source of truth. Mirrors backend/supabase/migrations/0001_core.sql with the same ids so a
 * sync layer can replicate rows one-to-one. Content columns are stored in plaintext locally and
 * encrypted only when leaving the device.
 */
class NotePadDb(context: Context, name: String = "notepad.db") : SQLiteOpenHelper(context, name, null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        SCHEMA.split(Regex(";\\s*\\n(?=\\s*create)")).map { it.trim().removeSuffix(";") }.filter { it.isNotEmpty() }.forEach { db.execSQL(it) }
        db.execSQL(OUTBOX); db.execSQL(SYNC_META); db.execSQL(RECOGNITION_REVISIONS); db.execSQL(STROKE_DELETE_TOMBSTONES)
        installInkHistory(db)
        installReadIndexes(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) repairSyncedRows(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // FTS4 external-content triggers made every DELETE on recognition fail; search uses LIKE, so drop them.
            for (sql in listOf(
                "drop trigger if exists recognition_ai", "drop trigger if exists recognition_ad",
                "drop trigger if exists recognition_au", "drop table if exists recognition_fts"
            )) db.execSQL(sql)
        }
        if (oldVersion < 3) {
            db.execSQL(OUTBOX); db.execSQL(SYNC_META)
            // Everything that already exists must be pushed once sync is configured.
            for (t in listOf("notebooks", "pages", "text_blocks", "assets")) db.execSQL("insert or ignore into outbox(table_name, row_id) select '$t', id from $t")
            db.execSQL("insert or ignore into outbox(table_name, row_id) select 'stroke_batches', page_id from stroke_batches")
            db.execSQL("insert or ignore into outbox(table_name, row_id) select distinct 'recognition', page_id from recognition")
        }
        if (oldVersion < 4) {
            db.execSQL(PAGE_IMAGES)
            db.execSQL("create index if not exists page_images_page_idx on page_images(page_id)")
        }
        if (oldVersion < 5) {
            db.execSQL("alter table notebooks add column folder_id text")
            db.execSQL(FOLDERS)
            db.execSQL(TAGS)
            db.execSQL(NOTEBOOK_TAGS)
            db.execSQL("create index if not exists folders_active_name_idx on folders(name collate nocase) where deleted_at is null")
            db.execSQL("create unique index if not exists tags_active_name_idx on tags(name collate nocase) where deleted_at is null")
            db.execSQL("create unique index if not exists notebook_tags_pair_idx on notebook_tags(notebook_id, tag_id)")
            db.execSQL("create index if not exists notebook_tags_tag_idx on notebook_tags(tag_id)")
            db.execSQL("insert or ignore into outbox(table_name, row_id) select 'page_images', id from page_images")
        }
        if (oldVersion < 6) {
            db.execSQL("alter table pages add column bookmarked integer not null default 0")
            db.execSQL("alter table text_blocks add column font_size_pt real not null default 12")
        }
        if (oldVersion < 7) {
            db.execSQL("alter table text_blocks add column color_argb integer")
        }
        if (oldVersion < 8) {
            db.execSQL("alter table notebooks add column document_kind text not null default 'notes'")
            db.execSQL("alter table notebooks add column last_page_index integer not null default 0")
            db.execSQL("alter table notebooks add column last_opened_at integer")
            db.execSQL("alter table notebooks add column file_asset_id text")
            db.execSQL("alter table notebooks add column file_mime_type text")
            db.execSQL("alter table notebooks add column original_filename text")
            db.execSQL("update notebooks set document_kind = 'pdf' where exists (select 1 from pages where pages.notebook_id = notebooks.id and pages.kind = 'pdf' and pages.deleted_at is null)")
        }
        if (oldVersion < 9) {
            db.execSQL("alter table pages add column rotation integer not null default 0")
        }
        if (oldVersion < 10) {
            db.execSQL(PDF_MARKS)
            db.execSQL("create index if not exists pdf_marks_notebook_idx on pdf_marks(notebook_id, page_id, updated_at)")
        }
        if (oldVersion < 11) {
            db.execSQL("alter table text_blocks add column rotation_degrees real not null default 0")
        }
        if (oldVersion < 12) {
            db.execSQL(SPLIT_PAIRS)
            db.execSQL("create index if not exists split_pairs_right_idx on split_pairs(right_notebook_id)")
        }
        if (oldVersion < 13) {
            db.execSQL(RECORDINGS)
            db.execSQL("create index if not exists recordings_notebook_idx on recordings(notebook_id, started_at)")
            db.execSQL(INK_TIMESTAMPS)
            db.execSQL("create index if not exists ink_timestamps_page_idx on ink_timestamps(recording_id, page_id, t_ms)")
            db.execSQL(AUDIO_MARKERS)
        }
        if (oldVersion < 14) {
            db.execSQL(OCR_WORDS_LEGACY)
            db.execSQL("create index if not exists ocr_words_page_idx on ocr_words(page_id, word_index)")
        }
        if (oldVersion < 16) installInkHistory(db)
        if (oldVersion < 17) {
            db.execSQL("alter table assets add column audio_removed_at integer")
            db.execSQL("alter table assets add column audio_generation integer not null default 0")
        }
        if (oldVersion < 18 && tableHasColumn(db, "split_pairs", "deleted").not()) {
            // Upgrades from before v12 create SPLIT_PAIRS with the current tombstone column.
            db.execSQL("alter table split_pairs add column deleted integer not null default 0")
        }
        if (oldVersion < 19) db.execSQL(RECOGNITION_REVISIONS)
        if (oldVersion < 21) installReadIndexes(db)
        if (oldVersion < 22) db.execSQL(STROKE_DELETE_TOMBSTONES)
        if (oldVersion < 20) {
            // Existing OCR rows have no trustworthy source provenance. Keep them for repair/export
            // history, but leave the new identity nullable so consumers can exclude them explicitly.
            if (tableHasColumn(db, "ocr_words", "source_sha").not()) db.execSQL("alter table ocr_words add column source_sha text")
            if (tableHasColumn(db, "ocr_words", "pdf_page_index").not()) db.execSQL("alter table ocr_words add column pdf_page_index integer")
            if (tableExists(db, "recognition")) {
                if (tableHasColumn(db, "recognition", "source_sha").not()) db.execSQL("alter table recognition add column source_sha text")
                if (tableHasColumn(db, "recognition", "pdf_page_index").not()) db.execSQL("alter table recognition add column pdf_page_index integer")
            }
            db.execSQL("create index if not exists ocr_words_source_idx on ocr_words(page_id, source_sha, pdf_page_index, word_index)")
        }
    }

    companion object {
        private fun installReadIndexes(db: SQLiteDatabase) {
            db.execSQL("create index if not exists pages_active_order_idx on pages(notebook_id, sort_key, id) where deleted_at is null")
            db.execSQL("create index if not exists pages_active_pdf_idx on pages(notebook_id) where deleted_at is null and kind = 'pdf'")
        }

        /**
         * Builds up to 0.18.2 stored PDF marks pulled from sync without their id. Loading such a row crashed
         * the app on every launch. The server copies are intact, so drop the broken local rows and rewind
         * the pdf_marks pull cursor; the next sync downloads them again with their ids. Idempotent and cheap
         * (the primary-key index answers `id is null`), so it runs on every open.
         */
        fun repairSyncedRows(db: SQLiteDatabase): Int {
            val removed = db.delete("pdf_marks", "id is null", null)
            if (removed > 0) {
                db.delete("sync_meta", "key = ?", arrayOf("pull.pdf_marks"))
                android.util.Log.w("NotePadDb", "Removed $removed PDF marks without ids; they will be re-downloaded")
            }
            return removed
        }

        private fun tableExists(db: SQLiteDatabase, table: String): Boolean =
            db.rawQuery("select 1 from sqlite_master where type = 'table' and name = ?", arrayOf(table)).use { it.moveToFirst() }

        private fun tableHasColumn(db: SQLiteDatabase, table: String, column: String): Boolean =
            tableExists(db, table) && db.rawQuery("pragma table_info($table)", null).use { cursor ->
                while (cursor.moveToNext()) if (cursor.getString(1) == column) return@use true
                false
            }

        const val VERSION = 22

        /** Rows changed locally and not yet pushed. row_id is the page id for stroke_batches and recognition. */
        const val OUTBOX = "create table if not exists outbox (table_name text not null, row_id text not null, primary key (table_name, row_id))"
        const val SYNC_META = "create table if not exists sync_meta (key text primary key, value text not null)"
        const val RECOGNITION_REVISIONS = "create table if not exists recognition_revisions (page_id text primary key references pages(id) on delete cascade, revision integer not null)"
        /** Identity-bearing stroke deletes retained until the versioned RPC acknowledges each row. */
        const val STROKE_DELETE_TOMBSTONES = """create table if not exists stroke_delete_tombstones (
              id text primary key,
              page_id text not null,
              layer integer not null,
              revision integer not null,
              stroke_count integer not null,
              data blob not null,
              deleted_at integer not null,
              updated_at integer not null,
              quarantined integer not null default 0
            )"""
        /** Local recovery journal. Data is device-local plaintext like stroke_batches; remote copies are encrypted. */
        const val INK_HISTORY = """create table if not exists ink_history (
              id text primary key,
              page_id text not null references pages(id) on delete cascade,
              layer integer not null,
              revision integer not null,
              stroke_count integer not null,
              data blob not null,
              updated_at integer not null,
              captured_at integer not null,
              source text not null,
              restored_at integer
            )"""
        private const val FOLDERS = """create table if not exists folders (
              id text primary key,
              name text not null,
              color text,
              sort_order integer not null default 0,
              deleted_at integer,
              created_at integer not null,
              updated_at integer not null
            )"""
        private const val TAGS = """create table if not exists tags (
              id text primary key,
              name text not null,
              color text,
              deleted_at integer,
              created_at integer not null,
              updated_at integer not null
            )"""
        private const val NOTEBOOK_TAGS = """create table if not exists notebook_tags (
              id text primary key,
              notebook_id text not null references notebooks(id) on delete cascade,
              tag_id text not null references tags(id) on delete cascade,
              deleted_at integer,
              updated_at integer not null,
              unique (notebook_id, tag_id)
            )"""
        private const val PAGE_IMAGES = """create table if not exists page_images (
              id text primary key,
              page_id text not null references pages(id) on delete cascade,
              asset_id text not null references assets(id),
              x_pt real not null,
              y_pt real not null,
              w_pt real not null,
              h_pt real not null,
              updated_at integer not null,
              deleted_at integer
            )"""
        private const val PDF_MARKS = """create table if not exists pdf_marks (
              id text primary key,
              notebook_id text not null references notebooks(id) on delete cascade,
              page_id text not null references pages(id) on delete cascade,
              kind text not null,
              color_argb integer not null,
              quads text not null,
              char_start integer,
              char_end integer,
              text text not null,
              note text,
              created_at integer not null,
              updated_at integer not null,
              deleted integer not null default 0
            )"""
        private const val SPLIT_PAIRS = """create table if not exists split_pairs (
              id text primary key,
              left_notebook_id text not null references notebooks(id) on delete cascade,
              right_notebook_id text not null references notebooks(id) on delete cascade,
              divider_ratio real not null default 0.5,
              swapped integer not null default 0,
              updated_at integer not null,
              deleted integer not null default 0,
              check(left_notebook_id <> right_notebook_id)
            )"""
        private const val RECORDINGS = """create table if not exists recordings (
              id text primary key,
              notebook_id text not null references notebooks(id) on delete cascade,
              title text not null,
              started_at integer not null,
              duration_ms integer not null default 0,
              segments text not null default '[]',
              deleted integer not null default 0,
              active integer not null default 1,
              updated_at integer not null
            )"""
        private const val INK_TIMESTAMPS = """create table if not exists ink_timestamps (
              recording_id text not null references recordings(id) on delete cascade,
              page_id text not null references pages(id) on delete cascade,
              item_kind text not null,
              item_key text not null,
              t_ms integer not null,
              primary key(recording_id, page_id, item_kind, item_key)
            )"""
        private const val AUDIO_MARKERS = """create table if not exists audio_markers (
              id text primary key,
              recording_id text not null references recordings(id) on delete cascade,
              t_ms integer not null,
              kind text not null
            )"""
        private const val OCR_WORDS_LEGACY = """create table if not exists ocr_words (
              page_id text not null references pages(id) on delete cascade,
              word_index integer not null,
              text text not null,
              left_pt real not null,
              top_pt real not null,
              right_pt real not null,
              bottom_pt real not null,
              confidence real not null,
              primary key (page_id, word_index)
            )"""

        private const val OCR_WORDS = """create table if not exists ocr_words (
              page_id text not null references pages(id) on delete cascade,
              word_index integer not null,
              text text not null,
              left_pt real not null,
              top_pt real not null,
              right_pt real not null,
              bottom_pt real not null,
              confidence real not null,
              source_sha text,
              pdf_page_index integer,
              primary key (page_id, word_index)
            )"""

        private fun installInkHistory(db: SQLiteDatabase) {
            db.execSQL(INK_HISTORY)
            db.execSQL("create index if not exists ink_history_page_cursor_idx on ink_history(page_id, layer, captured_at desc, id desc)")
            db.execSQL("create index if not exists ink_history_page_capture_idx on ink_history(page_id, captured_at desc, id desc)")
            db.execSQL("drop trigger if exists stroke_batches_history_before_update")
            db.execSQL("drop trigger if exists stroke_batches_history_before_delete")
            db.execSQL("create trigger if not exists stroke_batches_history_before_update before update on stroke_batches " +
                "when old.data is not new.data or old.stroke_count is not new.stroke_count begin " +
                "insert into ink_history(id,page_id,layer,revision,stroke_count,data,updated_at,captured_at,source) " +
                "select lower(hex(randomblob(16))),old.page_id,old.layer,old.revision,old.stroke_count,old.data,old.updated_at,cast(strftime('%s','now') as integer)*1000,'local-replacement' " +
                "where not exists (select 1 from ink_history where page_id = old.page_id and layer = old.layer and stroke_count = old.stroke_count and data = old.data); end")
            db.execSQL("create trigger if not exists stroke_batches_history_before_delete before delete on stroke_batches when exists (select 1 from pages where id = old.page_id) begin " +
                "insert into ink_history(id,page_id,layer,revision,stroke_count,data,updated_at,captured_at,source) " +
                "select lower(hex(randomblob(16))),old.page_id,old.layer,old.revision,old.stroke_count,old.data,old.updated_at,cast(strftime('%s','now') as integer)*1000,'local-delete' " +
                "where not exists (select 1 from ink_history where page_id = old.page_id and layer = old.layer and stroke_count = old.stroke_count and data = old.data); end")
        }

        private val SCHEMA = """
            create table notebooks (
              id text primary key,
              title text not null,
              folder_id text,
              document_kind text not null default 'notes',
              last_page_index integer not null default 0,
              last_opened_at integer,
              file_asset_id text,
              file_mime_type text,
              original_filename text,
              cover_color text,
              language text not null default 'ar',
              sort_order integer not null default 0,
              deleted_at integer,
              created_at integer not null,
              updated_at integer not null
            );
            create table pages (
              id text primary key,
              notebook_id text not null references notebooks(id) on delete cascade,
              sort_key real not null,
              kind text not null,
              asset_id text,
              pdf_page_index integer,
              width_pt real not null default 595,
              height_pt real not null default 842,
              bookmarked integer not null default 0,
              rotation integer not null default 0,
              deleted_at integer,
              created_at integer not null,
              updated_at integer not null
            );
            create index pages_notebook_idx on pages(notebook_id, sort_key);
            $FOLDERS;
            create index folders_active_name_idx on folders(name collate nocase) where deleted_at is null;
            $TAGS;
            create unique index tags_active_name_idx on tags(name collate nocase) where deleted_at is null;
            $NOTEBOOK_TAGS;
            create unique index notebook_tags_pair_idx on notebook_tags(notebook_id, tag_id);
            create index notebook_tags_tag_idx on notebook_tags(tag_id);
            create table stroke_batches (
              id text primary key,
              page_id text not null references pages(id) on delete cascade,
              layer integer not null default 0,
              revision integer not null default 1,
              stroke_count integer not null default 0,
              data blob not null,
              updated_at integer not null,
              unique (page_id, layer)
            );
            create table text_blocks (
              id text primary key,
              page_id text not null references pages(id) on delete cascade,
              x_pt real not null, y_pt real not null, w_pt real not null,
              direction text not null default 'auto',
              content text not null,
              font_size_pt real not null default 12,
              color_argb integer,
              rotation_degrees real not null default 0,
              deleted_at integer,
              updated_at integer not null
            );
            create index text_blocks_page_idx on text_blocks(page_id);
            create table assets (
              id text primary key,
              kind text not null,
              local_path text not null,
              storage_key text,
              audio_removed_at integer,
              audio_generation integer not null default 0,
              byte_size integer not null,
              sha256 text not null,
              page_count integer,
              name text,
              created_at integer not null
            );
            $PAGE_IMAGES;
            create index page_images_page_idx on page_images(page_id);
            $PDF_MARKS;
            create index pdf_marks_notebook_idx on pdf_marks(notebook_id, page_id, updated_at);
            $SPLIT_PAIRS;
            create index split_pairs_right_idx on split_pairs(right_notebook_id);
            $RECORDINGS;
            create index recordings_notebook_idx on recordings(notebook_id, started_at);
            $INK_TIMESTAMPS;
            create index ink_timestamps_page_idx on ink_timestamps(recording_id, page_id, t_ms);
            $AUDIO_MARKERS;
            $OCR_WORDS;
            create index ocr_words_page_idx on ocr_words(page_id, word_index);
            create index ocr_words_source_idx on ocr_words(page_id, source_sha, pdf_page_index, word_index);
            create table recognition (
              id text primary key,
              page_id text not null references pages(id) on delete cascade,
              source text not null,
              language text,
              text text not null,
              updated_at integer not null,
              source_sha text,
              pdf_page_index integer
            );
        """.trimIndent()
    }
}
