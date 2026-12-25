#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK_DIR="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ADB="$SDK_DIR/platform-tools/adb"
EMULATOR="$SDK_DIR/emulator/emulator"
AVD_NAME="${WEAR_AVD:-wear_wff}"
CAL_ID="${WEAR_CAL_ID:-1}"

find_java17() {
  if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
    echo "$JAVA_HOME"
    return
  fi
  if [[ -d "$HOME/.sdkman/candidates/java/17.0.20-zulu" ]]; then
    echo "$HOME/.sdkman/candidates/java/17.0.20-zulu"
    return
  fi
  local j
  j="$(command -v java || true)"
  if [[ -n "$j" ]]; then
    dirname "$(dirname "$(readlink -f "$j" 2>/dev/null || echo "$j")")"
    return
  fi
  echo "JDK 17 not found" >&2
  exit 1
}

emu_serial() {
  "$ADB" devices | awk '/^emulator-[0-9]+\tdevice$/ {print $1; exit}'
}

require_emu() {
  local s
  s="$(emu_serial)"
  if [[ -z "$s" ]]; then
    echo "No running emulator found. Run: $0 start" >&2
    exit 1
  fi
  echo "$s"
}

cmd_start() {
  local gui=0
  if [[ "${1:-}" == "--gui" ]]; then gui=1; fi

  if [[ -n "$(emu_serial)" ]]; then
    echo "Emulator already running: $(emu_serial)"
    return
  fi

  local flags=(-avd "$AVD_NAME" -no-audio -no-boot-anim)
  if [[ "$gui" -eq 0 ]]; then
    flags+=(-no-window -gpu swiftshader_indirect)
  fi

  echo "Starting AVD '$AVD_NAME'..."
  (set -m; "$EMULATOR" "${flags[@]}" >/tmp/wear_wff_emu.log 2>&1 &)

  for i in $(seq 1 60); do
    local s
    s="$(emu_serial)"
    if [[ -n "$s" ]] && "$ADB" -s "$s" shell getprop sys.boot_completed 2>/dev/null | grep -q "1"; then
      echo "Boot completed on $s (${i}x2s). Waiting for Wear SysUI..."
      sleep 10
      "$ADB" -s "$s" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
      return
    fi
    sleep 2
  done

  echo "Timed out waiting for emulator boot. Check /tmp/wear_wff_emu.log" >&2
  exit 1
}

cmd_install() {
  local s
  s="$(require_emu)"
  local jhome
  jhome="$(find_java17)"

  echo "Building debug APKs with JAVA_HOME=$jhome..."
  (cd "$ROOT_DIR" && JAVA_HOME="$jhome" ./gradlew assembleDebug)

  echo "Installing APKs to $s..."
  "$ADB" -s "$s" install -r "$ROOT_DIR/watchface/build/outputs/apk/debug/watchface-debug.apk"
  "$ADB" -s "$s" install -r "$ROOT_DIR/datasource/build/outputs/apk/debug/datasource-debug.apk"
  "$ADB" -s "$s" shell pm grant ru.pampei.caldatasrc android.permission.READ_CALENDAR || true
  echo "Installed and granted READ_CALENDAR."
}

insert_event() {
  local s="$1" title="$2" dtstart_ms="$3" dtend_ms="$4"
  local escaped_title="${title//\'/\'\\\'\'}"
  "$ADB" -s "$s" shell "content insert --uri content://com.android.calendar/events --bind calendar_id:l:$CAL_ID --bind 'title:s:$escaped_title' --bind dtstart:l:$dtstart_ms --bind dtend:l:$dtend_ms --bind eventTimezone:s:UTC --bind allDay:i:0" >/dev/null
}

cmd_refresh() {
  local s
  s="$(require_emu)"
  local apk="$ROOT_DIR/datasource/build/outputs/apk/debug/datasource-debug.apk"
  if [[ ! -f "$apk" ]]; then
    echo "datasource-debug.apk not found; run '$0 install' first." >&2
    exit 1
  fi
  "$ADB" -s "$s" install -r "$apk" >/dev/null
  echo "Triggered complication refresh via datasource reinstall."
}

