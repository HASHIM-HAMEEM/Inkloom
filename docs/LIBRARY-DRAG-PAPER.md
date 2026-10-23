# Plain library, drag-and-drop subjects and paper theme

## Visual cleanup

The library no longer uses subject-coloured binding stripes or yellow, green and brown preview-card fills. Grid, list, empty-notebook and action-sheet previews use consistent plain paper. Light and Dark libraries use white document previews; Paper/SEPIA uses one uniform ivory paper. Subject chips and tablet navigation are neutral rather than colour-coded decorations.

This is a presentation change. Existing stored paper colours, subject metadata, PDFs, typed text, ink, page rules/grid patterns and document files are not rewritten or deleted. A PDF's own coloured content is still its content and is not artificially whitened.

## Moving an item by dragging

Press and hold an imported PDF, file or notebook card, then drag it onto a subject chip. On an expanded tablet workspace, the subject rows in the sidebar are also destinations. A temporary subject shelf appears while dragging so destinations remain available even when the original header has scrolled away. Its explicit **No subject** destination removes the subject assignment; the normal **All** filter is not a move destination.

A floating document preview follows the finger, the original card dims, and a hovered destination is outlined. Release over the destination to save the new subject immediately. The success snackbar provides **Undo**. Card placement, pickup, hover and restore feedback use short, restrained animations. Moving towards the shelf's horizontal edges scrolls its subjects; hovering near the library's vertical edges scrolls the grid.

Releasing outside a destination, cancelling the touch, using Back, adding a second pointer or backgrounding the activity cancels the drag. A hold by itself must not open the notebook or the action menu. A move to the same subject is a no-op. Cards covered by the phone navigation drawer cannot be picked up through that drawer.

Drag ownership lives above the scrolling grid, so recycling the original card does not destroy an ongoing gesture. Moving updates the existing notebook's subject; it does not copy the PDF, recreate its pages or re-upload its asset. The notebook update and sync-journal entry are committed together in a local database transaction. Deleted destinations and deleted notebooks are rejected rather than partially updated or resurrected.

The existing menu/accessibility move action remains as an alternative; normal organisation no longer requires opening that menu. This release implements dragging **within NotePad's own library**, not OS-wide drag-and-drop from a separate file manager.

## Paper / sepia theme

Paper mode uses soft ivory surfaces, warm-charcoal ink and understated dividers instead of heavy brown panels or coloured accents. A cached tiled shader reuses the same deterministic paper-grain bitmap already used by the writing canvas and page-preview renderer. It is a subtle visual layer across Paper-mode content, not a large new image asset. Light and Dark modes do not receive the texture, and the texture is not baked into documents or exports.

## Validation boundary

The update includes pure drag-state checks, real SQLite PDF movement/persistence checks, phone and tablet touch-gesture tests, touch cancellation, Undo, paper-policy checks and production-screen host captures. Final test totals and APK integrity are recorded in the accompanying delivery validation file after the full suite and build finish.

Host screenshots use the actual app and local repository with sample data. The native ink canvas is disabled in the host fixture because its renderer is unavailable there; physical-device stylus/PDF behaviour and authenticated multi-device sync still need device checks. No live Supabase records or storage settings were changed for this UI work. No GitHub push was performed.
