# Inkloom v47 — OCR audit corrections

The existing native app continues from the complete v46 source. Library, subjects, phone/tablet layouts, typed notes, ink/layers, PDF reading/editing, selection handles, images, audio/timing, bookmarks, saving/sync, backup/recovery and export modules remain. App identity and signing configuration are unchanged; local preview version code is 47, version name `0.19.0-ocr1`, package `com.hashim.notepad.fullpreview`.

## Changes that are actually implemented

### Handwriting input and ranking

`InkRecognitionInterop` constructs actual ML Kit Ink with timestamp-free points for stored strokes whose elapsed times do not share a trustworthy absolute origin. It preserves stroke/point order and coordinates without inventing inter-stroke gaps. `RecognitionCandidatePolicy` selects the explicit preferred language batch before a fallback, rather than comparing unrelated model costs or guessing language from movement. Numeric costs are ranked lower-first within that model; null/non-finite cost batches retain returned SDK order. Raw candidate Unicode and alternatives remain intact.

Manual editor recognition, delayed editor recognition and PagesScreen indexing use the same arbitration. Pre-context stays empty where no genuine persisted preceding text is supplied. This does not add learned line/word segmentation, a new handwriting model, or handwriting recognition for inserted photographs. SDK-value tests do not establish ML Kit model availability or real handwriting accuracy.

### Deskew and selection geometry

`OcrAffine` and the production engine use padded rotation instead of clipping a deskewed page into its original dimensions. Every raw processed word is inverse-mapped through all four corners once, before the worker maps original bitmap pixels into PDF points. The compatibility `recognize` API returns original-coordinate boxes; `recognizeDetailed` also exposes both dimensions, transforms, deskew angle and in-memory quads. PDF display rotation remains separate.

The engine borrows and never recycles its input bitmap; derived grayscale/rotated bitmaps have explicit cleanup on success/failure. Affine tests check positive/negative skew, non-square round trips, all-corner retention and actual box mapping. They are not JNI/real-bitmap-lifecycle performance tests. Persisted OCR geometry still uses the existing rectangular PDF-word schema, not a migrated per-character/quad result history.

### Duplicate hypotheses, Unicode tokens and columns

Overlapping equal-confidence Arabic/Latin hypotheses now resolve to one deterministic primary after visual-line evidence, rather than putting both alternatives into the searchable transcript. Latin recovery for Urdu accepts valid single letters, punctuated identifiers, transliterations, combining Latin marks and Unicode decimal digits without rewriting strings. Arabic inherited combining marks remain excluded from Latin recovery.

The production ordering helper identifies wide word gaps before merging aligned columns into whole visual lines. It groups supported columns, preserves RTL column direction and internal English runs, and handles spanning top/bottom lines. Ambiguous middle-spanning layouts fall back to visual-line order. This is conservative geometric ordering, not semantic paragraph/table detection.

Retry/replacement adds spatial/line-extent completeness guards. Stored words and candidates are compared in the same PDF-point coordinate frame at the worker boundary. Confidence/word/script heuristics are still heuristic; arbitrary fragmentation, same-count layout quality and cross-model calibration are not solved by these guards.

### Mixed selectable headers and scanned bodies

`OcrMixedPage` uses valid geometry and sparse body-band coverage as a conservative OCR trigger. A 20-plus-character selectable header no longer proves that the body is searchable. Accepted body OCR is composed with authoritative embedded text instead of being masked by the header. Duplicate coverage is measured against grouped embedded lines as a fraction of the candidate area, so brushing one small header glyph does not erase a much larger body candidate.

Reader selection, sidebar search and editor PDF highlighter snapping load this same canonical layer. Text caches are revision 4, include the accepted source SHA in their memory/disk keys, and production callers pass that SHA. Native PDF handle acquisitions in these paths use the same revision too. Embedded header text/source indices are retained; search/copy ranges and original PDF geometry remain coherent in the fixtures.

Sparse coverage can trigger extra OCR on a legitimately short digital page. It is not proof of an image or a detector for every scanned region. Full inserted-image OCR, perspective correction/dewarp and semantic layout analysis remain absent.

### Revision stamps and offline models

`OcrResultStamps` records derived local accepted provenance and last-attempt state. It compares source SHA, page index, language, pipeline revision, pinned model revisions and an exact accepted-word/geometry fingerprint. Missing, corrupted or changed stamps do not silently treat legacy OCR as current. Empty/failing/preserved attempts do not delete accepted OCR words. Exact unchanged raw-word multisets with positive candidate geometry may repair legacy coordinates without inventing text.

Stamps are atomic cache JSON written after durable OCR words commit. A crash or restore between those operations produces a mismatched fingerprint and safe rerun. This is not a synchronized SQLite result-version/history migration; cache eviction loses the stamp, not user OCR content. `complete` means accepted nonempty output, not proof that every printed character was detected.

The same previously optional Urdu weights are now bundled for first-use offline OCR. The asset is exactly 7,994,323 bytes, SHA-256 `65af3f6e50a3c3df15d7b405aab5d467e53433207745c8f5be5b8ff1a58a67c8`, from frozen tessdata_best commit `e12c65a915945e4c28e237a9b52bc4a8f39a0cec`. The official repository licenses its data under Apache-2.0.[1] Existing English/Arabic model bytes are unchanged. The APK source includes `assets/tessdata/manifest.json` and the retained license.

`OcrModelFiles` verifies pinned size/SHA, writes/fsyncs a temporary file, and activates it atomically without deleting the active model first. Corrupted bundled files are repaired from app assets; invalid optional downloaded models are unavailable rather than passed into Tesseract. Reader optional-model verification runs on IO. Cancellation preserves active weights. ML Kit handwriting models are not bundled or redistributed; their initial download is still separate.

## Validation and distribution

Executed totals, full-suite status, build inspection, device gates and loop evidence are recorded in `docs/v47-validation.json` and the delivered `VERIFICATION-v47.md`. Do not substitute earlier workflow summaries for actual code: the first orchestration lost source materialization; direct recovery patches and the final complete-source bundle retain the actual implementation.

A physical Android device, representative held-out books/handwriting and the original compatible preview private signing key are unavailable here. No phone install, backend/live-note operation, model training, document upload, Git commit/push, replacement key generation or data clearing occurred. Host checks and unsigned assembly are not an installable, signature-compatible update. Restore the original signer privately and verify its public certificate continuity before distribution; never uninstall the current app merely to install a differently signed build.

Still required: actual Android ML Kit/Tesseract/PDFium execution, first-use offline Urdu on a fresh installation, cancellation and memory/FUSE behavior, finger/stylus selection, held-out Arabic/Urdu/mixed-script CER/WER, lower-memory and 16 KB-page devices, complete engine pass-routing runtime proof, and live authorized two-device sync. The new source does not claim an OCR accuracy improvement percentage.

## References

[1]: https://github.com/tesseract-ocr/tessdata_best "Official tessdata_best repository and model-data license"
