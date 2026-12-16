# AE.3.1 — Spatial Field Foundation Report

**Baseline (AE.2.4):** `ec18cbdf`  
**Scope:** Unified spatial propagation contract for intra-object (GroupSpec) and inter-object (SpatialMotif) paths. No new animation/playback engine. No AE.3.2+.

---

## Contracts

| Concept | Type | Notes |
|---------|------|-------|
| Propagation mode | `BY_ORDER` / `BY_DISTANCE` | Cascade vs true spatial wave |
| Kind | `SIMULTANEOUS` / `LINEAR` / `RADIAL` / `MIRROR` / `ALTERNATE` | Motifs map onto these |
| Equal-key sync | quantized projection / radius | Same column/radius → same Δt |
| Distance | `HORIZONTAL` (XZ) vs `WORLD3D` | BB-403: no `Vec3d.ZERO` stage RADIAL mix-up for Motif BY_DISTANCE |
| Impact align | `FIRST` (default) / `MID` / `LAST` | Stored via `EffectiveTiming` / `SpatialParams` |
| Effective interval | `T_eff = T_motion + max(Δt)` | Params: `motionDurationSeconds`, `propagationMaxDeltaSeconds`, `effectiveDurationSeconds` |

Package: `com.beatblock.automap.spatial` (`SpatialPropagator`, `PropagationRequest`, `SpatialOffsetTable`, …).

```mermaid
flowchart LR
  music["t_music"]
  field["SpatialField Δt_i"]
  impact["t_impact_i"]
  start["t_start_i = impact - A_i"]
  music --> field
  field --> impact
  impact --> start
```

---

## Layer A vs Layer B

| Layer | Path | Expand |
|-------|------|--------|
| A Intra-object | `GroupSpec` / `SpatialDispatchMode` → `BlockAnimationEngine` | Runtime N `EngineAnimationInstance` via `SpatialPropagator` |
| B Inter-object | `SpatialMotif` / Phrase Grammar → `SpatialMotifCompiler` | Compile N timeline events via same propagator |

Shared math; different expand/runtime shape.

---

## BB fixes

| ID | Fix |
|----|-----|
| BB-399 | `BY_DISTANCE` normalizes projection into total span (non-uniform spacing) |
| BB-400 | Equal-key sync on BY_ORDER / BY_DISTANCE (10×10 column = 0.45s @ 0.05 step) |
| BB-401 | Effective duration keys on Motif expand + group schedule; motion vs span distinguished |
| BB-402 | `SpatialPatternSpec.reversed()` for RTL; `phaseMode` on `ChoreographyPhraseInstance` through expander |
| BB-403 | Local participant centroid default; HORIZONTAL vs WORLD3D metrics |
| BB-404 | Production `SpatialMotifLayoutResolver.resolve` omits missing IDs; synthetic only via `resolveAllowingSynthetic` |
| BB-405 | Precompute stats once per expand; measured 100 / 1k / 10k line schedules in `Ae31SpatialFieldFoundationTest` |

---

## Fixtures

`Ae31SpatialFixtures`: **Line**, **Grid**, **Ring**, **Irregular** (tech only; artistic refs → AE.3.4).

---

## UI

No new Spatial Motion panel. `SpatialParams` gained `reverse`, `propagationSpanSeconds`, `impactAlign` and persists via payload codec. Full authoring UI → AE.3.3.

---

## Tests / CI

- `SpatialPropagatorTest`, `Ae31SpatialFieldFoundationTest`
- Existing `SpatialMotifCompilerTest`, `SpatialMotifLayoutResolverTest` updated for production missing-target policy
- SpotBugs: null-safe Impact/PulseStyle write in `ChoreographyPhrasesJsonCodec`; drop redundant null-check in `BlockAnimationEngine.resolveSpatialReverse`
- Compile path uses `resolveAllowingSynthetic` so unbound target IDs still stagger; production `resolve` stays strict (BB-404)

---

## Minecraft / MP4

| Item | Status |
|------|--------|
| In-game spatial validation | **NOT_EXECUTED** |
| MP4 | **NOT_EXECUTED** |

---

## Out of scope (confirmed)

Second timeline/clock, new animation engine, large Smart AutoMap rewrite, AE.3.2 Group Motion polish, AE.3.4 artistic packs, lighting/Morph, claiming physical artistic pass.

**Next:** AE.3.2 Group Motion.
