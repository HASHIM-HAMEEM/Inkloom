# v48 — priority app-review safety repairs

This continuation implements the six-stage priority plan from the validated full-app review. It preserves the existing native Kotlin app, Android package family, feature set and signing configuration. Version code is 48; the optimized preview version name is `0.19.0-safety1` for `com.hashim.notepad.fullpreview`.

## Implemented scope

| Review finding | Repair |
|---|---|
| Q01 — sync parent updates erase dependent content | Identity-preserving updates/inserts replace destructive parent replacement. A pulled row and its cursor acknowledgement commit together, so failed row application cannot silently advance the cursor. |
| Q02 — housekeeping races live imports or materialization | Shared ownership leases cover staged files, promoted-but-not-yet-committed files, imports, bundle restore and sync. Cleanup rechecks references under the registry lock. Live leases cannot expire solely because an operation exceeds six hours. PID/start-time markers, restart grace, malformed-marker fail-safe behavior, symlink boundaries and reentrant lock handling are covered. |
| Q04 — fallback exports broaden selected content/options | Fallback respects the selected range/options, preserves cancellation, refuses semantics it cannot preserve, and fails on unreadable selected content instead of silently publishing a broader/incomplete PDF. Unique temporary/result paths prevent same-title overwrites. |
| Q05 — sharing misses pending edits or reads inconsistent state | A save gate flushes pending changes and stops export after a failed save. Rendering consumes a transactional metadata/content snapshot. The app uses the shared `RegistryExportSourceProtector` for file lifetime. Changed same-ID synced assets receive new immutable file paths rather than replacing a snapshot's old bytes. |
| Q06 — multiple recording owners/service ordering | App-wide recording ownership and conditional release protect transitions. Failed starts roll back ownership; finalization is ordered after pending segment writes. |
| Q15 — repeated audio segment delivery duplicates duration | Transactional append deduplicates segment paths. Duplicates do not change duration/timestamps/outbox; negative durations are bounded and positive overflow saturates. |
| Q07 — restored notebook content lacks complete account delivery | Bundle restore retains conflicting existing content rather than destructively replacing it, covers files with leases, resets inappropriate remote storage references, and queues grouped restored content for post-commit sync. |
| Q03 — automatic handwriting indexing loses its input or publishes stale results | Immutable edit requests survive autosave dirty-state clearing. Delayed recognition checks currency and uses a transactional repository publication CAS. Process-wide unique persistence claims are separate from local editor counters, preventing reopened/split editors from reusing a claim. |
| Q20 — batch indexing reports completion inaccurately | The real page-index action uses the production coordinator and reports indexed/skipped/failed counts truthfully, with cancellation propagation. |

## Two additional race windows closed during verification

**Export source revisions.** Cleanup ownership is not a read/write file lock. The final implementation therefore never replaces an existing destination during same-ID sync materialization: each changed download/decryption has unique temporary paths and a new destination. Verified plaintext is synced before promotion. Preparation occurs before the SQLite write transaction; its verified file is passed into row application. The old export source remains readable while its lease is active, and the committed asset row adopts the new path. A real encrypted-download/real pull/real repository test holds the actual app protector and verifies old bytes, new bytes/path, one download and cleanup protection.

**Recognition after history/navigation invalidation.** Clearing coordinator memory cannot stop a save already beyond the claim step. Invalidation now synchronously revokes the persisted token, conditionally on its owning claim so another editor's newer request is not cancelled. Actual page-disposal/load/history paths use this boundary. History restoration also revokes pending recognition atomically in the same SQLite transaction as restored ink, removes only displaced derived ink text, retains typed text, and queues the recognition group. Deterministic non-cancellable barrier tests verify rejection after invalidation/restore, preservation of another owner/new page, and exactly one new current row.

## Evidence and remaining gates

The source-matching final totals, gate exits, APK integrity/model/ABI/alignment inspection and remaining acceptance gates are recorded in [v48 validation](v48-validation.json) and [verification report](VERIFICATION-v48.md). These records are written only from completed final runs.

Host tests use isolated fixture databases, synthetic files and injected transports. Real SQLite, encryption, repository, coordinator, ownership and exporter contract paths are exercised; no personal notes, live account or backend migration is used. The import ownership host fixtures explicitly use Android 15, matching the established test harness; their original implicit-newer-SDK startup failure was a JVM fixture problem, not executed product behavior.

The optimized preview is built **unsigned for inspection only**. Instrumentation compilation is not device execution. Native PDF output/raster fidelity, microphone/AAC/foreground-service/process-death behavior, prepared on-device ML Kit/search, real touch/stylus/IME interactions, authenticated isolated two-device sync/account delivery, physical 16 KB execution and compatible signed installed-app upgrade still require their respective devices/configuration/original private signer. The original eight native-PDF host fixture skips remain disclosed.

Advanced inserted-image OCR/dewarp and durable synchronized OCR result-version/history migration remain reviewed future work. The new ephemeral recognition publication guard is not an OCR result-history implementation. No package rebranding, feature removal, signing-key replacement, uninstall/data clearing, live migration, release publication or automatic GitHub push is part of this repair.
