#!/usr/bin/env python3
"""Drive the real APK on an emulator and photograph what a person would actually see.

Nothing here changes the app: it installs the APK, taps the same buttons he taps, feeds a
recognised sentence through the debug receiver the app already ships for this, and takes
screenshots. The output is shots/ plus a printed timeline, so a claim like "the orb goes back to
listening" can be checked against frames and timestamps instead of taken on trust.

Run from the repository root:  python3 tools/verify-emulator.py
Environment: APK_DIR (default apks), SHOTS (default shots).
"""
import json
import os
import re
import subprocess
import sys
import time

APK_DIR = os.environ.get("APK_DIR", "apks")
SHOTS = os.environ.get("SHOTS", "shots")
os.makedirs(SHOTS, exist_ok=True)

T0 = time.time()
TIMELINE = []


def note(msg):
    line = "[%7.2fs] %s" % (time.time() - T0, msg)
    print(line, flush=True)
    TIMELINE.append(line)


def adb(*args, timeout=180):
    try:
        return subprocess.run(("adb",) + args, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        note("adb timeout: %s" % " ".join(args))
        return subprocess.CompletedProcess(args, 1, "", "timeout")


def shell(*args, timeout=180):
    return adb("shell", *args, timeout=timeout)


def shot(name):
    path = os.path.join(SHOTS, name + ".png")
    try:
        p = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=120)
    except subprocess.TimeoutExpired:
        note("screencap timeout for " + name)
        return None
    with open(path, "wb") as f:
        f.write(p.stdout)
    note("shot %s (%d bytes)" % (name, len(p.stdout)))
    return path


DUMP_N = [0]


def dump(tag="dump"):
    """The accessibility tree as it is right now, saved: it is evidence, not a scratch read."""
    shell("uiautomator", "dump", "/sdcard/ui.xml")
    p = adb("exec-out", "cat", "/sdcard/ui.xml")
    xml = p.stdout or ""
    DUMP_N[0] += 1
    path = os.path.join(SHOTS, "dump-%02d-%s.xml" % (DUMP_N[0], tag))
    with open(path, "w", encoding="utf-8") as f:
        f.write(xml)
    return xml


def centre(xml, needle):
    """Centre of the first node whose attributes mention `needle`."""
    for m in re.finditer(r"<node[^>]*>", xml):
        tag = m.group(0)
        if needle in tag:
            b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
            if b:
                x1, y1, x2, y2 = (int(v) for v in b.groups())
                if x2 > x1 and y2 > y1:
                    return ((x1 + x2) // 2, (y1 + y2) // 2)
    return None


def wait_for(needle, timeout=45.0, label=None):
    end = time.time() + timeout
    while time.time() < end:
        pt = centre(dump(), needle)
        if pt:
            note("on screen: %s at %s" % (label or needle, pt))
            return pt
        time.sleep(0.8)
    note("NOT on screen after %ss: %s" % (int(timeout), label or needle))
    return None


def tap(pt, why=""):
    if not pt:
        note("cannot tap, nothing found: " + why)
        return False
    shell("input", "tap", str(pt[0]), str(pt[1]))
    note("tapped %s %s" % (pt, why))
    return True


def notification_text():
    """What the floating orb's own notification says, which follows its state."""
    p = shell("dumpsys", "notification", "--noredact")
    out = p.stdout or ""
    for block in out.split("NotificationRecord"):
        if "com.moaz.nabd" in block:
            m = re.search(r"android\.text=String \(([^)]*)\)", block)
            if m:
                return m.group(1)
            m = re.search(r"android\.title=String \(([^)]*)\)", block)
            if m:
                return m.group(1)
    return ""


def watch(prefix, seconds, every=0.25):
    """Poll the notification text, which is what the orb's own state writes, and time each change."""
    samples = []
    end = time.time() + seconds
    last = None
    while time.time() < end:
        t = round(time.time() - T0, 2)
        text = notification_text()
        if text != last:
            note("STATE %s t=%.2f %r" % (prefix, t, text))
            last = text
        samples.append({"t": t, "text": text})
        time.sleep(every)
    with open(os.path.join(SHOTS, prefix + "-states.json"), "w") as f:
        json.dump(samples, f, ensure_ascii=False, indent=1)
    return samples


def burst(prefix, seconds, every=0.4, poll=False):
    frames = []
    end = time.time() + seconds
    i = 0
    while time.time() < end:
        t = round(time.time() - T0, 2)
        path = os.path.join(SHOTS, "%s-%02d.png" % (prefix, i))
        try:
            p = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60)
            with open(path, "wb") as f:
                f.write(p.stdout)
            name = os.path.basename(path)
        except subprocess.TimeoutExpired:
            name = None
        frames.append({"t": t, "frame": name,
                       "notification": notification_text() if poll else ""})
        note("frame %s t=%.2f" % (name or "-", t))
        i += 1
        time.sleep(every)
    with open(os.path.join(SHOTS, prefix + "-frames.json"), "w") as f:
        json.dump(frames, f, ensure_ascii=False, indent=1)
    return frames


