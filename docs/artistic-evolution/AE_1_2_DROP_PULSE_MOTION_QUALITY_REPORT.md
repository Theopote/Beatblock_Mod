# AE.1.2 — Drop & Pulse Motion Quality Report

**Phase:** AE.1.2 + **R1 Motion Quality Refinement** (BB-343 … BB-348)  
**R1 Baseline SHA:** `d9bb3620fa9cb9206e9b94ad2785672b288e6b5c`  
**Contract:** [AE_1_IMPACT_ANCHOR_PROPOSAL.md](AE_1_IMPACT_ANCHOR_PROPOSAL.md), AE.1.1 Impact SoT unchanged

---

## 1. Phase A / BB-343 — export cross-frame Impact

```text
VideoExportFrameSampler
  → prepareExportFrameFromState
  → ExportPlaybackBridge (previous sample)
  → StagePlaybackCoordinator EXPORT_RECONSTRUCT
  → PlaybackEngine + BlockAnimationEngine EXPORT_FRAME
  → InfluenceFrame VFX once
```

| Mode | TRANSIENT rule |
|------|----------------|
| `RECONSTRUCT_STATE` | Non-TRANSIENT + still active at target |
| `EXPORT_RECONSTRUCT` | Above + lifetime intersects `(previousSample, current]` |

R1 evidence: `BeatBlockClientDriverExportBb343Test` (sampler → prepareExportFrameFromState → Influence; Seek does not reissue).

---

## 2. Weighted Drop (BB-344 / BB-345)

`WeightedDropMotion` for `RhythmDrop` + `MUSICAL_IMPACT` only:

| Contract | Behavior |
|----------|----------|
| Contact at Impact | `height=0`, `scale=1` (Zero Anticipation unified) |
| Compression | Forms after contact via `4τ(1−τ)³`, continuous, recovers by End |
| `dropBounceAmount` | Peak bounce / Energy-scaled fall height (normalized envelope) |
| Energy floor | `ENERGY_FLOOR = 0.15` on fall, bounce, and compression amplitude |
| Bottom anchor | Pose Y includes `-0.5(1−scale)` so center-scale render keeps contact |
| Legacy | Unchanged `GRAVITY_REMAINING` |

---

## 3. Musical Pulse (BB-346)

| Style | Behavior |
|-------|----------|
| SOFT | Smoothstep attack/release |
| PUNCH | Power attack / slower release |
| ELASTIC | Punch-like attack; release has **local secondary peak** below Impact; End → scale `1` |

---

## 4. BB-347 / BB-348

- Phase ratios in **double**; True Zero Anticipation = offset `0` only; NaN/Inf/negative art params → defaults; finite pose outputs.
- Shared Drop/Pulse curve evaluated **once per instance** before the block loop.

---

## 5. Tests

| Suite | Role |
|-------|------|
| `BeatBlockClientDriverExportBb343Test` | BB-343 real export E2E |
| `WeightedDropMotionTest` / `PulseMotionStyleTest` | Contact, bounce fraction, Energy, Elastic local max, NaN |
| `ImpactMotionQualityAe12Test` | Orchestrator matrix + bottom-anchor render bottom |
| AE.1.1 R1 / R2 / R3 | Regression green |

MC particle / MP4 artistic: **NOT_EXECUTED**.

---

## 6. CI result

R1 delivery: `ec888f90681cc842ab87fa95ab17499424a8f638`  
Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49134474442 — required jobs green.

---

## 7. Known limits

- Full Impact UI / beat-snap → AE.1.3  
- Default bounce/compression amplitude still subject to stage viewing (NOT_EXECUTED)  
- Soft/Punch/Elastic remain internal params

---

## 8. AE.1.3 Readiness Gate

AE.1.2 R1 closes BB-343–348 motion refinement. **Stop.** Wait for AE.1.2 final acceptance — do not enter AE.1.3.
