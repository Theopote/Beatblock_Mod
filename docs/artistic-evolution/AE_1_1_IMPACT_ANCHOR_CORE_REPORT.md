# AE.1.1 — Impact Anchor Core Report

**Phase:** AE.1.1 Impact Anchor Core + R1 Playback Contract + **R2 Production Integration Closure**  
**R2 Baseline SHA:** `0abd81d173506852f12455197378d93283b77a8a`  
**Contract:** [AE_1_IMPACT_ANCHOR_PROPOSAL.md](AE_1_IMPACT_ANCHOR_PROPOSAL.md), [TIME_SEMANTICS.md](../TIME_SEMANTICS.md)

---

## 1. Production call chain (R2)

```text
PlaybackSession.seek / seekForLoop
  → WorldReconstructReason (SEEK | LOOP) + pendingWorldReconstruct
StagePlaybackCoordinator.syncFormal / finishFormalReconstruct
  → Host.onWorldReconstructStarting(reason, target)
BeatBlockClientDriver
  → resetPlayRound(roundStart) [+ markLoopRestart for LOOP]
  → latch InfluenceSamplingIntent (SEEK_POSE | LOOP_RESTART | none→INITIAL)
  → tick(..., samplingIntentFor(mode))  // latch first; mode ≠ intent
BlockInfluenceOrchestrator
  → INITIAL/LOOP previous = roundStart − ε
  → CONTINUOUS/EXPORT previous = real previous sample
  → SEEK_POSE → syncSeek only

Export: VideoExportCoordinator.start
  → ExportPlaybackBridge.begin + seedExportRangeStart(startTimeSeconds)
  → prepareFrame → beginExportFrame(start − ε) then ordered prev
```

`PlaybackExecutionMode` remains write/budget policy only. Sampling intent is a separate axis.

---

## 2. BB-337 … BB-340 matrix

| ID | Closure |
|----|---------|
| BB-337 | Formal Seek → one-shot `SEEK_POSE` after reconstruct; Driver consumes latch (held across RESTORING) |
| BB-338 | Loop → `LOOP_RESTART` + `markLoopRestart`; round-open previous = `roundStart − ε` (not −∞); Pause/Resume no new round; Hot reload = SEEK |
| BB-339 | Export first frame previous = `VideoExportSettings.startTimeSeconds − ε` via `seedExportRangeStart` |
| BB-340 | R1 tautologies removed; `ImpactPlaybackIntegrationR2Test` production Seek/Loop/Export paths; report; CI |

---

## 3. Seek / Loop / Export first-frame contract

| Intent | Previous boundary |
|--------|-------------------|
| `INITIAL_PLAY` / `LOOP_RESTART` | `roundStartSeconds − ε` (impact **at** start fires once; earlier do not) |
| `CONTINUOUS_PLAY` / `EXPORT_FRAME` | real previous sample time |
| `SEEK_POSE` | syncSeek only (no historical spawn) |

Export range `[30, 40)`: 29.5 never; 30.0 on first frame once; later frames normal edge; session end wipe → next export clean.

---

## 4. Canonical fields and remapping

Unchanged from AE.1.1 core / R1: `impactAnchorMode`, `impactOffsetSeconds`; Pulse peak / RhythmDrop contact under `MUSICAL_IMPACT`; Legacy identity remap; illegal offset evaluation collapses to `0` (write still throws).

---

## 5. Tests

| Suite | Role |
|-------|------|
| `ImpactAnchorCoreTest` | Core A–N |
| `ImpactPlaybackContractR1Test` | BB-332–336 (tautologies fixed) |
| `ImpactPlaybackIntegrationR2Test` | BB-337–340 Seek/Loop/Export/compile/undo |
| `PlaybackSessionTest` | SEEK vs LOOP reconstruct reasons |

Legacy VFX golden: intentional end-boundary change (crossing before `removeEnded`) may shift Legacy timing — not claimed byte-identical.

MC particle / MP4 artistic: **NOT_EXECUTED**.

---

## 6. CI result

R2 delivery: `e39677bc33720bfe6cb95ada681453acdfb8c45f`  
Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49121353438 — required jobs green (Build Java 21, NullAway, native smoke).

---

## 7. Known limits

- Full Impact UI / beat-snap → AE.1.3
- Weighted Drop release motion → AE.1.2
- MC particle / MP4 artistic: **NOT_EXECUTED**
- Human artistic scoring: **NOT_EXECUTED**

---

## 8. AE.1.2 Readiness Gate

R2 closes production Seek/Loop/Export integration (BB-337–340). **Stop.** Wait for AE.1.1 final acceptance — do not enter AE.1.2.
