# docs/SPLIT.md — who owns which file

Every file in this repository belongs to exactly one owner below, or to the shared list that goes
through main. The lists are generated from the repo's own file list and from `docs/owners.yml`, so
they cannot drift: a file added and not listed here shows up in `TREE.md` as **UNMAPPED**.

66 files in the repo: 50 owned by five workers, 16 shared.

## The rule, in one line

You edit your own files and nothing else. You may read everything. If you need a change in another
owner's file or in a shared file, ask main, who either makes it or tells the owner to.

## 1. `orb-and-design` — 12 files

The look and the motion: the orb, the opening sequence, the palette, the home screen surfaces and every resource Android draws from. Nothing here decides what the assistant does.

- `app/src/main/java/com/moaz/nabd/Orb.kt`
- `app/src/main/java/com/moaz/nabd/Splash.kt`
- `app/src/main/java/com/moaz/nabd/Theme.kt`
- `app/src/main/java/com/moaz/nabd/Home.kt`
- `app/src/main/java/com/moaz/nabd/Assets.kt`
- `app/src/main/res/drawable/ic_launcher.xml`
- `app/src/main/res/font/ibm_bold.ttf`
- `app/src/main/res/font/ibm_medium.ttf`
- `app/src/main/res/font/ibm_regular.ttf`
- `app/src/main/res/font/ibm_semibold.ttf`
- `app/src/main/res/values/strings.xml`
- `app/src/main/res/values/themes.xml`

Reads from other areas, and must not edit them: execution-and-brain (Commands.kt, Data.kt, NabdLog.kt)

## 2. `overlay-and-voice` — 5 files

The floating orb that lives over other apps and the voice around it: the window, the reply bubble, the listening loop, the cursor that travels to the target, the microphone, the speaker, the wake word and spoken numbers.

- `app/src/main/java/com/moaz/nabd/OverlayService.kt`
- `app/src/main/java/com/moaz/nabd/Cursor.kt`
- `app/src/main/java/com/moaz/nabd/Voice.kt`
- `app/src/main/java/com/moaz/nabd/WakeWord.kt`
- `app/src/main/java/com/moaz/nabd/Speech.kt`

Reads from other areas, and must not edit them: app-shell (MainActivity.kt); execution-and-brain (Commands.kt, Data.kt, Gemini.kt, Lessons.kt, NabdAccessibility.kt, NabdLog.kt); orb-and-design (Orb.kt, Theme.kt)

## 3. `execution-and-brain` — 15 files

What it understands and what it can do on the screen: the accessibility service that sees and taps, app and Settings knowledge, the teach-by-demonstration lessons, the Egyptian understanding layer, the command layer, the numbers, Gemini, the stored rows, timers, notifications and the on-phone log.

- `app/src/main/java/com/moaz/nabd/NabdAccessibility.kt`
- `app/src/main/java/com/moaz/nabd/AppKnowledge.kt`
- `app/src/main/java/com/moaz/nabd/Apps.kt`
- `app/src/main/java/com/moaz/nabd/SettingsScreens.kt`
- `app/src/main/java/com/moaz/nabd/Device.kt`
- `app/src/main/java/com/moaz/nabd/Lessons.kt`
- `app/src/main/java/com/moaz/nabd/Egyptian.kt`
- `app/src/main/java/com/moaz/nabd/Commands.kt`
- `app/src/main/java/com/moaz/nabd/Numbers.kt`
- `app/src/main/java/com/moaz/nabd/Gemini.kt`
- `app/src/main/java/com/moaz/nabd/Data.kt`
- `app/src/main/java/com/moaz/nabd/TimerService.kt`
- `app/src/main/java/com/moaz/nabd/NabdNotifications.kt`
- `app/src/main/java/com/moaz/nabd/NabdLog.kt`
- `app/src/main/res/xml/nabd_accessibility.xml`

