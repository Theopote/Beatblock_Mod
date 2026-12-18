# EE.2.5 — Performance & full regression

**Status:** Not started (after EE.2.4 in-client sign-off)  
**Baseline:** EE.2.4 closure commit on `master`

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

- Stress layout build with 64 dynamics (`Ee25VisibleRowLayoutStressTest` — TBD).
- Grep gate: no new `findRowAtScreenY` in dynamic-track interaction paths.

## Stop

- EE.2.4 signed off in-client.
- No EE.3 feature work in this phase.