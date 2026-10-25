# Inkloom v49 — full-app review repair verification

## Status
**Source/host repair gates passed. Production release remains conditional on signing and deployment/device acceptance.**

The full host suite executed **739 cases: 731 passed, 8 inherited skips, zero failures and errors**. The final targeted recovery set executed 89 cases with zero failures. All exact XML, failed predecessors and build logs are retained in the evidence bundle. No new arbitrary skips or disabled foreign keys were added.

## Audit closure ledger

| ID | Review requirement | Current evidence |
|---|---|---|
| Q01 | Synced parent updates delete dependent local content | Source repaired/retained; full host gate green; native/live qualifications below |
| Q02 | Startup orphan cleanup can delete files owned by an active import | Source repaired/retained; full host gate green; native/live qualifications below |
| Q03 | Autosave cancels delayed automatic handwriting indexing | Source repaired/retained; full host gate green; native/live qualifications below |
| Q04 | PDF fallback export drops page range and content options | Source repaired/retained; full host gate green; native/live qualifications below |
| Q05 | Editor sharing can export before pending edits commit | Source repaired/retained; full host gate green; native/live qualifications below |
| Q06 | A second notebook can start recording while a capture is already active | Source repaired/retained; full host gate green; native/live qualifications below |
| Q07 | Version 2 bundle restore leaves core content out of the sync outbox | Source repaired/retained; full host gate green; native/live qualifications below |
| Q08 | PDF search filter excludes OCR and locally created PDF annotations | Source repaired/retained; full host gate green; native/live qualifications below |
| Q09 | Search silently ignores recognition beyond its first 2,000 rows | Source repaired/retained; full host gate green; native/live qualifications below |
| Q10 | Manual OCR cannot reliably repair a broken embedded text layer | Source repaired/retained; full host gate green; native/live qualifications below |
| Q11 | A changed PDF source can retain an old source's OCR result | Source repaired/retained; full host gate green; native/live qualifications below |
| Q12 | Stronger same-count OCR retry is rejected | Source repaired/retained; full host gate green; native/live qualifications below |
| Q13 | Duplicating a page loses typed text size and color | Source repaired/retained; full host gate green; native/live qualifications below |
| Q14 | Extracted typed content exists but is missing from search | Source repaired/retained; full host gate green; native/live qualifications below |
| Q15 | Appending the same audio segment twice doubles its duration | Source repaired/retained; full host gate green; native/live qualifications below |
| Q16 | Crash-report privacy wording exceeds what the formatter guarantees | Source repaired/retained; full host gate green; native/live qualifications below |
| Q17 | Append PDF copies and hashes the file on the UI dispatcher | Source repaired/retained; full host gate green; native/live qualifications below |
| Q18 | Reader initialization scroll repeats when page metadata changes | Source repaired/retained; full host gate green; native/live qualifications below |
| Q19 | PDF export differs from the editor's templates and brush appearance | Source repaired/retained; full host gate green; native/live qualifications below |
| Q20 | Bulk handwriting indexing reports success even if all models fail | Source repaired/retained; full host gate green; native/live qualifications below |
| Q21 | PDF bitmap caches do not identify the source revision | Source repaired/retained; full host gate green; native/live qualifications below |

## Meaningful fixes and recovery loops

The cumulative v48 safety repairs are retained. This continuation repairs full-corpus/source-labeled search, damaged-embedded-layer manual OCR authority, equal-count quality retry, multi-PDF source ownership/search, complete duplicate/extract payload/index closure, password-aware append and VIEW/share requests, page-ID reader anchoring, native-fidelity raster export and source-revision preview caches. Review-wide safeguards include bounded corrupt-ink/image decode, atomic decrypt promotion, coherent bundle snapshots, audio focus/finalization, secure credential migration and account fences, memory pressure, adaptive phone hit targets/overflow, motion policy, portable unsigned release checks and CI.

