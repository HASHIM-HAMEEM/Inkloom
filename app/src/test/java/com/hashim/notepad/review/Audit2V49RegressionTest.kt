package com.hashim.notepad.review

import android.content.Context
import android.content.ContentValues
import androidx.test.core.app.ApplicationProvider
import com.hashim.notepad.data.*
import com.hashim.notepad.export.*
import com.hashim.notepad.pdf.ImportOwnership
import com.hashim.notepad.recognition.*
import com.hashim.notepad.sync.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], application=android.app.Application::class)
class Audit2V49RegressionTest {
    private lateinit var ctx: Context
    private lateinit var repo: NotePadRepository
    private lateinit var auth: AuthManager
    private val key=ByteArray(32){3}
    private val user="00000000-0000-0000-0000-000000000001"
    @Before fun setup() {
        ctx=ApplicationProvider.getApplicationContext()
        repo=NotePadRepository(ctx,"audit49-${UUID.randomUUID()}.db")
        ctx.getSharedPreferences("notepad.auth",0).edit().clear().commit()
        val prefs=ctx.getSharedPreferences("audit49-secrets",0)
        prefs.edit().clear().commit()
        val secrets=JceProtectedSecretStore(prefs,ByteArray(32){7})
        secrets.write(ProtectedSecretNames.AUTH_SESSION,JSONObject().put("user_id",user).put("email","fixture@example.test")
            .put("access_token","synthetic-token").put("refresh_token","synthetic-refresh")
            .put("expires_at",System.currentTimeMillis()+3600000).toString().toByteArray())
        auth=AuthManager(ctx,secrets)
        assertNotNull(auth.session.value)
    }
    @After fun close(){repo.helper.close()}
    private fun engine(server:VersionedSyncTestServer=VersionedSyncTestServer(user)) =
        SyncEngine(ctx,repo,auth,{key},server).also { it.pendingConflicts(user) }
    private suspend fun page()=repo.addPage(repo.createNotebook("Notebook",null),PageKind.BLANK)
    private fun textRow(id:String,page:String,time:Long)=JSONObject().put("id",id).put("page_id",page)
        .put("x_pt",1).put("y_pt",2).put("w_pt",100).put("font_size_pt",29).put("rotation_degrees",37)
        .put("content_enc",SyncEngine.hex(Crypto.encryptText(key,"remote text"))).put("updated_at",SyncEngine.iso(time))
    private fun strokeRow(page:String,time:Long)=JSONObject().put("id","remote-stroke").put("page_id",page).put("layer",0)
        .put("revision",2).put("stroke_count",1).put("data_enc",SyncEngine.hex(Crypto.encrypt(key,byteArrayOf(1,2))))
        .put("updated_at",SyncEngine.iso(time))

