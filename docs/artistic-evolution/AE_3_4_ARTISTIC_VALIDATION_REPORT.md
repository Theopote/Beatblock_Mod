# AE.3.4 / AE.3.4.1 / AE.3.4.2 Artistic Validation Report

**Milestone:** Spatial Integration → Final Closure → Final Polish & Runtime Readiness  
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
| BB-428 Preview cache + XZ/XY/YZ | PASS | Superseded by BB-433/434/435 polish |
| BB-429 AutoMap accents + single large object | PASS | Superseded by BB-437 section-range accents |
| BB-430 Audio path / duration / BPM | PASS | Strengthened by BB-438 decode assertions |
| BB-431 Vertical facade + Y-axis pillars | PASS | `addVerticalFacade`; `MotifAxis.Y` / `spatialAxis` |

## AE.3.4.2 polish (BB-432～439)

| Item | Status | Notes |
|------|--------|-------|
| BB-432 Unified time contract | PASS | Local motion 0.01 / event interval motion+Δ / retention 0.05 Seek floor |
| BB-433 Preview cache invalidation | PASS | Full `geometryRevision` + system revision + `spatialAxis` in schedule key |
| BB-434 Schedule vs projection cache | PASS | Plane switch / scrub do not rebake; same-frame bounds refresh |
| BB-435 Elevation Y-up + sample hint | PASS | XY/YZ world-Y up; YZ uses Z horizontal; sampled N/M hint |
| BB-436 STEP mode intent | PASS | No silent `set(0)`; compiler `coerceForStep`; BURST↔STEP UI round-trip |
| BB-437 Section-range accents | PASS | `accentsInRange(section)`; `SpatialAutoMapPolicy` unchanged |
| BB-438 Portable WAV decode | PASS | Decode + duration + relocatable relative paths + BPM/beats |
| BB-439 JVM perf baselines | PASS (JVM) | 100/1k/10k compile·schedule·seek·clear logged in `Ae34ProductionChainTest` |
| Minecraft live FPS / memory | NOT_EXECUTED | Owner — distinct from JVM counts |
| MP4 export | NOT_EXECUTED | Owner |

## Artistic scores

Owner visual Level C/D scores are **not fabricated**. Prefer Minecraft play of `portable/ae34/**` before claiming artistic PASS.

## Out of scope

Morph, lighting engine rewrite, GPU path, AE.0 golden regeneration, new propagation modes, AE.4.
