# EE.2.5 — Performance & full regression

**Status:** EE.2.5.2b horizontal event culling. Editor frame times are **NOT MEASURED**. EE.2.5 is not complete.  
**Baseline:** `9b01f7ee` (EE.2.5.2a, Build #314)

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

## EE.2.5.1 / EE.2.5.2a / EE.2.5.2b

Full report: [EE-2.5.1-Performance-Baseline.md](EE-2.5.1-Performance-Baseline.md).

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

Owner client capture, when a Minecraft session is available. The same session can record several scenarios from View → Performance Monitor: set the scenario name, then Start, Stop, Reset, and Export. JVM startup remains available:

1. Launch with `-Dbeatblock.timelinePerf=true`.
2. Optional: `-Dbeatblock.timelinePerfScenario=playback` and `-Dbeatblock.timelinePerfExport=timeline-perf-report.txt`.
3. Exercise one scenario: idle, playback, horizontal scroll, vertical scroll, zoom, track reorder, event drag, event trim, box selection, group fold, project switch, config recovery, or long playback.
4. Exit the client. The shutdown hook writes the report.
5. Keep JVM layout numbers and client frame numbers in separate sections. Client scenarios that were not run stay **NOT MEASURED**.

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