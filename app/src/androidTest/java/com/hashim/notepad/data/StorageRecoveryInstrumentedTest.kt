package com.hashim.notepad.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageRecoveryInstrumentedTest {
    @Test fun historicalSchemaUpgradePassesIntegrityAndForeignKeyChecks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "storage-historical-v7.db"
        context.deleteDatabase(name)
        createVersionSevenFixture(context, name)

        val db = NotePadDb(context, name).writableDatabase
        assertEquals(NotePadDb.VERSION, db.version)
        assertEquals("ok", db.rawQuery("pragma integrity_check", null).use { it.moveToFirst(); it.getString(0) })
        assertTrue(db.rawQuery("pragma foreign_key_check", null).use { !it.moveToFirst() })
        assertEquals(1, db.rawQuery("select count(*) from notebooks where id = 'legacy'", null).use { it.moveToFirst(); it.getInt(0) })
        assertEquals(1, db.rawQuery("select count(*) from pages where id = 'legacy-page' and notebook_id = 'legacy'", null).use { it.moveToFirst(); it.getInt(0) })
        assertEquals(1, db.rawQuery("select count(*) from stroke_batches where page_id = 'legacy-page' and layer = 0", null).use { it.moveToFirst(); it.getInt(0) })
        assertEquals("Legacy", db.rawQuery("select title from notebooks where id = 'legacy'", null).use { it.moveToFirst(); it.getString(0) })
        assertEquals("legacy", db.rawQuery("select content from text_blocks where id = 'legacy-block' and page_id = 'legacy-page'", null).use { it.moveToFirst(); it.getString(0) })
        assertArrayEquals(
            byteArrayOf(7, 3, 1),
            db.rawQuery("select data from stroke_batches where id = 'legacy-strokes'", null).use { it.moveToFirst(); it.getBlob(0) },
        )
        db.close()
        context.deleteDatabase(name)
    }

    @Test fun walCheckpointRestoreRetainsRowsAndPassesIntegrityChecks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sourceName = "storage-wal-source.db"
        val restoredName = "storage-wal-restored.db"
        context.deleteDatabase(sourceName)
        context.deleteDatabase(restoredName)
        val source = NotePadDb(context, sourceName)
        val sourceDb = source.writableDatabase
        sourceDb.enableWriteAheadLogging()
        sourceDb.execSQL(
            "insert into notebooks(id,title,created_at,updated_at) values(?,?,?,?)",
            arrayOf<Any?>("wal-note", "WAL note", 1L, 1L),
        )
        sourceDb.execSQL(
            "insert into pages(id,notebook_id,sort_key,kind,created_at,updated_at) values(?,?,?,?,?,?)",
            arrayOf<Any?>("wal-page", "wal-note", 0.0, "blank", 1L, 1L),
        )
        sourceDb.rawQuery("pragma wal_checkpoint(full)", null).use { it.moveToFirst() }
        source.close()

        val sourceFile = context.getDatabasePath(sourceName)
        val restoredFile = context.getDatabasePath(restoredName)
        sourceFile.copyTo(restoredFile, overwrite = true)
        val restored = NotePadDb(context, restoredName)
        val restoredDb = restored.writableDatabase
        assertEquals("WAL note", restoredDb.rawQuery("select title from notebooks where id = 'wal-note'", null).use { it.moveToFirst(); it.getString(0) })
        assertEquals("ok", restoredDb.rawQuery("pragma integrity_check", null).use { it.moveToFirst(); it.getString(0) })
        assertTrue(restoredDb.rawQuery("pragma foreign_key_check", null).use { !it.moveToFirst() })
        restored.close()
        context.deleteDatabase(sourceName)
        context.deleteDatabase(restoredName)
    }

    /** Exact local schema at version 7: v8+ columns/tables are intentionally absent. */
    private fun createVersionSevenFixture(context: Context, name: String) {
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("pragma foreign_keys = on")
            db.execSQL("create table folders (id text primary key, name text not null, color text, sort_order integer not null default 0, deleted_at integer, created_at integer not null, updated_at integer not null)")
            db.execSQL("create table tags (id text primary key, name text not null, color text, deleted_at integer, created_at integer not null, updated_at integer not null)")
            db.execSQL("create table notebooks (id text primary key, title text not null, folder_id text, cover_color text, language text not null default 'ar', sort_order integer not null default 0, deleted_at integer, created_at integer not null, updated_at integer not null)")
            db.execSQL("create table pages (id text primary key, notebook_id text not null references notebooks(id) on delete cascade, sort_key real not null, kind text not null, asset_id text, pdf_page_index integer, width_pt real not null default 595, height_pt real not null default 842, bookmarked integer not null default 0, deleted_at integer, created_at integer not null, updated_at integer not null)")
            db.execSQL("create index pages_notebook_idx on pages(notebook_id, sort_key)")
            db.execSQL("create table assets (id text primary key, kind text not null, local_path text not null, storage_key text, byte_size integer not null, sha256 text not null, page_count integer, name text, created_at integer not null)")
            db.execSQL("create table stroke_batches (id text primary key, page_id text not null references pages(id) on delete cascade, layer integer not null default 0, revision integer not null default 1, stroke_count integer not null default 0, data blob not null, updated_at integer not null, unique(page_id, layer))")
            db.execSQL("create table text_blocks (id text primary key, page_id text not null references pages(id) on delete cascade, x_pt real not null, y_pt real not null, w_pt real not null, direction text not null default 'auto', content text not null, font_size_pt real not null default 12, color_argb integer, deleted_at integer, updated_at integer not null)")
            db.execSQL("create index text_blocks_page_idx on text_blocks(page_id)")
            db.execSQL("create table recognition (id text primary key, page_id text not null references pages(id) on delete cascade, source text not null, language text, text text not null, updated_at integer not null)")
            db.execSQL("create table page_images (id text primary key, page_id text not null references pages(id) on delete cascade, asset_id text not null references assets(id), x_pt real not null, y_pt real not null, w_pt real not null, h_pt real not null, updated_at integer not null, deleted_at integer)")
            db.execSQL("create index page_images_page_idx on page_images(page_id)")
            db.execSQL("create table notebook_tags (id text primary key, notebook_id text not null references notebooks(id) on delete cascade, tag_id text not null references tags(id) on delete cascade, deleted_at integer, updated_at integer not null, unique(notebook_id, tag_id))")
            db.execSQL("create index folders_active_name_idx on folders(name collate nocase) where deleted_at is null")
            db.execSQL("create unique index tags_active_name_idx on tags(name collate nocase) where deleted_at is null")
            db.execSQL("create unique index notebook_tags_pair_idx on notebook_tags(notebook_id, tag_id)")
            db.execSQL("create index notebook_tags_tag_idx on notebook_tags(tag_id)")
            db.execSQL("create table outbox (table_name text not null, row_id text not null, primary key(table_name, row_id))")
            db.execSQL("create table sync_meta (key text primary key, value text not null)")

            db.execSQL("insert into folders(id,name,created_at,updated_at) values('legacy-folder','Legacy folder',1,1)")
            db.execSQL("insert into tags(id,name,created_at,updated_at) values('legacy-tag','Legacy tag',1,1)")
            db.execSQL("insert into notebooks(id,title,folder_id,language,sort_order,created_at,updated_at) values('legacy','Legacy','legacy-folder','en',0,1,1)")
            db.execSQL("insert into notebook_tags(id,notebook_id,tag_id,updated_at) values('legacy-tag-link','legacy','legacy-tag',1)")
            db.execSQL("insert into pages(id,notebook_id,sort_key,kind,created_at,updated_at) values('legacy-page','legacy',0,'blank',1,1)")
            db.execSQL("insert into stroke_batches(id,page_id,layer,revision,stroke_count,data,updated_at) values('legacy-strokes','legacy-page',0,4,1,?,1)", arrayOf<Any?>(byteArrayOf(7, 3, 1)))
            db.execSQL("insert into text_blocks(id,page_id,x_pt,y_pt,w_pt,content,updated_at) values('legacy-block','legacy-page',10,20,80,'legacy',1)")
            db.execSQL("insert into recognition(id,page_id,source,language,text,updated_at) values('legacy-recognition','legacy-page','ink','en','legacy text',1)")
            db.version = 7
        }
    }
}
