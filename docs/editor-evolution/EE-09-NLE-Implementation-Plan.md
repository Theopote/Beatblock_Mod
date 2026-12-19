# EE.3.0 — Implementation plan

**Baseline:** `e1ac61df`.  
**EE.3.1 does not start until this audit is accepted.** EE.2 client frame times stay **NOT MEASURED**.

## EE.3.1 boundary

Unify the clip edits that already have commands. Do not add engines.

In scope:

- One user-visible result for move, trim, split, copy, paste, duplicate, and delete on audio, animation, and camera.
- Failures leave the document unchanged and do not push undo.
- Camera exclusive rule and audio exclusive rule stay as they are.
- Keyboard nudge and mouse drag keep today’s different snap behavior, but both must report failure the same way (no silent playhead jump, no partial commit).

Out of scope for EE.3.1:

- Cross-track move (NLE-1).
- Playback rate, in-clip loop, or a shared clip struct.
- New snap index or playhead magnet (EE.3.2).
- Particle tracks.
- Global/build-layer trim gestures.
- AE.4.
- Persistence format changes.

## Later slices (not this round)

| Slice | Work |
|-------|------|
| EE.3.2 | Route properties and generators through `SnapSystem` where a time is chosen. Add playhead as an optional magnet candidate. |
| EE.3.3 | Box-select move across one track first. Cross-track only after NLE-1 has a command. |
| EE.3.4 | Expose audio source-in in the properties panel if it is still metadata-only. No rate/loop. |
| EE.3.5 | Import → edit → preview → save → export checklist on one real project. |

## Automated tests to add in EE.3.1 (not written now)

- Audio move/trim/split undo restores `sourceStart`.
- Camera illegal drop still reverts (already in `Ee253aCameraOverlapTest`).
- Animation multi-select keeps spacing (already in `TimelineSelectionNudgeTest`).
- Locked track rejects each of move, trim, split, delete with `canUndo() == false`.

## Client checks for EE.3.1

- Drag, trim, split, undo on one audio clip and one camera clip.
- Alt/Ctrl/Shift wheel behavior from EE.2 stays.
- Overlapping camera clips still cannot be committed.

## Client performance capture (EE.2, still open)

View → Performance Monitor. For each scene: Reset, Start, perform the action, Stop, Export.

| Scene | Status |
|-------|--------|
| Small project idle and play | **NOT MEASURED** |
| 64 dynamic tracks | **NOT MEASURED** |
| Pan and zoom | **NOT MEASURED** |
| Vertical scroll, including empty space under the last row | **NOT MEASURED** |
| Drag and trim | **NOT MEASURED** |
| Multi-select and key repeat nudge | **NOT MEASURED** |
| Switch project, close, reopen | **NOT MEASURED** |

Record Timeline elapsed P50/P95/P99/Max, visible vs submitted rows, event total/visited/candidate/submitted, layout rebuilds, and memory. JVM `timelinePerf` numbers are not client frames. `latest.log` from the 01:51 session shows no BeatBlock crash; it is not a perf report.
