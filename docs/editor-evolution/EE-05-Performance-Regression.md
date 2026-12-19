# EE.2.5 — Performance & full regression

**Status:** EE.2.5.2e final diagnostics and lifecycle closure. Editor frame times are **NOT MEASURED**. EE.2.5 is not complete.  
**Baseline:** `7e967bc5` (EE.2.5.2d, Build #317)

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

## EE.2.5.1 / EE.2.5.2a / EE.2.5.2b / EE.2.5.2c / EE.2.5.2d / EE.2.5.2e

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

| Scenario | Duration | Result |
|----------|----------|--------|
| Idle | 30 s | **NOT MEASURED** |
| Ordinary project playback | 60 s | **NOT MEASURED** |
| 64 dynamic-track playback | 60 s | **NOT MEASURED** |
| Vertical scroll | 20 s | **NOT MEASURED** |
| Horizontal scroll and zoom | 20 s | **NOT MEASURED** |
| Event drag and trim | 20 s | **NOT MEASURED** |
| Cross-viewport box select and drag-drop | 20 s | **NOT MEASURED** |
| Group fold and track reorder | 20 s | **NOT MEASURED** |
| Long playback memory | 10 min | **NOT MEASURED** |

From each export, keep `timelineElapsed` P50/P95/P99 and max, visible/submitted rows, per-type Total/Visited/Candidate/Submitted, `*Drawn.last`, layout builds, hash, disk I/O, and memory. A typed count of 0 with `*Drawn.last=false` means that row was not submitted this frame. JVM startup remains available with `-Dbeatblock.timelinePerf=true`. Client scenarios that were not run stay **NOT MEASURED**. Do not fill those rows with JVM numbers.

### EE.2.5.3 client capture, after this review

Do not start EE.2.5.3 until EE.2.5.2e is accepted. When a Minecraft session is available:

1. Open View → Performance Monitor.
2. Name the scenario, Reset, Start, perform the timed action, Stop, Export.
3. Repeat once with sampling off and once with sampling on.
4. Also scroll so the camera row leaves the viewport, switch or close the project, and confirm the editor stays responsive. Cache maintenance cost is part of this capture.
5. Leave any scenario that was not run as **NOT MEASURED**. Do not copy JVM probe numbers into those rows.

## EE.2.5.1 measurement entry points (no refactor in EE.2.4.x)

| ID | Entry | Notes |
|----|--------|--------|
| **EE-224** | `TimelineVisibleRowBuilder.build` | Called from layout/renderer; check per-frame rebuild. |
| **EE-225** | `TimelineRenderer` row loop, event draw in `TimelineRowContentRenderer` | Vertical row cull landed in EE.2.5.2a. Horizontal time filter landed in EE.2.5.2b. Render index waits for client cost data. |
| **EE-226** | `TimelineUiStateStore.hashState` | `copyLockedStates` / maps every `syncAndFlush` frame. |
| **EE-227** | `TimelineUiStateStore.syncAndFlush` | Debounced full-file read/merge/write; `retryPendingDiskWrites`. |
| **EE-228** | `TimelineLayout` / `TimelineEventDragHandler.applyDuringDrag` | Layout invalidation during drag. |
| **EE-229** | `TimelineInteractiveTrackSlots`, `TimelineTrackMeta` legacy row indices | Legacy cleanup target list. |

## Stop

- EE.2.4 signed off in-client.
- No EE.3 feature work in this phase.