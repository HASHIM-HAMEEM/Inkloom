#!/usr/bin/env bash
# Safe validation runner for a user-attached Nothing A063 or Android tablet.
# It never starts an emulator, never prints app databases/files, and never pushes/publishes.
set -euo pipefail

usage() {
  cat <<'EOF'
Usage:
  tools/validation-adb.sh --check [SERIAL]
  tools/validation-adb.sh --run APK [SERIAL]

Examples:
  tools/validation-adb.sh --check             # inspect exactly one attached USB device
  tools/validation-adb.sh --run app-nativeQa-androidTest.apk SERIAL

The runner requires USB debugging authorization. It rejects emulator serials (emulator-* /
localhost:*), reports model/API/ABI, installs only the supplied APK, and runs the supplied
instrumentation package. It captures runner output, crash-buffer logcat, and a redacted device
snapshot under validation-logs/<timestamp>-<serial>. It does not collect logcat's main buffer,
application files, databases, screen contents, or note text.
EOF
}

if ! command -v adb >/dev/null 2>&1; then
  echo "adb is required (Android SDK platform-tools); no device was inspected" >&2
  exit 2
fi

mode="${1:-}"
case "$mode" in
  --check)
    shift
    apk=""
    test_package=""
    ;;
  --run)
    if [[ $# -lt 2 ]]; then usage >&2; exit 2; fi
    apk="$2"
    test_package="com.hashim.notepad.nativeqa.test"
    shift 2
    ;;
  *) usage >&2; exit 2 ;;
esac

serial="${1:-}"
if [[ -z "$serial" ]]; then
  mapfile -t connected < <(adb devices | awk 'NR > 1 && $2 == "device" {print $1}')
  if [[ "${#connected[@]}" -ne 1 ]]; then
    echo "Expected exactly one authorized USB device; found ${#connected[@]}" >&2
    adb devices -l >&2
    exit 3
  fi
  serial="${connected[0]}"
fi

case "$serial" in
  emulator-*|localhost:*)
    echo "Refusing emulator serial '$serial'; validation requires physical USB hardware" >&2
    exit 4
    ;;
esac

if [[ "$(adb -s "$serial" get-state 2>/dev/null || true)" != "device" ]]; then
  echo "Device '$serial' is not authorized/online" >&2
  adb devices -l >&2
  exit 5
fi

model="$(adb -s "$serial" shell getprop ro.product.model | tr -d '\r' | head -n1)"
manufacturer="$(adb -s "$serial" shell getprop ro.product.manufacturer | tr -d '\r' | head -n1)"
api="$(adb -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r' | head -n1)"
release="$(adb -s "$serial" shell getprop ro.build.version.release | tr -d '\r' | head -n1)"
abi="$(adb -s "$serial" shell getprop ro.product.cpu.abi | tr -d '\r' | head -n1)"

if [[ -z "$model" || -z "$api" ]]; then
  echo "Could not read non-content device identity; refusing to run" >&2
  exit 6
fi
printf 'USB device: manufacturer=%s model=%s Android=%s API=%s ABI=%s serial=%s\n' \
  "$manufacturer" "$model" "$release" "$api" "$abi" "$serial"

if [[ "$mode" == "--check" ]]; then
  cat <<'EOF'
Checklist (run on each physical device):
  [ ] Nothing A063 phone or Android tablet is the authorized USB device (not an emulator).
  [ ] Android 15 / API 35 is reported where expected; record the actual API above.
  [ ] Screen is unlocked; app is installed from the local debug/releaseTest APK only.
  [ ] A disposable authenticated test account and isolated sample notebook are selected.
  [ ] PDF, annotation, duplicate/delete, export, ink pressure, audio segment, and playback
      tests are run; record failures rather than skipping or assuming them away.
  [ ] Stylus latency and palm rejection are measured separately from synthetic pressure tests.
  [ ] No production notebook or live account data is used.
EOF
  exit 0
fi

[[ -f "$apk" ]] || { echo "APK not found: $apk" >&2; exit 7; }
if command -v aapt >/dev/null 2>&1; then
  apk_package="$(aapt dump badging "$apk" | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -n1)"
  [[ "$apk_package" == "com.hashim.notepad.nativeqa" ]] || {
    echo "Refusing APK package '$apk_package'; only com.hashim.notepad.nativeqa is allowed" >&2
    exit 8
  }
fi
if adb -s "$serial" shell pm list packages | tr -d '\r' | grep -Eq 'package:(com\.hashim\.notepad|com\.hashim\.notepad\.fullpreview)(\.test)?$'; then
  echo "Refusing to run while a production/fullpreview package is present; use isolated nativeQa" >&2
  exit 9
fi
log_root="${VALIDATION_LOG_DIR:-validation-logs}/$(date -u +%Y%m%dT%H%M%SZ)-${serial//[^A-Za-z0-9_.-]/_}"
mkdir -p "$log_root"
printf '%s\n' "manufacturer=$manufacturer" "model=$model" "android=$release" "api=$api" "abi=$abi" "serial=$serial" > "$log_root/device.txt"

adb -s "$serial" install -r "$apk" > "$log_root/install.txt" 2>&1
# Restrict output to instrumentation protocol and crash buffer. Do not dump main logcat,
# app storage, screenshots, UI hierarchy, or any source that could contain note contents.
adb -s "$serial" shell am instrument -w -r -e package "com.hashim.notepad.validation" "$test_package/androidx.test.runner.AndroidJUnitRunner" > "$log_root/instrumentation.txt" 2>&1 || status=$?
status="${status:-0}"
adb -s "$serial" logcat -b crash -d -v threadtime -f "/sdcard/validation-crash.txt" >/dev/null 2>&1 || true
adb -s "$serial" pull "/sdcard/validation-crash.txt" "$log_root/crash-logcat.txt" >/dev/null 2>&1 || true
adb -s "$serial" shell rm -f "/sdcard/validation-crash.txt" >/dev/null 2>&1 || true
printf 'exit=%s\nlogs=%s\n' "$status" "$log_root"
exit "$status"
