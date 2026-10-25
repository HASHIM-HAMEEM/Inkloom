# Inkloom — Audit 2.0 of v49

Reviewed base: `2c007cf56655a533326ffecb9dd6930c31cd170c` on `main`. Review date: 26 October 2026 (Africa/Cairo; evidence logs use UTC). Implementation branch: `review/inkloom-v49-audit2`.

## 1. Verdict and scope

**v49 is substantially better than the earlier versions, but its existing green tests did not cover several remaining data-integrity bugs.** I fetched the new main, reviewed its changes against v48, reran its complete host suite, added independent failure probes, and repaired the defects below. This report covers 42 existing feature areas. The work preserves the app's feature scope and keeps OCR inference on the device.

The untouched v49 suite produced **739 cases: 731 passed, 8 skipped, no failures/errors**. Its preview lint gate failed with **4 errors and 214 warnings**. Fifteen independent probes then produced **10 failures and 5 passes**. These failures were assertion failures against real repository/sync/export code under Robolectric, rather than missing dependencies or compilation errors. After the first repairs, all 15 probes and 3 additional resource tests passed. Further boundary tests exercise migration compatibility, retry after a missing parent, version/clock ordering, retained ink history, atomic recognition publication and tied page positions.

The final full host run produced **763 cases: 755 passed, 8 inherited skips, zero failures and errors**. All **24 added cases** passed. The optimized preview build, Android instrumentation compilation and preview lint gate all passed. Lint reports **0 errors and 209 warnings** (down from 4 errors and 214 warnings).

This establishes the tested source and host behavior. It does not establish perfect OCR, smoothness on every tablet, production sync acceptance or a signed release. No physical stylus traces, representative three-language accuracy corpus or live Supabase deployment were available in this workspace. No OCR server was added, and no production migration was run.

## 2. What your new main already improved

The v49 code contains material repairs that I retained: server-version compare-and-set sync with owner-scoped conflicts; protected credential storage and account fences; complete paged search and truthful result counts; source-bound OCR rows and durable manual repair authority; duplicate/extract content preservation; password-aware staged PDF append; page-ID reader anchors; source-revision preview cache keys; bounded stroke/image decoding; eraser bounds rejection; native raster export fidelity; recording focus/finalization handling; adaptive editor controls; and redacted crash diagnostics.

I did not reapply older patches over these implementations. For example, the new sync conflict gate already retains pending equal-timestamp local edits, so the remaining timestamp repair targets **acknowledged content with a newer server version**. The new search already scans the full corpus; the remaining search repair targets page-position computation.

The repository's `docs/FULL-APP-REPAIRS-v49.md` reports 22 native/synthetic cases on Android 10 x86_64 and disposable PostgreSQL checks. Those are upstream recorded results, not device/database tests independently executed during this continuation. They should not be mistaken for native validation of the new changes in this branch.

## 3. Confirmed defects and implemented repairs

Priorities: P1 means a content-loss, recovery or convergence defect; P2 means a correctness, resource or build-quality defect with a narrower trigger. Reproduction tests are in `app/src/test/java/com/hashim/notepad/review/`.

### A49-01 — Typed text loses size and rotation during sync — P1

**Trigger:** create a text block at 29 pt and 37° and sync it, or pull a similarly formatted block. The local schema supports both fields, but the sync encoder/decoder omitted them. The incoming probe obtained 12 pt and 0°; the outgoing payload had neither field.

**Changed:** `SyncEngine.kt` sends and reads `font_size_pt` and `rotation_degrees`. Fields absent from a legacy incoming row do not overwrite an existing local value. Migration `0013_text_block_layout.sql` adds the missing backend size column and defensively ensures rotation exists.

**Additional safeguard:** migration 0012's RPC builds writes from known database columns. An old schema can accept a request while silently discarding an unknown font-size field. The client now checks the returned row before clearing the outbox. If formatting was not preserved, sync raises an actionable compatibility error, retains the local edit and records the successful server version for a safe retry after migration. Explicit “keep local” conflict resolution also retains the unresolved candidate on this error.

