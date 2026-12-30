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


def dump():
    shell("uiautomator", "dump", "/sdcard/ui.xml")
    p = adb("exec-out", "cat", "/sdcard/ui.xml")
    return p.stdout or ""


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


def burst(prefix, seconds, every=0.4):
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
        frames.append({"t": t, "frame": name, "notification": notification_text()})
        note("frame %s t=%.2f" % (name or "-", t))
        i += 1
        time.sleep(every)
    with open(os.path.join(SHOTS, prefix + "-frames.json"), "w") as f:
        json.dump(frames, f, ensure_ascii=False, indent=1)
    return frames


def broadcast(text):
    p = shell("am", "broadcast", "-a", "com.moaz.nabd.DEBUG_HEARD",
              "-n", "com.moaz.nabd/com.moaz.nabd.DebugHeardReceiver", "-e", "text", text)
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
         + " sdk=" + (shell("getprop", "ro.build.version.sdk").stdout or "").strip())
    note("tts engine=" + (shell("settings", "get", "secure", "tts_default_synth").stdout or "").strip())
    shell("settings", "put", "global", "hide_error_dialogs", "1")
    shell("input", "keyevent", "82")

    release_apk = os.path.join(APK_DIR, "nabd.apk")
    debug_apk = os.path.join(APK_DIR, "nabd-debug.apk")
    for apk in (release_apk, debug_apk):
        note("%s exists=%s size=%s" % (apk, os.path.exists(apk),
                                       os.path.getsize(apk) if os.path.exists(apk) else "-"))

    # ---- 1. the release APK, exactly as it is published ------------------
    if os.path.exists(release_apk):
        p = adb("install", "-r", release_apk, timeout=300)
        note("install release rc=%s %s" % (p.returncode, (p.stdout or p.stderr).strip().replace("\n", " ")[-300:]))
        shell("pm", "grant", "com.moaz.nabd", "android.permission.RECORD_AUDIO")
        shell("pm", "grant", "com.moaz.nabd", "android.permission.POST_NOTIFICATIONS")
        shell("appops", "set", "com.moaz.nabd", "SYSTEM_ALERT_WINDOW", "allow")
        shell("am", "force-stop", "com.moaz.nabd")
        shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
        time.sleep(1.2)
        shot("01-launch-release")
        home = wait_for('content-desc="open-log"', 60, "home (log button)")
        shot("02-home-release")
        if home:
            tap(home, "open-log")
            if wait_for('"السجل"', 20, "the log screen"):
                shot("03-log-release")
            shell("input", "keyevent", "4")
            time.sleep(1.0)
        shell("am", "force-stop", "com.moaz.nabd")

    # ---- 2. the debug APK: the same code, plus the door the emulator needs
    if os.path.exists(debug_apk):
        p = adb("install", "-r", debug_apk, timeout=300)
        note("install debug rc=%s %s" % (p.returncode, (p.stdout or p.stderr).strip().replace("\n", " ")[-300:]))
    for perm in ("android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS"):
        shell("pm", "grant", "com.moaz.nabd", perm)
    shell("appops", "set", "com.moaz.nabd", "SYSTEM_ALERT_WINDOW", "allow")
    shell("am", "force-stop", "com.moaz.nabd")
    shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
    home = wait_for('content-desc="open-log"', 60, "home after the splash")
    shot("04-home")

    # ---- 3. the floating orb, started from the button he presses ---------
    toggle = centre(dump(), 'content-desc="overlay-toggle"')
    if tap(toggle, "overlay-toggle"):
        time.sleep(3.0)
        shot("05-overlay-started")
        running = shell("dumpsys", "activity", "services", "com.moaz.nabd").stdout or ""
        note("OverlayService running=%s" % ("OverlayService" in running))
        note("overlay notification=%r" % notification_text())

        # ---- 4. a command that needs no screen control: the timing --------
        rec = record(26)
        broadcast("البطارية كام")
        watch("06-timing-battery", 20.0, every=0.25)
        if rec:
            rec.wait(timeout=60)
        adb("pull", "/sdcard/seq.mp4", os.path.join(SHOTS, "06-timing-battery.mp4"), timeout=180)

        # ---- 5. the same command again, photographed ----------------------
        broadcast("البطارية كام")
        burst("07-frames-battery", 12.0, every=0.4)

        # ---- 6. a command that needs the screen, which is switched off ----
        broadcast("افتح الكاميرا")
        watch("08-timing-camera", 16.0, every=0.25)

    # ---- 7. back inside the app: the history strip and the log -----------
    shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
    if wait_for('content-desc="open-log"', 40, "home again"):
        shot("09-home-with-history")
        log_btn = centre(dump(), 'content-desc="open-log"')
        if tap(log_btn, "open-log"):
            if wait_for('"السجل"', 20, "the log screen"):
                shot("10-log-with-lines")
            shell("input", "keyevent", "4")

    # ---- 8. what the app wrote down, and whether it crashed --------------
    p = shell("run-as", "com.moaz.nabd", "cat", "/data/data/com.moaz.nabd/shared_prefs/nabd_log.xml")
    with open(os.path.join(SHOTS, "nabd_log.xml"), "w") as f:
        f.write(p.stdout or "")
    note("the on-phone log:")
    for line in (p.stdout or "").splitlines():
        print("    " + line, flush=True)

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
