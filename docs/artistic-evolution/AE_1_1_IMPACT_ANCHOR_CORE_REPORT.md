# AE.1.1 — Impact Anchor Core Report

**Phase:** AE.1.1 Impact Anchor Core + **R1 Impact Playback Contract Closure**  
**R1 Baseline SHA:** `69a7c9baa3ed5b090f8ca299544874c4775df019`  
**Contract:** [AE_1_IMPACT_ANCHOR_PROPOSAL.md](AE_1_IMPACT_ANCHOR_PROPOSAL.md), [TIME_SEMANTICS.md](../TIME_SEMANTICS.md)

---

## 1. Production call chain

```text
BeatBlockClientDriver (PlaybackExecutionMode → InfluenceSamplingIntent)
  → BlockAnimationEngine.tick(..., intent)
  → BlockInfluenceOrchestrator.tick(..., intent)
       ├─ discrete Impact crossing for instances intersecting (prev, curr]
       ├─ continuous pose only while half-open active
       └─ removeEnded after crossing (BB-333)

Export: ExportPlaybackBridge.prepareFrameCommon
  → resetTimelineAnimationSchedulingForExportFrame(prevSample)
  → schedule + tick(EXPORT_FRAME)
```

`StageStateResolver` / `VideoExportFrameSampler` remain logical stage authority for BUILD/PLACE/CLEAR/global VFX. Drop/Pulse motion + Impact VFX use the shared influence path.

---

## 2. Canonical fields and compatibility

| Stored field | Role |
|--------------|------|
| `timeSeconds` | Event start (existing) |
| `durationSeconds` | Full lifetime `[start, end)` (existing) |
| `impactAnchorMode` | `LEGACY_START` \| `MUSICAL_IMPACT` |
| `impactOffsetSeconds` | Start → musical impact offset |

Derived only: `impactTime = start + offset`, `release = duration - offset`.

- Missing mode ⇒ `LEGACY_START`.
- Write validation rejects True Zero Release; runtime no longer `nextDown`-fakes illegal offsets (BB-336).
- Unsupported presets ignore musical remap.

---

## 3. Time remapping rules

Unchanged from AE.1.1 core: Pulse authored peak `0.5`, RhythmDrop contact `1.0`, piecewise map under `MUSICAL_IMPACT`. Continuous remap feeds evaluator only.

---

## 4. Drop / Pulse minimal wiring

| Path | Preset | Continuous | Discrete |
|------|--------|------------|----------|
| Pulse | `Pulse` | Peak at `t_impact` | No VFX channel |
| Drop | `RhythmDrop` | Contact at `t_impact` | Doc-time crossing |

---

## 5. R1 playback contract (BB-332 … BB-336)

### BB-332 — Explicit sampling intent

`InfluenceSamplingIntent`: `CONTINUOUS_PLAY`, `SEEK_POSE`, `INITIAL_PLAY`, `LOOP_RESTART`, `EXPORT_FRAME`.

Mapped from `PlaybackExecutionMode` in the driver (realtime → continuous, editor → seek pose, export → export frame). **Δt > 0.1s is not Seek authority.** Empty ticks still advance `lastTickTimelineSeconds`. Playhead rewind under continuous/export is treated as pose sync only.

### BB-333 — Crossing before end cleanup

Orchestrator snapshots instances, runs Impact contribute for lifetimes intersecting `(prev, curr]` (including past `end`), evaluates pose only while active, then `removeEnded`. Late Impact at 0.99 with sample to 1.01 still fires once.

### BB-334 — Lifecycle + identity

| API | Role |
|-----|------|
| `resetPlayRound()` | Stop / seek settle / loop / project — wipe fired + lastTick |
| `beginExportFrame(prev)` | Per-frame schedule rebuild — keep fired; set previous export sample |
| `EngineAnimationInstance.eventId` | Included in `InfluenceInstanceKeys` |

Export must not call play-round wipe between ordered frames.

### BB-335 — Preview / Export path

`ImpactPlaybackContractR1Test` drives shared `BlockAnimationEngine` with `CONTINUOUS_PLAY` vs ordered `EXPORT_FRAME` rebuilds (clear + beginExportFrame + reschedule). Asserts same-doc-time Pulse scale and single Impact across export frames.

Minecraft particles / MP4: **NOT_EXECUTED**.

### BB-336 — Legacy / validation

Legacy identity remap unchanged. Illegal Musical offsets collapse to `0` at evaluation (no near-end fake release); write path still throws. Save/load + codec preserve fields.

---

## 6. Preview / Export consistency

- Same document-time continuous pose via shared influence evaluation.
- Ordered export Impact crossing once; no re-arm spam after frame rebuild.
- Influence VFX not part of `ExportVfxState` globals.

---

## 7. Test checklist

| Area | Coverage |
|------|----------|
| Blank gap → Zero Anticipation | R1 #1 |
| Stutter > 0.1s continuous | R1 #2 |
| Seek 0.03s no spawn | R1 #3 |
| Impact before end, sample past end | R1 #4 |
| Short event between samples | R1 #5 |
| 30/60/120 off-grid | R1 #6 |
| Stop → replay re-arm | R1 #7 |
| Loop t=0 Zero Anticipation | R1 #8 |
| Distinct eventIds | R1 #9 |
| Export frame rebuild | R1 #10 |
| Preview vs export pose | R1 #11 |
| Legacy + illegal offset | R1 #12 |
| Core A–N (prior) | `ImpactAnchorCoreTest` |

---

## 8. CI result

R1 delivery: `e126e29b` + SpotBugs/key fix `cb0d4a8f45b129d2971955ef798d62fff31b25b5`  
Actions: required jobs green (Build Java 21, NullAway, native smoke ×3). Java 25 experimental.

---

## 9. Known limits

- Full Impact UI / beat-snap → AE.1.3
- Weighted Drop release motion → AE.1.2
- MC particle / MP4 artistic: **NOT_EXECUTED**
- Human artistic scoring: **NOT_EXECUTED**

---

## 10. AE.1.2 Readiness Gate

R1 closes playback lifecycle blockers BB-332–336. **Stop.** Do not enter AE.1.2 until owner accepts this report.
