#!/usr/bin/env bash
# Collect comparable device-side UI/memory evidence without changing app settings.
set -euo pipefail
app_package=${1:-com.hashim.notepad.nativeqa}
report_dir=${2:-performance-capture}
if [[ ! "$app_package" =~ ^[A-Za-z0-9_.]+$ ]]; then
  echo 'Expected an Android package name.' >&2
  exit 2
fi
command -v adb >/dev/null || { echo 'Install Android platform-tools first.' >&2; exit 2; }
[[ $(adb get-state) == device ]] || { echo 'Connect one authorized device (or set ANDROID_SERIAL).' >&2; exit 2; }
adb shell pm path "$app_package" | tr -d '\r' | grep -q '^package:' || { echo "Package is not installed: $app_package" >&2; exit 2; }
mkdir -p "$report_dir"
adb shell getprop ro.product.model > "$report_dir/device-model.txt"
adb shell getprop ro.build.version.sdk > "$report_dir/android-sdk.txt"
adb shell dumpsys meminfo "$app_package" > "$report_dir/memory-before.txt"
adb shell dumpsys gfxinfo "$app_package" reset > "$report_dir/frames-reset.txt"
read -r -p 'Perform the agreed writing/scrolling/zoom workload, then press Enter: ' _
adb shell dumpsys gfxinfo "$app_package" framestats > "$report_dir/frames-after.txt"
adb shell dumpsys meminfo "$app_package" > "$report_dir/memory-after.txt"
echo "Saved evidence to $report_dir. Compare identical workloads and refresh rates; these files do not measure pen latency."
