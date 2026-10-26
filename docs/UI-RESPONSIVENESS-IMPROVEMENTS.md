# Responsiveness and UI correctness improvements

This change keeps the current visual design and existing features. It addresses the nine findings in the detailed UI audit and reduces avoidable loading in library and split-picker screens. It builds on the v49 audit fixes in `cb35603`; OCR remains on-device and offline.

## Less work in busy screens

- **Notebook covers:** a bounded query returns the first live page and whether the notebook contains a PDF. Cards no longer materialize every page just to draw one cover. Mixed notebooks retain the PDF badge, ordering and cover aspect ratio. The flow is remembered per notebook and suppresses identical results.
- **Side-by-side document picker:** the scrolling list is lazy and uses stable notebook keys. Offscreen rows no longer all compose, subscribe to page lists and request thumbnails when the sheet opens. Sorting is remembered, and previews use the bounded cover query. An 80-notebook regression verifies limited row composition and scrolling to/selecting an existing notebook.
- **Search filters:** one scan maintains complete counts and at most 100 hits per existing source filter. A PDF result after 120 typed matches remains reachable. Switching filters uses these bounded lists without rescanning the database. The global All cap stays 100, and empty selected filters remain selectable.

These are concrete workload reductions, not measured physical-device FPS or stylus-latency improvements. Broad repository invalidation still exists. Profiling is needed before changing recognition revision writes or the native drawing pipeline.

## Audit fixes

| Finding | Correction |
|---|---|
| Narrow split loses More actions | Constrain effective split ratios to keep each editor at least 360 dp wide; use existing compact mode if two usable panes cannot fit. Saved ratios are adapted to the available window. |
| Export options inaccessible in short windows | Scroll the dialog body independently of its existing Cancel/Export actions. |
| Conflict choice label truncated | Allow the existing two confirmation buttons to wrap rather than forcing them into one row. |
| Multiline notes/conversion shown as one line | Explicitly enable multiline input in both call sites. |
| Search filters lose matches after the global cap | Retain independent bounded results and complete counts per source filter during the same scan. |
| Contents navigates the wrong appended PDF | Observe the current page's asset and revision; resolve chapters by both asset ID and PDF page index. Never fall back to an unrelated notebook position. |
| Large-text editor page label clipped | Size the header from the scaled text metrics and use that height for toolbar placement and canvas clearance. |
| Split-divider labels clipped | Measure the existing button labels and reserve enough divider width for their icons and padding. |
| Search back arrow wrong in RTL | Use the existing RTL-aware BackButton. |

No schema migration or new network service is introduced by this commit. The earlier v49 audit commit on this branch has its own sync migration requirements, documented in `AUDIT-2-v49.md`.

## Validation

- Full repository host suite: **770 cases, 762 passed, 8 skipped, zero failures**.
- Expanded external UI cohort: **82 passed**, including export reachability, phone/tablet/RTL conflict choices, capped search, narrow split panes, enlarged text and normal notebook/page workflows.
- Final focused verification: **15 passed**, including the newly retained conflict regression, the other retained regressions, multiline component contracts and RTL navigation capture.
- Android lint: **zero errors, 209 warnings** (same warning count as the preceding audit). Native QA APK build passed with `:app:assembleNativeQa`.
- The external cohorts overlap the repository tests; their counts should not be added into a claimed single full-suite count.

The host UI fixtures disable native ink rendering. Multiline probes exercise the production field configuration, not an end-to-end PDF selection or handwriting-recognition pipeline. Real IME behavior, native PDF/ink interaction, palm rejection, pen pressure/tilt, thermal behavior and sustained frame timing still need Android-device acceptance.

Retained regressions cover source-filter completeness, mixed/deleted-page covers, asset-safe outline destinations, split headers at 840/1280 dp, short-window export, lazy-picker scrolling, and phone conflict-label readability.

## Device acceptance

Use a lower-memory tablet and a larger stylus tablet. Test portrait/landscape, system multitasking, 100–200% text, RTL, and both split directions. Open the actual keyboard in export and multiline dialogs. Scroll a large library, write/erase/select on dense pages, and zoom a long PDF while save/OCR/sync work runs. Compare frame duration, memory, GC pauses and pen latency with the same workload on the previous build.
