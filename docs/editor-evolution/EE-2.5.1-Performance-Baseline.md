# EE.2.5.1 — Timeline Performance Baseline

**Parent baseline:** `7dfd2f924e29de224a339bb3314be7c8fb894e94` (EE.2.5.2e, Build #318)  
**This update:** EE.2.5.3 client performance and final regression acceptance prep. EE.2.5 is not complete.  
**Scope:** empty-Timeline cache release, typed session scope and drawn-frame counts, real project open/close cache checks, Owner client capture steps. No event index, no layout cache, no EE.3, no AE.4.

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

## EE.2.5.3 client acceptance prep

Minecraft client frames remain **NOT MEASURED**. No client scenario was run in this environment. JVM probe times are not client frame times. No client bottleneck is confirmed.

| ID | State |
|----|--------|
| EE-289 | `prepareFrame(null)` now releases the camera keyframe cache before returning. |
| EE-290 | Typed session means include every sampled frame. Undrawn rows contribute zero. `totalFrames` and `*DrawnFrames` are exported so visible-row pressure can be read separately. |
| EE-291 | Automated checks cover `openProject`, `closeBeatBlock`, and Undo retention. Real ImGui open/close/switch stays on the Owner client checklist. |

Existing fixtures reused for Owner capture, no new OSC files:

| Need | Existing resource |
|------|-------------------|
| Ordinary show | `creator-alpha-showcase.osc` or `ae0-s02-genesis.osc` |
| Dense animation | `stress-10k.osc` |
| Camera PATH keyframes | `camera-vfx.osc`, `creator-alpha-showcase.osc` |
| Feature density low / mid / high | `three-band.osc` / `ae0-s01-binary.osc` / `ae0-s02-genesis.osc` |
| 64 dynamic tracks | No committed 64-track OSC. Create 64 dynamic tracks in the client on an ordinary project. |

EE.2.5 cannot close until the EE-05 client rows are measured.

## EE.2.5.2e diagnostics and lifecycle closure

`TimelineRenderer.prepareFrame` now syncs the camera keyframe cache on every editor frame, including frames where the camera row is outside the vertical viewport. Project switch (`clearTransientEditState`), UI close (`CLOSE_UI`), and editor shutdown release the cache. Invisible camera rows are not forced to draw.

| ID | State |
|----|--------|
| EE-284 | Cache identity and deleted-clip cleanup run from `prepareFrame`, not from camera-row draw. Close UI releases the cache without destroying undo history. |
| EE-285 | `Track.getClip` is a linear scan. `retainLiveClips` is O(cached clips × camera clips) and now runs only when the camera clip-list reference changes. No new index. Client cost remains **NOT MEASURED**. |
| EE-286 | Animation, camera clip, camera keyframe, audio, feature, and global reports export Total, Visited, Candidate, and Submitted, plus session samples/mean/approx percentiles/max. `*Drawn.last` distinguishes a skipped row from an empty submit. Unmeasured times stay **NOT MEASURED**. |
| EE-287 | Session tests assert samples, exact mean, max, and histogram edges. Feature candidates 4 then 1 give mean 2.5 and max 4. |
| EE-288 | `Ae0ShowcaseResourceWriterTest` rewrites committed OSC files only with `-Dbeatblock.writeAe0Resources=true`. Production UUID generation is unchanged. Default `test` no longer regenerates those snapshots. |
| EE-283 | Rechecked: the JVM probe warms up, consumes return values, and still has no millisecond CI gate. Those times are not Minecraft frame times. |

Minecraft client frame times remain **NOT MEASURED**.

## EE.2.5.2d cache safety and diagnostics

Camera PATH keyframe cache stays render-only. A hit now requires the same event-list reference, the same keyframe objects, and the same times. A 32-bit fingerprint is no longer the correctness check. Deleted clips are dropped by walking cached ids against the live camera track. Timeline identity uses the object reference held by a `WeakReference`, and editor shutdown releases the cache.

| ID | State |
|----|--------|
| EE-278 | Deleted camera clips leave the cache. Repeated create/delete does not grow it. Close and reset release it. |
| EE-279 | Same-id replacement, time edits, and command Undo/Redo rebuild from the live objects. Document event order is unchanged. |
| EE-280 | Stats distinguish Total, Visited, Candidate, and Submitted. Feature visited is the lower-bound walk. Camera clips and camera keyframes are separate. |
| EE-281 | Each typed candidate/submit count has session samples, mean, approximate P50/P95, and max. `.last` and slow frames stay. Cull/render nanoseconds are measured only on the animation path; other kinds are **NOT MEASURED**. |
| EE-282 | `Ee252dCacheSafetyTest` covers command move/undo/redo, same-id replacement, delete, duplicate, project A→B→A, close, equal-time order, document order, multi-frame stats, reset, and disabled sampling. |
| EE-283 | The JVM probe consumes return values. Those times stay diagnostic. They are not Minecraft frame times and not a CI gate. |

Minecraft client frame times remain **NOT MEASURED**.

## EE.2.5.2c hotspot evidence

Static or JVM evidence only. Client frame cost stays **NOT MEASURED**.

| Question | Evidence | Client |
|----------|----------|--------|
| Does a stable frame rebuild track layout? | `TimelineViewController.beginFrame` clears `trackAreaContextAttached`. The next `trackAreaLayout` calls `TimelineVisibleRowBuilder.build` again. | **NOT MEASURED** |
| How much does Effective Timing cost in the filter? | JVM, 500 plain animation events, 200 samples after warmup: `displayInterval` mean 81,824 ns. Full O(n) cull mean 24,454 ns on the same fixture after JIT. | **NOT MEASURED** |
| Are camera PATH keyframes sorted every frame? | Before this change, `renderCameraTrackRow` allocated and sorted every PATH draw. Now `CameraPathKeyframeCache` rebuilds only when clip id, event-list identity, or keyframe id/time changes. JVM cache hit for 64 keyframes: mean 4,643 ns. | **NOT MEASURED** |
| Does hash state keep copying collections? | `hashState` still calls `copyLockedStates`, `copyCustomNames`, `copyCollapsedGroupRows`, and `copyVisibleByRowId` on every `syncAndFlush`. JVM mean 7,732 ns. | **NOT MEASURED** |
| Does playback do synchronous disk I/O? | `syncAndFlush` runs every track-area frame. Unchanged UI hash skips persist. Writes wait for the 350 ms debounce. `retryPendingDiskWrites` runs only when a pending write exists. | **NOT MEASURED** |
| Does a disabled sampler still allocate for diagnostics? | Sampler methods return before recording. Cull still fills a reused window. Audio clips no longer allocate a new window per call. | Extra client allocation: **NOT MEASURED** |

The JVM Effective Timing numbers do not show a client hotspot large enough to justify a render index. The O(n) scan stays the baseline.

| ID | State |
|----|--------|
| EE-273 | Animation draw still walks every event on a submitted row. Index deferred. |
| EE-274 | PATH keyframe sort is cached for render only. Document event order is unchanged. |
| EE-275 | Export now splits animation, camera, audio, feature, and global candidate/submit counts. The aggregate is those draw paths, not every timeline event. |
| EE-276 | Audio clip filtering reuses one window on `TimelineRowContentRenderer`. `EventRenderer` reuses one UI-thread window and does not share it across threads. |
| EE-277 | Client ImGui drag, box select, and playback comparison stay **NOT MEASURED**. |

## EE.2.5.2b horizontal event cull

Visible time comes from `TimelineViewState.screenToTime` over the track content width, plus a 24 px pad. The dock window width is not used. Animation bars use Effective Timing intervals and never `break` on authored order. A bar that starts left of the window still draws if its end reaches the padded window.

EE.2.5.2b.2 index work is deferred. No client measurement yet shows that the remaining visible-row walk is the bottleneck.

JVM fixture, not a Minecraft frame: 500 animation events spaced 0.05 s, duration 0.04 s, view start 5 s, zoom 100 px/s, content width 400 px.

| Pass | Candidates | Culled | Submitted |
|------|------------|--------|-----------|
| Before time filter | 500 | 0 | 500 |
| After EE.2.5.2b filter | 90 | 410 | 90 |

Submitted means the event passed the time filter and would receive an ImGui draw call. It is not a confirmed pixel.

| Event type | Time | Width | Cull rule |
|------------|------|-------|-----------|
| Animation / dynamic / build-layer / feature animation | Effective interval | duration × zoom, min 8 px | interval intersects padded window |
| Feature impulse bars | authored point | beat-relative half width | sorted lower-bound on padded window |
| Camera clips | clip start/end | clip duration, min 6 px | interval intersects padded window |
| Camera keyframes | authored point | 6 px triangle | point inside padded window |
| Global events | authored point | 5 px circle | point inside padded window |
| Audio clips | clip start/end | clip duration | interval intersects padded window |

Hit testing, drag, trim, box select, undo, save, and playback still read Timeline data. They do not depend on whether a bar was submitted this frame.

| ID | State |
|----|--------|
| EE-270 | Group separators find the first group header once, then compare indices. |
| EE-271 | `timelineClipEvents` is labeled `sampled-estimate refreshEverySampledFrames=30`. |
| EE-272 | Client vertical scroll, auto-scroll, cross-viewport drag/drop, and box select stay **NOT MEASURED**. JVM range tests do not close that gap. |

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

1. Review EE.2.5.3. Do not start EE.3 or AE.4. EE.2.5 stays open until client rows are measured.
2. Run the client capture in EE-05. Do not treat JVM hotspot times as Minecraft frame times.
3. Build a render-only event index only if client data shows the visible-row walk is costly.
4. Layout cache only if the client capture shows repeated builds in one frame.
5. Skip the no-edit recovery write (EE-251) without changing session migration or failed-write retry.

## EE.2.4 leftovers closed in this phase

- EE-249: retire cleanup test now migrates a real session key.
- EE-250: element merge asserts names, lock, collapse, visibility, and reload.
