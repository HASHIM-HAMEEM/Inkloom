# Inkloom v44 — hold, select and copy

This local continuation starts from private Inkloom main `7c28a82f1ad50d97afceba0f7cf5bc4bc41f7499`. It improves PDF text selection/copy and typed note text selection/copy; it is not an undo/redo or notebook duplication redesign. The existing v41–v43 app modules, data identifiers, neutral/Paper themes, annotation tools, native ink, audio, Settings and subject-management behavior are retained.

## PDF text

Hold a word, then drag to extend the selected text. Existing adjustable endpoints and the native magnifier remain available. Selection continues to use real PDF geometry or OCR word boxes; it does not invent character geometry for scans. Reading movement before the hold must remain ordinary scrolling, and canceled stylus gestures must not enter writing mode.

Copy is the primary visible selection action instead of being hidden after mark colors and annotation actions. Copy and Close remain fixed on tablets while secondary actions scroll. On compact screens, More selection actions retains Highlight, Underline, Strike, Add note, Search selection, mark colors and Delete mark. The reader More menu also offers Select page text, which creates a new page-text selection without modifying any saved mark. Empty text cannot be copied, and no recognized text is silently rewritten.

Cold text-layer loading retains the user's latest endpoint after a normal release, but a new press/tap, cancellation or page identity change invalidates old work. A released selection cannot reappear after the user has moved on to another tap. Consumed selection-handle presses are excluded from the page detector, so their separate drag token is preserved.

PDF copying preserves the selected Unicode string exactly, including Arabic, mixed scripts, emoji, combining characters and line breaks. This removes the former NFC rewrite from the clipboard path only; it does not alter stored PDF text or annotations. Android 13 and later provide the system clipboard confirmation; older versions receive app feedback without duplicating the newer system notification.

## Typed note text

Use the existing Text tool to tap a typed block and open Edit text. The field retains native Android/Compose long-press selection, draggable handles, keyboard/IME input and native Cut/Copy/Paste. This pass does not introduce universal long-hold interception on the handwriting canvas, where it could steal drawing input.

Select all is now explicit. Copy uses the current selected range; when there is no selection, the action is clearly labelled Copy all. Reversed selections are handled correctly, copied text is not trimmed or normalized, and copying never edits or saves the draft. The field is genuinely multiline and uses content-based text direction. Save keeps its existing validation and Save-time trim; Cancel and Delete retain their existing behavior.

## Local version and update safety

Local version code is 44; preview version is `0.19.0-holdcopy1`, with the unchanged package `com.hashim.notepad.fullpreview`. The signing configuration is unchanged, but this new environment does not have the original private v43 preview key. A newly sandbox-signed APK must not be presented as a compatible update to the installed v43 app. Do not uninstall or clear notes to bypass a signer mismatch. Obtain the original compatible preview signer by authorized private transfer before delivering an in-place update. The existing production/upload key must not be regenerated.

Native QA remains the isolated `com.hashim.notepad.nativeqa` variant. Local Supabase client configuration is not supplied by the source handoff; no live backend migrations, account actions, note inspection or data uploads are part of this work. No Git commit or push is authorized or performed.

## Validation record

Executed on 24 October 2026, using the project's declared dependencies and Gradle wrapper:

| Check | Result |
| --- | --- |
| Complete `:app:testNativeQaUnitTest` suite | 480 cases: 472 passed, 8 skipped, 0 failures, 0 errors |
| Selection/copy cases within the final complete suite | 50 passed, 0 failures/errors/skips |
| Optimized `:app:assemblePreview` | Passed, with a task-only **unsigned** inspection override |
| `:app:compileNativeQaAndroidTestKotlin` | Passed; compiled, not executed on a device |
| APK identity | `com.hashim.notepad.fullpreview`, version 44 / `0.19.0-holdcopy1`, arm64-v8a |
| APK integrity / 16 KB ZIP alignment | Passed; signature is absent by design |
| Git changes | Local only; no commit or push |

The eight skips remain native PDF reader screenshot fixtures, not passed tests. New runtime host tests exercise the actual production hold detector with native/Compose pointer input and verify scroll ownership, native cancellation, two-finger cancellation, endpoint release, a released cold load followed by a new tap, and child-handle ownership. They do not render a real native PDF reader end-to-end. The typed long-press test targets real glyph geometry and asserts the selected range and exact clipboard text; a test-only magnifier rendering shim avoids Robolectric's missing window Surface. Production native magnifier behavior is unchanged and its actual placement/rendering is not validated by that shim.

The first complete run exposed an inherited subject test timing failure before SQLite/Flow finished loading its tab. It passed in isolation; the test now waits for the observable subject tab before long-pressing instead of relying solely on virtual-frame settling. No subject-management product code was changed. Final complete regression passed after this test-only synchronization fix. Independent review approved the corrected stale-selection lifecycle.

See [machine-readable validation](v44-validation.json). The historical v43 total of 450 cases is not a v44 result. No compatible signed APK is delivered: unsigned build verification cannot prove signer continuity.

Physical Nothing/Xiaomi phone/tablet finger/stylus behavior, native PDF performance and authenticated two-device sync remain real-device gates; host tests and compilation do not prove them.

## Platform references

[Android Compose text selection](https://developer.android.com/develop/ui/compose/text/user-interactions) and [Android clipboard feedback](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste) informed the native-preserving selection and Android-version-specific confirmation behavior.
