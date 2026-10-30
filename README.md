# Inkloom

A native Kotlin Android workspace for handwriting, notebooks, PDF reading and annotation, linked audio, and encrypted synchronization. The interface adapts to phones and tablets, with neutral light/dark styling and a textured Paper theme.

This private repository starts from the complete, verified **v41** app source—not the earlier reduced main-branch prototype. It is an independent repository with a clean initial history. The original repository has not been modified.

## Features

- Notebooks and subjects, search, grid/list browsing, native Android hold-and-drag organization, and Undo.
- Stylus handwriting, drawing tools, layers, typed text, shapes, rulers, templates, and page management.
- PDF import, native reading/export, highlights and underlines, adjustable selection handles, Arabic/RTL geometry, bookmarks, and split-view pairs.
- On-device text recognition and PDF OCR, including Arabic/Urdu routing. Scanned documents use OCR word boundaries; embedded-text PDFs permit finer selection.
- Audio recording, quality presets, playback, ink–audio timing links, markers, and guarded storage housekeeping.
- Full notebook export/restore covering all ink layers, annotations, audio, timing links, split pairs, and recovery history.
- Supabase authentication, encrypted synchronization, and recoverable ink versions for concurrent edits. Recovery history protects data; it is not a fully mergeable collaborative stroke model.

## Build locally

Use JDK 21 and an Android SDK matching the versions declared by the Gradle project.

1. Copy `local.properties.example` to `local.properties` and enter your local SDK path plus the Supabase project's **public anonymous client key**. Never put a service-role/admin key in the Android app.
2. Build the compatible optimized preview:

   ```bash
   ./gradlew :app:assemblePreview
   ```

3. Run the host regression suite:

   ```bash
   ./gradlew :app:testNativeQaUnitTest
   ```

4. For owner-signed distribution, configure the private key locally following [release setup](docs/RELEASE-SETUP.md), then run:

   ```bash
   ./gradlew :app:assembleCloudRelease
   ```

The current phone release is `cloudRelease`, with the existing standalone-v1 signer, public Supabase client configuration, launcher name Inkloom and application ID `com.hashim.notepad.standalone`. The historical `release`/`bundleRelease` variant has a different owner-signer contract; do not substitute it for this installed app's update. See [cloud release setup](docs/RELEASE-CLOUD.md).

`local.properties`, signing properties, private keystores, build outputs and local caches are excluded from Git. The repository contains only **public** certificates. Private key backup material is kept separately and must never be committed.

## Validation and release status

The v52 / 0.20.0 cloud release includes the real configured backend and reuses the prior new-key phone APK's signing identity. Real email sign-in, invalid-credential rejection, refresh, native Keystore persistence/restart/sign-out, exact-synthetic-ID two-client encrypted sync, CAS conflicts/retry/deletions and private encrypted storage were exercised. The complete host run reports **821 cases: 813 passed, 8 existing native-PDF screenshot skips, zero failures/errors**; signed ARM64 assembly and lint completed with no errors. See [v52 release verification](docs/FINAL-CLOUD-RELEASE-v52.md) and [v52 validation](docs/v52-validation.json). The account's unknown existing encryption passphrase and physical ARM64 hardware remain distinct unverified gates; no zero-bug or Play Store certification is claimed.

The v50 continuation repairs outgoing ink deletion, per-layer conflict resolution and account/key-safe recovery, with restart-safe ownership reconciliation and targeted native accessibility coverage. See [v50 sync repairs](docs/SYNC-REPAIR-v50.md) and [v50 validation](docs/v50-validation.json). A private original-signing workflow and configured backend are still required for a correctly signed, cloud-enabled APK; unsigned inspection and disposable QA artifacts are not distribution releases.

The v49 continuation addresses the confirmed `FULL-APP-REVIEW.html` findings Q01–Q21 and its adjacent storage, audio, account, rendering and accessibility safeguards. See [full-app repair verification](docs/FULL-APP-REPAIRS-v49.md) and [source-matching v49 validation](docs/v49-validation.json) for executed host/native evidence and the remaining signing, backend-activation and physical-device gates. A built unsigned inspection APK is not a released installable update.

The v48 priority app-review repairs are documented in [content safety repairs](docs/CONTENT-SAFETY-v48.md), with source-matching results in [v48 validation](docs/v48-validation.json) and the [verification report](docs/VERIFICATION-v48.md). They cover sync/import/export safety, recording/restore integrity and automatic/batch recognition, including source-revision and claimed-save race fixes. Device/native/live-sync and compatible signing gates remain separate from host verification.

