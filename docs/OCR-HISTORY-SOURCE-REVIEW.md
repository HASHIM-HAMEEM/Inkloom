# INKLOOM v47 — OCR result-history / migration review

**Scope:** OCR history/migration only. Read-only source review; no repository, database, build, backend, Git, private-key, or user-data changes were made.

## Executive conclusion

The current app uses a hand-written `SQLiteOpenHelper` database, not Room. SQLite schema version is 18, with WAL and foreign keys enabled (`app/src/main/java/com/hashim/notepad/data/NotePadDb.kt:12-17,127`). OCR boxes are intentionally device-local: backend migration 0008 explicitly says “OCR word boxes remain intentionally device-local,” and `SyncEngine` rejects `ocr_words` (`backend/supabase/migrations/0008_audio_sync.sql:1-3`; `app/src/main/java/com/hashim/notepad/sync/SyncEngine.kt:231-236`). Only the derived `recognition` text row is in the existing encrypted/LWW sync model.

The smallest safe history design is therefore **local-first and additive**: keep `ocr_words` as a compatibility projection, add immutable OCR result/version rows plus immutable word snapshots, add a per-page active pointer, and add durable terminal attempt records. Do not add local columns to `ocr_words` and then expose them to the current sync path. OCR history has different identity, conflict, encryption, retention, cursor, and deletion semantics from both current OCR projection and ink history.

## Current facts and weaknesses

### Local schema and OCR write boundary

* `ocr_words` is currently `(page_id, word_index, text, left_pt, top_pt, right_pt, bottom_pt, confidence)` with primary key `(page_id, word_index)` and a page FK (`NotePadDb.kt:231-241`). `OcrWord` has no result/version ID, source digest, model revision, transform, or attempt ID (`Models.kt:102-111`).
* `NotePadRepository.replaceOcrWords()` runs one SQLite transaction: delete all page words; insert the sorted candidate; delete `recognition` source=`ocr`; insert one derived joined text row if nonblank (`NotePadRepository.kt:840-881`). This protects the current projection and derived text from a partial replacement, but it destroys the prior OCR result and does not write an outbox row.
* Readers, PDF selection, search, highlighter snapping, and PDF export all read `repo.ocrWords(pageId)` directly. PDF marks store page ID, text, character offsets, and quads, not an OCR result ID (`EditorScreen.kt:840-880`; `PdfReadScreen.kt:1804-1835,1870-1908`; `PdfBoxExporter.kt:267-289`).
* Page deletion cascades through page-owned rows. There is no existing annotation-to-OCR FK, which is useful: history must not be deleted or retargeted merely because the active result changes (`NotePadDb.kt:278-292`, OCR FK at 231-241).

### Worker and stamp behavior

`PdfOcrWorker` reads existing words and cache stamps, then either skips, renders/recognizes, preserves, or replaces (`PdfOcrWorker.kt:66-95,140-203`). Accepted replacement is committed to SQLite before the stamp is recorded. `OcrResultStamps` is an atomic JSON file under `cacheDir`, not database content, backup content, or sync content (`OcrResultStamps.kt:9-24,26-51`). A missing/corrupt/evicted stamp safely causes a rerun; it does not lose the current words, but it also provides no durable history.

Current gaps:

* `empty` records only a cache state and retains old words; an automatic no-word attempt is not durable in SQLite. A requested page with no words fails without a durable attempt row (`PdfOcrWorker.kt:149-168`).
* `failed` and `cancelled` are WorkManager output/cache states. A catch records only the currently active page in the cache; WorkManager output is not a result-history log (`PdfOcrWorker.kt:223-243,395-432`).
* `preserved` means a candidate was rejected by quality policy and old words remain; it is not the same as an empty result or failure (`PdfOcrWorker.kt:170-191`).
* `complete`/`partial` describe accepted nonempty output and a low-confidence warning; they are not proof of coverage. The audit itself says `complete` means accepted nonempty output, not complete character detection (`docs/OCR-AUDIT-FIXES-v47.md:35-39`).
* The stamp fingerprint includes source SHA, page index, language, pipeline/models, and exact word geometry/text, but cache loss means provenance is lost. There is no SQLite compare-and-swap/generation check between the worker read at line 87 and replacement at line 189. Two forced/concurrent workers can make the later transaction win without an auditable candidate/loser record.
* The replacement transaction and stamp write are not one atomic boundary. Crash before stamp write is safe but causes rerun; crash/restore of cache and DB independently can leave no durable explanation of what happened.