**Acceptance:** incoming/outgoing style probes pass; a scripted old-schema response must keep the queue and then succeed after the schema is enabled. Real two-device PostgREST acceptance remains required. This cannot recover font sizes already lost on every device.

### A49-02 — Equal client timestamps defeat newer server versions — P1

**Trigger:** an acknowledged local text row and a newer server row share the same `updated_at`. v49 correctly bypassed the older-clock guard for server-versioned rows but still returned early on timestamp equality. The new text was therefore ignored.

**Changed:** timestamp equality is a legacy-protocol guard only. Verified server ordering can now update equal-time rows. The existing unsent-local-edit conflict gate remains in place.

**Acceptance:** a newer version replaces acknowledged equal-time text; a different pending local edit remains queued. A separate ink test checks that newer server versions can recreate content even with an older client clock.

### A49-03 — Missing-parent rows are permanently acknowledged — P1

**Trigger:** a recording, split pair or audio child is pulled before a required parent exists locally. Returning `false` from application still caused the pull loop to record its server version. Later pulls then skipped the row even after the parent became available.

**Changed:** these missing-parent cases throw a retryable I/O failure inside the row transaction. Neither row application nor its acknowledgement commits. The next sync scans again and applies parents first.

**Acceptance:** the first attempt leaves no acknowledged version for the orphan; a later attempt with the parent applies the child. A permanently invalid/orphaned server row can still pause progress and needs diagnosis. This repair favors retryability over silently losing content; it does not add a new deferred-row feature.

### A49-04 — Ink tombstones are ignored or replayed — P1

**Trigger:** receive a deleted stroke batch. The old path decrypted/upserted its bytes and ignored `deleted_at`. In addition, an outgoing live batch omitted the explicit null needed to clear a server tombstone when a row is recreated.

**Changed:** a tombstone archives the displaced ink, removes the active batch, invalidates its ink search result and recognition claim, and records a legacy deletion watermark. A legacy older replay cannot resurrect it. A newer verified server version remains authoritative despite clock skew. Live outgoing batches send `deleted_at: null`.

**Acceptance:** deletion, old replay, later recreation, outbox payload, retained recovery bytes and recognition revocation have regression coverage. The test checks lifecycle behavior, not the visual fidelity of native stroke rendering.

### A49-05 — Editable bundles containing OCR words fail to import — P1

**Trigger:** export a notebook containing OCR word rows and import the bundle. Its natural-key existence query selected `id` from `ocr_words`, whose key is `(page_id, word_index)` and which has no `id` column. SQLite raised `no such column: id`.

**Changed:** `BundleCodec.kt` uses `select 1` for both composite-key tables. It preserves the existing upsert/transaction/import behavior.

**Acceptance:** a bundle containing OCR words restores successfully and retains the recognized text. The shared-tag restore probe also passes against v49, confirming that the prior shared-link repair remains intact.

### A49-06 — Bulk handwriting indexing can publish displaced ink — P1

**Trigger:** bulk recognition loads one revision, then history restore/edit/sync replaces the strokes while inference runs. The old callback saved the returned text without checking the source again.

**Changed:** `BulkIndexCoordinator` rechecks the bytes and counts a displaced page as skipped. The production `PagesScreen` path additionally calls `saveInkRecognitionIfUnchanged`, which compares source bytes and writes recognition/outbox in one SQLite transaction. This closes the gap between a preliminary check and persistence.

**Acceptance:** a deterministic history restore during inference cannot publish the displaced term. Repository tests separately reject stale bytes and accept current bytes. Automatic recognition's existing revision fencing is preserved. This prevents stale results; it does not improve the recognition model's character accuracy.

### A49-07 — Export can lose source bytes between snapshot and lease acquisition — P1

**Trigger:** export captures a path; another operation commits a replacement path; orphan cleanup deletes the old file before export acquires its source leases. Existing leases protected rendering only after this vulnerable handoff.

**Changed:** both exporters acquire a short capture lease before reading the database. They acquire exact path leases while the capture lease is still held, then release the broad lease before rendering. Cleanup can remove unrelated abandoned files during the long render. Finalizers release leases on exceptions/cancellation.

