# AE.1.2 — Drop & Pulse Motion Quality Report

**Phase:** AE.1.2 Drop & Pulse Motion Quality (A → B → C)  
**Baseline SHA:** `a69f9a80a7e90fe45e55eeee9fd96f73f0525921`  
**Contract:** [AE_1_IMPACT_ANCHOR_PROPOSAL.md](AE_1_IMPACT_ANCHOR_PROPOSAL.md), AE.1.1 Impact SoT unchanged

---

## 1. Phase A — BB-343 export cross-frame Impact

```text
ExportPlaybackBridge.lastExportSampleTimeSeconds
  → StagePlaybackCoordinator (export isolated)
  → PlaybackEngine.seek(EXPORT_RECONSTRUCT, previousSample)
  → schedule TRANSIENT intersecting (previous, current]
  → beginExportFrame(previous) → Influence EXPORT_FRAME crossing
```

| Mode | TRANSIENT rule |
|------|----------------|
| `RECONSTRUCT_STATE` | Non-TRANSIENT + still active at target (pose) |
| `EXPORT_RECONSTRUCT` | Above + lifetime intersects `(previousSample, current]` |

Evidence: `PlaybackEngineTest.exportReconstructKeepsShortTransient…`, `ImpactExportReconstructAe12Test`, `ExportPlaybackBridgeBb343Test`.

---

## 2. Phase B — Weighted Drop

`WeightedDropMotion` for `RhythmDrop` + `MUSICAL_IMPACT` only:

- Fall: height ∝ `(1 − p²)` until `uImpact` (contact Y = baseline)
- Release: damped bounce, **no penetration**, settle by End
- Params: `dropBounceAmount` / `dropDamping` / `dropContactCompression`
- Energy scales amplitude only; Impact time unchanged
- `LEGACY_START` keeps `GRAVITY_REMAINING` trajectory

---

## 3. Phase C — Musical Pulse styles

`PulseMotionStyle` (`SOFT` / `PUNCH` / `ELASTIC`, default `PUNCH`) via `pulseMotionStyle`:

- Peak locked at Musical Impact (`uImpact`)
- Energy scales amplitude only
- Endpoints ≈ baseline scale `1`
- Legacy Pulse remains mid-window `SINE_BUMP`

---

## 4. Tests

| Suite | Role |
|-------|------|
| `WeightedDropMotionTest` / `PulseMotionStyleTest` | Curve contracts |
| `ImpactMotionQualityAe12Test` | Forced matrix (contact, settle, styles, Energy, 30/60/120, Seek/Preview/Export pose, Legacy) |
| `ImpactExportReconstructAe12Test` / `ExportPlaybackBridgeBb343Test` / `PlaybackEngineTest` | BB-343 |
| R1 / R2 / R3 Impact suites | Regression green |

MC particle / MP4 artistic: **NOT_EXECUTED**.

---

## 5. Known limits

- Full Impact UI / beat-snap → AE.1.3  
- No second runtime / Impact Anchor model rewrite  
- Soft/Punch/Elastic are internal params (no full authoring UI)

---

## 5b. CI result

Delivery: `6f921b326b7b907efd3f6e2436244a152a8368cf`  
Actions: https://github.com/Theopote/Beatblock_Mod/actions/runs/49131078406 — required jobs green.

---

## 6. AE.1.3 Readiness Gate

AE.1.2 closes BB-343 + Weighted Drop + Musical Pulse styles. **Stop.** Wait for AE.1.2 acceptance — do not enter AE.1.3.
