# EE.2.5 — Performance & full regression

**Status:** EE.2 interaction closeout is in code through `6919ccf`. Editor frame times remain **NOT MEASURED**. EE.2.5 is not complete.
**Baseline:** `6919ccf`

## Goals

1. **Performance** — 64 dynamic animation tracks + default audio/feature rows: acceptable frame time for track-area layout + render (no pathological O(n²) per frame).
2. **Regression** — EE.1–EE.2.4 automated suite green on Java 21/25; spotbugs + NullAway unchanged.
3. **Legacy cleanup** — migrate remaining `findRowAtScreenY` call sites that should use visible-row / track-id slots (build-layer drop, camera edge, audio alt+wheel where applicable).

## Checklist (manual + CI)

| Area | Check |
|------|--------|
| Dynamic tracks 1–64 | Create, reorder, mute/solo, hide row, edit events |
| Project switch | UI width, collapsed groups, `visibleByRowId` |
| `.osc` load | Core + 30+ dynamic tracks, order restored |
| Creator mode | Visible row projection unchanged |
| Playback | Mute/solo compile unchanged |

## Automated targets (incremental)

- Stress layout build with 64 dynamics (`Ee25VisibleRowLayoutStressTest` — structural capacity only; **EE-218** timed benchmarks TBD).
- Grep gate: no new `findRowAtScreenY` in dynamic-track interaction paths.

## EE.2.5.1 / EE.2.5.2a / EE.2.5.2b / EE.2.5.2c / EE.2.5.2d / EE.2.5.2e / EE.2.5.3

Full report: [EE-2.5.1-Performance-Baseline.md](EE-2.5.1-Performance-Baseline.md).

EE.2.5.2e keeps camera cache cleanup independent of camera-row visibility, exports the full typed Total/Visited/Candidate/Submitted report, and gates AE.0 snapshot rewriting. Structural coverage is `Ee252eDiagnosticsLifecycleTest`. Client frame times remain **NOT MEASURED**.

EE.2.5.2d closes camera keyframe cache lifetime, exact invalidation, typed session stats, and command-chain regression tests. Structural coverage is `Ee252dCacheSafetyTest`. Client frame times remain **NOT MEASURED**.

EE.2.5.2c records the hotspot evidence table, caches camera PATH keyframe order for render, and splits event cull stats by type. Structural coverage is `Ee252cHotspotConvergenceTest`.

EE.2.5.2a culls track-area rows to the child viewport. Structural coverage is `Ee252VerticalViewportCullTest`. Client submitted-row counts remain **NOT MEASURED**.

EE.2.5.2b skips events outside the padded content time window. Structural coverage is `Ee252bHorizontalEventCullTest`. Client event submit counts remain **NOT MEASURED**.

### EE-272 client interaction checklist

These checks need a Minecraft session. Until they are run, EE.2.5.2a and EE.2.5.2b stay open for client acceptance.

| Check | Result |
|-------|--------|
| Vertical scroll keeps headers and content aligned | **NOT MEASURED** |
| Drag auto-scroll brings offscreen rows into the submitted range | **NOT MEASURED** |
| Track drag-and-drop across the vertical viewport | **NOT MEASURED** |
| Box select across the vertical viewport | **NOT MEASURED** |
| Horizontal scroll and zoom keep spanning events visible | **NOT MEASURED** |
| Event drag, trim handles, and box select across the time boundary | **NOT MEASURED** |
| Playback trigger results match the pre-cull show | **NOT MEASURED** |

Minecraft client frame times remain **NOT MEASURED**. The optional JVM probe is `.\gradlew.bat timelinePerf` and is excluded from `test`. It is not a CI gate and not a client frame measurement.

Owner client capture, when a Minecraft session is available. Use View → Performance Monitor. Each scenario gets its own name, then Reset, Start, the timed action, Stop, and Export. Repeat the same action once with sampling off and once with sampling on.

The capture table is the EE.2.5.3 list below. JVM startup remains available with `-Dbeatblock.timelinePerf=true`. A typed count of 0 with `*Drawn.last=false` means that row was not submitted this frame. Client scenarios that were not run stay **NOT MEASURED**. Do not fill those rows with JVM numbers.

### EE.2.5.3 client capture

No Minecraft client session was available for this update. Every row below stays **NOT MEASURED**. Launch with `.\gradlew.bat runClient` when a client can run.

Reuse existing projects. Do not generate a new OSC pack for this capture.

| Need | Project |
|------|---------|
| Ordinary show | `src/test/resources/projects/creator-alpha-showcase.osc` or `ae0-s02-genesis.osc` |
| Dense animation | `stress-10k.osc` |
| Camera clips and PATH keyframes | `camera-vfx.osc` or `creator-alpha-showcase.osc` |
| Feature low / mid / high | `three-band.osc` / `ae0-s01-binary.osc` / `ae0-s02-genesis.osc` |
| 64 dynamic tracks | No committed fixture. Add 64 dynamic tracks in the editor. |

Owner steps:

1. Open View → Performance Monitor.
2. Name the scenario, Reset, Start, perform the timed action, Stop, Export.
3. Repeat once with sampling off and once with sampling on.
4. Keep `timelineElapsed` P50/P95/P99/Max, visible/submitted rows, six-type Total/Visited/Candidate/Submitted, `*Drawn.last`, `*DrawnFrames`, `totalFrames`, layout builds, hash, disk I/O, slow frames, and memory.
5. Typed session means include undrawn frames as zero. Use `*DrawnFrames` when judging visible-row pressure.
6. Leave any unrun scenario as **NOT MEASURED**. Do not copy JVM probe numbers into those rows.

