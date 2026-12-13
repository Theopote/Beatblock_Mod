# AE.1 Impact Anchor — Technical Proposal (revised AE.0.1)

**Status:** Proposal only. Do **not** implement during AE.0.1.  
**Basis:** Production inspection of `TimelineAnimationEvent`, influence curves / PhaseAnimation, `ImpactVfxTracker`, `VideoExportFrameSampler`, and [TIME_SEMANTICS.md](../TIME_SEMANTICS.md).  
**Evidence:** S01 Binary authoring (gap G-01 / G-02); AE.0.1 dual-track closure.

---

## 1. Canonical fields (document SoT)

Keep existing authored timing:

| Field | Role |
|-------|------|
| `timeSeconds` | Event **start** (anticipation window begins) |
| `durationSeconds` | Full instance lifetime `[start, start+duration)` |

Add **only**:

| Field | Type | Meaning |
|-------|------|---------|
| `impactAnchorMode` | enum | `LEGACY_START` \| `MUSICAL_IMPACT` |
| `impactOffsetSeconds` | double ≥ 0 | Offset from start to musical impact |

**Derived (never stored as independent clocks):**

```text
t_impact     = timeSeconds + impactOffsetSeconds
anticipation = impactOffsetSeconds
release      = durationSeconds - impactOffsetSeconds   // must be ≥ 0
```

No `anticipationSeconds` / `releaseSeconds` payload aliases in AE.1 — derive them in UI from the two canonical fields + duration.

Storage: payload keys on existing `TimelineAnimationEvent` / StageEvent map — no second timeline.

---

## 2. Modes (mandatory semantics)

### `LEGACY_START` (default / missing keys)

- Exact **current** behavior.
- `impactOffsetSeconds` ignored (treat as 0 for display only).
- Start ≈ evaluation onset; **no musical-hit promise**.
- `ImpactVfxTracker` keeps today’s normalized `t` threshold (~0.92 near end).
- Old projects and Technical Golden fixtures stay byte-identical in behavior.

### `MUSICAL_IMPACT`

- Musical contact / hit is at `t_impact`.
- **Mandatory curve remapping** so motion peak / contact and `ImpactVfxTracker` share the **same** impact time:
  - Map authored lifetime so normalized evaluation places the impact sample at `t_impact`.
  - Remap is **required**, not optional — storing an offset without remapping is incomplete AE.1.
- Anticipation = motion/wind-up before impact; release = after impact until end.
- Beat snap / kick alignment targets `t_impact` when this mode is active.

---

## 3. Current production gap (why remapping is mandatory)

| Mechanism | Today | Problem for music |
|-----------|-------|-------------------|
| Influence curves | Sample `t∈[0,1]` over `[start,end)` | Peak often mid-window, not at kick |
| `ImpactVfxTracker` | Fires near `t≥0.92` | Contact near **end**, not beat |
| PhaseAnimation entry/idle/exit | STEP lifetime split | Not musical anticipation |
| IntensityEnvelope | Scales by trigger index | Not per-event anticipation |

Placing an event on a kick today starts motion *at* the kick; the perceptual hit arrives late. AE.1 must make **impact time** the shared authority for curve peak/contact + VFX.

---

## 4. Backward compatibility

- Missing `impactAnchorMode` ⇒ `LEGACY_START`.
- Missing / zero offset under `LEGACY_START` ⇒ identical to AE.0.
- Seek / restore / MANUAL / USER_EDITED / locked content rules unchanged.
- Export still uses `VideoExportFrameSampler` → `StageStateResolver` only.

---

## 5. Editing & seek

- Properties: Impact time (primary under `MUSICAL_IMPACT`), Anticipation / Release as derived displays; raw start for power users.
- Beat snap targets **impact** when mode is `MUSICAL_IMPACT`.
- Seek remains half-open `[start, end)` in document seconds; remapping only changes how `t` is evaluated inside that window.
- Undo/Redo via existing event property commands.

---

## 6. First AE.1 implementation scope (still not coded in AE.0.1)

**In scope (first cut):**

1. Payload codec + migration default (`LEGACY_START`).
2. Property editor for mode + offset (derived anticipation/release).
3. **Mandatory** influence / `ImpactVfxTracker` remapping under `MUSICAL_IMPACT`.
4. One **Drop** (contact) + one **Pulse** (peak) primitive path proven end-to-end.
5. Cases:
   - Zero anticipation / zero release
   - Start at timeline edge
   - Drag event (start moves; impact follows offset)
   - Snap to beat (impact snaps)
   - Seek across anticipation window
   - Export sampler parity with preview
   - MANUAL / locked events preserve mode+offset; section recompile does not clobber them

