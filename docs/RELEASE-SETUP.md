# Release setup

The historical `release`, `preview`, `releaseTest`, and `nativeQa` identities remain preserved. Cloud delivery uses the separate `cloudRelease` variant documented in [RELEASE-CLOUD.md](RELEASE-CLOUD.md): package `com.hashim.notepad.standalone`, launcher name **Inkloom**, version code 52, ARM64 only, and the separately supplied standalone-v1 public certificate. Do not use an unsigned legacy `release` APK as the cloud delivery artifact.

## Build variants

- `preview` uses the existing debug certificate, keeps the `.fullpreview` application-id suffix, and is version code **41** with version suffix `-nativeux1`.
- `releaseTest` uses the existing debug certificate and `.fullpreview` suffix so installs remain compatible with the v38 preview line. It is intentionally not minified.
- `nativeQa` is the isolated instrumentation target. It uses the debug certificate, `.nativeqa` application-id suffix, both `arm64-v8a` and `x86_64`, and launcher label **NotePad QA**. It is the `android.testBuildType`, so native tests never target the current `.fullpreview` install or clear its data.
- `release` enables R8 minification and resource shrinking. It is **never** assigned the debug signing configuration. With no owner keystore configured, Gradle can produce an explicitly unsigned release artifact for inspection, but that artifact is not uploadable or installable as an update.

The owner-approved standalone-v1 key was generated once outside the repository and is reused for the cloud phone release. Nothing has been uploaded or published. Google Play's signing guidance explains that future updates require the correct signing identity and that private keys must be kept secure [1].

The historical public certificate remains at `docs/signing/upload-certificate.pem` and is not overwritten. The standalone-v1 public PEM is a separate required input; its authorized SHA-256 is `f6d57cfde0e1722a0495dc8744bbead56b725db535748e357b51a6c1999274eb`. Both preview and cloud builds must be verified against their respective expected signers before delivery.

This is local Gradle signing setup only: no Play Console application or upload-key registration was performed. Under Play App Signing, the upload key authenticates uploads; Google's app signing key signs store-delivered APKs. For local APK distribution, this owner key signs the APK directly. Do not overwrite or replace it casually. Do not uninstall an existing app to bypass a signer mismatch: a development-signed preview and an owner-signed release are different install/update identities even if the application features match. Keep the compatible preview for existing notes and use full backups for any intentional migration.

## Owner signing configuration

Keep the keystore and all passwords outside Git. The ignored `keystore.properties` file may contain:

```properties
storeFile=/absolute/path/to/owner-release-upload-or-signing-key.jks
storePassword=provided-out-of-band
keyAlias=provided-out-of-band
keyPassword=provided-out-of-band
```

Alternatively set these environment variables in the build environment:

- `NOTEPAD_RELEASE_STORE_FILE`
- `NOTEPAD_RELEASE_STORE_PASSWORD`
- `NOTEPAD_RELEASE_KEY_ALIAS`
- `NOTEPAD_RELEASE_KEY_PASSWORD`

Set `NOTEPAD_RELEASE_SIGNING_PROPERTIES` if the historical owner properties file is stored outside the project. Environment values take precedence over the properties file. The build only creates `ownerRelease` when all four values are present and the keystore file exists. Otherwise `release` remains unsigned and logs that fact; `preview` and `releaseTest` continue to use debug signing for local compatibility. The separate cloud signer inputs and public PEM requirement are in [RELEASE-CLOUD.md](RELEASE-CLOUD.md).

Before an owner-signed build, verify the key identity with `keytool -list` in the owner's secure environment. Back up the keystore and recovery material in at least two access-controlled locations. Do not put passwords, private keys, or exported private-key material in this repository, a ticket, or a chat transcript. If Play App Signing is used, retain a secure backup of the upload key and follow the Play Console reset process if it is lost [1].

The historical public certificate is tracked at `docs/signing/upload-certificate.pem`; it contains no private key. `python3 tools/verify-signing.py --keystore-check` verifies the legacy configured alias against it without printing passwords. Cloud delivery uses `python3 tools/verify-signing.py --standalone-v1-keystore-check` and then `--cloud-apk app/build/outputs/apk/cloudRelease/app-cloudRelease.apk` with the separate standalone-v1 PEM. To check a preview update, use `--preview-apk app/build/outputs/apk/preview/app-preview.apk --previous-preview /path/to/previous-preview.apk`. The verifier never creates keys or performs uploads.

## Backup scope

`AndroidManifest.xml` points Android 12+ devices to `backup_rules.xml` and Android 11 and lower to `backup_rules_legacy.xml`. The rules retain the local `notepad.db`, original `files/assets` documents, `files/audio` recordings, and non-sensitive library/audio preferences. They exclude Supabase session tokens, encrypted PDF-password preference data bound to the Android Keystore, crash-loop diagnostics, sync/device state, temporary exports, and derived PDF-text cache. This is deliberately not a blanket backup disable: user-authored notes and original file bytes remain eligible for backup. Android documents that Android 12+ apps need data-extraction rules and a legacy ruleset for older devices [2].

Review these paths if storage names change. A system restore is not a substitute for the app's complete ZIP-bundle export/restore flow. Those bundle files are currently unencrypted and must be kept private, and restored cloud sessions are intentionally not supported.

## Local checks

From the repository root:

```bash
# Static checks; does not build or create a key.
SKIP_BUILD=1 ./tools/release-check.sh

# Build preview and the signed cloud phone release through the repository's shared Gradle slot.
SKIP_BUILD=0 ./tools/release-check.sh

# The checker already requires cloud config, the standalone-v1 PEM, and the standalone-v1 key.
```

The check script parses manifest and backup XML, verifies preview/releaseTest/nativeQa package identity expectations, checks release minification and resource shrinking, rejects an obvious debug-signing assignment to release, and uses `aapt2 dump badging` when APK outputs exist. It does not run an emulator or connected-device tests. No physical Android device was available for this track.

## References

[1]: https://developer.android.com/studio/publish/app-signing "Sign your app | Android Developers"
[2]: https://developer.android.com/identity/data/autobackup "Back up user data with Auto Backup | Android Developers"
[3]: https://developer.android.com/google/play/requirements/target-sdk "Meet Google Play's target API level requirement | Android Developers"
