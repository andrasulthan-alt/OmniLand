#!/usr/bin/env bash
# On-device test for OmniLand.
#
#   bash scripts/device-test.sh <app-debug.apk> [output-dir] [stand-in-apps-dir]
#
# The third argument (or FAKE_APPS) is a folder with the stand-in apps from testapps/
# (app-<flavor>-debug.apk); without it the checks with other apps (9, 10) are skipped.
#
# Needs one booted emulator or phone on adb (Android 13 / API 33 is what CI uses) and a
# debuggable APK (run-as is used to write the app's settings). It installs the app,
# turns on its notification listener and accessibility service, then checks that the
# island really appears and reacts: notifications, demo call/timer/download, gestures,
# rotation, lock screen and the settings screens.
#
# Every check prints a PASS or FAIL line; INFO lines are evidence only. Screenshots,
# UI dumps, dumpsys output and logcat go to the output dir, with summary.txt on top.
# Exits 1 when any check failed (evidence is written either way).
#
# The island is observed from the outside, through WindowManager: its window (an
# accessibility overlay with FLAG_WATCH_OUTSIDE_TOUCH) changes size when it shows
# something and its root view turns INVISIBLE when it hides. uiautomator is only used
# before the accessibility service is switched on, because a running uiautomator
# suspends every accessibility service (which would take the island down).

set -uo pipefail

APK=${1:?usage: device-test.sh <app.apk> [output-dir] [stand-in-apps-dir]}
OUT=${2:-device-test-out}
HERE=$(cd "$(dirname "$0")" && pwd)
AWK_ISLAND="$HERE/island-window.awk"

PKG=io.github.andrasulthan_alt.omniland
JPKG=com.theglitchh.NothingLand
OVERLAY_SVC=$PKG/$JPKG.services.OverlayService
LISTENER_SVC=$PKG/$JPKG.services.NotiService
MAIN_ACT=$PKG/$JPKG.activities.MainActivity
PKG_RE=${PKG//./\\.}
# The main screen shows a red banner when the native library is missing. Its wording
# can change, so it's matched loosely (override with CORE_BANNER_RE).
CORE_BANNER_RE=${CORE_BANNER_RE:-'(native|rust|core)[^"]{0,60}(missing|not (found|loaded|available|installed)|failed|could ?n.t)|(missing|could ?n.t load|failed to load)[^"]{0,60}(native|rust|core)'}

ADB=$(command -v adb || true)
if [ -z "$ADB" ] && [ -n "${ANDROID_HOME:-}" ]; then ADB=$ANDROID_HOME/platform-tools/adb; fi
if [ -z "$ADB" ] || [ ! -x "$ADB" ]; then
    echo "adb not found" >&2
    exit 2
fi

mkdir -p "$OUT/shots" "$OUT/dumps" "$OUT/logs"
OUT=$(cd "$OUT" && pwd)
TMPD=$(mktemp -d)
RESULTS=$OUT/results.txt
TRACE=$OUT/logs/island-trace.txt
LOGCAT=$OUT/logs/logcat.txt
: > "$RESULTS"
: > "$TRACE"
FAILS=0
LOGCAT_PID=""

# ------------------------------------------------------------------ helpers

log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*"; }

record() {
    local line
    line=$(printf '%-4s %-4s %s' "$1" "$2" "$3")
    [ -n "${4:-}" ] && line="$line -- $4"
    echo "$line" >> "$RESULTS"
    echo "$line"
}
pass() { record PASS "$@"; }
fail() { record FAIL "$@"; FAILS=$((FAILS + 1)); }
check() { # check <ok 0|1> <id> <name> <detail>
    if [ "$1" = 0 ]; then pass "$2" "$3" "${4:-}"; else fail "$2" "$3" "${4:-}"; fi
}
info() { echo "INFO      $*" | tee -a "$RESULTS"; }

# adb with a timeout, so one hung call can't stall the whole job.
a() { timeout "${ADB_TIMEOUT:-90}" "$ADB" "$@"; }
sh_() { a shell "$@"; }

SHOT_N=0
shot() {
    SHOT_N=$((SHOT_N + 1))
    local f
    f=$(printf '%s/shots/%02d-%s.png' "$OUT" "$SHOT_N" "$1")
    a exec-out screencap -p > "$f" 2>/dev/null || true
    [ -s "$f" ] || rm -f "$f"
}

# dump <name> <shell command...>: keeps a dumpsys (or any) output as evidence.
dump() {
    local name=$1
    shift
    sh_ "$@" > "$OUT/dumps/$name.txt" 2>&1 || true
}

key() { sh_ input keyevent "$@" >/dev/null 2>&1 || true; }
tap() { sh_ input tap "$1" "$2" >/dev/null 2>&1 || true; }

mark() { wc -l < "$LOGCAT" 2>/dev/null | tr -d ' ' || echo 0; }
since() { tail -n +"$(($1 + 1))" "$LOGCAT" 2>/dev/null || true; }

# Crashes of either OmniLand process, ANRs, and errors the island survived but logged.
crash_filter() {
    grep -E "AndroidRuntime.*Process: ${PKG_RE}(:remote)?, PID|ANR in ${PKG_RE}|OverlayService *: (Recovering from error|Uncaught exception on|Could not rebuild the island)" || true
}
# Rust core: failed to load, or an operation answered an error / threw.
core_filter() { grep -E " [WEF] OmniLandCore *:" || true; }

top_activity() {
    sh_ dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity=|mResumedActivity' || true
}

pid_of() { sh_ pidof "$1" 2>/dev/null | tr -d '\r' | awk '{print $1}'; }

# Island window state from WindowManager. Sets ISL_FOUND (0/1), ISL_L/T/R/B/W/H, ISL_VIS,
# ISL_CX/CY (centre) and appends one line to the trace. $1 is a label for the trace.
island_read() {
    local label=${1:-} lines line
    ISL_FOUND=0 ISL_L=-1 ISL_T=-1 ISL_R=-1 ISL_B=-1 ISL_W=0 ISL_H=0 ISL_VIS=none ISL_CX=0 ISL_CY=0
    sh_ dumpsys window windows > "$TMPD/win.txt" 2>/dev/null || true
    lines=$(awk -v pkg="$PKG" -f "$AWK_ISLAND" "$TMPD/win.txt" 2>/dev/null || true)
    line=$(printf '%s\n' "$lines" | awk '$1 == 1' | head -n1)
    # No window with WATCH_OUTSIDE_TOUCH listed: take the first one that isn't GONE (the bubble).
    [ -z "$line" ] && line=$(printf '%s\n' "$lines" | awk 'NF >= 8 && $8 != "0x8"' | head -n1)
    if [ -n "$line" ]; then
        # shellcheck disable=SC2086
        set -- $line
        ISL_FOUND=1 ISL_L=$2 ISL_T=$3 ISL_R=$4 ISL_B=$5 ISL_W=$6 ISL_H=$7 ISL_VIS=$8
        ISL_CX=$(((ISL_L + ISL_R) / 2))
        ISL_CY=$(((ISL_T + ISL_B) / 2))
    fi
    printf '%s %-28s found=%s frame=[%s,%s][%s,%s] size=%sx%s vis=%s\n' "$(date +%H:%M:%S)" "$label" \
        "$ISL_FOUND" "$ISL_L" "$ISL_T" "$ISL_R" "$ISL_B" "$ISL_W" "$ISL_H" "$ISL_VIS" >> "$TRACE"
}
island_visible() { [ "$ISL_FOUND" = 1 ] && [ "$ISL_VIS" = 0x0 ] && [ "$ISL_W" -gt 0 ] && [ "$ISL_H" -gt 0 ]; }
island_desc() { echo "window ${ISL_W}x${ISL_H} at [$ISL_L,$ISL_T][$ISL_R,$ISL_B] vis=$ISL_VIS"; }

# island_wait <mode> <base_w> <base_h> <seconds> <label>: polls until the island matches.
#   changed  visible and the size differs from base by 4 px or more
#   bigger   visible and taller or wider than base by 20 px or more
#   compact  visible and back to about base size (height <= base+10%, width <= base+60%)
#   hidden   no window, or the root view isn't visible
#   shown    visible
#   idle     visible and no wider than base (+10 px): nothing showing at all
#   wide     visible and at least 60% of the screen wide (an open call, a full card)
# Returns 0 on a match. Leaves the last reading in ISL_*; MAX_W/MAX_H hold the largest seen.
island_wait() {
    local mode=$1 bw=$2 bh=$3 secs=$4 label=$5 end ok
    end=$(($(date +%s) + secs))
    MAX_W=0 MAX_H=0
    while :; do
        island_read "$label"
        if island_visible; then
            [ "$ISL_W" -gt "$MAX_W" ] && MAX_W=$ISL_W
            [ "$ISL_H" -gt "$MAX_H" ] && MAX_H=$ISL_H
        fi
        ok=1
        case $mode in
            changed) island_visible && { [ $((ISL_W - bw)) -ge 4 ] || [ $((bw - ISL_W)) -ge 4 ] ||
                [ $((ISL_H - bh)) -ge 4 ] || [ $((bh - ISL_H)) -ge 4 ]; } && ok=0 ;;
            bigger) island_visible && { [ $((ISL_W - bw)) -ge 20 ] || [ $((ISL_H - bh)) -ge 20 ]; } && ok=0 ;;
            compact) island_visible && [ $((ISL_H * 10)) -le $((bh * 11)) ] && [ $((ISL_W * 10)) -le $((bw * 16)) ] && ok=0 ;;
            hidden) island_visible || ok=0 ;;
            shown) island_visible && ok=0 ;;
            idle) island_visible && [ "$ISL_W" -le $((bw + 10)) ] && [ $((ISL_H * 10)) -le $((bh * 11)) ] && ok=0 ;;
            wide) island_visible && [ $((ISL_W * 100)) -ge $((SW * 60)) ] && ok=0 ;;
        esac
        [ "$ok" = 0 ] && return 0
        [ "$(date +%s)" -ge "$end" ] && return 1
        sleep 0.3
    done
}

