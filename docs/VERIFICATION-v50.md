# Inkloom v50 repair verification

The two reproduced sync defects are fixed in the existing native app. The code has passed host regressions, the unchanged original failure probes and a targeted Android native batch. **A signed APK has not been released**: the user's existing private signing workflow has not yet been identified, and original signing/backend configuration is not available locally. The only visible workflow is validation-only; signing-secret metadata access returns HTTP 403.

## Executed checks

The full source-matching host suite ran **796 cases: 788 passed, 8 existing skips, zero failures and zero errors**. The focused safety suite passed 134 cases without skips. The three unchanged external safe-contract probes that failed before these repairs now all pass. Focused cases overlap with the full suite and are not extra independent app test counts.

The isolated **Android 10 / API 29 x86_64 emulator** executed 11 native cases across six classes, all passing. Coverage includes the new real ink-surface confirmed click, drag suppression, consumed image-edit drag, and linked-audio seek without ink creation; historical database upgrade/recovery; synthetic native OCR; native two-PDF search routing; PDF export raster fidelity; and password-protected VIEW import with Activity recreation. These are synthetic QA tests, not physical-device or representative-language-corpus certification.

Optimized unsigned preview, isolated QA app and instrumentation APK assembly passed. Lint reports **0 errors, 0 fatals and 224 warnings**. Remaining warnings are retained in the lint evidence; the app is not described as warning-free. APK ZIP integrity, package/version and 16 KB ZIP alignment checks passed. Its unsigned signature status was explicitly verified; it must not be offered as an installable release.

## Repairs

Outgoing stroke deletion preserves per-layer identity/bytes until the versioned server RPC acknowledges it. Fingerprint recheck and queue/tombstone cleanup are atomic, so a later mutation survives an earlier response. Multi-layer conflict choice uses each row's proper CAS version and preserves unrelated pending rows. Empty derived recognition queues settle only after the deleted parent page is acknowledged.

Recovery uses one captured owner/token fence and verifies key/account identity through the history-write boundary. Protected writes and migrations are ownership-managed; key reads cannot upgrade read locks. Reload cannot publish a stale protected-session snapshot. Account transitions quarantine ambiguous tombstones durably, retain their recovery bytes, complete database changes before marking the new owner, and replay safely on restart or interrupted protected-key deletion.

The existing CI setup failure was traced to the pinned Android setup action requesting Google's removed legacy `tools` package. The workflow now explicitly requests `platform-tools`. This is a corrected input, not a claim that an unexecuted remote CI run passed.

## Exact tested identity

Base main commit: `34c80f8d208140eb16470a8f4479fcf60e03a0e2`. Runtime/build/test source fingerprint: `8aa3d3d439b903f0a19d7f45ac16dd2d647bf3f35ad16eb0bc80c3fac22b46e6`. Version code 50; database version 22. The complete file-by-file snapshot is retained with test evidence. All builds and native tests were checked against these source bytes. Documentation updates are outside the runtime fingerprint.

Unsigned inspection APK SHA-256: `b2d85a9ae474bc4b293060f48918b9cec5b61ae993a3cc01ba87a0bef213aece`. This hash identifies the internal inspection artifact only, not a delivered signed APK. Native QA uses its separate disposable test identity, never the installed-app signer.

## Remaining release gate

Supply the **repository/workflow name or link** for the existing private signing workflow. Do not send passwords in chat. That workflow must use the original appropriate signer/package, monotonically increasing version, existing Supabase URL and public/anon client key. A service-role/admin key must never enter the Android app.

Before delivery, verify the returned signed APK's certificate against the appropriate retained public certificate/previous installed APK using `apksigner`, check ZIP alignment, retain its exact R8 mapping and record SHA-256. An original-preview update and an owner-package release are different installation identities; signing one does not update the other. No new key, forced uninstall or data clear is an acceptable workaround.

No production notes/backend data were accessed and no migrations were deployed. No APK is published to a store. These tested changes remain locally preserved on main; no Git push is claimed by this report.
