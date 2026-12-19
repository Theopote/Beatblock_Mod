# EE.3.0 — Editing contract (do not merge clip types)

**Baseline:** `e1ac61df`. This is the contract EE.3.1 must keep. It is not a new data model.

## Time meaning by type

| Type | Timeline start/end | Extra time | What move/trim must preserve |
|------|--------------------|------------|------------------------------|
| Audio | `Clip` start/end, half-open, no overlap (`AudioClipEditConstraints`) | `sourceStart` metadata (`TimelineAudioBindingSupport`) | Duration on move. Left trim advances source start. Right trim does not rewind source start. |
| Camera | `Clip` start/end, half-open, no overlap (`CameraClipEditPolicy`) | Keyframe times inside the clip | Mouse drag may preview across neighbors and commits only a legal gap. Keyboard nudge stops at the neighbor. Trim re-validates the final interval. PATH split remaps keys. |
| Animation | Clip bounds plus event time | Musical bar payload (`MusicalAnimationBarTrimHandler`) | Single-owned animation clips translate with the event (`TimelineEventMovePolicy`). Multi-select uses one delta. |
| Global / build layer | Clip or event time on their own track | None proven | Do not apply the camera exclusive rule. |
| Feature | Not a clip | `FeatureEvent` time | Follows an audio clip only through `AudioClipFeatureProjection` / drag snapshots. |

Playback rate and loop-inside-a-clip are **not** fields on `Clip`. Do not add them in EE.3.1.

## Overlap

| Track | Rule |
|-------|------|
| Camera | Exclusive. Adjacent touch is legal. No auto-delete of the neighbor. |
| Audio | Exclusive. Same half-open test. |
| Animation | Overlap allowed. |
| Global, build layer | No exclusive policy found. Leave them overlapping until a product rule exists. |
| Feature | Many events at one time are normal. |

## Snap contract (existing, not a new index)

`SnapSystem.snapWithGuides` already considers, when the toolbar flags are on:

- grid (`snapToGrid`)
- beats (`ReferenceBeatResolver`, else BPM)
- magnet: clip edges, event times, markers, feature times

Call site that uses it for authoring drags: `DragController.applySnapWithGuides`. Threshold is `SnapSystem.SNAP_THRESHOLD_SECONDS` (0.08s).

Keyboard nudge, properties numeric fields, and AutoMap phrase placement do **not** all go through this method. `TimingSnapResolver` is a separate generator snap. EE.3.2 may route those callers through `SnapSystem`. EE.3.1 must not build a second snap index.

Playhead snap is **not** implemented. The playhead is not a magnet candidate.

## Command contract

- A successful edit pushes one undo entry.
- A refused edit does not push an empty entry (`AppliedCommand.wasApplied`).
- Preview may mutate the live timeline; release either commits the snapshot or `revertClipDrag`.
- Lock (`TimelineInteractiveTrackSlots.isTrackLocked`) rejects the edit.

## Weather sound source (deferred)

`EditorWeatherSoundGate` blocks only `minecraft` plus the four vanilla weather paths. Another namespace with the same path is allowed. A future BeatBlock cue that wants vanilla thunder must not reuse those `minecraft` ids without a source flag. That flag is out of scope until an authored-sound module exists.
