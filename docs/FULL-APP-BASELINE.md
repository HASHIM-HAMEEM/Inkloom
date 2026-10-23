# Full-app baseline and local improvement policy

## Correct upstream source

Repository: https://github.com/HASHIM-HAMEEM/NOTEPAD

The feature-rich app is on branch **`devin/1791892515-xiaomi-pen-shelf`**, not `main`:

https://github.com/HASHIM-HAMEEM/NOTEPAD/tree/devin/1791892515-xiaomi-pen-shelf

Verified upstream HEAD: `489793ec2a9060e6473587d428cdf7124e65359a`, version **0.18.2** / version code 34. Git's branch comparison shows this branch is **104 commits ahead of main**, with no commits unique to main. Main remains `c10d4781b6f67873173bfaa0cbf6e33115afe853`, an older 0.2.0 app.

The earlier `0.3.0-ui-preview` APKs and source archives were based on main and are **not feature-complete representations of the user's app**. Disregard those APKs as a basis for feature acceptance. Their smaller size does not establish the size of this complete app. The earlier main-branch defect reports also must not be applied wholesale to this newer implementation; each issue is reviewed again against the correct source.

A fresh, non-shallow full clone includes both branches. The new local worktree/branch is `redesign/full-feature-local`, based directly on the feature-rich branch. The earlier main-based workspace is preserved separately, not copied over this one.

## Preserve every existing capability

Preserve the native ink/stylus engine; all pen/highlighter/ruler/shape/laser/tape modes; lasso/text/image operations and favorites; audio-linked recording/replay; folders/tags/continue/library import choices; all six page templates and page operations; PDF reader/selection/marks/outlines; persistent split view; offline OCR and handwriting conversion; multilingual search; editable bundle/PDF backup/export; and account/encryption/full-schema sync workflows.

Preserve the existing migrations, tests, Android instrumentation fixtures, offline OCR models and font license assets. Do not replace full screens with simplified main-branch versions. UI changes must keep existing callbacks/use cases intact. Add acceptance tests and a feature checklist before considering any module complete.

## First incremental changes

This pass starts with visible page-action buttons (retaining long press and reorder), selected-state accessibility semantics in existing controls/navigation, and PDF mark preservation when a page is deleted or duplicated. Other audit findings are planned follow-ups, not claims of completed fixes.

The optimized ARM64 preview and debug/test builds install separately as `com.hashim.notepad.fullpreview`, named **NotePad Full Preview**. They do not replace the original installed application. The normal release configuration retains the original application identity and all production dependencies.

```bash
# Complete branch unit-test variant is releaseTest, not debug.
./gradlew :app:assembleDebug :app:testReleaseTestUnitTest
# Optimized ARM64 full-feature preview.
./gradlew :app:assemblePreview
```

Build/test/runtime results are delivered separately; this baseline note does not claim they passed. Production signing and live Supabase configuration remain separate requirements. No Supabase credentials are fabricated or embedded from unrelated sandbox services.

## Git policy

**Do not commit or push to the original repository or any other destination unless the user explicitly instructs it.** No remote is changed or new destination repository created by this work. The user intends to select a different repository later.
