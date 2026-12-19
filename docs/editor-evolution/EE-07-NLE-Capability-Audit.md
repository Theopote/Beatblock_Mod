# EE.3.0 — NLE capability audit

**Baseline:** `e1ac61df` (Build #326).  
**Scope:** Read-only audit of clip editing that already exists. No EE.3.1 implementation.  
**Client frame times:** **NOT MEASURED**.

Legend: IMPLEMENTED / PARTIAL / MISSING / NOT APPLICABLE.

Evidence is a class or test that actually performs the operation. A type name alone is not evidence.

## Track and clip kinds in code

| Kind | Where it lives |
|------|----------------|
| Audio | `TrackType.AUDIO`, `Timeline.TRACK_ID_AUDIO` |
| Animation | `TrackType.ANIMATION`, `TRACK_ID_ANIMATION_BLOCK` / `TRACK_ID_ANIMATION_AUTO` plus dynamic animation track ids |
| Camera | `TrackType.CAMERA`, `TRACK_ID_CAMERA` |
| Global effect | `TrackType.EVENT`, `TRACK_ID_GLOBAL` |
| Build layer | `TrackType.BUILD_LAYER`, `BuildLayerTrackSupport` |
| Feature | `FeatureTrack` on `Timeline.getFeatureTracks()`, not a `Clip` |
| Particle | `TrackType.PARTICLE` is accepted by `TimelineInteractionClipboard` paste typing only |

`Clip` stores timeline start/end. Audio source-in is metadata via `TimelineAudioBindingSupport`, not a field on every clip.

## Capability matrix

| Operation | Audio | Animation | Camera | Global | Build layer | Feature |
|-----------|-------|-----------|--------|--------|-------------|---------|
| Create | PARTIAL | IMPLEMENTED | IMPLEMENTED | PARTIAL | IMPLEMENTED | NOT APPLICABLE |
| Select | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | NOT APPLICABLE |
| Move | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | PARTIAL | PARTIAL | NOT APPLICABLE |
| Trim | PARTIAL | IMPLEMENTED | IMPLEMENTED | MISSING | MISSING | NOT APPLICABLE |
| Split | IMPLEMENTED | PARTIAL | IMPLEMENTED | PARTIAL | PARTIAL | NOT APPLICABLE |
| Copy / paste / duplicate / delete | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | NOT APPLICABLE |
| Cross-track move | MISSING | MISSING | MISSING | MISSING | MISSING | NOT APPLICABLE |
| Multi-select | PARTIAL | PARTIAL | PARTIAL | PARTIAL | PARTIAL | NOT APPLICABLE |
| Batch edit | MISSING | PARTIAL | MISSING | MISSING | MISSING | NOT APPLICABLE |
| Lock | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | NOT APPLICABLE |
| Snap while dragging | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | PARTIAL | PARTIAL | NOT APPLICABLE |
| Undo / redo | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | NOT APPLICABLE |
| Save / load | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED |

## Evidence

**Shared clipboard and history.** `TimelineEditSession.copy/cut/pasteAt/deleteSelection/duplicateSelection/splitAt` dispatch `CutTimelineEventsCommand`, `PasteTimelineEventsCommand`, `DeleteSelectedTimelineEntriesCommand`, `DuplicateTimelineEventsCommand`, `SplitClipCommand`. Menu: `MenuBarPanel` and `TimelineInteractionPopups` (Copy/Cut/Paste/Duplicate/Split/Delete/Properties). Tests: `PasteTimelineEventsCommandTest`, `CutTimelineEventsCommandTest`, `DeleteSelectedTimelineEntriesCommandTest`, `TimelineEditCommandsRegressionTest`.

**Move.** Mouse: `DragController.dragClip` / `dragEvent` / `dragEventGroup`, committed by `TimelineDragCommitSupport.commitClipDrag` → `ApplyClipDragCommand`, or `MoveEventCommand`. Keyboard: `TimelineSelectionNudge` (uniform delta, `NudgeResult`). Audio move refuses overlap via `AudioClipEditConstraints`. Camera mouse drag may preview across neighbors and commits only a legal gap (`TimelineClipDragCoordinator.isIllegalCameraDrop`). Camera keyboard nudge stays on the neighbor barrier (`CameraClipEditPolicy.resolveBlockedMoveStart`).

**Trim.** Camera edges: `TimelineCameraClipResizeHandler` + `CameraClipEditPolicy.clampTrimStart/End`, then `CameraPathTimingPolicy.remapEventTimes` in TRIM mode. Animation bars: `MusicalAnimationBarTrimHandler`. Audio left trim advances source start inside `TimelineAudioBindingSupport.clampAudioClipTiming` when an `ApplyClipDragCommand` snapshot is applied. No dedicated global-event or build-layer trim handler was found.

**Split.** `SplitClipCommand.canSplit(clip, time, trackId)`. Camera PATH split remaps keys (`Phase154CameraEditingTest`). Calling split on a generic clip is the same command; type-specific keyframe continuity is only proven for camera PATH.

**Create.** Camera: `CreateCameraClipCommand`, `CameraShotInsertionService`, context menu in `TimelineInteractionPopups`. Build layer: `CreateBuildLayerTrackCommand`. Animation events: `AddTimelineAnimationEventCommand`. Audio clips arrive through import / drop (`TimelineAudioDropHandler`), not a generic “add empty audio clip” command.

**Lock.** `TimelineInteractiveTrackSlots.isTrackLocked` is checked by drag, nudge, split, and delete.

**Select.** Click and box select: `TimelineContentInteraction`, `TimelineBoxSelectHandler`. Multi-event nudge keeps relative spacing (`TimelineSelectionNudgeTest`). Multi-clip camera/audio nudge moves as one delta or blocks. There is no cross-track transfer method.

**Global events.** Stored as clips/events on `TRACK_ID_GLOBAL`. They participate in clipboard commands. Overlap policy is not the camera exclusive rule. Trim/split behavior beyond `SplitClipCommand.canSplit` was not proven by a global-specific test in this audit.

**Feature.** `FeatureTrack` / `FeatureEvent`. Audio-bound clips remount them through `AudioClipFeatureProjection`. They are not selected or trimmed as clips. Magnet snap can target feature times (`SnapSystem`).

**Particle.** Enum and paste type check only. No particle track factory or trim/move tests were found. Treat as MISSING product surface.

## Edit-entry consistency

| Entry | Uses command history? | Notes |
|-------|----------------------|--------|
| Mouse drag / trim commit | Yes, on release | Live preview mutates the document, then `ApplyClipDragCommand` or revert. Illegal camera drop reverts. |
| Keyboard nudge | Yes | Builds before/after snapshots, then one command. Blocked nudge does not push undo. |
| Context menu / shortcuts | Yes | `TimelineEditSession` |
| Properties | Yes for timing writes that go through presenters/commands | Audio source start is metadata on the timeline, applied with clip bounds in `ApplyClipDragCommand` |
| Toolbar transport / snap toggles | No document command | UI state |
| AutoMap / camera writer | Yes when insertion commands run | `CameraShotTimelineWriter` refuses an overlapping camera insert |

Failure rollback is proven for camera create (`CreateCameraClipCommand` + `Ee253aCameraOverlapTest`) and for drag below threshold (`TimelineDragCommitSupport.revertClipDrag`). It is not proven for every properties field.

## Confirmed gaps (not fixed in this audit)

| ID | Severity | Fact |
|----|----------|------|
| NLE-1 | P1 | No cross-track move. Drag keeps `activeTrackId`. |
| NLE-2 | P1 | Snap is drag-only. `TimelineSelectionNudge` does not call `SnapSystem`. No dedicated playhead snap target. |
| NLE-3 | P2 | Audio, camera, and animation do not share one time model. Audio has source-in; camera has key remap; animation trim is event payload. Do not merge them. |
| NLE-4 | P2 | Global and build-layer clips can be copied and deleted, but trim is not a dedicated gesture. |
| NLE-5 | P2 | `TrackType.PARTICLE` has no authoring surface. |
| NLE-6 | P3 | Future BeatBlock thunder that reuses `minecraft` weather ids would be blocked. Source tagging is deferred. |