Independent review exposed two additional data-safety defects. Ownerless old sync metadata is now retained without assigning it to the first account, and unfiltered compatibility views are removed. Fresh copied OCR authority is made durable before new UUID pages become visible; source/destination CAS and owned rollback protect originals. False/throw publication tests verify no partial notebook/page/outbox creation. Newer verified server versions override untrusted client-clock ordering, explicit conflict choices retain encrypted alternatives, and post-commit import acknowledgement prevents reoffering saved PDFs.

Compiler fixes were limited to actual Kotlin/Compose APIs and mixed SQL binding types. Legacy sync fixtures now initialize the real owner-scoped state and distinguish acknowledged rows from unsent conflicts, retaining exact payload/child/source-byte assertions. Lifecycle fixtures assert consumed-once delivery; a real protected VIEW/recreation test remains part of the native gate.

## Executed environments

- Robolectric Android 15 real SQLite/Compose host suite, focused and adjacent acceptance journeys.
- Disposable PostgreSQL 16.15 under authenticated non-superuser/non-bypass roles: relationship ownership, one-winner concurrent CAS, late commit visibility, rollback/down/reapply/idempotency passed. Cluster stopped and original sandbox directory permissions restored.
- Optimized unsigned ARM64 preview and Android instrumentation compilation passed; ZIP/ELF/model integrity inspected.

## Native gate

| Test class | Actual result | Cases |
|---|---|---|
| NativeKeystoreMigrationInstrumentedTest | PASS | 1 |
| Q12PdfOcrEngineInstrumentedTest | PASS | 1 |
| ReviewQ17PasswordPdfFixtureInstrumentedTest | PASS | 1 |
| ReviewQ19NativePdfFidelityInstrumentedTest | PASS | 2 |
| ReviewQ04FallbackExportInstrumentedTest | PASS | 2 |
| ReviewQ11MultiAssetSearchInstrumentedTest | PASS | 1 |
| ProtectedViewImportInstrumentedTest | PASS | 1 |
| ReviewQ14ExtractedOcrInstrumentedTest | PASS | 1 |
| StorageRecoveryInstrumentedTest | PASS | 2 |
| NativeRoundTripInstrumentedTest | PASS | 4 |
| ReviewQ15AudioSegmentAppendInstrumentedTest | PASS | 3 |
| RenderingAndroidHostInstrumentedTest | PASS | 3 |

All 22 distinct cases passed across the baseline and targeted reruns. This is combined acceptance, not one all-green final-binary full batch: the final export orientation passed the unchanged two-test fidelity class; the final VIEW fixture passed separately after restoring launcher identity and forcing matching lifecycle events before recreation. Failed predecessors are retained.

These are isolated Android 10 x86_64 QA/synthetic fixtures, not representative real-book accuracy, physical-device performance or original-signature update tests.

## Distribution and remaining acceptance

* Original-compatible signing material and update certificate continuity: absent; no user-installable release published.
* Migration 0012 activation and authenticated real Supabase/PostgREST/two-device acceptance: not performed.
* Representative English/Arabic/Urdu books/handwriting transcripts, physical low-memory/stylus/4KB/16KB hardware and TalkBack/IME measurements: not supplied/tested.

The inspected preview is **unsigned**, not installable and not a released update. Disposable `.nativeqa` signing remains test-only and is not the user’s signer. Only main is the authorized Git target; remote changes are reconciled before a normal push. No live notes/images/strokes were uploaded, no production migration was applied, and no private key is included in source or evidence.

New inserted-image OCR, curved-book dewarp/new neural engines and synchronized OCR result-history remain separate roadmap work; they were not the confirmed full-app audit and are not falsely marked complete.

## Evidence

Repository `docs/v49-validation.json` contains exact per-class host totals, APK integrity, finding mapping and native results. The delivery evidence archive includes final gates, earlier red results, independent safety approvals and isolated SQL probes; it excludes private cluster data/credentials, QA keys and APKs.
