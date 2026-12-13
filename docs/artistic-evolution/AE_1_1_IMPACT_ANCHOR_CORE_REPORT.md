# AE.1.1 — Impact Anchor Core Report

**Phase:** AE.1.1 Impact Anchor Core + R1 + R2 + **R3 Sampling Order Final Closure**  
**R3 Baseline SHA:** `ebfb9402241434f76428a308e0bf987f3ccdb22e`  
**Contract:** [AE_1_IMPACT_ANCHOR_PROPOSAL.md](AE_1_IMPACT_ANCHOR_PROPOSAL.md), [TIME_SEMANTICS.md](../TIME_SEMANTICS.md)

---

## 1. Production call chain (R3)

```text
PlaybackSession.seek / seekForLoop → WorldReconstructReason
StagePlaybackCoordinator.syncFormal → onWorldReconstructStarting(reason, target)
  → resetPlayRound / markLoopRestart + latch SEEK_POSE | LOOP_RESTART
BeatBlockClientDriver.tickBlockAnimationEngine (BB-341)
  1. syncStageEvents          // reconstruct + latch first
  2. restore / write gate     // peek latch while RESTORING; do not drop
  3. consumeSamplingIntent    // only on ready-path tick
  4. engine.tick(..., intent)
BlockInfluenceOrchestrator
  → INITIAL/LOOP previous = roundStart − ε
  → Legacy threshold previous derived from previousDocTime (BB-342)
PlaybackEngine.RECONSTRUCT_STATE
  → also schedules TRANSIENT ANIMATE still active at target (pose for SEEK_POSE)
```

---

## 2. BB-341 / BB-342 closure

| ID | Fix |
|----|-----|
| BB-341 | `tickBlockAnimationEngine`: sync → gate → consume intent → tick. `SEEK_POSE` clears `playRoundNeedsInitialSample` so next advance is `CONTINUOUS_PLAY`. Latch peeked (not consumed) while restore gates realtime. |
| BB-341b | `PlaybackEngine` reconstruct replays active-at-target TRANSIENT ANIMATE so Seek/Loop pose has instances after `resetPlayRound`. |
| BB-342 | Legacy Impact crossing uses `instance.getProgress(previousDocTime)` when previous sample time is finite — no false fire after export/play-round reset with `previousProgress=0`. |

Musical Canonical model / PhaseMapper / art curves unchanged.

---

## 3. Seek / Loop / Export contract (unchanged semantics)

| Intent | Behavior |
|--------|----------|
| `SEEK_POSE` | Pose only; syncSeek arms fired; no spawn |
| `LOOP_RESTART` / `INITIAL_PLAY` | Cross from `roundStart − ε` |
| `EXPORT_FRAME` | Seeded `startTimeSeconds − ε`; Legacy respects previousDocTime |

---

## 4. Tests

| Suite | Role |
|-------|------|
| `BeatBlockClientDriverImpactR3Test` | A–H Driver-path Seek/Loop/Legacy/export (no hand-fed SEEK_POSE as sole proof) |
| `ImpactPlaybackContractR1Test` / `ImpactPlaybackIntegrationR2Test` | Musical + integration regression |
| Clipboard / DocumentSnapshot undo | Impact fields preserved |

MC particle / MP4 artistic: **NOT_EXECUTED**.

---

## 5. CI result

R3 delivery: `ea13193596c93d3addeb42e34b2b775a4f290ac4`  
Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49124397402 — required jobs green.

---

## 6. Known limits

- Full Impact UI / beat-snap → AE.1.3  
- Weighted Drop release motion → AE.1.2  
- MC / MP4 artistic: **NOT_EXECUTED**

---

## 7. AE.1.2 Readiness Gate

R3 closes sampling-order and Legacy boundary blockers (BB-341 / BB-342). **Stop.** Wait for AE.1.1 final acceptance — do not enter AE.1.2.
