# AE.1.1 — Impact Anchor Core Report

**Phase:** AE.1.1 Impact Anchor Core  
**Baseline SHA:** `4f9f01ea51ba8eb6df6cdbbab9d2db602eeb23fb`  
**Contract:** [AE_1_IMPACT_ANCHOR_PROPOSAL.md](AE_1_IMPACT_ANCHOR_PROPOSAL.md), [TIME_SEMANTICS.md](../TIME_SEMANTICS.md)

---

## 1. Production call chain

```text
TimelineEvent.parameters (impactAnchorMode / impactOffsetSeconds)
  → OscProjectStore / TimelineAnimationPersistence (blind map round-trip)
  → BlockAnimationEngine.schedule → EngineAnimationInstance(extraParams)
  → BlockInfluenceOrchestrator.contributeAnimation
       ├─ getProgress (linear document u) 
       ├─ ImpactPhaseMapper.remapAuthoredPhase → BlockInfluenceEvaluator (continuous)
       └─ ImpactVfxTracker document-time edge / Legacy threshold (discrete)
```

`StageStateResolver` / `VideoExportFrameSampler` remain the logical stage authority for BUILD/PLACE/CLEAR/global VFX. Drop/Pulse continuous motion proof uses the shared influence evaluation path (same mapper as runtime tick). Influence VFX is not part of `ExportVfxState` globals.

---

## 2. Canonical fields and compatibility

| Stored field | Role |
|--------------|------|
| `timeSeconds` | Event start (existing) |
| `durationSeconds` | Full lifetime `[start, end)` (existing) |
| `impactAnchorMode` | `LEGACY_START` \| `MUSICAL_IMPACT` |
| `impactOffsetSeconds` | Start → musical impact offset |

Derived only: `impactTime = start + offset`, `release = duration - offset`.

- Missing mode ⇒ `LEGACY_START` (identical AE.0 behavior).
- No auto-migration of old projects to `MUSICAL_IMPACT`.
- True Zero Release (`offset >= duration`) rejected for Pulse / RhythmDrop in AE.1 v1.
- Unsupported presets ignore musical remap even if keys are present.

Keys registered in `StageEventPayloadCodec.KNOWN_KEYS` and carried on Animate extensions for runtime.

---

## 3. Time remapping rules

Under `MUSICAL_IMPACT` for supported presets:

- Document-linear `u = (t - start) / duration`
- `uImpact = offset / duration`
- Authored impact phase: Pulse `0.5` (`SINE_BUMP` peak), RhythmDrop `1.0` (contact)
- Piecewise map so `u == uImpact` samples the curve at authored impact phase
- Zero Anticipation (`offset = 0`): start pose = contact/peak; release maps forward
- `LEGACY_START`: identity (`authoredT = u`)

Continuous remap feeds **only** the evaluator. Discrete Impact uses absolute document-time crossing (or Legacy ~0.92 threshold).

---

## 4. Drop / Pulse minimal wiring

| Path | Preset | Continuous | Discrete |
|------|--------|------------|----------|
| Pulse | `Pulse` | Peak aligned to `t_impact` | No VFX channel (pose proof) |
| Drop | `RhythmDrop` | Contact at `t_impact` | VFX fires on doc-time crossing |

Helpers: `ImpactAnchorConfig.withMusicalImpact` / `withLegacyStart` (minimal config; full UI deferred to AE.1.3).

---

## 5. Discrete crossing and Seek

- Musical: fire once when `previousDocTime < impactTime <= currentDocTime`
- Legacy: normalized progress edge at `impactThreshold` (default 0.92)
- Discontinuous playhead (seek / rewind / mid-timeline cold start): `syncSeek` arms fired state without spawning
- First play from project `t≈0`: allows Zero Anticipation fire on the opening sample
- Loop / re-schedule clears instance key → re-arms

---

## 6. Preview / Export consistency

- Continuous Drop/Pulse samples at the same document time are deterministic across independent orchestrator ticks (same mapper).
- Discrete crossing verified at 30 / 60 / 120 FPS (one fire each).
- No second export evaluator introduced.

---

## 7. Test checklist (A–N)

Covered in `ImpactAnchorCoreTest` (+ existing `ImpactVfxTrackerTest` / orchestrator tests):

| Case | Coverage |
|------|----------|
| A Legacy missing fields | yes |
| B Musical save/load + codec | yes |
| C Interior remap | yes |
| D Zero Anticipation pose | yes |
| E True Zero Release rejected | yes |
| F Drop contact at impact | yes (RhythmDrop phase) |
| G Pulse peak at impact | yes |
| H 30/60/120 FPS once | yes |
| I First play t=0 | yes |
| J Seek no historical spawn | yes |
| K Loop re-arm | yes |
| L Same-time continuous parity | yes |
| M Manual / USER_EDITED preserve | yes |
| N Golden Legacy no musical auto-convert | existing Golden fixtures unchanged; unsupported/missing = Legacy |

---

## 8. CI result

Delivery commit: `20549737cf813457ab7f5a877a415b79d066ae51`  
Actions: [run 49106839544](https://github.com/Theopote/Beatblock_Mod/actions/runs/49106839544) — **success** (required jobs green; Java 25 experimental / Maven resolve flake retried).

---

## 9. Known limits

- Full Impact property panel / timeline markers / beat-snap-to-impact → AE.1.3
- Motion quality (weight, anticipation polish) → AE.1.2
- Influence VFX not mirrored into `ExportVfxState` globals
- Minecraft in-game artistic review: **NOT_EXECUTED**
- MP4 export artistic review: **NOT_EXECUTED**
- Human artistic scoring: **NOT_EXECUTED**

---

## 10. AE.1.2 Readiness Gate

AE.1.1 mechanism proven for Pulse + RhythmDrop with Legacy compatibility.

**Stop.** Do not auto-enter AE.1.2 (Drop & Pulse Motion Quality) until owner acceptance of this report.
