# UI and audio bug-fix update — v40

This is a local-only update of the complete feature branch. No repository push or publication is authorized. The default neutral/paper themes and all document content remain unchanged.

## Library panels

The previous New/Import/New-subject counters remained nonzero across library remounts, so old commands could run again. A parent-owned one-shot mailbox now claims each action before it opens a panel or native file picker. Library sheets and dialogs occupy one exclusive modal slot; a child replaces its parent rather than hiding it underneath. Plain navigation clears outstanding commands and modal payloads. Phone drawer actions wait for the drawer to close and replace earlier pending actions.

The regression harness distinguishes actual dialog windows from hidden drawer labels. It exercises canceled creation, subject dialogs, repeated library navigation and return from Search on both phone and tablet window profiles. Native file-picker behavior is not represented as physically tested.

## Bookmarks

Toolbar shortcuts explicitly request the appropriate page-sidebar tab rather than sharing a generic toggle. The writing editor opens Bookmarks; the PDF reader opens Saved Marks. The list control opens Pages. Closing and reopening a shortcut does not inherit the previous Search tab. Existing page-bookmark persistence controls remain available.

Sidebar previews are compact rather than full-width tall pages, so bookmarked-page labels and tappable cards fit a phone sheet. Choosing a page from the phone sheet closes it before navigation. Tablet supporting panes retain their docked behavior.

## Closing side-by-side

Close and Back persist a deletion of the saved split relationship before entering the chosen single document. Split rows retain deletion timestamps as sync tombstones, and older cloud rows cannot reactivate a newer local closure. Closing a pair does not delete either notebook, PDF, page, or recording. Divider updates cannot revive a deleted relationship. Explicitly opening side-by-side again creates a new active relationship.

The local database upgrades from version 17 to 18 by adding a default-zero `split_pairs.deleted` column. The existing backend already supports that flag. Closed pairs are excluded from bundle partner expansion and export. Tests cover restart persistence, re-adding, replacement, stale remote rows, deletion serialization and backup closure.

## Recording

Microphone PCM reads are split to the actual capacity of each AAC input buffer, preserving sample boundaries, little-endian encoding and sample-clock timestamps. Runtime codec failures report a visible message and attempt a MediaRecorder compatibility path. Fallback filenames advance beyond existing continuous-capture segments, preserving completed audio. Intentional stop is handled as normal shutdown, and muxer packets respect non-zero codec output offsets. Notification permission is not treated as microphone permission.

These changes repair concrete source-level failure paths. They do not establish the exact cause of the reported Nothing-phone failure without its recorder diagnostics. The physical microphone, audible playback, screen-off operation and recorder fallback on Nothing A063/API35 still require device checks. The compatibility recorder can retain small rotation gaps; this update does not claim gapless fallback recording.

## Update and validation

Version: `0.19.0-bugfix1`, version code `40`. The optimized ARM64 preview uses the existing `com.hashim.notepad.fullpreview` identity and development signer so it can update the previously delivered preview without deleting its notes. It is not the owner-signed production package.

Final executed test totals, APK size and signature/alignment verification are recorded in the accompanying `BUGFIX-NOTES.md` delivery report. A preview should be delivered only after the complete host suite and APK assembly succeed. Existing native-PDF host skips and the earlier unresolved native Arabic OCR smoke test are not claimed as resolved by this update.
