# Inkloom v47 — verification and remaining OCR work

## Status: PARTIAL

The audit was used to implement and host-test useful corrections in the existing app. It was not used to replace the app, upload notes, or promise an unmeasured OCR accuracy gain. Advanced recognition/layout features and physical-device validation remain unfinished.

**Full host suite: 587 cases; 579 passed, 8 known native-PDF fixture skips, zero failures and zero errors.** The final focused OCR/handwriting suite passed 154 cases, and the subsequent canonical mixed-layer/highlighter/coordinate class passed 10 cases. The optimized unsigned preview assembled successfully; Android instrumentation Kotlin compiled but was not run on a device.

## Acceptance ledger

**R1 — HOST PASS, native handwriting BLOCKED.** Actual ML Kit SDK-value tests verify timestamp-free legacy input, point/stroke order, explicit preferred-language arbitration, lower-cost ranking and preserved null/non-finite SDK order. Manual/delayed editor and bulk page indexing use that policy. Real ML Kit model/handwriting behavior and genuine preceding-text context still require work.

**R2 — HOST PASS for affine geometry; bitmap/JNI lifecycle BLOCKED.** The production mapper and deskew transform preserve all original corners for positive/negative skew and map word boxes back to original bitmap coordinates before PDF-point scaling. Source ownership cleanup is explicit. Host tests do not prove native engine cancellation/memory behavior; persisted quad/per-character result history and perspective/dewarp were not added.

**R3 — HOST PASS for tested duplicates, Unicode and ordering.** Equal-confidence overlapping script hypotheses produce one primary. Urdu Latin recovery retains the tested digits, single letters, identifiers and transliterations while rejecting Arabic marks. Wide gutters are found before aligned lines merge into columns, including RTL/internal LTR fixtures. Confidence/completeness selection remains heuristic, not calibrated accuracy or a semantic detector.

**R4 — HOST/ARTIFACT PASS; first-use device behavior BLOCKED.** English/Arabic asset bytes are unchanged; exact pinned Urdu is included in the APK. Actual filesystem tests cover corruption repair, bad/oversized replacements, cancellation and active-model preservation. Optional downloaded-model readiness checks integrity off the UI thread. Fresh-install Android/FUSE/JNI and latency/memory tests are still needed.

**R5 — HOST PASS for canonical mixed pages/cache stamps; full migration PARTIAL.** Header-only embedded text no longer masks accepted OCR body text. Reader selection, sidebar search and editor highlighter use the same mixed layer and source SHA. Same-ID/new-SHA memory/disk and native-handle-key fixtures pass. Atomic derived stamps detect changed source/model/word geometry; empty/failed/preserved attempts retain accepted words. This is not a synced transactional SQLite OCR version-history migration, and inserted-image OCR is not implemented.

**R6 — build checks PASS, distribution BLOCKED.** Package `com.hashim.notepad.fullpreview`, version `47` / `0.19.0-ocr1`, ARM64-only preview; ZIP CRC and 16 KB ZIP alignment pass. ELF inspection: all packaged LOAD segments meet the inspected 16 KB alignment threshold. None of these proves execution on a 16 KB Android device. APK status is intentionally **UNSIGNED**, not a signature-compatible installable update. No APK is included in the delivered source bundle.

## Defects found and recovered

The first focused run compiled successfully but found four column-order failures, an Arabic-mark filter failure and an invalid fixed-five-pixel affine-envelope test expectation. The column algorithm was corrected to inspect wide word gaps before whole-line merging. The Arabic filter was corrected for inherited combining marks by Unicode block. The affine test now requires exact four-corner round trips and enclosure rather than an impossible fixed expansion cap.

A read-only critic then found four S2 integration defects: source-ID-only text caches could remain stale; overlap with one tiny embedded glyph could erase a body candidate; the editor highlighter still bypassed OCR; and optional-model readiness trusted file existence. Those paths were corrected and gained targeted fixtures. The final narrow critic approved the four source fixes with no remaining blocking findings, conditional on runtime gates. PDF-point comparisons also gained a regression rejecting mismatched bitmap-pixel geometry and accepting properly mapped points.

## Loop and regression record

Direct focused cycles: first 150 cases / 6 failures, second 150 / 1 failure, third 154 / zero failures. Arabic-mark diagnosis gained new information—Unicode inherited script—before the third run. The final 10-case mixed-layer class checks production highlighter snap and coordinate-frame comparisons. Full-suite results above cover retained v46 saving/recovery, phone/tablet UI, selection/copy, library, bookmark and adjacent app fixtures. No new tests were skipped to make results pass.

The earlier orchestration returned completed summaries but lost source materialization; it was not accepted as implementation proof. Direct recoveries created actual source and patches, and the final complete-source/cumulative patch is verified against the clean Git base. No browser/device installation, live backend operation, Git commit/push, signing-key creation, note clearing or model/document upload occurred.

## What is still missing

Real held-out Arabic/Urdu/mixed-book and handwriting CER/WER, complete native engine pass-routing evidence, lower-memory and cancellation testing, first-use offline Urdu on Android, ML Kit initial model availability, finger/stylus/IME selection, perspective/dewarp, learned line/semantic layout segmentation, inserted-image OCR, calibrated confidence selection and full synchronized SQLite result-history/quad migration remain unimplemented or unverified. Basic sparse coverage can cause extra OCR on short digital pages; it is not a universal image-body detector.

The original compatible preview private signer and a physical Android target are unavailable. Privately restore the original key and verify its certificate continuity before distributing an update. Do not uninstall the current app or substitute another key. Authorized two-device sync/client reconnection and Nothing/Xiaomi/16 KB-device tests remain distribution gates.

## Evidence and source

The continuation ZIP contains complete source, the cumulative portable patch, `v47-validation.json`, APK inspection and asset hashes, final/full and preserved failed XML results, build logs, source notes and narrow critic reports. Read `CONTINUE-HERE.md` inside it. The unsigned APK SHA-256 is `d0d362bf0e5b6dca1327e23fe747b45830a1ad37f75db58730e4e7833648c205` for internal inspection only; it was not delivered or installed.
