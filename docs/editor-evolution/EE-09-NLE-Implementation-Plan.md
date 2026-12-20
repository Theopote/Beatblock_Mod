# EE.3.1 — Implementation plan (active)

**Baseline:** `6919ccf` (Build #327).  
**EE.2 client frame times:** **NOT MEASURED** (do not forge a closeout).

## EE.3.1 boundary

Unify existing Audio / Animation / Camera edit paths. Do not add engines.

In scope (EE-302 … EE-307):

- Same legality / lock rules across mouse, keyboard, properties, context menu, clipboard.
- Audio `sourceStart` integrity on move / trim / split / undo.
- Camera exclusive + type-aware split (PATH ok; Dolly/Orbit refuse).
- Animation ownership-aware split; multi-select relative spacing kept.
- Atomic commands; no empty undo on refuse.
- UI: disable unsupported Split; brief toast on shortcut refuse.
- Contract docs updated for NLE-1..4.

Out of scope:

- Cross-track move implementation.
- Playback rate, in-clip loop, shared clip struct.
- New snap index or playhead magnet.
- Particle tracks; global/build-layer trim handles.
- EE.4 / AE.4; persistence format changes.

## Later slices

| Slice | Work |
|-------|------|
| EE.3.2 | Compatible cross-track move only where NLE-1 allows. Optional playhead magnet for **drag** only. |
| EE.3.3 | Box-select / multi-clip authoring polish on one track. |
| EE.3.4 | Expose audio source-in in properties if still metadata-only. No rate/loop. |
| EE.3.5 | Import → edit → preview → save → export checklist on one real project. |
| Global FX | Classify instantaneous vs continuous before trim/split UI (NLE-3). |

## Automated tests (EE.3.1)

`Ee31ClipEditConsistencyTest` plus existing Phase152/154 / `TimelineAudioSourceStartTest` / nudge / overlap suites.

## Client checks still required

- Drag, trim, split, undo on one audio clip and one camera PATH clip.
- Dolly/Orbit Split disabled + toast on shortcut.
- Single-owned animation Split disabled.
- Alt/Ctrl/Shift wheel from EE.2 stays.
- Overlapping camera clips still cannot commit.

## Client performance capture (EE.2.5, still open)

| Scene | Status |
|-------|--------|
| Small project idle and play | **NOT MEASURED** |
| 64 dynamic tracks | **NOT MEASURED** |
| Pan and zoom | **NOT MEASURED** |
| Vertical scroll (incl. empty space) | **NOT MEASURED** |
| Drag and trim | **NOT MEASURED** |
| Multi-select and key repeat nudge | **NOT MEASURED** |
| Switch project, close, reopen | **NOT MEASURED** |

JVM `timelinePerf` numbers are not client frames.