def wait_idle(timeout=45.0):
    """The orb ignores a command that arrives while it is still working, so wait for the idle text."""
    end = time.time() + timeout
    while time.time() < end:
        if "يا نبض" in notification_text():
            note("orb is idle again")
            return True
        time.sleep(0.6)
    note("the orb never said it was idle within %ss" % int(timeout))
    return False


def broadcast(text):
    # One string, quoted for the device's own shell: without the quotes adb splits the Arabic
    # sentence on its spaces and `am` reads the second word as a package name (run 52821292686
    # sent `pkg=كام` and nothing ran).
    cmd = ("am broadcast -a com.moaz.nabd.DEBUG_HEARD "
           "-n com.moaz.nabd/com.moaz.nabd.DebugHeardReceiver -e text '%s'" % text)
    p = shell(cmd)
    note("broadcast %r -> %s" % (text, (p.stdout or p.stderr or "").strip().replace("\n", " ")))
    return p


def record(seconds):
    """A video of the same seconds, so the motion can be watched and not only sampled."""
    try:
        return subprocess.Popen(["adb", "shell", "screenrecord", "--time-limit", str(seconds),
                                 "--bit-rate", "4000000", "/sdcard/seq.mp4"])
    except Exception as e:
        note("screenrecord did not start: %s" % e)
        return None


