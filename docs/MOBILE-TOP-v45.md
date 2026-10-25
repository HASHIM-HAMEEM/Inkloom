# Inkloom v45 — phone Library top spacing

This cumulative continuation retains the v44 PDF/typed-note hold-and-copy changes and corrects the excessive blank band above the Library header on phone windows. It does not redesign tablets, change typography, move the FAB/drop shelf, or modify data/sync/signing behavior.

## Cause and fix

The Library Scaffold already reserves the dynamic status-bar/cutout safe area in its content padding. The scroll-grid header then reserved `statusBarsPadding()` again. Expanded phones therefore started the heading after the outer safe area, grid top 4dp, a second status inset, and the existing LargeHeader top 12dp.

`LibraryHeader` now distinguishes actual phone windows (`screenWidthDp < 600`) from its broader drawer-backed visual header mode. It omits only the second header-level status-bar reservation below 600dp. At 600dp and above, the existing status-bar modifier and all layout branches remain unchanged. The surrounding Scaffold remains the safe-area owner on phones: no zeroed system insets, negative offset, hardcoded status-bar height, or removal of cutout protection was introduced.

Scaffold content padding, grid spacing/top/bottom padding, LargeHeader typography and 12dp row padding, CompactTopBar sizing, LibraryWideHeader, subject/drop targets, floating action button and navigation are unchanged. This also avoids mistaking drawer-backed medium windows for phones.

## Executed phone evidence

Five real-app host tests dispatch native status/navigation/display-cutout insets through the Compose View and render NotePadApp with isolated SQLite fixtures. Four coordinate checks failed before the fix by one status-bar inset and passed afterward. The fifth checks the drawer, actual mobile search query field/back control, FAB and notebook visibility.

| Case | Before | After | Expected |
| --- | --- | --- | --- |
| 411dp phone, 32dp status area, density 2.625 | Heading top 211px | 127px | 126px with 2px rounding tolerance |
| 411dp phone, 64dp cutout safe area | 295px | 211px | 210px with 2px rounding tolerance |
| 360dp phone list, density 2 | 160px | 96px | 96px |

The empty and populated phone layouts both pass. The heading now follows one native safe top plus the deliberate 16dp combined grid/header margin. Actual physical-device pixel movement depends on that device's insets; these values are simulated native-inset cases, not measurements of the supplied phone screenshot.

The new interaction fixture required merged clickable navigation semantics and the mobile query field instead of a tablet-only Search heading. Those corrections were test-only and did not change navigation product code. Deep header-collapse/physical drag behavior is unchanged in source, not claimed as directly proven by this new interaction case.

## Tablet evidence — scoped, not whole-screen equality

The regenerated light/dark tablet title/search/top-chrome, fixed sidebar navigation and Library section/sort/view control regions are exactly RGBA-pixel-identical to their v44 baselines. Whole screenshots are **not** pixel-identical: fixture folders created at tied times can appear in a different order, and native note-cover previews may complete loading between captures. Visual inspection confirms those content-state differences. They are not a claim that entire tablet screenshots match.

The comparison uses actual RGBA bytes and RGB difference bounds, not an alpha-only bounding-box test. Recorded regions at 2560x1600 are top chrome `(0,0,2560,190)`, fixed sidebar `(0,0,528,700)`, and section controls `(528,330,2560,445)`. Wider-window source behavior is unchanged.

## Validation and safe distribution

The final complete suite passed: 485 cases, 477 passed, 8 inherited native-reader fixture skips, zero failures/errors. This includes all five new phone cases and all 50 retained selection/copy cases. Optimized unsigned preview assembly and native QA instrumentation compilation passed; instrumentation was compiled, not executed on hardware. Exact responsive-case names and machine-readable results are in `v45-validation.json`. Historical v44 numbers are not v45 totals.

Local preview identity is unchanged: `com.hashim.notepad.fullpreview`, version code 45, version name `0.19.0-mobiletop1`. No compatible installable APK is delivered without the original private v43 preview signer. No replacement debug/owner/upload key may be used as an in-place update. Do not uninstall or clear existing notes to bypass a signer mismatch. No commits, remote push, backend migration, account action or live note operation was performed.

Physical phone/tablet/stylus/IME/magnifier/native-PDF performance and authenticated two-device sync remain device/configuration gates. Screenshots in the handoff are real host renders with test data, not an edited original screenshot or evidence from the user's physical device.
