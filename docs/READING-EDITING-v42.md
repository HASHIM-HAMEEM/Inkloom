# Inkloom v42 — reading and editing preview

This local update addresses the supplied PDF scrolling, image manipulation, text-highlighting, tool-dock and mixed Arabic–English OCR reports. It retains the complete app feature set, the neutral/Paper themes, the v40 UI/audio fixes, and the v41 native drag/drop and selection work. Nothing from this pass has been pushed to GitHub, and the connected backend has not been changed.

## What changed

### PDF clarity while scrolling

Visible PDF pages request reading resolution even during movement, rather than switching to quarter-resolution renders and waiting for scrolling to settle. A cached sharp bitmap is not replaced by a later lower-resolution result. Visible pages have priority over bounded neighboring-page prefetch, while the decoded-page and composite caches remain capped at 48 MiB and 24 MiB respectively.

A low-resolution prefetched underlay can no longer be baked into a composite labeled with a sharp render width. The reader also no longer subtly scales every page when the current-page index changes, avoiding unnecessary resampling of text during scrolling. Preview compression is moved off the first-paint path.

These are production scheduling and cache changes—not a guarantee that an uncached native PDF raster can appear instantly. Cold-page rendering, extreme zoom, memory pressure and frame pacing still need hardware measurement.

### Image insertion and resizing

A newly inserted image enters object-edit mode automatically. Finger/pen input moves the selected image or resizes it using its corner handles rather than creating a pen stroke. The pen dock is temporarily hidden, and the image action bar says **Image · ink paused**. Use **Done editing image** (the check button), Back or Escape to leave object editing and resume the previous drawing tools.

The image action bar is constrained to the window width instead of forcing a 360dp bar onto a narrower phone. Existing image duplication, deletion and undo/redo behavior remains available. Native move/resize instrumentation is compiled; actual hardware interaction is not claimed as verified.

### Direct text selection and highlighting

The PDF reader now has **Select text to highlight**. On narrow screens it is in **More**; wider layouts also expose a direct control. In this mode, tap a word or drag with a finger/stylus to extend the selected range, then choose **Highlight** or **Underline**. Turn the mode off to return to ordinary one-finger reading. Normal long-hold selection remains available outside the explicit mode.

The selection uses PDF text geometry or OCR word boxes, preserving the opposite endpoint and existing RTL, rotation and grapheme constraints. A cold text-layer load uses the latest drag endpoint and never reuses a previous page's selection. A moved/canceled/held pen gesture cannot be rewritten as a simple tap into drawing. Native motion observation does not claim the pointer stream, and cancellation invalidates pending selection loads.

OCR-backed scans still provide word boxes rather than genuine per-character glyph boundaries. This does not claim Xiaomi-identical input behavior or finer OCR precision than the recognized geometry supplies.

### Minimize the writing tools

**Minimize writing tools** collapses the complete pen/tool dock, including its open popovers, instead of minimizing just a color/ink selector. **Show writing tools** restores it. The compact restore control is positioned inside the safe area for different dock edges, landscape and keyboard-sized windows. Navigation/bookmark/microphone controls remain reachable; the document title metadata is hidden in the collapsed state.

### Mixed Arabic–English OCR

Arabic recognition now uses independent Arabic and English passes with geometry-aware script competition. Confident English is no longer automatically discarded merely because the Arabic model returned overlapping Arabic-looking noise. Script-valid confidence evidence from a visual line helps retain genuine Arabic instead of isolated Latin hallucinations. Numbers, footnote/date tokens, single-letter English words and Latin transliteration with combining diacritics are retained. Urdu-specific routing remains unchanged.

The supplied page was processed offline from its original pixels, without re-viewing or publicly uploading it. The diagnostic merge retained 143 boxes: 26 Arabic, 104 Latin-word and 13 layout-only boxes. The English translation lines are more readable in this offline result, but the Arabic still contains incorrect words and misses the fifth verse; some footnote/year text is also absent. The OCR work is therefore an improvement in mixed-script handling, not a completed accuracy fix. These counts and confidence averages are **not accuracy measurements**. The page lacks a complete verified transcription, so no CER/WER or perfect-recognition claim is made. Desktop model/box comparison is not Android JNI validation.

Existing recognized pages are not silently overwritten on installation. Select the appropriate Arabic recognition language and explicitly rerun **Recognize** for the affected page/document to replace old OCR results. Calligraphy, small diacritics, damaged scans and difficult handwriting remain limitations.

## Install and validate safely

The v42 preview uses package `com.hashim.notepad.fullpreview`, version code `42`, version name `0.19.0-readingux1`, and the existing preview signing certificate. It is intended to update the v41 preview in place. **Do not uninstall the existing preview or clear its data.** Keep a notebook backup before testing a new preview.

The complete source archive excludes local configuration, private keys/passwords, user media, database files, APKs and build caches. The original supplied image/video and OCR diagnostic artifacts are not committed to Git.

The final delivery's `validation.json` records actual full-suite totals, source revision, artifact sizes/hashes and signing/alignment checks. Host regression and screenshot tests do not substitute for a real Nothing-phone/Xiaomi-tablet test. Native image input, stylus behavior and PDF scrolling performance remain device checks; existing PDF-dependent host fixture skips are disclosed in the validation totals.

## Final verified delivery

The final full host suite recorded **423 passed, 8 skipped, 0 failures and 0 errors** (431 test cases). The eight existing skips involve native-PDF host fixture limitations. Android image-gesture tests compiled but were not executed on a physical device. The ARM64 preview is **36.4 MB**, and its signer matches the v41 preview; 16 KiB ZIP alignment was verified. The final R8 mapping is retained for subsequent crash-report retracing.
