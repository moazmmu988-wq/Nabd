# Notes from the emulator, for whoever runs these tests next

Written on the night of 2026-12-30, after an evening lost to three failures that all came from the
harness rather than the app. Each line below cost a run; none of them is obvious from the code.

## The app comes back to the front after `pressHome()`

The floating orb hides itself while نَبْض's own activity is resumed. `dev.pressHome()` is not
enough to make that true: the activity can resume again a moment later, and the app's own log shows
both in the same second —

```
· دايرة · الدوارة ظاهرة (resumed=0)
· دايرة · الدوارة اتخفت: تطبيقنا في المقدمة (resumed=1)
```

so `overlay-orb:IDLE` is found for an instant and is gone when the next state has to be seen. Three
classes failed on this in one run, and two of them made real fixes look unproven.

**Always leave the app through a helper that waits until it has really left:**

```kotlin
for (attempt in 0 until 4) {
    dev.pressHome()
    Thread.sleep(700)
    if (dev.currentPackageName != "com.moaz.nabd") return
}
```

`LoopProofTest.leaveTheApp()` is that helper; `OverlayWindowTest` and `OverlayMicTest` inline it.

## Never `am force-stop` the package under test

The instrumentation runner lives inside the app's own process, so `am force-stop com.moaz.nabd`
executes the test before its first assertion. Android reports it as *"Process crashed"* — no stack,
no `FATAL EXCEPTION`, and a clean logcat, which sends you looking for a bug in the app that is not
there. Press home and start the activity with `CLEAR_TASK` instead.

## The microphone switch must be sent after the app is up

`DEBUG_NO_MIC` sets a static in the service's process. Sent before a force-stop it is the same as
never sending it, and the recogniser then opens the emulator's microphone, which is what takes the
device down. Order: `startApp()` → broadcast → click the toggle.

## A test that fails before it writes its numbers leaves you with nothing

`LoopProofTest.a_` writes `loop_timing.txt` only after the whole loop has run, so one early
assertion failure means no numbers at all — the exact thing the test exists to produce. Every
failure path in that class now dumps the app's own log to a file (`loop_1_wake_log.txt`) and puts
the last lines in the assertion message, so the next run says why instead of failing the same way.

## A picture is not the frame you named

Compose publishes a node's description before the window is drawn, so waiting for `orb:<state>` and
shooting straight away catches the previous window — three of the nine state photographs came out
labelled one state behind. Wait for `orb-drawn:<state>` (written from the frame actually drawn), and
keep the settle-and-compare in `shot()` as the second line of defence.

## Settings is not proof that an overlay draws over other apps

From Android 12 an app may hide windows it did not draw itself, and Settings does exactly that on
API 33. The proof is the launcher.

## The cursor path is unprovable on an emulator that will not bind the screen service

`LoopProofTest.b_` skips through `Assume` when `NabdAccessibility.connected()` never becomes true,
and writes `cursor_proof.txt` saying so. That is a device limitation, not a pass: the coordinates
assertion only means something on a run where the service bound.

## Where the numbers are

The emulator job uploads a `shots` artifact. Inside it:

| file | what it carries |
|---|---|
| `loop_timing.txt` | `command_to_success_ms`, `success_to_listening_ms`, `listening_again_ms` |
| `cursor_numbers.txt` | `element_centre`, `tap`, `delta`, `screen_centre`, `distance_from_screen_centre`, `inside_element` |
| `cursor_miss.txt` | whether a target that is not on the screen was pressed anyway |
| `orb_colour.txt` | the gold/grey warmth of the listening and the deaf orb, and the gap between them |
| `orb_states.txt` | all nine states with their own words and whether an answer was shown |
| `loop_burst_log.txt` | the whole log of the two-sentences-in-one-breath run |

The per-class output in the job log is truncated to 80 lines (`sed -n '1,80p' t_*.txt`), so a test
that prints its numbers late may not reach the log — the artifact is the record, not the log.

## A build does not run the emulator any more

`emulator.yml` is its own workflow: it runs after a build of **main**, or by hand with a `run_id`
naming the build whose `apks` artifact to prove. A dispatch of `build.yml` on a branch proves
compile and unit tests only.