# Notification records of the shade (keys look like 0|<package>|<id>|<tag>|<uid>).
notif_dump() { sh_ dumpsys notification --noredact 2>/dev/null > "$TMPD/notif.txt" || true; }
notif_has() { notif_dump; grep -qF "$1" "$TMPD/notif.txt"; }
notif_wait() { # notif_wait <present|absent> <text> <seconds>
    local end=$(($(date +%s) + $3))
    while :; do
        if notif_has "$2"; then [ "$1" = present ] && return 0; else [ "$1" = absent ] && return 0; fi
        [ "$(date +%s)" -ge "$end" ] && return 1
        sleep 0.5
    done
}

# How many of OmniLand's internal broadcasts of one action the system remembers.
bcast_count() {
    sh_ dumpsys activity broadcasts history 2>/dev/null | grep -cF "$PKG$1" || true
}

# ------------------------------------------------------------------ uiautomator (only before the island is on)

UI=$TMPD/ui.xml
ui_dump() { # ui_dump <name>: fresh dump in $UI, a copy kept in dumps/
    local i
    for i in 1 2 3; do
        rm -f "$UI"
        sh_ rm -f /data/local/tmp/ui.xml >/dev/null 2>&1 || true
        if sh_ uiautomator dump --compressed /data/local/tmp/ui.xml >/dev/null 2>&1 &&
            a pull /data/local/tmp/ui.xml "$UI" >/dev/null 2>&1 && grep -q '<hierarchy' "$UI"; then
            cp "$UI" "$OUT/dumps/ui-$1.xml"
            return 0
        fi
        sleep 1
    done
    return 1
}

# ui_center <text>: "x y" of the node whose text is exactly <text> in the last dump.
ui_center() {
    tr '>' '\n' < "$UI" | grep -F "text=\"$1\"" | head -n1 |
        sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' |
        awk '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }'
}

scroll_top() {
    local i
    for i in 1 2 3 4; do
        sh_ input swipe $((SW / 2)) $((SH * 30 / 100)) $((SW / 2)) $((SH * 85 / 100)) 150 >/dev/null 2>&1 || true
    done
    sleep 1
}

