# Inkloom 0.20.0 — signed cloud release verification

## Delivered APK

**Inkloom 0.20.0 (52)** · **42.04 MiB** · Android 10+ · ARM64.

The launcher name is **Inkloom**. Application ID is `com.hashim.notepad.standalone`, with the same authorized signing certificate as the previously delivered new-key Inkloom phone APK. Install it as an update to that app; do not uninstall or clear existing notes. It does not update an older installation using the lost original preview signing key. No new signing key was created.

APK SHA-256: `06a8303fcccb8dca3f092e4154b9ed4e52506c820a237100c48969675c278fd5`.

Signer SHA-256: `f6d57cfde0e1722a0495dc8744bbead56b725db535748e357b51a6c1999274eb`.

The optimized, resource-shrunk release is not debuggable. Real verified public Supabase configuration is embedded; no admin/service-role key, password, account session or encryption key is packaged. ZIP integrity, v2 APK signature, 16 KB ZIP and native ELF load-segment alignment, ARM64-only packaging, and offline English/Arabic/Urdu model identities passed inspection. Corresponding R8 mapping is retained privately with build evidence.

## Repairs completed

- Auth sessions are validated and migrated durably before publication; corrupt protected records do not erase recoverable legacy bytes or fall back to plaintext.
- Signing out revokes only this session, not the user's other devices. Native Keystore persistence, process restoration and refresh were tested live.
- Email-confirmation routing validates the exact callback target, rejects duplicates/malformed tokens or expiry, handles query-form errors, clears consumed callback payloads and prevents silent owner replacement.
- Sync refuses malformed applied/conflict RPC responses instead of losing pending work or inventing a retained conflict.
- Account changes clear old-owner asset cloud paths, sync timestamps and passphrase-existence UI state, preserve local data and show queued work truthfully.
- The phone navigation drawer now reserves system navigation insets and keeps the full Settings touch target pinned. Compact landscape scrolls upper chrome instead of clipping account access; phone/landscape RTL large-font tests passed.
- Cloud packaging rejects encoded admin/service-role JWTs as well as plaintext secret-key forms. Signing preflight validates the actual private-key password and certificate; APK tooling accepts verified build-tools 37 output.

## Executed checks

| Gate | Actual result |
|---|---|
| Full host regressions | 821 total; 813 passed, 8 existing screenshot skips, zero failures/errors |
| Python release/signing tests | 12 passed; synthetic JKS/PKCS12 wrong/missing-password and public-key validation cases |
| Real account auth API | Sign-in, invalid-password rejection, same-owner refresh and authenticated capability passed; no existing notes read |
| Real native Android auth | Sign-in, encrypted Keystore at rest, manager reopen, process restart, refresh, durable local sign-out and fence invalidation passed |
| Two isolated clients, real backend | Production engine + Crypto; encrypted text/ink roundtrip, retry, CAS conflicts/keep-local, tombstones and ownership checks passed; exact synthetic IDs only |
| Private storage | Real encrypted streaming upload/download, authenticated decryption, wrong-key check, anon/foreign-owner denial and synthetic-object cleanup passed |
| Actual minified account UI | Real sign-in, full Settings touch target, existing-passphrase prompt, process restart/session restoration and local sign-out passed; no account key was unlocked/reset |
| Minified signed release UI | Installation/update, Library, new notebook, actual page-thumbnail to native editor, save-aware Back, restart persistence and no observed fatal/native-linkage errors passed on emulator |
| Build and lint | QA app/test compilation, signed cloudRelease assembly, lint passed; 227 warnings, zero errors |
| Independent source critic | No concrete source blocker found after targeted recovery |

The emulator-only release adds x86_64 for execution. Its DEX, assets and ARM64 libraries were compared byte-for-byte with the delivered phone APK. This does not substitute for a physical ARM64 phone test. Existing QA/phone packages and data were not uninstalled or cleared.

## Encryption and remaining limits

Sign in with your account, then enter the **existing sync encryption passphrase** to unlock cloud data. It is separate from the sign-in password. This run did not guess, reset or replace the account's existing encryption key/`device_keys` entry; the account screen checked only registry presence to display the existing-passphrase prompt. Because that passphrase was not supplied, the account's actual passphrase-unlock flow remains unverified; synthetic live engine/storage checks used an ephemeral QA key only. A forgotten passphrase cannot be recovered from the sign-in password.

A physical ARM64 phone/upgrade/IME/stylus/audio matrix, existing-account passphrase unlock, provider email delivery/Google sign-in, and store publication are not claimed. Eight old native-PDF screenshot fixtures remain skipped; 227 lint warnings remain. Advanced OCR perspective/dewarp and synchronized OCR-history proposals are not silently relabelled implemented. This is a tested signed, cloud-configured distribution build—not a zero-bug or universal production-certification guarantee.

Only labelled synthetic cloud records and one synthetic object were created and removed during live checks. No pre-existing private notes were read or changed. Test credentials, tokens, private keystores and private signing configuration remain outside Git and outside delivery artifacts.
