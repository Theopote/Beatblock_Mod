# EE.1 — Implementation Plan (Dynamic Track System)

**Depends on:** EE.0 audit acceptance  
**Baseline at plan writing:** `286f255c`  
**Stance:** **Evolve** `Timeline` / `Track` / `CommandManager` / `OscProjectStore`. Do **not** replace the document or Animation Engine.

Related: [EE-00-Editor-Architecture-Audit.md](EE-00-Editor-Architecture-Audit.md) · [EE-00-Timeline-Gap-Analysis.md](EE-00-Timeline-Gap-Analysis.md)

---

## 1. Goal

Make tracks **first-class, document-backed, undoable, persistable** objects that the UI can create/manage without the fixed-slot illusion — while playback continues to compile from the same Timeline.

**Out of EE.1:** Add Track menu polish (thin stub OK), curve editor, blend engine, AutoMap lock policy, Camera Cut runtime, AE.4.

---

## 2. Design decisions (locked)

1. **Single document:** `Timeline.tracks` remains authority; UI derives rows from document (+ folder nesting), not from `TimelineTrackMeta` enums long-term.  
2. **Extend `Track`, don’t fork:** add document fields for mute / solo / locked / sortOrder (or list order) / optional `boundStageObjectId` / optional `folderId`. Keep `enabled`.  
3. **Reuse `TrackType` set first:** AUDIO, CAMERA, ANIMATION, BUILD_LAYER, EVENT, PARTICLE. New enum values only with a compiler consumer or explicit `DEFERRED` playback stub + tests that refuse silent no-ops in export.  
4. **Build-layer commands are the template:** mirror `CreateBuildLayerTrackCommand` / `DeleteBuildLayerTrackCommand` for general tracks.  
5. **Persist track shells:** empty tracks must round-trip (fix G7).  
6. **Runtime mute/enable:** compilers skip muted or disabled tracks consistently (animation, camera, global, build). Solo is editor audition filter; export uses mute+enabled only unless product later defines otherwise (document in tests).  
7. **Binding hook only:** `boundStageObjectId` optional metadata for EE.5; **no** blend in EE.1.

---

## 3. Work packages

### WP1 — Track document schema

**Files (expected):** `Track.java`, `TimelineAnimationPersistence.java`, Osc migration if schema bump needed, `docs/timeline-model.md` touch.

- Add fields + getters/setters (defaults: unmuted, unsoloed, unlocked, enabled).  
- Serialize/deserialize in track JSON (`trackId`, `type`, `name`, flags, optional bind/folder).  
- Migration: missing fields → defaults; preserve existing projects.  
- Stop skipping empty tracks on save (still allow omitting truly absent core tracks that were never created — prefer always writing core shells).

**Accept:** Osc round-trip test creates empty ANIMATION track with mute=true → reload → same flags.

### WP2 — Undoable track commands

**Files:** `timeline/command/` (new) + `CommandDescriptions.java`.

| Command | Behavior |
|---------|----------|
| `CreateTrackCommand` | type + name → `TimelineOperations`-style id; insert at index |
| `DeleteTrackCommand` | snapshot track+clips; forbid deleting last required core track if product requires (audio/camera/global policy — **keep core tracks**, allow extra ANIMATION/EVENT/CAMERA clones per policy table below) |
| `ReorderTracksCommand` | document list order |
| `RenameTrackCommand` | name only |
| `SetTrackFlagsCommand` | mute/solo/lock/enabled (mergeable optional) |

**Policy table (EE.1):**

| Type | User may create more? | User may delete? |
|------|----------------------|------------------|
| AUDIO | No (single primary for now) or yes later | No (core) |
| ANIMATION | **Yes** | Yes if not last reserved `animation_block` / document policy — prefer: allow delete of *extra* tracks only |
| CAMERA | Yes (extra) / keep one core | Extra only |
| EVENT | Yes extras; keep `global` | Extra only |
| BUILD_LAYER | Already yes | Existing rules |
| PARTICLE | **No UI create** until consumer | N/A |

**Accept:** CommandManager undo/redo restores track list and flags; `documentGeneration` bumps.

