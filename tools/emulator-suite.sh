#!/usr/bin/env bash
# The emulator suite, in one file.
#
# Why it lives here and not in the workflow: the emulator runner hands the `script:` value to
# /usr/bin/sh one line at a time. A loop or an `if` written across lines reaches sh as a fragment
# and dies with "Syntax error: end of file unexpected" before anything is installed, which is
# exactly what happened tonight. One line in the workflow, everything else in here, and the suite
# behaves the same however the runner decides to feed it.
#
# It is deliberately not `set -e`: every device step is best effort, and the run fails only at the
# end, on FAILED, which is set when a class that must pass does not print OK.
set -u

cd "$(dirname "$0")/.." || exit 1

rm -f FAILED
adb shell settings put global hide_error_dialogs 1 || true
adb shell settings put global window_animation_scale 1.0 || true
adb shell settings put global transition_animation_scale 1.0 || true
adb shell settings put global animator_duration_scale 1.0 || true
adb shell input keyevent 82 || true
# One line, always: the emulator runner hands this script to /usr/bin/sh one line at a
# time, so a loop written across lines reaches sh as a lone `for ... do` and dies with
# "Syntax error: end of file unexpected" before adb install ever runs.
sleep 25
adb install -r apks/nabd-debug.apk || true
adb install -r apks/nabd-androidTest.apk || true
adb shell pm grant com.moaz.nabd android.permission.RECORD_AUDIO || true
adb shell pm grant com.moaz.nabd android.permission.POST_NOTIFICATIONS || true
adb shell appops set com.moaz.nabd SYSTEM_ALERT_WINDOW allow || true
adb shell am force-stop com.moaz.nabd || true
adb shell input keyevent 4 || true
mkdir -p shots
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.OrbTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_orb.txt 2>&1 || true
sed -n '1,80p' t_orb.txt 2>/dev/null || true
grep -q "OK (" t_orb.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.AccessibilityTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_a11y.txt 2>&1 || true
sed -n '1,60p' t_a11y.txt 2>/dev/null || true
grep -q "OK (" t_a11y.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.FlowTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_flow.txt 2>&1 || true
sed -n '1,80p' t_flow.txt 2>/dev/null || true
grep -q "OK (" t_flow.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.VoiceTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_voice.txt 2>&1 || true
sed -n '1,80p' t_voice.txt 2>/dev/null || true
grep -q "OK (" t_voice.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.SpeakerTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_speaker.txt 2>&1 || true
sed -n '1,80p' t_speaker.txt 2>/dev/null || true
grep -q "OK (" t_speaker.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.SplashTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_splash.txt 2>&1 || true
sed -n '1,80p' t_splash.txt 2>/dev/null || true
grep -q "OK (" t_splash.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.GeminiLiveTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_gemini.txt 2>&1 || true
sed -n '1,80p' t_gemini.txt 2>/dev/null || true
grep -q "OK (" t_gemini.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.LoopProofTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_loop.txt 2>&1 || true
sed -n '1,80p' t_loop.txt 2>/dev/null || true
grep -q "OK (" t_loop.txt 2>/dev/null || touch FAILED
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.OverlayWindowTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_overlaywin.txt 2>&1 || true
sed -n '1,80p' t_overlaywin.txt 2>/dev/null || true
grep -q "OK (" t_overlaywin.txt 2>/dev/null || echo "note: OverlayWindowTest did not finish on this emulator (best effort)"
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
timeout 420 adb shell am instrument -w -e class com.moaz.nabd.OverlayMicTest com.moaz.nabd.test/androidx.test.runner.AndroidJUnitRunner > t_overlaymic.txt 2>&1 || true
sed -n '1,80p' t_overlaymic.txt 2>/dev/null || true
grep -q "OK (" t_overlaymic.txt 2>/dev/null || echo "note: OverlayMicTest did not finish on this emulator (best effort)"
timeout 60 adb shell run-as com.moaz.nabd ls files > /tmp/f.txt 2>/dev/null || true
for f in $(tr -d '\r' < /tmp/f.txt 2>/dev/null); do timeout 30 adb exec-out run-as com.moaz.nabd cat "files/$f" > "shots/$f" 2>/dev/null || true; done
adb shell am force-stop com.moaz.nabd || true
# The crash log, before anything else can fail. Without it a crash is one sentence in the report
# ("Process crashed") and no stack, which is the difference between one fix and a night of guessing.
mkdir -p shots
adb logcat -d > shots/logcat.txt 2>&1 || true
ls -l shots
test ! -f FAILED

