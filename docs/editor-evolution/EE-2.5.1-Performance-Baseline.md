# EE.2.5.1 — Timeline Performance Baseline

**Parent baseline:** `97fe7224bd105ac82e29ae740984bcf4a7dd410a` (EE.2.4.6)  
**This report:** part of the EE.2.5.1 commit that follows that baseline.  
**Scope:** measure and record. No layout rewrite, no EE.2.5.2, no EE.3, no AE.4.

Minecraft client frame time, play, scroll, zoom, drag, box-select, and long-play memory are **NOT MEASURED**. The numbers below are a headless JVM probe of `TimelineVisibleRowBuilder.build` and `TimelineUiStateStore.hashState` on one machine. They are not editor-frame results and not a CI gate.

## Machine

| Item | Value |
|------|--------|
| OS | Windows 10 Pro, win32 10.0.19045 |
| CPU | Intel Core i7-6700 @ 3.40 GHz |
| RAM | 16 GB |
| Java | OpenJDK Temurin 25.0.2+10 |
| Probe | `Ee251TimelineLayoutBaselineTest.jvmLayoutAndHashProbePrintsPercentiles` |
| Warmup | 20 builds, then 200 samples |
| Seed | `25101` |

## Fixture scale

Default timeline plus N dynamic animation tracks, one clip per dynamic track, fixed-seed event times. Groups come from `Timeline.createDefault()`. Collapse of the action group reduced visible rows in the structural test. A hidden dynamic row stayed hidden in `TimelineTrackListState`; the visible-row model count did not drop for that hide.

| Dynamic tracks | Events / track | Total events | Logical rows | Visible rows |
|----------------|----------------|--------------|--------------|--------------|
| 8 | 10 | 80 | 30 | 15 |
| 8 | 100 | 800 | 30 | 15 |
| 8 | 500 | 4000 | 30 | 15 |
| 32 | 10 | 320 | 54 | 39 |
| 32 | 100 | 3200 | 54 | 39 |
| 32 | 500 | 16000 | 54 | 39 |
| 64 | 10 | 640 | 86 | 71 |
| 64 | 100 | 6400 | 86 | 71 |
| 64 | 500 | 32000 | 86 | 71 |
| 128 | 10 | 1280 | 150 | 135 |
| 128 | 100 | 12800 | 150 | 135 |
| 256 | 10 | 2560 | 278 | 263 |
| 256 | 100 | 25600 | 278 | 263 |
| 128 / 256 | 500 | — | — | **NOT MEASURED** |

128 and 256 tracks are diagnostic fixtures. The product create-cap remains 64.

Visible row count is lower than logical row count because the default fixture leaves unused feature slots out of the visible layout. Event count does not change those row counts.

## JVM layout-build time

`TimelineVisibleRowBuilder.build` only. Milliseconds. Second probe run on this machine.

| Tracks | Events / track | P50 | P95 | P99 | Max |
|--------|----------------|-----|-----|-----|-----|
| 8 | 10 | 0.169 | 0.415 | 0.645 | 5.541 |
| 8 | 100 | 0.174 | 0.223 | 0.355 | 0.797 |
| 8 | 500 | 0.098 | 0.164 | 0.249 | 0.310 |
| 32 | 10 | 0.125 | 0.162 | 0.207 | 0.295 |
| 32 | 100 | 0.053 | 0.104 | 0.120 | 0.212 |
| 32 | 500 | 0.079 | 0.101 | 0.210 | 0.483 |
| 64 | 10 | 0.124 | 0.262 | 0.300 | 0.349 |
| 64 | 100 | 0.113 | 0.258 | 0.386 | 0.480 |
| 64 | 500 | 0.207 | 0.270 | 0.373 | 7.317 |
| 128 | 10 | 0.373 | 0.788 | 0.888 | 1.682 |
| 128 | 100 | 0.351 | 0.670 | 0.778 | 0.828 |
| 256 | 10 | 0.597 | 1.206 | 1.552 | 5.345 |
| 256 | 100 | 0.598 | 0.910 | 1.118 | 1.210 |

`hashState` on one small UI state, 200 samples: P50 0.005 ms, P95 0.019 ms, P99 0.031 ms.

