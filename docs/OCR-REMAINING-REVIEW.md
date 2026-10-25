# Inkloom: remaining OCR features to review

The safest next order is **durable OCR result history first, selected-image OCR second, advanced photo correction or neural OCR third**. Both missing features would be useful, but adding image recognition directly to the current page-wide OCR storage could overwrite another image’s results or existing PDF OCR. This review proposes changes; it does not implement them or run a migration.

## 1. Image OCR: a real missing feature, not just a better model

In v47, OCR runs on PDF pages. Inserted images can be moved, resized, duplicated and deleted, but there is no action to recognize their text, no image-owned OCR result, and no image-text selection overlay. The reusable part already exists: the bitmap-level Tesseract engine, English/Arabic/Urdu assets and inverse deskew mapping. The missing work is the image workflow, ownership, indexing and geometry around that engine.

The first useful feature would be: select one image → **Recognize printed text** → process locally → preview the result → copy it, search it, or explicitly insert it as typed text. The image should remain unchanged. Selecting image A must not recognize image B, replace PDF text, or overwrite the page’s vector-handwriting recognition.

### Fix the input and ownership before adding an advanced engine

The importer currently downsizes images to a maximum side of 2,048 pixels and re-encodes them into app-private storage. That is helpful for display memory, but can discard detail in a dense textbook photograph. A better design would keep a lightweight display preview and, within a clear storage budget, a higher-resolution OCR source. The worker should decode only a bounded image or selected region rather than holding every full-resolution image in memory.

Camera orientation also needs explicit normalization. The current image object has a placement rectangle, not an EXIF orientation, crop, independent rotation or perspective transform. EXIF is the camera metadata that records how an image should be oriented. Those transforms must not be assumed to exist already.

Results should belong to the **image placement ID plus its source revision**, not just its page or asset. Several images can share one page, and the same asset can appear in several placements. Store image OCR boxes in image-local coordinates; map them into logical page coordinates through the current placement and into screen coordinates through the existing page rotation/zoom/pan matrix. Moving or resizing an unchanged image can then move its OCR overlay without rerunning recognition. Replacing the pixels or changing an OCR crop invalidates the corresponding result.

This is particularly important for the precise hold/select/copy experience: correct text with misplaced selection handles is still a broken feature.

### Separate three kinds of recognition

**Printed photographs** are the reasonable first target for the existing Tesseract path. **Photographed handwriting** is a different feature: Inkloom’s ML Kit Digital Ink recognizer receives vector strokes, not photo pixels. It cannot be reused simply by passing an image to it.

A neural alternative is worth evaluating, not adopting blindly. PaddleOCR’s official Arabic PP-OCRv5 mobile-recognition model lists Arabic, Urdu and English among its languages.[1] However, it is a text-line recognizer. A full photo pipeline also needs detection and potentially orientation or unwarping, and its example outputs do not establish precise per-character selection geometry.[2] Android runtime compatibility, memory, model size, offline behavior and word/character alignment therefore need their own validation.

ML Kit image Text Recognition v2 is not a replacement for Arabic/Urdu here: those languages are absent from its official image-text language lists. This must not be confused with its separate Digital Ink or language-identification capabilities.[3]

### What “advanced image OCR” should mean later

Start with user-guided crop and four-corner document correction if real photographs demonstrate a need. Straightening a tilted rectangle with a perspective transform is different from flattening a curved book page. Curved-page dewarp needs a separate mapping and must preserve the inverse map back to the visible source image.

A learned text detector or dewarper should be a later, measurable experiment. Compare it with the current engine on held-out Arabic, Urdu and mixed-script photos. Measure transcription errors, selection alignment, processing time and peak memory. A vendor benchmark or a high confidence score is not evidence that it improves Inkloom’s books.

## 2. OCR result history: the foundation for safe retries and recovery

Inkloom currently uses a hand-written `SQLiteOpenHelper` database at schema version 18, not Room. `replaceOcrWords` transactionally replaces a page’s current words and derived OCR text. This prevents a half-written current result, but removes the previous result. v47 provenance stamps live in cache JSON: losing the cache retains the words, but loses the durable explanation of which engine/source produced them.

There is also an important sync distinction: OCR word boxes are intentionally device-local and excluded from the current sync adapter. Derived recognition text participates in the existing encrypted sync path. Durable, multi-device OCR history would therefore be a new protocol feature, not merely another local column or an extension of ink history.

### The smallest useful durable design

Use an immutable **result version** with its word snapshot, a separate **active-result pointer**, and a durable **attempt log**. The shared owner must support a PDF page or an inserted image; a page-only pointer would recreate the image-ownership problem.