# find_rows <name> <text>...: scrolls the main screen's list from the top until every text
# is on screen in the safe band (clear of the island at the top and the nav bar at the
# bottom). Fills POS[text]="x y". Small, slow swipes so nothing is skipped by a fling.
declare -A POS
find_rows() {
    local name=$1 i t c ok y
    shift
    scroll_top
    for i in $(seq 0 24); do
        if ui_dump "$name-$i"; then
            ok=0
            for t in "$@"; do
                c=$(ui_center "$t")
                if [ -z "$c" ]; then ok=1; break; fi
                y=${c#* }
                if [ "$y" -lt "$SAFE_TOP" ] || [ "$y" -gt "$SAFE_BOTTOM" ]; then ok=1; break; fi
                POS[$t]=$c
            done
            [ "$ok" = 0 ] && return 0
        fi
        sh_ input swipe $((SW / 2)) $((SH * 65 / 100)) $((SW / 2)) $((SH * 50 / 100)) 700 >/dev/null 2>&1 || true
        sleep 0.8
    done
    return 1
}

ensure_main() {
    if ! top_activity | grep -q "activities.MainActivity"; then
        sh_ am start -W -n "$MAIN_ACT" >/dev/null 2>&1 || true
        sleep 2
    fi
}

# Opens a settings screen from its row on the main screen and checks it comes up cleanly.
open_screen() { # open_screen <id> <row text> <activity class> <name>
    local id=$1 text=$2 cls=$3 name=$4 m top crash xy
    ensure_main
    if ! find_rows "$name" "$text"; then
        fail "$id" "settings screen $cls opens" "row \"$text\" not found on the main screen"
        return
    fi
    xy=${POS[$text]}
    m=$(mark)
    # shellcheck disable=SC2086
    tap $xy
    sleep 3
    top=$(top_activity)
    shot "screen-$name"
    sleep 1
    crash=$(since "$m" | crash_filter)
    if [ -n "$crash" ]; then
        fail "$id" "settings screen $cls opens" "crash: $(echo "$crash" | head -n1)"
    elif echo "$top" | grep -q "activities\.$cls"; then
        pass "$id" "settings screen $cls opens" "tapped \"$text\", resumed without errors"
    else
        fail "$id" "settings screen $cls opens" "top activity after tapping \"$text\": ${top:-unknown}"
    fi
    key KEYCODE_BACK
    sleep 1.5
}

# SharedPreferences: OmniLand keeps its settings in shared_prefs/<applicationId>.xml.
# Keeps every other key already there and sets the ones the test relies on.
write_prefs() {
    local old=$TMPD/prefs-old.xml new=$TMPD/prefs.xml b64
    sh_ "run-as $PKG cat shared_prefs/$PKG.xml" > "$old" 2>/dev/null || : > "$old"
    {
        echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>"
        echo "<map>"
        # Existing entries, minus ours (one entry per line, as Android writes them).
        awk '/<map>/ { inmap = 1; next } /<\/map>/ { inmap = 0 } inmap' "$old" |
            grep -vE 'name="(notifications_apps|update_enabled|enable_on_lockscreen)"' || true
        # The island only shows notifications from listed apps: the shell (cmd notification),
        # OmniLand itself (demo "Download complete") and the WhatsApp/Telegram stand-ins (check 9).
        echo "    <string name=\"notifications_apps\">com.android.shell,$PKG,com.whatsapp,org.telegram.messenger</string>"
        # No update check: its dialog would sit on top of the main screen.
        echo '    <boolean name="update_enabled" value="false" />'
        # Check 7 expects the island to hide while locked.
        echo '    <boolean name="enable_on_lockscreen" value="false" />'
        echo "</map>"
    } > "$new"
    b64=$(base64 -w0 < "$new")
    sh_ "run-as $PKG sh -c 'mkdir -p shared_prefs && echo $b64 | base64 -d > shared_prefs/$PKG.xml'" >/dev/null 2>&1 || true
    sh_ "run-as $PKG cat shared_prefs/$PKG.xml" > "$OUT/dumps/prefs.xml" 2>&1 || true
    grep -q "com.android.shell,$PKG" "$OUT/dumps/prefs.xml"
}

cleanup() {
    if [ -n "$LOGCAT_PID" ]; then kill "$LOGCAT_PID" 2>/dev/null || true; fi
    rm -rf "$TMPD"
}
trap cleanup EXIT

# ------------------------------------------------------------------ device setup

log "Waiting for the device"
a wait-for-device || true
for _ in $(seq 1 150); do
    if [ "$(sh_ getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] &&
        sh_ pm path android >/dev/null 2>&1; then
        break
    fi
    sleep 2
done
sleep 5

WM_SIZE=$(sh_ wm size 2>/dev/null | tr -d '\r' | tail -n1 | grep -oE '[0-9]+x[0-9]+' || true)
SW=${WM_SIZE%x*}
SH=${WM_SIZE#*x}
case "$SW$SH" in *[!0-9]* | "") SW=1080 SH=2400 ;; esac
SDK=$(sh_ getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
case "$SDK" in '' | *[!0-9]*) SDK=0 ;; esac
SAFE_TOP=$((SH * 30 / 100))
SAFE_BOTTOM=$((SH * 85 / 100))

{
    echo "device: $(sh_ getprop ro.product.model | tr -d '\r'), Android $(sh_ getprop ro.build.version.release | tr -d '\r') (API $(sh_ getprop ro.build.version.sdk | tr -d '\r')), $(sh_ getprop ro.product.cpu.abi | tr -d '\r'), screen ${SW}x${SH}"
    echo "page size: $(sh_ getconf PAGE_SIZE 2>/dev/null | tr -d '\r' | grep -E '^[0-9]+$' || echo unknown)"
    echo "apk: $(basename "$APK") sha256 $(sha256sum "$APK" | cut -c1-16)"
} > "$OUT/device.txt"
cat "$OUT/device.txt"

# Logcat for the whole run (bigger buffer so nothing rolls over).
a logcat -G 16M >/dev/null 2>&1 || true
a logcat -c >/dev/null 2>&1 || true
"$ADB" logcat -v threadtime > "$LOGCAT" 2>&1 &
LOGCAT_PID=$!

# Awake, unlocked, and staying on for the run.
key KEYCODE_WAKEUP
sh_ settings put system screen_off_timeout 1800000 >/dev/null 2>&1 || true
sh_ locksettings set-disabled false >/dev/null 2>&1 || true
sh_ wm dismiss-keyguard >/dev/null 2>&1 || true
key 82
sh_ settings put system accelerometer_rotation 0 >/dev/null 2>&1 || true
sh_ settings put system user_rotation 0 >/dev/null 2>&1 || true
key KEYCODE_HOME
sleep 2

log "Installing $APK"
installed=1
for _ in 1 2 3; do
    if a install -r -g "$APK" > "$OUT/logs/install.txt" 2>&1; then installed=0; break; fi
    sleep 5
done
check $installed 0 "APK installs" "$(tail -n1 "$OUT/logs/install.txt" 2>/dev/null)"
if [ "$installed" != 0 ]; then
    echo "Cannot continue without the app." | tee -a "$RESULTS"
    cp "$RESULTS" "$OUT/summary.txt"
    exit 1
fi
sh_ pm list packages -f "$PKG" > "$OUT/dumps/package-path.txt" 2>&1 || true

# Runtime permissions (install -g already grants them; explicit for clarity). Only the
# ones this Android version has: POST_NOTIFICATIONS and READ_MEDIA_IMAGES are 33+,
# BLUETOOTH_CONNECT 31+, READ_EXTERNAL_STORAGE is what 26-32 use for the image picker.
perms="RECORD_AUDIO"
[ "$SDK" -ge 31 ] && perms="$perms BLUETOOTH_CONNECT"
if [ "$SDK" -ge 33 ]; then perms="$perms POST_NOTIFICATIONS READ_MEDIA_IMAGES"; else perms="$perms READ_EXTERNAL_STORAGE"; fi
for p in $perms; do
    sh_ pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 || log "could not grant $p"
done
# The brightness slider's permission is an app-op, not a runtime permission.
sh_ appops set "$PKG" WRITE_SETTINGS allow >/dev/null 2>&1 || log "could not allow WRITE_SETTINGS"
sh_ dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1 || true
dump permissions dumpsys package "$PKG"

sh_ am force-stop "$PKG" >/dev/null 2>&1 || true
if write_prefs; then
    info "settings written: notifications from com.android.shell and $PKG, update check off, island off on the lock screen"
else
    fail 0 "app settings written with run-as" "see dumps/prefs.xml (is the APK debuggable?)"
fi

# ------------------------------------------------------------------ 8a: first start without notification access

log "Check 8a: first start opens the permission screen"
m=$(mark)
sh_ am start -W -n "$MAIN_ACT" > "$OUT/logs/am-start-1.txt" 2>&1 || true
sleep 4
top=$(top_activity)
shot first-start
crash=$(since "$m" | crash_filter)
if [ -n "$crash" ]; then
    fail 8a "first start (no notification access) opens PermissionActivity" "crash: $(echo "$crash" | head -n1)"
elif echo "$top" | grep -q "activities\.PermissionActivity"; then
    pass 8a "first start (no notification access) opens PermissionActivity" "no errors"
else
    fail 8a "first start (no notification access) opens PermissionActivity" "top activity: ${top:-unknown}"
fi
key KEYCODE_BACK
sleep 1
sh_ am force-stop "$PKG" >/dev/null 2>&1 || true

# ------------------------------------------------------------------ notification access

log "Allowing the notification listener"
sh_ cmd notification allow_listener "$LISTENER_SVC" >/dev/null 2>&1 || log "allow_listener failed"
m=$(mark)
sh_ am start -W -n "$MAIN_ACT" > "$OUT/logs/am-start-2.txt" 2>&1 || true
sleep 3
top=$(top_activity)
shot main-screen
crash=$(since "$m" | crash_filter)
if [ -n "$crash" ]; then
    fail 8b "MainActivity opens with access granted" "crash: $(echo "$crash" | head -n1)"
elif echo "$top" | grep -q "activities\.MainActivity"; then
    pass 8b "MainActivity opens with access granted" "am start -n $MAIN_ACT"
else
    fail 8b "MainActivity opens with access granted" "top activity: ${top:-unknown}"
fi
# Texts on the main screen, for the "native library missing" banner (check 1a).
BANNER=""
if ui_dump main-top; then
    BANNER=$(grep -oE 'text="[^"]*"' "$UI" | grep -iE "$CORE_BANNER_RE" | head -n1 || true)
else
    info "could not read the main screen's texts with uiautomator (banner check skipped)"
fi

listener_ok=1
for _ in $(seq 1 20); do
    sh_ dumpsys notification 2>/dev/null > "$TMPD/nl.txt" || true
    if awk '/Live notification listeners/ { live = 1 } live && /NotiService/ { found = 1 } END { exit !found }' "$TMPD/nl.txt"; then
        listener_ok=0
        break
    fi
    sleep 1
done
cp "$TMPD/nl.txt" "$OUT/dumps/notification-listeners.txt" 2>/dev/null || true
check $listener_ok 3a "NotiService is a live (bound) notification listener" "dumpsys notification: Live notification listeners"

# ------------------------------------------------------------------ 8c-8f: settings screens (uiautomator, island still off)

log "Check 8: settings screens"
open_screen 8c "Manage Overlay Layout" OverlayLayoutSettingActivity overlay-layout
open_screen 8d "Overlay color" AppearanceActivity appearance
open_screen 8e "Gestures and quick cards" GestureSettingsActivity gestures
open_screen 8f "Manage notifications" NotificationManageActivity manage-notifications

# ------------------------------------------------------------------ demo rows (positions found before the island is on)

log "Finding the demo rows"
ensure_main
DEMO_CALL="Demo: incoming call"
DEMO_TIMER="Demo: 3-minute timer"
DEMO_DL="Demo: download progress"
DEMO_CLEAR="Demo: clear all demo items"
demo_rows=1
if find_rows demo-rows "$DEMO_CALL" "$DEMO_TIMER" "$DEMO_DL" "$DEMO_CLEAR"; then
    demo_rows=0
    info "demo rows: call ${POS[$DEMO_CALL]}, timer ${POS[$DEMO_TIMER]}, download ${POS[$DEMO_DL]}, clear ${POS[$DEMO_CLEAR]}"
fi
shot main-demo-rows
# From here on the main screen must not scroll: the demo rows are tapped at these positions.

# ------------------------------------------------------------------ accessibility service: the island

log "Switching on the accessibility service"
m_enable=$(mark)
sh_ settings put secure enabled_accessibility_services "$OVERLAY_SVC" >/dev/null 2>&1 || true
sh_ settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true

island_wait shown 0 0 45 enable
island_up=$?
sleep 3
island_read idle
dump window-idle dumpsys window windows
dump accessibility dumpsys accessibility
dump overlay-service dumpsys activity service "$OVERLAY_SVC"
shot island-idle

# 2a: the service is enabled and bound.
acc_ok=1
if grep -qF "$OVERLAY_SVC" "$OUT/dumps/accessibility.txt" &&
    { grep -qE 'Bound services:\{.*(OmniLand|OverlayService)' "$OUT/dumps/accessibility.txt" ||
        grep -qE 'ServiceRecord.*OverlayService' "$OUT/dumps/overlay-service.txt"; }; then
    acc_ok=0
fi
check $acc_ok 2a "OverlayService enabled and bound" "dumpsys accessibility (Enabled + Bound services)"

# 2b: the island window exists and is visible.
if [ "$island_up" = 0 ] && island_visible; then
    pass 2b "island window present (ACCESSIBILITY_OVERLAY of $PKG)" "$(island_desc)"
else
    fail 2b "island window present (ACCESSIBILITY_OVERLAY of $PKG)" "found=$ISL_FOUND $(island_desc); see dumps/window-idle.txt"
fi
IDLE_W=$ISL_W
IDLE_H=$ISL_H

# 1a/1b: the Rust core is really loaded in the island process; both processes alive.
log "Check 1: Rust core and processes"
PID_MAIN=$(pid_of "$PKG")
PID_REMOTE=$(pid_of "$PKG:remote")
# Android itself (system_server) restarting takes every app down with it; that is told
# apart from OmniLand dying in check 1e.
PID_SYSTEM=$(pid_of system_server)
check "$([ -n "$PID_REMOTE" ] && echo 0 || echo 1)" 1b "island process $PKG:remote is running" "pid ${PID_REMOTE:-none} (main process pid ${PID_MAIN:-none})"
maps_note=""
core_mapped=1
for pid in $PID_REMOTE $PID_MAIN; do
    if sh_ "run-as $PKG cat /proc/$pid/maps" > "$TMPD/maps.txt" 2>/dev/null && [ -s "$TMPD/maps.txt" ]; then
        if grep -q 'libomniland\.so' "$TMPD/maps.txt"; then
            core_mapped=0
            maps_note="$maps_note pid $pid maps libomniland.so: $(grep -m1 -o '/[^ ]*libomniland\.so' "$TMPD/maps.txt");"
        else
            maps_note="$maps_note pid $pid has no libomniland.so mapped;"
        fi
    else
        maps_note="$maps_note pid $pid maps unreadable;"
    fi
done
load_err=$(since 0 | grep -F "Could not load the Rust core" | head -n1)
if [ -n "$load_err" ]; then
    fail 1a "Rust core loaded" "$load_err"
elif [ -n "$BANNER" ]; then
    fail 1a "Rust core loaded" "main screen shows the missing-library banner: $BANNER"
elif [ "$core_mapped" = 0 ]; then
    pass 1a "Rust core loaded" "${maps_note# }"
elif echo "$maps_note" | grep -q "has no libomniland"; then
    fail 1a "Rust core loaded" "${maps_note# }"
elif [ -n "$PID_REMOTE" ]; then
    pass 1a "Rust core loaded" "no load error in logcat (process maps unreadable:${maps_note})"
else
    fail 1a "Rust core loaded" "no OmniLand process to check"
fi

# ------------------------------------------------------------------ 3: a normal notification

log "Check 3: notification"
TAG="omniland_test_$$"
TITLE="OmniLand test $RANDOM"
island_read notif-base
base_w=$ISL_W base_h=$ISL_H
bc_before=$(bcast_count .NOTIFICATION_POSTED)
shot notification-before
m=$(mark)
if ! sh_ "cmd notification post -S bigtext -t '$TITLE' $TAG 'Hello from the OmniLand device test. This is a longer body so the big text style has something to show.'" > "$OUT/logs/cmd-notification.txt" 2>&1; then
    sh_ "cmd notification post -t '$TITLE' $TAG 'Hello from the OmniLand device test'" >> "$OUT/logs/cmd-notification.txt" 2>&1 || true
fi
sleep 0.7
shot notification-after-1s
island_wait changed "$base_w" "$base_h" 10 notification
notif_island=$?
shot notification-island
sleep 1.5
shot notification-later
dump window-notification dumpsys window windows
dump notification-after-post dumpsys notification --noredact
check "$(grep -qF "$TAG" "$OUT/dumps/notification-after-post.txt" && echo 0 || echo 1)" 3b \
    "test notification posted by the shell" "tag $TAG, title \"$TITLE\""
bc_after=$(bcast_count .NOTIFICATION_POSTED)
info "NotiService forwarded NOTIFICATION_POSTED broadcasts (history count): $bc_before -> $bc_after"
if [ "$notif_island" = 0 ]; then
    pass 3c "island showed the notification" "window ${base_w}x${base_h} -> ${ISL_W}x${ISL_H} (largest ${MAX_W}x${MAX_H})"
else
    fail 3c "island showed the notification" "window stayed ${base_w}x${base_h} for 10 s; last $(island_desc)"
fi
fwd_err=$(since "$m" | grep -E "NotiService *: Could not forward" | head -n1)
[ -n "$fwd_err" ] && fail 3d "NotiService forwarded without errors" "$fwd_err"
# Let the pop-up settle back before the demos.
island_wait compact "$IDLE_W" "$IDLE_H" 15 notif-settle || info "island still large 15 s after the notification: $(island_desc)"

# ------------------------------------------------------------------ 4: demo call, download, timer

# demo <id> <row> <notification id> <name>: taps a demo row; the app must post its demo
# notification and the island must change.
demo() {
    local id=$1 row=$2 nid=$3 name=$4 bw bh
    if [ "$demo_rows" != 0 ]; then
        fail "$id" "demo $name shows in the island" "demo rows were not found on the main screen"
        return 1
    fi
    island_read "$name-base"
    bw=$ISL_W bh=$ISL_H
    shot "demo-$name-before"
    # shellcheck disable=SC2086
    tap ${POS[$row]}
    if ! notif_wait present "|$PKG|$nid|" 8; then
        fail "$id" "demo $name shows in the island" "no notification $nid from $PKG after tapping \"$row\""
        shot "demo-$name-missing"
        return 1
    fi
    if island_wait changed "$bw" "$bh" 10 "$name"; then
        sleep 1
        island_read "$name-shown"
        shot "demo-$name"
        pass "$id" "demo $name shows in the island" "notification $nid posted; window ${bw}x${bh} -> ${ISL_W}x${ISL_H} (largest ${MAX_W}x${MAX_H})"
    else
        shot "demo-$name"
        fail "$id" "demo $name shows in the island" "notification $nid posted but the island window stayed ${bw}x${bh}; $(island_desc)"
    fi
    dump "window-demo-$name" dumpsys window windows
    return 0
}

clear_demos() { # clear_demos <id> <name> <notification id>
    local id=$1 name=$2 nid=$3
    [ "$demo_rows" = 0 ] || return 0
    # shellcheck disable=SC2086
    tap ${POS[$DEMO_CLEAR]}
    if notif_wait absent "|$PKG|$nid|" 8 && island_wait compact "$IDLE_W" "$IDLE_H" 10 "$name-cleared"; then
        pass "$id" "island goes back to idle after the $name ends" "$(island_desc)"
    else
        fail "$id" "island goes back to idle after the $name ends" "$(island_desc) (idle was ${IDLE_W}x${IDLE_H})"
    fi
    shot "demo-$name-cleared"
}

log "Check 4: demos"
ensure_main
if demo 4a "$DEMO_CALL" 9001 call; then
    clear_demos 4b call 9001
fi
if demo 4c "$DEMO_DL" 9003 download; then
    # The fake download finishes after about 12 s and becomes a normal notification.
    sleep 12
    notif_dump
    cp "$TMPD/notif.txt" "$OUT/dumps/notification-download-done.txt" 2>/dev/null || true
    island_read download-done
    shot demo-download-complete
    info "download finished: $(grep -c 'Download complete' "$TMPD/notif.txt" 2>/dev/null || true) matching notification line(s); $(island_desc)"
    clear_demos 4d download 9003
fi
timer_ok=1
demo 4e "$DEMO_TIMER" 9002 timer && notif_has "|$PKG|9002|" && timer_ok=0

# ------------------------------------------------------------------ 5: gestures on the island (timer showing)

log "Check 5: gestures"
key KEYCODE_HOME
sleep 2
if [ "$timer_ok" = 0 ]; then
    island_wait shown 0 0 5 gesture-base
    island_read gesture-base
    g_w=$ISL_W g_h=$ISL_H g_x=$ISL_CX g_y=$ISL_CY
    shot gesture-before
    if ! island_visible; then
        fail 5a "long press expands the island" "island not visible on the home screen: $(island_desc)"
    else
        sh_ input swipe "$g_x" "$g_y" "$g_x" "$g_y" 1200 >/dev/null 2>&1 || true
        if island_wait bigger "$g_w" "$g_h" 6 long-press; then
            pass 5a "long press expands the island" "window ${g_w}x${g_h} -> ${ISL_W}x${ISL_H}"
        else
            fail 5a "long press expands the island" "window stayed about ${g_w}x${g_h}; $(island_desc)"
        fi
        shot gesture-long-press
        dump window-expanded dumpsys window windows
        # A touch anywhere else collapses it (FLAG_WATCH_OUTSIDE_TOUCH).
        tap $((SW / 2)) $((SH * 55 / 100))
        if island_wait compact "$g_w" "$g_h" 6 outside-tap; then
            pass 5b "tap outside collapses the island" "$(island_desc)"
        else
            fail 5b "tap outside collapses the island" "$(island_desc), expected about ${g_w}x${g_h}"
        fi
        shot gesture-outside-tap
        sleep 1
        # A tap on the timer runs its notification's action; the demo timer's action ends it.
        island_read gesture-tap-base
        tap "$ISL_CX" "$ISL_CY"
        if notif_wait absent "|$PKG|9002|" 6; then
            pass 5c "tap on the island runs the timer's action" "demo timer ended by its content intent"
        else
            fail 5c "tap on the island runs the timer's action" "timer notification still there after tapping ($ISL_CX,$ISL_CY)"
        fi
        sleep 1
        island_read gesture-after-tap
        shot gesture-tap
    fi
else
    fail 5a "long press expands the island" "skipped: the demo timer did not show"
fi
# Leave nothing running for the next checks.
ensure_main
# shellcheck disable=SC2086
[ "$demo_rows" = 0 ] && tap ${POS[$DEMO_CLEAR]}
sleep 2

# ------------------------------------------------------------------ 6: rotation

log "Check 6: rotation"
ensure_main
rotation_check() {
    if ! island_wait shown 0 0 10 rotate-base; then
        fail 6a "island hidden in landscape" "island was not showing in portrait before rotating: $(island_desc)"
        return
    fi
    shot rotate-portrait-before
    sh_ settings put system accelerometer_rotation 0 >/dev/null 2>&1 || true
    sh_ settings put system user_rotation 1 >/dev/null 2>&1 || true
    sleep 2
    rot=$(sh_ dumpsys window displays 2>/dev/null | grep -m1 -oE 'mCurrentRotation=[A-Z_0-9]+|mRotation=[0-9]' || true)
    if island_wait hidden 0 0 10 landscape; then
        pass 6a "island hidden in landscape" "${rot:-rotation unknown}; $(island_desc)"
    else
        fail 6a "island hidden in landscape" "${rot:-rotation unknown}; $(island_desc)"
    fi
    shot rotate-landscape
    dump window-landscape dumpsys window windows
    sh_ settings put system user_rotation 0 >/dev/null 2>&1 || true
    sleep 2
    if island_wait shown 0 0 10 portrait; then
        pass 6b "island back in portrait" "$(island_desc)"
    else
        fail 6b "island back in portrait" "$(island_desc)"
    fi
    shot rotate-portrait-after
}
rotation_check
sh_ settings put system user_rotation 0 >/dev/null 2>&1 || true

# ------------------------------------------------------------------ 7: lock screen ("Enable on lockscreen" off)

log "Check 7: lock screen"
keyguard_state() {
    { sh_ dumpsys window 2>/dev/null; sh_ dumpsys activity activities 2>/dev/null; } |
        grep -m1 -oiE '(mKeyguardShowing|isKeyguardShowing|KeyguardShowing|mShowingLockscreen)=(true|false)' |
        sed 's/.*=//' || true
}
lock_check() {
    if ! island_wait shown 0 0 10 lock-base; then
        fail 7a "island hidden while the screen is off" "island was not showing before locking: $(island_desc)"
        return
    fi
    key KEYCODE_SLEEP
    sleep 2
    wake=$(sh_ dumpsys power 2>/dev/null | grep -m1 -oE 'mWakefulness=[A-Za-z]+' || true)
    if island_wait hidden 0 0 8 screen-off; then
        pass 7a "island hidden while the screen is off" "${wake:-wakefulness unknown}; $(island_desc)"
    else
        fail 7a "island hidden while the screen is off" "${wake:-wakefulness unknown}; $(island_desc)"
    fi
    shot lock-screen-off
    key KEYCODE_WAKEUP
    sleep 2.5
    kg=$(keyguard_state)
    shot lock-screen-on
    if [ "$kg" = true ]; then
        island_read lock-screen
        if island_visible; then
            fail 7b "island hidden on the lock screen" "keyguard showing but $(island_desc)"
        else
            pass 7b "island hidden on the lock screen" "keyguard showing; $(island_desc)"
        fi
        dump window-locked dumpsys window windows
    else
        info "7b skipped: no lock screen after waking (keyguard=${kg:-unknown})"
    fi
    sh_ wm dismiss-keyguard >/dev/null 2>&1 || true
    key 82
    sleep 1.5
    if [ "$(keyguard_state)" = true ]; then
        sh_ input swipe $((SW / 2)) $((SH * 80 / 100)) $((SW / 2)) $((SH * 20 / 100)) 300 >/dev/null 2>&1 || true
        sleep 1.5
    fi
    if island_wait shown 0 0 12 unlocked; then
        pass 7c "island back after unlocking" "$(island_desc)"
    else
        fail 7c "island back after unlocking" "keyguard=$(keyguard_state); $(island_desc)"
    fi
    shot unlocked
}
lock_check
# Whatever happened above, leave the phone awake and unlocked.
key KEYCODE_WAKEUP
sh_ wm dismiss-keyguard >/dev/null 2>&1 || true

# ------------------------------------------------------------------ 9: real apps (stand-ins) and hardware

# The emulator has no Spotify, WhatsApp or Samsung apps, so small stand-in apps are
# installed under those package names (testapps/, built by the workflow). OmniLand
# only sees package names and notifications, so to the island they are those apps.
# The emulator's own Phone and Clock apps are used for a real call and a real timer.

FAKE_ACT=io.github.omniland.fake.Fake
fake_pkg() {
    case $1 in
        spotify) echo com.spotify.music ;;
        deezer) echo deezer.android.app ;;
        whatsapp) echo com.whatsapp ;;
        telegram) echo org.telegram.messenger ;;
        samsungclock) echo com.sec.android.app.clockpackage ;;
        samsungphone) echo com.samsung.android.incallui ;;
        xiaomiphone) echo com.android.incallui ;;
        oppoclock) echo com.coloros.alarmclock ;;
        vivoclock) echo com.android.BBKClock ;;
        probe) echo "$PKG.probe" ;;
    esac
}
declare -A FAKE_OK
# fake <flavor> <what> [extras as one string, e.g. "--es title 'Night Drive'"]
fake() {
    sh_ "am start -W -n $(fake_pkg "$1")/$FAKE_ACT --es do $2 ${3:-}" >/dev/null 2>&1 || true
}
fake_log() { since "$1" | grep -E "OmniFake|OmniProbe" || true; }

