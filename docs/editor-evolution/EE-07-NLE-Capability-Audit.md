# EE.3.0 — NLE capability audit

**Baseline:** `6919ccf` (Build #327).  
**EE.3.1 revisions applied:** NLE-1..4 product corrections below.  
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
| Trim | PARTIAL | IMPLEMENTED | IMPLEMENTED | MISSING\* | MISSING | NOT APPLICABLE |
| Split | IMPLEMENTED | PARTIAL† | PARTIAL‡ | PARTIAL | PARTIAL | NOT APPLICABLE |
| Copy / paste / duplicate / delete | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | NOT APPLICABLE |
| Cross-track move | NOT APPLICABLE§ | NOT APPLICABLE§ | NOT APPLICABLE§ | NOT APPLICABLE§ | NOT APPLICABLE§ | NOT APPLICABLE |
| Multi-select | PARTIAL | PARTIAL | PARTIAL | PARTIAL | PARTIAL | NOT APPLICABLE |
| Batch edit | MISSING | PARTIAL | MISSING | MISSING | MISSING | NOT APPLICABLE |
| Lock | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | NOT APPLICABLE |
| Snap while dragging | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | PARTIAL | PARTIAL | NOT APPLICABLE |
| Undo / redo | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | NOT APPLICABLE |
| Save / load | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED | IMPLEMENTED |

\* Global effects must distinguish instantaneous vs continuous events before trim (NLE-3). Do not add a generic trim handle in EE.3.1.  
† Single-owned animation clips refuse split (`AnimationClipSplitSupport`). Multi-event clips may split when both sides keep animation events.  
‡ PATH + LINEAR ease may split; Dolly/Orbit/procedural and non-LINEAR PATH refuse (`CameraPathSplitSupport`).  
§ Cross-track move is **not** a uniform missing feature. Compatible transfers (e.g. animation → animation) are an EE.3.3 product decision. Camera ↔ audio ↔ feature transfers stay forbidden (NLE-1).

## Evidence

**Shared clipboard and history.** `TimelineEditSession.copy/cut/pasteAt/deleteSelection/duplicateSelection/splitAt` dispatch clipboard and split commands. Menu: `MenuBarPanel` and `TimelineInteractionPopups`.

**Move.** Mouse: `DragController` → `ApplyClipDragCommand`. Keyboard: `TimelineSelectionNudge` (exact step, **no** `SnapSystem` — intentional, NLE-2). Camera mouse may preview across neighbors; commit requires a legal gap.

**Trim.** Camera edges + key remap. Animation bars: `MusicalAnimationBarTrimHandler`. Audio left trim advances `sourceStart` via `ApplyClipDragCommand` / `TimelineAudioBindingSupport`.

**Split.** `SplitClipCommand.canSplit(clip, time, trackId)` plus type gates. Audio advances right-side `sourceStart`. Unsupported types disable Split in menus and return a brief toast on shortcut refusal (EE-307).

**Lock.** `TimelineInteractiveTrackSlots.isTrackLocked` rejects drag, nudge, split, and delete.

## Product corrections (EE.3.0 acceptance)

| ID | Severity | Decision |
|----|----------|----------|
| NLE-1 | Product | Cross-track only among compatible types. Do not treat “all MISSING” as a mandate to allow every transfer. |
| NLE-2 | Product | Keyboard nudge and properties exact time input intentionally skip `SnapSystem`. Not a P1 defect. AutoMap keeps its own rhythm rules. |
| NLE-3 | Product | Global FX: instantaneous vs continuous before any trim/split UI. |
| NLE-4 | Product | Split capability follows type semantics. Disable when playback would be wrong. |
| NLE-5 | P2 | `TrackType.PARTICLE` has no authoring surface. |
| NLE-6 | P3 | Weather sound source tagging deferred. |

## Edit-entry consistency

| Entry | Uses command history? | Snap |
|-------|----------------------|------|
| Mouse drag / trim commit | Yes, on release | Toolbar snap flags |
| Keyboard nudge | Yes | Exact step (Shift = coarse). No snap. |
| Context menu / shortcuts | Yes | N/A |
| Properties timing | Yes via presenters | Exact input. No snap. |
| AutoMap / camera writer | Yes when insertion commands run | Own music placement rules |

Failure rollback: refused edits must not push empty undo (`AppliedCommand.wasApplied`).
