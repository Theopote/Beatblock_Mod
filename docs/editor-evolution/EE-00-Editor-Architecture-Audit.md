# EE.0 — Editor Architecture Audit

**Baseline:** `286f255c` (`perf(audio): 优化 WAV 解码器批量读取与内存边界控制`)  
**Phase:** EE.0 (docs only) — AE.3 code freeze held; AE.4 deferred  
**Authority:** Timeline remains the single performance document. Do not invent a second show model.

Companion docs: [EE-00-Capability-Matrix.md](EE-00-Capability-Matrix.md) · [EE-00-Timeline-Gap-Analysis.md](EE-00-Timeline-Gap-Analysis.md) · [EE-01-Implementation-Plan.md](EE-01-Implementation-Plan.md) · [EE-Roadmap.md](EE-Roadmap.md)

---

## 1. Executive verdict

BeatBlock already has a **real Timeline document** (`Track` → `Clip` → `TimelineEvent`), a mature **CommandManager** edit stack, and strong **play / seek / export** reconstruction for animation, camera, global VFX, and audio. What blocks “free authoring” is not a missing Animation Engine — it is that the **UI timeline is still a fixed slot grid**, track chrome (mute/solo/lock/rename) lives mostly in **ImGui session state**, and there is **no general Add Track** entry that creates document-backed tracks the runtime understands.

| Layer | Verdict |
|-------|---------|
| Document model (`Timeline` / `Track` / `Clip`) | **KEEP and extend** — do not replace |
| Command / Undo | **KEEP** — expand track CRUD commands |
| Playback / compile / export | **KEEP** — wire new track metadata into existing dirty/seek paths |
| Timeline UI row model (`TimelineTrackMeta` fixed indices) | **EVOLVE in EE.1–EE.2** — primary authorship bottleneck |
| Spatial / AutoMap / camera evaluators | **DO NOT rework** in EE.0–EE.1 |

---

## 2. Timeline data model

### 2.1 Track types

[`TrackType`](../../src/main/java/com/beatblock/timeline/TrackType.java):

```text
AUDIO | CAMERA | ANIMATION | BUILD_LAYER | EVENT | PARTICLE
```

**Missing as first-class types (EE vision):** Transform, VFX, Automation, Folder, CameraCut, Marker-as-track, Analysis-as-track.

**How capabilities map today (anti-duplication):**

| EE concept | Current home |
|------------|--------------|
| Audio | `TrackType.AUDIO` + `AudioTrackData` feature sub-rows |
| Analysis lanes | UI rows under audio group via `TrackRegistry` / feature tracks — not separate `TrackType` |
| Animation | `TrackType.ANIMATION` (`animation_block`, `animation_auto`, feature sub-tracks) |
| Build / reveal | `TrackType.BUILD_LAYER` (dynamic, capped) |
| Camera motion | `TrackType.CAMERA` + `EventType.CAMERA_KEYFRAME` on clips |
| Camera cut (unique) | **MISSING** — no dedicated cut track; camera is one track with PATH/keyframe clips |
| VFX | `TrackType.EVENT` global track + `GlobalTrackCompiler` / VFX creator → global events |
| Markers | `Timeline.markers` list — not a track |
| Automation / free keyframes (non-camera) | **MISSING** as document track |
| Folder | UI group rows only (`ROW_AUDIO_GROUP` / `ROW_ANIMATION_GROUP` / `ROW_ACTION_GROUP`) |
| Particle track | Enum value exists; no general UI “add particle track” path found (VFX particle kinds go through VFX creator → global) |

### 2.2 Default tracks and IDs

[`Timeline.installDefaultTracks`](../../src/main/java/com/beatblock/timeline/Timeline.java) hardcodes:

| Constant | Id | Type |
|----------|-----|------|
| `TRACK_ID_AUDIO` | `audio` | AUDIO |
| `TRACK_ID_ANIMATION_BLOCK` | `animation_block` | ANIMATION |
| `TRACK_ID_ANIMATION_AUTO` | `animation_auto` | ANIMATION |
| (via support) | build-layer default | BUILD_LAYER |
| `TRACK_ID_CAMERA` | `camera` | CAMERA |
| `TRACK_ID_GLOBAL` | `global` | EVENT |

