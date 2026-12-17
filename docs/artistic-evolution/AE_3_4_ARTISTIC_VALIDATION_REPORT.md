# AE.3.4 / AE.3.4.1 Artistic Validation Report

**Milestone:** Spatial Integration and Artistic Validation + Spatial Final Closure  
**Baseline:** `7f55606` (AE.3.4) → AE.3.4.1 closure  
**Stop:** before AE.4 Lighting / Morph / GPU

## Delivered (AE.3.4)

| Item | Status | Notes |
|------|--------|-------|
| BB-419 Effective Start re-order | PASS | `StageEventCompiler` re-sorts after bake |
| BB-420 Shared spatial schedule | PASS | `CompiledSpatialSchedule` on `CompiledStageEvent` |
| BB-421 Timeline integrity | PASS | Group Trim off; Musical Impact diamond Musical-only |
| BB-422 2D spatial preview | PASS | `SpatialPreviewSection` from bake schedule |
| BB-423 Honest presets + MIRROR/ALTERNATE | PASS | Presets + UI combo |
| BB-424 AutoMap mode/reverse/duration | PASS | `SpatialAutoMapPolicy` → PlanBuilder |

## AE.3.4.1 closure (BB-425～431)

| Item | Status | Notes |
|------|--------|-------|
| BB-425 MID/LAST/FIRST max-span + zero-span schedule | PASS | `IntraObjectSpatialBake.allowedMaxDelta`; `hasPropagation` keeps zero span |
| BB-426 Timeline Effective Start visibility | PASS | `EventRenderer` no early-break; shared `displayInterval` contract |
| BB-427 ALTERNATE full A/B span; STEP mode filter | PASS | `SpatialPropagator` + STEP hides MIRROR/ALTERNATE |
| BB-428 Preview cache + XZ/XY/YZ | PASS | Fingerprint includes event/layout; plane toggle |
| BB-429 AutoMap accents + single large object | PASS | Real downbeat/accent; `participants.isEmpty()` gate |
| BB-430 Audio path / duration / BPM | PASS | Duration-matched WAV; relative paths; BPM 120 |
| BB-431 Vertical facade + Y-axis pillars | PASS | `addVerticalFacade`; `MotifAxis.Y` / `spatialAxis` |
| Production chain (100/1k/10k exact counts) | PASS | `Ae34ProductionChainTest` |
| Portable load hard-fail | PASS | No `assumeTrue`; no `synthetic://` |
| Minecraft live play | NOT_EXECUTED | Owner |
| MP4 export / FPS artistic check | NOT_EXECUTED | Owner |

## Artistic scores

Owner visual Level C/D scores are **not fabricated**. Prefer Minecraft play of `portable/ae34/**` before claiming artistic PASS.

## Out of scope

Morph, lighting engine rewrite, GPU path, AE.0 golden regeneration, new propagation modes, AE.4.
