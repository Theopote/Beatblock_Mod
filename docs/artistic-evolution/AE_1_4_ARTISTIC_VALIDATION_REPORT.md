# AE.1.4 — Artistic Validation Report

**Baseline SHA:** `96e30f7f` (pre-R1)  
**Scope:** Phase A Hotfix (BB-363–366) + R1 Artistic Reference Delivery (BB-367–373). Stops before AE.2.  
**Legacy move contract:** Free-move for **all** single-owned `ANIMATION` clips (Musical and Legacy) is intentional (BB-357 note).  
**Owner guide:** [AE_1_4_OWNER_ACCEPTANCE.md](AE_1_4_OWNER_ACCEPTANCE.md)

---

## 1. Phase A — Final Authoring Hotfix (BB-363–366)

| ID | Delivery | Evidence |
|----|----------|----------|
| BB-363 | Move: capture after → restore → `execute`; honor boolean; refuse leaves clean doc | `TimelineDragCommitSupport.commitEventDrag`; `Ae14AuthoringHotfixTest.moveCommitRefuseLeavesNoResidue` |
| BB-364 | Production Trim finish passes real `TimelineTrackListState`; Move/Marker lock+stale re-check | `TimelineContentInteraction` / `TimelineInteraction`; Marker/Move finish overloads |
| BB-365 | Bars &lt; 16px prefer `HitType.EVENT` (whole move); Marker/Trim via zoom/panel | `AnimationEventBarHitTest.NARROW_BAR_BODY_PRIORITY_PX`; narrow/wide hit tests |
| BB-366 | Live preview does not ratchet project duration; commit uses `max(gestureStart, contentEnd)` | `DragController.syncSingleOwnedClipBounds`; Trim `applyClipBounds`; `withFinalTimelineDuration` |

Forced suite: `Ae14AuthoringHotfixTest`.

---

## 2. R1 Phase A — Editor boundary fixes (BB-367–369)

| ID | Delivery | Evidence |
|----|----------|----------|
| BB-367 | Multi-select shared final project duration across `UpdateAnimationEventCommand`s | `TimelineDragCommitSupport` + `withSharedTimelineDuration`; `multiSelectMoveSharesFinalProjectDuration` |
| BB-368 | Stale gesture refuse when non-owned params diverge from before | `GestureParamIntegrity`; Marker/Move/Trim finish paths; `markerRefuseWhenExternalEnergyChanged` |
| BB-369 | Multi-event parent clip union bounds; sibling end covered | `MusicalAnimationBarTrimHandler.applyClipBounds` / `eventEndSeconds`; `multiEventParentTrimKeepsSiblingEndInsideClip` |

---

## 3. Reference infrastructure + audio (BB-370–371)

Reuse only (no second golden framework; see `SHOWCASE_SPEC.md`):

| Asset | Path |
|-------|------|
| Fixtures | `Ae14ArtisticReferenceFixtures` |
| Level A/B tests | `Ae14ArtisticReferenceTest` |
| OSC writer | `Ae14ArtisticReferenceResourceWriterTest` |
| I/O | `OscProjectStore` |
| Audio | `synthetic://ae14/*.wav` → `src/test/resources/audio/ae14/` (120 BPM; `LICENSE.txt`) |
| OSC | `src/test/resources/projects/ae14-*.osc` |
| Stages | `BuildLayerManager` / `StageObjectSystem` |

Regenerate audio: `python tools/gen_ae14_synthetic_audio.py`.  
Regenerate OSC: writer test above.

---

## 4. Reference performances (BB-373)

| Ref | Project ID | Duration | Focus |
|-----|------------|----------|-------|
| A Gravity | `ae14-a-gravity` | 18s | Weighted Drop accents; Bounce/Damping; multi-block SyncSlab landing; Zero Anticipation |
| B Pulse | `ae14-b-pulse` | 18s | Soft / Punch / Elastic sequential + same-beat triple sync @ 16s |
| C Rhythm Dialogue | `ae14-c-rhythm-dialogue` | 24s | Low/high call-response; Tutti multi-object; camera + light VFX; close ~22–23s |

---

## 5. Level evidence

| Item | Level | Status |
|------|-------|--------|
| Unit / Hotfix / fixture structure | A | PASS (`Ae14AuthoringHotfixTest`, fixture asserts) |
| Golden Load→Validate→Compile→Playback/Seek→Save→Reload→fingerprint; binding-strict; Impact/audio/pose | B | PASS (`Ae14ArtisticReferenceTest.levelBCommittedOscProductionChain`) |
| Play / pause / seek (Minecraft UI) | C | NOT_EXECUTED |
| Impact Marker / beat snap / Undo-Redo / clipboard (UI) | C | NOT_EXECUTED |
| Save / reload in game | C | NOT_EXECUTED |
| 30 / 60 FPS MP4 export | D | NOT_EXECUTED |
| A/V sync / pose parity | D | NOT_EXECUTED |

**Level B definition (R1):** production chain above — not OSC string checks alone.  
**Level C/D:** owner Minecraft run — see [AE_1_4_OWNER_ACCEPTANCE.md](AE_1_4_OWNER_ACCEPTANCE.md).

---

## 6. Artistic Evaluation

| Reference | Rhythm | Weight | Style ID | Fluidity | Ensemble | Authoring | Status |
|-----------|--------|--------|----------|----------|----------|-----------|--------|
| A Gravity | — | — | — | — | — | — | NOT_EVALUATED |
| B Pulse | — | — | — | — | — | — | NOT_EVALUATED |
| C Rhythm Dialogue | — | — | — | — | — | — | NOT_EVALUATED |

Scores (1–5) only after real viewing — do not invent.

---

## 7. CI

- SpotBugs (`spotbugsCheck`): PASS (0 new findings).
- Delivery SHA: `76822008`
- Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49342496563 — **6/6 PASS**  
  (ubuntu native-smoke initially flaked on Maven Central HTTP 429; rerun green)

---

## 8. Stop

AE.1.4 R1 Artistic Reference Delivery complete. Hand off Level C/D to owner. **Do not start AE.2.**