Dynamic IDs also appear for animation feature tracks (`animation_block_feature_*`) and build-layer tracks.

### 2.3 Track / Clip / Event fields

[`Track`](../../src/main/java/com/beatblock/timeline/Track.java): `id`, `name`, `type`, `clips`, `enabled`, optional `audioData`.

**Not on document Track:** mute, solo, lock, folder parent, stage-object binding, color, height, sort index (list order is `Timeline.tracks` order, but UI rows are **not** 1:1 with that list).

[`TimelineOperations`](../../src/main/java/com/beatblock/timeline/TimelineOperations.java) can `addTrack` with a 12-char UUID — **API exists**; general undoable UI command for arbitrary types does **not**.

### 2.4 Persistence

- Project I/O: [`OscProjectStore`](../../src/main/java/com/beatblock/timeline/project/OscProjectStore.java) → `animationTracks` via [`TimelineAnimationPersistence`](../../src/main/java/com/beatblock/timeline/project/TimelineAnimationPersistence.java).
- Persisted track set = core IDs + animation feature tracks + build-layer tracks.
- **Empty tracks are skipped** on save (`track.getClips().isEmpty()`).
- Track JSON stores `trackId` (+ build-layer `trackName`) and clips/events — **not** `enabled`, mute/solo/lock, or UI custom names.
- Stage objects: [`StageObjectPersistence`](../../src/main/java/com/beatblock/engine/StageObjectPersistence.java) / BuildLayer persistence — parallel to tracks, bound by **event parameters** (`targetObject`) and layer↔track commands, not by a Track.folder/bind field.

### 2.5 Mute / Solo / Lock / Enable semantics

| Flag | Storage | Runtime meaning |
|------|---------|-----------------|
| `Track.enabled` | Document | Checked in [`CameraTrackCompiler`](../../src/main/java/com/beatblock/timeline/playback/CameraTrackCompiler.java); **not** generally enforced in `StageEventCompiler` |
| Mute / Solo / Lock / visibility / custom name / collapse | [`TimelineTrackListState`](../../src/main/java/com/beatblock/timeline/rendering/TimelineTrackListState.java) (row-index arrays) | Editor UX; `isEffectivelyMuted`; lock gates edits via presenters — **session/UI**, partially copied in [`TimelineUiStateStore`](../../src/main/java/com/beatblock/timeline/rendering/TimelineUiStateStore.java), **not** the authoritative `.osc` show document |
| Marker lock | `MarkerEditPolicy` / marker edit state | Separate from track lock |

### 2.6 Commands / Undo

[`CommandManager`](../../src/main/java/com/beatblock/timeline/command/CommandManager.java) + rich command set under `timeline/command/` (clip edit, paste/cut, camera keyframe, markers, Smart AutoMap, build-layer create/delete/bind, etc.).

**Track-level CRUD:** strong for **BUILD_LAYER** (`CreateBuildLayerTrackCommand`, `DeleteBuildLayerTrackCommand`); weak/absent for general ANIMATION/CAMERA/AUDIO/EVENT track create-delete-reorder as first-class undoable ops.

---

## 3. Timeline UI architecture

### 3.1 Fixed slot grid (critical finding)

[`TimelineTrackMeta`](../../src/main/java/com/beatblock/timeline/rendering/TimelineTrackMeta.java) defines a **compile-time row index map**:

- Audio group + up to **16** audio sub-rows  
- Animation group + up to **16** feature sub-rows  
- Action group: block, auto, up to **16** build-layer rows, camera, global  

[`TimelineLayout.CONTENT_ROW_COUNT`](../../src/main/java/com/beatblock/timeline/rendering/TimelineLayout.java) = `ROW_GLOBAL_EVENT + 1`.

This is why “cannot freely add tracks” feels true in the editor even though `Timeline.addTrack` exists: **the ImGui timeline does not render an open-ended track list**.

### 3.2 What UI already has

