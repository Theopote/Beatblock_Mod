# AE.1 Impact Anchor — Technical Proposal (AE.0 deliverable)

**Status:** Proposal only. Do **not** implement during AE.0.  
**Basis:** Production inspection of `TimelineAnimationEvent`, `StepParams` / PhaseAnimation, `BlockInfluenceEvaluator`, `ImpactVfxTracker`, `VideoExportFrameSampler`, and [TIME_SEMANTICS.md](../TIME_SEMANTICS.md).  
**Evidence:** S01 Binary authoring (gap G-01 / G-02).

---

## 1. Current event start semantics

- Authoritative document time is `TimelineAnimationEvent.timeSeconds` (and duration).
- Instant events are **due** when `eventTime ≤ t` (no early epsilon fire).
- Compile expands choreography phrases into timeline StageEvents; runtime / export consume the compiled snapshot only.
- There is **no** separate “musical impact time” field today. Start ≈ when the instance begins evaluating `t∈[0,1]` over `[start, end)`.

## 2. Current motion peak / contact semantics

| Mechanism | What it does | Relation to “impact” |
|-----------|--------------|----------------------|
| Influence curves (`CurveLibrary` + channel `t`) | Sample motion over instance lifetime | Peak depends on curve (e.g. sine bump mid-window) |
| `ImpactVfxTracker` | Fires VFX once when `t` crosses `impactThreshold` (default **0.92**) | Contact near **end**, not onset |
| PhaseAnimation (`usePhaseAnimation`, entry/idle/exit %) | STEP dispatch only: splits step lifetime into entry/idle/exit | Not musical anticipation; not available as BURST anticipation |
| IntensityEnvelope | Scales energy across **trigger index** in a phrase | Not per-event anticipation envelope |

**Artistic consequence (S01):** placing an event on a kick starts motion *at* the kick; the perceptual “hit” often arrives late (curve peak / end VFX). Creators cannot express Anticipation → Impact → Release without manually offsetting starts earlier than the beat (and then losing the meaning of the beat marker).

## 3. Recommended impact anchor representation

Add an optional **impact anchor** on the StageEvent payload (compile-time / document SoT):

```text
impactAnchorMode: ONSET | ANCHOR_OFFSET   // default ONSET = today’s behavior
impactOffsetSeconds: double               // impactTime = startTime + impactOffsetSeconds
                                          // typically impactOffsetSeconds > 0 ⇒ start before beat
anticipationSeconds: double               // optional alias: start = impact - anticipation
releaseSeconds: double                    // optional: end = impact + release (or keep duration)
```

Semantics:

- **Impact time** is the musically meaningful contact (kick / onset).
- **Start time** may precede impact (anticipation / wind-up).
- **Release** spans after impact until `end`.
- Default: `impactOffsetSeconds = 0` ⇒ identical to current start=impact behavior (**backward compatible**).

Storage: payload extension keys on existing `TimelineAnimationEvent` / `StageEventPayload` map — no second timeline.

Editing-time choreography may emit anchors when compiling from beat-aligned phrases; runtime still only sees frozen events.

## 4. Backward compatibility

- Missing keys ⇒ treat as `ONSET` / offset 0.
- Existing projects and golden fixtures unchanged.
- `ImpactVfxTracker` threshold remains normalized `t` unless remapped (see minimal scope).
- Seek / restore / MANUAL / USER_EDITED / locked content rules unchanged.

## 5. Timeline editing behavior

- Properties panel: show Impact time (primary for music) and Anticipation / Release; keep raw start for power users.
- Beat snap targets **impact** by default when anchor enabled.
- Markers / feature tracks remain reference layer; anchors live on StageEvents only.
- Undo/Redo via existing command transactions on event property edits.

## 6. Seek reconstruction

- Instance intervals remain half-open `[start, end)` in timeline seconds.
- Seek uses existing `StageStateResolver` / playback reconstruct over compiled events.
- Impact anchor does not introduce a second clock; it only defines how start/end relate to the musical hit when authoring/compiling.
- Active influence at seek time still derived from compiled start/end + curve `t`.

## 7. Export sampling

- Continue to use `VideoExportFrameSampler` → `StageStateResolver` as the sole export semantic authority.
- No separate export evaluator.
- Once start/end are written correctly for anticipation windows, export inherits correct frames automatically.
- Acceptance window guidance (from AE design research): prefer visual slightly early vs late (ITU-R BT.1359), but AE.1 only needs deterministic anchor math — not a new export pipeline.

## 8. Minimal implementation scope (AE.1 only)

In scope:

1. Payload fields + codec round-trip + migration default.
2. Property editor section for Anticipation / Impact / Release.
3. Optional remap of influence `t` so `t=0` at start, `t=tImpact` at impact, `t=1` at end (or document that creators set curves knowing impact fraction).
4. Optional: when compiling beat-triggered accents, set `start = beat - anticipation` and store impact at beat.
5. Unit + golden tests: seek across anticipation window; export frame sampler parity; MANUAL preserved.

Out of scope for AE.1:

- Full Spatial Field
- Lighting system
- Morph Engine
- Smart AutoMap rewrite
- New SpatialMotif enum values
- Automatic musical section labeling upgrades (separate AE)

## 9. Suggested acceptance for AE.1

- S01 Binary can place impacts on kicks with visible anticipation without manual blind offsets.
- Old projects byte-identical in behavior with defaults.
- Preview seek and export frames agree on anticipation windows.
- Stop; wait for owner review before AE.2+.
