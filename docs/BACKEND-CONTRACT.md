# Inkloom backend contract checklist

This document is source-derived from the Android client and `backend/supabase/migrations/0001_core.sql` through `0013_text_block_layout.sql`. It is not evidence that a live project currently satisfies the checklist. The parent release owner must run the checks against the configured project with a least-privileged synthetic test account.

Parent-owned metadata on 2026-10-30 confirms the configured project is healthy, Email auth is enabled, signup is enabled, email confirmation is required, `sync_capabilities()` returns `sync_convergence.v1`, and 0013's `font_size_pt`/`rotation_degrees` are present. The same bounded read listed `sync_version` only on `assets`, `notebooks`, `page_images`, `pages`, `recognition`, `stroke_batches`, and `text_blocks`; the other eight 0012 tables must be rechecked with `operations/verify_backend_contract.sql` before any cloud-ready claim. `h_pt` is intentionally not required and must not be added.

## Required metadata

- Project URL must be the configured Supabase project URL, and the Android build must contain only the public anon/publishable key. Never embed a service-role key.
- The twelve core tables from 0001/0003/0006 must exist with RLS: `notebooks`, `pages`, `stroke_batches`, `text_blocks`, `assets`, `recognition`, `device_keys`, `folders`, `tags`, `notebook_tags`, `page_images`, and `pdf_marks`.
- Audio tables from 0008 must exist with owner RLS: `split_pairs`, `recordings`, `ink_timestamps`, and `audio_markers`.
- Recovery/housekeeping tables from 0009/0010 must exist with their append-only/owner rules: `ink_history`, `audio_recording_references`, and `audio_storage_tombstones`.
- `assets` must be a private Storage bucket. Object names used by the client are owner-prefixed (`<auth.uid()>/<asset-id>` for ordinary assets and `<auth.uid()>/<recording-id>/<generation>` for audio). The owner policy and restrictive audio-delete guard must both be present.
- Every mutable table in 0012 must have non-null `sync_version`, a `(user_id, sync_version, id)` index, and the `stamp_sync_version` trigger. The `powersync` publication must include those 15 mutable tables. `ink_history` is intentionally immutable and is pulled separately by `captured_at,id`.
- `sync_capabilities()` must return exactly `sync_convergence.v1` to an authenticated caller. `sync_apply_row(text,jsonb,bigint)` must be executable by `authenticated` and not by `anon`.
- 0013 must expose non-null `text_blocks.font_size_pt` default 12 and `rotation_degrees` default 0; PostgREST schema cache must be reloaded after applying it.
- Parent-owner validation in 0012 must reject same-ID cross-account parent/child references. RLS ownership checks alone are not a substitute for these relationship checks.

`device_keys` is an intentional exception. `SyncManager` reads and writes it directly for account passphrase salt/check metadata using `on_conflict=device_id`; it is not in `SyncEngine.TABLES`, the 0012 CAS allowlist, or the `powersync` publication additions. Do not add it to convergence without a coordinated client change: doing so would be a protocol migration, not a safe metadata repair.

## Auth provider and redirect setup

The current client uses Supabase GoTrue email/password endpoints (`/auth/v1/signup`, `/auth/v1/token?grant_type=password`, refresh-token, user, and logout). Enable the Email provider and permit password sign-in. Decide whether email confirmation is required; if it is enabled, the confirmation response must return a session, not only a success message, after the user taps the link.

The client sends `redirect_to=notepad://auth-callback` for signup and resend. The Supabase Auth URL configuration must allow exactly that callback pattern for the native client (and any explicitly approved development callback separately). The Android manifest owns `notepad://auth-callback`; the app reads `access_token`, `refresh_token`, optional `expires_in`, and error fields from the URI fragment. Do not substitute a web URL without a coordinated Android callback change. Confirm the email template preserves the Supabase confirmation URL/session fragment. OAuth providers are not used by this client; enabling Google/GitHub does not make sign-in work and is not a release requirement.

Before release, verify a real synthetic account can sign in, reject invalid credentials, refresh, survive process restart, sign out, and complete the callback without exposing tokens in logs. The live metadata connector or a schema-only SQL check cannot prove these behaviors.

## Portable checks

1. In a disposable Supabase project or isolated clone, apply migrations 0001 through 0013 in order. Run `psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f backend/supabase/tests/isolated_schema_contract.sql`. The script performs metadata assertions and rolls back; it is not for production.
2. Against the same isolated project, export `INKLOOM_SUPABASE_URL`, `INKLOOM_ANON_KEY`, `INKLOOM_ACCESS_TOKEN`, and `INKLOOM_TEST_USER_ID` for a least-privileged test user. Run `backend/supabase/tests/postgrest_contract.sh`. It calls the real PostgREST RPC/REST APIs, inserts one synthetic notebook through the CAS RPC, verifies update and stale-conflict behavior, checks the owner returned by RLS, and deletes the synthetic row.
3. Separately exercise storage with one encrypted synthetic object under the test user's prefix: upload, download/hash-check, deny a foreign-prefix read/delete, then delete the test object. Do not use a service-role credential or a production note/object.
4. Separately exercise audio RPCs with a synthetic recording and audio asset manifest, checking registration, retention/lease predicates, object listing, release, and guarded deletion. The client deliberately performs the real Storage DELETE; SQL never deletes blobs directly.
5. Execute the two-client encrypted sync acceptance flow from `GOALS.md`: upload/download/retry/reconnect, concurrent updates/conflict retention, deletion convergence, owner separation, and wrong-passphrase rejection. Parent owns device/emulator/cloud execution; this proposal does not claim those tests ran.

## Migration decision

No additive production migration is proposed by this audit. The source already contains the required 0012 convergence and 0013 layout migrations, and the current client has explicit compatibility failures when those contracts are absent. A new migration would be unsafe without live metadata and exact payload review. If the isolated checks show a missing predecessor, apply the existing migrations in order; if they show a partial 0012/0013 state, stop and review the exact metadata rather than inventing a repair.

For a live project that truly lacks `sync_version` on any of the eight remaining mutable tables, the safe proposal is to review and rerun the existing `0012_sync_convergence.sql` transaction (or an exact, reviewed additive extraction of its missing-table loop) in staging first. Do not add `h_pt`, do not hand-edit only one column, and do not deploy while the parent-owner triggers, indexes, and RPC contract remain unverified.
