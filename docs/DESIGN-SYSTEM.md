# NotePad — modern native UI design system

The complete Kotlin app uses a neutral, content-first design. The default interface is no longer sepia stationery with serif titles. It uses bundled Geist sans-serif type, graphite text, monochrome action colours, and consistent Lucide icons. Blue is not part of the default app theme. The optional Paper reading theme remains available; notebook paper and subject colours are user content and are not overwritten.

## Visual direction

Borrow useful organization, not proprietary branding. Samsung Notes provides a reference for quick creation, folder organization, search and reachable note actions. Goodnotes provides a reference for handwriting and PDF work in a tablet workspace. NotePad keeps its own identity and the existing full feature set. [1] [2]

Avoid oversized serif headings, beige/brown as the default app chrome, ornamental gradients, glass effects, cryptographic-looking dashboards, stacked floating bars with heavy shadows, and unlabeled collections of indistinguishable icons. The actual note content should be the most expressive part of the screen.

## Colour and typography

Every screen reads `NotePadTheme.tokens`. `bg` is the window canvas; `surface` is a card, sheet or dialog; `surface2` and `surface3` are muted and pressed fills; `border` and `borderStrong` are outlines. `ink`, `ink2` and `ink3` identify primary text, supporting text and metadata. Default Light uses white, soft grey and graphite. Default Dark uses true charcoal surfaces and neutral light labels, not blue-tinted slate.

`accent` and `onAccent` identify a primary action. `accentSoft` and `accentInk` identify a selected tool or destination without filling the whole screen with colour. Status colours are reserved for real success, warning and error states. Do not show “Up to date” before a completed sync or while changes are pending. Optional wallpaper colour uses Android's dynamic palette.

The default Light and Dark primary, supporting and metadata text, action labels and selected labels have focused contrast regression checks. Those checks do not certify every state or wallpaper-derived palette.

All interface titles, labels and body text use Geist. Larger headings are 28–36 sp, smaller section and dialog headings 20–24 sp. Arabic-script titles use bundled Noto Naskh Arabic and do not require a downloadable font provider. Existing serif helper names are compatibility aliases to the sans family. User document typography remains separate from interface typography.

## Components

Use shared controls in `Components.kt`, `Inputs.kt`, `Overlays.kt` and `Layouts.kt`. Public component signatures remain compatible with existing feature screens.

Buttons use 12 dp corners and practical 48 dp minimum height. A floating primary action uses an 18 dp rounded rectangle. Tool and icon selections use a small rounded highlight rather than identical circles everywhere. Search and text fields use 14 dp corners and a neutral contrasting focus outline. Selected subject/filter chips use a grey accent fill and outline. Segmented selectors use a compact rounded track.

Switches keep a compact visual track inside a 52 × 48 dp interaction area. Checkbox and radio controls use 48 dp targets when they handle their own taps; decorative indicators inside an already interactive row remain compact. Dense writing controls can retain 44 dp targets to fit narrow phones. Every icon-only action needs a meaningful accessibility label and a genuine selected/disabled state.

Dialogs use 24 dp corners, restrained elevation and wrapping footer actions. Sheets have a clear heading and a visible close control when a shared title is provided. Theme selection shows clickable Light, Dark, System and Paper workspace previews, using the real palettes. Menus and the default floating chrome have much lighter shadows than the earlier design.

## Adaptive workspace

Adapt to available width rather than a device name. Phone libraries retain a compact header, search, horizontally scrollable filters and a two-column grid or a list. Medium windows retain visible drawer navigation rather than falling between the phone and tablet navigation cases. Expanded library workspaces use the sidebar and a responsive grid.

Document cards retain actual first-page previews, titles, page counts, update times, subject accents and overflow menus. Imported-file indicators come from real document metadata. Full-card opening, reading position, folder filtering, tags, sort, list/grid, creation and all existing import/export actions remain wired to the production repository.

The editor keeps the writing dock separate from its title bar. A TOP-docked tablet toolbar reserves the header's height plus a small gap; a pure layout policy clamps every docking edge. Drag-to-edge behavior and ink coordinate transforms remain intact. The previous default tablet toolbar was hidden behind the title bar; the corrected toolbar is tested for visible core tool actions.

Page browsing has compact headers, page-number and bookmark badges, and flatter previews. Reader and compact split-view action groups can scroll when space is limited. Split actions are labeled, and directional back/forward affordances respect RTL where updated.

## Motion

Shared micro-interactions remain short and consistent. Press feedback is subtle; selected fills and segmented indicators animate. Screen navigation uses a bounded 24 dp logical-direction slide with a fade, rather than stretching an entire screen and its buttons from a notebook thumbnail. Page navigation keeps existing stable content keys so the editor is not recreated merely because its page changes. The Android animation-scale preference remains applicable to Compose animations.

## Validation and preservation

Use real production-screen tests in `app/src/test/java/com/hashim/notepad/ui/shots`, with the actual seeded SQLite repository. Do not add preview-only mock screens and claim they are implemented. Phone, small-phone, tablet, dark, landscape, RTL and enlarged-font checks cover different parts of the interface; add assertions for feature reachability as well as screenshots.

The host harness disables the native Ink view and cannot reliably render PDFium. Editor screenshots prove the production chrome, not handwriting latency or rendered ink. PDF-dependent host cases may skip with their existing fixture reason. Physical-device tests remain necessary for pen latency, PDF rendering, keyboard insets, long audio recording and authenticated two-device sync.

The redesign does not change Supabase policies or user data. Keep sync, audio segmentation, encryption, OCR routing and the earlier crash repair intact. Work remains local until the user explicitly authorizes a push to a chosen repository.

## References

[1]: https://www.samsung.com/us/support/answer/ANS10001384/ "Samsung Notes features, organization and settings"
[2]: https://www.goodnotes.com/android "Goodnotes Android handwriting and PDF workspace"
