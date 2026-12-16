# AE.3.2 — Group Motion Report

**Baseline (AE.3.1 CI):** `cb53092a`  
**Scope:** Effective timing through Seek/Export, Span/ImpactAlign, Propagator integrity, strict production layout, six group modes via Propagator composition, Musical Group Impact for PHRASE/HERO, minimal Spatial Intensity, production-chain tests, minimal SpatialParams authoring. No AE.3.3+ UI/engines.

---

## Contracts

| Concept | Meaning | Notes |
|---------|---------|-------|
| Local motion | Per-participant action length | `motionDurationSeconds` |
| Propagation span | `max(Δt)` | `propagationMaxDeltaSeconds` / explicit `propagationSpanSeconds` |
| Effective interval | `T_motion + max(Δt)` | Event `durationSeconds` + `effectiveDurationSeconds` |
| Impact align | FIRST / MID / LAST | `SpatialOffsetTable.startSeconds` |
| Intensity | Uniform / Linear / Radial / Alternate | Energy only; does not move Impact |

```mermaid
flowchart LR
  music["t_music"]
  prop["Propagator Δt"]
  align["ImpactAlign"]
  start["t_start_i"]
  motion["t_end = start + T_motion"]
  seek["Seek/Export window = T_eff"]
  music --> prop --> align --> start --> motion
  prop --> seek
```

---

## BB fixes

| ID | Fix |
|----|-----|
| BB-406 | Bake effective duration into timeline event; `PlaybackEngine` / `StageEventCompiler` / Seek use `EffectiveTiming.endTimeSeconds` |
| BB-407 | Explicit span + ImpactAlign FIRST/MID/LAST via `SpatialOffsetTable.startSeconds` on group schedule |
| BB-408 | RANDOM/SPIRAL restore deterministic `sortBlocksForSpatialMode` before Propagator |
| BB-409 | CONVERGE/GATHER reverse XOR; equal-radius reverse stays 0; ByOrder span by rank buckets; MIRROR/ALTERNATE grouping |
| BB-410 | Production `resolveDetailed` only; missing/atomic → UNBOUND; fixtures register real StageObjects |
| BB-411 | Musical Impact for PHRASE/HERO when animation type supports + semantic toggle |
| BB-412 | Full Minecraft perf deferred to AE.3.4; this stage records schedule/instance counts only |

---

## Phase A — Six modes (no new engines)

| Mode | Mapping |
|------|---------|
| Tutti | `SIMULTANEOUS` / ALL |
| Linear Wave | LINEAR BY_ORDER or BY_DISTANCE |
| Radial Ripple | RADIAL BY_DISTANCE |
| Converge | RADIAL + reverse XOR |
| Mirror | MIRROR |
| Alternate | ALTERNATE (spatial groups) |

Spiral / Random / Cascade retained via existing Dispatch / Motif maps.

---

## Phase C — Spatial Intensity

`SpatialIntensity` scales amplitude/energy only (`UNIFORM`, `LINEAR_FALLOFF`, `RADIAL_FALLOFF`, `ALTERNATE`). Musical Impact times unchanged.

---

## Authoring

- `SpatialParams`: `reverse`, `propagationSpanSeconds`, `impactAlign` round-trip via payload codec
- `AnimationEventFormInput` + `AnimationEventPropertiesEditor.spatialFromInput` wire the three fields
- Full Spatial Motion panel → AE.3.3

---

## Tests / CI

- `Ae32GroupMotionTest` — effective bake, ImpactAlign, six modes, XOR converge, equal-radius, grid/irregular, intra-object instances, intensity, UNBOUND reject, motif params, authoring round-trip
- Updated fixtures: `ChoreographyLayerCompilerTest`, `PhraseGrammarCompilerIntegrationTest`, `SpatialMotifCompilerIntegrationTest`, `ChoreographyPlanBuilderGrammarTest`, `TimelineSectionEditPresenterTest`, `GenerationEntryPointUnificationTest`
- SpotBugs / unit suite expected green after push

---

## Minecraft / MP4

| Item | Status |
|------|--------|
| In-game group motion validation | **NOT_EXECUTED** |
| MP4 | **NOT_EXECUTED** |
| BB-412 full MC performance | **Deferred to AE.3.4** |

---

## Out of scope (confirmed)

Second timeline, new animation/playback engines, large Smart AutoMap rewrite, full Spatial UI (AE.3.3), lighting/Morph, artistic polish packs (AE.3.4).

**Stop:** before AE.3.3.