| Scenario | Duration | Result |
|----------|----------|--------|
| Ordinary project idle | 30 s | **NOT MEASURED** |
| Ordinary project playback | 60 s | **NOT MEASURED** |
| 64 dynamic-track playback | 60 s | **NOT MEASURED** |
| Vertical scroll | 20 s | **NOT MEASURED** |
| Horizontal scroll and zoom | 20 s | **NOT MEASURED** |
| Clip drag and trim | 20 s | **NOT MEASURED** |
| Cross-viewport box select and drag-drop | 20 s | **NOT MEASURED** |
| Track fold and reorder | 20 s | **NOT MEASURED** |
| Camera clip delete, Undo, Redo | full action | **NOT MEASURED** |
| Hide camera track, then switch project | full action | **NOT MEASURED** |
| Close and reopen the editor | full action | **NOT MEASURED** |
| Project A → B → A | full action | **NOT MEASURED** |
| Long playback memory | 10 min | **NOT MEASURED** |
| Sampling on vs off | same scene | **NOT MEASURED** |

Functional client checks still open: play, pause, seek, clip drag/trim, box select, fold, reorder, Undo/Redo, save/load, camera keyframe edit, project switch.

## EE.2.5.1 measurement entry points (no refactor in EE.2.4.x)

| ID | Entry | Notes |
|----|--------|--------|
| **EE-224** | `TimelineVisibleRowBuilder.build` | Called from layout/renderer; check per-frame rebuild. |
| **EE-225** | `TimelineRenderer` row loop, event draw in `TimelineRowContentRenderer` | Vertical row cull landed in EE.2.5.2a. Horizontal time filter landed in EE.2.5.2b. Render index waits for client cost data. |
| **EE-226** | `TimelineUiStateStore.hashState` | `copyLockedStates` / maps every `syncAndFlush` frame. |
| **EE-227** | `TimelineUiStateStore.syncAndFlush` | Debounced full-file read/merge/write; `retryPendingDiskWrites`. |
| **EE-228** | `TimelineLayout` / `TimelineEventDragHandler.applyDuringDrag` | Layout invalidation during drag. |
| **EE-229** | `TimelineInteractiveTrackSlots`, `TimelineTrackMeta` legacy row indices | Legacy cleanup target list. |

## EE.2.5.3a

Code fixes for EE-292, EE-293, EE-294, and EE-295 are in the tree. Automated tests cover camera interval policy, overlap diagnostics, bidirectional content-row height, and weather-isolation state. Client confirmation of header lock, Alt+wheel, camera editing, and weather isolation is **NOT MEASURED**.

## EE.2.5.3b

Interaction consistency closeout on baseline `9c86cee`:

| ID | Fix |
|----|-----|
| EE-294 boundary | Camera drag may preview across neighbors; illegal drops revert. Legacy overlaps may escape into legal gaps. Nudge keeps neighbor barrier. Trim re-validates final interval. |
| EE-296 | `TimelineSelectionNudge.NudgeResult` (`NO_SELECTION` / `APPLIED` / `BLOCKED`); only `NO_SELECTION` moves the playhead. |
| EE-297 | Camera/animation nudge snapshots omit full audio feature copies; features captured only when audio clips move. |
| EE-298 | Nudge reuses `CameraClipEditPolicy` / `AudioClipEditConstraints`; multi-event nudge keeps uniform delta. |
| EE-299 | Nudge builds before/after snapshots then commits via `ApplyClipDragCommand` without live mutate-then-capture. |
| EE-295 follow-up | Weather binds `World` reference identity; native lightning flash suppressed for the whole editor session. |

Automated coverage: `CameraClipEditPolicyTest`, `TimelineSelectionNudgeTest`, `EditorWeatherIsolationTest`. Client confirmation remains **NOT MEASURED**. Direction-key long-press allocation / P50–P99 client timings remain **NOT MEASURED**.

## EE.2.5.3c

Baseline `f16b2817`. Two closeout defects:

| ID | Fix |
|----|-----|
| EE-300 | `SoundManager` immediate, delayed, and next-tick play drop vanilla thunder, impact, and rain while isolation is active. Opening the editor stops sounds already playing. Timeline storm presentation does not reopen the gate. |
| EE-301 | Track child and timeline window use `NoScrollWithMouse`. `TimelineWheelArbitration` applies one action after that: plain scroll, Alt height (including min/max and gaps), Ctrl zoom, Shift pan. |

Client re-check of thunder silence and Alt-wheel exclusivity was accepted by the Owner on the `e1ac61df` session (no new interaction defect). Frame times for that session were not exported.

### EE.2 final closeout

- Weather filter now requires the `minecraft` namespace (`EditorWeatherSoundGate`).
- Wheel arbitration is unchanged. Empty space under the last row scrolls (`e1ac61df`). No further wheel defect was proven in code.
- Stray `imgui/flag/ImGuiWindowFlags.java` and `imgui/ImFontConfig.java` are removed. They were imgui-java sources copied into the repo, not the dependency.

Capture steps and the still-empty table: [EE-09](EE-09-NLE-Implementation-Plan.md). All P50/P95/P99 rows stay **NOT MEASURED**.

## Stop

- EE.2.4 signed off in-client.
- EE.3.0 audit accepted with NLE-1..4 product corrections. EE.3.1 clip-edit consistency is in progress on `6919ccf`.