Reads from other areas, and must not edit them: app-shell (MainActivity.kt); orb-and-design (Theme.kt); overlay-and-voice (Cursor.kt, OverlayService.kt)

## 4. `app-shell` — 3 files

The app when it is on screen and what it is allowed to do: the activity, the permission requests, and the two manifests that declare every service, receiver and permission the app has.

- `app/src/main/java/com/moaz/nabd/MainActivity.kt`
- `app/src/main/AndroidManifest.xml`
- `app/src/debug/AndroidManifest.xml`

Reads from other areas, and must not edit them: execution-and-brain (Commands.kt, Data.kt, Gemini.kt, NabdAccessibility.kt, NabdLog.kt, NabdNotifications.kt, TimerService.kt); orb-and-design (Home.kt, Orb.kt, Splash.kt, Theme.kt); overlay-and-voice (OverlayService.kt, Voice.kt); tests (DebugBridge.kt, Harness.kt)

## 5. `tests` — 15 files

Proof instead of belief: every unit and instrumented test, plus the debug harness and the debug bridge the instrumented tests drive. This area writes no app behaviour.

- `app/src/androidTest/java/com/moaz/nabd/AccessibilityTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/FlowTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/GeminiLiveTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/LoopProofTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/OrbTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/OverlayMicTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/OverlayWindowTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/SplashTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/SpeakerTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/VoiceTest.kt`
- `app/src/androidTest/assets/voice_test.wav`
- `app/src/test/java/com/moaz/nabd/UnitTest.kt`
- `app/src/test/java/com/moaz/nabd/WakeWordTest.kt`
- `app/src/debug/java/com/moaz/nabd/DebugBridge.kt`
- `app/src/debug/java/com/moaz/nabd/Harness.kt`

Reads from other areas, and must not edit them: execution-and-brain (AppKnowledge.kt, Apps.kt, Commands.kt, Data.kt, Gemini.kt, NabdAccessibility.kt, NabdLog.kt, Numbers.kt, SettingsScreens.kt); orb-and-design (Home.kt, Orb.kt, Splash.kt, Theme.kt); overlay-and-voice (OverlayService.kt, Speech.kt, Voice.kt, WakeWord.kt)

## The two areas that write no app code

- `tests` owns the tests and the harness above. It writes the proof that a change does what it says.
- `verification` owns three tool files and no app code at all: it runs a real APK on a real emulator
  and photographs what happened. Those three files arrive with its branch and are listed at the end.

A change is not done when it compiles. It is done when one of these two has shown it working.

## Shared — goes through main, owned by no worker

- `build.gradle.kts`
- `settings.gradle.kts`
- `gradle.properties`
- `app/build.gradle.kts`
- `app/proguard-rules.pro`
- `keys/nabd.jks`
- `.github/workflows/build.yml`
- `.github/workflows/tree.yml`
- `tools/tree.py`
- `tools/emulator-suite.sh`
- `docs/owners.yml`
- `docs/TEAM.md`
- `docs/SPLIT.md`
- `TREE.md`
- `README.md`
- `.gitignore`

## `verification` — 3 files, arriving with the `verify/emulator-eyes` branch

The eyes. It installs one exact APK on a real emulator, drives it and photographs what actually happened. It owns these three files and touches no app code.

- `tools/fetch-apks.sh`
- `tools/verify-emulator.py`
- `.github/workflows/verify.yml`

## How a file moves

A file changes owner only by an edit to `docs/owners.yml` plus a regenerated `TREE.md`, made by main
in one push. Until that push the old owner stands.

## Working rules

Full rules in [`docs/TEAM.md`](TEAM.md). The four that matter for a split:

1. One owner per file, and never edit another owner's file, not even a typo. Ask.
2. A new file is added to `docs/owners.yml` in the same push that adds it.
3. Pull with `--rebase` before pushing. Never force-push `main`.
4. `TREE.md` is generated. Never edit it by hand.
