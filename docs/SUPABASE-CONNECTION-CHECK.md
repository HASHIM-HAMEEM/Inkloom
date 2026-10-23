# Supabase connection check

Checked through the newly enabled Supabase connector on 22 October 2026. All backend operations in this pass were read-only; no migration, row update, deletion, storage upload or account creation was performed.

## Connected project

- Project name: `scnz313's Project`.
- Project reference: `ohbvusdvqvneikzuulqw`.
- API URL: `https://ohbvusdvqvneikzuulqw.supabase.co`.
- Provider status returned: `ACTIVE_HEALTHY`.
- This is the sole project returned by the connected account and its schema matches the notepad app's domain.

## Metadata findings

All twelve public tables are present and have RLS enabled: `notebooks`, `pages`, `stroke_batches`, `text_blocks`, `assets`, `recognition`, `device_keys`, `folders`, `tags`, `notebook_tags`, `page_images`, and `pdf_marks`. Ownership policies use `auth.uid() = user_id` for reads/writes. The `assets` storage bucket is private, with an ownership policy checking the user-ID path prefix.

Schema metadata includes the full branch's page bookmark/rotation, folder/tag/image, study-library metadata, PDF-mark, text color/rotation, and device key/salt/check fields. No missing core feature table was established. The provider's migration-history endpoint returned an empty list despite existing tables; this does not prove migrations were never run or that the live schema is missing. The schema itself, not that history list, is the compatibility evidence.

No note text, encrypted content, passphrases, user passwords, or private keys were queried. Column names/types and access-policy expressions were inspected, not note contents.

## Android configuration

The connector authorizes Manus management access; it does not automatically configure or sign the Android application into a user's account. The verified project URL and enabled **legacy public anon key** are stored in ignored `local.properties` for native client compatibility. No service-role/admin key is retrieved or included. This local file is excluded from the delivered source archive. Rebuild the preview after configuring the client.

Users must still sign in through the app and unlock their existing encryption passphrase for authenticated cross-device sync. A metadata/API check is not a signed-in round-trip test, and no test user or live notes were created.

Client-side sync issues being addressed separately: composite timestamp/ID pull pagination and failing safely on corrupted encrypted content. Backend policies/schema are not changed by those client patches. Live two-device sync and passphrase checks remain an acceptance gate.
