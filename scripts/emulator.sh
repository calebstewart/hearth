#!/usr/bin/env bash
# A headless Android emulator for the release smoke test and baseline profile generation.
# Run inside `nix develop .#emulator` (the emulator and its system image come from the flake),
# on an x86_64 Linux host with KVM.
#
#   scripts/emulator.sh start          boot a fresh emulator (wiped each time) and wait for it
#   scripts/emulator.sh smoke APK [MAPPING]
#                                      install APK as home, seed a layout, use it for ~20 s and
#                                      fail on any crash or ANR (retraced with R8's MAPPING)
#   scripts/emulator.sh stop           shut the emulator down
#   scripts/emulator.sh env            print the exports that point adb at it
#   scripts/emulator.sh profile        regenerate the baseline profile on a fresh emulator
#   scripts/emulator.sh benchmark      run StartupBenchmark on a fresh emulator
#
# The emulator gets its own adb server (port 5039, not the default 5037), so adb run with
# `eval "$(scripts/emulator.sh env)"`, and the Gradle runs of profile and benchmark, only see
# the emulator, never a phone that is connected to your usual adb server.
#
# State (AVD, logs, smoke-test output) goes to $HEARTH_EMU_DIR (default build/emulator).
set -euo pipefail

repo_root=$(cd "$(dirname "$0")/.." && pwd)
emu_dir=${HEARTH_EMU_DIR:-$repo_root/build/emulator}
console_port=5580 # emulator-5580; out of the way of emulators started by Android Studio
export ANDROID_ADB_SERVER_PORT=${HEARTH_ADB_PORT:-5039}
export ANDROID_SERIAL=emulator-$console_port
export ANDROID_USER_HOME=$emu_dir ANDROID_EMULATOR_HOME=$emu_dir
export ANDROID_AVD_HOME=$emu_dir/avd
avd=hearth

pkg=${HEARTH_PACKAGE:-art.calebstew.launcher}

log() { echo "[emulator] $*" >&2; }
die() { echo "::error::$*" >&2; exit 1; }

