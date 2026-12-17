# EE.0 — Timeline Gap Analysis

**Baseline:** `286f255c`  
**Vision source:** EE product brief (DaVinci-like timeline UX, Sequencer-like object binding, Ableton-like automation later).

Statuses vs vision: **EXISTS** · **NEEDS_POLISH** · **NEEDS_NEW**

---

## 1. Information architecture map

| Proposed EE affordance | Today | Verdict |
|------------------------|-------|---------|
| **+ Add Track** menu (Audio / Animation / Transform / Camera / Camera Cut / VFX / Automation / Event / Folder) | Icon glyph only (`Icons.Timeline.ADD_TRACK`); unused. Build-layer create exists in context menu | **NEEDS_NEW** (general); build-layer = reference |
| Dynamic multi-track timeline | Document `List<Track>` open-ended; **UI** fixed `TimelineTrackMeta` slots (16+16+16 caps) | **NEEDS_NEW** (UI↔model bridge) |
| Folder Track | Fixed UI groups (audio / animation / action) | **NEEDS_NEW** (document folder) / **NEEDS_POLISH** (collapse) |
| Object-bound tracks | Binding via event `targetObject` + build-layer bind commands | **NEEDS_POLISH** → **NEEDS_NEW** bind field + multi-track (EE.5) |
| Camera Cut global unique | Single CAMERA track with clips/keyframes | **NEEDS_NEW** |
| Automation sub-track / curve editor | Camera easing + keyframes only | **NEEDS_NEW** (EE.4) |
| Unified Inspector | Property presenters / animation editors exist | **EXISTS** / **NEEDS_POLISH** |
| Animation library → timeline drag | Event templates / library paths exist | **NEEDS_POLISH** |
| Track header Mute / Solo / Lock | `TimelineTrackListState` row flags + Icons | **NEEDS_POLISH** → promote to document |
| Clip NLE (move/copy/split/trim/box/multi) | Substantial Phase 1.5.x surface | **EXISTS** / type-specific **NEEDS_POLISH** |
| Snap: Beat | Drag/snap helpers present in interaction stack | **EXISTS** / **NEEDS_POLISH** |
| Cross-track drag with compatibility | Clipboard paste compatibility by `TrackType` | **EXISTS** / **NEEDS_POLISH** |

---

## 2. Structural gaps (ordered by EE leverage)

### G1 — UI slot grid ≠ document track list (P0)

- **Symptom:** User cannot freely add animation/camera/event tracks in the timeline UI.
- **Cause:** [`TimelineTrackMeta`](../../src/main/java/com/beatblock/timeline/rendering/TimelineTrackMeta.java) / [`TimelineLayout.CONTENT_ROW_COUNT`](../../src/main/java/com/beatblock/timeline/rendering/TimelineLayout.java) are fixed index maps; mute/lock arrays sized to that count.
- **Document truth:** [`Timeline.tracks`](../../src/main/java/com/beatblock/timeline/Timeline.java) is already a dynamic list; [`TimelineOperations.addTrack`](../../src/main/java/com/beatblock/timeline/TimelineOperations.java) works.
- **EE.1 direction:** Introduce a **track presentation model** driven by document order (and folders), not hardcoded row enums. Keep slot caps only as soft limits if needed for perf.

### G2 — Track chrome is session UI, not show data (P0)

- Mute / Solo / Lock / custom names / collapse live in [`TimelineTrackListState`](../../src/main/java/com/beatblock/timeline/rendering/TimelineTrackListState.java).
- [`Track.enabled`](../../src/main/java/com/beatblock/timeline/Track.java) is document-backed but barely consumed (camera compiler).
- **EE.1 direction:** Persist mute/solo/lock/enabled (and order) in `.osc`; define runtime: mute ≡ skip compile/play contribution; lock ≡ edit gate; solo ≡ audition filter (editor) with documented export behavior.

### G3 — No general Add Track / track CRUD commands (P0)

- Only first-class dynamic create UX: **build-layer** via [`TimelineInteractionPopups`](../../src/main/java/com/beatblock/timeline/interaction/TimelineInteractionPopups.java) → `CreateBuildLayerTrackCommand`.
- **EE.1 direction:** `CreateTrackCommand` / `DeleteTrackCommand` / `ReorderTracksCommand` / `RenameTrackCommand` through `CommandManager`, typed by existing `TrackType` first.

### G4 — Object ↔ multi-track blend undefined (P0 for EE.5)

- Same StageObject can already be targeted by multiple animation events.
- No authored Override / Additive / Multiply / Weighted Blend.
- **Do not** invent blend in EE.1 beyond optional `boundStageObjectId` metadata hook.

### G5 — Camera Cut / Transform / Automation / VFX-as-TrackType (P1)

| Type | Gap |
|------|-----|
| Camera Cut | No active-camera switcher track |
| Transform | No dedicated track; motion folded into animation |
| Automation | No general param curve document |
| VFX track | Capability exists on **global EVENT**; new type optional later to avoid duplicate compilers |

### G6 — Smart AutoMap vs manual timeline (P1 EE.6)

- AutoMap already **writes Timeline events** (`SmartAutoMapGenerateCommand`) — good (single authority).
- Gap: regenerate / lock / “don’t overwrite user edits” policy incomplete relative to EE.6 workflow diagram.
- **Do not** build a second AutoMap timeline.

### G7 — Persistence skips empty tracks (P2)

- [`TimelineAnimationPersistence.toJson`](../../src/main/java/com/beatblock/timeline/project/TimelineAnimationPersistence.java) omits tracks with no clips — empty user-created tracks vanish on save.
- EE.1 must persist track **shells** (id/type/name/flags) even when clip-less.

---

## 3. Clip editing gaps (EE.3 preview)

Already strong: split (`SplitClipCommand`), drag commit, paste compatibility, musical trim, camera split restrictions.

Still thin relative to DaVinci-class NLE:

- Arbitrary animation track count as drag targets  
- Cross-type move policies beyond clipboard  
- Batch multi-clip inspector  
- Per-type time-stretch semantics (audio vs animation) documented but not fully generalized  

EE.3 owns these after EE.1–2 make tracks addressable.

---

## 4. Runtime consistency gaps

| Scenario | Gap |
|----------|-----|
| Disable track for play | `enabled` incomplete across compilers |
| Mute during play/export | UI mute ≠ compile skip |
| Reorder tracks | UI custom order vs document list vs compile order unclear |
| Delete non–build-layer track | Sparse command coverage; residue risk if UI allowed delete |
| Seek after track add | Dirty path exists; needs regression when UI adds tracks |

---

## 5. Recommended EE sequencing (from gaps)

```text
G1+G2+G3+G7  → EE.1 (model + commands + persist)
G1 UI polish → EE.2 (headers, scroll, Add Track menu)
Clip NLE     → EE.3
Curves       → EE.4
G4 blend     → EE.5
G6 AutoMap   → EE.6
Blank-project workflow → EE.7
```

---

## 6. Anti-goals (restate)

- No Timeline model replacement  
- No visual-only tracks without runtime meaning  
- No AE.4 / spatial algorithm rewrite in EE.0–EE.1