**Acceptance:** the regression forces replacement and actual orphan cleanup at the handoff boundary. The captured bytes survive. Native rendering is deliberately stopped after validating ownership in this test; it is not represented as a PDF fidelity test.

### A49-08 — Page-number calculation makes search quadratic — P2

**Trigger:** search a long notebook, including a query with no matches. The query counts predecessor pages separately for each page and repeats this computation in recognition/mark queries.

**Changed:** build page positions once using ordered page IDs and use the map while scanning recognition and marks. v49's full-corpus pagination, source binding, cancellation and result-count behavior remain intact. Page loading and search use `sort_key, id` to give tied sort keys a consistent order.

**Measured:** median of three timed calls after a warmup, using the same real repository method under Robolectric with synthetic blank pages:

| Pages | Untouched v49 | First repaired pass |
|---|---:|---:|
| 100 | 1.691 ms | 1.762 ms |
| 1,000 | 25.020 ms | 4.654 ms |
| 3,000 | 198.208 ms | 4.343 ms |

The 3,000-page probe improved by about 46× on this host. Small timings are noisy; the 100-page result did not improve. This benchmark isolates page-number overhead and does not predict a phone's latency with thousands of long recognition texts. Real-corpus normalization/scanning still consumes time; no index engine was added.

### A49-09 — A small PDF range retains unrelated heavy page content — P2

**Trigger:** export one page from a large notebook. The old snapshot loaded every page's ink arrays, images, text and OCR before applying the range.

**Changed:** `pdfExportSnapshot` accepts and validates the selected range. It retains lightweight page metadata for the existing export planner while loading page content only for selected pages. Both exporters pass their options through. Marks are filtered to selected pages after their existing notebook query.

**Acceptance:** a one-page snapshot includes its ink while excluding an unrelated 512 KiB stroke payload and OCR words. Full-document export still requires proportional memory, and the mark query is still notebook-wide. This is a targeted reduction, not a fixed maximum-memory guarantee.

### A49-10 — PDF annotation decompression has no expansion bound — P2

**Trigger:** a small compressed object stream expands far beyond its input size or makes no progress. The file-size limit alone does not cap expanded allocations.

**Changed:** `PdfAnnotations.kt` limits each expanded stream to 16 MiB and successful aggregate expansion to 32 MiB, rejects incomplete/non-progressing streams, and always releases the native inflater. The existing 64 MiB input limit remains.

**Acceptance:** an oversized expanded object is rejected; normal annotation bytes are unchanged. Oversized/exotic annotation comments may be absent from the best-effort search index; PDF rendering is a separate path. Parsing/regex CPU and total process memory still need stress testing on hostile and real large documents.

### A49-11 — Avoidable OCR and drawing allocations — P2

**Changed:** `PdfOcrEngine` reuses its pixel array for luminance and threshold output instead of allocating a second full-page integer array. This saves approximately four bytes per processed pixel (about 33 MiB at 8.7 million pixels), while keeping the same preprocessing policy.

`InkSurfaceView` reuses the background transform matrix, selection rectangle, paper tint filter and lasso dash effects where state permits. The changes preserve input and rendering semantics and retain v49's eraser/image protections.

**Evidence limit:** compilation and related host tests check compatibility. No measured frame-time, thermal, battery or stylus-latency improvement is claimed. Profile the affected paths on real hardware before assigning performance targets.

### A49-12 — Four lint errors block the quality gate — P2

The baseline errors were `MissingPermission` in microphone construction, `UnsafeOptInUsageError` for Media3, `SuspiciousIndentation` in sync, and `LocalContextGetResourceValueCall` in reader accessibility text.

**Changed:** explicitly handle `SecurityException` and invalid/unsupported audio configuration; opt into the used Media3 API; align the sync guard indentation; obtain the reader page description through Compose's configuration-aware `stringResource` before assigning semantics. These fix the underlying call sites rather than disabling lint checks.

Final lint: **0 errors, 209 warnings**. The remaining warnings and compiler deprecations are retained in the evidence; this is not a warning-free build.

