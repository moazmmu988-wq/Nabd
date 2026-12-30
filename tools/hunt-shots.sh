#!/usr/bin/env bash
# Photograph every screen of نَبْض on the emulator, at his phone's resolution (1080x2340).
#
# This run asserts nothing: it exists to be looked at. Every device step is best effort, the
# pictures land in shots/, and the manifest says what each one was supposed to be. A screen that
# fails to appear is recorded as a missing line, not as a crash.
set -u

cd "$(dirname "$0")/.." || exit 1

PKG=com.moaz.nabd
APK=app/build/outputs/apk/debug/app-debug.apk
mkdir -p shots
rm -f shots/*.png shots/*.xml shots/manifest.txt shots/logcat.txt 2>/dev/null
MAN=shots/manifest.txt
: > "$MAN"

note() { echo "$*" >> "$MAN"; }

# Every frame carries its scroll position, read off the device rather than assumed.
# "2138px@+0,end:no" = the biggest scrollable is 2138px tall, its first child starts at the
# container's top (nothing scrolled), and its content does not reach the end. "+300" means the
# frame was taken 300px down; "end:yes" means it was taken at the bottom.
note "# scroll: <height>px@<offset>,end:<yes|no> per scrollable container, biggest first."
note "#         +0 = at the top of that container. +N = scrolled N px. none = nothing scrollable."

shot() { # name [wait seconds]
  sleep "${2:-2}"
  adb exec-out screencap -p > "shots/$1.png" 2>/dev/null || true
  dumpfile "$1"
  if [ -s "shots/$1.xml" ]; then
    note "shot  $1  $(python3 tools/hunt-scroll.py "shots/$1.xml" 2>/dev/null || echo 'scroll: no-dump')"
  else
    note "shot  $1  scroll: no-dump"
  fi
}

dumpfile() { # name: keep the accessibility tree next to the picture, retried once
  i=0
  while [ $i -lt 2 ]; do
    if adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; then
      adb exec-out cat /sdcard/ui.xml > "shots/$1.xml" 2>/dev/null || true
      [ -s "shots/$1.xml" ] && return 0
    fi
    i=$((i + 1))
    sleep 1
  done
  return 0
}

dumptree() {
  i=0
  while [ $i -lt 4 ]; do
    if adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; then
      adb exec-out cat /sdcard/ui.xml > /tmp/ui.xml 2>/dev/null
      if [ -s /tmp/ui.xml ]; then return 0; fi
    fi
    i=$((i + 1))
    sleep 1
  done
  return 1
}

tapdesc() { # substring of a content-description
  if ! dumptree; then note "MISS  no ui tree to tap [$1]"; return 1; fi
  xy=$(python3 tools/hunt-tap.py /tmp/ui.xml "$1" 2>/dev/null) || { note "MISS  not on screen [$1]"; return 1; }
  note "tap   [$1] -> $xy"
  adb shell input tap $xy
  sleep 1
}

swipeup() { adb shell input swipe 540 1750 540 650 300; sleep 1; }
swipedown() { adb shell input swipe 540 650 540 1750 300; sleep 1; }
dialogscroll() { adb shell input swipe 540 1500 540 800 300; sleep 1; }

harness() { adb shell am start -W -f 0x10008000 -n $PKG/.Harness "$@" >/dev/null 2>&1; }
app() { adb shell am start -W -f 0x10008000 -n $PKG/.MainActivity >/dev/null 2>&1; }
stopapp() { adb shell am force-stop $PKG; sleep 1; }

adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put global window_animation_scale 1.0 || true
adb shell settings put global transition_animation_scale 1.0 || true
adb shell settings put global animator_duration_scale 1.0 || true
adb shell input keyevent 82 || true
sleep 3

note "== install"
adb install -r "$APK" || note "install failed"
adb shell pm grant $PKG android.permission.RECORD_AUDIO || true
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow || true
adb shell input keyevent 3 || true
sleep 2
note "screen: $(adb shell wm size | tr -d '\r')  $(adb shell wm density | tr -d '\r')"

# ---------------------------------------------------------------- 1. seeded, normal type
note "== phase 1: seeded, normal font"
stopapp
harness --es mode screen --es tab home --ez seed true
sleep 4
stopapp
app
sleep 1
shot 00-splash 0
sleep 5
shot 01-home-top 1
dumpfile 01-home-top
swipeup
shot 02-home-scroll1 1
swipeup
shot 03-home-scroll2 1
swipeup
shot 04-home-bottom 1
dumpfile 04-home-bottom
stopapp
app
sleep 6
shot 05-home-back-to-top 1

tapdesc "open-log"
shot 06-log-sheet 2
dumpfile 06-log-sheet
tapdesc "log-close"
shot 07-home-after-log 1

tapdesc "open-privacy"
shot 08-privacy-top 2
dialogscroll
shot 09-privacy-scroll1 1
dialogscroll
shot 10-privacy-scroll2 1
dialogscroll
shot 11-privacy-scroll3 1
tapdesc "privacy-close"
sleep 1

tapdesc "control-toggle"
shot 12-control-disclosure 2
dumpfile 12-control-disclosure
tapdesc "control-not-now"
sleep 1

tapdesc "dock:المصاريف"
shot 13-expenses 2
dumpfile 13-expenses
swipeup
shot 14-expenses-bottom 1
tapdesc "dock:الأجندة"
shot 15-agenda 2
dumpfile 15-agenda
swipeup
shot 16-agenda-bottom 1
tapdesc "dock:نَبْض"
sleep 1

# the orb's own states, pinned by the harness
harness --es mode screen --es tab home --es state SUCCESS --el freezeAtMs 900 --ez seed true
shot 17-state-success 3
dumpfile 17-state-success
harness --es mode screen --es tab home --es state ERROR --el freezeAtMs 900 --ez seed true
shot 18-state-error 3
harness --es mode screen --es tab home --es state WAITING --el freezeAtMs 900 --ez seed true
shot 19-state-waiting 3
harness --es mode splash --el freezeAtMs 1200
shot 20-splash-frozen 3

# the floating circle over the launcher, and the long label it puts on its own chip
stopapp
app
sleep 6
tapdesc "overlay-toggle"
sleep 3
shot 21-overlay-on-chip 1
adb shell input keyevent 3
sleep 3
shot 22-overlay-over-launcher 1
app
sleep 6
tapdesc "overlay-toggle"
sleep 1

# ---------------------------------------------------------------- 2. long content
note "== phase 2: long text, long numbers"
stopapp
adb exec-out run-as $PKG cat databases/nabd.db > /tmp/nabd.db 2>/dev/null || note "MISS could not read the database"
python3 tools/hunt-seed-long.py /tmp/nabd.db >> "$MAN" 2>&1 || note "long seed failed"
adb push /tmp/nabd.db /data/local/tmp/nabd.db >/dev/null 2>&1
adb shell chmod 644 /data/local/tmp/nabd.db || true
adb shell run-as $PKG cp /data/local/tmp/nabd.db databases/nabd.db || note "MISS could not write the database"
python3 tools/hunt-seed-log.py /tmp/nabd_log.xml >> "$MAN" 2>&1 || note "log seed failed"
adb push /tmp/nabd_log.xml /data/local/tmp/nabd_log.xml >/dev/null 2>&1
adb shell chmod 644 /data/local/tmp/nabd_log.xml || true
adb shell run-as $PKG cp /data/local/tmp/nabd_log.xml shared_prefs/nabd_log.xml || note "MISS could not write the log"

app
sleep 6
shot 23-long-home-top 1
swipeup
shot 24-long-home-strip 1
swipeup
shot 25-long-home-kpi 1
tapdesc "dock:المصاريف"
shot 26-long-expenses 2
dumpfile 26-long-expenses
swipeup
shot 27-long-expenses-more 1
tapdesc "dock:الأجندة"
shot 28-long-agenda 2
dumpfile 28-long-agenda
swipeup
shot 29-long-agenda-more 1
stopapp
app
sleep 6
tapdesc "open-log"
shot 30-long-log-sheet 2
tapdesc "log-close"
sleep 1

# ---------------------------------------------------------------- 3. large type
note "== phase 3: font scale 1.3"
adb shell settings put system font_scale 1.3 || true
stopapp
app
sleep 6
shot 40-font13-home 1
dumpfile 40-font13-home
swipeup
shot 41-font13-home-scroll 1
swipeup
shot 42-font13-home-bottom 1
tapdesc "dock:المصاريف"
shot 43-font13-expenses 2
tapdesc "dock:الأجندة"
shot 44-font13-agenda 2
stopapp
app
sleep 6
tapdesc "open-log"
shot 45-font13-log 2
tapdesc "log-close"
sleep 1
tapdesc "open-privacy"
shot 46-font13-privacy 2
tapdesc "privacy-close"
sleep 1
tapdesc "control-toggle"
shot 47-font13-control 2
tapdesc "control-not-now"
adb shell settings put system font_scale 1.0 || true
sleep 1

# ---------------------------------------------------------------- 4. nothing on the phone
note "== phase 4: empty install"
stopapp
adb shell pm clear $PKG || true
adb shell pm grant $PKG android.permission.RECORD_AUDIO || true
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow || true
app
sleep 7
shot 50-empty-home 1
dumpfile 50-empty-home
swipeup
shot 51-empty-home-bottom 1
tapdesc "dock:المصاريف"
shot 52-empty-expenses 2
tapdesc "dock:الأجندة"
shot 53-empty-agenda 2
stopapp
app
sleep 6
tapdesc "open-log"
shot 54-empty-log 2
tapdesc "log-close"
sleep 1

# ---------------------------------------------------------------- 5. a smaller phone
note "== phase 5: 720x1560 at 320dpi"
adb shell wm size 720x1560 || true
adb shell wm density 320 || true
stopapp
app
sleep 6
shot 60-small-home 1
swipeup
shot 61-small-home-scroll 1
swipeup
shot 62-small-home-bottom 1
tapdesc "dock:المصاريف"
shot 63-small-expenses 2
tapdesc "dock:الأجندة"
shot 64-small-agenda 2
adb shell wm size reset || true
adb shell wm density reset || true
sleep 1

# ---------------------------------------------------------------- the app's own log
adb logcat -d > shots/logcat.txt 2>&1 || true
grep -c "FATAL EXCEPTION" shots/logcat.txt >> "$MAN" 2>/dev/null || true
note "== done"
ls -l shots
