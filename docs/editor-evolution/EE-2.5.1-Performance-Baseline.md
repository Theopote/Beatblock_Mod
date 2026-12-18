# EE.2.5.1 — Timeline Performance Baseline

**Parent baseline:** `3b2aeaa6a134aedf3ec3c220d05c57a4d149e317` (EE.2.5.1b, Build #313)  
**This update:** EE.2.5.2a vertical viewport culling. EE.2.5 is not complete.  
**Scope:** track-area vertical cull plus the small capture corrections EE-266..269. No horizontal event index, no layout cache, no EE.3, no AE.4.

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
| EE-225 | EE.2.5.2a now submits only the track-child viewport rows, plus one buffer row. Hide still keeps the row in the visible model. | Client draw counts: **NOT MEASURED**. JVM cull counts are in the EE.2.5.2a section. |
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

## EE.2.5.2a vertical cull

Viewport is the track child content region (`##TimelineTracks`), not the dock window. `TimelineVisibleRowLayout.fillIntersecting` binary-searches the existing prefix sums. Background, header, and content reuse one `VisibleRowRange`. `ImGui.dummy` still reserves the full content height. Mute sync, drop targets, playhead, selection, and document data stay outside the cull.

Fixture: default timeline plus N dynamic tracks, 240 px viewport at the top of the track child, one buffer row. These are JVM layout counts, not Minecraft frames.

| Dynamic tracks | Model rows | Candidate rows | Submitted rows | Culled rows |
|----------------|------------|----------------|----------------|-------------|
| 8 | 15 | 10 | 11 | 4 |
| 32 | 39 | 10 | 11 | 28 |
| 64 | 71 | 10 | 11 | 60 |
| 128 | 135 | 10 | 11 | 124 |
| 256 | 263 | 10 | 11 | 252 |

Before this change the same loops submitted every model row. After the change a 240 px top viewport submits 11 rows, including the one-row buffer.

`rowRangeComputeNs` on the 256-track fixture, 1,000 JVM samples after 200 warmups: P50 1,600 ns, P95 1,900 ns, P99 4,800 ns, max 34,700 ns. This is range math only.

`countTimelineEvents` on 64 tracks × 100 events (6,400 events): mean 13,193 ns over 200 JVM calls. Capture now refreshes that total at most every 30 sampled frames.

| ID | State |
|----|--------|
| EE-265 | Row backgrounds, headers, and content submit only the shared visible range. |
| EE-266 | Export names the span `timelineElapsed`. It is wall-clock time from `beginFrameLayout` through `renderTrackArea`, not pure CPU and not the whole Minecraft frame. |
| EE-267 | Session log2 P95/P99 stay approximate. Recent-ring percentiles stay exact. Do not use the histogram for a fine optimization threshold. |
| EE-268 | Event totals are cached across sampled frames. The 13 µs JVM walk is not a client bottleneck measurement. |
| EE-269 | Reports now include `modelRows`, `viewportCandidateRows`, `culledRows`, `submittedRows`, and `rowRangeComputeNs`. Animation skip counts are visited minus submitted on drawn lanes only. |

Client idle / play / scroll / zoom / drag frames remain **NOT MEASURED**.

## EE.2.5.1b correction

| ID | State |
|----|--------|
| EE-258 | Session log2 histograms keep min, mean, approximate P50/P95/P99, and exact max for the whole capture. The 256-frame ring is recent-only. |
| EE-259 | Animation event counts are local totals, submitted once per lane. Disabled capture does not take those locks. |
| EE-260 | Export lists session and recent stats, row counts, animation visit/submit counts, disk attempts, and the slowest frames kept across the session. |
| EE-261 | A thrown atomic write still records a failed disk-write attempt and its duration. Backoff stays deferred. |
| EE-262 | Viewport rows use the track child content region. Toolbar and ruler are outside that child. Horizontal time culling is **NOT MEASURED** and waits for EE.2.5.2. |
| EE-263 | `timelineClipEvents` counts clip events. `animationEventsVisited` / `animationEventsSubmitted` cover `renderAnimationEventBlocks` only. Other track events are **NOT COUNTED**. Submitted means an ImGui draw call, not a confirmed pixel. |
| EE-264 | Performance Monitor has Start, Stop, Reset, Export, and a scenario name. `-Dbeatblock.timelinePerf=true` still works. Export failure is logged. |

Client scenarios remain **NOT MEASURED**. `.\gradlew.bat timelinePerf` prints `sessionSamples`, which covers every probe iteration rather than the last 256.

Synthetic export shape from the unit tests, not a Minecraft measurement:

```
note=timelineElapsedNs is wall-clock time from TimelineEditor.beginFrameLayout through renderTrackArea. It is not pure CPU time and not the whole Minecraft frame.
scenario=zoom
frameSamplesTotal=1
frameSamplesRetained=1
diskWriteAttempts=1
diskWriteFailed=1
timelineElapsed.session.samples=1 ... percentile=approximate-log2-histogram
layoutBuild.session.samples=1000 max=50000000
recent.layoutBuild.samples=256
animationVisited=6
animationSubmitted=3
otherTrackEventCounters=NOT COUNTED
```

## EE.2.5.1a capture

| ID | State |
|----|--------|
| EE-252 | Frame samples, layout count, row/event counters, and render/hit/persist timers are wired. Client numbers remain **NOT MEASURED**. |
| EE-253 | Persist requested / deferred / succeeded / failed are separate from actual disk read and disk write. Backoff is deferred and is not a disk write. |
| EE-254 | Each open frame accumulates into one reused `FrameSample`. The ring is fixed at 256. Percentiles run only on export. |
| EE-255 | The 1,000-sample probe is `.\gradlew.bat timelinePerf`. It is excluded from `test`. Its output is a JVM probe, not a client frame time. |
| EE-256 | `visibleByRowId` hides row content. The visible-row model still keeps the row. This phase does not change that product behavior. Collapse still removes child rows from the visible model. |
| EE-257 | Default `test` excludes the `perf` tag. |

Collection boundaries:

- Layout duration is one `TimelineVisibleRowBuilder.build` call.
- `timelineElapsedNs` is wall-clock time from `TimelineEditor.beginFrameLayout` through `renderTrackArea`.
- Header duration and content duration are separate. Waveform duration is nested inside content and is also recorded on its own.
- Hit-test duration is `TimelineHitTest.hitTestTrackContent` only.
- Persist duration is the persist method, including a skipped attempt. Disk write duration starts at the atomic file replace.
- Disk read duration is `Files.readString`, including a missing file. A simulated read failure is not a disk read.

Owner capture steps are in [EE-05-Performance-Regression.md](EE-05-Performance-Regression.md). Scenarios above stay **NOT MEASURED** until that capture is run.

## EE.2.5.2 next, pending review

1. Review EE.2.5.2a. Do not start EE.2.5.2b, EE.3, or AE.4 in this commit.
2. Run the client capture. Do not treat JVM layout or range times as Minecraft frame times.
3. Horizontal event indexing stays out of EE.2.5.2a.
4. Layout cache only if the client capture shows repeated builds in one frame.
5. Skip the no-edit recovery write (EE-251) without changing session migration or failed-write retry.

## EE.2.4 leftovers closed in this phase

- EE-249: retire cleanup test now migrates a real session key.
- EE-250: element merge asserts names, lock, collapse, visibility, and reload.
