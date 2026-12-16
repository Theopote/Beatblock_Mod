# AE.3.3 Spatial Authoring — Delivery Report

**Baseline:** `9e749409` (AE.3.2 CI green)  
**Scope:** BB-413～418 production path + Spatial Authoring UI (preview / timeline / presets / light AutoMap)  
**Stop:** before AE.3.4 (no curve polish, GPU engine, large UI rewrite, Morph)

## Summary

Spatial authoring now flows through the formal compile → seek/export → runtime path. Document events keep user-authored `durationSeconds` / `propagationSpanSeconds` / `impactAlign`; derived Effective Start/End keys are written only on compiled copies.

## Phase 0 — Production gaps

| ID | Status | Notes |
|----|--------|-------|
| BB-413 | Done | `StageEventCompiler` → `IntraObjectSpatialBake.bakeCompiled` computes Propagator from frozen target + `SpatialParams`, then bakes Effective interval without requiring pre-written `effectiveDurationSeconds`. |
| BB-414 | Done | Compiled `timeSeconds` = Effective Start; `durationSeconds` = End−Start; `musicImpactTimeSeconds` preserved. `t<0`: clamp start to 0 and **shorten span** so aligned Impact stays on music time; anticipation-only overrun truncates pre-roll without moving Musical Impact. |
| BB-415 | Done | Cross-object Motif expand writes local motion only (`maxDelta=0`); diagnostic `motifPropagationMaxDeltaSeconds`; no `propagationSpanSeconds` leak. |
| BB-416 | Done | `fromGrammarTrigger` / `fromSpatialMotif` stamp `MUSICAL_IMPACT` + anticipation when semantic ON and animation is Pulse/RhythmDrop; Legacy/OFF unchanged. |
| BB-417 | Done | RANDOM/SPIRAL honor `treatAsTotalSpan` (span + rank-equalized steps). |
| BB-418 | Done | `SpatialOffsetTable` caches `alignDelta`; `startSeconds(SpatialOffset,…)` is O(1); engine loop uses offset row. |

## Phase A–E — Authoring surface

- **A:** `SpatialDispatchSection` three blocks (range / timing / music align) + wired FormInput (`spatialReverse`, `propagationSpanSeconds`, `impactAlign`).
- **B:** `SpatialPreviewSection` scrub preview from the same Propagator table (sampled display for large layouts).
- **C:** Timeline bar / hit-test use `EffectiveTiming.displayInterval` (Effective Start→End; Impact diamond = Musical Impact).
- **D:** Eight `SpatialMotionPresets` via `SpatialPresetSection`.
- **E:** `SpatialAutoMapPolicy` + PlanBuilder stagger adjustment (Climax Tutti, Build expand, Release converge, ordinary beat local Pulse). Manual/Locked still win outside this path.

## Tests

- `Ae33SpatialAuthoringTest` — production compile bake, recompile span override, MID/LAST/t&lt;0, Motif local-only, Musical Impact stamp, RANDOM/SPIRAL span, O(1) start, AutoMap/presets.
- `Ae32GroupMotionTest.motifExpandWritesLocalTimingOnly` updated for BB-415.

## Verification

| Check | Status |
|-------|--------|
| `./gradlew check` (test + SpotBugs) | PASS (local) |
| Lang key parity | PASS |
| In-game MC visual | `NOT_EXECUTED` |
| MP4 export sample | `NOT_EXECUTED` |

## Out of scope (AE.3.4+)

Curve polish, GPU spatial engine, large property-panel rewrite, Morph.
