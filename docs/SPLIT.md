# docs/SPLIT.md — four owners, no shared files, no overlap

Every file in this repository belongs to exactly one owner below, or to the shared list that goes
through main. The lists are taken from [`TREE.md`](../TREE.md), so they cannot drift from what is
really in the repo: a file that is added and not listed here shows up in `TREE.md` as **UNMAPPED**,
and `docs/owners.yml` is where it gets fixed.

48 files owned by the four workers, 15 shared, 63 in the repo.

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

Reads from other areas, and must not edit them: execution-and-brain (Commands.kt, Data.kt)

## 2. `overlay-and-voice` — 5 files

The floating orb that lives over other apps and the voice around it: the window, the reply bubble, the listening loop, the cursor that travels to the target, the microphone, the speaker, the wake word and spoken numbers.

- `app/src/main/java/com/moaz/nabd/OverlayService.kt`
- `app/src/main/java/com/moaz/nabd/Cursor.kt`
- `app/src/main/java/com/moaz/nabd/Voice.kt`
- `app/src/main/java/com/moaz/nabd/WakeWord.kt`
- `app/src/main/java/com/moaz/nabd/Speech.kt`

Reads from other areas, and must not edit them: app-shell-and-tests (MainActivity.kt); execution-and-brain (Commands.kt, Data.kt, Gemini.kt, Lessons.kt, NabdAccessibility.kt, NabdLog.kt); orb-and-design (Orb.kt, Theme.kt)

## 3. `execution-and-brain` — 14 files

What it understands and what it can do on the screen: the accessibility service that sees and taps, app and Settings knowledge, the teach-by-demonstration lessons, the Egyptian command layer, the numbers, Gemini, the stored rows, timers, notifications and the on-phone log.

- `app/src/main/java/com/moaz/nabd/NabdAccessibility.kt`
- `app/src/main/java/com/moaz/nabd/AppKnowledge.kt`
- `app/src/main/java/com/moaz/nabd/Apps.kt`
- `app/src/main/java/com/moaz/nabd/SettingsScreens.kt`
- `app/src/main/java/com/moaz/nabd/Device.kt`
- `app/src/main/java/com/moaz/nabd/Lessons.kt`
- `app/src/main/java/com/moaz/nabd/Commands.kt`
- `app/src/main/java/com/moaz/nabd/Numbers.kt`
- `app/src/main/java/com/moaz/nabd/Gemini.kt`
- `app/src/main/java/com/moaz/nabd/Data.kt`
- `app/src/main/java/com/moaz/nabd/TimerService.kt`
- `app/src/main/java/com/moaz/nabd/NabdNotifications.kt`
- `app/src/main/java/com/moaz/nabd/NabdLog.kt`
- `app/src/main/res/xml/nabd_accessibility.xml`

Reads from other areas, and must not edit them: app-shell-and-tests (MainActivity.kt); orb-and-design (Theme.kt); overlay-and-voice (Cursor.kt, OverlayService.kt)

## 4. `app-shell-and-tests` — 17 files

The app around the app: the activity, the permissions and manifests it declares, the debug harness, and every test that proves the rest works. This owner also runs the instrumented suite when a change needs it.

- `app/src/main/java/com/moaz/nabd/MainActivity.kt`
- `app/src/main/AndroidManifest.xml`
- `app/src/debug/AndroidManifest.xml`
- `app/src/debug/java/com/moaz/nabd/DebugBridge.kt`
- `app/src/debug/java/com/moaz/nabd/Harness.kt`
- `app/src/androidTest/assets/voice_test.wav`
- `app/src/androidTest/java/com/moaz/nabd/AccessibilityTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/FlowTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/GeminiLiveTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/LoopProofTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/OrbTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/OverlayMicTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/OverlayWindowTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/SplashTest.kt`
- `app/src/androidTest/java/com/moaz/nabd/VoiceTest.kt`
- `app/src/test/java/com/moaz/nabd/UnitTest.kt`
- `app/src/test/java/com/moaz/nabd/WakeWordTest.kt`

Reads from other areas, and must not edit them: execution-and-brain (AppKnowledge.kt, Apps.kt, Commands.kt, Data.kt, Gemini.kt, NabdAccessibility.kt, NabdLog.kt, NabdNotifications.kt, Numbers.kt, SettingsScreens.kt, TimerService.kt); orb-and-design (Home.kt, Orb.kt, Splash.kt, Theme.kt); overlay-and-voice (OverlayService.kt, Speech.kt, Voice.kt, WakeWord.kt)

## Shared — goes through main, owned by no worker

Build files, CI, the signing key, the docs and the map itself. A worker does not edit these; it asks
main, and main either changes them or hands the change to the owner.

- `build.gradle.kts`
- `settings.gradle.kts`
- `gradle.properties`
- `app/build.gradle.kts`
- `app/proguard-rules.pro`
- `keys/nabd.jks`
- `.github/workflows/build.yml`
- `.github/workflows/tree.yml`
- `tools/tree.py`
- `docs/owners.yml`
- `docs/TEAM.md`
- `docs/SPLIT.md`
- `TREE.md`
- `README.md`
- `.gitignore`

## How a file moves

A file changes owner only by an edit to `docs/owners.yml` plus a regenerated `TREE.md`, made by main
in one push. Until that push the old owner stands, which is what keeps two workers off one file.

## Working rules

The full rules are in [`docs/TEAM.md`](TEAM.md). The four that matter for a split:

1. One owner per file, and never edit another owner's file, not even a typo. Ask.
2. A new file is added to `docs/owners.yml` in the same push that adds it, with its purpose and its owner.
3. Pull with `--rebase` before pushing. Never force-push `main`.
4. `TREE.md` is generated. Never edit it by hand.