Layout-build time grows with track count. It does not walk clip events, so the event-density columns are fixture construction differences, not draw cost. Occasional maxima of several milliseconds are single-sample outliers on this run.

Suggested editor targets (64-track frame P95 ≤ 2 ms, 128-track frame P95 ≤ 4 ms) are **not** evaluated here. Full frame CPU is **NOT MEASURED**.

## Sampler

`TimelinePerfSampler` is off by default. When enabled it records layout-build duration, `hashState` duration, and UI-config disk read/write count and duration into a 256-sample ring. It does not log per frame.

Hit-test duration, header rendering, content rendering, and waveform rendering are **NOT MEASURED**. Those paths need the Minecraft client.

## Call-chain findings

| ID | What the code does | Measured? |
|----|--------------------|-----------|
| EE-224 | `TimelineViewController.attachTrackAreaContext` calls `TimelineVisibleRowBuilder.build` once per track-area attach. Tests call `build` directly. | Production call count per client frame: **NOT MEASURED**. Unit probe counted its own builds. |
| EE-225 | `TimelineRenderer` loops `visibleRowCount()` for row backgrounds and row content. Those loops do not skip rows outside the viewport Y range. `TimelineRowContentRenderer` returns early when a dynamic row is hidden by `visibleByRowId`. `TimelineVisibleRowModel` visibility does not consult `visibleByRowId`. | Client draw counts: **NOT MEASURED**. |
| EE-226 | Every `syncAndFlush` calls `hashState`, which copies locked flags, custom names, collapsed groups, and `visibleByRowId`. | JVM hash time above. Per-frame allocation in the client: **NOT MEASURED**. |
| EE-227 | `TimelineViewController.finishTrackAreaFrame` calls `syncAndFlush` on the UI thread. Disk read/write duration counters exist and stay off unless the sampler is enabled. | Client disk timing table: **NOT MEASURED**. |
| EE-228 | Drag and zoom layout rebuilds were not exercised. | **NOT MEASURED** |
| EE-229 | `findRowAtScreenY` is still called from `TimelineContentInteraction`, `TimelineRowHoverHighlighter`, `TimelineCameraClipResizeHandler`, and `BuildLayerDragDropHandler`. | Listed only. Nothing deleted. |
| EE-251 | `Ee251TimelineLayoutBaselineTest.plainProjectRecoveryWithoutEditsStillWrites` recovered a normal project with no UI edit and observed at least one disk persist attempt. | Confirmed by automation. |

## Scenarios

| Scenario | Result |
|----------|--------|
| Idle / play / horizontal scroll / vertical scroll / zoom | **NOT MEASURED** |
| Track reorder / event drag and trim / box select / group fold in the client | **NOT MEASURED**. Group fold visible-count change was checked in the unit fixture. |
| Project switch | Covered by existing EE.2.4 persistence tests, not timed. |
| Config read/write recovery | EE-251 write confirmed. Recovery duration **NOT MEASURED**. |
| Long playback memory | **NOT MEASURED** |

## Confirmed vs unconfirmed

Confirmed on this machine or by automation:

- Visible-row build cost rises from 8 tracks to 256 tracks in the JVM probe.
- `hashState` copies four collections on each call.
- A no-edit recovery of a normal project still writes UI config.
- Hidden-row state is stored, while the visible-row model count does not apply that hide flag.

Not confirmed as bottlenecks:

- Full timeline frame CPU
- Off-screen event drawing
- Drag-time layout rebuilds
- UI-thread disk I/O duration during playback
- Long-play memory growth

## EE.2.5.2 priority, pending review

1. Client capture of frame CPU, draw counts, and disk I/O. The JVM layout probe is not a substitute.
2. Viewport culling and hidden-row treatment in the visible-row model, if client counts show off-screen or hidden rows still drawing.
3. Skip the no-edit recovery write (EE-251) without changing session migration or failed-write retry.
4. Revisit `hashState` copies only after client allocation data exists.
5. Leave legacy `findRowAtScreenY` sites in place until each caller is classified.

## EE.2.4 leftovers closed in this phase

- EE-249: retire cleanup test now migrates a real session key.
- EE-250: element merge asserts names, lock, collapse, visibility, and reload.
