#!/usr/bin/env python3
"""Hunt for defects in the commands and the execution, on a real emulator.

Nothing here changes the app. It installs one exact APK, starts the floating orb the way he
starts it, feeds recognised sentences through the debug receiver the app already ships for the
emulator, and writes down three things for every sentence:

  * what the app answered (its own on-phone log, verbatim),
  * what the orb was showing at that moment (its notification line),
  * a screenshot of the screen.

The output is hunt-shots/ plus results.json / results.txt. A defect claim from this file is meant
to be checkable against those, not taken on trust.
"""
import html
import json
import os
import re
import subprocess
import sys
import time

APK_DIR = os.environ.get("APK_DIR", "apks")
SHOTS = os.environ.get("SHOTS", "hunt-shots")
os.makedirs(SHOTS, exist_ok=True)

T0 = time.time()
DEADLINE = T0 + float(os.environ.get("HUNT_BUDGET_SECONDS", 2100))
TIMELINE = []
RESULTS = []

PREFS = "/data/data/com.moaz.nabd/shared_prefs/nabd_log.xml"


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
    return path


DUMP_N = [0]


def dump(tag="dump"):
    shell("uiautomator", "dump", "/sdcard/ui.xml")
    p = adb("exec-out", "cat", "/sdcard/ui.xml")
    xml = p.stdout or ""
    DUMP_N[0] += 1
    with open(os.path.join(SHOTS, "dump-%02d-%s.xml" % (DUMP_N[0], tag)), "w", encoding="utf-8") as f:
        f.write(xml)
    return xml


