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

## 7. Zero Anticipation / Zero Release vs half-open `[start, end)` (BB-312)

Document lifetime remains half-open: active while `start ≤ t < end` where `end = start + durationSeconds`.

| Case | Constraint | Impact placement |
|------|------------|------------------|
| Zero anticipation | `impactOffsetSeconds = 0` | `t_impact = start` (included) |
| Zero release | `impactOffsetSeconds = durationSeconds` | `t_impact = end` which is **excluded** from `[start,end)` |
| Interior | `0 < offset < duration` | Impact strictly inside the active interval |

**Required AE.1 contract for Zero Release (`offset == duration`):**

1. **Clamp for continuous sampling:** remapped curve peak / contact must occur at the last *included* sample of the active interval — i.e. evaluate impact at `end - ε` for continuous `t∈[0,1)` remapping, **or** treat Zero Release as `offset = duration - ε_min` at authoring time. Do not leave Drop contact / Pulse peak solely at the exclusive `end`.
2. **Impact crossing (discrete fire):** `ImpactVfxTracker` (and Drop contact) use an independent **crossing** test: fire once when playback/export time crosses `t_impact` from below, even if `t_impact == end`. Crossing is edge-triggered; it must not re-fire on seek that lands exactly on `t_impact` after the instance has already completed (no legacy particle replay).
3. **Seek / Scrub:**
   - Seek to `t` inside `[start, t_impact)` → anticipation pose only; Impact not yet fired.
   - Seek to `t == t_impact` (including Zero Release at `end`) → reconstruct as **post-impact** contact pose; do not spawn one-shot VFX again.
   - Seek to `t ≥ end` → instance inactive; no Impact fire.
4. **Continuous play vs export frames (30 / 60 / 120 FPS):**
   - Play and scrub share the same crossing semantics.
   - Export sampler must not miss Impact: if a frame interval `(t0, t1]` contains `t_impact`, the first frame with `t ≥ t_impact` owns the Impact sample (or an explicit mid-interval Impact sample is emitted). Higher FPS must not double-fire; lower FPS must not skip.
5. **Validation:** reject or auto-clamp authored `impactOffsetSeconds > durationSeconds`; allow `== duration` only with the Zero Release crossing rules above.

No production Impact code in AE.0.1 Final — this section locks the design before AE.1 implementation.

---

## 8. Suggested acceptance for AE.1

- S01 Binary (Technical Golden) can place impacts on kicks with visible anticipation without blind start offsets.
- `LEGACY_START` projects unchanged.
- Preview seek and export frames agree on anticipation windows for Drop + Pulse.
- Zero Release / Zero Anticipation cases match §7 (no missed kicks at 30/60/120 FPS; no seek VFX replay).
- Stop; wait for owner review before AE.2+.
