# Cloud phone release contract

This proposal adds the `cloudRelease` build type without changing the historical `release`, `preview`, `releaseTest`, or `nativeQa` identities. The delivery APK must be built from `:app:assembleCloudRelease` and must report:

- application ID `com.hashim.notepad.standalone`;
- launcher name **Inkloom**;
- version code **52** (greater than the prior 51 line);
- ARM64 (`arm64-v8a`) only;
- minified and resource-shrunk, with debugging disabled; and
- the existing standalone-v1 certificate, not a generated key or any preview/native-QA certificate.

The historical `docs/signing/upload-certificate.pem` is not replaced. The cloud signer verifier requires a separate public certificate at `docs/signing/standalone-v1-certificate.pem`, or at the path supplied by `INKLOOM_STANDALONE_V1_PUBLIC_CERT`. That PEM is a public input only and must have SHA-256 fingerprint:

```text
f6d57cfde0e1722a0495dc8744bbead56b725db535748e357b51a6c1999274eb
```

Do not add the private key, keystore, password, or exported private-key material to Git. The secure build environment supplies one of these equivalent configurations, with environment variables taking precedence over the ignored properties file:

```text
INKLOOM_STANDALONE_V1_SIGNING_PROPERTIES=/secure/path/standalone-v1-keystore.properties
# or the four fields directly:
INKLOOM_STANDALONE_V1_STORE_FILE=/secure/path/standalone-v1.jks
INKLOOM_STANDALONE_V1_STORE_PASSWORD=(out of band)
INKLOOM_STANDALONE_V1_KEY_ALIAS=(out of band)
INKLOOM_STANDALONE_V1_KEY_PASSWORD=(out of band)
```

The ignored properties file, when used, contains only `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`. The verifier compares the configured alias certificate to the supplied public PEM and stops on any mismatch; it never creates a key or uploads an APK.

Cloud client configuration is public client configuration, not an admin credential. `SUPABASE_URL` and `SUPABASE_ANON_KEY` may be supplied by the secure build environment or `local.properties` (`supabase.url` and `supabase.anonKey`); the environment wins. The URL must be HTTPS, have a host, contain no credentials/query/fragment, and not target localhost. The key must be a legacy `eyJ...` anon JWT or an `sb_publishable_...` key. Empty values, the old `anonPublic` placeholder, `service_role`, and `sb_secret_` credentials are rejected. No service-role/admin token is accepted or embedded.

`SKIP_BUILD=1 ./tools/release-check.sh` performs static/config checks but intentionally remains blocked unless the real public cloud configuration, standalone-v1 PEM, and secure signer inputs are present. With authorized inputs, `SKIP_BUILD=0 ./tools/release-check.sh` builds preview plus `cloudRelease`, checks package/version/label/ABI, and verifies the APK signer. The release checker does not claim sign-in, sync, backend schema, or phone behavior.

## Required live evidence before delivery

The parent release track must still execute the real production-client checks with synthetic isolated test accounts and no production note data: successful and invalid sign-in, refresh, process restart, callback, protected storage, sign-out, two-client encrypted upload/download/retry/reconnect, conflict/deletion/ownership/passphrase cases, backend metadata/RLS/storage/RPC contract, and a clean signed ARM64 phone install/upgrade smoke. Provider email is enabled and Google sign-in is disabled; a valid URL/key therefore enables the client but is not authentication proof. No release claim is complete from this source audit alone.