skip() { record SKIP "$@"; }

# art_wait <seconds> <label>: the stand-in player's album art (an orange-to-purple
# gradient) is drawn on the island. The music pill is about as wide as the idle one,
# so its size alone can't tell. Sets ART_PX to the art-coloured pixels found.
art_wait() {
    local end=$(($(date +%s) + $1))
    ART_PX=0
    while :; do
        island_read "$2"
        if island_visible; then
            a exec-out screencap -p > "$TMPD/art.png" 2>/dev/null || true
            ART_PX=$(python3 -I "$HERE/art-check.py" "$TMPD/art.png" "$ISL_L" "$ISL_T" "$ISL_R" "$ISL_B" 2>/dev/null || true)
            [ "${ART_PX:-0}" -ge 40 ] 2>/dev/null && return 0
        fi
        [ "$(date +%s)" -ge "$end" ] && return 1
        sleep 0.5
    done
}
slug() { echo "$1" | tr 'A-Z' 'a-z' | tr -c 'a-z0-9\n' '-' | tr -s '-' | sed 's/-$//'; }

# island_back <id> <name> [mode]: the island returns to its empty idle size ("compact"
# also accepts a small pill, e.g. a missed-call pill left behind on purpose).
island_back() {
    if island_wait "${3:-idle}" "$IDLE_W" "$IDLE_H" 12 "$2-gone"; then
        pass "$1" "island goes back to idle after $2" "$(island_desc)"
    else
        fail "$1" "island goes back to idle after $2" "$(island_desc) (idle was ${IDLE_W}x${IDLE_H})"
    fi
}

