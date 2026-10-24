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
   ./gradlew :app:assembleRelease :app:bundleRelease
   ```

`local.properties`, signing properties, private keystores, build outputs and local caches are excluded from Git. The repository contains only the **public** upload certificate. Private key backup material is kept separately and must never be committed.

## Validation and release status

The v41 baseline completed **401 host tests: 393 passed and 8 skipped**, with no failures or errors. The skips are native-PDF host fixture limitations. APK package identity, signature continuity and 16 KB ZIP alignment were checked.

Physical Nothing/Xiaomi phone/tablet testing, drag-shadow smoothness, stylus behavior and authenticated two-device end-to-end testing remain release gates. The earlier native Arabic OCR smoke issue is still unresolved. Owner-signed artifacts are **release candidates**, not a claim of production readiness or a Play Store publication.

Repository/project identity is **Inkloom**. Existing Android package identifiers and v41 runtime labels are retained in this imported baseline to avoid invalidating installation/update compatibility or separating users from their notes. Future branding changes should preserve application ID and signer continuity unless an explicit migration is planned.

## Engineering documentation

- [v41 native drag, selection and signing notes](docs/NATIVE-DRAG-SELECTION-v41.md)
- [v42 reader and image-editing notes](docs/READING-EDITING-v42.md)
- [v43 subject deletion and Settings notes](docs/LIBRARY-SETTINGS-v43.md)
- [UI design system](docs/DESIGN-SYSTEM.md)
- [Full-feature baseline](docs/FULL-APP-BASELINE.md)
- [Audio storage optimization](docs/AUDIO-STORAGE-OPTIMIZATION.md)
- [Release setup and private-key handling](docs/RELEASE-SETUP.md)
- Backend schema: `backend/supabase/migrations/`

## Repository provenance

Initial import: source checkpoint `c930a22` from the complete app workspace, including all v41 feature modules, test sources, backend migrations, font assets and their licenses. Only this snapshot is imported; previous development history and all private local files are intentionally excluded. Future development should take place in this repository rather than the original `NOTEPAD` remote.
