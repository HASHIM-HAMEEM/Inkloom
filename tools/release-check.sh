#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUILD_FILE="$ROOT/app/build.gradle.kts"
MANIFEST="$ROOT/app/src/main/AndroidManifest.xml"
SLOT_GRADLE="${GRADLE_SLOT:-}"
SKIP_BUILD="${SKIP_BUILD:-1}"
REQUIRE_RELEASE_SIGNING="${REQUIRE_RELEASE_SIGNING:-0}"

fail() { echo "release-check: $*" >&2; exit 1; }
pass() { echo "release-check: $*"; }

[[ -f "$BUILD_FILE" ]] || fail "missing app/build.gradle.kts"
[[ -f "$MANIFEST" ]] || fail "missing AndroidManifest.xml"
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

grep -q 'isMinifyEnabled = true' "$BUILD_FILE" || fail "release minification is not enabled"
grep -q 'isShrinkResources = true' "$BUILD_FILE" || fail "release resource shrinking is not enabled"
version_code="$(sed -nE 's/^[[:space:]]*versionCode = ([0-9]+).*/\1/p' "$BUILD_FILE" | head -1)"
[[ -n "$version_code" ]] || fail "numeric versionCode is missing"
grep -Eq 'versionNameSuffix = "-[a-zA-Z0-9]+"' "$BUILD_FILE" || fail "distinct preview/test version suffix is missing"
grep -q 'applicationIdSuffix = ".fullpreview"' "$BUILD_FILE" || fail "preview/releaseTest package suffix is missing"
grep -q 'signingConfig = signingConfigs.getByName("debug")' "$BUILD_FILE" || fail "preview/releaseTest debug signing compatibility is missing"
grep -q 'testBuildType = "nativeQa"' "$BUILD_FILE" || fail "nativeQa is not the instrumentation test build type"
grep -q 'applicationIdSuffix = ".nativeqa"' "$BUILD_FILE" || fail "nativeQa package isolation is missing"
grep -q 'resValue("string", "app_name", "NotePad QA")' "$BUILD_FILE" || fail "nativeQa launcher label is missing"
if grep -q 'release.*signingConfig.*debug\|signingConfig.*debug.*release' "$BUILD_FILE"; then
    fail "release appears to use the debug signing key"
fi
pass "variant identity, release minification, and debug-signing guardrails are present"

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
    pass "owner release signing inputs are present (secrets not printed)"
    python3 "$ROOT/tools/verify-signing.py" --keystore-check
elif [[ "$REQUIRE_RELEASE_SIGNING" == 1 ]]; then
    fail "owner release signing is required but no complete keystore configuration was found"
else
    pass "owner release signing is absent; release output must remain explicitly unsigned"
fi

if [[ "$SKIP_BUILD" != 1 ]]; then
    # Do not generate a replacement debug/preview key or publish a QA APK as an update.
    # Preview inspection is deliberately unsigned; owner release signing is independently gated.
    build_args=(-I "$ROOT/tools/unsigned-inspection.init.gradle" :app:assemblePreview :app:assembleRelease)
    if [[ -n "$SLOT_GRADLE" ]]; then
        "$SLOT_GRADLE" "$ROOT" "${build_args[@]}"
    else
        (cd "$ROOT" && ./gradlew --console=plain "${build_args[@]}")
    fi
fi

check_apk() {
    local variant="$1" expected_package="$2" expected_code="$3"
    local apk
    apk="$(find "$ROOT/app/build/outputs/apk/$variant" -type f -name '*.apk' -print -quit 2>/dev/null || true)"
    [[ -n "$apk" ]] || { pass "$variant artifact identity deferred (no APK output found)"; return; }
    command -v aapt2 >/dev/null || fail "aapt2 is required for APK identity checks"
    local badging
    badging="$(aapt2 dump badging "$apk")"
    grep -q "package: name='$expected_package'" <<<"$badging" || fail "$variant package identity is not $expected_package"
    grep -q "versionCode='$expected_code'" <<<"$badging" || fail "$variant version code is not $expected_code"
    pass "$variant APK identity matches $expected_package/$expected_code"
}
check_apk preview com.hashim.notepad.fullpreview "$version_code"
pass "legacy releaseTest output is not a delivery artifact; nativeQa is the isolated test target"
check_apk nativeQa com.hashim.notepad.nativeqa "$version_code"
check_apk release com.hashim.notepad "$version_code"