# island_shows <id> <name> <mode changed|bigger> <seconds>: from idle, the island reacts.
island_shows() {
    if island_wait "$3" "$IDLE_W" "$IDLE_H" "$4" "$2"; then
        sleep 1
        island_read "$2-shown"
        shot "$(slug "$2")"
        pass "$1" "$2 shows in the island" "window ${IDLE_W}x${IDLE_H} -> ${ISL_W}x${ISL_H} (largest ${MAX_W}x${MAX_H})"
        return 0
    fi
    shot "$(slug "$2")-missing"
    fail "$1" "$2 shows in the island" "island stayed ${IDLE_W}x${IDLE_H}; $(island_desc)"
    return 1
}

# Notifications other checks left in the shade keep a small pill on the island, which
# would hide what these checks look for: snooze the shell's and the stand-ins' for an hour.
clear_leftovers() {
    local k
    for k in $(sh_ cmd notification list 2>/dev/null | tr -d '\r' |
        grep -E "\|(com\.android\.shell|com\.whatsapp|org\.telegram\.messenger|com\.sec\.android\.app\.clockpackage|com\.samsung\.android\.incallui|com\.android\.incallui|com\.coloros\.alarmclock|com\.android\.BBKClock|com\.google\.android\.dialer|com\.android\.dialer)\|"); do
        # Quoted for the device shell: keys contain "|".
        sh_ "cmd notification snooze --for 3600000 '$k'" >/dev/null 2>&1 || true
    done
}