Each result should record its source identity, coordinate frame, exact model/pipeline revision, language and text/geometry digest. Store transform parameters when needed, not only a digest that cannot reconstruct a transform. Attempts should distinguish accepted, rejected, empty, failed and cancelled outcomes. Record a running attempt before expensive work so a restart can identify interrupted work. “Accepted” must not mean “every character was detected”; coverage and confidence belong in separate, possibly unknown fields.

For an accepted result, one SQLite transaction should write the version and words, update the active pointer, finish the attempt and update the compatibility text/word projection. SQLite provides atomic database transactions; a separate cache file or remote request is outside that boundary.[4] Before activation, compare the source and active-result revision captured when the worker started. A late or stale worker must not silently overwrite a newer accepted result.

Failed, cancelled, empty and rejected attempts should leave the accepted result intact. Existing annotations must keep their captured text and geometry when OCR changes. New annotations can gain an optional result/layer reference, but retrying OCR must not silently reattach an old highlight to different characters.

### Migration must preserve what is known—and admit what is unknown

Add tables and indexes; initially retain the existing `ocr_words` projection and reader contract. Copy old words exactly into a legacy snapshot. Do not label old results as produced by today’s model, source revision or transform: those historical facts are not proven by the current rows. An empty old page should not acquire an invented successful result.

Upgrade and backfill must be restartable and tested against existing databases, with foreign-key and digest checks. SQLite schema changes have version-dependent limits and can affect triggers, indexes and views, so desktop-only SQL features or direct schema editing are inappropriate shortcuts.[5] A feature flag can switch application behavior back to the compatibility projection; it does not make an upgraded database safe to open with an older binary.

Backup support is part of this feature. The notebook bundle currently carries current OCR words, not history, and its reader rejects bundle versions above 2. A history-bearing extension needs explicit format validation and compatibility behavior. Corrupt or oversized history must be rejected before changing the destination notebook.

Keep the first rollout local. Later, if cross-device history is wanted, add a separate encrypted, append-only server representation with stable result IDs, duplicate handling and schema-capability checks. A result and all its words must be available before a receiving device activates it. Existing last-writer-wins recognition sync is not sufficient for immutable history or concurrent active-result selection.

“Restore recognition” should only activate a compatible source revision, or use a validated reprojection. An old version may remain readable for comparison without being safe to place over a replaced image. Retention must always preserve the active result and pinned or referenced versions.

## 3. Recommended next implementation slices

**First: local history and provenance.** Add the shared PDF/image ownership model, exact legacy backfill, atomic activation, stale-worker protection and notebook backup support. Keep old projections available. Prove that failed retries, cache loss, interruption and restoring a bundle never lose current text or annotations.

**Second: explicit selected-image printed OCR.** Reuse the current engine, add orientation-aware input handling and bounded decoding, then image-local overlays and source-aware search. Preserve every other image, PDF result and handwriting result on the page. Offer copying/typed insertion before promising fine-grained character selection or searchable-PDF export; those need separate geometry tests.

**Third: measured photo enhancement.** Add crop/perspective correction, then evaluate curved-page dewarp or a neural detector/recognizer only where the baseline fails. Photographed handwriting remains a separate model/product decision.

The release checks should include existing v18 notebook upgrades, two concurrent workers, cancelled and interrupted processing, two images sharing an asset, image movement after recognition, EXIF rotations/mirroring, all four page rotations, corrupted backup sections and retained annotation snapshots. Real Android OCR tests and representative Arabic/Urdu photographs remain necessary; this read-only review adds no new runtime proof. The original compatible signing key is still required for an installable update.

## Code-review appendices

The [image OCR source review](OCR-IMAGE-SOURCE-REVIEW.md) identifies the importer, image placement, worker, overlay and export code. The [OCR-history migration source review](OCR-HISTORY-SOURCE-REVIEW.md) identifies the SQLite transactions, cache stamps, sync exclusions, bundle version and migration test cases. No application source, database, backend, signing configuration or Git history was changed during this review.

## References

[1]: https://github.com/PaddlePaddle/PaddleOCR/blob/main/docs/version3.x/algorithm/PP-OCRv5/PP-OCRv5_multi_languages.en.md "Official PP-OCRv5 multilingual models and supported languages"
[2]: https://huggingface.co/PaddlePaddle/arabic_PP-OCRv5_mobile_rec "Official Arabic PP-OCRv5 recognition model and pipeline card"
[3]: https://developers.google.com/ml-kit/vision/text-recognition/v2/languages "ML Kit image Text Recognition v2 supported languages"
[4]: https://sqlite.org/atomiccommit.html "SQLite atomic database commit guarantees and limits"
[5]: https://www.sqlite.org/lang_altertable.html "SQLite schema alterations and safe migration procedure"
