# NotePad neutral theme — v37

The blue default theme has been replaced with a monochrome graphite design. Light mode uses white and soft grey surfaces with charcoal actions. Dark mode uses true charcoal surfaces, off-white text and neutral selections rather than blue-tinted slate. Buttons, focus rings, selected controls, theme previews and the launcher icon use the new palette. PDF selection affordances no longer use hardcoded blue.

An older wallpaper-derived accent is switched off once on this update so it cannot silently bring blue back. The chosen Light, Dark, System or Paper mode is retained. Wallpaper-derived colours remain available if explicitly re-enabled later. Existing notebook, subject and ink colours are user content and are not recoloured. The full feature set, current layouts, sync fixes, OCR and recording features are retained.

## Validation and installation

Version **0.18.2-ui4-neutral**, version code **37**, ARM64 only, **33.59 MiB**. It has the same app identity and signing certificate as v36 and can be installed as an update without intentionally clearing existing app data. Do not uninstall first.

The full regression suite and APK assembly succeeded: **268 passed**, **8 skipped**, **0 failed**. The new tests verify monochrome default surfaces/accents, text contrast, and the one-time wallpaper preference migration. A fresh lint scan was not run for this palette update. Native ink/PDF and authenticated multi-device sync still require physical-device validation.

No GitHub push was performed. No Supabase settings or data were changed.