# Back to an empty island on the home screen before each check. Awake and unlocked
# first: if Android itself restarted (it happens on the 16 KB emulator image), the
# phone comes back on the lock screen, where the island is hidden on purpose.
settle() {
    key KEYCODE_WAKEUP
    sh_ wm dismiss-keyguard >/dev/null 2>&1 || true
    key KEYCODE_HOME
    if ! island_wait idle "$IDLE_W" "$IDLE_H" 6 settle; then
        clear_leftovers
        island_wait idle "$IDLE_W" "$IDLE_H" 8 settle-cleared ||
            info "island not empty before the next check: $(island_desc)"
    fi
    sleep 1
}

log "Check 9: stand-in apps"
clear_leftovers
FAKE_DIR=${FAKE_APPS:-${3:-}}
if [ -z "$FAKE_DIR" ] || [ ! -d "$FAKE_DIR" ]; then
    info "no stand-in apps given (FAKE_APPS); checks 9a-9k skipped"
else
    for f in spotify deezer whatsapp telegram samsungclock samsungphone xiaomiphone oppoclock vivoclock probe; do
        apk=$(find "$FAKE_DIR" -name "app-$f-debug.apk" | head -n1)
        p=$(fake_pkg "$f")
        if [ -n "$apk" ] && a install -r -g "$apk" > "$OUT/logs/install-$f.txt" 2>&1; then
            [ "$SDK" -ge 33 ] && sh_ pm grant "$p" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
            FAKE_OK[$f]=1
        else
            info "stand-in $f ($p) not installed: $(tail -n1 "$OUT/logs/install-$f.txt" 2>/dev/null)"
        fi
    done
    info "stand-ins installed: ${!FAKE_OK[*]}"
fi

# 9a-9c: music from a Spotify stand-in (normal album art).
music_check() { # music_check <flavor> <id-show> <id-expand> <id-tap> <id-stop> <name> <extras>
    local f=$1 m
    settle
    m=$(mark)
    fake "$f" music "$7"
    if art_wait 12 "$6"; then
        shot "$(slug "$6")"
        pass "$2" "$6 shows in the island" "album art on the island ($ART_PX px), $(island_desc)"
        # Long press opens the player: art, title, controls.
        sh_ input swipe "$ISL_CX" "$ISL_CY" "$ISL_CX" "$ISL_CY" 1200 >/dev/null 2>&1 || true
        if island_wait bigger "$ISL_W" "$ISL_H" 6 "$6-expanded"; then
            sleep 1
            shot "$(slug "$6")-expanded"
            pass "$3" "$6: long press opens the player" "$(island_desc)"
        else
            shot "$(slug "$6")-expanded"
            fail "$3" "$6: long press opens the player" "$(island_desc)"
        fi
        tap $((SW / 2)) $((SH * 55 / 100))
        island_wait compact "$ISL_W" "$ISL_H" 6 "$6-collapse" || true
        sleep 1
        # A tap on the music pill does something visible to the player: play/pause or
        # opening the app (both are logged by the stand-in).
        island_read "$6-tap"
        local mt
        mt=$(mark)
        tap "$ISL_CX" "$ISL_CY"
        sleep 3
        if fake_log "$mt" | grep -qE "$(fake_pkg "$f") (do=open|session (play|pause))"; then
            pass "$4" "$6: tap on the island reaches the player" "$(fake_log "$mt" | grep -oE "(do=open|session (play|pause))" | head -n1)"
        else
            fail "$4" "$6: tap on the island reaches the player" "no play/pause or open logged by the stand-in"
        fi
        key KEYCODE_HOME
        sleep 1
    else
        shot "$(slug "$6")-missing"
        fail "$2" "$6 shows in the island" "no album art on the island within 12 s ($ART_PX px); $(island_desc)"
    fi
    info "$6 stand-in log: $(fake_log "$m" | grep -m1 -oE 'playing .*' || echo none)"
    fake "$f" music_stop
    island_back "$5" "the music stops"
}
if [ "${FAKE_OK[spotify]:-0}" = 1 ]; then
    music_check spotify 9a 9b 9c 9d "Spotify music" "--es title Night_Drive --es artist The_Test_Band"