### Existing ink history is not a drop-in OCR design

Ink history is a separate immutable recovery journal for replaced/deleted binary stroke batches. It has local triggers, explicit restore transactions, stable keyset paging, server UUID replay, append-only server triggers, and a dedicated remote cursor (`InkHistory.kt:31-43,67-104,116-164`; `backend/supabase/migrations/0009_ink_history.sql:1-95`). OCR is materially different: it has many small words, source/transform provenance, accepted versus rejected candidates, page-local active selection, annotation offset safety, and potentially large retry volume. Reusing `ink_history` would conflate binary ink revisions with derived text hypotheses and would not represent empty/failed/cancelled attempts.

## Smallest additive local data model

Use three additive tables (names illustrative) and retain the current tables during migration:

1. **`ocr_result_versions`** — immutable accepted/legacy result metadata, one row per materialized result. Suggested fields: `id` (UUID/TEXT primary key), `page_id` FK, `source_asset_id`, `source_sha256`, `source_page_index`, `source_kind`, `language`, `pipeline_revision`, `model_revision`, `preprocess_revision`, `transform_revision`, `transform_json` or canonical transform digest, `word_count`, `text_digest`, `geometry_digest`, `coverage_ratio` nullable, `coverage_quality` nullable, `created_at`, `device_id`, and `origin`. Keep metadata immutable; a new acceptance creates a new ID. A candidate rejected without retaining its words needs only attempt metadata, not a version row.
2. **`ocr_result_words`** — immutable snapshot children keyed by `(result_id, word_index)`, carrying the current `OcrWord` text/geometry/confidence fields. This avoids encoding history into the current `(page_id, word_index)` key and permits rollback by pointer, not destructive rewriting. Index by `page_id, created_at` through the parent.
3. **`ocr_active_results`** — one row per page (`page_id` primary key, nullable `active_result_id`, active digest, selected-at, and optional selection source). It is the durable active-result pointer. The old `ocr_words` plus `recognition(source='ocr')` remain a compatibility projection until every reader is adapted.

Add a fourth small table, **`ocr_attempts`**, for durable terminal outcomes. It should contain `attempt_id` UUID/TEXT primary key, `page_id`, optional `result_id`, `run/work ID`, `device_id`, start/finish times, source identity/provenance snapshot, candidate text/geometry digest, candidate word count, nullable coverage metrics, outcome, and bounded error/message. Outcome is separate from coverage and must distinguish at least:

* `Accepted` — candidate became active (with coverage fields separately `complete`, `partial`, or `unknown`).
* `Rejected` — candidate was evaluated but did not replace the active result; coverage may be nonzero.
* `EmptyResult` — OCR completed with no valid words; active result is unchanged.
* `Failed` — recognition/persistence failed; active result is unchanged.
* `Cancelled` — stopped/cancelled; active result is unchanged.
* `Legacy` — migration-created explanation for pre-history `ocr_words`; provenance is unknown/conservative.

`coverage_ratio` should be nullable and never serve as the outcome. `Failed`/`Cancelled` have no asserted coverage; `EmptyResult` has zero recognized words but does not imply whole-page coverage; `Accepted` may still be low-confidence/partial. If retaining rejected word payloads is later required, add a retention-controlled candidate table; do not overload the active result table.

### Identity and provenance requirements

A page ID alone is insufficient. Every version/attempt should identify `page_id` plus source asset ID and SHA-256, PDF page index (or stable image identity), language, pipeline/model/preprocess revisions, and transform provenance. For image pages, use the image asset SHA and page/image placement identity. For PDF pages, use the PDF asset SHA plus page index. Store deskew/padding/coordinate-frame revision and transform parameters or a canonical transform digest. Unknown legacy fields must remain null/`unknown`, not be guessed from current settings.

Generate UUIDs once and persist them. Include `device_id` and an origin/created timestamp for diagnostics and future multi-device conflict resolution. Replaying the same UUID with identical immutable content is a no-op; replaying the same UUID with different content is a hash conflict/quarantine, never an overwrite. Two devices may legitimately create distinct result UUIDs for the same page/source; both histories survive.

## Atomic commit and compatibility semantics

