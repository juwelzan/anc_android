# Roadmap

Written after the Phase 1 audit on 2026-12-26. Status is kept in the last
column; the evidence behind each "done" is in [TESTING.md](TESTING.md) and
[PERFORMANCE.md](PERFORMANCE.md).

## Audit result

| Item | Finding |
| --- | --- |
| Existing code | None. The folder was empty, so nothing had to be preserved. |
| Flutter / Dart | 3.50.1 stable / 3.14.0. Material ships as the separate `material_ui` package. |
| Android build | AGP 9.3.1, Gradle 9.5.0, Kotlin 2.4.20, JDK 17, compile and target SDK 36 |
| Test hardware | No phone attached. One arm64 emulator image set (API 29, 31, 35, 37). |

## Decisions

| Decision | Reason |
| --- | --- |
| DSP in a pure Kotlin module (`android/audiocore`) | Runs unchanged on the JVM, so tests and benchmarks exercise the shipped code. C++ is only justified if profiling shows Kotlin cannot meet the deadline. |
| minSdk 26 | `AudioTrack` low-latency mode and notification channels exist from 26. |
| Riverpod for state | The UI is fed by one native stream. Provider `select` limits rebuilds to the widgets whose value changed, and overrides make the engine replaceable in tests. |
| Pigeon for the platform boundary | Generates typed commands and a typed event stream; no hand-written map keys. |
| Permissions handled natively | Two permissions do not justify another plugin. |
| No AI model yet | Must first beat a measured DSP baseline. See DSP_ALGORITHMS.md. |

## Milestones

| # | Milestone | Depends on | Accepted when |
| --- | --- | --- | --- |
| M1 | DSP core | - | Every algorithm has its own passing unit tests; no allocation per block |
| M2 | Quality benchmark | M1 | Reproducible SI-SDR / STOI / segmental SNR table over 8 noise conditions; algorithm and window chosen from the numbers |
| M3 | Capture and playback engine | M1 | Starts and stops 50 times on an emulator with no leaked stream or thread |
| M4 | Routing and recovery | M3 | Route planner tests cover wired, USB, A2DP, SCO, LE Audio, speaker; audio mode restored on stop |
| M5 | Flutter bridge and UI | M3 | Real metrics on screen; every visible control changes the engine |
| M6 | Verification | M1-M5 | Analyzer clean; unit, widget and on-emulator integration tests pass; release build succeeds |
| M7 | Optimization | M6 | Per-block processing time, CPU, memory and frame times recorded before and after |
| M8 | Production review | M7 | Permissions, privacy, release config and documents reviewed |

## Risks

| Risk | Effect | Handling |
| --- | --- | --- |
| No physical phone | Real latency, Bluetooth and wired behaviour cannot be verified here | Build the measurements into the app; give a device test procedure |
| Bluetooth latency (often 100 ms or more) | Own voice is heard as an echo | Measure and display it; never present it as equal to wired |
| Speaker monitoring | Feedback howl | Mute on speaker routes, plus a howl guard for Bluetooth loudspeakers |
| GC pauses in Kotlin | Dropouts | No allocation in the audio loop; count underruns and overruns |
| Vendor audio processing before our input | Results differ by phone | Report the capture source and effects actually active |
| Confusion with headphone ANC | Misleading claim | Not claimed anywhere. See ANDROID_COMPATIBILITY.md for why it is infeasible |