else
    skip 9a "Spotify music shows in the island" "stand-in not installed"
fi
# 9e-9h: Deezer, album art sent as a HARDWARE bitmap (the island must copy it to read it).
if [ "${FAKE_OK[deezer]:-0}" = 1 ]; then
    music_check deezer 9e 9f 9g 9h "Deezer music (hardware album art)" "--es title Morning_Run --es artist Studio_Two --ez hardware_art true"
else
    skip 9e "Deezer music (hardware album art) shows in the island" "stand-in not installed"
fi

# 9i-9j: WhatsApp group message.
if [ "${FAKE_OK[whatsapp]:-0}" = 1 ]; then
    settle
    fake whatsapp message "--es group Family --ez group_flag true --es sender Rina --es text Dinner_at_seven"
    island_shows 9i "WhatsApp group message" changed 10
    fake whatsapp clear
    island_back 9j "the WhatsApp message is cleared"
    # 9k-9l: WhatsApp ringing voice call (no CallStyle, Decline/Answer buttons).
    settle
    fake whatsapp call "--es caller Budi"
    island_shows 9k "WhatsApp ringing call" wide 10
    fake whatsapp clear
    island_back 9l "the WhatsApp call ends"
else
    skip 9i "WhatsApp group message shows in the island" "stand-in not installed"
fi

# 9m-9n: Telegram group message without the group flag, Indonesian call buttons.
if [ "${FAKE_OK[telegram]:-0}" = 1 ]; then
    settle
    fake telegram message "--es group Kantor --ez group_flag false --es sender Andi --es text Rapat_jam_tiga"
    island_shows 9m "Telegram group message" changed 10
    fake telegram clear
    island_back 9n "the Telegram message is cleared"
    settle
    fake telegram call "--es caller Sari --es decline Tolak --es answer Jawab --es text Panggilan_masuk"
    island_shows 9o "Telegram ringing call (Indonesian buttons)" wide 10
    fake telegram clear
    island_back 9p "the Telegram call ends"
else
    skip 9m "Telegram group message shows in the island" "stand-in not installed"
fi

# 9q-9r: Samsung Phone call in progress.
if [ "${FAKE_OK[samsungphone]:-0}" = 1 ]; then
    settle
    fake samsungphone ongoing_call "--es caller Mom"
    island_shows 9q "Samsung call in progress" changed 10
    fake samsungphone clear
    island_back 9r "the Samsung call ends"
else
    skip 9q "Samsung call in progress shows in the island" "stand-in not installed"
fi

# 9s-9u: Samsung Clock timer drawn in its own view; the time must keep counting.
if [ "${FAKE_OK[samsungclock]:-0}" = 1 ]; then
    settle
    fake samsungclock timer "--ei seconds 300"
    if island_shows 9s "Samsung Clock timer" changed 10; then
        sleep 3
        shot samsung-clock-timer-3s-later
        info "Samsung Clock timer: compare the two screenshots, the time should have gone down by about 3 s"
    fi
    fake samsungclock clear
    island_back 9t "the Samsung Clock timer is cancelled"
else
    skip 9s "Samsung Clock timer shows in the island" "stand-in not installed"
fi

# 9u-9v: a real incoming call through the emulator's own Phone app.
settle
if a emu gsm call 5551234567 >/dev/null 2>&1; then
    # The Phone app may start cold, so give it time.
    island_shows 9u "real incoming call (emulator Phone app)" wide 25
    dump notification-real-call dumpsys notification --noredact
    a emu gsm cancel 5551234567 >/dev/null 2>&1 || true
    # A missed-call pill may stay behind on purpose.
    island_back 9v "the real call ends" compact
else
    skip 9u "real incoming call shows in the island" "not an emulator (adb emu gsm unavailable)"
fi

# 9w-9x: a real timer in the emulator's own Clock app.
settle
CLOCK_PKG=$(sh_ cmd package resolve-activity --brief -a android.intent.action.SET_TIMER 2>/dev/null | tr -d '\r' | tail -n1 | cut -d/ -f1)
if [ -n "$CLOCK_PKG" ] && [ "${CLOCK_PKG#*.}" != "$CLOCK_PKG" ]; then
    sh_ am start -a android.intent.action.SET_TIMER --ei android.intent.extra.alarm.LENGTH 240 \
        --ez android.intent.extra.alarm.SKIP_UI true >/dev/null 2>&1 || true
    sleep 2
    key KEYCODE_HOME
    if notif_wait present "|$CLOCK_PKG|" 8; then
        dump notification-real-timer dumpsys notification --noredact
        island_shows 9w "real Clock app timer ($CLOCK_PKG)" changed 15
        sleep 3
        shot real-clock-timer-3s-later
    else
        skip 9w "real Clock app timer shows in the island" "$CLOCK_PKG posted no timer notification"
    fi
    sh_ am force-stop "$CLOCK_PKG" >/dev/null 2>&1 || true
    island_back 9x "the real timer is cancelled"
else
    skip 9w "real Clock app timer shows in the island" "no app handles SET_TIMER"
fi

# 9y-9z: double tap on the idle island switches the flashlight (the default gesture).
if [ "${FAKE_OK[probe]:-0}" = 1 ]; then
    settle
    m=$(mark)
    fake probe probe
    sleep 3
    if ! fake_log "$m" | grep -qE "OmniProbe.*cameras with flash: [1-9]"; then
        skip 9y "double tap switches the flashlight on" "no camera with a flash on this device ($(fake_log "$m" | grep -m1 -oE 'cameras with flash: [0-9]+' || echo 'probe silent'))"
    else
        torch_tap() { # two taps well inside the 300 ms double-tap window
            island_read torch-tap
            sh_ "input tap $ISL_CX $ISL_CY; input tap $ISL_CX $ISL_CY" >/dev/null 2>&1 || true
        }
        torch_wait() { # torch_wait <true|false> <mark>
            local end=$(($(date +%s) + 5))
            while [ "$(date +%s)" -lt "$end" ]; do
                fake_log "$2" | grep -qE "OmniProbe.*torch camera=[^ ]+ on=$1" && return 0
                sleep 0.5
            done
            return 1
        }
        ok=1
        for _ in 1 2 3; do
            mt=$(mark)
            torch_tap
            if torch_wait true "$mt"; then ok=0; break; fi
            sleep 1
        done
        shot torch-on
        check $ok 9y "double tap switches the flashlight on" "$(fake_log "${mt:-$m}" | grep -m1 -oE 'torch camera=[^ ]+ on=[a-z]+' || echo 'no torch change seen')"
        if [ "$ok" = 0 ]; then
            sleep 1
            ok=1
            for _ in 1 2 3; do
                mt=$(mark)
                torch_tap
                if torch_wait false "$mt"; then ok=0; break; fi
                sleep 1
            done
            check $ok 9z "double tap again switches it off" "$(fake_log "$mt" | grep -m1 -oE 'torch camera=[^ ]+ on=[a-z]+' || echo 'no torch change seen')"
        fi
    fi