cmd_clear_events() {
  local s
  s="$(require_emu)"
  "$ADB" -s "$s" shell content delete \
    --uri content://com.android.calendar/events \
    --where "calendar_id=$CAL_ID" >/dev/null
  echo "Cleared events in calendar_id=$CAL_ID."
}

cmd_seed() {
  local scenario="${1:-}"
  local s
  s="$(require_emu)"
  local now_s
  now_s="$("$ADB" -s "$s" shell date +%s | tr -d '\r\n')"
  local now_ms=$((now_s * 1000))
  local h=3600000

  cmd_clear_events

  case "$scenario" in
    ampm)
      # Past event (-2h..-1h), upcoming (+1h..+2h), and +13h..+14h (same dial angle as +1h..+2h, outside 12h window)
      insert_event "$s" "PastEvent"    $((now_ms - 2*h))  $((now_ms - 1*h))
      insert_event "$s" "NextHour"     $((now_ms + 1*h))  $((now_ms + 2*h))
      insert_event "$s" "Plus13Hours"  $((now_ms + 13*h)) $((now_ms + 14*h))
      echo "Seeded scenario 'ampm' (now=$now_s)."
      ;;
    overlaps)
      # Ongoing + 2-way overlap + 3-way overlap + identical time slot
      insert_event "$s" "Ongoing"      $((now_ms - h/2))  $((now_ms + h/2))
      insert_event "$s" "OverlapA"     $((now_ms + 2*h))  $((now_ms + 5*h))
      insert_event "$s" "OverlapB"     $((now_ms + 3*h))  $((now_ms + 4*h))
      insert_event "$s" "OverlapC"     $((now_ms + 3*h))  $((now_ms + 4*h))
      echo "Seeded scenario 'overlaps' (now=$now_s)."
      ;;
    midnight)
      # Upcoming in +1h..+2h and late in +10h..+13h (clips at +12h)
      insert_event "$s" "Near"         $((now_ms + 1*h))  $((now_ms + 2*h))
      insert_event "$s" "WindowEdge"   $((now_ms + 10*h)) $((now_ms + 13*h))
      echo "Seeded scenario 'midnight' (now=$now_s)."
      ;;
    empty)
      echo "Seeded scenario 'empty' (0 events)."
      ;;
    *)
      echo "Usage: $0 seed <ampm|overlaps|midnight|empty>" >&2
      exit 1
      ;;
  esac

  if [[ -f "$ROOT_DIR/datasource/build/outputs/apk/debug/datasource-debug.apk" ]]; then
    cmd_refresh
  fi
}

cmd_capture() {
  local out="${1:-/tmp/wear_wff_capture.png}"
  local s
  s="$(require_emu)"
  "$ADB" -s "$s" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
  "$ADB" -s "$s" shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
  sleep 1
  "$ADB" -s "$s" exec-out screencap -p > "$out"
  echo "Captured screenshot: $out"
  echo "=== Recent CalData logs ==="
  "$ADB" -s "$s" logcat -d -s CalData:V | tail -n 25 || true
}

cmd_stop() {
  local s
  s="$(emu_serial)"
  if [[ -n "$s" ]]; then
    "$ADB" -s "$s" emu kill
    echo "Stopped $s."
  else
    echo "No running emulator."
  fi
}

case "${1:-}" in
  start)        shift; cmd_start "$@" ;;
  install)      shift; cmd_install "$@" ;;
  refresh)      shift; cmd_refresh "$@" ;;
  clear-events) shift; cmd_clear_events "$@" ;;
  seed)         shift; cmd_seed "$@" ;;
  capture)      shift; cmd_capture "$@" ;;
  stop)         shift; cmd_stop "$@" ;;
  *)
    cat <<EOF
Usage: $0 <command> [args]
  start [--gui]                     Start Wear OS emulator ($AVD_NAME)
  install                           Build debug APKs, install, grant READ_CALENDAR
  refresh                           Reinstall datasource APK to trigger complication update
  clear-events                      Delete events in calendar_id=$CAL_ID
  seed <ampm|overlaps|midnight|empty> Seed a test scenario and refresh complications
  capture [out.png]                 Wake watch face, capture screenshot and CalData logs
  stop                              Stop running emulator
EOF
    exit 1
    ;;
esac