For an accepted candidate, one SQLite transaction should insert the immutable version and words, insert the terminal attempt, update the active pointer, replace the legacy `ocr_words` projection, and replace the derived `recognition(source='ocr')` row. The transaction should use compare-and-swap semantics on the previously observed active-result ID/source identity: if another worker changed the active result, commit the candidate as `Rejected`/stale (or retain it as a nonactive version only if policy requires) and never silently overwrite the newer active result.

For `Rejected`, `EmptyResult`, `Failed`, and `Cancelled`, append the attempt and leave the active pointer, `ocr_words`, and derived recognition untouched. A crash before the transaction produces no visible terminal attempt; a crash after commit produces all related state. Cache stamps become a disposable acceleration cache derived from the durable active/version data, not the authority.

Readers should first resolve `ocr_active_results -> ocr_result_words`; if no pointer exists, fall back to current `ocr_words`. During dual-read, the adapter should expose the same `List<OcrWord>` contract to existing search/selection/export code. Do not rewrite PDF marks during activation, retry, or rollback.

## Conservative local migration/backfill

Increment the local schema monotonically with additive table/index creation; do not alter or drop `ocr_words`. For each page with existing words, create one deterministic `Legacy` result/version and copy the exact current words in a per-page transaction, then point `ocr_active_results` at it. A deterministic legacy key based on page ID plus exact word digest makes retry after interruption idempotent; otherwise the persisted UUID must be reused.

Backfill only what is provable. The old rows provide text, geometry, confidence, and page ID. They do not prove the pipeline/model, source SHA at recognition time, transform revision, coverage, or accepted-vs-legacy status. Mark those as unknown/null (current asset SHA may be recorded only as current context, not historical provenance). A page with no `ocr_words` gets no synthetic accepted result; do not manufacture an empty attempt. Migration must be restartable and must validate duplicate indexes, finite geometry, digest consistency, and FK references.

The Android backup rules already include the main DB, WAL/SHM, assets, and audio (`backup_rules.xml:7-25`; legacy rules `backup_rules_legacy.xml:3-11`), so durable history tables will be backed up as part of the DB. Cache stamps are under cache and are not included; that is acceptable once the DB is authoritative.

Bundle v2 currently exports/imports `ocr_words` but not history (`BundleCodec.kt:85-108,313-330`), and import rejects versions above 2 (`BundleCodec.kt:170-180`). Add history as an optional, checksummed section while retaining the current projection for old readers, with explicit unknown-section ignore rules; or introduce a new bundle version only with a compatibility reader. Corrupt history must fail before target DB mutation. Existing v1 import intentionally has an empty `ocr_words` table in its legacy shape (`BundleCodec.kt:493-497`), so it cannot restore OCR history without a format extension.

## Sync and server recommendation

The current sync protocol is encrypted-at-rest/content-outbound (`Crypto.encrypt`/`encryptText` before Supabase), row-oriented LWW, outbox-driven, and table-switched in `SyncEngine.encodeRow/applyRemote`. `TABLES` excludes `ocr_words`, `SyncSchemaFallback` has no OCR-history entry, and current `recognition` push deletes/replaces all same-page rows for a source (`SyncEngine.kt:528-599,632-751,869-872`; `SyncSchemaFallback.kt:3-18`). This cannot safely carry immutable OCR versions by adding columns locally.

Recommended rollout:

1. **Local phase:** add durable tables/backfill, dual-write accepted attempts/results, dual-read through an adapter, retain legacy projection, and keep server sync unchanged. Add bundle export/import coverage.
2. **Stabilization phase:** run migration, crash, corruption, concurrency, backup-restore, annotation, and retention tests with the feature flag off/on. The flag may disable history reads/rollback and fall back to the projection, but must not attempt SQLite downgrade.
3. **Optional server phase:** add a separate append-only OCR history schema/migration with RLS, encrypted word/result payloads, immutable UUID/hash checks, and a dedicated adapter. It needs its own outbox/cursor/batch/duplicate handling and capability detection. Use dual-read (local first, server for missing history) before making server history authoritative. Do not route it through ink-history or current recognition LWW/delete semantics.

An upgraded database is not safely downgrade-compatible with the old binary: `NotePadDb` has no custom downgrade path and its version is 18. A reversible feature flag therefore means reversible application behavior, not a dangerous SQLite schema downgrade. Preserve old projections and use backup/export before rollout.

