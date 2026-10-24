# Inkloom v43 — subject management and Settings preview

This local preview addresses subject deletion and consolidation of app settings. It retains the v42 reader, image-editing, direct-highlighting and minimized-tool-dock changes, and the existing Graphite/Paper design. No GitHub push or live backend migration is part of this work.

## Subject deletion

The subject chip now owns a single combined tap/long-hold handler, avoiding a clickable child consuming the parent's hold gesture. Hold a subject to open its actions. The selected subject also has an explicit **Manage subject** menu button, and sidebar subjects expose the same menu and long-hold action.

Both empty and populated subjects always require a confirmation before deletion. The dialog checks the contents before enabling Delete, states the notebook count, and explains what is retained. **Deleting a subject does not delete its notebooks, PDFs, pages, assets or recordings.** Its notebooks lose the subject assignment and remain accessible under **All**. No uninstall, database reset or content cleanup is used to fix the problem.

Deletion is transactional and idempotent. Repeated taps cannot start overlapping commits. Cancel remains available before deletion; while a commit runs, closing the confirmation is blocked. Failure is shown without pretending that deletion succeeded, and a failed attempt may be retried. The selected library filter is reset to All only after successful deletion or after observing that the folder no longer exists.

## Settings page

The **Settings gear replaces Appearance in the existing bottom navigation/sidebar slot**. Appearance and sync are no longer independent navigation destinations in the library drawer/sidebar. The Settings page contains the existing System/Light/Dark/Paper choices and optional wallpaper-color switch. **Sync & account** opens the existing account, encryption, synchronization and cloud-audio controls. Returning from that screen goes back to Settings.

Document settings, drawing tools and notebook-specific controls stay in their relevant document/editor screens; no working tools are removed merely to tidy the app navigation. The Settings layout is scrollable with safe-area padding and capped tablet content width.

## Clarification still needed

The phrase **“only and copy feature”** was ambiguous. A clarification was requested before changing undo/redo, text Copy, notebook duplication or drag/move behavior. This preview does not claim that an unspecified copy interaction has been repaired.

## Safe installation

This is the ARM64 **preview**, package `com.hashim.notepad.fullpreview`, version code `43`, version name `0.19.0-libraryux2`. It is intended to update the v42 preview with the same preview signing certificate. Keep a notebook backup before testing. **Do not uninstall the existing preview or clear its data.** A different owner-signed package is not the same installation as this preview.

## Verification boundaries

Focused regressions exercise actual Compose touch handlers, confirmation dialogs, Settings routing and the real seeded SQLite repository. Persistence tests cover empty/populated folder deletion, reopening, idempotency, and retained pages/PDF assets/audio. Host screenshots show the production UI but do not prove real-device performance or native ink rendering. Physical Nothing-phone/tablet/stylus and authenticated two-device sync testing are not claimed.

The final complete host suite recorded **442 passed, 8 skipped, 0 failures and 0 errors** (450 test cases). The eight native-PDF host-fixture skips remain disclosed. `assemblePreview` and `compileNativeQaAndroidTestKotlin` completed successfully. Preview signer continuity and 16 KiB ZIP alignment are checked during packaging. Private signing files, local configuration, user media, databases and build caches are excluded from the complete source archive.
