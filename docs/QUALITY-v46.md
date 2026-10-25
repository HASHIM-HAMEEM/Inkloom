# Inkloom v46 — four-area quality continuation

This is the complete existing native Kotlin/Compose app, continuing local v44 hold/copy and v45 phone Library inset fixes. It is not a replacement prototype. Git base remains `7c28a82f1ad50d97afceba0f7cf5bc4bc41f7499`; changes are local on `local/v46-quality`, with no commit or push authorization. The original phone screenshots were reviewed in the conversation and were not reopened or uploaded.

## 1. Saving, sync visibility and recovery

The editor now sends aggregate stroke/image/typed-block snapshots through a latest-generation save coordinator. The existing 600 ms foreground debounce is retained, but explicit lifecycle flush/retry wakes it immediately. Disk commits run off the UI thread and are not interrupted halfway by coroutine cancellation. Newer pending edits cannot be marked Saved by an older completion; stale explicitly versioned repository writes do not overwrite newer durable rows. Per-page disk serialization does not hold the UI state monitor during SQLite IO.

The existing editor title area shows save state and page position on phones, rather than adding a toolbar sibling that crowds the title. Full accessibility labels distinguish pending, saving, local saved, failed/retry, offline, pending sync, sync failure and account/key states. A stale cloud status timestamp is not treated as proof that a new local save is synced. Failed saves remain retryable; Back and version-history entry await a successful flush rather than silently discarding the latest failed snapshot.

Stroke/page/outbox mutation and image changes are transactional. Backup stroke/history references carry optional byte-size/SHA-256 checks while older archives remain compatible. Imports preflight canonical asset/audio destinations before installation, reject archive-controlled path traversal, use temporary verified file installation, clean newly installed files on database failure, and keep legacy v1 labels in the same restore transaction. Existing layers, images, audio/timing, relationships and encrypted conflict history remain part of the full app.

A pending snapshot is not a guarantee against an arbitrary operating-system kill, storage exhaustion or an untested configuration-change boundary. No physical force-stop, screen-off, filesystem interruption or authenticated two-device test was performed in this environment.

## 2. Mobile UI without redesigning tablets

Phone-only policy uses actual window width below 600 dp, not whether a back button is present. Compact/large-font typed-editor Select all/Copy actions stack while preserving native TextField selection and explicit Save/Cancel semantics. Phone dialog line/height limits and IME-aware space keep actions practical in keyboard-sized windows. Search reserves IME space and keeps medium/expanded search hierarchy; Settings uses a compact phone gutter; account metadata is constrained and ellipsized rather than pushing past the edge.

The v45 Library safe-area fix is retained: Scaffold reserves real status/cutout space once, and the phone header does not reserve it again. Larger-window Library typography, header/inset behavior and grid/list features were not replaced. Native host fixtures cover narrow, RTL and large-font configurations; actual keyboard hardware behavior remains a device gate.

## 3. On-device OCR quality and truthful feedback

OCR retains local Tesseract, existing grayscale/threshold/deskew, bounded layout retries, independent script passes and optional hash-checked language models. It does not upload notes or silently rewrite recognized text with an LLM.

Candidate selection considers confidence, script/completeness evidence and existing text rather than blindly replacing a better layer. Usable embedded text is protected, including when stale OCR is already cached. Contiguous Latin phrases retain their internal left-to-right word order within Arabic/Urdu lines. Status counts refer to accepted/retained results, not rejected candidates; bounded WorkManager payload samples carry separate total counts. Progress, review/retry and cancellation guidance are accessible from the existing reader title/status area and a status sheet.

The synthetic benchmark records actual local Ubuntu Tesseract outputs from reproducibly font-rendered test pages, with engine/model/font hashes and known reference text. These are software evaluation fixtures, not representative private textbooks or a validated Android corpus. Raw model/PSM results demonstrate candidate headroom, not a measured v45-to-v46 app accuracy delta. Engine confidence is not word accuracy. Urdu/Nastaliq still has substantial errors in these fixtures and must not be advertised as solved. Representative consented real-page transcripts, missed-line/verse recall and ARM64 latency/memory measurements remain necessary.

## 4. Hold/copy handle size, animation and precision

PDF handles use a compact solid glyph without the old white hole. Nominal glyph metrics are 24 dp diameter with a separate 48 dp acquisition target; inverse ancestor-zoom conversion prevents the visible handle and hit region from growing with page zoom. Quarter-turn mapping keeps the stem attached to rotated glyph boundaries, including 180 degrees. Existing neutral/Paper theme colors are retained; the blue color in isolated measurement fixtures is test-only.

The overlay has a fixed page-sized alpha layer with a short fade, not a whole-page scale/translation transition. Current selection data is used directly during tracking; closing retains only the short exit frame. Existing grab offset, PDF/OCR geometry snapping, magnifier mapping, cold-load lifecycle tokens, scroll ownership and native typed-note selection/copy behavior are preserved.

Rendered host tests exercise the production painter/visibility layer at multiple densities/zooms and quarter turns. The inverse-coordinate pointer fixture is not the complete native PDF-reader endpoint flow; the reconstructed phone-header fixture is not the entire editor. Actual Nothing/Xiaomi finger/stylus/magnifier/frame-rate matching remains unverified. Do not call host screenshots Xiaomi-identical behavior.

## Validation and distribution

Executed results, exact suite totals, fixture recoveries and remaining gates are recorded in `v46-validation.json` and the delivery verification report after the serialized final pass. No source-only inspection is reported as a runtime PASS. Known native-PDF host fixture skips must remain visible.

VersionCode 46, preview name `0.19.0-quality1`, package `com.hashim.notepad.fullpreview`. The preview is assembled only with a task-specific UNSIGNED inspection override. The original compatible preview private signing key and local Supabase client configuration are still absent. No replacement owner/upload/debug key is created, no installable mismatched APK is delivered, and no uninstall/data-clear workaround is suggested. Obtain original signing material privately, verify its public certificate against the supplied v43 record, reconnect authorized configuration and complete actual device tests before a compatible update.

All source, tests, assets, backend modules and prior continuation notes are retained. The complete-source ZIP and cumulative verified patch are the development deliverables; physical/native distribution remains PARTIAL.

## Platform references checked during this continuation

- Android durable persistence versus saved UI state: https://developer.android.com/topic/libraries/architecture/saving-states
- Activity lifecycle: https://developer.android.com/guide/components/activities/activity-lifecycle
- Native Compose text interactions: https://developer.android.com/develop/ui/compose/text/user-interactions
- Android clipboard feedback: https://developer.android.com/develop/ui/views/touch-and-input/copy-paste