## Annotation, retention, rollback, and deletion safety

PDF marks currently store captured text/quads/offsets without result identity. Treat them as historical snapshots: preserve them across active-result changes and rollback; never recompute or retarget them automatically. If future UI needs provenance, add a nullable mark-to-result reference only for new marks, with no cascade deletion of result history. Page/asset deletion may cascade all dependent OCR history only as an explicit document deletion policy; active/pinned results must never be pruned independently.

Use a documented retention policy: retain the active result, explicitly pinned/manual results, and a bounded recent set of accepted versions; retain attempt metadata separately for a longer diagnostic window. Pruning must be transactional, UUID/idempotent, and never delete the active pointer target. Rollback is a new accepted result/pointer selection with a new attempt, not mutation of the selected immutable version.

## Acceptance and corruption/concurrency tests

* Migrate v18 DBs containing legacy words, empty pages, and multiple pages; verify no word loss, exact legacy digest, unknown provenance, FK/index validity, restart/idempotency after injected interruption, and no SQLite downgrade attempt.
* For accepted/empty/failed/cancelled/rejected outcomes, verify exact active-pointer and legacy-projection invariants. Inject failure after each commit step; assert no pointer-without-words, words-without-pointer, or recognition mismatch.
* Run concurrent forced workers and stale CAS commits; only one candidate becomes active, all terminal attempts are distinguishable, and no accepted prior version disappears.
* Replay identical UUIDs twice; verify one row. Replay a UUID with a different payload/hash; verify rejection/quarantine and no overwrite. Test same page with changed PDF SHA, changed page index, replaced image SHA, and two devices.
* Reject NaN/infinite/invalid rectangles, duplicate word indexes, bad text/geometry digests, malformed transform JSON, dangling page/result/word FKs, and oversized attempt messages without changing active content.
* Verify marks retain text/quads/offsets through recognition replacement and rollback; search, selection, snapping, and export remain coherent through legacy fallback and active-result switching.
* Export/import current and history-bearing bundles, corrupt result metadata/word payload/checksums, restore into clean and existing DBs, and verify failed validation causes no DB/file partial state. Verify old bundle readers retain current projection and ignore explicitly optional history, or reject a versioned format clearly.
* Restore Android DB/WAL/SHM backups across app upgrade; verify cache-stamp loss does not alter active history. Test retention never removes active/pinned rows.
* For the future server adapter, verify encrypted payloads contain no plaintext OCR, RLS ownership, append-only mutation rejection, cursor tie ordering by `(captured_at,id)`, duplicate replay idempotency, immutable UUID hash conflicts, missing-schema fallback retaining outbox entries, and pull failure retaining the cursor.

## Source references

* `docs/OCR-AUDIT-FIXES-v47.md:35-39` — stamp/cache guarantees and explicit non-history limitation.
* `app/src/main/java/com/hashim/notepad/data/NotePadDb.kt:12-17,97-109,127-144,231-258` — raw SQLiteOpenHelper v18, OCR schema, migrations, and separate ink history.
* `app/src/main/java/com/hashim/notepad/data/NotePadRepository.kt:816-881` — OCR reads and destructive replacement transaction.
* `app/src/main/java/com/hashim/notepad/pdf/PdfOcrWorker.kt:66-203,223-243,395-432` — skip/accept/preserve/empty/failure/cancellation behavior.
* `app/src/main/java/com/hashim/notepad/pdf/OcrResultStamps.kt:9-63` — atomic cache-only provenance/fingerprint.
* `app/src/main/java/com/hashim/notepad/sync/SyncEngine.kt:231-236,528-599,632-751,869-872` — local-only OCR boxes, encrypted row sync, LWW push, and table list.
* `backend/supabase/migrations/0008_audio_sync.sql:1-3` — explicit OCR word-box local-only decision.
* `backend/supabase/migrations/0009_ink_history.sql:1-95` — separate append-only ink-history model.
* `app/src/main/java/com/hashim/notepad/export/BundleCodec.kt:85-108,143-220,313-330,493-497` — current bundle schema/limits and OCR projection-only export.
* `app/src/main/res/xml/backup_rules.xml:7-25` and `backup_rules_legacy.xml:3-11` — DB/WAL/SHM backup inclusion.
