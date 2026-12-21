#!/usr/bin/env bash
# Generates the release Baseline/Startup Profile and measures it with Macrobenchmark on a Google TV emulator.
# Emulator timings are indicative only; physical-device measurements remain the reference.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/../scripts/android-sdk-tools.sh"
evidence="${1:-profile-evidence}"
mkdir -p "$evidence"
export ANDROID_AVD_HOME="$RUNNER_TEMP/vireo-profile-avd"
mkdir -p "$ANDROID_AVD_HOME"
image="system-images;android-36;android-tv;x86_64"
set +o pipefail
yes | sdkmanager --licenses > /dev/null
set -o pipefail
sdkmanager --install --channel=0 platform-tools emulator "$image" > /dev/null
adb start-server
echo no | avdmanager create avd --force --name vireo-profile --package "$image" --device tv_1080p
emulator -avd vireo-profile -port 5554 -no-window -gpu swiftshader -feature -Vulkan -no-snapshot -wipe-data \
  -no-audio -no-boot-anim -cores 2 -memory 3072 -accel on > "$evidence/emulator.log" 2>&1 &
emu_pid=$!
finish() {
  local status=$?
  set +e
  if (( status != 0 )); then
    timeout 15 adb -s emulator-5554 logcat -d > "$evidence/logcat.txt"
    grep -Ei 'TestRunner|AndroidRuntime|INSTALL_FAILED' "$evidence/logcat.txt" | tail -80
    for dir in baselineprofile/build/reports/androidTests baselineprofile/build/outputs/androidTest-results; do
      if [[ -d "$dir" ]]; then
        cp -r "$dir" "$evidence/"
        find "$dir" -name 'TEST-*.xml' -exec head -c 4000 {} \;
      fi
    done
  fi
  timeout 10 adb -s emulator-5554 emu kill
  kill "$emu_pid" 2>/dev/null
  exit "$status"
}
trap finish EXIT
timeout 180 adb -s emulator-5554 wait-for-device
timeout 600 bash -c 'until [[ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d "\r")" == 1 ]]; do sleep 2; done'
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb -s emulator-5554 shell settings put global "$setting" 0
done

# Seed a scrollable grid with a known first folder on the disposable TV image.
adb -s emulator-5554 shell 'for i in $(seq 1 48); do mkdir -p /sdcard/000-Profile-$i || exit 1; done'
gradle :app:generateReleaseBaselineProfile --stacktrace
profile_dir=app/src/release/generated/baselineProfiles
test -s "$profile_dir/baseline-prof.txt"
test -s "$profile_dir/startup-prof.txt"
cp "$profile_dir"/*.txt "$evidence/"
wc -l "$profile_dir"/*.txt

# Startup and browsing frames with no AOT versus the generated profile, on a fresh benchmark build.
gradle :baselineprofile:connectedBenchmarkReleaseAndroidTest --stacktrace \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
  -Pandroid.testInstrumentationRunnerArguments.class=com.reiniertutoriales.vireoexplorertv.baselineprofile.StartupBenchmark
find baselineprofile/build/outputs -name '*benchmarkData.json' -exec cp {} "$evidence/" \;
python3 - "$evidence" <<'PY'
import json, sys
from pathlib import Path
for report in Path(sys.argv[1]).glob("*benchmarkData.json"):
    for bench in json.loads(report.read_text())["benchmarks"]:
        for name, metric in bench["metrics"].items():
            print(f"METRIC {bench['name']} {name}: median {metric['median']:.1f} min {metric['minimum']:.1f} max {metric['maximum']:.1f}")
        for name, metric in bench.get("sampledMetrics", {}).items():
            print(f"METRIC {bench['name']} {name}: P50 {metric['P50']:.1f} P90 {metric['P90']:.1f} P99 {metric['P99']:.1f}")
PY