## 4. OCR: what remains necessary for accurate offline English, Arabic and Urdu

### Current behavior and a remaining requirement gap

Printed PDF OCR uses bundled Tesseract models for `eng`, `ara` and `urd`. The model manifest includes pinned sizes/hashes; the Urdu asset is attributed to `tessdata_best`. The existing language models and inference remain on device. v49 already improves manual repair authority, source identity, duplicate/extract provenance and retry selection. This branch reduces preprocessing allocation and fixes stale bulk publication.

**Handwriting is a separate pipeline.** `InkRecognizer.ensureModel` still uses ML Kit's remote model manager and downloads a missing language model once. Recognition can run locally after preparation, but a fresh installation in airplane mode cannot be promised to recognize all three handwriting languages. This remains open against your strict offline requirement. The Google document-scanner first-use component also needs an airplane-mode readiness test. No recognition content was sent to an OCR service by this work.

A model swap without held-out examples would not establish an improvement. In particular, Arabic printed text, Urdu Nastaliq, mixed Latin/RTL lines, book photos and vector handwriting are different problems. A high overall score can hide a poor Urdu result. “Perfect OCR” is not an evidence-based target; set per-language error and failure limits using representative pages.

### Rechecked open-source options

Official repository documents were fetched during this audit; snapshots are in the evidence archive. Their metrics are publisher claims on their datasets, not measured Inkloom results.