| Capability | Evidence | Status |
|------------|----------|--------|
| Dockspace / timeline panel | `TimelineRenderer`, dock helpers | EXISTS |
| Track headers (name, mute/solo/lock icons) | [`TrackRenderer.drawTrackLabel`](../../src/main/java/com/beatblock/timeline/rendering/TrackRenderer.java), Icons | PARTIAL (UI state) |
| Ruler / playhead / scrub | `PlayheadScrubInteraction`, layout ruler | EXISTS |
| Fold groups | `TimelineTrackListState` collapsed groups | PARTIAL (fixed groups) |
| Scroll / zoom / fit | Icons + toolbar presenters | EXISTS |
| Box select | [`TimelineBoxSelectHandler`](../../src/main/java/com/beatblock/timeline/interaction/TimelineBoxSelectHandler.java) | EXISTS |
| Clip move / split / trim / paste | Phase 1.5.x commands + interaction | EXISTS (type-specific rules) |
| Context menus | [`TimelineInteractionPopups`](../../src/main/java/com/beatblock/timeline/interaction/TimelineInteractionPopups.java) | PARTIAL |
| Create build-layer track | Popup → `CreateBuildLayerTrackCommand` | EXISTS (one type only) |
| **Add Track menu** | `Icons.Timeline.ADD_TRACK` **defined but unused** outside `Icons.java` | MISSING |
| Inspector linkage | Property presenters / `AnimationPropertyEditor` | EXISTS for events/clips |
| Curve editor (general) | Camera easing only | MISSING for general automation |

### 3.3 Inspector vs track header

Matches EE intent already in spirit: detailed animation/spatial params live in property editors (`AnimationPropertyEditor`, spatial sections), not packed into the track header. EE.2 should keep headers compact.

---

## 4. Runtime consistency

| Mutation | Invalidation / cleanup | Notes |
|----------|------------------------|-------|
| `Timeline.addTrack` / `removeTrack` | `markAnimationEventsDirty` + `documentGeneration` | EXISTS |
| Clip/event edits via commands | Dirty + undo | EXISTS |
| Formal seek / reconstruct | `BeatBlockClientDriver` / `StagePlaybackCoordinator` | EXISTS (AE.3 hardened) |
| Export parity | [`VideoExportFrameSampler`](../../src/main/java/com/beatblock/client/export/VideoExportFrameSampler.java) samples frozen compile | EXISTS |
| Delete track leftovers | Build-layer delete command restores on undo; general track delete sparse | PARTIAL |
| `Track.enabled` vs mute | Camera respects `enabled`; mute is UI | GAP — EE.1 must define document semantics |
| Preview vs export | Shared sampling intent documented in export bridge | KEEP |

**Do not** rebuild the Animation Engine for EE; extend dirty/enable semantics when document track flags become real.

---

## 5. Object ↔ track coupling (EE.5 preview)

Today binding is **event-parameter centric** (`targetObject` on stage animation payloads) and **layer↔track** for build layers — not “one StageObject = one Animation Track”.

Multiple animation events/tracks can already target the same StageObject; **blend rules are last-writer / overlapping instance behavior in the engine**, not an authored Override/Additive/Multiply policy. That is explicitly **EE.5**, not EE.1.

---

## 6. What to keep vs change

### Keep

- `Timeline` / `Clip` / `TimelineEvent` / `CommandManager`
- `OscProjectStore` + migration pipeline
- Stage compile (`StageEventCompiler`), camera evaluator, global VFX path, export sampler
- Spatial AE.3 contracts (EffectiveTiming, STEP/BURST persistence)

### Change (later phases; planned in EE.1+)

- Decouple UI rows from fixed `TimelineTrackMeta` indices toward document-ordered tracks
- Promote mute/solo/lock (and enable) to document fields with runtime meaning
- General Add Track + undoable track CRUD
- Optional new `TrackType` values only when a compiler consumer exists (or explicit DEFERRED stub)

### Do not do in EE

- Second timeline / parallel AutoMap show document
- AE.4 Lighting / Morph / GPU
- Rewriting spatial propagation algorithms

---

## 7. EE.0 stop

Audit complete. Implementation starts only after review of this package and acceptance of [EE-01-Implementation-Plan.md](EE-01-Implementation-Plan.md).