The task builds the preview unsigned for inspection only. A normal preview build on a new machine can generate a different default debug key; restore the original compatible preview signer before producing an installed-app update. Do not uninstall or clear existing notes to bypass signature continuity.

The v47 OCR audit continuation is documented in [OCR audit fixes](docs/OCR-AUDIT-FIXES-v47.md). Its source-matching full host suite completed **587 cases: 579 passed, 8 known native-PDF fixture skips, zero failures and zero errors**. Optimized unsigned preview assembly and instrumentation compilation passed; instrumentation was not executed on a device. See [v47 validation](docs/v47-validation.json) and the [detailed verification report](docs/VERIFICATION-v47.md). This is not a signed installable update or a claim of native OCR accuracy.

Validation files are dated packaging snapshots. Their `git_committed: false` / `github_pushed: false` values describe the time of validation, not the later repository commit/push. Advanced inserted-image OCR, perspective/dewarp and durable synchronized OCR result history remain **reviewed proposals, not implemented features**; see the [remaining OCR review](docs/OCR-REMAINING-REVIEW.md).

The v41 baseline completed **401 host tests: 393 passed and 8 skipped**, with no failures or errors. The skips are native-PDF host fixture limitations. APK package identity, signature continuity and 16 KB ZIP alignment were checked.

Historical validation records retain the limits of their original build. The latest v52 evidence supersedes the earlier unconfigured-cloud and missing-new-key-signature gates: native sign-in and exact-scoped two-client live sync were executed. Physical Nothing/Xiaomi phone/tablet testing, drag-shadow/stylus behavior, the account's existing passphrase unlock and representative Arabic/Urdu OCR accuracy still require their own evidence. A signed APK is not a claim of universal production certification or Play Store publication.

Repository/project identity is **Inkloom**. Existing Android package identifiers and v41 runtime labels are retained in this imported baseline to avoid invalidating installation/update compatibility or separating users from their notes. Future branding changes should preserve application ID and signer continuity unless an explicit migration is planned.

## Engineering documentation

- [v41 native drag, selection and signing notes](docs/NATIVE-DRAG-SELECTION-v41.md)
- [v42 reader and image-editing notes](docs/READING-EDITING-v42.md)
- [v43 subject deletion and Settings notes](docs/LIBRARY-SETTINGS-v43.md)
- [v44 hold, selection and copy continuation](docs/HOLD-COPY-v44.md)
- [v45 phone Library top-spacing correction](docs/MOBILE-TOP-v45.md)
- [v46 saving, mobile, OCR and selection quality continuation](docs/QUALITY-v46.md)
- [v47 audited OCR, handwriting ranking, mixed pages and offline Urdu corrections](docs/OCR-AUDIT-FIXES-v47.md)
- [v48 priority sync/import/export, recording/restore and recognition safety repairs](docs/CONTENT-SAFETY-v48.md)
- [v49 full-app audit repair verification and remaining activation gates](docs/FULL-APP-REPAIRS-v49.md)
- [v50 durable ink deletion, per-layer conflicts and account-safe recovery](docs/SYNC-REPAIR-v50.md)
- [v52 signed cloud release, native auth and live encrypted-sync verification](docs/FINAL-CLOUD-RELEASE-v52.md)
- [Remaining OCR features and staged implementation recommendation — review only](docs/OCR-REMAINING-REVIEW.md)
- [Inserted-image OCR source review](docs/OCR-IMAGE-SOURCE-REVIEW.md)
- [OCR result-history migration source review](docs/OCR-HISTORY-SOURCE-REVIEW.md)
- [UI design system](docs/DESIGN-SYSTEM.md)
- [Full-feature baseline](docs/FULL-APP-BASELINE.md)
- [Audio storage optimization](docs/AUDIO-STORAGE-OPTIMIZATION.md)
- [Release setup and private-key handling](docs/RELEASE-SETUP.md)
- Backend schema: `backend/supabase/migrations/`

## Repository provenance

Initial import: source checkpoint `c930a22` from the complete app workspace, including all v41 feature modules, test sources, backend migrations, font assets and their licenses. Only this snapshot is imported; previous development history and all private local files are intentionally excluded. Future development should take place in this repository rather than the original `NOTEPAD` remote.