### WP3 — Compiler / play wiring

**Files:** `StageEventCompiler` (or track iteration entry), `CameraTrackCompiler`, `GlobalTrackCompiler`, build-layer compile path, tests.

- Skip `!enabled || muted` tracks when collecting events.  
- Ensure seek/export see the same skip set.  
- Lock does not affect play — only edit commands/UI.

**Accept:** Muted animation track events do not instantiate on play/seek/export; enabling restores.

### WP4 — Presentation bridge (minimal for EE.1)

**Files:** `TimelineTrackMeta` / `TimelineLayout` / `TimelineRenderer` / `TimelineTrackListState` — **incremental**, not full EE.2 rewrite.

- Introduce a `TimelineTrackRowModel` (or equivalent) built from `Timeline.getTracks()` + folder metadata.  
- Map existing special rows (audio feature subs, build layers) into the model.  
- Allow at least **one extra ANIMATION track** to appear and be selectable in the timeline after create command (even if header chrome is rough).  
- Wire mute/solo/lock toggles to document commands (not only row arrays). Keep `TimelineTrackListState` as cache if needed, but document wins on load.

**Accept:** JVM/UI test or headless row-model test: after `CreateTrackCommand(ANIMATION)`, row model contains new id; Osc save/load keeps it.

### WP5 — Thin Add Track entry (optional stub)

- Either toolbar button invoking a simple type picker for **allowed** types, or context menu “Add Animation Track”.  
- Full categorized menu → EE.2.  
- Must call `CreateTrackCommand` (no orphan ImGui rows).

---

## 4. Explicit non-goals

- Folder nesting UI polish, Camera Cut, Transform type, Automation curves  
- Multi-track blend policies  
- AutoMap regenerate locks  
- Replacing `TimelineTrackMeta` in one giant PR without tests  
- Portable pack regen / AE.0 golden  

---

## 5. Test plan

| Test | Assert |
|------|--------|
| `TrackFlagsOscRoundTripTest` | mute/solo/lock/enabled/name/type |
| `CreateDeleteTrackCommandTest` | undo/redo; core track protection |
| `MutedTrackSkippedInCompileTest` | compile/play snapshot empty for muted track events |
| `ExtraAnimationTrackVisibleInRowModelTest` | presentation includes dynamic track |
| Existing golden / AE.3 portable | still green (no semantic change to spatial) |

---

## 6. Exit criteria → EE.2

- Extra animation tracks creatable via command (+ stub UI), persisted, undoable, respected by compile when muted/disabled.  
- No second timeline model.  
- CI green.  
- Stop for EE.1 review before large timeline chrome rewrite (EE.2).

### EE.1 transitional limit (EE-112)

Dynamic animation tracks are capped at **32** (`DynamicAnimationTrackSupport.MAX_TRACKS` / `TimelineTrackMeta.MAX_DYNAMIC_ANIMATION_ROWS`) using fixed UI row slots. This is intentional for EE.1; **EE.2** must move to a document-driven visible-row layout instead of enlarging the fixed slot constant.

### EE.1 closure status (EE.1.6–EE.1.7)

| Area | Status |
|------|--------|
| Document-backed dynamic ANIMATION tracks (create / persist / compile / undo) | **Closed for EE.1** |
| Project load authoritative dynamic track set (EE-109) | **Closed** |
| Command history stability (create/delete/reorder, AppliedCommand) | **Closed** (EE-110, EE-115, EE-117) |
| Rename UI bound to track id (EE-116) | **Closed** for dynamic rows |
| Fixed 32-row UI bridge | **Transitional** — EE.2 removes slot ceiling |
| Full row-index → track-id UI state for all track kinds | **Deferred to EE.2** |

**Next phase:** EE.2 open multi-track timeline — document-driven visible rows, no fixed `MAX_DYNAMIC_ANIMATION_ROWS` growth pattern.

### EE.2.1 kickoff

See [EE-02-Visible-Row-Model.md](EE-02-Visible-Row-Model.md). EE-119: `Timeline.replaceTrackList` is reorder-only (same track id set).