| Option | Relevance | Decision for this app |
|---|---|---|
| [Tesseract best models](https://github.com/tesseract-ocr/tessdata_best) | Existing deployable Android pipeline; alternative quality/speed model tradeoffs | Keep as the measured baseline; compare actual model provenance, CER/WER and latency per language. |
| [PaddleOCR PP-OCRv5 multilingual](https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/algorithm/PP-OCRv5/PP-OCRv5_multi_languages.md) | Official `arabic_PP-OCRv5_mobile_rec` lists Arabic, Urdu and English among supported languages | Strong candidate for a controlled printed-OCR benchmark. It is a recognizer; detection, reading order, boxes and Android runtime integration also need validation. |
| [PaddleOCR Lite deployment](https://github.com/PaddlePaddle/PaddleOCR/blob/main/deploy/lite/readme.md) | Demonstrates Android ARM deployment | The retrieved guide targets older Chinese/English models. It does not prove that the current multilingual v5 model is a drop-in Android build. Verify operators, conversion, size and native compatibility. |
| [Surya](https://github.com/datalab-to/surya) | Multilingual document/layout OCR | Retrieved documentation describes a VLM server using vLLM or llama.cpp, plus separate model licensing terms. No Android/offline fit or Urdu advantage was demonstrated here. |
| [ByteDance Dolphin](https://github.com/bytedance/Dolphin) | Document parsing/layout research | Useful reference for document structure. This audit did not establish a mobile runtime, three-language accuracy advantage or acceptable memory budget. |
| [GOT-OCR2.0](https://github.com/Ucas-HaoranWei/GOT-OCR2.0) | General OCR research with CUDA/PyTorch examples | Not selected for integration without measured offline Android feasibility and model/license verification. |

Surya's fetched README distinguishes Apache-2.0 code from modified OpenRAIL-M model terms with commercial conditions. Check the exact code, weights and redistribution terms of any chosen release. Do not infer permissive model redistribution from a repository's code license.

### Step-by-step accuracy acceptance

1. Build a consented, held-out corpus split into English print, Arabic print, Urdu Nastaliq and handwriting. Include clean scans, low light, blur, skew, columns, mixed scripts, numerals, diacritics and damaged embedded text. Keep tuning and acceptance sets separate.
2. Record exact model hashes and preprocessing settings. Measure original-text and normalized CER/WER separately, reading order, word-box overlap, selected/copied text, blank/crash rate, latency and peak memory. Count failed pages; do not omit them from accuracy summaries.
3. Run the existing engine first. Classify whether each failure comes from image quality, segmentation, language choice, recognition, bidi order, geometry or stale persistence. Change the responsible stage, then rerun all three languages.
4. Benchmark the Paddle mobile candidate only behind the existing OCR contract. It must preserve the current source/rotation/word-box semantics, work without a network on the chosen Android runtime, and beat the baseline on held-out pages within measured memory/latency limits.
5. Resolve handwriting's fresh-install model distribution separately. Verify permissible bundling or use an independently validated offline runtime/model; do not silently turn first-use failure into success or add a server fallback.
6. Test install and recognition in airplane mode, process death during model activation/OCR publication, cancellation, low disk, source replacement, and manual repair followed by duplicate/extract/export/restore.

## 5. Existing-feature audit matrix

“Retained” means the new upstream implementation was reviewed and preserved. “Reviewed” is not a claim of device acceptance. The rightmost column specifies the next practical acceptance step or remaining improvement; none requires adding a new product feature.

| # | Existing feature | Current status | Next acceptance / improvement |
|---|---|---|---|
| 1 | Library grid and list | Reviewed | Profile 500+ notebooks, preserve scroll/selection and long multilingual titles. |
| 2 | Subjects/folders | v49 identity-preserving parent updates retained | Device/live sync: move/delete folders while a destination changes; verify descendant notes survive. |
| 3 | Tags | Shared-tag restore regression passes | Test same-name collisions, rename conflicts and Arabic/Urdu tag ordering. |
| 4 | Library drag and drop | Reviewed | Test edge scrolling, cancel, resize and TalkBack alternatives on a device. |
| 5 | Sorting and Continue reading | v49 page-ID reader anchors retained | Reorder/delete pages, recreate the activity and change split size; confirm the same page remains visible. |
| 6 | Notebook create/rename/delete | v49 parent update and account fencing retained | Two-device edits/deletions, interrupted save and account switching require live acceptance. |
| 7 | Notebook paper and language | Reviewed | Compare all six templates and paper colors in editor, covers and export; invalidate recognition on language changes. |
| 8 | PDF import and password entry | v49 leased import and password-aware append retained | Run encrypted input, disk-full, cancellation and process death through main import and append. |
| 9 | Image import / images to notebook | v49 leased image installation retained | Verify EXIF, transparency, sampled decode quality, cancellation and image lifetime. |
| 10 | Document scanner | Reviewed | Verify Google scanner first-use readiness and fallback in airplane mode; no new scanner introduced. |
| 11 | Generic files and Android shares | Reviewed | Verify VIEW/SEND/MULTIPLE deduplication and process recreation with the same validation/error paths. |
| 12 | Page overview and thumbnails | v49 source-revision preview keys retained | Test memory/disk/in-flight invalidation on device; measure dense notebook scrolling and corrupt sources. |
| 13 | Add/reorder/delete/bookmark/rotate pages | v49 page anchoring and parent safety retained | Exercise repeated reorder, sort-key ties, deleted current page and rotation. Search now shares deterministic tie order. |
| 14 | Duplicate page | v49 complete text/OCR copy handling retained | Compare ink, text styling, marks, images, OCR boxes and manual authority after copy and failed publication. |
| 15 | Extract page range | v49 source-bound extraction and indexing retained | Compare full selected payload and OCR source identity; repeat failure/rollback paths on device. |
| 16 | Append PDF | v49 shared staged/password-aware append retained | Test encrypted PDFs, cancellation, cleanup races and UI responsiveness with large files. |
| 17 | Pen and brush styles | Draw-path allocations reduced | Measure pressure/tilt fidelity, reopen and export appearance across actual stylus devices. |
| 18 | Highlighter and tape | Existing behavior preserved | Test overlapping transparency, dark paper, tape reveal, undo and exported output. |
| 19 | Stroke and pixel erasers | v49 eraser bounds rejection retained | Measure dense-page erasing; verify swept intersections, cancellation, transformed strokes and audio links. |
| 20 | Lasso, copy/paste, resize/recolor | Existing transformations preserved | Exercise pointer cancel, rotated pages, off-page bounds and page switches during manipulation. |
| 21 | Undo and redo | Reviewed | Test mixed asynchronous annotation/ink/image/text undo and exceptional history memory bounds. |
| 22 | Ruler, hold-shapes, zoom writing, laser | Existing tools preserved | Check contact-time tool switching, rotation, palm input and cancellation on real hardware. |
| 23 | Stylus/finger/palm routing and buttons | Draw allocations reduced; input semantics retained | Run Samsung/Xiaomi/other stylus event, hover, button, eraser and palm traces; no latency claim from host tests. |
| 24 | Typed notes and handwriting conversion | Copy and sync style contracts fixed | Verify grapheme editing, composing regions, RTL/Latin baselines, rotated text and cancel behavior. |
| 25 | Image objects | v49 bounded decode and image generation fencing retained | Device-test decoded memory, source replacement, selection/undo and recycle timing under pressure. |
| 26 | Autosave and status | v49 save-before-share and recognition scheduling retained | Interrupt saves/navigation/sharing for all edited modalities; check status truthfulness and disk-full recovery. |
| 27 | Ink version recovery | v49 history revocation retained; bulk CAS added | New regression verifies stale bulk results cannot publish after history restore; test actual native strokes and journal growth. |
| 28 | PDF reading / fit / zoom / dark rendering | v49 page-ID anchoring and source-aware caches retained | Measure sharp zoom, repeated rotation, memory-pressure trimming and split-document rendering. |
| 29 | PDF contents, bookmarks, sidebar search | v49 per-page source ownership retained | Exercise outlines and search-return links across appended PDFs, missing assets and RTL titles. |
| 30 | PDF selection, copy, handles, magnifier | v49 manual OCR authority and input routing retained | Device-test bidirectional/multicolumn selection, handle crossing, magnifier and keyboard/TalkBack. |
| 31 | PDF highlights/underline/strike/notes | Annotation stream expansion bounded | Verify extraction budgets on representative PDFs and mark/export coordinates after OCR/source changes. |
| 32 | PDF OCR: English/Arabic/Urdu | v49 manual/source/retry repairs retained; preprocessing allocation removed | Printed models are bundled. Measure each language separately, including Nastaliq, photos, columns and mixed-script pages. |
| 33 | Handwriting indexing and conversion | Bulk freshness fixed; first-install offline handwriting remains open | ML Kit still downloads models once. Resolve distribution/runtime policy and benchmark an offline candidate before replacing it. |
| 34 | Global search | v49 complete search retained; quadratic page numbering removed | Host timing improved; verify normalized match sets, cancellation and physical-device p95 for large real corpora. |
| 35 | Split view | Recording ownership repair retained | Exercise partner deletion, independent positions, narrow windows, shared save and audio ownership. |
| 36 | Audio record/pause/resume/quality | v49 focus/finalization retained; permission exceptions handled | Test permission revocation, calls, screen lock, long lectures, rollover, foreground service restrictions and process death. |
| 37 | Audio playback/seek/speed and ink links | v49 playback/ink timeline retained; Media3 opt-in fixed | Verify real playback errors, seek/speed/ink timing and finalization latency across codecs/devices. |
| 38 | Audio interruption recovery / cleanup | v49 interruption recovery and ownership retained | Test process death during capture/finalization/upload, real reference/lease races and local/cloud cleanup. |
| 39 | Sync, account and encryption | v49 versioned CAS/Keystore retained; formatting, version ties, retry and tombstones fixed | Apply migrations 0012 then 0013; verify authenticated two-device convergence, RLS and account/key transitions. |
| 40 | PDF and editable bundle export/restore | OCR bundle crash and export capture/range defects fixed; v49 native fidelity retained | Run native rendering/options/round-trip acceptance on this final code; upstream native results alone do not validate new edits. |
| 41 | Appearance / RTL / accessibility / navigation | v49 adaptive targets and motion policy retained; resource lookup corrected | Verify 200% fonts, real TalkBack order, RTL/IME, navigation and resizable windows; canvas accessibility still needs manual acceptance. |
| 42 | Startup, crash recovery, backup and release | v49 redacted diagnostics and credential migration retained | Final host/build/lint gates in report; signing, real update/backup recovery and native 16 KiB execution remain release gates. |


## 6. Remaining priorities, in execution order

1. **Deploy and verify sync schema in a controlled environment.** Apply existing 0012 before new 0013. Check an old-schema client response, a styled-text round trip, ink deletion/recreation, equal client clocks, parent arrival after a failed pull, unsent-local conflicts and explicit conflict choices. Use two accounts to verify ownership/RLS and two devices to verify convergence. The new 0013 migration was written but was not applied to production or independently exercised against PostgreSQL here.
2. **Close the strict offline handwriting gap.** This is a known source-level limitation, not a hypothetical warning. Fresh-install offline acceptance must pass for every required language before claiming the whole recognition experience is offline-ready.
3. **Measure the drawing interaction path.** Automatic recognition `submit` still synchronously calls `recordRecognitionRevision`, which writes SQLite from the drawing callback. A competing database writer can delay interaction. Preserve immediate invalidation and ordered persistence if moving work to a serialized worker; unordered coroutine launches can reintroduce stale publication. A device trace is needed before changing this coordination design. Also measure erasing, lasso, image selection, zoom writing, pressure/tilt and button/palm routing during autosave and sync.
4. **Run final native rendering and memory acceptance.** Check templates, brush opacity, tape, text rotations, Arabic/Urdu font shaping, source-page rotations, PDF marks and export options on the actual final code. The export fix reduces selected-range content, but full snapshots and annotation parsing still scale with document size. Exercise cancellation, low-memory trim, repeated open/close and 4 KiB/16 KiB native environments.
5. **Exercise audio as a long-lived service.** Run long lectures with segment rollover, calls/audio focus, lock screen, permission revocation, pause/resume, seek/speed, process death and upload/cleanup races. Verify that missing/corrupt segments are reported accurately and that ink timestamps remain aligned. Host permission and queue checks cannot simulate microphone hardware.
6. **Complete accessible, multilingual interaction acceptance.** Test TalkBack focus/announcements, 200% fonts, physical stylus and keyboard, Arabic/Urdu composing regions, mixed bidi selection, small windows and split view. v49's adaptive controls are an improvement; static lint cannot certify the whole canvas experience.
7. **Finish release acceptance.** Check original signing certificate continuity, upgrade without data loss, backup/restore with WAL and protected secrets, native library/page-size compatibility and dependency reachability. The optimized preview is signed with an Android Debug certificate and uses the `.fullpreview` application suffix. It is a QA artifact, not a production-signed update. Triage remaining lint warnings by user impact rather than suppressing the gate.

## 7. Reproduction, evidence and rollout

Environment: prepared JDK 21, Android SDK 37 and Gradle 9.8.1 in `/workspace/inkloom-env`; Robolectric host tests use Android API 35. `adb devices -l` listed no attached devices. The built ARM64 preview passed ZIP integrity, 16 KiB ZIP alignment and signature verification; its signer is Android Debug. All three packaged OCR model sizes matched the manifest. These checks do not establish native execution on a 16 KiB device.

```bash
source /workspace/inkloom-env/activate.sh
gradle --console=plain --continue \
  :app:testNativeQaUnitTest \
  :app:assemblePreview \
  :app:compileNativeQaAndroidTestKotlin \
  :app:lintPreview
```

Run the added cases alone with `:app:testNativeQaUnitTest --tests 'com.hashim.notepad.review.*'`. Their fake sync server uses synthetic credentials and deterministic responses; it does not test the production network or production RLS.

The delivery archive contains the full report, the 42-feature CSV, exact before/after XML and logs, lint reports, official OCR documentation snapshots, a machine-readable validation summary and a reviewable patch against the pinned base. Earlier v47/v48 reports are historical and are not the current closure ledger.

Rollout sequence: review the patch; run the backend migration/compatibility checks; execute the native/device scenarios above; verify release signing and upgrade; then distribute through the normal release process. Local database schema version is unchanged by these fixes. The backend migration is additive. Reverting client code does not require deleting the new columns, and existing/defaulted rows remain readable.

Implementation is preserved on `review/inkloom-v49-audit2`; the pinned base is unchanged. No production deployment or release was performed.
