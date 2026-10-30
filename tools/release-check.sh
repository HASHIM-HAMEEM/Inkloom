#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_FILE="$ROOT/app/build.gradle.kts"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
SLOT_GRADLE="${GRADLE_SLOT:-}"
SKIP_BUILD="${SKIP_BUILD:-1}"
REQUIRE_RELEASE_SIGNING="${REQUIRE_RELEASE_SIGNING:-0}"
REQUIRE_CLOUD_CONFIG="${REQUIRE_CLOUD_CONFIG:-1}"
REQUIRE_CLOUD_SIGNING="${REQUIRE_CLOUD_SIGNING:-1}"

fail() { echo "release-check: $*" >&2; exit 1; }
pass() { echo "release-check: $*"; }

[[ -f "$BUILD_FILE" ]] || fail "missing app/build.gradle.kts"
[[ -f "$MANIFEST" ]] || fail "missing AndroidManifest.xml"
[[ -f "$ROOT/tools/release_config.py" ]] || fail "missing release configuration validator"
command -v python3 >/dev/null || fail "python3 is required for release checks"
if [[ "$SKIP_BUILD" != 1 ]]; then
    if [[ -n "$SLOT_GRADLE" ]]; then
        [[ -x "$SLOT_GRADLE" ]] || fail "configured GRADLE_SLOT is not executable: $SLOT_GRADLE"
    else
        [[ -x "$ROOT/gradlew" ]] || fail "missing executable repository Gradle wrapper"
        command -v java >/dev/null || fail "Java is required for a build"
    fi
fi

python3 - "$MANIFEST" "$ROOT/app/src/main/res/xml/backup_rules.xml" "$ROOT/app/src/main/res/xml/backup_rules_legacy.xml" <<'PY'
import sys
import xml.etree.ElementTree as ET
for path in sys.argv[1:]:
    ET.parse(path)
manifest = ET.parse(sys.argv[1]).getroot()
app = next((node for node in manifest if node.tag.endswith("application")), None)
if app is None:
    raise SystemExit("manifest has no application element")
ns = "{http://schemas.android.com/apk/res/android}"
for key in ("allowBackup", "fullBackupContent", "dataExtractionRules"):
    if app.get(ns + key) is None:
        raise SystemExit(f"manifest missing android:{key}")
PY
pass "manifest and backup XML parse successfully"

version_code="$(sed -nE 's/^[[:space:]]*versionCode = ([0-9]+).*/\1/p' "$BUILD_FILE" | head -1)"
[[ -n "$version_code" ]] || fail "numeric versionCode is missing"
(( version_code > 51 )) || fail "versionCode must be greater than 51"
grep -q 'isMinifyEnabled = true' "$BUILD_FILE" || fail "release minification is not enabled"
grep -q 'isShrinkResources = true' "$BUILD_FILE" || fail "release resource shrinking is not enabled"
grep -q 'create("cloudRelease")' "$BUILD_FILE" || fail "isolated cloudRelease variant is missing"
python3 - "$BUILD_FILE" <<'PY'
import sys
text = open(sys.argv[1], encoding="utf-8").read()
start = text.index('create("cloudRelease")')
block = text[start:]
if "isMinifyEnabled = true" not in block or "isShrinkResources = true" not in block:
    raise SystemExit("cloudRelease must be minified and shrink resources")
if "isDebuggable = false" not in block:
    raise SystemExit("cloudRelease must explicitly disable debugging")
if 'applicationIdSuffix = ".standalone"' not in block:
    raise SystemExit("cloudRelease package suffix is not .standalone")
if 'resValue("string", "app_name", "Inkloom")' not in block:
    raise SystemExit("cloudRelease launcher label is not Inkloom")
if 'ndk { abiFilters += listOf("arm64-v8a") }' not in block or "x86_64" in block:
    raise SystemExit("cloudRelease must be ARM64-only")
if 'standaloneV1Release' not in block or 'signingConfigs.getByName("debug")' in block:
    raise SystemExit("cloudRelease must use only the dedicated standalone-v1 signer")
PY
if grep -Eiq 'buildConfigField.*(service_role|sb_secret_|anonPublic)' "$BUILD_FILE"; then
    fail "admin, secret, or placeholder Supabase credentials appear in Android build configuration"
fi
if grep -Eq 'applicationId[[:space:]]*=[[:space:]]*"com\.hashim\.notepad\.standalone"' "$BUILD_FILE"; then
    fail "legacy base applicationId was overwritten; keep standalone identity isolated"
fi
if ! grep -q 'applicationId = "com.hashim.notepad"' "$BUILD_FILE"; then
    fail "legacy applicationId is no longer preserved"