start() {
  [[ -n "${EMULATOR_IMAGE:-}" ]] || die "EMULATOR_IMAGE not set: run inside nix develop .#emulator"
  [[ -w /dev/kvm ]] || die "/dev/kvm is not writable: the emulator needs KVM"
  mkdir -p "$ANDROID_AVD_HOME"
  if [[ ! -f "$ANDROID_AVD_HOME/$avd.ini" ]]; then
    log "creating AVD ($EMULATOR_IMAGE)"
    echo no | avdmanager --silent create avd --name "$avd" --package "$EMULATOR_IMAGE" \
      --device pixel_6 --force > /dev/null
    # A little more RAM than the default 2 GB, so the system doesn't kill home under pressure.
    cat >> "$ANDROID_AVD_HOME/$avd.avd/config.ini" <<'EOF'
hw.ramSize=3072
disk.dataPartition.size=4G
hw.keyboard=yes
EOF
  fi
  log "booting"
  # -wipe-data: every run starts from a freshly installed device.
  emulator -avd "$avd" -port "$console_port" -no-window -no-audio -no-boot-anim \
    -no-snapshot -wipe-data -gpu swiftshader_indirect -camera-back none -camera-front none \
    -no-metrics > "$emu_dir/emulator.log" 2>&1 &
  echo $! > "$emu_dir/emulator.pid"
  adb start-server > /dev/null 2>&1
  local deadline=$((SECONDS + 300))
  until [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; do
    if ! kill -0 "$(cat "$emu_dir/emulator.pid")" 2>/dev/null; then
      tail -50 "$emu_dir/emulator.log" >&2
      die "the emulator exited while booting"
    fi
    ((SECONDS < deadline)) || die "the emulator didn't boot within 5 minutes"
    sleep 2
  done
  # Root, for seeding the app's data in the smoke test (google_atd images allow it).
  # adbd can still drop the connection right after boot; try again.
  local tries=0
  until adb root > /dev/null 2>&1; do
    ((++tries < 10)) || die "adb root failed"
    sleep 2
  done
  adb wait-for-device
  until [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; do sleep 1; done
  # No animations: steadier UI timings and faster runs.
  for a in window_animation_scale transition_animation_scale animator_duration_scale; do
    adb shell settings put global "$a" 0
  done
  adb shell svc power stayon true
  adb shell input keyevent KEYCODE_WAKEUP
  adb shell wm dismiss-keyguard
  log "booted in ${SECONDS}s: $ANDROID_SERIAL"
}

stop() {
  adb emu kill > /dev/null 2>&1 || true
  if [[ -f "$emu_dir/emulator.pid" ]]; then
    local pid
    pid=$(cat "$emu_dir/emulator.pid")
    for _ in $(seq 30); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
    kill "$pid" 2>/dev/null || true
    rm -f "$emu_dir/emulator.pid"
  fi
  adb kill-server > /dev/null 2>&1 || true
}

# --- Smoke test helpers ---------------------------------------------------------------------

out=$emu_dir/smoke

screen_size() { adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1 \2/p' | tail -1; }

# Bounds centre of the first UI node whose text or content-desc matches $1 (a regex), or fail.
find_node() {
  adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1 || return 1
  adb exec-out cat /data/local/tmp/ui.xml > "$out/ui.xml"
  # One node per line, then the first match's bounds="[x1,y1][x2,y2]".
  sed 's/<node /\n<node /g' "$out/ui.xml" \
    | grep -E "(text|content-desc)=\"($1)\"" | head -1 \
    | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' \
    | { read -r x1 y1 x2 y2 && echo "$(((x1 + x2) / 2)) $(((y1 + y2) / 2))"; }
}

# Tap the node matching $1, waiting up to ~10 s for it to appear.
tap() {
  local xy
  for _ in $(seq 10); do
    if xy=$(find_node "$1") && [[ -n "$xy" ]]; then
      # shellcheck disable=SC2086 # "x y"
      adb shell input tap $xy
      return 0
    fi
    sleep 1
  done
  log "no '$1' on screen"
  return 1
}

# What's on screen, as the texts and descriptions of its UI nodes. (Screenshots come out
# black on the ATD image, which doesn't compose the display.)
shot() {
  adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1 || return 0
  adb exec-out cat /data/local/tmp/ui.xml | sed 's/<node /\n<node /g' \
    | grep -oE '(text|content-desc)="[^"]+"' > "$out/$1.txt" || true
}

# A layout like a real phone's: a dock, a folder and three home pages of the image's apps.
seed_layout() {
  local u=0 lines=() i=0
  app() { # container page x y component
    lines+=("{\"container\":\"$1\",\"page\":$2,\"x\":$3,\"y\":$4,\"item\":{\"kind\":\"app\",\"component\":\"$5\",\"user\":$u}}")
  }
  local apps=(
    com.android.contacts/.activities.PeopleActivity
    com.android.deskclock/.DeskClock
    com.android.calendar/.AllInOneActivity
    com.android.camera2/com.android.camera.CameraLauncher
    com.android.gallery3d/.app.GalleryActivity
    com.google.android.documentsui/com.android.documentsui.LauncherActivity
    org.chromium.webview_shell/.WebViewBrowserActivity
    com.android.settings/.Settings
  )
  for c in "${apps[@]:0:4}"; do app Dock 0 "$i" 0 "$c"; i=$((i + 1)); done
  for page in 0 1 2; do
    i=0
    for c in "${apps[@]}"; do app Home "$page" $((i % 4)) $((2 + i / 4)) "$c"; i=$((i + 1)); done
  done
  lines+=("{\"container\":\"Home\",\"page\":0,\"x\":3,\"y\":4,\"item\":{\"kind\":\"folder\",\"id\":1,\"name\":\"Tools\",\"items\":[{\"kind\":\"app\",\"component\":\"${apps[1]}\",\"user\":$u},{\"kind\":\"app\",\"component\":\"${apps[2]}\",\"user\":$u},{\"kind\":\"app\",\"component\":\"${apps[5]}\",\"user\":$u}]}}")
  local text
  text=$(printf '%s\n' "${lines[@]}" | sed 's/&/\&amp;/g; s/"/\&quot;/g; s/</\&lt;/g')
  cat > "$out/launcher.xml" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="workspace_v3">$text</string>
</map>
EOF
  local data=/data/data/$pkg uid
  uid=$(adb shell stat -c %u "$data" | tr -d '\r')
  adb shell mkdir -p "$data/shared_prefs"
  adb push "$out/launcher.xml" "$data/shared_prefs/launcher.xml" > /dev/null
  adb shell chown -R "$uid:$uid" "$data/shared_prefs"
  adb shell restorecon -R "$data"
}

# Every crash or ANR of the app so far: the crash buffer, plus ANRs from the main log.
problems() {
  {
    adb logcat -b crash -d 2>/dev/null | grep -A60 -E "Process: $pkg(\$|[^.])" || true
    adb logcat -d 2>/dev/null | grep -E "ANR in $pkg(\$|[^.])" || true
  }
}

smoke() {
  local apk=${1:?usage: emulator.sh smoke APK [R8_MAPPING]} mapping=${2:-}
  rm -rf "$out"; mkdir -p "$out"
  # Never on a phone: ANDROID_SERIAL and the separate adb server already point at the
  # emulator, but refuse anything that isn't one before installing over the app.
  local qemu
  qemu=$(adb shell 'getprop ro.boot.qemu; getprop ro.kernel.qemu' 2>/dev/null | tr -d '\r' || true)
  grep -qx 1 <<<"$qemu" || die "$ANDROID_SERIAL is not an emulator: refusing to install $pkg on it"
  local w h
  read -r w h < <(screen_size)

  log "installing $apk"
  # -g: grant the runtime permissions (calendar, contacts) so their code paths run too.
  adb install -r -g "$apk" > /dev/null
  seed_layout
  adb shell cmd notification allow_listener "$pkg/$pkg.notifications.NotificationDotsService" || true
  adb shell appops set "$pkg" GET_USAGE_STATS allow || true
  # Bind widgets without the permission dialog, as if the user had allowed it before.
  adb shell appwidget grantbind --package "$pkg" --user 0
  adb shell cmd role add-role-holder android.app.role.HOME "$pkg" 0
  log "home is now: $(adb shell cmd role get-role-holders android.app.role.HOME | tr -d '\r')"

  local start=$SECONDS
  adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME > "$out/start.txt"
  cat "$out/start.txt" >&2
  sleep 3
  shot 1-home

  # Use it: a folder, the pages, the drawer and search, the widget picker. A step that can't
  # find its way (the UI changed) is reported but doesn't fail the run; crashes do.
  local steps_failed=0
  step() { "$@" || { steps_failed=$((steps_failed + 1)); log "step failed: $*"; }; }
  local mid_y=$((h / 2)) _
  step tap 'Folder: Tools.*'
  sleep 1; shot 2-folder
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  # Page 1 -> 3 and back.
  for _ in 1 2; do step adb shell input swipe $((w * 4 / 5)) "$mid_y" $((w / 5)) "$mid_y" 150; sleep 0.5; done
  shot 3-page3
  for _ in 1 2; do step adb shell input swipe $((w / 5)) "$mid_y" $((w * 4 / 5)) "$mid_y" 150; sleep 0.5; done
  # The drawer: swipe up, scroll, search.
  step adb shell input swipe $((w / 2)) $((h * 4 / 5)) $((w / 2)) $((h / 5)) 250
  sleep 1; shot 4-drawer
  step adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 3)) 200
  step adb shell input text cl
  sleep 1; shot 5-search
  adb shell input keyevent KEYCODE_BACK
  adb shell input keyevent KEYCODE_BACK
  adb shell input keyevent KEYCODE_HOME
  sleep 1
  # Long-press an empty spot (top of page 1, above the apps) for the home menu, then add the
  # clock widget from the picker (grantbind above: no permission dialog).
  step adb shell input swipe $((w / 2)) $((h / 5)) $((w / 2)) $((h / 5)) 1200
  shot 6-menu
  if step tap 'Widgets'; then
    sleep 1; shot 7-picker
    step adb shell input text clock
    sleep 1
    step tap 'Analog clock|Digital clock'
    sleep 2; shot 8-widget
  fi
  adb shell input keyevent KEYCODE_HOME

  # Stay on home for the rest of the ~20 s window (and beyond the app's own start-up work).
  local wait=$((start + 20 - SECONDS))
  ((wait > 0)) && sleep "$wait"
  shot 9-final
  adb logcat -d > "$out/logcat.txt" 2>&1 || true
  adb logcat -b crash -d > "$out/crash.txt" 2>&1 || true
  adb shell dumpsys appwidget > "$out/appwidget.txt" 2>&1 || true

  local found
  found=$(problems)
  if [[ -n "$found" ]]; then
    echo "$found" > "$out/problems.txt"
    if [[ -n "$mapping" ]]; then
      retrace "$mapping" "$out/problems.txt" > "$out/problems-retraced.txt" 2>&1 \
        && found=$(cat "$out/problems-retraced.txt")
    fi
    echo "$found" >&2
    die "$pkg crashed or stopped responding on the emulator (logs and UI dumps in $out)"
  fi
  local pid
  pid=$(adb shell pidof "$pkg" | tr -d '\r' || true)
  [[ -n "$pid" ]] || die "$pkg isn't running after $((SECONDS - start)) s"
  local resumed
  resumed=$(adb shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -1)
  grep -q "$pkg/" <<<"$resumed" || die "home isn't in front: $resumed"
  # Safe mode would mean start-up crashes the crash buffer somehow missed.
  if adb shell uiautomator dump /data/local/tmp/ui.xml > /dev/null 2>&1 \
    && adb exec-out cat /data/local/tmp/ui.xml | grep -q 'Safe mode'; then
    die "home opened in safe mode"
  fi
  log "no crashes in $((SECONDS - start)) s; $steps_failed UI step(s) couldn't run"
}

# Run Gradle tasks that use a device (connected tests) on a fresh emulator, and only on it.
gradle_on_emulator() {
  if [[ -f "$emu_dir/emulator.pid" ]] && kill -0 "$(cat "$emu_dir/emulator.pid")" 2>/dev/null; then
    die "an emulator from 'start' is running: stop it first (this boots a fresh one)"
  fi
  # AGP runs the generator from Gradle worker processes, which call adb without our
  # ANDROID_ADB_SERVER_PORT, i.e. on the default server (and its phone). Hand Gradle an SDK
  # whose adb always uses the emulator's server: the Nix SDK, linked, with adb wrapped.
  local shim=$emu_dir/sdk
  rm -rf "$shim"; mkdir -p "$shim/platform-tools"
  local entry
  for entry in "$ANDROID_HOME"/*; do
    [[ "${entry##*/}" == platform-tools ]] || ln -s "$entry" "$shim/"
  done
  for entry in "$ANDROID_HOME"/platform-tools/*; do ln -s "$entry" "$shim/platform-tools/"; done
  rm "$shim/platform-tools/adb"
  printf '#!/bin/sh\nexec %q -P %q "$@"\n' "$ANDROID_HOME/platform-tools/adb" "$ANDROID_ADB_SERVER_PORT" \
    > "$shim/platform-tools/adb"
  chmod +x "$shim/platform-tools/adb"

  start
  trap stop EXIT
  local devices
  devices=$("$shim/platform-tools/adb" devices | sed -n 's/\tdevice$//p')
  [[ "$devices" == "$ANDROID_SERIAL" ]] || die "expected only $ANDROID_SERIAL, found: ${devices:-nothing}"
  # --no-daemon: a running daemon has its own idea of the SDK and adb.
  ANDROID_HOME=$shim ANDROID_SDK_ROOT=$shim "$repo_root/gradlew" -p "$repo_root" --no-daemon "$@"
}

env_exports() {
  echo "export ANDROID_ADB_SERVER_PORT=$ANDROID_ADB_SERVER_PORT ANDROID_SERIAL=$ANDROID_SERIAL"
}

case "${1:-}" in
  start) start ;;
  stop) stop ;;
  smoke) shift; smoke "$@" ;;
  profile) shift; gradle_on_emulator :app:generateBaselineProfile "$@" ;;
  benchmark) shift; gradle_on_emulator :baselineprofile:connectedBenchmarkReleaseAndroidTest "$@" ;;
  env) env_exports ;;
  *) sed -n '2,20p' "$0" >&2; exit 2 ;;
esac
