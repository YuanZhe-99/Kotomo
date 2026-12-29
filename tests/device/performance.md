# Device timing and display handoff

Use a dedicated, unlocked test device with the debug app, full offline assets and matching
instrumentation APK installed. Record the model, Android version, RAM, ABI, build and commit,
including whether shared data was already staged. The commands below use the default package.
For a parallel install, substitute its instrumentation package. Retain only the `kotomo.*` status
metrics and test outcome. No editor dumps, screenshots, clipboard contents or logcat are needed.
An ignored test or a run without samples supplies no evidence.

For a midrange physical device, the target is at most 50 ms at p95 from the key taking effect
to the first corresponding candidates being drawn. Report p50, p95 and p99 with sample counts,
including cancelled and superseded work. Repeat on a device with at most 4 GB of RAM. Record
the physical fold state and repeat on both displays. A failed connection during a long replay
leaves that run incomplete. Use a stable USB connection when possible.

## Native conversion

Select a different keyboard and close editors before running this command.

```sh
adb shell am instrument -w -r -e class com.yuanzhe.kotomo.ime.NativeStressTest -e extendedEdits true com.yuanzhe.kotomo.test/androidx.test.runner.AndroidJUnitRunner
```

`kotomo.setup` separates shared-data preparation, engine startup and index attachment.
`kotomo.stages` covers the short multilingual replay. `kotomo.pinyin` measures a continuous
Chinese reading in Mixed mode with 0 and 2,000 synthetic in-memory adjustments. Lengths count
letters remaining after an edit. Each operation reports count and nearest-rank p50/p95/p99 in
microseconds. Refinement runs to completion when requested. Segment choice, restore and undo
include any synchronous refinement. Selection measures acceptance of a complete Chinese
candidate. Internal Chinese finishing costs require the host `--bench-stages` breakdown.
These calls run on the engine worker without an editor. They exclude queueing and rendering.

Add `-e longReplay true` before the runner to extend the paced multilingual replay to at least
30 minutes. Compare the idle process PSS before setup, loaded process PSS and active samples in
KiB within this invocation. The temporary native profile is discarded on exit.

## Keyboard visibility and rendering

Select the tested Kotomo build and use its standard QWERTY layout. Allow the software keyboard
when a physical keyboard is connected. Keep the device stationary and the test field focused.

```sh
adb shell am instrument -w -r -e class com.yuanzhe.kotomo.ime.KeyboardPerformanceTest -e keyboardPerformance true com.yuanzhe.kotomo.test/androidx.test.runner.AndroidJUnitRunner
```

On API 30 or newer, the test checks 100 show/hide cycles using the editor's IME insets.
Visibility timing includes observation overhead. The first service draw, hidden and visible PSS,
and PSS while composing are separate measurements. The process also hosts the test editor and
instrumentation. `kotomo.draw` separates actual key-to-candidate-bar draws, queue delay, engine
work, completed refinements and superseded work in milliseconds. Compare draws with attempted
keys because several edits can share a frame. Empty timing series have no percentile. The editor
disables personalized learning and ignores per-app mode pins. Both this test and `LatencyTest`
temporarily set the requested default mode, verify the space bar's label and restore the mode
afterwards. They do not seed the device's learning data.

Add `-e longReplay true` to repeat typing and deleting for at least 30 minutes after the cycles.
Only the first replay reports latency by length. Later passes sample PSS periodically. Use the
same screen and thermal conditions when comparing runs. Measure dictionary replacement, a
personalized UI with 2,000 entries and release builds separately.

For a vocabulary replacement, enable an already verified dictionary while composing a long
phrase. Confirm that in-flight replies from the old dictionary cannot replace the latest
composition, that selection and undo still cover the intended range, and that typing stays
responsive during compilation. Repeat with an empty learning profile and with 2,000 synthetic
entries in a separate profile. Report native and displayed latency independently.

## Android 17 display handoff

Follow [checklist 18.9](checklist.md) on a phone with AndroFuse. Keep it awake and unlocked,
focus an empty test editor on the phone and open a different app from **Apps** in an independent
window. Alternate distinct synthetic inputs, resize during composition, close the window with
composition pending, then refocus the phone. Repeat in reverse. Check each editor's commits,
conversion in each language, process survival and any new crash exits. Record the display switch
count and where the keyboard appeared. Report phone mirroring (display 0), desktop mode and
`EngineSessionTest` teardown/reopen results separately.