def centre(xml, needle):
    for m in re.finditer(r"<node[^>]*>", xml):
        tag = m.group(0)
        if needle in tag:
            b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
            if b:
                x1, y1, x2, y2 = (int(v) for v in b.groups())
                if x2 > x1 and y2 > y1:
                    return ((x1 + x2) // 2, (y1 + y2) // 2)
    return None


def tap(pt, why=""):
    if not pt:
        note("cannot tap, nothing found: " + why)
        return False
    shell("input", "tap", str(pt[0]), str(pt[1]))
    return True


# ---------------------------------------------------------------- the app's own records

def log_lines():
    p = shell("run-as", "com.moaz.nabd", "cat", PREFS)
    raw = p.stdout or ""
    m = re.search(r'<string name="lines">(.*?)</string>', raw, re.S)
    if not m:
        return []
    try:
        return json.loads(html.unescape(m.group(1)))
    except Exception:
        return []


def notification_text():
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


def overlay_running():
    return "OverlayService" in (shell("dumpsys", "activity", "services", "com.moaz.nabd").stdout or "")


def idle(timeout=6.0):
    """The orb is waiting for «يا نبض» again, which is the only state a new command is heard in."""
    end = time.time() + timeout
    while time.time() < end:
        if "يا نبض" in notification_text():
            return True
        time.sleep(0.4)
    return False


def start_overlay():
    """The same two presses he makes: open the app, press the orb switch."""
    shell("am", "force-stop", "com.moaz.nabd")
    time.sleep(0.4)
    shell("am", "start", "-W", "-n", "com.moaz.nabd/.MainActivity")
    end = time.time() + 25
    pt = None
    while time.time() < end:
        xml = dump("home")
        pt = centre(xml, 'content-desc="overlay-toggle"')
        if pt:
            break
        time.sleep(1.0)
    if not pt:
        # A permission dialog or a system sheet can sit in front of the home screen. Answer it and
        # look again rather than ending the run silently.
        for word in ("Allow", "السماح", "موافق", "OK", "While using the app"):
            pt = centre(xml, word)
            if pt:
                tap(pt, "dismiss " + word)
                time.sleep(1.5)
                xml = dump("home-after-dialog")
                pt = centre(xml, 'content-desc="overlay-toggle"')
                if pt:
                    break
    if not pt:
        note("the overlay switch is not on the home screen - cannot start the orb")
        return False
    tap(pt, "overlay-toggle")
    end = time.time() + 15
    while time.time() < end:
        if overlay_running() and "يا نبض" in notification_text():
            return True
        time.sleep(0.8)
    note("the orb did not come up saying «يا نبض» (running=%s, notif=%r)"
         % (overlay_running(), notification_text()))
    return overlay_running()


def ready():
    """Make sure the orb is up and waiting. A command sent while it is working is dropped."""
    if not overlay_running():
        note("the orb is not running - starting it")
        return start_overlay()
    # Waiting is cheaper than restarting: a restart is what made the timer answers in pass 1
    # untrustworthy, because the countdown died with the process.
    if idle(25.0):
        return True
    note("the orb is not idle (%r) - restarting it" % notification_text())
    return start_overlay()


def broadcast(text):
    cmd = ("am broadcast -a com.moaz.nabd.DEBUG_HEARD "
           "-n com.moaz.nabd/com.moaz.nabd.DebugHeardReceiver -e text '%s'" % text)
    p = shell(cmd)
    return (p.stdout or p.stderr or "").strip().replace("\n", " ")


def ask(n, slug, sentence, wait=14.0, shot_delay=1.2):
    """One sentence, one answer, one screenshot - and what the orb was showing at the time."""
    entry = {"n": n, "slug": slug, "said": sentence}
    if time.time() > DEADLINE:
        entry["answer"] = "(budget exhausted, not run)"
        RESULTS.append(entry)
        return entry
    restarted = False
    if not ready():
        restarted = True
        note("could not get a listening orb for %r" % sentence)
    before = log_lines()
    seen = set(before)
    t_sent = time.time()
    entry["broadcast"] = broadcast(sentence)
    line = None
    end = time.time() + wait
    # The answer is written faster than the first poll, so this waits for the first new line that
    # is not the orb's own «رجعت أسمع» - which is written straight after the answer and used to
    # be the only thing this harness recorded.
    while time.time() < end:
        for l in log_lines():
            if l in seen:
                continue
            seen.add(l)
            if "رجعت أسمع" in l:
                continue
            line = l
            break
        if line:
            break
        time.sleep(0.25)
    entry["seconds"] = round(time.time() - t_sent, 2)
    entry["answer"] = line or "(no log line: the command never reached the brain)"
    entry["restarted_before"] = restarted
    entry["notification"] = notification_text()
    time.sleep(shot_delay)
    shot("%02d-%s" % (n, slug))
    entry["orb_after"] = notification_text()
    note("#%02d %r -> %s" % (n, sentence, entry["answer"]))
    RESULTS.append(entry)
    return entry


def main():
    # ---- the phone is up -------------------------------------------------
    end = time.time() + 300
    while time.time() < end:
        if (shell("getprop", "sys.boot_completed").stdout or "").strip() == "1":
            break
        time.sleep(2)
    note("boot_completed=" + (shell("getprop", "sys.boot_completed").stdout or "").strip())
    note("model=" + (shell("getprop", "ro.product.model").stdout or "").strip()
         + " sdk=" + (shell("getprop", "ro.build.version.sdk").stdout or "").strip())
    try:
        with open(os.path.join(APK_DIR, "WHERE_THIS_APK_CAME_FROM")) as f:
            note("apk source: " + f.read().strip())
    except OSError:
        pass
    p = subprocess.run(["sha256sum"] + [os.path.join(APK_DIR, f) for f in ("nabd.apk", "nabd-debug.apk")],
                       capture_output=True, text=True)
    note("apk digests:\n" + (p.stdout or ""))
    shell("settings", "put", "global", "hide_error_dialogs", "1")
    shell("input", "keyevent", "82")

    cat = subprocess.Popen(["adb", "logcat", "-v", "time"],
                           stdout=open(os.path.join(SHOTS, "logcat-live.txt"), "w"),
                           stderr=subprocess.STDOUT)

    debug_apk = os.path.join(APK_DIR, "nabd-debug.apk")
    p = adb("install", "-r", debug_apk, timeout=300)
    note("install debug rc=%s %s" % (p.returncode, (p.stdout or p.stderr).strip().replace("\n", " ")[-200:]))
    # Granted up front, so the app's own permission dialog never sits in front of the home screen
    # and hides the orb switch from this harness (it did, and the rest of that run was silent).
    for perm in ("android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS",
                 "android.permission.READ_CONTACTS", "android.permission.CALL_PHONE"):
        shell("pm", "grant", "com.moaz.nabd", perm)
    shell("appops", "set", "com.moaz.nabd", "SYSTEM_ALERT_WINDOW", "allow")
    # The screen control starts OFF, which is how the app is the first time he opens it.
    shell("settings", "put", "secure", "enabled_accessibility_services", "null")
    shell("settings", "put", "secure", "accessibility_enabled", "0")

    # A clean log, so every line in the record below was written by this run.
    shell("run-as", "com.moaz.nabd", "sh", "-c", "rm -f " + PREFS)
    start_overlay()
    shot("00-start")

    n = 0

    def step(slug, sentence, **kw):
        nonlocal n
        n += 1
        return ask(n, slug, sentence, **kw)

    # ---- 1. the screen control is off: every screen command must say so ----
    step("screen-read-off", "اقرا الشاشة")
    step("tap-off", "دوس على المصاريف")
    step("type-off", "اكتب مرحبا")
    step("scroll-off", "انزل")
    step("back-off", "ارجع")

    # ---- 2. opening apps, and apps that are not on the phone --------------
    step("open-settings", "افتح الإعدادات", wait=20)
    step("open-whatsapp-word", "افتح واتس", wait=20)
    step("open-camera", "افتح الكاميرا", wait=20)
    step("open-youtube", "افتح يوتيوب", wait=20)
    step("open-nothing", "افتح")
    step("open-facebook", "افتح الفيسبوك", wait=20)
    step("run-chrome", "شغل الكروم", wait=20)
    step("get-calculator", "هاتلي الحاسبة", wait=20)
    step("open-settings-wifi", "افتح الإعدادات على الواي فاي", wait=20)
    step("open-bluetooth", "افتح البلوتوث", wait=20)
    step("open-light", "افتح النور", wait=20)

    # ---- 3. the phone's own state ----------------------------------------
    step("battery", "البطارية كام")
    step("network", "النت")
    step("volume-read", "الصوت كام")
    step("phone-state", "حالة الفون")
    step("notifications", "ايه الجديد")

    # ---- 4. things a person expects a phone assistant to do ---------------
    step("volume-up", "كبر الصوت")
    step("volume-down", "وطي الصوت")
    step("volume-mute", "اكتم الصوت")
    step("flash-on", "شغل الفلاش")
    step("flash-off", "اقفل الفلاش")
    step("music-play", "شغل الموسيقى")
    step("music-stop", "وقف الموسيقى")
    step("copy", "انسخ")
    step("paste", "الصق")
    step("go-home", "روح للرئيسية")
    step("recents", "افتح التطبيقات اللي فاتحة")
    step("shade", "افتح شريط الإشعارات")
    step("lock", "اقفل الشاشة")

    # ---- 5. timers, including two at once and the ones he asks about ------
    step("timer-3", "تايمر 3 دقايق")
    step("timer-5-again", "تايمر 5 دقايق")
    step("timer-left", "فاضل كام في التايمر")
    step("timer-pause", "وقف التايمر")
    step("timer-resume", "كمل التايمر")
    step("timer-cancel", "الغي التايمر")

    # ---- 6. reminders ----------------------------------------------------
    step("remind-tomorrow", "فكرني بكرة الساعة 9 الصبح أجيب دوا")
    step("remind-no-time", "فكرني أجيب دوا")
    step("remind-nabnehni", "نبهني بعد ساعة")
    step("remind-half-hour", "ذكرني بعد نص ساعة")
    step("remind-bad-hour", "فكرني الساعة 25")
    step("remind-nothing", "فكرني")

    # ---- 7. money and tasks ----------------------------------------------
    step("spend-coffee", "دفعت 50 جنيه قهوة")
    step("spend-words", "دفعت مية وخمسين بنزين")
    step("spend-question", "صرفت كام النهاردة")
    step("money-what", "ايه مالي")
    step("spend-no-amount", "دفعت")
    step("task-add", "ضيف مهمة أذاكر")
    step("task-lazem", "لازم أروح الدكتور")
    step("task-alone", "مهمة")

    # ---- 8. undo, repeat, what happened ----------------------------------
    step("undo", "تراجع")
    step("repeat", "كرر")
    step("what-happened", "ايه اللي حصل")

    # ---- 9. calling and WhatsApp -----------------------------------------
    step("call-by-name", "اتصل بماما", wait=20)
    step("call-by-number", "كلم 01000000000", wait=20)
    step("whatsapp-contact", "ابعت رسالة لروري على واتساب", wait=20)
    step("whatsapp-open", "افتح واتساب", wait=20)

    # ---- 10. the half-words ---------------------------------------------
    step("half-nabbehni", "نبهني")
    step("half-doos", "دوس")
    step("half-screen", "الشاشة")
    step("half-net", "النت واقع")

    # ---- 11. two sentences back to back ---------------------------------
    if ready():
        before = log_lines()
        top = before[0] if before else ""
        broadcast("البطارية كام")
        broadcast("الصوت كام")
        time.sleep(12.0)
        lines = log_lines()
        new = []
        for l in lines:
            if l == top:
                break
            new.append(l)
        RESULTS.append({"n": 900, "slug": "back-to-back", "said": "البطارية كام + الصوت كام (بدون انتظار)",
                        "answer": " | ".join(reversed(new)) or "(nothing logged)",
                        "notification": notification_text()})
        shot("90-back-to-back")
        note("back to back -> %r" % (new,))

    # ---- 12. the screen control switched on ------------------------------
    shell("settings", "put", "secure", "enabled_accessibility_services",
          "com.moaz.nabd/com.moaz.nabd.NabdAccessibility")
    shell("settings", "put", "secure", "accessibility_enabled", "1")
    time.sleep(3.0)
    note("accessibility = " + (shell("settings", "get", "secure", "enabled_accessibility_services").stdout or "").strip())
    step("screen-read-on", "اقرا الشاشة")
    step("tap-on", "دوس على المصاريف", wait=18)
    step("type-on", "اكتب مرحبا", wait=18)
    step("scroll-on", "انزل", wait=18)

    # ---- 13. airplane mode ----------------------------------------------
    shell("settings", "put", "global", "airplane_mode_on", "1")
    shell("am", "broadcast", "-a", "android.intent.action.AIRPLANE_MODE", "--ez", "state", "true")
    time.sleep(3.0)
    step("network-airplane", "النت")
    shell("settings", "put", "global", "airplane_mode_on", "0")
    shell("am", "broadcast", "-a", "android.intent.action.AIRPLANE_MODE", "--ez", "state", "false")
    time.sleep(3.0)

    # ---- 14. the screen locked ------------------------------------------
    shell("input", "keyevent", "26")
    time.sleep(2.0)
    step("locked-battery", "البطارية كام")
    shot("95-locked")
    shell("input", "keyevent", "26")
    time.sleep(1.0)
    shell("input", "keyevent", "82")
    time.sleep(1.5)
    shell("input", "swipe", "540", "1800", "540", "600")
    time.sleep(1.5)

    # ---- 15. the microphone permission taken away ------------------------
    shell("pm", "revoke", "com.moaz.nabd", "android.permission.RECORD_AUDIO")
    start_overlay()
    shot("96-no-mic")
    RESULTS.append({"n": 950, "slug": "no-mic", "said": "(microphone permission refused)",
                    "answer": "orb running=%s notif=%r" % (overlay_running(), notification_text())})
    shell("pm", "grant", "com.moaz.nabd", "android.permission.RECORD_AUDIO")

    # ---- 16. what the app wrote down ------------------------------------
    p = shell("run-as", "com.moaz.nabd", "cat", PREFS)
    with open(os.path.join(SHOTS, "nabd_log.xml"), "w", encoding="utf-8") as f:
        f.write(p.stdout or "")

    try:
        cat.terminate()
    except Exception:
        pass
    p = adb("logcat", "-d", "-v", "time")
    with open(os.path.join(SHOTS, "logcat.txt"), "w") as f:
        f.write(p.stdout or "")
    crashes = [l for l in (p.stdout or "").splitlines() if "FATAL EXCEPTION" in l]
    note("FATAL EXCEPTION lines in logcat: %d" % len(crashes))

    with open(os.path.join(SHOTS, "results.json"), "w", encoding="utf-8") as f:
        json.dump(RESULTS, f, ensure_ascii=False, indent=1)
    with open(os.path.join(SHOTS, "results.txt"), "w", encoding="utf-8") as f:
        for r in RESULTS:
            f.write("#%s %s\n  said: %s\n  answer: %s\n  notif: %s\n\n"
                    % (r.get("n"), r.get("slug"), r.get("said"), r.get("answer"), r.get("notification")))
    with open(os.path.join(SHOTS, "timeline.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(TIMELINE) + "\n")
    note("done: %d sentences recorded" % len(RESULTS))


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        note("FAILED: %s: %s" % (type(e).__name__, e))
        with open(os.path.join(SHOTS, "results.json"), "w", encoding="utf-8") as f:
            json.dump(RESULTS, f, ensure_ascii=False, indent=1)
        with open(os.path.join(SHOTS, "timeline.txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(TIMELINE) + "\n")
        sys.exit(1)
