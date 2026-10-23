# NotePad v41 — native drag and precise PDF selection

Version code **41**, compatible preview version **0.19.0-nativeux1**. Full-feature source retained; no GitHub push or publication.

## Changes

### Native Android drag pickup and drop

Notebook and PDF cards now start a real Android drag session and use a lifted image of the actual card. The former pointer-owned drag loop and floating text box are removed. The original card dims during pickup, subjects highlight on hover, and moving to a subject remains transactional with Undo.

Hold recognition is explicit because the default source detector conflicted with the card's independent tap handler. The supported native source compatibility overload keeps Android's default card-copy shadow; it does not replace the platform transfer with a simulated drag. A short tap still opens the document, while holding/canceling does not accidentally open it. Mouse/stylus and touch behavior still need physical-device confirmation.

A stable root target receives native drag events and checks measured subject rectangles at release. This fixes double coordinate conversion and allows the subject shelf that appears after pickup to receive drops. Android determines interested native targets at drag start, so dynamically added cells are not relied on to join the session independently. Source recycling, rapid repeated drops, stale sessions, dropping outside subjects and dropping into the current subject are guarded. Back, leaving the library and backgrounding cancel Android's drag shadow as well as clearing application state.

The drag payload is app-private: no global drag flags, document URI, PDF bytes, file path or notebook title enter ClipData. This feature moves items between subjects inside the app; it is not cross-app file sharing.

### Circular New action

The phone library's extended New box is replaced by a **56-dp circular plus button**. Its accessible label is “New notebook,” and it opens the same exclusive Add to library panel. Existing import, new notebook and new subject commands remain available; there are no queued hidden panels.

### PDF selection and highlighting

Handle movement now uses the cached text geometry of the active selection rather than launching a fresh asynchronous lookup for every pointer movement. A shared generation token invalidates late lookup results after a new selection, page change, close or handle drag. The opposite endpoint stays fixed, including when one handle crosses it.

For PDFs with usable embedded text, endpoints follow glyph-cluster boundaries rather than repeatedly expanding whole words. Arabic right-to-left edges, surrogate pairs and combining marks remain atomic. Finger grab offset is preserved, so placing your finger on the handle bulb does not shift snapping below the text line.

The native Android magnifier appears only during handle adjustment. It follows the moving endpoint along the line, centers the perpendicular axis on the glyphs, handles rotated pages, and dismisses on release/cancel/disposal. Optional magnifier surface failures do not crash the reader.

Selection paint merges adjacent glyphs, not every rectangle on the same horizontal line: large column gaps remain unfilled. Saved highlight/underline quad round-trip regressions cover the retained boundaries.

**Important limit:** image-only/scanned PDFs still use OCR word rectangles, not invented character boxes. Poor OCR geometry can therefore still limit precision. The supplied screenshot alone cannot establish whether its original PDF has embedded text; the original PDF is needed to reproduce its exact boundaries.

## Signing setup

The previously approved production/upload key was reused and reverified, **not regenerated**. Local alias: `notepad-upload`. Public certificate SHA-256: `A4091C1626CB9B44E418A667FCA7DBDC503FE9A6090C9A992226B49C29AE3B84`. Certificate expiration: 9 March 2054.

The release APK and upload AAB use the owner key. The compatible preview retains the v40 development signer and package `com.hashim.notepad.fullpreview`, so it can update v40 without uninstalling or clearing notes. The owner-signed release is a separate installation/signing identity; do not uninstall a working preview to bypass an update mismatch.

`tools/verify-signing.py` verifies keystore/certificate identity, owner-signed APKs and preview signer continuity without printing passwords or generating keys. Only the public certificate is included in source and release archives. The private keystore/password backup remains separate and must be kept in access-controlled storage. No Play Console upload-key registration, app upload or publication was performed.

## Validation boundary

Final full host suite: **393 passed**, **8 skipped**, zero failures/errors (401 total). The skips are inherited native-PDF host fixture limitations, not passes. All new native drag, selection, lens and circular-button regressions ran. Signer, package identity and 16 KB ZIP-alignment verification passed for the produced APKs; hashes are recorded in delivery-summary.json.

New coverage includes actual framework DragEvents routed through the production ComposeView target tree, dynamically composed drop cells, non-zero coordinate offsets, one-time commit, invalid/canceled drops, long-press/tap coexistence, existing PDF move persistence, circular-button size, exclusive creation panels, RTL/surrogate/combining geometry, lifecycle tokens, disjoint columns, magnifier source coordinates and saved annotation quads.

The disposable software emulator did not reach usable framework readiness within the bounded check and was stopped. **No physical Nothing phone or Xiaomi/tablet verification is claimed.** Native drag-shadow smoothness, system magnifier placement, touch/stylus pickup and the original scanned PDF still require device checks. The earlier unresolved native Arabic OCR smoke result is not fixed by this UI pass; the owner-signed output remains a release candidate, not a fully validated production release.

## Quick check after updating the preview

1. Back up important notebooks, then install the compatible v41 APK over v40. Do not uninstall or clear application data.
2. Tap a notebook normally; it should open. Return to Library, hold the actual card, move the lifted copy onto a different subject, and release. Confirm the subject changed and Undo restores it. Check list/grid views and a tablet sidebar.
3. Repeat a drag but cancel with Back or release outside any subject. The notebook must stay in its old subject, with no ghost or old panel remaining.
4. Tap the circular plus, dismiss Add to library, open New subject and cancel, then return from Search to Library. No earlier panel should reappear.
5. In an embedded-text PDF, select text, adjust each endpoint slowly and cross them. Repeat on an Arabic page and with rotation/zoom. Only the requested range should change; the lens should follow the active endpoint.
6. Repeat on a scanned PDF. If OCR boundaries remain poor, provide the original PDF and identify the page/word range; do not treat OCR word boxes as character precision.

## References

- [Android native Compose drag and drop](https://developer.android.com/develop/ui/compose/touch-input/user-interactions/drag-and-drop)
- [Android text magnifier](https://developer.android.com/develop/ui/views/text-and-emoji/magnifier)
- [Android APK signing and upload keys](https://developer.android.com/studio/publish/app-signing)