**Out of scope for AE.1:**

- Spatial Field / architecture growth (AE.3)
- Lighting / atmosphere (AE.4)
- Morph Engine (AE.5)
- Smart AutoMap rewrite
- Raising `maxConcurrentStageObjects` as a “fix”
- New SpatialMotif enum values

---

## 7. Impact time contract (BB-312 / BB-319)

Document lifetime remains half-open: active while `start ≤ t < end` where `end = start + durationSeconds`.

AE.1 separates three non-overlapping responsibilities. Do not merge them into one “hit the peak frame” rule.

### 7.1 Continuous Motion Sampling

Pose at document time `t` is a pure function of the authored curve over `[start, end)`.

- Deterministic for any `t` (play, scrub, seek, export sample).
- Peak / contact for continuous motion is an interior sample of the active interval when Release > 0.
- **FPS may change which continuous samples are drawn.** Identical peak frames across 30/60/120 are **not** promised.

### 7.2 Discrete Impact Crossing

One-shot effects (Impact VFX, Drop contact pulse, etc.) fire via **edge crossing**, not “frame lands on `t_impact`”.

- While playing forward or exporting in time order: fire once when the sampled interval crosses `t_impact` from below (e.g. frame span `(t0, t1]` contains `t_impact`).
- Higher FPS must not double-fire; lower FPS must not skip the crossing.
- Crossing is independent of whether a continuous sample visually sits on the curve peak.

### 7.3 State Reconstruction (Seek / Scrub / Rewind)

Jumping to a target time reconstructs pose only — **never** replays historical one-shot Impact particles.

| Seek target | Continuous pose | Discrete Impact |
|-------------|-----------------|-----------------|
| `t` in `[start, t_impact)` | Anticipation | Not fired |
| `t` in `[t_impact, end)` | Post-impact / release | Already considered fired; no spawn |
| `t ≥ end` | Instance inactive | No fire |
| Backward seek / scrub | Pose at `t` | No replay |

### 7.4 Zero Anticipation / Zero Release (AE.1 v1)

| Case | AE.1 v1 rule |
|------|----------------|
| **Zero Anticipation** (`impactOffsetSeconds = 0`) | **Start = Impact** uniquely. `t_impact = start` (included). No optional “pre-impact at start” vs “contact at start” fork. |
| Interior Impact | `0 < impactOffsetSeconds < durationSeconds`. Preferred for Drop/Pulse. |
| **True Zero Release** (`impactOffsetSeconds == durationSeconds`) | **Out of AE.1 v1** for continuous Drop/Pulse. Require **positive Release** so `t_impact < end` and contact pose stays inside `[start, end)`. |

**Zero Anticipation operations (`impactOffsetSeconds = 0`):**

| Operation | Behavior |
|-----------|----------|
| Normal play crossing Start | Fire Impact once (discrete crossing) |
| First play from project t=0 | Explicitly includes Impact at time zero |
| Seek to Start / Impact | Reconstruct **contact** pose; do not spawn historical particles |
| Seek to End | Instance inactive |
| Backward scrub | Pose only; no particle replay |
| Loop new round | Re-arm Impact for the new playthrough |
| Export first frame at t=0 | Same boundary semantics as first play |

Rationale: with half-open `[start, end)`, `t_impact == end` collides with “seek to end → inactive” and “seek to impact → contact pose”. AE.1 v1 avoids that contradiction by forbidding Zero Release on motion-heavy Drop/Pulse. Zero Anticipation collapses Start and Impact so seek/play/export share one contact-at-start rule (BB-323).

If a later phase needs true Zero Release, define a **named future contract** for terminal contact + discrete crossing at `end` — do not reopen conflicting seek rules ad hoc.

### 7.5 Validation

- Reject or clamp `impactOffsetSeconds > durationSeconds`.
- For Drop/Pulse continuous motion in AE.1 v1: require `0 ≤ impactOffsetSeconds < durationSeconds` (positive Release).
- Export/play share crossing semantics (§7.2); continuous sampling follows §7.1.

No production Impact code in AE.0.1 Final — this section locks the design before AE.1 implementation.

---

## 8. Suggested acceptance for AE.1

- S01 Binary (Technical Golden) can place impacts on kicks with visible anticipation without blind start offsets.
- `LEGACY_START` projects unchanged.
- Preview seek and export frames agree on anticipation windows for Drop + Pulse.
- Zero Release / Zero Anticipation cases match §7 (no missed kicks at 30/60/120 FPS; no seek VFX replay).
- Stop; wait for owner review before AE.2+.