    @Test fun incomingTextPreservesSizeAndRotation()=runBlocking {
        val p=page();engine().applyRemote("text_blocks",textRow("remote",p,System.currentTimeMillis()+60000),key,"dummy")
        val b=repo.textBlocks(p).first().single()
        assertEquals(listOf(29f,37f),listOf(b.fontSizePt,b.rotationDegrees))
    }
    @Test fun outgoingTextPreservesSizeAndRotation()=runBlocking {
        val p=page();val id=repo.addTextBlock(p,1f,2f,100f,"styled",29f,null,37f)
        val server=VersionedSyncTestServer(user);engine(server).sync()
        val row=server.row("text_blocks",id)!!
        assertEquals(listOf(29.0,37.0),listOf(row.optDouble("font_size_pt"),row.optDouble("rotation_degrees")))
    }
    @Test fun differingEqualTimePendingTextRemainsQueued()=runBlocking {
        val p=page();val id=repo.addTextBlock(p,1f,2f,100f,"pending")
        val t=repo.textBlocks(p).first().single().updatedAt
        engine().applyRemote("text_blocks",textRow(id,p,t),key,"dummy")
        assertTrue(repo.helper.readableDatabase.rawQuery("select 1 from outbox where table_name='text_blocks' and row_id=?",arrayOf(id)).use{it.moveToFirst()})
    }
    @Test fun newerServerVersionWinsWhenClientTimestampsAreEqual()=runBlocking {
        val p=page();val id=repo.addTextBlock(p,1f,2f,100f,"old text")
        val t=repo.textBlocks(p).first().single().updatedAt
        val e=engine();acknowledgeAlreadySyncedFixture(e,repo,user,"text_blocks",id,1)
        e.applyRemote("text_blocks",textRow(id,p,t).put("sync_version",2),key,"dummy")
        assertEquals("remote text",repo.textBlocks(p).first().single().content)
    }
    @Test fun missingParentDoesNotAcknowledgeItsServerVersion() {
        val server=VersionedSyncTestServer(user)
        server.seed("recordings",JSONObject().put("id","orphan").put("notebook_id","missing")
            .put("updated_at","2099-01-01T00:00:00Z"),7)
        val e=engine(server);runCatching{e.sync()}
        assertTrue(server.mutableGetPaths.any{it.startsWith("/rest/v1/recordings?")})
        assertFalse("Unapplied child must be retried",repo.helper.readableDatabase.rawQuery(
            "select 1 from ${SyncConvergence.LOCAL_VERSIONS} where user_id=? and table_name='recordings' and row_id='orphan'",arrayOf(user)).use{it.moveToFirst()})
    }
    @Test fun remoteTombstoneRemovesAcknowledgedInk()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(1,2),1);val e=engine()
        acknowledgeAlreadySyncedFixture(e,repo,user,"stroke_batches",p,1)
        val row=strokeRow(p,System.currentTimeMillis()+60000).put("deleted_at","2099-01-01T00:00:00Z").put("sync_version",2)
        e.applyRemote("stroke_batches",row,key,"dummy")
        assertNull(repo.loadStrokes(p))
    }
    @Test fun legacyReplayCannotResurrectDeletedInk()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(1,2),1);val e=engine()
        acknowledgeAlreadySyncedFixture(e,repo,user,"stroke_batches",p,1)
        val time=System.currentTimeMillis()+60000
        e.applyRemote("stroke_batches",strokeRow(p,time).put("deleted_at",SyncEngine.iso(time)),key,"dummy")
        e.applyRemote("stroke_batches",strokeRow(p,time-1000),key,"dummy")
        assertNull(repo.loadStrokes(p))
        e.applyRemote("stroke_batches",strokeRow(p,time+1000),key,"dummy")
        assertArrayEquals(byteArrayOf(1,2),repo.loadStrokes(p))
    }
    @Test fun outgoingInkClearsAnEarlierServerTombstone()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(1,2),1)
        val id=repo.helper.readableDatabase.rawQuery("select id from stroke_batches where page_id=?",arrayOf(p)).use{it.moveToFirst();it.getString(0)}
        val server=VersionedSyncTestServer(user);engine(server).sync()
        val row=server.row("stroke_batches",id)!!
        assertTrue(row.has("deleted_at")&&row.isNull("deleted_at"))
    }
    @Test fun unchangedRecordingDoesNotRepostButRenameDoes()=runBlocking {
        val n=repo.createNotebook("Audio",null);repo.createAudioRecording("r",n,"Lecture");repo.finishAudioRecording("r")
        val server=VersionedSyncTestServer(user);val e=engine(server)
        fun writes()=server.requests.count{it.first=="POST"&&it.second==SyncConvergence.RPC&&JSONObject(it.third!!).optString("p_table")=="recordings"}
        e.sync();assertEquals(1,writes());e.sync();assertEquals(1,writes())
        repo.renameAudioRecording("r","Renamed");e.sync();assertEquals(2,writes())
    }
    @Test fun bundleContainingOcrWordsRestores()=runBlocking {
        val n=repo.createNotebook("Scanned notebook",null);val p=repo.addPage(n,PageKind.BLANK)
        repo.replaceOcrWords(p,listOf(OcrWord(p,0,"recognized",1f,2f,80f,20f,95f)),"en")
        val output=ByteArrayOutputStream();BundleCodec(ctx,repo).export(n,output)
        val target=NotePadRepository(ctx,"restore49-${UUID.randomUUID()}.db")
        try {
            val result=runCatching{BundleCodec(ctx,target).import(output.toByteArray().inputStream())}
            assertTrue("Valid OCR bundle: ${result.exceptionOrNull()}",result.isSuccess)
            assertEquals("recognized",target.ocrWords(p).single().text)
        } finally {target.helper.close()}
    }
    @Test fun bulkRecognitionCannotPublishDisplacedInk()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(1),1);repo.saveStrokes(p,byteArrayOf(2),1)
        val history=InkHistoryStore(repo);val old=history.revisions(p).first{it.data.contentEquals(byteArrayOf(1))}
        BulkIndexCoordinator(repo::loadStrokes,{true},{_,bytes,language->
            assertArrayEquals(byteArrayOf(2),bytes);history.restore(p,old.id)
            listOf(InkRecognitionCandidate("displacedbulktermxyz",0.1f,language))
        },{id,candidate->repo.saveRecognition(id,"ink",candidate.language,candidate.text)}).index(listOf(repo.page(p)!!),"en",emptyList())
        assertFalse(repo.search("displacedbulktermxyz").any{it.pageId==p})
    }
    @Test fun exportCaptureOwnsBytesBeforeReadingTheSnapshot()=runBlocking {
        val id=UUID.randomUUID().toString();val directory=File(ctx.filesDir,"assets").apply{mkdirs()}
        val old=File(directory,"$id.old.pdf").apply{writeText("old bytes")}
        val fresh=File(directory,"$id.new.pdf").apply{writeText("new bytes")}
        repo.helper.writableDatabase.insertOrThrow("assets",null,ContentValues().apply{
            put("id",id);put("kind","pdf");put("local_path",old.absolutePath);put("byte_size",old.length());put("sha256","synthetic");put("created_at",1L)
        })
        val n=repo.createNotebook("Snapshot",null);repo.addPage(n,PageKind.PDF,assetId=id,pdfPageIndex=0)
        class BeforeRender:RuntimeException()
        val protector=object:ExportSourceProtector {
            override fun protectSnapshotCapture(): AutoCloseable = RegistryExportSourceProtector(ctx).protectSnapshotCapture()
            override suspend fun <T> withProtectedSources(paths:Set<String>,block:suspend()->T):T {
                assertTrue(paths.contains(old.absolutePath))
                repo.helper.writableDatabase.execSQL("update assets set local_path=? where id=?",arrayOf(fresh.absolutePath,id))
                ImportOwnership.cleanOrphans(ctx){setOf(fresh.absolutePath)}
                return RegistryExportSourceProtector(ctx).withProtectedSources(paths){
                    assertTrue("Captured bytes must survive lease acquisition",old.exists());throw BeforeRender()
                }
            }
        }
        try {
            val result=runCatching{PdfBoxExporter(ctx,repo,protector).exportNotebook(n,"Snapshot")}
            assertTrue("Protection before native render: ${result.exceptionOrNull()}",result.exceptionOrNull() is BeforeRender)
        } finally {old.delete();fresh.delete()}
    }
    @Test fun historyRestoreInvalidatesSearch()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(1),1);repo.saveStrokes(p,byteArrayOf(2),1)
        repo.saveRecognition(p,"ink","en","staletermuniquexyz")
        val history=InkHistoryStore(repo);history.restore(p,history.revisions(p).first{it.data.contentEquals(byteArrayOf(1))}.id)
        assertFalse(repo.search("staletermuniquexyz").any{it.pageId==p})
    }
    @Test fun restoringOneNotebookPreservesSharedTagLinks()=runBlocking {
        val a=repo.createNotebook("A",null);val b=repo.createNotebook("B",null);val tag=repo.createTag("shared")
        repo.setNotebookTags(a,setOf(tag));repo.setNotebookTags(b,setOf(tag))
        val output=ByteArrayOutputStream();val codec=BundleCodec(ctx,repo);codec.export(a,output);codec.import(output.toByteArray().inputStream())
        assertEquals(listOf(tag),repo.tagsForNotebook(b).first().map{it.id})
    }
    @Test fun schemaDroppingTextLayoutRetainsQueueAndCanRetryAfterMigration()=runBlocking {
        val p=page();val id=repo.addTextBlock(p,1f,2f,100f,"styled",29f,null,37f)
        val server=VersionedSyncTestServer(user)
        var oldSchema=true
        val transport=SyncJsonTransport { method,path,token,body,headers ->
            val request=body?.let(::JSONObject)
            val sent=if(oldSchema && path==SyncConvergence.RPC && request?.optString("p_table")=="text_blocks") {
                request.getJSONObject("p_payload").remove("font_size_pt")
                request.toString()
            } else body
            server.json(method,path,token,sent,headers)
        }
        val e=SyncEngine(ctx,repo,auth,{key},transport)
        val failure=runCatching{e.sync()}.exceptionOrNull()
        assertTrue("Schema loss must be explicit: $failure",failure is SyncCompatibilityException)
        assertTrue(failure!!.message!!.contains("0013"))
        assertTrue(repo.helper.readableDatabase.rawQuery("select 1 from outbox where table_name='text_blocks' and row_id=?",arrayOf(id)).use{it.moveToFirst()})
        assertEquals(29f,repo.textBlocks(p).first().single().fontSizePt)
        oldSchema=false;e.sync()
        assertEquals(29.0,server.row("text_blocks",id)!!.getDouble("font_size_pt"),0.0)
        assertFalse(repo.helper.readableDatabase.rawQuery("select 1 from outbox where table_name='text_blocks' and row_id=?",arrayOf(id)).use{it.moveToFirst()})
        assertTrue(e.pendingConflicts(user).isEmpty())
    }
    @Test fun dependencyRetryAppliesChildAfterParentArrives()=runBlocking {
        val server=VersionedSyncTestServer(user)
        server.seed("recordings",JSONObject().put("id","child").put("notebook_id","parent")
            .put("updated_at","2026-01-01T00:00:00Z"),7)
        val e=engine(server);assertTrue(runCatching{e.sync()}.isFailure)
        server.seed("notebooks",JSONObject().put("id","parent").put("created_at","2026-01-01T00:00:00Z")
            .put("updated_at","2026-01-01T00:00:00Z"),8)
        e.sync()
        assertTrue(repo.helper.readableDatabase.rawQuery("select 1 from recordings where id='child' and notebook_id='parent'",null).use{it.moveToFirst()})
    }
    @Test fun newerVersionCanRecreateInkDespiteOlderClientClock()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(1,2),1);val e=engine()
        acknowledgeAlreadySyncedFixture(e,repo,user,"stroke_batches",p,1)
        val time=System.currentTimeMillis()+60000
        e.applyRemote("stroke_batches",strokeRow(p,time).put("deleted_at",SyncEngine.iso(time)).put("sync_version",2),key,"dummy")
        assertNull(repo.loadStrokes(p))
        e.applyRemote("stroke_batches",strokeRow(p,time-1000).put("sync_version",3),key,"dummy")
        assertArrayEquals(byteArrayOf(1,2),repo.loadStrokes(p))
    }
    @Test fun deletedInkRetainsRecoveryAndRevokesItsSearchClaim()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(8,9),1)
        repo.saveRecognition(p,"ink","en","deletedinkuniqueterm")
        repo.recordRecognitionRevision(p,77)
        val e=engine();acknowledgeAlreadySyncedFixture(e,repo,user,"stroke_batches",p,1)
        e.applyRemote("stroke_batches",strokeRow(p,System.currentTimeMillis()).put("deleted_at","2026-01-01T00:00:00Z").put("sync_version",2),key,"dummy")
        assertTrue(InkHistoryStore(repo).revisions(p).any{it.data.contentEquals(byteArrayOf(8,9))})
        assertTrue(repo.search("deletedinkuniqueterm").isEmpty())
        assertFalse(repo.helper.readableDatabase.rawQuery("select 1 from recognition_revisions where page_id=?",arrayOf(p)).use{it.moveToFirst()})
    }
    @Test fun atomicBulkPublicationRejectsChangedBytesAndAcceptsCurrentBytes()=runBlocking {
        val p=page();repo.saveStrokes(p,byteArrayOf(1),1)
        assertFalse(repo.saveInkRecognitionIfUnchanged(p,byteArrayOf(2),"en","wronguniqueterm"))
        assertTrue(repo.search("wronguniqueterm").isEmpty())
        assertTrue(repo.saveInkRecognitionIfUnchanged(p,byteArrayOf(1),"en","rightuniqueterm"))
        assertEquals(p,repo.search("rightuniqueterm").single().pageId)
    }
    @Test fun searchPagePositionsStayDistinctWhenSortKeysTie()=runBlocking {
        val n=repo.createNotebook("Ordering",null)
        val ids=(1..3).map{repo.addPage(n,PageKind.BLANK)}.sorted()
        repo.helper.writableDatabase.execSQL("update pages set sort_key=1 where notebook_id=?",arrayOf(n))
        for(id in ids)repo.saveRecognition(id,"ink","en","positionuniqueterm")
        val hits=repo.search("positionuniqueterm").associate{it.pageId to it.pageIndex}
        assertEquals(ids.withIndex().associate{it.value to it.index+1},hits)
    }
    @Test fun searchScaleMeasurement()=runBlocking {
        val n=repo.createNotebook("Scale",null);val db=repo.helper.writableDatabase
        var inserted=0
        for(count in listOf(100,1000,3000)) {
            db.beginTransaction()
            try {while(inserted<count){val i=inserted++;db.execSQL("insert into pages(id,notebook_id,sort_key,kind,width_pt,height_pt,created_at,updated_at) values(?,?,?,'blank',595,842,1,1)",arrayOf<Any>("p$i",n,i))};db.setTransactionSuccessful()}
            finally{db.endTransaction()}
            repo.search("no-match-xyz")
            val times=(1..3).map{val start=System.nanoTime();assertTrue(repo.search("no-match-xyz").isEmpty());(System.nanoTime()-start)/1e6}
            println("AUDIT49_SEARCH pages=$count ms=$times")
        }
    }
}
