# AE.1.4 — Artistic Validation Report

**Baseline SHA:** `d8c53dfe2be5db06b767a6f3a92cfa7fc60ad924`  
**Scope:** Phase A authoring Hotfix (BB-363–366), then artistic reference infrastructure and Gravity / Pulse / Rhythm Dialogue. Stops before AE.2.  
**Legacy move contract:** Free-move for **all** single-owned `ANIMATION` clips (Musical and Legacy) is intentional (BB-357 note).

---

## 1. Phase A — Final Authoring Hotfix (BB-363–366)

| ID | Delivery | Evidence |
|----|----------|----------|
| BB-363 | Move: capture after → restore → `execute`; honor boolean; refuse leaves clean doc | `TimelineDragCommitSupport.commitEventDrag`; `Ae14AuthoringHotfixTest.moveCommitRefuseLeavesNoResidue` |
| BB-364 | Production Trim finish passes real `TimelineTrackListState`; Move/Marker lock+stale re-check | `TimelineContentInteraction` / `TimelineInteraction`; Marker/Move finish overloads |
| BB-365 | Bars &lt; 16px prefer `HitType.EVENT` (whole move); Marker/Trim via zoom/panel | `AnimationEventBarHitTest.NARROW_BAR_BODY_PRIORITY_PX`; narrow/wide hit tests |
| BB-366 | Live preview does not ratchet project duration; commit uses `max(gestureStart, contentEnd)` | `DragController.syncSingleOwnedClipBounds`; Trim `applyClipBounds`; `withFinalTimelineDuration` |

Forced suite: `Ae14AuthoringHotfixTest` (+ updated `Ae13R2AuthoringClosureTest.narrowBarPrefersBodyMove`).

AE.1.3 residual BB-363–366 closed by this Hotfix — no AE.1.3 R3.

---

## 2. Phase B — Artistic Reference Infrastructure

Reuse only (no second golden framework; see `SHOWCASE_SPEC.md`):

| Asset | Path |
|-------|------|
| Fixtures | `Ae14ArtisticReferenceFixtures` |
| Level A/B tests | `Ae14ArtisticReferenceTest` |
| I/O | `OscProjectStore` save/load |
| Audio | Synthetic `synthetic://ae0/s0x.wav` (same AE.0 synthetic license) |
| Stages | `BuildLayerManager` / `StageObjectSystem` |

Projects are editable in-memory timelines (and OSC round-trip), not param Maps.

### Load / export (owner)

1. Run or open fixture via Golden harness / load saved `.osc` from test resources once generated.
2. Bind synthetic audio path already set in metadata (`audioPath` / `audioKind=SYNTHETIC`).
3. Edit Musical Impact on Animation Block track; save via existing project save.
4. Preview in-editor; MP4 via existing `VideoExportService` (Level D).

---

## 3. Phase C–E — Reference performances

| Ref | Project ID | Duration | Focus |
|-----|------------|----------|-------|
| A Gravity | `ae14-a-gravity` | 18s | Musical Weighted Drop — accents, bounce/damping contrast, Zero Anticipation, group alternate |
| B Pulse | `ae14-b-pulse` | 18s | Soft / Punch / Elastic same Energy & rhythm |
| C Rhythm Dialogue | `ae14-c-rhythm-dialogue` | 24s | Drop + Pulse call/response + tutti |

Level A/B: `Ae14ArtisticReferenceTest` (musical keys, styles, OSC round-trip).  
Level C/D: **NOT_EXECUTED** (requires Minecraft owner run).

---

## 4. Phase F — Real Minecraft Acceptance

| Item | Level | Status |
|------|-------|--------|
| Unit / compile / Hotfix tests | A | PASS (local; CI SHA filled after push) |
| In-memory production paths / OSC | B | PASS (`Ae14ArtisticReferenceTest`) |
| Play / pause / seek | C | NOT_EXECUTED |
| Impact Marker edit in UI | C | NOT_EXECUTED |
| Beat snap in UI | C | NOT_EXECUTED |
| Undo / Redo in UI | C | NOT_EXECUTED |
| Copy / Paste / Duplicate in UI | C | NOT_EXECUTED |
| Save / reload in game | C | NOT_EXECUTED |
| 30 / 60 FPS MP4 export | D | NOT_EXECUTED |
| A/V sync / pose parity | D | NOT_EXECUTED |
| Multi-play stability | C/D | NOT_EXECUTED |

### Owner checklist (Level C/D)

- [ ] Load Gravity / Pulse / Rhythm Dialogue project
- [ ] Play / pause / seek; Impact Marker drag; beat snap
- [ ] Undo / Redo; Copy / Paste / Duplicate
- [ ] Save and reload
- [ ] Export 30 fps and 60 fps MP4 with audio
- [ ] Confirm preview vs export pose consistency
- [ ] No obvious hitch / jump / stray particles over two full plays

---

## 5. Phase G — Artistic Evaluation

| Reference | Rhythm | Weight | Style ID | Fluidity | Ensemble | Authoring | Status |
|-----------|--------|--------|----------|----------|----------|-----------|--------|
| A Gravity | — | — | — | — | — | — | NOT_EVALUATED |
| B Pulse | — | — | — | — | — | — | NOT_EVALUATED |
| C Rhythm Dialogue | — | — | — | — | — | — | NOT_EVALUATED |

Scores (1–5) only after real viewing — do not invent.

---

## 6. CI

- SpotBugs (`spotbugsCheck`): PASS (0 new findings).
- Delivery SHA: `777c3677dc9859364cbad39e63e43d17e21613db`
- Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49330378191 — **6/6 PASS**

---

## 7. Stop

AE.1.4 Hotfix + reference scaffolding delivered. **Do not start AE.2.**
