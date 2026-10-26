# Background work and database deployment

## Implemented

- Stable remembered subscriptions in the library, editor, page overview and split screens prevent recomposition from restarting queries.
- Eleven repository snapshot observers subscribe before the initial read, coalesce change bursts and suppress equal results. This reduces redundant refresh work; notifications are still repository-wide, not a complete per-table invalidation redesign.
- Local database version 21 adds partial indexes for active-page ordering and PDF existence checks. Existing notebooks survive the automatic upgrade. The query-plan regression verifies the cover query uses the ordered index without a temporary sort.
- Automatic handwriting recognition propagates cancellation from model checks and checks freshness before each subsequent language. A cancelled or obsolete request stops before doing additional inference.
- `tools/ocr-evaluate.py` computes corpus character/word error rates separately for English, Arabic and Urdu from real OCR outputs and human references. It neither downloads models nor sends data anywhere. NFC normalization preserves case, punctuation and diacritics.

## SQL to run on Supabase

Open the SQL Editor in the same Supabase project configured in the app. Run the complete file:

`backend/supabase/operations/apply_text_layout.sql`

It checks that the v49 convergence RPC exists before adding `font_size_pt` and `rotation_degrees`, then requests a PostgREST schema refresh and displays the resulting column definitions. It is additive and can be rerun. The prerequisite is repository migrations **0001 through 0012**. If the guard fails, apply missing migration files in numerical order first; do not replace them with a hand-written partial schema. Migration 0012 includes the required sync version indexes already.

The script is the guarded equivalent of migration 0013. The app's local SQLite indexes are **not Supabase SQL**. Install this app build and SQLiteOpenHelper upgrades local databases automatically; no manual editing of a phone database or app-data deletion is necessary.

No remote database credentials or connection were available in this task. The SQL has been checked against the repository migrations but has not been executed against your Supabase project. The guarded script and verification query let you inspect the result there.

## OCR evaluation

Create JSONL rows using actual device output and human transcription:

```json
{"language":"ur","reference":"human-checked text","prediction":"actual device output"}
```

Use language codes `en`, `ar`, `ur`. Run:

```bash
python3 tools/ocr-evaluate.py your-results.jsonl
python3 tools/test_ocr_evaluate.py
```

The example above is a format illustration, not an Urdu benchmark. Collect a balanced set of printed pages, handwriting, mixed scripts and difficult scans for each language. Keep the same corpus, model version and settings across comparisons. Higher error rates are worse; rates can exceed 1 when insertion errors exceed the reference length. Empty OCR output is scored as missing text, not ignored.

## Remaining work and limits

- Recognition revision claims still use synchronous SQLite writes. Their ordering protects against stale results across split panes, history restore and sync. Moving them to asynchronous jobs without redesigning publication authority would weaken that guarantee; this change deliberately does not do so.
- Physical tablet frame times, pen latency, real IME/native renderer behavior and long recording/writing sessions remain unmeasured. No Android device is attached to this environment.
- No representative, labeled handwriting/scan corpus was supplied. OCR accuracy improvements and model changes cannot be established by synthetic strings or host UI tests. The evaluator is ready, but actual measurements remain outstanding.
- The extra indexes consume storage and add maintenance work to page writes; the benefit is avoiding scans/sorts in frequent cover and page queries. No tablet speedup percentage is claimed.

These remaining items are not marked fixed. The UI design and offline recognition policy remain unchanged.

For reproducible device evidence, connect an authorized device, open the app and run:

```bash
bash tools/capture-performance.sh com.hashim.notepad.nativeqa baseline
# Repeat with the updated build, same document, workload, orientation and refresh rate:
bash tools/capture-performance.sh com.hashim.notepad.nativeqa updated
```

The script captures Android frame and memory statistics; it does not estimate stylus latency or drive the interaction. Use `ANDROID_SERIAL` when multiple devices are connected. For a long session, perform the sustained writing/recording workload before pressing Enter. No device captures were produced in this environment.

## Completed validation

Final repository suite: 774 cases, 766 passed, 8 skipped, zero failures. Android lint: zero errors, 209 warnings. Native QA APK assembled. OCR metric self-tests: two passed. Device capture script: Bash syntax check passed. No physical-device measurements or remote PostgreSQL execution were performed.