def main():
    # ---- the phone is up -------------------------------------------------
    end = time.time() + 240
    while time.time() < end:
        if (shell("getprop", "sys.boot_completed").stdout or "").strip() == "1":
            break
        time.sleep(2)
    note("boot_completed=" + (shell("getprop", "sys.boot_completed").stdout or "").strip())
    note("model=" + (shell("getprop", "ro.product.model").stdout or "").strip()
         + " sdk=" + (shell("getprop", "ro.build.version.sdk").stdout or "").strip()
         + " size=" + (shell("wm", "size").stdout or "").strip().replace("\n", " "))
    note("tts engine=" + (shell("settings", "get", "secure", "tts_default_synth").stdout or "").strip())
    try:
        with open(os.path.join(APK_DIR, "WHERE_THIS_APK_CAME_FROM")) as f:
            note("apk source: " + f.read().strip())
    except OSError:
        pass
    shell("settings", "put", "global", "hide_error_dialogs", "1")
    shell("input", "keyevent", "82")

    release_apk = os.path.join(APK_DIR, "nabd.apk")
    debug_apk = os.path.join(APK_DIR, "nabd-debug.apk")
    for apk in (release_apk, debug_apk):
        note("%s exists=%s size=%s" % (apk, os.path.exists(apk),
                                       os.path.getsize(apk) if os.path.exists(apk) else "-"))

    # logcat from the first moment, so a crash or a dead emulator has a record
    cat = subprocess.Popen(["adb", "logcat", "-v", "time"], stdout=open(os.path.join(SHOTS, "logcat-live.txt"), "w"),
                           stderr=subprocess.STDOUT)

    # ---- 1. the release APK as it is published, when asked for ----------
    if os.environ.get("VERIFY_RELEASE") == "1" and os.path.exists(release_apk):
        p = adb("install", "-r", release_apk, timeout=300)
        note("install release rc=%s %s" % (p.returncode, (p.stdout or p.stderr).strip().replace("\n", " ")[-200:]))
        for perm in ("android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS"):
            shell("pm", "grant", "com.moaz.nabd", perm)
        shell("appops", "set", "com.moaz.nabd", "SYSTEM_ALERT_WINDOW", "allow")
        shell("am", "force-stop", "com.moaz.nabd")
        shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
        time.sleep(6.0)
        shot("00-release-home")
        dump("release-home")
        shell("am", "force-stop", "com.moaz.nabd")

    # ---- 2. the debug APK: the same code, plus the door the emulator needs
    if os.path.exists(debug_apk):
        p = adb("install", "-r", debug_apk, timeout=300)
        note("install debug rc=%s %s" % (p.returncode, (p.stdout or p.stderr).strip().replace("\n", " ")[-200:]))
    for perm in ("android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS"):
        shell("pm", "grant", "com.moaz.nabd", perm)
    shell("appops", "set", "com.moaz.nabd", "SYSTEM_ALERT_WINDOW", "allow")
    shell("am", "force-stop", "com.moaz.nabd")
    shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
    time.sleep(7.0)
    shot("01-home")
    home_xml = dump("home")
    for needle in ("open-log", "overlay-toggle", "notify-toggle", "control-toggle", "replay-intro"):
        note("home has %-15s = %s" % (needle, needle in home_xml))

    # ---- 3. the floating orb, started from the button he presses ---------
    toggle = centre(home_xml, 'content-desc="overlay-toggle"')
    if tap(toggle, "overlay-toggle"):
        time.sleep(4.0)
        shot("02-overlay-started")
        note("overlay notification=%r" % notification_text())
        note("OverlayService running=%s" % ("OverlayService" in (shell("dumpsys", "activity", "services", "com.moaz.nabd").stdout or "")))

        # ---- 3b. is the orb actually on top of other screens? -------------
        # The suite says it is missing over the launcher; the frames from earlier runs show it
        # over Settings. Both are photographed here, with nothing else going on.
        shell("input", "keyevent", "3")
        time.sleep(3.0)
        shot("02b-launcher-with-orb")
        note("launcher: foreground app = " + (shell("dumpsys", "activity", "activities").stdout or "").split("mResumedActivity")[-1][:120].replace("\n", " "))
        shell("am", "start", "-a", "android.settings.SETTINGS")
        time.sleep(3.0)
        shot("02c-settings-with-orb")
        shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
        time.sleep(2.0)

        # ---- 4. a command that needs no screen control: the timing --------
        wait_idle()
        broadcast("البطارية كام")
        time.sleep(1.0)
        shot("03-cmd-battery-early")
        watch("03-timing-battery", 22.0, every=0.4)
        shot("04-cmd-battery-after")

        # ---- 5. a command that needs the screen, which is switched off ----
        wait_idle()
        broadcast("افتح الكاميرا")
        time.sleep(1.0)
        shot("05-cmd-camera-early")
        watch("05-timing-camera", 14.0, every=0.4)
        shot("06-cmd-camera-after")

    # ---- 5b. the cursor and the tap, with the screen control switched on --
    # He keeps reporting that a tap lands in the wrong place. That cannot be answered without
    # the service that moves the cursor, so it is switched on here through the phone's own
    # setting - the same switch he turns on himself - and a command that has to press something
    # is fed in. The app logs every press with the coordinates it used, so the log is the proof.
    shell("settings", "put", "secure", "enabled_accessibility_services",
          "com.moaz.nabd/com.moaz.nabd.NabdAccessibility")
    shell("settings", "put", "secure", "accessibility_enabled", "1")
    time.sleep(2.5)
    note("accessibility services = " + (shell("settings", "get", "secure",
         "enabled_accessibility_services").stdout or "").strip())
    wait_idle()
    broadcast("افتح الإعدادات")
    time.sleep(7.0)
    wait_idle()
    # Opening Settings is an intent: nothing is pressed, so no cursor is ever drawn. The press
    # is what has to be watched, so the next sentence is one whose only outcome is a tap.
    # «دوس على الواي فاي» is answered as a status question before any press happens, so the
    # press is tested inside our own app instead: the dock's expenses tab can only be reached
    # by pressing it, and nothing can answer it as a status.
    shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
    time.sleep(3.0)
    # The strip is read before the press, because the press changes the tab and the strip is
    # only on the home tab.
    shot("06a-home-before-press")
    before = dump("before-press")
    note("history strip before the press = %s (%d rows)"
         % ("آخر الأوامر" in before, before.count('content-desc="last:')))
    broadcast("دوس على المصاريف")
    burst("06-cursor-and-tap", 16.0, every=0.3)
    shot("06b-after-tap")

    # ---- 5c. two commands back to back, no wait between them -------------
    # He talks in bursts. A second sentence that arrives while the first is still being
    # answered used to be dropped in silence, so both are sent and the log is checked for both.
    wait_idle()
    broadcast("افتح الإعدادات")
    time.sleep(0.6)
    broadcast("البطارية كام")
    time.sleep(10.0)
    shot("07b-back-to-back")

    # ---- 6. back inside the app: the history strip and the log -----------
    shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
    time.sleep(4.0)
    shot("07-home-with-history")
    hist = dump("history")
    note("history strip on screen = %s" % ("آخر الأوامر" in hist))
    note("history rows on screen   = %d" % hist.count('content-desc="last:'))
    log_btn = centre(hist, 'content-desc="open-log"')
    if log_btn:
        tap(log_btn, "open-log")
        time.sleep(2.0)
        shot("08-log-screen")
        dump("log-screen")
    else:
        note("the log button is NOT in the accessibility tree of the home screen")
        shot("08-log-unreachable")

    # ---- 7. what the app wrote down --------------------------------------
    p = shell("run-as", "com.moaz.nabd", "cat", "/data/data/com.moaz.nabd/shared_prefs/nabd_log.xml")
    with open(os.path.join(SHOTS, "nabd_log.xml"), "w") as f:
        f.write(p.stdout or "")
    note("the on-phone log:")
    for line in (p.stdout or "").splitlines():
        print("    " + line, flush=True)

    try:
        cat.terminate()
    except Exception:
        pass
    p = adb("logcat", "-d", "-v", "time")
    with open(os.path.join(SHOTS, "logcat.txt"), "w") as f:
        f.write(p.stdout or "")
    crashes = [l for l in (p.stdout or "").splitlines() if "FATAL EXCEPTION" in l]
    note("FATAL EXCEPTION lines in logcat: %d" % len(crashes))
    for l in crashes[:5]:
        print("    " + l, flush=True)

    with open(os.path.join(SHOTS, "timeline.txt"), "w") as f:
        f.write("\n".join(TIMELINE) + "\n")
    note("done")


if __name__ == "__main__":
    try:
        main()
    except Exception as e:  # a verification run must still hand back its pictures
        note("FAILED: %s: %s" % (type(e).__name__, e))
        with open(os.path.join(SHOTS, "timeline.txt"), "w") as f:
            f.write("\n".join(TIMELINE) + "\n")
        sys.exit(1)