fi
if ! grep -q 'testBuildType = "nativeQa"' "$BUILD_FILE" || ! grep -q 'applicationIdSuffix = ".nativeqa"' "$BUILD_FILE"; then
    fail "nativeQa identity isolation is missing"
fi
pass "cloud variant identity, version, ARM64, minification, and credential guardrails are present"

if [[ "$REQUIRE_CLOUD_CONFIG" == 1 ]]; then
    python3 "$ROOT/tools/release_config.py" --root "$ROOT" --require
else
    python3 "$ROOT/tools/release_config.py" --root "$ROOT"
fi

if [[ "$REQUIRE_CLOUD_SIGNING" == 1 ]]; then
    python3 "$ROOT/tools/verify-signing.py" --standalone-v1-keystore-check
fi

props="${NOTEPAD_RELEASE_SIGNING_PROPERTIES:-$ROOT/keystore.properties}"
configured=0
if [[ -f "$props" ]]; then
    store_file="$(awk -F= '$1 == "storeFile" { sub(/^ /, "", $2); print $2; exit }' "$props")"
    store_password="$(awk -F= '$1 == "storePassword" { print $2; exit }' "$props")"
    key_alias="$(awk -F= '$1 == "keyAlias" { print $2; exit }' "$props")"
    key_password="$(awk -F= '$1 == "keyPassword" { print $2; exit }' "$props")"
    [[ -n "$store_file" && -n "$store_password" && -n "$key_alias" && -n "$key_password" ]] && [[ -f "$ROOT/$store_file" || -f "$store_file" ]] && configured=1
elif [[ -n "${NOTEPAD_RELEASE_STORE_FILE:-}" && -n "${NOTEPAD_RELEASE_STORE_PASSWORD:-}" && -n "${NOTEPAD_RELEASE_KEY_ALIAS:-}" && -n "${NOTEPAD_RELEASE_KEY_PASSWORD:-}" ]]; then
    [[ -f "${NOTEPAD_RELEASE_STORE_FILE}" ]] && configured=1
fi
if (( configured )); then
    pass "legacy owner release signing inputs are present (secrets not printed)"
    python3 "$ROOT/tools/verify-signing.py" --keystore-check
elif [[ "$REQUIRE_RELEASE_SIGNING" == 1 ]]; then
    fail "legacy owner release signing is required but no complete keystore configuration was found"
else
    pass "legacy owner release signing is absent; legacy output is not a delivery artifact"
fi

if [[ "$SKIP_BUILD" != 1 ]]; then
    # Preview remains a development compatibility artifact; cloudRelease is the only delivery build.
    build_args=(-I "$ROOT/tools/unsigned-inspection.init.gradle" :app:assemblePreview :app:assembleCloudRelease)
    if [[ -n "$SLOT_GRADLE" ]]; then
        "$SLOT_GRADLE" "$ROOT" "${build_args[@]}"
    else
        (cd "$ROOT" && ./gradlew --console=plain "${build_args[@]}")
    fi
fi

check_apk() {
    local variant="$1" expected_package="$2" expected_code="$3" required="$4" expected_label="$5"
    local apk
    apk="$(find "$ROOT/app/build/outputs/apk/$variant" -type f -name '*.apk' -print -quit 2>/dev/null || true)"
    if [[ -z "$apk" ]]; then
        if [[ "$required" == 1 ]]; then
            fail "$variant delivery APK was not produced"
        fi
        pass "$variant artifact identity deferred (no APK output found)"
        return
    fi
    command -v aapt2 >/dev/null || fail "aapt2 is required for APK identity checks"
    local badging
    badging="$(aapt2 dump badging "$apk")"
    grep -q "package: name='$expected_package'" <<<"$badging" || fail "$variant package identity is not $expected_package"
    grep -q "versionCode='$expected_code'" <<<"$badging" || fail "$variant version code is not $expected_code"
    grep -q "application-label:'$expected_label'" <<<"$badging" || fail "$variant launcher label is not $expected_label"
    grep -q "native-code: 'arm64-v8a'" <<<"$badging" || fail "$variant is not ARM64"
    pass "$variant APK identity matches $expected_package/$expected_code/$expected_label"
    if [[ "$variant" == "cloudRelease" && "$REQUIRE_CLOUD_SIGNING" == 1 ]]; then
        python3 "$ROOT/tools/verify-signing.py" --cloud-apk "$apk"
    fi
}

if [[ "$SKIP_BUILD" != 1 ]]; then
    check_apk preview com.hashim.notepad.fullpreview "$version_code" 1 "NotePad Full Preview"
    check_apk cloudRelease com.hashim.notepad.standalone "$version_code" 1 "Inkloom"
else
    pass "APK identity and signer checks are pending the authorized signed ARM64 phone build"
fi
pass "legacy release/preview/nativeQa identities remain separate from cloudRelease"