else
    skip 9y "double tap switches the flashlight on" "probe not installed"
fi

# 10a-10d: headphones and Bluetooth. Their broadcasts are protected, so they are sent as
# root (emulator images allow `su`). The Bluetooth one carries no device (am can't
# build one), so the island shows the generic "Bluetooth device" text.
hw_event() { # hw_event <id> <name> <am broadcast args>
    settle
    sh_ "su 0 am broadcast $3" > "$TMPD/bcast.txt" 2>&1 || true
    if ! grep -q "Broadcast completed" "$TMPD/bcast.txt"; then
        skip "$1" "$2 shows in the island" "could not send as root: $(head -c 120 "$TMPD/bcast.txt" | tr '\n' ' ')"
        return
    fi
    island_shows "$1" "$2" changed 8
}
if [ "$(sh_ "su 0 id -u" 2>/dev/null | tr -d '\r')" = 0 ]; then
    hw_event 10a "wired headphones plugged in" "-a android.intent.action.HEADSET_PLUG --ei state 1 --es name Test_headset --ei microphone 1"
    island_back 10b "the headphones event"
    hw_event 10c "Bluetooth device connected" "-a android.bluetooth.device.action.ACL_CONNECTED"
    island_back 10d "the Bluetooth event"
    sh_ "su 0 am broadcast -a android.intent.action.HEADSET_PLUG --ei state 0" >/dev/null 2>&1 || true
else
    skip 10a "wired headphones plugged in shows in the island" "no root shell on this device"
    skip 10c "Bluetooth device connected shows in the island" "no root shell on this device"
fi
settle

# 11a-11f: other phone makers. Xiaomi's dialer (and other makers' older ones) posts a
# call in progress without the "call" category; OPPO / realme / OnePlus Clock posts a
# running timer without the ongoing flag, like Google Clock; vivo Clock uses the
# standard countdown fields.
log "Check 11: other phone makers"
if [ "${FAKE_OK[xiaomiphone]:-0}" = 1 ]; then
    settle
    fake xiaomiphone ongoing_call "--ez no_category true --es caller Ayah --es text Panggilan_berlangsung --es speaker Pengeras_suara --es mute Bisukan --es end Akhiri"
    island_shows 11a "Xiaomi call in progress (no call category, Indonesian buttons)" changed 10
    fake xiaomiphone clear
    island_back 11b "the Xiaomi call ends"
else
    skip 11a "Xiaomi call in progress shows in the island" "stand-in not installed"
fi
if [ "${FAKE_OK[oppoclock]:-0}" = 1 ]; then
    settle
    fake oppoclock timer "--ez ongoing false --es channel Timers --es pause Jeda --es second +1:00 --ei seconds 300"
    island_shows 11c "OPPO Clock timer (not ongoing, Indonesian buttons)" changed 10
    fake oppoclock clear
    island_back 11d "the OPPO Clock timer is cancelled"
else
    skip 11c "OPPO Clock timer shows in the island" "stand-in not installed"
fi
if [ "${FAKE_OK[vivoclock]:-0}" = 1 ]; then
    settle
    fake vivoclock timer "--ez standard true --ei seconds 300"
    island_shows 11e "vivo Clock timer (standard countdown)" changed 10
    fake vivoclock clear
    island_back 11f "the vivo Clock timer is cancelled"
else
    skip 11e "vivo Clock timer shows in the island" "stand-in not installed"
fi
settle

# ------------------------------------------------------------------ 1c/1d: whole-run log checks

log "Final log checks"
ensure_main
sleep 2
shot final
dump window-final dumpsys window windows
dump accessibility-final dumpsys accessibility
dump notification-final dumpsys notification --noredact
dump activities-final dumpsys activity activities
dump services-final dumpsys activity services "$PKG"
dump meminfo-final dumpsys meminfo "$PKG"
a logcat -d -b crash > "$OUT/logs/logcat-crash.txt" 2>&1 || true
sleep 1

core_err=$(since 0 | core_filter)
if [ -z "$core_err" ]; then
    pass 1c "no Rust core errors (OmniLandCore) during the run" "whole logcat"
else
    echo "$core_err" > "$OUT/logs/core-errors.txt"
    fail 1c "no Rust core errors (OmniLandCore) during the run" "$(echo "$core_err" | wc -l) line(s), first: $(echo "$core_err" | head -n1)"
fi
crash_all=$( { since 0; cat "$OUT/logs/logcat-crash.txt" 2>/dev/null; } | crash_filter | sort -u)
if [ -z "$crash_all" ]; then
    pass 1d "no crash, ANR or recovered error for $PKG during the run" "logcat main + crash buffers"
else
    echo "$crash_all" > "$OUT/logs/crashes.txt"
    fail 1d "no crash, ANR or recovered error for $PKG during the run" "first: $(echo "$crash_all" | head -n1)"
fi
PID_REMOTE_END=$(pid_of "$PKG:remote")
PID_SYSTEM_END=$(pid_of system_server)
if [ -n "$PID_REMOTE_END" ] && [ "$PID_REMOTE_END" = "$PID_REMOTE" ]; then
    pass 1e "island process survived the whole run" "pid $PID_REMOTE_END"
elif [ -n "$PID_SYSTEM" ] && [ -n "$PID_SYSTEM_END" ] && [ "$PID_SYSTEM_END" != "$PID_SYSTEM" ]; then
    # The whole Android runtime restarted (a system crash, not OmniLand's): what counts
    # then is that the island came back by itself.
    sys_crash=$(since 0 | grep -m1 -E "F DEBUG +: pid: ${PID_SYSTEM}, .*system_server" | sed 's/.*F DEBUG *: //')
    key KEYCODE_WAKEUP
    sh_ wm dismiss-keyguard >/dev/null 2>&1 || true
    key KEYCODE_HOME
    if island_wait shown 0 0 20 after-system-restart; then
        pass 1e "island process survived the whole run" "Android itself restarted (system_server ${PID_SYSTEM} -> ${PID_SYSTEM_END}${sys_crash:+, $sys_crash}); the island came back by itself: $(island_desc)"
    else
        fail 1e "island process survived the whole run" "Android restarted (system_server ${PID_SYSTEM} -> ${PID_SYSTEM_END}) and the island did not come back: $(island_desc)"
    fi
else
    fail 1e "island process survived the whole run" "pid at start ${PID_REMOTE:-none}, at end ${PID_REMOTE_END:-none}"
fi
info "OmniLand log lines since enabling the island: $(since "$m_enable" | grep -cE "OverlayService|NotiService|LiveActivityPlugin|OmniLandCore" || true) (see logs/logcat.txt)"

# ------------------------------------------------------------------ summary

npass=$(grep -c '^PASS' "$RESULTS" || true)
nfail=$(grep -c '^FAIL' "$RESULTS" || true)
nskip=$(grep -c '^SKIP' "$RESULTS" || true)
skipped=""
[ "${nskip:-0}" -gt 0 ] && skipped=" ($nskip skipped)"
{
    echo "OmniLand device test"
    cat "$OUT/device.txt"
    echo
    grep -E '^(PASS|FAIL|SKIP)' "$RESULTS" | sort -s -k2,2V
    echo
    grep -E '^INFO' "$RESULTS" || true
    echo
    if [ "$nfail" = 0 ]; then
        echo "RESULT: all $npass checks passed$skipped"
    else
        echo "RESULT: $nfail of $((npass + nfail)) checks FAILED$skipped"
    fi
    echo "Evidence: shots/ (screenshots in order), dumps/ (dumpsys, UI dumps, prefs), logs/ (logcat, island-trace.txt)"
} > "$OUT/summary.txt"
echo
echo "================================================================"
cat "$OUT/summary.txt"
echo "================================================================"

[ "$FAILS" = 0 ]
