# Inkloom v48 — repair verification

## Status

**PARTIAL: the nine priority repairs are implemented and host/source verified. Native/device, authenticated delivery and compatible signing gates remain blocked.** This is not a claim that every finding in the full-app review or every release gate is resolved.

The existing native app is preserved on local `main`, based on `c521e02bed334c4884d0104657d7d06922c1cd0d`. Version code **48**, optimized preview **0.19.0-safety1**, package **com.hashim.notepad.fullpreview**. No new branch, Git commit/push, live backend migration, personal-note access, uninstall/data clearing or signing-key replacement was performed.

## Completed final checks

| Check | Executed result |
|---|---|
| Focused priority regressions | 52 cases; 52 passed, zero skips/failures/errors |
| Complete host suite | 639 cases; 631 passed, 8 inherited native-PDF fixture skips, zero failures/errors |
| Optimized preview assembly | PASS — unsigned inspection build |
| Android instrumentation Kotlin compilation | PASS — compiled, not run on a device |
| APK ZIP CRC, package/version/ABI and model hashes | PASS; existing three bundled models retained |
| 16 KB ZIP and native ELF LOAD alignment inspection | PASS; physical 16 KB execution not performed |

Final logs/XML are included under `validation/all-repairs-focused-final-2*`, `validation/full-final*` and `validation/build-final*` in the continuation bundle. The final APK inspection SHA-256 is `27235a25d41bf31bc0c57d28f045872b5541c0a1c144735b6d051a611c270499`; no APK is distributed in the bundle.

## Acceptance criteria

| ID | Requirement | Executed host/source result |
|---|---|---|
| Q01 | Sync parent/cursor integrity | PASS — 5 executed host cases |
| Q02 | Import/materialization/cleanup ownership | PASS — 11 executed host cases |
| Q04 | Export fallback/options/cancellation safety | PASS — 4 executed host cases |
| Q05 | Durable save/snapshot/source-byte lifetime | PASS — 4 executed host cases |
| Q06 | App-wide recording ownership and ordering | PASS — 7 executed host cases |
| Q15 | Audio append idempotency and bounded duration | PASS — 3 executed host cases |
| Q07 | Non-destructive bundle restore and grouped delivery | PASS — 4 executed host cases |
| Q03 | Immutable/current recognition and persisted revocation | PASS — 9 executed host cases |
| Q20 | Truthful batch indexing and cancellation | PASS — 5 executed host cases |

These are production host/source contracts, not substitutes for microphone capture, native PDF output, ML Kit execution or a real authenticated two-device flow.

## Significant fixes and regression loops

The coordinated repair workflow used isolated proposals, one integration owner and two planned recovery/review rounds. Lead follow-up added missing executable ownership/audio/export contracts and real race barriers, then preserved red evidence before further fixes. Saved logs contain **31 distinct completed Gradle build IDs** (14 successful and 17 failing); this is a deduplicated gate ledger, not a fabricated semantic-cycle total.

- **Sync dependent-content loss:** identity-preserving parent updates and atomic row/cursor acknowledgement replace destructive replacement semantics. Repository payload/child preservation and failed acknowledgement are exercised with injected transport and real SQLite.
- **Import/cleanup ownership:** active staging and promoted files, aged live leases, restart-abandoned markers, final reference recheck, cancellation, malformed metadata, symlink boundaries and lock re-entry are exercised through actual storage APIs. The initially implicit newer SDK failed during host startup; fixtures were explicitly pinned to the established Android 15 harness without weakening assertions.
- **Export source-byte race:** independent review rejected cleanup leases as proof of immutable bytes. A real encrypted pull while the real export protector held an old source reproduced changed old bytes. Sync now materializes a new unique path and commits it atomically with the cursor, keeping the snapshot's old path/bytes stable through export. Hashing/download work stays before the write transaction.
- **Recognition claim-to-save and editor-restart races:** a non-cancellable barrier tests stale repository publication after a newer request. Separate editors restarting local revision numbers reproduced an accepted old save; unique process-wide persistence claims now prevent that reuse while local edit checks remain intact.
- **History/page invalidation race:** two real barrier tests reproduced old saves passing CAS after invalidation/actual history restore. Persisted conditional revocation, scoped navigation/disposal, and atomic history revocation now reject those saves, preserve another editor/new page, retain typed text and permit exactly one new current result.
- **Recording, restore and indexing:** actual repository append tests verify duplicate/concurrent segments and duration bounds; ownership/finalization contracts and non-destructive grouped bundle restore are exercised. Batch indexing counts and cancellation are tested through its real coordinator.

The final independent follow-up approved closure of the two rejected host/source blockers. Its original eight-case recognition evidence did not include the newest typed-preservation fixture: that fixture initially used the ink-only convenience lookup incorrectly, was corrected to query the actual `source='text'` row, and passed in the final source-matching suite. All original assertions of typed preservation, stale rejection and exact row counts are retained.

No new skips, disabled foreign keys, reduced feature set or substituted copied-only data model was introduced. The preserved failed logs distinguish product races from constructor/schema/SDK/test-target errors rather than relabeling them as passing product evidence.

## Still blocked or outside this batch

No Android device/emulator/KVM target or original compatible private preview signer is available. Native PDF output/raster correctness, FileProvider/device interaction, real microphone/AAC/foreground service/process-death behavior, prepared on-device ML Kit/search, real finger/stylus/IME interaction, authenticated isolated two-device sync/restored-asset delivery, physical 16 KB execution and an installed-app signed update remain **BLOCKED / not executed**.

The original eight native-PDF host fixture skips remain disclosed. The earlier native Arabic OCR smoke/representative accuracy gate is not resolved by these safety fixes. Advanced inserted-image OCR/dewarp and durable synchronized OCR result history remain reviewed future work; publication CAS metadata is not a result-history migration. Other nonpriority review findings remain outside the approved plan.

## Delivery and next action

The continuation ZIP contains complete source, a portable patch against the exact base, source-file/artefact hashes, final and failed evidence, notes and continuation instructions. The patch is verified against a clean base and the source bytes are compared, with private properties/keys/build caches/APKs excluded.

Changes are local on **main**, not pushed. For a compatible installed-app update, privately restore the original signer and perform the blocked device/account acceptance gates. Do not generate a replacement key, uninstall/clear notes or run a live migration merely to install this unsigned inspection artifact.
